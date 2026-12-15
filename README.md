# Nursing Store

Clinic medical supply inventory app for nurses and admins. Tracks stock by batch and expiry (FEFO), scans products, forecasts demand, and keeps an audit log. Data syncs in real time through Cloud Firestore.

Kotlin · Jetpack Compose (Material 3) · Firebase Auth + Cloud Firestore · CameraX + ML Kit

For project status, decisions and working rules, read [HANDOVER.md](HANDOVER.md).

## Features

- **Sign-in and clinics**: Google Sign-In, multiple clinics, staff invites, and a 6-digit clinic PIN lock. Roles: Clinic Admin and Staff.
- **Stock**: items with multiple batches, FEFO ordering, expiry and low-stock alerts.
- **Scanning**: barcode scanner, plus a Smart Product Scanner that reads dates and product text from a photo.
- **Stock movements**: Firestore transactions keep counts correct; every change writes an audit record.
- **History**: movement log, with a Fast moving tab (7/30/90 days, daily pace, days left).
- **Forecasting**: annual forecast per clinic, and a combined or by-clinic forecast across all clinics.
- **Data**: CSV import with preview (multi-batch, past-expiry warnings), and CSV export for stock, low-stock reorder, fast-moving usage and forecasts.

## CSV import

Required columns: `itemCode`, `name`, `supplyDepartment`. Common alternative headings are accepted (for example `qty` for `currentStock`). The in-app template shows the exact format:

```
itemCode,barcode,name,category,unitOfMeasure,currentStock,reorderLevel,maxQuantity,batchNumber,expiryDate,discontinued,supplyDepartment
```

Dates are `YYYY-MM-DD`. Repeating an `itemCode` on several rows adds one batch per row. Re-importing never overwrites stock of items that already exist.

## Project layout

```
app/src/main/java/com/nursestore/inventory/
  FirestoreRepository.kt   Firestore listeners, transactions, catalog import
  CsvHelper.kt             CSV parsing, validation and export builders
  InventoryViewModel.kt    State for the main screens
  DataModels.kt            Data models and helpers
  *Screen.kt, *Sheet.kt    Compose screens (Home, History, Data, Users, PIN lock, ...)
  AnnualForecast.kt, FastMovingAnalytics.kt   Forecast and usage calculations
  smartscan/               Smart Product Scanner (camera, OCR, date and product matching)
app/src/test/              Unit tests
firestore.rules            Firestore security rules (deployed)
firestore.test.js          Rules tests (Firebase emulator)
functions/                 UNUSED Cloud Functions PIN code (needs paid Blaze plan)
.github/workflows/android.yml   Builds the APK
```

## Setup

1. Create a Firebase project, add an Android app with package `com.nursestore.inventory`, and enable Google sign-in and Cloud Firestore.
2. Download `google-services.json` and place it in `app/`. For GitHub builds, store its full text as the secret `GOOGLE_SERVICES_JSON`.
3. Deploy the rules: `firebase deploy --only firestore:rules`.

## Build the APK with GitHub Actions

Every push to `main` (or a manual run from the Actions tab) builds a debug APK and runs the unit tests.

1. Add the secret `GOOGLE_SERVICES_JSON` under **Settings > Secrets and variables > Actions**.
2. Open **Actions > Build APK > latest run** and download `nursing-store-debug-apk`.
3. Install it on a phone with "install unknown apps" enabled.

Commit `debug.keystore` (or `debug.keystore.base64`) to the repo root so each new APK installs over the previous one. Without it the workflow creates a temporary key, and you would have to uninstall the old app first.

Release signing reads its settings from environment variables or a root `release.keystore`. Never commit keystores or passwords.

## Tests

```bash
./gradlew :app:testDebugUnitTest
firebase emulators:exec --only firestore --project demo-no-project \
  "FIRESTORE_EMULATOR_HOST=127.0.0.1:8085 node --test firestore.test.js"
```
