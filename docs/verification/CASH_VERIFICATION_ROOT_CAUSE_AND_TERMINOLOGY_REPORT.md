# AIDHUNT TRAC — Critical Cash Verification Root-Cause Investigation, Report Integration & Partner Terminology Audit Report

**Audit Date:** 16-12-2026  
**Scope:** Live `trac-aidhunt` read-only root-cause investigation, Home cash status honesty, dated cash confirmation architecture, report/PDF/Excel integration, Partner terminology correction, and zero-skip automated verification.

---

## 1. Exact Root Cause of `Unverified` Across Live `trac-aidhunt` Reports

Tracing the runtime data flow from stored records through `MainViewModel.kt` → `ReportingModels.kt` → `ReportingProjectionEngine.kt` → UI screens, PDF builders, and Excel workbooks identified **four concrete code-level causes**:

1. **Default `OpeningBalanceBasis.Unknown` with zero runtime opening baselines or shared confirmations:**
   - `ReportingSnapshotInput.openingBalanceBasis` (`app/src/main/java/com/example/data/reporting/ReportingModels.kt`) defaults to `OpeningBalanceBasis.Unknown`.
   - Neither `MainViewModel.kt` nor any screen passes an established `OpeningBalanceBasis.VerifiedBaseline` or shared `DatedCashConfirmation` into `ReportingSnapshotInput`.
   - In `ReportingProjectionEngine.evaluateCashVerification(...)`, without a verified opening basis or a shared authoritative dated cash confirmation, both `openingCashBalance` and `closingCashBalance` are honestly marked `CashBalanceStatus.Unverified(reasons = [UNKNOWN_OPENING_BALANCE, ...])`.
2. **Global poisoning by older undated legacy records (fixed for post-confirmation periods):**
   - Previously, `undatedLegacyReceiptsCount > 0` unconditionally failed cash verification for all later periods, even when a later dated confirmation anchor existed after the legacy period.
   - Now, when a shared dated confirmation exists (`isSharedAuthoritative == true`), `evaluateCashVerification` only requires dated, complete records **strictly after** the anchor for forward calculation or **between** the period boundary and the anchor for backward reconstruction.
3. **Partner entitlement verification was unnecessarily coupled to physical opening cash (fixed):**
   - Previously, `buildPartnerSummaryProjection` gated `openingEntitlement` and `closingEntitlement` on `openingCashStatus is CashBalanceStatus.Verified`.
   - Because physical opening cash was unknown, Partner period opening/closing entitlements were also marked `Unverified` even when every job, collection, expense, and withdrawal was dated and confirmed.
   - Partner entitlement verification is now decoupled into `entitlementBlockers` (checking only undated collections/expenses/withdrawals, ambiguous allocations, and pending/rejected sync ops — **not** `UNKNOWN_OPENING_BALANCE`).
4. **Raw `Unverified` badge shown everywhere without plain explanation (fixed):**
   - Monthly Business Statement, Balance Sheet, Business Overview, PDFs, and Excel workbooks previously rendered raw `"Unverified"` / `"Confirmed Financial Position — Unverified"` without explaining *why* in plain language or showing `Cash corrections` on the Balance Sheet.

---

## 2. Do Confirmed Manual Cash Adjustments Cause `Unverified`?

**No.** Confirmed cloud manual cash adjustments (`CashBalanceState.confirmed == true && loaded == true && error.isBlank()`) are treated as valid cash movement (`± Cash corrections`) and **do not** cause `Unverified`.

- Verified in `CashVerificationAndTerminologyAuditTest.confirmedAdjustmentsDoNotCauseUnverifiedWhenOpeningBaselineExists`:
  - With `OpeningBalanceBasis.Unknown` + 11 confirmed adjustments (`-₹690`), `UnverifiedCashReason.UNKNOWN_OPENING_BALANCE` is present, while `UnverifiedCashReason.CASH_ADJUSTMENTS_UNCONFIRMED` is **absent**.
  - With `OpeningBalanceBasis.VerifiedBaseline(22,090.0)` + the exact same 11 confirmed adjustments (`-₹690`), both Opening Cash (`₹22,090`) and Closing Cash (`₹500`) are `CashBalanceStatus.Verified`.
  - Only when `cashBalanceState.confirmed == false` (e.g., offline cached state or sync error) does `CASH_ADJUSTMENTS_UNCONFIRMED` trigger (`"Cash update waiting to sync"`).

---

## 3. Complete `UnverifiedCashReason` Audit Table

| Enum Value | Exact Trigger Condition | Plain English Display (Opening / Closing) | Plain Tamil Display (Opening / Closing) |
|---|---|---|---|
| `UNKNOWN_OPENING_BALANCE` | `openingBalanceBasis` is `Unknown` and no shared authoritative dated confirmation can establish the boundary | `Starting cash not recorded` / `Closing cash cannot be established` | `தொடக்க ரொக்கம் பதிவாகவில்லை` / `இறுதி ரொக்கத்தை உறுதிப்படுத்த முடியவில்லை` |
| `CASH_ADJUSTMENTS_UNCONFIRMED` | `cashBalanceState.enabled && (!loaded || !confirmed || error.isNotBlank())` | `Cash update waiting to sync` | `ரொக்கப் புதுப்பிப்பு ஒத்திசைவிற்குக் காத்திருக்கிறது` |
| `PENDING_SYNC_OPERATIONS` | Any unsynced job, payment, expense, withdrawal, or queued pending op exists | `Some records waiting to sync` | `சில பதிவுகள் ஒத்திசைவிற்குக் காத்திருக்கின்றன` |
| `REJECTED_OPERATIONS_NEED_REVIEW` | One or more queued operations are rejected / need review | `Some records need review` | `சில பதிவுகளைச் சரிபார்க்க வேண்டும்` |
| `UNDATED_LEGACY_RECEIPTS` | Legacy receipts without valid timestamps fall in the required calculation window | `Some older cash records need checking` | `சில பழைய ரொக்கப் பதிவுகளைச் சரிபார்க்க வேண்டும்` |
| `UNDATED_TRANSACTIONS` | Expenses or withdrawals without valid timestamps fall in the required window | `Some older cash records need checking` | `சில பழைய ரொக்கப் பதிவுகளைச் சரிபார்க்க வேண்டும்` |
| `AMBIGUOUS_ALLOCATIONS` | Payment allocations JSON cannot be unambiguously mapped to jobs | `Some older cash records need checking` | `சில பழைய ரொக்கப் பதிவுகளைச் சரிபார்க்க வேண்டும்` |
| `BACKDATED_CHANGE_AFTER_CONFIRMATION` | A payment/expense/withdrawal was created (`createdAt > effectiveAtMillis`) with an earlier effective date (`effectiveTs <= effectiveAtMillis`) after a shared confirmation | `Backdated entry added after cash check` | `ரொக்கச் சரிபார்ப்புக்குப் பிறகு முந்தைய தேதியில் பதிவு சேர்க்கப்பட்டது` |

---

## 4. Audit of `CashConfirmationLocalStore` & Future Shared Confirmation Proposal

### Current Implementation Audit (`app/src/main/java/com/example/ui/util/UnifiedCashProjection.kt`)
- **Storage mechanism:** Android `SharedPreferences` (`"trac_cash_confirmations_v1"`), JSON array keyed by `confirmations_<workspaceId>`, capped at 50 entries, every record tagged `isDeviceLocal = true`.
- **Limitations:**
  - Strictly **device-local** — never written to Room, never synced to Firestore, never visible on other Partners' devices, and cleared if app data is wiped or device changes.
  - Strictly **excluded** from `ReportingProjectionEngine` (`DatedCashConfirmation.isSharedAuthoritative` defaults to `false`; only `isSharedAuthoritative == true` records can ever anchor shared report verification).
- **UI Honesty Fixes Applied:**
  - `ConfirmCashBalanceDialog` (`CashBalanceEditor.kt`) now explicitly states: *"Confirming saves a zero-change check on this device only. Shared cloud confirmation across all Partner devices is not active yet, so shared financial reports will not mark historical balances verified from this check alone."* (English & Tamil).
  - Cash history cards explicitly label local entries as `"No cash change (₹0) · Saved on this device only (not synced to other devices)"`.

### Future Approved Shared Cash Confirmation Architecture Proposal (NOT Activated in Production)
To enable verified Opening/Closing cash across all Partner devices without activating Room v25 or deploying Firestore Rules today:
1. **Firestore Subcollection:** `workspaces/{workspaceId}/cashBalanceConfirmations/{confirmationId}` (append-only, server-timestamped `effectiveAtMillis`, `confirmedAmountPaise`, `confirmedByUid`, `confirmedByName`, `includedAdjustmentRevision`, `note`).
2. **Firestore Security Rules (Future Approved Release):** Allow `create` and `read` only for active workspace `OWNER` / `PARTNER` members; deny `update` and `delete` (immutable audit trail); enforce `effectiveAtMillis == request.time`.
3. **Room v25 Schema (Future Approved Migration):** Table `cash_confirmations` with non-destructive additive `MIGRATION_24_25`, indexed on `(workspaceId, effectiveAtMillis)`.
4. **Rollout Gate:** Controlled behind workspace feature flag `syncCapabilities.cashBalanceConfirmationsV1 == true` so existing production apps remain 100% compatible until all Partner devices upgrade.

---

## 5. Safe Dated Shared Cash Confirmation Engine Design

Implemented in `ReportingModels.kt` (`DatedCashConfirmation`, `CashBalanceStatus.Verified.isReconstructed`, `UnverifiedCashReason.BACKDATED_CHANGE_AFTER_CONFIRMATION`) and `ReportingProjectionEngine.evaluateCashVerification(...)`:

1. **Strict Authority & Workspace Isolation:** Only confirmations matching `workspaceId` with `isSharedAuthoritative == true` and valid `effectiveAtMillis > 0` are considered. Device-local confirmations and other workspaces' confirmations are ignored.
2. **Forward Calculation (Exact, `isReconstructed = false`):** When a shared confirmation exists on or before a period boundary (`effectiveAtMillis <= targetTimestamp`), the engine sums confirmed cash inflows, business-paid cash expenses, withdrawals, and **only** cash adjustments with `revision > anchor.includedAdjustmentRevision` (preventing double-counting of adjustments already baked into the counted cash).
3. **Safe Backward Reconstruction (`isReconstructed = true`):** When a shared confirmation exists **after** a period boundary (`effectiveAtMillis > targetTimestamp`), the engine reverses intervening confirmed movements (`anchorAmount - interveningNetMovement`) **only if** there are zero undated records, zero pending/rejected ops, confirmed cloud cash state, and zero backdated entries in that window. The resulting `CashBalanceStatus.Verified` carries `isReconstructed = true` and renders explicitly as `<amount> (Reconstructed)` (Tamil: `<amount> (மீள் கணக்கீடு)`).
4. **Backdated Entry Protection:** If any payment, expense, or withdrawal has `createdAt > anchor.effectiveAtMillis && effectiveTs <= anchor.effectiveAtMillis`, verification fails safely with `UnverifiedCashReason.BACKDATED_CHANGE_AFTER_CONFIRMATION`.
5. **Multiple Confirmations & Zero-Movement Continuity:** Uses the closest valid anchor and preserves balance across zero-movement periods without re-applying earlier adjustments.

---

## 6. Can Historical Opening Cash (e.g., `₹22,090`) Be Safely Reconstructed?

- **Without a shared dated confirmation:** **No.** The app must never fabricate `₹0` or hardcode `₹22,090` (or `₹500`, `₹1,190`). Opening cash honestly displays `Starting cash not recorded`, and Closing cash displays `Closing cash cannot be established`.
- **With an authorized shared dated confirmation (future approved rollout):** **Yes, conditionally** — only if every intervening transaction and adjustment between the period start and the confirmation timestamp is complete, dated, synced, and free of post-confirmation backdated edits. When reconstructed backwards, it is explicitly labeled `<amount> (Reconstructed)`.

---

## 7. Home Cash Card Contradiction Fix

- **Previous Contradiction:** Home displayed green pill `"Confirmed cash"` while `"Last confirmed cash"` showed `"Not confirmed yet"`.
- **Root Cause:** `AuthoritativeCashProjection.shortStatusLabel()` mapped `CashFreshnessStatus.LIVE_CONFIRMED` (meaning Firestore cash adjustments had synced) to `"Confirmed cash"`, conflating cloud sync with physical cash counting.
- **Fix (`UnifiedCashProjection.kt` & `HomeScreen.kt`):**
  - `LIVE_CONFIRMED` + `lastCashConfirmation == null` → neutral slate/blue pill **`"Calculated from saved records"`** (`"சேமித்த பதிவுகளிலிருந்து கணக்கிடப்பட்டது"`), breakdown shows `From transactions`, `Cash corrections`, and `Physical cash check: Physical cash not confirmed`.
  - `LIVE_CONFIRMED` + `lastCashConfirmation != null` → green pill **`"Synced · Counted on this device"`** (`"ஒத்திசைக்கப்பட்டது · இந்த சாதனத்தில் எண்ணப்பட்டது"`).
  - `LAST_CONFIRMED_CACHED` → amber pill **`"Last known cash · Waiting to sync"`** (`"கடைசியாக அறிந்த ரொக்கம் · ஒத்திசைவிற்குக் காத்திருக்கிறது"`).
  - `OFFLINE_STALE` / `UNAVAILABLE` → **`"Waiting to sync"`** (`"ஒத்திசைவிற்குக் காத்திருக்கிறது"`).

---

## 8. Partner Entitlement Decoupling & Historical Overdrawn Balance Preservation

- `ReportingProjectionEngine.buildPartnerSummaryProjection` now computes Partner period `openingEntitlement` and `closingEntitlement` independently of physical opening cash (`UNKNOWN_OPENING_BALANCE`).
- Verified in `CashVerificationAndTerminologyAuditTest.partnerEntitlementsRemainVerifiedWhenPhysicalOpeningCashIsUnknownAndPreserveHistoricalOverdrawnBalance`:
  - Even when physical Opening/Closing Cash are `Unverified`, all 3 Partners' period entitlements verify cleanly when transaction records are dated and confirmed.
  - Historical negative/overdrawn Partner closing balances (e.g., Sriram taking `₹14,000` against `₹2,233.33` earned share → `closingEntitlement = -₹11,766.67`) are preserved accurately as negative ledger balances without auto-converting to Partner Advances, while withdrawable cash (`cumulativeLiveEntitlement`) stays safely clamped at `₹0`.

---

## 9. Partnership Role Terminology Correction

- **Canonical Presentation Helper:** `resolveWorkspaceDisplayRole(role, workspaceId, members, isTamil)` in `app/src/main/java/com/example/ui/util/BusinessRolePresentation.kt`.
- **Rule:**
  - If the workspace has more than one active `OWNER`/`PARTNER` (a partnership workspace such as PMS), both `OWNER` and `PARTNER` render as **`"Partner"`** (`"பங்குதாரர்"`).
  - In a single-owner workspace, `OWNER` continues to render as **`"Owner"`** (`"உரிமையாளர்"`).
  - `OPERATOR` always renders as **`"Operator"`** (`"இயக்குநர்"`).
- **Security Preserved:** Underlying `WorkspaceMember.role`, `ownerUid`, Firestore Security Rules, and `AuthorizationManager` permissions are **completely unchanged**.
- **Coverage Updated Across Every Surface:**
  - `ReportingProjectionEngine.kt` (`PartnerAccountStatementRow.role`)
  - `FinancialCalculationEngine.kt` (`PartnerFinancialBreakdown.role` used by Business Overview screen, PDF, and Excel)
  - `MonthlyStatementSections.kt`, `HomeScreen.kt`, `AccountScreen.kt`, `CollectionHistoryTab.kt`
  - `PdfReportBuilders.kt` (Monthly Business Statement PDF, Partner Account Statement PDF, Business Overview PDF)
  - `ExcelReportBuilders.kt` (Monthly Business Statement Sheet 7 & Business Overview workbook)

---

## 10. Plain-Language Terminology Mapping Table (English & Tamil)

| Previous Technical Jargon | New Plain English | New Plain Tamil | Surfaces |
|---|---|---|---|
| `Confirmed cash` (when uncounted) | `Calculated from saved records` | `சேமித்த பதிவுகளிலிருந்து கணக்கிடப்பட்டது` | Home |
| `Confirmed cash adjustments` | `Cash corrections` | `ரொக்கத் திருத்தங்கள்` | Home, Monthly Statement, Balance Sheet, PDF, Excel |
| `Last confirmed cash` | `Physical cash check` | `கையில் உள்ள ரொக்கச் சரிபார்ப்பு` | Home |
| `Business Cash Reconciliation` | `Cash Details` | `ரொக்க விவரங்கள்` | Monthly Statement, PDF, Excel |
| `Confirmed Financial Position` | `Cash Details` | `ரொக்க விவரங்கள்` | Balance Sheet, PDF, Excel |
| `Opening Cash Balance — Unverified` | `Opening Cash — Starting cash not recorded` | `தொடக்க ரொக்கம் — தொடக்க ரொக்கம் பதிவாகவில்லை` | Monthly Statement, Balance Sheet, PDF, Excel |
| `Closing Cash Balance — Unverified` | `Closing Cash — Closing cash cannot be established` | `இறுதி ரொக்கம் — இறுதி ரொக்கத்தை உறுதிப்படுத்த முடியவில்லை` | Monthly Statement, Balance Sheet, Overview, PDF, Excel |
| `Cash-Only Net` | `After Business Expenses` / `Cash received less business-paid expenses` | `வணிகச் செலவு கழித்த பின்` | Monthly Statement, Balance Sheet, Overview, PDF, Excel |
| `Total Operating Net` | `Business Profit` / `Received less expenses` | `வணிக லாபம்` | Monthly Statement, Balance Sheet, Overview, PDF, Excel |
| `Verified Cash Inflows` | `Cash received` | `வந்த ரொக்கம்` | Monthly Statement, PDF, Excel |
| `Verified Partner Withdrawals` | `Money taken by Partners` | `பங்குதாரர்கள் எடுத்த பணம்` | Monthly Statement, Balance Sheet, PDF, Excel |
| `Verified Net Cash Movement` | `Cash increased or decreased` / `Recorded cash movement` | `ரொக்க அதிகரிப்பு / குறைவு` | Monthly Statement, Balance Sheet, PDF, Excel |
| `Partner Period Account vs Cumulative Entitlement` | `Partner Accounts` | `பங்குதாரர் கணக்குகள்` | Monthly Statement, PDF, Excel |
| `Period Distributable Profit` | `Profit to share this period` | `இந்தக் காலத்தில் பகிரக்கூடிய லாபம்` | Monthly Statement, PDF, Excel |
| `Cumulative Live Entitlement (All-Time)` | `Remaining amount to receive — All time` | `பெற வேண்டிய மீதி (மொத்தம்)` | Monthly Statement, PDF, Excel |
| `"invariant to report date filters"` | `"All-time remaining amounts stay the same even when you change the date filter."` | `"தேதி வடிப்பானை மாற்றினாலும் மொத்த மீதித் தொகை மாறாது."` | Monthly Statement |
| *(missing on Balance Sheet)* | `"Operating figures above are before Partner payouts and cash corrections — not cash in hand."` | `"மேலே உள்ள தொகைகள் பங்குதாரர் எடுப்புகள் மற்றும் ரொக்கத் திருத்தங்களுக்கு முந்தையவை — கையில் உள்ள ரொக்கம் அல்ல."` | Balance Sheet |

---

## 11. Zero-Skip Automated Test Execution & Artifact Evidence

### Guard & Inventory Check
- `python3 scripts/suite_inventory.py --check` → **PASSED** (`unitClasses: 146, backendFiles: 27, instrumentationRunnable: 9, instrumentationBlocked: 3, errors: []`).

### Targeted Regression Suites (115 / 115 Passed — 0 Failed, 0 Skipped)
| Test Suite | Executed | Passed | Failed | Skipped |
|---|---:|---:|---:|---:|
| `CashVerificationAndTerminologyAuditTest` *(new)* | 16 | 16 | 0 | 0 |
| `LiveUiSyncAndGapAuditTest` | 6 | 6 | 0 | 0 |
| `ReportingProjectionEnginePhase1Test` | 10 | 10 | 0 | 0 |
| `ReportingPhase2UiAndIntegrationTest` | 12 | 12 | 0 | 0 |
| `ReportingPhase3PdfAcceptanceTest` | 12 | 12 | 0 | 0 |
| `ReportingPhase4ExcelAcceptanceTest` | 16 | 16 | 0 | 0 |
| `MasterFinancialAndAccountUpgradeTest` | 11 | 11 | 0 | 0 |
| `BusinessMaintenancePolicyTest` | 10 | 10 | 0 | 0 |
| `TamilLocalizationUiTest` | 9 | 9 | 0 | 0 |
| `ProductionDataProtectionVerificationTest` | 4 | 4 | 0 | 0 |
| `FinancialInvariantsAndEdgeCasesTest` | 9 | 9 | 0 | 0 |
| **Total** | **115** | **115** | **0** | **0** |

### Visual & Document Evidence Artifacts (`app/build/outputs/cash-verification-audit-evidence/`)
> **Disclosure:** All PNG renders below were produced by **Robolectric + Roborazzi Compose rendering** on isolated synthetic fixtures (this build container has no live Android Emulator / ADB). They are NOT live interactive emulator screenshots.

- **Robolectric Compose PNG Renders (8):**
  - `01_home_cash_card_calculated_not_confirmed.png`
  - `02_confirm_cash_dialog_device_local_disclosure.png`
  - `03_cash_history_and_adjust_dialog.png`
  - `04_monthly_statement_cash_details.png`
  - `05_monthly_statement_partner_accounts.png`
  - `06_balance_sheet_cash_details.png`
  - `07_business_overview_plain_summary.png`
  - `08_my_account_partner_view.png`
- **Generated Sample PDFs (4):**
  - `sample_monthly_business_statement.pdf`
  - `sample_balance_sheet.pdf`
  - `sample_business_overview.pdf`
  - `sample_partner_account_statement.pdf`
- **Generated Sample Excel `.xlsx` Workbooks (2):**
  - `sample_monthly_business_statement.xlsx`
  - `sample_balance_sheet.xlsx`

---

## 12. Synchronized APK Builds & DEX Marker Verification

| Build Variant | Output Path | Size (bytes) | SHA-256 |
|---|---|---:|---|
| `debug` (Streaming Emulator) | `.build-outputs/app-debug.apk` | `37,473,601` | `e4c051eadea6e9ea734c2c59b6a7d4cec0be90ae63c4f920c781562543d95004` |
| `deviceTest` (Isolated `demo-aidhunt-v16`) | `.build-outputs/AIDHUNT-TRAC-qa-verified-ISOLATED-DEVICETEST.apk` | `35,793,096` | `bc2f3cbba751168a487ced8b74b6df0406e070af5582e758e57564a1affd3025` |

All six updated DEX markers were verified `True` in **both** APKs:
- `resolveWorkspaceDisplayRole`
- `DatedCashConfirmation`
- `Calculated from saved records`
- `Starting cash not recorded`
- `Closing cash cannot be established`
- `BACKDATED_CHANGE_AFTER_CONFIRMATION`

---

## 13. Production Safety Confirmation

- Zero writes or mutations performed against live `trac-aidhunt`.
- Zero hardcoded balances (`₹500`, `₹1,190`, `₹22,090`, or fabricated `₹0` opening cash).
- Room schema remains unchanged (Room v25 NOT activated).
- Firestore Security Rules NOT deployed or modified.
- `FinancialFeatureAvailability.partnerAdvanceEnabled == false` and `newLoanTransactionsEnabled == false` remain enforced in production (verified by `LiveUiSyncAndGapAuditTest` and `ProductionDataProtectionVerificationTest`).
- `ownerUid`, `WorkspaceMember.role`, and `AuthorizationManager` access controls remain unchanged.
- No existing app data, Room databases, or pending synchronization queues were cleared.
