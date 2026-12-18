package com.example.ui.util

import android.content.Context
import com.example.data.auth.RoleUtils
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.ExternalLoanEntity
import com.example.data.entity.ExternalLoanRepaymentEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.SettlementRepaymentEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.expense.ExpenseAnalytics
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.reporting.CashBalanceStatus
import com.example.data.reporting.MonthlyBusinessStatementSnapshot
import com.example.data.reporting.UnverifiedCashReason
import com.example.ui.screens.report.reconciledLegacyReceiptJobs
import com.example.ui.screens.report.recordedLegacyPaymentMethod
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

/**
 * Authoritative cash freshness state shared across Home, Reports, Withdrawals,
 * My Account, PDF, and Excel exports.
 */
enum class CashFreshnessStatus {
    LIVE_CONFIRMED,
    LAST_CONFIRMED_CACHED,
    WAITING_TO_SYNC,
    NEEDS_CHECK,
    NOT_ACTIVATED
}

/**
 * Exact-paise reconciliation explaining how [businessProfit] relates to
 * [calculatedAvailableCash] from saved business records.
 */
data class AvailableBalanceBreakdown(
    val isOverall: Boolean = true,
    val openingCashBalance: Double = 0.0,
    val totalCollected: Double = 0.0,
    val cashCollected: Double = 0.0,
    val digitalReceipts: Double = 0.0,
    val businessPaidExpenses: Double = 0.0,
    val personallyPaidExpenses: Double = 0.0,
    val otherNonCashFundedExpenses: Double = 0.0,
    val totalOperatingExpenses: Double = 0.0,
    val businessProfit: Double = 0.0,
    val partnerWithdrawals: Double = 0.0,
    val cashAdjustments: Double = 0.0,
    val adjustmentsCount: Int = 0,
    val stage3CashDelta: Double = 0.0,
    val calculatedAvailableCash: Double = 0.0,
    val reconcilesExactly: Boolean = true,
    val reconciliationDeltaPaise: Long = 0L
)

/**
 * Unified authoritative cash projection ensuring Home, Business Overview,
 * Monthly Business Statement, Balance Sheet, Withdrawals, and exports never
 * silently drop server-committed cash adjustments on cached snapshots.
 */
data class AuthoritativeCashProjection(
    val workspaceId: String,
    val baseCalculatedCash: Double,
    val confirmedAdjustmentsDelta: Double,
    val authoritativeAvailableCash: Double,
    val confirmedEdits: List<CashBalanceEdit>,
    val freshness: CashFreshnessStatus,
    val pendingCashAdjustmentDelta: Double = 0.0,
    val hasPendingLocalOperations: Boolean = false,
    val hasRejectedOperations: Boolean = false
) {
    val allowsNewPartnerAdvance: Boolean
        get() = freshness == CashFreshnessStatus.LIVE_CONFIRMED &&
            !hasPendingLocalOperations &&
            !hasRejectedOperations

    fun shortStatusLabel(isTamil: Boolean, hasPhysicalConfirmation: Boolean = false): String = when (freshness) {
        CashFreshnessStatus.LIVE_CONFIRMED ->
            if (hasPhysicalConfirmation) {
                if (isTamil) "ஒத்திசைந்தது · இந்த சாதனத்தில் எண்ணப்பட்டது"
                else "Synced · Counted on this device"
            } else {
                if (isTamil) "சேமித்த பதிவுகளிலிருந்து கணக்கிடப்பட்டது"
                else "Calculated from saved records"
            }
        CashFreshnessStatus.LAST_CONFIRMED_CACHED ->
            if (isTamil) "கடைசியாக அறிந்த ரொக்கம் · ஒத்திசைவு காத்திருக்கிறது"
            else "Last known cash · Waiting to sync"
        CashFreshnessStatus.WAITING_TO_SYNC ->
            if (isTamil) "ஒத்திசைவுக்காக காத்திருக்கிறது" else "Waiting to sync"
        CashFreshnessStatus.NEEDS_CHECK ->
            if (isTamil) "பண இருப்பு சரிபார்ப்பு தேவை" else "Cash needs checking"
        CashFreshnessStatus.NOT_ACTIVATED ->
            if (isTamil) "பண திருத்தம் இன்னும் செயல்படுத்தப்படவில்லை" else "Cash adjustment not yet active"
    }

    fun explanatoryNote(isTamil: Boolean): String = when (freshness) {
        CashFreshnessStatus.LIVE_CONFIRMED -> ""
        CashFreshnessStatus.LAST_CONFIRMED_CACHED ->
            if (isTamil) "சேவையகத்தில் முன்பு உறுதிப்படுத்தப்பட்ட பணத் திருத்தங்கள் சேர்க்கப்பட்டுள்ளன. இணையம் இணைந்தவுடன் புதுப்பிக்கப்படும்."
            else "Previously synced cash corrections are included. Connect to the internet to refresh the latest cloud cash."
        CashFreshnessStatus.WAITING_TO_SYNC ->
            if (isTamil) "சில புதிய பதிவுகள் இன்னும் மேகத்தில் ஒத்திசைக்கப்படவில்லை."
            else "Some recent records have not synced yet."
        CashFreshnessStatus.NEEDS_CHECK ->
            if (isTamil) "பண இருப்பு வரலாற்றில் சரிபார்ப்பு தேவை உள்ளது."
            else "Cash history needs checking before recording new adjustments or advances."
        CashFreshnessStatus.NOT_ACTIVATED ->
            if (isTamil) "அனைத்து பங்குதாரர் செயலிகளும் புதுப்பிக்கப்பட்ட பின் பணத் திருத்தம் செயல்படும்."
            else "Cash adjustments activate once all partner apps are updated."
    }
}

internal fun roundMoney(value: Double): Double =
    if (value.isFinite()) BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toDouble() else 0.0

private fun toPaise(value: Double): Long =
    if (value.isFinite()) BigDecimal.valueOf(value).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong() else 0L

private fun fromPaise(paise: Long): Double = paise / 100.0

internal fun plainBusinessRoleDisplayName(
    role: String?,
    workspaceId: String,
    members: List<com.example.data.firebase.WorkspaceMember>,
    isTamil: Boolean,
    forcePartnership: Boolean = false
): String {
    val cleanRole = role?.trim().orEmpty()
    if (cleanRole.isBlank()) return if (isTamil) "பயனர்" else "Member"
    val normalized = RoleUtils.normalizeRole(cleanRole)
    if (forcePartnership && normalized in setOf(RoleUtils.ROLE_OWNER, RoleUtils.ROLE_PARTNER)) {
        return RoleUtils.getRoleDisplayName(RoleUtils.ROLE_PARTNER, isTamil)
    }
    return resolveWorkspaceDisplayRole(cleanRole, workspaceId, members, isTamil).ifBlank {
        if (isTamil) "பயனர்" else "Member"
    }
}

object UnifiedCashProjection {

    /**
     * Resolves server-committed cash edits without silently zeroing them when
     * Firestore serves an already-committed history from local persistent cache.
     *
     * Rules:
     * - Edits must belong to [workspaceId] and have a server-assigned [CashBalanceEdit.confirmedAt] > 0L.
     * - If [cashState.error] is non-blank, adjustments cannot be trusted -> excluded and flagged NEEDS_CHECK.
     * - If [cashState.enabled] and [cashState.loaded] and [cashState.error.isBlank()]:
     *   - [cashState.confirmed] == true  -> LIVE_CONFIRMED, include all server-timestamped edits.
     *   - [cashState.confirmed] == false -> LAST_CONFIRMED_CACHED, STILL include server-timestamped edits
     *     (fixing the ₹1,190 vs ₹500 silent −₹690 drop bug!) while marking freshness as LAST_CONFIRMED_CACHED.
     * - If [cashState.enabled] and ![cashState.loaded] -> WAITING_TO_SYNC.
     */
    fun project(
        workspaceId: String,
        baseCalculatedCash: Double,
        cashState: CashBalanceState,
        hasPendingLocalOperations: Boolean = false,
        hasRejectedOperations: Boolean = false
    ): AuthoritativeCashProjection {
        val cleanWorkspace = workspaceId.trim()
        val scopedServerEdits = if (cleanWorkspace.isBlank()) {
            emptyList()
        } else {
            cashState.edits
                .filter { it.workspaceId == cleanWorkspace && it.confirmedAt > 0L }
                .sortedBy { it.revision }
        }
        val scopedDelta = roundMoney(scopedServerEdits.sumOf { it.deltaPaise } / 100.0)

        val resolved: Quad<List<CashBalanceEdit>, Double, Double, CashFreshnessStatus> = when {
            cashState.error.isNotBlank() -> Quad(
                emptyList(),
                0.0,
                scopedDelta,
                CashFreshnessStatus.NEEDS_CHECK
            )
            !cashState.enabled -> {
                // Legacy / pre-activation workspaces still honor any server-confirmed edits passed in
                val status = when {
                    hasRejectedOperations -> CashFreshnessStatus.NEEDS_CHECK
                    hasPendingLocalOperations -> CashFreshnessStatus.WAITING_TO_SYNC
                    else -> CashFreshnessStatus.LIVE_CONFIRMED
                }
                Quad(scopedServerEdits, scopedDelta, 0.0, status)
            }
            !cashState.loaded -> Quad(
                emptyList<CashBalanceEdit>(),
                0.0,
                scopedDelta,
                CashFreshnessStatus.WAITING_TO_SYNC
            )
            !cashState.confirmed && cashState.servedFromCache -> Quad(
                scopedServerEdits,
                scopedDelta,
                0.0,
                if (hasRejectedOperations) CashFreshnessStatus.NEEDS_CHECK else CashFreshnessStatus.LAST_CONFIRMED_CACHED
            )
            !cashState.confirmed -> Quad(
                emptyList<CashBalanceEdit>(),
                0.0,
                scopedDelta,
                CashFreshnessStatus.WAITING_TO_SYNC
            )
            hasRejectedOperations -> Quad(
                scopedServerEdits,
                scopedDelta,
                0.0,
                CashFreshnessStatus.NEEDS_CHECK
            )
            hasPendingLocalOperations -> Quad(
                scopedServerEdits,
                scopedDelta,
                0.0,
                CashFreshnessStatus.WAITING_TO_SYNC
            )
            else -> Quad(
                scopedServerEdits,
                scopedDelta,
                0.0,
                CashFreshnessStatus.LIVE_CONFIRMED
            )
        }
        val (usableEdits, usableDelta, pendingDelta, freshness) = resolved

        val roundedBase = roundMoney(baseCalculatedCash)
        val total = roundMoney(roundedBase + usableDelta)
        return AuthoritativeCashProjection(
            workspaceId = cleanWorkspace,
            baseCalculatedCash = roundedBase,
            confirmedAdjustmentsDelta = usableDelta,
            authoritativeAvailableCash = total,
            confirmedEdits = usableEdits,
            freshness = freshness,
            pendingCashAdjustmentDelta = pendingDelta,
            hasPendingLocalOperations = hasPendingLocalOperations,
            hasRejectedOperations = hasRejectedOperations
        )
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    /**
     * Computes exact-paise [AvailableBalanceBreakdown] for the Home dashboard or an Overall view
     * from workspace records and the active [AuthoritativeCashProjection].
     */
    fun buildAvailableBalanceBreakdown(
        workspaceId: String,
        jobs: List<JobEntryEntity>,
        payments: List<PaymentEntity>,
        expenses: List<ExpenseEntity>,
        withdrawals: List<WithdrawalEntity>,
        cashProjection: AuthoritativeCashProjection?,
        externalLoans: List<ExternalLoanEntity> = emptyList(),
        externalLoanRepayments: List<ExternalLoanRepaymentEntity> = emptyList(),
        settlementRepayments: List<SettlementRepaymentEntity> = emptyList()
    ): AvailableBalanceBreakdown {
        val cleanWs = workspaceId.trim()
        val scopedPayments = payments.filter {
            (cleanWs.isBlank() || it.workspaceId == cleanWs) &&
                it.status.equals("ACTIVE", ignoreCase = true)
        }
        val legacyJobs = reconciledLegacyReceiptJobs(cleanWs, payments, jobs)
        val cashCollectedPaise = scopedPayments
            .filter { it.paymentMethod.trim().equals("Cash", ignoreCase = true) }
            .sumOf { toPaise(it.amount) } +
            legacyJobs
                .filter { recordedLegacyPaymentMethod(it.notes) == "Cash" }
                .sumOf { toPaise(it.amountReceived) }
        val digitalReceiptsPaise = scopedPayments
            .filterNot { it.paymentMethod.trim().equals("Cash", ignoreCase = true) }
            .sumOf { toPaise(it.amount) } +
            legacyJobs
                .filterNot { recordedLegacyPaymentMethod(it.notes) == "Cash" }
                .sumOf { toPaise(it.amountReceived) }
        val totalCollectedPaise = cashCollectedPaise + digitalReceiptsPaise

        val scopedExpenses = expenses.filter { cleanWs.isBlank() || it.workspaceId == cleanWs }
        var businessPaidPaise = 0L
        var personalPaidPaise = 0L
        var otherNonCashPaidPaise = 0L
        scopedExpenses.forEach { exp ->
            val amtPaise = toPaise(exp.amount)
            when (ExpenseAnalytics.fundingKey(exp)) {
                "BUSINESS" -> businessPaidPaise += amtPaise
                "PERSONAL" -> personalPaidPaise += amtPaise
                else -> otherNonCashPaidPaise += amtPaise
            }
        }
        val totalOpExpensesPaise = businessPaidPaise + personalPaidPaise + otherNonCashPaidPaise
        val businessProfitPaise = totalCollectedPaise - totalOpExpensesPaise

        val withdrawalsPaise = withdrawals
            .filter { cleanWs.isBlank() || it.workspaceId == cleanWs }
            .sumOf { toPaise(it.amount) }

        val loanCashInPaise = externalLoans
            .filter { (cleanWs.isBlank() || it.workspaceId == cleanWs) && it.destination == "BUSINESS_CASH" }
            .sumOf { toPaise(it.principalAmount) }
        val loanRepaidOutPaise = externalLoanRepayments
            .filter { (cleanWs.isBlank() || it.workspaceId == cleanWs) && it.source == "BUSINESS_CASH" }
            .sumOf { toPaise(it.totalPaid) }
        val settlementCashInPaise = settlementRepayments
            .filter {
                (cleanWs.isBlank() || it.workspaceId == cleanWs) &&
                    it.status == "CONFIRMED" &&
                    it.mode in setOf("INTO_BUSINESS", "INTO_BUSINESS_FOR_PARTNER")
            }
            .sumOf { toPaise(it.amount) }
        val stage3Paise = loanCashInPaise - loanRepaidOutPaise + settlementCashInPaise

        val adjustmentsPaise = toPaise(cashProjection?.confirmedAdjustmentsDelta ?: 0.0)
        val baseAvailablePaise = cashCollectedPaise - businessPaidPaise - withdrawalsPaise + stage3Paise
        val availablePaise = baseAvailablePaise + adjustmentsPaise
        val reconciledPaise = businessProfitPaise +
            personalPaidPaise +
            otherNonCashPaidPaise -
            digitalReceiptsPaise -
            withdrawalsPaise +
            adjustmentsPaise +
            stage3Paise
        val diffPaise = availablePaise - reconciledPaise

        return AvailableBalanceBreakdown(
            isOverall = true,
            openingCashBalance = 0.0,
            totalCollected = fromPaise(totalCollectedPaise),
            cashCollected = fromPaise(cashCollectedPaise),
            digitalReceipts = fromPaise(digitalReceiptsPaise),
            businessPaidExpenses = fromPaise(businessPaidPaise),
            personallyPaidExpenses = fromPaise(personalPaidPaise),
            otherNonCashFundedExpenses = fromPaise(otherNonCashPaidPaise),
            totalOperatingExpenses = fromPaise(totalOpExpensesPaise),
            businessProfit = fromPaise(businessProfitPaise),
            partnerWithdrawals = fromPaise(withdrawalsPaise),
            cashAdjustments = fromPaise(adjustmentsPaise),
            adjustmentsCount = cashProjection?.confirmedEdits?.size ?: 0,
            stage3CashDelta = fromPaise(stage3Paise),
            calculatedAvailableCash = fromPaise(availablePaise),
            reconcilesExactly = diffPaise == 0L,
            reconciliationDeltaPaise = diffPaise
        )
    }

    /**
     * Derives exact-paise [AvailableBalanceBreakdown] from a projected
     * [MonthlyBusinessStatementSnapshot] so Monthly Business Statement, Balance Sheet,
     * Business Overview, PDFs, and Excel stay strictly consistent.
     */
    fun breakdownFromStatement(
        statement: MonthlyBusinessStatementSnapshot,
        availableCashOverride: Double? = null
    ): AvailableBalanceBreakdown = breakdownFromParts(
        isOverall = statement.metadata.period.isOverall,
        prof = statement.profitability,
        recon = statement.cashReconciliation,
        availableCashOverride = availableCashOverride
    )

    fun breakdownFromBalanceSheet(
        snapshot: com.example.data.reporting.BalanceSheetSnapshot,
        availableCashOverride: Double? = null
    ): AvailableBalanceBreakdown = breakdownFromParts(
        isOverall = snapshot.metadata.period.isOverall,
        prof = snapshot.profitability,
        recon = snapshot.cashReconciliation,
        availableCashOverride = availableCashOverride
    )

    private fun breakdownFromParts(
        isOverall: Boolean,
        prof: com.example.data.reporting.OperatingProfitSummary,
        recon: com.example.data.reporting.CashReconciliationSummary,
        availableCashOverride: Double? = null
    ): AvailableBalanceBreakdown {
        val openingPaise = if (isOverall) 0L else when (val op = recon.openingCashBalance) {
            is CashBalanceStatus.Recorded -> toPaise(op.amount)
            is CashBalanceStatus.Verified -> toPaise(op.amount)
            is CashBalanceStatus.Unverified -> 0L
        }
        val cashCollectedPaise = toPaise(prof.cashCollections)
        val digitalReceiptsPaise = toPaise(prof.nonCashCollections)
        val totalCollectedPaise = cashCollectedPaise + digitalReceiptsPaise

        val businessPaidPaise = toPaise(prof.businessPaidExpensesNet)
        val personalPaidPaise = toPaise(prof.personallyFundedExpensesNet)
        val otherNonCashPaidPaise = toPaise(prof.loanFundedExpensesNet) + toPaise(prof.unknownFundingExpensesNet)
        val totalOpExpensesPaise = businessPaidPaise + personalPaidPaise + otherNonCashPaidPaise
        val businessProfitPaise = totalCollectedPaise - totalOpExpensesPaise

        val withdrawalsPaise = toPaise(recon.verifiedWithdrawalsOutflows)
        val adjustmentsPaise = toPaise(recon.verifiedCashAdjustments)
        val stage3Paise = toPaise(recon.verifiedStage3CashDelta)

        val targetClosingPaise = when {
            availableCashOverride != null && isOverall -> toPaise(availableCashOverride)
            recon.closingCashBalance is CashBalanceStatus.Recorded -> toPaise(recon.closingCashBalance.amount)
            recon.closingCashBalance is CashBalanceStatus.Verified -> toPaise(recon.closingCashBalance.amount)
            else -> openingPaise + cashCollectedPaise - businessPaidPaise - withdrawalsPaise + adjustmentsPaise + stage3Paise
        }
        val reconciledPaise = openingPaise +
            businessProfitPaise +
            personalPaidPaise +
            otherNonCashPaidPaise -
            digitalReceiptsPaise -
            withdrawalsPaise +
            adjustmentsPaise +
            stage3Paise
        val diffPaise = targetClosingPaise - reconciledPaise

        return AvailableBalanceBreakdown(
            isOverall = isOverall,
            openingCashBalance = fromPaise(openingPaise),
            totalCollected = fromPaise(totalCollectedPaise),
            cashCollected = fromPaise(cashCollectedPaise),
            digitalReceipts = fromPaise(digitalReceiptsPaise),
            businessPaidExpenses = fromPaise(businessPaidPaise),
            personallyPaidExpenses = fromPaise(personalPaidPaise),
            otherNonCashFundedExpenses = fromPaise(otherNonCashPaidPaise),
            totalOperatingExpenses = fromPaise(totalOpExpensesPaise),
            businessProfit = fromPaise(businessProfitPaise),
            partnerWithdrawals = fromPaise(withdrawalsPaise),
            cashAdjustments = fromPaise(adjustmentsPaise),
            adjustmentsCount = recon.adjustmentsCount,
            stage3CashDelta = fromPaise(stage3Paise),
            calculatedAvailableCash = fromPaise(targetClosingPaise),
            reconcilesExactly = diffPaise == 0L,
            reconciliationDeltaPaise = diffPaise
        )
    }
}

/**
 * Plain-English and natural Tamil descriptions replacing confusing repeated "Unverified" labels.
 */
object PlainCashStatusFormatter {

    fun shortLabel(
        status: CashBalanceStatus,
        isTamil: Boolean,
        formatMoney: (Double) -> String,
        isClosing: Boolean = false
    ): String = when (status) {
        is CashBalanceStatus.Verified -> {
            val formatted = formatMoney(status.amount)
            if (status.isReconstructed) {
                if (isTamil) "$formatted (கணக்கிடப்பட்டது)" else "$formatted (Reconstructed)"
            } else {
                formatted
            }
        }
        is CashBalanceStatus.Recorded -> formatMoney(status.amount)
        is CashBalanceStatus.Unverified -> shortReasonLabel(status.reasons, isTamil, isClosing)
    }

    fun statusBadgeLabel(status: CashBalanceStatus, isTamil: Boolean): String = when (status) {
        is CashBalanceStatus.Verified ->
            if (status.isReconstructed) {
                if (isTamil) "கணக்கிலிருந்து மறுகட்டமைக்கப்பட்டது" else "Reconstructed from count"
            } else {
                if (isTamil) "நேரில் உறுதிப்படுத்தப்பட்டது" else "Physically verified"
            }
        is CashBalanceStatus.Recorded ->
            if (isTamil) "சேமித்த பதிவுகளிலிருந்து" else "From saved records"
        is CashBalanceStatus.Unverified ->
            if (isTamil) "சரிபார்ப்பு தேவை" else "Needs checking"
    }

    fun recordedCashExplanation(isTamil: Boolean, isOverall: Boolean): String =
        if (isOverall) {
            if (isTamil) {
                "பழைய பதிவுகள் (Old Entry) உட்பட சேமித்த பதிவுகளிலிருந்து ரொக்க இருப்பு கணக்கிடப்பட்டது; நேரில் பணம் எண்ணுவது விருப்பத்திற்கேற்ப."
            } else {
                "Calculated from saved entries including Old Entry records; physical cash count is optional."
            }
        } else {
            if (isTamil) {
                "இந்தக் காலத்திற்கு முந்தைய மற்றும் உள்ளேயான சேமித்த பதிவுகளிலிருந்து தொடக்க & இறுதி ரொக்கம் கணக்கிடப்பட்டது; நேரில் பணம் எண்ணுவது விருப்பத்திற்கேற்ப."
            } else {
                "Opening and closing cash are calculated automatically from saved entries before and during this period; physical cash count is optional."
            }
        }

    fun shortReasonLabel(
        reasons: List<UnverifiedCashReason>,
        isTamil: Boolean,
        isClosing: Boolean = false
    ): String {
        val primary = reasons.firstOrNull()
        return when (primary) {
            UnverifiedCashReason.UNKNOWN_OPENING_BALANCE ->
                if (isClosing) {
                    if (isTamil) "இறுதி ரொக்கம் கணக்கிட முடியவில்லை" else "Closing cash cannot be established"
                } else {
                    if (isTamil) "தொடக்க ரொக்கம் பதிவு செய்யப்படவில்லை" else "Starting cash not recorded"
                }
            UnverifiedCashReason.CASH_ADJUSTMENTS_UNCONFIRMED ->
                if (isTamil) "பண புதுப்பிப்பு ஒத்திசைவுக்காக காத்திருக்கிறது" else "Cash update waiting to sync"
            UnverifiedCashReason.PENDING_SYNC_OPERATIONS,
            UnverifiedCashReason.STAGE3_FINANCING_UNSYNCED ->
                if (isTamil) "சில பதிவுகள் ஒத்திசைவுக்காக காத்திருக்கின்றன" else "Some records waiting to sync"
            UnverifiedCashReason.UNDATED_LEGACY_RECEIPTS,
            UnverifiedCashReason.UNDATED_TRANSACTIONS,
            UnverifiedCashReason.AMBIGUOUS_ALLOCATIONS,
            UnverifiedCashReason.REJECTED_OPERATIONS_NEED_REVIEW,
            UnverifiedCashReason.BACKDATED_CHANGE_AFTER_CONFIRMATION ->
                if (isTamil) "சில பழைய ரொக்க பதிவுகள் சரிபார்ப்பு தேவை" else "Some older cash records need checking"
            null ->
                if (isClosing) {
                    if (isTamil) "இறுதி ரொக்கம் கணக்கிட முடியவில்லை" else "Closing cash cannot be established"
                } else {
                    if (isTamil) "தொடக்க ரொக்கம் பதிவு செய்யப்படவில்லை" else "Starting cash not recorded"
                }
        }
    }

    fun plainReasonDetail(reason: UnverifiedCashReason, isTamil: Boolean): String = when (reason) {
        UnverifiedCashReason.UNKNOWN_OPENING_BALANCE ->
            if (isTamil) "முந்தைய தொடக்க ரொக்க இருப்பு பதிவு செய்யப்படாததால் இந்தக் கால பண நகர்வு மட்டும் காட்டப்படுகிறது."
            else "Starting cash was not recorded earlier, so only recorded cash movement for this period is shown."
        UnverifiedCashReason.UNDATED_LEGACY_RECEIPTS ->
            if (isTamil) "சில பழைய வரவுகளில் தேதி இல்லாததால் அவை அனைத்து கால மொத்தத்தில் மட்டும் சேர்க்கப்பட்டுள்ளன."
            else "Some older receipts have no date, so they are included only in All-Time totals."
        UnverifiedCashReason.UNDATED_TRANSACTIONS ->
            if (isTamil) "சில பழைய செலவு அல்லது எடுப்புப் பதிவுகளில் தேதி இல்லை."
            else "Some older expenses or withdrawals do not have a recorded date."
        UnverifiedCashReason.AMBIGUOUS_ALLOCATIONS ->
            if (isTamil) "பிரித்த வசூல் பதிவுகளில் ஒன்றைச் சரிபார்க்க வேண்டும்."
            else "A split customer payment needs checking."
        UnverifiedCashReason.PENDING_SYNC_OPERATIONS ->
            if (isTamil) "சில புதிய பதிவுகள் இன்னும் மேகத்தில் ஒத்திசைக்கப்படவில்லை; ஒத்திசைந்ததும் கணக்கில் சேரும்."
            else "Some recent records have not synced yet and will be included once synced."
        UnverifiedCashReason.REJECTED_OPERATIONS_NEED_REVIEW ->
            if (isTamil) "சில ஒத்திசைவு பதிவுகள் தோல்வியடைந்துள்ளன; அவற்றைச் சரிபார்க்க வேண்டும்."
            else "Some sync items need checking before totals can be fully confirmed."
        UnverifiedCashReason.CASH_ADJUSTMENTS_UNCONFIRMED ->
            if (isTamil) "பண புதுப்பிப்பு மேகத்துடன் ஒத்திசைவுக்காக காத்திருக்கிறது."
            else "Cash update is waiting to sync with the cloud."
        UnverifiedCashReason.STAGE3_FINANCING_UNSYNCED ->
            if (isTamil) "சில கடன் அல்லது திருப்பிச் செலுத்தல் பதிவுகள் இன்னும் ஒத்திசைக்கப்படவில்லை."
            else "Some loan or repayment records have not synced yet."
        UnverifiedCashReason.BACKDATED_CHANGE_AFTER_CONFIRMATION ->
            if (isTamil) "கடைசி ரொக்க உறுதிப்படுத்தலுக்குப் பிறகு பழைய தேதியில் பதிவு சேர்க்கப்பட்டுள்ளதால் மறுசரிபார்ப்பு தேவை."
            else "A backdated entry was recorded after the last cash confirmation, so cash needs to be re-checked."
    }
}

/**
 * Structured reason options for Adjust Cash Balance so Partners choose a clear
 * plain-language reason without writing accounting jargon.
 */
enum class CashAdjustmentStructuredReason(
    val code: String,
    val labelEn: String,
    val labelTa: String,
    val suggestMissingTransaction: Boolean = false
) {
    COUNTING_CORRECTION(
        "COUNTING_CORRECTION",
        "Cash counting correction",
        "பணம் எண்ணிய திருத்தம்"
    ),
    CASH_SHORTAGE(
        "CASH_SHORTAGE",
        "Cash shortage",
        "ரொக்கப் பற்றாக்குறை"
    ),
    EXTRA_CASH_FOUND(
        "EXTRA_CASH_FOUND",
        "Extra cash found",
        "கூடுதல் ரொக்கம் கிடைத்தது"
    ),
    MISSING_TRANSACTION(
        "MISSING_TRANSACTION",
        "Missing transaction",
        "விடுபட்ட பதிவு",
        suggestMissingTransaction = true
    ),
    REASON_UNKNOWN(
        "REASON_UNKNOWN",
        "Reason not yet known",
        "காரணம் இன்னும் தெரியவில்லை"
    ),
    OTHER(
        "OTHER",
        "Other",
        "மற்றவை"
    );

    fun label(isTamil: Boolean): String = if (isTamil) labelTa else labelEn

    fun buildAuditReason(customNote: String): String {
        val cleanNote = customNote.trim()
        return when {
            this == OTHER && cleanNote.isNotBlank() -> cleanNote
            cleanNote.isNotBlank() -> "$labelEn: $cleanNote"
            else -> labelEn
        }
    }
}

/**
 * Audit record for Confirm Cash Balance (zero financial movement).
 * Stored device-locally per workspace until the cloud `cashBalanceConfirmations`
 * collection & Firestore rules are approved (Phase 0.9 gate).
 */
data class CashConfirmationRecord(
    val id: String = UUID.randomUUID().toString(),
    val workspaceId: String,
    val confirmedAmountPaise: Long,
    val actorUid: String,
    val actorName: String,
    val note: String = "",
    val confirmedAtMillis: Long = System.currentTimeMillis(),
    val isDeviceLocal: Boolean = true
)

object CashConfirmationLocalStore {
    private const val PREFS_NAME = "trac_cash_confirmations_v1"
    private const val MAX_RECORDS = 50

    fun load(context: Context, workspaceId: String): List<CashConfirmationRecord> {
        val cleanWs = workspaceId.trim()
        if (cleanWs.isBlank()) return emptyList()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(key(cleanWs), null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        CashConfirmationRecord(
                            id = obj.optString("id"),
                            workspaceId = obj.optString("workspaceId", cleanWs),
                            confirmedAmountPaise = obj.optLong("confirmedAmountPaise", 0L),
                            actorUid = obj.optString("actorUid"),
                            actorName = obj.optString("actorName"),
                            note = obj.optString("note"),
                            confirmedAtMillis = obj.optLong("confirmedAtMillis", 0L),
                            isDeviceLocal = obj.optBoolean("isDeviceLocal", true)
                        )
                    )
                }
            }.sortedByDescending { it.confirmedAtMillis }
        }.getOrDefault(emptyList())
    }

    fun record(context: Context, record: CashConfirmationRecord): List<CashConfirmationRecord> {
        val cleanWs = record.workspaceId.trim()
        if (cleanWs.isBlank()) return emptyList()
        val updated = (listOf(record) + load(context, cleanWs))
            .distinctBy { it.id }
            .sortedByDescending { it.confirmedAtMillis }
            .take(MAX_RECORDS)
        val arr = JSONArray()
        updated.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("workspaceId", item.workspaceId)
                    put("confirmedAmountPaise", item.confirmedAmountPaise)
                    put("actorUid", item.actorUid)
                    put("actorName", item.actorName)
                    put("note", item.note)
                    put("confirmedAtMillis", item.confirmedAtMillis)
                    put("isDeviceLocal", item.isDeviceLocal)
                }
            )
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(key(cleanWs), arr.toString()).apply()
        return updated
    }

    private fun key(workspaceId: String) = "confirmations_$workspaceId"
}
