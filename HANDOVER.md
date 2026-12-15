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
- **Daily expiry reminder notifications** (2026-12-15): Added `androidx.work:work-runtime-ktx:2.9.1`, pure counting + 8 AM delay logic (`ExpiryReminderLogic.kt` + 7 unit tests in `ExpiryReminderLogicTest.kt`), `ExpiryReminderWorker.kt` (`ExpiryReminderPrefs`, `ExpiryReminderScheduler` scheduled in `InventoryApp.onCreate`, checks all `user_clinics/{uid}/clinics` and `inventory_batches` with `whereArrayContains("memberUids", uid)`), `expiry_alerts_channel` + `notifyExpiry` in `NotificationHelper.kt`, strings/plurals in `strings.xml`, and neutral settings card (Switch + 7/14/30 days FilterChips) on `ClinicSelectorScreen.kt`.
- **Multi-batch CSV import**: `CsvHelper.parseInventory` groups repeated `itemCode` rows into FEFO-sorted batches (sums stock, merges identical `(batchNumber, expiryDate)` rows, earliest expiry for the item summary, `Discontinue` alias, flags past-expiry batches).
- **Windows-1252 CSV fallback** (`CsvHelper.decodeCsvBytes`) so Excel files with `±` decode cleanly.
- **Atomic Firestore batch creation** in `FirestoreRepository.importCatalog` (up to 100 batches/item, matching `CSV_IMPORT` audit entries; existing items' stock is never overwritten on re-import).
- **Supply stores, Low-Stock Reorder CSV, Fast-moving tab and CSV, Annual and All-clinics forecast.**
- **Spark PIN flow & rules**: client-side SHA-256 `pinHash` checked against `store_users`; hardened `firestore.rules` deployed live, `11/11` tests in `firestore.test.js` pass.
- **Clean docs, CI & zero Kotlin warnings** (2026-12-15): Updated `README.md`, `CLAUDE.md`, `AGENTS.md`, `HANDOVER.md`, `.github/workflows/android.yml`; fixed all Kotlin deprecation warnings.
- **Verified** (2026-12-15): `:app:testDebugUnitTest` and `compile_applet` passed with zero Kotlin warnings.

## 3. Next
- On phone: verify the **Expiry reminders** card on Select Clinic (light & dark mode, Switch on/off, 7/14/30 day chips, disabled state when notifications are off), confirm the `"Expiry Reminders"` channel appears in Android App Notifications, and confirm morning reminders fire (~8:00 AM) for clinics with expiring/expired batches.
- Run GitHub Actions `Build APK` with `GOOGLE_SERVICES_JSON` set in GitHub Secrets and install `nursing-store-debug-apk`.
- On phone: import `Open_Balance_Open_Balance_Sheet1___1__aa3bdb96.csv` and verify 81 items, 109 batches, and PIN unlock flows.

## 4. Decisions, Risks & Bugs
- **Expiry reminders** store settings locally in SharedPreferences (`nursing_expiry_reminder_prefs`, default ON / 30 days) with no Firestore schema or `firestore.rules` changes. The worker uses `whereArrayContains("memberUids", uid)` on `inventory_batches`, which matches existing `firestore.rules` without needing a composite index. WorkManager's exact trigger time is approximate (~8:00 AM) due to Android Doze/battery batching.
- Duplicate `itemCode` rows are grouped by `(batchNumber, expiryDate)`, not dropped.
- Cloud Firestore named database + Google Sign-In (Credential Manager) + local PIN check, to stay on the free plan. Clinic membership: `clinics/{clinicId}/members/{uid}`; discovery: `user_clinics/{uid}/clinics/{clinicId}`. Admins manage `store_users` and `pinHash`; Staff cannot change `pinHash` or read Admin/peer profiles.
- **Accepted risk (owner decision, 2026-12-15):** a 6-digit PIN with a plain SHA-256 hash is easy to brute-force if someone can read a hash. The owner considers this fine because the app only tracks inventory and holds no sensitive data. Don't "fix" this unless asked.
- **`functions/` is unused.** Cloud Functions PIN verification (added 12-11) needs the paid Blaze plan and was dropped on 12-14. The folder and its tests are kept for reference only. Don't deploy or build on them.
- **CI notes:**
  - GitHub Actions requires `GOOGLE_SERVICES_JSON` in repo secrets. `.github/workflows/android.yml` restores `debug.keystore` from `debug.keystore.base64` if `debug.keystore` is not committed.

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
- 2026-12-15: Multi-batch CSV import and Windows-1252 fallback verified. Docs & CI cleanup; fixed all Kotlin deprecation/lint warnings.
- 2026-12-15: Added daily expiry reminder notifications (`work-runtime-ktx:2.9.1`, `ExpiryReminderLogic.kt`, `ExpiryReminderWorker.kt`, `NotificationHelper.kt` channel + `notifyExpiry`, `InventoryApp.kt` scheduling, `strings.xml`, `ClinicSelectorScreen.kt` settings card, `ExpiryReminderLogicTest.kt`); `:app:testDebugUnitTest` and `compile_applet` passed.
