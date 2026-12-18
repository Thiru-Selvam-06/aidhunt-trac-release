package com.example.ui.util

import com.example.data.auth.RoleUtils
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.ProfitShareAllocation
import com.example.data.firebase.WorkspaceMember
import kotlin.math.abs

/**
 * Represents how a Partner's profit share is displayed without misleading
 * rounded percentages such as "33.3333%" when Partners split equally.
 */
enum class PartnerShareDisplayMode {
    EQUAL_SHARE,
    CUSTOM_PERCENTAGE
}

/**
 * Explicit confirmed advance settlement event (cash return or non-cash future profit recovery).
 * Historical excess withdrawals are NEVER auto-converted into this model.
 */
data class PartnerAdvanceSettlementEntry(
    val id: String,
    val workspaceId: String,
    val partnerUid: String,
    val amount: Double,
    val isProfitRecovery: Boolean, // false = Cash Return into business, true = Non-cash Profit Recovery
    val recoveryKey: String = "",  // Idempotency key for profit recovery
    val note: String = "",
    val timestampMillis: Long = System.currentTimeMillis()
)

/**
 * Signed, UID-keyed Partner financial position (Phases 2–4).
 *
 * Financial invariants:
 * - Preserves signed negative balances (`signedRemainingProfit < 0`) so historical
 *   deficits such as -₹14,903.34 are visible instead of silently clamped to ₹0.
 * - Never auto-converts historical share over-withdrawals into confirmed advances.
 * - Keeps Personal Expenses to Receive (reimbursement) separate from Profit Share.
 * - Never double-deducts Partner Advances or Profit Recovery.
 */
data class SignedPartnerAccount(
    val partnerUid: String,
    val partnerName: String,
    val securityRole: String,
    val displayRoleEn: String,
    val displayRoleTa: String,
    val phone: String = "",
    val isActiveMember: Boolean = true,
    val shareDisplayMode: PartnerShareDisplayMode = PartnerShareDisplayMode.EQUAL_SHARE,
    val shareParticipantCount: Int = 1,
    val effectivePercentage: Double = 0.0,
    val totalEarnedProfit: Double = 0.0,
    val profitTaken: Double = 0.0,
    val profitAppliedToAdvance: Double = 0.0,
    val signedRemainingProfit: Double = 0.0,
    val withdrawableProfit: Double = 0.0,
    val historicalExcessRequiringReview: Double = 0.0,
    val personalExpensesPaid: Double = 0.0,
    val reimbursementsReceived: Double = 0.0,
    val reimbursementRemaining: Double = 0.0,
    val confirmedAdvanceIssued: Double = 0.0,
    val advanceCashRepaid: Double = 0.0,
    val advanceProfitRecovered: Double = 0.0,
    val confirmedAdvanceOutstanding: Double = 0.0,
    val sharedBusinessExpenseShare: Double = 0.0,
    val netAccountPosition: Double = 0.0,
    val availableFromOwnEntitlement: Double = 0.0,
    val availableToTakeFromSharedCashNow: Double = 0.0,
    val sharedCashShortage: Double = 0.0
) {
    fun displayRole(isTamil: Boolean): String = if (isTamil) displayRoleTa else displayRoleEn

    fun shareBadgeLabel(isTamil: Boolean): String {
        if (shareDisplayMode == PartnerShareDisplayMode.EQUAL_SHARE) {
            val fraction = when (shareParticipantCount) {
                1 -> if (isTamil) "100%" else "100%"
                2 -> "½"
                3 -> "⅓"
                4 -> "¼"
                else -> "1/$shareParticipantCount"
            }
            return if (shareParticipantCount <= 1) {
                if (isTamil) "முழு பங்கு (100%)" else "Full Share (100%)"
            } else {
                if (isTamil) "சம பங்கு — தலா $fraction" else "Equal Share — $fraction each"
            }
        }
        val rounded = if (effectivePercentage % 1.0 == 0.0) "${effectivePercentage.toInt()}%" else String.format("%.2f%%", effectivePercentage)
        return if (isTamil) "தனிப்பயன் பங்கு — $rounded" else "Custom Share — $rounded"
    }

    val hasHistoricalExcess: Boolean get() = historicalExcessRequiringReview > 0.005
    val hasConfirmedAdvance: Boolean get() = confirmedAdvanceOutstanding > 0.005
}

data class WorkspacePartnerLedgerSummary(
    val workspaceId: String,
    val totalReceived: Double,
    val totalOperatingExpenses: Double,
    val totalDistributableProfit: Double,
    val sumOfPartnerEarnedProfit: Double,
    val authoritativeSpendableCash: Double,
    val accounts: List<SignedPartnerAccount>,
    val isEqualSplit: Boolean
) {
    val hasAnyHistoricalExcessReview: Boolean get() = accounts.any { it.hasHistoricalExcess }
    val hasAnyConfirmedAdvance: Boolean get() = accounts.any { it.hasConfirmedAdvance }
}

/**
 * Planned outcome of a Partner taking money from shared business cash (Phase 3).
 * No Partner/Owner approval workflow is required.
 */
sealed class PartnerAdvancePlanResult {
    data class Allowed(
        val partnerUid: String,
        val requestedAmount: Double,
        val normalProfitPortion: Double,
        val reimbursementPortion: Double,
        val additionalAdvancePortion: Double,
        val spendableCashBefore: Double,
        val spendableCashAfter: Double,
        val partnerRemainingProfitAfter: Double,
        val partnerAdvanceOutstandingAfter: Double,
        val requiresAdvanceRecord: Boolean
    ) : PartnerAdvancePlanResult()

    data class Blocked(
        val reasonCode: String,
        val messageEn: String,
        val messageTa: String
    ) : PartnerAdvancePlanResult() {
        fun message(isTamil: Boolean): String = if (isTamil) messageTa else messageEn
    }
}

/**
 * Planned outcome of a Partner returning cash against a confirmed advance (Phase 4).
 * Cash return increases business cash and reduces advance balance — NEVER revenue or profit.
 */
sealed class AdvanceCashRepaymentResult {
    data class Allowed(
        val partnerUid: String,
        val repaymentAmount: Double,
        val businessCashIncrease: Double,
        val advanceOutstandingBefore: Double,
        val advanceOutstandingAfter: Double,
        val revenueImpact: Double = 0.0,
        val profitImpact: Double = 0.0
    ) : AdvanceCashRepaymentResult()

    data class Blocked(
        val reasonCode: String,
        val messageEn: String,
        val messageTa: String
    ) : AdvanceCashRepaymentResult() {
        fun message(isTamil: Boolean): String = if (isTamil) messageTa else messageEn
    }
}

/**
 * Planned outcome of explicit, idempotent non-cash Future Profit Recovery (Phase 4).
 * Never triggered automatically by viewing reports or changing filters.
 */
sealed class AdvanceProfitRecoveryResult {
    data class Applied(
        val partnerUid: String,
        val recoveryKey: String,
        val recoveredAmount: Double,
        val businessCashChange: Double = 0.0,
        val advanceOutstandingBefore: Double,
        val advanceOutstandingAfter: Double,
        val remainingNewProfitAfter: Double
    ) : AdvanceProfitRecoveryResult()

    data class NoOp(
        val reasonCode: String,
        val messageEn: String,
        val messageTa: String
    ) : AdvanceProfitRecoveryResult() {
        fun message(isTamil: Boolean): String = if (isTamil) messageTa else messageEn
    }
}

object PartnerAccountEngine {

    /**
     * Computes deterministic, UID-keyed signed Partner accounts.
     * - Equal share uses exact paise conservation (`equalMoneyShares`) so ₹27,290 ÷ 3 sums to ₹27,290.00 exactly.
     * - Preserves negative `signedRemainingProfit` (e.g. Sriram -₹14,903.34) separately as `historicalExcessRequiringReview`.
     * - Tracks explicit advances (`Personal Use` / `Advance`) separately from historical share deficits.
     */
    fun calculateSignedAccounts(
        workspaceId: String,
        jobs: List<JobEntryEntity>,
        expenses: List<ExpenseEntity>,
        withdrawals: List<WithdrawalEntity>,
        workspaceMembers: List<WorkspaceMember>,
        partners: List<PartnerEntity> = emptyList(),
        profitShareAllocations: Map<String, Int> = emptyMap(),
        profitShareAllocationDetails: Map<String, ProfitShareAllocation> = emptyMap(),
        authoritativeSpendableCash: Double = 0.0,
        advanceSettlements: List<PartnerAdvanceSettlementEntry> = emptyList(),
        businessName: String = ""
    ): WorkspacePartnerLedgerSummary {
        val cleanWs = workspaceId.trim()
        val scope = FinancialScope(mode = FinancialScopeMode.OVERALL, workspaceId = cleanWs)
        val scopedJobs = jobs.filter { cleanWs.isBlank() || it.workspaceId == cleanWs }
        val scopedExpenses = expenses.filter { cleanWs.isBlank() || it.workspaceId == cleanWs }
        val scopedWithdrawals = withdrawals.filter { cleanWs.isBlank() || it.workspaceId == cleanWs }
        val scopedMembers = workspaceMembers.filter { cleanWs.isBlank() || it.workspaceId == cleanWs }
        val scopedSettlements = advanceSettlements.filter { cleanWs.isBlank() || it.workspaceId == cleanWs }

        val summary = FinancialCalculationEngine.calculateSummary(scopedJobs, emptyList(), emptyList(), scope)
        val totalReceived = roundMoney(summary.totalReceived)
        val totalExpenses = roundMoney(scopedExpenses.sumOf { it.amount }).coerceAtLeast(0.0)
        val distributableProfit = roundMoney(maxOf(0.0, totalReceived - totalExpenses))

        val bizName = businessName.trim()
        val eligibleMembers = scopedMembers
            .filter { m ->
                m.uid.isNotBlank() &&
                    m.status.equals("active", ignoreCase = true) &&
                    RoleUtils.normalizeRole(m.role) in setOf(RoleUtils.ROLE_OWNER, RoleUtils.ROLE_PARTNER)
            }
            .distinctBy { it.uid }
            .filter { m ->
                val name = m.displayName?.trim().orEmpty()
                bizName.isBlank() || !name.equals(bizName, ignoreCase = true)
            }

        val memberUids = eligibleMembers.map { it.uid }
        val hasCustomAllocation = profitShareAllocations.isNotEmpty() && profitShareAllocations.values.sum() == 100
        val isEqual = !hasCustomAllocation || isEqualShareAllocation(memberUids.toSet(), profitShareAllocations)

        val shareMap: Map<String, Double> = if (isEqual) {
            equalMoneyShares(distributableProfit, memberUids)
        } else {
            val weights = memberUids.associateWith { maxOf(0, profitShareAllocations[it] ?: 0) }
            if (weights.values.sum() == 100) {
                percentageMoneyShares(distributableProfit, weights)
            } else {
                equalMoneyShares(distributableProfit, memberUids)
            }
        }

        val sharedBizCosts = equalMoneyShares(
            scopedExpenses.filter { it.paidBy.trim().equals("Business Paid", true) }.sumOf { it.amount },
            memberUids
        )

        val spendableCash = roundMoney(maxOf(0.0, authoritativeSpendableCash))

        val accounts = eligibleMembers.map { member ->
            val uid = member.uid
            val isOwner = RoleUtils.normalizeRole(member.role) == RoleUtils.ROLE_OWNER
            val detail = profitShareAllocationDetails[uid]
            val name = member.displayName?.takeIf { it.isNotBlank() }
                ?: detail?.displayName?.takeIf { it.isNotBlank() }
                ?: member.email?.takeIf { it.isNotBlank() }
                ?: if (isOwner) "Owner" else "Partner"
            val securityRole = if (isOwner) "Owner" else "Partner"
            val displayRoleEn = plainBusinessRoleDisplayName(securityRole, cleanWs, scopedMembers, isTamil = false)
            val displayRoleTa = plainBusinessRoleDisplayName(securityRole, cleanWs, scopedMembers, isTamil = true)

            val earnedProfit = roundMoney(shareMap[uid] ?: 0.0)
            val effectivePct = if (isEqual) {
                if (memberUids.isNotEmpty()) 100.0 / memberUids.size else 0.0
            } else {
                (profitShareAllocations[uid] ?: 0).toDouble()
            }

            // Personal Expenses to Receive ("I Paid")
            val personalExpensesPaid = roundMoney(
                scopedExpenses.filter {
                    it.paidBy.equals("I Paid", ignoreCase = true) && it.paidByUid == uid
                }.sumOf { it.amount }.coerceAtLeast(0.0)
            )

            // Categorized withdrawals
            var profitTakenRaw = 0.0
            var reimbursementTakenRaw = 0.0
            var explicitAdvanceRaw = 0.0

            scopedWithdrawals.filter { it.targetPartnerUid == uid }.forEach { w ->
                val cat = w.category.trim().lowercase()
                when {
                    cat.contains("borrow") -> {
                        // Legacy borrowing obligation — kept isolated from profit share
                    }
                    cat == "share & investment" || cat == "share and investment" || cat.contains("share & investment") -> {
                        val sharePart = Math.ceil(w.amount / 2.0)
                        val invPart = w.amount - sharePart
                        profitTakenRaw += sharePart
                        reimbursementTakenRaw += invPart
                    }
                    cat.contains("personal use") || cat.contains("advance") -> {
                        explicitAdvanceRaw += w.amount
                    }
                    cat.contains("investment") || cat.contains("reimburse") -> {
                        reimbursementTakenRaw += w.amount
                    }
                    else -> {
                        profitTakenRaw += w.amount
                    }
                }
            }

            // Advance settlements (cash returns + non-cash profit recovery)
            val partnerSettlements = scopedSettlements.filter { it.partnerUid == uid }
            val cashRepaid = roundMoney(
                partnerSettlements.filterNot { it.isProfitRecovery }.sumOf { it.amount }.coerceAtLeast(0.0)
            )
            val profitRecovered = roundMoney(
                partnerSettlements.filter { it.isProfitRecovery }
                    .distinctBy { it.recoveryKey.ifBlank { it.id } }
                    .sumOf { it.amount }
                    .coerceAtLeast(0.0)
            )

            val profitTaken = roundMoney(profitTakenRaw).coerceAtLeast(0.0)
            val reimbursementsReceived = roundMoney(reimbursementTakenRaw).coerceAtLeast(0.0)
            val confirmedAdvanceIssued = roundMoney(explicitAdvanceRaw).coerceAtLeast(0.0)

            // Signed remaining profit preserves negative historical deficits!
            val signedRemainingProfit = roundMoney(earnedProfit - profitTaken - profitRecovered)
            val withdrawableProfit = roundMoney(maxOf(0.0, signedRemainingProfit))
            val historicalExcess = roundMoney(maxOf(0.0, -signedRemainingProfit))

            val reimbursementRemaining = roundMoney(maxOf(0.0, personalExpensesPaid - reimbursementsReceived))
            val confirmedAdvanceOutstanding = roundMoney(
                maxOf(0.0, confirmedAdvanceIssued - cashRepaid - profitRecovered)
            )

            // Net position & available to take (zero double-deduction, and personal reimbursement is never auto-consumed for advance recovery)
            val netAccountPosition = roundMoney(
                signedRemainingProfit + reimbursementRemaining - confirmedAdvanceOutstanding
            )
            val availableFromOwnEntitlement = roundMoney(
                maxOf(0.0, withdrawableProfit - confirmedAdvanceOutstanding) + reimbursementRemaining
            )
            val availableNow = roundMoney(minOf(availableFromOwnEntitlement, spendableCash))
            val shortage = roundMoney(maxOf(0.0, availableFromOwnEntitlement - availableNow))

            SignedPartnerAccount(
                partnerUid = uid,
                partnerName = name.trim(),
                securityRole = securityRole,
                displayRoleEn = displayRoleEn,
                displayRoleTa = displayRoleTa,
                phone = member.phoneNumber.orEmpty(),
                isActiveMember = true,
                shareDisplayMode = if (isEqual) PartnerShareDisplayMode.EQUAL_SHARE else PartnerShareDisplayMode.CUSTOM_PERCENTAGE,
                shareParticipantCount = memberUids.size.coerceAtLeast(1),
                effectivePercentage = effectivePct,
                totalEarnedProfit = earnedProfit,
                profitTaken = profitTaken,
                profitAppliedToAdvance = profitRecovered,
                signedRemainingProfit = signedRemainingProfit,
                withdrawableProfit = withdrawableProfit,
                historicalExcessRequiringReview = historicalExcess,
                personalExpensesPaid = personalExpensesPaid,
                reimbursementsReceived = reimbursementsReceived,
                reimbursementRemaining = reimbursementRemaining,
                confirmedAdvanceIssued = confirmedAdvanceIssued,
                advanceCashRepaid = cashRepaid,
                advanceProfitRecovered = profitRecovered,
                confirmedAdvanceOutstanding = confirmedAdvanceOutstanding,
                sharedBusinessExpenseShare = roundMoney(sharedBizCosts[uid] ?: 0.0),
                netAccountPosition = netAccountPosition,
                availableFromOwnEntitlement = availableFromOwnEntitlement,
                availableToTakeFromSharedCashNow = availableNow,
                sharedCashShortage = shortage
            )
        }

        return WorkspacePartnerLedgerSummary(
            workspaceId = cleanWs,
            totalReceived = totalReceived,
            totalOperatingExpenses = totalExpenses,
            totalDistributableProfit = distributableProfit,
            sumOfPartnerEarnedProfit = roundMoney(accounts.sumOf { it.totalEarnedProfit }),
            authoritativeSpendableCash = spendableCash,
            accounts = accounts,
            isEqualSplit = isEqual
        )
    }

    /**
     * Phase 3: Plans a Partner Take Amount request WITHOUT requiring Partner/Owner approval.
     * - Automatically splits requested amount into normal profit share first (and optionally reimbursement),
     *   recording only the excess above available entitlement as a Partner Advance.
     * - Enforces authoritative spendable business cash ceiling ("Only ₹X cash is currently available").
     * - Blocks new Partner Advances when cash freshness is stale/unconfirmed/offline.
     * - Never alters any other Partner's earned profit or remaining share.
     */
    fun calculateAdvanceWithdrawalPlan(
        account: SignedPartnerAccount,
        requestedAmount: Double,
        cashProjection: AuthoritativeCashProjection,
        useReimbursementFirst: Boolean = false,
        currency: String = "₹"
    ): PartnerAdvancePlanResult {
        val cleanRequest = roundMoney(requestedAmount)
        if (!cleanRequest.isFinite() || cleanRequest <= 0.0) {
            return PartnerAdvancePlanResult.Blocked(
                reasonCode = "INVALID_AMOUNT",
                messageEn = "Enter an amount greater than $currency" + "0.",
                messageTa = "${currency}0 விட அதிகமான தொகையை உள்ளிடவும்."
            )
        }

        val spendableCash = roundMoney(maxOf(0.0, cashProjection.authoritativeAvailableCash))
        if (cleanRequest > spendableCash + 0.001) {
            val formattedCash = formatPlainInr(spendableCash, currency)
            return PartnerAdvancePlanResult.Blocked(
                reasonCode = "INSUFFICIENT_BUSINESS_CASH",
                messageEn = "Only $formattedCash cash is currently available.",
                messageTa = "தற்போது $formattedCash ரொக்கம் மட்டுமே கையிருப்பில் உள்ளது."
            )
        }

        var remaining = cleanRequest
        var reimbursementPortion = 0.0
        var normalProfitPortion = 0.0

        if (useReimbursementFirst && account.reimbursementRemaining > 0.0) {
            reimbursementPortion = roundMoney(minOf(remaining, account.reimbursementRemaining))
            remaining = roundMoney(remaining - reimbursementPortion)
        }
        if (remaining > 0.0 && account.withdrawableProfit > 0.0) {
            normalProfitPortion = roundMoney(minOf(remaining, account.withdrawableProfit))
            remaining = roundMoney(remaining - normalProfitPortion)
        }
        val additionalAdvancePortion = roundMoney(maxOf(0.0, remaining))

        // Enforce strict cash freshness check whenever an advance portion is needed
        if (additionalAdvancePortion > 0.005 && !cashProjection.allowsNewPartnerAdvance) {
            return PartnerAdvancePlanResult.Blocked(
                reasonCode = "STALE_OR_UNCONFIRMED_CASH",
                messageEn = "Connect and sync the latest business cash before recording a Partner Advance.",
                messageTa = "பங்குதாரர் முன்பணம் பதிவு செய்வதற்கு முன் இணையத்தில் இணைந்து சமீபத்திய ரொக்க இருப்பை ஒத்திசைக்கவும்."
            )
        }

        // Exact conservation verification
        val splitSum = roundMoney(normalProfitPortion + reimbursementPortion + additionalAdvancePortion)
        check(kotlin.math.abs(splitSum - cleanRequest) <= 0.01) { "Advance split conservation mismatch" }

        return PartnerAdvancePlanResult.Allowed(
            partnerUid = account.partnerUid,
            requestedAmount = cleanRequest,
            normalProfitPortion = normalProfitPortion,
            reimbursementPortion = reimbursementPortion,
            additionalAdvancePortion = additionalAdvancePortion,
            spendableCashBefore = spendableCash,
            spendableCashAfter = roundMoney(spendableCash - cleanRequest),
            partnerRemainingProfitAfter = roundMoney(account.signedRemainingProfit - normalProfitPortion),
            partnerAdvanceOutstandingAfter = roundMoney(account.confirmedAdvanceOutstanding + additionalAdvancePortion),
            requiresAdvanceRecord = additionalAdvancePortion > 0.005
        )
    }

    /**
     * Phase 4: Plans a Partner cash repayment ("Return Amount") against a confirmed advance.
     * - Increases business cash, decreases Partner Advance balance.
     * - Never counted as business revenue or distributable profit.
     */
    fun calculateCashRepaymentPlan(
        account: SignedPartnerAccount,
        repaymentAmount: Double,
        currency: String = "₹"
    ): AdvanceCashRepaymentResult {
        val cleanAmount = roundMoney(repaymentAmount)
        if (!cleanAmount.isFinite() || cleanAmount <= 0.0) {
            return AdvanceCashRepaymentResult.Blocked(
                reasonCode = "INVALID_AMOUNT",
                messageEn = "Enter a valid return amount greater than ${currency}0.",
                messageTa = "${currency}0 விட அதிகமான திருப்பிச் செலுத்தும் தொகையை உள்ளிடவும்."
            )
        }
        if (account.confirmedAdvanceOutstanding <= 0.005) {
            return AdvanceCashRepaymentResult.Blocked(
                reasonCode = "NO_OUTSTANDING_ADVANCE",
                messageEn = "There is no confirmed advance balance to return.",
                messageTa = "திருப்பிச் செலுத்த உறுதிப்படுத்தப்பட்ட முன்பண பாக்கி இல்லை."
            )
        }
        if (cleanAmount > account.confirmedAdvanceOutstanding + 0.005) {
            val maxStr = formatPlainInr(account.confirmedAdvanceOutstanding, currency)
            return AdvanceCashRepaymentResult.Blocked(
                reasonCode = "OVER_REPAYMENT",
                messageEn = "Return amount cannot exceed the advance balance of $maxStr.",
                messageTa = "திருப்பிச் செலுத்தும் தொகை முன்பண பாக்கியான $maxStr-ஐ விட அதிகமாக இருக்கக்கூடாது."
            )
        }
        return AdvanceCashRepaymentResult.Allowed(
            partnerUid = account.partnerUid,
            repaymentAmount = cleanAmount,
            businessCashIncrease = cleanAmount,
            advanceOutstandingBefore = account.confirmedAdvanceOutstanding,
            advanceOutstandingAfter = roundMoney(maxOf(0.0, account.confirmedAdvanceOutstanding - cleanAmount)),
            revenueImpact = 0.0,
            profitImpact = 0.0
        )
    }

    /**
     * Phase 4: Plans an explicit, idempotent non-cash Future Profit Recovery.
     * - Must be invoked by an explicit settlement action, NEVER by opening reports or filters.
     * - Does NOT change business cash (`businessCashChange == 0.0`).
     * - Deduplicates via [recoveryKey] against [alreadyAppliedRecoveryKeys].
     */
    fun calculateProfitRecoveryPlan(
        account: SignedPartnerAccount,
        availableNewProfit: Double,
        recoveryKey: String,
        alreadyAppliedRecoveryKeys: Set<String>
    ): AdvanceProfitRecoveryResult {
        val cleanKey = recoveryKey.trim()
        if (cleanKey.isBlank()) {
            return AdvanceProfitRecoveryResult.NoOp(
                reasonCode = "MISSING_RECOVERY_KEY",
                messageEn = "A unique recovery key is required.",
                messageTa = "தனித்துவமான மீட்பு குறியீடு தேவை."
            )
        }
        if (cleanKey in alreadyAppliedRecoveryKeys) {
            return AdvanceProfitRecoveryResult.NoOp(
                reasonCode = "ALREADY_APPLIED",
                messageEn = "This profit recovery has already been applied.",
                messageTa = "இந்த லாப மீட்பு ஏற்கனவே பதிவு செய்யப்பட்டுள்ளது."
            )
        }
        val cleanProfit = roundMoney(maxOf(0.0, availableNewProfit))
        if (cleanProfit <= 0.005 || account.confirmedAdvanceOutstanding <= 0.005) {
            return AdvanceProfitRecoveryResult.NoOp(
                reasonCode = "NOTHING_TO_RECOVER",
                messageEn = "No eligible profit or outstanding advance available for recovery.",
                messageTa = "மீட்பதற்குத் தகுதியான லாபம் அல்லது முன்பண பாக்கி இல்லை."
            )
        }
        val recovered = roundMoney(minOf(cleanProfit, account.confirmedAdvanceOutstanding))
        return AdvanceProfitRecoveryResult.Applied(
            partnerUid = account.partnerUid,
            recoveryKey = cleanKey,
            recoveredAmount = recovered,
            businessCashChange = 0.0,
            advanceOutstandingBefore = account.confirmedAdvanceOutstanding,
            advanceOutstandingAfter = roundMoney(maxOf(0.0, account.confirmedAdvanceOutstanding - recovered)),
            remainingNewProfitAfter = roundMoney(maxOf(0.0, cleanProfit - recovered))
        )
    }

    private fun formatPlainInr(amount: Double, currency: String): String {
        val rounded = roundMoney(amount)
        return if (rounded % 1.0 == 0.0) "$currency${rounded.toLong()}" else "$currency${String.format("%.2f", rounded)}"
    }
}
