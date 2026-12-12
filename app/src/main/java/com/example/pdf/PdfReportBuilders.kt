package com.example.pdf

import android.graphics.Color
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
import com.example.data.reporting.ReportTimeZone
import com.example.data.reporting.WithdrawalsReportSnapshot
import com.example.ui.components.formatInrWithDecimals
import com.example.ui.util.WorkBillingCalculator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object PdfReportBuilders {

    private val istZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")

    private val dateFormat: SimpleDateFormat
        get() = SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH).apply {
            timeZone = istZone
        }

    private val dateTimeFormat: SimpleDateFormat
        get() = SimpleDateFormat("dd MMM yyyy, hh:mm a 'IST'", Locale.ENGLISH).apply {
            timeZone = istZone
        }

    private val colGreen = Color.rgb(22, 101, 52)
    private val colRed = Color.rgb(185, 28, 28)
    private val colAmber = Color.rgb(180, 83, 9)
    private val colBlue = Color.rgb(30, 64, 175)
    private val colDark = Color.rgb(15, 23, 42)
    private val colMuted = Color.rgb(71, 85, 105)

    private fun fmt(amount: Double, currency: String = "₹"): String =
        formatInrWithDecimals(amount, currency)

    private fun fmtSigned(amount: Double, currency: String = "₹"): String = when {
        amount > 0.005 -> "+${fmt(amount, currency)}"
        amount < -0.005 -> "-${fmt(abs(amount), currency)}"
        else -> fmt(0.0, currency)
    }

    private fun fmtCashStatus(status: CashBalanceStatus, isTamil: Boolean, currency: String): String =
        status.displayText(isTamil) { fmt(it, currency) }

    private fun contactLine(settings: AppSettingsEntity): String {
        val parts = listOfNotNull(
            settings.businessPhone.takeIf { it.isNotBlank() }?.let { "Phone: $it" },
            settings.businessAddress.takeIf { it.isNotBlank() }
        )
        return parts.joinToString(" | ")
    }

    private fun buildDisclosureBlock(
        disclosure: DataCompletenessDisclosure,
        isTamil: Boolean,
        currency: String,
        extraLines: List<String> = emptyList()
    ): PdfSectionBlock.DisclosureBox? {
        val lines = mutableListOf<String>()
        lines.addAll(extraLines.filter { it.isNotBlank() })
        lines.addAll(disclosure.notices(isTamil))

        val p = disclosure.pendingAndRejected
        if (p.pendingJobCount > 0 || p.pendingPaymentCount > 0 || p.pendingExpenseCount > 0 || p.pendingWithdrawalCount > 0) {
            val detailEn = buildString {
                append("Excluded Pending Records: ")
                val items = mutableListOf<String>()
                if (p.pendingJobCount > 0) items.add("${p.pendingJobCount} job(s)")
                if (p.pendingPaymentCount > 0) items.add("${p.pendingPaymentCount} payment(s) (${fmt(p.pendingPaymentAmount, currency)})")
                if (p.pendingExpenseCount > 0) items.add("${p.pendingExpenseCount} expense(s) (${fmt(p.pendingExpenseAmount, currency)})")
                if (p.pendingWithdrawalCount > 0) items.add("${p.pendingWithdrawalCount} withdrawal(s) (${fmt(p.pendingWithdrawalAmount, currency)})")
                append(items.joinToString(", "))
            }
            lines.add(detailEn)
        }
        if (p.rejectedQueueOpCount > 0 || p.blockedQueueOpCount > 0) {
            lines.add("Sync Queue Review Required: ${p.rejectedQueueOpCount} rejected, ${p.blockedQueueOpCount} blocked operation(s) excluded from confirmed totals.")
        }
        val u = disclosure.undated
        if (u.undatedLegacyReceiptsCount > 0) {
            lines.add("Undated Legacy Job Receipts: ${u.undatedLegacyReceiptsCount} receipt(s) totaling ${fmt(u.undatedLegacyReceiptsAmount, currency)} have no recorded collection date and are disclosed separately.")
        }

        val distinct = lines.distinct()
        if (distinct.isEmpty()) return null
        return PdfSectionBlock.DisclosureBox(
            title = if (isTamil) "தரவு முழுமை மற்றும் ஒத்திசைவு குறிப்புகள்" else "DATA COMPLETENESS & RECONCILIATION DISCLOSURES",
            lines = distinct,
            isWarning = p.hasPending || p.needsReview || disclosure.unverifiedReasons.isNotEmpty()
        )
    }

    // =========================================================================
    // 1. MONTHLY BUSINESS STATEMENT PDF
    // =========================================================================
    fun buildMonthlyBusinessStatementSpec(
        snapshot: MonthlyBusinessStatementSnapshot,
        settings: AppSettingsEntity,
        appliedFiltersLabel: String = ""
    ): PdfReportSpec {
        val isTamil = settings.language == "ta" || snapshot.metadata.isTamil
        val cur = settings.currency.ifBlank { snapshot.metadata.currency.ifBlank { "₹" } }
        val periodLabel = snapshot.metadata.period.label(isTamil)
        val generatedLabel = dateTimeFormat.format(Date(snapshot.metadata.generatedAtMillis))
        val filtersLabel = appliedFiltersLabel.ifBlank {
            val partnerNote = snapshot.metadata.activeFilters.partnerUid?.let { "Partner Filter: $it" }
                ?: if (isTamil) "முழு வணிகம் (அனைத்து பங்குதாரர்கள்)" else "All Partners (Whole Business)"
            "Period: $periodLabel • $partnerNote"
        }

        val blocks = mutableListOf<PdfSectionBlock>()

        // 1A. Dual Operating Profitability & Executive Summary
        val prof = snapshot.profitability
        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "இரட்டை இயக்க லாபச் சுருக்கம் (Cash-Only vs Total Operating Net)" else "EXECUTIVE PROFITABILITY SUMMARY (DUAL OPERATING NET)",
                metrics = listOf(
                    PdfKeyValueMetric(
                        if (isTamil) "வேலை பதிவு (Work Billed by Work Date)" else "Work Billed (by Actual Work Date)",
                        fmt(prof.workBilled, cur),
                        colBlue,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "வசூல் (Collections by Receipt Date)" else "Collections Received (by Receipt Date)",
                        fmt(prof.totalCollections, cur),
                        colGreen,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "வணிகப் பணச் செலவு (Business Paid)" else "Business Paid Expenses (Reduces Cash)",
                        fmt(prof.businessPaidExpensesNet, cur),
                        colRed
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "பங்குதாரர் சொந்தச் செலவு (I Paid)" else "Partner Personal Expenses (I Paid - Non-Cash)",
                        fmt(prof.personallyFundedExpensesNet, cur),
                        colAmber
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "மொத்த இயக்கச் செலவு (Total Operating Expenses)" else "Total Operating Expenses (All Funding Sources)",
                        fmt(prof.totalOperatingExpensesNet, cur),
                        colRed,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "பண அடிப்படையிலான நிகர லாபம் (Cash-Only Net)" else "Cash-Only Operating Net (Collections - Business Paid)",
                        fmt(prof.cashOnlyNet, cur),
                        if (prof.cashOnlyNet >= 0) colGreen else colRed,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "மொத்த இயக்க நிகர லாபம் (Total Operating Net)" else "Total Operating Net (Collections - All Operating Expenses)",
                        fmt(prof.totalOperatingNet, cur),
                        if (prof.totalOperatingNet >= 0) colGreen else colRed,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "வேலை அடிப்படையிலான நிகர லாபம் (Accrual Net)" else "Accrual Operating Net (Work Billed - All Expenses)",
                        fmt(prof.accrualWorkLessOperatingExpenses, cur),
                        colDark
                    )
                )
            )
        )

        // 1B. Cash Reconciliation & Opening/Closing Status
        val cash = snapshot.cashReconciliation
        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "பணக் கணக்கு சமரசம் (Cash Reconciliation)" else "BUSINESS CASH RECONCILIATION & VERIFICATION STATUS",
                metrics = listOf(
                    PdfKeyValueMetric(
                        if (isTamil) "தொடக்க கையிருப்பு (Opening Cash)" else "Opening Cash Balance",
                        fmtCashStatus(cash.openingCashBalance, isTamil, cur),
                        if (cash.openingCashBalance.isVerified) colDark else colAmber,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "+ உறுதிப்படுத்தப்பட்ட ரொக்க வரவு" else "+ Verified Cash Collections Inflow",
                        fmt(cash.verifiedCashInflows, cur),
                        colGreen
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "- வணிகப் பணச் செலவு (Business Paid)" else "- Business Paid Cash Expenses Outflow",
                        fmt(cash.verifiedBusinessCashOutflows, cur),
                        colRed
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "- பங்குதாரர் எடுப்புகள் (Withdrawals)" else "- Verified Partner Withdrawals Outflow",
                        fmt(cash.verifiedWithdrawalsOutflows, cur),
                        colAmber
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "± பண சரிசெய்தல் (Confirmed Adjustments)" else "± Confirmed Cash Balance Adjustments (${cash.adjustmentsCount})",
                        fmtSigned(cash.verifiedCashAdjustments, cur),
                        colBlue
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "உறுதிப்படுத்தப்பட்ட நிகர பண மாற்றம்" else "Verified Net Cash Movement in Period",
                        fmtSigned(cash.verifiedNetCashMovement, cur),
                        if (cash.verifiedNetCashMovement >= 0) colGreen else colRed,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "இறுதி கையிருப்பு (Closing Cash)" else "Closing Cash Balance",
                        fmtCashStatus(cash.closingCashBalance, isTamil, cur),
                        if (cash.closingCashBalance.isVerified) colGreen else colAmber,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "வங்கி / UPI வரவு (Non-Cash)" else "Non-Cash / UPI Collections (Tracked Separately)",
                        fmt(cash.nonCashCollectionsInPeriod, cur),
                        colMuted
                    )
                )
            )
        )

        // 1C. Work, Collections, Expense Funding & Receivables Summary
        val ws = snapshot.workSummary
        val cs = snapshot.collectionSummary
        val es = snapshot.expenseSummary
        val rs = snapshot.receivablesSummary
        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "வேலை, வசூல், செலவு நிதி மூலம் மற்றும் நிலுவை சுருக்கம்" else "WORK, COLLECTIONS ATTRIBUTION, EXPENSE FUNDING & RECEIVABLES",
                metrics = listOf(
                    PdfKeyValueMetric(
                        "Total Jobs & Tractor Hours",
                        "${ws.jobCount} jobs • ${WorkBillingCalculator.formatDurationDetailed(ws.totalDurationMinutes)}",
                        colDark,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        "Period Work Unpaid (as of Period End)",
                        fmt(ws.unpaidOnPeriodWorkAsOfPeriodEnd, cur),
                        colRed
                    ),
                    PdfKeyValueMetric(
                        "Collections for Current Period Work",
                        fmt(cs.collectedForCurrentPeriodWork, cur),
                        colGreen
                    ),
                    PdfKeyValueMetric(
                        "Collections for Prior Period Customer Dues",
                        fmt(cs.collectedForPriorPeriodDues, cur),
                        colBlue
                    ),
                    PdfKeyValueMetric(
                        "Cash vs Non-Cash Receipts (${cs.receiptCount})",
                        "Cash: ${fmt(cs.cashCollected, cur)} | Non-Cash: ${fmt(cs.nonCashCollected, cur)}",
                        colDark
                    ),
                    PdfKeyValueMetric(
                        "Expenses: Business Paid vs I Paid",
                        "Biz: ${fmt(es.businessPaid.netAmount, cur)} | I Paid: ${fmt(es.personallyFundedIPaid.netAmount, cur)}",
                        colDark
                    ),
                    PdfKeyValueMetric(
                        "Expenses: Loan Funded / Unspecified",
                        "Loan: ${fmt(es.loanFunded.netAmount, cur)} | Unspec: ${fmt(es.unknownFunding.netAmount, cur)}",
                        colMuted
                    ),
                    PdfKeyValueMetric(
                        "Live Total Customer Dues (All-Time)",
                        "${fmt(rs.liveTotalCustomerDues, cur)} (${rs.liveDueCustomerCount} accounts)",
                        colRed,
                        bold = true
                    )
                )
            )
        )

        // 1D. Disclosures
        buildDisclosureBlock(
            disclosure = snapshot.disclosure,
            isTamil = isTamil,
            currency = cur,
            extraLines = snapshot.metadata.reportingCriteriaNotes
        )?.let { blocks.add(it) }

        // 1E. Partner Period Profit vs Cumulative All-Time Entitlement Table
        val ps = snapshot.partnerSummary
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "பங்குதாரர் கால லாபப் பங்கு மற்றும் ஒட்டுமொத்த எடுப்பு தகுதி" else "PARTNER PERIOD PROFIT SHARE VS CUMULATIVE ALL-TIME ENTITLEMENT",
                subtitle = "Period Distributable Profit: ${fmt(ps.periodDistributableProfit, cur)} • Period filters never alter cumulative all-time withdrawal eligibility.",
                columns = listOf(
                    PdfColumnSpec("PARTNER & ROLE", 0.22f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("SHARE %", 0.09f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("PERIOD PROFIT", 0.14f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("PERIOD I PAID", 0.14f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("PERIOD WITHDRAWN", 0.14f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("PERIOD NET CHG", 0.13f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("ALL-TIME TO GET", 0.14f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = ps.periodAccounts.map { p ->
                    val statusTag = if (p.isFormerMember) " (Former)" else ""
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("${p.partnerName}$statusTag (${p.role})", bold = true),
                            PdfTableCell(String.format(Locale.ENGLISH, "%.1f%%", p.profitSharePercentage)),
                            PdfTableCell(fmt(p.periodEarnedProfitShare, cur), textColor = if (p.periodEarnedProfitShare >= 0) colGreen else colRed),
                            PdfTableCell(fmt(p.periodPersonalInvestmentsIPaid, cur), textColor = colBlue),
                            PdfTableCell(fmt(p.periodTotalWithdrawals, cur), textColor = colAmber),
                            PdfTableCell(fmtSigned(p.periodNetEntitlementChange, cur)),
                            PdfTableCell(fmt(p.cumulativeLiveEntitlement, cur), textColor = if (p.cumulativeLiveEntitlement >= 0) colGreen else colRed, bold = true)
                        )
                    )
                } + if (ps.periodAccounts.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${ps.periodAccounts.size} Partners)", bold = true),
                                PdfTableCell(String.format(Locale.ENGLISH, "%.1f%%", ps.periodAccounts.sumOf { it.profitSharePercentage }), bold = true),
                                PdfTableCell(fmt(ps.periodAccounts.sumOf { it.periodEarnedProfitShare }, cur), bold = true),
                                PdfTableCell(fmt(ps.periodAccounts.sumOf { it.periodPersonalInvestmentsIPaid }, cur), bold = true),
                                PdfTableCell(fmt(ps.periodAccounts.sumOf { it.periodTotalWithdrawals }, cur), bold = true),
                                PdfTableCell(fmtSigned(ps.periodAccounts.sumOf { it.periodNetEntitlementChange }, cur), bold = true),
                                PdfTableCell(fmt(ps.periodAccounts.sumOf { it.cumulativeLiveEntitlement }, cur), bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        // 1F. Expense Category Breakdown Table
        if (es.byCategory.isNotEmpty()) {
            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = if (isTamil) "செலவு வகை வாரியான சுருக்கம்" else "OPERATING EXPENSES BY CATEGORY",
                    subtitle = "Includes Business Paid, Partner Personal (I Paid), and Loan Funded operating expenses",
                    columns = listOf(
                        PdfColumnSpec("EXPENSE CATEGORY", 0.36f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("ENTRIES", 0.14f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("GROSS CHARGED", 0.17f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("REFUNDS", 0.16f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("NET EXPENSE", 0.17f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = es.byCategory.map { cat ->
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell(cat.categoryName, bold = true),
                                PdfTableCell(cat.count.toString()),
                                PdfTableCell(fmt(cat.grossCharged, cur)),
                                PdfTableCell(fmt(cat.refunds, cur), textColor = colGreen),
                                PdfTableCell(fmt(cat.netAmount, cur), textColor = colRed, bold = true)
                            )
                        )
                    } + listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL OPERATING EXPENSES", bold = true),
                                PdfTableCell(es.expenseCount.toString(), bold = true),
                                PdfTableCell(fmt(es.combinedOperating.grossCharged, cur), bold = true),
                                PdfTableCell(fmt(es.combinedOperating.refunds, cur), bold = true),
                                PdfTableCell(fmt(es.combinedOperating.netAmount, cur), textColor = colRed, bold = true)
                            )
                        )
                    )
                )
            )
        }

        // 1G. Work Billed Schedule (by Actual Work Date)
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "வேலை பட்டியல் (Work Billed Schedule by Work Date)" else "WORK BILLED SCHEDULE (BY ACTUAL WORK DATE)",
                subtitle = "${ws.schedule.size} confirmed jobs in selected period",
                columns = listOf(
                    PdfColumnSpec("JOB # / DATE", 0.16f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("CUSTOMER", 0.20f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("WORK & TRACTOR", 0.22f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("DURATION", 0.10f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("BILLED", 0.11f, PdfColumnAlign.RIGHT, bold = true),
                    PdfColumnSpec("PAID", 0.11f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("DUE", 0.10f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = ws.schedule.map { j ->
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("#${j.jobId} • ${dateFormat.format(Date(j.workTimestamp))}"),
                            PdfTableCell(j.customerName, bold = true),
                            PdfTableCell("${j.workType} (${j.tractorLabel} • ${j.attributedPartnerName})"),
                            PdfTableCell(WorkBillingCalculator.formatDuration(j.durationMinutes)),
                            PdfTableCell(fmt(j.totalBilled, cur), bold = true),
                            PdfTableCell(fmt(j.currentPaidOnJob, cur), textColor = colGreen),
                            PdfTableCell(fmt(j.currentPendingOnJob, cur), textColor = if (j.currentPendingOnJob > 0.005) colRed else colMuted, bold = j.currentPendingOnJob > 0.005)
                        )
                    )
                } + if (ws.schedule.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${ws.schedule.size} Jobs)", bold = true),
                                PdfTableCell(""),
                                PdfTableCell(""),
                                PdfTableCell(WorkBillingCalculator.formatDuration(ws.totalDurationMinutes), bold = true),
                                PdfTableCell(fmt(ws.totalWorkBilled, cur), bold = true),
                                PdfTableCell(fmt(ws.currentPaidOnPeriodWork, cur), textColor = colGreen, bold = true),
                                PdfTableCell(fmt(ws.currentUnpaidOnPeriodWork, cur), textColor = colRed, bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        // 1H. Collections Schedule (by Actual Receipt Date)
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "வசூல் பட்டியல் (Collections Schedule by Receipt Date)" else "COLLECTIONS SCHEDULE (BY ACTUAL RECEIPT DATE)",
                subtitle = "${cs.schedule.size} confirmed receipts in selected period",
                columns = listOf(
                    PdfColumnSpec("RECEIPT / DATE", 0.18f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("CUSTOMER", 0.21f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("METHOD", 0.11f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("COLLECTOR & JOB", 0.22f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("PERIOD WORK", 0.14f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("AMOUNT", 0.14f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = cs.schedule.map { r ->
                    val jobsTag = if (r.linkedJobIds.isNotEmpty()) "Jobs: ${r.linkedJobIds.joinToString(",") { "#$it" }}" else "Account Receipt"
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("R#${r.paymentId} • ${dateFormat.format(Date(r.collectedAt))}"),
                            PdfTableCell(r.customerName, bold = true),
                            PdfTableCell(r.paymentMethod),
                            PdfTableCell("${r.collectorName.ifBlank { "Partner" }} ($jobsTag)"),
                            PdfTableCell(
                                if (r.forPriorPeriodDues > 0.005) "Prior: ${fmt(r.forPriorPeriodDues, cur)}"
                                else fmt(r.forCurrentPeriodWork, cur)
                            ),
                            PdfTableCell(fmt(r.amount, cur), textColor = colGreen, bold = true)
                        )
                    )
                } + if (cs.schedule.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${cs.schedule.size} Receipts)", bold = true),
                                PdfTableCell(""),
                                PdfTableCell("Cash: ${fmt(cs.cashCollected, cur)}"),
                                PdfTableCell("Non-Cash: ${fmt(cs.nonCashCollected, cur)}"),
                                PdfTableCell("Prior: ${fmt(cs.collectedForPriorPeriodDues, cur)}", bold = true),
                                PdfTableCell(fmt(cs.datedTotalCollected, cur), textColor = colGreen, bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        // 1I. Operating Expenses Schedule (with Funding Source)
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "இயக்கச் செலவு பட்டியல் (Operating Expenses Schedule)" else "OPERATING EXPENSES SCHEDULE (WITH FUNDING SOURCE)",
                subtitle = "${es.schedule.size} confirmed expense entries in selected period",
                columns = listOf(
                    PdfColumnSpec("EXP # / DATE", 0.17f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("CATEGORY", 0.16f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("FUNDING SOURCE", 0.17f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("TRACTOR / PAID BY", 0.22f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("NOTES", 0.14f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("AMOUNT", 0.14f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = es.schedule.map { e ->
                    val fundingLabel = when (e.fundingKey) {
                        "BUSINESS" -> "Business Paid"
                        "PERSONAL" -> "I Paid (${e.paidByName})"
                        "EXTERNAL_LOAN" -> "Loan Funded"
                        else -> e.paidBy.ifBlank { "Unspecified" }
                    }
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("#${e.expenseId} • ${dateFormat.format(Date(e.dateTimestamp))}"),
                            PdfTableCell(e.expenseType, bold = true),
                            PdfTableCell(
                                fundingLabel,
                                textColor = when (e.fundingKey) {
                                    "BUSINESS" -> colRed
                                    "PERSONAL" -> colAmber
                                    else -> colBlue
                                }
                            ),
                            PdfTableCell("${e.tractorLabel} • ${e.paidByName}"),
                            PdfTableCell(e.description.ifBlank { "-" }),
                            PdfTableCell(
                                if (e.isRefund) "-${fmt(abs(e.amount), cur)}" else fmt(e.amount, cur),
                                textColor = if (e.isRefund) colGreen else colRed,
                                bold = true
                            )
                        )
                    )
                } + if (es.schedule.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${es.schedule.size} Expenses)", bold = true),
                                PdfTableCell(""),
                                PdfTableCell("Biz: ${fmt(es.businessPaid.netAmount, cur)}", bold = true),
                                PdfTableCell("I Paid: ${fmt(es.personallyFundedIPaid.netAmount, cur)}", bold = true),
                                PdfTableCell(""),
                                PdfTableCell(fmt(es.combinedOperating.netAmount, cur), textColor = colRed, bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        // 1J. Partner Withdrawals Schedule
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "பங்குதாரர் எடுப்புகள் பட்டியல் (Partner Withdrawals Schedule)" else "PARTNER WITHDRAWALS SCHEDULE",
                subtitle = "${snapshot.withdrawalSummary.schedule.size} confirmed withdrawals in selected period",
                columns = listOf(
                    PdfColumnSpec("WD # / DATE", 0.18f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("PARTNER", 0.22f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("CATEGORY", 0.18f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("NOTE", 0.26f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("AMOUNT", 0.16f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = snapshot.withdrawalSummary.schedule.map { w ->
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("#${w.withdrawalId} • ${dateFormat.format(Date(w.timestamp))}"),
                            PdfTableCell(w.targetPartnerName, bold = true),
                            PdfTableCell(w.category),
                            PdfTableCell(w.note.ifBlank { "-" }),
                            PdfTableCell(fmt(w.amount, cur), textColor = colAmber, bold = true)
                        )
                    )
                } + if (snapshot.withdrawalSummary.schedule.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${snapshot.withdrawalSummary.withdrawalCount} Withdrawals)", bold = true),
                                PdfTableCell(""),
                                PdfTableCell(""),
                                PdfTableCell(""),
                                PdfTableCell(fmt(snapshot.withdrawalSummary.totalWithdrawals, cur), textColor = colAmber, bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        // 1K. Confirmed Cash Adjustments Schedule (if any exist in period)
        if (cash.adjustmentSchedule.isNotEmpty()) {
            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = if (isTamil) "உறுதிப்படுத்தப்பட்ட பண சரிசெய்தல்கள்" else "CONFIRMED CASH BALANCE ADJUSTMENTS IN PERIOD",
                    subtitle = "${cash.adjustmentSchedule.size} confirmed cloud revision(s)",
                    columns = listOf(
                        PdfColumnSpec("REV / DATE", 0.20f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("ACTOR", 0.18f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("BEFORE", 0.14f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("DELTA", 0.14f, PdfColumnAlign.RIGHT, bold = true),
                        PdfColumnSpec("AFTER", 0.14f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("REASON", 0.20f, PdfColumnAlign.LEFT)
                    ),
                    rows = cash.adjustmentSchedule.map { adj ->
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell("Rev #${adj.revision} • ${dateFormat.format(Date(adj.confirmedAt))}"),
                                PdfTableCell(adj.actorName.ifBlank { adj.actorUid }, bold = true),
                                PdfTableCell(fmt(adj.beforeAmount, cur)),
                                PdfTableCell(fmtSigned(adj.deltaAmount, cur), textColor = if (adj.deltaAmount >= 0) colGreen else colRed, bold = true),
                                PdfTableCell(fmt(adj.afterAmount, cur)),
                                PdfTableCell(adj.reason.ifBlank { "-" })
                            )
                        )
                    }
                )
            )
        }

        val totalRecordsCount = ws.jobCount + cs.receiptCount + es.expenseCount + snapshot.withdrawalSummary.withdrawalCount
        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { snapshot.metadata.businessName.ifBlank { "AIDHUNT TRAC" } },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "மாதாந்திர வணிக அறிக்கை (MONTHLY BUSINESS STATEMENT)" else "MONTHLY BUSINESS STATEMENT & RECONCILIATION REPORT",
            periodLabel = periodLabel,
            generatedAtIstLabel = generatedLabel,
            appliedFiltersLabel = filtersLabel,
            recordCountSummary = "${ws.jobCount} Jobs | ${cs.receiptCount} Receipts | ${es.expenseCount} Expenses | ${snapshot.withdrawalSummary.withdrawalCount} Withdrawals ($totalRecordsCount records)",
            isTamil = isTamil,
            blocks = blocks
        )
    }

    // =========================================================================
    // 2. BUSINESS OVERVIEW PDF
    // =========================================================================
    fun buildBusinessOverviewSpec(
        overview: BusinessOverviewSnapshot,
        settings: AppSettingsEntity,
        scopeLabel: String = "Whole Business",
        selectedMemberLabel: String = "All Partners"
    ): PdfReportSpec {
        val stmt = overview.statement
        val isTamil = settings.language == "ta" || stmt.metadata.isTamil
        val cur = settings.currency.ifBlank { stmt.metadata.currency.ifBlank { "₹" } }
        val periodLabel = stmt.metadata.period.label(isTamil)
        val generatedLabel = dateTimeFormat.format(Date(stmt.metadata.generatedAtMillis))

        val blocks = mutableListOf<PdfSectionBlock>()

        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "வணிக மேலோட்டச் சுருக்கம் ($scopeLabel)" else "BUSINESS OVERVIEW EXECUTIVE SUMMARY ($scopeLabel)",
                metrics = listOf(
                    PdfKeyValueMetric("Work Billed (by Work Date)", fmt(stmt.workSummary.totalWorkBilled, cur), colBlue, bold = true),
                    PdfKeyValueMetric("Collections Received (by Receipt Date)", fmt(stmt.collectionSummary.datedTotalCollected, cur), colGreen, bold = true),
                    PdfKeyValueMetric("Business Paid Expenses", fmt(stmt.profitability.businessPaidExpensesNet, cur), colRed),
                    PdfKeyValueMetric("Partner Personal (I Paid) Expenses", fmt(stmt.profitability.personallyFundedExpensesNet, cur), colAmber),
                    PdfKeyValueMetric("Cash-Only Operating Net", fmt(stmt.profitability.cashOnlyNet, cur), if (stmt.profitability.cashOnlyNet >= 0) colGreen else colRed, bold = true),
                    PdfKeyValueMetric("Total Operating Net (Incl. I Paid)", fmt(stmt.profitability.totalOperatingNet, cur), if (stmt.profitability.totalOperatingNet >= 0) colGreen else colRed, bold = true),
                    PdfKeyValueMetric("Available Business Cash (All-Time)", fmt(overview.availableBusinessCash, cur), colGreen, bold = true),
                    PdfKeyValueMetric("Live Outstanding Customer Dues", fmt(stmt.receivablesSummary.liveTotalCustomerDues, cur), colRed, bold = true),
                    PdfKeyValueMetric("Opening Cash Status", fmtCashStatus(stmt.cashReconciliation.openingCashBalance, isTamil, cur), colMuted),
                    PdfKeyValueMetric("Closing Cash Status", fmtCashStatus(stmt.cashReconciliation.closingCashBalance, isTamil, cur), colMuted)
                )
            )
        )

        buildDisclosureBlock(stmt.disclosure, isTamil, cur, stmt.metadata.reportingCriteriaNotes)?.let { blocks.add(it) }

        // Partner Breakdown Table
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "பங்குதாரர் வாரியான செயல்பாடு" else "PARTNER & MEMBER PERFORMANCE BREAKDOWN",
                subtitle = "Scope: $scopeLabel • Member Filter: $selectedMemberLabel",
                columns = listOf(
                    PdfColumnSpec("PARTNER / ROLE", 0.24f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("WORK BILLED", 0.15f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("COLLECTED", 0.15f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("PENDING DUE", 0.15f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("I PAID EXP", 0.15f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("WITHDRAWN", 0.16f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = overview.partnerBreakdowns.map { b ->
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("${b.partnerName} (${b.role})", bold = true),
                            PdfTableCell(fmt(b.recorded, cur)),
                            PdfTableCell(fmt(b.received, cur), textColor = colGreen),
                            PdfTableCell(fmt(b.due, cur), textColor = if (b.due > 0.005) colRed else colMuted),
                            PdfTableCell(fmt(b.expenses, cur), textColor = colAmber),
                            PdfTableCell(fmt(b.withdrawals, cur), textColor = colBlue, bold = true)
                        )
                    )
                } + if (overview.partnerBreakdowns.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${overview.partnerBreakdowns.size} Members)", bold = true),
                                PdfTableCell(fmt(overview.partnerBreakdowns.sumOf { it.recorded }, cur), bold = true),
                                PdfTableCell(fmt(overview.partnerBreakdowns.sumOf { it.received }, cur), textColor = colGreen, bold = true),
                                PdfTableCell(fmt(overview.partnerBreakdowns.sumOf { it.due }, cur), textColor = colRed, bold = true),
                                PdfTableCell(fmt(overview.partnerBreakdowns.sumOf { it.expenses }, cur), textColor = colAmber, bold = true),
                                PdfTableCell(fmt(overview.partnerBreakdowns.sumOf { it.withdrawals }, cur), textColor = colBlue, bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        // Scoped Work Schedule
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "வேலை பதிவுகள் பட்டியல்" else "SCOPED WORK BILLED SCHEDULE",
                subtitle = "${stmt.workSummary.schedule.size} jobs in selected scope and period",
                columns = listOf(
                    PdfColumnSpec("JOB # / DATE", 0.18f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("CUSTOMER", 0.22f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("WORK & TRACTOR", 0.24f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("BILLED", 0.12f, PdfColumnAlign.RIGHT, bold = true),
                    PdfColumnSpec("PAID", 0.12f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("DUE", 0.12f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = stmt.workSummary.schedule.map { j ->
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("#${j.jobId} • ${dateFormat.format(Date(j.workTimestamp))}"),
                            PdfTableCell(j.customerName, bold = true),
                            PdfTableCell("${j.workType} (${j.tractorLabel})"),
                            PdfTableCell(fmt(j.totalBilled, cur), bold = true),
                            PdfTableCell(fmt(j.currentPaidOnJob, cur), textColor = colGreen),
                            PdfTableCell(fmt(j.currentPendingOnJob, cur), textColor = if (j.currentPendingOnJob > 0.005) colRed else colMuted, bold = true)
                        )
                    )
                }
            )
        )

        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { stmt.metadata.businessName.ifBlank { "AIDHUNT TRAC" } },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "வணிக மேலோட்ட அறிக்கை (BUSINESS OVERVIEW REPORT)" else "BUSINESS OVERVIEW & PARTNER PERFORMANCE REPORT",
            periodLabel = periodLabel,
            generatedAtIstLabel = generatedLabel,
            appliedFiltersLabel = "Scope: $scopeLabel • Member: $selectedMemberLabel • Period: $periodLabel",
            recordCountSummary = "${overview.partnerBreakdowns.size} Members | ${stmt.workSummary.jobCount} Jobs | ${stmt.collectionSummary.receiptCount} Receipts",
            isTamil = isTamil,
            blocks = blocks
        )
    }

    // =========================================================================
    // 3. BULK CUSTOMER CREDIT DUES PDF (Supports PENDING, PAID, ALL + All Filters)
    // =========================================================================
    fun buildCustomerCreditDuesSpec(
        customers: List<CustomerEntity>,
        settings: AppSettingsEntity,
        duesSnapshot: CustomerDuesSnapshot? = null,
        statusFilterLabel: String = "Exported Accounts",
        partnerFilterLabel: String = "All Partners",
        dateFilterLabel: String = "Overall (All-Time)",
        sortLabel: String = "Highest Due",
        searchQuery: String = ""
    ): PdfReportSpec {
        val isTamil = settings.language == "ta" || (duesSnapshot?.metadata?.isTamil == true)
        val cur = settings.currency.ifBlank { "₹" }
        val periodLabel = duesSnapshot?.metadata?.period?.label(isTamil) ?: dateFilterLabel
        val generatedLabel = dateTimeFormat.format(Date(duesSnapshot?.metadata?.generatedAtMillis ?: System.currentTimeMillis()))

        // IMPORTANT: Never filter out balanceDue == 0.0 here! The caller passes the exact
        // filtered & sorted customer list (Pending Due, Fully Paid, or All Accounts).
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

        val blocks = mutableListOf<PdfSectionBlock>()

        val summaryMetrics = mutableListOf(
            PdfKeyValueMetric(
                if (isTamil) "ஏற்றுமதி செய்யப்பட்ட வாடிக்கையாளர்கள்" else "Exported Customer Accounts",
                "${customers.size} accounts ($pendingCount pending, $fullyPaidCount fully paid)",
                colDark,
                bold = true
            ),
            PdfKeyValueMetric(
                if (isTamil) "மொத்த வேலை தொகை (Exported Total Billed)" else "Total Work Billed (Exported Accounts)",
                fmt(exportedTotalBilled, cur),
                colBlue,
                bold = true
            ),
            PdfKeyValueMetric(
                if (isTamil) "மொத்த வரவு (Exported Total Paid)" else "Total Amount Paid (Exported Accounts)",
                fmt(exportedTotalPaid, cur),
                colGreen,
                bold = true
            ),
            PdfKeyValueMetric(
                if (isTamil) "மொத்த நிலுவை (Exported Balance Due)" else "Total Outstanding Due (Exported Accounts)",
                fmt(exportedTotalDue, cur),
                if (exportedTotalDue > 0.005) colRed else colGreen,
                bold = true
            )
        )

        if (duesSnapshot != null) {
            summaryMetrics.add(
                PdfKeyValueMetric(
                    if (isTamil) "முழு வணிக நடப்பு நிலுவை" else "Whole-Business Live Customer Dues (All-Time)",
                    "${fmt(duesSnapshot.liveTotalDues, cur)} (${duesSnapshot.liveDueCustomersCount} due accounts)",
                    colRed
                )
            )
            if (duesSnapshot.isPeriodFiltered) {
                summaryMetrics.add(
                    PdfKeyValueMetric(
                        if (isTamil) "தேர்ந்தெடுத்த கால வேலை / வசூல்" else "Selected Period Work Billed / Collections",
                        "Work: ${fmt(duesSnapshot.periodWorkBilled, cur)} | Collected: ${fmt(duesSnapshot.periodCollections, cur)}",
                        colBlue
                    )
                )
            }
        }

        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "வாடிக்கையாளர் கடன் மற்றும் நிலுவை சுருக்கம்" else "CUSTOMER CREDIT & RECEIVABLES SUMMARY",
                metrics = summaryMetrics
            )
        )

        if (duesSnapshot != null) {
            val extra = listOfNotNull(
                duesSnapshot.historicalBalanceNote.takeIf { it.isNotBlank() }
            )
            buildDisclosureBlock(duesSnapshot.disclosure, isTamil, cur, extra)?.let { blocks.add(it) }
        }

        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "வாடிக்கையாளர் கணக்கு பட்டியல் ($statusFilterLabel)" else "CUSTOMER ACCOUNTS SCHEDULE ($statusFilterLabel)",
                subtitle = "${customers.size} customer account(s) matching active filters",
                columns = listOf(
                    PdfColumnSpec("#", 0.07f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("CUSTOMER NAME", 0.25f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("PHONE & VILLAGE", 0.23f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("TOTAL BILLED", 0.15f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("TOTAL PAID", 0.15f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("BALANCE DUE", 0.15f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = customers.mapIndexed { idx, c ->
                    val phoneLoc = listOfNotNull(
                        c.phone.takeIf { it.isNotBlank() },
                        c.location.takeIf { it.isNotBlank() }
                    ).joinToString(" • ").ifBlank { "-" }
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("${idx + 1}"),
                            PdfTableCell(c.name, bold = true),
                            PdfTableCell(phoneLoc),
                            PdfTableCell(fmt(c.totalBilled, cur)),
                            PdfTableCell(fmt(c.totalPaid, cur), textColor = colGreen),
                            PdfTableCell(
                                fmt(c.balanceDue, cur),
                                textColor = if (c.balanceDue > 0.005) colRed else colGreen,
                                bold = true
                            )
                        )
                    )
                } + if (customers.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL", bold = true),
                                PdfTableCell("${customers.size} Customers", bold = true),
                                PdfTableCell("$pendingCount Due / $fullyPaidCount Paid"),
                                PdfTableCell(fmt(exportedTotalBilled, cur), bold = true),
                                PdfTableCell(fmt(exportedTotalPaid, cur), textColor = colGreen, bold = true),
                                PdfTableCell(fmt(exportedTotalDue, cur), textColor = if (exportedTotalDue > 0.005) colRed else colGreen, bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { duesSnapshot?.metadata?.businessName ?: "AIDHUNT TRAC" },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "வாடிக்கையாளர் நிலுவை மற்றும் கணக்கு அறிக்கை" else "CUSTOMER CREDIT DUE & ACCOUNT SUMMARY REPORT",
            periodLabel = periodLabel,
            generatedAtIstLabel = generatedLabel,
            appliedFiltersLabel = filterParts.joinToString(" • "),
            recordCountSummary = "${customers.size} Customer Accounts ($pendingCount Pending Due, $fullyPaidCount Fully Paid)",
            isTamil = isTamil,
            blocks = blocks
        )
    }

    // =========================================================================
    // 4. INDIVIDUAL CUSTOMER STATEMENT PDF (Multi-page Jobs + Payment Receipts)
    // =========================================================================
    fun buildCustomerStatementSpec(
        customer: CustomerEntity,
        jobs: List<JobEntryEntity>,
        payments: List<PaymentEntity> = emptyList(),
        settings: AppSettingsEntity,
        filterLabel: String = "All Confirmed Transactions"
    ): PdfReportSpec {
        val isTamil = settings.language == "ta"
        val cur = settings.currency.ifBlank { "₹" }
        val sortedJobs = jobs.sortedByDescending { it.startTimeMillis }
        val activePayments = payments
            .filter { it.customerId == customer.id && it.status.equals("ACTIVE", ignoreCase = true) && it.isSynced }
            .sortedByDescending { it.collectedAt }

        val jobsBilledTotal = if (sortedJobs.isNotEmpty()) sortedJobs.sumOf { it.totalAmount } else customer.totalBilled
        val jobsPaidTotal = if (sortedJobs.isNotEmpty()) sortedJobs.sumOf { it.amountReceived } else customer.totalPaid
        val jobsDueTotal = if (sortedJobs.isNotEmpty()) sortedJobs.sumOf { it.pendingAmount } else customer.balanceDue
        val totalDurationMin = sortedJobs.sumOf { it.durationMinutes }

        val blocks = mutableListOf<PdfSectionBlock>()

        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "வாடிக்கையாளர் விவரம் மற்றும் கணக்குச் சுருக்கம்" else "CUSTOMER DETAILS & ACCOUNT BILLING SUMMARY",
                metrics = listOf(
                    PdfKeyValueMetric("Customer Name", customer.name, colDark, bold = true),
                    PdfKeyValueMetric("Phone & Location", listOfNotNull(customer.phone.takeIf { it.isNotBlank() }, customer.location.takeIf { it.isNotBlank() }).joinToString(" • ").ifBlank { "N/A" }, colMuted),
                    PdfKeyValueMetric("Total Work Billed", fmt(customer.totalBilled, cur), colBlue, bold = true),
                    PdfKeyValueMetric("Total Amount Paid", fmt(customer.totalPaid, cur), colGreen, bold = true),
                    PdfKeyValueMetric("Outstanding Balance Due", fmt(customer.balanceDue, cur), if (customer.balanceDue > 0.005) colRed else colGreen, bold = true),
                    PdfKeyValueMetric("Total Jobs & Tractor Hours", "${sortedJobs.size} jobs • ${WorkBillingCalculator.formatDurationDetailed(totalDurationMin)}", colDark)
                )
            )
        )

        // Table 1: Complete Multi-Page Work Billed History (zero truncation!)
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "வேலை விவரப் பட்டியல் (Work Billed History)" else "TRACTOR WORK BILLED SCHEDULE (BY WORK DATE)",
                subtitle = "${sortedJobs.size} work entries for ${customer.name}",
                columns = listOf(
                    PdfColumnSpec("JOB # / WORK DATE", 0.17f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("WORK TYPE & TRACTOR", 0.27f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("HOURS", 0.11f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("RATE/HR", 0.11f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("TOTAL", 0.12f, PdfColumnAlign.RIGHT, bold = true),
                    PdfColumnSpec("PAID", 0.11f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("DUE", 0.11f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = sortedJobs.map { job ->
                    val noteSuffix = if (job.notes.isNotBlank()) " • Note: ${job.notes}" else ""
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("#${job.id} • ${dateFormat.format(Date(job.startTimeMillis))}"),
                            PdfTableCell("${job.workType} (${job.tractorLabel} • ${job.operatorName})$noteSuffix", bold = true),
                            PdfTableCell(WorkBillingCalculator.formatDuration(job.durationMinutes)),
                            PdfTableCell(fmt(job.hourlyRate, cur)),
                            PdfTableCell(fmt(job.totalAmount, cur), bold = true),
                            PdfTableCell(fmt(job.amountReceived, cur), textColor = colGreen),
                            PdfTableCell(
                                fmt(job.pendingAmount, cur),
                                textColor = if (job.pendingAmount > 0.005) colRed else colMuted,
                                bold = job.pendingAmount > 0.005
                            )
                        )
                    )
                } + if (sortedJobs.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${sortedJobs.size} Jobs)", bold = true),
                                PdfTableCell(""),
                                PdfTableCell(WorkBillingCalculator.formatDuration(totalDurationMin), bold = true),
                                PdfTableCell(""),
                                PdfTableCell(fmt(jobsBilledTotal, cur), bold = true),
                                PdfTableCell(fmt(jobsPaidTotal, cur), textColor = colGreen, bold = true),
                                PdfTableCell(fmt(jobsDueTotal, cur), textColor = if (jobsDueTotal > 0.005) colRed else colGreen, bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        // Table 2: Payment Receipt History (when explicit payment records exist)
        if (activePayments.isNotEmpty()) {
            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = if (isTamil) "வசூல் ரசீது பட்டியல் (Payment Receipts History)" else "PAYMENT RECEIPTS SCHEDULE (BY COLLECTION DATE)",
                    subtitle = "${activePayments.size} confirmed payment receipt(s)",
                    columns = listOf(
                        PdfColumnSpec("RECEIPT # / DATE", 0.22f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("PAYMENT METHOD", 0.16f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("LINKED JOB / TRACTOR", 0.24f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("COLLECTED BY & NOTES", 0.22f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("AMOUNT", 0.16f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = activePayments.map { p ->
                        val jobTag = if (p.jobEntryId > 0L) "Job #${p.jobEntryId}" else "Account Payment"
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell("R#${p.id} • ${dateTimeFormat.format(Date(p.collectedAt))}"),
                                PdfTableCell(p.paymentMethod, bold = true),
                                PdfTableCell("$jobTag ${p.tractorLabel.takeIf { it.isNotBlank() }?.let { "($it)" } ?: ""}".trim()),
                                PdfTableCell(listOfNotNull(p.collectedByName.takeIf { it.isNotBlank() }, p.notes.takeIf { it.isNotBlank() }).joinToString(" • ").ifBlank { "-" }),
                                PdfTableCell(fmt(p.amount, cur), textColor = colGreen, bold = true)
                            )
                        )
                    } + listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL RECEIPTS (${activePayments.size})", bold = true),
                                PdfTableCell(""),
                                PdfTableCell(""),
                                PdfTableCell(""),
                                PdfTableCell(fmt(activePayments.sumOf { it.amount }, cur), textColor = colGreen, bold = true)
                            )
                        )
                    )
                )
            )
        }

        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { "AIDHUNT TRAC" },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "வாடிக்கையாளர் கணக்கு அறிக்கை — ${customer.name}" else "CUSTOMER STATEMENT OF ACCOUNT — ${customer.name}",
            periodLabel = filterLabel,
            generatedAtIstLabel = dateTimeFormat.format(Date()),
            appliedFiltersLabel = "Customer: ${customer.name} (${customer.phone.ifBlank { "No phone" }}) • $filterLabel",
            recordCountSummary = "${sortedJobs.size} Work Entries | ${activePayments.size} Explicit Payment Receipts",
            isTamil = isTamil,
            blocks = blocks
        )
    }

    // =========================================================================
    // 5. COLLECTION HISTORY PDF
    // =========================================================================
    fun buildCollectionHistorySpec(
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
    ): PdfReportSpec {
        val isTamil = settings.language == "ta" || (collectionSnapshot?.metadata?.isTamil == true)
        val cur = settings.currency.ifBlank { "₹" }
        val periodLabel = collectionSnapshot?.metadata?.period?.label(isTamil) ?: dateFilterLabel
        val generatedLabel = dateTimeFormat.format(Date(collectionSnapshot?.metadata?.generatedAtMillis ?: System.currentTimeMillis()))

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

        val blocks = mutableListOf<PdfSectionBlock>()

        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "வசூல் வரலாறு சுருக்கம் (Collection History Summary)" else "COLLECTION HISTORY SUMMARY (BY ACTUAL RECEIPT DATE)",
                metrics = listOf(
                    PdfKeyValueMetric("Total Matching Receipts", "${payments.size} receipts ($statusFilterLabel)", colDark, bold = true),
                    PdfKeyValueMetric("Total Amount ($statusFilterLabel)", fmt(totalAmount, cur), colGreen, bold = true),
                    PdfKeyValueMetric("Cash Receipts Total", fmt(cashTotal, cur), colGreen),
                    PdfKeyValueMetric("Non-Cash (UPI / Bank) Total", fmt(nonCashTotal, cur), colBlue),
                    PdfKeyValueMetric(
                        "Current Period Work vs Prior Dues",
                        if (collectionSnapshot != null) {
                            "Current: ${fmt(collectionSnapshot.collectionSummary.collectedForCurrentPeriodWork, cur)} | Prior: ${fmt(collectionSnapshot.collectionSummary.collectedForPriorPeriodDues, cur)}"
                        } else "Categorized by receipt timestamp (IST)",
                        colMuted
                    ),
                    PdfKeyValueMetric(
                        "Reversed Receipts (Period)",
                        if (collectionSnapshot != null) {
                            "${collectionSnapshot.collectionSummary.reversedPaymentsCount} (${fmt(collectionSnapshot.collectionSummary.reversedPaymentsAmount, cur)})"
                        } else "${payments.count { !it.status.equals("ACTIVE", true) }}",
                        colAmber
                    )
                )
            )
        )

        if (collectionSnapshot != null) {
            buildDisclosureBlock(collectionSnapshot.disclosure, isTamil, cur, collectionSnapshot.metadata.reportingCriteriaNotes)?.let { blocks.add(it) }
        }

        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "வசூல் ரசீதுகள் பட்டியல்" else "COLLECTION RECEIPTS SCHEDULE (BY IST COLLECTION TIMESTAMP)",
                subtitle = "${payments.size} receipt(s) matching selected filters",
                columns = listOf(
                    PdfColumnSpec("RECEIPT / COLLECTED AT", 0.19f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("CUSTOMER", 0.19f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("WORK DATE & JOB", 0.19f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("METHOD / STATUS", 0.13f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("COLLECTOR & NOTES", 0.16f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("AMOUNT", 0.14f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = payments.map { p ->
                    val linkedJob = jobsById[p.jobEntryId]
                    val workInfo = if (linkedJob != null) {
                        "Job #${linkedJob.id} (${dateFormat.format(Date(linkedJob.startTimeMillis))})"
                    } else if (p.jobEntryId > 0L) {
                        "Job #${p.jobEntryId}"
                    } else {
                        "Account Receipt"
                    }
                    val isReversed = !p.status.equals("ACTIVE", ignoreCase = true)
                    val collectorNote = listOfNotNull(
                        p.collectedByName.takeIf { it.isNotBlank() },
                        p.tractorLabel.takeIf { it.isNotBlank() },
                        p.notes.takeIf { it.isNotBlank() }
                    ).joinToString(" • ").ifBlank { "-" }
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("R#${p.id} • ${dateTimeFormat.format(Date(p.collectedAt))}"),
                            PdfTableCell(p.customerName.ifBlank { linkedJob?.customerName ?: "Customer #${p.customerId}" }, bold = true),
                            PdfTableCell(workInfo),
                            PdfTableCell("${p.paymentMethod}${if (isReversed) " (REV)" else ""}", textColor = if (isReversed) colRed else colDark),
                            PdfTableCell(collectorNote),
                            PdfTableCell(fmt(p.amount, cur), textColor = if (isReversed) colRed else colGreen, bold = true)
                        )
                    )
                } + if (payments.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${payments.size} Receipts)", bold = true),
                                PdfTableCell(""),
                                PdfTableCell("Cash: ${fmt(cashTotal, cur)}"),
                                PdfTableCell("Non-Cash: ${fmt(nonCashTotal, cur)}"),
                                PdfTableCell(""),
                                PdfTableCell(fmt(totalAmount, cur), textColor = colGreen, bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { collectionSnapshot?.metadata?.businessName ?: "AIDHUNT TRAC" },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "வசூல் வரலாறு அறிக்கை (COLLECTION HISTORY REPORT)" else "COLLECTION HISTORY & PAYMENT RECEIPTS REPORT",
            periodLabel = periodLabel,
            generatedAtIstLabel = generatedLabel,
            appliedFiltersLabel = filterParts.joinToString(" • "),
            recordCountSummary = "${payments.size} Receipts | Cash: ${fmt(cashTotal, cur)} | Non-Cash: ${fmt(nonCashTotal, cur)}",
            isTamil = isTamil,
            blocks = blocks
        )
    }

    // =========================================================================
    // 6. EXPENSES REPORT PDF (With Funding Source Split & Category Breakdown)
    // =========================================================================
    fun buildExpensesReportSpec(
        expenses: List<ExpenseEntity>,
        settings: AppSettingsEntity,
        filterDescription: String,
        expensesSnapshot: ExpensesReportSnapshot? = null
    ): PdfReportSpec {
        val isTamil = settings.language == "ta" || (expensesSnapshot?.metadata?.isTamil == true)
        val cur = settings.currency.ifBlank { "₹" }
        val periodLabel = expensesSnapshot?.metadata?.period?.label(isTamil) ?: filterDescription
        val generatedLabel = dateTimeFormat.format(Date(expensesSnapshot?.metadata?.generatedAtMillis ?: System.currentTimeMillis()))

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

        val blocks = mutableListOf<PdfSectionBlock>()

        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "செலவு தணிக்கை மற்றும் நிதி மூலச் சுருக்கம்" else "EXPENSE AUDIT & FUNDING SOURCE SUMMARY",
                metrics = listOf(
                    PdfKeyValueMetric("Total Operating Expenses", fmt(totalExpense, cur), colRed, bold = true),
                    PdfKeyValueMetric("Total Confirmed Entries", "${expenses.size} entries (Avg: ${fmt(avgExpense, cur)})", colDark, bold = true),
                    PdfKeyValueMetric("Business Paid (Reduces Business Cash)", fmt(bizPaidTotal, cur), colRed, bold = true),
                    PdfKeyValueMetric("Partner Personal (I Paid - Non-Cash)", fmt(iPaidTotal, cur), colAmber, bold = true),
                    PdfKeyValueMetric("Loan Funded Expenses", fmt(loanFundedTotal, cur), colBlue),
                    PdfKeyValueMetric("Lowest / Highest Entry", "${fmt(lowestExpense, cur)} / ${fmt(highestExpense, cur)}", colMuted)
                )
            )
        )

        if (expensesSnapshot != null) {
            buildDisclosureBlock(expensesSnapshot.disclosure, isTamil, cur, expensesSnapshot.metadata.reportingCriteriaNotes)?.let { blocks.add(it) }

            if (expensesSnapshot.expenseSummary.byCategory.isNotEmpty()) {
                blocks.add(
                    PdfSectionBlock.TableSection(
                        sectionTitle = if (isTamil) "செலவு வகை வாரியான பிரிவு" else "EXPENSE BREAKDOWN BY CATEGORY",
                        subtitle = "${expensesSnapshot.expenseSummary.byCategory.size} active categories",
                        columns = listOf(
                            PdfColumnSpec("CATEGORY", 0.40f, PdfColumnAlign.LEFT, bold = true),
                            PdfColumnSpec("COUNT", 0.15f, PdfColumnAlign.RIGHT),
                            PdfColumnSpec("GROSS", 0.15f, PdfColumnAlign.RIGHT),
                            PdfColumnSpec("REFUNDS", 0.15f, PdfColumnAlign.RIGHT),
                            PdfColumnSpec("NET AMOUNT", 0.15f, PdfColumnAlign.RIGHT, bold = true)
                        ),
                        rows = expensesSnapshot.expenseSummary.byCategory.map { c ->
                            PdfTableRow(
                                cells = listOf(
                                    PdfTableCell(c.categoryName, bold = true),
                                    PdfTableCell(c.count.toString()),
                                    PdfTableCell(fmt(c.grossCharged, cur)),
                                    PdfTableCell(fmt(c.refunds, cur), textColor = colGreen),
                                    PdfTableCell(fmt(c.netAmount, cur), textColor = colRed, bold = true)
                                )
                            )
                        }
                    )
                )
            }
        }

        // Complete Multi-Page Expense Entries Table (Zero truncation — handles 500+ rows)
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "செலவு பதிவுகள் பட்டியல்" else "DETAILED EXPENSE TRANSACTIONS SCHEDULE",
                subtitle = "${expenses.size} confirmed expense transaction(s)",
                columns = listOf(
                    PdfColumnSpec("EXP # / DATE (IST)", 0.18f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("TYPE", 0.14f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("FUNDING / PAID BY", 0.20f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("TRACTOR / OPERATOR", 0.18f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("DESCRIPTION", 0.16f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("AMOUNT", 0.14f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = expenses.map { exp ->
                    val isBizPaid = exp.paidBy.equals("Business Paid", ignoreCase = true)
                    val fundingText = if (isBizPaid) {
                        "Business Paid (${exp.addedByPartner})"
                    } else {
                        "${exp.paidBy.ifBlank { "I Paid" }} (${exp.paidByPartner.ifBlank { exp.addedByPartner }})"
                    }
                    val tractorOp = listOfNotNull(
                        exp.tractorLabel.takeIf { it.isNotBlank() },
                        exp.operatorName.takeIf { it.isNotBlank() }
                    ).joinToString(" • ").ifBlank { "-" }
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("#${exp.id} • ${dateTimeFormat.format(Date(exp.dateTimestamp))}"),
                            PdfTableCell(exp.expenseType, bold = true),
                            PdfTableCell(fundingText, textColor = if (isBizPaid) colRed else colAmber),
                            PdfTableCell(tractorOp),
                            PdfTableCell(exp.description.ifBlank { "-" }),
                            PdfTableCell(fmt(exp.amount, cur), textColor = if (exp.amount < 0) colGreen else colRed, bold = true)
                        )
                    )
                } + if (expenses.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${expenses.size} Entries)", bold = true),
                                PdfTableCell(""),
                                PdfTableCell("Biz: ${fmt(bizPaidTotal, cur)}", bold = true),
                                PdfTableCell("I Paid: ${fmt(iPaidTotal, cur)}", bold = true),
                                PdfTableCell(""),
                                PdfTableCell(fmt(totalExpense, cur), textColor = colRed, bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { expensesSnapshot?.metadata?.businessName ?: "AIDHUNT TRAC" },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "வணிகச் செலவு தணிக்கை அறிக்கை (EXPENSE AUDIT REPORT)" else "BUSINESS EXPENSE AUDIT & FUNDING SOURCE REPORT",
            periodLabel = periodLabel,
            generatedAtIstLabel = generatedLabel,
            appliedFiltersLabel = filterDescription,
            recordCountSummary = "${expenses.size} Expense Entries | Total: ${fmt(totalExpense, cur)}",
            isTamil = isTamil,
            blocks = blocks
        )
    }

    // =========================================================================
    // 7. PARTNER WITHDRAWALS PDF (Period Withdrawals + Cumulative All-Time Entitlement)
    // =========================================================================
    fun buildWithdrawalReportSpec(
        availableAmount: Double,
        totalWithdrawn: Double,
        withdrawals: List<WithdrawalEntity>,
        settings: AppSettingsEntity,
        filterDescription: String = "All Confirmed Withdrawals",
        withdrawalSnapshot: WithdrawalsReportSnapshot? = null
    ): PdfReportSpec {
        val isTamil = settings.language == "ta" || (withdrawalSnapshot?.metadata?.isTamil == true)
        val cur = settings.currency.ifBlank { "₹" }
        val periodLabel = withdrawalSnapshot?.metadata?.period?.label(isTamil) ?: filterDescription
        val generatedLabel = dateTimeFormat.format(Date(withdrawalSnapshot?.metadata?.generatedAtMillis ?: System.currentTimeMillis()))

        val blocks = mutableListOf<PdfSectionBlock>()

        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "பங்குதாரர் எடுப்புகள் மற்றும் வணிக கையிருப்பு சுருக்கம்" else "PARTNER WITHDRAWALS & CUMULATIVE ENTITLEMENT SUMMARY",
                metrics = listOf(
                    PdfKeyValueMetric("Available Business Cash (All-Time)", fmt(availableAmount, cur), colGreen, bold = true),
                    PdfKeyValueMetric("Filtered Period Withdrawals Total", fmt(totalWithdrawn, cur), colAmber, bold = true),
                    PdfKeyValueMetric("Filtered Withdrawal Count", "${withdrawals.size} withdrawal(s)", colDark),
                    PdfKeyValueMetric(
                        "Entitlement Scope Policy",
                        "Withdrawal eligibility is cumulative all-time and never changes when filtering history by month.",
                        colBlue
                    )
                )
            )
        )

        if (withdrawalSnapshot != null) {
            buildDisclosureBlock(withdrawalSnapshot.disclosure, isTamil, cur, withdrawalSnapshot.metadata.reportingCriteriaNotes)?.let { blocks.add(it) }

            val statuses = withdrawalSnapshot.partnerSummary.cumulativeWithdrawalStatuses
            if (statuses.isNotEmpty()) {
                blocks.add(
                    PdfSectionBlock.TableSection(
                        sectionTitle = if (isTamil) "ஒட்டுமொத்த பங்குதாரர் எடுப்பு தகுதி (All-Time Entitlement)" else "CUMULATIVE ALL-TIME PARTNER SHARE & INVESTMENT ENTITLEMENT",
                        subtitle = "Cumulative all-time confirmed Partner entitlement (invariant under report date filters)",
                        columns = listOf(
                            PdfColumnSpec("PARTNER & ROLE", 0.22f, PdfColumnAlign.LEFT, bold = true),
                            PdfColumnSpec("SHARE %", 0.10f, PdfColumnAlign.RIGHT),
                            PdfColumnSpec("REM. SHARE", 0.17f, PdfColumnAlign.RIGHT),
                            PdfColumnSpec("REM. INVEST (I PAID)", 0.17f, PdfColumnAlign.RIGHT),
                            PdfColumnSpec("TAKEN TOTAL", 0.17f, PdfColumnAlign.RIGHT),
                            PdfColumnSpec("TOTAL TO GET", 0.17f, PdfColumnAlign.RIGHT, bold = true)
                        ),
                        rows = statuses.map { s ->
                            val takenTotal = s.takenShare + s.takenInvestment + s.takenPersonalUse
                            PdfTableRow(
                                cells = listOf(
                                    PdfTableCell("${s.partnerName} (${s.role})", bold = true),
                                    PdfTableCell(String.format(Locale.ENGLISH, "%.1f%%", s.percentage)),
                                    PdfTableCell(fmt(s.remainingShare, cur), textColor = if (s.remainingShare >= 0) colGreen else colRed),
                                    PdfTableCell(fmt(s.remainingInvestment, cur), textColor = colBlue),
                                    PdfTableCell(fmt(takenTotal, cur), textColor = colAmber),
                                    PdfTableCell(fmt(s.totalToGet, cur), textColor = if (s.totalToGet >= 0) colGreen else colRed, bold = true)
                                )
                            )
                        }
                    )
                )
            }
        }

        // Complete Multi-Page Withdrawals Schedule
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "பங்குதாரர் எடுப்பு வரலாறு" else "PARTNER WITHDRAWALS SCHEDULE",
                subtitle = "${withdrawals.size} confirmed withdrawal transaction(s)",
                columns = listOf(
                    PdfColumnSpec("WD # / DATE (IST)", 0.22f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("PARTNER", 0.22f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("CATEGORY", 0.18f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("NOTES", 0.22f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("AMOUNT", 0.16f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = withdrawals.map { w ->
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("#${w.id} • ${dateTimeFormat.format(Date(w.timestamp))}"),
                            PdfTableCell(w.partnerName, bold = true),
                            PdfTableCell(w.category),
                            PdfTableCell(w.note.ifBlank { "-" }),
                            PdfTableCell(fmt(w.amount, cur), textColor = colAmber, bold = true)
                        )
                    )
                } + if (withdrawals.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${withdrawals.size} Withdrawals)", bold = true),
                                PdfTableCell(""),
                                PdfTableCell(""),
                                PdfTableCell(""),
                                PdfTableCell(fmt(totalWithdrawn, cur), textColor = colAmber, bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { withdrawalSnapshot?.metadata?.businessName ?: "AIDHUNT TRAC" },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "பங்குதாரர் எடுப்புகள் மற்றும் பங்கு அறிக்கை" else "PARTNER WITHDRAWALS & PAYOUT ENTITLEMENT REPORT",
            periodLabel = periodLabel,
            generatedAtIstLabel = generatedLabel,
            appliedFiltersLabel = filterDescription,
            recordCountSummary = "${withdrawals.size} Withdrawals | Filtered Total: ${fmt(totalWithdrawn, cur)}",
            isTamil = isTamil,
            blocks = blocks
        )
    }

    // =========================================================================
    // 8. BALANCE SHEET PDF (Dual Operating Net + Cash Reconciliation + Multi-page Buckets)
    // =========================================================================
    fun buildBalanceSheetSpec(
        settings: AppSettingsEntity,
        totalSales: Double,
        totalExpenses: Double,
        netBalance: Double,
        periodSummary: List<BalanceSheetRow>,
        syncNotices: List<String> = emptyList(),
        balanceSheetSnapshot: BalanceSheetSnapshot? = null
    ): PdfReportSpec {
        val isTamil = settings.language == "ta" || (balanceSheetSnapshot?.metadata?.isTamil == true)
        val cur = settings.currency.ifBlank { "₹" }
        val periodLabel = balanceSheetSnapshot?.metadata?.period?.label(isTamil) ?: "Selected Reporting Period"
        val generatedLabel = dateTimeFormat.format(Date(balanceSheetSnapshot?.metadata?.generatedAtMillis ?: System.currentTimeMillis()))

        val blocks = mutableListOf<PdfSectionBlock>()

        if (balanceSheetSnapshot != null) {
            val prof = balanceSheetSnapshot.profitability
            val cash = balanceSheetSnapshot.cashReconciliation
            blocks.add(
                PdfSectionBlock.SummaryBox(
                    title = if (isTamil) "இருப்புநிலை மற்றும் இரட்டை இயக்க நிகர லாபச் சுருக்கம்" else "BALANCE SHEET & DUAL OPERATING PROFITABILITY SUMMARY",
                    metrics = listOf(
                        PdfKeyValueMetric("Work Billed (by Actual Work Date)", fmt(prof.workBilled, cur), colBlue, bold = true),
                        PdfKeyValueMetric("Collections Received (by Receipt Date)", fmt(prof.totalCollections, cur), colGreen, bold = true),
                        PdfKeyValueMetric("Business Paid Expenses (Cash Outflow)", fmt(prof.businessPaidExpensesNet, cur), colRed),
                        PdfKeyValueMetric("Partner Personal (I Paid) Expenses", fmt(prof.personallyFundedExpensesNet, cur), colAmber),
                        PdfKeyValueMetric("Total Operating Expenses (All Sources)", fmt(prof.totalOperatingExpensesNet, cur), colRed, bold = true),
                        PdfKeyValueMetric("Cash-Only Net (Collections - Business Paid)", fmt(prof.cashOnlyNet, cur), if (prof.cashOnlyNet >= 0) colGreen else colRed, bold = true),
                        PdfKeyValueMetric("Total Operating Net (Collections - All Expenses)", fmt(prof.totalOperatingNet, cur), if (prof.totalOperatingNet >= 0) colGreen else colRed, bold = true),
                        PdfKeyValueMetric("Verified Partner Withdrawals", fmt(cash.verifiedWithdrawalsOutflows, cur), colAmber),
                        PdfKeyValueMetric("Opening Cash Balance", fmtCashStatus(cash.openingCashBalance, isTamil, cur), if (cash.openingCashBalance.isVerified) colDark else colAmber, bold = true),
                        PdfKeyValueMetric("Closing Cash Balance", fmtCashStatus(cash.closingCashBalance, isTamil, cur), if (cash.closingCashBalance.isVerified) colGreen else colAmber, bold = true)
                    )
                )
            )
            buildDisclosureBlock(balanceSheetSnapshot.disclosure, isTamil, cur, syncNotices + balanceSheetSnapshot.metadata.reportingCriteriaNotes)?.let { blocks.add(it) }

            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = if (isTamil) "கால வாரியான இருப்புநிலை பட்டியல்" else "PERIOD-BY-PERIOD OPERATING & CASH MOVEMENT SCHEDULE",
                    subtitle = "${balanceSheetSnapshot.buckets.size} period bucket(s) (${balanceSheetSnapshot.groupingMode.name})",
                    columns = listOf(
                        PdfColumnSpec("PERIOD", 0.18f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("WORK BILLED", 0.14f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("COLLECTED", 0.14f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("BIZ PAID EXP", 0.13f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("I PAID EXP", 0.13f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("CASH-ONLY NET", 0.14f, PdfColumnAlign.RIGHT, bold = true),
                        PdfColumnSpec("OPERATING NET", 0.14f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = balanceSheetSnapshot.buckets.map { b ->
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell(b.title(isTamil), bold = true),
                                PdfTableCell(fmt(b.workBilled, cur)),
                                PdfTableCell(fmt(b.totalCollected, cur), textColor = colGreen),
                                PdfTableCell(fmt(b.businessPaidExpensesNet, cur), textColor = colRed),
                                PdfTableCell(fmt(b.personallyFundedExpensesNet, cur), textColor = colAmber),
                                PdfTableCell(fmt(b.cashOnlyNet, cur), textColor = if (b.cashOnlyNet >= 0) colGreen else colRed, bold = true),
                                PdfTableCell(fmt(b.totalOperatingNet, cur), textColor = if (b.totalOperatingNet >= 0) colGreen else colRed, bold = true)
                            )
                        )
                    } + if (balanceSheetSnapshot.buckets.isNotEmpty()) {
                        listOf(
                            PdfTableRow(
                                isTotalsRow = true,
                                cells = listOf(
                                    PdfTableCell("TOTAL (${balanceSheetSnapshot.buckets.size} Periods)", bold = true),
                                    PdfTableCell(fmt(prof.workBilled, cur), bold = true),
                                    PdfTableCell(fmt(prof.totalCollections, cur), textColor = colGreen, bold = true),
                                    PdfTableCell(fmt(prof.businessPaidExpensesNet, cur), textColor = colRed, bold = true),
                                    PdfTableCell(fmt(prof.personallyFundedExpensesNet, cur), textColor = colAmber, bold = true),
                                    PdfTableCell(fmt(prof.cashOnlyNet, cur), textColor = if (prof.cashOnlyNet >= 0) colGreen else colRed, bold = true),
                                    PdfTableCell(fmt(prof.totalOperatingNet, cur), textColor = if (prof.totalOperatingNet >= 0) colGreen else colRed, bold = true)
                                )
                            )
                        )
                    } else emptyList()
                )
            )
        } else {
            blocks.add(
                PdfSectionBlock.SummaryBox(
                    title = if (isTamil) "இருப்புநிலைச் சுருக்கம்" else "BALANCE SHEET SUMMARY",
                    metrics = listOf(
                        PdfKeyValueMetric("Amount Received (Collections)", fmt(totalSales, cur), colGreen, bold = true),
                        PdfKeyValueMetric("Total Operating Expenses", fmt(totalExpenses, cur), colRed, bold = true),
                        PdfKeyValueMetric("Net Operating Balance", fmt(netBalance, cur), if (netBalance >= 0) colGreen else colRed, bold = true),
                        PdfKeyValueMetric("Total Period Buckets", "${periodSummary.size} period(s)", colDark)
                    )
                )
            )
            if (syncNotices.isNotEmpty()) {
                blocks.add(
                    PdfSectionBlock.DisclosureBox(
                        title = "RECONCILIATION & SYNC NOTICES",
                        lines = syncNotices,
                        isWarning = true
                    )
                )
            }
            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = "PERIOD BREAKDOWN SCHEDULE",
                    subtitle = "${periodSummary.size} period row(s)",
                    columns = listOf(
                        PdfColumnSpec("PERIOD / DATE", 0.34f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("AMOUNT RECEIVED", 0.22f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("EXPENSES", 0.22f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("NET BALANCE", 0.22f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = periodSummary.map { row ->
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell(row.periodLabel, bold = true),
                                PdfTableCell(fmt(row.sales, cur), textColor = colGreen),
                                PdfTableCell(fmt(row.expenses, cur), textColor = colRed),
                                PdfTableCell(fmt(row.balance, cur), textColor = if (row.balance >= 0) colGreen else colRed, bold = true)
                            )
                        )
                    } + if (periodSummary.isNotEmpty()) {
                        listOf(
                            PdfTableRow(
                                isTotalsRow = true,
                                cells = listOf(
                                    PdfTableCell("TOTAL (${periodSummary.size} Periods)", bold = true),
                                    PdfTableCell(fmt(totalSales, cur), textColor = colGreen, bold = true),
                                    PdfTableCell(fmt(totalExpenses, cur), textColor = colRed, bold = true),
                                    PdfTableCell(fmt(netBalance, cur), textColor = if (netBalance >= 0) colGreen else colRed, bold = true)
                                )
                            )
                        )
                    } else emptyList()
                )
            )
        }

        val rowCount = balanceSheetSnapshot?.buckets?.size ?: periodSummary.size
        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { balanceSheetSnapshot?.metadata?.businessName ?: "AIDHUNT TRAC" },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "இருப்புநிலை மற்றும் லாப/நட்ட அறிக்கை (BALANCE SHEET)" else "BALANCE SHEET & PROFIT/LOSS RECONCILIATION STATEMENT",
            periodLabel = periodLabel,
            generatedAtIstLabel = generatedLabel,
            appliedFiltersLabel = "Period: $periodLabel",
            recordCountSummary = "$rowCount Period Bucket(s)",
            isTamil = isTamil,
            blocks = blocks
        )
    }

    // =========================================================================
    // 9. NEW AND OLD ENTRY HISTORY PDF
    // =========================================================================
    fun buildEntryHistorySpec(
        jobs: List<JobEntryEntity>,
        settings: AppSettingsEntity,
        entryTypeLabel: String = "New & Old Work Entries",
        periodLabel: String = "All Confirmed Entries",
        filterLabel: String = "All Partners & Tractors"
    ): PdfReportSpec {
        val isTamil = settings.language == "ta"
        val cur = settings.currency.ifBlank { "₹" }
        val confirmedJobs = jobs.filter { it.isSynced }.sortedByDescending { it.startTimeMillis }
        val excludedPending = jobs.size - confirmedJobs.size

        val newEntriesCount = confirmedJobs.count { !it.isHistorical }
        val oldEntriesCount = confirmedJobs.count { it.isHistorical }
        val totalBilled = confirmedJobs.sumOf { it.totalAmount }
        val totalReceived = confirmedJobs.sumOf { it.amountReceived }
        val totalPending = confirmedJobs.sumOf { it.pendingAmount }
        val totalMinutes = confirmedJobs.sumOf { it.durationMinutes }

        val blocks = mutableListOf<PdfSectionBlock>()

        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "புதிய மற்றும் பழைய வேலை பதிவுகள் சுருக்கம்" else "NEW & OLD WORK ENTRY HISTORY SUMMARY",
                metrics = listOf(
                    PdfKeyValueMetric("Total Confirmed Work Entries", "${confirmedJobs.size} ($newEntriesCount New, $oldEntriesCount Old/Historical)", colDark, bold = true),
                    PdfKeyValueMetric("Total Tractor Duration", WorkBillingCalculator.formatDurationDetailed(totalMinutes), colBlue, bold = true),
                    PdfKeyValueMetric("Total Work Billed", fmt(totalBilled, cur), colBlue, bold = true),
                    PdfKeyValueMetric("Amount Received on Jobs", fmt(totalReceived, cur), colGreen, bold = true),
                    PdfKeyValueMetric("Pending Balance on Jobs", fmt(totalPending, cur), if (totalPending > 0.005) colRed else colGreen, bold = true),
                    PdfKeyValueMetric("Excluded Unsynced Entries", "$excludedPending pending entry(s)", if (excludedPending > 0) colAmber else colMuted)
                )
            )
        )

        if (excludedPending > 0) {
            blocks.add(
                PdfSectionBlock.DisclosureBox(
                    title = "PENDING SYNC DISCLOSURE",
                    lines = listOf("$excludedPending unsynced job entry(s) are excluded from confirmed report totals until synchronized."),
                    isWarning = true
                )
            )
        }

        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "வேலை பதிவுகள் பட்டியல் ($entryTypeLabel)" else "WORK ENTRY SCHEDULE ($entryTypeLabel)",
                subtitle = "${confirmedJobs.size} confirmed work entries ordered by work date (IST)",
                columns = listOf(
                    PdfColumnSpec("JOB # / WORK DATE", 0.17f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("TYPE", 0.09f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("CUSTOMER", 0.19f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("WORK & TRACTOR", 0.22f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("HOURS", 0.09f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("BILLED", 0.12f, PdfColumnAlign.RIGHT, bold = true),
                    PdfColumnSpec("DUE", 0.12f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = confirmedJobs.map { j ->
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("#${j.id} • ${dateFormat.format(Date(j.startTimeMillis))}"),
                            PdfTableCell(if (j.isHistorical) "OLD" else "NEW", textColor = if (j.isHistorical) colAmber else colBlue, bold = true),
                            PdfTableCell(j.customerName, bold = true),
                            PdfTableCell("${j.workType} (${j.tractorLabel} • ${j.addedByPartner})"),
                            PdfTableCell(WorkBillingCalculator.formatDuration(j.durationMinutes)),
                            PdfTableCell(fmt(j.totalAmount, cur), bold = true),
                            PdfTableCell(fmt(j.pendingAmount, cur), textColor = if (j.pendingAmount > 0.005) colRed else colGreen, bold = j.pendingAmount > 0.005)
                        )
                    )
                } + if (confirmedJobs.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${confirmedJobs.size} Jobs)", bold = true),
                                PdfTableCell("$newEntriesCount N / $oldEntriesCount O"),
                                PdfTableCell("Paid: ${fmt(totalReceived, cur)}"),
                                PdfTableCell(""),
                                PdfTableCell(WorkBillingCalculator.formatDuration(totalMinutes), bold = true),
                                PdfTableCell(fmt(totalBilled, cur), bold = true),
                                PdfTableCell(fmt(totalPending, cur), textColor = if (totalPending > 0.005) colRed else colGreen, bold = true)
                            )
                        )
                    )
                } else emptyList()
            )
        )

        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { "AIDHUNT TRAC" },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "புதிய மற்றும் பழைய வேலை பதிவுகள் அறிக்கை" else "NEW & OLD WORK ENTRY HISTORY REPORT",
            periodLabel = periodLabel,
            generatedAtIstLabel = dateTimeFormat.format(Date()),
            appliedFiltersLabel = "Entry Type: $entryTypeLabel • Period: $periodLabel • $filterLabel",
            recordCountSummary = "${confirmedJobs.size} Confirmed Entries ($newEntriesCount New, $oldEntriesCount Old)",
            isTamil = isTamil,
            blocks = blocks
        )
    }

    // =========================================================================
    // 10. PARTNER ACCOUNT STATEMENT PDF
    // =========================================================================
    fun buildPartnerAccountStatementSpec(
        statement: MonthlyBusinessStatementSnapshot,
        partnerUid: String?,
        settings: AppSettingsEntity
    ): PdfReportSpec {
        val isTamil = settings.language == "ta" || statement.metadata.isTamil
        val cur = settings.currency.ifBlank { statement.metadata.currency.ifBlank { "₹" } }
        val periodLabel = statement.metadata.period.label(isTamil)
        val generatedLabel = dateTimeFormat.format(Date(statement.metadata.generatedAtMillis))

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
        val blocks = mutableListOf<PdfSectionBlock>()

        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "பங்குதாரர் கணக்கு அறிக்கைச் சுருக்கம் ($headerPartnerName)" else "PARTNER ACCOUNT STATEMENT SUMMARY ($headerPartnerName)",
                metrics = listOf(
                    PdfKeyValueMetric("Period Distributable Profit (Whole Business)", fmt(statement.partnerSummary.periodDistributableProfit, cur), colBlue, bold = true),
                    PdfKeyValueMetric("Period Earned Profit Share ($headerPartnerName)", fmt(targetAccounts.sumOf { it.periodEarnedProfitShare }, cur), colGreen, bold = true),
                    PdfKeyValueMetric("Period Personal Investments (I Paid)", fmt(targetAccounts.sumOf { it.periodPersonalInvestmentsIPaid }, cur), colBlue, bold = true),
                    PdfKeyValueMetric("Period Withdrawals Taken", fmt(targetAccounts.sumOf { it.periodTotalWithdrawals }, cur), colAmber, bold = true),
                    PdfKeyValueMetric("Period Net Entitlement Movement", fmtSigned(targetAccounts.sumOf { it.periodNetEntitlementChange }, cur), colDark, bold = true),
                    PdfKeyValueMetric("Cumulative All-Time Withdrawable Entitlement", fmt(targetAccounts.sumOf { it.cumulativeLiveEntitlement }, cur), colGreen, bold = true)
                )
            )
        )

        buildDisclosureBlock(statement.disclosure, isTamil, cur, statement.metadata.reportingCriteriaNotes)?.let { blocks.add(it) }

        // Period Account Table
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "தேர்ந்தெடுத்த கால பங்குதாரர் கணக்கு விவரம்" else "PERIOD-SCOPED PARTNER PROFIT & INVESTMENT STATEMENT",
                subtitle = "Period: $periodLabel",
                columns = listOf(
                    PdfColumnSpec("PARTNER & ROLE", 0.22f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("SHARE %", 0.09f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("PERIOD PROFIT", 0.14f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("PERIOD I PAID", 0.14f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("PERIOD WITHDRAWN", 0.14f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("PERIOD NET CHG", 0.13f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("ALL-TIME TO GET", 0.14f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = targetAccounts.map { p ->
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("${p.partnerName} (${p.role})", bold = true),
                            PdfTableCell(String.format(Locale.ENGLISH, "%.1f%%", p.profitSharePercentage)),
                            PdfTableCell(fmt(p.periodEarnedProfitShare, cur), textColor = if (p.periodEarnedProfitShare >= 0) colGreen else colRed),
                            PdfTableCell(fmt(p.periodPersonalInvestmentsIPaid, cur), textColor = colBlue),
                            PdfTableCell(fmt(p.periodTotalWithdrawals, cur), textColor = colAmber),
                            PdfTableCell(fmtSigned(p.periodNetEntitlementChange, cur)),
                            PdfTableCell(fmt(p.cumulativeLiveEntitlement, cur), textColor = if (p.cumulativeLiveEntitlement >= 0) colGreen else colRed, bold = true)
                        )
                    )
                }
            )
        )

        // Cumulative All-Time Entitlement Breakdown Table
        if (targetCumulative.isNotEmpty()) {
            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = if (isTamil) "ஒட்டுமொத்த எடுப்பு தகுதி விவரம் (All-Time)" else "CUMULATIVE ALL-TIME WITHDRAWAL ENTITLEMENT BREAKDOWN",
                    subtitle = "Invariant cumulative all-time calculation used on the Withdrawals screen",
                    columns = listOf(
                        PdfColumnSpec("PARTNER", 0.20f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("TOTAL SHARE", 0.14f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("TAKEN SHARE", 0.13f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("REM. SHARE", 0.13f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("TOTAL I PAID", 0.13f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("REM. I PAID", 0.13f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("TOTAL TO GET", 0.14f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = targetCumulative.map { c ->
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell(c.partnerName, bold = true),
                                PdfTableCell(fmt(c.totalShare, cur)),
                                PdfTableCell(fmt(c.takenShare + c.takenPersonalUse, cur), textColor = colAmber),
                                PdfTableCell(fmt(c.remainingShare, cur), textColor = if (c.remainingShare >= 0) colGreen else colRed),
                                PdfTableCell(fmt(c.totalInvestment, cur), textColor = colBlue),
                                PdfTableCell(fmt(c.remainingInvestment, cur), textColor = colBlue),
                                PdfTableCell(fmt(c.totalToGet, cur), textColor = if (c.totalToGet >= 0) colGreen else colRed, bold = true)
                            )
                        )
                    }
                )
            )
        }

        // Supporting Partner I-Paid Expenses & Withdrawals in Period
        val partnerIPaid = statement.expenseSummary.schedule.filter {
            it.fundingKey == "PERSONAL" && (partnerUid.isNullOrBlank() || it.paidByUid == partnerUid)
        }
        if (partnerIPaid.isNotEmpty()) {
            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = "PARTNER PERSONAL (I PAID) INVESTMENTS IN PERIOD",
                    subtitle = "${partnerIPaid.size} personally funded operating expense(s)",
                    columns = listOf(
                        PdfColumnSpec("EXP # / DATE", 0.20f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("PARTNER", 0.22f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("CATEGORY & TRACTOR", 0.26f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("NOTES", 0.16f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("AMOUNT", 0.16f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = partnerIPaid.map { e ->
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell("#${e.expenseId} • ${dateFormat.format(Date(e.dateTimestamp))}"),
                                PdfTableCell(e.paidByName, bold = true),
                                PdfTableCell("${e.expenseType} (${e.tractorLabel})"),
                                PdfTableCell(e.description.ifBlank { "-" }),
                                PdfTableCell(fmt(e.amount, cur), textColor = colBlue, bold = true)
                            )
                        )
                    }
                )
            )
        }

        val partnerWithdrawals = statement.withdrawalSummary.schedule.filter {
            partnerUid.isNullOrBlank() || it.targetPartnerUid == partnerUid
        }
        if (partnerWithdrawals.isNotEmpty()) {
            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = "PARTNER WITHDRAWALS IN PERIOD",
                    subtitle = "${partnerWithdrawals.size} confirmed withdrawal(s)",
                    columns = listOf(
                        PdfColumnSpec("WD # / DATE", 0.20f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("PARTNER", 0.22f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("CATEGORY", 0.20f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("NOTES", 0.22f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("AMOUNT", 0.16f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = partnerWithdrawals.map { w ->
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell("#${w.withdrawalId} • ${dateFormat.format(Date(w.timestamp))}"),
                                PdfTableCell(w.targetPartnerName, bold = true),
                                PdfTableCell(w.category),
                                PdfTableCell(w.note.ifBlank { "-" }),
                                PdfTableCell(fmt(w.amount, cur), textColor = colAmber, bold = true)
                            )
                        )
                    }
                )
            )
        }

        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { statement.metadata.businessName.ifBlank { "AIDHUNT TRAC" } },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "பங்குதாரர் கணக்கு அறிக்கை — $headerPartnerName" else "PARTNER ACCOUNT STATEMENT — $headerPartnerName",
            periodLabel = periodLabel,
            generatedAtIstLabel = generatedLabel,
            appliedFiltersLabel = "Partner: $headerPartnerName • Period: $periodLabel",
            recordCountSummary = "${targetAccounts.size} Partner Account(s) | ${partnerIPaid.size} I-Paid Entries | ${partnerWithdrawals.size} Withdrawals",
            isTamil = isTamil,
            blocks = blocks
        )
    }

    // =========================================================================
    // 11. CASH ADJUSTMENT AND AUDIT HISTORY PDF (No 100-Item UI Cap)
    // =========================================================================
    fun buildCashAdjustmentHistorySpec(
        cashState: CashBalanceState,
        calculatedBaseCash: Double,
        settings: AppSettingsEntity
    ): PdfReportSpec {
        val isTamil = settings.language == "ta"
        val cur = settings.currency.ifBlank { "₹" }
        val isVerified = !cashState.enabled || (cashState.confirmed && cashState.loaded && cashState.error.isBlank())
        val confirmedDeltaRupees = if (isVerified) cashState.totalAdjustmentPaise / 100.0 else 0.0
        val effectiveCash = calculatedBaseCash + confirmedDeltaRupees
        val sortedEdits = cashState.edits.sortedByDescending { it.revision }

        val blocks = mutableListOf<PdfSectionBlock>()

        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "பண சரிசெய்தல் மற்றும் தணிக்கை சுருக்கம்" else "CASH BALANCE ADJUSTMENT & AUDIT SUMMARY",
                metrics = listOf(
                    PdfKeyValueMetric("Calculated Transaction Base Cash", fmt(calculatedBaseCash, cur), colDark, bold = true),
                    PdfKeyValueMetric(
                        "Confirmed Net Cash Adjustments",
                        if (isVerified) fmtSigned(confirmedDeltaRupees, cur) else "Unverified (Pending Cloud Confirmation)",
                        if (isVerified) colBlue else colAmber,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        "Effective Business Cash Balance",
                        if (isVerified) fmt(effectiveCash, cur) else "Unverified",
                        if (isVerified) colGreen else colAmber,
                        bold = true
                    ),
                    PdfKeyValueMetric("Current Revision & Audit Count", "Revision #${cashState.revision} (${sortedEdits.size} total revisions exported)", colDark)
                )
            )
        )

        if (!isVerified || cashState.error.isNotBlank()) {
            blocks.add(
                PdfSectionBlock.DisclosureBox(
                    title = "UNCONFIRMED CASH ADJUSTMENT DISCLOSURE",
                    lines = listOfNotNull(
                        "Cloud cash balance adjustment history is currently unconfirmed or offline. Unconfirmed deltas are excluded from verified financial totals.",
                        cashState.error.takeIf { it.isNotBlank() }
                    ),
                    isWarning = true
                )
            )
        }

        // Complete Audit Schedule (No 100-item UI truncation!)
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "பண சரிசெய்தல் முழு தணிக்கை வரலாறு" else "COMPLETE CASH BALANCE ADJUSTMENT AUDIT TRAIL",
                subtitle = "All ${sortedEdits.size} confirmed revision(s) exported without UI display cap",
                columns = listOf(
                    PdfColumnSpec("REV # / CONFIRMED AT (IST)", 0.23f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("ACTOR", 0.17f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("BEFORE", 0.13f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("DELTA", 0.14f, PdfColumnAlign.RIGHT, bold = true),
                    PdfColumnSpec("AFTER", 0.13f, PdfColumnAlign.RIGHT, bold = true),
                    PdfColumnSpec("REASON / AUDIT NOTE", 0.20f, PdfColumnAlign.LEFT)
                ),
                rows = sortedEdits.map { edit ->
                    val beforeRs = edit.beforePaise / 100.0
                    val deltaRs = edit.deltaPaise / 100.0
                    val afterRs = edit.afterPaise / 100.0
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("Rev #${edit.revision} • ${dateTimeFormat.format(Date(edit.confirmedAt))}"),
                            PdfTableCell(edit.actorName.ifBlank { edit.actorUid }, bold = true),
                            PdfTableCell(fmt(beforeRs, cur)),
                            PdfTableCell(fmtSigned(deltaRs, cur), textColor = if (deltaRs >= 0) colGreen else colRed, bold = true),
                            PdfTableCell(fmt(afterRs, cur), bold = true),
                            PdfTableCell(edit.reason.ifBlank { "-" })
                        )
                    )
                } + if (sortedEdits.isNotEmpty()) {
                    val netSumRs = sortedEdits.sumOf { it.deltaPaise } / 100.0
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${sortedEdits.size} Revisions)", bold = true),
                                PdfTableCell(""),
                                PdfTableCell(""),
                                PdfTableCell(fmtSigned(netSumRs, cur), textColor = if (netSumRs >= 0) colGreen else colRed, bold = true),
                                PdfTableCell(if (isVerified) fmt(effectiveCash, cur) else "Unverified", bold = true),
                                PdfTableCell("")
                            )
                        )
                    )
                } else emptyList()
            )
        )

        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { "AIDHUNT TRAC" },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "பண சரிசெய்தல் தணிக்கை அறிக்கை (CASH ADJUSTMENT AUDIT)" else "CASH BALANCE ADJUSTMENT & AUDIT TRAIL REPORT",
            periodLabel = "All-Time Revision History (Rev #1 to #${cashState.revision})",
            generatedAtIstLabel = dateTimeFormat.format(Date()),
            appliedFiltersLabel = "All Confirmed Revisions (Uncapped Audit Export)",
            recordCountSummary = "${sortedEdits.size} Revision(s) | Net Adjustment: ${fmtSigned(confirmedDeltaRupees, cur)}",
            isTamil = isTamil,
            blocks = blocks
        )
    }
}
