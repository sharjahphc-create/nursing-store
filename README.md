# Nursing Store

A real-time stock in/out app for a hospital or clinic nursing store. Nurses scan a barcode,
record stock out or in, and every phone sees the new balance immediately.

Kotlin, Jetpack Compose (Material 3), Firebase Cloud Firestore, CameraX with ML Kit barcode
scanning, CSV import and export through the Storage Access Framework.

## What it does

- **Stock**: live list with search, barcode lookup, quick **+ IN** / **− OUT** buttons, and a
  summary that doubles as a filter (all, low stock, expiring within 30 days).
- **Scan**: QR, EAN-13, UPC-A, Code 128 and DataMatrix. A known code opens the stock sheet; an
  unknown code offers to register a new item with the code pre-filled. GS1 DataMatrix values are
  matched on their GTIN.
- **Stock movement**: one Firestore transaction checks stock, updates it and writes the audit
  record. Two nurses taking the last box at the same moment cannot both succeed.
- **History**: real-time log grouped by day, filtered by IN / OUT.
- **Data**: export the stock list and the movement log, import a CSV with a preview that lists
  skipped rows, download a sample template.

Stock changes need a connection (Firestore transactions are server-side by design, which is what
keeps counts correct). Browsing, searching and scanning lookups work offline from the local cache.

## Project layout

```
app/src/main/java/com/nursestore/inventory/
  DataModels.kt              Firestore models, expiry and GTIN helpers
  FirestoreRepository.kt     listeners, atomic transactions, batch import
  CsvHelper.kt               RFC 4180 parser, validation, export builders
  InventoryViewModel.kt      StateFlow state for all screens
  BarcodeScannerScreen.kt    CameraX preview, ML Kit analyzer, reticle, torch
  HomeScreen.kt  TransactionBottomSheet.kt  HistoryScreen.kt
  AddEditItemScreen.kt  DataScreen.kt  MainActivity.kt  Theme.kt  Components.kt
.github/workflows/build.yml  CI that builds the APK
firestore.rules              suggested security rules
```

## Setup

1. **Firebase**: create a project, add an Android app with package `com.nursestore.inventory`,
   download `google-services.json` and put it in `app/`. Create a Firestore database.
2. **Rules**: paste `firestore.rules` into Firestore > Rules. These rules validate data but do not
   identify users. Before real clinical use, add Firebase Authentication (and App Check) and change
   `if true` on reads to `if request.auth != null`.
3. **Open in Android Studio** (Koala or newer, JDK 17) and run.
4. **Sample data**: on a fresh database the Stock tab shows **Load sample items**, which writes five
   nursing items (cannula, gloves, saline, gauze, thermometer). Gloves are deliberately below
   their reorder level and gauze is close to expiry so the alerts are visible.

CSV columns for import:

```
itemCode,name,category,unitOfMeasure,currentStock,reorderLevel,batchNumber,expiryDate
```

Required: `itemCode`, `name`, `currentStock`. Dates are `YYYY-MM-DD`. Comma or semicolon delimiters
both work. Rows with problems are skipped and listed in the preview; nothing crashes the import.

## Publish to GitHub

```bash
cd nursing-store
git init -b main
git add .
git commit -m "Initial commit: Nursing Store"
gh repo create nursing-store --private --source=. --push
# or: git remote add origin git@github.com:<you>/nursing-store.git && git push -u origin main
```

## Build the APK on GitHub Actions

Add these under **Settings > Secrets and variables > Actions**:

| Secret | Required | Value |
| --- | --- | --- |
| `GOOGLE_SERVICES_JSON` | yes | Full text of `google-services.json` |
| `KEYSTORE_BASE64` | for a signed release | `base64 -w0 release.jks` |
| `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` | for a signed release | Your keystore values |

Every push to `main` builds a debug APK (installable on any phone with "install unknown apps"
enabled) and uploads it as a workflow artifact. If keystore secrets exist, a signed release APK is
built too. Pushing a tag such as `v1.0.0` also attaches the APKs to a GitHub Release.

Create a keystore once with:

```bash
keytool -genkeypair -v -keystore release.jks -alias nursestore -keyalg RSA -keysize 2048 -validity 10000
```

Local build without Android Studio: `gradle :app:assembleDebug` (Gradle 8.9, JDK 17). To use the
Gradle wrapper instead, run `gradle wrapper --gradle-version 8.9` once and commit the result.
