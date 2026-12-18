package com.example.excel

import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.CustomerEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.CashBalanceState
import com.example.data.reporting.BalanceSheetSnapshot
import com.example.data.reporting.BusinessOverviewSnapshot
import com.example.data.reporting.CashBalanceStatus
import com.example.data.reporting.CollectionHistorySnapshot
import com.example.data.reporting.CustomerDuesSnapshot
import com.example.data.reporting.DataCompletenessDisclosure
import com.example.data.reporting.ExpensesReportSnapshot
import com.example.data.reporting.MonthlyBusinessStatementSnapshot
import com.example.data.reporting.WithdrawalsReportSnapshot
import com.example.excel.ExcelWorkbookEngine.STYLE_DISCLOSURE_WARNING
import com.example.excel.ExcelWorkbookEngine.STYLE_SECTION_HEADER
import com.example.excel.ExcelWorkbookEngine.STYLE_SUBTITLE_META
import com.example.excel.ExcelWorkbookEngine.STYLE_TABLE_HEADER
import com.example.excel.ExcelWorkbookEngine.STYLE_TEXT
import com.example.excel.ExcelWorkbookEngine.STYLE_TEXT_BOLD
import com.example.excel.ExcelWorkbookEngine.STYLE_TITLE_BANNER
import com.example.pdf.BalanceSheetRow
import com.example.printing.ReceiptReferenceFormatter
import com.example.ui.screens.account.MyAccountSnapshot
import com.example.ui.util.FinancialCalculationEngine
import com.example.ui.util.WorkBillingCalculator
import kotlin.math.abs

/**
 * Shared Excel (.xlsx) workbook builders for all 11 active report types.
 * Uses the exact same [com.example.data.reporting.ReportingProjectionEngine] projections
 * as the Phase 2 UI screens and Phase 3 PDFs so totals reconcile to the exact paisa.
 */
object ExcelReportBuilders {

    private fun contactLine(settings: AppSettingsEntity): String {
        val parts = listOfNotNull(
            settings.businessPhone.takeIf { it.isNotBlank() }?.let { "Phone: $it" },
            settings.businessAddress.takeIf { it.isNotBlank() }
        )
        return parts.joinToString(" | ").ifBlank { "AIDHUNT Trac Agricultural Services" }
    }

    private fun formatDisplayRole(
        role: String,
        isTamil: Boolean,
        forcePartnership: Boolean = false
    ): String {
        val normalized = com.example.ui.util.businessDisplayRole(role, forcePartnership)
        return com.example.data.auth.RoleUtils.getRoleDisplayName(normalized, isTamil)
    }

    private fun headerBannerRows(
        businessName: String,
        contactInfo: String,
        reportTitle: String,
        periodLabel: String,
        generatedAtMillis: Long,
        filtersLabel: String,
        recordCountSummary: String
    ): List<ExcelRowSpec> {
        val biz = businessName.ifBlank { "AIDHUNT TRAC" }
        return listOf(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("$biz — $reportTitle", STYLE_TITLE_BANNER),
                    ExcelCell.Text(periodLabel, STYLE_TITLE_BANNER)
                ),
                heightPoints = 26.0
            ),
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Contact: $contactInfo", STYLE_SUBTITLE_META),
                    ExcelCell.Text("Generated (IST): ${ExcelWorkbookEngine.formatIstDateTimeText(generatedAtMillis)}", STYLE_SUBTITLE_META),
                    ExcelCell.IstDateTime(generatedAtMillis)
                ),
                heightPoints = 20.0
            ),
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Applied Filters: $filtersLabel", STYLE_SUBTITLE_META),
                    ExcelCell.Text("Records: $recordCountSummary", STYLE_SUBTITLE_META)
                ),
                heightPoints = 20.0
            ),
            ExcelRowSpec(cells = emptyList(), heightPoints = 10.0)
        )
    }

    private fun collectDisclosureLines(
        disclosure: DataCompletenessDisclosure,
        isTamil: Boolean,
        extraLines: List<String> = emptyList()
    ): List<String> {
        val lines = mutableListOf<String>()
        lines.addAll(extraLines.filter { it.isNotBlank() })
        lines.addAll(disclosure.notices(isTamil))

        val p = disclosure.pendingAndRejected
        if (p.pendingJobCount > 0 || p.pendingPaymentCount > 0 || p.pendingExpenseCount > 0 || p.pendingWithdrawalCount > 0) {
            val items = mutableListOf<String>()
            if (p.pendingJobCount > 0) items.add("${p.pendingJobCount} pending job(s)")
            if (p.pendingPaymentCount > 0) items.add("${p.pendingPaymentCount} pending payment(s)")
            if (p.pendingExpenseCount > 0) items.add("${p.pendingExpenseCount} pending expense(s)")
            if (p.pendingWithdrawalCount > 0) items.add("${p.pendingWithdrawalCount} pending withdrawal(s)")
            lines.add("Excluded Pending Unsynced Records: ${items.joinToString(", ")}")
        }
        if (p.rejectedQueueOpCount > 0 || p.blockedQueueOpCount > 0) {
            lines.add("Sync Queue Review Required: ${p.rejectedQueueOpCount} rejected, ${p.blockedQueueOpCount} blocked operation(s) excluded from confirmed totals.")
        }
        val u = disclosure.undated
        if (u.undatedLegacyReceiptsCount > 0) {
            lines.add("Undated Legacy Job Receipts: ${u.undatedLegacyReceiptsCount} receipt(s) have no recorded collection date and are disclosed separately.")
        }
        return lines.distinct()
    }

    // =========================================================================
    // 1. MONTHLY BUSINESS STATEMENT WORKBOOK (11 Comprehensive Worksheets)
    // =========================================================================
    fun buildMonthlyBusinessStatementWorkbook(
        snapshot: MonthlyBusinessStatementSnapshot,
        settings: AppSettingsEntity,
        appliedFiltersLabel: String = ""
    ): ExcelWorkbookSpec {
        val isTamil = settings.language.equals("ta", ignoreCase = true) || snapshot.metadata.isTamil
        val bizName = settings.businessName.ifBlank { snapshot.metadata.businessName.ifBlank { "AIDHUNT TRAC" } }
        val contact = contactLine(settings)
        val periodLabel = snapshot.metadata.period.label(isTamil)
        val genMillis = snapshot.metadata.generatedAtMillis
        val filtersLabel = appliedFiltersLabel.ifBlank {
            val partnerNote = snapshot.metadata.activeFilters.partnerUid?.let { "Partner Filter: $it" }
                ?: if (isTamil) "முழு வணிகம் (அனைத்து பங்குதாரர்கள்)" else "All Partners (Whole Business)"
            "Period: $periodLabel • $partnerNote"
        }

        val ws = snapshot.workSummary
        val cs = snapshot.collectionSummary
        val es = snapshot.expenseSummary
        val prof = snapshot.profitability
        val cash = snapshot.cashReconciliation
        val wds = snapshot.withdrawalSummary
        val ps = snapshot.partnerSummary
        val rs = snapshot.receivablesSummary
        val totalRecordsCount = ws.jobCount + cs.receiptCount + es.expenseCount + wds.withdrawalCount
        val recordSummary = "${ws.jobCount} Jobs | ${cs.receiptCount} Receipts | ${es.expenseCount} Expenses | ${wds.withdrawalCount} Withdrawals ($totalRecordsCount records)"

        // ---------------------------------------------------------------------
        // Sheet 1: 1. Business Summary
        // ---------------------------------------------------------------------
        val sheet1Rows = mutableListOf<ExcelRowSpec>()
        sheet1Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "மாதாந்திர வணிக அறிக்கை (Monthly Business Statement)" else "MONTHLY BUSINESS STATEMENT — EXECUTIVE SUMMARY",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = recordSummary
            )
        )
        sheet1Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("METRIC CATEGORY", STYLE_TABLE_HEADER),
                    ExcelCell.Text("FINANCIAL METRIC", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT / VALUE (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ACCOUNTING BASIS & NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val summaryHeaderRowIdx = sheet1Rows.size

        fun addSummaryMetric(category: String, label: String, amountCell: ExcelCell, note: String) {
            sheet1Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text(category, STYLE_TEXT),
                        ExcelCell.Text(label, STYLE_TEXT_BOLD),
                        amountCell,
                        ExcelCell.Text(note, STYLE_TEXT)
                    )
                )
            )
        }

        addSummaryMetric("Work Billed", "Work Billed (by Actual Work Date)", ExcelCell.CurrencyInr(prof.workBilled, bold = true), "${ws.jobCount} confirmed jobs (${WorkBillingCalculator.formatDurationDetailed(ws.totalDurationMinutes)})")
        addSummaryMetric("Work Billed", "Period Work Paid (as of Period End)", ExcelCell.CurrencyInr(ws.collectedOnPeriodWorkAsOfPeriodEnd), "Collected on period jobs within period")
        addSummaryMetric("Work Billed", "Period Work Unpaid (as of Period End)", ExcelCell.CurrencyInr(ws.unpaidOnPeriodWorkAsOfPeriodEnd), "Remaining unpaid balance on period work as of period end")
        addSummaryMetric("Collections", "Total Collections Received (by Actual Receipt Date)", ExcelCell.CurrencyInr(prof.totalCollections, bold = true), "${cs.receiptCount} confirmed receipts in period")
        addSummaryMetric("Collections", "Collections for Current Period Work", ExcelCell.CurrencyInr(cs.collectedForCurrentPeriodWork), "Receipts linked to work performed in this period")
        addSummaryMetric("Collections", "Collections for Prior Period Customer Dues", ExcelCell.CurrencyInr(cs.collectedForPriorPeriodDues), "Receipts settling work performed in earlier periods")
        addSummaryMetric("Collections", "Cash Collections Received", ExcelCell.CurrencyInr(cs.cashCollected), "Physical cash inflows into business cash")
        addSummaryMetric("Collections", "Non-Cash (UPI / Bank) Collections", ExcelCell.CurrencyInr(cs.nonCashCollected), "Tracked separately from physical cash on hand")
        addSummaryMetric("Operating Expenses", "Expenses Paid from Cash", ExcelCell.CurrencyInr(prof.businessPaidExpensesNet, bold = true), "Reduces both business cash and profit")
        addSummaryMetric("Operating Expenses", "Expenses Paid Personally by Partners", ExcelCell.CurrencyInr(prof.personallyFundedExpensesNet, bold = true), "Reduces profit; does NOT reduce business cash; credits Partner account")
        addSummaryMetric("Operating Expenses", "Loan-Funded Expenses", ExcelCell.CurrencyInr(prof.loanFundedExpensesNet), "Funded via external loan")
        addSummaryMetric("Operating Expenses", "Total Operating Expenses", ExcelCell.CurrencyInr(prof.totalOperatingExpensesNet, bold = true), "${es.expenseCount} saved expense entries")
        addSummaryMetric("Profit Summary", "Business Profit", ExcelCell.CurrencyInr(prof.totalOperatingNet, bold = true), "Total Collected minus Total Operating Expenses (before Partner payouts)")
        addSummaryMetric("Profit Summary", "Work Billed Less All Expenses", ExcelCell.CurrencyInr(prof.accrualWorkLessOperatingExpenses), "Work billed in period minus total operating expenses")
        val openNote1 = when (cash.openingCashBalance) {
            is CashBalanceStatus.Verified -> if (cash.openingCashBalance.isReconstructed) "Reconstructed from dated shared cash confirmation and saved records" else "Physically verified starting cash"
            is CashBalanceStatus.Recorded -> "Automatic recorded opening balance from saved entries prior to period"
            is CashBalanceStatus.Unverified -> cash.openingCashBalance.plainDisplayText(isTamil, { "₹$it" }, isClosing = false)
        }
        val closeNote1 = when (cash.closingCashBalance) {
            is CashBalanceStatus.Verified -> "Physically verified or derived from verified opening balance"
            is CashBalanceStatus.Recorded -> "Calculated from saved entries including Old Entry (Opening Cash + Cash Movement)"
            is CashBalanceStatus.Unverified -> cash.closingCashBalance.plainDisplayText(isTamil, { "₹$it" }, isClosing = true)
        }
        if (!snapshot.metadata.period.isOverall) {
            addSummaryMetric("Cash Details", "Opening Cash", ExcelCell.CashStatus(cash.openingCashBalance, bold = true, isTamil = isTamil, isClosing = false), openNote1)
        }
        addSummaryMetric("Cash Details", "Cash Corrections (${cash.adjustmentsCount})", ExcelCell.CurrencyInr(cash.verifiedCashAdjustments), "Saved cash corrections in period")
        addSummaryMetric("Cash Details", "Cash Increased or Decreased", ExcelCell.CurrencyInr(cash.verifiedNetCashMovement, bold = true), "Cash received - Expenses paid from cash - Partner Withdrawal ± Cash adjustments")
        addSummaryMetric("Cash Details", "Closing Cash", ExcelCell.CashStatus(cash.closingCashBalance, bold = true, isTamil = isTamil, isClosing = true), closeNote1)
        addSummaryMetric("Cash Details", "Cash Balance Basis", ExcelCell.Text(com.example.ui.util.PlainCashStatusFormatter.statusBadgeLabel(cash.closingCashBalance, isTamil), STYLE_TEXT_BOLD), "Calculated from saved business records")
        addSummaryMetric("Partner Payouts", "Money Taken by Partners in Period", ExcelCell.CurrencyInr(wds.totalWithdrawals, bold = true), "${wds.withdrawalCount} saved payout(s) in period")
        addSummaryMetric("Customer Receivables", "Live Total Customer Dues (All-Time)", ExcelCell.CurrencyInr(rs.liveTotalCustomerDues, bold = true), "${rs.liveDueCustomerCount} customer account(s) with pending due")

        val sheet1 = ExcelSheetSpec(
            name = "1. Business Summary",
            columnWidths = listOf(24.0, 44.0, 22.0, 52.0),
            rows = sheet1Rows,
            freezeTopRows = summaryHeaderRowIdx,
            autoFilterHeaderRow = summaryHeaderRowIdx,
            autoFilterLastRow = sheet1Rows.size
        )

        // ---------------------------------------------------------------------
        // Sheet 2: 2. Job Records
        // ---------------------------------------------------------------------
        val sheet2Rows = mutableListOf<ExcelRowSpec>()
        sheet2Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "WORK BILLED SCHEDULE (BY ACTUAL WORK DATE)",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = "${ws.schedule.size} Confirmed Jobs"
            )
        )
        sheet2Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("JOB ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK DATE (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK DATE TEXT", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CUSTOMER NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK TYPE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TRACTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("OPERATOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PARTNER", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DURATION (MIN)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DURATION LABEL", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TOTAL BILLED (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PAID ON JOB (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PENDING DUE (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val sheet2HeaderIdx = sheet2Rows.size
        ws.schedule.forEach { j ->
            sheet2Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(j.jobId),
                        ExcelCell.IstDate(j.workTimestamp),
                        ExcelCell.Text("#${j.jobId} • ${ExcelWorkbookEngine.formatIstDateText(j.workTimestamp)}", STYLE_TEXT),
                        ExcelCell.Text(j.customerName, STYLE_TEXT_BOLD),
                        ExcelCell.Text(j.workType, STYLE_TEXT),
                        ExcelCell.Text(j.tractorLabel, STYLE_TEXT),
                        ExcelCell.Text(j.operatorName, STYLE_TEXT),
                        ExcelCell.Text(j.attributedPartnerName, STYLE_TEXT),
                        ExcelCell.IntegerNum(j.durationMinutes),
                        ExcelCell.Text(WorkBillingCalculator.formatDuration(j.durationMinutes), STYLE_TEXT),
                        ExcelCell.CurrencyInr(j.totalBilled),
                        ExcelCell.CurrencyInr(j.currentPaidOnJob),
                        ExcelCell.CurrencyInr(j.currentPendingOnJob),
                        ExcelCell.Text(j.notes.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val sheet2LastDataRow = sheet2Rows.size
        sheet2Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${ws.schedule.size} Jobs)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.IntegerNum(ws.totalDurationMinutes, bold = true),
                    ExcelCell.Text(WorkBillingCalculator.formatDuration(ws.totalDurationMinutes), STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(ws.totalWorkBilled, bold = true),
                    ExcelCell.CurrencyInr(ws.currentPaidOnPeriodWork, bold = true),
                    ExcelCell.CurrencyInr(ws.currentUnpaidOnPeriodWork, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )
        val sheet2 = ExcelSheetSpec(
            name = "2. Job Records",
            columnWidths = listOf(12.0, 16.0, 22.0, 24.0, 20.0, 18.0, 18.0, 18.0, 15.0, 16.0, 18.0, 18.0, 18.0, 28.0),
            rows = sheet2Rows,
            freezeTopRows = sheet2HeaderIdx,
            autoFilterHeaderRow = sheet2HeaderIdx,
            autoFilterLastRow = sheet2LastDataRow.coerceAtLeast(sheet2HeaderIdx)
        )

        // ---------------------------------------------------------------------
        // Sheet 3: 3. Collection History
        // ---------------------------------------------------------------------
        val sheet3Rows = mutableListOf<ExcelRowSpec>()
        sheet3Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "COLLECTION RECEIPTS SCHEDULE (BY ACTUAL RECEIPT DATE)",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = "${cs.schedule.size} Confirmed Receipts"
            )
        )
        sheet3Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("RECEIPT ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("COLLECTED AT (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("RECEIPT REF", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CUSTOMER NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PAYMENT METHOD", STYLE_TABLE_HEADER),
                    ExcelCell.Text("COLLECTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("LINKED JOBS", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CURRENT PERIOD WORK (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PRIOR PERIOD DUES (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TOTAL COLLECTED (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val sheet3HeaderIdx = sheet3Rows.size
        cs.schedule.forEach { r ->
            val jobsLabel = if (r.linkedJobIds.isNotEmpty()) r.linkedJobIds.joinToString(", ") { "#$it" } else "Account Receipt"
            sheet3Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(r.paymentId),
                        ExcelCell.IstDateTime(r.collectedAt),
                        ExcelCell.Text("R#${r.paymentId} • ${ExcelWorkbookEngine.formatIstDateText(r.collectedAt)}", STYLE_TEXT),
                        ExcelCell.Text(r.customerName, STYLE_TEXT_BOLD),
                        ExcelCell.Text(r.paymentMethod, STYLE_TEXT),
                        ExcelCell.Text(r.collectorName.ifBlank { "Partner" }, STYLE_TEXT),
                        ExcelCell.Text(jobsLabel, STYLE_TEXT),
                        ExcelCell.CurrencyInr(r.forCurrentPeriodWork),
                        ExcelCell.CurrencyInr(r.forPriorPeriodDues),
                        ExcelCell.CurrencyInr(r.amount),
                        ExcelCell.Text(r.notes.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val sheet3LastDataRow = sheet3Rows.size
        sheet3Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${cs.schedule.size} Receipts)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("Cash: ${cs.cashCollected}", STYLE_TEXT_BOLD),
                    ExcelCell.Text("Non-Cash: ${cs.nonCashCollected}", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(cs.collectedForCurrentPeriodWork, bold = true),
                    ExcelCell.CurrencyInr(cs.collectedForPriorPeriodDues, bold = true),
                    ExcelCell.CurrencyInr(cs.datedTotalCollected, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )
        val sheet3 = ExcelSheetSpec(
            name = "3. Collection History",
            columnWidths = listOf(13.0, 20.0, 22.0, 24.0, 16.0, 18.0, 18.0, 22.0, 22.0, 22.0, 26.0),
            rows = sheet3Rows,
            freezeTopRows = sheet3HeaderIdx,
            autoFilterHeaderRow = sheet3HeaderIdx,
            autoFilterLastRow = sheet3LastDataRow.coerceAtLeast(sheet3HeaderIdx)
        )

        // ---------------------------------------------------------------------
        // Sheet 4: 4. Customer Dues
        // ---------------------------------------------------------------------
        val sheet4Rows = mutableListOf<ExcelRowSpec>()
        sheet4Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "CUSTOMER CREDIT DUES & RECEIVABLES SCHEDULE",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = "${rs.rows.size} Customer Accounts (${rs.liveDueCustomerCount} with Pending Due)"
            )
        )
        sheet4Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("CUSTOMER ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CUSTOMER NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PHONE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("VILLAGE / LOCATION", STYLE_TABLE_HEADER),
                    ExcelCell.Text("LAST ACTIVITY (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TOTAL BILLED (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TOTAL PAID (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("BALANCE DUE (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("STATUS", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val sheet4HeaderIdx = sheet4Rows.size
        rs.rows.forEach { c ->
            sheet4Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(c.customerId),
                        ExcelCell.Text(c.customerName, STYLE_TEXT_BOLD),
                        ExcelCell.Text(c.customerPhone.ifBlank { "-" }, STYLE_TEXT),
                        ExcelCell.Text(c.customerLocation.ifBlank { "-" }, STYLE_TEXT),
                        ExcelCell.IstDate(c.lastActivityTimestamp),
                        ExcelCell.CurrencyInr(c.totalBilled),
                        ExcelCell.CurrencyInr(c.totalPaid),
                        ExcelCell.CurrencyInr(c.balanceDue, bold = c.balanceDue > 0.005),
                        ExcelCell.Text(if (c.balanceDue > 0.005) "PENDING DUE" else "FULLY PAID", STYLE_TEXT)
                    )
                )
            )
        }
        val sheet4LastDataRow = sheet4Rows.size
        sheet4Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${rs.rows.size} Customers)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("${rs.liveDueCustomerCount} Pending Due", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(rs.rows.sumOf { it.totalBilled }, bold = true),
                    ExcelCell.CurrencyInr(rs.rows.sumOf { it.totalPaid }, bold = true),
                    ExcelCell.CurrencyInr(rs.liveTotalCustomerDues, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )
        val sheet4 = ExcelSheetSpec(
            name = "4. Customer Dues",
            columnWidths = listOf(14.0, 26.0, 18.0, 22.0, 18.0, 20.0, 20.0, 20.0, 16.0),
            rows = sheet4Rows,
            freezeTopRows = sheet4HeaderIdx,
            autoFilterHeaderRow = sheet4HeaderIdx,
            autoFilterLastRow = sheet4LastDataRow.coerceAtLeast(sheet4HeaderIdx)
        )

        // ---------------------------------------------------------------------
        // Sheet 5: 5. Expenses
        // ---------------------------------------------------------------------
        val sheet5Rows = mutableListOf<ExcelRowSpec>()
        sheet5Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "OPERATING EXPENSES SCHEDULE & FUNDING SOURCE BREAKDOWN",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = "${es.schedule.size} Confirmed Expenses"
            )
        )
        sheet5Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("EXPENSE ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("EXPENSE DATE (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("EXPENSE REF", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CATEGORY / TYPE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("FUNDING SOURCE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PAID BY PARTNER", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TRACTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ENTRY TYPE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NET AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DESCRIPTION / NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val sheet5HeaderIdx = sheet5Rows.size
        es.schedule.forEach { e ->
            val fundingLabel = when (e.fundingKey) {
                "BUSINESS" -> "Business Paid"
                "PERSONAL" -> "Partner Personal (I Paid)"
                "EXTERNAL_LOAN" -> "Loan Funded"
                else -> e.paidBy.ifBlank { "Unspecified" }
            }
            val signedAmount = if (e.isRefund) -abs(e.amount) else e.amount
            sheet5Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(e.expenseId),
                        ExcelCell.IstDate(e.dateTimestamp),
                        ExcelCell.Text("#${e.expenseId} • ${ExcelWorkbookEngine.formatIstDateText(e.dateTimestamp)}", STYLE_TEXT),
                        ExcelCell.Text(e.expenseType, STYLE_TEXT_BOLD),
                        ExcelCell.Text(fundingLabel, STYLE_TEXT),
                        ExcelCell.Text(e.paidByName.ifBlank { "-" }, STYLE_TEXT),
                        ExcelCell.Text(e.tractorLabel.ifBlank { "-" }, STYLE_TEXT),
                        ExcelCell.Text(if (e.isRefund) "REFUND" else "EXPENSE", STYLE_TEXT),
                        ExcelCell.CurrencyInr(signedAmount),
                        ExcelCell.Text(e.description.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val sheet5LastDataRow = sheet5Rows.size
        sheet5Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${es.schedule.size} Expenses)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("Business Paid: ${es.businessPaid.netAmount}", STYLE_TEXT_BOLD),
                    ExcelCell.Text("I Paid: ${es.personallyFundedIPaid.netAmount}", STYLE_TEXT_BOLD),
                    ExcelCell.Text("Loan: ${es.loanFunded.netAmount}", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(es.combinedOperating.netAmount, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )
        val sheet5 = ExcelSheetSpec(
            name = "5. Expenses",
            columnWidths = listOf(13.0, 18.0, 22.0, 20.0, 24.0, 20.0, 18.0, 14.0, 20.0, 28.0),
            rows = sheet5Rows,
            freezeTopRows = sheet5HeaderIdx,
            autoFilterHeaderRow = sheet5HeaderIdx,
            autoFilterLastRow = sheet5LastDataRow.coerceAtLeast(sheet5HeaderIdx)
        )

        // ---------------------------------------------------------------------
        // Sheet 6: 6. Partner Withdrawals
        // ---------------------------------------------------------------------
        val sheet6Rows = mutableListOf<ExcelRowSpec>()
        sheet6Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "PARTNER WITHDRAWALS SCHEDULE",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = "${wds.schedule.size} Confirmed Withdrawals"
            )
        )
        sheet6Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("WITHDRAWAL ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DATE & TIME (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WITHDRAWAL REF", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PARTNER NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CATEGORY", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val sheet6HeaderIdx = sheet6Rows.size
        wds.schedule.forEach { w ->
            sheet6Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(w.withdrawalId),
                        ExcelCell.IstDateTime(w.timestamp),
                        ExcelCell.Text("#${w.withdrawalId} • ${ExcelWorkbookEngine.formatIstDateText(w.timestamp)}", STYLE_TEXT),
                        ExcelCell.Text(w.targetPartnerName, STYLE_TEXT_BOLD),
                        ExcelCell.Text(w.category, STYLE_TEXT),
                        ExcelCell.CurrencyInr(w.amount),
                        ExcelCell.Text(w.note.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val sheet6LastDataRow = sheet6Rows.size
        sheet6Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${wds.schedule.size} Withdrawals)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(wds.totalWithdrawals, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )
        val sheet6 = ExcelSheetSpec(
            name = "6. Partner Withdrawals",
            columnWidths = listOf(16.0, 20.0, 22.0, 24.0, 20.0, 20.0, 30.0),
            rows = sheet6Rows,
            freezeTopRows = sheet6HeaderIdx,
            autoFilterHeaderRow = sheet6HeaderIdx,
            autoFilterLastRow = sheet6LastDataRow.coerceAtLeast(sheet6HeaderIdx)
        )

        // ---------------------------------------------------------------------
        // Sheet 7: 7. Partner Accounts
        // ---------------------------------------------------------------------
        val sheet7Rows = mutableListOf<ExcelRowSpec>()
        sheet7Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "PARTNER ACCOUNTS — PERIOD PROFIT & ALL-TIME REMAINING",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = "${ps.periodAccounts.size} Partner Account(s)"
            )
        )
        sheet7Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("PARTNER NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ROLE & STATUS", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PROFIT SHARE %", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PROFIT EARNED THIS PERIOD (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PERSONAL EXPENSES PAID (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("MONEY TAKEN THIS PERIOD (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PERIOD NET CHANGE (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("REMAINING AMOUNT TO RECEIVE — ALL TIME (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ATTRIBUTED PERIOD WORK (INR)", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val sheet7HeaderIdx = sheet7Rows.size
        val isMultiPartnerSheet7 = ps.periodAccounts.size > 1
        ps.periodAccounts.forEach { p ->
            val resolvedRole = formatDisplayRole(p.role, isTamil, isMultiPartnerSheet7)
            val roleLabel = if (p.isFormerMember) "$resolvedRole (Former)" else resolvedRole
            sheet7Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text(p.partnerName, STYLE_TEXT_BOLD),
                        ExcelCell.Text(roleLabel, STYLE_TEXT),
                        ExcelCell.Percentage(p.profitSharePercentage),
                        ExcelCell.CurrencyInr(p.periodEarnedProfitShare),
                        ExcelCell.CurrencyInr(p.periodPersonalInvestmentsIPaid),
                        ExcelCell.CurrencyInr(p.periodTotalWithdrawals),
                        ExcelCell.CurrencyInr(p.periodNetEntitlementChange),
                        ExcelCell.CurrencyInr(p.cumulativeLiveEntitlement, bold = true),
                        ExcelCell.CurrencyInr(p.periodAttributedWorkBilled)
                    )
                )
            )
        }
        val sheet7LastDataRow = sheet7Rows.size
        sheet7Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${ps.periodAccounts.size} Partners)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Percentage(ps.periodAccounts.sumOf { it.profitSharePercentage }, bold = true),
                    ExcelCell.CurrencyInr(ps.periodAccounts.sumOf { it.periodEarnedProfitShare }, bold = true),
                    ExcelCell.CurrencyInr(ps.periodAccounts.sumOf { it.periodPersonalInvestmentsIPaid }, bold = true),
                    ExcelCell.CurrencyInr(ps.periodAccounts.sumOf { it.periodTotalWithdrawals }, bold = true),
                    ExcelCell.CurrencyInr(ps.periodAccounts.sumOf { it.periodNetEntitlementChange }, bold = true),
                    ExcelCell.CurrencyInr(ps.periodAccounts.sumOf { it.cumulativeLiveEntitlement }, bold = true),
                    ExcelCell.CurrencyInr(ps.periodAccounts.sumOf { it.periodAttributedWorkBilled }, bold = true)
                )
            )
        )
        val sheet7 = ExcelSheetSpec(
            name = "7. Partner Accounts",
            columnWidths = listOf(24.0, 18.0, 16.0, 22.0, 22.0, 22.0, 22.0, 26.0, 22.0),
            rows = sheet7Rows,
            freezeTopRows = sheet7HeaderIdx,
            autoFilterHeaderRow = sheet7HeaderIdx,
            autoFilterLastRow = sheet7LastDataRow.coerceAtLeast(sheet7HeaderIdx)
        )

        // ---------------------------------------------------------------------
        // Sheet 8: 8. Cash Reconciliation
        // ---------------------------------------------------------------------
        val sheet8Rows = mutableListOf<ExcelRowSpec>()
        sheet8Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "CASH DETAILS",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = "Opening Status: ${cash.openingCashBalance.plainDisplayText(isTamil, { "₹$it" }, isClosing = false)}"
            )
        )
        sheet8Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("STEP", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CASH MOVEMENT DESCRIPTION", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT / STATUS (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val sheet8HeaderIdx = sheet8Rows.size

        fun addCashRow(step: String, desc: String, cell: ExcelCell, basis: String) {
            sheet8Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text(step, STYLE_TEXT),
                        ExcelCell.Text(desc, STYLE_TEXT_BOLD),
                        cell,
                        ExcelCell.Text(basis, STYLE_TEXT)
                    )
                )
            )
        }

        val openNote8 = when (cash.openingCashBalance) {
            is CashBalanceStatus.Verified -> if (cash.openingCashBalance.isReconstructed) "Reconstructed from dated shared cash confirmation and saved records" else "Physically verified starting cash"
            is CashBalanceStatus.Recorded -> "Calculated automatically from saved entries before period start"
            is CashBalanceStatus.Unverified -> "Needs checking before opening cash can be established"
        }
        val closeNote8 = when (cash.closingCashBalance) {
            is CashBalanceStatus.Verified -> "Established Opening Cash + Recorded Cash Movement"
            is CashBalanceStatus.Recorded -> "Opening Cash + Recorded Cash Movement (from saved records)"
            is CashBalanceStatus.Unverified -> "Needs checking before closing cash can be established"
        }
        if (!snapshot.metadata.period.isOverall) {
            addCashRow("1. Opening Cash", "Opening Cash (Start of Period)", ExcelCell.CashStatus(cash.openingCashBalance, bold = true, isTamil = isTamil, isClosing = false), openNote8)
        }
        addCashRow("2. Cash Received (+)", "+ Cash Received in Period", ExcelCell.CurrencyInr(cash.verifiedCashInflows), "Saved cash receipts by collection date")
        addCashRow("3. Expenses Paid from Cash (-)", "- Expenses Paid from Cash", ExcelCell.CurrencyInr(-cash.verifiedBusinessCashOutflows), "Excludes expenses paid personally by Partners")
        addCashRow("4. Money Taken by Partners (-)", "- Money Taken by Partners", ExcelCell.CurrencyInr(-cash.verifiedWithdrawalsOutflows), "Saved Partner payouts in period")
        addCashRow("5. Cash Corrections (±)", "± Cash Corrections (${cash.adjustmentsCount})", ExcelCell.CurrencyInr(cash.verifiedCashAdjustments), "Saved cloud cash corrections in period")
        addCashRow("6. Cash Movement", "Cash Increased or Decreased", ExcelCell.CurrencyInr(cash.verifiedNetCashMovement, bold = true), "Cash received - Expenses paid from cash - Money taken by Partners ± Cash corrections")
        addCashRow("7. Closing Cash", "Closing Cash (End of Period)", ExcelCell.CashStatus(cash.closingCashBalance, bold = true, isTamil = isTamil, isClosing = true), closeNote8)
        addCashRow("8. Cash Basis", "Cash Balance Basis", ExcelCell.Text(com.example.ui.util.PlainCashStatusFormatter.statusBadgeLabel(cash.closingCashBalance, isTamil), STYLE_TEXT_BOLD), "Distinguishes saved-record running cash from physical drawer confirmation")
        addCashRow("9. Bank / UPI Reference", "Bank / UPI Receipts in Period", ExcelCell.CurrencyInr(cash.nonCashCollectionsInPeriod), "Included in Collections & Profit; tracked separately from physical cash")

        val sheet8 = ExcelSheetSpec(
            name = "8. Cash Reconciliation",
            columnWidths = listOf(24.0, 44.0, 24.0, 56.0),
            rows = sheet8Rows,
            freezeTopRows = sheet8HeaderIdx,
            autoFilterHeaderRow = sheet8HeaderIdx,
            autoFilterLastRow = sheet8Rows.size
        )

        // ---------------------------------------------------------------------
        // Sheet 9: 9. Tractor Performance
        // ---------------------------------------------------------------------
        val sheet9Rows = mutableListOf<ExcelRowSpec>()
        val tractorLabels = (
            ws.schedule.map { it.tractorLabel.ifBlank { "Unassigned Tractor" } } +
                es.schedule.mapNotNull { it.tractorLabel.takeIf { lbl -> lbl.isNotBlank() } }
            ).distinct().sorted()

        sheet9Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "TRACTOR UTILIZATION, BILLING & EXPENSE PERFORMANCE",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = "${tractorLabels.size} Active Tractor(s) in Period"
            )
        )
        sheet9Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TRACTOR LABEL", STYLE_TABLE_HEADER),
                    ExcelCell.Text("JOBS COUNT", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DURATION (MIN)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DURATION HOURS", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK BILLED (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PAID ON JOBS (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PENDING ON JOBS (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TRACTOR EXPENSES (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NET CONTRIBUTION (INR)", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val sheet9HeaderIdx = sheet9Rows.size
        tractorLabels.forEach { tLabel ->
            val tJobs = ws.schedule.filter { (it.tractorLabel.ifBlank { "Unassigned Tractor" }) == tLabel }
            val tExps = es.schedule.filter { it.tractorLabel == tLabel }
            val tDurMin = tJobs.sumOf { it.durationMinutes }
            val tBilled = tJobs.sumOf { it.totalBilled }
            val tPaid = tJobs.sumOf { it.currentPaidOnJob }
            val tDue = tJobs.sumOf { it.currentPendingOnJob }
            val tExpNet = tExps.sumOf { if (it.isRefund) -abs(it.amount) else it.amount }
            val tNet = tBilled - tExpNet
            sheet9Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text(tLabel, STYLE_TEXT_BOLD),
                        ExcelCell.IntegerNum(tJobs.size.toLong()),
                        ExcelCell.IntegerNum(tDurMin),
                        ExcelCell.Text(WorkBillingCalculator.formatDuration(tDurMin), STYLE_TEXT),
                        ExcelCell.CurrencyInr(tBilled),
                        ExcelCell.CurrencyInr(tPaid),
                        ExcelCell.CurrencyInr(tDue),
                        ExcelCell.CurrencyInr(tExpNet),
                        ExcelCell.CurrencyInr(tNet, bold = true)
                    )
                )
            )
        }
        val sheet9LastDataRow = sheet9Rows.size
        val totalTractorExp = es.schedule.filter { it.tractorLabel.isNotBlank() }.sumOf { if (it.isRefund) -abs(it.amount) else it.amount }
        sheet9Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${tractorLabels.size} Tractors)", STYLE_TEXT_BOLD),
                    ExcelCell.IntegerNum(ws.jobCount.toLong(), bold = true),
                    ExcelCell.IntegerNum(ws.totalDurationMinutes, bold = true),
                    ExcelCell.Text(WorkBillingCalculator.formatDuration(ws.totalDurationMinutes), STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(ws.totalWorkBilled, bold = true),
                    ExcelCell.CurrencyInr(ws.currentPaidOnPeriodWork, bold = true),
                    ExcelCell.CurrencyInr(ws.currentUnpaidOnPeriodWork, bold = true),
                    ExcelCell.CurrencyInr(totalTractorExp, bold = true),
                    ExcelCell.CurrencyInr(ws.totalWorkBilled - totalTractorExp, bold = true)
                )
            )
        )
        val sheet9 = ExcelSheetSpec(
            name = "9. Tractor Performance",
            columnWidths = listOf(24.0, 14.0, 16.0, 16.0, 20.0, 20.0, 20.0, 22.0, 22.0),
            rows = sheet9Rows,
            freezeTopRows = sheet9HeaderIdx,
            autoFilterHeaderRow = sheet9HeaderIdx,
            autoFilterLastRow = sheet9LastDataRow.coerceAtLeast(sheet9HeaderIdx)
        )

        // ---------------------------------------------------------------------
        // Sheet 10: 10. Adjustments and Audit
        // ---------------------------------------------------------------------
        val sheet10Rows = mutableListOf<ExcelRowSpec>()
        sheet10Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "CASH BALANCE ADJUSTMENTS & AUDIT TRAIL IN PERIOD",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = "${cash.adjustmentSchedule.size} Confirmed Adjustment Revision(s)"
            )
        )
        sheet10Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("REVISION #", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CONFIRMED AT (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ACTOR NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("BEFORE AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DELTA AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AFTER AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("REASON / AUDIT NOTE", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val sheet10HeaderIdx = sheet10Rows.size
        cash.adjustmentSchedule.forEach { adj ->
            sheet10Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(adj.revision),
                        ExcelCell.IstDateTime(adj.confirmedAt),
                        ExcelCell.Text(adj.actorName.ifBlank { adj.actorUid }, STYLE_TEXT_BOLD),
                        ExcelCell.CurrencyInr(adj.beforeAmount),
                        ExcelCell.CurrencyInr(adj.deltaAmount, bold = true),
                        ExcelCell.CurrencyInr(adj.afterAmount),
                        ExcelCell.Text(adj.reason.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val sheet10LastDataRow = sheet10Rows.size
        sheet10Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${cash.adjustmentSchedule.size} Revisions)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(cash.verifiedCashAdjustments, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text(
                        if (cash.pendingCashAdjustmentsExcluded != 0.0) "Excluded Pending Delta: ${cash.pendingCashAdjustmentsExcluded}" else "All period revisions confirmed",
                        STYLE_TEXT_BOLD
                    )
                )
            )
        )
        val sheet10 = ExcelSheetSpec(
            name = "10. Adjustments and Audit",
            columnWidths = listOf(14.0, 22.0, 22.0, 20.0, 20.0, 20.0, 34.0),
            rows = sheet10Rows,
            freezeTopRows = sheet10HeaderIdx,
            autoFilterHeaderRow = sheet10HeaderIdx,
            autoFilterLastRow = sheet10LastDataRow.coerceAtLeast(sheet10HeaderIdx)
        )

        // ---------------------------------------------------------------------
        // Sheet 11: 11. Criteria and Limitations (<= 31 chars; full title in banner)
        // ---------------------------------------------------------------------
        val sheet11Rows = mutableListOf<ExcelRowSpec>()
        sheet11Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "11. Report Criteria and Limitations",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = "Disclosures, Policies & Data Completeness"
            )
        )
        sheet11Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("SECTION / POLICY", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DISCLOSURE OR LIMITATION STATEMENT", STYLE_TABLE_HEADER),
                    ExcelCell.Text("STATUS / COUNT", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val sheet11HeaderIdx = sheet11Rows.size

        val disclosureLines = collectDisclosureLines(
            disclosure = snapshot.disclosure,
            isTamil = isTamil,
            extraLines = snapshot.metadata.reportingCriteriaNotes
        )
        disclosureLines.forEachIndexed { idx, line ->
            sheet11Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("Disclosure #${idx + 1}", STYLE_TEXT_BOLD),
                        ExcelCell.Text(line, STYLE_DISCLOSURE_WARNING),
                        ExcelCell.Text("ACTIVE NOTICE", STYLE_TEXT)
                    )
                )
            )
        }

        val p = snapshot.disclosure.pendingAndRejected
        sheet11Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Pending Unsynced Jobs", STYLE_TEXT),
                    ExcelCell.Text("Unsynced job entries excluded from confirmed Work Billed totals", STYLE_TEXT),
                    ExcelCell.IntegerNum(p.pendingJobCount.toLong())
                )
            )
        )
        sheet11Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Pending Unsynced Payments", STYLE_TEXT),
                    ExcelCell.Text("Unsynced payment receipts excluded from confirmed Collections totals", STYLE_TEXT),
                    ExcelCell.IntegerNum(p.pendingPaymentCount.toLong())
                )
            )
        )
        sheet11Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Pending Unsynced Expenses", STYLE_TEXT),
                    ExcelCell.Text("Unsynced expense entries excluded from confirmed Operating Expenses", STYLE_TEXT),
                    ExcelCell.IntegerNum(p.pendingExpenseCount.toLong())
                )
            )
        )
        sheet11Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Pending Unsynced Withdrawals", STYLE_TEXT),
                    ExcelCell.Text("Unsynced withdrawals excluded from confirmed Partner Withdrawals", STYLE_TEXT),
                    ExcelCell.IntegerNum(p.pendingWithdrawalCount.toLong())
                )
            )
        )
        sheet11Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Rejected / Blocked Queue Operations", STYLE_TEXT),
                    ExcelCell.Text("Operations in sync queue requiring Owner/Partner review", STYLE_TEXT),
                    ExcelCell.IntegerNum((p.rejectedQueueOpCount + p.blockedQueueOpCount).toLong())
                )
            )
        )
        sheet11Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Time Zone Policy", STYLE_TEXT),
                    ExcelCell.Text("All calendar boundaries, work dates, and collection timestamps are evaluated in Asia/Kolkata (IST).", STYLE_TEXT),
                    ExcelCell.Text("IST (UTC+05:30)", STYLE_TEXT_BOLD)
                )
            )
        )

        val sheet11 = ExcelSheetSpec(
            name = "11. Criteria and Limitations",
            columnWidths = listOf(28.0, 72.0, 20.0),
            rows = sheet11Rows,
            freezeTopRows = sheet11HeaderIdx,
            autoFilterHeaderRow = sheet11HeaderIdx,
            autoFilterLastRow = sheet11Rows.size
        )

        return ExcelWorkbookSpec(
            title = "$bizName - Monthly Business Statement ($periodLabel)",
            sheets = listOf(
                sheet1,
                sheet2,
                sheet3,
                sheet4,
                sheet5,
                sheet6,
                sheet7,
                sheet8,
                sheet9,
                sheet10,
                sheet11
            )
        )
    }

    // =========================================================================
    // 2. BUSINESS OVERVIEW WORKBOOK
    // =========================================================================
    fun buildBusinessOverviewWorkbook(
        overview: BusinessOverviewSnapshot,
        settings: AppSettingsEntity,
        scopeLabel: String = "Whole Business",
        selectedMemberLabel: String = "All Partners"
    ): ExcelWorkbookSpec {
        val stmt = overview.statement
        val isTamil = settings.language.equals("ta", ignoreCase = true) || stmt.metadata.isTamil
        val bizName = settings.businessName.ifBlank { stmt.metadata.businessName.ifBlank { "AIDHUNT TRAC" } }
        val contact = contactLine(settings)
        val periodLabel = stmt.metadata.period.label(isTamil)
        val genMillis = stmt.metadata.generatedAtMillis
        val filtersLabel = "Scope: $scopeLabel • Member: $selectedMemberLabel • Period: $periodLabel"

        // Sheet 1: Overview & Partner Breakdown
        val rows = mutableListOf<ExcelRowSpec>()
        rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "வணிக மேலோட்ட அறிக்கை (Business Overview)" else "BUSINESS OVERVIEW & PARTNER PERFORMANCE REPORT",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filtersLabel,
                recordCountSummary = "${overview.partnerBreakdowns.size} Members | ${stmt.workSummary.jobCount} Jobs | ${stmt.collectionSummary.receiptCount} Receipts"
            )
        )

        val displayedCollected = if (stmt.metadata.period.isOverall) {
            stmt.collectionSummary.totalIncludingUndatedForOverall
        } else {
            stmt.collectionSummary.datedTotalCollected
        }
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("SUMMARY METRICS", STYLE_SECTION_HEADER), ExcelCell.Text("VALUE (INR)", STYLE_SECTION_HEADER))))
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Total Recorded", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(stmt.workSummary.totalWorkBilled, bold = true))))
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Total Collected", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(displayedCollected, bold = true))))
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Expenses Paid from Cash", STYLE_TEXT), ExcelCell.CurrencyInr(stmt.profitability.businessPaidExpensesNet))))
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Expenses Paid Personally by Partners", STYLE_TEXT), ExcelCell.CurrencyInr(stmt.profitability.personallyFundedExpensesNet))))
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Total Operating Expenses", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(stmt.profitability.totalOperatingExpensesNet, bold = true))))
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Business Profit", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(stmt.profitability.totalOperatingNet, bold = true))))
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Digital Receipts (UPI / Bank)", STYLE_TEXT), ExcelCell.CurrencyInr(stmt.cashReconciliation.nonCashCollectionsInPeriod))))
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Partner Withdrawal", STYLE_TEXT), ExcelCell.CurrencyInr(stmt.withdrawalSummary.totalWithdrawals))))
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Available Business Balance", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(overview.availableBusinessCash, bold = true))))
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Total Due", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(stmt.receivablesSummary.liveTotalCustomerDues, bold = true))))
        if (!stmt.metadata.period.isOverall) {
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Opening Cash", STYLE_TEXT), ExcelCell.CashStatus(stmt.cashReconciliation.openingCashBalance, bold = true, isTamil = isTamil, isClosing = false))))
        }
        rows.add(ExcelRowSpec(listOf(ExcelCell.Text("Closing Cash", STYLE_TEXT), ExcelCell.CashStatus(stmt.cashReconciliation.closingCashBalance, bold = true, isTamil = isTamil, isClosing = true))))

        collectDisclosureLines(stmt.disclosure, isTamil, stmt.metadata.reportingCriteriaNotes).forEach { notice ->
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text("DISCLOSURE", STYLE_DISCLOSURE_WARNING), ExcelCell.Text(notice, STYLE_DISCLOSURE_WARNING))))
        }

        rows.add(ExcelRowSpec(emptyList(), heightPoints = 10.0))
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("PARTNER NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ROLE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK BILLED (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("COLLECTED (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PENDING DUE (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("I PAID EXPENSES (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WITHDRAWN (INR)", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val tableHeaderIdx = rows.size
        val isMultiPartnerOverview = overview.partnerBreakdowns.count {
            com.example.data.auth.RoleUtils.normalizeRole(it.role) in setOf(
                com.example.data.auth.RoleUtils.ROLE_OWNER,
                com.example.data.auth.RoleUtils.ROLE_PARTNER
            )
        } > 1
        overview.partnerBreakdowns.forEach { b ->
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text(b.partnerName, STYLE_TEXT_BOLD),
                        ExcelCell.Text(formatDisplayRole(b.role, isTamil, isMultiPartnerOverview), STYLE_TEXT),
                        ExcelCell.CurrencyInr(b.recorded),
                        ExcelCell.CurrencyInr(b.received),
                        ExcelCell.CurrencyInr(b.due),
                        ExcelCell.CurrencyInr(b.expenses),
                        ExcelCell.CurrencyInr(b.withdrawals)
                    )
                )
            )
        }
        val lastDataRow = rows.size
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${overview.partnerBreakdowns.size} Members)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(overview.partnerBreakdowns.sumOf { it.recorded }, bold = true),
                    ExcelCell.CurrencyInr(overview.partnerBreakdowns.sumOf { it.received }, bold = true),
                    ExcelCell.CurrencyInr(overview.partnerBreakdowns.sumOf { it.due }, bold = true),
                    ExcelCell.CurrencyInr(overview.partnerBreakdowns.sumOf { it.expenses }, bold = true),
                    ExcelCell.CurrencyInr(overview.partnerBreakdowns.sumOf { it.withdrawals }, bold = true)
                )
            )
        )

        val overviewSheet = ExcelSheetSpec(
            name = "Business Overview",
            columnWidths = listOf(28.0, 20.0, 20.0, 20.0, 20.0, 22.0, 20.0),
            rows = rows,
            freezeTopRows = 4,
            autoFilterHeaderRow = tableHeaderIdx,
            autoFilterLastRow = lastDataRow.coerceAtLeast(tableHeaderIdx)
        )

        // Sheet 2: Scoped Work Schedule
        val workWorkbook = buildMonthlyBusinessStatementWorkbook(stmt, settings, filtersLabel)
        val scopedJobsSheet = workWorkbook.sheets[1].copy(name = "Scoped Work Schedule")

        return ExcelWorkbookSpec(
            title = "$bizName - Business Overview ($periodLabel)",
            sheets = listOf(overviewSheet, scopedJobsSheet)
        )
    }

    // =========================================================================
    // 3. CUSTOMER CREDIT DUES WORKBOOK (Pending Due, Fully Paid, or All Accounts)
    // =========================================================================
    fun buildCustomerCreditDuesWorkbook(
        customers: List<CustomerEntity>,
        settings: AppSettingsEntity,
        duesSnapshot: CustomerDuesSnapshot? = null,
        statusFilterLabel: String = "Exported Accounts",
        partnerFilterLabel: String = "All Partners",
        dateFilterLabel: String = "Overall (All-Time)",
        sortLabel: String = "Highest Due",
        searchQuery: String = ""
    ): ExcelWorkbookSpec {
        val isTamil = settings.language == "ta" || (duesSnapshot?.metadata?.isTamil == true)
        val bizName = settings.businessName.ifBlank { duesSnapshot?.metadata?.businessName ?: "AIDHUNT TRAC" }
        val contact = contactLine(settings)
        val periodLabel = duesSnapshot?.metadata?.period?.label(isTamil) ?: dateFilterLabel
        val genMillis = duesSnapshot?.metadata?.generatedAtMillis ?: System.currentTimeMillis()

        val exportedTotalBilled = customers.sumOf { it.totalBilled }
        val exportedTotalPaid = customers.sumOf { it.totalPaid }
        val exportedTotalDue = customers.sumOf { it.balanceDue }
        val pendingCount = customers.count { it.balanceDue > 0.005 }
        val fullyPaidCount = customers.size - pendingCount

        val filterParts = buildList {
            add("Status: $statusFilterLabel")
            add("Partner: $partnerFilterLabel")
            add("Date: $periodLabel")
            add("Sort: $sortLabel")
            if (searchQuery.isNotBlank()) add("Search: \"$searchQuery\"")
        }

        val rows = mutableListOf<ExcelRowSpec>()
        rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "வாடிக்கையாளர் நிலுவை மற்றும் கணக்கு அறிக்கை" else "CUSTOMER CREDIT DUE & ACCOUNT SUMMARY REPORT",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filterParts.joinToString(" • "),
                recordCountSummary = "${customers.size} Customer Accounts ($pendingCount Pending Due, $fullyPaidCount Fully Paid)"
            )
        )

        // Summary KPI rows
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Exported Accounts Count", STYLE_TEXT_BOLD),
                    ExcelCell.IntegerNum(customers.size.toLong(), bold = true),
                    ExcelCell.Text("Exported Total Billed", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(exportedTotalBilled, bold = true),
                    ExcelCell.Text("Exported Total Paid", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(exportedTotalPaid, bold = true),
                    ExcelCell.Text("Exported Balance Due", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(exportedTotalDue, bold = true)
                )
            )
        )

        if (duesSnapshot != null) {
            val extra = listOfNotNull(duesSnapshot.historicalBalanceNote.takeIf { it.isNotBlank() })
            collectDisclosureLines(duesSnapshot.disclosure, isTamil, extra).forEach { notice ->
                rows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.Text("DISCLOSURE", STYLE_DISCLOSURE_WARNING),
                            ExcelCell.Text(notice, STYLE_DISCLOSURE_WARNING)
                        )
                    )
                )
            }
        }

        rows.add(ExcelRowSpec(emptyList(), heightPoints = 8.0))
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("#", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CUSTOMER ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CUSTOMER NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PHONE NUMBER", STYLE_TABLE_HEADER),
                    ExcelCell.Text("VILLAGE / LOCATION", STYLE_TABLE_HEADER),
                    ExcelCell.Text("LAST JOB DATE (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TOTAL BILLED (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TOTAL PAID (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("BALANCE DUE (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ACCOUNT STATUS", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val headerRowIdx = rows.size

        customers.forEachIndexed { idx, c ->
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum((idx + 1).toLong()),
                        ExcelCell.IntegerNum(c.id),
                        ExcelCell.Text(c.name, STYLE_TEXT_BOLD),
                        ExcelCell.Text(c.phone.ifBlank { "-" }, STYLE_TEXT),
                        ExcelCell.Text(c.location.ifBlank { "-" }, STYLE_TEXT),
                        ExcelCell.IstDate(c.updatedAt.takeIf { it > 0L } ?: c.createdAt),
                        ExcelCell.CurrencyInr(c.totalBilled),
                        ExcelCell.CurrencyInr(c.totalPaid),
                        ExcelCell.CurrencyInr(c.balanceDue, bold = c.balanceDue > 0.005),
                        ExcelCell.Text(if (c.balanceDue > 0.005) "PENDING DUE" else "FULLY PAID", STYLE_TEXT)
                    )
                )
            )
        }
        val lastDataRow = rows.size
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL", STYLE_TEXT_BOLD),
                    ExcelCell.IntegerNum(customers.size.toLong(), bold = true),
                    ExcelCell.Text("${customers.size} Customers ($pendingCount Due / $fullyPaidCount Paid)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(exportedTotalBilled, bold = true),
                    ExcelCell.CurrencyInr(exportedTotalPaid, bold = true),
                    ExcelCell.CurrencyInr(exportedTotalDue, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )

        val sheet = ExcelSheetSpec(
            name = "Customer Credit Dues",
            columnWidths = listOf(8.0, 14.0, 26.0, 18.0, 22.0, 18.0, 20.0, 20.0, 20.0, 16.0),
            rows = rows,
            freezeTopRows = headerRowIdx,
            autoFilterHeaderRow = headerRowIdx,
            autoFilterLastRow = lastDataRow.coerceAtLeast(headerRowIdx)
        )

        return ExcelWorkbookSpec(
            title = "$bizName - Customer Credit Dues",
            sheets = listOf(sheet)
        )
    }

    // =========================================================================
    // 4. INDIVIDUAL CUSTOMER STATEMENT WORKBOOK (Work Billed + Payment Receipts)
    // =========================================================================
    fun buildCustomerStatementWorkbook(
        customer: CustomerEntity,
        jobs: List<JobEntryEntity>,
        payments: List<PaymentEntity> = emptyList(),
        settings: AppSettingsEntity,
        filterLabel: String = "All Confirmed Transactions"
    ): ExcelWorkbookSpec {
        val isTamil = settings.language == "ta"
        val bizName = settings.businessName.ifBlank { "AIDHUNT TRAC" }
        val contact = contactLine(settings)
        val genMillis = System.currentTimeMillis()
        val sortedJobs = jobs.sortedByDescending { it.startTimeMillis }
        val activePayments = payments
            .filter { it.customerId == customer.id && it.status.equals("ACTIVE", ignoreCase = true) && it.isSynced }
            .sortedByDescending { it.collectedAt }

        val jobsBilledTotal = if (sortedJobs.isNotEmpty()) sortedJobs.sumOf { it.totalAmount } else customer.totalBilled
        val jobsPaidTotal = if (sortedJobs.isNotEmpty()) sortedJobs.sumOf { it.amountReceived } else customer.totalPaid
        val jobsDueTotal = if (sortedJobs.isNotEmpty()) sortedJobs.sumOf { it.pendingAmount } else customer.balanceDue
        val totalDurationMin = sortedJobs.sumOf { it.durationMinutes }

        // Sheet 1: Customer Work Billed History
        val workRows = mutableListOf<ExcelRowSpec>()
        workRows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "வாடிக்கையாளர் கணக்கு அறிக்கை — ${customer.name}" else "CUSTOMER STATEMENT OF ACCOUNT — ${customer.name}",
                periodLabel = filterLabel,
                generatedAtMillis = genMillis,
                filtersLabel = "Customer: ${customer.name} (${customer.phone.ifBlank { "No phone" }}) • Village: ${customer.location.ifBlank { "N/A" }}",
                recordCountSummary = "${sortedJobs.size} Work Entries | ${activePayments.size} Explicit Payment Receipts"
            )
        )
        workRows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Account Total Billed", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(customer.totalBilled, bold = true),
                    ExcelCell.Text("Account Total Paid", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(customer.totalPaid, bold = true),
                    ExcelCell.Text("Outstanding Balance Due", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(customer.balanceDue, bold = true)
                )
            )
        )
        workRows.add(ExcelRowSpec(emptyList(), heightPoints = 8.0))
        workRows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("JOB ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK DATE (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK TYPE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TRACTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("OPERATOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DURATION (MIN)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DURATION LABEL", STYLE_TABLE_HEADER),
                    ExcelCell.Text("HOURLY RATE (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TOTAL BILLED (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PAID ON JOB (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PENDING DUE (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val workHeaderIdx = workRows.size
        sortedJobs.forEach { job ->
            workRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(job.id),
                        ExcelCell.IstDate(job.startTimeMillis),
                        ExcelCell.Text(job.workType, STYLE_TEXT_BOLD),
                        ExcelCell.Text(job.tractorLabel, STYLE_TEXT),
                        ExcelCell.Text(job.operatorName, STYLE_TEXT),
                        ExcelCell.IntegerNum(job.durationMinutes),
                        ExcelCell.Text(WorkBillingCalculator.formatDuration(job.durationMinutes), STYLE_TEXT),
                        ExcelCell.CurrencyInr(job.hourlyRate),
                        ExcelCell.CurrencyInr(job.totalAmount, bold = true),
                        ExcelCell.CurrencyInr(job.amountReceived),
                        ExcelCell.CurrencyInr(job.pendingAmount, bold = job.pendingAmount > 0.005),
                        ExcelCell.Text(job.notes.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val workLastDataIdx = workRows.size
        workRows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${sortedJobs.size} Jobs)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.IntegerNum(totalDurationMin, bold = true),
                    ExcelCell.Text(WorkBillingCalculator.formatDuration(totalDurationMin), STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(jobsBilledTotal, bold = true),
                    ExcelCell.CurrencyInr(jobsPaidTotal, bold = true),
                    ExcelCell.CurrencyInr(jobsDueTotal, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )

        val workSheet = ExcelSheetSpec(
            name = "1. Work Billed History",
            columnWidths = listOf(12.0, 18.0, 20.0, 18.0, 18.0, 15.0, 16.0, 18.0, 18.0, 18.0, 18.0, 28.0),
            rows = workRows,
            freezeTopRows = workHeaderIdx,
            autoFilterHeaderRow = workHeaderIdx,
            autoFilterLastRow = workLastDataIdx.coerceAtLeast(workHeaderIdx)
        )

        // Sheet 2: Payment Receipts History
        val receiptRows = mutableListOf<ExcelRowSpec>()
        receiptRows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "CUSTOMER PAYMENT RECEIPTS — ${customer.name}",
                periodLabel = filterLabel,
                generatedAtMillis = genMillis,
                filtersLabel = "Customer: ${customer.name}",
                recordCountSummary = "${activePayments.size} Confirmed Payment Receipt(s)"
            )
        )
        receiptRows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("RECEIPT ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("COLLECTED AT (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PAYMENT METHOD", STYLE_TABLE_HEADER),
                    ExcelCell.Text("LINKED JOB", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TRACTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("COLLECTED BY", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val receiptHeaderIdx = receiptRows.size
        activePayments.forEach { p ->
            receiptRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(p.id),
                        ExcelCell.IstDateTime(p.collectedAt),
                        ExcelCell.Text(p.paymentMethod, STYLE_TEXT_BOLD),
                        ExcelCell.Text(if (p.jobEntryId > 0L) "Job #${p.jobEntryId}" else "Account Payment", STYLE_TEXT),
                        ExcelCell.Text(p.tractorLabel.ifBlank { "-" }, STYLE_TEXT),
                        ExcelCell.Text(p.collectedByName.ifBlank { "Partner" }, STYLE_TEXT),
                        ExcelCell.CurrencyInr(p.amount, bold = true),
                        ExcelCell.Text(p.notes.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val receiptLastDataIdx = receiptRows.size
        receiptRows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${activePayments.size} Receipts)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(activePayments.sumOf { it.amount }, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )
        val receiptSheet = ExcelSheetSpec(
            name = "2. Payment Receipts",
            columnWidths = listOf(14.0, 22.0, 18.0, 18.0, 18.0, 20.0, 20.0, 28.0),
            rows = receiptRows,
            freezeTopRows = receiptHeaderIdx,
            autoFilterHeaderRow = receiptHeaderIdx,
            autoFilterLastRow = receiptLastDataIdx.coerceAtLeast(receiptHeaderIdx)
        )

        return ExcelWorkbookSpec(
            title = "$bizName - Customer Statement (${customer.name})",
            sheets = listOf(workSheet, receiptSheet)
        )
    }

    // =========================================================================
    // 5. COLLECTION HISTORY WORKBOOK
    // =========================================================================
    fun buildCollectionHistoryWorkbook(
        payments: List<PaymentEntity>,
        jobsById: Map<Long, JobEntryEntity>,
        settings: AppSettingsEntity,
        collectionSnapshot: CollectionHistorySnapshot? = null,
        statusFilterLabel: String = "Active Collections",
        methodFilterLabel: String = "All Methods",
        dateFilterLabel: String = "Overall",
        collectorFilterLabel: String = "All Collectors",
        tractorFilterLabel: String = "All Tractors",
        searchQuery: String = ""
    ): ExcelWorkbookSpec {
        val isTamil = settings.language == "ta" || (collectionSnapshot?.metadata?.isTamil == true)
        val bizName = settings.businessName.ifBlank { collectionSnapshot?.metadata?.businessName ?: "AIDHUNT TRAC" }
        val contact = contactLine(settings)
        val periodLabel = collectionSnapshot?.metadata?.period?.label(isTamil) ?: dateFilterLabel
        val genMillis = collectionSnapshot?.metadata?.generatedAtMillis ?: System.currentTimeMillis()

        val totalAmount = payments.sumOf { it.amount }
        val cashTotal = payments.filter { it.paymentMethod.equals("Cash", ignoreCase = true) }.sumOf { it.amount }
        val nonCashTotal = totalAmount - cashTotal

        val filterParts = buildList {
            add("Status: $statusFilterLabel")
            add("Method: $methodFilterLabel")
            add("Period: $periodLabel")
            add("Collector: $collectorFilterLabel")
            add("Tractor: $tractorFilterLabel")
            if (searchQuery.isNotBlank()) add("Search: \"$searchQuery\"")
        }

        val rows = mutableListOf<ExcelRowSpec>()
        rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "வசூல் வரலாறு அறிக்கை (Collection History Report)" else "COLLECTION HISTORY & PAYMENT RECEIPTS REPORT",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filterParts.joinToString(" • "),
                recordCountSummary = "${payments.size} Receipts | Cash: $cashTotal | Non-Cash: $nonCashTotal"
            )
        )

        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Total Receipts", STYLE_TEXT_BOLD),
                    ExcelCell.IntegerNum(payments.size.toLong(), bold = true),
                    ExcelCell.Text("Total Collected", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(totalAmount, bold = true),
                    ExcelCell.Text("Cash Collected", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(cashTotal, bold = true),
                    ExcelCell.Text("Non-Cash Collected", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(nonCashTotal, bold = true)
                )
            )
        )

        if (collectionSnapshot != null) {
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("Collected for Current Period Work", STYLE_TEXT),
                        ExcelCell.CurrencyInr(collectionSnapshot.collectionSummary.collectedForCurrentPeriodWork),
                        ExcelCell.Text("Collected for Prior Period Dues", STYLE_TEXT),
                        ExcelCell.CurrencyInr(collectionSnapshot.collectionSummary.collectedForPriorPeriodDues)
                    )
                )
            )
            collectDisclosureLines(collectionSnapshot.disclosure, isTamil, collectionSnapshot.metadata.reportingCriteriaNotes).forEach { notice ->
                rows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.Text("DISCLOSURE", STYLE_DISCLOSURE_WARNING),
                            ExcelCell.Text(notice, STYLE_DISCLOSURE_WARNING)
                        )
                    )
                )
            }
        }

        rows.add(ExcelRowSpec(emptyList(), heightPoints = 8.0))
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("RECEIPT ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("COLLECTED AT (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("RECEIPT REF", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CUSTOMER NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("LINKED JOB", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK DATE (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PAYMENT METHOD", STYLE_TABLE_HEADER),
                    ExcelCell.Text("STATUS", STYLE_TABLE_HEADER),
                    ExcelCell.Text("COLLECTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TRACTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val headerRowIdx = rows.size

        payments.forEach { p ->
            val linkedJob = jobsById[p.jobEntryId]
            val jobLabel = when {
                linkedJob != null -> "Job #${linkedJob.id}"
                p.jobEntryId > 0L -> "Job #${p.jobEntryId}"
                else -> "Account Receipt"
            }
            val workDateCell = if (linkedJob != null && linkedJob.startTimeMillis > 0L) {
                ExcelCell.IstDate(linkedJob.startTimeMillis)
            } else {
                ExcelCell.Text("-", STYLE_TEXT)
            }
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(p.id),
                        ExcelCell.IstDateTime(p.collectedAt),
                        ExcelCell.Text("R#${p.id} • ${ExcelWorkbookEngine.formatIstDateTimeText(p.collectedAt)}", STYLE_TEXT),
                        ExcelCell.Text(p.customerName.ifBlank { linkedJob?.customerName ?: "Customer #${p.customerId}" }, STYLE_TEXT_BOLD),
                        ExcelCell.Text(jobLabel, STYLE_TEXT),
                        workDateCell,
                        ExcelCell.Text(p.paymentMethod, STYLE_TEXT),
                        ExcelCell.Text(p.status.uppercase(), STYLE_TEXT),
                        ExcelCell.Text(p.collectedByName.ifBlank { "Partner" }, STYLE_TEXT),
                        ExcelCell.Text(p.tractorLabel.ifBlank { linkedJob?.tractorLabel ?: "-" }, STYLE_TEXT),
                        ExcelCell.CurrencyInr(p.amount, bold = true),
                        ExcelCell.Text(p.notes.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val lastDataRow = rows.size
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${payments.size} Receipts)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("Cash:", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(cashTotal, bold = true),
                    ExcelCell.Text("Non-Cash:", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(nonCashTotal, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(totalAmount, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )

        val sheet = ExcelSheetSpec(
            name = "Collection History",
            columnWidths = listOf(13.0, 20.0, 26.0, 24.0, 16.0, 16.0, 16.0, 14.0, 18.0, 18.0, 20.0, 28.0),
            rows = rows,
            freezeTopRows = headerRowIdx,
            autoFilterHeaderRow = headerRowIdx,
            autoFilterLastRow = lastDataRow.coerceAtLeast(headerRowIdx)
        )

        return ExcelWorkbookSpec(
            title = "$bizName - Collection History ($periodLabel)",
            sheets = listOf(sheet)
        )
    }

    // =========================================================================
    // 6. EXPENSES REPORT WORKBOOK (Funding Source Split + Category Sheet + 500+ Rows)
    // =========================================================================
    fun buildExpensesReportWorkbook(
        expenses: List<ExpenseEntity>,
        settings: AppSettingsEntity,
        filterDescription: String,
        expensesSnapshot: ExpensesReportSnapshot? = null
    ): ExcelWorkbookSpec {
        val isTamil = settings.language == "ta" || (expensesSnapshot?.metadata?.isTamil == true)
        val bizName = settings.businessName.ifBlank { expensesSnapshot?.metadata?.businessName ?: "AIDHUNT TRAC" }
        val contact = contactLine(settings)
        val periodLabel = expensesSnapshot?.metadata?.period?.label(isTamil) ?: filterDescription
        val genMillis = expensesSnapshot?.metadata?.generatedAtMillis ?: System.currentTimeMillis()

        val totalExpense = expenses.sumOf { it.amount }
        val avgExpense = if (expenses.isNotEmpty()) totalExpense / expenses.size else 0.0
        val lowestExpense = expenses.minOfOrNull { it.amount } ?: 0.0
        val highestExpense = expenses.maxOfOrNull { it.amount } ?: 0.0

        val bizPaidTotal = expensesSnapshot?.expenseSummary?.businessPaid?.netAmount
            ?: expenses.filter { it.paidBy.equals("Business Paid", ignoreCase = true) }.sumOf { it.amount }
        val iPaidTotal = expensesSnapshot?.expenseSummary?.personallyFundedIPaid?.netAmount
            ?: expenses.filter { it.paidBy.equals("I Paid", ignoreCase = true) }.sumOf { it.amount }
        val loanFundedTotal = expensesSnapshot?.expenseSummary?.loanFunded?.netAmount
            ?: expenses.filter { it.paidBy.contains("Loan", ignoreCase = true) }.sumOf { it.amount }

        // Sheet 1: Expense Transactions
        val rows = mutableListOf<ExcelRowSpec>()
        rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "செலவு தணிக்கை மற்றும் நிதி மூல அறிக்கை" else "EXPENSE AUDIT & FUNDING SOURCE REPORT",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filterDescription,
                recordCountSummary = "${expenses.size} Confirmed Expense Entries"
            )
        )

        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Total Operating Expenses", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(totalExpense, bold = true),
                    ExcelCell.Text("Business Paid (Cash Outflow)", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(bizPaidTotal, bold = true),
                    ExcelCell.Text("Partner Personal (I Paid)", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(iPaidTotal, bold = true),
                    ExcelCell.Text("Loan Funded", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(loanFundedTotal)
                )
            )
        )
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Expense Count", STYLE_TEXT),
                    ExcelCell.IntegerNum(expenses.size.toLong(), bold = true),
                    ExcelCell.Text("Average Expense", STYLE_TEXT),
                    ExcelCell.CurrencyInr(avgExpense),
                    ExcelCell.Text("Lowest Entry", STYLE_TEXT),
                    ExcelCell.CurrencyInr(lowestExpense),
                    ExcelCell.Text("Highest Entry", STYLE_TEXT),
                    ExcelCell.CurrencyInr(highestExpense)
                )
            )
        )

        if (expensesSnapshot != null) {
            collectDisclosureLines(expensesSnapshot.disclosure, isTamil, expensesSnapshot.metadata.reportingCriteriaNotes).forEach { notice ->
                rows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.Text("DISCLOSURE", STYLE_DISCLOSURE_WARNING),
                            ExcelCell.Text(notice, STYLE_DISCLOSURE_WARNING)
                        )
                    )
                )
            }
        }

        rows.add(ExcelRowSpec(emptyList(), heightPoints = 8.0))
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("EXPENSE ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DATE & TIME (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("EXPENSE REF", STYLE_TABLE_HEADER),
                    ExcelCell.Text("EXPENSE CATEGORY", STYLE_TABLE_HEADER),
                    ExcelCell.Text("FUNDING SOURCE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PAID BY PARTNER", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TRACTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("OPERATOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DESCRIPTION / NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val headerRowIdx = rows.size

        expenses.forEach { exp ->
            val isBizPaid = exp.paidBy.equals("Business Paid", ignoreCase = true)
            val fundingLabel = if (isBizPaid) {
                "Business Paid"
            } else if (exp.paidBy.equals("I Paid", ignoreCase = true)) {
                "I Paid (${exp.addedByPartner.ifBlank { "Partner" }})"
            } else {
                exp.paidBy.ifBlank { "Unspecified" }
            }
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(exp.id),
                        ExcelCell.IstDateTime(exp.dateTimestamp),
                        ExcelCell.Text("#${exp.id} • ${ExcelWorkbookEngine.formatIstDateText(exp.dateTimestamp)}", STYLE_TEXT),
                        ExcelCell.Text(exp.expenseType, STYLE_TEXT_BOLD),
                        ExcelCell.Text(fundingLabel, STYLE_TEXT),
                        ExcelCell.Text(exp.addedByPartner.ifBlank { "-" }, STYLE_TEXT),
                        ExcelCell.Text(exp.tractorLabel.ifBlank { "General Business" }, STYLE_TEXT),
                        ExcelCell.Text(exp.operatorName.ifBlank { "-" }, STYLE_TEXT),
                        ExcelCell.CurrencyInr(exp.amount, bold = true),
                        ExcelCell.Text(exp.description.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val lastDataRow = rows.size
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${expenses.size} Expenses)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("Business Paid:", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(bizPaidTotal, bold = true),
                    ExcelCell.Text("I Paid:", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(iPaidTotal, bold = true),
                    ExcelCell.Text("Total Operating:", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(totalExpense, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )

        val transactionsSheet = ExcelSheetSpec(
            name = "1. Expense Transactions",
            columnWidths = listOf(13.0, 20.0, 22.0, 20.0, 24.0, 18.0, 18.0, 18.0, 20.0, 30.0),
            rows = rows,
            freezeTopRows = headerRowIdx,
            autoFilterHeaderRow = headerRowIdx,
            autoFilterLastRow = lastDataRow.coerceAtLeast(headerRowIdx)
        )

        // Sheet 2: Expense Breakdown by Category
        val catRows = mutableListOf<ExcelRowSpec>()
        catRows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "OPERATING EXPENSES BY CATEGORY",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filterDescription,
                recordCountSummary = "${expenses.size} Entries"
            )
        )
        catRows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("EXPENSE CATEGORY", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ENTRIES COUNT", STYLE_TABLE_HEADER),
                    ExcelCell.Text("GROSS CHARGED (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("REFUNDS (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NET EXPENSE (INR)", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val catHeaderIdx = catRows.size
        val categories = expensesSnapshot?.expenseSummary?.byCategory ?: run {
            expenses.groupBy { it.expenseType.ifBlank { "Other" } }.map { (name, list) ->
                val gross = list.filter { it.amount >= 0.0 }.sumOf { it.amount }
                val refunds = list.filter { it.amount < 0.0 }.sumOf { abs(it.amount) }
                com.example.data.reporting.ExpenseCategoryRow(
                    key = name.lowercase(),
                    categoryName = name,
                    count = list.size,
                    grossCharged = gross,
                    refunds = refunds,
                    netAmount = gross - refunds
                )
            }
        }
        categories.forEach { c ->
            catRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text(c.categoryName, STYLE_TEXT_BOLD),
                        ExcelCell.IntegerNum(c.count.toLong()),
                        ExcelCell.CurrencyInr(c.grossCharged),
                        ExcelCell.CurrencyInr(c.refunds),
                        ExcelCell.CurrencyInr(c.netAmount, bold = true)
                    )
                )
            )
        }
        val catLastDataRow = catRows.size
        catRows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${categories.size} Categories)", STYLE_TEXT_BOLD),
                    ExcelCell.IntegerNum(expenses.size.toLong(), bold = true),
                    ExcelCell.CurrencyInr(categories.sumOf { it.grossCharged }, bold = true),
                    ExcelCell.CurrencyInr(categories.sumOf { it.refunds }, bold = true),
                    ExcelCell.CurrencyInr(totalExpense, bold = true)
                )
            )
        )
        val categorySheet = ExcelSheetSpec(
            name = "2. Category Summary",
            columnWidths = listOf(28.0, 16.0, 22.0, 20.0, 22.0),
            rows = catRows,
            freezeTopRows = catHeaderIdx,
            autoFilterHeaderRow = catHeaderIdx,
            autoFilterLastRow = catLastDataRow.coerceAtLeast(catHeaderIdx)
        )

        return ExcelWorkbookSpec(
            title = "$bizName - Expense Report ($periodLabel)",
            sheets = listOf(transactionsSheet, categorySheet)
        )
    }

    // =========================================================================
    // 7. PARTNER WITHDRAWALS WORKBOOK (Period Withdrawals + Cumulative Entitlement)
    // =========================================================================
    fun buildWithdrawalReportWorkbook(
        availableAmount: Double,
        totalWithdrawn: Double,
        withdrawals: List<WithdrawalEntity>,
        settings: AppSettingsEntity,
        filterDescription: String = "All Confirmed Withdrawals",
        withdrawalSnapshot: WithdrawalsReportSnapshot? = null
    ): ExcelWorkbookSpec {
        val isTamil = settings.language == "ta" || (withdrawalSnapshot?.metadata?.isTamil == true)
        val bizName = settings.businessName.ifBlank { withdrawalSnapshot?.metadata?.businessName ?: "AIDHUNT TRAC" }
        val contact = contactLine(settings)
        val periodLabel = withdrawalSnapshot?.metadata?.period?.label(isTamil) ?: filterDescription
        val genMillis = withdrawalSnapshot?.metadata?.generatedAtMillis ?: System.currentTimeMillis()

        // Sheet 1: Partner Withdrawals Schedule
        val rows = mutableListOf<ExcelRowSpec>()
        rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "பங்குதாரர் எடுப்புகள் மற்றும் பங்கு அறிக்கை" else "PARTNER WITHDRAWALS & PAYOUT ENTITLEMENT REPORT",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = filterDescription,
                recordCountSummary = "${withdrawals.size} Withdrawals | Filtered Total: $totalWithdrawn"
            )
        )

        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Available Business Cash (All-Time)", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(availableAmount, bold = true),
                    ExcelCell.Text("Filtered Period Withdrawals Total", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(totalWithdrawn, bold = true),
                    ExcelCell.Text("Filtered Withdrawals Count", STYLE_TEXT_BOLD),
                    ExcelCell.IntegerNum(withdrawals.size.toLong(), bold = true)
                )
            )
        )
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Entitlement Scope Policy", STYLE_TEXT_BOLD),
                    ExcelCell.Text("Cumulative all-time Partner withdrawal entitlement never changes when filtering withdrawal history by reporting month.", STYLE_TEXT)
                )
            )
        )

        if (withdrawalSnapshot != null) {
            collectDisclosureLines(withdrawalSnapshot.disclosure, isTamil, withdrawalSnapshot.metadata.reportingCriteriaNotes).forEach { notice ->
                rows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.Text("DISCLOSURE", STYLE_DISCLOSURE_WARNING),
                            ExcelCell.Text(notice, STYLE_DISCLOSURE_WARNING)
                        )
                    )
                )
            }
        }

        rows.add(ExcelRowSpec(emptyList(), heightPoints = 8.0))
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("WITHDRAWAL ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DATE & TIME (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WITHDRAWAL REF", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PARTNER NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CATEGORY", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val headerRowIdx = rows.size
        withdrawals.forEach { w ->
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(w.id),
                        ExcelCell.IstDateTime(w.timestamp),
                        ExcelCell.Text("#${w.id} • ${ExcelWorkbookEngine.formatIstDateTimeText(w.timestamp)}", STYLE_TEXT),
                        ExcelCell.Text(w.partnerName, STYLE_TEXT_BOLD),
                        ExcelCell.Text(w.category, STYLE_TEXT),
                        ExcelCell.CurrencyInr(w.amount, bold = true),
                        ExcelCell.Text(w.note.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val lastDataRow = rows.size
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${withdrawals.size} Withdrawals)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(totalWithdrawn, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )

        val withdrawalsSheet = ExcelSheetSpec(
            name = "1. Withdrawals Schedule",
            columnWidths = listOf(16.0, 22.0, 26.0, 24.0, 20.0, 20.0, 30.0),
            rows = rows,
            freezeTopRows = headerRowIdx,
            autoFilterHeaderRow = headerRowIdx,
            autoFilterLastRow = lastDataRow.coerceAtLeast(headerRowIdx)
        )

        val sheets = mutableListOf(withdrawalsSheet)

        // Sheet 2: Cumulative All-Time Partner Entitlement (if snapshot available)
        if (withdrawalSnapshot != null && withdrawalSnapshot.partnerSummary.cumulativeWithdrawalStatuses.isNotEmpty()) {
            val statuses = withdrawalSnapshot.partnerSummary.cumulativeWithdrawalStatuses
            val entRows = mutableListOf<ExcelRowSpec>()
            entRows.addAll(
                headerBannerRows(
                    businessName = bizName,
                    contactInfo = contact,
                    reportTitle = "CUMULATIVE ALL-TIME PARTNER WITHDRAWAL ENTITLEMENT",
                    periodLabel = "All-Time Cumulative (Invariant Under Period Filters)",
                    generatedAtMillis = genMillis,
                    filtersLabel = filterDescription,
                    recordCountSummary = "${statuses.size} Partner(s)"
                )
            )
            entRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("PARTNER NAME", STYLE_TABLE_HEADER),
                        ExcelCell.Text("ROLE", STYLE_TABLE_HEADER),
                        ExcelCell.Text("SHARE %", STYLE_TABLE_HEADER),
                        ExcelCell.Text("REMAINING SHARE (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("REMAINING I PAID INVESTMENT (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("TOTAL TAKEN (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("ALL-TIME TOTAL TO GET (INR)", STYLE_TABLE_HEADER)
                    ),
                    heightPoints = 22.0
                )
            )
            val entHeaderIdx = entRows.size
            val isMultiPartnerWd = statuses.size > 1
            statuses.forEach { s ->
                val takenTotal = s.takenShare + s.takenInvestment + s.takenPersonalUse
                entRows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.Text(s.partnerName, STYLE_TEXT_BOLD),
                            ExcelCell.Text(formatDisplayRole(s.role, isTamil, isMultiPartnerWd), STYLE_TEXT),
                            ExcelCell.Percentage(s.percentage),
                            ExcelCell.CurrencyInr(s.remainingShare),
                            ExcelCell.CurrencyInr(s.remainingInvestment),
                            ExcelCell.CurrencyInr(takenTotal),
                            ExcelCell.CurrencyInr(s.totalToGet, bold = true)
                        )
                    )
                )
            }
            sheets.add(
                ExcelSheetSpec(
                    name = "2. All-Time Entitlement",
                    columnWidths = listOf(24.0, 16.0, 14.0, 22.0, 26.0, 20.0, 24.0),
                    rows = entRows,
                    freezeTopRows = entHeaderIdx,
                    autoFilterHeaderRow = entHeaderIdx,
                    autoFilterLastRow = entRows.size
                )
            )
        }

        return ExcelWorkbookSpec(
            title = "$bizName - Partner Withdrawals ($periodLabel)",
            sheets = sheets
        )
    }

    // =========================================================================
    // 8. BALANCE SHEET WORKBOOK (Simplified Summary + Work Billed + Reconciliation + Complete Details)
    // =========================================================================
    fun buildBalanceSheetWorkbook(
        settings: AppSettingsEntity,
        totalSales: Double,
        totalExpenses: Double,
        netBalance: Double,
        periodSummary: List<BalanceSheetRow>,
        syncNotices: List<String> = emptyList(),
        balanceSheetSnapshot: BalanceSheetSnapshot? = null
    ): ExcelWorkbookSpec {
        val isTamil = settings.language.equals("ta", ignoreCase = true) || (balanceSheetSnapshot?.metadata?.isTamil == true)
        val bizName = settings.businessName.ifBlank { balanceSheetSnapshot?.metadata?.businessName ?: "AIDHUNT TRAC" }
        val contact = contactLine(settings)
        val periodLabel = balanceSheetSnapshot?.metadata?.period?.label(isTamil) ?: "Selected Reporting Period"
        val genMillis = balanceSheetSnapshot?.metadata?.generatedAtMillis ?: System.currentTimeMillis()

        val rows = mutableListOf<ExcelRowSpec>()
        val rowCount = balanceSheetSnapshot?.buckets?.size ?: periodSummary.size
        rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "இருப்புநிலை அறிக்கை (Balance Sheet)" else "BALANCE SHEET REPORT",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = "Period: $periodLabel",
                recordCountSummary = "$rowCount Period Bucket(s)"
            )
        )

        if (balanceSheetSnapshot != null) {
            val prof = balanceSheetSnapshot.profitability
            val cash = balanceSheetSnapshot.cashReconciliation
            val ws = balanceSheetSnapshot.workSummary
            val cs = balanceSheetSnapshot.collectionSummary
            val es = balanceSheetSnapshot.expenseSummary
            val balanceBreakdown = com.example.ui.util.UnifiedCashProjection.breakdownFromBalanceSheet(balanceSheetSnapshot)

            rows.add(
                ExcelRowSpec(
                    listOf(
                        ExcelCell.Text(if (isTamil) "இருப்புநிலைச் சுருக்கம் & கிடைக்கக்கூடிய இருப்பு" else "BALANCE SUMMARY & AVAILABLE BUSINESS BALANCE", STYLE_SECTION_HEADER),
                        ExcelCell.Text(if (isTamil) "தொகை / நிலை (INR)" else "AMOUNT / STATUS (INR)", STYLE_SECTION_HEADER)
                    )
                )
            )
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "வேலை வருமானம் (Work Billed)" else "Work Billed", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(prof.workBilled, bold = true))))
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "பெறப்பட்ட தொகை (Amount Received)" else "Amount Received", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(prof.totalCollections, bold = true))))
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "மொத்த செலவுகள் (Total Expenses)" else "Total Expenses", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(prof.totalOperatingExpensesNet, bold = true))))
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "நிகர இருப்பு (Net Balance)" else "Net Balance", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(prof.totalOperatingNet, bold = true))))
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "+ தனிப்பட்ட முறையில் செலுத்திய செலவுகள்" else "+ Personally Paid Expenses", STYLE_TEXT), ExcelCell.CurrencyInr(balanceBreakdown.personallyPaidExpenses))))
            if (kotlin.math.abs(balanceBreakdown.otherNonCashFundedExpenses) > 0.004) {
                rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "+ கடன் / பிற பணமில்லா செலவுகள்" else "+ Loan / Other Non-Cash Expenses", STYLE_TEXT), ExcelCell.CurrencyInr(balanceBreakdown.otherNonCashFundedExpenses))))
            }
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "− டிஜிட்டல் / வங்கி வசூல் (UPI / Bank)" else "− Digital Receipts (UPI / Bank)", STYLE_TEXT), ExcelCell.CurrencyInr(-balanceBreakdown.digitalReceipts))))
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "− பங்குதாரர் எடுத்தது (Partner Withdrawal)" else "− Partner Withdrawal", STYLE_TEXT), ExcelCell.CurrencyInr(-balanceBreakdown.partnerWithdrawals))))
            rows.add(
                ExcelRowSpec(
                    listOf(
                        ExcelCell.Text(if (isTamil) "± ரொக்க திருத்தங்கள் (${cash.adjustmentsCount})" else "Cash Corrections (${cash.adjustmentsCount})", STYLE_TEXT),
                        ExcelCell.CurrencyInr(balanceBreakdown.cashAdjustments)
                    )
                )
            )
            if (kotlin.math.abs(balanceBreakdown.stage3CashDelta) > 0.004) {
                rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "± கடன் / தீர்வு ரொக்க நகர்வுகள்" else "± Loan / Settlement Cash Movements", STYLE_TEXT), ExcelCell.CurrencyInr(balanceBreakdown.stage3CashDelta))))
            }
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "கிடைக்கக்கூடிய வணிக இருப்பு (Available Business Balance)" else "Available Business Balance", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(balanceBreakdown.calculatedAvailableCash, bold = true))))
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "ரொக்க கணக்கீட்டு நிலை" else "Cash Balance Basis", STYLE_TEXT_BOLD), ExcelCell.Text(com.example.ui.util.PlainCashStatusFormatter.statusBadgeLabel(cash.closingCashBalance, isTamil), STYLE_TEXT_BOLD))))

            collectDisclosureLines(balanceSheetSnapshot.disclosure, isTamil, syncNotices + balanceSheetSnapshot.metadata.reportingCriteriaNotes).forEach { notice ->
                rows.add(ExcelRowSpec(listOf(ExcelCell.Text("DISCLOSURE", STYLE_DISCLOSURE_WARNING), ExcelCell.Text(notice, STYLE_DISCLOSURE_WARNING))))
            }

            rows.add(ExcelRowSpec(emptyList(), heightPoints = 10.0))
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text(if (isTamil) "காலம் (PERIOD)" else "PERIOD", STYLE_TABLE_HEADER),
                        ExcelCell.Text(if (isTamil) "தொடக்க தேதி (IST)" else "PERIOD START (IST)", STYLE_TABLE_HEADER),
                        ExcelCell.Text(if (isTamil) "வேலை வருமானம் (INR)" else "WORK BILLED (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text(if (isTamil) "பெறப்பட்ட தொகை (INR)" else "AMOUNT RECEIVED (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text(if (isTamil) "செலவுகள் (INR)" else "EXPENSES (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text(if (isTamil) "நிகர இருப்பு (INR)" else "NET BALANCE (INR)", STYLE_TABLE_HEADER)
                    ),
                    heightPoints = 22.0
                )
            )
            val headerRowIdx = rows.size
            balanceSheetSnapshot.buckets.forEach { b ->
                rows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.Text(b.title(isTamil), STYLE_TEXT_BOLD),
                            ExcelCell.IstDate(b.periodStartMillis),
                            ExcelCell.CurrencyInr(b.workBilled),
                            ExcelCell.CurrencyInr(b.totalCollected),
                            ExcelCell.CurrencyInr(b.totalOperatingExpensesNet),
                            ExcelCell.CurrencyInr(b.totalOperatingNet, bold = true)
                        )
                    )
                )
            }
            val undatedRec = FinancialCalculationEngine.roundMoney(
                balanceSheetSnapshot.disclosure.undated.undatedLegacyReceiptsAmount +
                    balanceSheetSnapshot.disclosure.undated.undatedExplicitPaymentsAmount
            )
            val undatedExp = FinancialCalculationEngine.roundMoney(balanceSheetSnapshot.disclosure.undated.undatedExpensesAmount)
            if (kotlin.math.abs(undatedRec) > 0.004 || kotlin.math.abs(undatedExp) > 0.004) {
                rows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.Text(if (isTamil) "தேதி பதிவில்லாத பதிவுகள் (மொத்தம் மட்டும்)" else "Undated Records (Overall Only)", STYLE_TEXT_BOLD),
                            ExcelCell.Text("-", STYLE_TEXT),
                            ExcelCell.CurrencyInr(0.0),
                            ExcelCell.CurrencyInr(undatedRec),
                            ExcelCell.CurrencyInr(undatedExp),
                            ExcelCell.CurrencyInr(FinancialCalculationEngine.roundMoney(undatedRec - undatedExp), bold = true)
                        )
                    )
                )
            }
            val lastDataRow = rows.size
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("TOTAL (${balanceSheetSnapshot.buckets.size} Periods)", STYLE_TEXT_BOLD),
                        ExcelCell.Text("", STYLE_TEXT_BOLD),
                        ExcelCell.CurrencyInr(prof.workBilled, bold = true),
                        ExcelCell.CurrencyInr(prof.totalCollections, bold = true),
                        ExcelCell.CurrencyInr(prof.totalOperatingExpensesNet, bold = true),
                        ExcelCell.CurrencyInr(prof.totalOperatingNet, bold = true)
                    )
                )
            )

            val summarySheet = ExcelSheetSpec(
                name = "Balance Sheet",
                columnWidths = listOf(28.0, 18.0, 22.0, 22.0, 20.0, 22.0),
                rows = rows,
                freezeTopRows = 4,
                autoFilterHeaderRow = headerRowIdx,
                autoFilterLastRow = lastDataRow.coerceAtLeast(headerRowIdx)
            )

            // Sheet 2: Work Records (Work Billed)
            val workRows = mutableListOf<ExcelRowSpec>()
            workRows.addAll(
                headerBannerRows(
                    businessName = bizName,
                    contactInfo = contact,
                    reportTitle = if (isTamil) "வேலைப் பதிவுகள் விவரம் (Work Billed)" else "WORK RECORDS SCHEDULE (WORK BILLED)",
                    periodLabel = periodLabel,
                    generatedAtMillis = genMillis,
                    filtersLabel = "Period: $periodLabel",
                    recordCountSummary = "${ws.schedule.size} Work Entries"
                )
            )
            workRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("JOB ID", STYLE_TABLE_HEADER),
                        ExcelCell.Text("WORK DATE (IST)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("CUSTOMER", STYLE_TABLE_HEADER),
                        ExcelCell.Text("WORK TYPE", STYLE_TABLE_HEADER),
                        ExcelCell.Text("TRACTOR", STYLE_TABLE_HEADER),
                        ExcelCell.Text("BILLED (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("PAID (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("DUE (INR)", STYLE_TABLE_HEADER)
                    ),
                    heightPoints = 22.0
                )
            )
            val workHeaderIdx = workRows.size
            ws.schedule.forEach { j ->
                workRows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.IntegerNum(j.jobId),
                            ExcelCell.IstDate(j.workTimestamp),
                            ExcelCell.Text(j.customerName, STYLE_TEXT_BOLD),
                            ExcelCell.Text(j.workType, STYLE_TEXT),
                            ExcelCell.Text(j.tractorLabel, STYLE_TEXT),
                            ExcelCell.CurrencyInr(j.totalBilled),
                            ExcelCell.CurrencyInr(j.currentPaidOnJob),
                            ExcelCell.CurrencyInr(j.currentPendingOnJob)
                        )
                    )
                )
            }
            val workLastData = workRows.size
            workRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("TOTAL (${ws.schedule.size} Jobs)", STYLE_TEXT_BOLD),
                        ExcelCell.Text("", STYLE_TEXT_BOLD),
                        ExcelCell.Text("", STYLE_TEXT_BOLD),
                        ExcelCell.Text("", STYLE_TEXT_BOLD),
                        ExcelCell.Text("", STYLE_TEXT_BOLD),
                        ExcelCell.CurrencyInr(ws.totalWorkBilled, bold = true),
                        ExcelCell.CurrencyInr(ws.currentPaidOnPeriodWork, bold = true),
                        ExcelCell.CurrencyInr(ws.currentUnpaidOnPeriodWork, bold = true)
                    )
                )
            )
            val workSheet = ExcelSheetSpec(
                name = "2. Work Records",
                columnWidths = listOf(12.0, 18.0, 24.0, 20.0, 18.0, 18.0, 18.0, 18.0),
                rows = workRows,
                freezeTopRows = workHeaderIdx,
                autoFilterHeaderRow = workHeaderIdx,
                autoFilterLastRow = workLastData.coerceAtLeast(workHeaderIdx)
            )

            // Sheet 3: Collections (Amount Received)
            val collRows = mutableListOf<ExcelRowSpec>()
            collRows.addAll(
                headerBannerRows(
                    businessName = bizName,
                    contactInfo = contact,
                    reportTitle = if (isTamil) "வசூல் விவரம் (Amount Received)" else "COLLECTIONS SCHEDULE (AMOUNT RECEIVED)",
                    periodLabel = periodLabel,
                    generatedAtMillis = genMillis,
                    filtersLabel = "Period: $periodLabel",
                    recordCountSummary = "${cs.schedule.size} Dated Receipts"
                )
            )
            collRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("RECEIPT ID", STYLE_TABLE_HEADER),
                        ExcelCell.Text("COLLECTED AT (IST)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("CUSTOMER", STYLE_TABLE_HEADER),
                        ExcelCell.Text("PAYMENT METHOD", STYLE_TABLE_HEADER),
                        ExcelCell.Text("COLLECTOR", STYLE_TABLE_HEADER),
                        ExcelCell.Text("AMOUNT RECEIVED (INR)", STYLE_TABLE_HEADER)
                    ),
                    heightPoints = 22.0
                )
            )
            val collHeaderIdx = collRows.size
            cs.schedule.forEach { r ->
                collRows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.IntegerNum(r.paymentId),
                            ExcelCell.IstDateTime(r.collectedAt),
                            ExcelCell.Text(r.customerName, STYLE_TEXT_BOLD),
                            ExcelCell.Text(r.paymentMethod, STYLE_TEXT),
                            ExcelCell.Text(r.collectorName.ifBlank { "Partner" }, STYLE_TEXT),
                            ExcelCell.CurrencyInr(r.amount)
                        )
                    )
                )
            }
            val collLastData = collRows.size
            collRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("TOTAL (${cs.schedule.size} Receipts)", STYLE_TEXT_BOLD),
                        ExcelCell.Text("", STYLE_TEXT_BOLD),
                        ExcelCell.Text("Cash: ${cs.cashCollected}", STYLE_TEXT_BOLD),
                        ExcelCell.Text("Digital: ${cs.nonCashCollected}", STYLE_TEXT_BOLD),
                        ExcelCell.Text("", STYLE_TEXT_BOLD),
                        ExcelCell.CurrencyInr(cs.datedTotalCollected, bold = true)
                    )
                )
            )
            val collSheet = ExcelSheetSpec(
                name = "3. Collections",
                columnWidths = listOf(14.0, 20.0, 24.0, 18.0, 20.0, 22.0),
                rows = collRows,
                freezeTopRows = collHeaderIdx,
                autoFilterHeaderRow = collHeaderIdx,
                autoFilterLastRow = collLastData.coerceAtLeast(collHeaderIdx)
            )

            // Sheet 4: Expenses
            val expRows = mutableListOf<ExcelRowSpec>()
            expRows.addAll(
                headerBannerRows(
                    businessName = bizName,
                    contactInfo = contact,
                    reportTitle = if (isTamil) "செலவுகள் விவரம் (Expenses)" else "OPERATING EXPENSES SCHEDULE",
                    periodLabel = periodLabel,
                    generatedAtMillis = genMillis,
                    filtersLabel = "Period: $periodLabel",
                    recordCountSummary = "${es.schedule.size} Dated Expenses"
                )
            )
            expRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("EXPENSE ID", STYLE_TABLE_HEADER),
                        ExcelCell.Text("EXPENSE DATE (IST)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("CATEGORY", STYLE_TABLE_HEADER),
                        ExcelCell.Text("FUNDING SOURCE", STYLE_TABLE_HEADER),
                        ExcelCell.Text("DESCRIPTION", STYLE_TABLE_HEADER),
                        ExcelCell.Text("AMOUNT (INR)", STYLE_TABLE_HEADER)
                    ),
                    heightPoints = 22.0
                )
            )
            val expHeaderIdx = expRows.size
            es.schedule.forEach { e ->
                val fundingLabel = when (e.fundingKey) {
                    "BUSINESS" -> "Business Paid"
                    "PERSONAL" -> "Personal (${e.paidByName})"
                    "EXTERNAL_LOAN" -> "Loan Funded"
                    else -> e.paidBy.ifBlank { "Unspecified" }
                }
                val signedAmount = if (e.isRefund) -abs(e.amount) else e.amount
                expRows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.IntegerNum(e.expenseId),
                            ExcelCell.IstDate(e.dateTimestamp),
                            ExcelCell.Text(e.expenseType, STYLE_TEXT_BOLD),
                            ExcelCell.Text(fundingLabel, STYLE_TEXT),
                            ExcelCell.Text(e.description.ifBlank { "-" }, STYLE_TEXT),
                            ExcelCell.CurrencyInr(signedAmount)
                        )
                    )
                )
            }
            val expLastData = expRows.size
            expRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("TOTAL (${es.schedule.size} Expenses)", STYLE_TEXT_BOLD),
                        ExcelCell.Text("", STYLE_TEXT_BOLD),
                        ExcelCell.Text("Business Paid: ${es.businessPaid.netAmount}", STYLE_TEXT_BOLD),
                        ExcelCell.Text("Personal Paid: ${es.personallyFundedIPaid.netAmount}", STYLE_TEXT_BOLD),
                        ExcelCell.Text("", STYLE_TEXT_BOLD),
                        ExcelCell.CurrencyInr(es.combinedOperating.netAmount, bold = true)
                    )
                )
            )
            val expSheet = ExcelSheetSpec(
                name = "4. Expenses",
                columnWidths = listOf(14.0, 18.0, 22.0, 24.0, 28.0, 20.0),
                rows = expRows,
                freezeTopRows = expHeaderIdx,
                autoFilterHeaderRow = expHeaderIdx,
                autoFilterLastRow = expLastData.coerceAtLeast(expHeaderIdx)
            )

            return ExcelWorkbookSpec(
                title = "$bizName - Balance Sheet ($periodLabel)",
                sheets = listOf(summarySheet, workSheet, collSheet, expSheet)
            )
        } else {
            val totalWorkBilled = FinancialCalculationEngine.roundMoney(periodSummary.sumOf { it.workBilled })
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "வேலை வருமானம்" else "Work Billed", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(totalWorkBilled, bold = true))))
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "பெறப்பட்ட தொகை" else "Amount Received", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(totalSales, bold = true))))
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "மொத்த செலவுகள்" else "Total Expenses", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(totalExpenses, bold = true))))
            rows.add(ExcelRowSpec(listOf(ExcelCell.Text(if (isTamil) "நிகர இருப்பு" else "Net Balance", STYLE_TEXT_BOLD), ExcelCell.CurrencyInr(netBalance, bold = true))))
            syncNotices.forEach { notice ->
                rows.add(ExcelRowSpec(listOf(ExcelCell.Text("DISCLOSURE", STYLE_DISCLOSURE_WARNING), ExcelCell.Text(notice, STYLE_DISCLOSURE_WARNING))))
            }
            rows.add(ExcelRowSpec(emptyList(), heightPoints = 8.0))
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("PERIOD / DATE", STYLE_TABLE_HEADER),
                        ExcelCell.Text("WORK BILLED (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("AMOUNT RECEIVED (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("EXPENSES (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("NET BALANCE (INR)", STYLE_TABLE_HEADER)
                    ),
                    heightPoints = 22.0
                )
            )
            val headerRowIdx = rows.size
            periodSummary.forEach { r ->
                rows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.Text(r.periodLabel, STYLE_TEXT_BOLD),
                            ExcelCell.CurrencyInr(r.workBilled),
                            ExcelCell.CurrencyInr(r.sales),
                            ExcelCell.CurrencyInr(r.expenses),
                            ExcelCell.CurrencyInr(r.balance, bold = true)
                        )
                    )
                )
            }
            val lastDataRow = rows.size
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("TOTAL (${periodSummary.size} Periods)", STYLE_TEXT_BOLD),
                        ExcelCell.CurrencyInr(totalWorkBilled, bold = true),
                        ExcelCell.CurrencyInr(totalSales, bold = true),
                        ExcelCell.CurrencyInr(totalExpenses, bold = true),
                        ExcelCell.CurrencyInr(netBalance, bold = true)
                    )
                )
            )
            val sheet = ExcelSheetSpec(
                name = "Balance Sheet",
                columnWidths = listOf(28.0, 22.0, 22.0, 20.0, 22.0),
                rows = rows,
                freezeTopRows = headerRowIdx,
                autoFilterHeaderRow = headerRowIdx,
                autoFilterLastRow = lastDataRow.coerceAtLeast(headerRowIdx)
            )
            return ExcelWorkbookSpec(title = "$bizName - Balance Sheet", sheets = listOf(sheet))
        }
    }

    // =========================================================================
    // 9. NEW AND OLD ENTRY HISTORY WORKBOOK
    // =========================================================================
    fun buildEntryHistoryWorkbook(
        jobs: List<JobEntryEntity>,
        settings: AppSettingsEntity,
        entryTypeLabel: String = "New & Old Work Entries",
        periodLabel: String = "All Confirmed Entries",
        filterLabel: String = "All Partners & Tractors"
    ): ExcelWorkbookSpec {
        val isTamil = settings.language == "ta"
        val bizName = settings.businessName.ifBlank { "AIDHUNT TRAC" }
        val contact = contactLine(settings)
        val genMillis = System.currentTimeMillis()

        val confirmedJobs = jobs.filter { it.isSynced }.sortedByDescending { it.startTimeMillis }
        val excludedPending = jobs.size - confirmedJobs.size
        val newEntriesCount = confirmedJobs.count { !it.isHistorical }
        val oldEntriesCount = confirmedJobs.count { it.isHistorical }
        val totalBilled = confirmedJobs.sumOf { it.totalAmount }
        val totalReceived = confirmedJobs.sumOf { it.amountReceived }
        val totalPending = confirmedJobs.sumOf { it.pendingAmount }
        val totalMinutes = confirmedJobs.sumOf { it.durationMinutes }

        val rows = mutableListOf<ExcelRowSpec>()
        rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "புதிய மற்றும் பழைய வேலை பதிவுகள் அறிக்கை" else "NEW & OLD WORK ENTRY HISTORY REPORT",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = "Entry Type: $entryTypeLabel • Period: $periodLabel • $filterLabel",
                recordCountSummary = "${confirmedJobs.size} Confirmed Entries ($newEntriesCount New, $oldEntriesCount Old/Historical)"
            )
        )

        if (excludedPending > 0) {
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("DISCLOSURE", STYLE_DISCLOSURE_WARNING),
                        ExcelCell.Text("$excludedPending unsynced job entry(s) are excluded from confirmed report totals until synchronized.", STYLE_DISCLOSURE_WARNING)
                    )
                )
            )
        }

        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("JOB ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ENTRY CLASSIFICATION", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK DATE (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("RECORDED AT (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CUSTOMER NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK TYPE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TRACTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("OPERATOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PARTNER", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DURATION (MIN)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DURATION LABEL", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TOTAL BILLED (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PAID ON JOB (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PENDING DUE (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val headerRowIdx = rows.size
        confirmedJobs.forEach { j ->
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(j.id),
                        ExcelCell.Text(if (j.isHistorical) "OLD (HISTORICAL)" else "NEW ENTRY", STYLE_TEXT_BOLD),
                        ExcelCell.IstDate(j.startTimeMillis),
                        ExcelCell.IstDateTime(j.createdAt),
                        ExcelCell.Text(j.customerName, STYLE_TEXT_BOLD),
                        ExcelCell.Text(j.workType, STYLE_TEXT),
                        ExcelCell.Text(j.tractorLabel, STYLE_TEXT),
                        ExcelCell.Text(j.operatorName, STYLE_TEXT),
                        ExcelCell.Text(j.addedByPartner, STYLE_TEXT),
                        ExcelCell.IntegerNum(j.durationMinutes),
                        ExcelCell.Text(WorkBillingCalculator.formatDuration(j.durationMinutes), STYLE_TEXT),
                        ExcelCell.CurrencyInr(j.totalAmount, bold = true),
                        ExcelCell.CurrencyInr(j.amountReceived),
                        ExcelCell.CurrencyInr(j.pendingAmount, bold = j.pendingAmount > 0.005),
                        ExcelCell.Text(j.notes.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val lastDataRow = rows.size
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${confirmedJobs.size} Jobs)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("$newEntriesCount New / $oldEntriesCount Old", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.IntegerNum(totalMinutes, bold = true),
                    ExcelCell.Text(WorkBillingCalculator.formatDuration(totalMinutes), STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(totalBilled, bold = true),
                    ExcelCell.CurrencyInr(totalReceived, bold = true),
                    ExcelCell.CurrencyInr(totalPending, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )

        val sheet = ExcelSheetSpec(
            name = "Work Entry History",
            columnWidths = listOf(12.0, 18.0, 16.0, 20.0, 24.0, 20.0, 18.0, 18.0, 18.0, 15.0, 16.0, 18.0, 18.0, 18.0, 28.0),
            rows = rows,
            freezeTopRows = headerRowIdx,
            autoFilterHeaderRow = headerRowIdx,
            autoFilterLastRow = lastDataRow.coerceAtLeast(headerRowIdx)
        )

        return ExcelWorkbookSpec(
            title = "$bizName - Work Entry History ($entryTypeLabel)",
            sheets = listOf(sheet)
        )
    }

    // =========================================================================
    // 10. PARTNER ACCOUNT STATEMENT WORKBOOK
    // =========================================================================
    fun buildPartnerAccountStatementWorkbook(
        statement: MonthlyBusinessStatementSnapshot,
        partnerUid: String?,
        settings: AppSettingsEntity
    ): ExcelWorkbookSpec {
        val isTamil = settings.language == "ta" || statement.metadata.isTamil
        val bizName = settings.businessName.ifBlank { statement.metadata.businessName.ifBlank { "AIDHUNT TRAC" } }
        val contact = contactLine(settings)
        val periodLabel = statement.metadata.period.label(isTamil)
        val genMillis = statement.metadata.generatedAtMillis

        val targetAccounts = if (!partnerUid.isNullOrBlank()) {
            statement.partnerSummary.periodAccounts.filter { it.partnerUid == partnerUid }
        } else {
            statement.partnerSummary.periodAccounts
        }
        val targetCumulative = if (!partnerUid.isNullOrBlank()) {
            statement.partnerSummary.cumulativeWithdrawalStatuses.filter { it.partnerUid == partnerUid }
        } else {
            statement.partnerSummary.cumulativeWithdrawalStatuses
        }
        val headerPartnerName = targetAccounts.singleOrNull()?.partnerName ?: "All Partners"

        // Sheet 1: Partner Period & All-Time Entitlement Statement
        val rows = mutableListOf<ExcelRowSpec>()
        rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "பங்குதாரர் கணக்கு அறிக்கை — $headerPartnerName" else "PARTNER ACCOUNT STATEMENT — $headerPartnerName",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = "Partner: $headerPartnerName • Period: $periodLabel",
                recordCountSummary = "${targetAccounts.size} Partner Account(s)"
            )
        )

        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Profit to Share This Period (Whole Business)", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(statement.partnerSummary.periodDistributableProfit, bold = true),
                    ExcelCell.Text("Profit Earned This Period", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(targetAccounts.sumOf { it.periodEarnedProfitShare }, bold = true),
                    ExcelCell.Text("Remaining Amount to Receive — All Time", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(targetAccounts.sumOf { it.cumulativeLiveEntitlement }, bold = true)
                )
            )
        )

        collectDisclosureLines(statement.disclosure, isTamil, statement.metadata.reportingCriteriaNotes).forEach { notice ->
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("DISCLOSURE", STYLE_DISCLOSURE_WARNING),
                        ExcelCell.Text(notice, STYLE_DISCLOSURE_WARNING)
                    )
                )
            )
        }

        rows.add(ExcelRowSpec(emptyList(), heightPoints = 8.0))
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("PARTNER NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ROLE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("SHARE %", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PROFIT EARNED THIS PERIOD (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PERSONAL EXPENSES PAID (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("MONEY TAKEN THIS PERIOD (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PERIOD NET CHANGE (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("REMAINING AMOUNT TO RECEIVE — ALL TIME (INR)", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val headerRowIdx = rows.size
        val isMultiPartnerAcct = statement.partnerSummary.periodAccounts.size > 1
        targetAccounts.forEach { p ->
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text(p.partnerName, STYLE_TEXT_BOLD),
                        ExcelCell.Text(formatDisplayRole(p.role, isTamil, isMultiPartnerAcct), STYLE_TEXT),
                        ExcelCell.Percentage(p.profitSharePercentage),
                        ExcelCell.CurrencyInr(p.periodEarnedProfitShare),
                        ExcelCell.CurrencyInr(p.periodPersonalInvestmentsIPaid),
                        ExcelCell.CurrencyInr(p.periodTotalWithdrawals),
                        ExcelCell.CurrencyInr(p.periodNetEntitlementChange),
                        ExcelCell.CurrencyInr(p.cumulativeLiveEntitlement, bold = true)
                    )
                )
            )
        }
        val lastDataRow = rows.size

        if (targetCumulative.isNotEmpty()) {
            rows.add(ExcelRowSpec(emptyList(), heightPoints = 10.0))
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("ALL-TIME REMAINING BREAKDOWN (UNCHANGED BY DATE FILTER)", STYLE_SECTION_HEADER)
                    )
                )
            )
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("PARTNER", STYLE_TABLE_HEADER),
                        ExcelCell.Text("ALL-TIME SHARE (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("TAKEN SHARE (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("REMAINING SHARE (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("ALL-TIME I PAID (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("REMAINING I PAID (INR)", STYLE_TABLE_HEADER),
                        ExcelCell.Text("ALL-TIME TOTAL TO GET (INR)", STYLE_TABLE_HEADER)
                    ),
                    heightPoints = 22.0
                )
            )
            targetCumulative.forEach { c ->
                rows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.Text(c.partnerName, STYLE_TEXT_BOLD),
                            ExcelCell.CurrencyInr(c.totalShare),
                            ExcelCell.CurrencyInr(c.takenShare + c.takenPersonalUse),
                            ExcelCell.CurrencyInr(c.remainingShare),
                            ExcelCell.CurrencyInr(c.totalInvestment),
                            ExcelCell.CurrencyInr(c.remainingInvestment),
                            ExcelCell.CurrencyInr(c.totalToGet, bold = true)
                        )
                    )
                )
            }
        }

        val accountSheet = ExcelSheetSpec(
            name = "1. Partner Account Summary",
            columnWidths = listOf(24.0, 18.0, 14.0, 22.0, 22.0, 22.0, 22.0, 24.0),
            rows = rows,
            freezeTopRows = headerRowIdx,
            autoFilterHeaderRow = headerRowIdx,
            autoFilterLastRow = lastDataRow.coerceAtLeast(headerRowIdx)
        )

        // Sheet 2: Partner Personal (I Paid) & Withdrawals Ledger in Period
        val ledgerRows = mutableListOf<ExcelRowSpec>()
        val partnerIPaid = statement.expenseSummary.schedule.filter {
            it.fundingKey == "PERSONAL" && (partnerUid.isNullOrBlank() || it.paidByUid == partnerUid)
        }
        val partnerWithdrawals = statement.withdrawalSummary.schedule.filter {
            partnerUid.isNullOrBlank() || it.targetPartnerUid == partnerUid
        }
        ledgerRows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "PARTNER I-PAID INVESTMENTS & WITHDRAWALS IN PERIOD — $headerPartnerName",
                periodLabel = periodLabel,
                generatedAtMillis = genMillis,
                filtersLabel = "Partner: $headerPartnerName",
                recordCountSummary = "${partnerIPaid.size} I-Paid Entries | ${partnerWithdrawals.size} Withdrawals"
            )
        )
        ledgerRows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("ENTRY ID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DATE (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("LEDGER TYPE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PARTNER", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CATEGORY / TRACTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val ledgerHeaderIdx = ledgerRows.size
        partnerIPaid.forEach { e ->
            ledgerRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(e.expenseId),
                        ExcelCell.IstDate(e.dateTimestamp),
                        ExcelCell.Text("I PAID INVESTMENT (+)", STYLE_TEXT_BOLD),
                        ExcelCell.Text(e.paidByName, STYLE_TEXT),
                        ExcelCell.Text("${e.expenseType} (${e.tractorLabel})", STYLE_TEXT),
                        ExcelCell.CurrencyInr(e.amount),
                        ExcelCell.Text(e.description.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        partnerWithdrawals.forEach { w ->
            ledgerRows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(w.withdrawalId),
                        ExcelCell.IstDateTime(w.timestamp),
                        ExcelCell.Text("WITHDRAWAL (-)", STYLE_TEXT_BOLD),
                        ExcelCell.Text(w.targetPartnerName, STYLE_TEXT),
                        ExcelCell.Text(w.category, STYLE_TEXT),
                        ExcelCell.CurrencyInr(-abs(w.amount)),
                        ExcelCell.Text(w.note.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val ledgerSheet = ExcelSheetSpec(
            name = "2. Partner Period Ledger",
            columnWidths = listOf(14.0, 20.0, 22.0, 22.0, 24.0, 20.0, 28.0),
            rows = ledgerRows,
            freezeTopRows = ledgerHeaderIdx,
            autoFilterHeaderRow = ledgerHeaderIdx,
            autoFilterLastRow = ledgerRows.size.coerceAtLeast(ledgerHeaderIdx)
        )

        return ExcelWorkbookSpec(
            title = "$bizName - Partner Account Statement ($headerPartnerName)",
            sheets = listOf(accountSheet, ledgerSheet)
        )
    }

    // =========================================================================
    // 11. CASH ADJUSTMENT AND AUDIT HISTORY WORKBOOK (Uncapped — No 100-Item Limit)
    // =========================================================================
    fun buildCashAdjustmentAuditWorkbook(
        cashState: CashBalanceState,
        calculatedBaseCash: Double,
        settings: AppSettingsEntity
    ): ExcelWorkbookSpec {
        val isTamil = settings.language == "ta"
        val bizName = settings.businessName.ifBlank { "AIDHUNT TRAC" }
        val contact = contactLine(settings)
        val genMillis = System.currentTimeMillis()
        val isVerified = !cashState.enabled || (cashState.confirmed && cashState.loaded && cashState.error.isBlank())
        val confirmedDeltaRupees = if (isVerified) cashState.totalAdjustmentPaise / 100.0 else 0.0
        val effectiveCash = calculatedBaseCash + confirmedDeltaRupees
        val sortedEdits = cashState.edits.sortedByDescending { it.revision }

        val rows = mutableListOf<ExcelRowSpec>()
        rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "பண சரிசெய்தல் தணிக்கை அறிக்கை (Cash Adjustment Audit)" else "CASH BALANCE ADJUSTMENT & COMPLETE AUDIT TRAIL REPORT",
                periodLabel = "All-Time Revision History (Rev #1 to #${cashState.revision})",
                generatedAtMillis = genMillis,
                filtersLabel = "All Confirmed Revisions (Uncapped Audit Export)",
                recordCountSummary = "${sortedEdits.size} Revision(s)"
            )
        )

        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("Cash from Transactions", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(calculatedBaseCash, bold = true),
                    ExcelCell.Text("Cash Corrections", STYLE_TEXT_BOLD),
                    if (isVerified) ExcelCell.CurrencyInr(confirmedDeltaRupees, bold = true)
                    else ExcelCell.Text("Cash update waiting to sync", STYLE_DISCLOSURE_WARNING),
                    ExcelCell.Text("Available Business Cash", STYLE_TEXT_BOLD),
                    if (isVerified) ExcelCell.CurrencyInr(effectiveCash, bold = true)
                    else ExcelCell.Text("Cash update waiting to sync", STYLE_DISCLOSURE_WARNING)
                )
            )
        )

        if (!isVerified || cashState.error.isNotBlank()) {
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text("DISCLOSURE", STYLE_DISCLOSURE_WARNING),
                        ExcelCell.Text("Cloud cash balance adjustment history is currently unconfirmed or offline. Unconfirmed deltas are excluded from verified financial totals. ${cashState.error}", STYLE_DISCLOSURE_WARNING)
                    )
                )
            )
        }

        rows.add(ExcelRowSpec(emptyList(), heightPoints = 8.0))
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("REVISION #", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CONFIRMED AT (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("REVISION REF", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ACTOR NAME", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ACTOR UID", STYLE_TABLE_HEADER),
                    ExcelCell.Text("BEFORE AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DELTA AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AFTER AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("REASON / AUDIT NOTE", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val headerRowIdx = rows.size
        sortedEdits.forEach { edit ->
            val beforeRs = edit.beforePaise / 100.0
            val deltaRs = edit.deltaPaise / 100.0
            val afterRs = edit.afterPaise / 100.0
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IntegerNum(edit.revision),
                        ExcelCell.IstDateTime(edit.confirmedAt),
                        ExcelCell.Text("Rev #${edit.revision} • ${ExcelWorkbookEngine.formatIstDateTimeText(edit.confirmedAt)}", STYLE_TEXT),
                        ExcelCell.Text(edit.actorName.ifBlank { edit.actorUid }, STYLE_TEXT_BOLD),
                        ExcelCell.Text(edit.actorUid, STYLE_TEXT),
                        ExcelCell.CurrencyInr(beforeRs),
                        ExcelCell.CurrencyInr(deltaRs, bold = true),
                        ExcelCell.CurrencyInr(afterRs, bold = true),
                        ExcelCell.Text(edit.reason.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val lastDataRow = rows.size
        val netSumRs = sortedEdits.sumOf { it.deltaPaise } / 100.0
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${sortedEdits.size} Revisions)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(netSumRs, bold = true),
                    if (isVerified) ExcelCell.CurrencyInr(effectiveCash, bold = true)
                    else ExcelCell.Text("Cash update waiting to sync", STYLE_DISCLOSURE_WARNING),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )

        val sheet = ExcelSheetSpec(
            name = "Cash Adjustment Audit",
            columnWidths = listOf(14.0, 22.0, 26.0, 20.0, 18.0, 20.0, 20.0, 20.0, 34.0),
            rows = rows,
            freezeTopRows = headerRowIdx,
            autoFilterHeaderRow = headerRowIdx,
            autoFilterLastRow = lastDataRow.coerceAtLeast(headerRowIdx)
        )

        return ExcelWorkbookSpec(
            title = "$bizName - Cash Adjustment Audit",
            sheets = listOf(sheet)
        )
    }

    // =========================================================================
    // 12. MY ACCOUNT STATEMENT WORKBOOK (.xlsx — Partner Individual Statement)
    // =========================================================================
    fun buildMyAccountStatementWorkbook(
        snapshot: MyAccountSnapshot,
        settings: AppSettingsEntity
    ): ExcelWorkbookSpec {
        val isTamil = settings.language == "ta"
        val bizName = settings.businessName.ifBlank { snapshot.businessName.ifBlank { "AIDHUNT TRAC" } }
        val contact = contactLine(settings)
        val genMillis = System.currentTimeMillis()
        val account = snapshot.signedAccount
        val cash = snapshot.cashProjection

        // Sheet 1: 1. My Account Summary
        val s1Rows = mutableListOf<ExcelRowSpec>()
        s1Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "எனது கணக்கு அறிக்கை — ${snapshot.actorName}" else "MY ACCOUNT STATEMENT — ${snapshot.actorName}",
                periodLabel = if (isTamil) "முழு காலக் கணக்கு (All-Time)" else "All-Time Individual Partner Statement",
                generatedAtMillis = genMillis,
                filtersLabel = "${snapshot.actorName} (${snapshot.displayRole(isTamil)})",
                recordCountSummary = "${snapshot.workSummary.uniqueJobs.size} Jobs | ${snapshot.collectionsSummary.paymentsCollectedByMe.size} Collections | ${snapshot.withdrawalsSummary.receivedByMe.size} Withdrawals"
            )
        )
        s1Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("ACCOUNT ITEM", STYLE_TABLE_HEADER),
                    ExcelCell.Text("VALUE (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DETAILS", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val s1HeaderIdx = s1Rows.size
        if (account != null) {
            fun addRow(label: String, cell: ExcelCell, detail: String) {
                s1Rows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.Text(label, STYLE_TEXT_BOLD),
                            cell,
                            ExcelCell.Text(detail, STYLE_TEXT)
                        )
                    )
                )
            }
            addRow("Partner Name & Share", ExcelCell.Text(account.shareBadgeLabel(isTamil), STYLE_TEXT_BOLD), "${snapshot.actorName} (${snapshot.displayRole(isTamil)})")
            addRow("Profit Share Earned", ExcelCell.CurrencyInr(account.totalEarnedProfit, bold = true), "All-time earned share of distributable profit")
            addRow("Withdrawn from Share", ExcelCell.CurrencyInr(account.profitTaken), "Cumulative withdrawals applied to profit share")
            addRow("Remaining Profit Share (Signed)", ExcelCell.CurrencyInr(account.signedRemainingProfit, bold = true), "True signed balance (negative indicates historical excess withdrawal)")
            addRow("Personal Expenses to Receive", ExcelCell.CurrencyInr(account.reimbursementRemaining, bold = true), "Business expenses paid personally (I Paid) pending reimbursement")
            addRow("Outstanding Partner Advance", ExcelCell.CurrencyInr(account.confirmedAdvanceOutstanding), "Confirmed Partner Advance balance (separate from historical excess)")
            addRow("Total to Get (All-Time Entitlement)", ExcelCell.CurrencyInr(account.availableFromOwnEntitlement, bold = true), "Remaining Profit Share + Personal Expenses to Receive")
            if (cash != null) {
                addRow("Shared Business Cash Available", ExcelCell.CurrencyInr(cash.authoritativeAvailableCash, bold = true), cash.shortStatusLabel(isTamil))
            }
            if (account.hasHistoricalExcess) {
                s1Rows.add(
                    ExcelRowSpec(
                        cells = listOf(
                            ExcelCell.Text("HISTORICAL EXCESS NOTICE", STYLE_DISCLOSURE_WARNING),
                            ExcelCell.CurrencyInr(account.historicalExcessRequiringReview, bold = true),
                            ExcelCell.Text("Requires Partner review; NOT auto-converted to confirmed Partner Advance", STYLE_DISCLOSURE_WARNING)
                        )
                    )
                )
            }
        }
        val sheet1 = ExcelSheetSpec(
            name = "1. My Account Summary",
            columnWidths = listOf(34.0, 22.0, 56.0),
            rows = s1Rows,
            freezeTopRows = s1HeaderIdx,
            autoFilterHeaderRow = s1HeaderIdx,
            autoFilterLastRow = s1Rows.size.coerceAtLeast(s1HeaderIdx)
        )

        // Sheet 2: 2. My Work
        val s2Rows = mutableListOf<ExcelRowSpec>()
        s2Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "MY WORK ENTRIES (DEDUPLICATED) — ${snapshot.actorName}",
                periodLabel = "All-Time",
                generatedAtMillis = genMillis,
                filtersLabel = "Entered By Me or Operated By Me",
                recordCountSummary = "${snapshot.workSummary.uniqueJobs.size} Unique Jobs"
            )
        )
        s2Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("BILL REF", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK DATE (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CUSTOMER", STYLE_TABLE_HEADER),
                    ExcelCell.Text("WORK TYPE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TRACTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DURATION (MIN)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("BILLED (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("PAID (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DUE (INR)", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val s2HeaderIdx = s2Rows.size
        snapshot.workSummary.uniqueJobs.forEach { j ->
            s2Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text(ReceiptReferenceFormatter.workBillRef(snapshot.workspaceId, j.id), STYLE_TEXT_BOLD),
                        ExcelCell.IstDate(j.startTimeMillis.takeIf { it > 0L } ?: j.createdAt),
                        ExcelCell.Text(j.customerName, STYLE_TEXT_BOLD),
                        ExcelCell.Text(j.workType, STYLE_TEXT),
                        ExcelCell.Text(j.tractorLabel, STYLE_TEXT),
                        ExcelCell.IntegerNum(j.durationMinutes),
                        ExcelCell.CurrencyInr(j.totalAmount),
                        ExcelCell.CurrencyInr(j.amountReceived),
                        ExcelCell.CurrencyInr(j.pendingAmount)
                    )
                )
            )
        }
        val s2LastDataRow = s2Rows.size
        s2Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${snapshot.workSummary.uniqueJobs.size} Jobs)", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.IntegerNum(snapshot.workSummary.totalDurationMinutes, bold = true),
                    ExcelCell.CurrencyInr(snapshot.workSummary.totalUniqueBilled, bold = true),
                    ExcelCell.CurrencyInr(snapshot.workSummary.totalUniqueReceived, bold = true),
                    ExcelCell.CurrencyInr(snapshot.workSummary.totalUniquePending, bold = true)
                )
            )
        )
        val sheet2 = ExcelSheetSpec(
            name = "2. My Work",
            columnWidths = listOf(16.0, 18.0, 24.0, 20.0, 18.0, 16.0, 18.0, 18.0, 18.0),
            rows = s2Rows,
            freezeTopRows = s2HeaderIdx,
            autoFilterHeaderRow = s2HeaderIdx,
            autoFilterLastRow = s2LastDataRow.coerceAtLeast(s2HeaderIdx)
        )

        // Sheet 3: 3. My Collections
        val s3Rows = mutableListOf<ExcelRowSpec>()
        s3Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "MY COLLECTIONS RECEIVED — ${snapshot.actorName}",
                periodLabel = "All-Time",
                generatedAtMillis = genMillis,
                filtersLabel = "Collector: ${snapshot.actorName}",
                recordCountSummary = "${snapshot.collectionsSummary.paymentsCollectedByMe.size} Receipts"
            )
        )
        s3Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("RECEIPT REF", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DATE (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CUSTOMER", STYLE_TABLE_HEADER),
                    ExcelCell.Text("METHOD", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val s3HeaderIdx = s3Rows.size
        snapshot.collectionsSummary.paymentsCollectedByMe.forEach { p ->
            s3Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.Text(ReceiptReferenceFormatter.paymentReceiptRef(snapshot.workspaceId, p.id), STYLE_TEXT_BOLD),
                        ExcelCell.IstDateTime(p.collectedAt.takeIf { it > 0L } ?: p.createdAt),
                        ExcelCell.Text(p.customerName.ifBlank { "Customer #${p.customerId}" }, STYLE_TEXT_BOLD),
                        ExcelCell.Text(p.paymentMethod, STYLE_TEXT),
                        ExcelCell.CurrencyInr(p.amount),
                        ExcelCell.Text(p.notes.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val s3LastDataRow = s3Rows.size
        s3Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${snapshot.collectionsSummary.paymentsCollectedByMe.size})", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.Text("Cash: ${snapshot.collectionsSummary.cashCollected}", STYLE_TEXT_BOLD),
                    ExcelCell.Text("Non-Cash: ${snapshot.collectionsSummary.nonCashCollected}", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(snapshot.collectionsSummary.totalCollected, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )
        val sheet3 = ExcelSheetSpec(
            name = "3. My Collections",
            columnWidths = listOf(16.0, 22.0, 24.0, 16.0, 18.0, 28.0),
            rows = s3Rows,
            freezeTopRows = s3HeaderIdx,
            autoFilterHeaderRow = s3HeaderIdx,
            autoFilterLastRow = s3LastDataRow.coerceAtLeast(s3HeaderIdx)
        )

        // Sheet 4: 4. My Expenses
        val allMyExpenses = (snapshot.expensesSummary.personallyPaidByMe + snapshot.expensesSummary.businessPaidByMe)
            .sortedByDescending { it.dateTimestamp.takeIf { ts -> ts > 0L } ?: it.createdAt }
        val s4Rows = mutableListOf<ExcelRowSpec>()
        s4Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "MY EXPENSES (PERSONAL VS BUSINESS PAID) — ${snapshot.actorName}",
                periodLabel = "All-Time",
                generatedAtMillis = genMillis,
                filtersLabel = "Member: ${snapshot.actorName}",
                recordCountSummary = "${allMyExpenses.size} Expense Entries"
            )
        )
        s4Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("DATE (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CATEGORY", STYLE_TABLE_HEADER),
                    ExcelCell.Text("FUNDING SOURCE", STYLE_TABLE_HEADER),
                    ExcelCell.Text("TRACTOR", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val s4HeaderIdx = s4Rows.size
        allMyExpenses.forEach { e ->
            val isPersonal = e.paidBy.equals("I Paid", ignoreCase = true)
            s4Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IstDate(e.dateTimestamp.takeIf { it > 0L } ?: e.createdAt),
                        ExcelCell.Text(e.expenseType, STYLE_TEXT_BOLD),
                        ExcelCell.Text(if (isPersonal) "Personal (To Receive)" else "Business Cash Paid", STYLE_TEXT),
                        ExcelCell.Text(e.tractorLabel.ifBlank { "-" }, STYLE_TEXT),
                        ExcelCell.CurrencyInr(e.amount),
                        ExcelCell.Text(e.description.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val s4LastDataRow = s4Rows.size
        s4Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${allMyExpenses.size})", STYLE_TEXT_BOLD),
                    ExcelCell.Text("Personal: ${snapshot.expensesSummary.totalPersonallyPaid}", STYLE_TEXT_BOLD),
                    ExcelCell.Text("Business: ${snapshot.expensesSummary.totalBusinessPaid}", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(snapshot.expensesSummary.totalPersonallyPaid + snapshot.expensesSummary.totalBusinessPaid, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )
        val sheet4 = ExcelSheetSpec(
            name = "4. My Expenses",
            columnWidths = listOf(18.0, 22.0, 24.0, 18.0, 18.0, 28.0),
            rows = s4Rows,
            freezeTopRows = s4HeaderIdx,
            autoFilterHeaderRow = s4HeaderIdx,
            autoFilterLastRow = s4LastDataRow.coerceAtLeast(s4HeaderIdx)
        )

        // Sheet 5: 5. My Withdrawals
        val s5Rows = mutableListOf<ExcelRowSpec>()
        s5Rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = "MY WITHDRAWALS & ADVANCES — ${snapshot.actorName}",
                periodLabel = "All-Time",
                generatedAtMillis = genMillis,
                filtersLabel = "Partner: ${snapshot.actorName}",
                recordCountSummary = "${snapshot.withdrawalsSummary.receivedByMe.size} Withdrawals"
            )
        )
        s5Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("DATE (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CATEGORY", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT (INR)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("NOTES", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val s5HeaderIdx = s5Rows.size
        snapshot.withdrawalsSummary.receivedByMe.forEach { w ->
            s5Rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IstDateTime(w.timestamp.takeIf { it > 0L } ?: w.createdAt),
                        ExcelCell.Text(w.category, STYLE_TEXT_BOLD),
                        ExcelCell.CurrencyInr(w.amount),
                        ExcelCell.Text(w.note.ifBlank { "-" }, STYLE_TEXT)
                    )
                )
            )
        }
        val s5LastDataRow = s5Rows.size
        s5Rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("TOTAL (${snapshot.withdrawalsSummary.receivedByMe.size})", STYLE_TEXT_BOLD),
                    ExcelCell.Text("", STYLE_TEXT_BOLD),
                    ExcelCell.CurrencyInr(snapshot.withdrawalsSummary.totalReceivedByMe, bold = true),
                    ExcelCell.Text("", STYLE_TEXT_BOLD)
                )
            )
        )
        val sheet5 = ExcelSheetSpec(
            name = "5. My Withdrawals",
            columnWidths = listOf(22.0, 26.0, 20.0, 36.0),
            rows = s5Rows,
            freezeTopRows = s5HeaderIdx,
            autoFilterHeaderRow = s5HeaderIdx,
            autoFilterLastRow = s5LastDataRow.coerceAtLeast(s5HeaderIdx)
        )

        return ExcelWorkbookSpec(
            title = "$bizName - My Account Statement (${snapshot.actorName})",
            sheets = listOf(sheet1, sheet2, sheet3, sheet4, sheet5)
        )
    }

    // =========================================================================
    // 13. MY ACTIVITY REPORT WORKBOOK (.xlsx — Partner & Operator Safe)
    // =========================================================================
    fun buildMyActivityReportWorkbook(
        snapshot: MyAccountSnapshot,
        settings: AppSettingsEntity
    ): ExcelWorkbookSpec {
        val isTamil = settings.language.equals("TA", ignoreCase = true)
        val bizName = settings.businessName.ifBlank { snapshot.businessName.ifBlank { "AIDHUNT TRAC" } }
        val contact = contactLine(settings)
        val genMillis = System.currentTimeMillis()

        val rows = mutableListOf<ExcelRowSpec>()
        rows.addAll(
            headerBannerRows(
                businessName = bizName,
                contactInfo = contact,
                reportTitle = if (isTamil) "என் செயல்பாட்டு அறிக்கை — ${snapshot.actorName}" else "MY ACTIVITY REPORT — ${snapshot.actorName}",
                periodLabel = snapshot.dateFilter.selectionLabel(isTamil),
                generatedAtMillis = genMillis,
                filtersLabel = "${snapshot.actorName} (${snapshot.displayRole(isTamil)}) • Category: ${snapshot.categoryFilter.label(isTamil)}",
                recordCountSummary = "${snapshot.activities.size} Activity Event(s)"
            )
        )
        rows.add(
            ExcelRowSpec(
                cells = listOf(
                    ExcelCell.Text("DATE & TIME (IST)", STYLE_TABLE_HEADER),
                    ExcelCell.Text("CATEGORY", STYLE_TABLE_HEADER),
                    ExcelCell.Text("SHORT REF", STYLE_TABLE_HEADER),
                    ExcelCell.Text("ACTIVITY", STYLE_TABLE_HEADER),
                    ExcelCell.Text("DETAILS", STYLE_TABLE_HEADER),
                    ExcelCell.Text("AMOUNT (INR)", STYLE_TABLE_HEADER)
                ),
                heightPoints = 22.0
            )
        )
        val headerIdx = rows.size
        snapshot.activities.forEach { item ->
            rows.add(
                ExcelRowSpec(
                    cells = listOf(
                        ExcelCell.IstDateTime(item.timestampMillis),
                        ExcelCell.Text(item.category.label(isTamil), STYLE_TEXT_BOLD),
                        ExcelCell.Text(item.shortRef ?: "-", STYLE_TEXT),
                        ExcelCell.Text(item.title(isTamil), STYLE_TEXT_BOLD),
                        ExcelCell.Text(item.subtitle(isTamil), STYLE_TEXT),
                        item.amount?.let { ExcelCell.CurrencyInr(it) } ?: ExcelCell.Text("-", STYLE_TEXT)
                    )
                )
            )
        }
        val sheet1 = ExcelSheetSpec(
            name = "1. My Activities",
            columnWidths = listOf(22.0, 16.0, 14.0, 28.0, 32.0, 18.0),
            rows = rows,
            freezeTopRows = headerIdx,
            autoFilterHeaderRow = headerIdx,
            autoFilterLastRow = rows.size.coerceAtLeast(headerIdx)
        )

        return ExcelWorkbookSpec(
            title = "$bizName - My Activity Report (${snapshot.actorName})",
            sheets = listOf(sheet1)
        )
    }
}
