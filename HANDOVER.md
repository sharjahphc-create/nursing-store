# HANDOVER.md — Nursing Store

## 1. App & Goal
Clinic inventory app with FEFO batches, Smart Scan, audit history, forecasting, CSV workflows, and Firestore sync.

## 2. Done & Working
- Existing inventory, forecasting, Smart Scan, and CSV features retained.
- Security Phase 1 (in progress): clinic membership documents are now the sole authority for Firestore clinic access. Denormalized `memberUids` arrays are query indexes only.
- Added emulator regression coverage proving revoked users cannot read clinic, inventory, staff, or transaction records through stale UID arrays.

## 3. Next
- Run Firestore emulator tests before deployment.
- Implement server-side PIN verification and credential isolation; current client-side SHA-256 PIN flow is not secure.
- Enforce staff roles for sensitive operations with trusted server-issued identity/claims.
- Expand authorization tests for role matrix and invite/transfer/revocation edge cases.

## 4. Key Decisions
- Keep Google sign-in and existing Admin/Staff screens during this first access-control change.
- Do not deploy until emulator tests pass and existing clinic membership records are verified.

## 5. Build & Run
- `./gradlew assembleDebug`
- `./gradlew :app:testDebugUnitTest`
- `FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js`

## 6. Do Not Change
- Preserve applicationId/namespace, signing configuration/debug keystore, Firestore database ID, Google Sign-In gate, and Photo Picker.
