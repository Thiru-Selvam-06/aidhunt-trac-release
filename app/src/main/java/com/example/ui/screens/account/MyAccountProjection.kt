package com.example.ui.screens.account

import com.example.data.auth.RoleUtils
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.ProfitShareAllocation
import com.example.data.firebase.WorkspaceMember
import com.example.printing.ReceiptReferenceFormatter
import com.example.ui.util.AuthoritativeCashProjection
import com.example.ui.util.FinancialCalculationEngine
import com.example.ui.util.PartnerAccountEngine
import com.example.ui.util.PartnerAdvanceSettlementEntry
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.SignedPartnerAccount
import com.example.ui.util.UnifiedCashProjection
import com.example.ui.util.businessRoleDisplayName
import com.example.ui.util.reportDateMatches
import com.example.ui.util.roundMoney

enum class MyAccountSection(val labelEn: String, val labelTa: String) {
    SUMMARY("Summary", "சுருக்கம்"),
    MY_WORK("My Work", "என் வேலைகள்"),
    MY_COLLECTIONS("Collections", "வசூல்"),
    MY_EXPENSES("Expenses", "செலவுகள்"),
    MY_WITHDRAWALS("Withdrawals", "எடுப்புகள்"),
    MY_ADVANCES("Advances", "முன்பணம்"),
    MY_ACTIVITIES("Activities", "செயல்பாடுகள்");

    fun label(isTamil: Boolean): String = if (isTamil) labelTa else labelEn
}

enum class MyActivityCategory(val labelEn: String, val labelTa: String) {
    ALL("All", "அனைத்தும்"),
    WORK("Work", "வேலை"),
    COLLECTION("Collection", "வசூல்"),
    EXPENSE("Expense", "செலவு"),
    WITHDRAWAL("Withdrawal", "எடுப்பு"),
    ADVANCE("Advance", "முன்பணம்"),
    CASH_ACTION("Cash Check", "பண சரிபார்ப்பு");

    fun label(isTamil: Boolean): String = if (isTamil) labelTa else labelEn
}

data class MyActivityItem(
    val id: String,
    val timestampMillis: Long,
    val category: MyActivityCategory,
    val titleEn: String,
    val titleTa: String,
    val subtitleEn: String,
    val subtitleTa: String,
    val amount: Double? = null,
    val isInflow: Boolean? = null,
    val shortRef: String? = null
) {
    fun title(isTamil: Boolean): String = if (isTamil) titleTa else titleEn
    fun subtitle(isTamil: Boolean): String = if (isTamil) subtitleTa else subtitleEn
}

data class MyWorkAttributionSummary(
    val entriesCreatedByMe: List<JobEntryEntity> = emptyList(),
    val entriesForMeAsOperator: List<JobEntryEntity> = emptyList(),
    val uniqueJobs: List<JobEntryEntity> = emptyList(),
    val totalUniqueBilled: Double = 0.0,
    val totalUniqueReceived: Double = 0.0,
    val totalUniquePending: Double = 0.0,
    val totalDurationMinutes: Long = 0L
)

data class MyCollectionsSummary(
    val paymentsCollectedByMe: List<PaymentEntity> = emptyList(),
    val totalCollected: Double = 0.0,
    val cashCollected: Double = 0.0,
    val nonCashCollected: Double = 0.0
)

data class MyExpensesSummary(
    val businessPaidByMe: List<ExpenseEntity> = emptyList(),
    val personallyPaidByMe: List<ExpenseEntity> = emptyList(),
    val totalBusinessPaid: Double = 0.0,
    val totalPersonallyPaid: Double = 0.0
)

data class MyWithdrawalsSummary(
    val receivedByMe: List<WithdrawalEntity> = emptyList(),
    val recordedByMeForOthers: List<WithdrawalEntity> = emptyList(),
    val totalReceivedByMe: Double = 0.0
)

data class MyAccountSnapshot(
    val workspaceId: String,
    val businessName: String,
    val currency: String,
    val actorUid: String,
    val actorName: String,
    val securityRole: String,
    val displayRoleEn: String,
    val displayRoleTa: String,
    val isAuthorizedPartner: Boolean,
    val signedAccount: SignedPartnerAccount?,
    val cashProjection: AuthoritativeCashProjection?,
    val workSummary: MyWorkAttributionSummary,
    val collectionsSummary: MyCollectionsSummary,
    val expensesSummary: MyExpensesSummary,
    val withdrawalsSummary: MyWithdrawalsSummary,
    val cashActionsByMe: List<CashBalanceEdit>,
    val activities: List<MyActivityItem>,
    val dateFilter: ReportDateFilter = ReportDateFilter(),
    val categoryFilter: MyActivityCategory = MyActivityCategory.ALL
) {
    fun displayRole(isTamil: Boolean): String = if (isTamil) displayRoleTa else displayRoleEn

    val canExportPartnerFinancialReports: Boolean
        get() = isAuthorizedPartner && signedAccount != null
}

object MyAccountProjectionEngine {

    /**
     * Projects the authenticated user's individual account strictly by Firebase UID.
     *
     * Security & Accounting Guarantees:
     * - Resolves identity strictly by `currentUid` (never merges unrelated users by display name).
     * - Enforces Operator authorization: Operators receive `isAuthorizedPartner = false`,
     *   `signedAccount = null`, `cashProjection = null`, and zero business cash / partner profit data.
     * - Separates "Entry By" vs "Entry For Operator" and deduplicates by job ID so self-entered
     *   operator work is NEVER double-counted in totals.
     * - Keeps Business-Paid vs Personally-Paid ("I Paid") expenses strictly separate.
     */
    fun project(
        workspaceId: String,
        businessName: String,
        currency: String,
        currentUid: String,
        currentRole: String,
        authenticatedUserName: String,
        jobs: List<JobEntryEntity>,
        payments: List<PaymentEntity>,
        expenses: List<ExpenseEntity>,
        withdrawals: List<WithdrawalEntity>,
        workspaceMembers: List<WorkspaceMember>,
        partners: List<PartnerEntity> = emptyList(),
        profitShareAllocations: Map<String, Int> = emptyMap(),
        profitShareAllocationDetails: Map<String, ProfitShareAllocation> = emptyMap(),
        cashBalanceState: CashBalanceState = CashBalanceState(),
        baseCalculatedCash: Double = 0.0,
        advanceSettlements: List<PartnerAdvanceSettlementEntry> = emptyList(),
        dateFilter: ReportDateFilter = ReportDateFilter(),
        categoryFilter: MyActivityCategory = MyActivityCategory.ALL,
        nowMillis: Long = System.currentTimeMillis()
    ): MyAccountSnapshot {
        val cleanWs = workspaceId.trim()
        val cleanUid = currentUid.trim()
        val scopedMembers = workspaceMembers.filter { it.workspaceId == cleanWs }
        val activeMember = scopedMembers.firstOrNull { it.uid == cleanUid }
        val normalizedRole = RoleUtils.normalizeRole(activeMember?.role ?: currentRole)
        val isAuthorizedPartner = cleanUid.isNotBlank() &&
            normalizedRole in setOf(RoleUtils.ROLE_OWNER, RoleUtils.ROLE_PARTNER) &&
            (activeMember == null || activeMember.status.equals("active", ignoreCase = true))

        val actorName = activeMember?.displayName?.takeIf { it.isNotBlank() }
            ?: authenticatedUserName.takeIf { it.isNotBlank() }
            ?: if (normalizedRole == RoleUtils.ROLE_OPERATOR) "Operator" else "Partner"

        val displayRoleEn = com.example.ui.util.plainBusinessRoleDisplayName(normalizedRole, cleanWs, scopedMembers, isTamil = false)
        val displayRoleTa = com.example.ui.util.plainBusinessRoleDisplayName(normalizedRole, cleanWs, scopedMembers, isTamil = true)

        val scopedJobs = jobs.filter {
            it.workspaceId == cleanWs && !FinancialCalculationEngine.isSyntheticPayment(it)
        }
        val scopedPayments = payments.filter {
            it.workspaceId == cleanWs && it.status.equals("ACTIVE", ignoreCase = true)
        }
        val scopedExpenses = expenses.filter { it.workspaceId == cleanWs }
        val scopedWithdrawals = withdrawals.filter { it.workspaceId == cleanWs }

        // 1. My Work — Entry By vs Entry For Operator, deduplicated by job.id (ZERO double-counting!)
        val createdByMe = scopedJobs.filter { cleanUid.isNotBlank() && it.createdByUid == cleanUid }
        val forMeAsOperator = scopedJobs.filter {
            cleanUid.isNotBlank() && (
                it.entryForUid == cleanUid ||
                    (it.entryForUid.isBlank() && it.financialAttributionUid == cleanUid)
                )
        }
        val uniqueMyJobs = (createdByMe + forMeAsOperator)
            .distinctBy { it.id }
            .sortedByDescending { it.startTimeMillis.takeIf { ts -> ts > 0L } ?: it.createdAt }

        val workSummary = MyWorkAttributionSummary(
            entriesCreatedByMe = createdByMe,
            entriesForMeAsOperator = forMeAsOperator,
            uniqueJobs = uniqueMyJobs,
            totalUniqueBilled = roundMoney(uniqueMyJobs.sumOf { it.totalAmount }),
            totalUniqueReceived = roundMoney(uniqueMyJobs.sumOf { it.amountReceived }),
            totalUniquePending = roundMoney(uniqueMyJobs.sumOf { maxOf(0.0, it.pendingAmount) }),
            totalDurationMinutes = uniqueMyJobs.sumOf { maxOf(0L, it.durationMinutes) }
        )

        // 2. My Collections — prefers explicit business collectorUid, falls back to collectedByUid
        val myPayments = scopedPayments.filter { p ->
            cleanUid.isNotBlank() && (
                (p.collectorUid.isNotBlank() && p.collectorUid == cleanUid) ||
                    (p.collectorUid.isBlank() && p.collectedByUid == cleanUid)
                )
        }.sortedByDescending { it.collectedAt.takeIf { ts -> ts > 0L } ?: it.createdAt }

        val collectionsSummary = MyCollectionsSummary(
            paymentsCollectedByMe = myPayments,
            totalCollected = roundMoney(myPayments.sumOf { it.amount }),
            cashCollected = roundMoney(myPayments.filter { it.paymentMethod.trim().equals("Cash", true) }.sumOf { it.amount }),
            nonCashCollected = roundMoney(myPayments.filterNot { it.paymentMethod.trim().equals("Cash", true) }.sumOf { it.amount })
        )

        // 3. My Expenses — Business-Paid vs Personally-Paid ("I Paid")
        val myExpenses = scopedExpenses.filter { e ->
            cleanUid.isNotBlank() && (
                e.paidByUid == cleanUid ||
                    (e.paidByUid.isBlank() && e.createdByUid == cleanUid)
                )
        }.sortedByDescending { it.dateTimestamp.takeIf { ts -> ts > 0L } ?: it.createdAt }

        val personallyPaid = myExpenses.filter { it.paidBy.equals("I Paid", ignoreCase = true) && it.paidByUid == cleanUid }
        val businessPaid = myExpenses.filter { !it.paidBy.equals("I Paid", ignoreCase = true) }

        val expensesSummary = MyExpensesSummary(
            businessPaidByMe = businessPaid,
            personallyPaidByMe = personallyPaid,
            totalBusinessPaid = roundMoney(businessPaid.sumOf { it.amount }),
            totalPersonallyPaid = roundMoney(personallyPaid.sumOf { it.amount })
        )

        // 4. Partner-only financial projection (STRICTLY null for Operators!)
        val cashProjection = if (isAuthorizedPartner) {
            UnifiedCashProjection.project(
                workspaceId = cleanWs,
                baseCalculatedCash = baseCalculatedCash,
                cashState = cashBalanceState
            )
        } else {
            null
        }

        val signedAccount = if (isAuthorizedPartner) {
            val ledger = PartnerAccountEngine.calculateSignedAccounts(
                workspaceId = cleanWs,
                jobs = jobs.filter { it.workspaceId == cleanWs },
                expenses = scopedExpenses,
                withdrawals = scopedWithdrawals,
                workspaceMembers = scopedMembers,
                partners = partners,
                profitShareAllocations = profitShareAllocations,
                profitShareAllocationDetails = profitShareAllocationDetails,
                authoritativeSpendableCash = cashProjection?.authoritativeAvailableCash ?: 0.0,
                advanceSettlements = advanceSettlements,
                businessName = businessName
            )
            ledger.accounts.firstOrNull { it.partnerUid == cleanUid }
        } else {
            null
        }

        val receivedWithdrawals = if (isAuthorizedPartner) {
            scopedWithdrawals.filter { it.targetPartnerUid == cleanUid }
                .sortedByDescending { it.timestamp.takeIf { ts -> ts > 0L } ?: it.createdAt }
        } else {
            emptyList()
        }
        val recordedForOthers = if (isAuthorizedPartner) {
            scopedWithdrawals.filter { it.createdByUid == cleanUid && it.targetPartnerUid != cleanUid }
                .sortedByDescending { it.timestamp.takeIf { ts -> ts > 0L } ?: it.createdAt }
        } else {
            emptyList()
        }
        val withdrawalsSummary = MyWithdrawalsSummary(
            receivedByMe = receivedWithdrawals,
            recordedByMeForOthers = recordedForOthers,
            totalReceivedByMe = roundMoney(receivedWithdrawals.sumOf { it.amount })
        )

        val myCashEdits = if (isAuthorizedPartner) {
            cashBalanceState.edits.filter { it.workspaceId == cleanWs && it.actorUid == cleanUid }
                .sortedByDescending { it.confirmedAt }
        } else {
            emptyList()
        }

        // 5. Unified chronological Activity timeline
        val bounds = dateFilter.bounds(nowMillis)
        val rawActivities = buildList {
            uniqueMyJobs.forEach { job ->
                val ts = job.startTimeMillis.takeIf { it > 0L } ?: job.createdAt
                val isCreator = job.createdByUid == cleanUid
                val isOperator = job.entryForUid == cleanUid || (job.entryForUid.isBlank() && job.financialAttributionUid == cleanUid)
                val roleNoteEn = when {
                    isCreator && isOperator -> "Entered & Operated"
                    isCreator -> "Entered By Me"
                    else -> "Operated By Me"
                }
                val roleNoteTa = when {
                    isCreator && isOperator -> "பதிவு & இயக்கம்"
                    isCreator -> "நான் பதிவு செய்தது"
                    else -> "எனக்காகப் பதிவு"
                }
                add(
                    MyActivityItem(
                        id = "job_${job.id}",
                        timestampMillis = ts,
                        category = MyActivityCategory.WORK,
                        titleEn = "${job.customerName.ifBlank { "Customer" }} · ${job.workType}",
                        titleTa = "${job.customerName.ifBlank { "வாடிக்கையாளர்" }} · ${job.workType}",
                        subtitleEn = "$roleNoteEn · ${job.tractorLabel}",
                        subtitleTa = "$roleNoteTa · ${job.tractorLabel}",
                        amount = job.totalAmount,
                        isInflow = true,
                        shortRef = ReceiptReferenceFormatter.workBillRef(cleanWs, job.id)
                    )
                )
            }
            myPayments.forEach { p ->
                val ts = p.collectedAt.takeIf { it > 0L } ?: p.createdAt
                add(
                    MyActivityItem(
                        id = "pay_${p.id}",
                        timestampMillis = ts,
                        category = MyActivityCategory.COLLECTION,
                        titleEn = "Collected from ${p.customerName.ifBlank { "Customer" }}",
                        titleTa = "${p.customerName.ifBlank { "வாடிக்கையாளர்" }} வசூல்",
                        subtitleEn = "${p.paymentMethod} payment",
                        subtitleTa = "${p.paymentMethod} கட்டணம்",
                        amount = p.amount,
                        isInflow = true,
                        shortRef = ReceiptReferenceFormatter.paymentReceiptRef(cleanWs, p.id)
                    )
                )
            }
            myExpenses.forEach { e ->
                val ts = e.dateTimestamp.takeIf { it > 0L } ?: e.createdAt
                val isPersonal = e.paidBy.equals("I Paid", ignoreCase = true)
                add(
                    MyActivityItem(
                        id = "exp_${e.id}",
                        timestampMillis = ts,
                        category = MyActivityCategory.EXPENSE,
                        titleEn = e.expenseType,
                        titleTa = e.expenseType,
                        subtitleEn = (if (isPersonal) "Paid personally (to receive)" else "Business paid") +
                            if (e.tractorLabel.isNotBlank()) " · ${e.tractorLabel}" else "",
                        subtitleTa = (if (isPersonal) "நான் நேரடியாகச் செலுத்தியது" else "வணிக ரொக்கச் செலவு") +
                            if (e.tractorLabel.isNotBlank()) " · ${e.tractorLabel}" else "",
                        amount = e.amount,
                        isInflow = false
                    )
                )
            }
            receivedWithdrawals.forEach { w ->
                val ts = w.timestamp.takeIf { it > 0L } ?: w.createdAt
                val isAdv = w.category.contains("advance", true) || w.category.contains("personal use", true)
                add(
                    MyActivityItem(
                        id = "w_${w.id}",
                        timestampMillis = ts,
                        category = if (isAdv) MyActivityCategory.ADVANCE else MyActivityCategory.WITHDRAWAL,
                        titleEn = if (isAdv) "Partner Advance" else "Withdrawal (${w.category})",
                        titleTa = if (isAdv) "பங்குதாரர் முன்பணம்" else "பணம் எடுப்பு (${w.category})",
                        subtitleEn = w.note.ifBlank { if (isAdv) "Advance from shared cash" else "Recorded withdrawal" },
                        subtitleTa = w.note.ifBlank { if (isAdv) "வணிக ரொக்க முன்பணம்" else "பதிவான எடுப்பு" },
                        amount = w.amount,
                        isInflow = false
                    )
                )
            }
            myCashEdits.forEach { edit ->
                add(
                    MyActivityItem(
                        id = "cash_${edit.id}",
                        timestampMillis = edit.confirmedAt,
                        category = MyActivityCategory.CASH_ACTION,
                        titleEn = "Cash Balance Adjusted",
                        titleTa = "ரொக்க இருப்புத் திருத்தம்",
                        subtitleEn = edit.reason,
                        subtitleTa = edit.reason,
                        amount = edit.deltaPaise / 100.0,
                        isInflow = edit.deltaPaise >= 0L
                    )
                )
            }
        }

        val filteredActivities = rawActivities
            .filter { item ->
                val matchesCat = categoryFilter == MyActivityCategory.ALL || item.category == categoryFilter
                val matchesDate = reportDateMatches(item.timestampMillis, bounds)
                matchesCat && matchesDate
            }
            .sortedByDescending { it.timestampMillis }

        return MyAccountSnapshot(
            workspaceId = cleanWs,
            businessName = businessName,
            currency = currency,
            actorUid = cleanUid,
            actorName = actorName,
            securityRole = normalizedRole,
            displayRoleEn = displayRoleEn,
            displayRoleTa = displayRoleTa,
            isAuthorizedPartner = isAuthorizedPartner,
            signedAccount = signedAccount,
            cashProjection = cashProjection,
            workSummary = workSummary,
            collectionsSummary = collectionsSummary,
            expensesSummary = expensesSummary,
            withdrawalsSummary = withdrawalsSummary,
            cashActionsByMe = myCashEdits,
            activities = filteredActivities,
            dateFilter = dateFilter,
            categoryFilter = categoryFilter
        )
    }
}
