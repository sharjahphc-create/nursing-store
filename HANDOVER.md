# HANDOVER.md — Nursing Store

## 1. App
Clinic inventory with FEFO batches, Smart Scan, audit history, forecasts, CSV, and Firestore sync.

## 2. Verified on Main
- Membership docs are the clinic access authority; per-user pointers support discovery.
- Staff reads are restricted; audit records enforce staff identity/role parity.
- Main verification reported emulator tests, Android unit tests, build, and rules deployment complete.

## 3. PIN Security Branch
Branch: `security/phase-1-pin-auth` (not merged, tested, or deployed).
- Firebase callables verify PINs, set/reset Admin-managed PINs, and migrate legacy hashes.
- New credentials use random salts and scrypt. Legacy SHA-256 hashes move server-side and upgrade after successful verification.
- Rate limit: five attempts per Google UID/clinic per 15 minutes, then 15-minute lockout.
- Android PIN entry uses asynchronous server verification; new PINs are set server-side.
- Rules reject client-written `pinHash` and deny client access to `store_user_credentials`.
- Stock audit events with staff identity require a server-issued PIN session (8-hour expiry), revoked on lock, clinic switch, PIN reset, disable, or role change. One active session per Google UID/clinic. App Check is deferred.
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
