const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project"; // Firestore rules emulator project
const ADMIN_A = "admin_a_uid";
const ADMIN_B = "admin_b_uid";
const NURSE_A = "nurse_a_uid";
const NURSE_B = "nurse_b_uid";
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

test("Revoked clinic members cannot read records through stale memberUids arrays", async () => {
  const now = new Date(Date.now() - 1000);

  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    const clinic = db.collection("clinics").doc(CLINIC_A);

    // The clinic and historical documents deliberately retain NURSE_A in their
    // denormalized arrays, but the authoritative membership document is gone.
    await clinic.set({
      name: "Clinic A",
      joinCode: CODE_A,
      ownerUid: ADMIN_A,
      memberUids: [ADMIN_A, NURSE_A],
      createdAt: now,
      updatedAt: now,
    });
    await clinic.collection("members").doc(ADMIN_A).set({
      uid: ADMIN_A, role: "ADMIN", joinCode: CODE_A, joinedAt: now,
    });
    await clinic.collection("store_users").doc("staff_1").set({
      name: "Nurse A", role: "STAFF", pinHash: PIN_HASH_1, active: true,
      clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A], createdByUid: ADMIN_A,
      inviteCode: "", inviteStatus: "ACCEPTED", acceptedByUid: NURSE_A,
      createdAt: now, updatedAt: now,
    });
    await clinic.collection("inventory_items").doc("item_1").set({
      memberUids: [ADMIN_A, NURSE_A], clinicId: CLINIC_A,
    });
    await clinic.collection("stock_transactions").doc("tx_old").set({
      memberUids: [ADMIN_A, NURSE_A], clinicId: CLINIC_A,
    });
    // Even if a stale user_clinics discovery pointer remains, membership doc is authoritative.
    await db.collection("user_clinics").doc(NURSE_A).collection("clinics").doc(CLINIC_A).set({
      clinicId: CLINIC_A, joinedAt: now,
    });
  });

  const revokedDb = testEnv.authenticatedContext(NURSE_A).firestore();
  // User can read their own user_clinics pointer list, but cannot list /clinics directly
  // and cannot read the clinic document or any subcollections once members/{uid} is deleted.
  await assertSucceeds(revokedDb.collection("user_clinics").doc(NURSE_A).collection("clinics").get());
  await assertFails(revokedDb.collection("clinics").where("memberUids", "array-contains", NURSE_A).get());
  await assertFails(revokedDb.collection("clinics").doc(CLINIC_A).get());
  await assertFails(
    revokedDb.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("item_1").get()
  );
  await assertFails(
    revokedDb.collection("clinics").doc(CLINIC_A).collection("store_users")
      .where("memberUids", "array-contains", NURSE_A).get()
  );
  await assertFails(
    revokedDb.collection("clinics").doc(CLINIC_A).collection("stock_transactions")
      .where("memberUids", "array-contains", NURSE_A).get()
  );
  // Creating a forged user_clinics pointer without a clinics/{id}/members/{uid} doc fails.
  await assertFails(
    revokedDb.collection("user_clinics").doc(NURSE_A).collection("clinics").doc(CLINIC_A).set({
      clinicId: CLINIC_A, joinedAt: now,
    })
  );

  const adminDb = testEnv.authenticatedContext(ADMIN_A).firestore();
  await assertSucceeds(adminDb.collection("clinics").doc(CLINIC_A).get());
  await assertFails(adminDb.collection("user_clinics").doc(NURSE_A).collection("clinics").get());
  await assertSucceeds(
    adminDb.collection("clinics").doc(CLINIC_A).collection("store_users")
      .where("memberUids", "array-contains", ADMIN_A).get()
  );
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
    pinSet: true,
    pinMigrated: true,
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
  batchA.set(dbA.collection("user_clinics").doc(ADMIN_A).collection("clinics").doc(CLINIC_A), {
    clinicId: CLINIC_A,
    joinedAt: now,
  });
  await assertSucceeds(batchA.commit());
  await assertSucceeds(dbA.collection("user_clinics").doc(ADMIN_A).collection("clinics").get());

  const openingSeed = dbA.batch();
  openingSeed.set(dbA.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("8901234500012"), {
    itemCode: "8901234500012",
    name: "20G IV Cannula",
    category: "Consumables",
    unitOfMeasure: "Pieces",
    currentStock: 100,
    batchRevision: 0,
    lastStockOperationId: "seed-audit-1",
    reorderLevel: 20,
    batchNumber: "A1",
    expiryDate: "2028-01-01",
    clinicId: CLINIC_A,
    memberUids: [ADMIN_A],
    lastUpdated: now,
  });
  openingSeed.set(dbA.collection("clinics").doc(CLINIC_A).collection("inventory_audit_logs").doc("seed-audit-1"), {
    operationId: "seed-audit-1", operation: "OPENING_BALANCE", "batchIds": [],
    itemId: "8901234500012", itemCode: "8901234500012", itemName: "20G IV Cannula",
    batchMovements: [], itemStockBefore: 0, itemStockAfter: 100, quantityChanged: 100,
    oldValues: {}, newValues: {}, actorFirebaseUid: ADMIN_A, staffName: "Admin",
    staffUserId: "", staffRole: "ADMIN", reason: "Test opening balance",
    clinicId: CLINIC_A, memberUids: [ADMIN_A], timestamp: now,
  });
  await assertSucceeds(openingSeed.commit());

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
    pinSet: true,
    pinMigrated: true,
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
  acceptBatch.set(dbNurse.collection("user_clinics").doc(NURSE_A).collection("clinics").doc(CLINIC_A), {
    clinicId: CLINIC_A,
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

  // Nurse A can discover Clinic A via user_clinics and read own store_users doc, but NOT Clinic B
  await assertSucceeds(dbNurse.collection("user_clinics").doc(NURSE_A).collection("clinics").get());
  await assertSucceeds(
    dbNurse.collection("clinics").doc(CLINIC_A).collection("store_users").where("acceptedByUid", "==", NURSE_A).get()
  );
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
  await assertSucceeds(
    dbNurse.collection("clinics").doc(CLINIC_A).update({
      deleting: true,
      updatedAt: new Date(Date.now() - 300),
    })
  );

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
  finalBatch.delete(dbNurse.collection("user_clinics").doc(NURSE_A).collection("clinics").doc(CLINIC_A));
  finalBatch.delete(dbNurse.collection("clinics").doc(CLINIC_A).collection("members").doc(NURSE_A));
  finalBatch.delete(dbNurse.collection("clinics").doc(CLINIC_A));
  await assertSucceeds(finalBatch.commit());

  // Former member (ADMIN_A) can list/read and dismiss the deletion alert, while outsider (ADMIN_B) cannot
  await assertSucceeds(
    dbA.collection("clinic_alerts").where("recipientUids", "array-contains", ADMIN_A).get()
  );
  await assertFails(dbB.collection("clinic_alerts").doc("alert_clinic_a").get());
  await assertFails(dbB.collection("clinic_alerts").get());
  const emptyAlertsForB = await assertSucceeds(
    dbB.collection("clinic_alerts").where("recipientUids", "array-contains", ADMIN_B).get()
  );
  if (emptyAlertsForB.size !== 0) throw new Error("Outsider should see 0 alerts");
  await assertSucceeds(
    dbA.collection("clinic_alerts").doc("alert_clinic_a").update({
      dismissedByUids: [ADMIN_A],
    })
  );
});

test("Clinic A Admin CSV batch import (create + re-import update) succeeds; outsider fails", async () => {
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
  const dbB = testEnv.authenticatedContext(ADMIN_B).firestore();
  const importTime = new Date(Date.now() - 1000);

  // Import new items (matches app's per-item transaction flow, within Firestore's 20-lookup rule budget).
  for (let i = 0; i < 25; i++) {
    const batch = dbA.batch();
    const code = `SKU-00${i}`;
    const opId = `csv-import-${i}`;
    const qty = i === 0 ? 0 : i * 5;
    batch.set(dbA.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc(code), {
      itemCode: code, name: `Nursing Item ${i}`, category: "Consumables",
      unitOfMeasure: "Pieces", currentStock: qty, batchRevision: 0,
      lastStockOperationId: opId, reorderLevel: 10, batchNumber: `B-${i}`,
      expiryDate: "2028-12-20", clinicId: CLINIC_A, memberUids: [ADMIN_A], lastUpdated: importTime,
    });
    batch.set(dbA.collection("clinics").doc(CLINIC_A).collection("inventory_audit_logs").doc(opId), {
      operationId: opId, operation: "CSV_IMPORT", itemId: code, itemCode: code, "batchIds": [],
      itemName: `Nursing Item ${i}`, batchMovements: [], itemStockBefore: 0,
      itemStockAfter: qty, quantityChanged: qty, oldValues: {}, newValues: {},
      actorFirebaseUid: ADMIN_A, staffName: "CSV Import", staffUserId: "",
      staffRole: "", reason: "Test CSV import", clinicId: CLINIC_A,
      memberUids: [ADMIN_A], timestamp: importTime,
    });
    await assertSucceeds(batch.commit());
  }

  // Re-importing / changing stock on an existing item without an explicit stock operation is rejected.
  await assertFails(
    dbA.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("SKU-000").update({
      name: "Nursing Item 0 Updated",
      currentStock: 5,
      lastUpdated: new Date(Date.now() - 500),
    })
  );

  // Outsider (Admin B) cannot import into Clinic A
  await assertFails(
    dbB.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("ROGUE-1").set({
      itemCode: "ROGUE-1",
      name: "Unauthorized Item",
      category: "Consumables",
      unitOfMeasure: "Pieces",
      currentStock: 0,
      reorderLevel: 0,
      batchNumber: "",
      expiryDate: "",
      clinicId: CLINIC_A,
      memberUids: [ADMIN_B],
      lastUpdated: importTime,
    })
  );
});

test("Clinic member can record DISPOSED expired depletion and restock new batch; invalid type and outsider fail", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("clinics").doc(CLINIC_A).set({
      name: "Clinic A",
      joinCode: CODE_A,
      ownerUid: ADMIN_A,
      memberUids: [ADMIN_A, NURSE_A],
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("members").doc(ADMIN_A).set({
      uid: ADMIN_A,
      role: "ADMIN",
      joinCode: CODE_A,
      joinedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("members").doc(NURSE_A).set({
      uid: NURSE_A,
      role: "STAFF",
      joinCode: CODE_A,
      joinedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("store_users").doc("nurse_sara_doc").set({
      name: "Nurse Sara",
      role: "STAFF",
      pinHash: PIN_HASH_2,
      active: true,
      clinicId: CLINIC_A,
      memberUids: [ADMIN_A, NURSE_A],
      createdByUid: ADMIN_A,
      inviteCode: "",
      inviteStatus: "PENDING",
      acceptedByUid: "",
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("EXP-001").set({
      itemCode: "EXP-001",
      name: "Expired Sterile Gauze",
      category: "Dressing",
      unitOfMeasure: "Packs",
      currentStock: 12,
      batchRevision: 0,
      lastStockOperationId: "legacy-seed",
      reorderLevel: 5,
      batchNumber: "OLD-B1",
      expiryDate: "2024-01-01",
      clinicId: CLINIC_A,
      memberUids: [ADMIN_A, NURSE_A],
      lastUpdated: now,
    });
  });

  const dbNurse = testEnv.authenticatedContext(NURSE_A).firestore();
  const dbAdmin = testEnv.authenticatedContext(ADMIN_A).firestore();
  const dbOutsider = testEnv.authenticatedContext(ADMIN_B).firestore();
  const txTime = new Date(Date.now() - 1000);

  // Nurse depletes expired stock to 0 and writes a DISPOSED audit transaction with verified staffUserId
  const disposeBatch = dbNurse.batch();
  disposeBatch.update(dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("EXP-001"), {
    currentStock: 0,
    batchRevision: 1,
    lastStockOperationId: "tx_dispose_1",
    lastUpdated: txTime,
  });
  disposeBatch.set(dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_audit_logs").doc("tx_dispose_1"), {
    operationId: "tx_dispose_1", operation: "DISPOSAL", itemId: "EXP-001", "batchIds": [],
    itemCode: "EXP-001", itemName: "Expired Sterile Gauze", batchMovements: [],
    itemStockBefore: 12, itemStockAfter: 0, quantityChanged: -12, oldValues: {}, newValues: {},
    actorFirebaseUid: NURSE_A, staffName: "Nurse Sara", staffUserId: "nurse_sara_doc",
    staffRole: "STAFF", reason: "Expired stock", clinicId: CLINIC_A,
    memberUids: [ADMIN_A, NURSE_A], timestamp: txTime,
  });
  disposeBatch.set(dbNurse.collection("clinics").doc(CLINIC_A).collection("stock_transactions").doc("tx_dispose_1"), {
    auditOperationId: "tx_dispose_1",
    itemId: "EXP-001",
    itemCode: "EXP-001",
    itemName: "Expired Sterile Gauze",
    type: "DISPOSED",
    quantity: 12,
    staffName: "Nurse Sara",
    staffUserId: "nurse_sara_doc",
    staffRole: "STAFF",
    wardOrSupplier: "Biohazard bin",
    clinicId: CLINIC_A,
    memberUids: [ADMIN_A, NURSE_A],
    timestamp: txTime,
    notes: "Batch OLD-B1 · Exp 2024-01-01",
  });
  await assertSucceeds(disposeBatch.commit());

  // Nurse restocks a fresh batch with updated expiryDate (also valid from shared clinic tablet signed in as ADMIN_A)
  const restockTime = new Date(Date.now() - 500);
  const restockBatch = dbAdmin.batch();
  restockBatch.update(dbAdmin.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("EXP-001"), {
    currentStock: 30,
    batchRevision: 2,
    lastStockOperationId: "tx_restock_1",
    batchNumber: "NEW-B2",
    expiryDate: "2029-06-30",
    lastUpdated: restockTime,
  });
  restockBatch.set(dbAdmin.collection("clinics").doc(CLINIC_A).collection("inventory_audit_logs").doc("tx_restock_1"), {
    operationId: "tx_restock_1", operation: "STOCK_IN", itemId: "EXP-001", "batchIds": [],
    itemCode: "EXP-001", itemName: "Expired Sterile Gauze", batchMovements: [],
    itemStockBefore: 0, itemStockAfter: 30, quantityChanged: 30, oldValues: {}, newValues: {},
    actorFirebaseUid: ADMIN_A, staffName: "Nurse Sara", staffUserId: "nurse_sara_doc",
    staffRole: "STAFF", reason: "Restock", clinicId: CLINIC_A,
    memberUids: [ADMIN_A, NURSE_A], timestamp: restockTime,
  });
  restockBatch.set(dbAdmin.collection("clinics").doc(CLINIC_A).collection("stock_transactions").doc("tx_restock_1"), {
    auditOperationId: "tx_restock_1",
    itemId: "EXP-001",
    itemCode: "EXP-001",
    itemName: "Expired Sterile Gauze",
    type: "IN",
    quantity: 30,
    staffName: "Nurse Sara",
    staffUserId: "nurse_sara_doc",
    staffRole: "STAFF",
    wardOrSupplier: "MedSupply Co",
    clinicId: CLINIC_A,
    memberUids: [ADMIN_A, NURSE_A],
    timestamp: restockTime,
    notes: "",
  });
  await assertSucceeds(restockBatch.commit());

  // Spoofing staffRole against store_users record must fail
  const spoofBatch = dbNurse.batch();
  spoofBatch.update(dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("EXP-001"), {
    currentStock: 29,
    batchRevision: 3,
    lastStockOperationId: "tx_spoof_1",
    lastUpdated: restockTime,
  });
  spoofBatch.set(dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_audit_logs").doc("tx_spoof_1"), {
    operationId: "tx_spoof_1", operation: "STOCK_OUT", itemId: "EXP-001", "batchIds": [],
    itemCode: "EXP-001", itemName: "Expired Sterile Gauze", batchMovements: [],
    itemStockBefore: 30, itemStockAfter: 29, quantityChanged: -1, oldValues: {}, newValues: {},
    actorFirebaseUid: NURSE_A, staffName: "Nurse Sara", staffUserId: "nurse_sara_doc",
    staffRole: "ADMIN", reason: "Spoofed role", clinicId: CLINIC_A,
    memberUids: [ADMIN_A, NURSE_A], timestamp: restockTime,
  });
  await assertFails(spoofBatch.commit());

  // Invalid transaction type must fail
  await assertFails(
    dbNurse.collection("clinics").doc(CLINIC_A).collection("stock_transactions").doc("tx_bad_type").set({
      itemId: "EXP-001",
      itemCode: "EXP-001",
      itemName: "Expired Sterile Gauze",
      type: "WRITEOFF",
      quantity: 1,
      staffName: "Nurse Sara",
      staffUserId: "nurse_sara_doc",
      staffRole: "STAFF",
      wardOrSupplier: "Biohazard bin",
      clinicId: CLINIC_A,
      memberUids: [ADMIN_A, NURSE_A],
      timestamp: restockTime,
      notes: "",
    })
  );

  // Outsider cannot record DISPOSED transaction in Clinic A
  await assertFails(
    dbOutsider.collection("clinics").doc(CLINIC_A).collection("stock_transactions").doc("tx_rogue_dispose").set({
      itemId: "EXP-001",
      itemCode: "EXP-001",
      itemName: "Expired Sterile Gauze",
      type: "DISPOSED",
      quantity: 1,
      staffName: "Outsider",
      staffUserId: "",
      staffRole: "",
      wardOrSupplier: "Destroyed",
      clinicId: CLINIC_A,
      memberUids: [ADMIN_B],
      timestamp: restockTime,
      notes: "",
    })
  );
});

test("Items support separate itemCode and editable product barcode while remaining backward-compatible with legacy items", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("clinics").doc(CLINIC_A).set({
      name: "Clinic A",
      joinCode: CODE_A,
      ownerUid: ADMIN_A,
      memberUids: [ADMIN_A, NURSE_A],
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("members").doc(ADMIN_A).set({
      uid: ADMIN_A,
      role: "ADMIN",
      joinCode: CODE_A,
      joinedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("members").doc(NURSE_A).set({
      uid: NURSE_A,
      role: "STAFF",
      joinCode: CODE_A,
      joinedAt: now,
    });
    // Legacy item without barcode field
    await db.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("CS-LEGACY-1").set({
      itemCode: "CS-LEGACY-1",
      name: "Legacy Syringe 5ml",
      category: "Consumables",
      unitOfMeasure: "Pieces",
      currentStock: 50,
      reorderLevel: 10,
      batchNumber: "L1",
      expiryDate: "2028-05-01",
      clinicId: CLINIC_A,
      memberUids: [ADMIN_A, NURSE_A],
      lastUpdated: now,
    });
  });

  const dbNurse = testEnv.authenticatedContext(NURSE_A).firestore();
  const t1 = new Date(Date.now() - 1000);

  // Staff can create a new item only together with its opening-balance audit event.
  const createItemBatch = dbNurse.batch();
  createItemBatch.set(dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("CS-IV-001"), {
    itemCode: "CS-IV-001", barcode: "8901234500012", name: "20G IV Cannula",
    category: "Consumables", unitOfMeasure: "Pieces", currentStock: 100,
    batchRevision: 0, lastStockOperationId: "create-cs-iv-001",
    reorderLevel: 20, batchNumber: "B1", expiryDate: "2028-12-20",
    clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A], lastUpdated: t1,
  });
  createItemBatch.set(dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_audit_logs").doc("create-cs-iv-001"), {
    operationId: "create-cs-iv-001", operation: "OPENING_BALANCE", "batchIds": [],
    itemId: "CS-IV-001", itemCode: "CS-IV-001", itemName: "20G IV Cannula",
    batchMovements: [], itemStockBefore: 0, itemStockAfter: 100, quantityChanged: 100,
    oldValues: {}, newValues: {}, actorFirebaseUid: NURSE_A, staffName: "Nurse",
    staffUserId: "", staffRole: "STAFF", reason: "Opening stock",
    clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A], timestamp: t1,
  });
  await assertSucceeds(createItemBatch.commit());

  // A direct stock change without a matching atomic audit event is rejected.
  await assertFails(
    dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("CS-LEGACY-1").update({
      currentStock: 45,
      lastUpdated: t1,
    })
  );

  // Staff can link a product barcode onto an existing legacy item without changing itemCode
  await assertSucceeds(
    dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("CS-LEGACY-1").update({
      barcode: "4006381333931",
      memberUids: [ADMIN_A, NURSE_A],
      lastUpdated: new Date(Date.now() - 500),
    })
  );

  // Oversized barcode (> 128 chars) must be rejected
  await assertFails(
    dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("CS-LEGACY-1").update({
      barcode: "9".repeat(129),
      lastUpdated: new Date(Date.now() - 200),
    })
  );

  // Clinic Admin can mark an item discontinued and reactivate it; non-admin Staff cannot change discontinued
  const dbAdmin = testEnv.authenticatedContext(ADMIN_A).firestore();
  await assertFails(
    dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("CS-LEGACY-1").update({
      discontinued: true,
      lastUpdated: new Date(Date.now() - 100),
    })
  );
  await assertSucceeds(
    dbAdmin.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("CS-LEGACY-1").update({
      discontinued: true,
      lastUpdated: new Date(Date.now() - 100),
    })
  );
  await assertSucceeds(
    dbAdmin.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("CS-LEGACY-1").update({
      discontinued: false,
      lastUpdated: new Date(Date.now() - 50),
    })
  );
});

test("Stock and batch changes require an atomic audit event; audit and batch history are immutable", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("clinics").doc(CLINIC_A).set({
      name: "Clinic A", joinCode: CODE_A, ownerUid: ADMIN_A,
      memberUids: [ADMIN_A, NURSE_A], createdAt: now, updatedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("members").doc(NURSE_A).set({
      uid: NURSE_A, role: "STAFF", joinCode: CODE_A, joinedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("members").doc(ADMIN_A).set({
      uid: ADMIN_A, role: "ADMIN", joinCode: CODE_A, joinedAt: now,
    });
  });

  const dbNurse = testEnv.authenticatedContext(NURSE_A).firestore();
  const dbAdmin = testEnv.authenticatedContext(ADMIN_A).firestore();
  const dbOutsider = testEnv.authenticatedContext(ADMIN_B).firestore();
  const clinic = dbNurse.collection("clinics").doc(CLINIC_A);
  const itemRef = clinic.collection("inventory_items").doc("CS-PARA-500");
  const batchRef = clinic.collection("inventory_batches").doc("batch_1");
  const auditRef = clinic.collection("inventory_audit_logs");

  // Item + batch + opening audit must be committed together.
  const createBatch = dbNurse.batch();
  createBatch.set(itemRef, {
    itemCode: "CS-PARA-500", barcode: "1234567890123", name: "Paracetamol 500mg",
    brand: "MedCare", description: "Oral analgesic", packageSize: "20 Tablets",
    category: "Consumables", unitOfMeasure: "Tablets", currentStock: 200,
    batchRevision: 0, lastStockOperationId: "create_op_1", reorderLevel: 40,
    batchNumber: "B2026-001", mfgDate: "2026-10-12", expiryDate: "2028-10-12",
    discontinued: false, clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A], lastUpdated: now,
  });
  createBatch.set(batchRef, {
    itemId: "CS-PARA-500", itemCode: "CS-PARA-500", batchNumber: "B2026-001",
    mfgDate: "2026-10-12", expiryDate: "2028-10-12", bestBeforeDate: "",
    quantity: 200, dateReceived: "2026-12-09", lastOperationId: "create_op_1",
    clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A], createdAt: now, lastUpdated: now,
  });
  createBatch.set(auditRef.doc("create_op_1"), {
    operationId: "create_op_1", operation: "OPENING_BALANCE", "batchIds": ["batch_1"],
    itemId: "CS-PARA-500", itemCode: "CS-PARA-500", itemName: "Paracetamol 500mg",
    batchMovements: [{ batchId: "batch_1", batchNumber: "B2026-001", quantityBefore: 0, quantityAfter: 200, quantityChanged: 200 }],
    itemStockBefore: 0, itemStockAfter: 200, quantityChanged: 200,
    oldValues: {}, newValues: {}, actorFirebaseUid: NURSE_A, staffName: "Nurse",
    staffUserId: "", staffRole: "STAFF", reason: "Opening stock",
    clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A], timestamp: now,
  });
  await assertSucceeds(createBatch.commit());

  // A stock OUT movement updates item + batch and creates the immutable audit record atomically.
  const outTime = new Date(Date.now() - 1000);
  const outBatch = dbNurse.batch();
  outBatch.update(itemRef, {
    currentStock: 180, batchRevision: 1, lastStockOperationId: "out_op_1", lastUpdated: outTime,
  });
  outBatch.update(batchRef, {
    quantity: 180, lastOperationId: "out_op_1", lastUpdated: outTime,
  });
  outBatch.set(auditRef.doc("out_op_1"), {
    operationId: "out_op_1", operation: "STOCK_OUT", "batchIds": ["batch_1"],
    itemId: "CS-PARA-500", itemCode: "CS-PARA-500", itemName: "Paracetamol 500mg",
    batchMovements: [{ batchId: "batch_1", batchNumber: "B2026-001", quantityBefore: 200, quantityAfter: 180, quantityChanged: -20 }],
    itemStockBefore: 200, itemStockAfter: 180, quantityChanged: -20,
    oldValues: {}, newValues: {}, actorFirebaseUid: NURSE_A, staffName: "Nurse",
    staffUserId: "", staffRole: "STAFF", reason: "Ward issue",
    clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A], timestamp: outTime,
  });
  await assertSucceeds(outBatch.commit());

  // Reusing an old audit ID cannot authorize a second stock movement.
  const replayBatch = dbNurse.batch();
  replayBatch.update(itemRef, {
    currentStock: 170, batchRevision: 2, lastStockOperationId: "out_op_1", lastUpdated: new Date(),
  });
  replayBatch.update(batchRef, { quantity: 170, lastOperationId: "out_op_1", lastUpdated: new Date() });
  await assertFails(replayBatch.commit());

  // Direct stock or batch quantity edits without an audit event are rejected.
  await assertFails(itemRef.update({ currentStock: 170, lastUpdated: new Date() }));
  await assertFails(batchRef.update({ quantity: 170, lastUpdated: new Date() }));

  // Audit records cannot be changed or deleted by staff or clinic admins.
  await assertFails(auditRef.doc("out_op_1").update({ reason: "Changed" }));
  await assertFails(auditRef.doc("out_op_1").delete());
  await assertFails(dbAdmin.collection("clinics").doc(CLINIC_A).collection("inventory_audit_logs").doc("out_op_1").delete());

  // Batch deletion is blocked during normal clinic use, including for admins.
  await assertFails(batchRef.delete());
  await assertFails(dbAdmin.collection("clinics").doc(CLINIC_A).collection("inventory_batches").doc("batch_1").delete());

  // Only a clinic admin can enter the clinic teardown state to remove old records.
  await assertFails(clinic.update({ deleting: true, updatedAt: new Date(Date.now() - 500) }));
  await assertSucceeds(
    dbAdmin.collection("clinics").doc(CLINIC_A).update({ deleting: true, updatedAt: new Date(Date.now() - 500) })
  );
  await assertSucceeds(dbAdmin.collection("clinics").doc(CLINIC_A).collection("inventory_batches").doc("batch_1").delete());
  await assertSucceeds(dbAdmin.collection("clinics").doc(CLINIC_A).collection("inventory_audit_logs").doc("out_op_1").delete());

  // Outsiders cannot read the clinic's batch or audit records.
  await assertFails(dbOutsider.collection("clinics").doc(CLINIC_A).collection("inventory_batches").doc("batch_1").get());
  await assertFails(dbOutsider.collection("clinics").doc(CLINIC_A).collection("inventory_audit_logs").doc("out_op_1").get());
});

test("Supply departments support blank phone/email, normalized IDs, safe store linking, and admin-only delete", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("clinics").doc(CLINIC_A).set({
      name: "Clinic A", joinCode: CODE_A, ownerUid: ADMIN_A,
      memberUids: [ADMIN_A, NURSE_A], createdAt: now, updatedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("members").doc(ADMIN_A).set({
      uid: ADMIN_A, role: "ADMIN", joinCode: CODE_A, joinedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("members").doc(NURSE_A).set({
      uid: NURSE_A, role: "STAFF", joinCode: CODE_A, joinedAt: now,
    });
    await db.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("CS-IV-001").set({
      itemCode: "CS-IV-001", name: "20G IV Cannula", category: "Consumables",
      unitOfMeasure: "Pieces", currentStock: 10, reorderLevel: 20, batchNumber: "B1",
      expiryDate: "2028-12-20", clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A], lastUpdated: now,
    });
  });

  const dbNurse = testEnv.authenticatedContext(NURSE_A).firestore();
  const dbAdmin = testEnv.authenticatedContext(ADMIN_A).firestore();
  const dbOutsider = testEnv.authenticatedContext(ADMIN_B).firestore();
  const storeRef = dbNurse.collection("clinics").doc(CLINIC_A).collection("supply_departments").doc("store2");

  // Staff member can create a store even with blank phone & email.
  await assertSucceeds(storeRef.set({
    name: "Store 2",
    normalizedKey: "store2",
    responsiblePerson: "Ahmed",
    contactNumber: "",
    email: "",
    clinicId: CLINIC_A,
    memberUids: [ADMIN_A, NURSE_A],
    createdAt: now,
    updatedAt: now,
  }));

  // Creating with mismatched normalizedKey vs document ID is rejected.
  await assertFails(
    dbNurse.collection("clinics").doc(CLINIC_A).collection("supply_departments").doc("store2_dup").set({
      name: "Store 2",
      normalizedKey: "store2",
      responsiblePerson: "",
      contactNumber: "",
      email: "",
      clinicId: CLINIC_A,
      memberUids: [ADMIN_A, NURSE_A],
      createdAt: now,
      updatedAt: now,
    })
  );

  // Staff can link an existing item to Store 2 and set optional maxQuantity without changing stock, paired with an ITEM_UPDATED audit log.
  const t1 = new Date(Date.now() - 1000);
  const linkBatch = dbNurse.batch();
  linkBatch.update(dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("CS-IV-001"), {
    supplyDepartmentId: "store2",
    supplyDepartmentName: "Store 2",
    maxQuantity: 100,
    lastUpdated: t1,
  });
  linkBatch.set(dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_audit_logs").doc("link_store_1"), {
    operationId: "link_store_1", operation: "ITEM_UPDATED", itemId: "CS-IV-001", "batchIds": [],
    itemCode: "CS-IV-001", itemName: "20G IV Cannula", batchMovements: [],
    itemStockBefore: 10, itemStockAfter: 10, quantityChanged: 0,
    oldValues: { supplyDepartmentName: "", maxQuantity: 0 }, newValues: { supplyDepartmentName: "Store 2", maxQuantity: 100 },
    actorFirebaseUid: NURSE_A, staffName: "Nurse", staffUserId: "", staffRole: "",
    reason: "Supply store updated via CSV import", clinicId: CLINIC_A,
    memberUids: [ADMIN_A, NURSE_A], timestamp: t1,
  });
  await assertSucceeds(linkBatch.commit());

  // Negative maxQuantity must be rejected by rules.
  await assertFails(
    dbNurse.collection("clinics").doc(CLINIC_A).collection("inventory_items").doc("CS-IV-001").update({
      maxQuantity: -1,
      lastUpdated: t1,
    })
  );

  // Outsider cannot read supply_departments; Staff cannot delete; Admin can delete.
  await assertFails(dbOutsider.collection("clinics").doc(CLINIC_A).collection("supply_departments").doc("store2").get());
  await assertFails(storeRef.delete());
  await assertSucceeds(dbAdmin.collection("clinics").doc(CLINIC_A).collection("supply_departments").doc("store2").delete());
});

test("Role matrix isolates Admin/peer PIN hashes and blocks Staff role impersonation & Admin-only mutations", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const clinic = db.collection("clinics").doc(CLINIC_A);
    await clinic.set({
      name: "Clinic A",
      joinCode: CODE_A,
      ownerUid: ADMIN_A,
      memberUids: [ADMIN_A, NURSE_A, NURSE_B],
      createdAt: now,
      updatedAt: now,
    });
    await clinic.collection("members").doc(ADMIN_A).set({
      uid: ADMIN_A, role: "ADMIN", joinCode: CODE_A, joinedAt: now,
    });
    await clinic.collection("members").doc(NURSE_A).set({
      uid: NURSE_A, role: "STAFF", joinCode: CODE_A, joinedAt: now,
    });
    await clinic.collection("members").doc(NURSE_B).set({
      uid: NURSE_B, role: "STAFF", joinCode: CODE_A, joinedAt: now,
    });
    await clinic.collection("store_users").doc("admin_doc").set({
      name: "Head Nurse", role: "ADMIN", pinHash: PIN_HASH_1, active: true,
      clinicId: CLINIC_A, memberUids: [ADMIN_A], createdByUid: ADMIN_A,
      inviteCode: "", inviteStatus: "ACCEPTED", acceptedByUid: ADMIN_A,
      createdAt: now, updatedAt: now,
    });
    await clinic.collection("store_users").doc("nurse_a_doc").set({
      name: "Nurse A", role: "STAFF", pinHash: PIN_HASH_2, active: true,
      clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A], createdByUid: ADMIN_A,
      inviteCode: "NRSA12", inviteStatus: "ACCEPTED", acceptedByUid: NURSE_A,
      createdAt: now, updatedAt: now,
    });
    await clinic.collection("store_users").doc("nurse_b_doc").set({
      name: "Nurse B", role: "STAFF", pinHash: "c".repeat(64), active: true,
      clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_B], createdByUid: ADMIN_A,
      inviteCode: "NRSB34", inviteStatus: "ACCEPTED", acceptedByUid: NURSE_B,
      createdAt: now, updatedAt: now,
    });
    await clinic.collection("store_users").doc("shared_staff_doc").set({
      name: "Floor Nurse", role: "STAFF", pinHash: "d".repeat(64), active: true,
      clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A, NURSE_B], createdByUid: ADMIN_A,
      inviteCode: "FLR567", inviteStatus: "PENDING", acceptedByUid: "",
      createdAt: now, updatedAt: now,
    });
    await clinic.collection("inventory_items").doc("ITEM-1").set({
      itemCode: "ITEM-1", name: "Gloves M", category: "PPE",
      unitOfMeasure: "Boxes", currentStock: 50, batchRevision: 0,
      lastStockOperationId: "seed-op", reorderLevel: 10, batchNumber: "B1",
      expiryDate: "2028-10-01", clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A, NURSE_B],
      lastUpdated: now,
    });
  });

  const dbAdmin = testEnv.authenticatedContext(ADMIN_A).firestore();
  const dbNurseA = testEnv.authenticatedContext(NURSE_A).firestore();
  const clinicRefA = dbNurseA.collection("clinics").doc(CLINIC_A);
  const adminClinicRef = dbAdmin.collection("clinics").doc(CLINIC_A);

  // 1. Credential isolation on store_users:
  // Staff cannot read Admin doc or another Nurse's accepted doc, nor run unfiltered store_users queries.
  await assertFails(clinicRefA.collection("store_users").doc("admin_doc").get());
  await assertFails(clinicRefA.collection("store_users").doc("nurse_b_doc").get());
  await assertFails(clinicRefA.collection("store_users").get());
  await assertFails(clinicRefA.collection("store_users").where("acceptedByUid", "==", ADMIN_A).get());

  // Staff CAN read their own personal doc and shared unclaimed STAFF doc; Admin can read all.
  await assertSucceeds(clinicRefA.collection("store_users").doc("nurse_a_doc").get());
  await assertSucceeds(clinicRefA.collection("store_users").doc("shared_staff_doc").get());
  await assertSucceeds(
    clinicRefA.collection("store_users").where("acceptedByUid", "==", NURSE_A).get()
  );
  const nurseFallbackList = await assertSucceeds(
    clinicRefA.collection("store_users").where("memberUids", "array-contains", NURSE_A).get()
  );
  const visibleIds = nurseFallbackList.docs.map((d) => d.id);
  if (visibleIds.includes("admin_doc") || visibleIds.includes("nurse_b_doc")) {
    throw new Error(`Staff leaked protected store_users docs: ${visibleIds.join(",")}`);
  }
  await assertSucceeds(adminClinicRef.collection("store_users").get());

  // 2. Role & staffUserId integrity on stock_transactions / inventory_audit_logs:
  const t1 = new Date(Date.now() - 1000);
  // Staff cannot claim staffRole: "ADMIN" with blank staffUserId
  const spoofBlankAdmin = dbNurseA.batch();
  spoofBlankAdmin.update(clinicRefA.collection("inventory_items").doc("ITEM-1"), {
    currentStock: 49, batchRevision: 1, lastStockOperationId: "spoof_1", lastUpdated: t1,
  });
  spoofBlankAdmin.set(clinicRefA.collection("inventory_audit_logs").doc("spoof_1"), {
    operationId: "spoof_1", operation: "STOCK_OUT", itemId: "ITEM-1", itemCode: "ITEM-1",
    itemName: "Gloves M", batchIds: [], batchMovements: [], itemStockBefore: 50, itemStockAfter: 49,
    quantityChanged: -1, oldValues: {}, newValues: {}, actorFirebaseUid: NURSE_A,
    staffName: "Nurse A", staffUserId: "", staffRole: "ADMIN", reason: "Spoof blank admin",
    clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A, NURSE_B], timestamp: t1,
  });
  await assertFails(spoofBlankAdmin.commit());

  // Staff cannot impersonate Head Nurse (admin_doc) or Nurse B
  const spoofOtherStaff = dbNurseA.batch();
  spoofOtherStaff.update(clinicRefA.collection("inventory_items").doc("ITEM-1"), {
    currentStock: 49, batchRevision: 1, lastStockOperationId: "spoof_2", lastUpdated: t1,
  });
  spoofOtherStaff.set(clinicRefA.collection("inventory_audit_logs").doc("spoof_2"), {
    operationId: "spoof_2", operation: "STOCK_OUT", itemId: "ITEM-1", itemCode: "ITEM-1",
    itemName: "Gloves M", batchIds: [], batchMovements: [], itemStockBefore: 50, itemStockAfter: 49,
    quantityChanged: -1, oldValues: {}, newValues: {}, actorFirebaseUid: NURSE_A,
    staffName: "Head Nurse", staffUserId: "admin_doc", staffRole: "ADMIN", reason: "Impersonate admin",
    clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A, NURSE_B], timestamp: t1,
  });
  await assertFails(spoofOtherStaff.commit());

  // Staff cannot mismatch stock_transactions.staffRole vs inventory_audit_logs.staffRole
  const mismatchTxBatch = dbNurseA.batch();
  mismatchTxBatch.update(clinicRefA.collection("inventory_items").doc("ITEM-1"), {
    currentStock: 49, batchRevision: 1, lastStockOperationId: "spoof_3", lastUpdated: t1,
  });
  mismatchTxBatch.set(clinicRefA.collection("inventory_audit_logs").doc("spoof_3"), {
    operationId: "spoof_3", operation: "STOCK_OUT", itemId: "ITEM-1", itemCode: "ITEM-1",
    itemName: "Gloves M", batchIds: [], batchMovements: [], itemStockBefore: 50, itemStockAfter: 49,
    quantityChanged: -1, oldValues: {}, newValues: {}, actorFirebaseUid: NURSE_A,
    staffName: "Nurse A", staffUserId: "nurse_a_doc", staffRole: "STAFF", reason: "Valid audit",
    clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A, NURSE_B], timestamp: t1,
  });
  mismatchTxBatch.set(clinicRefA.collection("stock_transactions").doc("spoof_3"), {
    auditOperationId: "spoof_3", itemId: "ITEM-1", itemCode: "ITEM-1", itemName: "Gloves M",
    type: "OUT", quantity: 1, staffName: "Nurse A", staffUserId: "nurse_a_doc", staffRole: "ADMIN",
    wardOrSupplier: "Ward 1", clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A, NURSE_B],
    timestamp: t1, notes: "",
  });
  await assertFails(mismatchTxBatch.commit());

  // Valid Staff transaction under own profile succeeds
  const validStaffBatch = dbNurseA.batch();
  validStaffBatch.update(clinicRefA.collection("inventory_items").doc("ITEM-1"), {
    currentStock: 48, batchRevision: 1, lastStockOperationId: "staff_op_1", lastUpdated: t1,
  });
  validStaffBatch.set(clinicRefA.collection("inventory_audit_logs").doc("staff_op_1"), {
    operationId: "staff_op_1", operation: "STOCK_OUT", itemId: "ITEM-1", itemCode: "ITEM-1",
    itemName: "Gloves M", batchIds: [], batchMovements: [], itemStockBefore: 50, itemStockAfter: 48,
    quantityChanged: -2, oldValues: {}, newValues: {}, actorFirebaseUid: NURSE_A,
    staffName: "Nurse A", staffUserId: "nurse_a_doc", staffRole: "STAFF", reason: "Ward issue",
    clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A, NURSE_B], timestamp: t1,
  });
  validStaffBatch.set(clinicRefA.collection("stock_transactions").doc("staff_op_1"), {
    auditOperationId: "staff_op_1", itemId: "ITEM-1", itemCode: "ITEM-1", itemName: "Gloves M",
    type: "OUT", quantity: 2, staffName: "Nurse A", staffUserId: "nurse_a_doc", staffRole: "STAFF",
    wardOrSupplier: "Ward 1", clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A, NURSE_B],
    timestamp: t1, notes: "",
  });
  await assertSucceeds(validStaffBatch.commit());

  // 3. Admin-only mutations blocked for Staff:
  await assertFails(clinicRefA.collection("store_users").doc("new_user").set({
    name: "Rogue Staff", role: "ADMIN", pinHash: PIN_HASH_2, active: true,
    clinicId: CLINIC_A, memberUids: [NURSE_A], createdByUid: NURSE_A,
    inviteCode: "", inviteStatus: "PENDING", acceptedByUid: "",
    createdAt: t1, updatedAt: t1,
  }));
  await assertFails(clinicRefA.collection("store_users").doc("shared_staff_doc").update({
    role: "ADMIN", updatedAt: t1,
  }));
  await assertFails(clinicRefA.collection("store_users").doc("shared_staff_doc").delete());
  await assertFails(clinicRefA.collection("inventory_items").doc("ITEM-1").update({
    itemCode: "CHANGED-CODE", lastUpdated: t1,
  }));
});

test("Invite replay prevention, member revocation, and admin transfer with leave work securely", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const clinic = db.collection("clinics").doc(CLINIC_A);
    await clinic.set({
      name: "Clinic A", joinCode: CODE_A, ownerUid: ADMIN_A,
      memberUids: [ADMIN_A, NURSE_A], createdAt: now, updatedAt: now,
    });
    await clinic.collection("members").doc(ADMIN_A).set({
      uid: ADMIN_A, role: "ADMIN", joinCode: CODE_A, joinedAt: now,
    });
    await clinic.collection("members").doc(NURSE_A).set({
      uid: NURSE_A, role: "STAFF", joinCode: CODE_A, joinedAt: now,
    });
    await db.collection("user_clinics").doc(ADMIN_A).collection("clinics").doc(CLINIC_A).set({
      clinicId: CLINIC_A, joinedAt: now,
    });
    await db.collection("user_clinics").doc(NURSE_A).collection("clinics").doc(CLINIC_A).set({
      clinicId: CLINIC_A, joinedAt: now,
    });
    await clinic.collection("store_users").doc("admin_doc").set({
      name: "Admin A", role: "ADMIN", pinHash: PIN_HASH_1, active: true,
      clinicId: CLINIC_A, memberUids: [ADMIN_A], createdByUid: ADMIN_A,
      inviteCode: "", inviteStatus: "ACCEPTED", acceptedByUid: ADMIN_A,
      createdAt: now, updatedAt: now,
    });
    await clinic.collection("store_users").doc("nurse_a_doc").set({
      name: "Nurse A", role: "STAFF", pinHash: PIN_HASH_2, active: true,
      clinicId: CLINIC_A, memberUids: [ADMIN_A, NURSE_A], createdByUid: ADMIN_A,
      inviteCode: INVITE_CODE, inviteStatus: "ACCEPTED", acceptedByUid: NURSE_A,
      createdAt: now, updatedAt: now,
    });
    await db.collection("clinic_invites").doc(INVITE_CODE).set({
      inviteCode: INVITE_CODE, clinicId: CLINIC_A, clinicName: "Clinic A",
      storeUserId: "nurse_a_doc", staffName: "Nurse A", role: "STAFF",
      ownerUid: ADMIN_A, status: "ACCEPTED", acceptedByUid: NURSE_A,
      createdAt: now, updatedAt: now,
    });
  });

  const dbAdmin = testEnv.authenticatedContext(ADMIN_A).firestore();
  const dbNurseA = testEnv.authenticatedContext(NURSE_A).firestore();
  const dbNurseB = testEnv.authenticatedContext(NURSE_B).firestore();
  const t1 = new Date(Date.now() - 1000);

  // Another user (NURSE_B) cannot replay an ACCEPTED invite code
  const replayInviteBatch = dbNurseB.batch();
  replayInviteBatch.set(dbNurseB.collection("clinics").doc(CLINIC_A).collection("members").doc(NURSE_B), {
    uid: NURSE_B, role: "STAFF", joinCode: INVITE_CODE, joinedAt: t1,
  });
  replayInviteBatch.update(dbNurseB.collection("clinic_invites").doc(INVITE_CODE), {
    status: "ACCEPTED", acceptedByUid: NURSE_B, updatedAt: t1,
  });
  await assertFails(replayInviteBatch.commit());

  // Non-admin STAFF cannot create invites or delete clinic_invites
  await assertFails(
    dbNurseA.collection("clinic_invites").doc("FAKE9999").set({
      inviteCode: "FAKE9999", clinicId: CLINIC_A, clinicName: "Clinic A",
      storeUserId: "nurse_a_doc", staffName: "Rogue", role: "ADMIN",
      ownerUid: NURSE_A, status: "PENDING", acceptedByUid: "",
      createdAt: t1, updatedAt: t1,
    })
  );
  await assertFails(dbNurseA.collection("clinic_invites").doc(INVITE_CODE).delete());

  // Staff cannot revoke Admin or delete another member's membership
  await assertFails(dbNurseA.collection("clinics").doc(CLINIC_A).collection("members").doc(ADMIN_A).delete());

  // Admin revokes Nurse A (deactivates store_user + removes member + user_clinics + clinic.memberUids)
  const revokeBatch = dbAdmin.batch();
  revokeBatch.update(dbAdmin.collection("clinics").doc(CLINIC_A).collection("store_users").doc("nurse_a_doc"), {
    active: false, updatedAt: t1,
  });
  revokeBatch.update(dbAdmin.collection("clinics").doc(CLINIC_A), {
    memberUids: [ADMIN_A], updatedAt: t1,
  });
  revokeBatch.delete(dbAdmin.collection("clinics").doc(CLINIC_A).collection("members").doc(NURSE_A));
  revokeBatch.delete(dbAdmin.collection("user_clinics").doc(NURSE_A).collection("clinics").doc(CLINIC_A));
  await assertSucceeds(revokeBatch.commit());

  // Revoked Nurse A immediately loses all clinic visibility & access
  const nurseAClinics = await assertSucceeds(dbNurseA.collection("user_clinics").doc(NURSE_A).collection("clinics").get());
  if (nurseAClinics.size !== 0) throw new Error("Revoked user still has user_clinics pointer");
  await assertFails(dbNurseA.collection("clinics").doc(CLINIC_A).get());

  // Re-invite NURSE_B properly, then transfer Admin role to NURSE_B and leave clinic
  const codeB = "NRSB7788";
  const inviteBBatch = dbAdmin.batch();
  inviteBBatch.set(dbAdmin.collection("clinics").doc(CLINIC_A).collection("store_users").doc("nurse_b_doc"), {
    name: "Nurse B", role: "STAFF", pinSet: true, pinMigrated: true, active: true,
    clinicId: CLINIC_A, memberUids: [ADMIN_A], createdByUid: ADMIN_A,
    inviteCode: codeB, inviteStatus: "PENDING", acceptedByUid: "",
    createdAt: t1, updatedAt: t1,
  });
  inviteBBatch.set(dbAdmin.collection("clinic_invites").doc(codeB), {
    inviteCode: codeB, clinicId: CLINIC_A, clinicName: "Clinic A",
    storeUserId: "nurse_b_doc", staffName: "Nurse B", role: "STAFF",
    ownerUid: ADMIN_A, status: "PENDING", acceptedByUid: "",
    createdAt: t1, updatedAt: t1,
  });
  await assertSucceeds(inviteBBatch.commit());

  const t2 = new Date(Date.now() - 500);
  const acceptBBatch = dbNurseB.batch();
  acceptBBatch.set(dbNurseB.collection("clinics").doc(CLINIC_A).collection("members").doc(NURSE_B), {
    uid: NURSE_B, role: "STAFF", joinCode: codeB, joinedAt: t2,
  });
  acceptBBatch.set(dbNurseB.collection("user_clinics").doc(NURSE_B).collection("clinics").doc(CLINIC_A), {
    clinicId: CLINIC_A, joinedAt: t2,
  });
  acceptBBatch.update(dbNurseB.collection("clinic_invites").doc(codeB), {
    status: "ACCEPTED", acceptedByUid: NURSE_B, updatedAt: t2,
  });
  acceptBBatch.update(dbNurseB.collection("clinics").doc(CLINIC_A), {
    memberUids: [ADMIN_A, NURSE_B], updatedAt: t2,
  });
  acceptBBatch.update(dbNurseB.collection("clinics").doc(CLINIC_A).collection("store_users").doc("nurse_b_doc"), {
    memberUids: [ADMIN_A, NURSE_B], inviteStatus: "ACCEPTED", acceptedByUid: NURSE_B, updatedAt: t2,
  });
  await assertSucceeds(acceptBBatch.commit());

  // Admin A transfers Admin + ownership to Nurse B and leaves clinic (leaveClinicAfterTransfer = true)
  const t3 = new Date(Date.now() - 200);
  const transferLeaveBatch = dbAdmin.batch();
  transferLeaveBatch.update(dbAdmin.collection("clinic_invites").doc(codeB), {
    role: "ADMIN", updatedAt: t3,
  });
  transferLeaveBatch.update(dbAdmin.collection("clinics").doc(CLINIC_A).collection("members").doc(NURSE_B), {
    role: "ADMIN",
  });
  transferLeaveBatch.update(dbAdmin.collection("clinics").doc(CLINIC_A).collection("store_users").doc("nurse_b_doc"), {
    role: "ADMIN", memberUids: [NURSE_B], updatedAt: t3,
  });
  transferLeaveBatch.update(dbAdmin.collection("clinics").doc(CLINIC_A), {
    ownerUid: NURSE_B, memberUids: [NURSE_B], updatedAt: t3,
  });
  transferLeaveBatch.delete(dbAdmin.collection("clinics").doc(CLINIC_A).collection("members").doc(ADMIN_A));
  transferLeaveBatch.delete(dbAdmin.collection("user_clinics").doc(ADMIN_A).collection("clinics").doc(CLINIC_A));
  transferLeaveBatch.update(dbAdmin.collection("clinics").doc(CLINIC_A).collection("store_users").doc("admin_doc"), {
    role: "STAFF", active: false, memberUids: [NURSE_B], updatedAt: t3,
  });
  await assertSucceeds(transferLeaveBatch.commit());

  // Outgoing admin immediately loses clinic access; Nurse B has full Admin access.
  await assertFails(dbAdmin.collection("clinics").doc(CLINIC_A).get());
  await assertSucceeds(dbNurseB.collection("clinics").doc(CLINIC_A).get());
  await assertSucceeds(dbNurseB.collection("clinics").doc(CLINIC_A).collection("store_users").get());
});

test("Clients cannot read/write store_user_credentials or pin_rate_limits, or write pinHash on store_users", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const clinic = db.collection("clinics").doc(CLINIC_A);
    await clinic.set({
      name: "Clinic A",
      joinCode: CODE_A,
      ownerUid: ADMIN_A,
      memberUids: [ADMIN_A, NURSE_A],
      createdAt: now,
      updatedAt: now,
    });
    await clinic.collection("members").doc(ADMIN_A).set({
      uid: ADMIN_A, role: "ADMIN", joinCode: CODE_A, joinedAt: now,
    });
    await clinic.collection("members").doc(NURSE_A).set({
      uid: NURSE_A, role: "STAFF", joinCode: CODE_A, joinedAt: now,
    });
    await clinic.collection("store_users").doc("staff_migrated").set({
      name: "Nurse A",
      role: "STAFF",
      pinSet: true,
      pinMigrated: true,
      active: true,
      clinicId: CLINIC_A,
      memberUids: [ADMIN_A, NURSE_A],
      createdByUid: ADMIN_A,
      inviteCode: "",
      inviteStatus: "ACCEPTED",
      acceptedByUid: NURSE_A,
      createdAt: now,
      updatedAt: now,
    });
    await clinic.collection("store_users").doc("staff_legacy").set({
      name: "Legacy Nurse",
      role: "STAFF",
      pinHash: PIN_HASH_2,
      active: true,
      clinicId: CLINIC_A,
      memberUids: [ADMIN_A],
      createdByUid: ADMIN_A,
      inviteCode: INVITE_CODE,
      inviteStatus: "PENDING",
      acceptedByUid: "",
      createdAt: now,
      updatedAt: now,
    });
    await clinic.collection("store_user_credentials").doc("staff_migrated").set({
      userId: "staff_migrated",
      clinicId: CLINIC_A,
      pinHash: "scrypt$001122$334455",
      hashVersion: 2,
      failedAttempts: 0,
      lockedUntil: null,
      migratedFromLegacy: false,
      updatedAt: now,
    });
    await clinic.collection("pin_rate_limits").doc(NURSE_A).set({
      uid: NURSE_A,
      clinicId: CLINIC_A,
      consecutiveFailures: 3,
      lockedUntil: null,
      lastFailedAt: now,
    });
  });

  const dbAdmin = testEnv.authenticatedContext(ADMIN_A).firestore();
  const dbNurse = testEnv.authenticatedContext(NURSE_A).firestore();
  const dbOutsider = testEnv.authenticatedContext(ADMIN_B).firestore();
  const t1 = new Date(Date.now() - 1000);

  // Neither Admin, Staff, nor Outsider can get, list, or write store_user_credentials or pin_rate_limits.
  for (const ctxDb of [dbAdmin, dbNurse, dbOutsider]) {
    const clinicRef = ctxDb.collection("clinics").doc(CLINIC_A);
    await assertFails(clinicRef.collection("store_user_credentials").doc("staff_migrated").get());
    await assertFails(clinicRef.collection("store_user_credentials").get());
    await assertFails(clinicRef.collection("store_user_credentials").doc("new_cred").set({
      userId: "new_cred",
      clinicId: CLINIC_A,
      pinHash: "scrypt$aa$bb",
      hashVersion: 2,
    }));
    await assertFails(clinicRef.collection("store_user_credentials").doc("staff_migrated").delete());

    await assertFails(clinicRef.collection("pin_rate_limits").doc(NURSE_A).get());
    await assertFails(clinicRef.collection("pin_rate_limits").get());
    await assertFails(clinicRef.collection("pin_rate_limits").doc(NURSE_A).set({
      uid: NURSE_A,
      clinicId: CLINIC_A,
      consecutiveFailures: 0,
      lockedUntil: null,
    }));
    await assertFails(clinicRef.collection("pin_rate_limits").doc(NURSE_A).delete());
  }

  // Admin cannot create a store_users record containing pinHash directly from the client.
  await assertFails(
    dbAdmin.collection("clinics").doc(CLINIC_A).collection("store_users").doc("client_pinhash").set({
      name: "Client Hash",
      role: "STAFF",
      pinHash: PIN_HASH_1,
      active: true,
      clinicId: CLINIC_A,
      memberUids: [ADMIN_A],
      createdByUid: ADMIN_A,
      inviteCode: "",
      inviteStatus: "PENDING",
      acceptedByUid: "",
      createdAt: t1,
      updatedAt: t1,
    })
  );

  // Admin and Staff cannot modify pinHash, pinSet, or pinMigrated on store_users.
  await assertFails(
    dbAdmin.collection("clinics").doc(CLINIC_A).collection("store_users").doc("staff_migrated").update({
      pinHash: PIN_HASH_1,
      updatedAt: t1,
    })
  );
  await assertFails(
    dbAdmin.collection("clinics").doc(CLINIC_A).collection("store_users").doc("staff_migrated").update({
      pinSet: false,
      updatedAt: t1,
    })
  );
  await assertFails(
    dbAdmin.collection("clinics").doc(CLINIC_A).collection("store_users").doc("staff_legacy").update({
      pinHash: PIN_HASH_1,
      updatedAt: t1,
    })
  );

  // Admin can still update non-PIN profile fields on a legacy record without touching pinHash.
  await assertSucceeds(
    dbAdmin.collection("clinics").doc(CLINIC_A).collection("store_users").doc("staff_legacy").update({
      name: "Legacy Nurse Renamed",
      updatedAt: t1,
    })
  );
});

