# HANDOVER.md — Nursing Store (`main`, 2026-12-15)

Single source of truth. Read it fully before doing anything.

## 0. Rules for every session
- Don't rewrite existing code unless asked. Follow the existing structure; don't reorganize.
- Tell the owner which files you will change **before** changing them.
- After a task, update sections 2–4 and the session log. Keep the update short (under 300 words), then give the **complete updated HANDOVER.md** to copy and paste.
- Warn before anything that could break the build. After a change, say what to check.
- If a build fails, the owner pastes the GitHub Actions log. Find the real cause and give the fix.

## 1. App & Goal
Clinic medical supply inventory app for nurses and admins: FEFO batch expiry control, Smart Product Scanning, demand forecasting, supply-store reorder CSVs, multi-batch CSV import/export and audit logs, synced through Cloud Firestore. Runs 100% on Firebase's free **Spark** plan with Google Sign-In and a 6-digit clinic PIN.
Package: `com.nursestore.inventory` · Repo: `sharjahphc-create/nursing-store`

Screens: Auth, Clinic Selector (with All-clinics forecast sheet), PIN Lock, Home, History (with Fast moving tab), Data (with Annual forecast sheet), Users, Add/Edit Item, Transaction Sheet, Barcode Scanner, Smart Product Scanner, Scan Results.

## 2. Done & Working
- **Multi-batch CSV import**: `CsvHelper.parseInventory` groups repeated `itemCode` rows into FEFO-sorted batches (sums stock, merges identical `(batchNumber, expiryDate)` rows, earliest expiry for the item summary, `Discontinue` alias, flags past-expiry batches). Required columns: `itemCode`, `name`, `supplyDepartment` (many aliases accepted).
- **Windows-1252 CSV fallback** (`CsvHelper.decodeCsvBytes`) so Excel files with `±` decode cleanly.
- **Atomic Firestore batch creation** in `FirestoreRepository.importCatalog` (up to 100 batches/item, matching `CSV_IMPORT` audit entries; existing items' stock is never overwritten on re-import).
- **Supply stores, Low-Stock Reorder CSV, Fast-moving tab and CSV, Annual and All-clinics forecast.**
- **Spark PIN flow & rules**: client-side SHA-256 `pinHash` checked against `store_users`; hardened `firestore.rules` deployed live, `11/11` tests in `firestore.test.js` pass.
- **Clean docs, CI & zero Kotlin warnings** (2026-12-15): Updated `README.md`, `CLAUDE.md`, `AGENTS.md`, `HANDOVER.md`, and `.github/workflows/android.yml` (with `debug.keystore.base64` restore fallback); removed `memory.md` and `handover_update.md`; fixed `MenuAnchorType`, `LocalLifecycleOwner`, `UsersScreen` null check, and `kotlin.compilerOptions` warnings.
- **Verified** (2026-12-15): `:app:compileDebugKotlin`, `:app:testDebugUnitTest`, `./gradlew assembleDebug`, and `compile_applet` all passed with zero Kotlin warnings.

## 3. Next
- Run the GitHub Actions `Build APK` workflow once on GitHub and confirm `nursing-store-debug-apk` downloads and installs cleanly.
- On device: import `Open_Balance_Open_Balance_Sheet1___1__aa3bdb96.csv` and confirm 81 items, 109 batches, `SDRD0101` combined to 2,100 on `2030-09-30`, total stock 32,037, and row 55 (`SNB00101`, expired `2026-11-30`).
- On device: create a clinic, create/edit staff PINs, accept an invite, unlock with a PIN.

## 4. Decisions, Risks & Bugs
- Duplicate `itemCode` rows are grouped by `(batchNumber, expiryDate)`, not dropped.
- Cloud Firestore named database + Google Sign-In (Credential Manager) + local PIN check, to stay on the free plan. Clinic membership: `clinics/{clinicId}/members/{uid}`; discovery: `user_clinics/{uid}/clinics/{clinicId}`. Admins manage `store_users` and `pinHash`; Staff cannot change `pinHash` or read Admin/peer profiles.
- **Accepted risk (owner decision, 2026-12-15):** a 6-digit PIN with a plain SHA-256 hash is easy to brute-force if someone can read a hash. The owner considers this fine because the app only tracks inventory and holds no sensitive data. Don't "fix" this unless asked.
- **`functions/` is unused.** Cloud Functions PIN verification (added 12-11) needs the paid Blaze plan and was dropped on 12-14. The folder and its tests are kept for reference only. Don't deploy or build on them.
- **CI notes:**
  - Local Gradle 9.3.1 + AGP 8.5.2 built and passed unit tests cleanly, though GitHub Actions still needs a live run with `GOOGLE_SERVICES_JSON` set in repository secrets.
  - `.github/workflows/android.yml` restores `debug.keystore` from `debug.keystore.base64` if `debug.keystore` is not committed, falling back to a temporary keystore otherwise.

## 5. Build & Run
- CI: `.github/workflows/android.yml` builds a debug APK on every push to `main` or manual run, uploads it as the artifact `nursing-store-debug-apk`, then runs unit tests.
- Rules tests: `firebase emulators:exec --only firestore --project demo-no-project "FIRESTORE_EMULATOR_HOST=127.0.0.1:8085 node --test firestore.test.js"`
- Local: `./gradlew :app:testDebugUnitTest` · `./gradlew assembleDebug`
- Release signing is read from env/Gradle properties or a root `release.keystore`; never commit keystores or passwords.

## 6. Do Not Change
- `applicationId`/`namespace`, signing config and `debug.keystore*`, `firestore_database_id`, the Google Sign-In gate, and Photo Picker.
- Ask before changing the theme or color palette.

## 7. Owner & Working Style
- Beginner in coding. Explain in simple words; explain any jargon.
- Give **complete files** with the **exact path** for each, so they can be copied without guessing.
- Give honest feedback and a recommended option with a short reason, not long lists.
- Builds only through GitHub Actions (no local Android Studio build).

## 8. Tech Stack & Standards
- Kotlin, Jetpack Compose + Material 3, MVVM (ViewModel + StateFlow), Navigation Compose, Firebase (Firestore, Auth), CameraX + ML Kit.
- Gradle Kotlin DSL; compileSdk/targetSdk 34, minSdk 26. Dependencies are declared in `app/build.gradle.kts` (no version catalog). Don't migrate unless asked.
- Use stable library versions only. Don't add a library unless needed, and say why.
- UI: consistent spacing (4, 8, 12, 16, 24, 32 dp), one primary color plus neutrals, clear type hierarchy, dark mode, empty/loading/error states, one icon style. Avoid gradients, emojis as icons, identical stacks of rounded cards, and generic copy.
- Code: no hardcoded strings or colors in composables (use `strings.xml` and the theme), short functions, comments only where the reason isn't obvious.

## 9. Session Log
- 2026-12-10: Fixed `FirestoreRepository.kt` compile error; aligned rules/tests/blueprint; deployed rules.
- 2026-12-10: Supply Stores, Low-Stock Reorder CSV, `maxQuantity` / `suggestedRequestQty`, Supplier template.
- 2026-12-10: History → Fast moving tab and CSV; Annual and All-clinics forecast.
- 2026-12-10: Security Phase 1 rules isolation (`user_clinics`, `store_users`, audit parity), deployed.
- 2026-12-11: Cloud Functions PIN verification (needs Blaze).
- 2026-12-14: Fixed `user_clinics` rules for fresh installs; PIN back to Spark-only (`pinHash` in `store_users`, Functions calls removed); `11/11` rules tests; deployed.
- 2026-12-15: Multi-batch CSV import and Windows-1252 fallback verified. Docs & CI cleanup (`README.md`, `CLAUDE.md`, `AGENTS.md`, `HANDOVER.md`, `.github/workflows/android.yml` with `debug.keystore.base64` restore; removed `memory.md` and `handover_update.md`). Fixed all Kotlin deprecation/lint warnings (`AddEditItemScreen.kt`, `BarcodeScannerScreen.kt`, `UsersScreen.kt`, `app/build.gradle.kts`).
