# HANDOVER.md — Nursing Store

## 1. App & Goal
Nursing Store (`com.nursestore.inventory`) is a clinic inventory app for nurses and clinic admins.
It provides FEFO batch expiry control, Smart Product Scanning, immutable audit logs, and real-time Firestore sync.

## 2. Done & Working
- Google Sign-In, multi-clinic workspaces, and staff/admin PIN lock with role controls.
- Stock IN, OUT, and expired Disposal flows with FEFO `inventory_batches` and Discontinued status.
- Offline Smart Product Scanner (CameraX + ML Kit barcode/OCR, ambiguous-date confirmation, Photo Picker) in Add/Edit Item and Stock IN.
- Immutable `inventory_audit_logs` written atomically with item creation, CSV import (create-only), detail edits, and stock/batch moves; Data screen audit preview and CSV export.
- Fixed `FirestoreRepository.recordTransaction` (`cleanMfg` typo + batch date persistence), updated `firestore.rules` (audit + shared-tablet PIN validation) and `firebase-blueprint.json`, and deployed rules.
- Passing: `./gradlew :app:testDebugUnitTest`, `compile_applet`, and 6/6 `firestore.test.js` emulator tests.

## 3. What's Next
- Install this updated APK on **all clinic devices** (deployed rules reject older builds missing `auditOperationId`/`lastStockOperationId`).
- Physical-device testing of Smart Scan OCR, concurrent stock moves, CSV import, and audit export.
- Add Firestore model keep rules before enabling `isMinifyEnabled`.

## 4. Key Decisions
- **Screens:** Auth, Clinic Selector, PIN Lock, Home, History, Data, Users, Add/Edit Item, Transaction Sheet, Barcode Scanner, Smart Product Scanner, Scan Results.
- **Data:** Named Firestore DB (`strings.xml`); clinic-scoped `inventory_items`, `inventory_batches`, `stock_transactions`, `inventory_audit_logs`, `store_users`; MVVM (`InventoryViewModel`, `SmartScanViewModel`).
- **Libraries/Style:** Jetpack Compose M3 (`Palette` in `Theme.kt`/`Color.kt`), Credential Manager, CameraX 1.4.2, ML Kit, no gradients/emojis.

## 5. Build & Run
- `./gradlew assembleDebug` | `./gradlew :app:testDebugUnitTest` | `FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js`.

## 6. Known Bugs & Do Not Change
- Deprecation warning: `Modifier.menuAnchor()` in `AddEditItemScreen.kt`.
- **Do not change:** `applicationId`/`namespace`, `signingConfigs`/`debug.keystore*`, Firestore DB ID, Google Sign-In gate, or zero-permission Photo Picker.
