# HANDOVER.md — Nursing Store

## 1. App & Goal
Nursing Store (`com.nursestore.inventory`) is a clinic inventory app for nurses and clinic admins with FEFO batch expiry control, Smart Product Scanning, immutable audit logs, fast-moving usage tracking, supply store reorder CSVs, and real-time Firestore sync.

## 2. Done & Working
- Google Sign-In, multi-clinic workspaces, staff/admin PIN lock, Stock IN/OUT/Disposal with FEFO batches, Discontinued items, and Smart Product Scanner.
- **Fast-Moving Items Monitor**: Added a **Fast moving** tab inside **History** with **7 / 30 / 90 days** chips ranking active items by `Stock OUT` quantity (ignoring `IN` and `Disposed`), showing requests, top ward, daily pace, and estimated days of stock left (`~Xd left` color-coded), plus **Export CSV** on both **History** and **Data**.
- **Supply Stores & Reorder CSV**: Staff and Admin can export low-stock CSVs (`currentStock <= reorderLevel`) with responsible person, phone, email, optional `maxQuantity`, and `suggestedRequestQty`. Store details and `maxQuantity` stay off Home cards.
- **Supplier Template & Import**: Deduplicating CSV import merges `"Store 2"`/`"store2"`/`" store 2 "`, ignores blank phones/max values, and preserves existing stock/batches.
- Raised live transaction buffer in `FirestoreRepository.kt` to `3,000` (CSV export reads all transactions). Passed unit tests (`FastMovingAnalyticsTest`, `CsvHelperSupplyTest`, `SmartScanEnginesTest`) and `compile_applet`.

## 3. What's Next
- Reinstall this updated APK on **all clinic devices**.
- Physical-device test the **Fast moving** tab in **History** and **Fast-moving usage** CSV export on **Data**.

## 4. Key Decisions
- Only `Stock OUT` counts toward fast-moving velocity (`Disposed` excluded); discontinued items are hidden from active ranking.
- `clinics/{clinicId}/supply_departments/{normalizedKey}` stores normalized store contacts.

## 5. Build & Run
- `./gradlew assembleDebug` | `./gradlew :app:testDebugUnitTest` | `FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js`.

## 6. Known Bugs & Do Not Change
- Deprecation warning: `Modifier.menuAnchor()` in `AddEditItemScreen.kt`.
- **Do not change:** `applicationId`/`namespace`, `signingConfigs`/`debug.keystore*`, Firestore DB ID, Google Sign-In gate, or Photo Picker.
