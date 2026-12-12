package com.example.data.reporting

import com.example.data.entity.BorrowingRequestEntity
import com.example.data.entity.CustomerEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.ExternalLoanEntity
import com.example.data.entity.ExternalLoanRepaymentEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.PendingOperationEntity
import com.example.data.entity.SettlementObligationEntity
import com.example.data.entity.SettlementRepaymentEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.BalanceDisplayState
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.ProfitShareAllocation
import com.example.data.firebase.WorkspaceMember
import com.example.ui.util.PartnerShareInvestmentStatus
import com.example.ui.util.WorkspaceBorrowingOverview

/**
 * Explicit opening-balance evidence supplied to the read-only reporting layer.
 * Never defaults unknown historical baselines to zero.
 */
sealed class OpeningBalanceBasis {
    data object Unknown : OpeningBalanceBasis()
    data class VerifiedBaseline(val openingCash: Double) : OpeningBalanceBasis()
}

enum class UnverifiedCashReason(val labelEn: String, val labelTa: String) {
    UNKNOWN_OPENING_BALANCE(
        "Opening cash balance is unverified because no confirmed historical opening baseline exists.",
        "உறுதிப்படுத்தப்பட்ட தொடக்க கையிருப்பு ஆதாரம் இல்லாததால் தொடக்க இருப்பு சரிபார்க்கப்படவில்லை."
    ),
    UNDATED_LEGACY_RECEIPTS(
        "Undated legacy job receipts exist without recorded collection dates and cannot be assigned to a specific period.",
        "வசூல் தேதி இல்லாத பழைய வரவுகள் உள்ளதால் அவை குறிப்பிட்ட காலத்திற்கு சேர்க்கப்படவில்லை."
    ),
    UNDATED_TRANSACTIONS(
        "One or more receipts, expenses, or withdrawals are missing transaction dates.",
        "தேதி இல்லாத வரவுகள், செலவுகள் அல்லது எடுப்புகள் உள்ளன."
    ),
    AMBIGUOUS_ALLOCATIONS(
        "One or more split payment allocations failed validation and require review.",
        "பிரித்த வரவு ஒதுக்கீடுகளில் சரிபார்ப்பு தேவை உள்ளது."
    ),
    PENDING_SYNC_OPERATIONS(
        "Unsynced or pending operations exist and are excluded from confirmed cash totals until synced.",
        "ஒத்திசைவு நிலுவையில் உள்ள பதிவுகள் உறுதிப்படுத்தப்பட்ட கணக்கில் சேர்க்கப்படவில்லை."
    ),
    REJECTED_OPERATIONS_NEED_REVIEW(
        "Rejected operations exist in the sync queue and require review.",
        "நிராகரிக்கப்பட்ட செயல்பாடுகள் ஒத்திசைவு வரிசையில் ஆய்வுக்காக உள்ளன."
    ),
    CASH_ADJUSTMENTS_UNCONFIRMED(
        "Cloud cash balance adjustments are offline, pending write, or unconfirmed.",
        "மேகக்கணி பண சரிசெய்தல்கள் இன்னும் உறுதிப்படுத்தப்படவில்லை."
    ),
    STAGE3_FINANCING_UNSYNCED(
        "Historical loan or settlement cash records contain unsynced or pending items.",
        "கடன் அல்லது தீர்வு பணப் பதிவுகளில் ஒத்திசைக்கப்படாதவை உள்ளன."
    );

    fun label(isTamil: Boolean): String = if (isTamil) labelTa else labelEn
}

sealed class CashBalanceStatus {
    data class Verified(val amount: Double) : CashBalanceStatus()
    data class Unverified(val reasons: List<UnverifiedCashReason>) : CashBalanceStatus()

    val isVerified: Boolean get() = this is Verified
    val verifiedAmountOrNull: Double? get() = (this as? Verified)?.amount

    fun displayText(isTamil: Boolean, formatMoney: (Double) -> String): String = when (this) {
        is Verified -> formatMoney(amount)
        is Unverified -> if (isTamil) "சரிபார்க்கப்படவில்லை" else "Unverified"
    }
}

data class ReportFilterCriteria(
    val partnerUid: String? = null,
    val customerId: Long? = null,
    val paymentMethod: String? = null,
    val expenseCategory: String? = null,
    val fundingSource: String? = null,
    val collectorUid: String? = null,
    val searchQuery: String = "",
    val sortKey: String = ""
)

data class ReportMetadata(
    val workspaceId: String,
    val businessName: String,
    val currency: String,
    val isTamil: Boolean,
    val period: ReportPeriodRange,
    val generatedAtMillis: Long,
    val activeFilters: ReportFilterCriteria = ReportFilterCriteria(),
    val reportingCriteriaNotes: List<String> = emptyList()
)

data class UndatedRecordsDisclosure(
    val undatedJobsCount: Int = 0,
    val undatedJobsBilledAmount: Double = 0.0,
    val undatedLegacyReceiptsCount: Int = 0,
    val undatedLegacyReceiptsAmount: Double = 0.0,
    val undatedLegacyCashAmount: Double = 0.0,
    val undatedLegacyNonCashAmount: Double = 0.0,
    val undatedExplicitPaymentsCount: Int = 0,
    val undatedExplicitPaymentsAmount: Double = 0.0,
    val undatedExpensesCount: Int = 0,
    val undatedExpensesAmount: Double = 0.0,
    val undatedWithdrawalsCount: Int = 0,
    val undatedWithdrawalsAmount: Double = 0.0,
    val ambiguousAllocationsCount: Int = 0,
    val ambiguousAllocationsAmount: Double = 0.0
) {
    val hasAnyUndated: Boolean
        get() = undatedJobsCount > 0 ||
            undatedLegacyReceiptsCount > 0 ||
            undatedExplicitPaymentsCount > 0 ||
            undatedExpensesCount > 0 ||
            undatedWithdrawalsCount > 0 ||
            ambiguousAllocationsCount > 0
}

data class PendingAndRejectedDisclosure(
    val pendingJobCount: Int = 0,
    val pendingPaymentCount: Int = 0,
    val pendingPaymentAmount: Double = 0.0,
    val pendingExpenseCount: Int = 0,
    val pendingExpenseAmount: Double = 0.0,
    val pendingWithdrawalCount: Int = 0,
    val pendingWithdrawalAmount: Double = 0.0,
    val pendingStage3Count: Int = 0,
    val pendingCashAdjustmentDelta: Double = 0.0,
    val cashAdjustmentUnconfirmed: Boolean = false,
    val pendingQueueOpCount: Int = 0,
    val rejectedQueueOpCount: Int = 0,
    val blockedQueueOpCount: Int = 0
) {
    val hasPending: Boolean
        get() = pendingJobCount > 0 ||
            pendingPaymentCount > 0 ||
            pendingExpenseCount > 0 ||
            pendingWithdrawalCount > 0 ||
            pendingStage3Count > 0 ||
            pendingQueueOpCount > 0 ||
            cashAdjustmentUnconfirmed

    val needsReview: Boolean
        get() = rejectedQueueOpCount > 0 || blockedQueueOpCount > 0
}

data class DataCompletenessDisclosure(
    val undated: UndatedRecordsDisclosure = UndatedRecordsDisclosure(),
    val pendingAndRejected: PendingAndRejectedDisclosure = PendingAndRejectedDisclosure(),
    val unverifiedReasons: List<UnverifiedCashReason> = emptyList(),
    val presentationOverrideIgnored: Boolean = false,
    val nonCashBankLimitationNotice: Boolean = true
) {
    fun notices(isTamil: Boolean): List<String> = buildList {
        unverifiedReasons.forEach { add(it.label(isTamil)) }
        if (pendingAndRejected.pendingPaymentCount > 0 || pendingAndRejected.pendingExpenseCount > 0 ||
            pendingAndRejected.pendingWithdrawalCount > 0 || pendingAndRejected.pendingJobCount > 0 ||
            pendingAndRejected.pendingQueueOpCount > 0
        ) {
            add(
                if (isTamil) "ஒத்திசைக்கப்படாத நிலுவைப் பதிவுகள் உறுதிப்படுத்தப்பட்ட அறிக்கை தொகைகளில் இருந்து விலக்கப்பட்டுள்ளன."
                else "Pending unsynced records are excluded from confirmed report totals until synchronized."
            )
        }
        if (pendingAndRejected.needsReview) {
            add(
                if (isTamil) "நிராகரிக்கப்பட்ட அல்லது தடுக்கப்பட்ட செயல்பாடுகள் உறுதிப்படுத்தப்பட்ட கணக்கில் சேர்க்கப்படவில்லை."
                else "Rejected or blocked operations are excluded from confirmed transactions and require review."
            )
        }
        if (undated.undatedLegacyReceiptsCount > 0) {
            add(
                if (isTamil) "தேதி இல்லாத பழைய வேலை வரவுகள் தனித்தனியாக காட்டப்படுகின்றன; மாத அறிக்கைகளில் சேர்க்கப்படவில்லை."
                else "Undated legacy receipts are disclosed separately (Overall-only) and never assigned to a month."
            )
        }
        if (presentationOverrideIgnored) {
            add(
                if (isTamil) "திரைக் காட்சி இருப்பு மாற்று மதிப்பு இந்த நிதி அறிக்கையில் சேர்க்கப்படவில்லை."
                else "Presentation-only balance display overrides are excluded from financial reports."
            )
        }
    }.distinct()
}

data class WorkBilledScheduleRow(
    val jobId: Long,
    val workTimestamp: Long,
    val customerId: Long,
    val customerName: String,
    val tractorLabel: String,
    val workType: String,
    val operatorName: String,
    val durationMinutes: Long,
    val totalBilled: Double,
    val currentPaidOnJob: Double,
    val currentPendingOnJob: Double,
    val attributedPartnerUid: String,
    val attributedPartnerName: String,
    val notes: String
)

data class WorkBilledSummary(
    val jobCount: Int = 0,
    val totalDurationMinutes: Long = 0L,
    val totalWorkBilled: Double = 0.0,
    val collectedOnPeriodWorkAsOfPeriodEnd: Double = 0.0,
    val unpaidOnPeriodWorkAsOfPeriodEnd: Double = 0.0,
    val currentPaidOnPeriodWork: Double = 0.0,
    val currentUnpaidOnPeriodWork: Double = 0.0,
    val schedule: List<WorkBilledScheduleRow> = emptyList()
)

data class CollectionScheduleRow(
    val paymentId: Long,
    val collectedAt: Long,
    val customerId: Long,
    val customerName: String,
    val tractorLabel: String,
    val paymentMethod: String,
    val isCash: Boolean,
    val amount: Double,
    val forCurrentPeriodWork: Double,
    val forPriorPeriodDues: Double,
    val unlinkedOrOtherAmount: Double,
    val collectorUid: String,
    val collectorName: String,
    val linkedJobIds: List<Long>,
    val notes: String
)

data class CollectionSummary(
    val receiptCount: Int = 0,
    val datedTotalCollected: Double = 0.0,
    val cashCollected: Double = 0.0,
    val nonCashCollected: Double = 0.0,
    val byMethod: Map<String, Double> = emptyMap(),
    val collectedForCurrentPeriodWork: Double = 0.0,
    val collectedForPriorPeriodDues: Double = 0.0,
    val unlinkedOrOtherCollected: Double = 0.0,
    val undatedExplicitCollected: Double = 0.0,
    val undatedLegacyCollected: Double = 0.0,
    val totalIncludingUndatedForOverall: Double = 0.0,
    val reversedPaymentsCount: Int = 0,
    val reversedPaymentsAmount: Double = 0.0,
    val schedule: List<CollectionScheduleRow> = emptyList()
)

data class ExpenseFundingBucket(
    val fundingKey: String,
    val labelEn: String,
    val labelTa: String,
    val count: Int = 0,
    val grossCharged: Double = 0.0,
    val refunds: Double = 0.0,
    val netAmount: Double = 0.0
) {
    fun label(isTamil: Boolean): String = if (isTamil) labelTa else labelEn
}

data class ExpenseCategoryRow(
    val key: String,
    val categoryName: String,
    val count: Int,
    val grossCharged: Double,
    val refunds: Double,
    val netAmount: Double
)

data class ExpenseScheduleRow(
    val expenseId: Long,
    val dateTimestamp: Long,
    val expenseType: String,
    val fundingKey: String,
    val paidBy: String,
    val paidByUid: String,
    val paidByName: String,
    val tractorLabel: String,
    val amount: Double,
    val isRefund: Boolean,
    val description: String
)

data class ExpenseSummary(
    val expenseCount: Int = 0,
    val businessPaid: ExpenseFundingBucket = ExpenseFundingBucket("BUSINESS", "Business Paid", "வணிகச் செலவு"),
    val personallyFundedIPaid: ExpenseFundingBucket = ExpenseFundingBucket("PERSONAL", "Partner Personal (I Paid)", "பங்குதாரர் நேரடிச் செலவு"),
    val loanFunded: ExpenseFundingBucket = ExpenseFundingBucket("EXTERNAL_LOAN", "Loan Funded", "கடன் வழிச் செலவு"),
    val unknownFunding: ExpenseFundingBucket = ExpenseFundingBucket("UNKNOWN", "Funding Unspecified", "நிதி மூலம் குறிப்பிடப்படாதது"),
    val combinedOperating: ExpenseFundingBucket = ExpenseFundingBucket("COMBINED", "Total Operating Expenses", "மொத்த இயக்கச் செலவுகள்"),
    val byCategory: List<ExpenseCategoryRow> = emptyList(),
    val schedule: List<ExpenseScheduleRow> = emptyList()
)

/**
 * Dual-net profitability summary distinguishing Cash-Only Operating Net from Total Operating Profit.
 * Personally funded ("I Paid") expenses reduce Total Operating Profit without reducing business cash.
 */
data class OperatingProfitSummary(
    val workBilled: Double = 0.0,
    val totalCollections: Double = 0.0,
    val cashCollections: Double = 0.0,
    val nonCashCollections: Double = 0.0,
    val businessPaidExpensesNet: Double = 0.0,
    val personallyFundedExpensesNet: Double = 0.0,
    val loanFundedExpensesNet: Double = 0.0,
    val unknownFundingExpensesNet: Double = 0.0,
    val totalOperatingExpensesNet: Double = 0.0,
    val cashOnlyNet: Double = 0.0,
    val totalOperatingNet: Double = 0.0,
    val accrualWorkLessOperatingExpenses: Double = 0.0
)

data class CashAdjustmentRow(
    val id: String,
    val revision: Long,
    val confirmedAt: Long,
    val beforeAmount: Double,
    val deltaAmount: Double,
    val afterAmount: Double,
    val reason: String,
    val actorUid: String,
    val actorName: String
)

data class CashReconciliationSummary(
    val openingCashBalance: CashBalanceStatus,
    val verifiedCashInflows: Double,
    val verifiedBusinessCashOutflows: Double,
    val verifiedWithdrawalsOutflows: Double,
    val verifiedCashAdjustments: Double,
    val verifiedStage3CashDelta: Double,
    val verifiedNetCashMovement: Double,
    val closingCashBalance: CashBalanceStatus,
    val nonCashCollectionsInPeriod: Double,
    val pendingCashAdjustmentsExcluded: Double,
    val adjustmentsCount: Int,
    val adjustmentSchedule: List<CashAdjustmentRow> = emptyList()
)

data class WithdrawalScheduleRow(
    val withdrawalId: Long,
    val timestamp: Long,
    val targetPartnerUid: String,
    val targetPartnerName: String,
    val category: String,
    val amount: Double,
    val note: String
)

data class WithdrawalSummary(
    val withdrawalCount: Int = 0,
    val totalWithdrawals: Double = 0.0,
    val byCategory: Map<String, Double> = emptyMap(),
    val schedule: List<WithdrawalScheduleRow> = emptyList()
)

data class CustomerDueRow(
    val customerId: Long,
    val customerName: String,
    val customerPhone: String,
    val customerLocation: String,
    val totalBilled: Double,
    val totalPaid: Double,
    val balanceDue: Double,
    val lastActivityTimestamp: Long,
    val attributedPartnerUid: String = ""
)

data class CustomerReceivablesSummary(
    val liveTotalCustomerDues: Double = 0.0,
    val liveDueCustomerCount: Int = 0,
    val periodNewUnpaidWorkAsOfPeriodEnd: Double = 0.0,
    val rows: List<CustomerDueRow> = emptyList()
)

data class PartnerAccountStatementRow(
    val partnerUid: String,
    val partnerName: String,
    val role: String,
    val isFormerMember: Boolean,
    val profitSharePercentage: Double,
    val openingEntitlement: CashBalanceStatus,
    val periodEarnedProfitShare: Double,
    val periodPersonalInvestmentsIPaid: Double,
    val periodShareWithdrawals: Double,
    val periodInvestmentWithdrawals: Double,
    val periodPersonalUseAdvances: Double,
    val periodTotalWithdrawals: Double,
    val periodAdjustments: Double,
    val periodNetEntitlementChange: Double,
    val closingEntitlement: CashBalanceStatus,
    val cumulativeLiveEntitlement: Double,
    val withdrawableCashReference: Double,
    val periodAttributedWorkBilled: Double
)

data class PartnerSummaryProjection(
    val periodDistributableProfit: Double,
    val periodAccounts: List<PartnerAccountStatementRow>,
    val cumulativeWithdrawalStatuses: List<PartnerShareInvestmentStatus>,
    val cumulativeBorrowingOverview: WorkspaceBorrowingOverview
)

data class BalanceSheetPeriodBucket(
    val key: String,
    val titleEn: String,
    val titleTa: String,
    val periodStartMillis: Long,
    val workBilled: Double,
    val cashCollected: Double,
    val nonCashCollected: Double,
    val totalCollected: Double,
    val businessPaidExpensesNet: Double,
    val personallyFundedExpensesNet: Double,
    val loanFundedExpensesNet: Double,
    val totalOperatingExpensesNet: Double,
    val withdrawalsTotal: Double,
    val cashOnlyNet: Double,
    val totalOperatingNet: Double,
    val netCashMovement: Double
) {
    fun title(isTamil: Boolean): String = if (isTamil) titleTa else titleEn
}

data class MonthlyBusinessStatementSnapshot(
    val metadata: ReportMetadata,
    val workSummary: WorkBilledSummary,
    val collectionSummary: CollectionSummary,
    val expenseSummary: ExpenseSummary,
    val profitability: OperatingProfitSummary,
    val cashReconciliation: CashReconciliationSummary,
    val withdrawalSummary: WithdrawalSummary,
    val partnerSummary: PartnerSummaryProjection,
    val receivablesSummary: CustomerReceivablesSummary,
    val disclosure: DataCompletenessDisclosure
)

data class BalanceSheetSnapshot(
    val metadata: ReportMetadata,
    val groupingMode: ReportPeriodMode,
    val buckets: List<BalanceSheetPeriodBucket>,
    val profitability: OperatingProfitSummary,
    val cashReconciliation: CashReconciliationSummary,
    val disclosure: DataCompletenessDisclosure
)

data class ReportingSnapshotInput(
    val workspaceId: String,
    val businessName: String = "",
    val currency: String = "₹",
    val isTamil: Boolean = false,
    val jobs: List<JobEntryEntity> = emptyList(),
    val payments: List<PaymentEntity> = emptyList(),
    val customers: List<CustomerEntity> = emptyList(),
    val expenses: List<ExpenseEntity> = emptyList(),
    val withdrawals: List<WithdrawalEntity> = emptyList(),
    val partners: List<PartnerEntity> = emptyList(),
    val workspaceMembers: List<WorkspaceMember> = emptyList(),
    val profitShareAllocations: Map<String, Int> = emptyMap(),
    val profitShareAllocationDetails: Map<String, ProfitShareAllocation> = emptyMap(),
    val cashBalanceState: CashBalanceState = CashBalanceState(),
    val balanceDisplayState: BalanceDisplayState = BalanceDisplayState(),
    val pendingOperations: List<PendingOperationEntity> = emptyList(),
    val externalLoans: List<ExternalLoanEntity> = emptyList(),
    val externalLoanRepayments: List<ExternalLoanRepaymentEntity> = emptyList(),
    val settlementRepayments: List<SettlementRepaymentEntity> = emptyList(),
    val borrowingRequests: List<BorrowingRequestEntity> = emptyList(),
    val settlementObligations: List<SettlementObligationEntity> = emptyList(),
    val openingBalanceBasis: OpeningBalanceBasis = OpeningBalanceBasis.Unknown,
    val reservedCash: Double = 0.0
)

data class BusinessOverviewSnapshot(
    val statement: MonthlyBusinessStatementSnapshot,
    val partnerBreakdowns: List<com.example.ui.util.PartnerFinancialBreakdown>,
    val scopedConfirmedJobs: List<JobEntryEntity>,
    val availableBusinessCash: Double,
    val cumulativeWithdrawalsTotal: Double
)

data class ExpensesReportSnapshot(
    val metadata: ReportMetadata,
    val confirmedFilteredExpenses: List<ExpenseEntity>,
    val expenseSummary: ExpenseSummary,
    val totalAmount: Double,
    val totalCount: Int,
    val avgAmount: Double,
    val lowestAmount: Double,
    val highestAmount: Double,
    val excludedPendingCount: Int,
    val excludedPendingAmount: Double,
    val disclosure: DataCompletenessDisclosure
)

data class WithdrawalsReportSnapshot(
    val metadata: ReportMetadata,
    val confirmedFilteredWithdrawals: List<WithdrawalEntity>,
    val filteredTotal: Double,
    val withdrawalSummary: WithdrawalSummary,
    val partnerSummary: PartnerSummaryProjection,
    val availableCashReference: Double,
    val excludedPendingCount: Int,
    val excludedPendingAmount: Double,
    val disclosure: DataCompletenessDisclosure
)

data class CollectionHistorySnapshot(
    val metadata: ReportMetadata,
    val confirmedPayments: List<PaymentEntity>,
    val confirmedLegacyJobs: List<JobEntryEntity>,
    val collectionSummary: CollectionSummary,
    val excludedPendingCount: Int,
    val excludedPendingAmount: Double,
    val disclosure: DataCompletenessDisclosure
)

data class CustomerDuesSnapshot(
    val metadata: ReportMetadata,
    val liveCustomersAllTime: List<CustomerEntity>,
    val liveTotalDues: Double,
    val liveDueCustomersCount: Int,
    val periodWorkBilled: Double,
    val periodCollections: Double,
    val periodNewUnpaidWorkAsOfPeriodEnd: Double,
    val isPeriodFiltered: Boolean,
    val historicalBalanceNote: String,
    val excludedPendingCount: Int,
    val disclosure: DataCompletenessDisclosure
)

