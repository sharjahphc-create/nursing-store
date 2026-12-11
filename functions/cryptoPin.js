"use strict";

const crypto = require("node:crypto");

const SCRYPT_PARAMS = {
  N: 16384,
  r: 8,
  p: 1,
};
const KEY_LEN = 32;
const SALT_LEN = 16;

function scryptAsync(pin, salt, keylen = KEY_LEN, options = SCRYPT_PARAMS) {
  return new Promise((resolve, reject) => {
    crypto.scrypt(pin, salt, keylen, options, (err, derivedKey) => {
      if (err) reject(err);
      else resolve(derivedKey);
    });
  });
}

function isValidPin(pin) {
  return typeof pin === "string" && /^\d{6}$/.test(pin.trim());
}

function isValidId(id) {
  return typeof id === "string" && id.length >= 1 && id.length <= 128 && /^[a-zA-Z0-9_-]+$/.test(id);
}

async function hashPinScrypt(pin) {
  const clean = String(pin || "").trim();
  if (!isValidPin(clean)) {
    throw new Error("PIN must be exactly 6 digits.");
  }
  const salt = crypto.randomBytes(SALT_LEN);
  const derived = await scryptAsync(clean, salt, KEY_LEN, SCRYPT_PARAMS);
  return `scrypt$${salt.toString("hex")}$${derived.toString("hex")}`;
}

async function verifyPinScrypt(pin, storedHash) {
  const clean = String(pin || "").trim();
  if (!isValidPin(clean) || typeof storedHash !== "string") {
    return false;
  }
  const parts = storedHash.split("$");
  if (parts.length !== 3 || parts[0] !== "scrypt") {
    return false;
  }
  const saltHex = parts[1];
  const expectedHex = parts[2];
  if (!/^[0-9a-f]+$/i.test(saltHex) || !/^[0-9a-f]+$/i.test(expectedHex)) {
    return false;
  }
  const salt = Buffer.from(saltHex, "hex");
  const expected = Buffer.from(expectedHex, "hex");
  if (salt.length === 0 || expected.length !== KEY_LEN) {
    return false;
  }
  const derived = await scryptAsync(clean, salt, KEY_LEN, SCRYPT_PARAMS);
  return crypto.timingSafeEqual(derived, expected);
}

function hashLegacySha256(pin) {
  return crypto.createHash("sha256").update(String(pin || "").trim(), "utf8").digest("hex");
}

function verifyLegacySha256(pin, storedSha256) {
  const clean = String(pin || "").trim();
  if (!isValidPin(clean) || typeof storedSha256 !== "string") {
    return false;
  }
  const normalized = storedSha256.trim().toLowerCase();
  if (!/^[0-9a-f]{64}$/.test(normalized)) {
    return false;
  }
  const actual = Buffer.from(hashLegacySha256(clean), "hex");
  const expected = Buffer.from(normalized, "hex");
  return actual.length === expected.length && crypto.timingSafeEqual(actual, expected);
}

async function verifyPinAgainstCredentialOrLegacy(pin, credentialDocData, legacyUserDocData) {
  if (credentialDocData && typeof credentialDocData.pinHash === "string" && credentialDocData.pinHash.startsWith("scrypt$")) {
    const matched = await verifyPinScrypt(pin, credentialDocData.pinHash);
    return { matched, needsMigration: false };
  }
  if (legacyUserDocData && typeof legacyUserDocData.pinHash === "string" && legacyUserDocData.pinHash.length > 0) {
    const matched = verifyLegacySha256(pin, legacyUserDocData.pinHash);
    return { matched, needsMigration: matched };
  }
  return { matched: false, needsMigration: false };
}

module.exports = {
  isValidPin,
  isValidId,
  hashPinScrypt,
  verifyPinScrypt,
  hashLegacySha256,
  verifyLegacySha256,
  verifyPinAgainstCredentialOrLegacy,
};
