"use strict";

const crypto = require("node:crypto");
const { HttpsError } = require("firebase-functions/v2/https");
const {
  isValidPin,
  isValidId,
  hashPinScrypt,
  verifyPinAgainstCredentialOrLegacy,
} = require("./cryptoPin");

const USER_ROLES = new Set(["ADMIN", "STAFF"]);
const INVITE_STATUS = { PENDING: "PENDING", ACCEPTED: "ACCEPTED" };
const MAX_ATTEMPTS_BEFORE_LOCK = 5;

function lockDurationMsForFailures(failures) {
  if (failures >= 15) return 15 * 60 * 1000;
  if (failures >= 10) return 5 * 60 * 1000;
  if (failures >= MAX_ATTEMPTS_BEFORE_LOCK) return 60 * 1000;
  return 0;
}

function sanitizeUserDto(id, data) {
  return {
    id,
    name: String(data.name || ""),
    role: String(data.role || "STAFF"),
    active: data.active !== false,
    clinicId: String(data.clinicId || ""),
    memberUids: Array.isArray(data.memberUids) ? data.memberUids : [],
    createdByUid: String(data.createdByUid || ""),
    inviteCode: String(data.inviteCode || ""),
    inviteStatus: String(data.inviteStatus || INVITE_STATUS.ACCEPTED),
    acceptedByUid: String(data.acceptedByUid || ""),
    pinSet: data.pinSet !== false,
    pinMigrated: data.pinMigrated === true,
  };
}

async function generateUniqueCode(db) {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  for (let attempt = 0; attempt < 25; attempt += 1) {
    let code = "";
    for (let i = 0; i < 6; i += 1) {
      code += alphabet[crypto.randomInt(0, alphabet.length)];
    }
    const [codeSnap, inviteSnap] = await Promise.all([
      db.collection("clinic_codes").doc(code).get(),
      db.collection("clinic_invites").doc(code).get(),
    ]);
    if (!codeSnap.exists && !inviteSnap.exists) {
      return code;
    }
  }
  return `CLN${crypto.randomInt(1000, 10000)}`;
}

async function requireClinicMember(db, clinicId, uid) {
  const clinicRef = db.collection("clinics").doc(clinicId);
  const memberRef = clinicRef.collection("members").doc(uid);
  const [clinicSnap, memberSnap] = await Promise.all([clinicRef.get(), memberRef.get()]);
  if (!clinicSnap.exists) {
    throw new HttpsError("not-found", "Clinic not found.");
  }
  if (!memberSnap.exists) {
    throw new HttpsError("permission-denied", "You are not a member of this clinic.");
  }
  const role = memberSnap.get("role");
  if (!USER_ROLES.has(role)) {
    throw new HttpsError("permission-denied", "Invalid clinic membership role.");
  }
  return { clinicSnap, clinicData: clinicSnap.data() || {}, memberData: memberSnap.data() || {}, memberRole: role };
}

async function requireClinicAdmin(db, clinicId, uid) {
  const res = await requireClinicMember(db, clinicId, uid);
  if (res.memberRole !== "ADMIN") {
    throw new HttpsError("permission-denied", "Only this clinic's Admin can manage users and PINs.");
  }
  return res;
}

async function resolveAdminUids(db, clinicId, candidateUids, actorUid) {
  const admins = new Set([actorUid]);
  const checks = candidateUids
    .filter((u) => typeof u === "string" && u.length > 0 && u !== actorUid)
    .slice(0, 50)
    .map(async (u) => {
      const mSnap = await db.collection("clinics").doc(clinicId).collection("members").doc(u).get();
      if (mSnap.exists && mSnap.get("role") === "ADMIN") {
        admins.add(u);
      }
    });
  await Promise.all(checks);
  return Array.from(admins).slice(0, 50);
}

async function findPinConflict(db, clinicId, pin, excludeUserId = null) {
  const clinicRef = db.collection("clinics").doc(clinicId);
  const [usersSnap, credsSnap] = await Promise.all([
    clinicRef.collection("store_users").where("active", "==", true).get(),
    clinicRef.collection("store_user_credentials").get(),
  ]);
  const credsById = new Map();
  credsSnap.docs.forEach((doc) => {
    credsById.set(doc.id, doc.data());
  });

  for (const userDoc of usersSnap.docs) {
    if (excludeUserId && userDoc.id === excludeUserId) continue;
    const userData = userDoc.data() || {};
    const credData = credsById.get(userDoc.id) || null;
    const { matched } = await verifyPinAgainstCredentialOrLegacy(pin, credData, userData);
    if (matched) {
      return { id: userDoc.id, name: String(userData.name || "another user") };
    }
  }
  return null;
}

function createPinService({ db, FieldValue, Timestamp, nowMs = () => Date.now() }) {
  async function createClinicWithPin({ uid, clinicName, adminName, adminPin }) {
    if (!uid || typeof uid !== "string") {
      throw new HttpsError("unauthenticated", "Please sign in with Google to continue.");
    }
    const cleanClinic = String(clinicName || "").trim();
    const cleanAdmin = String(adminName || "").trim();
    const cleanPin = String(adminPin || "").trim();
    if (cleanClinic.length < 1 || cleanClinic.length > 80) {
      throw new HttpsError("invalid-argument", "Enter a clinic name (1-80 characters).");
    }
    if (cleanAdmin.length < 1 || cleanAdmin.length > 80) {
      throw new HttpsError("invalid-argument", "Enter an admin name (1-80 characters).");
    }
    if (!isValidPin(cleanPin)) {
      throw new HttpsError("invalid-argument", "Admin PIN must be 6 digits.");
    }

    const joinCode = await generateUniqueCode(db);
    const scryptHash = await hashPinScrypt(cleanPin);
    const clinicRef = db.collection("clinics").doc();
    const clinicId = clinicRef.id;
    const adminUserRef = clinicRef.collection("store_users").doc();
    const credRef = clinicRef.collection("store_user_credentials").doc(adminUserRef.id);
    const now = FieldValue.serverTimestamp();

    const batch = db.batch();
    batch.set(clinicRef, {
      name: cleanClinic,
      joinCode,
      ownerUid: uid,
      memberUids: [uid],
      createdAt: now,
      updatedAt: now,
    });
    batch.set(db.collection("clinic_codes").doc(joinCode), {
      clinicId,
      clinicName: cleanClinic,
      ownerUid: uid,
      createdAt: now,
    });
    batch.set(clinicRef.collection("members").doc(uid), {
      uid,
      role: "ADMIN",
      joinCode,
      joinedAt: now,
    });
    batch.set(db.collection("user_clinics").doc(uid).collection("clinics").doc(clinicId), {
      clinicId,
      joinedAt: now,
    });
    batch.set(adminUserRef, {
      name: cleanAdmin,
      role: "ADMIN",
      active: true,
      clinicId,
      memberUids: [uid],
      createdByUid: uid,
      inviteCode: "",
      inviteStatus: INVITE_STATUS.ACCEPTED,
      acceptedByUid: uid,
      pinSet: true,
      pinMigrated: true,
      createdAt: now,
      updatedAt: now,
    });
    batch.set(credRef, {
      userId: adminUserRef.id,
      clinicId,
      pinHash: scryptHash,
      hashVersion: 2,
      failedAttempts: 0,
      lockedUntil: null,
      migratedFromLegacy: false,
      updatedAt: now,
    });

    await batch.commit();

    return {
      clinic: {
        id: clinicId,
        name: cleanClinic,
        joinCode,
        ownerUid: uid,
        memberUids: [uid],
      },
      user: sanitizeUserDto(adminUserRef.id, {
        name: cleanAdmin,
        role: "ADMIN",
        active: true,
        clinicId,
        memberUids: [uid],
        createdByUid: uid,
        inviteCode: "",
        inviteStatus: INVITE_STATUS.ACCEPTED,
        acceptedByUid: uid,
        pinSet: true,
        pinMigrated: true,
      }),
    };
  }

  async function createStoreUserWithPin({ uid, clinicId, clinicName, name, role, pin }) {
    if (!uid || typeof uid !== "string") {
      throw new HttpsError("unauthenticated", "Please sign in with Google to continue.");
    }
    if (!isValidId(clinicId)) {
      throw new HttpsError("invalid-argument", "Invalid clinic ID.");
    }
    const cleanName = String(name || "").trim();
    const cleanRole = String(role || "").trim();
    const cleanPin = String(pin || "").trim();
    if (cleanName.length < 1 || cleanName.length > 80) {
      throw new HttpsError("invalid-argument", "Enter a name (1-80 characters).");
    }
    if (!USER_ROLES.has(cleanRole)) {
      throw new HttpsError("invalid-argument", "Invalid role.");
    }
    if (!isValidPin(cleanPin)) {
      throw new HttpsError("invalid-argument", "PIN must be 6 digits.");
    }

    const { clinicData } = await requireClinicAdmin(db, clinicId, uid);
    const conflict = await findPinConflict(db, clinicId, cleanPin, null);
    if (conflict) {
      throw new HttpsError("already-exists", `That PIN is already assigned to ${conflict.name}.`);
    }

    const allMembers = Array.from(
      new Set([uid, ...(Array.isArray(clinicData.memberUids) ? clinicData.memberUids : [])])
    ).filter((x) => typeof x === "string" && x.length > 0).slice(0, 50);

    const storeUserMembers =
      cleanRole === "ADMIN" ? await resolveAdminUids(db, clinicId, allMembers, uid) : allMembers;

    const inviteCode = await generateUniqueCode(db);
    const scryptHash = await hashPinScrypt(cleanPin);
    const clinicRef = db.collection("clinics").doc(clinicId);
    const userRef = clinicRef.collection("store_users").doc();
    const credRef = clinicRef.collection("store_user_credentials").doc(userRef.id);
    const resolvedClinicName = String(clinicName || clinicData.name || "Clinic").trim().slice(0, 80) || "Clinic";
    const now = FieldValue.serverTimestamp();

    const batch = db.batch();
    batch.set(userRef, {
      name: cleanName,
      role: cleanRole,
      active: true,
      clinicId,
      memberUids: storeUserMembers,
      createdByUid: uid,
      inviteCode,
      inviteStatus: INVITE_STATUS.PENDING,
      acceptedByUid: "",
      pinSet: true,
      pinMigrated: true,
      createdAt: now,
      updatedAt: now,
    });
    batch.set(credRef, {
      userId: userRef.id,
      clinicId,
      pinHash: scryptHash,
      hashVersion: 2,
      failedAttempts: 0,
      lockedUntil: null,
      migratedFromLegacy: false,
      updatedAt: now,
    });
    batch.set(db.collection("clinic_invites").doc(inviteCode), {
      inviteCode,
      clinicId,
      clinicName: resolvedClinicName,
      storeUserId: userRef.id,
      staffName: cleanName,
      role: cleanRole,
      ownerUid: uid,
      status: INVITE_STATUS.PENDING,
      acceptedByUid: "",
      createdAt: now,
      updatedAt: now,
    });

    await batch.commit();

    return {
      user: sanitizeUserDto(userRef.id, {
        name: cleanName,
        role: cleanRole,
        active: true,
        clinicId,
        memberUids: storeUserMembers,
        createdByUid: uid,
        inviteCode,
        inviteStatus: INVITE_STATUS.PENDING,
        acceptedByUid: "",
        pinSet: true,
        pinMigrated: true,
      }),
    };
  }

  async function updateStoreUserWithPin({ uid, clinicId, userId, name, role, newPin, active, inviteCode }) {
    if (!uid || typeof uid !== "string") {
      throw new HttpsError("unauthenticated", "Please sign in with Google to continue.");
    }
    if (!isValidId(clinicId) || !isValidId(userId)) {
      throw new HttpsError("invalid-argument", "Invalid clinic or user ID.");
    }
    const cleanName = String(name || "").trim();
    const cleanRole = String(role || "").trim();
    const cleanNewPin = newPin == null ? "" : String(newPin).trim();
    const isActive = Boolean(active);

    if (cleanName.length < 1 || cleanName.length > 80) {
      throw new HttpsError("invalid-argument", "Enter a name (1-80 characters).");
    }
    if (!USER_ROLES.has(cleanRole)) {
      throw new HttpsError("invalid-argument", "Invalid role.");
    }
    if (cleanNewPin.length > 0 && !isValidPin(cleanNewPin)) {
      throw new HttpsError("invalid-argument", "PIN must be 6 digits.");
    }

    const { clinicData } = await requireClinicAdmin(db, clinicId, uid);
    const clinicRef = db.collection("clinics").doc(clinicId);
    const userRef = clinicRef.collection("store_users").doc(userId);
    const [targetSnap, allUsersSnap] = await Promise.all([
      userRef.get(),
      clinicRef.collection("store_users").get(),
    ]);
    if (!targetSnap.exists) {
      throw new HttpsError("not-found", "User profile no longer exists.");
    }
    const targetData = targetSnap.data() || {};
    const acceptedByUid = String(targetData.acceptedByUid || "").trim();

    if (!isActive && acceptedByUid === uid) {
      throw new HttpsError("failed-precondition", "You cannot disable the profile linked to your own Admin sign-in.");
    }

    const otherActiveAdmins = allUsersSnap.docs.filter((doc) => {
      if (doc.id === userId) return false;
      const d = doc.data() || {};
      return d.active !== false && d.role === "ADMIN";
    }).length;

    if (targetData.active !== false && targetData.role === "ADMIN" && (!isActive || cleanRole !== "ADMIN") && otherActiveAdmins === 0) {
      throw new HttpsError("failed-precondition", "At least one active Admin is required.");
    }

    let scryptHash = null;
    if (cleanNewPin.length > 0) {
      const conflict = await findPinConflict(db, clinicId, cleanNewPin, userId);
      if (conflict) {
        throw new HttpsError("already-exists", `That PIN is already assigned to ${conflict.name}.`);
      }
      scryptHash = await hashPinScrypt(cleanNewPin);
    }

    const allMembers = Array.from(
      new Set([uid, ...(Array.isArray(clinicData.memberUids) ? clinicData.memberUids : [])])
    ).filter((x) => typeof x === "string" && x.length > 0).slice(0, 50);

    const adminUids = await resolveAdminUids(db, clinicId, allMembers, uid);
    const scopedMembers =
      cleanRole === "ADMIN"
        ? adminUids
        : acceptedByUid.length > 0
          ? Array.from(new Set([...adminUids, acceptedByUid])).slice(0, 50)
          : allMembers;

    const cleanInviteCode = String(inviteCode || targetData.inviteCode || "").trim();
    const inviteExists =
      cleanInviteCode.length >= 4 &&
      (await db.collection("clinic_invites").doc(cleanInviteCode).get()).exists;

    let shouldRevokeDevice = false;
    if (!isActive && acceptedByUid.length > 0 && acceptedByUid !== uid) {
      const ownerUid = String(clinicData.ownerUid || "");
      const otherActiveWithSameUid = allUsersSnap.docs.some((doc) => {
        if (doc.id === userId) return false;
        const d = doc.data() || {};
        return d.active !== false && String(d.acceptedByUid || "").trim() === acceptedByUid;
      });
      if (acceptedByUid !== ownerUid && !otherActiveWithSameUid) {
        shouldRevokeDevice = true;
      }
    }

    const now = FieldValue.serverTimestamp();
    const batch = db.batch();
    const userUpdates = {
      name: cleanName,
      role: cleanRole,
      active: isActive,
      memberUids: scopedMembers,
      updatedAt: now,
    };
    if (scryptHash !== null) {
      userUpdates.pinSet = true;
      userUpdates.pinMigrated = true;
      userUpdates.pinHash = FieldValue.delete();
      batch.set(
        clinicRef.collection("store_user_credentials").doc(userId),
        {
          userId,
          clinicId,
          pinHash: scryptHash,
          hashVersion: 2,
          failedAttempts: 0,
          lockedUntil: null,
          migratedFromLegacy: false,
          updatedAt: now,
        },
        { merge: true }
      );
    }
    batch.update(userRef, userUpdates);

    if (inviteExists) {
      batch.update(db.collection("clinic_invites").doc(cleanInviteCode), {
        staffName: cleanName,
        role: cleanRole,
        updatedAt: now,
      });
    }

    if (shouldRevokeDevice) {
      batch.update(clinicRef, {
        memberUids: FieldValue.arrayRemove(acceptedByUid),
        updatedAt: now,
      });
      batch.delete(clinicRef.collection("members").doc(acceptedByUid));
      batch.delete(db.collection("user_clinics").doc(acceptedByUid).collection("clinics").doc(clinicId));
    }

    await batch.commit();
    return { ok: true };
  }

  async function verifyClinicPin({ uid, clinicId, pin }) {
    if (!uid || typeof uid !== "string") {
      throw new HttpsError("unauthenticated", "Please sign in with Google to continue.");
    }
    if (!isValidId(clinicId)) {
      throw new HttpsError("invalid-argument", "Invalid clinic ID.");
    }
    const cleanPin = String(pin || "").trim();
    if (!isValidPin(cleanPin)) {
      throw new HttpsError("invalid-argument", "PIN must be 6 digits.");
    }

    const { clinicData, memberRole } = await requireClinicMember(db, clinicId, uid);
    const clinicName = String(clinicData.name || "this clinic");
    const clinicRef = db.collection("clinics").doc(clinicId);
    const rateRef = clinicRef.collection("pin_rate_limits").doc(uid);

    // 1. Check active rate-limit lockout before evaluating PINs.
    await db.runTransaction(async (tx) => {
      const rateSnap = await tx.get(rateRef);
      if (!rateSnap.exists) return;
      const lockedUntil = rateSnap.get("lockedUntil");
      const currentMs = nowMs();
      const lockedMs = lockedUntil && typeof lockedUntil.toMillis === "function" ? lockedUntil.toMillis() : 0;
      if (lockedMs > currentMs) {
        const retryAfterSeconds = Math.max(1, Math.ceil((lockedMs - currentMs) / 1000));
        throw new HttpsError(
          "resource-exhausted",
          `Too many failed PIN attempts. Wait ${retryAfterSeconds} seconds and try again.`,
          { retryAfterSeconds }
        );
      }
    });

    // 2. Load active store_users eligible for this caller.
    const usersSnap = await clinicRef.collection("store_users").where("active", "==", true).get();
    const eligibleDocs = usersSnap.docs.filter((doc) => {
      const data = doc.data() || {};
      if (memberRole === "ADMIN") return true;
      const acceptedBy = String(data.acceptedByUid || "").trim();
      if (acceptedBy === uid) return true;
      return acceptedBy === "" && data.role === "STAFF";
    });

    if (eligibleDocs.length === 0) {
      throw new HttpsError(
        "failed-precondition",
        `No active PIN profile is available for your account in ${clinicName}.`
      );
    }

    const credDocs = await Promise.all(
      eligibleDocs.map((u) => clinicRef.collection("store_user_credentials").doc(u.id).get())
    );

    let matchedDoc = null;
    let matchedNeedsMigration = false;
    for (let i = 0; i < eligibleDocs.length; i += 1) {
      const userDoc = eligibleDocs[i];
      const credSnap = credDocs[i];
      const userData = userDoc.data() || {};
      const credData = credSnap.exists ? credSnap.data() : null;
      const res = await verifyPinAgainstCredentialOrLegacy(cleanPin, credData, userData);
      if (res.matched && !matchedDoc) {
        matchedDoc = userDoc;
        matchedNeedsMigration = res.needsMigration;
      }
    }

    // 3. Mismatch -> atomically increment failure count and apply lockout if threshold reached.
    if (!matchedDoc) {
      const failureResult = await db.runTransaction(async (tx) => {
        const currentMs = nowMs();
        const snap = await tx.get(rateRef);
        const prev = snap.exists ? Number(snap.get("consecutiveFailures") || 0) : 0;
        const next = prev + 1;
        const lockMs = lockDurationMsForFailures(next);
        const lockedUntil = lockMs > 0 ? Timestamp.fromMillis(currentMs + lockMs) : null;
        tx.set(
          rateRef,
          {
            uid,
            clinicId,
            consecutiveFailures: next,
            lockedUntil,
            lastFailedAt: Timestamp.fromMillis(currentMs),
          },
          { merge: true }
        );
        return { next, lockMs };
      });

      if (failureResult.lockMs > 0) {
        const retryAfterSeconds = Math.ceil(failureResult.lockMs / 1000);
        throw new HttpsError(
          "resource-exhausted",
          `Too many failed PIN attempts. Wait ${retryAfterSeconds} seconds and try again.`,
          { retryAfterSeconds }
        );
      }

      const remaining = MAX_ATTEMPTS_BEFORE_LOCK - failureResult.next;
      throw new HttpsError(
        "permission-denied",
        `PIN not recognized for ${clinicName}. ${remaining} attempt${remaining === 1 ? "" : "s"} left before temporary lock.`
      );
    }

    // 4. Matched -> migrate legacy SHA-256 PIN if needed, reset rate limit, and return sanitized user.
    const batch = db.batch();
    if (matchedNeedsMigration) {
      const scryptHash = await hashPinScrypt(cleanPin);
      batch.set(
        clinicRef.collection("store_user_credentials").doc(matchedDoc.id),
        {
          userId: matchedDoc.id,
          clinicId,
          pinHash: scryptHash,
          hashVersion: 2,
          failedAttempts: 0,
          lockedUntil: null,
          migratedFromLegacy: true,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
      batch.update(clinicRef.collection("store_users").doc(matchedDoc.id), {
        pinSet: true,
        pinMigrated: true,
        pinHash: FieldValue.delete(),
        updatedAt: FieldValue.serverTimestamp(),
      });
    }
    batch.set(
      rateRef,
      {
        uid,
        clinicId,
        consecutiveFailures: 0,
        lockedUntil: null,
        lastSuccessAt: Timestamp.fromMillis(nowMs()),
      },
      { merge: true }
    );
    await batch.commit();

    const matchedData = matchedDoc.data() || {};
    return {
      user: sanitizeUserDto(matchedDoc.id, {
        ...matchedData,
        pinSet: true,
        pinMigrated: true,
      }),
      migratedLegacyPin: matchedNeedsMigration,
    };
  }

  async function cleanupClinicCredentials({ uid, clinicId }) {
    if (!uid || typeof uid !== "string") {
      throw new HttpsError("unauthenticated", "Please sign in with Google to continue.");
    }
    if (!isValidId(clinicId)) {
      throw new HttpsError("invalid-argument", "Invalid clinic ID.");
    }
    await requireClinicAdmin(db, clinicId, uid);
    const clinicRef = db.collection("clinics").doc(clinicId);
    const [credSnap, rateSnap] = await Promise.all([
      clinicRef.collection("store_user_credentials").get(),
      clinicRef.collection("pin_rate_limits").get(),
    ]);
    const refs = [...credSnap.docs.map((d) => d.ref), ...rateSnap.docs.map((d) => d.ref)];
    for (let i = 0; i < refs.length; i += 400) {
      const batch = db.batch();
      refs.slice(i, i + 400).forEach((ref) => batch.delete(ref));
      await batch.commit();
    }
    return { deletedCount: refs.length };
  }

  return {
    createClinicWithPin,
    createStoreUserWithPin,
    updateStoreUserWithPin,
    verifyClinicPin,
    cleanupClinicCredentials,
  };
}

module.exports = {
  MAX_ATTEMPTS_BEFORE_LOCK,
  lockDurationMsForFailures,
  createPinService,
};
