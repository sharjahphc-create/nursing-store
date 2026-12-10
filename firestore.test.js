const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_A = "admin_a_uid";
const ADMIN_B = "admin_b_uid";
const NURSE_A = "nurse_a_uid";
const CLINIC_A = "clinic_a";
const CLINIC_B = "clinic_b";
const CODE_A = "CLINICA1";
const CODE_B = "CLINICB2";
const INVITE_CODE = "SARA4821";
const PIN_HASH_1 = "a".repeat(64);
const PIN_HASH_2 = "b".repeat(64);

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: { rules, host: emulatorHost, port: emulatorPort },
  });
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Clinic A Admin and Clinic B Admin have isolated clinics, items, and PIN users", async () => {
  const now = new Date(Date.now() - 1000);
  const dbA = testEnv.authenticatedContext(ADMIN_A).firestore();
  const dbB = testEnv.authenticatedContext(ADMIN_B).firestore();

  const batchA = dbA.batch();
  batchA.set(dbA.collection("clinics").doc(CLINIC_A), {
    name: "Clinic A",
    joinCode: CODE_A,
    ownerUid: ADMIN_A,
    memberUids: [ADMIN_A],
    createdAt: now,
    updatedAt: now,
  });
  batchA.set(dbA.collection("clinic_codes").doc(CODE_A), {
    clinicId: CLINIC_A,
    clinicName: "Clinic A",
    ownerUid: ADMIN_A,
    createdAt: now,
  });
  batchA.set(dbA.collection("clinics").doc(CLINIC_A).collection("members").doc(ADMIN_A), {
    uid: ADMIN_A,
    role: "ADMIN",
    joinCode: CODE_A,
    joinedAt: now,
  });
  batchA.set(dbA.collection("clinics").doc(CLINIC_A).collection("store_users").doc("admin_a_pin"), {
    name: "Admin A",
    role: "ADMIN",
    pinHash: PIN_HASH_1,
    active: true,
    clinicId: CLINIC_A,
    memberUids: [ADMIN_A],
    createdByUid: ADMIN_A,
    inviteCode: "",
    inviteStatus: "ACCEPTED",
    acceptedByUid: ADMIN_A,
    createdAt: now,
    updatedAt: now,
  });
  await assertSucceeds(batchA.commit());

  await assertSucceeds(
    dbA.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("8901234500012").set({
      itemCode: "8901234500012",
      name: "20G IV Cannula",
      category: "Consumables",
      unitOfMeasure: "Pieces",
      currentStock: 100,
      reorderLevel: 20,
      batchNumber: "A1",
      expiryDate: "2028-01-01",
      clinicId: CLINIC_A,
      memberUids: [ADMIN_A],
      lastUpdated: now,
    })
  );

  await assertFails(dbB.collection("clinics").doc(CLINIC_A).get());
  await assertFails(
    dbB.collection("clinics").doc(CLINIC_A).collection("inventory_items").where("memberUids", "array-contains", ADMIN_B).get()
  );
  await assertFails(
    dbB.collection("clinics").doc(CLINIC_A).collection("store_users").doc("rogue").set({
      name: "Rogue",
      role: "ADMIN",
      pinHash: PIN_HASH_2,
      active: true,
      clinicId: CLINIC_A,
      memberUids: [ADMIN_B],
      createdByUid: ADMIN_B,
      inviteCode: "",
      inviteStatus: "PENDING",
      acceptedByUid: "",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Clinic A Admin issues user invite code and Nurse accepts it to join Clinic A", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("clinics").doc(CLINIC_A).set({
      name: "Clinic A",
      joinCode: CODE_A,
      ownerUid: ADMIN_A,
      memberUids: [ADMIN_A],
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("members").doc(ADMIN_A).set({
      uid: ADMIN_A,
      role: "ADMIN",
      joinCode: CODE_A,
      joinedAt: now,
    });
  });

  const dbA = testEnv.authenticatedContext(ADMIN_A).firestore();
  const createBatch = dbA.batch();
  createBatch.set(dbA.collection("clinics").doc(CLINIC_A).collection("store_users").doc("nurse_sara_doc"), {
    name: "Nurse Sara",
    role: "STAFF",
    pinHash: PIN_HASH_2,
    active: true,
    clinicId: CLINIC_A,
    memberUids: [ADMIN_A],
    createdByUid: ADMIN_A,
    inviteCode: INVITE_CODE,
    inviteStatus: "PENDING",
    acceptedByUid: "",
    createdAt: new Date(Date.now() - 2000),
    updatedAt: new Date(Date.now() - 2000),
  });
  createBatch.set(dbA.collection("clinic_invites").doc(INVITE_CODE), {
    inviteCode: INVITE_CODE,
    clinicId: CLINIC_A,
    clinicName: "Clinic A",
    storeUserId: "nurse_sara_doc",
    staffName: "Nurse Sara",
    role: "STAFF",
    ownerUid: ADMIN_A,
    status: "PENDING",
    acceptedByUid: "",
    createdAt: new Date(Date.now() - 2000),
    updatedAt: new Date(Date.now() - 2000),
  });
  await assertSucceeds(createBatch.commit());

  const dbNurse = testEnv.authenticatedContext(NURSE_A).firestore();
  const inv = await assertSucceeds(dbNurse.collection("clinic_invites").doc(INVITE_CODE).get());
  const acceptTime = new Date(Date.now() - 1000);

  const acceptBatch = dbNurse.batch();
  acceptBatch.set(dbNurse.collection("clinics").doc(inv.data().clinicId).collection("members").doc(NURSE_A), {
    uid: NURSE_A,
    role: inv.data().role,
    joinCode: INVITE_CODE,
    joinedAt: acceptTime,
  });
  acceptBatch.update(dbNurse.collection("clinic_invites").doc(INVITE_CODE), {
    status: "ACCEPTED",
    acceptedByUid: NURSE_A,
    updatedAt: acceptTime,
  });
  acceptBatch.update(dbNurse.collection("clinics").doc(CLINIC_A), {
    memberUids: [ADMIN_A, NURSE_A],
    updatedAt: acceptTime,
  });
  acceptBatch.update(dbNurse.collection("clinics").doc(CLINIC_A).collection("store_users").doc("nurse_sara_doc"), {
    memberUids: [ADMIN_A, NURSE_A],
    inviteStatus: "ACCEPTED",
    acceptedByUid: NURSE_A,
    updatedAt: acceptTime,
  });
  await assertSucceeds(acceptBatch.commit());

  // Nurse A now has access to Clinic A store_users, but NOT Clinic B
  await assertSucceeds(
    dbNurse.collection("clinics").doc(CLINIC_A).collection("store_users").where("memberUids", "array-contains", NURSE_A).get()
  );
  await assertFails(dbNurse.collection("clinics").doc(CLINIC_B).get());

  // Nurse A and Admin B cannot delete Clinic A
  await assertFails(dbNurse.collection("clinics").doc(CLINIC_A).delete());
  const dbB = testEnv.authenticatedContext(ADMIN_B).firestore();
  await assertFails(dbB.collection("clinics").doc(CLINIC_A).delete());

  // Admin A transfers Admin role & ownership to Nurse A and steps down to Staff
  const handoverBatch = dbA.batch();
  handoverBatch.update(dbA.collection("clinics").doc(CLINIC_A), {
    ownerUid: NURSE_A,
    updatedAt: new Date(Date.now() - 500),
  });
  handoverBatch.update(dbA.collection("clinics").doc(CLINIC_A).collection("members").doc(NURSE_A), {
    role: "ADMIN",
  });
  handoverBatch.update(dbA.collection("clinics").doc(CLINIC_A).collection("members").doc(ADMIN_A), {
    role: "STAFF",
  });
  handoverBatch.update(dbA.collection("clinics").doc(CLINIC_A).collection("store_users").doc("nurse_sara_doc"), {
    role: "ADMIN",
    updatedAt: new Date(Date.now() - 500),
  });
  await assertSucceeds(handoverBatch.commit());

  // Nurse A is now Admin and can clean up / delete Clinic A, while former Admin A cannot
  await assertFails(dbA.collection("clinics").doc(CLINIC_A).delete());

  const cleanupBatch = dbNurse.batch();
  cleanupBatch.delete(dbNurse.collection("clinic_invites").doc(INVITE_CODE));
  cleanupBatch.delete(dbNurse.collection("clinics").doc(CLINIC_A).collection("store_users").doc("nurse_sara_doc"));
  cleanupBatch.delete(dbNurse.collection("clinics").doc(CLINIC_A).collection("members").doc(ADMIN_A));
  await assertSucceeds(cleanupBatch.commit());

  const finalBatch = dbNurse.batch();
  finalBatch.set(dbNurse.collection("clinic_alerts").doc("alert_clinic_a"), {
    type: "CLINIC_DELETED",
    clinicId: CLINIC_A,
    clinicName: "Clinic A",
    actorUid: NURSE_A,
    actorName: "Nurse Sara",
    actorEmail: "sara@clinic.org",
    itemCount: 5,
    recipientUids: [ADMIN_A, NURSE_A],
    dismissedByUids: [],
    createdAt: new Date(Date.now() - 200),
  });
  finalBatch.delete(dbNurse.collection("clinics").doc(CLINIC_A).collection("members").doc(NURSE_A));
  finalBatch.delete(dbNurse.collection("clinics").doc(CLINIC_A));
  await assertSucceeds(finalBatch.commit());

  // Former member (ADMIN_A) can list/read and dismiss the deletion alert, while outsider (ADMIN_B) cannot
  await assertSucceeds(
    dbA.collection("clinic_alerts").where("recipientUids", "array-contains", ADMIN_A).get()
  );
  await assertFails(dbB.collection("clinic_alerts").doc("alert_clinic_a").get());
  await assertFails(
    dbB.collection("clinic_alerts").where("recipientUids", "array-contains", ADMIN_B).get()
  );
  await assertSucceeds(
    dbA.collection("clinic_alerts").doc("alert_clinic_a").update({
      dismissedByUids: [ADMIN_A],
    })
  );
});
