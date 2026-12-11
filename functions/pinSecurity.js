const crypto = require("node:crypto");
const { promisify } = require("node:util");

const scryptAsync = promisify(crypto.scrypt);
const SCRYPT_OPTIONS = { N: 16384, r: 8, p: 1, maxmem: 64 * 1024 * 1024 };
const KEY_LENGTH = 64;

function isValidPin(pin) {
  return typeof pin === "string" && /^[0-9]{6}$/.test(pin);
}

function legacySha256(pin) {
  return crypto.createHash("sha256").update(pin, "utf8").digest("hex");
}

function safeEqualHex(left, right) {
  if (typeof left !== "string" || typeof right !== "string" ||
      !/^[a-f0-9]{64}$/i.test(left) || !/^[a-f0-9]{64}$/i.test(right)) {
    return false;
  }
  return crypto.timingSafeEqual(Buffer.from(left, "hex"), Buffer.from(right, "hex"));
}

async function hashPin(pin) {
  if (!isValidPin(pin)) throw new Error("PIN must contain exactly six digits.");
  const salt = crypto.randomBytes(16);
  const derived = await scryptAsync(pin, salt, KEY_LENGTH, SCRYPT_OPTIONS);
  return {
    algorithm: "scrypt",
    salt: salt.toString("base64"),
    hash: Buffer.from(derived).toString("base64"),
    params: { N: SCRYPT_OPTIONS.N, r: SCRYPT_OPTIONS.r, p: SCRYPT_OPTIONS.p, keyLength: KEY_LENGTH },
    updatedAt: new Date(),
  };
}

async function verifyCredential(pin, credential) {
  if (!isValidPin(pin) || !credential || typeof credential !== "object") return false;
  if (credential.algorithm === "legacy-sha256") {
    return safeEqualHex(legacySha256(pin), credential.legacySha256);
  }
  if (credential.algorithm !== "scrypt" ||
      typeof credential.salt !== "string" || typeof credential.hash !== "string") return false;
  try {
    const salt = Buffer.from(credential.salt, "base64");
    const expected = Buffer.from(credential.hash, "base64");
    if (salt.length !== 16 || expected.length !== KEY_LENGTH) return false;
    const actual = Buffer.from(await scryptAsync(pin, salt, KEY_LENGTH, SCRYPT_OPTIONS));
    return crypto.timingSafeEqual(actual, expected);
  } catch {
    return false;
  }
}

function selectEligibleStaffProfiles(profiles, uid, isClinicAdmin) {
  const active = profiles.filter((profile) => profile.active === true);
  if (isClinicAdmin) return active;
  const personalProfiles = profiles.filter((profile) => profile.acceptedByUid === uid);
  if (personalProfiles.length > 0) {
    return personalProfiles.filter((profile) => profile.active === true);
  }
  return active.filter((profile) => profile.acceptedByUid === "" && profile.role === "STAFF");
}

module.exports = {
  isValidPin, legacySha256, safeEqualHex, hashPin, verifyCredential, selectEligibleStaffProfiles,
};
