"use strict";

const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { initializeApp, getApps } = require("firebase-admin/app");
const { getFirestore, FieldValue, Timestamp } = require("firebase-admin/firestore");
const { createPinService } = require("./pinService");

const DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID ||
  "ai-studio-android-nursings-de871f16-2555-4f99-afc1-3e317e94d0e1";

function getService() {
  const app = getApps().length ? getApps()[0] : initializeApp();
  const db = getFirestore(app, DATABASE_ID);
  return createPinService({ db, FieldValue, Timestamp });
}

function requireUid(request) {
  const uid = request.auth && request.auth.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Please sign in with Google to continue.");
  }
  return uid;
}

exports.verifyClinicPin = onCall({ region: "us-central1" }, async (request) => {
  const uid = requireUid(request);
  const data = request.data || {};
  return getService().verifyClinicPin({
    uid,
    clinicId: data.clinicId,
    pin: data.pin,
  });
});

exports.createClinicWithPin = onCall({ region: "us-central1" }, async (request) => {
  const uid = requireUid(request);
  const data = request.data || {};
  return getService().createClinicWithPin({
    uid,
    clinicName: data.clinicName,
    adminName: data.adminName,
    adminPin: data.adminPin,
  });
});

exports.createStoreUserWithPin = onCall({ region: "us-central1" }, async (request) => {
  const uid = requireUid(request);
  const data = request.data || {};
  return getService().createStoreUserWithPin({
    uid,
    clinicId: data.clinicId,
    clinicName: data.clinicName,
    name: data.name,
    role: data.role,
    pin: data.pin,
  });
});

exports.updateStoreUserWithPin = onCall({ region: "us-central1" }, async (request) => {
  const uid = requireUid(request);
  const data = request.data || {};
  return getService().updateStoreUserWithPin({
    uid,
    clinicId: data.clinicId,
    userId: data.userId,
    name: data.name,
    role: data.role,
    newPin: data.newPin,
    active: data.active,
    inviteCode: data.inviteCode,
  });
});

exports.cleanupClinicCredentials = onCall({ region: "us-central1" }, async (request) => {
  const uid = requireUid(request);
  const data = request.data || {};
  return getService().cleanupClinicCredentials({
    uid,
    clinicId: data.clinicId,
  });
});
