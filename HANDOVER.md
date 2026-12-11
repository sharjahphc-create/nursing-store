# HANDOVER.md — Nursing Store

## 1. App & Goal
Nursing Store (`com.nursestore.inventory`) is a clinic inventory app for nurses and clinic admins with FEFO batch expiry control, Smart Product Scanning, immutable audit logs, fast-moving usage & annual/multi-clinic forecasting, supply store reorder CSVs, and Firestore sync.

## 2. Done & Working
- Fixed post-PR-#2 `FirestoreRepository.kt` compile error and aligned + deployed `firestore.rules` and `firebase-blueprint.json` (7/7 `firestore.test.js` tests passed).
- **Supply Stores, Optional Max Qty & Supplier Import**: Low-stock CSVs include responsible person, phone, email, optional `maxQuantity`, and `suggestedRequestQty`. Deduplicating import merges `"Store 2"`/`"store2"`/`" store 2 "`, removes duplicate `itemCode`s, and preserves existing stock.
- **Fast-Moving Items Monitor**: **History → Fast moving** tab (**7 / 30 / 90 days**) ranks active `Stock OUT` usage with daily pace and `~Xd left`, plus CSV export on **History** and **Data**.
- **Annual Forecast & All-Clinics Combined Forecast**: Added **Data → Annual forecast** per clinic and **Select Clinic → All-clinics annual forecast** (shown when joined to 2+ clinics). Projects each clinic independently over up to 365 days of `Stock OUT`, offers **Combined** (summed by `itemCode` with clinic share breakdown) and **By clinic** views, **0% / +10% / +15% / +20%** buffer, clinic checkboxes, and combined CSV export.
- Passed all 27 unit tests (`AnnualForecastTest`, `FastMovingAnalyticsTest`, `CsvHelperSupplyTest`, `SmartScanEnginesTest`) and `compile_applet`.

## 3. What's Next
- Reinstall this updated APK on **all clinic devices**.
- Physical-device test **Select Clinic → All-clinics annual forecast**, **Data → Annual forecast**, and **History → Fast moving**.

## 4. Key Decisions
- Kept existing `Admin`/`Staff` roles (Option A) so no rule/PIN migration is needed; multi-clinic forecast reads only clinics the Google user joined.
- Store contacts and `maxQuantity` stay out of Home list cards.

## 5. Build & Run
- `./gradlew assembleDebug` | `./gradlew :app:testDebugUnitTest` | `FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js`.

## 6. Known Bugs & Do Not Change
- Deprecation warning: `Modifier.menuAnchor()` in `AddEditItemScreen.kt`.
- **Do not change:** `applicationId`/`namespace`, `signingConfigs`/`debug.keystore*`, Firestore DB ID, Google Sign-In gate, or Photo Picker.
