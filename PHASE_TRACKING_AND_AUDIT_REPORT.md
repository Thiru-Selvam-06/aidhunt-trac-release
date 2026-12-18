# AIDHUNT TRAC — Complete Financial Management, Individual Partner Account, Reporting & Thermal Printing Upgrade
## Phase 0–10 Tracking, Reconciliation, Gated Schema Proposals & Audit Report

---

## 1. Baseline Identity, Safety Guardrails & Recovery Anchor

| Property | Value | Status / Guardrail |
| --- | --- | --- |
| **Repository** | `Thiru-Selvam-06/aidhunt-trac-release` | Feature engineering branch workspace |
| **Production Application ID** | `com.aistudio.aidhunttrac.cedlir` | Preserved untouched (`deviceTest` uses `.devicetest`) |
| **App Version** | `1.0.19` (`versionCode = 20`) | Preserved (not bumped) |
| **Room SQLite Schema** | `AppDatabase` version `24` (`aidhunt_trac_v4.db`) | Preserved (`version = 24` unedited) |
| **Production Firebase** | `trac-aidhunt` (Spark plan, `firestore.rules` untouched) | Preserved (isolated `deviceTest` targets `demo-aidhunt-v16`) |
| **Pre-Phase-0 Recovery ZIP** | `.build-outputs/AIDHUNT-TRAC-pre-phase0-recovery-source.zip` | **Verified** (`SHA-256`: `be27f77aae6777e86971b1f2fc157a8c8708c063b13249226a9f3119a815f826`) |
| **Feature Gating Flags** | `partnerAdvanceEnabled = false`, `newLoanTransactionsEnabled = false` | **Enforced** (`FinancialFeatureAvailability`) |

---

## 2. Phase 0 Root-Cause Analysis & Financial Reconciliation

### 2.1 Shared Cash Balance Discrepancy (`₹1,190.00` vs `₹500.00` Cached Regression)
- **Root Cause**: Earlier read paths dropped confirmed `CashBalanceEdit` adjustments (`-₹690.00`) whenever `cashBalanceState.confirmed == false` or `servedFromCache == true`, causing Home, Business Overview, and Reports to transiently revert from `₹500.00` to unadjusted `₹1,190.00`.
- **Resolution (`Implemented` + `Automatically tested`)**:
  - `UnifiedCashProjection` (`app/src/main/java/com/example/ui/util/UnifiedCashProjection.kt`) separates cash calculation from freshness state (`CashFreshnessStatus.LIVE_CONFIRMED`, `LAST_CONFIRMED_CACHED`, `UNCONFIRMED_LOCAL_ONLY`).
  - Cached snapshots continue applying the last server-confirmed adjustment (`₹1,190.00 - ₹690.00 = ₹500.00`) across Home Dashboard, Business Overview, Balance Sheet, Withdrawals, `My Account`, PDFs, and Excel workbooks.
  - Plain-English status helper (`shortStatusLabel`) avoids confusing `"Unverified"` jargon while keeping `allowsNewPartnerAdvance = false` whenever freshness is stale/cached.
  - `ConfirmCashBalanceDialog` (`CashBalanceEditor.kt`) allows zero-delta physical cash count audit checks stored locally (`CashConfirmationLocalStore`) without mutating ledger balances or Firestore.

### 2.2 Signed Partner Account Entitlements & Historical Excess Isolation
- **Root Cause**: Clamping negative partner balances to `₹0.00` hid deficit positions (e.g., Sriram `-₹14,903.34`) and risked distorting active partner profit splits.
- **Resolution (`Implemented` + `Automatically tested`)**:
  - `PartnerAccountEngine` (`app/src/main/java/com/example/ui/util/PartnerAccountEngine.kt`) distributes profit in exact integer paise (`9,096.67 + 9,096.67 + 9,096.66 = 27,290.00`) with strict conservation (`sum == totalDistributableProfit`).
  - `SignedPartnerAccount` preserves signed `signedRemainingProfit` (`-₹14,903.34`), isolates pre-activation `historicalExcessRequiringReview` from post-activation `confirmedAdvanceOutstanding`, and separates `availableFromOwnEntitlement` from physical drawer `availableToTakeFromSharedCashNow`.

### 2.3 Truthful Collection Timestamps & Thermal Receipt Cleanliness
- **Date-Only Midnight Receipts**: `formatTruthfulCollectionDate(...)` (`CollectionHistoryTab.kt`) formats midnight timestamps as date-only (`03 Dec 2026`) rather than fabricating `12:00 AM`, while timed payments retain exact IST clock time (`08 Dec 2026, 04:20 PM`).
- **Thermal Print Copy Pause & Partial Retry**: `PrintJobCoordinator` and `PrinterSettingsRoot` support configurable tear-off pause (`3s / 5s / 7s / 10s`), per-copy failure reporting, and `retryRemainingCopies(...)` (verified: fails Copy 2 after 5 pause ticks, resumes at Copy 2 without re-printing Copy 1). Every receipt displays short deterministic references (`WB-` / `PR-`), singular `1 min`, `Saved offline`, dynamic business name, and `Powered by Aidhunt Trac` verbatim once.

---

## 3. Phase 0.9 Gated Schema, Rules & Sequence Counter Proposals (`Requires approval`)

> **Status: `Requires approval`** — Room stays at `version = 24` (`aidhunt_trac_v4.db`) and `firestore.rules` remains untouched until explicit Owner/production rollout approval.

### 3.1 Proposed Room v24 → v25 Migration (`aidhunt_trac_v4.db`)

Proposed entities and non-destructive `MIGRATION_24_25`:

```sql
-- 1. Post-activation confirmed Partner Advances (never populated from historical excess automatically)
CREATE TABLE IF NOT EXISTS `partner_advances` (
    `id` TEXT NOT NULL PRIMARY KEY,
    `workspaceId` TEXT NOT NULL,
    `partnerUid` TEXT NOT NULL,
    `partnerName` TEXT NOT NULL,
    `principalPaise` INTEGER NOT NULL,
    `remainingPaise` INTEGER NOT NULL,
    `status` TEXT NOT NULL DEFAULT 'OPEN', -- OPEN | SETTLED | CANCELLED
    `cashEditOperationId` TEXT NOT NULL DEFAULT '',
    `createdByUid` TEXT NOT NULL,
    `createdAtMillis` INTEGER NOT NULL,
    `updatedAtMillis` INTEGER NOT NULL,
    `isSynced` INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS `index_partner_advances_ws_partner`
    ON `partner_advances` (`workspaceId`, `partnerUid`, `status`);

-- 2. Cash repayments and idempotent profit-share recoveries against open Partner Advances
CREATE TABLE IF NOT EXISTS `advance_settlements` (
    `id` TEXT NOT NULL PRIMARY KEY,
    `workspaceId` TEXT NOT NULL,
    `advanceId` TEXT NOT NULL,
    `partnerUid` TEXT NOT NULL,
    `settlementType` TEXT NOT NULL, -- CASH_RETURN | PROFIT_RECOVERY
    `amountPaise` INTEGER NOT NULL,
    `recoveryKey` TEXT NOT NULL DEFAULT '',
    `actorUid` TEXT NOT NULL,
    `settledAtMillis` INTEGER NOT NULL,
    `isSynced` INTEGER NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX IF NOT EXISTS `index_advance_settlements_ws_recoveryKey`
    ON `advance_settlements` (`workspaceId`, `recoveryKey`);

-- 3. Physical drawer confirmation audit entries (zero financial delta)
CREATE TABLE IF NOT EXISTS `cash_confirmations` (
    `id` TEXT NOT NULL PRIMARY KEY,
    `workspaceId` TEXT NOT NULL,
    `confirmedAmountPaise` INTEGER NOT NULL,
    `actorUid` TEXT NOT NULL,
    `actorName` TEXT NOT NULL,
    `note` TEXT NOT NULL DEFAULT '',
    `confirmedAtMillis` INTEGER NOT NULL,
    `isSynced` INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS `index_cash_confirmations_ws_time`
    ON `cash_confirmations` (`workspaceId`, `confirmedAtMillis`);
```

### 3.2 Proposed `firestore.rules` Additions (`Requires approval`)

To be added inside `/databases/{database}/documents/workspaces/{ws}` only after user approval and Spark-compatible emulator verification:

```javascript
match /partnerAdvances/{advanceId} {
  allow read: if finance(ws) && resource.data.workspaceId == ws;
  allow create: if finance(ws)
    && request.resource.data.workspaceId == ws
    && request.resource.data.partnerUid is string
    && request.resource.data.principalPaise is int
    && request.resource.data.principalPaise > 0
    && request.resource.data.remainingPaise == request.resource.data.principalPaise
    && request.resource.data.createdByUid == request.auth.uid
    && request.resource.data.createdAt == request.time
    && atomicCashOutflowMatches(ws, advanceId, request.resource.data.principalPaise);
  allow update: if finance(ws)
    && resource.data.workspaceId == ws
    && request.resource.data.remainingPaise >= 0
    && request.resource.data.remainingPaise <= resource.data.remainingPaise;
  allow delete: if false;
}

match /advanceSettlements/{settlementId} {
  allow read: if finance(ws) && resource.data.workspaceId == ws;
  allow create: if finance(ws)
    && request.resource.data.workspaceId == ws
    && request.resource.data.amountPaise is int
    && request.resource.data.amountPaise > 0
    && request.resource.data.actorUid == request.auth.uid
    && request.resource.data.settledAt == request.time;
  allow update, delete: if false;
}

match /cashConfirmations/{confirmId} {
  allow read: if finance(ws) && resource.data.workspaceId == ws;
  allow create: if finance(ws)
    && request.resource.data.workspaceId == ws
    && request.resource.data.confirmedAmountPaise is int
    && request.resource.data.actorUid == request.auth.uid
    && request.resource.data.confirmedAt == request.time;
  allow update, delete: if false;
}
```

### 3.3 Proposed Workspace-Scoped Sequence Counter Strategy (`Requires approval`)
- Currently implemented client formatting (`ReceiptReferenceFormatter`) produces collision-resistant deterministic hashes (`WB-XXXXXX`, `PR-XXXXXX`) scoped by `(workspaceId, recordId)` without requiring online Cloud Functions or Spark-plan billing changes.
- **Proposed upgrade (`Requires approval`)**: Per-device `(devicePrefix, localMonotonicSeq)` paired with optional online Firestore transaction `workspaces/{ws}/counters/{docType}` allocation if strict gap-free sequential numbering (`WB-0001`, `WB-0002`) is desired across devices.

---

## 4. Mixed-Version Compatibility & Spark-Plan Backup / Recovery Plan

1. **Zero Breaking Impact on Live `1.0.19` Users**:
   - `FinancialFeatureAvailability.partnerAdvanceEnabled` remains `false`; no unapproved `partnerAdvances` / `advanceSettlements` Firestore writes occur from this build.
   - `CashConfirmationLocalStore` persists confirmations in workspace-scoped `SharedPreferences` without mutating synced ledger documents.
2. **Pre-Rollout Backup on Spark Plan (When Approving Room v25 / Firestore Rules)**:
   - Export workspace collections (`entries`, `collections`, `expenses`, `withdrawals`, `cashBalanceState`, `cashBalanceAdjustments`, `members`) via existing Owner Export + local `.db` snapshot before flipping `partnerAdvanceEnabled = true`.
   - Restore path: Keep `.build-outputs/AIDHUNT-TRAC-pre-phase0-recovery-source.zip` intact as verified `1.0.19` code baseline.

---

## 5. Phase 0–10 Honest Implementation & Verification Matrix

| Phase | Scope | Implementation | Automated Tests | Visual Check | Production / Approval Gate |
| --- | --- | --- | --- | --- | --- |
| **Phase 0** | Pre-Phase-0 recovery snapshot, `1.0.19` / Room v24 baseline lock, `₹1,190 → ₹500` & `-₹14,903.34` reconciliation | Implemented | Automatically tested | N/A | **Pre-Phase-0 ZIP archived** |
| **Phase 0.9** | Gated Room v25 DDL, `firestore.rules`, sequence counter proposal | Designed | Proposed DDL audited | N/A | **Requires approval** |
| **Phase 1** | `UnifiedCashProjection`, cached-adjustment retention, structured cash adjustment reasons, `ConfirmCashBalanceDialog` | Implemented | Automatically tested (`phase1`, `phase1b`) | Visually verified (`05_confirm_cash_balance_dialog.png`) | Firestore rules untouched |
| **Phase 2** | `PartnerAccountEngine` exact paise split, signed remaining balances, historical excess isolation | Implemented | Automatically tested (`phase2`) | Visually verified (`04_partner_cards_withdrawals_en.png`) | Complete |
| **Phase 3–4** | Advance auto-split, shared cash cap, cash repayment & idempotent profit recovery engine (`partnerAdvanceEnabled = false`) | Implemented (gated) | Automatically tested (`phases3And4`) | Complete | **Requires approval** before UI/DB activation |
| **Phase 5** | Individual `My Account` / `எனது கணக்கு` + `MyAccountProjectionEngine` + Operator privacy isolation | Implemented | Automatically tested (`phase5a`, `phase5b`, `phase5c`) | Visually verified (`01`, `02`, `03`) | Complete |
| **Phase 6** | Upgraded Partner Share & Investment cards + cumulative entitlement framing | Implemented | Automatically tested (`phase6`) | Visually verified (`04_partner_cards_withdrawals_en.png`) | Complete |
| **Phase 7** | Customer-Wise Collection History (`By Customer` / `By Job`, customer ID separation, deduplication, truthful dates) | Implemented | Automatically tested (`phase7`, `CollectionPersistenceTest`) | Visually verified (`06`, `07`) | Complete |
| **Phase 8** | Upgraded PDF & Excel (`My Account Statement` EN/TA PDF+XLSX, `My Activity Report` Operator PDF+XLSX, Partner/Operator role guard) | Implemented | Automatically tested (`phase8`, `ReportingPhase3`/`4`) | Visually verified (`08_pdf_my_account_statement_en.png` + 5 docs) | Complete |
| **Phase 9** | Thermal receipt upgrades (`WB-`/`PR-`, `1 min`, `Saved offline`, copy pause `3s/5s/7s/10s`, partial copy retry, `Powered by Aidhunt Trac`) | Implemented | Automatically tested (`phase9`, `ThermalPrinterPhases2To6Test`) | Visually verified (`09`, `10`, `11`, `12`, `13`) | Physical 58mm thermal hardware confirmation **Environment blocked / Pending user acceptance** |
| **Phase 10** | Full regression test suite, Android Lint, inventory/guard checks, isolated `deviceTest` APK, visual gallery, source ZIP | Implemented | **1018 unit/Robolectric tests passed (32 skipped, 0 failed); `lintDebug` 0 errors** | **13 PNGs + 5 docs inspected** | **Pending user acceptance** (side-by-side `deviceTest` install ready) |

---

## 6. Executed Verification & Isolated Build Audit Summary

- `./gradlew :app:testDebugUnitTest :app:lintDebug`: **PASSED** (`1018` completed, `0` failed, `0` lint errors).
- `./gradlew :app:testDebugUnitTest --tests "com.example.MasterFinancialAndAccountUpgradeTest" -Proborazzi.test.record=true`: **11/11 PASSED**, `18` visual/document artifacts generated in `app/build/outputs/master-upgrade-evidence/`.
- `python3 scripts/interaction_inventory.py --check`: **PASSED** (`1467` candidates indexed and matching).
- `python3 scripts/suite_inventory.py --check`: **PASSED** (`141` unit classes, `26` backend files, `9` runnable instrumentation plans, `0` errors).
- `python3 scripts/test_publication_guard.py`: **PASSED** (`3/3` unit tests OK).
- `./gradlew :app:assembleDeviceTest`: **PASSED**.
  - **Artifact**: `.build-outputs/AIDHUNT-TRAC-partner-finance-account-ISOLATED-DEVICETEST.apk`
  - **SHA-256**: `3767e71729db8dcdde30698245a29b51c8661788a46e2505d658f00b58d428c`
  - **Compiled `applicationId`**: `com.aistudio.aidhunttrac.cedlir.devicetest`
  - **Compiled `versionName` / `versionCode`**: `1.0.19-emulator` / `20`
  - **Compiled Firebase `project_id`**: `demo-aidhunt-v16`
  - **Compiled Firebase `google_app_id`**: `1:123456789:android:0000000000000000000000`
  - **Signing Certificate (`CN=Android Debug`) SHA-1**: `ded3127a7bb98f7d26c19de76afe0f21c04efa35`

### Explicit Remaining Non-Automated / Approval-Gated Items
1. Physical-device acceptance testing on `.devicetest` APK with a real Bluetooth 58 mm thermal printer (`SRS588`) is **Environment blocked** in cloud CI and **Pending user acceptance**.
2. Room v25 schema rollout, `firestore.rules` updates, and enabling `FinancialFeatureAvailability.partnerAdvanceEnabled` remain **Requires approval**.
3. Production GitHub `main` push, customer APK release, and version bump are intentionally held per user instructions.
