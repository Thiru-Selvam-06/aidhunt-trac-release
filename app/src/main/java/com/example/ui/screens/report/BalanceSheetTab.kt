package com.example.ui.screens.report

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.entity.*
import com.example.data.firebase.WorkspaceMember
import com.example.data.reporting.BalanceSheetPeriodBucket
import com.example.data.reporting.ReportPeriodMode
import com.example.data.reporting.ReportingProjectionEngine
import com.example.data.reporting.ReportingSnapshotInput
import com.example.pdf.BalanceSheetRow
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.components.PdfOptionsDialog
import com.example.ui.components.ViewBalanceDetailsCard
import com.example.ui.components.formatInr
import com.example.ui.util.*
import kotlin.math.abs

enum class BalanceSheetTabMode(val labelEn: String, val labelTa: String) {
    DAILY("Daily", "தினசரி"),
    MONTHLY("Monthly", "மாதாந்திர"),
    YEARLY("Yearly", "வருடாந்திர")
}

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

    var selectedTabMode by remember(settings.workspaceId) { mutableStateOf(BalanceSheetTabMode.DAILY) }
    var showPdfDialog by remember { mutableStateOf(false) }

    // Manual expansion states only; never auto-expand any breakdown card by default.
    // Preserved across ordinary recompositions and sync refreshes; cleared on workspace/scope/mode switch.
    val expandedCards = remember(settings.workspaceId, initialScope) { mutableStateMapOf<String, Boolean>() }

    val balanceInput = remember(
        settings, jobs, payments, customers, expenses, withdrawals,
        partners, workspaceMembers, cashBalanceState, pendingActions,
        externalLoans, externalLoanRepayments, settlementRepayments, reservedCash, isTamil
    ) {
        ReportingSnapshotInput(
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
        BalanceSheetTabMode.DAILY -> ReportPeriodMode.TODAY
        BalanceSheetTabMode.MONTHLY -> ReportPeriodMode.MONTH_YEAR
        BalanceSheetTabMode.YEARLY -> ReportPeriodMode.YEARLY
    }

    val balanceSnapshot = remember(balanceInput, groupingMode) {
        ReportingProjectionEngine.projectBalanceSheet(
            input = balanceInput,
            groupingMode = groupingMode
        )
    }

    val prof = balanceSnapshot.profitability
    val disc = balanceSnapshot.disclosure
    val balanceBreakdown = remember(balanceSnapshot) {
        UnifiedCashProjection.breakdownFromBalanceSheet(balanceSnapshot)
    }
    val cashFreshness = remember(settings.workspaceId, cashBalanceState, disc) {
        UnifiedCashProjection.project(
            workspaceId = settings.workspaceId,
            baseCalculatedCash = 0.0,
            cashState = cashBalanceState,
            hasPendingLocalOperations = disc.pendingAndRejected.hasPending,
            hasRejectedOperations = disc.pendingAndRejected.needsReview
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF6F8F6))
            .testTag("screen_balance_sheet"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Controls Row: [Daily] [Monthly] [Yearly] on Left + [PDF / Excel] on Right
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(if (isTamil) 4.dp else 6.dp)
                ) {
                    BalanceSheetTabMode.entries.forEach { mode ->
                        val isSelected = selectedTabMode == mode
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isSelected) Color(0xFF0F5132) else Color(0xFFF1F5F9),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (selectedTabMode != mode) {
                                        selectedTabMode = mode
                                        expandedCards.clear()
                                    }
                                }
                                .testTag("tab_mode_${mode.name}")
                        ) {
                            Text(
                                text = if (isTamil) mode.labelTa else mode.labelEn,
                                fontSize = if (isTamil) 11.5.sp else 12.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) Color.White else Color(0xFF0F5132),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(
                                    horizontal = if (isTamil) 10.dp else 14.dp,
                                    vertical = 8.dp
                                )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                OutlinedButton(
                    onClick = { showPdfDialog = true },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White),
                    contentPadding = PaddingValues(horizontal = if (isTamil) 8.dp else 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("btn_export_balance_pdf")
                ) {
                    Icon(
                        imageVector = Icons.Default.PictureAsPdf,
                        contentDescription = if (isTamil) "PDF அல்லது Excel ஏற்றுமதி" else "Export PDF or Excel",
                        tint = Color(0xFFDC2626),
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "PDF / Excel",
                        fontSize = if (isTamil) 11.5.sp else 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF0F172A),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Section 1: Balance Summary (Amount Received, Total Expenses, Net Balance only)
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
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isTamil) "பெறப்பட்ட தொகை" else "Amount Received",
                                fontSize = 12.5.sp,
                                color = Color(0xFF64748B)
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = formatInr(prof.totalCollections, settings.currency),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F9D58)
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.End
                        ) {
                            Text(
                                text = if (isTamil) "மொத்த செலவுகள்" else "Total Expenses",
                                fontSize = 12.5.sp,
                                color = Color(0xFF64748B),
                                textAlign = TextAlign.End
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = formatInr(prof.totalOperatingExpensesNet, settings.currency),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFDC2626)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(color = Color(0xFFF1F5F9), thickness = 1.dp)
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
                            text = formatInr(prof.totalOperatingNet, settings.currency),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = netBalanceColor(prof.totalOperatingNet)
                        )
                    }
                }
            }
        }

        // Section 2: Available Business Balance + single collapsed View Balance Details + genuine warnings only
        item {
            val availableAmount = balanceBreakdown.calculatedAvailableCash
            val pendingCount = disc.pendingAndRejected.pendingPaymentCount +
                disc.pendingAndRejected.pendingExpenseCount +
                disc.pendingAndRejected.pendingWithdrawalCount +
                disc.pendingAndRejected.pendingJobCount +
                disc.pendingAndRejected.rejectedQueueOpCount +
                disc.pendingAndRejected.blockedQueueOpCount
            val syncWarning = cashFreshness.explanatoryNote(isTamil)
            val undated = disc.undated

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Color(0xFFBBF7D0)),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("balance_available_business_card")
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
                            text = if (isTamil) "கிடைக்கக்கூடிய வணிக இருப்பு" else "Available Business Balance",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0F5132),
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )
                        Text(
                            text = formatInr(availableAmount, settings.currency),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = netBalanceColor(availableAmount),
                            modifier = Modifier.testTag("balance_available_business_amount")
                        )
                    }

                    if (pendingCount > 0) {
                        Text(
                            text = if (isTamil) {
                                "$pendingCount ஒத்திசைக்கப்படாத / ஆய்வுப் பதிவுகள் சேமித்த அறிக்கை தொகைகளில் இருந்து விலக்கப்பட்டுள்ளன."
                            } else {
                                "$pendingCount pending or rejected operations excluded from saved report totals."
                            },
                            fontSize = 11.5.sp,
                            color = Color(0xFF92400E),
                            modifier = Modifier.testTag("balance_confirmed_pending_excluded")
                        )
                    }

                    if (syncWarning.isNotBlank()) {
                        Text(
                            text = syncWarning,
                            fontSize = 11.5.sp,
                            color = Color(0xFF92400E),
                            modifier = Modifier.testTag("balance_sync_notice")
                        )
                    }

                    if (undated.undatedLegacyReceiptsAmount != 0.0 ||
                        undated.undatedExplicitPaymentsAmount != 0.0 ||
                        undated.undatedExpensesAmount != 0.0
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.testTag("balance_undated_disclosure")
                        ) {
                            if (undated.undatedLegacyReceiptsAmount != 0.0) {
                                Text(
                                    text = (if (isTamil) "பழைய வசூல்கள் — தேதி உறுதிப்படுத்தப்படவில்லை: " else "Historical receipts — date unverified: ") +
                                        formatInr(undated.undatedLegacyReceiptsAmount, settings.currency),
                                    fontSize = 11.5.sp,
                                    color = Color(0xFF475569)
                                )
                            }
                            if (undated.undatedExplicitPaymentsAmount != 0.0) {
                                Text(
                                    text = (if (isTamil) "தேதி பதிவில்லாத வசூல்கள்: " else "Collections without a recorded date: ") +
                                        formatInr(undated.undatedExplicitPaymentsAmount, settings.currency),
                                    fontSize = 11.5.sp,
                                    color = Color(0xFF475569)
                                )
                            }
                            if (undated.undatedExpensesAmount != 0.0) {
                                Text(
                                    text = (if (isTamil) "தேதி பதிவில்லாத செலவுகள்: " else "Expenses without a recorded date: ") +
                                        formatInr(undated.undatedExpensesAmount, settings.currency),
                                    fontSize = 11.5.sp,
                                    color = Color(0xFF475569)
                                )
                            }
                            Text(
                                text = if (isTamil) "தேதியில்லாத தொகைகள் மொத்தத்தில் மட்டும் உள்ளன." else "Amounts without a date are included in the overall summary only.",
                                fontSize = 11.sp,
                                color = Color(0xFF64748B)
                            )
                        }
                    }

                    ViewBalanceDetailsCard(
                        breakdown = balanceBreakdown,
                        currency = settings.currency,
                        isTamil = isTamil,
                        startFromNetBalanceOnly = true
                    )
                }
            }
        }

        // Section 3: Daily, Monthly or Yearly Breakdown Header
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

        // Section 3 Cards: Collapsed by default, 2x2 grid (Work Billed, Amount Received, Expenses, Net Balance)
        if (balanceSnapshot.buckets.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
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
            items(balanceSnapshot.buckets, key = { "${selectedTabMode.name}:${it.key}" }) { bucket ->
                val stateKey = "${selectedTabMode.name}:${bucket.key}"
                val isExpanded = expandedCards[stateKey] ?: false
                BalanceSheetPeriodCard(
                    bucket = bucket,
                    currency = settings.currency,
                    isTamil = isTamil,
                    isExpanded = isExpanded,
                    onToggleExpand = { expandedCards[stateKey] = !isExpanded }
                )
            }
        }
    }

    if (showPdfDialog) {
        val pdfRows = balanceSnapshot.buckets.map { b ->
            BalanceSheetRow(
                periodLabel = b.title(isTamil),
                sales = b.totalCollected,
                expenses = b.totalOperatingExpensesNet,
                balance = b.totalOperatingNet,
                workBilled = b.workBilled
            )
        }
        val notices = balanceSnapshot.disclosure.notices(isTamil)

        fun buildPdf() = PdfGeneratorHelper.generateBalanceSheetPdf(
            context = context,
            settings = settings,
            totalSales = prof.totalCollections,
            totalExpenses = prof.totalOperatingExpensesNet,
            netBalance = prof.totalOperatingNet,
            periodSummary = pdfRows,
            syncNotices = notices,
            balanceSheetSnapshot = balanceSnapshot
        )

        fun buildExcel() = com.example.excel.ExcelGeneratorHelper.generateBalanceSheetExcel(
            context = context,
            settings = settings,
            totalSales = prof.totalCollections,
            totalExpenses = prof.totalOperatingExpensesNet,
            netBalance = prof.totalOperatingNet,
            periodSummary = pdfRows,
            syncNotices = notices,
            balanceSheetSnapshot = balanceSnapshot
        )

        PdfOptionsDialog(
            title = if (isTamil) "இருப்புநிலை அறிக்கை (PDF / Excel)" else "Balance Sheet Report (PDF / Excel)",
            subtitle = if (isTamil) "இருப்புநிலை அறிக்கையை PDF அல்லது Excel (.xlsx) ஆக பகிரவும் / பதிவிறக்கவும்" else "Share or download balance sheet report as PDF or Excel (.xlsx)",
            isTamil = isTamil,
            onSharePdf = {
                buildPdf()?.let {
                    PdfGeneratorHelper.sharePdf(context, it, "Balance Sheet Report - ${settings.businessName}")
                }
                showPdfDialog = false
            },
            onDownloadPdf = {
                buildPdf()?.let {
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
private fun BalanceSheetPeriodCard(
    bucket: BalanceSheetPeriodBucket,
    currency: String,
    isTamil: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp),
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onToggleExpand)
            .testTag("card_period_${bucket.key}")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Card Header: Calendar Icon + Date Heading + Expand/Collapse Control
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.CalendarToday,
                        contentDescription = null,
                        tint = Color(0xFF0F5132),
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = bucket.title(isTamil),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F172A),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Icon(
                    imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (isExpanded) {
                        if (isTamil) "சுருக்கு" else "Collapse"
                    } else {
                        if (isTamil) "விரி" else "Expand"
                    },
                    tint = Color(0xFF64748B),
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 2 x 2 Financial Indicators Grid (all visible when collapsed):
            // Top-Left: Work Billed | Top-Right: Amount Received
            // Bottom-Left: Expenses | Bottom-Right: Net Balance
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                BreakdownMetricCell(
                    label = if (isTamil) "வேலை வருமானம்" else "Work Billed",
                    value = formatInr(bucket.workBilled, currency),
                    valueColor = Color(0xFF0F5132),
                    alignEnd = false,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("metric_work_billed_${bucket.key}")
                )
                BreakdownMetricCell(
                    label = if (isTamil) "பெறப்பட்ட தொகை" else "Amount Received",
                    value = formatInr(bucket.totalCollected, currency),
                    valueColor = Color(0xFF0F9D58),
                    alignEnd = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("metric_amount_received_${bucket.key}")
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                BreakdownMetricCell(
                    label = if (isTamil) "செலவுகள்" else "Expenses",
                    value = formatInr(bucket.totalOperatingExpensesNet, currency),
                    valueColor = Color(0xFFDC2626),
                    alignEnd = false,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("metric_expenses_${bucket.key}")
                )
                BreakdownMetricCell(
                    label = if (isTamil) "நிகர இருப்பு" else "Net Balance",
                    value = formatInr(bucket.totalOperatingNet, currency),
                    valueColor = netBalanceColor(bucket.totalOperatingNet),
                    alignEnd = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("metric_net_balance_${bucket.key}")
                )
            }

            if (isExpanded) {
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = Color(0xFFF1F5F9), thickness = 1.dp)
                Spacer(modifier = Modifier.height(10.dp))

                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.testTag("expanded_details_${bucket.key}")
                ) {
                    if (bucket.workRows.isEmpty() && bucket.collectionRows.isEmpty() && bucket.expenseRows.isEmpty()) {
                        Text(
                            text = if (isTamil) "இந்த காலகட்டத்தில் பதிவுகள் எதுவும் இல்லை" else "No work, collections, or expenses recorded",
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8),
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    } else {
                        if (bucket.workRows.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = if (isTamil) "வேலைப் பதிவுகள்:" else "Work Records:",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F5132)
                                )
                                bucket.workRows.forEach { work ->
                                    val workDate = reportDate(work.workTimestamp, isTamil)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        val statusLabel = when {
                                            work.currentPendingOnJob <= 0.0 -> if (isTamil) "பெறப்பட்டது" else "Paid"
                                            work.currentPaidOnJob > 0.0 -> if (isTamil) "பாக்கி: ${formatInr(work.currentPendingOnJob, currency)}" else "Due: ${formatInr(work.currentPendingOnJob, currency)}"
                                            else -> if (isTamil) "பெறப்படாதது" else "Unpaid"
                                        }
                                        Text(
                                            text = "• ${work.customerName} · ${work.workType} ($workDate · $statusLabel)",
                                            fontSize = 12.5.sp,
                                            color = Color(0xFF334155),
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 8.dp)
                                        )
                                        Text(
                                            text = formatInr(work.totalBilled, currency),
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF0F5132)
                                        )
                                    }
                                }
                            }
                        }

                        if (bucket.collectionRows.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = if (isTamil) "வசூல்கள்:" else "Collections:",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F5132)
                                )
                                bucket.collectionRows.forEach { receipt ->
                                    val collectionDate = reportDate(receipt.collectedAt, isTamil)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Text(
                                            text = "• ${receipt.customerName} · ${receipt.paymentMethod} ($collectionDate)",
                                            fontSize = 12.5.sp,
                                            color = Color(0xFF334155),
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 8.dp)
                                        )
                                        Text(
                                            text = "+${formatInr(receipt.amount, currency)}",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF0F9D58)
                                        )
                                    }
                                }
                            }
                        }

                        if (bucket.expenseRows.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = if (isTamil) "செலவுகள்:" else "Expenses:",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F5132)
                                )
                                bucket.expenseRows.forEach { exp ->
                                    val desc = exp.description.ifBlank { exp.expenseType }
                                    val refund = exp.amount < 0.0
                                    val typeLabel = if (refund) {
                                        if (isTamil) "திருப்பிய தொகை" else "Refund"
                                    } else {
                                        exp.expenseType
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Text(
                                            text = "• $desc ($typeLabel)",
                                            fontSize = 12.5.sp,
                                            color = Color(0xFF334155),
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 8.dp)
                                        )
                                        Text(
                                            text = (if (refund) "+" else "−") + formatInr(abs(exp.amount), currency),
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

@Composable
private fun BreakdownMetricCell(
    label: String,
    value: String,
    valueColor: Color,
    alignEnd: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            lineHeight = 14.sp,
            color = Color(0xFF64748B),
            textAlign = if (alignEnd) TextAlign.End else TextAlign.Start,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            textAlign = if (alignEnd) TextAlign.End else TextAlign.Start,
            maxLines = 1
        )
    }
}

private fun netBalanceColor(amount: Double): Color = when {
    amount > 0.004 -> Color(0xFF0F9D58)
    amount < -0.004 -> Color(0xFFDC2626)
    else -> Color(0xFF475569)
}
