# HANDOVER.md — Nursing Store

## 1. App & Goal
Nursing Store (`com.nursestore.inventory`) is an Android clinic inventory app for nurses and clinic admins.
Its goal is fast, safe supply tracking with FEFO batch expiry control, Smart Product Scanning, and real-time sync.

## 2. Done & Working
- Google Sign-In, multi-clinic workspaces, and staff/admin PIN lock with role controls.
- Stock IN, OUT, and expired Disposal flows with FEFO `inventory_batches`, expiry/low-stock filters, and Discontinued status.
- Separate Central Store item code and editable product barcode matching/linking.
- Offline Smart Product Scanner (CameraX + ML Kit barcode/OCR, multi-stage scan, ambiguous-date confirmation, zero-permission Photo Picker) wired into Home, Add/Edit Item, and Stock IN.
- CSV import/export, admin stock alerts, deployed Firestore rules, and 14 passing Smart Scan unit tests.
- Project handover docs added (`HANDOVER.md`, `AGENTS.md`, `CLAUDE.md`, `handover_update.md`).

## 3. What's Next
- Real-device testing of Smart Scan OCR/barcode accuracy on physical medical packaging.
- Release minification: add Firestore model keep rules before enabling `isMinifyEnabled`.
- Additional clinic reporting or workflow refinements as needed.

## 4. Key Decisions
- **Screens:** Auth, Clinic Selector, PIN Lock, Home, History, Data, Users, Add/Edit Item, Transaction Sheet, Barcode Scanner, Smart Product Scanner, Scan Results.
- **Data:** Cloud Firestore (named DB in `strings.xml`) with clinic-scoped `items`, `inventory_batches`, `transactions`, `users`; MVVM (`InventoryViewModel`, `SmartScanViewModel`).
- **Libraries:** Kotlin, Jetpack Compose + Material 3, Navigation Compose, Firebase Auth/Firestore, Credential Manager, CameraX 1.4.2, ML Kit Barcode & Text Recognition.
- **Style:** Material 3 (`Palette` in `Theme.kt`/`Color.kt`), scrub-teal accent, neutral surfaces, 48dp targets, no gradients/emojis.

## 5. Build & Run
- Debug APK: `./gradlew assembleDebug` (CI: `.github/workflows/android.yml`, JDK 17, minSdk 26, targetSdk 34).
- Unit tests: `./gradlew :app:testDebugUnitTest`.
- Rules tests: `node --test firestore.test.js`.

## 6. Known Bugs & Do Not Change
- Minor warning: `Modifier.menuAnchor()` deprecation in `AddEditItemScreen.kt`.
- **Do not change:** `applicationId`/`namespace`, `signingConfigs`/`debug.keystore*`, Firestore DB ID, Google Sign-In gate, or zero-permission Photo Picker (never add storage permissions).
