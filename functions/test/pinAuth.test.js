"use strict";

const { test, before, after, beforeEach } = require("node:test");
const assert = require("node:assert/strict");
const { initializeApp, deleteApp } = require("firebase-admin/app");
const { getFirestore, FieldValue, Timestamp } = require("firebase-admin/firestore");
const {
  hashPinScrypt,
  verifyPinScrypt,
  hashLegacySha256,
  verifyLegacySha256,
} = require("../cryptoPin");
const { createPinService } = require("../pinService");

const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID ||
  "ai-studio-android-nursings-de871f16-2555-4f99-afc1-3e317e94d0e1";
const EMULATOR_HOST = process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085";

process.env.FIRESTORE_EMULATOR_HOST = EMULATOR_HOST;

let app;
let db;

async function clearEmulatorDb() {
  const url = `http://${EMULATOR_HOST}/emulator/v1/projects/${PROJECT_ID}/databases/${DATABASE_ID}/documents`;
  const resp = await fetch(url, { method: "DELETE" });
  if (!resp.ok) {
    throw new Error(`Failed to clear emulator database: ${resp.status} ${await resp.text()}`);
  }
}

before(async () => {
  app = initializeApp({ projectId: PROJECT_ID }, "pin-auth-tests");
  db = getFirestore(app, DATABASE_ID);
});

after(async () => {
  if (app) {
    await deleteApp(app);
  }
});

beforeEach(async () => {
  await clearEmulatorDb();
});

test("scrypt hashing uses random salts and constant-time verification", async () => {
  const h1 = await hashPinScrypt("246810");
  const h2 = await hashPinScrypt("246810");
  assert.ok(h1.startsWith("scrypt$"));
  assert.notEqual(h1, h2);
  assert.equal(await verifyPinScrypt("246810", h1), true);
  assert.equal(await verifyPinScrypt("246810", h2), true);
  assert.equal(await verifyPinScrypt("246811", h1), false);
  assert.equal(await verifyPinScrypt("badpin", h1), false);

  const sha = hashLegacySha256("135790");
  assert.equal(sha.length, 64);
  assert.equal(verifyLegacySha256("135790", sha), true);
  assert.equal(verifyLegacySha256("135791", sha), false);
});

test("createClinicWithPin separates scrypt credential from store_users and verifies PIN server-side", async () => {
  const svc = createPinService({ db, FieldValue, Timestamp });
  const created = await svc.createClinicWithPin({
    uid: "admin_uid_1",
    clinicName: "Ward 4 Clinic",
    adminName: "Head Nurse Maya",
    adminPin: "482910",
  });

  assert.ok(created.clinic.id);
  assert.equal(created.clinic.ownerUid, "admin_uid_1");
  assert.equal(created.user.role, "ADMIN");
  assert.equal("pinHash" in created.user, false);

  const clinicRef = db.collection("clinics").doc(created.clinic.id);
  const userSnap = await clinicRef.collection("store_users").doc(created.user.id).get();
  const credSnap = await clinicRef.collection("store_user_credentials").doc(created.user.id).get();

  assert.equal(userSnap.exists, true);
  assert.equal(userSnap.get("pinHash"), undefined);
  assert.equal(userSnap.get("pinSet"), true);
  assert.equal(userSnap.get("pinMigrated"), true);

  assert.equal(credSnap.exists, true);
  assert.ok(String(credSnap.get("pinHash")).startsWith("scrypt$"));
  assert.equal(credSnap.get("hashVersion"), 2);

  const verified = await svc.verifyClinicPin({
    uid: "admin_uid_1",
    clinicId: created.clinic.id,
    pin: "482910",
  });
  assert.equal(verified.user.id, created.user.id);
  assert.equal(verified.user.name, "Head Nurse Maya");
  assert.equal("pinHash" in verified.user, false);
  assert.equal(verified.migratedLegacyPin, false);
});

test("createStoreUserWithPin enforces Admin auth, clinic PIN uniqueness, and Staff profile isolation", async () => {
  const svc = createPinService({ db, FieldValue, Timestamp });
  const created = await svc.createClinicWithPin({
    uid: "admin_uid_1",
    clinicName: "Clinic Alpha",
    adminName: "Admin Maya",
    adminPin: "111222",
  });
  const clinicId = created.clinic.id;

  // Add a staff member to clinic membership + create Nurse A and Nurse B profiles.
  await db.collection("clinics").doc(clinicId).collection("members").doc("nurse_a_uid").set({
    uid: "nurse_a_uid",
    role: "STAFF",
    joinCode: created.clinic.joinCode,
    joinedAt: Timestamp.now(),
  });
  await db.collection("clinics").doc(clinicId).update({
    memberUids: ["admin_uid_1", "nurse_a_uid"],
  });

  // Staff cannot create users
  await assert.rejects(
    () =>
      svc.createStoreUserWithPin({
        uid: "nurse_a_uid",
        clinicId,
        clinicName: "Clinic Alpha",
        name: "Rogue",
        role: "ADMIN",
        pin: "333444",
      }),
    (err) => err.code === "permission-denied"
  );

  // Duplicate PIN against existing Admin is rejected
  await assert.rejects(
    () =>
      svc.createStoreUserWithPin({
        uid: "admin_uid_1",
        clinicId,
        clinicName: "Clinic Alpha",
        name: "Nurse Sara",
        role: "STAFF",
        pin: "111222",
      }),
    (err) => err.code === "already-exists"
  );

  // Valid Staff creation succeeds without pinHash on store_users
  const nurseProfile = await svc.createStoreUserWithPin({
    uid: "admin_uid_1",
    clinicId,
    clinicName: "Clinic Alpha",
    name: "Nurse Sara",
    role: "STAFF",
    pin: "222333",
  });
  assert.equal("pinHash" in nurseProfile.user, false);
  assert.ok(nurseProfile.user.inviteCode.length >= 4);

  // Link Nurse Sara to nurse_a_uid
  await db.collection("clinics").doc(clinicId).collection("store_users").doc(nurseProfile.user.id).update({
    acceptedByUid: "nurse_a_uid",
    inviteStatus: "ACCEPTED",
  });

  // Also create another accepted Staff profile linked to a different Google UID
  const otherNurse = await svc.createStoreUserWithPin({
    uid: "admin_uid_1",
    clinicId,
    clinicName: "Clinic Alpha",
    name: "Nurse Omar",
    role: "STAFF",
    pin: "444555",
  });
  await db.collection("clinics").doc(clinicId).collection("store_users").doc(otherNurse.user.id).update({
    acceptedByUid: "nurse_b_uid",
    inviteStatus: "ACCEPTED",
  });

  // Nurse A CANNOT unlock Admin PIN or Nurse Omar's accepted PIN
  await assert.rejects(
    () => svc.verifyClinicPin({ uid: "nurse_a_uid", clinicId, pin: "111222" }),
    (err) => err.code === "permission-denied"
  );
  await assert.rejects(
    () => svc.verifyClinicPin({ uid: "nurse_a_uid", clinicId, pin: "444555" }),
    (err) => err.code === "permission-denied"
  );

  // Nurse A CAN unlock her own PIN
  const ok = await svc.verifyClinicPin({ uid: "nurse_a_uid", clinicId, pin: "222333" });
  assert.equal(ok.user.id, nurseProfile.user.id);

  // Outsider cannot verify any PIN
  await assert.rejects(
    () => svc.verifyClinicPin({ uid: "outsider_uid", clinicId, pin: "111222" }),
    (err) => err.code === "permission-denied"
  );
});

test("verifyClinicPin enforces rate limiting and backoff, then resets on valid PIN after cooldown", async () => {
  let fakeNow = 1_700_000_000_000;
  const svc = createPinService({
    db,
    FieldValue,
    Timestamp,
    nowMs: () => fakeNow,
  });

  const created = await svc.createClinicWithPin({
    uid: "admin_uid_1",
    clinicName: "Clinic Rate",
    adminName: "Admin",
    adminPin: "987654",
  });
  const clinicId = created.clinic.id;

  // 4 consecutive failures -> permission-denied
  for (let i = 1; i <= 4; i += 1) {
    await assert.rejects(
      () => svc.verifyClinicPin({ uid: "admin_uid_1", clinicId, pin: "000000" }),
      (err) => err.code === "permission-denied"
    );
  }

  // 5th consecutive failure -> resource-exhausted (60s lock)
  await assert.rejects(
    () => svc.verifyClinicPin({ uid: "admin_uid_1", clinicId, pin: "000000" }),
    (err) => err.code === "resource-exhausted" && err.details?.retryAfterSeconds === 60
  );

  // Even the CORRECT PIN is rejected while locked!
  fakeNow += 30_000;
  await assert.rejects(
    () => svc.verifyClinicPin({ uid: "admin_uid_1", clinicId, pin: "987654" }),
    (err) => err.code === "resource-exhausted" && err.details?.retryAfterSeconds === 30
  );

  // After cooldown passes, the correct PIN succeeds and resets consecutiveFailures
  fakeNow += 31_000;
  const ok = await svc.verifyClinicPin({ uid: "admin_uid_1", clinicId, pin: "987654" });
  assert.equal(ok.user.id, created.user.id);

  const rateSnap = await db.collection("clinics").doc(clinicId).collection("pin_rate_limits").doc("admin_uid_1").get();
  assert.equal(rateSnap.get("consecutiveFailures"), 0);
  assert.equal(rateSnap.get("lockedUntil"), null);
});

test("legacy SHA-256 PINs automatically migrate to salted scrypt credentials and strip store_users.pinHash", async () => {
  const svc = createPinService({ db, FieldValue, Timestamp });
  const clinicId = "legacy_clinic";
  const clinicRef = db.collection("clinics").doc(clinicId);
  const now = Timestamp.now();

  await clinicRef.set({
    name: "Legacy Clinic",
    joinCode: "LEG123",
    ownerUid: "legacy_admin",
    memberUids: ["legacy_admin"],
    createdAt: now,
    updatedAt: now,
  });
  await clinicRef.collection("members").doc("legacy_admin").set({
    uid: "legacy_admin",
    role: "ADMIN",
    joinCode: "LEG123",
    joinedAt: now,
  });
  await clinicRef.collection("store_users").doc("legacy_user_1").set({
    name: "Legacy Admin",
    role: "ADMIN",
    pinHash: hashLegacySha256("654321"),
    active: true,
    clinicId,
    memberUids: ["legacy_admin"],
    createdByUid: "legacy_admin",
    inviteCode: "",
    inviteStatus: "ACCEPTED",
    acceptedByUid: "legacy_admin",
    createdAt: now,
    updatedAt: now,
  });

  // Duplicate PIN check respects un-migrated legacy SHA-256 PINs too
  await assert.rejects(
    () =>
      svc.createStoreUserWithPin({
        uid: "legacy_admin",
        clinicId,
        clinicName: "Legacy Clinic",
        name: "New Nurse",
        role: "STAFF",
        pin: "654321",
      }),
    (err) => err.code === "already-exists"
  );

  // Unlocking with the legacy PIN succeeds and transparently upgrades it
  const firstUnlock = await svc.verifyClinicPin({
    uid: "legacy_admin",
    clinicId,
    pin: "654321",
  });
  assert.equal(firstUnlock.user.id, "legacy_user_1");
  assert.equal(firstUnlock.migratedLegacyPin, true);

  const migratedUser = await clinicRef.collection("store_users").doc("legacy_user_1").get();
  const migratedCred = await clinicRef.collection("store_user_credentials").doc("legacy_user_1").get();
  assert.equal(migratedUser.get("pinHash"), undefined);
  assert.equal(migratedUser.get("pinMigrated"), true);
  assert.equal(migratedUser.get("pinSet"), true);
  assert.equal(migratedCred.exists, true);
  assert.equal(migratedCred.get("migratedFromLegacy"), true);
  assert.ok(String(migratedCred.get("pinHash")).startsWith("scrypt$"));

  // Subsequent unlock works directly via store_user_credentials
  const secondUnlock = await svc.verifyClinicPin({
    uid: "legacy_admin",
    clinicId,
    pin: "654321",
  });
  assert.equal(secondUnlock.migratedLegacyPin, false);
});

test("updateStoreUserWithPin rotates PIN securely, protects last Admin, revokes deactivated device, and cleanup deletes credentials", async () => {
  const svc = createPinService({ db, FieldValue, Timestamp });
  const created = await svc.createClinicWithPin({
    uid: "admin_uid_1",
    clinicName: "Clinic Update",
    adminName: "Admin One",
    adminPin: "112233",
  });
  const clinicId = created.clinic.id;

  await db.collection("clinics").doc(clinicId).collection("members").doc("nurse_uid_1").set({
    uid: "nurse_uid_1",
    role: "STAFF",
    joinCode: created.clinic.joinCode,
    joinedAt: Timestamp.now(),
  });
  await db.collection("user_clinics").doc("nurse_uid_1").collection("clinics").doc(clinicId).set({
    clinicId,
    joinedAt: Timestamp.now(),
  });
  await db.collection("clinics").doc(clinicId).update({
    memberUids: ["admin_uid_1", "nurse_uid_1"],
  });

  // Cannot demote or deactivate the sole active Admin
  await assert.rejects(
    () =>
      svc.updateStoreUserWithPin({
        uid: "admin_uid_1",
        clinicId,
        userId: created.user.id,
        name: "Admin One",
        role: "STAFF",
        newPin: "",
        active: true,
        inviteCode: "",
      }),
    (err) => err.code === "failed-precondition"
  );

  // Create nurse profile & link to nurse_uid_1
  const nurse = await svc.createStoreUserWithPin({
    uid: "admin_uid_1",
    clinicId,
    clinicName: "Clinic Update",
    name: "Nurse One",
    role: "STAFF",
    pin: "445566",
  });
  await db.collection("clinics").doc(clinicId).collection("store_users").doc(nurse.user.id).update({
    acceptedByUid: "nurse_uid_1",
    inviteStatus: "ACCEPTED",
  });

  // Rotate Nurse One's PIN to 778899
  await svc.updateStoreUserWithPin({
    uid: "admin_uid_1",
    clinicId,
    userId: nurse.user.id,
    name: "Nurse One Updated",
    role: "STAFF",
    newPin: "778899",
    active: true,
    inviteCode: nurse.user.inviteCode,
  });

  // Old PIN fails, new PIN succeeds
  await assert.rejects(
    () => svc.verifyClinicPin({ uid: "nurse_uid_1", clinicId, pin: "445566" }),
    (err) => err.code === "permission-denied"
  );
  const okNew = await svc.verifyClinicPin({ uid: "nurse_uid_1", clinicId, pin: "778899" });
  assert.equal(okNew.user.name, "Nurse One Updated");

  // Deactivate Nurse One -> revokes clinic member + user_clinics pointer
  await svc.updateStoreUserWithPin({
    uid: "admin_uid_1",
    clinicId,
    userId: nurse.user.id,
    name: "Nurse One Updated",
    role: "STAFF",
    newPin: null,
    active: false,
    inviteCode: nurse.user.inviteCode,
  });
  const revokedMember = await db.collection("clinics").doc(clinicId).collection("members").doc("nurse_uid_1").get();
  const revokedPtr = await db.collection("user_clinics").doc("nurse_uid_1").collection("clinics").doc(clinicId).get();
  assert.equal(revokedMember.exists, false);
  assert.equal(revokedPtr.exists, false);

  // Cleanup credentials deletes all credential + rate limit docs for the clinic
  const cleaned = await svc.cleanupClinicCredentials({ uid: "admin_uid_1", clinicId });
  assert.ok(cleaned.deletedCount >= 2);
});
