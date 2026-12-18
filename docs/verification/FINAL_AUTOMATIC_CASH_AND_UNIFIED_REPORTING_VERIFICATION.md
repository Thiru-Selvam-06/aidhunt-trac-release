# AIDHUNT TRAC — Final Automatic Cash Balance, Unified Financial Reporting & Delivery Verification Report

**Report Date:** 2026-12-16  
**Scope:** Automatic Recorded Running Cash Balance, Old Entry Accounting Parity, Cross-Screen / PDF / Excel / Receipt Reconciliation, Plain-Language Terminology & Dual-Variant APK Synchronization  
**Production Safety:** Strictly READ-ONLY against `trac-aidhunt`; all automated tests and visual/export captures executed solely against isolated offline synthetic fixtures.

---

## 1. Executive Summary & Approved Business Architecture

AIDHUNT TRAC now computes **automatic recorded running cash balances** across Daily, Weekly, Monthly, Yearly, Custom Range, and All-Time (`Asia/Kolkata` / IST) directly from existing synchronized financial records — **Old Entry**, **New Entry**, **Customer Collections**, **Business Paid Expenses**, **Personally Paid ("I Paid") Expenses**, **Partner Withdrawals**, **Confirmed Cloud Cash Adjustments**, and applicable **Stage-3 Financing Cash Flows** — without requiring a compulsory opening balance entry or compulsory physical cash count, and without adding any separate financial ledger or changing production persistence.

Physical cash confirmation and manual cash adjustments remain available as **optional verification & drawer-correction tools**, cleanly distinguished in data models, Compose UI screens, PDFs, and Excel workbooks from automatic saved-record balances.

---

## 2. `CashBalanceStatus` Model & Honest Verification Semantics

Defined in `app/src/main/java/com/example/data/reporting/ReportingModels.kt`:

| Status | Meaning | UI Badge (EN / TA) | `isVerified` | `hasCalculatedAmount` |
|---|---|---|---|---|
| `CashBalanceStatus.Recorded(amount, includesPrePeriodHistory, includesAdjustmentsCount)` | Running cash calculated automatically from saved synchronized entries (including Old Entry) | **From saved records** / **சேமித்த பதிவுகளிலிருந்து** | `false` | `true` |
| `CashBalanceStatus.Verified(amount, isReconstructed = false)` | Anchored to a shared physical confirmation or explicit verified baseline | **Physically verified** / **நேரில் உறுதிப்படுத்தப்பட்டது** | `true` | `true` |
| `CashBalanceStatus.Verified(amount, isReconstructed = true)` | Safe backward reconstruction from a later shared confirmation with complete intervening records | **Reconstructed from count** / **கணக்கிலிருந்து மறுகட்டமைக்கப்பட்டது** | `true` | `true` |
| `CashBalanceStatus.Unverified(reasons)` | Blocked by missing sync, rejected queue ops, unconfirmed adjustments, backdated post-confirmation entry, or bounded-period undated entries | **Needs checking** / **சரிபார்ப்பு தேவை** (plus plain-English/Tamil reason) | `false` | `false` |

- `CashBalanceStatus.Recorded` NEVER populates `verifiedAmountOrNull`, guaranteeing `Verified`-only checks never misrepresent calculated records as a physical drawer count.
- `CashBalanceStatus.resolvedAmountOrNull` returns amounts for both `Verified` and `Recorded`, and `null` for `Unverified` (preventing fabricated zeroes).

---

## 3. Automatic Running Cash Calculation Across IST Time Scopes

Implemented in `ReportingProjectionEngine.kt` using integer paise (`Long`) arithmetic (`moneyToPaise` / `paiseToRupees` via `BigDecimal` + `RoundingMode.HALF_UP`) and whole-workspace unfiltered confirmed records:

- **Invariant:** `Opening Cash (paise) + Net Cash Movement (paise) == Closing Cash (paise)` holds unconditionally regardless of partner/customer/tractor/category display filters on Business Overview, Withdrawals, or Monthly Business Statement.
- **IST (`Asia/Kolkata`) Day Boundaries:** Period windows resolve consistently to IST regardless of device/JVM timezone (verified under `America/Los_Angeles` and `UTC` with 23:59 IST / 00:05 IST boundary records).
- **All-Time (`OVERALL`):** Opening Cash is `Recorded(0.0)` unless operational/ambiguous blockers exist; Closing Cash equals total net recorded cash inflows minus business-paid outflows, partner withdrawals, confirmed cloud adjustments, and Stage-3 cash flows.
- **Bounded Scopes (Daily / Weekly / Monthly / Yearly / Custom Range):** When free of operational and undated-record blockers, Opening Cash automatically carries forward exact prior IST paise movement (`Recorded(priorPaise)` with `includesPrePeriodHistory` metadata), and Closing Cash equals `Recorded(priorPaise + periodNetMovementPaise)`.

---

## 4. Old Entry Accounting & Anti-Double-Counting Guarantees

Verified in `FinalAutomaticCashAndReportingVerificationTest.oldEntryUnpaidPartialCashPartialUpiAndReceiptIntegrityNeverDoubleCounted`:

- **Unpaid Old Entry** (`₹10,000` total, `₹0` received): Customer due increases `+₹10,000`; cash increases `₹0`.
- **Partial Cash Old Entry** (`₹10,000` total, `₹4,000` Cash payment): Customer due `₹6,000`; business cash `+₹4,000`, carried forward automatically as `₹4,000` Recorded opening cash into subsequent months.
- **Partial UPI Old Entry** (`₹10,000` total, `₹4,000` UPI payment): Customer due `₹6,000`; Cash on hand `+₹0`; Bank/UPI tracked separately (`+₹4,000`).
- **Anti-Double-Counting:** Explicit `PaymentEntity` records linked to Old Entry jobs are deduplicated against legacy embedded receipts via `reconciledLegacyJobs`.
- **Undated Legacy Safety:** Undated legacy receipts remain included cleanly in All-Time `Recorded` closing cash while continuing to block bounded period auto-assignment so undated cash is never misattributed to the wrong month.

---

## 5. Verification, Offline & Integrity Safeguards

- **Device-Local vs Shared Confirmation Isolation:** Device-local counts (`SharedPreferences` / `isSharedAuthoritative = false`) continue to never promote shared reports to `CashBalanceStatus.Verified` (`deviceLocalConfirmationNeverVerifiesSharedReports`).
- **Backdated Change Detection:** Any cash transaction created after an authoritative confirmation timestamp with a backdated effective timestamp still triggers `UnverifiedCashReason.BACKDATED_CHANGE_AFTER_CONFIRMATION`.
- **Offline Cached Cloud Adjustments:** `UnifiedCashProjection.project` retains server-committed cached edits when `servedFromCache = true` (`CashFreshnessStatus.LAST_CONFIRMED_CACHED`, `"Last known cash · Waiting to sync"`), preserving `−₹690` adjustments rather than silently dropping them offline.
- **Pending & Rejected Exclusions:** Unsynced operations and `REJECTED`/`BLOCKED` queue items are strictly excluded from confirmed financial totals and disclosed in Sheet 11 / statement disclosures.

---

## 6. Terminology & Partnership Role Standardization

- Partnership workspaces display all co-owners/partners with plain role **"Partner"** / **"பங்குதாரர்"** across Monthly Business Statement, Balance Sheet, Business Overview, Partner Account Statement, My Account, PDFs, and Excel (`Sheet 7`), while single-owner workspaces preserve `"Owner"` and RBAC authorization remains enforced via underlying `OWNER` / `PARTNER` / `OPERATOR` security roles.
- Plain-language headings replace internal accounting jargon (`"Cash Details"`, `"Profit & Cash Summary"`, `"Cash corrections (N)"`, `"From saved records"`, `"Physical cash not confirmed"`).

---

## 7. Cross-Screen, Export & Receipt Reconciliation Matrix

| Surface | Opening Cash Basis | Closing / Available Cash Source | Notes |
|---|---|---|---|
| **Home Screen** (`HomeScreen.kt`) | N/A | `UnifiedCashProjection.project` | Displays `"Calculated from saved records"` when synced without physical count |
| **Monthly Business Statement** (`MonthlyStatementSections.kt`) | `CashBalanceStatus` | `CashBalanceStatus` | Shows `"From saved records"` badge & calm explanation |
| **Balance Sheet Tab** (`BalanceSheetTab.kt`) | `CashBalanceStatus` | `CashBalanceStatus` | Shows `"From saved records"` badge (`0xFFE0F2FE` / `0xFF0369A1`) |
| **Business Overview** (`BusinessOverviewScreen.kt`) | N/A | Whole-workspace All-Time (`UnifiedCashProjection` or All-Time `Verified`) | Partner filter never mutates All-Time Available Business Cash |
| **Withdrawals Tab** (`ReportingProjectionEngine.projectWithdrawalsReport`) | N/A | Whole-workspace All-Time reference | Partner/date filter preserves All-Time cash reference |
| **Expenses / Collections / Customer Dues** | N/A | Confirmed ledger records | Excludes pending/rejected; attributes dues by `financialAttributionUid` |
| **My Account & My Activity** (`MyAccountProjection.kt`) | N/A | Workspace cash & Partner signed balance | Role displays `"Partner"`; personal I-Paid owed reconciled |
| **PDF Reports** (`PdfReportBuilders.kt`) | `CashBalanceStatus` | `CashBalanceStatus` | Added `"Cash Balance Basis"` row + `cashStatusColor` |
| **Excel Workbooks** (`ExcelReportBuilders.kt`, `ExcelWorkbookEngine.kt`) | Numeric `t="n"` (`Recorded` / `Verified`), `inlineStr` (`Unverified`) | Numeric `t="n"` (`Recorded` / `Verified`) | Added `"Cash Balance Basis"` row on Sheets 1, 8, and Balance Sheet |
| **Thermal Receipts** (`ReceiptBuilders.kt`) | N/A | Saved work/collection amounts | Old Entry & New Entry share deterministic `billReference` & 2-decimal precision |

---

## 8. Synthetic PMS-Scale Reference Verification (No Hardcoded Constants)

Verified in `FinalAutomaticCashAndReportingVerificationTest.pmsSyntheticReferenceDatasetReconcilesAcrossAllReportsAndExportsWithoutHardcoding`:

- **All-Time (`OVERALL`):** Collections `₹2,23,060` (`₹2,21,060` Cash + `₹2,000` UPI), Business Paid Expenses `₹1,91,370`, I-Paid Expenses `₹4,400`, Partner Withdrawals `₹28,500`, Transaction Cash `₹1,190`, 11 Confirmed Cloud Adjustments (including Rev 5 `+₹4,500` & Rev 6 `-₹4,500`) = `-₹690`, **Available / Closing Cash = `Recorded(₹500.00)`** (`isVerified = false`).
- **December 2025:** `Opening Cash = Recorded(₹22,090.00)` (`includesPrePeriodHistory = true`), `Cash Inflows = ₹32,900`, `Business Paid = ₹25,300`, `Withdrawals = ₹28,500`, `Adjustments = -₹690`, `Net Movement = -₹21,590.00`, `Closing Cash = Recorded(₹500.00)`.
- **January 2026:** Zero January transactions -> `Opening Cash = Recorded(₹500.00)`, `Net Movement = ₹0.00`, `Closing Cash = Recorded(₹500.00)`.

---

## 9. Production Protection & Configuration Compliance

Verified across codebase before final build:
- Live Firebase project `trac-aidhunt` was NOT written to, modified, or cleared.
- `AppDatabase` remains at `version = 24`, database filename `"aidhunt_trac_v4.db"`.
- Firestore Rules were NOT deployed.
- `FinancialFeatureAvailability.partnerAdvanceEnabled == false`.
- `FinancialFeatureAvailability.newLoanTransactionsEnabled == false`.
- No pending synchronization queues or Room databases were cleared.

---

## 10. Build & APK Synchronization Verification

Both APKs were freshly compiled from the exact same source state and verified via ZIP DEX string marker inspection:

| Artifact | Size | SHA-256 | Verified DEX Bytecode Markers |
|---|---|---|---|
| `app/build/outputs/apk/debug/app-debug.apk` | `36,600,702` bytes | `f67fd2cccf350755004aa60e6b0f871acef36e4250759428ed8c7227d76a9ad6` | `From saved records`, `PlainCashStatusFormatter`, `CashBalanceStatus$Recorded` |
| `app/build/outputs/apk/deviceTest/app-deviceTest.apk` | `34,335,433` bytes | `706bba00990b0b88121c12fe37835dd2993db96c0dde502bf3a378963f805b83` | `From saved records`, `PlainCashStatusFormatter`, `CashBalanceStatus$Recorded` |

---

## 11. Complete Automated Test Inventory & Results

- **`python3 scripts/suite_inventory.py --check`**: `unitClasses=147`, `backendFiles=27`, `instrumentationRunnable=9`, `instrumentationBlocked=3`, `errors=[]`.
- **`./gradlew :app:testDebugUnitTest -I /tmp/robo.init.gradle`** (Full JVM + Robolectric + Compose UI + PDF/Excel + Financial suite):
  - **Total tests:** `1,061`
  - **Executed & Passed:** `1,029`
  - **Failed:** `0`
  - **Skipped:** `32` (all 32 are strictly local Firestore Emulator tests skipped via JUnit `AssumptionViolatedException` because no live Firestore Emulator was running at `127.0.0.1:18180` inside the build container; `0` non-emulator tests skipped).
- **Cloud Functions Policy Node Tests (`node --test`)**: `36` passed, `1` environment module failure (`Cannot find module 'firebase-functions/v2/https'` because `functions/node_modules` is not installed in the Android build container).
- **New Verification Suite Added:** `app/src/test/java/com/example/FinalAutomaticCashAndReportingVerificationTest.kt` (`6/6` tests passing).

---

## 12. Visual UI & Print Render Verification

Generated cleanly via `./gradlew :app:recordRoborazziDebug` (Robolectric Compose captures + PDF/XLSX samples — not claimed as live Android Emulator captures) in `app/build/outputs/cash-verification-audit-evidence/`:

- `01_home_cash_card_calculated_not_confirmed.png` — Home card showing `₹500`, `"Calculated from saved records"`, `"Physical cash not confirmed"`, `Cash corrections -₹690 (11)`, `Partner: Muniyappan`, Indian grouping `₹10,89,201` / `111 Customers · 313 Jobs`.
- `02_confirm_cash_dialog_device_local_disclosure.png` — Physical confirmation dialog with explicit device-local disclosure.
- `03_cash_history_and_adjust_dialog.png` — Adjustment history & audit trail modal.
- `04_monthly_statement_cash_details.png` — Monthly Business Statement Cash Details with `"From saved records"` badges and recorded-cash explanation.
- `05_monthly_statement_partner_accounts.png` — Partner Accounts card showing `"Muniyappan (Partner)"` and `"Perumal (Partner)"`.
- `06_balance_sheet_cash_details.png` — Balance Sheet Cash Details showing `"From saved records"`, cash corrections `(11)`, and plain explanation.
- `07_business_overview_plain_summary.png` — Business Overview `Profit & Cash Summary` showing `"From saved records"` status chip.
- `08_my_account_partner_view.png` — My Account showing `"Partner · Synthetic Partnership Agro"` and `Shared Business Cash Available: ₹500`.
- PDF & Excel samples: `sample_monthly_business_statement.pdf`, `sample_balance_sheet.pdf`, `sample_business_overview.pdf`, `sample_partner_account_statement.pdf`, `sample_monthly_business_statement.xlsx`, `sample_balance_sheet.xlsx`.

---

## 13. Modified & Added Source/Test/Documentation Files

- `app/src/main/java/com/example/data/reporting/ReportingModels.kt`
- `app/src/main/java/com/example/data/reporting/ReportingProjectionEngine.kt`
- `app/src/main/java/com/example/ui/util/UnifiedCashProjection.kt`
- `app/src/main/java/com/example/ui/screens/report/MonthlyStatementSections.kt`
- `app/src/main/java/com/example/ui/screens/report/BalanceSheetTab.kt`
- `app/src/main/java/com/example/ui/screens/report/BusinessOverviewScreen.kt`
- `app/src/main/java/com/example/pdf/PdfReportBuilders.kt`
- `app/src/main/java/com/example/excel/ExcelWorkbookEngine.kt`
- `app/src/main/java/com/example/excel/ExcelReportBuilders.kt`
- `app/src/main/res/values/strings.xml`
- `app/src/main/res/values-ta/strings.xml`
- `app/src/test/java/com/example/ReportingProjectionEnginePhase1Test.kt`
- `app/src/test/java/com/example/ReportingPhase2UiAndIntegrationTest.kt`
- `app/src/test/java/com/example/ReportingPhase4ExcelAcceptanceTest.kt`
- `app/src/test/java/com/example/CashVerificationAndTerminologyAuditTest.kt`
- `app/src/test/java/com/example/BusinessOverviewRedesignTest.kt`
- `app/src/test/java/com/example/HomeDashboardRedesignTest.kt`
- `app/src/test/java/com/example/FinalAutomaticCashAndReportingVerificationTest.kt`
- `docs/verification/FINAL_AUTOMATIC_CASH_AND_UNIFIED_REPORTING_VERIFICATION.md`

---

## 14. Release Readiness & Physical Hardware Note

All Android JVM, Robolectric, Compose UI, PDF, and Excel automated checks pass with zero failures, and both `debug` and `deviceTest` APKs compile cleanly with identical DEX logic. Physical Android device UI spot-checks on the streaming/hardware target and physical Bluetooth thermal print validation remain separate hardware steps per release policy.
