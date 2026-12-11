const crypto = require("node:crypto");
const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { initializeApp } = require("firebase-admin/app");
const { getFirestore, FieldValue, Timestamp } = require("firebase-admin/firestore");
const { isValidPin, legacySha256, safeEqualHex, hashPin, verifyCredential, selectEligibleStaffProfiles } = require("./pinSecurity");

initializeApp();
const FIRESTORE_DATABASE_ID = "ai-studio-android-nursings-de871f16-2555-4f99-afc1-3e317e94d0e1";
const db = getFirestore(undefined, FIRESTORE_DATABASE_ID);

const WINDOW_MS = 15 * 60 * 1000;
const MAX_ATTEMPTS = 5;
const LOCKOUT_MS = 15 * 60 * 1000;
const STAFF_SESSION_TTL_MS = 8 * 60 * 60 * 1000;
const SAFE_ID = /^[A-Za-z0-9_-]{1,128}$/;

function requireAuth(request) {
  if (!request.auth || !request.auth.uid) {
    throw new HttpsError("unauthenticated", "Sign in with Google before entering your staff PIN.");
  }
  return request.auth.uid;
}

function requireClinicId(value) {
  if (typeof value !== "string" || !SAFE_ID.test(value)) {
    throw new HttpsError("invalid-argument", "Invalid clinic.");
  }
  return value;
}

async function getMembership(clinicId, uid) {
  const ref = db.doc(`clinics/${clinicId}/members/${uid}`);
  const snap = await ref.get();
  if (!snap.exists || snap.get("uid") !== uid || !["ADMIN", "STAFF"].includes(snap.get("role"))) {
    throw new HttpsError("permission-denied", "You are not an active member of this clinic.");
  }
  return { ref, role: snap.get("role") };
}

function staffSessionRef(uid, clinicId) {
  return db.doc(`staff_sessions/${uid}/clinics/${clinicId}`);
}

function attemptDocId(uid, clinicId) {
  return crypto.createHash("sha256").update(`${uid}:${clinicId}`).digest("hex");
}

async function consumeAttempt(uid, clinicId) {
  const ref = db.doc(`pin_auth_attempts/${attemptDocId(uid, clinicId)}`);
  const now = Date.now();
  return db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const data = snap.exists ? snap.data() : {};
    const lockedUntil = data.lockedUntil && data.lockedUntil.toMillis
      ? data.lockedUntil.toMillis() : 0;
    if (lockedUntil > now) {
      throw new HttpsError("resource-exhausted", "Too many incorrect PIN attempts. Try again later.");
    }
    const started = data.windowStartedAt && data.windowStartedAt.toMillis
      ? data.windowStartedAt.toMillis() : 0;
    const inWindow = started > 0 && now - started < WINDOW_MS;
    const attempts = inWindow ? (Number(data.attempts) || 0) : 0;
    const nextAttempts = attempts + 1;
    const updates = {
      attempts: nextAttempts,
      windowStartedAt: Timestamp.fromMillis(inWindow ? started : now),
      updatedAt: FieldValue.serverTimestamp(),
    };
    if (nextAttempts >= MAX_ATTEMPTS) {
      updates.lockedUntil = Timestamp.fromMillis(now + LOCKOUT_MS);
    } else {
      updates.lockedUntil = FieldValue.delete();
    }
    tx.set(ref, updates, { merge: true });
    return ref;
  });
}

async function resetAttempts(ref) {
  await ref.set({
    attempts: 0,
    windowStartedAt: FieldValue.serverTimestamp(),
    lockedUntil: FieldValue.delete(),
    updatedAt: FieldValue.serverTimestamp(),
  }, { merge: true });
}

async function eligibleUsers(clinicId, uid, isClinicAdmin) {
  const usersRef = db.collection(`clinics/${clinicId}/store_users`);
  if (isClinicAdmin) {
    const all = await usersRef.get();
    return all.docs.filter((doc) => doc.get("active") === true);
  }

  const personal = await usersRef.where("acceptedByUid", "==", uid).get();
  if (personal.docs.length > 0) {
    const profiles = personal.docs.map((doc) => ({ doc, ...doc.data() }));
    return selectEligibleStaffProfiles(profiles, uid, false).map((profile) => profile.doc);
  }

  const fallback = await usersRef.where("memberUids", "array-contains", uid).get();
  const profiles = fallback.docs.map((doc) => ({ doc, ...doc.data() }));
  return selectEligibleStaffProfiles(profiles, uid, false).map((profile) => profile.doc);
}

async function verifyOne(clinicId, userDoc, pin) {
  const credentialRef = db.doc(`clinics/${clinicId}/store_user_credentials/${userDoc.id}`);
  const credentialSnap = await credentialRef.get();
  if (credentialSnap.exists) {
    const credential = credentialSnap.data();
    const valid = await verifyCredential(pin, credential);
    if (!valid) return false;
    if (credential.algorithm === "legacy-sha256") {
      const upgraded = await hashPin(pin);
      await credentialRef.set(upgraded);
    }
    return true;
  }

  // Transitional path: move a legacy profile hash into the restricted collection
  // and immediately upgrade it to scrypt after a successful PIN verification.
  const oldHash = userDoc.get("pinHash");
  if (typeof oldHash !== "string" || oldHash.length !== 64 ||
      !safeEqualHex(legacySha256(pin), oldHash.toLowerCase())) return false;
  const upgraded = await hashPin(pin);
  return db.runTransaction(async (tx) => {
    const [freshUser, freshCredential] = await Promise.all([
      tx.get(userDoc.ref), tx.get(credentialRef),
    ]);
    if (freshCredential.exists) {
      // A concurrent Admin PIN reset or migration may have populated this document.
      // Re-check the winning credential instead of accepting the stale legacy hash.
      return verifyCredential(pin, freshCredential.data());
    }
    if (!freshUser.exists || freshUser.get("pinHash") !== oldHash || freshUser.get("active") !== true) {
      return false;
    }
    // Keep the legacy profile hash during the compatibility window so older APKs
    // continue to work. The Admin-confirmed migration later removes it from the profile.
    tx.set(credentialRef, upgraded);
    return true;
  });
}

exports.verifyStaffPin = onCall({ maxInstances: 20 }, async (request) => {
  const uid = requireAuth(request);
  const clinicId = requireClinicId(request.data && request.data.clinicId);
  const pin = request.data && request.data.pin;
  if (!isValidPin(pin)) throw new HttpsError("invalid-argument", "Enter a valid six-digit PIN.");
  const membership = await getMembership(clinicId, uid);
  const attemptRef = await consumeAttempt(uid, clinicId);

  const candidates = await eligibleUsers(clinicId, uid, membership.role === "ADMIN");
  const matches = [];
  for (const doc of candidates) {
    if (await verifyOne(clinicId, doc, pin)) matches.push(doc);
  }
  if (matches.length > 1) {
    throw new HttpsError("failed-precondition", "Duplicate staff PINs detected. Ask an Admin to reset the PIN.");
  }
  if (matches.length === 0) {
    throw new HttpsError("permission-denied", "PIN not recognized.");
  }

  const matchedDoc = matches[0];
  const userRef = matchedDoc.ref;
  const credentialRef = db.doc(`clinics/${clinicId}/store_user_credentials/${matchedDoc.id}`);
  const sessionRef = staffSessionRef(uid, clinicId);
  const usersRef = db.collection(`clinics/${clinicId}/store_users`);
  let verifiedUser;

  await db.runTransaction(async (tx) => {
    const [freshMembership, freshUser, freshCredential] = await Promise.all([
      tx.get(membership.ref), tx.get(userRef), tx.get(credentialRef),
    ]);
    if (!freshMembership.exists || freshMembership.get("uid") !== uid ||
        freshMembership.get("role") !== membership.role) {
      throw new HttpsError("permission-denied", "Clinic access changed. Sign in again.");
    }
    if (!freshUser.exists || freshUser.get("active") !== true) {
      throw new HttpsError("permission-denied", "This staff profile is no longer active.");
    }

    const freshUserData = freshUser.data();
    if (membership.role === "STAFF") {
      const personalProfiles = await tx.get(usersRef.where("acceptedByUid", "==", uid));
      if (personalProfiles.docs.length > 0) {
        if (!personalProfiles.docs.some((doc) => doc.id === matchedDoc.id && doc.get("active") === true)) {
          throw new HttpsError("permission-denied", "This staff profile is not assigned to your account.");
        }
      } else if (
        freshUserData.acceptedByUid !== "" ||
        freshUserData.role !== "STAFF" ||
        !Array.isArray(freshUserData.memberUids) ||
        !freshUserData.memberUids.includes(uid)
      ) {
        throw new HttpsError("permission-denied", "This shared staff profile is no longer available.");
      }
    }

    const credentialValid = freshCredential.exists
      ? await verifyCredential(pin, freshCredential.data())
      : safeEqualHex(legacySha256(pin), String(freshUserData.pinHash || "").toLowerCase());
    if (!credentialValid) {
      throw new HttpsError("permission-denied", "PIN not recognized.");
    }

    tx.set(sessionRef, {
      uid,
      clinicId,
      staffUserId: matchedDoc.id,
      staffRole: freshUserData.role,
      verifiedAt: FieldValue.serverTimestamp(),
      expiresAt: Timestamp.fromMillis(Date.now() + STAFF_SESSION_TTL_MS),
    });
    verifiedUser = freshUserData;
  });

  await resetAttempts(attemptRef);
  return {
    storeUserId: matchedDoc.id,
    name: verifiedUser.name,
    role: verifiedUser.role,
    active: verifiedUser.active === true,
  };
});

exports.setStaffPin = onCall({ maxInstances: 20 }, async (request) => {
  const uid = requireAuth(request);
  const clinicId = requireClinicId(request.data && request.data.clinicId);
  const storeUserId = request.data && request.data.storeUserId;
  const pin = request.data && request.data.pin;
  if (typeof storeUserId !== "string" || !SAFE_ID.test(storeUserId)) {
    throw new HttpsError("invalid-argument", "Invalid staff profile.");
  }
  if (!isValidPin(pin)) throw new HttpsError("invalid-argument", "PIN must contain exactly six digits.");
  const membership = await getMembership(clinicId, uid);
  if (membership.role !== "ADMIN") throw new HttpsError("permission-denied", "Only a clinic Admin can change staff PINs.");

  const userRef = db.doc(`clinics/${clinicId}/store_users/${storeUserId}`);
  const credentialRef = db.doc(`clinics/${clinicId}/store_user_credentials/${storeUserId}`);
  const usersQuery = db.collection(`clinics/${clinicId}/store_users`);
  const credential = await hashPin(pin);

  await db.runTransaction(async (tx) => {
    const [freshMembership, targetUser, users] = await Promise.all([
      tx.get(membership.ref), tx.get(userRef), tx.get(usersQuery),
    ]);
    if (!freshMembership.exists || freshMembership.get("uid") !== uid ||
        freshMembership.get("role") !== "ADMIN") {
      throw new HttpsError("permission-denied", "Only an active clinic Admin can change staff PINs.");
    }
    if (!targetUser.exists || !Array.isArray(targetUser.get("memberUids")) ||
        !targetUser.get("memberUids").includes(uid)) {
      throw new HttpsError("not-found", "Staff profile not found.");
    }

    const memberUids = (targetUser.get("memberUids") || []).filter((memberUid) => typeof memberUid === "string");
    const sessionRefs = memberUids.map((memberUid) => staffSessionRef(memberUid, clinicId));
    const sessionSnaps = await Promise.all(sessionRefs.map((ref) => tx.get(ref)));

    const otherUsers = users.docs.filter((doc) => doc.id !== storeUserId);
    const credentialSnaps = await Promise.all(otherUsers.map((doc) =>
      tx.get(db.doc(`clinics/${clinicId}/store_user_credentials/${doc.id}`))
    ));
    for (let i = 0; i < otherUsers.length; i++) {
      const other = otherUsers[i];
      const existingCredential = credentialSnaps[i];
      if (existingCredential.exists && await verifyCredential(pin, existingCredential.data())) {
        throw new HttpsError("already-exists", `That PIN is already assigned to ${other.get("name") || "another staff member"}.`);
      }
      const oldHash = other.get("pinHash");
      if (!existingCredential.exists && typeof oldHash === "string" &&
          safeEqualHex(legacySha256(pin), oldHash.toLowerCase())) {
        throw new HttpsError("already-exists", `That PIN is already assigned to ${other.get("name") || "another staff member"}.`);
      }
    }

    tx.set(credentialRef, credential);
    tx.update(userRef, { pinHash: FieldValue.delete(), updatedAt: FieldValue.serverTimestamp() });
    sessionSnaps.forEach((session, index) => {
      if (session.exists && session.get("staffUserId") === storeUserId) {
        tx.delete(sessionRefs[index]);
      }
    });
  });
  return { success: true };
});

exports.revokeStaffSession = onCall({ maxInstances: 20 }, async (request) => {
  const uid = requireAuth(request);
  const clinicId = requireClinicId(request.data && request.data.clinicId);
  await staffSessionRef(uid, clinicId).delete();
  return { success: true };
});

exports.revokeStaffUserSessions = onCall({ maxInstances: 20 }, async (request) => {
  const uid = requireAuth(request);
  const clinicId = requireClinicId(request.data && request.data.clinicId);
  const storeUserId = request.data && request.data.storeUserId;
  if (typeof storeUserId !== "string" || !SAFE_ID.test(storeUserId)) {
    throw new HttpsError("invalid-argument", "Invalid staff profile.");
  }
  const membership = await getMembership(clinicId, uid);
  if (membership.role !== "ADMIN") throw new HttpsError("permission-denied", "Only a clinic Admin can revoke staff sessions.");
  const userRef = db.doc(`clinics/${clinicId}/store_users/${storeUserId}`);
  await db.runTransaction(async (tx) => {
    const [freshMembership, user] = await Promise.all([tx.get(membership.ref), tx.get(userRef)]);
    if (!freshMembership.exists || freshMembership.get("uid") !== uid || freshMembership.get("role") !== "ADMIN") {
      throw new HttpsError("permission-denied", "Only an active clinic Admin can revoke staff sessions.");
    }
    if (!user.exists || !Array.isArray(user.get("memberUids")) || !user.get("memberUids").includes(uid)) {
      throw new HttpsError("not-found", "Staff profile not found.");
    }
    const memberUids = user.get("memberUids").filter((memberUid) => typeof memberUid === "string");
    const sessionRefs = memberUids.map((memberUid) => staffSessionRef(memberUid, clinicId));
    const sessions = await Promise.all(sessionRefs.map((ref) => tx.get(ref)));
    sessions.forEach((session, index) => {
      if (session.exists && session.get("staffUserId") === storeUserId) {
        tx.delete(sessionRefs[index]);
      }
    });
  });
  return { success: true };
});

exports.migrateLegacyPinCredentials = onCall({ maxInstances: 5, timeoutSeconds: 300 }, async (request) => {
  const uid = requireAuth(request);
  const clinicId = requireClinicId(request.data && request.data.clinicId);
  const membership = await getMembership(clinicId, uid);
  if (membership.role !== "ADMIN") throw new HttpsError("permission-denied", "Only a clinic Admin can migrate credentials.");

  const users = await db.collection(`clinics/${clinicId}/store_users`).get();
  let migrated = 0;
  for (const doc of users.docs) {
    const credentialRef = db.doc(`clinics/${clinicId}/store_user_credentials/${doc.id}`);
    const didMigrate = await db.runTransaction(async (tx) => {
      const [freshUser, freshCredential] = await Promise.all([tx.get(doc.ref), tx.get(credentialRef)]);
      if (!freshUser.exists) return false;
      const legacyHash = freshUser.get("pinHash");
      if (typeof legacyHash !== "string" || !/^[a-f0-9]{64}$/i.test(legacyHash)) return false;
      if (freshCredential.exists) {
        tx.update(doc.ref, { pinHash: FieldValue.delete(), updatedAt: FieldValue.serverTimestamp() });
        return true;
      }
      tx.create(credentialRef, {
        algorithm: "legacy-sha256",
        legacySha256: legacyHash.toLowerCase(),
        migratedAt: FieldValue.serverTimestamp(),
      });
      tx.update(doc.ref, { pinHash: FieldValue.delete(), updatedAt: FieldValue.serverTimestamp() });
      return true;
    });
    if (didMigrate) migrated++;
  }
  return { migrated };
});
