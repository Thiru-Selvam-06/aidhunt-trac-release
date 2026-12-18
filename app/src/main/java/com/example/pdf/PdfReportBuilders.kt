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
import com.example.data.reporting.ReportPeriodMode
import com.example.data.reporting.ReportTimeZone
import com.example.data.reporting.WithdrawalsReportSnapshot
import com.example.printing.ReceiptReferenceFormatter
import com.example.ui.components.formatInrWithDecimals
import com.example.ui.screens.account.MyAccountSnapshot
import com.example.ui.screens.report.formatTruthfulCollectionDate
import com.example.ui.util.FinancialCalculationEngine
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

    private fun fmtCashStatus(
        status: CashBalanceStatus,
        isTamil: Boolean,
        currency: String,
        isClosing: Boolean = false
    ): String = status.plainDisplayText(isTamil, { fmt(it, currency) }, isClosing = isClosing)

    private fun cashStatusColor(status: CashBalanceStatus, calculatedColor: Int): Int = when (status) {
        is CashBalanceStatus.Verified -> calculatedColor
        is CashBalanceStatus.Recorded -> colBlue
        is CashBalanceStatus.Unverified -> colAmber
    }

    private fun formatDisplayRole(
        role: String,
        isTamil: Boolean,
        forcePartnership: Boolean = false
    ): String {
        val normalized = com.example.ui.util.businessDisplayRole(role, forcePartnership)
        return com.example.data.auth.RoleUtils.getRoleDisplayName(normalized, isTamil)
    }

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
        val isTamil = settings.language.equals("ta", ignoreCase = true) || snapshot.metadata.isTamil
        val cur = settings.currency.ifBlank { snapshot.metadata.currency.ifBlank { "₹" } }
        val periodLabel = snapshot.metadata.period.label(isTamil)
        val generatedLabel = dateTimeFormat.format(Date(snapshot.metadata.generatedAtMillis))
        val filtersLabel = appliedFiltersLabel.ifBlank {
            val partnerNote = snapshot.metadata.activeFilters.partnerUid?.let { "Partner Filter: $it" }
                ?: if (isTamil) "முழு வணிகம் (அனைத்து பங்குதாரர்கள்)" else "All Partners (Whole Business)"
            "Period: $periodLabel • $partnerNote"
        }

        val blocks = mutableListOf<PdfSectionBlock>()

        // 1A. Profit Summary
        val prof = snapshot.profitability
        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "லாப சுருக்கம்" else "PROFIT SUMMARY",
                metrics = listOf(
                    PdfKeyValueMetric(
                        if (isTamil) "வேலை வருமானம் (வேலை தேதியின்படி)" else "Work Billed (by Work Date)",
                        fmt(prof.workBilled, cur),
                        colBlue,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "மொத்த வசூல் (ரசீது தேதியின்படி)" else "Total Collected (by Receipt Date)",
                        fmt(prof.totalCollections, cur),
                        colGreen,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "ரொக்கத்திலிருந்து செலுத்திய செலவுகள்" else "Expenses Paid from Cash",
                        fmt(prof.businessPaidExpensesNet, cur),
                        colRed
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "பங்குதாரர்கள் சொந்தமாகச் செலுத்திய செலவுகள்" else "Expenses Paid Personally by Partners",
                        fmt(prof.personallyFundedExpensesNet, cur),
                        colAmber
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "மொத்த செலவுகள்" else "Total Operating Expenses",
                        fmt(prof.totalOperatingExpensesNet, cur),
                        colRed,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "வணிக லாபம்" else "Business Profit",
                        fmt(prof.totalOperatingNet, cur),
                        if (prof.totalOperatingNet >= 0) colGreen else colRed,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "வேலை வருமானம் − மொத்த செலவுகள்" else "Work Billed Less All Expenses",
                        fmt(prof.accrualWorkLessOperatingExpenses, cur),
                        colDark
                    )
                )
            )
        )

        // 1B. Cash Details & Balance Reconciliation
        val cash = snapshot.cashReconciliation
        val breakdown = com.example.ui.util.UnifiedCashProjection.breakdownFromStatement(snapshot)
        val cashMetrics = buildList {
            if (!snapshot.metadata.period.isOverall) {
                add(
                    PdfKeyValueMetric(
                        if (isTamil) "தொடக்க ரொக்கம்" else "Opening Cash",
                        fmtCashStatus(cash.openingCashBalance, isTamil, cur, isClosing = false),
                        cashStatusColor(cash.openingCashBalance, colDark),
                        bold = true
                    )
                )
            }
            add(
                PdfKeyValueMetric(
                    if (isTamil) "+ பெற்ற ரொக்கம்" else "+ Cash Received",
                    fmt(cash.verifiedCashInflows, cur),
                    colGreen
                )
            )
            add(
                PdfKeyValueMetric(
                    if (isTamil) "- ரொக்கத்திலிருந்து செலுத்திய செலவுகள்" else "- Expenses Paid from Cash",
                    fmt(cash.verifiedBusinessCashOutflows, cur),
                    colRed
                )
            )
            add(
                PdfKeyValueMetric(
                    if (isTamil) "- பங்குதாரர் எடுத்தது" else "- Partner Withdrawal",
                    fmt(cash.verifiedWithdrawalsOutflows, cur),
                    colAmber
                )
            )
            add(
                PdfKeyValueMetric(
                    if (isTamil) "± ரொக்க திருத்தங்கள் (${cash.adjustmentsCount})" else "± Cash Corrections (${cash.adjustmentsCount})",
                    fmtSigned(cash.verifiedCashAdjustments, cur),
                    colBlue
                )
            )
            add(
                PdfKeyValueMetric(
                    if (isTamil) "ரொக்க அதிகரிப்பு / குறைவு" else "Cash Increased or Decreased",
                    fmtSigned(cash.verifiedNetCashMovement, cur),
                    if (cash.verifiedNetCashMovement >= 0) colGreen else colRed,
                    bold = true
                )
            )
            add(
                PdfKeyValueMetric(
                    if (isTamil) "இறுதி ரொக்கம்" else "Closing Cash",
                    fmtCashStatus(cash.closingCashBalance, isTamil, cur, isClosing = true),
                    cashStatusColor(cash.closingCashBalance, colGreen),
                    bold = true
                )
            )
            add(
                PdfKeyValueMetric(
                    if (isTamil) "வங்கி / UPI வசூல் (லாபத்தில் சேர்க்கப்பட்டது; ரொக்கத்தில் இல்லை)" else "Digital Receipts (UPI / Bank — in Profit, not Cash)",
                    fmt(breakdown.digitalReceipts, cur),
                    colMuted
                )
            )
            add(
                PdfKeyValueMetric(
                    if (isTamil) "ரொக்க கணக்கீட்டு நிலை" else "Cash Balance Basis",
                    com.example.ui.util.PlainCashStatusFormatter.statusBadgeLabel(cash.closingCashBalance, isTamil),
                    cashStatusColor(cash.closingCashBalance, colGreen)
                )
            )
        }
        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "ரொக்க விவரம் & இருப்பு விளக்கம்" else "CASH DETAILS & BALANCE EXPLANATION",
                metrics = cashMetrics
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

        // 1E. Partner Accounts Table
        val ps = snapshot.partnerSummary
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "பங்குதாரர் கணக்குகள்" else "PARTNER ACCOUNTS",
                subtitle = if (isTamil) {
                    "இந்தக் கால பகிர்வு லாபம்: ${fmt(ps.periodDistributableProfit, cur)} • தேதி வடிகட்டியை மாற்றினாலும் அனைத்து கால மீதித் தொகை மாறாது."
                } else {
                    "Profit to share this period: ${fmt(ps.periodDistributableProfit, cur)} • All-time remaining amounts stay the same even when you change the date filter."
                },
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
                    val roleLabel = formatDisplayRole(p.role, isTamil, ps.periodAccounts.size > 1)
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("${p.partnerName}$statusTag ($roleLabel)", bold = true),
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
        val isTamil = settings.language.equals("ta", ignoreCase = true) || stmt.metadata.isTamil
        val cur = settings.currency.ifBlank { stmt.metadata.currency.ifBlank { "₹" } }
        val periodLabel = stmt.metadata.period.label(isTamil)
        val generatedLabel = dateTimeFormat.format(Date(stmt.metadata.generatedAtMillis))

        val blocks = mutableListOf<PdfSectionBlock>()
        val displayedCollected = if (stmt.metadata.period.isOverall) {
            stmt.collectionSummary.totalIncludingUndatedForOverall
        } else {
            stmt.collectionSummary.datedTotalCollected
        }
        val overviewMetrics = buildList {
            add(PdfKeyValueMetric(if (isTamil) "மொத்த பதிவு" else "Total Recorded", fmt(stmt.workSummary.totalWorkBilled, cur), colBlue, bold = true))
            add(PdfKeyValueMetric(if (isTamil) "மொத்த வசூல்" else "Total Collected", fmt(displayedCollected, cur), colGreen, bold = true))
            add(PdfKeyValueMetric(if (isTamil) "ரொக்கத்திலிருந்து செலவு" else "Expenses Paid from Cash", fmt(stmt.profitability.businessPaidExpensesNet, cur), colRed))
            add(PdfKeyValueMetric(if (isTamil) "சொந்தமாகச் செலுத்திய செலவு" else "Personally Paid Expenses", fmt(stmt.profitability.personallyFundedExpensesNet, cur), colAmber))
            add(PdfKeyValueMetric(if (isTamil) "மொத்த செலவுகள்" else "Total Operating Expenses", fmt(stmt.profitability.totalOperatingExpensesNet, cur), colRed, bold = true))
            add(PdfKeyValueMetric(if (isTamil) "வணிக லாபம்" else "Business Profit", fmt(stmt.profitability.totalOperatingNet, cur), if (stmt.profitability.totalOperatingNet >= 0) colGreen else colRed, bold = true))
            add(PdfKeyValueMetric(if (isTamil) "வங்கி / UPI வசூல்" else "Digital Receipts (UPI / Bank)", fmt(stmt.cashReconciliation.nonCashCollectionsInPeriod, cur), colMuted))
            add(PdfKeyValueMetric(if (isTamil) "பங்குதாரர் எடுத்தது" else "Partner Withdrawal", fmt(stmt.withdrawalSummary.totalWithdrawals, cur), colAmber))
            add(PdfKeyValueMetric(if (isTamil) "கிடைக்கக்கூடிய வணிக இருப்பு" else "Available Business Balance", fmt(overview.availableBusinessCash, cur), colGreen, bold = true))
            add(PdfKeyValueMetric(if (isTamil) "மொத்த பாக்கி" else "Total Due", fmt(stmt.receivablesSummary.liveTotalCustomerDues, cur), colRed, bold = true))
            if (!stmt.metadata.period.isOverall) {
                add(PdfKeyValueMetric(if (isTamil) "தொடக்க ரொக்கம்" else "Opening Cash", fmtCashStatus(stmt.cashReconciliation.openingCashBalance, isTamil, cur, isClosing = false), cashStatusColor(stmt.cashReconciliation.openingCashBalance, colDark)))
            }
            add(PdfKeyValueMetric(if (isTamil) "இறுதி ரொக்கம்" else "Closing Cash", fmtCashStatus(stmt.cashReconciliation.closingCashBalance, isTamil, cur, isClosing = true), cashStatusColor(stmt.cashReconciliation.closingCashBalance, colGreen), bold = true))
            add(PdfKeyValueMetric(if (isTamil) "ரொக்க கணக்கீட்டு நிலை" else "Cash Balance Basis", com.example.ui.util.PlainCashStatusFormatter.statusBadgeLabel(stmt.cashReconciliation.closingCashBalance, isTamil), cashStatusColor(stmt.cashReconciliation.closingCashBalance, colGreen)))
        }

        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "வணிக மேலோட்டச் சுருக்கம் ($scopeLabel)" else "BUSINESS OVERVIEW EXECUTIVE SUMMARY ($scopeLabel)",
                metrics = overviewMetrics
            )
        )

        buildDisclosureBlock(stmt.disclosure, isTamil, cur, stmt.metadata.reportingCriteriaNotes)?.let { blocks.add(it) }

        val isMultiPartner = overview.partnerBreakdowns.count {
            com.example.data.auth.RoleUtils.normalizeRole(it.role) in setOf(
                com.example.data.auth.RoleUtils.ROLE_OWNER,
                com.example.data.auth.RoleUtils.ROLE_PARTNER
            )
        } > 1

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
                    val roleLabel = formatDisplayRole(b.role, isTamil, isMultiPartner)
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("${b.partnerName} ($roleLabel)", bold = true),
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
                } + if (stmt.workSummary.schedule.isNotEmpty()) {
                    listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${stmt.workSummary.schedule.size} Jobs)", bold = true),
                                PdfTableCell(""),
                                PdfTableCell(WorkBillingCalculator.formatDuration(stmt.workSummary.totalDurationMinutes), bold = true),
                                PdfTableCell(fmt(stmt.workSummary.totalWorkBilled, cur), bold = true),
                                PdfTableCell(fmt(stmt.workSummary.currentPaidOnPeriodWork, cur), textColor = colGreen, bold = true),
                                PdfTableCell(
                                    fmt(stmt.workSummary.currentUnpaidOnPeriodWork, cur),
                                    textColor = if (stmt.workSummary.currentUnpaidOnPeriodWork > 0.005) colRed else colGreen,
                                    bold = true
                                )
                            )
                        )
                    )
                } else emptyList()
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
            // Keep Customer Credit Dues focused on customer accounts & sync status (omit unrelated cash-opening warnings).
            val focusedDisclosure = duesSnapshot.disclosure.copy(
                unverifiedReasons = emptyList()
            )
            buildDisclosureBlock(focusedDisclosure, isTamil, cur, extra)?.let { blocks.add(it) }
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
                    val shortRef = ReceiptReferenceFormatter.paymentReceiptRef(settings.workspaceId, p.id)
                    val truthfulDate = formatTruthfulCollectionDate(p.collectedAt, p.createdAt)
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("$shortRef (R#${p.id}) • $truthfulDate"),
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
                            val roleLabel = formatDisplayRole(s.role, isTamil, statuses.size > 1)
                            PdfTableRow(
                                cells = listOf(
                                    PdfTableCell("${s.partnerName} ($roleLabel)", bold = true),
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
    // 8. BALANCE SHEET PDF (Simplified Summary + Work Billed + Reconciliation + Complete Details)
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
        val isTamil = settings.language.equals("ta", ignoreCase = true) || (balanceSheetSnapshot?.metadata?.isTamil == true)
        val cur = settings.currency.ifBlank { "₹" }
        val periodLabel = balanceSheetSnapshot?.metadata?.period?.label(isTamil) ?: "Selected Reporting Period"
        val generatedLabel = dateTimeFormat.format(Date(balanceSheetSnapshot?.metadata?.generatedAtMillis ?: System.currentTimeMillis()))

        val blocks = mutableListOf<PdfSectionBlock>()

        if (balanceSheetSnapshot != null) {
            val prof = balanceSheetSnapshot.profitability
            val cash = balanceSheetSnapshot.cashReconciliation
            val ws = balanceSheetSnapshot.workSummary
            val cs = balanceSheetSnapshot.collectionSummary
            val es = balanceSheetSnapshot.expenseSummary
            val balanceBreakdown = com.example.ui.util.UnifiedCashProjection.breakdownFromBalanceSheet(balanceSheetSnapshot)

            val netColor = when {
                prof.totalOperatingNet > 0.004 -> colGreen
                prof.totalOperatingNet < -0.004 -> colRed
                else -> colMuted
            }
            val availColor = when {
                balanceBreakdown.calculatedAvailableCash > 0.004 -> colGreen
                balanceBreakdown.calculatedAvailableCash < -0.004 -> colRed
                else -> colMuted
            }

            val summaryMetrics = buildList {
                add(PdfKeyValueMetric(if (isTamil) "வேலை வருமானம் (Work Billed)" else "Work Billed", fmt(prof.workBilled, cur), colBlue, bold = true))
                add(PdfKeyValueMetric(if (isTamil) "பெறப்பட்ட தொகை (Amount Received)" else "Amount Received", fmt(prof.totalCollections, cur), colGreen, bold = true))
                add(PdfKeyValueMetric(if (isTamil) "மொத்த செலவுகள் (Total Expenses)" else "Total Expenses", fmt(prof.totalOperatingExpensesNet, cur), colRed, bold = true))
                add(PdfKeyValueMetric(if (isTamil) "நிகர இருப்பு (Net Balance)" else "Net Balance", fmt(prof.totalOperatingNet, cur), netColor, bold = true))
                add(PdfKeyValueMetric(if (isTamil) "+ தனிப்பட்ட முறையில் செலுத்திய செலவுகள்" else "+ Personally Paid Expenses", fmtSigned(balanceBreakdown.personallyPaidExpenses, cur), colGreen))
                if (kotlin.math.abs(balanceBreakdown.otherNonCashFundedExpenses) > 0.004) {
                    add(PdfKeyValueMetric(if (isTamil) "+ கடன் / பிற பணமில்லா செலவுகள்" else "+ Loan / Other Non-Cash Expenses", fmtSigned(balanceBreakdown.otherNonCashFundedExpenses, cur), colGreen))
                }
                add(PdfKeyValueMetric(if (isTamil) "− டிஜிட்டல் / வங்கி வசூல் (UPI / Bank)" else "− Digital Receipts (UPI / Bank)", fmtSigned(-balanceBreakdown.digitalReceipts, cur), colAmber))
                add(PdfKeyValueMetric(if (isTamil) "− பங்குதாரர் எடுத்தது (Partner Withdrawal)" else "− Partner Withdrawal", fmtSigned(-balanceBreakdown.partnerWithdrawals, cur), colRed))
                add(
                    PdfKeyValueMetric(
                        if (isTamil) "± ரொக்க திருத்தங்கள் (${cash.adjustmentsCount})" else "Cash Corrections (${cash.adjustmentsCount})",
                        fmtSigned(balanceBreakdown.cashAdjustments, cur),
                        colBlue
                    )
                )
                if (kotlin.math.abs(balanceBreakdown.stage3CashDelta) > 0.004) {
                    add(PdfKeyValueMetric(if (isTamil) "± கடன் / தீர்வு ரொக்க நகர்வுகள்" else "± Loan / Settlement Cash Movements", fmtSigned(balanceBreakdown.stage3CashDelta, cur), colBlue))
                }
                add(PdfKeyValueMetric(if (isTamil) "கிடைக்கக்கூடிய வணிக இருப்பு (Available Business Balance)" else "Available Business Balance", fmt(balanceBreakdown.calculatedAvailableCash, cur), availColor, bold = true))
                add(PdfKeyValueMetric(if (isTamil) "ரொக்க கணக்கீட்டு நிலை" else "Cash Balance Basis", com.example.ui.util.PlainCashStatusFormatter.statusBadgeLabel(cash.closingCashBalance, isTamil), cashStatusColor(cash.closingCashBalance, colGreen)))
            }
            blocks.add(
                PdfSectionBlock.SummaryBox(
                    title = if (isTamil) "இருப்புநிலைச் சுருக்கம் & கிடைக்கக்கூடிய இருப்பு" else "BALANCE SUMMARY & AVAILABLE BUSINESS BALANCE",
                    metrics = summaryMetrics
                )
            )
            buildDisclosureBlock(balanceSheetSnapshot.disclosure, isTamil, cur, syncNotices + balanceSheetSnapshot.metadata.reportingCriteriaNotes)?.let { blocks.add(it) }

            val groupingLabel = when (balanceSheetSnapshot.groupingMode) {
                ReportPeriodMode.TODAY -> if (isTamil) "தினசரி" else "Daily"
                ReportPeriodMode.MONTH_YEAR -> if (isTamil) "மாதாந்திர" else "Monthly"
                else -> if (isTamil) "வருடாந்திர" else "Yearly"
            }
            val undatedRec = FinancialCalculationEngine.roundMoney(
                balanceSheetSnapshot.disclosure.undated.undatedLegacyReceiptsAmount +
                    balanceSheetSnapshot.disclosure.undated.undatedExplicitPaymentsAmount
            )
            val undatedExp = FinancialCalculationEngine.roundMoney(balanceSheetSnapshot.disclosure.undated.undatedExpensesAmount)
            val hasUndatedBucket = kotlin.math.abs(undatedRec) > 0.004 || kotlin.math.abs(undatedExp) > 0.004
            val undatedNet = FinancialCalculationEngine.roundMoney(undatedRec - undatedExp)

            val bucketRows = balanceSheetSnapshot.buckets.map { b ->
                val bNetColor = when {
                    b.totalOperatingNet > 0.004 -> colGreen
                    b.totalOperatingNet < -0.004 -> colRed
                    else -> colMuted
                }
                PdfTableRow(
                    cells = listOf(
                        PdfTableCell(b.title(isTamil), bold = true),
                        PdfTableCell(fmt(b.workBilled, cur), textColor = colBlue),
                        PdfTableCell(fmt(b.totalCollected, cur), textColor = colGreen),
                        PdfTableCell(fmt(b.totalOperatingExpensesNet, cur), textColor = colRed),
                        PdfTableCell(fmt(b.totalOperatingNet, cur), textColor = bNetColor, bold = true)
                    )
                )
            } + if (hasUndatedBucket) {
                val uNetColor = when {
                    undatedNet > 0.004 -> colGreen
                    undatedNet < -0.004 -> colRed
                    else -> colMuted
                }
                listOf(
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell(if (isTamil) "தேதி பதிவில்லாத பதிவுகள் (மொத்தம் மட்டும்)" else "Undated Records (Overall Only)", bold = true),
                            PdfTableCell(fmt(0.0, cur), textColor = colBlue),
                            PdfTableCell(fmt(undatedRec, cur), textColor = colGreen),
                            PdfTableCell(fmt(undatedExp, cur), textColor = colRed),
                            PdfTableCell(fmt(undatedNet, cur), textColor = uNetColor, bold = true)
                        )
                    )
                )
            } else emptyList()

            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = if (isTamil) "$groupingLabel இருப்புநிலை விவரம்" else "${groupingLabel.uppercase(Locale.ROOT)} BREAKDOWN SCHEDULE",
                    subtitle = "${balanceSheetSnapshot.buckets.size} period(s) • Amounts in $cur",
                    columns = listOf(
                        PdfColumnSpec(if (isTamil) "காலம்" else "PERIOD", 0.28f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec(if (isTamil) "வேலை வருமானம்" else "WORK BILLED", 0.18f, PdfColumnAlign.RIGHT, bold = true),
                        PdfColumnSpec(if (isTamil) "பெறப்பட்ட தொகை" else "AMOUNT RECEIVED", 0.18f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec(if (isTamil) "செலவுகள்" else "EXPENSES", 0.18f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec(if (isTamil) "நிகர இருப்பு" else "NET BALANCE", 0.18f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = bucketRows + if (bucketRows.isNotEmpty()) {
                        listOf(
                            PdfTableRow(
                                isTotalsRow = true,
                                cells = listOf(
                                    PdfTableCell(if (isTamil) "மொத்தம் (${balanceSheetSnapshot.buckets.size})" else "TOTAL (${balanceSheetSnapshot.buckets.size} Periods)", bold = true),
                                    PdfTableCell(fmt(prof.workBilled, cur), textColor = colBlue, bold = true),
                                    PdfTableCell(fmt(prof.totalCollections, cur), textColor = colGreen, bold = true),
                                    PdfTableCell(fmt(prof.totalOperatingExpensesNet, cur), textColor = colRed, bold = true),
                                    PdfTableCell(fmt(prof.totalOperatingNet, cur), textColor = netColor, bold = true)
                                )
                            )
                        )
                    } else emptyList()
                )
            )

            // Complete Transaction Details & Grand Totals: Work Records, Collections, Expenses
            if (ws.schedule.isNotEmpty()) {
                blocks.add(
                    PdfSectionBlock.TableSection(
                        sectionTitle = if (isTamil) "வேலைப் பதிவுகள் விவரம் (Work Records)" else "WORK RECORDS SCHEDULE (WORK BILLED)",
                        subtitle = "${ws.schedule.size} confirmed work entries",
                        columns = listOf(
                            PdfColumnSpec("JOB # / DATE", 0.16f, PdfColumnAlign.LEFT),
                            PdfColumnSpec("CUSTOMER", 0.22f, PdfColumnAlign.LEFT, bold = true),
                            PdfColumnSpec("WORK & TRACTOR", 0.26f, PdfColumnAlign.LEFT),
                            PdfColumnSpec("BILLED", 0.12f, PdfColumnAlign.RIGHT, bold = true),
                            PdfColumnSpec("PAID", 0.12f, PdfColumnAlign.RIGHT),
                            PdfColumnSpec("DUE", 0.12f, PdfColumnAlign.RIGHT)
                        ),
                        rows = ws.schedule.map { j ->
                            PdfTableRow(
                                cells = listOf(
                                    PdfTableCell("#${j.jobId} • ${dateFormat.format(Date(j.workTimestamp))}"),
                                    PdfTableCell(j.customerName, bold = true),
                                    PdfTableCell("${j.workType} (${j.tractorLabel})"),
                                    PdfTableCell(fmt(j.totalBilled, cur), textColor = colBlue, bold = true),
                                    PdfTableCell(fmt(j.currentPaidOnJob, cur), textColor = colGreen),
                                    PdfTableCell(fmt(j.currentPendingOnJob, cur), textColor = if (j.currentPendingOnJob > 0.005) colRed else colMuted)
                                )
                            )
                        } + listOf(
                            PdfTableRow(
                                isTotalsRow = true,
                                cells = listOf(
                                    PdfTableCell("TOTAL (${ws.schedule.size} Jobs)", bold = true),
                                    PdfTableCell(""),
                                    PdfTableCell(""),
                                    PdfTableCell(fmt(ws.totalWorkBilled, cur), textColor = colBlue, bold = true),
                                    PdfTableCell(fmt(ws.currentPaidOnPeriodWork, cur), textColor = colGreen, bold = true),
                                    PdfTableCell(fmt(ws.currentUnpaidOnPeriodWork, cur), textColor = colRed, bold = true)
                                )
                            )
                        )
                    )
                )
            }

            if (cs.schedule.isNotEmpty()) {
                blocks.add(
                    PdfSectionBlock.TableSection(
                        sectionTitle = if (isTamil) "வசூல் விவரம் (Collections)" else "COLLECTIONS SCHEDULE (AMOUNT RECEIVED)",
                        subtitle = "${cs.schedule.size} dated receipts",
                        columns = listOf(
                            PdfColumnSpec("RECEIPT / DATE", 0.22f, PdfColumnAlign.LEFT),
                            PdfColumnSpec("CUSTOMER", 0.26f, PdfColumnAlign.LEFT, bold = true),
                            PdfColumnSpec("METHOD", 0.14f, PdfColumnAlign.LEFT),
                            PdfColumnSpec("COLLECTOR", 0.20f, PdfColumnAlign.LEFT),
                            PdfColumnSpec("AMOUNT", 0.18f, PdfColumnAlign.RIGHT, bold = true)
                        ),
                        rows = cs.schedule.map { r ->
                            PdfTableRow(
                                cells = listOf(
                                    PdfTableCell("R#${r.paymentId} • ${dateFormat.format(Date(r.collectedAt))}"),
                                    PdfTableCell(r.customerName, bold = true),
                                    PdfTableCell(r.paymentMethod),
                                    PdfTableCell(r.collectorName.ifBlank { "Partner" }),
                                    PdfTableCell(fmt(r.amount, cur), textColor = colGreen, bold = true)
                                )
                            )
                        } + listOf(
                            PdfTableRow(
                                isTotalsRow = true,
                                cells = listOf(
                                    PdfTableCell("TOTAL (${cs.schedule.size} Receipts)", bold = true),
                                    PdfTableCell(""),
                                    PdfTableCell("Cash: ${fmt(cs.cashCollected, cur)}"),
                                    PdfTableCell("Digital: ${fmt(cs.nonCashCollected, cur)}"),
                                    PdfTableCell(fmt(cs.datedTotalCollected, cur), textColor = colGreen, bold = true)
                                )
                            )
                        )
                    )
                )
            }

            if (es.schedule.isNotEmpty()) {
                blocks.add(
                    PdfSectionBlock.TableSection(
                        sectionTitle = if (isTamil) "செலவுகள் விவரம் (Expenses)" else "OPERATING EXPENSES SCHEDULE",
                        subtitle = "${es.schedule.size} dated expense entries",
                        columns = listOf(
                            PdfColumnSpec("EXP # / DATE", 0.20f, PdfColumnAlign.LEFT),
                            PdfColumnSpec("CATEGORY", 0.18f, PdfColumnAlign.LEFT, bold = true),
                            PdfColumnSpec("FUNDING", 0.18f, PdfColumnAlign.LEFT),
                            PdfColumnSpec("DESCRIPTION", 0.26f, PdfColumnAlign.LEFT),
                            PdfColumnSpec("AMOUNT", 0.18f, PdfColumnAlign.RIGHT, bold = true)
                        ),
                        rows = es.schedule.map { e ->
                            val fundingLabel = when (e.fundingKey) {
                                "BUSINESS" -> "Business Paid"
                                "PERSONAL" -> "Personal (${e.paidByName})"
                                "EXTERNAL_LOAN" -> "Loan Funded"
                                else -> e.paidBy.ifBlank { "Unspecified" }
                            }
                            PdfTableRow(
                                cells = listOf(
                                    PdfTableCell("#${e.expenseId} • ${dateFormat.format(Date(e.dateTimestamp))}"),
                                    PdfTableCell(e.expenseType, bold = true),
                                    PdfTableCell(fundingLabel),
                                    PdfTableCell(e.description.ifBlank { "-" }),
                                    PdfTableCell(
                                        if (e.isRefund) "-${fmt(abs(e.amount), cur)}" else fmt(e.amount, cur),
                                        textColor = if (e.isRefund) colGreen else colRed,
                                        bold = true
                                    )
                                )
                            )
                        } + listOf(
                            PdfTableRow(
                                isTotalsRow = true,
                                cells = listOf(
                                    PdfTableCell("TOTAL (${es.schedule.size} Expenses)", bold = true),
                                    PdfTableCell(""),
                                    PdfTableCell("Biz: ${fmt(es.businessPaid.netAmount, cur)}"),
                                    PdfTableCell("Personal: ${fmt(es.personallyFundedIPaid.netAmount, cur)}"),
                                    PdfTableCell(fmt(es.combinedOperating.netAmount, cur), textColor = colRed, bold = true)
                                )
                            )
                        )
                    )
                )
            }
        } else {
            val totalWorkBilled = FinancialCalculationEngine.roundMoney(periodSummary.sumOf { it.workBilled })
            val netColor = when {
                netBalance > 0.004 -> colGreen
                netBalance < -0.004 -> colRed
                else -> colMuted
            }
            blocks.add(
                PdfSectionBlock.SummaryBox(
                    title = if (isTamil) "இருப்புநிலைச் சுருக்கம்" else "BALANCE SUMMARY",
                    metrics = listOf(
                        PdfKeyValueMetric(if (isTamil) "வேலை வருமானம்" else "Work Billed", fmt(totalWorkBilled, cur), colBlue, bold = true),
                        PdfKeyValueMetric(if (isTamil) "பெறப்பட்ட தொகை" else "Amount Received", fmt(totalSales, cur), colGreen, bold = true),
                        PdfKeyValueMetric(if (isTamil) "மொத்த செலவுகள்" else "Total Expenses", fmt(totalExpenses, cur), colRed, bold = true),
                        PdfKeyValueMetric(if (isTamil) "நிகர இருப்பு" else "Net Balance", fmt(netBalance, cur), netColor, bold = true)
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
                    sectionTitle = if (isTamil) "கால வாரியான இருப்புநிலை" else "PERIOD BREAKDOWN SCHEDULE",
                    subtitle = "${periodSummary.size} period row(s)",
                    columns = listOf(
                        PdfColumnSpec("PERIOD / DATE", 0.28f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("WORK BILLED", 0.18f, PdfColumnAlign.RIGHT, bold = true),
                        PdfColumnSpec("AMOUNT RECEIVED", 0.18f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("EXPENSES", 0.18f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("NET BALANCE", 0.18f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = periodSummary.map { row ->
                        val rColor = when {
                            row.balance > 0.004 -> colGreen
                            row.balance < -0.004 -> colRed
                            else -> colMuted
                        }
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell(row.periodLabel, bold = true),
                                PdfTableCell(fmt(row.workBilled, cur), textColor = colBlue),
                                PdfTableCell(fmt(row.sales, cur), textColor = colGreen),
                                PdfTableCell(fmt(row.expenses, cur), textColor = colRed),
                                PdfTableCell(fmt(row.balance, cur), textColor = rColor, bold = true)
                            )
                        )
                    } + if (periodSummary.isNotEmpty()) {
                        listOf(
                            PdfTableRow(
                                isTotalsRow = true,
                                cells = listOf(
                                    PdfTableCell("TOTAL (${periodSummary.size} Periods)", bold = true),
                                    PdfTableCell(fmt(totalWorkBilled, cur), textColor = colBlue, bold = true),
                                    PdfTableCell(fmt(totalSales, cur), textColor = colGreen, bold = true),
                                    PdfTableCell(fmt(totalExpenses, cur), textColor = colRed, bold = true),
                                    PdfTableCell(fmt(netBalance, cur), textColor = netColor, bold = true)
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
            reportTitle = if (isTamil) "இருப்புநிலை அறிக்கை (BALANCE SHEET)" else "BALANCE SHEET REPORT",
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
        val isTamil = settings.language.equals("ta", ignoreCase = true) || statement.metadata.isTamil
        val cur = settings.currency.ifBlank { statement.metadata.currency.ifBlank { "₹" } }
        val periodLabel = statement.metadata.period.label(isTamil)
        val generatedLabel = dateTimeFormat.format(Date(statement.metadata.generatedAtMillis))
        val isMultiPartner = statement.partnerSummary.periodAccounts.size > 1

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
                title = if (isTamil) "பங்குதாரர் கணக்கு சுருக்கம் ($headerPartnerName)" else "PARTNER ACCOUNT SUMMARY ($headerPartnerName)",
                metrics = listOf(
                    PdfKeyValueMetric("Profit to Share This Period (Whole Business)", fmt(statement.partnerSummary.periodDistributableProfit, cur), colBlue, bold = true),
                    PdfKeyValueMetric("Profit Earned This Period ($headerPartnerName)", fmt(targetAccounts.sumOf { it.periodEarnedProfitShare }, cur), colGreen, bold = true),
                    PdfKeyValueMetric("Personal Expenses Paid ($headerPartnerName)", fmt(targetAccounts.sumOf { it.periodPersonalInvestmentsIPaid }, cur), colBlue, bold = true),
                    PdfKeyValueMetric("Money Taken This Period", fmt(targetAccounts.sumOf { it.periodTotalWithdrawals }, cur), colAmber, bold = true),
                    PdfKeyValueMetric("Net Change This Period", fmtSigned(targetAccounts.sumOf { it.periodNetEntitlementChange }, cur), colDark, bold = true),
                    PdfKeyValueMetric("Remaining Amount to Receive — All Time", fmt(targetAccounts.sumOf { it.cumulativeLiveEntitlement }, cur), colGreen, bold = true)
                )
            )
        )

        buildDisclosureBlock(statement.disclosure, isTamil, cur, statement.metadata.reportingCriteriaNotes)?.let { blocks.add(it) }

        // Period Account Table
        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "தேர்ந்தெடுத்த கால பங்குதாரர் கணக்கு விவரம்" else "PARTNER ACCOUNTS FOR SELECTED PERIOD",
                subtitle = "Period: $periodLabel",
                columns = listOf(
                    PdfColumnSpec("PARTNER & ROLE", 0.22f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("SHARE %", 0.09f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("PERIOD PROFIT", 0.14f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("PERSONAL PAID", 0.14f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("TAKEN", 0.14f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("NET CHANGE", 0.13f, PdfColumnAlign.RIGHT),
                    PdfColumnSpec("ALL-TIME REMAINING", 0.14f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = targetAccounts.map { p ->
                    val roleLabel = formatDisplayRole(p.role, isTamil, isMultiPartner)
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell("${p.partnerName} ($roleLabel)", bold = true),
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
                    sectionTitle = if (isTamil) "அனைத்து கால மீதி விவரம்" else "ALL-TIME REMAINING BREAKDOWN",
                    subtitle = "All-time remaining amounts stay the same even when you change the date filter.",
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
                title = if (isTamil) "ரொக்க திருத்தங்கள் & வரலாறு" else "CASH CORRECTIONS & HISTORY SUMMARY",
                metrics = listOf(
                    PdfKeyValueMetric("Cash from Transactions", fmt(calculatedBaseCash, cur), colDark, bold = true),
                    PdfKeyValueMetric(
                        "Cash Corrections",
                        if (isVerified) fmtSigned(confirmedDeltaRupees, cur) else "Cash update waiting to sync",
                        if (isVerified) colBlue else colAmber,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        "Available Business Cash",
                        if (isVerified) fmt(effectiveCash, cur) else "Cash update waiting to sync",
                        if (isVerified) colGreen else colAmber,
                        bold = true
                    ),
                    PdfKeyValueMetric("Current Revision & History Count", "Revision #${cashState.revision} (${sortedEdits.size} total revisions exported)", colDark)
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
                                PdfTableCell(if (isVerified) fmt(effectiveCash, cur) else "Cash update waiting to sync", bold = true),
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

    // =========================================================================
    // 12. MY ACCOUNT STATEMENT PDF (Partner-Only Signed Individual Statement)
    // =========================================================================
    fun buildMyAccountStatementSpec(
        snapshot: MyAccountSnapshot,
        settings: AppSettingsEntity
    ): PdfReportSpec {
        val isTamil = settings.language.equals("TA", ignoreCase = true)
        val cur = settings.currency.ifBlank { snapshot.currency.ifBlank { "₹" } }
        val account = snapshot.signedAccount
        val cash = snapshot.cashProjection
        val blocks = mutableListOf<PdfSectionBlock>()

        if (account != null) {
            val metrics = mutableListOf(
                PdfKeyValueMetric(
                    if (isTamil) "பங்குதாரர் / பங்கு" else "Partner & Share",
                    "${snapshot.actorName} (${snapshot.displayRole(isTamil)} · ${account.shareBadgeLabel(isTamil)})",
                    colDark,
                    bold = true
                ),
                PdfKeyValueMetric(
                    if (isTamil) "மொத்த லாபப் பங்கு" else "Profit Share Earned",
                    fmt(account.totalEarnedProfit, cur),
                    colBlue,
                    bold = true
                ),
                PdfKeyValueMetric(
                    if (isTamil) "லாபப் பங்கில் எடுத்தது" else "Withdrawn from Share",
                    fmt(account.profitTaken, cur),
                    colAmber
                ),
                PdfKeyValueMetric(
                    if (isTamil) "மீதமுள்ள லாபப் பங்கு" else "Remaining Profit Share (Signed)",
                    fmtSigned(account.signedRemainingProfit, cur),
                    if (account.signedRemainingProfit >= 0.0) colGreen else colRed,
                    bold = true
                ),
                PdfKeyValueMetric(
                    if (isTamil) "பெற வேண்டிய சொந்தச் செலவு" else "Personal Expenses to Receive",
                    fmt(account.reimbursementRemaining, cur),
                    colBlue,
                    bold = true
                ),
                PdfKeyValueMetric(
                    if (isTamil) "நிலுவை முன்பணம்" else "Outstanding Partner Advance",
                    fmt(account.confirmedAdvanceOutstanding, cur),
                    if (account.confirmedAdvanceOutstanding > 0.005) colRed else colMuted
                ),
                PdfKeyValueMetric(
                    if (isTamil) "இப்போது பெற வேண்டிய மொத்தம்" else "Total to Get (All-Time Entitlement)",
                    fmt(account.availableFromOwnEntitlement, cur),
                    if (account.availableFromOwnEntitlement > 0.005) colGreen else colDark,
                    bold = true
                )
            )
            if (cash != null) {
                metrics.add(
                    PdfKeyValueMetric(
                        if (isTamil) "வணிக ரொக்கம்" else "Business Cash",
                        "${fmt(cash.authoritativeAvailableCash, cur)} (${cash.shortStatusLabel(isTamil)})",
                        if (cash.authoritativeAvailableCash >= account.availableFromOwnEntitlement) colGreen else colAmber,
                        bold = true
                    )
                )
            }
            blocks.add(
                PdfSectionBlock.SummaryBox(
                    title = if (isTamil) "எனது கணக்கு நிதிச் சுருக்கம்" else "MY ACCOUNT FINANCIAL SUMMARY (ALL-TIME)",
                    metrics = metrics
                )
            )

            val notices = buildList {
                if (account.hasHistoricalExcess) {
                    add(
                        if (isTamil) {
                            "வரலாற்று அதிகப்படியான எடுப்பு (${fmt(account.historicalExcessRequiringReview, cur)}): கணக்குப் பதிவில் சரிசெய்யப்பட வேண்டிய வரலாற்றுத் தொகை; தானாக உறுதிப்படுத்தப்பட்ட முன்பணமாக மாற்றப்படவில்லை."
                        } else {
                            "Historical excess withdrawal (${fmt(account.historicalExcessRequiringReview, cur)}) requires Partner review and is NOT automatically converted into a confirmed Partner Advance."
                        }
                    )
                }
                if (cash != null && account.availableFromOwnEntitlement > cash.authoritativeAvailableCash + 0.005) {
                    add(
                        if (isTamil) {
                            "பகிரப்பட்ட வணிக ரொக்கம் (${fmt(cash.authoritativeAvailableCash, cur)}) உங்கள் உரிமையை விடக் குறைவாக உள்ளது. இப்போது அதிகபட்சம் ${fmt(cash.authoritativeAvailableCash, cur)} மட்டுமே எடுக்க முடியும்."
                        } else {
                            "Only ${fmt(cash.authoritativeAvailableCash, cur)} shared business cash is currently available for immediate withdrawal."
                        }
                    )
                }
            }
            if (notices.isNotEmpty()) {
                blocks.add(
                    PdfSectionBlock.DisclosureBox(
                        title = if (isTamil) "கணக்கு குறிப்புகள்" else "ACCOUNT CLARITY NOTES",
                        lines = notices,
                        isWarning = true
                    )
                )
            }
        }

        // My Work table (deduplicated)
        if (snapshot.workSummary.uniqueJobs.isNotEmpty()) {
            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = if (isTamil) "என் வேலைப் பதிவுகள்" else "MY WORK ENTRIES (DEDUPLICATED)",
                    subtitle = "${snapshot.workSummary.uniqueJobs.size} unique work entry(s) • Total billed ${fmt(snapshot.workSummary.totalUniqueBilled, cur)}",
                    columns = listOf(
                        PdfColumnSpec("REF / DATE", 0.22f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("CUSTOMER", 0.22f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("WORK & TRACTOR", 0.24f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("BILLED", 0.11f, PdfColumnAlign.RIGHT, bold = true),
                        PdfColumnSpec("PAID", 0.11f, PdfColumnAlign.RIGHT),
                        PdfColumnSpec("DUE", 0.10f, PdfColumnAlign.RIGHT)
                    ),
                    rows = snapshot.workSummary.uniqueJobs.map { job ->
                        val ref = ReceiptReferenceFormatter.workBillRef(snapshot.workspaceId, job.id)
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell("$ref • ${dateFormat.format(Date(job.startTimeMillis.takeIf { it > 0L } ?: job.createdAt))}"),
                                PdfTableCell(job.customerName, bold = true),
                                PdfTableCell("${job.workType} (${job.tractorLabel})"),
                                PdfTableCell(fmt(job.totalAmount, cur), bold = true),
                                PdfTableCell(fmt(job.amountReceived, cur), textColor = colGreen),
                                PdfTableCell(fmt(job.pendingAmount, cur), textColor = if (job.pendingAmount > 0.005) colRed else colMuted)
                            )
                        )
                    } + listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${snapshot.workSummary.uniqueJobs.size})", bold = true),
                                PdfTableCell(""),
                                PdfTableCell(WorkBillingCalculator.formatDuration(snapshot.workSummary.totalDurationMinutes), bold = true),
                                PdfTableCell(fmt(snapshot.workSummary.totalUniqueBilled, cur), bold = true),
                                PdfTableCell(fmt(snapshot.workSummary.totalUniqueReceived, cur), textColor = colGreen, bold = true),
                                PdfTableCell(fmt(snapshot.workSummary.totalUniquePending, cur), textColor = colRed, bold = true)
                            )
                        )
                    )
                )
            )
        }

        // My Collections table
        if (snapshot.collectionsSummary.paymentsCollectedByMe.isNotEmpty()) {
            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = if (isTamil) "நான் வசூலித்த தொகைகள்" else "MY COLLECTIONS RECEIVED",
                    subtitle = "${snapshot.collectionsSummary.paymentsCollectedByMe.size} receipt(s) • Total ${fmt(snapshot.collectionsSummary.totalCollected, cur)}",
                    columns = listOf(
                        PdfColumnSpec("RECEIPT / DATE", 0.25f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("CUSTOMER", 0.26f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("METHOD", 0.15f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("NOTES", 0.18f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("AMOUNT", 0.16f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = snapshot.collectionsSummary.paymentsCollectedByMe.map { p ->
                        val ref = ReceiptReferenceFormatter.paymentReceiptRef(snapshot.workspaceId, p.id)
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell("$ref • ${formatTruthfulCollectionDate(p.collectedAt, p.createdAt)}"),
                                PdfTableCell(p.customerName.ifBlank { "Customer #${p.customerId}" }, bold = true),
                                PdfTableCell(p.paymentMethod),
                                PdfTableCell(p.notes.ifBlank { "-" }),
                                PdfTableCell(fmt(p.amount, cur), textColor = colGreen, bold = true)
                            )
                        )
                    } + listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${snapshot.collectionsSummary.paymentsCollectedByMe.size})", bold = true),
                                PdfTableCell("Cash: ${fmt(snapshot.collectionsSummary.cashCollected, cur)}"),
                                PdfTableCell("Non-Cash: ${fmt(snapshot.collectionsSummary.nonCashCollected, cur)}"),
                                PdfTableCell(""),
                                PdfTableCell(fmt(snapshot.collectionsSummary.totalCollected, cur), textColor = colGreen, bold = true)
                            )
                        )
                    )
                )
            )
        }

        // My Expenses table
        val allMyExpenses = snapshot.expensesSummary.personallyPaidByMe + snapshot.expensesSummary.businessPaidByMe
        if (allMyExpenses.isNotEmpty()) {
            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = if (isTamil) "என் செலவுப் பதிவுகள்" else "MY EXPENSES (PERSONAL VS BUSINESS PAID)",
                    subtitle = "Personal to Receive: ${fmt(snapshot.expensesSummary.totalPersonallyPaid, cur)} • Business Paid: ${fmt(snapshot.expensesSummary.totalBusinessPaid, cur)}",
                    columns = listOf(
                        PdfColumnSpec("DATE", 0.18f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("CATEGORY", 0.22f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("FUNDING", 0.24f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("TRACTOR / NOTE", 0.20f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("AMOUNT", 0.16f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = allMyExpenses.sortedByDescending { it.dateTimestamp.takeIf { ts -> ts > 0L } ?: it.createdAt }.map { e ->
                        val isPersonal = e.paidBy.equals("I Paid", ignoreCase = true)
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell(dateFormat.format(Date(e.dateTimestamp.takeIf { it > 0L } ?: e.createdAt))),
                                PdfTableCell(e.expenseType, bold = true),
                                PdfTableCell(
                                    if (isPersonal) "Personal (To Receive)" else "Business Cash Paid",
                                    textColor = if (isPersonal) colBlue else colRed
                                ),
                                PdfTableCell(listOfNotNull(e.tractorLabel.takeIf { it.isNotBlank() }, e.description.takeIf { it.isNotBlank() }).joinToString(" · ").ifBlank { "-" }),
                                PdfTableCell(fmt(e.amount, cur), textColor = if (isPersonal) colBlue else colRed, bold = true)
                            )
                        )
                    }
                )
            )
        }

        // My Withdrawals table
        if (snapshot.withdrawalsSummary.receivedByMe.isNotEmpty()) {
            blocks.add(
                PdfSectionBlock.TableSection(
                    sectionTitle = if (isTamil) "நான் எடுத்த தொகைகள்" else "MY WITHDRAWALS & ADVANCES",
                    subtitle = "${snapshot.withdrawalsSummary.receivedByMe.size} withdrawal(s) • Total ${fmt(snapshot.withdrawalsSummary.totalReceivedByMe, cur)}",
                    columns = listOf(
                        PdfColumnSpec("DATE", 0.20f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("CATEGORY", 0.26f, PdfColumnAlign.LEFT, bold = true),
                        PdfColumnSpec("NOTE", 0.36f, PdfColumnAlign.LEFT),
                        PdfColumnSpec("AMOUNT", 0.18f, PdfColumnAlign.RIGHT, bold = true)
                    ),
                    rows = snapshot.withdrawalsSummary.receivedByMe.map { w ->
                        PdfTableRow(
                            cells = listOf(
                                PdfTableCell(dateFormat.format(Date(w.timestamp.takeIf { it > 0L } ?: w.createdAt))),
                                PdfTableCell(w.category, bold = true),
                                PdfTableCell(w.note.ifBlank { "-" }),
                                PdfTableCell(fmt(w.amount, cur), textColor = colAmber, bold = true)
                            )
                        )
                    } + listOf(
                        PdfTableRow(
                            isTotalsRow = true,
                            cells = listOf(
                                PdfTableCell("TOTAL (${snapshot.withdrawalsSummary.receivedByMe.size})", bold = true),
                                PdfTableCell(""),
                                PdfTableCell(""),
                                PdfTableCell(fmt(snapshot.withdrawalsSummary.totalReceivedByMe, cur), textColor = colAmber, bold = true)
                            )
                        )
                    )
                )
            )
        }

        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { snapshot.businessName.ifBlank { "AIDHUNT TRAC" } },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "எனது கணக்கு அறிக்கை — ${snapshot.actorName}" else "MY ACCOUNT STATEMENT — ${snapshot.actorName}",
            periodLabel = if (isTamil) "முழு காலக் கணக்கு (All-Time)" else "All-Time Individual Partner Statement",
            generatedAtIstLabel = dateTimeFormat.format(Date()),
            appliedFiltersLabel = "${snapshot.actorName} (${snapshot.displayRole(isTamil)})",
            recordCountSummary = "${snapshot.workSummary.uniqueJobs.size} Jobs | ${snapshot.collectionsSummary.paymentsCollectedByMe.size} Collections | ${allMyExpenses.size} Expenses | ${snapshot.withdrawalsSummary.receivedByMe.size} Withdrawals",
            isTamil = isTamil,
            blocks = blocks
        )
    }

    // =========================================================================
    // 13. MY ACTIVITY REPORT PDF (Partner & Operator Safe Personal Activity Log)
    // =========================================================================
    fun buildMyActivityReportSpec(
        snapshot: MyAccountSnapshot,
        settings: AppSettingsEntity
    ): PdfReportSpec {
        val isTamil = settings.language.equals("TA", ignoreCase = true)
        val cur = settings.currency.ifBlank { snapshot.currency.ifBlank { "₹" } }
        val blocks = mutableListOf<PdfSectionBlock>()

        blocks.add(
            PdfSectionBlock.SummaryBox(
                title = if (isTamil) "என் செயல்பாட்டுச் சுருக்கம்" else "MY ACTIVITY REPORT SUMMARY",
                metrics = listOf(
                    PdfKeyValueMetric(
                        if (isTamil) "பயனர் / பொறுப்பு" else "Member & Role",
                        "${snapshot.actorName} (${snapshot.displayRole(isTamil)})",
                        colDark,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "வேலைப் பதிவுகள்" else "My Work Entries (Unique)",
                        "${snapshot.workSummary.uniqueJobs.size} jobs · ${fmt(snapshot.workSummary.totalUniqueBilled, cur)}",
                        colBlue,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "நான் வசூலித்தது" else "Collections Recorded by Me",
                        "${snapshot.collectionsSummary.paymentsCollectedByMe.size} receipts · ${fmt(snapshot.collectionsSummary.totalCollected, cur)}",
                        colGreen,
                        bold = true
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "செலவுப் பதிவுகள்" else "Expenses Recorded by Me",
                        "Business: ${fmt(snapshot.expensesSummary.totalBusinessPaid, cur)} | Personal: ${fmt(snapshot.expensesSummary.totalPersonallyPaid, cur)}",
                        colAmber
                    ),
                    PdfKeyValueMetric(
                        if (isTamil) "மொத்த செயல்பாடுகள்" else "Timeline Activities Shown",
                        "${snapshot.activities.size} event(s) (${snapshot.categoryFilter.label(isTamil)})",
                        colDark,
                        bold = true
                    )
                )
            )
        )

        blocks.add(
            PdfSectionBlock.TableSection(
                sectionTitle = if (isTamil) "செயல்பாட்டு காலவரிசை" else "CHRONOLOGICAL ACTIVITY TIMELINE",
                subtitle = "${snapshot.activities.size} activity record(s) for ${snapshot.actorName}",
                columns = listOf(
                    PdfColumnSpec("DATE & TIME (IST)", 0.22f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("CATEGORY", 0.14f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("ACTIVITY & REF", 0.26f, PdfColumnAlign.LEFT, bold = true),
                    PdfColumnSpec("DETAILS", 0.23f, PdfColumnAlign.LEFT),
                    PdfColumnSpec("AMOUNT", 0.15f, PdfColumnAlign.RIGHT, bold = true)
                ),
                rows = snapshot.activities.map { item ->
                    val titleWithRef = if (!item.shortRef.isNullOrBlank()) "${item.title(isTamil)} (${item.shortRef})" else item.title(isTamil)
                    PdfTableRow(
                        cells = listOf(
                            PdfTableCell(formatTruthfulCollectionDate(item.timestampMillis, item.timestampMillis)),
                            PdfTableCell(item.category.label(isTamil), bold = true),
                            PdfTableCell(titleWithRef, bold = true),
                            PdfTableCell(item.subtitle(isTamil)),
                            PdfTableCell(
                                item.amount?.let { fmt(it, cur) } ?: "-",
                                textColor = when (item.isInflow) {
                                    true -> colGreen
                                    false -> colAmber
                                    null -> colDark
                                },
                                bold = true
                            )
                        )
                    )
                }
            )
        )

        return PdfReportSpec(
            businessName = settings.businessName.ifBlank { snapshot.businessName.ifBlank { "AIDHUNT TRAC" } },
            businessContactLine = contactLine(settings),
            reportTitle = if (isTamil) "என் செயல்பாட்டு அறிக்கை — ${snapshot.actorName}" else "MY ACTIVITY REPORT — ${snapshot.actorName}",
            periodLabel = snapshot.dateFilter.selectionLabel(isTamil),
            generatedAtIstLabel = dateTimeFormat.format(Date()),
            appliedFiltersLabel = "${snapshot.actorName} (${snapshot.displayRole(isTamil)}) • Category: ${snapshot.categoryFilter.label(isTamil)}",
            recordCountSummary = "${snapshot.activities.size} Activity Event(s)",
            isTamil = isTamil,
            blocks = blocks
        )
    }
}
