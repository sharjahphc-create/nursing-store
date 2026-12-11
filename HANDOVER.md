# HANDOVER.md — Nursing Store

## 1. App & Goal
Clinic inventory app with FEFO batches, Smart Scan, audit history, forecasting, CSV workflows, and Cloud Firestore sync.

## 2. Done & Working
- Existing inventory, forecasting, Smart Scan, and CSV features retained.
- Security Phase 1 completed & deployed: `/clinics/{id}/members/{uid}` is sole access authority; `/user_clinics/{uid}/clinics/{clinicId}` handles clinic discovery (`clinics` root `list` disabled).
- `store_users` credentials isolated: Staff read only their own `acceptedByUid` profile or unclaimed `STAFF` profiles, never `ADMIN` or peer `pinHash`es.
- `inventory_audit_logs` & `stock_transactions` enforce `staffUserId`/`staffRole` parity (blocking Staff Admin-impersonation while keeping shared Admin-tablet logging).
- Verified: 10/10 `firestore.test.js` emulator tests pass, `:app:testDebugUnitTest` passes, `compile_applet` passes, rules deployed.

## 3. Next
- Complete PIN migration review and tests before merging. Do not deploy the branch's rules or migrate production credentials until the updated APK is released to all devices.
- Deployment order: deploy Functions; release updated APK; deploy strict rules; open each clinic as Admin to migrate legacy hashes; verify PIN login, invitations, revocation, stock movements, and audit attribution on devices.
- PIN security migration in progress on `security/phase-1-pin-auth`: callable server verification, scrypt credentials, per-Google-UID/clinic attempt limits, legacy-hash migration, and server-only credential collection.
- Custom Auth claims are intentionally not minted: current audit rules bind staff identity to the authenticated Google UID and authoritative staff profile; claims require a separate session/role redesign.

## 4. PIN Security Work on Branch (Not Yet Verified or Deployed)
- `functions/` contains callable PIN verification, Admin PIN setup/reset, legacy migration, scrypt hashing, and Node unit tests.
- Android PIN entry now calls Functions asynchronously; new staff PINs are set server-side. Legacy `pinHash` remains only as a deprecated deserialization field.
- Firestore rules reject `pinHash` in client-written staff profiles and deny all client access to `store_user_credentials`.
- Rate limit: five attempts per Google UID/clinic in a 15-minute window, then a 15-minute lockout. App Check enforcement remains off pending App Check rollout.
- Not yet run: `npm test` in `functions/`, Functions emulator integration, Android unit tests/build, or Firestore emulator suite against this branch.

## 5. Key Decisions & Bugs
- Fixed broken `/clinics` `list` rule (`Null value error` on `isClinicMember`) using `/user_clinics/{uid}/clinics/{clinicId}` verified against `members/{uid}`.
- Fixed `store_users` `allow list` static evaluation and missing `members/{adminUid}` test seeds. Minor deprecation warning on `Modifier.menuAnchor()` in `AddEditItemScreen.kt`.

## 6. Build & Run
- `./gradlew assembleDebug`
- `./gradlew :app:testDebugUnitTest`
- `FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js`
- `cd functions && npm install && npm test`

## 7. Do Not Change
- Preserve `applicationId`/`namespace`, signing config/`debug.keystore*`, `firestore_database_id`, Google Sign-In gate, and Photo Picker.
