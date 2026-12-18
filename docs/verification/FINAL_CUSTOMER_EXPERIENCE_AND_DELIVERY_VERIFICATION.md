# AIDHUNT TRAC — Final Release Acceptance & Delivery Verification Report

**Report Date:** 2026-12-17  
**Prompt Baseline:** Final Release Acceptance (`17-12-2026`) / Phase 0–11 Customer Experience Master (`16-12-2026`)  
**App Identity:** `com.aistudio.aidhunttrac.cedlir` (`versionName = "1.0.19"`, `versionCode = 20`)  
**Isolated Device-Test Identity:** `com.aistudio.aidhunttrac.cedlir.devicetest` (`versionName = "1.0.19-emulator"`, `demo-aidhunt-v16`)  
**Release Status:** **CONDITIONAL CANDIDATE READY FOR FINAL EXTERNAL GATES — PRODUCTION DISTRIBUTION HELD**

---

## 1. Phase 0–11 Acceptance Matrix

| Phase | Requirement Scope | Implementation & Evidence | Status |
|---|---|---|---|
| **Phase 0** | Baseline preservation & live production protection | `CashBalanceStatus.Recorded`, automatic running IST cash, `trac-aidhunt` read-only, Room `v24` (`aidhunt_trac_v4.db`), `firestore.rules` untouched, `partnerAdvanceEnabled = false`, `newLoanTransactionsEnabled = false` | **PASSED** |
| **Phase 1** | Familiar EN/TA terminology preserved | Retained `Home`, `Reports`, `Account`, `New Entry`, `Old Entry`, `Total Recorded`, `Total Collected`, `Total Due`, `Available Business Balance`, `Expenses`, `Withdrawal` / `Partner Withdrawal`, `Balance Sheet`, `Collection History`, `Customer Dues`, `Adjust Cash`, `History` | **PASSED** |
| **Phase 2** | Combined collections & single `Business Profit` | Combined collections under `Total Collected`; standardized **`Business Profit`** (`totalOperatingNet`, Tamil `வணிக லாபம்`); removed competing `cashOnlyNet` / `"Period Cash Net"` / `"Cash Received Less Business-Paid Expenses"` / `"வணிகச் செலவு கழித்த பின்"` summary rows in UI, PDF, and Excel | **PASSED** |
| **Phase 3** | Expandable exact-paise `View Balance Details` | Implemented collapsed-by-default `ViewBalanceDetailsCard` driven by `AvailableBalanceBreakdown` (`Long` paise reconciliation, `reconcilesExactly == true`, `reconciliationDeltaPaise == 0L`) with deep-links to Collections, Expenses, Withdrawals, and Cash History | **PASSED** |
| **Phase 4** | Simplified Home cash card | Removed `Confirm Cash` (`btn_confirm_cash_balance`), `"Physical cash not confirmed"`, and `"Last confirmed cash: Not confirmed yet"`; preserved `From transactions`, `Cash corrections`, `Adjust Cash`, `History`, and `View Balance Details` | **PASSED** |
| **Phase 5** | Separated Adjust Cash vs read-only History & overview cleanup | Focused `AdjustCashBalanceDialog` (amount, preset reasons, save/cancel) separated from strictly read-only `CashAdjustmentHistoryDialog`; removed inline `balanceDisplayControls()` from `BusinessOverviewScreen` | **PASSED** |
| **Phase 6** | Simplified Reports & concise All-Time presentation | Simplified `BusinessOverviewScreen`, `MonthlyStatementSections`, `BalanceSheetTab`, `ReportScreen` Monthly Statement subtitle, clarified `Driver / Operator Earnings` (`Recorded work value by driver / operator (not personal payout)`), omitted redundant All-Time `Opening Cash: ₹0` in UI/PDF/Excel while preserving Opening/Closing Cash on bounded scopes | **PASSED** |
| **Phase 7** | Partnership role presentation | All partnership workspace members including creator (e.g., `Muniyappan (Partner)` / `பங்குதாரர்`) render as `Partner` across Home, Reports, PDFs, and Excel while preserving `ownerUid` and `ROLE_OWNER` authorization; single-owner workspaces retain `Owner` | **PASSED** |
| **Phase 8** | Creator-only business notification control | Enforced `OwnerActivityPolicy.isOriginalWorkspaceCreator` (`uid == workspace.ownerUid && ROLE_OWNER`) across UI, ViewModel, Repositories, Firestore listeners, Push (`OwnerActivityPush`), `OwnerVisit`, and `firestore.rules` (`owner(ws)`); Muniyappan creator access preserved, non-creator Partners blocked at data & rules boundaries | **PASSED** |
| **Phase 9** | Cross-surface PDF & Excel alignment | Standardized `"Cash Corrections (N)"`, `"Business Profit"`, `"Partner"`, Indian `(2,2,3)` grouping, and omitted All-Time opening cash across `PdfReportBuilders.kt` and `ExcelReportBuilders.kt` | **PASSED** |
| **Phase 10** | Zero-skip Android + Firestore Emulator suite & visual checks | Executed **1,072 / 1,072** Android JVM + Robolectric + Compose + Firestore Emulator tests (`0` failed, **`0` skipped**); regenerated & validated `interaction-inventory` (`1,490` candidates) and `suite_inventory` (`0` errors); inspected Roborazzi PNGs | **PASSED** (Android + Python + Pure Node); **ENV-BLOCKED** (npm-dependent Node backend/rules, `androidTest` device, physical printer) |
| **Phase 11** | Frozen candidate artifacts, checksums, sync check & release hold | Archived frozen source zip (`816` files), synchronized `debug` + `deviceTest` APKs, verified `.build-outputs/app-debug.apk` parity & DEX symbols, preserved release signing boundaries, held production rollout | **READY FOR EXTERNAL GATES** |

---

## 2. Complete Test Inventory Reconciliation (1,072 Android vs. Prior 1,721 Composite Inventory)

No automated coverage was removed or weakened. The previously reported **`1,721`** count (`QA_ZERO_SKIP_RELEASE_VERIFICATION_REPORT.md`, 2026-12-15) was a **composite sum of 4 separate suites**, whereas **`1,040 + 32`** measured **only the Android Gradle `:app:testDebugUnitTest` partition** (`148` classes, up `+39` tests from the prior `1,033` across `144` classes):

| Suite Partition | Prior Baseline (`15-12-2026`) | Current Frozen Candidate (`17-12-2026`) | Delta / Coverage Integrity | Execution Status in Current Container |
|---|---:|---:|---|---|
| **Android `:app:testDebugUnitTest`** (JVM + Robolectric + Compose + PDF/Excel + Room Migrations) | `1,001` (`138` classes) | **`1,040`** (`142` classes) | **`+39` new tests added; 0 removed/weakened** | **1,040 PASSED, 0 FAILED, 0 SKIPPED** |
| **Android Firestore Emulator Tests** (`*EmulatorTest.kt`: 6 classes) | `32` (`6` classes) | **`32`** (`6` classes) | Same 32 tests preserved verbatim | **32 PASSED, 0 FAILED, 0 SKIPPED** (executed against `/opt/firebase-emulators/cloud-firestore-emulator-v1.22.0.jar` on `127.0.0.1:18180`, project `demo-aidhunt-v16`, `--rules firestore.rules`) |
| **Subtotal — Android Unit + Robolectric + Emulator Suite** | **`1,033`** (`144` classes) | **`1,072`** (`148` classes) | **`+39` tests** | **`1,072` EXECUTED, `1,072` PASSED, `0` FAILED, `0` SKIPPED** |
| **Python Repo Guard Unit Tests** (`python3 -m unittest discover -s scripts -p "test_*.py"`) | `111` | **`111`** | Intact (`0` removed) | **111 PASSED, 0 FAILED** |
| **Backend & Cloudflare Worker Tests** (`functions/` + `cloudflare/`, 9 files) | `146` | `9` files tracked by `suite_inventory` | `0` removed/weakened; `scripts/suite_inventory.py --check` reports `backendFiles = 27`, `errors = []` | **70 PASSED / 2 ENV-BLOCKED** when invoked directly (`node --test`); `functions/node_modules` & `cloudflare/node_modules` are absent in offline container (see Section 8) |
| **Firebase Security Rules Tests** (`security-tests/` + emulator integration JS, 18 files) | `431` | `18` files tracked by `suite_inventory` | `0` removed/weakened; intact on disk | **ENV-BLOCKED** (`security-tests/node_modules` absent in offline container; executes in GitHub CI `backend` job after `npm ci`) |
| **Android Instrumentation (`app/src/androidTest/`)** | `12` classes (`58` methods: `9` runnable / `52` methods + `3` plan-blocked / `6` methods) | `12` classes (`58` methods: `9` runnable / `3` blocked) | Intact per `scripts/instrumentation-plan.json` | **ENV-BLOCKED** (`adb devices` returns 0 devices/emulators in headless container) |

### Executed Firestore Emulator Tests (32 / 32 Passed, 0 Skipped)
Executed cleanly against local isolated Cloud Firestore Emulator (`127.0.0.1:18180`, project `demo-aidhunt-v16`, `firestore.rules`):
- `AtomicCashOperationEmulatorTest`: **4 / 4 passed**
- `FirebaseOnlyDeletionEmulatorTest`: **21 / 21 passed**
- `OwnerVisitCloudEmulatorTest`: **2 / 2 passed**
- `Phase53DeletionEmulatorTest`: **1 / 1 passed**
- `Stage3AtomicOperationEmulatorTest`: **3 / 3 passed**
- `Stage4NotificationOperationEmulatorTest`: **1 / 1 passed**

### Static & Guard Checks Verified
- `python3 scripts/suite_inventory.py --check --output ci-reports/test-suite-inventory.json`: **PASSED** (`unitClasses = 148`, `backendFiles = 27`, `instrumentationRunnable = 9`, `instrumentationBlocked = 3`, `errors = []`).
- `python3 scripts/interaction_inventory.py` & `--check`: **PASSED** (`1,490` callback/control candidates indexed and verified with zero drift; UI control list updated to match simplified Home/Report controls).
- `python3 scripts/publication_guard.py`: **ENV-BLOCKED** only because `.git` metadata does not exist in this container (`fatal: not a git repository`).

---

## 3. Independent Financial Reconciliation Evidence

Verified across deterministic integer-paise arithmetic (`BigDecimal` + `RoundingMode.HALF_UP`, `Long` paise) in `CustomerExperienceAndNotificationVerificationTest`, `FinalAutomaticCashAndReportingVerificationTest`, `CashVerificationAndTerminologyAuditTest`, `ReportingPhase3PdfAcceptanceTest`, and `ReportingPhase4ExcelAcceptanceTest`:

### A. Cross-Surface Exact Paise Reconciliation (`CustomerExperienceAndNotificationVerificationTest`)
- **Work Billed:** `₹40,000.00` | **Pending Customer Due:** `₹7,100.00`
- **Total Collected (`Total Collected`):** `₹32,900.00` = Cash `₹30,900.00` + Digital (UPI) `₹2,000.00`
- **Operating Expenses:** `₹2,110.00` = Business Paid `₹1,210.00` + Personally Paid (`I Paid`) `₹900.00`
- **`Business Profit`:** `₹32,900.00 - ₹2,110.00 = ₹30,790.00`
- **Partner Withdrawals:** `₹28,500.00` | **Confirmed Cash Corrections:** `-₹690.00`
- **Direct Cash Identity:** `₹30,900.00 - ₹1,210.00 - ₹28,500.00 - ₹690.00 = ₹500.00`
- **`View Balance Details` Identity:** `Business Profit (₹30,790) + Personally Paid (₹900) - Digital UPI (₹2,000) - Partner Withdrawals (₹28,500) + Cash Corrections (-₹690) = ₹500.00`
- **Exact Paise Assertions:** `reconcilesExactly == true`, `reconciliationDeltaPaise == 0L`, plus fractional paise test (`₹1,234.56 - ₹345.67 = ₹888.89`, `deltaPaise == 0L`).
- Matches identically across Home (`AvailableBalanceBreakdown`), Monthly Business Statement (`Business Profit` & `Closing Cash`), Balance Sheet Tab, Business Overview Tab, My Account, PDF exports, and Excel workbooks (Sheets `1. Business Summary`, `7. Partner Accounts`, `8. Cash Reconciliation`, `Balance Sheet`).

### B. Multi-Period Running Chain & PMS-Scale Synthetic Reference (`FinalAutomaticCashAndReportingVerificationTest`)
- **All-Time:** Collections `₹2,23,060` (`₹2,21,060` Cash + `₹2,000` UPI), Business Paid `₹1,91,370`, I Paid `₹4,400`, Withdrawals `₹28,500`, Transaction Cash `₹1,190`, 11 Confirmed Cloud Adjustments = `-₹690` -> `Recorded(₹500.00)`.
- **December 2025:** `Opening Cash = Recorded(₹22,090.00)` -> Inflows `₹32,900` - Business Paid `₹25,300` - Withdrawals `₹28,500` - Adjustments `₹690` -> `Closing Cash = Recorded(₹500.00)`.
- **January 2026:** Zero January activity -> `Opening Cash = Recorded(₹500.00)` -> `Closing Cash = Recorded(₹500.00)`.
- **IST Boundary Invariance:** Verified under `America/Los_Angeles` timezone (`23:59 IST` / `00:05 IST`) with zero day-boundary shift and `300 x ₹0.33 = ₹99.00` exact paise accumulation.

---

## 4. Creator-Only Notification Authorization Verification (Defense-in-Depth)

Verified **beyond visual hiding** across Firestore Rules, Firebase listeners, Repository/DAO queries, ViewModel state, Push routing, and UI chrome (`CustomerExperienceAndNotificationVerificationTest.businessNotificationsAreStrictlyRestrictedToOriginalWorkspaceCreator` + `OwnerVisitCloudEmulatorTest` + `Stage4NotificationOperationEmulatorTest`):

1. **Firestore Security Rules (`firestore.rules:20-23, 1254-1290`):**
   - `owner(ws)` requires **both** active `OWNER` membership **and** `get(.../workspaces/{ws}).data.ownerUid == request.auth.uid`.
   - `ownerActivityEvents` and `auditEvents` allow `read` strictly if `owner(ws)`.
   - `notifications` allow `read` only if `owner(ws) || (partner(ws) && resource.data.recipientUid == request.auth.uid)`; partners cannot read owner-targeted events, and `OwnerVisitCloudEmulatorTest` confirms emulator denial for partner (`403` / failure) and foreign accounts while authorizing the workspace creator.
2. **Firestore Realtime Listeners (`WorkspaceRepository.kt:1119-1130`, `FirestoreRepository.kt:759-776`):**
   - `creatorOwnerWorkspaceIds` includes a workspace only when `currentUserRole == ROLE_OWNER` AND `workspace.ownerUid == currentAuthUid`. Non-creator Partners and Operators never attach `wsRef.collection("notifications")` listeners or trigger `onOwnerLedgerChanged`.
3. **Repository & DAO Authorization (`WorkspaceRepository.kt:3351-3465`):**
   - `isCurrentOriginalOwner(key)` verifies `getEffectiveActorUid() == key.ownerUid`, active workspace match, verified workspace context, `isOwnerOfWorkspace`, and `workspace.ownerUid == uid`.
   - `getVisibleNotificationsFlow`, `notificationVisible`, `markNotificationRead`, and `markAllNotificationsRead` enforce creator UID + `OWNER` gating directly at repository/DAO boundaries; verified that spoofed partner calls return empty flows and cannot mutate Muniyappan's unread notification state.
4. **ViewModel, Push & UI (`OwnerActivityPolicy.kt`, `MainViewModel.kt:673-745`, `MainActivity.kt`):**
   - `OwnerActivityPolicy.isOriginalWorkspaceCreator` returns `false` for invited Partners (`uid != workspace.ownerUid`), Operators, spoofed `ROLE_OWNER` with non-creator UID, switched non-owned workspaces, or blank/null UIDs.
   - Preserves Muniyappan's authorized creator access (`uid == workspace.ownerUid && ROLE_OWNER`) for bell icon (`notification_bell_button`), unread badge (`notification_unread_badge`), `NotificationPanelSheet`, `OwnerVisit`, and `OwnerActivityPush`.

---

## 5. Frozen Source Archive & APK Fingerprints (Exact Paths, Sizes & SHA-256)

Recorded in `.build-outputs/CHECKSUMS.sha256` from the exact frozen release candidate source tree:

| Deliverable | Variant / Scope | Exact Path | Size (bytes) | SHA-256 |
|---|---|---|---:|---|
| **Frozen Source Archive** (`816` clean source/test/script/doc files; excludes build outputs, keystores, `.env`, production `google-services.json`) | Source Snapshot | `.build-outputs/AIDHUNT-TRAC-qa-verified-source.zip` | `28,850,690` | `eda272d6935afb1eb957436d3d2a211732f9a1f68ce525ae3ea15b87304cc200` |
| **Debug APK** (AI Studio Streaming Emulator runtime output — debug-signed, NOT for customer release) | `debug` (`com.aistudio.aidhunttrac.cedlir`, `1.0.19`, `v20`, `trac-aidhunt`) | `.build-outputs/app-debug.apk` & `app/build/outputs/apk/debug/app-debug.apk` | `35,155,219` | `670627b7a23654c59f75a3369004a6bee3626aac8042163b8fff69411bb3b5a3` |
| **Isolated Device-Test APK** (non-production isolated `.devicetest` / `demo-aidhunt-v16`) | `deviceTest` (`com.aistudio.aidhunttrac.cedlir.devicetest`, `1.0.19-emulator`, `v20`, `demo-aidhunt-v16`) | `.build-outputs/AIDHUNT-TRAC-qa-verified-ISOLATED-DEVICETEST.apk` & `app/build/outputs/apk/deviceTest/app-deviceTest.apk` | `34,368,201` | `80914465271c4d02404ac4648beea6a9bacfa1287877e0c0bd8af9f22819159c` |

Both APKs were verified via ZIP DEX bytecode scan to contain the synchronized final release candidate symbols:
- `View Balance Details`: **Present** (`true`)
- `Business Profit`: **Present** (`true`)
- `Cash Corrections`: **Present** (`true`)
- `CashBalanceStatus$Recorded`: **Present** (`true`)
- `isOriginalWorkspaceCreator`: **Present** (`true`)

---

## 6. Streaming Emulator Synchronization Status (Honest Assessment)

- **What was directly verified:** `.build-outputs/app-debug.apk` (the exact artifact consumed by the AI Studio Streaming Emulator platform) is **byte-identical** (`SHA-256: 670627b7a23654c59f75a3369004a6bee3626aac8042163b8fff69411bb3b5a3`) to `app/build/outputs/apk/debug/app-debug.apk` and contains all final DEX markers above.
- **What cannot be verified from inside the container:** `adb devices` reports **0 attached devices/emulators** in this headless container, and the container has no direct ADB connection into the browser's Streaming Android Emulator VM. Per AI Studio platform behavior, the streaming emulator re-installs `.build-outputs/app-debug.apk` automatically after the agent turn finishes.
- **Required visual confirmation on Streaming Emulator after this turn:** Confirm Home no longer displays `Confirm Cash` or `"Last confirmed cash: Not confirmed yet"`, shows `Adjust Cash`, `History`, `View Balance Details`, and shows `Muniyappan (Partner)` in Monthly Statement / Business Overview without hiding Muniyappan's creator notification bell.

---

## 7. Roborazzi Visual Verification Evidence (Isolated Synthetic Offline Fixtures)

All PNGs below are Robolectric/Roborazzi Compose renders (never interactive emulator screenshots and zero writes to live `trac-aidhunt`):
- **`app/build/outputs/cx_screenshots/` (7 PNGs):** `cx_01_home_collapsed.png`, `cx_02_home_expanded_details.png`, `cx_03_adjust_cash_dialog.png`, `cx_04_cash_history_readonly_dialog.png`, `cx_05_monthly_statement_overall.png`, `cx_06_balance_sheet_overall.png`, `cx_07_partner_header_no_bell.png`.
- **`app/build/outputs/cash-verification-audit-evidence/` (8 PNGs + 4 PDFs + 2 XLSX):** `01_home_cash_card_calculated_not_confirmed.png` through `08_my_account_partner_view.png`, plus `sample_monthly_business_statement.{pdf,xlsx}`, `sample_balance_sheet.{pdf,xlsx}`, `sample_business_overview.pdf`, `sample_partner_account_statement.pdf`.
- **`app/build/outputs/visual-acceptance/screenshots/` (17 PNGs):** All report screens, export dialog, and PDF page previews (`01_reports_main_menu.png` through `pdf_preview_monthly_statement_p1.png`).

---

## 8. Remaining Environmental Blockers & Mandatory External Release Gates

Production distribution is **HELD** until all five external gates below are completed outside this headless container:

1. **Physical Bluetooth Thermal Printer Acceptance:** Verify real 58 mm / 80 mm Bluetooth Classic SPP pairing, Tamil & English Unicode legibility, 1–3 copy timing pauses, cover-open / out-of-paper handling, and reconnect behavior on actual printer hardware.
2. **Real Android Device / Emulator Instrumentation (`app/src/androidTest/`):** Execute the `9` CI-runnable instrumentation classes (plus separately scoped harnesses for the `3` plan-blocked classes in `scripts/instrumentation-plan.json`) on an actual Android emulator/device with Firebase Auth & Firestore emulators (`adb devices` currently empty in container).
3. **GitHub Actions CI Green Run (`.github/workflows/android-ci.yml`):** Push the release candidate branch in a full Git repository with GitHub Actions so `inventory` (`publication_guard.py`), `static-checks` (`lintDebug`), `android-tests` (`[unit, database, compose, outbox]`), `backend` (`npm ci` + Firestore Emulator running all 146 backend & 431 rules tests), `worker-build`, and `device-integration` all execute green.
4. **Original Production Release Signing (`keystore.properties`):** Sign `:app:assembleRelease` / `:app:bundleRelease` exclusively using the external production keystore credentials (`keystore.properties` / `-PreleaseSigningProperties`) enforced by `validateReleaseCredentials` in `app/build.gradle.kts`. **Never distribute `app-debug.apk` (debug-signed) or `app-deviceTest.apk` to production customers.**
5. **Production Boundaries Preserved & Verified Intact:**
   - Live Firebase project `trac-aidhunt`: **Zero financial writes or mutations performed** (`app/src/debug/google-services.json` & `release/google-services.json` remain untouched).
   - Room schema: **`version = 24` (`aidhunt_trac_v4.db`) preserved** (Room v25 NOT activated).
   - Live `/firestore.rules`: **Untouched & NOT deployed**.
   - Workspace ownership (`ownerUid`) & original `debug.keystore`: **Untouched**.
   - Feature gates: `FinancialFeatureAvailability.partnerAdvanceEnabled == false`, `FinancialFeatureAvailability.newLoanTransactionsEnabled == false`.

---

**STOP — RELEASE HELD PENDING EXTERNAL HARDWARE, DEVICE INSTRUMENTATION, GITHUB CI, RELEASE KEYSTORE SIGNING & OWNER APPROVAL.**
