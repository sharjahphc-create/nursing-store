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
- Open each existing clinic as an Admin on the updated APK to backfill `user_clinics` discovery pointers for multi-clinic staff, and verify Stock IN/OUT, invites, revocation, and forecasts on device.
- Optional Cloud Functions backend (outside Android-only build): move PIN verification off-client and mint Firebase Auth custom claims.

## 4. Key Decisions & Bugs
- Fixed broken `/clinics` `list` rule (`Null value error` on `isClinicMember`) using `/user_clinics/{uid}/clinics/{clinicId}` verified against `members/{uid}`.
- Fixed `store_users` `allow list` static evaluation and missing `members/{adminUid}` test seeds. Minor deprecation warning on `Modifier.menuAnchor()` in `AddEditItemScreen.kt`.

## 5. Build & Run
- `./gradlew assembleDebug`
- `./gradlew :app:testDebugUnitTest`
- `FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js`

## 6. Do Not Change
- Preserve `applicationId`/`namespace`, signing config/`debug.keystore*`, `firestore_database_id`, Google Sign-In gate, and Photo Picker.
