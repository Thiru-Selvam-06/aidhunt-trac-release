package com.example

import com.example.data.auth.AuthorizationManager
import com.example.data.entity.CustomerEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.ExternalLoanEntity
import com.example.data.entity.ExternalLoanRepaymentEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.PendingOperationEntity
import com.example.data.entity.SettlementRepaymentEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.BalanceDisplayState
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.WorkspaceMember
import com.example.data.reporting.CashBalanceStatus
import com.example.data.reporting.OpeningBalanceBasis
import com.example.data.reporting.ReportPeriodMode
import com.example.data.reporting.ReportPeriodSpec
import com.example.data.reporting.ReportTimeZone
import com.example.data.reporting.ReportingProjectionEngine
import com.example.data.reporting.ReportingSnapshotInput
import com.example.data.reporting.UnverifiedCashReason
import com.example.ui.screens.report.BalanceSheetTabMode
import com.example.ui.screens.report.ReceiptPeriodReport
import com.example.ui.util.FinancialCalculationEngine
import com.example.ui.util.FinancialScope
import com.example.ui.util.FinancialScopeMode
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.ReportPeriod
import com.example.ui.util.reportDateMatches
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.util.TimeZone

class ReportingProjectionEnginePhase1Test {
    private val originalTz: TimeZone = TimeZone.getDefault()
    private val ws = "ws_synth_phase1"

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(originalTz)
    }

    private fun at(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private val members = listOf(
        WorkspaceMember(uid = "owner_1", workspaceId = ws, role = "owner", status = "active", displayName = "Thiru Owner"),
        WorkspaceMember(uid = "partner_1", workspaceId = ws, role = "partner", status = "active", displayName = "Karthik Partner")
    )
    private val allocations = mapOf("owner_1" to 60, "partner_1" to 40)

    private fun job(
        id: Long,
        workAt: Long,
        billed: Double,
        paid: Double = 0.0,
        customerId: Long = 100L,
        attrUid: String = "owner_1",
        isSynced: Boolean = true,
        notes: String = ""
    ) = JobEntryEntity(
        id = id,
        workspaceId = ws,
        customerId = customerId,
        customerName = "Customer $customerId",
        operatorName = "Driver",
        tractorLabel = "Mahindra 575",
        workType = "Rotavator",
        startTimeMillis = workAt,
        endTimeMillis = workAt + 3_600_000L,
        durationMinutes = 60L,
        totalAmount = billed,
        amountReceived = paid,
        pendingAmount = (billed - paid).coerceAtLeast(0.0),
        addedByPartner = "Thiru Owner",
        createdAt = workAt,
        createdByUid = "owner_1",
        entryForUid = attrUid,
        financialAttributionUid = attrUid,
        isSynced = isSynced,
        notes = notes
    )

    private fun payment(
        id: Long,
        collectedAt: Long,
        amount: Double,
        jobId: Long = 1L,
        customerId: Long = 100L,
        method: String = "Cash",
        status: String = "ACTIVE",
        isSynced: Boolean = true
    ) = PaymentEntity(
        id = id,
        workspaceId = ws,
        jobEntryId = jobId,
        customerId = customerId,
        customerName = "Customer $customerId",
        tractorLabel = "Mahindra 575",
        amount = amount,
        paymentMethod = method,
        collectedByUid = "owner_1",
        collectedByName = "Thiru Owner",
        collectedByRole = "Owner",
        collectedAt = collectedAt,
        status = status,
        isSynced = isSynced,
        createdAt = collectedAt
    )

    private fun expense(
        id: Long,
        dateAt: Long,
        amount: Double,
        paidBy: String = "Business Paid",
        paidByUid: String = "owner_1",
        fundingSource: String = "",
        externalLoanId: Long = 0L,
        isSynced: Boolean = true
    ) = ExpenseEntity(
        id = id,
        workspaceId = ws,
        expenseType = "Diesel",
        amount = amount,
        tractorLabel = "Mahindra 575",
        addedByPartner = "Thiru Owner",
        dateTimestamp = dateAt,
        createdAt = dateAt,
        paidBy = paidBy,
        paidByUid = paidByUid,
        fundingSource = fundingSource,
        externalLoanId = externalLoanId,
        isSynced = isSynced
    )

    private fun withdrawal(
        id: Long,
        at: Long,
        targetUid: String,
        amount: Double,
        category: String = "Share",
        isSynced: Boolean = true
    ) = WithdrawalEntity(
        id = id,
        workspaceId = ws,
        partnerId = 1L,
        partnerName = if (targetUid == "owner_1") "Thiru Owner" else "Karthik Partner",
        amount = amount,
        category = category,
        timestamp = at,
        createdAt = at,
        targetPartnerUid = targetUid,
        isSynced = isSynced
    )

    @Test
    fun test1_novemberJobPaidInDecemberAppearsInNovemberBillingAndDecemberCollections() {
        val novWork = at("2026-11-28T06:00:00Z") // 28 Nov 11:30 IST
        val decPay = at("2026-12-03T06:00:00Z")  // 03 Dec 11:30 IST
        val input = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = "TRAC Synthetic",
            jobs = listOf(job(id = 1L, workAt = novWork, billed = 10_000.0, paid = 10_000.0)),
            payments = listOf(payment(id = 10L, collectedAt = decPay, amount = 10_000.0, jobId = 1L, method = "Cash")),
            workspaceMembers = members,
            profitShareAllocations = allocations,
            openingBalanceBasis = OpeningBalanceBasis.VerifiedBaseline(0.0)
        )

        val novReport = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = input,
            periodSpec = ReportPeriodSpec.forMonth(2026, 11)
        )
        assertEquals(1, novReport.workSummary.jobCount)
        assertEquals(10_000.0, novReport.workSummary.totalWorkBilled, 0.0)
        assertEquals(10_000.0, novReport.workSummary.unpaidOnPeriodWorkAsOfPeriodEnd, 0.0)
        assertEquals(0, novReport.collectionSummary.receiptCount)
        assertEquals(0.0, novReport.collectionSummary.datedTotalCollected, 0.0)
        assertEquals(0.0, novReport.cashReconciliation.verifiedCashInflows, 0.0)

        val decReport = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = input,
            periodSpec = ReportPeriodSpec.forMonth(2026, 12)
        )
        assertEquals(0, decReport.workSummary.jobCount)
        assertEquals(0.0, decReport.workSummary.totalWorkBilled, 0.0)
        assertEquals(1, decReport.collectionSummary.receiptCount)
        assertEquals(10_000.0, decReport.collectionSummary.datedTotalCollected, 0.0)
        assertEquals(0.0, decReport.collectionSummary.collectedForCurrentPeriodWork, 0.0)
        assertEquals(10_000.0, decReport.collectionSummary.collectedForPriorPeriodDues, 0.0)
        assertEquals(10_000.0, decReport.cashReconciliation.verifiedCashInflows, 0.0)
    }

    @Test
    fun test2_personallyFundedExpenseReducesOperatingProfitWithoutReducingBusinessCash() {
        val novDate = at("2026-11-12T06:00:00Z")
        val input = ReportingSnapshotInput(
            workspaceId = ws,
            jobs = listOf(job(id = 1L, workAt = novDate, billed = 10_000.0, paid = 10_000.0)),
            payments = listOf(payment(id = 1L, collectedAt = novDate, amount = 10_000.0, jobId = 1L, method = "Cash")),
            expenses = listOf(
                expense(id = 1L, dateAt = novDate, amount = 2_000.0, paidBy = "Business Paid", paidByUid = "owner_1"),
                expense(id = 2L, dateAt = novDate, amount = 1_500.0, paidBy = "I Paid", paidByUid = "partner_1")
            ),
            workspaceMembers = members,
            profitShareAllocations = allocations,
            openingBalanceBasis = OpeningBalanceBasis.VerifiedBaseline(5_000.0)
        )

        val statement = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = input,
            periodSpec = ReportPeriodSpec.forMonth(2026, 11)
        )

        assertEquals(2_000.0, statement.expenseSummary.businessPaid.netAmount, 0.0)
        assertEquals(1_500.0, statement.expenseSummary.personallyFundedIPaid.netAmount, 0.0)
        assertEquals(3_500.0, statement.expenseSummary.combinedOperating.netAmount, 0.0)

        // Cash-Only Net = 10,000 - 2,000 = 8,000 (I Paid never directly deducts cash)
        assertEquals(8_000.0, statement.profitability.cashOnlyNet, 0.0)
        assertEquals(8_000.0, statement.cashReconciliation.verifiedNetCashMovement, 0.0)
        assertEquals(13_000.0, (statement.cashReconciliation.closingCashBalance as CashBalanceStatus.Verified).amount, 0.0)

        // Total Operating Profit = 10,000 - 3,500 = 6,500 (I Paid reduces operating profit)
        assertEquals(6_500.0, statement.profitability.totalOperatingNet, 0.0)

        val partnerRow = statement.partnerSummary.periodAccounts.single { it.partnerUid == "partner_1" }
        assertEquals(1_500.0, partnerRow.periodPersonalInvestmentsIPaid, 0.0)

        // Reimbursement withdrawal reduces cash & entitlement without inflating Operating Expenses
        val afterReimburse = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = input.copy(withdrawals = listOf(withdrawal(1L, novDate + 3600_000L, "partner_1", 1_500.0, category = "Investment"))),
            periodSpec = ReportPeriodSpec.forMonth(2026, 11)
        )
        assertEquals(3_500.0, afterReimburse.profitability.totalOperatingExpensesNet, 0.0)
        assertEquals(6_500.0, afterReimburse.profitability.totalOperatingNet, 0.0)
        assertEquals(6_500.0, afterReimburse.cashReconciliation.verifiedNetCashMovement, 0.0)
        assertEquals(11_500.0, (afterReimburse.cashReconciliation.closingCashBalance as CashBalanceStatus.Verified).amount, 0.0)
    }

    @Test
    fun test3_changingReportingMonthNeverChangesPartnerCumulativeWithdrawalEligibility() {
        val nov = at("2026-11-10T06:00:00Z")
        val dec = at("2026-12-10T06:00:00Z")
        val input = ReportingSnapshotInput(
            workspaceId = ws,
            jobs = listOf(
                job(id = 1L, workAt = nov, billed = 10_000.0, paid = 10_000.0),
                job(id = 2L, workAt = dec, billed = 5_000.0, paid = 5_000.0)
            ),
            payments = listOf(
                payment(id = 1L, collectedAt = nov, amount = 10_000.0, jobId = 1L),
                payment(id = 2L, collectedAt = dec, amount = 5_000.0, jobId = 2L)
            ),
            expenses = listOf(
                expense(id = 1L, dateAt = nov, amount = 2_000.0, paidBy = "Business Paid"),
                expense(id = 2L, dateAt = dec, amount = 1_000.0, paidBy = "I Paid", paidByUid = "partner_1")
            ),
            withdrawals = listOf(
                withdrawal(id = 1L, at = nov + 3_600_000L, targetUid = "partner_1", amount = 1_000.0, category = "Share")
            ),
            workspaceMembers = members,
            profitShareAllocations = allocations,
            openingBalanceBasis = OpeningBalanceBasis.VerifiedBaseline(0.0)
        )

        val operationalCumulative = FinancialCalculationEngine.calculatePartnerShareAndInvestment(
            jobs = input.jobs,
            expenses = input.expenses,
            withdrawals = input.withdrawals,
            workspaceMembers = members,
            profitShareAllocations = allocations,
            scope = FinancialScope(mode = FinancialScopeMode.OVERALL, workspaceId = ws)
        ).associateBy { it.partnerUid }

        val novStatement = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forMonth(2026, 11))
        val decStatement = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forMonth(2026, 12))
        val overallStatement = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.overall())

        // Period distributable profit differs cleanly between Nov (8,000) and Dec (4,000)
        assertEquals(8_000.0, novStatement.partnerSummary.periodDistributableProfit, 0.0)
        assertEquals(4_000.0, decStatement.partnerSummary.periodDistributableProfit, 0.0)
        assertEquals(3_200.0, novStatement.partnerSummary.periodAccounts.single { it.partnerUid == "partner_1" }.periodEarnedProfitShare, 0.0)
        assertEquals(1_600.0, decStatement.partnerSummary.periodAccounts.single { it.partnerUid == "partner_1" }.periodEarnedProfitShare, 0.0)

        // Cumulative withdrawal eligibility stays IDENTICAL regardless of selected report month
        listOf(novStatement, decStatement, overallStatement).forEach { st ->
            st.partnerSummary.periodAccounts.forEach { acc ->
                assertEquals(operationalCumulative.getValue(acc.partnerUid).totalToGet, acc.cumulativeLiveEntitlement, 0.0)
            }
            assertEquals(operationalCumulative, st.partnerSummary.cumulativeWithdrawalStatuses.associateBy { it.partnerUid })
        }
    }

    @Test
    fun test4_unknownHistoricalOpeningBalanceDisplaysAsUnverifiedNotZero() {
        val nov = at("2026-11-15T06:00:00Z")
        val inputWithUnknownOpening = ReportingSnapshotInput(
            workspaceId = ws,
            jobs = listOf(job(id = 1L, workAt = nov, billed = 4_000.0, paid = 4_000.0)),
            payments = listOf(payment(id = 1L, collectedAt = nov, amount = 4_000.0, jobId = 1L, method = "Cash")),
            expenses = listOf(expense(id = 1L, dateAt = nov, amount = 500.0, paidBy = "Business Paid")),
            workspaceMembers = members,
            openingBalanceBasis = OpeningBalanceBasis.Unknown
        )

        val statement = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = inputWithUnknownOpening,
            periodSpec = ReportPeriodSpec.forMonth(2026, 11)
        )

        // Clean dataset without manual baseline/physical confirmation now automatically produces Recorded balances (distinct from Verified!)
        val recOpen = statement.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded
        val recClose = statement.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded
        assertEquals(0.0, recOpen.amount, 0.001)
        assertEquals(3_500.0, recClose.amount, 0.001)
        assertNull("Recorded cash must NOT claim physical verification", statement.cashReconciliation.openingCashBalance.verifiedAmountOrNull)
        assertNull("Recorded cash must NOT claim physical verification", statement.cashReconciliation.closingCashBalance.verifiedAmountOrNull)
        assertEquals(3_500.0, statement.cashReconciliation.verifiedNetCashMovement, 0.0)

        // Undated legacy embedded receipts still trigger Unverified in bounded periods even if baseline is provided
        val withLegacyUndated = inputWithUnknownOpening.copy(
            openingBalanceBasis = OpeningBalanceBasis.VerifiedBaseline(1_000.0),
            jobs = inputWithUnknownOpening.jobs + job(id = 2L, workAt = nov, billed = 900.0, paid = 900.0, notes = "Cash")
        )
        val legacyStatement = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = withLegacyUndated,
            periodSpec = ReportPeriodSpec.forMonth(2026, 11)
        )
        assertTrue(legacyStatement.cashReconciliation.openingCashBalance is CashBalanceStatus.Unverified)
        assertEquals(900.0, legacyStatement.disclosure.undated.undatedLegacyReceiptsAmount, 0.0)
        assertEquals(4_000.0, legacyStatement.collectionSummary.datedTotalCollected, 0.0)

        // Whereas in OVERALL (All-Time) without baseline, undated legacy receipts are safely included in automatic Recorded cash
        val overallWithLegacy = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = withLegacyUndated.copy(openingBalanceBasis = OpeningBalanceBasis.Unknown),
            periodSpec = ReportPeriodSpec.overall()
        )
        val overallClose = overallWithLegacy.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded
        assertEquals(4_400.0, overallClose.amount, 0.001)
    }

    @Test
    fun test5_pendingAndRejectedOperationsNeverAppearAsConfirmedTransactions() {
        val nov = at("2026-11-18T06:00:00Z")
        val confirmedJob = job(id = 1L, workAt = nov, billed = 5_000.0, paid = 5_000.0, isSynced = true)
        val pendingJob = job(id = 2L, workAt = nov, billed = 3_000.0, paid = 0.0, isSynced = false)
        val confirmedPayment = payment(id = 1L, collectedAt = nov, amount = 5_000.0, jobId = 1L, isSynced = true)
        val pendingPayment = payment(id = 2L, collectedAt = nov, amount = 2_500.0, jobId = 2L, isSynced = false)
        val rejectedQueuePayment = payment(id = 3L, collectedAt = nov, amount = 1_200.0, jobId = 2L, isSynced = true)
        val confirmedExpense = expense(id = 1L, dateAt = nov, amount = 800.0, isSynced = true)
        val pendingExpense = expense(id = 2L, dateAt = nov, amount = 900.0, isSynced = false)
        val confirmedWithdrawal = withdrawal(id = 1L, at = nov, targetUid = "partner_1", amount = 500.0, isSynced = true)
        val pendingWithdrawal = withdrawal(id = 2L, at = nov, targetUid = "partner_1", amount = 400.0, isSynced = false)
        val pendingSettlement = SettlementRepaymentEntity(
            id = 77L, workspaceId = ws, amount = 1_500.0, mode = "INTO_BUSINESS",
            status = "PENDING_CONFIRMATION", paidAt = nov, isSynced = true
        )
        val rejectedSettlement = SettlementRepaymentEntity(
            id = 78L, workspaceId = ws, amount = 2_000.0, mode = "INTO_BUSINESS",
            status = "REJECTED", paidAt = nov, isSynced = true
        )
        val unconfirmedCashState = CashBalanceState(
            workspaceId = ws,
            enabled = true,
            totalAdjustmentPaise = 200_00L,
            revision = 1L,
            loaded = true,
            confirmed = false,
            edits = listOf(
                CashBalanceEdit("ed1", ws, 1L, 0L, 200_00L, 200_00L, "Pending offline", "owner_1", "Thiru", nov)
            )
        )
        val queueOps = listOf(
            PendingOperationEntity("op1", ws, "owner_1", "PAYMENT", 3L, "UPSERT", 1L, nov, """{"amount":9999.0}""", state = "REJECTED"),
            PendingOperationEntity("op2", ws, "owner_1", "EXPENSE", 99L, "DELETE", 2L, nov, """{}""", state = "PENDING")
        )

        val statement = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = ReportingSnapshotInput(
                workspaceId = ws,
                jobs = listOf(confirmedJob, pendingJob),
                payments = listOf(confirmedPayment, pendingPayment, rejectedQueuePayment),
                expenses = listOf(confirmedExpense, pendingExpense),
                withdrawals = listOf(confirmedWithdrawal, pendingWithdrawal),
                settlementRepayments = listOf(pendingSettlement, rejectedSettlement),
                cashBalanceState = unconfirmedCashState,
                balanceDisplayState = BalanceDisplayState(workspaceId = ws, overridePaise = 999_999_00L),
                pendingOperations = queueOps,
                workspaceMembers = members,
                openingBalanceBasis = OpeningBalanceBasis.VerifiedBaseline(0.0)
            ),
            periodSpec = ReportPeriodSpec.forMonth(2026, 11)
        )

        // Only confirmed synced transactions appear in totals & schedules
        assertEquals(1, statement.workSummary.jobCount)
        assertEquals(5_000.0, statement.workSummary.totalWorkBilled, 0.0)
        assertEquals(1, statement.collectionSummary.receiptCount)
        assertEquals(5_000.0, statement.collectionSummary.datedTotalCollected, 0.0)
        assertEquals(1, statement.expenseSummary.expenseCount)
        assertEquals(800.0, statement.expenseSummary.combinedOperating.netAmount, 0.0)
        assertEquals(1, statement.withdrawalSummary.withdrawalCount)
        assertEquals(500.0, statement.withdrawalSummary.totalWithdrawals, 0.0)
        assertEquals(0.0, statement.cashReconciliation.verifiedCashAdjustments, 0.0)
        assertEquals(0.0, statement.cashReconciliation.verifiedStage3CashDelta, 0.0)
        // Net cash movement reflects ONLY confirmed cash (5000 - 800 - 500 = 3700)
        assertEquals(3_700.0, statement.cashReconciliation.verifiedNetCashMovement, 0.0)

        // Pending, rejected, unconfirmed adjustments, and display overrides are disclosed separately
        assertTrue(statement.disclosure.pendingAndRejected.hasPending)
        assertTrue(statement.disclosure.pendingAndRejected.needsReview)
        assertEquals(2_500.0 + 1_200.0, statement.disclosure.pendingAndRejected.pendingPaymentAmount, 0.0)
        assertEquals(900.0, statement.disclosure.pendingAndRejected.pendingExpenseAmount, 0.0)
        assertEquals(400.0, statement.disclosure.pendingAndRejected.pendingWithdrawalAmount, 0.0)
        assertEquals(200.0, statement.disclosure.pendingAndRejected.pendingCashAdjustmentDelta, 0.0)
        assertTrue(statement.disclosure.presentationOverrideIgnored)
        assertTrue(statement.cashReconciliation.closingCashBalance is CashBalanceStatus.Unverified)
    }

    @Test
    fun test6_calendarSelectionDefaultsToCurrentIstMonthAndDateUnderForeignTimezone() {
        // Instant where US Pacific is Nov 30 16:00, UTC is Dec 01 00:00? Try earlier:
        // 2026-11-30T19:00:00Z = Nov 30 11:00 AM PST = Nov 30 19:00 UTC = Dec 01 00:30 AM IST!
        val instantAfterIstMidnight = at("2026-11-30T19:00:00Z")
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))

        val defaultMonth = ReportPeriodSpec.defaultCurrentIstMonth(instantAfterIstMidnight)
        val defaultDay = ReportPeriodSpec.defaultCurrentIstDay(instantAfterIstMidnight)

        assertEquals(2026, defaultMonth.year)
        assertEquals(12, defaultMonth.month)
        assertEquals(1, defaultMonth.dayOfMonth)
        assertEquals(ReportPeriodMode.MONTH_YEAR, defaultMonth.mode)

        val resolvedMonth = defaultMonth.resolve(instantAfterIstMidnight)
        assertEquals(at("2026-11-30T18:30:00Z"), resolvedMonth.startMillis)
        assertEquals(at("2026-12-31T18:30:00Z"), resolvedMonth.endExclusiveMillis)

        val resolvedDay = defaultDay.resolve(instantAfterIstMidnight)
        assertEquals(at("2026-11-30T18:30:00Z"), resolvedDay.startMillis)
        assertEquals(at("2026-12-01T18:30:00Z"), resolvedDay.endExclusiveMillis)
    }

    @Test
    fun test7_customDateRangesHandleMonthEndYearEndAndInclusiveDates() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

        // Feb 2024 leap year vs Feb 2026 non-leap year in IST
        val leapFeb = ReportPeriodSpec.forMonth(2024, 2).resolve()
        assertEquals(at("2024-01-31T18:30:00Z"), leapFeb.startMillis)
        assertEquals(at("2024-02-29T18:30:00Z"), leapFeb.endExclusiveMillis)

        val nonLeapFeb = ReportPeriodSpec.forMonth(2026, 2).resolve()
        assertEquals(at("2026-01-31T18:30:00Z"), nonLeapFeb.startMillis)
        assertEquals(at("2026-02-28T18:30:00Z"), nonLeapFeb.endExclusiveMillis)

        // Custom range crossing Dec 30 2026 -> Jan 02 2027 inclusive in IST
        val startDay = ReportTimeZone.istDayStart(2026, 12, 30)
        val endDay = ReportTimeZone.istDayStart(2027, 1, 2)
        val range = ReportPeriodSpec.forCustomRange(startDay, endDay).resolve()
        assertTrue(range.isValid)
        assertFalse(range.containsDated(at("2026-12-29T18:29:59.999Z"))) // 29 Dec 23:59:59.999 IST
        assertTrue(range.containsDated(at("2026-12-29T18:30:00Z")))      // 30 Dec 00:00:00.000 IST (start inclusive)
        assertTrue(range.containsDated(at("2026-12-31T18:29:59.999Z")))  // 31 Dec 23:59:59.999 IST
        assertTrue(range.containsDated(at("2026-12-31T18:30:00Z")))      // 01 Jan 00:00:00.000 IST
        assertTrue(range.containsDated(at("2027-01-02T18:29:59.999Z")))  // 02 Jan 23:59:59.999 IST (end inclusive)
        assertFalse(range.containsDated(at("2027-01-02T18:30:00Z")))     // 03 Jan 00:00:00.000 IST

        // Reversed range rejected cleanly
        val reversed = ReportPeriodSpec.forCustomRange(endDay, startDay).resolve()
        assertFalse(reversed.isValid)
        assertFalse(reversed.containsDated(at("2026-12-31T12:00:00Z")))

        // ReportDateFilter THIS_YEAR fix covers full calendar year through next Jan 1
        val nowMidYear = at("2026-06-15T10:00:00Z")
        val thisYearBounds = ReportDateFilter(ReportPeriod.THIS_YEAR).bounds(nowMidYear)!!
        assertTrue(reportDateMatches(at("2026-12-31T18:29:59.999Z"), thisYearBounds))
        assertFalse(reportDateMatches(at("2026-12-31T18:30:00Z"), thisYearBounds))
    }

    @Test
    fun test8_overallFinancialTotalsMatchExistingApprovedOperationalCalculations() {
        val t1 = at("2026-10-10T06:00:00Z")
        val t2 = at("2026-11-12T06:00:00Z")
        val jobs = listOf(
            job(id = 1L, workAt = t1, billed = 12_000.0, paid = 10_000.0, customerId = 10L),
            job(id = 2L, workAt = t2, billed = 8_000.0, paid = 5_000.0, customerId = 11L)
        )
        val customers = listOf(
            CustomerEntity(id = 10L, workspaceId = ws, name = "Cust 10", phone = "111"),
            CustomerEntity(id = 11L, workspaceId = ws, name = "Cust 11", phone = "222")
        )
        val payments = listOf(
            payment(id = 1L, collectedAt = t1, amount = 10_000.0, jobId = 1L, customerId = 10L, method = "Cash"),
            payment(id = 2L, collectedAt = t2, amount = 5_000.0, jobId = 2L, customerId = 11L, method = "UPI / GPay")
        )
        val expenses = listOf(
            expense(id = 1L, dateAt = t1, amount = 3_000.0, paidBy = "Business Paid"),
            expense(id = 2L, dateAt = t2, amount = 1_200.0, paidBy = "I Paid", paidByUid = "partner_1")
        )
        val withdrawals = listOf(
            withdrawal(id = 1L, at = t2, targetUid = "owner_1", amount = 1_500.0, category = "Share")
        )
        val cashEdits = listOf(
            CashBalanceEdit("e1", ws, 1L, 5_500_00L, 5_700_00L, 200_00L, "Till float check", "owner_1", "Thiru", t2)
        )
        val cashState = CashBalanceState(
            workspaceId = ws, enabled = true, totalAdjustmentPaise = 200_00L, revision = 1L,
            loaded = true, confirmed = true, edits = cashEdits
        )
        val extLoans = listOf(
            ExternalLoanEntity(id = 1L, workspaceId = ws, lenderName = "Bank", principalAmount = 4_000.0,
                destination = "BUSINESS_CASH", loanDateMillis = t1, createdAt = t1)
        )
        val extRepayments = listOf(
            ExternalLoanRepaymentEntity(id = 1L, workspaceId = ws, loanId = 1L, principalPaid = 1_000.0,
                interestPaid = 100.0, source = "BUSINESS_CASH", repaidAt = t2, createdAt = t2)
        )

        val scope = FinancialScope(mode = FinancialScopeMode.OVERALL, workspaceId = ws)
        val opSummary = FinancialCalculationEngine.calculateSummary(jobs, expenses, withdrawals, scope, payments, cashEdits)
        val opCashWithStage3 = FinancialCalculationEngine.roundMoney(
            FinancialCalculationEngine.cashAvailableWithStage3(
                payments, expenses, withdrawals, scope, jobs, extLoans, extRepayments
            ) + FinancialCalculationEngine.cashAdjustmentDelta(cashEdits, scope)
        )
        val opReceiptReport = ReceiptPeriodReport.project(ws, payments, expenses, jobs, BalanceSheetTabMode.MONTHLY)

        val reporting = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = ReportingSnapshotInput(
                workspaceId = ws,
                jobs = jobs,
                payments = payments,
                customers = customers,
                expenses = expenses,
                withdrawals = withdrawals,
                workspaceMembers = members,
                profitShareAllocations = allocations,
                cashBalanceState = cashState,
                externalLoans = extLoans,
                externalLoanRepayments = extRepayments,
                openingBalanceBasis = OpeningBalanceBasis.VerifiedBaseline(0.0)
            ),
            periodSpec = ReportPeriodSpec.overall()
        )

        assertEquals(opSummary.totalRecorded, reporting.workSummary.totalWorkBilled, 0.0)
        assertEquals(opReceiptReport.totalReceived, reporting.collectionSummary.totalIncludingUndatedForOverall, 0.0)
        assertEquals(opSummary.totalDue, reporting.receivablesSummary.liveTotalCustomerDues, 0.0)
        assertEquals(opSummary.totalExpenses, reporting.expenseSummary.combinedOperating.netAmount, 0.0)
        assertEquals(opSummary.totalWithdrawals, reporting.withdrawalSummary.totalWithdrawals, 0.0)
        assertEquals(opCashWithStage3, (reporting.cashReconciliation.closingCashBalance as CashBalanceStatus.Verified).amount, 0.0)
    }

    @Test
    fun test9_ownerPartnerOperatorAccessRestrictionsRemainUnchanged() {
        val now = at("2026-11-15T10:00:00Z")
        val oldJob = job(id = 99L, workAt = at("2026-10-01T10:00:00Z"), billed = 1_000.0, attrUid = "operator_1")
            .copy(createdAt = now - 30L * 86_400_000L, createdByUid = "operator_1")

        assertTrue(AuthorizationManager.canEditEntry(oldJob, true, "Owner", "owner_1", now, "Owner"))
        assertTrue(AuthorizationManager.canEditEntry(oldJob, false, "Partner", "partner_1", now, "Partner"))
        assertFalse(AuthorizationManager.canEditEntry(oldJob, false, "Operator", "operator_1", now, "Operator"))
        assertTrue(AuthorizationManager.canCreateOldEntry(true, "Owner"))
        assertTrue(AuthorizationManager.canCreateOldEntry(false, "Partner"))
        assertFalse(AuthorizationManager.canCreateOldEntry(false, "Operator"))
        assertTrue(AuthorizationManager.canDeleteCustomer(true, "Owner"))
        assertTrue(AuthorizationManager.canDeleteCustomer(false, "Partner"))
        assertFalse(AuthorizationManager.canDeleteCustomer(false, "Operator"))
    }

    @Test
    fun test10_exportArchitecturePreparationAndBalanceSheetSnapshotParity() {
        val nov = at("2026-11-14T06:00:00Z")
        val input = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = "TRAC Farms",
            currency = "₹",
            jobs = listOf(
                job(id = 1L, workAt = nov, billed = 6_000.0, paid = 4_000.0),
                job(id = 2L, workAt = nov + 86_400_000L, billed = 4_000.0, paid = 4_000.0)
            ),
            payments = listOf(
                payment(id = 1L, collectedAt = nov, amount = 4_000.0, jobId = 1L, method = "Cash"),
                payment(id = 2L, collectedAt = nov + 86_400_000L, amount = 4_000.0, jobId = 2L, method = "UPI / GPay")
            ),
            expenses = listOf(
                expense(id = 1L, dateAt = nov, amount = 1_000.0, paidBy = "Business Paid"),
                expense(id = 2L, dateAt = nov, amount = -200.0, paidBy = "Business Paid"),
                expense(id = 3L, dateAt = nov, amount = 500.0, paidBy = "I Paid", paidByUid = "partner_1")
            ),
            withdrawals = listOf(withdrawal(id = 1L, at = nov, targetUid = "partner_1", amount = 600.0)),
            workspaceMembers = members,
            profitShareAllocations = allocations,
            openingBalanceBasis = OpeningBalanceBasis.VerifiedBaseline(1_000.0)
        )

        val monthlyStatement = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = input,
            periodSpec = ReportPeriodSpec.forMonth(2026, 11)
        )
        val balanceSheet = ReportingProjectionEngine.projectBalanceSheet(
            input = input,
            groupingMode = ReportPeriodMode.MONTH_YEAR,
            periodSpec = ReportPeriodSpec.forMonth(2026, 11)
        )

        // Schedule parity ready for Phase 3 Multi-Page PDF & Phase 4 Excel (.xlsx)
        assertEquals(monthlyStatement.workSummary.jobCount, monthlyStatement.workSummary.schedule.size)
        assertEquals(monthlyStatement.collectionSummary.receiptCount, monthlyStatement.collectionSummary.schedule.size)
        assertEquals(monthlyStatement.expenseSummary.expenseCount, monthlyStatement.expenseSummary.schedule.size)
        assertEquals(monthlyStatement.withdrawalSummary.withdrawalCount, monthlyStatement.withdrawalSummary.schedule.size)

        // Totals across statement, schedule rows, and balance sheet bucket strictly reconcile
        assertEquals(monthlyStatement.workSummary.totalWorkBilled, monthlyStatement.workSummary.schedule.sumOf { it.totalBilled }, 0.0)
        assertEquals(monthlyStatement.collectionSummary.datedTotalCollected, monthlyStatement.collectionSummary.schedule.sumOf { it.amount }, 0.0)
        assertEquals(monthlyStatement.expenseSummary.combinedOperating.netAmount, monthlyStatement.expenseSummary.schedule.sumOf { it.amount }, 0.0)
        assertEquals(monthlyStatement.withdrawalSummary.totalWithdrawals, monthlyStatement.withdrawalSummary.schedule.sumOf { it.amount }, 0.0)

        val bucket = balanceSheet.buckets.single()
        assertEquals(monthlyStatement.profitability.cashOnlyNet, bucket.cashOnlyNet, 0.0)
        assertEquals(monthlyStatement.profitability.totalOperatingNet, bucket.totalOperatingNet, 0.0)
        assertEquals(monthlyStatement.collectionSummary.nonCashCollected, bucket.nonCashCollected, 0.0)
        assertEquals("TRAC Farms", monthlyStatement.metadata.businessName)
        assertEquals("₹", monthlyStatement.metadata.currency)
    }
}
