# HANDOVER.md — Nursing Store

## 1. App
Clinic inventory app with FEFO batches, Smart Scan, audit history, forecasting, CSV workflows, and Cloud Firestore sync.

## 2. Verified on Main
- Membership documents are the sole clinic access authority; per-user clinic pointers support discovery.
- Staff profile reads are restricted; stock transactions and audit logs enforce staff identity/role parity.
- Main branch verification reported: 10/10 Firestore emulator tests, Android unit tests, and build passed; rules deployed.

## 3. PIN Security Branch
Branch: `security/phase-1-pin-auth` (not merged, tested, or deployed).
- Added Firebase callable functions for PIN verification, Admin PIN setup/reset, and legacy credential migration.
- New credentials use per-PIN random salts and scrypt. Legacy SHA-256 hashes are migrated server-side and upgraded after successful verification.
- Rate limit: five attempts per Google UID/clinic per 15-minute window, followed by a 15-minute lockout.
- Android PIN entry now verifies asynchronously through Functions. New staff PINs are set server-side.
- Firestore rules reject client-written `pinHash` fields and deny client access to `store_user_credentials`.
- App Check enforcement is not enabled yet. Auth custom claims are intentionally deferred; current audit rules bind staff identity to Google UID and the authoritative profile.
- Not yet run on this branch: Functions unit/emulator tests, Android build/unit tests, or Firestore emulator tests.

## 4. Required Rollout
1. Review and test this branch.
2. Deploy Functions.
3. Release the updated APK to all devices.
4. Deploy the strict Firestore rules.
5. Open each clinic as Admin to migrate legacy PIN hashes.
6. Verify PIN login, invitations, revocation, stock movements, and audit attribution on devices.
Do not migrate production credentials before the updated APK is installed on all devices.

## 5. Commands
- `./gradlew assembleDebug`
- `./gradlew :app:testDebugUnitTest`
- `FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js`
- `cd functions && npm install && npm test`

## 6. Preserve
Keep `applicationId`/`namespace`, signing config and `debug.keystore*`, `firestore_database_id`, Google Sign-In gate, and Photo Picker unchanged.
