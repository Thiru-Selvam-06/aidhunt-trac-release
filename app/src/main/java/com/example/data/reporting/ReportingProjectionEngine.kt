package com.example.data.reporting

import com.example.data.auth.RoleUtils
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.ExternalLoanEntity
import com.example.data.entity.ExternalLoanRepaymentEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.PendingOperationEntity
import com.example.data.entity.SettlementRepaymentEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.expense.ExpenseAnalytics
import com.example.data.expense.ExpenseCategories
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.WorkspaceMember
import com.example.ui.screens.report.recordedLegacyPaymentMethod
import com.example.ui.util.FinancialCalculationEngine
import com.example.ui.util.FinancialScope
import com.example.ui.util.FinancialScopeMode
import com.example.ui.util.PartnerBorrowingCalculator
import com.example.ui.util.equalMoneyShares
import com.example.ui.util.isEqualShareAllocation
import com.example.ui.util.percentageMoneyShares
import java.math.BigDecimal
import java.util.Calendar

/**
 * Shared, read-only reporting projection engine.
 * Strictly separated from operational mutation/sync logic:
 * - Never mutates Room, Firestore, pending operations, or operational cash formulas.
 * - Attributes work by actual work date, collections by actual collection date,
 *   expenses by expense date, withdrawals by withdrawal date, all in IST (Asia/Kolkata).
 * - Excludes pending/rejected operations and presentation-only display overrides from confirmed figures.
 */
object ReportingProjectionEngine {

    private data class PartitionedData(
        val confirmedJobs: List<JobEntryEntity>,
        val confirmedPayments: List<PaymentEntity>,
        val confirmedExpenses: List<ExpenseEntity>,
        val confirmedWithdrawals: List<WithdrawalEntity>,
        val confirmedLoans: List<ExternalLoanEntity>,
        val confirmedLoanRepayments: List<ExternalLoanRepaymentEntity>,
        val confirmedSettlementRepayments: List<SettlementRepaymentEntity>,
        val confirmedCashEdits: List<CashBalanceEdit>,
        val pendingDisclosure: PendingAndRejectedDisclosure
    )

    private data class ParsedAllocation(
        val jobIds: List<Pair<Long, Double>>,
        val isAmbiguous: Boolean
    )

    fun projectMonthlyBusinessStatement(
        input: ReportingSnapshotInput,
        periodSpec: ReportPeriodSpec = ReportPeriodSpec.defaultCurrentIstMonth(),
        filterCriteria: ReportFilterCriteria = ReportFilterCriteria(),
        nowMillis: Long = System.currentTimeMillis()
    ): MonthlyBusinessStatementSnapshot {
        val periodRange = periodSpec.resolve(nowMillis)
        val workspaceId = input.workspaceId.trim()
        if (workspaceId.isBlank()) {
            return emptyStatement(input, periodRange, filterCriteria, nowMillis)
        }

        val partitioned = partitionConfirmedAndPending(workspaceId, input)
        val partnerLookup = buildPartnerNameMap(workspaceId, input)
        val cashConfirmed = !(input.cashBalanceState.enabled &&
            (!input.cashBalanceState.loaded || !input.cashBalanceState.confirmed || input.cashBalanceState.error.isNotBlank()))

        // 1. Confirmed non-synthetic work jobs
        val allWorkJobs = partitioned.confirmedJobs.filterNot { FinancialCalculationEngine.isSyntheticPayment(it) }
        val workJobsById = allWorkJobs.associateBy { it.id }

        // Apply optional partner attribution filter if specified in filterCriteria
        val partnerFilterUid = filterCriteria.partnerUid?.takeIf { it.isNotBlank() }

        val datedWorkJobsInPeriod = allWorkJobs.filter { job ->
            val workTs = job.startTimeMillis
            workTs > 0L && periodRange.containsDated(workTs) &&
                (partnerFilterUid == null || attributedPartnerUid(job) == partnerFilterUid)
        }.sortedWith(compareBy<JobEntryEntity> { it.startTimeMillis }.thenBy { it.id })

        val undatedJobs = allWorkJobs.filter { it.startTimeMillis <= 0L }

        // Parse allocations for all active & reversed payments cleanly in pure Kotlin
        val allActivePayments = partitioned.confirmedPayments.filter { it.status.equals("ACTIVE", ignoreCase = true) }
        val reversedPayments = partitioned.confirmedPayments.filter { it.status.equals("REVERSED", ignoreCase = true) }
        val undatedExplicitPayments = allActivePayments.filter { it.collectedAt <= 0L }

        val parsedAllocationsByPaymentId = partitioned.confirmedPayments.associate { it.id to parsePaymentAllocations(it) }
        val ambiguousPayments = allActivePayments.filter { parsedAllocationsByPaymentId[it.id]?.isAmbiguous == true }

        // Legacy embedded receipts that have no explicit PaymentEntity row (always undated -> Overall only)
        val legacyEmbeddedJobs = reconciledLegacyJobs(
            payments = partitioned.confirmedPayments,
            jobs = partitioned.confirmedJobs,
            parsedByPaymentId = parsedAllocationsByPaymentId
        )
        val undatedLegacyCash = roundMoney(legacyEmbeddedJobs.filter { recordedLegacyPaymentMethod(it.notes) == "Cash" }.sumOf { it.amountReceived })
        val undatedLegacyTotal = roundMoney(legacyEmbeddedJobs.sumOf { it.amountReceived })
        val undatedLegacyNonCash = roundMoney((undatedLegacyTotal - undatedLegacyCash).coerceAtLeast(0.0))

        // Dated active collections inside the reporting period
        val datedPaymentsInPeriod = allActivePayments.filter { p ->
            p.collectedAt > 0L && periodRange.containsDated(p.collectedAt) &&
                (filterCriteria.paymentMethod.isNullOrBlank() ||
                    p.paymentMethod.trim().equals(filterCriteria.paymentMethod.trim(), ignoreCase = true)) &&
                (filterCriteria.collectorUid.isNullOrBlank() ||
                    collectorUid(p) == filterCriteria.collectorUid.trim())
        }.sortedWith(compareBy<PaymentEntity> { it.collectedAt }.thenBy { it.id })

        val collectionRows = datedPaymentsInPeriod.map { p ->
            val parsed = parsedAllocationsByPaymentId[p.id] ?: ParsedAllocation(emptyList(), false)
            var currentWorkAmt = BigDecimal.ZERO
            var priorDuesAmt = BigDecimal.ZERO
            var unlinkedAmt = BigDecimal.ZERO
            val linkedIds = mutableListOf<Long>()

            if (parsed.isAmbiguous || parsed.jobIds.isEmpty()) {
                unlinkedAmt = BigDecimal.valueOf(safeMoney(p.amount))
            } else {
                parsed.jobIds.forEach { (jobId, allocAmt) ->
                    linkedIds.add(jobId)
                    val targetJob = workJobsById[jobId]
                    val amtBd = BigDecimal.valueOf(safeMoney(allocAmt))
                    if (targetJob == null || targetJob.startTimeMillis <= 0L) {
                        unlinkedAmt = unlinkedAmt.add(amtBd)
                    } else if (periodRange.isOverall || periodRange.containsDated(targetJob.startTimeMillis)) {
                        currentWorkAmt = currentWorkAmt.add(amtBd)
                    } else if (periodRange.isStrictlyBefore(targetJob.startTimeMillis)) {
                        priorDuesAmt = priorDuesAmt.add(amtBd)
                    } else {
                        unlinkedAmt = unlinkedAmt.add(amtBd)
                    }
                }
            }

            val cUid = collectorUid(p)
            val cName = p.collectorName.ifBlank { p.collectedByName }.ifBlank { partnerLookup[cUid] ?: "" }
            val method = p.paymentMethod.trim().ifBlank { "Method not recorded" }
            CollectionScheduleRow(
                paymentId = p.id,
                collectedAt = p.collectedAt,
                customerId = p.customerId,
                customerName = p.customerName,
                tractorLabel = p.tractorLabel,
                paymentMethod = method,
                isCash = method.equals("Cash", ignoreCase = true),
                amount = roundMoney(p.amount),
                forCurrentPeriodWork = roundMoney(currentWorkAmt.toDouble()),
                forPriorPeriodDues = roundMoney(priorDuesAmt.toDouble()),
                unlinkedOrOtherAmount = roundMoney(unlinkedAmt.toDouble()),
                collectorUid = cUid,
                collectorName = cName,
                linkedJobIds = linkedIds.distinct(),
                notes = p.notes
            )
        }

        val datedTotalCollected = roundMoney(collectionRows.sumOf { it.amount })
        val cashCollectedInPeriod = roundMoney(collectionRows.filter { it.isCash }.sumOf { it.amount })
        val nonCashCollectedInPeriod = roundMoney(collectionRows.filterNot { it.isCash }.sumOf { it.amount })
        val byMethod = collectionRows.groupBy { it.paymentMethod }
            .mapValues { (_, rows) -> roundMoney(rows.sumOf { it.amount }) }
        val undatedExplicitAmt = roundMoney(undatedExplicitPayments.sumOf { it.amount })

        val collectionSummary = CollectionSummary(
            receiptCount = collectionRows.size,
            datedTotalCollected = datedTotalCollected,
            cashCollected = cashCollectedInPeriod,
            nonCashCollected = nonCashCollectedInPeriod,
            byMethod = byMethod,
            collectedForCurrentPeriodWork = roundMoney(collectionRows.sumOf { it.forCurrentPeriodWork }),
            collectedForPriorPeriodDues = roundMoney(collectionRows.sumOf { it.forPriorPeriodDues }),
            unlinkedOrOtherCollected = roundMoney(collectionRows.sumOf { it.unlinkedOrOtherAmount }),
            undatedExplicitCollected = undatedExplicitAmt,
            undatedLegacyCollected = undatedLegacyTotal,
            totalIncludingUndatedForOverall = roundMoney(datedTotalCollected + undatedExplicitAmt + undatedLegacyTotal),
            reversedPaymentsCount = reversedPayments.size,
            reversedPaymentsAmount = roundMoney(reversedPayments.sumOf { it.amount }),
            schedule = collectionRows
        )

        // 3. Work billed summary (by work date) + as-of-period-end unpaid tracking
        val activePaymentsThroughPeriodEnd = allActivePayments.filter { p ->
            periodRange.isOverall || (p.collectedAt > 0L && p.collectedAt < periodRange.endExclusiveMillis!!)
        }
        val paidByJobThroughPeriodEnd = paidPerJobMap(activePaymentsThroughPeriodEnd)
        val paidByJobCurrent = paidPerJobMap(allActivePayments)

        val workRows = datedWorkJobsInPeriod.map { job ->
            val billed = effectiveJobBilled(job)
            val currentPaid = minOf(billed, roundNonNegativeMoney(paidByJobCurrent[job.id] ?: job.amountReceived))
            val attrUid = attributedPartnerUid(job)
            WorkBilledScheduleRow(
                jobId = job.id,
                workTimestamp = job.startTimeMillis,
                customerId = job.customerId,
                customerName = job.customerName,
                tractorLabel = job.tractorLabel,
                workType = job.workType,
                operatorName = job.operatorName,
                durationMinutes = job.durationMinutes,
                totalBilled = billed,
                currentPaidOnJob = currentPaid,
                currentPendingOnJob = roundNonNegativeMoney(billed - currentPaid),
                attributedPartnerUid = attrUid,
                attributedPartnerName = partnerLookup[attrUid] ?: job.addedByPartner.ifBlank { "Unattributed" },
                notes = job.notes
            )
        }

        val totalWorkBilled = roundMoney(workRows.sumOf { it.totalBilled })
        val collectedOnPeriodWorkAsOfPeriodEnd = roundMoney(datedWorkJobsInPeriod.sumOf { job ->
            val billed = effectiveJobBilled(job)
            val paid = paidByJobThroughPeriodEnd[job.id] ?: 0.0
            minOf(billed, roundNonNegativeMoney(paid))
        })
        val currentPaidOnPeriodWork = roundMoney(workRows.sumOf { it.currentPaidOnJob })

        val workSummary = WorkBilledSummary(
            jobCount = workRows.size,
            totalDurationMinutes = workRows.sumOf { it.durationMinutes },
            totalWorkBilled = totalWorkBilled,
            collectedOnPeriodWorkAsOfPeriodEnd = collectedOnPeriodWorkAsOfPeriodEnd,
            unpaidOnPeriodWorkAsOfPeriodEnd = roundNonNegativeMoney(totalWorkBilled - collectedOnPeriodWorkAsOfPeriodEnd),
            currentPaidOnPeriodWork = currentPaidOnPeriodWork,
            currentUnpaidOnPeriodWork = roundNonNegativeMoney(totalWorkBilled - currentPaidOnPeriodWork),
            schedule = workRows
        )

        // 4. Expenses summary (by actual expense date, with full funding source separation)
        val undatedExpenses = partitioned.confirmedExpenses.filter { it.dateTimestamp <= 0L }
        val datedExpensesInPeriod = partitioned.confirmedExpenses.filter { exp ->
            exp.dateTimestamp > 0L && periodRange.containsDated(exp.dateTimestamp) &&
                (filterCriteria.fundingSource.isNullOrBlank() ||
                    ExpenseAnalytics.fundingKey(exp).equals(filterCriteria.fundingSource.trim(), ignoreCase = true)) &&
                (filterCriteria.expenseCategory.isNullOrBlank() ||
                    ExpenseCategories.key(exp.expenseType).equals(ExpenseCategories.key(filterCriteria.expenseCategory), ignoreCase = true))
        }.sortedWith(compareBy<ExpenseEntity> { it.dateTimestamp }.thenBy { it.id })

        val expenseSummary = buildExpenseSummary(datedExpensesInPeriod, partnerLookup)

        // 5. Withdrawals summary (by actual withdrawal timestamp)
        val undatedWithdrawals = partitioned.confirmedWithdrawals.filter { it.timestamp <= 0L }
        val datedWithdrawalsInPeriod = partitioned.confirmedWithdrawals.filter { w ->
            w.timestamp > 0L && periodRange.containsDated(w.timestamp) &&
                (partnerFilterUid == null || w.targetPartnerUid == partnerFilterUid)
        }.sortedWith(compareBy<WithdrawalEntity> { it.timestamp }.thenBy { it.id })

        val withdrawalRows = datedWithdrawalsInPeriod.map { w ->
            WithdrawalScheduleRow(
                withdrawalId = w.id,
                timestamp = w.timestamp,
                targetPartnerUid = w.targetPartnerUid,
                targetPartnerName = partnerLookup[w.targetPartnerUid] ?: w.partnerName.ifBlank { "Unattributed" },
                category = w.category,
                amount = roundMoney(w.amount),
                note = w.note
            )
        }
        val withdrawalSummary = WithdrawalSummary(
            withdrawalCount = withdrawalRows.size,
            totalWithdrawals = roundMoney(withdrawalRows.sumOf { it.amount }),
            byCategory = withdrawalRows.groupBy { it.category }.mapValues { (_, rows) -> roundMoney(rows.sumOf { it.amount }) },
            schedule = withdrawalRows
        )

        // 6. Dual Profitability (Cash-Only Operating Net vs Total Operating Profit)
        val collectionsForProfit = if (periodRange.isOverall) {
            collectionSummary.totalIncludingUndatedForOverall
        } else {
            collectionSummary.datedTotalCollected
        }
        val cashCollectionsForProfit = if (periodRange.isOverall) {
            roundMoney(collectionSummary.cashCollected + undatedLegacyCash +
                undatedExplicitPayments.filter { it.paymentMethod.trim().equals("Cash", true) }.sumOf { it.amount })
        } else {
            collectionSummary.cashCollected
        }
        val nonCashCollectionsForProfit = roundMoney(collectionsForProfit - cashCollectionsForProfit)

        val businessPaidNet = if (periodRange.isOverall) {
            roundMoney(expenseSummary.businessPaid.netAmount +
                undatedExpenses.filter { ExpenseAnalytics.fundingKey(it) == "BUSINESS" }.sumOf { it.amount })
        } else {
            expenseSummary.businessPaid.netAmount
        }
        val personalPaidNet = if (periodRange.isOverall) {
            roundMoney(expenseSummary.personallyFundedIPaid.netAmount +
                undatedExpenses.filter { ExpenseAnalytics.fundingKey(it) == "PERSONAL" }.sumOf { it.amount })
        } else {
            expenseSummary.personallyFundedIPaid.netAmount
        }
        val loanFundedNet = if (periodRange.isOverall) {
            roundMoney(expenseSummary.loanFunded.netAmount +
                undatedExpenses.filter { ExpenseAnalytics.fundingKey(it) == "EXTERNAL_LOAN" }.sumOf { it.amount })
        } else {
            expenseSummary.loanFunded.netAmount
        }
        val unknownFundingNet = if (periodRange.isOverall) {
            roundMoney(expenseSummary.unknownFunding.netAmount +
                undatedExpenses.filter { ExpenseAnalytics.fundingKey(it) == "UNKNOWN" }.sumOf { it.amount })
        } else {
            expenseSummary.unknownFunding.netAmount
        }
        val totalOpExpNet = roundMoney(businessPaidNet + personalPaidNet + loanFundedNet + unknownFundingNet)

        val profitability = OperatingProfitSummary(
            workBilled = workSummary.totalWorkBilled,
            totalCollections = collectionsForProfit,
            cashCollections = cashCollectionsForProfit,
            nonCashCollections = nonCashCollectionsForProfit,
            businessPaidExpensesNet = businessPaidNet,
            personallyFundedExpensesNet = personalPaidNet,
            loanFundedExpensesNet = loanFundedNet,
            unknownFundingExpensesNet = unknownFundingNet,
            totalOperatingExpensesNet = totalOpExpNet,
            cashOnlyNet = roundMoney(cashCollectionsForProfit - businessPaidNet),
            totalOperatingNet = roundMoney(collectionsForProfit - totalOpExpNet),
            accrualWorkLessOperatingExpenses = roundMoney(workSummary.totalWorkBilled - totalOpExpNet)
        )

        // 7. Data Completeness & Unverified Reasons
        val undatedDisclosure = UndatedRecordsDisclosure(
            undatedJobsCount = undatedJobs.size,
            undatedJobsBilledAmount = roundMoney(undatedJobs.sumOf { effectiveJobBilled(it) }),
            undatedLegacyReceiptsCount = legacyEmbeddedJobs.size,
            undatedLegacyReceiptsAmount = undatedLegacyTotal,
            undatedLegacyCashAmount = undatedLegacyCash,
            undatedLegacyNonCashAmount = undatedLegacyNonCash,
            undatedExplicitPaymentsCount = undatedExplicitPayments.size,
            undatedExplicitPaymentsAmount = undatedExplicitAmt,
            undatedExpensesCount = undatedExpenses.size,
            undatedExpensesAmount = roundMoney(undatedExpenses.sumOf { it.amount }),
            undatedWithdrawalsCount = undatedWithdrawals.size,
            undatedWithdrawalsAmount = roundMoney(undatedWithdrawals.sumOf { it.amount }),
            ambiguousAllocationsCount = ambiguousPayments.size,
            ambiguousAllocationsAmount = roundMoney(ambiguousPayments.sumOf { it.amount })
        )

        // 8. Cash Reconciliation (Period movements always computed cleanly; Opening/Closing verified ONLY when complete + confirmed)
        val adjustmentsInPeriod = partitioned.confirmedCashEdits.filter {
            it.confirmedAt > 0L && periodRange.containsDated(it.confirmedAt)
        }.sortedWith(compareBy<CashBalanceEdit> { it.confirmedAt }.thenBy { it.revision })

        val stage3CashDeltaInPeriod = stage3CashDeltaForRange(
            range = periodRange,
            loans = partitioned.confirmedLoans,
            repayments = partitioned.confirmedLoanRepayments,
            settlements = partitioned.confirmedSettlementRepayments
        )

        val verifiedCashInPeriod = if (periodRange.isOverall) {
            roundMoney(cashCollectedInPeriod + undatedLegacyCash +
                undatedExplicitPayments.filter { it.paymentMethod.trim().equals("Cash", true) }.sumOf { it.amount })
        } else {
            cashCollectedInPeriod
        }
        val verifiedBizOutInPeriod = businessPaidNet
        val verifiedWithdrawalsInPeriod = if (periodRange.isOverall) {
            roundMoney(withdrawalSummary.totalWithdrawals + undatedWithdrawals.sumOf { it.amount })
        } else {
            withdrawalSummary.totalWithdrawals
        }
        val verifiedAdjDeltaInPeriod = roundMoney(adjustmentsInPeriod.sumOf { it.deltaPaise } / 100.0)
        val netCashMovementInPeriod = roundMoney(
            verifiedCashInPeriod - verifiedBizOutInPeriod - verifiedWithdrawalsInPeriod +
                verifiedAdjDeltaInPeriod + stage3CashDeltaInPeriod
        )

        val (openingCashStatus, closingCashStatus, unverifiedReasons) = evaluateCashVerification(
            input = input,
            periodRange = periodRange,
            undatedDisclosure = undatedDisclosure,
            pendingDisclosure = partitioned.pendingDisclosure,
            cashConfirmed = cashConfirmed,
            allActivePayments = allActivePayments,
            allConfirmedExpenses = partitioned.confirmedExpenses,
            allConfirmedWithdrawals = partitioned.confirmedWithdrawals,
            confirmedEdits = partitioned.confirmedCashEdits,
            confirmedLoans = partitioned.confirmedLoans,
            confirmedLoanRepayments = partitioned.confirmedLoanRepayments,
            confirmedSettlements = partitioned.confirmedSettlementRepayments,
            netCashMovementInPeriod = netCashMovementInPeriod
        )

        val cashReconciliation = CashReconciliationSummary(
            openingCashBalance = openingCashStatus,
            verifiedCashInflows = verifiedCashInPeriod,
            verifiedBusinessCashOutflows = verifiedBizOutInPeriod,
            verifiedWithdrawalsOutflows = verifiedWithdrawalsInPeriod,
            verifiedCashAdjustments = verifiedAdjDeltaInPeriod,
            verifiedStage3CashDelta = stage3CashDeltaInPeriod,
            verifiedNetCashMovement = netCashMovementInPeriod,
            closingCashBalance = closingCashStatus,
            nonCashCollectionsInPeriod = nonCashCollectionsForProfit,
            pendingCashAdjustmentsExcluded = partitioned.pendingDisclosure.pendingCashAdjustmentDelta,
            adjustmentsCount = adjustmentsInPeriod.size,
            adjustmentSchedule = adjustmentsInPeriod.map {
                CashAdjustmentRow(
                    id = it.id,
                    revision = it.revision,
                    confirmedAt = it.confirmedAt,
                    beforeAmount = roundMoney(it.beforePaise / 100.0),
                    deltaAmount = roundMoney(it.deltaPaise / 100.0),
                    afterAmount = roundMoney(it.afterPaise / 100.0),
                    reason = it.reason,
                    actorUid = it.actorUid,
                    actorName = it.actorName.ifBlank { partnerLookup[it.actorUid] ?: "" }
                )
            }
        )

        // 9. Customer Receivables Summary
        val synchronizedCustomers = FinancialCalculationEngine.customersWithLedger(
            customers = input.customers.filter { it.workspaceId == workspaceId },
            jobs = partitioned.confirmedJobs
        )
        val lastActivityByCustomer = mutableMapOf<Long, Long>()
        allWorkJobs.forEach { j ->
            val ts = j.startTimeMillis.takeIf { it > 0L } ?: j.createdAt
            val prev = lastActivityByCustomer[j.customerId] ?: 0L
            if (ts > prev) lastActivityByCustomer[j.customerId] = ts
        }
        allActivePayments.forEach { p ->
            val prev = lastActivityByCustomer[p.customerId] ?: 0L
            if (p.collectedAt > prev) lastActivityByCustomer[p.customerId] = p.collectedAt
        }
        val dueRows = synchronizedCustomers
            .filter { it.balanceDue > 0.0 }
            .filter { cust ->
                if (partnerFilterUid == null) true
                else allWorkJobs.any { it.customerId == cust.id && attributedPartnerUid(it) == partnerFilterUid }
            }
            .sortedByDescending { it.balanceDue }
            .map { cust ->
                CustomerDueRow(
                    customerId = cust.id,
                    customerName = cust.name,
                    customerPhone = cust.phone,
                    customerLocation = cust.location,
                    totalBilled = cust.totalBilled,
                    totalPaid = cust.totalPaid,
                    balanceDue = cust.balanceDue,
                    lastActivityTimestamp = lastActivityByCustomer[cust.id] ?: 0L,
                    attributedPartnerUid = allWorkJobs.lastOrNull { it.customerId == cust.id }?.let(::attributedPartnerUid).orEmpty()
                )
            }

        val receivablesSummary = CustomerReceivablesSummary(
            liveTotalCustomerDues = roundMoney(dueRows.sumOf { it.balanceDue }),
            liveDueCustomerCount = dueRows.size,
            periodNewUnpaidWorkAsOfPeriodEnd = workSummary.unpaidOnPeriodWorkAsOfPeriodEnd,
            rows = dueRows
        )

        // 10. Partner Summary: Period Account Statements vs Cumulative Withdrawal Entitlement
        val partnerSummary = buildPartnerSummaryProjection(
            workspaceId = workspaceId,
            input = input,
            partitioned = partitioned,
            periodRange = periodRange,
            periodCollections = collectionsForProfit,
            periodOperatingExpenses = totalOpExpNet,
            datedWorkJobsInPeriod = datedWorkJobsInPeriod,
            datedExpensesInPeriod = datedExpensesInPeriod,
            datedWithdrawalsInPeriod = datedWithdrawalsInPeriod,
            openingCashStatus = openingCashStatus,
            closingCashStatus = closingCashStatus,
            unverifiedReasons = unverifiedReasons,
            partnerLookup = partnerLookup
        )

        val disclosure = DataCompletenessDisclosure(
            undated = undatedDisclosure,
            pendingAndRejected = partitioned.pendingDisclosure,
            unverifiedReasons = unverifiedReasons,
            presentationOverrideIgnored = input.balanceDisplayState.overridePaise != null,
            nonCashBankLimitationNotice = true
        )

        val metadata = ReportMetadata(
            workspaceId = workspaceId,
            businessName = input.businessName,
            currency = input.currency,
            isTamil = input.isTamil,
            period = periodRange,
            generatedAtMillis = nowMillis,
            activeFilters = filterCriteria,
            reportingCriteriaNotes = buildCriteriaNotes(input.isTamil, periodRange, disclosure)
        )

        return MonthlyBusinessStatementSnapshot(
            metadata = metadata,
            workSummary = workSummary,
            collectionSummary = collectionSummary,
            expenseSummary = expenseSummary,
            profitability = profitability,
            cashReconciliation = cashReconciliation,
            withdrawalSummary = withdrawalSummary,
            partnerSummary = partnerSummary,
            receivablesSummary = receivablesSummary,
            disclosure = disclosure
        )
    }

    /**
     * Produces a period-grouped Balance Sheet projection reusing the exact same rules
     * (IST timezone, active confirmed payments by collection date, funding-split expenses,
     * withdrawals, dual Cash-Only Net vs Total Operating Net, and Unverified balance status).
     */
    fun projectBalanceSheet(
        input: ReportingSnapshotInput,
        groupingMode: ReportPeriodMode = ReportPeriodMode.MONTH_YEAR,
        periodSpec: ReportPeriodSpec = ReportPeriodSpec.overall(),
        nowMillis: Long = System.currentTimeMillis()
    ): BalanceSheetSnapshot {
        require(groupingMode in setOf(ReportPeriodMode.TODAY, ReportPeriodMode.MONTH_YEAR, ReportPeriodMode.YEARLY)) {
            "Grouping mode must represent daily (TODAY), monthly (MONTH_YEAR), or yearly (YEARLY)"
        }
        val statement = projectMonthlyBusinessStatement(input, periodSpec, ReportFilterCriteria(), nowMillis)
        val workspaceId = input.workspaceId.trim()
        if (workspaceId.isBlank()) {
            return BalanceSheetSnapshot(statement.metadata, groupingMode, emptyList(), statement.profitability, statement.cashReconciliation, statement.disclosure)
        }

        val bucketStartFn: (Long) -> Long = { ts ->
            ReportTimeZone.floorToDay(ts).apply {
                if (groupingMode == ReportPeriodMode.YEARLY) set(Calendar.MONTH, Calendar.JANUARY)
                if (groupingMode != ReportPeriodMode.TODAY) set(Calendar.DAY_OF_MONTH, 1)
            }.timeInMillis
        }

        val workByBucket = statement.workSummary.schedule.groupBy { bucketStartFn(it.workTimestamp) }
        val collectionsByBucket = statement.collectionSummary.schedule.groupBy { bucketStartFn(it.collectedAt) }
        val expensesByBucket = statement.expenseSummary.schedule.groupBy { bucketStartFn(it.dateTimestamp) }
        val withdrawalsByBucket = statement.withdrawalSummary.schedule.groupBy { bucketStartFn(it.timestamp) }

        val keys = (workByBucket.keys + collectionsByBucket.keys + expensesByBucket.keys + withdrawalsByBucket.keys)
            .sortedDescending()

        val patternEn = when (groupingMode) {
            ReportPeriodMode.TODAY -> "dd MMM yyyy (EEE)"
            ReportPeriodMode.MONTH_YEAR -> "MMMM yyyy"
            else -> "yyyy"
        }
        val patternTa = patternEn

        val buckets = keys.map { key ->
            val wRows = workByBucket[key].orEmpty()
            val cRows = collectionsByBucket[key].orEmpty()
            val eRows = expensesByBucket[key].orEmpty()
            val wdRows = withdrawalsByBucket[key].orEmpty()

            val cashColl = roundMoney(cRows.filter { it.isCash }.sumOf { it.amount })
            val nonCashColl = roundMoney(cRows.filterNot { it.isCash }.sumOf { it.amount })
            val totalColl = roundMoney(cashColl + nonCashColl)

            val bizExp = roundMoney(eRows.filter { it.fundingKey == "BUSINESS" }.sumOf { it.amount })
            val personalExp = roundMoney(eRows.filter { it.fundingKey == "PERSONAL" }.sumOf { it.amount })
            val loanExp = roundMoney(eRows.filter { it.fundingKey == "EXTERNAL_LOAN" }.sumOf { it.amount })
            val totalExp = roundMoney(eRows.sumOf { it.amount })
            val wTotal = roundMoney(wdRows.sumOf { it.amount })

            BalanceSheetPeriodBucket(
                key = key.toString(),
                titleEn = ReportTimeZone.formatDate(key, false, patternEn),
                titleTa = ReportTimeZone.formatDate(key, true, patternTa),
                periodStartMillis = key,
                workBilled = roundMoney(wRows.sumOf { it.totalBilled }),
                cashCollected = cashColl,
                nonCashCollected = nonCashColl,
                totalCollected = totalColl,
                businessPaidExpensesNet = bizExp,
                personallyFundedExpensesNet = personalExp,
                loanFundedExpensesNet = loanExp,
                totalOperatingExpensesNet = totalExp,
                withdrawalsTotal = wTotal,
                cashOnlyNet = roundMoney(cashColl - bizExp),
                totalOperatingNet = roundMoney(totalColl - totalExp),
                netCashMovement = roundMoney(cashColl - bizExp - wTotal)
            )
        }

        return BalanceSheetSnapshot(
            metadata = statement.metadata,
            groupingMode = groupingMode,
            buckets = buckets,
            profitability = statement.profitability,
            cashReconciliation = statement.cashReconciliation,
            disclosure = statement.disclosure
        )
    }

    fun projectBusinessOverview(
        input: ReportingSnapshotInput,
        scope: FinancialScope = FinancialScope(mode = FinancialScopeMode.OVERALL),
        selectedMemberUid: String? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): BusinessOverviewSnapshot {
        val periodSpec = periodSpecFromScope(scope)
        val filterCriteria = ReportFilterCriteria(
            partnerUid = selectedMemberUid?.takeIf { it.isNotBlank() && it != "All" }
        )
        val statement = projectMonthlyBusinessStatement(
            input = input,
            periodSpec = periodSpec,
            filterCriteria = filterCriteria,
            nowMillis = nowMillis
        )
        val workspaceId = input.workspaceId.trim()
        val scopedOps = input.pendingOperations.filter { it.workspaceId == workspaceId }
        val unconfirmedUpserts = scopedOps
            .filter { it.state.uppercase() in setOf("PENDING", "BLOCKED", "REJECTED") && it.mutationType.equals("UPSERT", true) }
            .map { it.entityType.uppercase() to it.entityId }
            .toSet()

        val confirmedJobs = input.jobs.filter {
            it.workspaceId == workspaceId && it.isSynced && ("JOB" to it.id) !in unconfirmedUpserts
        }
        val confirmedExpenses = input.expenses.filter {
            it.workspaceId == workspaceId && it.isSynced && it.amount.isFinite() && ("EXPENSE" to it.id) !in unconfirmedUpserts
        }
        val confirmedWithdrawals = input.withdrawals.filter {
            it.workspaceId == workspaceId && it.isSynced && it.amount.isFinite() && ("WITHDRAWAL" to it.id) !in unconfirmedUpserts
        }
        val confirmedPayments = input.payments.filter {
            it.workspaceId == workspaceId && it.isSynced && ("PAYMENT" to it.id) !in unconfirmedUpserts
        }
        val confirmedLoans = input.externalLoans.filter {
            it.workspaceId == workspaceId && it.isSynced && ("EXTERNAL_LOAN" to it.id) !in unconfirmedUpserts
        }
        val confirmedLoanReps = input.externalLoanRepayments.filter {
            it.workspaceId == workspaceId && it.isSynced && ("EXTERNAL_LOAN_REPAYMENT" to it.id) !in unconfirmedUpserts
        }
        val confirmedSetReps = input.settlementRepayments.filter {
            it.workspaceId == workspaceId && it.status == "CONFIRMED" && it.isSynced && ("SETTLEMENT_REPAYMENT" to it.id) !in unconfirmedUpserts
        }

        val resolvedScope = scope.copy(workspaceId = workspaceId)
        val partnerBreakdowns = if (workspaceId.isBlank()) emptyList() else {
            FinancialCalculationEngine.calculatePartnerBreakdown(
                jobs = confirmedJobs,
                expenses = confirmedExpenses,
                withdrawals = confirmedWithdrawals,
                partners = input.partners.filter { it.workspaceId == workspaceId },
                workspaceMembers = input.workspaceMembers.filter { it.workspaceId == workspaceId },
                scope = resolvedScope,
                preserveUnresolvedUids = true
            )
        }

        val range = periodSpec.resolve(nowMillis)
        val allConfirmedWorkJobs = confirmedJobs.filterNot { FinancialCalculationEngine.isSyntheticPayment(it) }
        val scopedConfirmedJobs = allConfirmedWorkJobs.filter { job ->
            val workTs = if (job.startTimeMillis > 0L) job.startTimeMillis else job.createdAt
            val inPeriod = if (range.isOverall) true else (workTs > 0L && range.containsDated(workTs))
            inPeriod && (selectedMemberUid.isNullOrBlank() || selectedMemberUid == "All" || attributedPartnerUid(job) == selectedMemberUid)
        }

        val cashStateUnconfirmed = input.cashBalanceState.enabled &&
            (!input.cashBalanceState.loaded || !input.cashBalanceState.confirmed || input.cashBalanceState.error.isNotBlank())
        val baseAvailableCash = if (workspaceId.isBlank()) 0.0 else {
            FinancialCalculationEngine.cashAvailableWithStage3(
                payments = confirmedPayments,
                expenses = confirmedExpenses,
                withdrawals = confirmedWithdrawals,
                scope = FinancialScope(mode = FinancialScopeMode.OVERALL, workspaceId = workspaceId),
                jobs = confirmedJobs,
                externalLoans = confirmedLoans,
                externalLoanRepayments = confirmedLoanReps,
                settlementRepayments = confirmedSetReps
            )
        }
        val confirmedAdjustmentDelta = if (cashStateUnconfirmed) 0.0 else {
            roundMoney(input.cashBalanceState.edits.filter { it.workspaceId == workspaceId && it.confirmedAt > 0L }.sumOf { it.deltaPaise } / 100.0)
        }
        val availableBusinessCash = if (statement.cashReconciliation.closingCashBalance is CashBalanceStatus.Verified) {
            statement.cashReconciliation.closingCashBalance.amount
        } else {
            roundMoney(baseAvailableCash + confirmedAdjustmentDelta)
        }

        return BusinessOverviewSnapshot(
            statement = statement,
            partnerBreakdowns = partnerBreakdowns,
            scopedConfirmedJobs = scopedConfirmedJobs,
            availableBusinessCash = availableBusinessCash,
            cumulativeWithdrawalsTotal = roundMoney(confirmedWithdrawals.sumOf { it.amount })
        )
    }

    internal fun projectExpensesReport(
        input: ReportingSnapshotInput,
        dateFilter: com.example.ui.util.ReportDateFilter,
        searchQuery: String = "",
        operatorFilter: String = "All",
        tractorFilter: String = "All",
        typeFilter: String = "All",
        fundingFilter: String? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): ExpensesReportSnapshot {
        val workspaceId = input.workspaceId.trim()
        val periodSpec = periodSpecFromDateFilter(dateFilter)
        val periodRange = periodSpec.resolve(nowMillis)
        val partitioned = if (workspaceId.isBlank()) null else partitionConfirmedAndPending(workspaceId, input)
        val partnerLookup = if (workspaceId.isBlank()) emptyMap() else buildPartnerNameMap(workspaceId, input)
        val dateBounds = dateFilter.bounds(nowMillis)

        val confirmedExpenses = partitioned?.confirmedExpenses.orEmpty()
        val matching = confirmedExpenses.filter { exp ->
            val matchesSearch = searchQuery.isBlank() ||
                exp.description.contains(searchQuery, ignoreCase = true) ||
                exp.expenseType.contains(searchQuery, ignoreCase = true) ||
                exp.operatorName.contains(searchQuery, ignoreCase = true) ||
                exp.tractorLabel.contains(searchQuery, ignoreCase = true)
            val matchesOperator = operatorFilter == "All" ||
                exp.operatorName.trim().equals(operatorFilter, ignoreCase = true)
            val matchesTractor = tractorFilter == "All" ||
                exp.tractorLabel.contains(tractorFilter, ignoreCase = true)
            val matchesType = typeFilter == "All" ||
                exp.expenseType.equals(typeFilter, ignoreCase = true)
            val matchesFunding = fundingFilter.isNullOrBlank() || fundingFilter == "All" ||
                ExpenseAnalytics.fundingKey(exp).equals(fundingFilter, ignoreCase = true)
            val matchesDate = com.example.ui.util.reportDateMatches(exp.dateTimestamp, dateBounds)
            matchesSearch && matchesOperator && matchesTractor && matchesType && matchesFunding && matchesDate
        }.sortedWith(compareByDescending<ExpenseEntity> { it.dateTimestamp.takeIf { ts -> ts > 0L } ?: it.createdAt }.thenByDescending { it.id })

        val summary = buildExpenseSummary(matching, partnerLookup)
        val total = roundMoney(matching.sumOf { it.amount })
        val count = matching.size
        val avg = if (count > 0) roundMoney(total / count) else 0.0
        val lowest = matching.minOfOrNull { it.amount } ?: 0.0
        val highest = matching.maxOfOrNull { it.amount } ?: 0.0
        val pending = partitioned?.pendingDisclosure ?: PendingAndRejectedDisclosure()

        val metadata = ReportMetadata(
            workspaceId = workspaceId,
            businessName = input.businessName,
            currency = input.currency,
            isTamil = input.isTamil,
            period = periodRange,
            generatedAtMillis = nowMillis,
            activeFilters = ReportFilterCriteria(
                expenseCategory = typeFilter.takeIf { it != "All" },
                fundingSource = fundingFilter?.takeIf { it != "All" },
                searchQuery = searchQuery
            )
        )
        return ExpensesReportSnapshot(
            metadata = metadata,
            confirmedFilteredExpenses = matching,
            expenseSummary = summary,
            totalAmount = total,
            totalCount = count,
            avgAmount = avg,
            lowestAmount = roundMoney(lowest),
            highestAmount = roundMoney(highest),
            excludedPendingCount = pending.pendingExpenseCount + pending.rejectedQueueOpCount,
            excludedPendingAmount = pending.pendingExpenseAmount,
            disclosure = DataCompletenessDisclosure(
                undated = UndatedRecordsDisclosure(
                    undatedExpensesCount = confirmedExpenses.count { it.dateTimestamp <= 0L },
                    undatedExpensesAmount = roundMoney(confirmedExpenses.filter { it.dateTimestamp <= 0L }.sumOf { it.amount })
                ),
                pendingAndRejected = pending,
                nonCashBankLimitationNotice = false
            )
        )
    }

    internal fun projectWithdrawalsReport(
        input: ReportingSnapshotInput,
        dateFilter: com.example.ui.util.ReportDateFilter,
        selectedPartnerUid: String = "All",
        nowMillis: Long = System.currentTimeMillis()
    ): WithdrawalsReportSnapshot {
        val workspaceId = input.workspaceId.trim()
        val periodSpec = periodSpecFromDateFilter(dateFilter)
        val periodRange = periodSpec.resolve(nowMillis)
        val partitioned = if (workspaceId.isBlank()) null else partitionConfirmedAndPending(workspaceId, input)
        val partnerLookup = if (workspaceId.isBlank()) emptyMap() else buildPartnerNameMap(workspaceId, input)
        val dateBounds = dateFilter.bounds(nowMillis)
        val targetFilterUid = selectedPartnerUid.takeIf { it.isNotBlank() && it != "All" }

        val confirmedWithdrawals = partitioned?.confirmedWithdrawals.orEmpty()
        val matchingWithdrawals = confirmedWithdrawals.filter { w ->
            val matchesPartner = targetFilterUid == null || w.targetPartnerUid == targetFilterUid
            val matchesDate = com.example.ui.util.reportDateMatches(w.timestamp, dateBounds)
            matchesPartner && matchesDate
        }.sortedWith(compareByDescending<WithdrawalEntity> { it.timestamp.takeIf { ts -> ts > 0L } ?: it.createdAt }.thenByDescending { it.id })

        val withdrawalRows = matchingWithdrawals.map { w ->
            WithdrawalScheduleRow(
                withdrawalId = w.id,
                timestamp = w.timestamp,
                targetPartnerUid = w.targetPartnerUid,
                targetPartnerName = partnerLookup[w.targetPartnerUid] ?: w.partnerName.ifBlank { "Unattributed" },
                category = w.category,
                amount = roundMoney(w.amount),
                note = w.note
            )
        }
        val filteredTotal = roundMoney(withdrawalRows.sumOf { it.amount })
        val withdrawalSummary = WithdrawalSummary(
            withdrawalCount = withdrawalRows.size,
            totalWithdrawals = filteredTotal,
            byCategory = withdrawalRows.groupBy { it.category }.mapValues { (_, r) -> roundMoney(r.sumOf { it.amount }) },
            schedule = withdrawalRows
        )

        // Cumulative all-time partner entitlement remains strictly invariant to date filters
        val statement = projectMonthlyBusinessStatement(
            input = input,
            periodSpec = periodSpec,
            filterCriteria = ReportFilterCriteria(partnerUid = targetFilterUid),
            nowMillis = nowMillis
        )
        val pending = partitioned?.pendingDisclosure ?: PendingAndRejectedDisclosure()
        val cashRef = if (statement.cashReconciliation.closingCashBalance is CashBalanceStatus.Verified) {
            statement.cashReconciliation.closingCashBalance.amount
        } else {
            statement.partnerSummary.cumulativeBorrowingOverview.confirmedCash
        }

        return WithdrawalsReportSnapshot(
            metadata = statement.metadata.copy(period = periodRange),
            confirmedFilteredWithdrawals = matchingWithdrawals,
            filteredTotal = filteredTotal,
            withdrawalSummary = withdrawalSummary,
            partnerSummary = statement.partnerSummary,
            availableCashReference = cashRef,
            excludedPendingCount = pending.pendingWithdrawalCount + pending.rejectedQueueOpCount,
            excludedPendingAmount = pending.pendingWithdrawalAmount,
            disclosure = statement.disclosure
        )
    }

    internal fun projectCollectionHistory(
        input: ReportingSnapshotInput,
        dateFilter: com.example.ui.util.ReportDateFilter = com.example.ui.util.ReportDateFilter(),
        nowMillis: Long = System.currentTimeMillis()
    ): CollectionHistorySnapshot {
        val workspaceId = input.workspaceId.trim()
        val periodSpec = periodSpecFromDateFilter(dateFilter)
        val statement = projectMonthlyBusinessStatement(input, periodSpec, ReportFilterCriteria(), nowMillis)
        val partitioned = if (workspaceId.isBlank()) null else partitionConfirmedAndPending(workspaceId, input)
        val confirmedPayments = partitioned?.confirmedPayments.orEmpty()
        val confirmedJobs = partitioned?.confirmedJobs.orEmpty()
        val parsed = confirmedPayments.associate { it.id to parsePaymentAllocations(it) }
        val legacyJobs = reconciledLegacyJobs(confirmedPayments, confirmedJobs, parsed)
        val pending = partitioned?.pendingDisclosure ?: PendingAndRejectedDisclosure()

        return CollectionHistorySnapshot(
            metadata = statement.metadata,
            confirmedPayments = confirmedPayments,
            confirmedLegacyJobs = legacyJobs,
            collectionSummary = statement.collectionSummary,
            excludedPendingCount = pending.pendingPaymentCount + pending.rejectedQueueOpCount,
            excludedPendingAmount = pending.pendingPaymentAmount,
            disclosure = statement.disclosure
        )
    }

    fun projectCustomerDues(
        input: ReportingSnapshotInput,
        partnerUid: String? = null,
        periodSpec: ReportPeriodSpec = ReportPeriodSpec.overall(),
        isTamil: Boolean = input.isTamil,
        nowMillis: Long = System.currentTimeMillis()
    ): CustomerDuesSnapshot {
        val workspaceId = input.workspaceId.trim()
        val cleanPartnerUid = partnerUid?.takeIf { it.isNotBlank() }
        val partitioned = if (workspaceId.isBlank()) null else partitionConfirmedAndPending(workspaceId, input)
        val confirmedJobs = partitioned?.confirmedJobs.orEmpty()
        val scopedPartnerJobs = confirmedJobs.filter {
            cleanPartnerUid == null || attributedPartnerUid(it) == cleanPartnerUid
        }
        val liveCustomers = if (workspaceId.isBlank()) emptyList() else {
            FinancialCalculationEngine.customersWithLedger(
                customers = input.customers.filter { it.workspaceId == workspaceId },
                jobs = scopedPartnerJobs
            )
        }
        val statement = projectMonthlyBusinessStatement(
            input = input,
            periodSpec = periodSpec,
            filterCriteria = ReportFilterCriteria(partnerUid = cleanPartnerUid),
            nowMillis = nowMillis
        )
        val isPeriodFiltered = !statement.metadata.period.isOverall
        val dueCustomers = liveCustomers.filter { roundNonNegativeMoney(it.balanceDue) > 0.0 }
        val note = if (isPeriodFiltered) {
            if (isTamil) {
                "குறிப்பு: வாடிக்கையாளர் பாக்கி தற்போதைய மொத்த நிலுவையைக் காட்டுகிறது; இந்தக் கால வேலை (${roundMoney(statement.workSummary.totalWorkBilled)}) & வசூல் (${roundMoney(statement.collectionSummary.datedTotalCollected)}) உடன்."
            } else {
                "Customer balances reflect live all-time open dues; period work billed and collections reflect the selected filter."
            }
        } else {
            ""
        }
        val pending = partitioned?.pendingDisclosure ?: PendingAndRejectedDisclosure()

        return CustomerDuesSnapshot(
            metadata = statement.metadata,
            liveCustomersAllTime = liveCustomers,
            liveTotalDues = roundMoney(dueCustomers.sumOf { roundNonNegativeMoney(it.balanceDue) }),
            liveDueCustomersCount = dueCustomers.size,
            periodWorkBilled = statement.workSummary.totalWorkBilled,
            periodCollections = if (isPeriodFiltered) statement.collectionSummary.datedTotalCollected else statement.collectionSummary.totalIncludingUndatedForOverall,
            periodNewUnpaidWorkAsOfPeriodEnd = statement.workSummary.unpaidOnPeriodWorkAsOfPeriodEnd,
            isPeriodFiltered = isPeriodFiltered,
            historicalBalanceNote = note,
            excludedPendingCount = pending.pendingJobCount + pending.pendingPaymentCount + pending.rejectedQueueOpCount,
            disclosure = statement.disclosure
        )
    }

    private fun periodSpecFromScope(scope: FinancialScope): ReportPeriodSpec = when (scope.mode) {
        FinancialScopeMode.OVERALL -> ReportPeriodSpec.overall()
        FinancialScopeMode.DAILY -> ReportPeriodSpec(ReportPeriodMode.SPECIFIC_DATE, anchorMillis = scope.dateMillis)
        FinancialScopeMode.MONTHLY -> ReportPeriodSpec.forMonth(scope.year, scope.month.coerceIn(1, 12))
        FinancialScopeMode.YEARLY -> ReportPeriodSpec.forYear(scope.year)
    }

    internal fun periodSpecFromDateFilter(filter: com.example.ui.util.ReportDateFilter): ReportPeriodSpec {
        val cal = ReportTimeZone.calendar(filter.from)
        return when (filter.period) {
            com.example.ui.util.ReportPeriod.ALL_TIME -> ReportPeriodSpec.overall()
            com.example.ui.util.ReportPeriod.TODAY -> ReportPeriodSpec(ReportPeriodMode.TODAY)
            com.example.ui.util.ReportPeriod.YESTERDAY -> ReportPeriodSpec(ReportPeriodMode.YESTERDAY)
            com.example.ui.util.ReportPeriod.THIS_WEEK -> ReportPeriodSpec(ReportPeriodMode.THIS_WEEK)
            com.example.ui.util.ReportPeriod.THIS_MONTH -> ReportPeriodSpec(ReportPeriodMode.THIS_MONTH)
            com.example.ui.util.ReportPeriod.LAST_MONTH -> ReportPeriodSpec(ReportPeriodMode.LAST_MONTH)
            com.example.ui.util.ReportPeriod.MONTH_YEAR -> ReportPeriodSpec.forMonth(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
            com.example.ui.util.ReportPeriod.THIS_YEAR -> ReportPeriodSpec.forYear(ReportTimeZone.currentDate().first)
            com.example.ui.util.ReportPeriod.SPECIFIC_DATE -> ReportPeriodSpec(ReportPeriodMode.SPECIFIC_DATE, anchorMillis = filter.from)
            com.example.ui.util.ReportPeriod.CUSTOM_RANGE -> ReportPeriodSpec.forCustomRange(filter.from, filter.to)
        }
    }

    private fun partitionConfirmedAndPending(workspaceId: String, input: ReportingSnapshotInput): PartitionedData {
        val scopedOps = input.pendingOperations.filter { it.workspaceId == workspaceId }
        val unresolvedOps = scopedOps.filter { it.state.uppercase() in setOf("PENDING", "BLOCKED", "REJECTED") }
        val unconfirmedUpserts = unresolvedOps
            .filter { it.mutationType.equals("UPSERT", ignoreCase = true) }
            .map { it.entityType.uppercase() to it.entityId }
            .toSet()

        val wsJobs = input.jobs.filter { it.workspaceId == workspaceId }.distinctBy { it.id }
        val (confirmedJobs, unconfirmedJobs) = wsJobs.partition { it.isSynced && ("JOB" to it.id) !in unconfirmedUpserts }

        val wsPayments = input.payments.filter { it.workspaceId == workspaceId }.distinctBy { it.id }
        val (confirmedPayments, unconfirmedPayments) = wsPayments.partition { it.isSynced && ("PAYMENT" to it.id) !in unconfirmedUpserts }

        val wsExpenses = input.expenses.filter { it.workspaceId == workspaceId }.distinctBy { it.id }
        val (confirmedExpenses, unconfirmedExpenses) = wsExpenses.partition {
            it.isSynced && it.amount.isFinite() && ("EXPENSE" to it.id) !in unconfirmedUpserts
        }

        val wsWithdrawals = input.withdrawals.filter { it.workspaceId == workspaceId }.distinctBy { it.id }
        val (confirmedWithdrawals, unconfirmedWithdrawals) = wsWithdrawals.partition {
            it.isSynced && it.amount.isFinite() && ("WITHDRAWAL" to it.id) !in unconfirmedUpserts
        }

        val wsLoans = input.externalLoans.filter { it.workspaceId == workspaceId }.distinctBy { it.id }
        val (confirmedLoans, unconfirmedLoans) = wsLoans.partition {
            it.isSynced && ("EXTERNAL_LOAN" to it.id) !in unconfirmedUpserts
        }

        val wsLoanRepayments = input.externalLoanRepayments.filter { it.workspaceId == workspaceId }.distinctBy { it.id }
        val (confirmedLoanRepayments, unconfirmedLoanRepayments) = wsLoanRepayments.partition {
            it.isSynced && ("EXTERNAL_LOAN_REPAYMENT" to it.id) !in unconfirmedUpserts
        }

        val wsSettlements = input.settlementRepayments.filter { it.workspaceId == workspaceId }.distinctBy { it.id }
        val (confirmedSettlements, unconfirmedSettlements) = wsSettlements.partition {
            it.status == "CONFIRMED" && it.isSynced && ("SETTLEMENT_REPAYMENT" to it.id) !in unconfirmedUpserts
        }

        val cashState = input.cashBalanceState
        val scopedEdits = cashState.edits.filter { it.workspaceId == workspaceId && it.confirmedAt > 0L }
        val cashStateUnconfirmed = cashState.enabled &&
            (!cashState.loaded || !cashState.confirmed || cashState.error.isNotBlank())
        val (confirmedEdits, pendingAdjDelta) = if (cashStateUnconfirmed) {
            emptyList<CashBalanceEdit>() to roundMoney(scopedEdits.sumOf { it.deltaPaise } / 100.0)
        } else {
            scopedEdits to 0.0
        }

        val disclosure = PendingAndRejectedDisclosure(
            pendingJobCount = unconfirmedJobs.size,
            pendingPaymentCount = unconfirmedPayments.size,
            pendingPaymentAmount = roundMoney(unconfirmedPayments.filter { it.status.equals("ACTIVE", true) }.sumOf { it.amount }),
            pendingExpenseCount = unconfirmedExpenses.size,
            pendingExpenseAmount = roundMoney(unconfirmedExpenses.sumOf { it.amount }),
            pendingWithdrawalCount = unconfirmedWithdrawals.size,
            pendingWithdrawalAmount = roundMoney(unconfirmedWithdrawals.sumOf { it.amount }),
            pendingStage3Count = unconfirmedLoans.size + unconfirmedLoanRepayments.size + unconfirmedSettlements.size,
            pendingCashAdjustmentDelta = pendingAdjDelta,
            cashAdjustmentUnconfirmed = cashStateUnconfirmed,
            pendingQueueOpCount = unresolvedOps.count { it.state.equals("PENDING", true) },
            rejectedQueueOpCount = unresolvedOps.count { it.state.equals("REJECTED", true) },
            blockedQueueOpCount = unresolvedOps.count { it.state.equals("BLOCKED", true) }
        )

        return PartitionedData(
            confirmedJobs = confirmedJobs,
            confirmedPayments = confirmedPayments,
            confirmedExpenses = confirmedExpenses,
            confirmedWithdrawals = confirmedWithdrawals,
            confirmedLoans = confirmedLoans,
            confirmedLoanRepayments = confirmedLoanRepayments,
            confirmedSettlementRepayments = confirmedSettlements,
            confirmedCashEdits = confirmedEdits,
            pendingDisclosure = disclosure
        )
    }

    private fun evaluateCashVerification(
        input: ReportingSnapshotInput,
        periodRange: ReportPeriodRange,
        undatedDisclosure: UndatedRecordsDisclosure,
        pendingDisclosure: PendingAndRejectedDisclosure,
        cashConfirmed: Boolean,
        allActivePayments: List<PaymentEntity>,
        allConfirmedExpenses: List<ExpenseEntity>,
        allConfirmedWithdrawals: List<WithdrawalEntity>,
        confirmedEdits: List<CashBalanceEdit>,
        confirmedLoans: List<ExternalLoanEntity>,
        confirmedLoanRepayments: List<ExternalLoanRepaymentEntity>,
        confirmedSettlements: List<SettlementRepaymentEntity>,
        netCashMovementInPeriod: Double
    ): Triple<CashBalanceStatus, CashBalanceStatus, List<UnverifiedCashReason>> {
        val reasons = linkedSetOf<UnverifiedCashReason>()
        val basis = input.openingBalanceBasis
        if (basis !is OpeningBalanceBasis.VerifiedBaseline) {
            reasons.add(UnverifiedCashReason.UNKNOWN_OPENING_BALANCE)
        }
        if (undatedDisclosure.undatedLegacyReceiptsCount > 0 || undatedDisclosure.undatedExplicitPaymentsCount > 0) {
            reasons.add(UnverifiedCashReason.UNDATED_LEGACY_RECEIPTS)
        }
        if (undatedDisclosure.undatedExpensesCount > 0 || undatedDisclosure.undatedWithdrawalsCount > 0) {
            reasons.add(UnverifiedCashReason.UNDATED_TRANSACTIONS)
        }
        if (undatedDisclosure.ambiguousAllocationsCount > 0) {
            reasons.add(UnverifiedCashReason.AMBIGUOUS_ALLOCATIONS)
        }
        if (pendingDisclosure.hasPending) {
            if (pendingDisclosure.cashAdjustmentUnconfirmed) {
                reasons.add(UnverifiedCashReason.CASH_ADJUSTMENTS_UNCONFIRMED)
            }
            if (pendingDisclosure.pendingStage3Count > 0) {
                reasons.add(UnverifiedCashReason.STAGE3_FINANCING_UNSYNCED)
            }
            if (pendingDisclosure.pendingJobCount > 0 || pendingDisclosure.pendingPaymentCount > 0 ||
                pendingDisclosure.pendingExpenseCount > 0 || pendingDisclosure.pendingWithdrawalCount > 0 ||
                pendingDisclosure.pendingQueueOpCount > 0
            ) {
                reasons.add(UnverifiedCashReason.PENDING_SYNC_OPERATIONS)
            }
        }
        if (pendingDisclosure.needsReview) {
            reasons.add(UnverifiedCashReason.REJECTED_OPERATIONS_NEED_REVIEW)
        }
        if (!cashConfirmed) {
            reasons.add(UnverifiedCashReason.CASH_ADJUSTMENTS_UNCONFIRMED)
        }

        // Historical opening cash can only be verified when an explicit verified baseline is provided
        // AND no global historical uncertainty prevents reconstructing the balance prior to period.startMillis.
        val openingBlockers = reasons.filter { reason ->
            reason != UnverifiedCashReason.CASH_ADJUSTMENTS_UNCONFIRMED || !periodRange.isOverall
        }

        if (basis !is OpeningBalanceBasis.VerifiedBaseline || openingBlockers.isNotEmpty()) {
            val allReasons = reasons.toList().ifEmpty { listOf(UnverifiedCashReason.UNKNOWN_OPENING_BALANCE) }
            return Triple(
                CashBalanceStatus.Unverified(allReasons),
                CashBalanceStatus.Unverified(allReasons),
                allReasons
            )
        }

        val priorCashDelta = if (periodRange.isOverall) {
            0.0
        } else {
            val priorCashReceipts = allActivePayments.filter {
                it.paymentMethod.trim().equals("Cash", true) && periodRange.isStrictlyBefore(it.collectedAt)
            }.sumOf { it.amount }
            val priorBizExpenses = allConfirmedExpenses.filter {
                ExpenseAnalytics.fundingKey(it) == "BUSINESS" && periodRange.isStrictlyBefore(it.dateTimestamp)
            }.sumOf { it.amount }
            val priorWithdrawals = allConfirmedWithdrawals.filter {
                periodRange.isStrictlyBefore(it.timestamp)
            }.sumOf { it.amount }
            val priorAdjustments = confirmedEdits.filter {
                periodRange.isStrictlyBefore(it.confirmedAt)
            }.sumOf { it.deltaPaise } / 100.0
            val priorStage3 = stage3CashDeltaBefore(
                periodRange = periodRange,
                loans = confirmedLoans,
                repayments = confirmedLoanRepayments,
                settlements = confirmedSettlements
            )
            roundMoney(priorCashReceipts - priorBizExpenses - priorWithdrawals + priorAdjustments + priorStage3)
        }

        val openingAmount = roundMoney(basis.openingCash + priorCashDelta)
        val openingStatus = CashBalanceStatus.Verified(openingAmount)
        val closingStatus = if (reasons.isNotEmpty()) {
            CashBalanceStatus.Unverified(reasons.toList())
        } else {
            CashBalanceStatus.Verified(roundMoney(openingAmount + netCashMovementInPeriod))
        }
        return Triple(openingStatus, closingStatus, reasons.toList())
    }

    private fun buildExpenseSummary(
        expenses: List<ExpenseEntity>,
        partnerLookup: Map<String, String>
    ): ExpenseSummary {
        fun bucketFor(key: String, labelEn: String, labelTa: String, rows: List<ExpenseEntity>): ExpenseFundingBucket {
            val charged = rows.filter { it.amount > 0.0 }.fold(BigDecimal.ZERO) { acc, e -> acc.add(BigDecimal.valueOf(e.amount)) }
            val refunded = rows.filter { it.amount < 0.0 }.fold(BigDecimal.ZERO) { acc, e -> acc.subtract(BigDecimal.valueOf(e.amount)) }
            val net = charged.subtract(refunded)
            return ExpenseFundingBucket(
                fundingKey = key,
                labelEn = labelEn,
                labelTa = labelTa,
                count = rows.size,
                grossCharged = roundMoney(charged.toDouble()),
                refunds = roundMoney(refunded.toDouble()),
                netAmount = roundMoney(net.toDouble())
            )
        }

        val groupedByFunding = expenses.groupBy { ExpenseAnalytics.fundingKey(it) }
        val biz = bucketFor("BUSINESS", "Business Paid", "வணிகச் செலவு", groupedByFunding["BUSINESS"].orEmpty())
        val personal = bucketFor("PERSONAL", "Partner Personal (I Paid)", "பங்குதாரர் நேரடிச் செலவு", groupedByFunding["PERSONAL"].orEmpty())
        val loan = bucketFor("EXTERNAL_LOAN", "Loan Funded", "கடன் வழிச் செலவு", groupedByFunding["EXTERNAL_LOAN"].orEmpty())
        val unknown = bucketFor("UNKNOWN", "Funding Unspecified", "நிதி மூலம் குறிப்பிடப்படாதது", groupedByFunding["UNKNOWN"].orEmpty())
        val combined = bucketFor("COMBINED", "Total Operating Expenses", "மொத்த இயக்கச் செலவுகள்", expenses)

        val categories = expenses
            .groupBy { ExpenseCategories.key(it.expenseType).ifBlank { "unknown-category" } }
            .map { (catKey, rows) ->
                val charged = rows.filter { it.amount > 0.0 }.fold(BigDecimal.ZERO) { acc, e -> acc.add(BigDecimal.valueOf(e.amount)) }
                val refunded = rows.filter { it.amount < 0.0 }.fold(BigDecimal.ZERO) { acc, e -> acc.subtract(BigDecimal.valueOf(e.amount)) }
                val net = charged.subtract(refunded)
                ExpenseCategoryRow(
                    key = catKey,
                    categoryName = rows.first().expenseType.ifBlank { "Other" },
                    count = rows.size,
                    grossCharged = roundMoney(charged.toDouble()),
                    refunds = roundMoney(refunded.toDouble()),
                    netAmount = roundMoney(net.toDouble())
                )
            }
            .sortedWith(compareByDescending<ExpenseCategoryRow> { it.netAmount }.thenBy { it.key })

        val schedule = expenses.map { e ->
            val fk = ExpenseAnalytics.fundingKey(e)
            ExpenseScheduleRow(
                expenseId = e.id,
                dateTimestamp = e.dateTimestamp,
                expenseType = e.expenseType,
                fundingKey = fk,
                paidBy = e.paidBy,
                paidByUid = e.paidByUid,
                paidByName = partnerLookup[e.paidByUid] ?: e.paidByPartner.ifBlank { e.addedByPartner },
                tractorLabel = e.tractorLabel,
                amount = roundMoney(e.amount),
                isRefund = e.amount < 0.0,
                description = e.description
            )
        }

        return ExpenseSummary(
            expenseCount = expenses.size,
            businessPaid = biz,
            personallyFundedIPaid = personal,
            loanFunded = loan,
            unknownFunding = unknown,
            combinedOperating = combined,
            byCategory = categories,
            schedule = schedule
        )
    }

    private fun buildPartnerSummaryProjection(
        workspaceId: String,
        input: ReportingSnapshotInput,
        partitioned: PartitionedData,
        periodRange: ReportPeriodRange,
        periodCollections: Double,
        periodOperatingExpenses: Double,
        datedWorkJobsInPeriod: List<JobEntryEntity>,
        datedExpensesInPeriod: List<ExpenseEntity>,
        datedWithdrawalsInPeriod: List<WithdrawalEntity>,
        openingCashStatus: CashBalanceStatus,
        closingCashStatus: CashBalanceStatus,
        unverifiedReasons: List<UnverifiedCashReason>,
        partnerLookup: Map<String, String>
    ): PartnerSummaryProjection {
        val periodDistributableProfit = roundNonNegativeMoney(periodCollections - periodOperatingExpenses)

        // Cumulative all-time Withdrawal entitlement remains strictly invariant to reporting date filters,
        // preserving exact existing operational formulas (Policy Answer 2 + Acceptance Test #3).
        val cumulativeWithdrawalStatuses = FinancialCalculationEngine.calculatePartnerShareAndInvestment(
            jobs = partitioned.confirmedJobs,
            expenses = partitioned.confirmedExpenses,
            withdrawals = partitioned.confirmedWithdrawals,
            partners = input.partners.filter { it.workspaceId == workspaceId },
            workspaceMembers = input.workspaceMembers.filter { it.workspaceId == workspaceId },
            profitShareAllocations = input.profitShareAllocations,
            profitShareAllocationDetails = input.profitShareAllocationDetails,
            scope = FinancialScope(mode = FinancialScopeMode.OVERALL, workspaceId = workspaceId),
            businessName = input.businessName
        )

        val confirmedOverallCash = if (closingCashStatus is CashBalanceStatus.Verified && periodRange.isOverall) {
            closingCashStatus.amount
        } else {
            val baseCash = FinancialCalculationEngine.cashAvailableWithStage3(
                payments = partitioned.confirmedPayments,
                expenses = partitioned.confirmedExpenses,
                withdrawals = partitioned.confirmedWithdrawals,
                scope = FinancialScope(mode = FinancialScopeMode.OVERALL, workspaceId = workspaceId),
                jobs = partitioned.confirmedJobs,
                externalLoans = partitioned.confirmedLoans,
                externalLoanRepayments = partitioned.confirmedLoanRepayments,
                settlementRepayments = partitioned.confirmedSettlementRepayments
            )
            val adj = roundMoney(partitioned.confirmedCashEdits.sumOf { it.deltaPaise } / 100.0)
            roundMoney(baseCash + adj)
        }

        val cumulativeBorrowingOverview = PartnerBorrowingCalculator.calculate(
            confirmedCash = confirmedOverallCash,
            reservedCash = input.reservedCash,
            statuses = cumulativeWithdrawalStatuses,
            obligations = input.settlementObligations.filter { it.workspaceId == workspaceId },
            borrowingRequests = input.borrowingRequests.filter { it.workspaceId == workspaceId }
        )

        // Discover active Owner/Partner share recipients plus former partners with historical activity
        val membersByUid = input.workspaceMembers
            .filter { it.uid.isNotBlank() && it.workspaceId == workspaceId && RoleUtils.normalizeRole(it.role) in setOf(RoleUtils.ROLE_OWNER, RoleUtils.ROLE_PARTNER) }
            .distinctBy { it.uid }
            .associateBy { it.uid }

        val activeShareUids = membersByUid.values
            .filter { it.status.equals("active", ignoreCase = true) }
            .map { it.uid }
            .filter { uid ->
                val name = partnerLookup[uid].orEmpty()
                input.businessName.isBlank() || !name.equals(input.businessName.trim(), ignoreCase = true)
            }
            .sorted()

        val hasCustomAlloc = input.profitShareAllocations.isNotEmpty() && input.profitShareAllocations.values.sum() == 100
        val equalAlloc = isEqualShareAllocation(activeShareUids.toSet(), input.profitShareAllocations)
        val periodShares: Map<String, Double> = when {
            activeShareUids.isEmpty() -> emptyMap()
            hasCustomAlloc && !equalAlloc -> {
                val weights = activeShareUids.associateWith { maxOf(0, input.profitShareAllocations[it] ?: 0) }
                if (weights.values.sum() == 100) percentageMoneyShares(periodDistributableProfit, weights)
                else activeShareUids.associateWith { uid -> roundMoney(periodDistributableProfit * (weights[uid] ?: 0) / 100.0) }
            }
            else -> equalMoneyShares(periodDistributableProfit, activeShareUids)
        }

        val participantUids = linkedSetOf<String>().apply {
            addAll(activeShareUids)
            datedWorkJobsInPeriod.map(::attributedPartnerUid).filter { it.isNotBlank() }.forEach(::add)
            datedExpensesInPeriod.filter { it.paidBy.equals("I Paid", true) }.map { it.paidByUid }.filter { it.isNotBlank() }.forEach(::add)
            datedWithdrawalsInPeriod.map { it.targetPartnerUid }.filter { it.isNotBlank() }.forEach(::add)
            cumulativeWithdrawalStatuses.map { it.partnerUid }.filter { it.isNotBlank() }.forEach(::add)
        }

        // Compute cumulative prior entitlement if opening cash is verified & not OVERALL
        val priorDistributable = if (openingCashStatus is CashBalanceStatus.Verified && !periodRange.isOverall) {
            val priorReceipts = partitioned.confirmedPayments.filter {
                it.status.equals("ACTIVE", true) && periodRange.isStrictlyBefore(it.collectedAt)
            }.sumOf { it.amount }
            val priorOpExp = partitioned.confirmedExpenses.filter {
                periodRange.isStrictlyBefore(it.dateTimestamp)
            }.sumOf { it.amount }
            roundNonNegativeMoney(priorReceipts - priorOpExp)
        } else {
            0.0
        }

        val priorShares: Map<String, Double> = when {
            openingCashStatus !is CashBalanceStatus.Verified || periodRange.isOverall -> emptyMap()
            activeShareUids.isEmpty() -> emptyMap()
            hasCustomAlloc && !equalAlloc -> {
                val weights = activeShareUids.associateWith { maxOf(0, input.profitShareAllocations[it] ?: 0) }
                if (weights.values.sum() == 100) percentageMoneyShares(priorDistributable, weights)
                else activeShareUids.associateWith { uid -> roundMoney(priorDistributable * (weights[uid] ?: 0) / 100.0) }
            }
            else -> equalMoneyShares(priorDistributable, activeShareUids)
        }

        val cumulativeByUid = cumulativeWithdrawalStatuses.associateBy { it.partnerUid }
        val accountRows = participantUids.map { uid ->
            val member = membersByUid[uid]
            val role = member?.role?.let {
                if (RoleUtils.normalizeRole(it) == RoleUtils.ROLE_OWNER) "Owner" else "Partner"
            } ?: cumulativeByUid[uid]?.role ?: "Partner"
            val isFormer = member?.status?.equals("removed", ignoreCase = true) == true
            val pct = when {
                uid !in activeShareUids -> 0.0
                hasCustomAlloc && !equalAlloc -> (input.profitShareAllocations[uid] ?: 0).toDouble()
                else -> 100.0 / activeShareUids.size
            }

            val periodEarnedShare = roundMoney(periodShares[uid] ?: 0.0)
            val periodInv = roundMoney(
                datedExpensesInPeriod.filter {
                    it.paidBy.equals("I Paid", ignoreCase = true) && it.paidByUid == uid
                }.sumOf { it.amount }.coerceAtLeast(0.0)
            )
            val pWth = datedWithdrawalsInPeriod.filter { it.targetPartnerUid == uid }
            var takenShare = 0.0
            var takenInv = 0.0
            var takenPersonal = 0.0
            pWth.forEach { w ->
                val cat = w.category.trim().lowercase()
                when {
                    cat.contains("borrow") -> Unit
                    cat == "share & investment" || cat == "share and investment" || cat.contains("share & investment") -> {
                        val sp = Math.ceil(w.amount / 2.0)
                        takenShare += sp
                        takenInv += (w.amount - sp)
                    }
                    cat.contains("share") || cat.contains("withdrawal") -> takenShare += w.amount
                    cat.contains("investment") || cat.contains("reimburse") -> takenInv += w.amount
                    cat.contains("personal use") || cat.contains("advance") -> takenPersonal += w.amount
                    else -> takenShare += w.amount
                }
            }
            val totalPeriodWithdrawals = roundMoney(takenShare + takenInv + takenPersonal)
            val periodNetChange = roundMoney(periodEarnedShare + periodInv - totalPeriodWithdrawals)

            val openingEntitlement: CashBalanceStatus
            val closingEntitlement: CashBalanceStatus
            if (openingCashStatus is CashBalanceStatus.Verified) {
                val priorNet = if (periodRange.isOverall) {
                    0.0
                } else {
                    val pShare = priorShares[uid] ?: 0.0
                    val pInv = partitioned.confirmedExpenses.filter {
                        it.paidBy.equals("I Paid", true) && it.paidByUid == uid && periodRange.isStrictlyBefore(it.dateTimestamp)
                    }.sumOf { it.amount }
                    val pWd = partitioned.confirmedWithdrawals.filter {
                        it.targetPartnerUid == uid && periodRange.isStrictlyBefore(it.timestamp) && !it.category.contains("borrow", true)
                    }.sumOf { it.amount }
                    roundMoney(pShare + pInv - pWd)
                }
                openingEntitlement = CashBalanceStatus.Verified(priorNet)
                closingEntitlement = if (closingCashStatus is CashBalanceStatus.Verified) {
                    CashBalanceStatus.Verified(roundMoney(priorNet + periodNetChange))
                } else {
                    CashBalanceStatus.Unverified(unverifiedReasons)
                }
            } else {
                val r = unverifiedReasons.ifEmpty { listOf(UnverifiedCashReason.UNKNOWN_OPENING_BALANCE) }
                openingEntitlement = CashBalanceStatus.Unverified(r)
                closingEntitlement = CashBalanceStatus.Unverified(r)
            }

            val liveCum = cumulativeByUid[uid]?.totalToGet ?: 0.0
            val withdrawableRef = cumulativeBorrowingOverview.partnerSummaries[uid]?.withdrawableEntitlement
                ?: liveCum
            val cappedWithdrawable = minOf(withdrawableRef, cumulativeBorrowingOverview.unreservedCash.coerceAtLeast(0.0))

            PartnerAccountStatementRow(
                partnerUid = uid,
                partnerName = partnerLookup[uid] ?: cumulativeByUid[uid]?.partnerName ?: "Member details unavailable",
                role = role,
                isFormerMember = isFormer,
                profitSharePercentage = pct,
                openingEntitlement = openingEntitlement,
                periodEarnedProfitShare = periodEarnedShare,
                periodPersonalInvestmentsIPaid = periodInv,
                periodShareWithdrawals = roundMoney(takenShare),
                periodInvestmentWithdrawals = roundMoney(takenInv),
                periodPersonalUseAdvances = roundMoney(takenPersonal),
                periodTotalWithdrawals = totalPeriodWithdrawals,
                periodAdjustments = 0.0,
                periodNetEntitlementChange = periodNetChange,
                closingEntitlement = closingEntitlement,
                cumulativeLiveEntitlement = roundMoney(liveCum),
                withdrawableCashReference = roundNonNegativeMoney(cappedWithdrawable),
                periodAttributedWorkBilled = roundMoney(
                    datedWorkJobsInPeriod.filter { attributedPartnerUid(it) == uid }.sumOf(::effectiveJobBilled)
                )
            )
        }

        return PartnerSummaryProjection(
            periodDistributableProfit = periodDistributableProfit,
            periodAccounts = accountRows,
            cumulativeWithdrawalStatuses = cumulativeWithdrawalStatuses,
            cumulativeBorrowingOverview = cumulativeBorrowingOverview
        )
    }

    private fun reconciledLegacyJobs(
        payments: List<PaymentEntity>,
        jobs: List<JobEntryEntity>,
        parsedByPaymentId: Map<Long, ParsedAllocation>
    ): List<JobEntryEntity> {
        val represented = mutableMapOf<Long, Double>()
        val ambiguousCustomerIds = mutableSetOf<Long>()
        payments.forEach { payment ->
            val parsed = parsedByPaymentId[payment.id] ?: parsePaymentAllocations(payment)
            if (parsed.isAmbiguous || parsed.jobIds.isEmpty()) {
                if (payment.customerId > 0L) ambiguousCustomerIds.add(payment.customerId)
            } else if (payment.status.equals("ACTIVE", ignoreCase = true)) {
                parsed.jobIds.forEach { (jobId, amt) ->
                    represented[jobId] = (represented[jobId] ?: 0.0) + amt
                }
            }
        }
        return jobs.filter { it.amountReceived > 0.0 }.mapNotNull { job ->
            if (job.customerId in ambiguousCustomerIds) null
            else (job.amountReceived - (represented[job.id] ?: 0.0))
                .takeIf { it > 0.000001 }
                ?.let { job.copy(amountReceived = it) }
        }
    }

    private val objectRegex = Regex("""\{([^{}]*)\}""")
    private val jobIdFieldRegex = Regex(""""jobId"\s*:\s*"?(-?\d+)"?""")
    private val amountFieldRegex = Regex(""""amount"\s*:\s*"?(-?\d+(?:\.\d+)?)"?""")

    private fun parsePaymentAllocations(payment: PaymentEntity): ParsedAllocation {
        val raw = payment.allocationsJson.trim()
        if (raw.isBlank() || raw == "[]") {
            return if (payment.jobEntryId > 0L) {
                ParsedAllocation(listOf(payment.jobEntryId to payment.amount), isAmbiguous = false)
            } else {
                ParsedAllocation(emptyList(), isAmbiguous = false)
            }
        }
        return runCatching {
            require(raw.startsWith("[") && raw.endsWith("]"))
            val body = raw.substring(1, raw.length - 1).trim()
            if (body.isEmpty()) {
                return@runCatching if (payment.jobEntryId > 0L) {
                    ParsedAllocation(listOf(payment.jobEntryId to payment.amount), isAmbiguous = false)
                } else {
                    ParsedAllocation(emptyList(), isAmbiguous = false)
                }
            }
            val matches = objectRegex.findAll(body).toList()
            require(matches.isNotEmpty())
            val reconstructed = matches.joinToString(",") { it.value }
            val normalizedBody = body.replace(Regex("""\s+"""), "")
            require(reconstructed.replace(Regex("""\s+"""), "") == normalizedBody)

            val rows = matches.map { match ->
                val obj = match.groupValues[1]
                val jobIdMatch = jobIdFieldRegex.find(obj) ?: error("Missing jobId")
                val amtMatch = amountFieldRegex.find(obj) ?: error("Missing amount")
                val jobId = jobIdMatch.groupValues[1].toLong()
                val amount = BigDecimal(amtMatch.groupValues[1])
                require(jobId > 0L && amount > BigDecimal.ZERO)
                jobId to amount
            }
            require(rows.map { it.first }.distinct().size == rows.size)
            val sumDiff = (rows.fold(BigDecimal.ZERO) { s, r -> s + r.second } - BigDecimal.valueOf(payment.amount)).abs()
            require(sumDiff <= BigDecimal("0.000001"))
            require(payment.jobEntryId <= 0L || rows.any { it.first == payment.jobEntryId })
            ParsedAllocation(rows.map { it.first to it.second.toDouble() }, isAmbiguous = false)
        }.getOrElse {
            ParsedAllocation(emptyList(), isAmbiguous = true)
        }
    }

    private fun paidPerJobMap(payments: List<PaymentEntity>): Map<Long, Double> {
        val acc = mutableMapOf<Long, BigDecimal>()
        payments.forEach { p ->
            val parsed = parsePaymentAllocations(p)
            if (!parsed.isAmbiguous) {
                parsed.jobIds.forEach { (jobId, amt) ->
                    acc[jobId] = (acc[jobId] ?: BigDecimal.ZERO).add(BigDecimal.valueOf(safeMoney(amt)))
                }
            }
        }
        return acc.mapValues { (_, v) -> roundMoney(v.toDouble()) }
    }

    private fun stage3CashDeltaForRange(
        range: ReportPeriodRange,
        loans: List<ExternalLoanEntity>,
        repayments: List<ExternalLoanRepaymentEntity>,
        settlements: List<SettlementRepaymentEntity>
    ): Double {
        val loanCashIn = loans.filter {
            it.destination == "BUSINESS_CASH" && range.contains(if (it.loanDateMillis > 0L) it.loanDateMillis else it.createdAt)
        }.sumOf { it.principalAmount }
        val loanRepaidCashOut = repayments.filter {
            it.source == "BUSINESS_CASH" && range.contains(if (it.repaidAt > 0L) it.repaidAt else it.createdAt)
        }.sumOf { it.totalPaid }
        val settlementCashIn = settlements.filter {
            it.status == "CONFIRMED" && it.mode in setOf("INTO_BUSINESS", "INTO_BUSINESS_FOR_PARTNER") &&
                range.contains(if (it.confirmedAt > 0L) it.confirmedAt else it.paidAt)
        }.sumOf { it.amount }
        return roundMoney(loanCashIn - loanRepaidCashOut + settlementCashIn)
    }

    private fun stage3CashDeltaBefore(
        periodRange: ReportPeriodRange,
        loans: List<ExternalLoanEntity>,
        repayments: List<ExternalLoanRepaymentEntity>,
        settlements: List<SettlementRepaymentEntity>
    ): Double {
        val loanCashIn = loans.filter {
            it.destination == "BUSINESS_CASH" && periodRange.isStrictlyBefore(if (it.loanDateMillis > 0L) it.loanDateMillis else it.createdAt)
        }.sumOf { it.principalAmount }
        val loanRepaidCashOut = repayments.filter {
            it.source == "BUSINESS_CASH" && periodRange.isStrictlyBefore(if (it.repaidAt > 0L) it.repaidAt else it.createdAt)
        }.sumOf { it.totalPaid }
        val settlementCashIn = settlements.filter {
            it.status == "CONFIRMED" && it.mode in setOf("INTO_BUSINESS", "INTO_BUSINESS_FOR_PARTNER") &&
                periodRange.isStrictlyBefore(if (it.confirmedAt > 0L) it.confirmedAt else it.paidAt)
        }.sumOf { it.amount }
        return roundMoney(loanCashIn - loanRepaidCashOut + settlementCashIn)
    }

    private fun buildPartnerNameMap(workspaceId: String, input: ReportingSnapshotInput): Map<String, String> {
        val map = linkedMapOf<String, String>()
        // Partners local table fallback first (lowest priority)
        input.partners.filter { it.workspaceId == workspaceId && it.firebaseUid.isNotBlank() }.forEach { p ->
            val clean = p.name.trim()
            if (clean.isNotBlank()) map[p.firebaseUid] = clean
        }
        // Allocation metadata fallback
        input.profitShareAllocationDetails.forEach { (uid, detail) ->
            val clean = detail.displayName.trim()
            if (uid.isNotBlank() && clean.isNotBlank()) map[uid] = clean
        }
        // Removed members before active members so active displayName always wins
        input.workspaceMembers.filter { it.workspaceId == workspaceId && it.uid.isNotBlank() && !it.status.equals("active", true) }
            .forEach { m ->
                val clean = m.displayName?.trim().orEmpty().ifBlank { m.email?.trim().orEmpty() }
                if (clean.isNotBlank()) map[m.uid] = clean
            }
        input.workspaceMembers.filter { it.workspaceId == workspaceId && it.uid.isNotBlank() && it.status.equals("active", true) }
            .forEach { m ->
                val clean = m.displayName?.trim().orEmpty().ifBlank { m.email?.trim().orEmpty() }
                if (clean.isNotBlank()) map[m.uid] = clean
            }
        return map
    }

    private fun buildCriteriaNotes(
        isTamil: Boolean,
        periodRange: ReportPeriodRange,
        disclosure: DataCompletenessDisclosure
    ): List<String> = buildList {
        add(
            if (isTamil) "நேர மண்டலம்: இந்திய நேரப்படி (IST / Asia/Kolkata)"
            else "Timezone: IST (Asia/Kolkata)"
        )
        add(
            if (isTamil) "காலம்: ${periodRange.label(true)}"
            else "Period: ${periodRange.label(false)}"
        )
        add(
            if (isTamil) "வேலை வருமானம் வேலை தேதியின் அடிப்படையிலும், வசூல் வசூலித்த தேதியின் அடிப்படையிலும் கணக்கிடப்படுகிறது."
            else "Work Billed is grouped by actual work date; Collections are grouped by actual collection date."
        )
        add(
            if (isTamil) "பங்குதாரர் நேரடிச் செலவுகள் (I Paid) இயக்க இலாபத்தைக் குறைக்கும்; வணிக ரொக்கத்தை நேரடியாகக் குறைக்காது."
            else "Personally funded (I Paid) expenses reduce Total Operating Net without directly reducing Business Cash."
        )
        if (disclosure.nonCashBankLimitationNotice) {
            add(
                if (isTamil) "வங்கி/UPI வரவுகள் கால வரவாக மட்டும் காட்டப்படும்; வங்கி இருப்பு மறுகட்டமைக்கப்படவில்லை."
                else "Non-cash (UPI/Bank/Cheque) receipts represent period collections; bank closing balance is not reconstructed."
            )
        }
        addAll(disclosure.notices(isTamil))
    }

    private fun emptyStatement(
        input: ReportingSnapshotInput,
        periodRange: ReportPeriodRange,
        filterCriteria: ReportFilterCriteria,
        nowMillis: Long
    ): MonthlyBusinessStatementSnapshot = MonthlyBusinessStatementSnapshot(
        metadata = ReportMetadata(
            workspaceId = input.workspaceId,
            businessName = input.businessName,
            currency = input.currency,
            isTamil = input.isTamil,
            period = periodRange,
            generatedAtMillis = nowMillis,
            activeFilters = filterCriteria
        ),
        workSummary = WorkBilledSummary(),
        collectionSummary = CollectionSummary(),
        expenseSummary = ExpenseSummary(),
        profitability = OperatingProfitSummary(),
        cashReconciliation = CashReconciliationSummary(
            openingCashBalance = CashBalanceStatus.Unverified(listOf(UnverifiedCashReason.UNKNOWN_OPENING_BALANCE)),
            verifiedCashInflows = 0.0,
            verifiedBusinessCashOutflows = 0.0,
            verifiedWithdrawalsOutflows = 0.0,
            verifiedCashAdjustments = 0.0,
            verifiedStage3CashDelta = 0.0,
            verifiedNetCashMovement = 0.0,
            closingCashBalance = CashBalanceStatus.Unverified(listOf(UnverifiedCashReason.UNKNOWN_OPENING_BALANCE)),
            nonCashCollectionsInPeriod = 0.0,
            pendingCashAdjustmentsExcluded = 0.0,
            adjustmentsCount = 0
        ),
        withdrawalSummary = WithdrawalSummary(),
        partnerSummary = PartnerSummaryProjection(
            periodDistributableProfit = 0.0,
            periodAccounts = emptyList(),
            cumulativeWithdrawalStatuses = emptyList(),
            cumulativeBorrowingOverview = PartnerBorrowingCalculator.calculate(0.0, 0.0, emptyList(), emptyList())
        ),
        receivablesSummary = CustomerReceivablesSummary(),
        disclosure = DataCompletenessDisclosure(unverifiedReasons = listOf(UnverifiedCashReason.UNKNOWN_OPENING_BALANCE))
    )

    private fun attributedPartnerUid(job: JobEntryEntity): String =
        job.financialAttributionUid.ifBlank { job.entryForUid }

    private fun collectorUid(payment: PaymentEntity): String =
        payment.collectorUid.ifBlank { payment.collectedByUid }

    private fun effectiveJobBilled(job: JobEntryEntity): Double =
        FinancialCalculationEngine.roundNonNegativeMoney(
            if (job.totalAmount > 0.0) job.totalAmount else (job.amountReceived + job.pendingAmount)
        )

    private fun safeMoney(value: Double): Double = if (value.isFinite()) value else 0.0

    private fun roundMoney(value: Double): Double = FinancialCalculationEngine.roundMoney(value)

    private fun roundNonNegativeMoney(value: Double): Double = FinancialCalculationEngine.roundNonNegativeMoney(value)
}
