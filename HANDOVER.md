# HANDOVER.md — Nursing Store

## 1. App & Goal
Nursing Store (`com.nursestore.inventory`) is a clinic inventory app for nurses and clinic admins with FEFO batch expiry control, Smart Product Scanning, immutable audit logs, supply store reorder CSVs, and real-time Firestore sync.

## 2. Done & Working
- Google Sign-In, multi-clinic workspaces, staff/admin PIN lock, Stock IN/OUT/Disposal with FEFO batches, Discontinued items, and Smart Product Scanner.
- **Supply Stores & Low-Stock Reorder CSV**: Staff and Admin can download a CSV of active nearly-finished items (`currentStock <= reorderLevel`) for All stores or one store (e.g., `Store 2`), including responsible person, phone, email, and shortage quantity.
- **Clean UI**: Store/contact details appear only in downloaded CSVs, Admin `Manage supply stores` on Data, and a minimal optional store picker on Add/Edit Item.
- **Supplier Template & Deduplicating CSV Import**: Downloadable `Supplier template` (`itemCode,name,supplyDepartment,responsiblePerson,contactNumber,email`). Store location is mandatory; `"Store 2"`, `"store2"`, `" store 2 "` merge into one store; blank phones/details are ignored; duplicate `itemCode` rows are automatically removed; existing items never overwrite stock/batches.
- Updated `firestore.rules` + `firebase-blueprint.json`, deployed rules, passed all 20 unit tests (`CsvHelperSupplyTest` + `SmartScanEnginesTest`), 7/7 `firestore.test.js` tests, and `compile_applet`.

## 3. What's Next
- Reinstall this updated APK on **all clinic devices** so devices support `supply_departments` and atomic audit rules.
- Physical-device test Supplier CSV import, Low-Stock CSV export per store, and Admin store editing.

## 4. Key Decisions
- `clinics/{clinicId}/supply_departments/{normalizedKey}` stores normalized store contacts (`store2`); `InventoryItem` links via `supplyDepartmentId` and `supplyDepartmentName`.
- All-member export of low-stock CSV and supplier templates; Admin-only store management/deletion.

## 5. Build & Run
- `./gradlew assembleDebug` | `./gradlew :app:testDebugUnitTest` | `FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js`.

## 6. Known Bugs & Do Not Change
- Deprecation warning: `Modifier.menuAnchor()` in `AddEditItemScreen.kt`.
- **Do not change:** `applicationId`/`namespace`, `signingConfigs`/`debug.keystore*`, Firestore DB ID, Google Sign-In gate, or Photo Picker.
