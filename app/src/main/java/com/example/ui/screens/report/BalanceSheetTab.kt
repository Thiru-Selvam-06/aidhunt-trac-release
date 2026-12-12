package com.example.ui.screens.report

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.entity.*
import com.example.data.firebase.WorkspaceMember
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.components.PdfOptionsDialog
import com.example.ui.components.formatDate
import com.example.ui.components.formatInr
import com.example.ui.theme.*
import com.example.ui.util.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class BalanceSheetTabMode(val labelEn: String, val labelTa: String) {
    DAILY("Daily", "தினசரி"),
    MONTHLY("Monthly", "மாதாந்திர"),
    YEARLY("Yearly", "வருடாந்திர")
}

data class BreakdownPeriodGroup(
    val key: String,
    val title: String,
    val timestamp: Long,
    val sales: Double,
    val expenses: Double,
    val netMargin: Double,
    val jobs: List<JobEntryEntity>,
    val expensesList: List<ExpenseEntity>,
    val receipts: List<PaymentEntity> = emptyList()
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BalanceSheetTab(
    settings: AppSettingsEntity,
    jobs: List<JobEntryEntity>,
    expenses: List<ExpenseEntity>,
    withdrawals: List<WithdrawalEntity> = emptyList(),
    partners: List<PartnerEntity> = emptyList(),
    workspaceMembers: List<WorkspaceMember> = emptyList(),
    customers: List<CustomerEntity> = emptyList(),
    payments: List<PaymentEntity> = emptyList(),
    totalSales: Double = 0.0,
    totalExpenses: Double = 0.0,
    netBalance: Double = 0.0,
    initialScope: FinancialScope = FinancialScope(mode = FinancialScopeMode.OVERALL),
    onUpdateFinancialScope: ((FinancialScope) -> Unit)? = null,
    pendingActions: List<PendingOperationEntity> = emptyList(),
    cashBalanceState: com.example.data.firebase.CashBalanceState = com.example.data.firebase.CashBalanceState(),
    externalLoans: List<ExternalLoanEntity> = emptyList(),
    externalLoanRepayments: List<ExternalLoanRepaymentEntity> = emptyList(),
    settlementRepayments: List<SettlementRepaymentEntity> = emptyList(),
    reservedCash: Double = 0.0
) {
    val isTamil = settings.language.equals("TA", ignoreCase = true)
    val context = LocalContext.current
    val responsive = com.example.ui.theme.rememberResponsiveDimensions()

    var selectedTabMode by remember { mutableStateOf(BalanceSheetTabMode.DAILY) }
    var showPdfDialog by remember { mutableStateOf(false) }

    // Track expanded state for breakdown cards by their unique key
    val expandedCards = remember { mutableStateMapOf<String, Boolean>() }

    val report = remember(settings.workspaceId, payments, expenses, jobs, selectedTabMode, isTamil, pendingActions) {
        ReceiptPeriodReport.project(settings.workspaceId, payments, expenses, jobs, selectedTabMode, isTamil, pendingActions)
    }
    val balanceInput = remember(
        settings, jobs, payments, customers, expenses, withdrawals,
        partners, workspaceMembers, cashBalanceState, pendingActions,
        externalLoans, externalLoanRepayments, settlementRepayments, reservedCash, isTamil
    ) {
        com.example.data.reporting.ReportingSnapshotInput(
            workspaceId = settings.workspaceId,
            businessName = settings.businessName,
            currency = settings.currency,
            isTamil = isTamil,
            jobs = jobs,
            payments = payments,
            customers = customers,
            expenses = expenses,
            withdrawals = withdrawals,
            partners = partners,
            workspaceMembers = workspaceMembers,
            cashBalanceState = cashBalanceState,
            pendingOperations = pendingActions,
            externalLoans = externalLoans,
            externalLoanRepayments = externalLoanRepayments,
            settlementRepayments = settlementRepayments,
            reservedCash = reservedCash
        )
    }
    val groupingMode = when (selectedTabMode) {
        BalanceSheetTabMode.DAILY -> com.example.data.reporting.ReportPeriodMode.TODAY
        BalanceSheetTabMode.MONTHLY -> com.example.data.reporting.ReportPeriodMode.MONTH_YEAR
        BalanceSheetTabMode.YEARLY -> com.example.data.reporting.ReportPeriodMode.YEARLY
    }
    val balanceSnapshot = remember(balanceInput, groupingMode) {
        com.example.data.reporting.ReportingProjectionEngine.projectBalanceSheet(
            input = balanceInput,
            groupingMode = groupingMode
        )
    }
    val periodGroups = report.periods.map { period ->
        BreakdownPeriodGroup(period.key, period.title, period.timestamp, period.received, period.spent,
            FinancialCalculationEngine.roundMoney(period.received - period.spent), emptyList(), period.expenses, period.payments)
    }
    val totalSalesReceived = report.totalReceived
    val totalExpenseAmount = report.totalExpenses
    val netProfitMargin = report.netBalance

    // Auto-expand first item if none expanded yet
    LaunchedEffect(selectedTabMode, periodGroups) {
        if (periodGroups.isNotEmpty() && expandedCards.isEmpty()) {
            expandedCards[periodGroups.first().key] = true
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF6F8F6))
            .testTag("screen_balance_sheet"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Top Controls Row: [Daily] [Monthly] [Yearly] on Left + [Export PDF] on Right
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Segmented Pills
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BalanceSheetTabMode.values().forEach { mode ->
                        val isSelected = selectedTabMode == mode
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isSelected) Color(0xFF0F5132) else Color(0xFFF1F5F9),
                            modifier = Modifier
                                .clickable {
                                    selectedTabMode = mode
                                    expandedCards.clear()
                                }
                                .testTag("tab_mode_${mode.name}")
                        ) {
                            Text(
                                text = if (isTamil) mode.labelTa else mode.labelEn,
                                fontSize = 12.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) Color.White else Color(0xFF0F5132),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Export PDF Button
                OutlinedButton(
                    onClick = { showPdfDialog = true },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("btn_export_balance_pdf")
                ) {
                    Icon(
                        imageVector = Icons.Default.PictureAsPdf,
                        contentDescription = "PDF",
                        tint = Color(0xFFDC2626),
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (isTamil) "PDF ஏற்றுமதி" else "Export PDF",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF0F172A)
                    )
                }
            }
        }

        // 2. Balance Summary Card (Exact visual structure from reference screenshot)
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("balance_summary_card")
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = if (isTamil) "இருப்புநிலைச் சுருக்கம்" else "Balance Summary",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F5132)
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = if (isTamil) "பெறப்பட்ட தொகை" else "Amount Received",
                                fontSize = 12.5.sp,
                                color = Color(0xFF64748B)
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = formatInr(totalSalesReceived, settings.currency),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F9D58)
                            )
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = if (isTamil) "மொத்த செலவுகள்" else "Total Expenses",
                                fontSize = 12.5.sp,
                                color = Color(0xFF64748B)
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = formatInr(totalExpenseAmount, settings.currency),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFDC2626)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Divider(color = Color(0xFFF1F5F9), thickness = 1.dp)
                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isTamil) "நிகர இருப்பு:" else "Net Balance:",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0F172A)
                        )
                        Text(
                            text = formatInr(netProfitMargin, settings.currency),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (netProfitMargin >= 0) Color(0xFF0F9D58) else Color(0xFFDC2626)
                        )
                    }
                }
            }
        }

        // 2b. Confirmed Financial Position & Cash Reconciliation (ReportingProjectionEngine)
        item {
            val prof = balanceSnapshot.profitability
            val cashRec = balanceSnapshot.cashReconciliation
            val disc = balanceSnapshot.disclosure
            val confirmedWithdrawals = com.example.ui.util.FinancialCalculationEngine.roundMoney(
                balanceSnapshot.buckets.sumOf { it.withdrawalsTotal }
            )
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Color(0xFFBBF7D0)),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("balance_confirmed_projection_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isTamil) "உறுதிப்படுத்தப்பட்ட நிதி நிலை & ரொக்க ஒத்திசைவு" else "Confirmed Financial Position",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0F5132)
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (cashRec.closingCashBalance.isVerified) Color(0xFFDCFCE7) else Color(0xFFFEF3C7)
                        ) {
                            Text(
                                text = cashRec.closingCashBalance.displayText(isTamil) { formatInr(it, settings.currency) },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (cashRec.closingCashBalance.isVerified) Color(0xFF166534) else Color(0xFF92400E),
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                    .testTag("balance_cash_verification_badge")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = if (isTamil) "ரொக்க நிகர லாபம்" else "Cash-Only Net",
                                fontSize = 11.5.sp,
                                color = Color(0xFF64748B)
                            )
                            Text(
                                text = formatInr(prof.cashOnlyNet, settings.currency),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (prof.cashOnlyNet >= 0) Color(0xFF0F9D58) else Color(0xFFDC2626)
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = if (isTamil) "மொத்த செயல்பாட்டு லாபம்" else "Total Operating Net",
                                fontSize = 11.5.sp,
                                color = Color(0xFF64748B)
                            )
                            Text(
                                text = formatInr(prof.totalOperatingNet, settings.currency),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (prof.totalOperatingNet >= 0) Color(0xFF0F172A) else Color(0xFFDC2626)
                            )
                        }
                    }

                    HorizontalDivider(color = Color(0xFFF1F5F9))

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BalanceProjectionLine(
                            label = if (isTamil) "வணிகச் செலவு (Business Paid)" else "Business Paid Expenses",
                            value = formatInr(prof.businessPaidExpensesNet, settings.currency)
                        )
                        BalanceProjectionLine(
                            label = if (isTamil) "பங்குதாரர் நேரடிச் செலவு (I Paid)" else "Partner Personal (I Paid)",
                            value = formatInr(prof.personallyFundedExpensesNet, settings.currency)
                        )
                        if (prof.loanFundedExpensesNet != 0.0) {
                            BalanceProjectionLine(
                                label = if (isTamil) "கடன் வழிச் செலவு (Loan Funded)" else "Loan Funded Expenses",
                                value = formatInr(prof.loanFundedExpensesNet, settings.currency)
                            )
                        }
                        BalanceProjectionLine(
                            label = if (isTamil) "உறுதிப்படுத்தப்பட்ட எடுப்புகள்" else "Confirmed Withdrawals",
                            value = formatInr(confirmedWithdrawals, settings.currency)
                        )
                        BalanceProjectionLine(
                            label = if (isTamil) "தொடக்க ரொக்க இருப்பு" else "Opening Cash",
                            value = cashRec.openingCashBalance.displayText(isTamil) { formatInr(it, settings.currency) }
                        )
                        BalanceProjectionLine(
                            label = if (isTamil) "நிகர ரொக்க இயக்கம்" else "Verified Net Cash Movement",
                            value = formatInr(cashRec.verifiedNetCashMovement, settings.currency)
                        )
                        BalanceProjectionLine(
                            label = if (isTamil) "இறுதி ரொக்க இருப்பு" else "Closing Cash",
                            value = cashRec.closingCashBalance.displayText(isTamil) { formatInr(it, settings.currency) }
                        )
                    }

                    val pendingCount = disc.pendingAndRejected.pendingPaymentCount +
                        disc.pendingAndRejected.pendingExpenseCount +
                        disc.pendingAndRejected.pendingWithdrawalCount +
                        disc.pendingAndRejected.pendingJobCount +
                        disc.pendingAndRejected.rejectedQueueOpCount +
                        disc.pendingAndRejected.blockedQueueOpCount
                    if (pendingCount > 0) {
                        Text(
                            text = if (isTamil) {
                                "$pendingCount ஒத்திசைக்கப்படாத / ஆய்வுப் பதிவுகள் உறுதிப்படுத்தப்பட்ட நிதி நிலையில் இருந்து விலக்கப்பட்டுள்ளன."
                            } else {
                                "$pendingCount pending or rejected operations excluded from confirmed financial totals."
                            },
                            fontSize = 11.sp,
                            color = Color(0xFF92400E),
                            modifier = Modifier.testTag("balance_confirmed_pending_excluded")
                        )
                    }
                }
            }
        }

        if (report.embeddedUndatedReceived != 0.0 || report.explicitUndatedReceived != 0.0 || report.undatedExpenses != 0.0) item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (isTamil) "தேதியுள்ள வசூல்கள் (அனைத்து ஆண்டுகளும்)" else "Dated collections (all years)",
                    fontSize = 12.sp
                )
                Text(formatInr(report.datedReceived, settings.currency), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (report.embeddedUndatedReceived != 0.0) Text(
                    (if (isTamil) "பழைய வசூல்கள் — தேதி உறுதிப்படுத்தப்படவில்லை: " else "Historical receipts — date unverified: ") +
                        formatInr(report.embeddedUndatedReceived, settings.currency), fontSize = 12.sp
                )
                if (report.explicitUndatedReceived != 0.0) Text(
                    (if (isTamil) "தேதி பதிவில்லாத வசூல்கள்: " else "Collections without a recorded date: ") +
                        formatInr(report.explicitUndatedReceived, settings.currency), fontSize = 12.sp
                )
                if (report.undatedExpenses != 0.0) Text(
                    (if (isTamil) "தேதி பதிவில்லாத செலவுகள்: " else "Expenses without a recorded date: ") +
                        formatInr(report.undatedExpenses, settings.currency), fontSize = 12.sp
                )
                Text(if (isTamil) "தேதியில்லாத தொகைகள் மொத்தத்தில் மட்டும் உள்ளன." else "Amounts without a date are included in the overall summary only.",
                    fontSize = 11.sp, color = Color(0xFF64748B))
            }
        }
        report.syncNotices(isTamil).forEach { notice ->
            item { Text(notice, modifier = Modifier.testTag("balance_sync_notice"), fontSize = 12.sp, color = Color(0xFF92400E)) }
        }
        // 3. Section Title ("Daily Breakdown" / "Monthly Breakdown" / "Yearly Breakdown")
        item {
            Text(
                text = when (selectedTabMode) {
                    BalanceSheetTabMode.DAILY -> if (isTamil) "தினசரி விவரங்கள்" else "Daily Breakdown"
                    BalanceSheetTabMode.MONTHLY -> if (isTamil) "மாதாந்திர விவரங்கள்" else "Monthly Breakdown"
                    BalanceSheetTabMode.YEARLY -> if (isTamil) "வருடாந்திர விவரங்கள்" else "Yearly Breakdown"
                },
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF0F172A),
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        // 4. Breakdown Cards (Collapsible date cards with Sales, Expenses, Net Margin & Jobs/Collections)
        if (periodGroups.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isTamil) "பதிவுகள் எதுவும் இல்லை" else "No records found",
                            fontSize = 13.sp,
                            color = Color(0xFF64748B)
                        )
                    }
                }
            }
        } else {
            items(periodGroups, key = { it.key }) { group ->
                val isExpanded = expandedCards[group.key] ?: false
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expandedCards[group.key] = !isExpanded }
                        .testTag("card_period_${group.key}")
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        // Card Header: Calendar Icon + Date Text + Chevron
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.CalendarToday,
                                    contentDescription = null,
                                    tint = Color(0xFF0F5132),
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = group.title,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F172A)
                                )
                            }

                            Icon(
                                imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = if (isExpanded) "Collapse" else "Expand",
                                tint = Color(0xFF64748B),
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Card Summary Metrics: Sales, Expenses, Net Margin
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(if (isTamil) "பெறப்பட்ட தொகை" else "Amount Received", fontSize = 11.5.sp, color = Color(0xFF64748B))
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(formatInr(group.sales, settings.currency), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0F9D58))
                            }
                            Column {
                                Text(if (isTamil) "செலவு" else "Expenses", fontSize = 11.5.sp, color = Color(0xFF64748B))
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(formatInr(group.expenses, settings.currency), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(if (isTamil) "நிகர இருப்பு" else "Net Balance", fontSize = 11.5.sp, color = Color(0xFF64748B))
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    formatInr(group.netMargin, settings.currency),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (group.netMargin >= 0) Color(0xFF0F9D58) else Color(0xFFDC2626)
                                )
                            }
                        }

                        // Expanded View: Jobs & Collections List
                        if (isExpanded) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Divider(color = Color(0xFFF1F5F9), thickness = 1.dp)
                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                text = if (isTamil) "வசூல்கள் & செலவுகள்:" else "Collections & Expenses:",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F5132)
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            if (group.receipts.isEmpty() && group.expensesList.isEmpty()) {
                                Text(
                                    text = if (isTamil) "இந்த காலகட்டத்தில் பதிவுகள் எதுவும் இல்லை" else "No collections or expenses recorded",
                                    fontSize = 12.sp,
                                    color = Color(0xFF94A3B8),
                                    modifier = Modifier.padding(vertical = 4.dp)
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    group.receipts.forEach { receipt ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            val collectionDate = reportDate(receipt.collectedAt, isTamil)
                                            Text(
                                                text = "• ${receipt.customerName} ($collectionDate)",
                                                fontSize = 12.5.sp,
                                                color = Color(0xFF334155),
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Text(
                                                text = "+${formatInr(receipt.amount, settings.currency)}",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF0F9D58)
                                            )
                                        }
                                    }

                                    group.expensesList.forEach { exp ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            val desc = exp.description.ifBlank { exp.expenseType }
                                            val refund = exp.amount < 0.0
                                            val label = if (refund) {
                                                if (isTamil) "திருப்பிய தொகை" else "Refund"
                                            } else exp.expenseType
                                            Text(
                                                text = "• $desc ($label)",
                                                fontSize = 12.5.sp,
                                                color = Color(0xFF334155),
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Text(
                                                text = (if (refund) "+" else "−") + formatInr(kotlin.math.abs(exp.amount), settings.currency),
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (refund) Color(0xFF0F9D58) else Color(0xFFDC2626)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPdfDialog) {
        fun buildPdf() = PdfGeneratorHelper.generateBalanceSheetPdf(
            context = context,
            settings = settings,
            totalSales = report.totalReceived,
            totalExpenses = report.totalExpenses,
            netBalance = report.netBalance,
            periodSummary = report.pdfRows(isTamil),
            syncNotices = report.syncNotices(isTamil),
            balanceSheetSnapshot = balanceSnapshot
        )

        fun buildExcel() = com.example.excel.ExcelGeneratorHelper.generateBalanceSheetExcel(
            context = context,
            settings = settings,
            totalSales = report.totalReceived,
            totalExpenses = report.totalExpenses,
            netBalance = report.netBalance,
            periodSummary = report.pdfRows(isTamil),
            syncNotices = report.syncNotices(isTamil),
            balanceSheetSnapshot = balanceSnapshot
        )

        PdfOptionsDialog(
            title = if (isTamil) "இருப்புநிலை அறிக்கை (PDF / Excel)" else "Balance Sheet Report (PDF / Excel)",
            subtitle = if (isTamil) "இருப்புநிலை அறிக்கையை PDF அல்லது Excel (.xlsx) ஆக பகிரவும் / பதிவிறக்கவும்" else "Share or download balance sheet report as PDF or Excel (.xlsx)",
            isTamil = isTamil,
            onSharePdf = {
                val file = buildPdf()
                file?.let {
                    PdfGeneratorHelper.sharePdf(context, it, "Balance Sheet Report - ${settings.businessName}")
                }
                showPdfDialog = false
            },
            onDownloadPdf = {
                val file = buildPdf()
                file?.let {
                    val displayName = "Balance_Sheet_${selectedTabMode.name}_${System.currentTimeMillis()}"
                    PdfGeneratorHelper.downloadPdfToDownloads(context, it, displayName, isTamil)
                }
                showPdfDialog = false
            },
            onShareExcel = {
                buildExcel()?.let {
                    com.example.excel.ExcelGeneratorHelper.shareExcel(context, it, "Balance Sheet Report (.xlsx) - ${settings.businessName}")
                }
                showPdfDialog = false
            },
            onDownloadExcel = {
                buildExcel()?.let {
                    val displayName = "Balance_Sheet_${selectedTabMode.name}_${System.currentTimeMillis()}"
                    com.example.excel.ExcelGeneratorHelper.downloadExcelToDownloads(context, it, displayName, isTamil)
                }
                showPdfDialog = false
            },
            onDismiss = { showPdfDialog = false }
        )
    }
}

@Composable
private fun BalanceProjectionLine(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = Color(0xFF475569)
        )
        Text(
            text = value,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF0F172A)
        )
    }
}
