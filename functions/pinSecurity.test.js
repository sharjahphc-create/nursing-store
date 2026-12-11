const test = require("node:test");
const assert = require("node:assert/strict");
const { isValidPin, legacySha256, safeEqualHex, hashPin, verifyCredential } = require("./pinSecurity");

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
