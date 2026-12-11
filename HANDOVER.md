# HANDOVER.md — Nursing Store

## 1. App
Clinic inventory app with FEFO batches, Smart Scan, audit history, forecasting, CSV workflows, and Firestore sync.

## 2. Verified on Main
- Membership documents are the sole clinic access authority; per-user pointers support clinic discovery.
- Staff profile reads are restricted; stock transactions and audit logs enforce staff identity/role parity.
- Main verification reported: Firestore emulator tests, Android unit tests, and build passed; rules deployed.

## 3. PIN Security Branch
Branch: `security/phase-1-pin-auth` (not merged, tested, or deployed).
- Added Firebase callables for PIN verification, Admin PIN setup/reset, and legacy migration.
- New credentials use random salts and scrypt. Legacy SHA-256 hashes migrate server-side and upgrade after successful verification.
- Rate limit: five attempts per Google UID/clinic per 15 minutes, then a 15-minute lockout.
- Android PIN entry now uses asynchronous server verification; new PINs are set server-side.
- Rules reject client-written `pinHash` and deny client access to `store_user_credentials`.
- App Check enforcement and Auth custom claims are deferred. Existing audit rules bind staff identity to Google UID and staff profile.
- Branch tests/builds have not yet run.

## 4. Rollout Gates
1. Review and test branch.
2. Deploy Functions and release updated APK to all devices.
3. Deploy strict Firestore rules.
4. Open each clinic as Admin to migrate legacy hashes.
5. Verify PIN login, invites, revocation, stock movements, and audit attribution.
Do not migrate production credentials before all devices have the updated APK.

## 5. Commands
- `./gradlew assembleDebug`
- `./gradlew :app:testDebugUnitTest`
- `FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js`
- `cd functions && npm install && npm test`

## 6. Preserve
Keep package/namespace, signing config and `debug.keystore*`, `firestore_database_id`, Google Sign-In gate, and Photo Picker unchanged.
