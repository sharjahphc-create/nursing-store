# HANDOVER.md — Nursing Store (`security/phase-1-pin-auth`, 2026-12-11)

## 1. App & Goal
Clinic medical supply inventory app (FEFO batches, Smart Scan, forecasting, CSV workflows, Cloud Firestore sync) with zero-client-secret server-verified staff PIN authentication.

## 2. Done & Working
- **Cloud Functions (`functions/`)**: Added `cryptoPin.js` (`scrypt` salted hashes, constant-time checks, legacy SHA-256 verification), `pinService.js`, `index.js` (v2 callables targeting named database `ai-studio-android-nursings-...`), and `functions/test/pinAuth.test.js`.
- **Credential isolation & rules**: Stored PIN hashes in server-only `store_user_credentials` and lockouts in `pin_rate_limits` (`allow read, write: if false;` in `firestore.rules`); blocked client `pinHash`/`pinSet`/`pinMigrated` writes on `store_users`; updated `firebase.json`, `.gitignore`, `firebase-blueprint.json`, `firestore.test.js`.
- **Server verification & migration**: `verifyClinicPin` enforces clinic membership, role scoping (`ADMIN` all active profiles; `STAFF` own/unclaimed `STAFF`), escalating lockouts (`5 -> 60s`, `10 -> 300s`, `15+ -> 900s`), and transparent SHA-256 -> `scrypt` upgrade.
- **Android client**: Added `firebase-functions` (`app/build.gradle.kts`), removed `pinHash`/`hashPin()` (`DataModels.kt`, `UsersScreen.kt`), routed create/update/verify/delete-cleanup via Cloud Functions (`FirestoreRepository.kt`, `InventoryViewModel.kt`), and updated `PinLockScreen.kt` for async loading/lockout states.
- **Verified locally**: `6/6` `pinAuth.test.js` emulator tests pass, `11/11` `firestore.test.js` rules tests pass, `:app:testDebugUnitTest` passes, `compile_applet` passes.

## 3. Next
- Commit these files into `security/phase-1-pin-auth` (no `.git` folder exists in this workspace).
- Deploy backend and rules together (`firebase deploy --only functions,firestore:rules`) before distributing the new APK; live rules remain unchanged so the current APK stays working.
- Test on device: clinic creation, invite/PIN creation, valid/legacy PIN unlock, and 5-attempt lockout.

## 4. Key Decisions & Bugs
- Kept legacy `store_users.pinHash` read/non-PIN-update compatibility in `firestore.rules` until profiles auto-migrate on first login. Pre-existing deprecation warnings remain (`AddEditItemScreen.kt`, `build.gradle.kts`, `UsersScreen.kt`).

## 5. Build & Run
- `firebase emulators:exec --only firestore --project demo-no-project "FIRESTORE_EMULATOR_HOST=127.0.0.1:8085 node --test functions/test/pinAuth.test.js && FIRESTORE_EMULATOR_HOST=127.0.0.1:8085 node --test firestore.test.js"`
- `./gradlew :app:testDebugUnitTest` · `./gradlew assembleDebug`

## 6. Do Not Change
- Preserve `applicationId`/`namespace`, signing config/`debug.keystore*`, `firestore_database_id`, Google Sign-In gate, and Photo Picker.
