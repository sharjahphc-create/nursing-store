# HANDOVER.md — Nursing Store

## 1. App
Clinic inventory app with FEFO batches, Smart Scan, audit history, forecasting, CSV, and Firestore sync.

## 2. Verified on Main
- Membership docs are the sole clinic access authority; per-user pointers support discovery.
- Staff profile reads are restricted; stock transactions and audit logs enforce staff identity/role parity.
- Main verification reported: Firestore emulator tests, Android unit tests, and build passed; rules deployed.

## 3. PIN Security Branch
Branch: `security/phase-1-pin-auth` (not merged, tested, or deployed).
- Added Firebase callables for PIN verification, Admin PIN setup/reset, and legacy migration.
- New credentials use random salts and scrypt. Legacy SHA-256 hashes migrate server-side and upgrade after successful verification.
- Rate limit: five attempts per Google UID/clinic per 15 minutes, then a 15-minute lockout.
- Android PIN entry now uses asynchronous server verification; new PINs are set server-side.
- Rules reject client-written `pinHash` and deny client access to `store_user_credentials`.
- Stock audit events with a staff identity require a server-issued PIN session (8-hour expiry); lock, clinic switch, PIN reset, disable, and role change revoke it. One active session per Google UID/clinic. App Check is deferred.
- Branch Functions tests, Android build/unit tests, and Firestore emulator tests have not yet run.

## 4. Rollout Gates
1. Review and test branch; deploy Functions.
2. Release updated APK to every device; pause clinic creation, invitation acceptance, and all staff profile/PIN changes during migration.
3. Open each clinic as Admin and use Users & Invites → Migrate legacy PIN credentials.
4. Deploy strict Firestore rules, then resume user management.
5. Verify PIN login, invites, revocation, stock movements, and audit attribution.
Never migrate before all devices run the updated APK.

## 5. Commands
- `./gradlew assembleDebug`
- `./gradlew :app:testDebugUnitTest`
- `FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js`
- `cd functions && npm install && npm test`

## 6. Preserve
Keep package/namespace, signing config and `debug.keystore*`, `firestore_database_id`, Google Sign-In gate, and Photo Picker unchanged.
