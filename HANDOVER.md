# HANDOVER.md — Nursing Store

## 1. App
Clinic inventory with FEFO, Smart Scan, audit, forecasts, CSV, and Firestore.

## 2. Verified on Main
- Membership docs authorize clinic access; per-user pointers support discovery.
- Staff reads restricted; audit records enforce identity/role parity.
- Main: emulator tests, Android tests/build, and rules deployment passed.

## 3. PIN Security Branch
Branch: `security/phase-1-pin-auth` (not merged, tested, or deployed).
- Functions verify PINs, set/reset PINs, and migrate legacy hashes.
- Random-salted scrypt for new PINs; legacy SHA-256 credentials upgrade after verification.
- Rate limit: five attempts per Google UID/clinic per 15 minutes, then 15-minute lockout.
- Android PIN entry uses server verification; new PINs are set server-side.
- Rules reject client `pinHash` writes and deny client access to `store_user_credentials`.
- Stock audit events require server PIN sessions (8h), revoked on lock, restart, clinic switch, PIN reset, disable, or role change. One session per Google UID/clinic.
- Google membership still grants Admin rights; never share Admin accounts. App Check is deferred.
- Branch Functions tests, Android build/unit tests, and Firestore emulator tests have not run.

## 4. Rollout Gates
1. Review/test branch; deploy Functions.
2. Release updated APK to all devices; pause clinic creation, invite acceptance, and staff profile/PIN changes.
3. Open each clinic as Admin; use Users & Invites → Migrate legacy PIN credentials.
4. Deploy strict Firestore rules; resume user management.
5. Verify PIN login, invites, revocation, stock movements, and audit attribution.
Never migrate before all devices run the updated APK.

## 5. Commands
- `./gradlew assembleDebug`
- `./gradlew :app:testDebugUnitTest`
- `FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js`
- `cd functions && npm install && npm test`

## 6. Preserve
Keep package/namespace, signing config, `debug.keystore*`, `firestore_database_id`, Google Sign-In gate, and Photo Picker unchanged.
