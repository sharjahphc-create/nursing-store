# HANDOVER.md — Nursing Store (`main`, 2026-12-15)

## 1. App & Goal
Clinic medical supply inventory app (FEFO batches, Smart Scan, forecasting, multi-batch CSV import/export, Cloud Firestore sync) running 100% on Firebase's free **Spark** plan with Google Sign-In and 6-digit clinic PIN selection.

## 2. Done & Working
- **Multi-batch CSV import**: `CsvHelper.parseInventory` now groups repeated `itemCode` rows into FEFO-sorted `ImportedBatchRecord`s (summing stock across batches, merging identical `(batchNumber, expiryDate)` rows, picking the earliest expiry for item summary, supporting `Discontinue` alias, and flagging past-expiry batches).
- **Windows-1252 CSV fallback**: Added `CsvHelper.decodeCsvBytes` in `InventoryViewModel.loadImportFile` so Excel CSVs with `±` (`0xB1`) decode cleanly without replacement characters.
- **Atomic Firestore multi-batch creation**: `FirestoreRepository.importCatalog` creates all grouped `inventory_batches` (up to 100/item) and matching `CSV_IMPORT` audit/transaction entries for new items, while preserving existing items' stock/batches. `DataScreen` preview shows grouped items, batch counts, and past-expiry warnings.
- **Spark free-tier PIN flow & rules**: Client SHA-256 `pinHash` auth + hardened `firestore.rules` deployed live (`11/11` `firestore.test.js` pass).
- **Verified**: `:app:testDebugUnitTest` (including `CsvHelperSupplyTest`) and `compile_applet` passed.

## 3. Next
- Import `Open_Balance_Open_Balance_Sheet1___1__aa3bdb96.csv` on device and confirm 81 items and 109 batches (with `SDRD0101` combined to 2,100 on `2030-09-30` and total stock 32,037) load cleanly, and check row 55 (`SNB00101`, expired `2026-11-30`).
- Test Spark clinic creation, staff PIN unlock, and invites on device.

## 4. Key Decisions & Bugs
- Grouped duplicate `itemCode` CSV rows by `(batchNumber, expiryDate)` instead of dropping duplicates; kept existing Firestore item stock protected from overwrite on re-import.

## 5. Build & Run
- `firebase emulators:exec --only firestore --project demo-no-project "FIRESTORE_EMULATOR_HOST=127.0.0.1:8085 node --test firestore.test.js"`
- `./gradlew :app:testDebugUnitTest` · `./gradlew assembleDebug`

## 6. Do Not Change
- Preserve `applicationId`/`namespace`, signing config/`debug.keystore*`, `firestore_database_id`, Google Sign-In gate, and Photo Picker.
