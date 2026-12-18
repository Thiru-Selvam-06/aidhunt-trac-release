# AIDHUNT TRAC — Emulator Build Synchronization, Live UI Verification & Implementation Gap Audit Report

**Audit Date:** 15-12-2026  
**Environment Note (Explicit Limitation):** This build container is a headless Linux environment with **no local Android Emulator or ADB access**. The AI Studio Streaming Android Emulator refreshes and installs `.build-outputs/app-debug.apk` automatically after compilation completes at turn end. All visual PNG captures listed in Section 7 are **Robolectric + Roborazzi renders of the actual production Jetpack Compose screens** — they are explicitly NOT interactive Android Emulator screenshots.

---

## 1. Confirmed Root Cause of Outdated Emulator UI

Forensic binary/DEX inspection established two distinct causes:

1. **Primary Root Cause — Stale Emulator APK (`.build-outputs/app-debug.apk`) Sharing Identical Version Metadata:**
   - The previously running emulator APK at `.build-outputs/app-debug.apk` (`33 MB`, SHA-256 `2a7c83a6bd4253f90b6c6c80a1082386d725b59db31b16e58abde3095f6d6c1f`) shared `applicationId = com.aistudio.aidhunttrac.cedlir`, `versionName = "1.0.19"`, and `versionCode = 20`, but **predated all Phase 0–10 features** (`default_workspace_banner = False`, `ConfirmCashBalanceDialog = False`, `MyAccountScreen = False`, `UnifiedCashProjection = False`, `By Customer = False`, `copyPauseSeconds = False`).
   - Meanwhile, the previously verified QA APK (`AIDHUNT-TRAC-qa-verified-ISOLATED-DEVICETEST.apk`, SHA-256 `0966e31552a9707a8d43e4ad8b3eb3044769ea6ccfbccff020153caf71ab4e3c`) was built under the separate isolated `deviceTest` variant (`com.aistudio.aidhunttrac.cedlir.devicetest`, connected to `demo-aidhunt-v16`).
2. **Secondary Root Cause — Real UI & Formatting Gaps Found in the Upgraded Source:**
   - **Western currency grouping:** `formatInr` and `formatInrWithDecimals` (`CommonComponents.kt`) used `Locale.US` (`%,.0f` / `%,.2f`), producing `₹1,089,201` and `₹866,141` across Home, Reports, My Account, Partner cards, Withdrawal dialogs, and PDFs; `ExcelWorkbookEngine.kt` also used Western `#,##0.00` formatting for `NUMFMT_CURRENCY_INR`.
   - **Home Available Business Balance card missing breakdown & status:** `HomeScreen.kt` rendered only a single total with static `"Cash in hand"` subtitle and small text buttons; it did not display transaction-calculated cash, confirmed cash adjustments delta, last confirmed cash & timestamp, cash freshness status pill, or dedicated Confirm Cash / Adjust Cash / History controls.
   - **Home Total Recorded subtitle truncation:** `"$recordedCustomerCount Customers · $recordedJobCount Job entries (all time)"` with `maxLines = 1` in `MetricCard` truncated to `"111 Customers · 313 Job en..."`.

---

## 2. Build Identity Comparison (Before vs. After)

| Artifact | Variant | Application ID | Firebase Project | Version | Size (bytes) | SHA-256 | Phase 0–10 + Audit Fixes in DEX |
|---|---|---|---|---|---:|---|---|
| Previous `.build-outputs/app-debug.apk` (stale emulator build) | `debug` | `com.aistudio.aidhunttrac.cedlir` | `trac-aidhunt` (LIVE) | `1.0.19` (`20`) | ~33 MB | `2a7c83a6bd4253f90b6c6c80a1082386d725b59db31b16e58abde3095f6d6c1f` | **NO** (0/9 markers) |
| Previous `AIDHUNT-TRAC-qa-verified-ISOLATED-DEVICETEST.apk` | `deviceTest` | `com.aistudio.aidhunttrac.cedlir.devicetest` | `demo-aidhunt-v16` (ISOLATED) | `1.0.19-emulator` (`20`) | ~34 MB | `0966e31552a9707a8d43e4ad8b3eb3044769ea6ccfbccff020153caf71ab4e3c` | Partial (pre-Indian-grouping & Home breakdown fixes) |
| **Updated `app/build/outputs/apk/debug/app-debug.apk` & `.build-outputs/app-debug.apk`** | `debug` | `com.aistudio.aidhunttrac.cedlir` | `trac-aidhunt` (LIVE) | `1.0.19` (`20`) | `36,183,877` | `5252711207306ce0241ba93c9f4a3e56f58da0a0622b78bdba34b627d69e086a` | **YES (9/9 markers)** |
| **Updated `.build-outputs/AIDHUNT-TRAC-qa-verified-ISOLATED-DEVICETEST.apk`** | `deviceTest` | `com.aistudio.aidhunttrac.cedlir.devicetest` | `demo-aidhunt-v16` (ISOLATED) | `1.0.19-emulator` (`20`) | `34,318,513` | `9785ea2ae80dd1d360b9d0494ca0e7e1db9268a429255e3c847fa56ae42d3e9d` | **YES (9/9 markers)** |
| **Updated `.build-outputs/AIDHUNT-TRAC-qa-verified-source.zip`** | Source | N/A | N/A | `1.0.19` | `24,266,257` | `07f9a333c65c4f0831dda7ffab6c38739f28043b9981f3503b596ec03e837baf` | 785 source files (clean, no keystores/`.env`) |

**Active Database & Production Safety Boundaries Verified:**
- Room database filename: `aidhunt_trac_v4.db`, schema version **24** (Room v25 NOT activated).
- Live `/firestore.rules`: untouched (proposed rules NOT deployed).
- Feature flags in `FinancialFeatureAvailability.kt`: `partnerAdvanceEnabled = false`, `newLoanTransactionsEnabled = false`.
- Existing production app was NOT uninstalled; no Room data, pending sync queue, or signing configs were modified.

---

## 3. Exact Source-Code Fixes Applied

1. **`app/src/main/java/com/example/ui/components/CommonComponents.kt`**
   - Implemented exact Indian digit grouping (`formatIndianIntegerDigits` / `formatIndianDecimal`) in `formatInr()` and `formatInrWithDecimals()` (`₹10,89,201`, `₹8,66,141`, `₹1,08,92,010.50`, `-₹14,903.34`) without modifying any stored numeric values. Propagates automatically to Home, Reports, My Account, Partner cards, Withdrawal dialogs, Cash Balance Editor, Notifications, and PDF reports (`PdfGeneratorHelper.formatInr` / `PdfReportBuilders`).
   - Updated `MetricCard` subtitle to `maxLines = 2` with balanced line height so counts never truncate on compact screens.
2. **`app/src/main/java/com/example/excel/ExcelWorkbookEngine.kt`**
   - Updated `NUMFMT_CURRENCY_INR` OOXML format code to `[>=10000000]₹##\,##\,##\,##0.00;[>=100000]₹##\,##\,##0.00;₹#,##0.00` for consistent Indian grouping in Excel, Google Sheets, and LibreOffice while retaining numeric cell storage.
3. **`app/src/main/java/com/example/ui/screens/home/HomeScreen.kt`**
   - Shortened `Total Recorded` subtitle to `"111 Customers · 313 Jobs"` (Tamil: `"111 வாடிக்கையாளர்கள் · 313 வேலைகள்"`) — zero truncation.
   - Upgraded `Available Business Balance` card with: authoritative cash headline, semantic freshness pill (`Confirmed cash`, `Last confirmed cash · Waiting to sync`, `Cash needs checking`, etc.), breakdown box (`From transactions`, `Confirmed cash adjustments` with edit count, `Last confirmed cash` with timestamp), explanatory status note when non-live, and dedicated `Confirm Cash`, `Adjust Cash`, and `History` actions.
4. **`app/src/main/java/com/example/MainActivity.kt` & `app/src/main/java/com/example/ui/components/CashBalanceEditor.kt`**
   - Connected `UnifiedCashProjection.project(...)`, reactive `CashConfirmationLocalStore.load(...).firstOrNull()` refresh on confirmation, and `focusHistoryInitially` scroll support in `CashBalanceEditor` when launched from Home `History`.
5. **`app/src/test/java/com/example/LiveUiSyncAndGapAuditTest.kt`**
   - Added targeted verification tests for Indian currency grouping across UI/PDF/Excel/Thermal, Home cash breakdown (live & cached offline), non-truncated counts, Collection History By Customer, My Account, Printer copy-pause, production safety gates, and Roborazzi visual captures.

---

## 4. Cash Reconciliation Investigation (`₹1,190` vs. `₹500`)

- **Why the emulator screenshot displayed `₹1,190`:**
  1. The emulator was running the pre-upgrade `.build-outputs/app-debug.apk` that lacked `UnifiedCashProjection`, so cached Firestore snapshots dropped server-committed cash adjustments (`-₹690` across historical confirmed revisions) and fell back to transaction-only cash (`₹1,190`).
  2. The live `debug` variant connects to production `trac-aidhunt` where real PMS data resides. No synthetic adjustments were created and `₹500` is **never hardcoded**.
- **Behavior in the synchronized build:**
  - `MainViewModel.availableAmount` and `HomeScreen` both project cash through `UnifiedCashProjection.project(...)` using `calculatedAvailableAmount` (`₹1,190`) + server-timestamped `cashBalanceAdjustments` (`-₹690` when `cashBalanceAdjustmentsV1` is active and verified, yielding `₹500`), preserving confirmed adjustments on cached snapshots with an explicit `"Last confirmed cash · Waiting to sync"` status pill instead of silently reverting to `₹1,190`.

---

## 5. Complete Feature Availability Matrix

| Feature Area | Sub-Feature | Status in Updated Build | Notes / Production Gate |
|---|---|---|---|
| **Home** | Tractor banner + local custom banner | Live & Connected | Present in synced `debug` & `deviceTest` APKs |
| **Home** | Indian currency formatting (`₹10,89,201`, `₹8,66,141`) | Live & Connected | Fixed in `CommonComponents.kt` |
| **Home** | Full customer & job count (`111 Customers · 313 Jobs`) | Live & Connected | Fixed (`MetricCard` `maxLines = 2`) |
| **Home** | Cash breakdown (From transactions, Confirmed adjustments, Last confirmed) | Live & Connected | Fixed & wired from `MainActivity` |
| **Home** | Cash status pill + Confirm Cash / Adjust Cash / History actions | Live & Connected | Wired to `ConfirmCashBalanceDialog` & `CashBalanceEditor` |
| **My Account** | Top-right profile icon -> My Account | Live & Connected | `MainActivity.kt:768-771` |
| **My Account** | Account page prominent My Account card | Live & Connected | `AccountScreen.kt:905-958` |
| **My Account** | Summary, My Work, Collections, Expenses, Withdrawals, Advances, Activities, Statement + PDF/Excel | Live & Connected | Advance return write button intentionally gated (`partnerAdvanceEnabled = false`) |
| **Partner Accounts** | Readable vertical partner cards (Profit earned/taken/remaining, Personal expenses, Historical excess notice, equal-share display) | Live & Connected | `WithdrawalTab.kt:1180-1448`, Indian formatted |
| **Take Amount** | Normal withdrawal (Profit Share / Personal Expense reimbursement), strict cash guard, no approval workflow | Live & Connected | `WithdrawalTab.kt:1455+` |
| **Take Amount / Advances** | New Partner Advance without approval & Advance Return writes | **Intentionally Gated in Production** | Engine & UI implemented; gated behind `FinancialFeatureAvailability.partnerAdvanceEnabled = false` until Room v25 & proposed Firestore Rules approval |
| **Legacy Loans / Borrowings** | New borrowing/loan transactions | **Intentionally Gated in Production** | `FinancialFeatureAvailability.newLoanTransactionsEnabled = false` |
| **Collection History** | Default `By Customer` view + `By Job` toggle, expandable customer cards, timeline, collector attribution | Live & Connected | `ReportScreen.kt:429` passes `CollectionViewMode.BY_CUSTOMER` |
| **Reports (PDF & Excel)** | Plain terminology, month headings, chronological order, section totals, Indian currency formatting | Live & Connected | `PdfGeneratorHelper`, `PdfReportBuilders`, `ExcelWorkbookEngine` |
| **Printer** | Bluetooth discovery, 1–3 copies (default 1), tear-off copy pause (default 5s), short refs (`WB-`/`PR-`), `"Powered by Aidhunt Trac"` footer | Live & Connected (Software) | Physical Bluetooth printer hardware verification remains pending on real hardware |

---

## 6. Targeted Test Execution Summary

Executed command:
`./gradlew --init-script /tmp/robo.init.gradle :app:testDebugUnitTest --no-configuration-cache -Proborazzi.test.record=true --tests ...`

- **Result:** **67 executed, 67 passed, 0 failed, 0 skipped** across:
  - `LiveUiSyncAndGapAuditTest` (5/5 passed — Indian formatting, Home live & offline cash card, Collection History By Customer + production gates, My Account, Printer copy-pause)
  - `MasterFinancialAndAccountUpgradeTest`
  - `HomeFinancialVisibilityTest`
  - `DurablePartnerLabelUiTest`
  - `PaiseConsistencyTest`
  - `ReportingPhase4ExcelAcceptanceTest`
  - `FinancialInvariantsAndEdgeCasesTest`
  - `FinancialImmutabilityAndBackupRecoveryTest`
  - `BalanceSheetProjectionUiTest`
- `python3 scripts/suite_inventory.py --check`: **0 errors** (`145` unit test classes).

---

## 7. Visual Verification Evidence Inventory (Robolectric/Roborazzi Compose Renders)

Saved under `app/build/outputs/live-ui-verification-evidence/` (**explicitly labeled as Robolectric/Roborazzi Compose renders of the actual production screens, NOT live Android Emulator captures**):
- `01_home_live_confirmed_cash.png` — Home with Indian formatting (`₹10,89,201`, `₹8,66,141`), full `111 Customers · 313 Jobs`, `₹500` Confirmed cash pill, `From transactions ₹1,190`, `Confirmed cash adjustments -₹690 (11)`, `Last confirmed cash`, and `Confirm Cash` / `Adjust Cash` / `History` buttons.
- `02_home_cached_offline_cash.png` — Home offline cached state retaining `₹500` with amber `"Last confirmed cash · Waiting to sync"` pill and explanatory note.
- `03_collection_history_by_customer.png` — Collection History default `By Customer` view.
- `04_my_account_summary.png` — My Account screen with Indian formatted amounts.
- `05_printer_settings_copy_pause.png` — Printer Settings with multi-copy tear-off pause (`5s`).

---

## 8. Remaining Blockers & Next Steps Before Production Rollout

1. **Interactive Streaming Emulator Visual Check:** Once this turn completes, the AI Studio Streaming Emulator automatically installs the newly synchronized `.build-outputs/app-debug.apk` (`SHA-256: 5252711207306ce0241ba93c9f4a3e56f58da0a0622b78bdba34b627d69e086a`) in place without clearing app data. Visually confirm PMS live data (`trac-aidhunt`) on the refreshed emulator.
2. **Physical Bluetooth Thermal Printer Testing:** Hardware paper feed, copy-pause timing, and Tamil/English raster output must be verified on an actual paired thermal printer.
3. **Production Schema & Rules Rollout Approval:** Room v25 migration, proposed Firestore security rules, and enabling `partnerAdvanceEnabled` remain intentionally held until explicit production rollout approval.
