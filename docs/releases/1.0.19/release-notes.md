# AIDHUNT TRAC 1.0.19 (versionCode 20) — Final Source Handoff & Release Notes

**Prepared Date:** 12 December 2026  
**Application ID:** `com.aistudio.aidhunttrac.cedlir`  
**Release Version:** `1.0.19` (`versionCode = 20`, updated from verified `1.0.18` / `versionCode = 19`)  
**Production Firebase Project:** `trac-aidhunt`  
**Room Schema / Database:** Version `24` (`aidhunt_trac_v4.db`, sequential migrations `MIGRATION_4_5` through `MIGRATION_23_24`, zero destructive migrations)  
**Target Signing Certificate (SHA-256):** `ae954fdb33bb43c6781a6e91f615ea8c7861e4a8c5d65a5c0ea878c693db20a5`  

---

## 1. Exact Source Baseline

- **Upstream GitHub Repository:** `https://github.com/Thiru-Selvam-06/aidhunt-trac-release` (do **not** overwrite `main` automatically)
- **Verified Upstream Baseline References:**
  - Verified `main` baseline: `8d3398b039136443dbd5deccf160d221b5f2c36d`
  - Selected handoff source snapshot (`handoff/required-private-files.json`): `924a6d00f2ea90ee533fa7eaf6808e670073fda6` (restored on `main` by `767ec8aba5876ee187d13252c932c0733866807a`)
  - Note: Platform workspace import strips `.git` metadata. No Git history rewrite or automatic push to GitHub `main` was performed; deliver from a separate release-candidate branch (`release/1.0.19-rc`) or the clean source archive `.build-outputs/AIDHUNT-TRAC-1.0.19-rc-source.zip`.
- **Preserved Production Constraints:**
  - Original `applicationId` (`com.aistudio.aidhunttrac.cedlir`), `minSdk = 24`, `targetSdk = 36`, release `SHARED_PARTNER_JOB_DELETION = true`, and release signing gate (`validateReleaseCredentials` with no debug-key fallback) are preserved verbatim.
  - Room `AppDatabase.kt` version `24`, database filename `aidhunt_trac_v4.db`, all 20 entities, all 16 DAOs, and all sequential migrations (`MIGRATION_4_5`..`MIGRATION_23_24`) are preserved without destructive migration.
  - Production Firebase project `trac-aidhunt`, Firestore Rules (`firestore.rules`), synchronization queues (`PendingOperationDao` / `WorkspaceSyncWorker`), authorization policies (`AuthorizationManager`), and frozen loan/settlement gates (`FinancialFeatureAvailability.newLoanTransactionsEnabled = false`) remain untouched.
  - Private files remain excluded (`.gitignore` + `scripts/publication_guard.py`); no replacement `google-services.json`, signing key, or production credential was created.

---

## 2. Release Highlights (Phases 1–4 + Runtime Stability Hardening)

### Phase 1 & 2 — Reporting Projection Engine & Live Report Integration
- Introduced `ReportingProjectionEngine`, `ReportingModels`, and `ReportTimeZone` (IST timezone-consistent period filtering, cash-only vs. operating net profitability, unconfirmed/pending exclusion, cumulative partner entitlement invariants, and role/workspace scoping).
- Integrated live projections across all active report tabs (`BusinessOverviewScreen`, `MonthlyBusinessStatementScreen`, `BalanceSheetTab`, `ExpensesTab`, `WithdrawalTab`, `CustomerCreditDueTab`, `CollectionHistoryTab`) without mutating operational database records.

### Phase 3 — Multi-Page PDF Exports (11/11 Report Types)
- Added `PdfReportBuilders.kt`, `PdfReportPaginationEngine.kt`, and expanded `PdfGeneratorHelper.kt` for uncapped, paginated A4 PDF generation across all 11 report types:
  1. Business Overview (`generateBusinessOverviewPdf`)
  2. Monthly Business Statement (`generateMonthlyBusinessStatementPdf`)
  3. Customer Credit Dues (`generateBulkCustomerDuesPdf`)
  4. Individual Customer Statement (`generateCustomerStatementPdf`)
  5. Collection History (`generateCollectionHistoryPdf`)
  6. Expenses (`generateExpensesReportPdf`)
  7. Partner Withdrawals (`generateWithdrawalReportPdf`)
  8. Balance Sheet (`generateBalanceSheetPdf`)
  9. New and Old Entry History (`generateEntryHistoryPdf` — wired in `BusinessOverviewScreen` Records section header)
  10. Partner Account Statement (`generatePartnerAccountStatementPdf`)
  11. Cash Adjustment and Audit History (`generateCashAdjustmentAuditPdf`)

### Phase 4 — Genuine OpenXML `.xlsx` Exports (11/11 Report Types)
- Added `ExcelWorkbookEngine.kt`, `ExcelReportBuilders.kt`, and `ExcelGeneratorHelper.kt` producing genuine ZIP/OpenXML `.xlsx` workbooks across all 11 report types, including a multi-sheet Monthly Business Statement workbook (`Executive Summary`, `Partner Accounts`, `Daily Breakdown`, `Work Entries`, `Collections`, `Expenses`, `Withdrawals`, `Cash Audits`, etc.) accessible from `PdfOptionsDialog` (Share & Download to Downloads).

### Runtime Stability & Compiler Fixes Included in `1.0.19`
- **Firebase Initialization Guard:** Guarded `FirebaseAuthService.kt`, `FirestoreRepository.kt`, and `WorkspaceRepository.getEffectiveActorUid()` when `FirebaseApp` is absent in sanitized variants, failing closed (`currentUid = null`, `Result.failure`) without bypassing authentication, disabling configured production sync, or affecting local Room v24 data/outbox queues.
- **Kotlin 2.3 Visibility Compliance:** Added `@ConsistentCopyVisibility` to `WorkspaceRequestFence.Ticket` while preserving strict workspace selection fencing and identity mismatch rejection.
- **Floating ActionMode Guard (`SafeAndroidTextToolbar`):** Wrapped `MainActivity` root composition in `ProvideSafeTextToolbar` (`SafeAndroidTextToolbar.kt`) to prevent re-entrant/duplicate `ActionMode.finish()` calls on Copy/Paste/Cut/Select All that triggered `DecorView: Destroying unexpected ActionMode instance of TYPE_FLOATING`.
- **Firebase Configuration-Unavailable Sign-In UX & HomeScreen Auth Guard:** Updated `FirebaseAuthService.kt`, `MainViewModel.kt`, and `LoginScreen.kt` so missing `google-services.json` in unconfigured preview builds surfaces an explicit localized `"Firebase configuration unavailable"` message (never bypassing authentication or disturbing offline Room state) rather than the generic `"Something went wrong"` fallback. Guarded `FirebaseAuth.getInstance().currentUser` reads in `HomeScreen.kt`, `MainActivity.kt`, and `MainViewModel.kt` so UI rendering never crashes when `FirebaseApp` is absent.
- **CI Test Fixes (`DurablePartnerLabelUiTest` & `CashBalanceCloudDeviceTest`):**
  - Replaced `Row(IntrinsicSize.Min)` + `fillMaxHeight()` accent bar around `FlowRow` in `HomeScreen.kt` `JobEntryItemCard` with `Modifier.drawBehind`, fixing intrinsic height clipping of `"Entry for Operator: ..."` on compact `320dp` screens (`DurablePartnerLabelUiTest.compactJobCardShowsWorkDateAndRecordedIstWithFullNames` + the two `HomeScreen` `FirebaseApp` guard failures).
  - Removed `FirebaseApp.delete()` from `DeviceEmulatorIntegrationTest.@AfterClass closeReplicaApps()` (retiring replica clients cleanly via `auth.signOut()` + `cloud.terminate().await()`) so Firebase Auth SDK's static `zzaft.zzb[apiKey]` callback registry never invokes `FirebaseApp.getOptions()` on deleted replica apps when `CashBalanceCloudDeviceTest` configures its Auth emulator later in the same instrumentation process.

---

## 3. Final Changed & Created File Inventory (Beyond Baseline)

### Created Production Files
- `app/src/main/java/com/example/data/reporting/ReportingModels.kt`
- `app/src/main/java/com/example/data/reporting/ReportingProjectionEngine.kt`
- `app/src/main/java/com/example/data/reporting/ReportTimeZone.kt`
- `app/src/main/java/com/example/pdf/PdfReportBuilders.kt`
- `app/src/main/java/com/example/pdf/PdfReportPaginationEngine.kt`
- `app/src/main/java/com/example/excel/ExcelWorkbookEngine.kt`
- `app/src/main/java/com/example/excel/ExcelReportBuilders.kt`
- `app/src/main/java/com/example/excel/ExcelGeneratorHelper.kt`
- `app/src/main/java/com/example/ui/screens/report/MonthlyBusinessStatementScreen.kt`
- `app/src/main/java/com/example/ui/screens/report/MonthlyStatementSections.kt`
- `app/src/main/java/com/example/ui/util/SafeAndroidTextToolbar.kt`

### Modified Production & Configuration Files
- `app/build.gradle.kts` (`versionName` `1.0.19`, `versionCode` `20`, release signing gate & flags preserved)
- `app/src/main/java/com/example/MainActivity.kt` (`ProvideSafeTextToolbar`, `MonthlyBusinessStatementScreen` routing, safe `FirebaseAuth` guard)
- `app/src/main/java/com/example/pdf/PdfGeneratorHelper.kt` (multi-page builders across 11 reports + authorization guards)
- `app/src/main/java/com/example/data/firebase/FirebaseAuthService.kt` (fail-closed `FirebaseApp` check + `FIREBASE_CONFIG_UNAVAILABLE_MSG`)
- `app/src/main/java/com/example/data/firebase/FirestoreRepository.kt` (fail-closed `FirebaseApp` check)
- `app/src/main/java/com/example/data/repository/WorkspaceRepository.kt` (safe `getEffectiveActorUid()`)
- `app/src/main/java/com/example/data/repository/WorkspaceRequestFence.kt` (`@ConsistentCopyVisibility` on `Ticket`)
- `app/src/main/java/com/example/ui/viewmodel/MainViewModel.kt` (safe `FirebaseAuth` guard + Firebase config-unavailable error preservation)
- `app/src/main/java/com/example/ui/screens/auth/LoginScreen.kt` (explicit EN/TA `"Firebase configuration unavailable"` dialog mapping)
- `app/src/main/java/com/example/ui/screens/home/HomeScreen.kt` (safe `FirebaseAuth` guard + `JobEntryItemCard` `drawBehind` left accent bar)
- `app/src/main/java/com/example/ui/components/CommonComponents.kt` (`PdfOptionsDialog` PDF + Excel actions)
- `app/src/main/java/com/example/ui/components/CashBalanceEditor.kt` (Cash Adjustment Audit PDF + Excel export)
- `app/src/main/java/com/example/ui/screens/report/ReportScreen.kt` (Monthly Business Statement card/navigation)
- `app/src/main/java/com/example/ui/screens/report/BusinessOverviewScreen.kt` (Overview + 11th Entry History PDF/Excel export)
- `app/src/main/java/com/example/ui/screens/report/BalanceSheetTab.kt` (Balance Sheet PDF/Excel export)
- `app/src/main/java/com/example/ui/screens/report/CollectionHistoryTab.kt` (Collection History PDF/Excel export)
- `app/src/main/java/com/example/ui/screens/report/CustomerCreditDueTab.kt` (Bulk Dues + Individual Statement PDF/Excel export)
- `app/src/main/java/com/example/ui/screens/report/ExpensesTab.kt` (Expenses PDF/Excel export)
- `app/src/main/java/com/example/ui/screens/report/WithdrawalTab.kt` (Partner Withdrawals PDF/Excel export)
- `app/src/main/res/values/strings.xml` (reporting string resources)

### Created & Updated Tests, Inventories, and Handoff Documentation
- `app/src/test/java/com/example/data/reporting/ReportingProjectionEnginePhase1Test.kt`
- `app/src/test/java/com/example/ReportingProjectionEnginePhase1Test.kt`
- `app/src/test/java/com/example/ReportingPhase2UiAndIntegrationTest.kt`
- `app/src/test/java/com/example/ReportingPhase3PdfAcceptanceTest.kt`
- `app/src/test/java/com/example/ReportingPhase4ExcelAcceptanceTest.kt`
- `app/src/test/java/com/example/ProductionDataProtectionVerificationTest.kt`
- `app/src/test/java/com/example/FinalReleaseCandidateRegressionTest.kt`
- `app/src/test/java/com/example/SafeAndroidTextToolbarTest.kt`
- `app/src/test/java/com/example/AuthConfigurationErrorMappingTest.kt`
- `app/src/androidTest/java/com/example/DeviceEmulatorIntegrationTest.kt` (retire replica apps without `FirebaseApp.delete()`)
- `app/src/androidTest/java/com/example/CashBalanceCloudDeviceTest.kt` (sign out `ownerAuth` cleanly before Firestore termination)
- `docs/regression/interaction-inventory.json`, `docs/regression/interaction-inventory.csv`, `docs/regression/asset-inventory.json`, `docs/handbook/test-suite-inventory.json`
- `handoff/README.md`, `handoff/required-private-files.json`
- `docs/releases/1.0.19/release-notes.md`, `docs/releases/1.0.19/release-candidate-manifest.json`, `docs/releases/1.0.19/samples/*`

---

## 4. Authorized Release-Machine Build Instructions (Signed Production APK)

> **Before building:** Confirm on your release records/Play Console/installed owner phones that no higher `versionCode >= 20` has already been distributed. Never uninstall or clear data on live customer phones; install `1.0.19` (`versionCode 20`) strictly as an **in-place update**.

1. **Obtain the clean release-candidate source**
   - Extract `.build-outputs/AIDHUNT-TRAC-1.0.19-rc-source.zip` (or push this verified snapshot to a separate branch such as `release/1.0.19-rc` — **do not overwrite `main` without review**).
   - Confirm `app/build.gradle.kts` declares `applicationId = "com.aistudio.aidhunttrac.cedlir"`, `versionCode = 20`, and `versionName = "1.0.19"`.
2. **Restore private production files (outside Git)**
   - Place the real production Firebase Android config downloaded from Firebase Console (`trac-aidhunt`) at:
     `app/src/release/google-services.json`
   - Keep `keystore.properties` and the original release keystore `.jks` (certificate SHA-256 `ae954fdb33bb43c6781a6e91f615ea8c7861e4a8c5d65a5c0ea878c693db20a5`) outside the repository directory (e.g., `C:\protected-trac\keystore.properties` or `/protected-trac/keystore.properties`).
3. **Run release build & lint with the original signing key**
   - **Windows (PowerShell):**
     ```powershell
     $env:TRAC_SIGNING_PROPERTIES = 'C:/protected-trac/keystore.properties'
     .\gradlew.bat :app:validateReleaseCredentials :app:assembleRelease :app:lintRelease "-PreleaseSigningProperties=$env:TRAC_SIGNING_PROPERTIES" --max-workers=2 --no-configuration-cache
     ```
   - **Linux / macOS:**
     ```sh
     export TRAC_SIGNING_PROPERTIES="/protected-trac/keystore.properties"
     ./gradlew :app:validateReleaseCredentials :app:assembleRelease :app:lintRelease "-PreleaseSigningProperties=$TRAC_SIGNING_PROPERTIES" --max-workers=2 --no-configuration-cache
     ```
4. **Verify the signed APK before physical-phone installation**
   - Artifact output path: `app/build/outputs/apk/release/app-release.apk`
   - Verify signing certificate and package metadata using `apksigner` / `aapt2` (from Android SDK build-tools):
     ```sh
     apksigner verify --print-certs --verbose app/build/outputs/apk/release/app-release.apk
     aapt2 dump badging app/build/outputs/apk/release/app-release.apk | grep -E "package:|sdkVersion|targetSdkVersion"
     ```
   - Confirm:
     - Package name = `com.aistudio.aidhunttrac.cedlir`
     - `versionCode='20'`, `versionName='1.0.19'`
     - Signer certificate SHA-256 = `ae954fdb33bb43c6781a6e91f615ea8c7861e4a8c5d65a5c0ea878c693db20a5`
     - `SHARED_PARTNER_JOB_DELETION=true`, `DEBUG=false`, `DEVICE_TEST=false`, `LIVE_TEST=false`, `PHYSICAL_TEST=false`

---

## 5. Sample PDF and XLSX Reports

Representative non-production sample reports generated directly from `ReportingProjectionEngine` + `PdfGeneratorHelper` + `ExcelGeneratorHelper` are bundled in `docs/releases/1.0.19/samples/`:
- `Sample_Monthly_Business_Statement.pdf` (multi-page Monthly Business Statement PDF)
- `Sample_Monthly_Business_Statement.xlsx` (multi-sheet OpenXML Monthly Business Statement workbook)
- `Sample_Business_Overview.pdf`
- `Sample_Business_Overview.xlsx`
- `Sample_Entry_History.pdf`
- `Sample_Entry_History.xlsx`

(Previous Phase 3 page-render PNG samples are also retained in `app/src/test/screenshots/phase3_pdf_samples/`.)

---

## 6. Executed Verification Results & Outstanding Limitations

### Passed in Release Candidate (`1.0.19` / `versionCode 20`)
- `:app:compileReleaseKotlin`: **PASSED** (0 errors)
- `:app:lintRelease`: **PASSED** (0 lint errors)
- `:app:compileDeviceTestKotlin` & `:app:compileDeviceTestAndroidTestKotlin`: **PASSED**
- Full Host CI Unit Partitions (`scripts/ci-tests.gradle`):
  - `compose` partition (29 test classes, including `DurablePartnerLabelUiTest` 4/4 & `AuthConfigurationErrorMappingTest` 3/3): **PASSED**
  - `unit` partition (63 test classes, including `FinalReleaseCandidateRegressionTest` 7/7, `SafeAndroidTextToolbarTest` 3/3, `ReportingProjectionEnginePhase1Test`, `ReportingPhase3PdfAcceptanceTest`, `ReportingPhase4ExcelAcceptanceTest`, `WorkspaceRequestFenceTest` 5/5): **PASSED**
  - `database` partition (25 test classes, including `ProductionDataProtectionVerificationTest` 4/4 & `RoomMigrationChainTest` 10/10): **PASSED**
- Python Repository & Policy Harnesses:
  - `python3 -m unittest discover -s scripts -p "test_*.py"`: **111/111 PASSED**
  - `python3 scripts/interaction_inventory.py --check`: **PASSED** (1215 callback candidates aligned)
  - `python3 scripts/suite_inventory.py --check`: **PASSED** (137 unit classes, 26 backend files, 9 runnable / 3 blocked instrumentation tests, 0 errors)
- Signing Gate Enforcement:
  - `:app:validateReleaseCredentials`: **FAILED CLOSED AS EXPECTED** in sandbox due to intentional absence of private `keystore.properties` / original `.jks` (`no fallback is permitted`).

### Outstanding Verification Limitations (Not Run in Cloud Sandbox)
1. **GitHub Branch Push & Live GitHub Actions CI**: **NOT EXECUTED FROM SANDBOX** — this environment has no `.git` metadata or GitHub credentials. Transfer `.build-outputs/AIDHUNT-TRAC-1.0.19-rc-source.zip` cleanly to `release/1.0.19-rc` (without overwriting `main`) and verify the full GitHub Actions workflow (`android-ci.yml`) including `device-integration`.
2. **Signed Release APK Assembly (`:app:assembleRelease`)**: **NOT PRODUCED** — private `app/src/release/google-services.json`, `keystore.properties`, and original signing key (SHA-256 `ae954fdb33bb43c6781a6e91f615ea8c7861e4a8c5d65a5c0ea878c693db20a5`) are absent by security policy. Must be executed on the authorized release machine.
3. **Physical Android Device / ADB Acceptance Testing**: **NOT TESTED** — no physical phone or ADB is connected in this cloud environment. In-place upgrade installation over `1.0.18` (`versionCode 19`), real Google Sign-In/OTP on `trac-aidhunt`, live sync with production Firestore, and Share/Download PDF & `.xlsx` UX on Android OS must be verified on a physical phone before general customer rollout.
4. **Full Android Emulator / Firebase Emulator Matrix (`outbox` / `androidTest`)**: Instrumentation tests compile cleanly (`:app:compileDeviceTestAndroidTestKotlin`) in the sandbox, while live execution of `outbox` and `connectedDeviceTestAndroidTest` (`DeviceEmulatorIntegrationTest` + `CashBalanceCloudDeviceTest`) requires GitHub Actions or local Firebase + Android emulators.
