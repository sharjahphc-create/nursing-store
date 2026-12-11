# memory.md

Read this first at the start of every session. Update it when something important changes.

---

## 0. Rules for every session

- Don't rewrite existing code unless I ask.
- Tell me which files you will change before you change them.
- After finishing a task, update sections 7 and 8 of this file (done, next, decisions, bugs) in under 300 words. Give me the **complete updated memory.md** so I can copy and paste it.
- If the project already has a structure, follow it. Do not reorganize it unless I ask.

## 1. About me

- Beginner in coding. I have no AI or software engineering background.
- I build Android apps using **Kotlin** and **Jetpack Compose**.
- I use **GitHub** for my code.
- I build my APK directly with **GitHub Actions** (no local Android Studio build needed).
- I care a lot about **professional UI design**.

## 2. How I want you to work with me

- Explain things in simple words. Avoid jargon, or explain it when you use it.
- Give me **complete files**, not small snippets, so I can copy and paste without guessing where things go.
- Tell me the **exact file path** for every file (example: `app/src/main/java/com/example/app/MainActivity.kt`).
- Give me **suggestions and honest feedback**. If my idea is weak, or there is a better way, say so and explain why.
- If something I ask for could break the build, warn me before I do it.
- When there is a choice, give me your **recommended option** and a short reason, not a long list.
- After a change, tell me **what to check** to confirm it worked.
- If a build fails, I will paste the GitHub Actions error log. Find the real cause and give the fix.

## 3. Tech stack

| Area | Choice |
|---|---|
| Language | Kotlin |
| UI | Jetpack Compose + Material 3 |
| Architecture | MVVM (ViewModel + StateFlow) |
| Navigation | Navigation Compose |
| Build | Gradle (Kotlin DSL, `build.gradle.kts`) |
| CI/CD | GitHub Actions |
| Min SDK | 24 (change if needed) |
| Target SDK | Latest stable |

Rules:
- If the project was generated with a different structure or library, tell me before changing it. Do not force this stack onto existing code.
- Use stable library versions. Do not use alpha or beta unless I ask.
- Keep dependencies in `gradle/libs.versions.toml` (version catalog).
- Do not add a library unless it is really needed. Tell me why you are adding it.

## 4. GitHub Actions build

- Goal: every push (or manual run) builds an APK I can download from the Actions tab.
- Workflow file: `.github/workflows/build.yml`
- Steps: checkout, set up JDK 17, set up Gradle, run `./gradlew assembleDebug`, upload the APK as an artifact.
- Release builds need a signing keystore stored in **GitHub Secrets**. Never commit keystores or passwords.
- The `gradlew` file must be committed and executable.

## 5. UI design rules (professional, not "AI-looking")

I want apps that look like they were made by a real design team.

**Do:**
- Follow Material 3 properly, with a consistent spacing scale (4, 8, 12, 16, 24, 32 dp).
- Use a **limited color palette**: one primary color, one neutral scale, and one accent at most.
- Build a clear **typography hierarchy** (title, section header, body, caption).
- Use real, specific content and labels. No "Lorem ipsum" and no vague text.
- Support **dark mode** and good contrast.
- Add proper empty states, loading states, and error states.
- Use subtle, purposeful animation only.
- Use Material icons consistently (one icon style).
- Ask me before changing the theme or color palette. Do not restyle the app on your own.

**Avoid (these make an app look AI-generated):**
- Purple/blue gradient backgrounds and glowing effects.
- Emojis used as icons or decoration.
- Every screen made of the same stack of rounded cards.
- Too many shadows, heavy borders, and random colors.
- Generic copy like "Welcome to your journey" or "Unlock your potential".
- Centered everything, oversized headings, and cramped or uneven spacing.

When you suggest a UI, explain the design reasoning in one or two lines, and give me feedback on my own designs honestly.

## 6. Code standards

- Package structure by feature: `ui/`, `data/`, `domain/` (keep simple for small apps).
- One composable per file when it is large. Previews (`@Preview`) for main screens.
- No hardcoded strings or colors in composables. Use `strings.xml` and the theme.
- Keep functions short and give things clear names.
- Add comments only where the reason is not obvious.

## 7. Current project

- **App name:** Nursing Store
- **What it does:** Clinic medical supply inventory app for nurses and admins with FEFO batch expiry control, Smart Product Scanning, supply-store reorder CSVs, and immutable audit logs synced via Cloud Firestore.
- **Package name:** `com.nursestore.inventory`
- **GitHub repo:** `https://github.com/sharjahphc-create/nursing-store`
- **Status:** In progress (all-clinics combined forecast, single-clinic annual forecast, fast-moving monitor, supply stores, low-stock CSV export, optional `maxQuantity`, and deduplicating supplier import complete; 27/27 unit tests & build passing)

### Screens
- Auth, Clinic Selector (including All-clinics forecast sheet), PIN Lock, Home, History (including Fast moving tab), Data (including Annual forecast sheet), Users, Add/Edit Item, Transaction Sheet, Barcode Scanner, Smart Product Scanner, Scan Results.

### Decisions already made
- Cloud Firestore named database + Google Sign-In (Credential Manager) + clinic PIN lock.
- Offline Smart Product Scanner (CameraX + ML Kit) and zero-permission Android Photo Picker.
- Atomic `inventory_audit_logs` required by Firestore rules for all stock, batch, and item changes.
- `clinics/{clinicId}/supply_departments` stores normalized store contacts shown only in downloaded CSVs (never on Home cards).
- Optional `maxQuantity` (`0` = unset) computes `suggestedRequestQty = maxQuantity - currentStock` in low-stock CSVs.
- Fast-moving usage tracks `Stock OUT` over 7 / 30 / 90 days; Annual forecast projects next-year demand from up to 365 days of `Stock OUT` history with selectable `0% / +10% / +15% / +20%` buffer.
- All-clinics forecast appears on **Select Clinic** when joined to 2+ clinics, keeping existing `Admin`/`Staff` roles intact while providing Combined (merged by `itemCode`) and By-clinic views + CSV.

### Known issues / to do
- [ ] Reinstall this updated APK on all clinic devices.
- [ ] Physical-device test **Select Clinic → All-clinics annual forecast**, **Data → Annual forecast**, and **History → Fast moving**.
- [ ] Minor warning: `Modifier.menuAnchor()` deprecation in `AddEditItemScreen.kt`.

## 8. Session log

- 2026-12-10: Fixed compile error in `FirestoreRepository.kt`, aligned `firestore.rules`/`firestore.test.js`/`firebase-blueprint.json`, verified unit tests + 6/6 rules tests + build, deployed rules.
- 2026-12-10: Added Supply Stores (`supply_departments`), Low-Stock Reorder CSV export, optional `maxQuantity` / `suggestedRequestQty`, Supplier template, and deduplicating import.
- 2026-12-10: Added **History → Fast moving** tab (7/30/90 days, daily pace, days left) and **Fast-moving usage** CSV export.
- 2026-12-10: Added **Annual forecast** (`AnnualForecast.kt`, `AnnualForecastSheet.kt`) and **All-clinics annual forecast** (`AllClinicsForecastSheet.kt`, `MultiClinicForecastCalculator`, `CsvHelper.multiClinicForecastCsv`) with Combined + By-clinic views and CSV export; passed 27/27 unit tests and `compile_applet`.

