const test = require("node:test");
const assert = require("node:assert/strict");
const { isValidPin, legacySha256, safeEqualHex, hashPin, verifyCredential, selectEligibleStaffProfiles } = require("./pinSecurity");

test("accepts only six numeric PIN digits", () => {
  assert.equal(isValidPin("012345"), true);
  assert.equal(isValidPin("12345"), false);
  assert.equal(isValidPin("1234567"), false);
  assert.equal(isValidPin("12a456"), false);
  assert.equal(isValidPin(123456), false);
});

test("legacy SHA-256 comparison is constant-time and validates hex input", () => {
  assert.equal(safeEqualHex(legacySha256("123456"), legacySha256("123456")), true);
  assert.equal(safeEqualHex(legacySha256("123456"), legacySha256("654321")), false);
  assert.equal(safeEqualHex("not-a-hash", legacySha256("123456")), false);
});

test("new credentials use unique salts and verify only the correct PIN", async () => {
  const first = await hashPin("012345");
  const second = await hashPin("012345");
  assert.equal(first.algorithm, "scrypt");
  assert.notEqual(first.salt, second.salt);
  assert.equal(await verifyCredential("012345", first), true);
  assert.equal(await verifyCredential("654321", first), false);
});

test("legacy credentials verify for transparent upgrade", async () => {
  const legacy = { algorithm: "legacy-sha256", legacySha256: legacySha256("123456") };
  assert.equal(await verifyCredential("123456", legacy), true);
  assert.equal(await verifyCredential("999999", legacy), false);
});

test("Admin can select active profiles while Staff are restricted to their personal profile", () => {
  const profiles = [
    { id: "admin", role: "ADMIN", active: true, acceptedByUid: "admin_uid" },
    { id: "mine", role: "STAFF", active: true, acceptedByUid: "nurse_uid" },
    { id: "other", role: "STAFF", active: true, acceptedByUid: "other_uid" },
    { id: "pending", role: "STAFF", active: true, acceptedByUid: "" },
    { id: "pending_admin", role: "ADMIN", active: true, acceptedByUid: "" },
  ];
  assert.deepEqual(
    selectEligibleStaffProfiles(profiles, "admin_uid", true).map((p) => p.id),
    ["admin", "mine", "other", "pending", "pending_admin"],
  );
  assert.deepEqual(
    selectEligibleStaffProfiles(profiles, "nurse_uid", false).map((p) => p.id),
    ["mine"],
  );
});

test("an inactive personal profile blocks fallback to an unclaimed shared PIN profile", () => {
  const profiles = [
    { id: "mine", role: "STAFF", active: false, acceptedByUid: "nurse_uid" },
    { id: "pending", role: "STAFF", active: true, acceptedByUid: "" },
  ];
  assert.deepEqual(selectEligibleStaffProfiles(profiles, "nurse_uid", false), []);
});

test("Staff without a personal profile can use only unclaimed active STAFF profiles", () => {
  const profiles = [
    { id: "pending", role: "STAFF", active: true, acceptedByUid: "" },
    { id: "pending_inactive", role: "STAFF", active: false, acceptedByUid: "" },
    { id: "pending_admin", role: "ADMIN", active: true, acceptedByUid: "" },
    { id: "other", role: "STAFF", active: true, acceptedByUid: "other_uid" },
  ];
  assert.deepEqual(
    selectEligibleStaffProfiles(profiles, "nurse_uid", false).map((p) => p.id),
    ["pending"],
  );
});
