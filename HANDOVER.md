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
- Audit implementation in progress on branch `feature/immutable-stock-audit`: stock IN/OUT/disposal, opening balances, CSV-created items, and item detail edits now write structured `inventory_audit_logs` records atomically with their corresponding Firestore writes.
- Audit records capture authenticated Firebase UID, internal staff identity (validated against the clinic user record when supplied), item-level before/after balances, and structured batch-level quantity changes.
- Stock transaction documents reference the same fresh audit operation ID; Firestore Rules cross-check movement type, quantity delta, item before/after balance, and affected batch IDs.
- Firestore rules now require an associated audit event for item/batch creation and stock/batch quantity changes; audit log documents are append-only during normal clinic use; deletion is permitted only inside the explicit clinic-destruction cleanup workflow. `batchRevision` is now accepted by the item rules.
- Data screen includes recent audit entries and a detailed audit CSV export. CSV import is create-only and rejects existing item codes rather than silently overwriting stock.
- Rules tests have been updated for atomic audit writes, rejection of unaudited stock changes, and immutable audit records. Tests/build have not yet been run in this environment.
- Project handover docs added (`HANDOVER.md`, `AGENTS.md`, `CLAUDE.md`, `handover_update.md`).

## 3. What's Next
- Real-device testing of Smart Scan OCR/barcode accuracy on physical medical packaging.
- Release minification: add Firestore model keep rules before enabling `isMinifyEnabled`.
- Run Android build/unit tests and Firestore emulator rules tests for the audit branch; resolve any failures before merge.
- Deploy the new APK to all clinic devices before publishing the stricter Firestore rules; older app versions do not send audit operation IDs and will have stock writes rejected.
- Add structured audit coverage for discontinued-status changes and item/batch deletion workflows if these operations must be retained in the audit history.
- Real-device testing of concurrent stock movements, batch-level audit allocations, CSV import behavior, and audit CSV export.
- Additional clinic reporting or workflow refinements as needed.

## 4. Key Decisions
- **Screens:** Auth, Clinic Selector, PIN Lock, Home, History, Data, Users, Add/Edit Item, Transaction Sheet, Barcode Scanner, Smart Product Scanner, Scan Results.
- **Data:** Cloud Firestore (named DB in `strings.xml`) with clinic-scoped `inventory_items`, `inventory_batches`, `stock_transactions`, `inventory_audit_logs`, and `store_users`; MVVM (`InventoryViewModel`, `SmartScanViewModel`).
- **Libraries:** Kotlin, Jetpack Compose + Material 3, Navigation Compose, Firebase Auth/Firestore, Credential Manager, CameraX 1.4.2, ML Kit Barcode & Text Recognition.
- **Style:** Material 3 (`Palette` in `Theme.kt`/`Color.kt`), scrub-teal accent, neutral surfaces, 48dp targets, no gradients/emojis.

## 5. Build & Run
- Debug APK: `./gradlew assembleDebug` (CI: `.github/workflows/android.yml`, JDK 17, minSdk 26, targetSdk 34).
- Unit tests: `./gradlew :app:testDebugUnitTest`.
- Rules tests: `node --test firestore.test.js`.

## 6. Known Bugs & Do Not Change
- Minor warning: `Modifier.menuAnchor()` deprecation in `AddEditItemScreen.kt`.
- **Do not change:** `applicationId`/`namespace`, `signingConfigs`/`debug.keystore*`, Firestore DB ID, Google Sign-In gate, or zero-permission Photo Picker (never add storage permissions).
