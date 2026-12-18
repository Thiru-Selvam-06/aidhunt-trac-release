package com.example.ui.screens.account

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.ProfitShareAllocation
import com.example.data.firebase.WorkspaceMember
import com.example.ui.components.PdfOptionsDialog
import com.example.ui.components.ReportDateFilterControl
import com.example.ui.components.formatDate
import com.example.ui.components.formatDateTime
import com.example.ui.components.formatInr
import com.example.ui.util.AdvanceCashRepaymentResult
import com.example.ui.util.FinancialFeatureAvailability
import com.example.ui.util.PartnerAccountEngine
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.SignedPartnerAccount

@Composable
fun MyAccountScreen(
    settings: AppSettingsEntity,
    currentUid: String,
    currentRole: String,
    authenticatedUserName: String,
    jobs: List<JobEntryEntity>,
    payments: List<PaymentEntity>,
    expenses: List<ExpenseEntity>,
    withdrawals: List<WithdrawalEntity>,
    workspaceMembers: List<WorkspaceMember>,
    partners: List<PartnerEntity>,
    profitShareAllocations: Map<String, Int>,
    profitShareAllocationDetails: Map<String, ProfitShareAllocation>,
    cashBalanceState: CashBalanceState,
    baseCalculatedCash: Double,
    onOpenWithdrawalsTakeAmount: () -> Unit = {},
    onExportMyAccountPdf: ((MyAccountSnapshot) -> java.io.File?)? = null,
    onExportMyAccountExcel: ((MyAccountSnapshot) -> java.io.File?)? = null,
    onExportMyActivityPdf: ((MyAccountSnapshot) -> java.io.File?)? = null,
    onExportMyActivityExcel: ((MyAccountSnapshot) -> java.io.File?)? = null
) {
    val context = LocalContext.current
    val isTamil = settings.language.equals("TA", ignoreCase = true)
    var selectedSection by remember { mutableStateOf(MyAccountSection.SUMMARY) }
    var dateFilter by remember(settings.workspaceId, currentUid) { mutableStateOf(ReportDateFilter()) }
    var categoryFilter by remember(settings.workspaceId, currentUid) { mutableStateOf(MyActivityCategory.ALL) }
    var showReturnAdvanceDialog by remember { mutableStateOf(false) }
    var exportDialogMode by remember { mutableStateOf<String?>(null) } // "STATEMENT" or "ACTIVITY"

    val snapshot = remember(
        settings, currentUid, currentRole, authenticatedUserName,
        jobs, payments, expenses, withdrawals, workspaceMembers, partners,
        profitShareAllocations, profitShareAllocationDetails, cashBalanceState,
        baseCalculatedCash, dateFilter, categoryFilter
    ) {
        MyAccountProjectionEngine.project(
            workspaceId = settings.workspaceId,
            businessName = settings.businessName,
            currency = settings.currency,
            currentUid = currentUid,
            currentRole = currentRole,
            authenticatedUserName = authenticatedUserName,
            jobs = jobs,
            payments = payments,
            expenses = expenses,
            withdrawals = withdrawals,
            workspaceMembers = workspaceMembers,
            partners = partners,
            profitShareAllocations = profitShareAllocations,
            profitShareAllocationDetails = profitShareAllocationDetails,
            cashBalanceState = cashBalanceState,
            baseCalculatedCash = baseCalculatedCash,
            dateFilter = dateFilter,
            categoryFilter = categoryFilter
        )
    }

    val availableSections = remember(snapshot.isAuthorizedPartner) {
        if (snapshot.isAuthorizedPartner) {
            MyAccountSection.entries
        } else {
            listOf(
                MyAccountSection.SUMMARY,
                MyAccountSection.MY_WORK,
                MyAccountSection.MY_COLLECTIONS,
                MyAccountSection.MY_EXPENSES,
                MyAccountSection.MY_ACTIVITIES
            )
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF6F8F7))
            .testTag("my_account_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Profile Identity Header Card
        item(key = "my_account_header") {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF072D18)),
                modifier = Modifier.fillMaxWidth().testTag("my_account_header_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFF1D5A37),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = snapshot.actorName.take(1).uppercase(),
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = snapshot.actorName,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${snapshot.displayRole(isTamil)} · ${snapshot.businessName.ifBlank { "AIDHUNT TRAC" }}",
                                fontSize = 12.5.sp,
                                color = Color(0xFFD1FAE5),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    snapshot.signedAccount?.let { acc ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF14532D)
                        ) {
                            Text(
                                text = acc.shareBadgeLabel(isTamil),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFDCFCE7),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (!snapshot.isAuthorizedPartner) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0x33FFFFFF),
                            modifier = Modifier.testTag("my_account_operator_notice")
                        ) {
                            Text(
                                text = if (isTamil)
                                    "இயக்குநர் கணக்கு: உங்கள் வேலை, வசூல் மற்றும் செயல்பாடுகள் மட்டுமே இங்கு காட்டப்படும்."
                                else
                                    "Operator Profile: Shows your work, collections, and activities. Business cash and partner profit shares are restricted to Partners.",
                                fontSize = 11.5.sp,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        // 2. Section Switcher Chips
        item(key = "my_account_section_tabs") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                availableSections.forEach { sec ->
                    FilterChip(
                        selected = selectedSection == sec,
                        onClick = { selectedSection = sec },
                        label = { Text(sec.label(isTamil), fontSize = 12.sp) },
                        modifier = Modifier.testTag("my_account_tab_${sec.name.lowercase()}")
                    )
                }
            }
        }

        // 3. Active Section Content
        when (selectedSection) {
            MyAccountSection.SUMMARY -> {
                if (snapshot.isAuthorizedPartner && snapshot.signedAccount != null) {
                    val acc = snapshot.signedAccount
                    item(key = "partner_financial_summary") {
                        MyAccountFinancialSummaryCard(
                            account = acc,
                            cashProjection = snapshot.cashProjection,
                            currency = snapshot.currency,
                            isTamil = isTamil
                        )
                    }

                    // Quick Actions Card
                    item(key = "partner_quick_actions") {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = if (isTamil) "விரைவுச் செயல்கள்" else "Quick Actions",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F172A)
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = onOpenWithdrawalsTakeAmount,
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF072D18)),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f).testTag("btn_my_account_take_amount")
                                    ) {
                                        Text(
                                            text = if (isTamil) "பணம் எடு" else "Take Amount",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            textAlign = TextAlign.Center,
                                            maxLines = 2,
                                            lineHeight = 15.sp
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { showReturnAdvanceDialog = true },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f).testTag("btn_my_account_return_amount")
                                    ) {
                                        Text(
                                            text = if (isTamil) "பணம் திருப்பு" else "Return Amount",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF072D18),
                                            textAlign = TextAlign.Center,
                                            maxLines = 2,
                                            lineHeight = 15.sp
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { exportDialogMode = "STATEMENT" },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f).testTag("btn_export_my_account_statement")
                                    ) {
                                        Text(
                                            text = if (isTamil) "கணக்கு அறிக்கை" else "Account Statement",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF072D18),
                                            textAlign = TextAlign.Center,
                                            maxLines = 2,
                                            lineHeight = 14.sp
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { exportDialogMode = "ACTIVITY" },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f).testTag("btn_export_my_activity_report")
                                    ) {
                                        Text(
                                            text = if (isTamil) "செயல்பாடு அறிக்கை" else "Activity Report",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF072D18),
                                            textAlign = TextAlign.Center,
                                            maxLines = 2,
                                            lineHeight = 14.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Operational Work & Collections Summary Card (shown for both Partners and Operators)
                item(key = "my_work_overview_card") {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (isTamil) "என் வேலை & வசூல் சுருக்கம்" else "My Work & Collections Overview",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A)
                            )
                            SummaryMetricRow(
                                label = if (isTamil) "நான் பதிவு செய்த வேலைகள்" else "Jobs Entered By Me",
                                value = "${snapshot.workSummary.entriesCreatedByMe.size}"
                            )
                            SummaryMetricRow(
                                label = if (isTamil) "எனக்கு / இயக்குநராக வேலைகள்" else "Jobs Operated / Attributed To Me",
                                value = "${snapshot.workSummary.entriesForMeAsOperator.size}"
                            )
                            SummaryMetricRow(
                                label = if (isTamil) "மொத்த தனிப்பட்ட வேலைகள் (இரட்டிப்பு இன்றி)" else "Total Unique My Jobs (No Double Count)",
                                value = "${snapshot.workSummary.uniqueJobs.size} · ${formatInr(snapshot.workSummary.totalUniqueBilled, snapshot.currency)}",
                                boldValue = true
                            )
                            HorizontalDivider(color = Color(0xFFF1F5F9))
                            SummaryMetricRow(
                                label = if (isTamil) "நான் வசூலித்த தொகை" else "Collected By Me (${snapshot.collectionsSummary.paymentsCollectedByMe.size})",
                                value = formatInr(snapshot.collectionsSummary.totalCollected, snapshot.currency),
                                valueColor = Color(0xFF15803D),
                                boldValue = true
                            )
                            SummaryMetricRow(
                                label = if (isTamil) "நான் நேரடியாகச் செலுத்திய செலவுகள்" else "Personal Expenses Paid By Me",
                                value = formatInr(snapshot.expensesSummary.totalPersonallyPaid, snapshot.currency)
                            )
                            SummaryMetricRow(
                                label = if (isTamil) "வணிக ரொக்கத்தில் நான் பதிந்த செலவுகள்" else "Business-Paid Expenses Recorded",
                                value = formatInr(snapshot.expensesSummary.totalBusinessPaid, snapshot.currency)
                            )
                        }
                    }
                }
            }

            MyAccountSection.MY_WORK -> {
                if (snapshot.workSummary.uniqueJobs.isEmpty()) {
                    item { EmptyMyAccountCard(if (isTamil) "உங்கள் வேலைப் பதிவுகள் எதுவும் இல்லை" else "No work entries attributed to your account yet.") }
                } else {
                    items(snapshot.workSummary.uniqueJobs, key = { "my_job_${it.id}" }) { job ->
                        val isCreator = job.createdByUid == snapshot.actorUid
                        val isOp = job.entryForUid == snapshot.actorUid || (job.entryForUid.isBlank() && job.financialAttributionUid == snapshot.actorUid)
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(job.customerName.ifBlank { "Customer" }, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color(0xFF0F172A))
                                    Text(formatInr(job.totalAmount, snapshot.currency), fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color(0xFF072D18))
                                }
                                Text("${job.workType} · ${job.tractorLabel} · ${formatDate(job.startTimeMillis.takeIf { it > 0L } ?: job.createdAt)}", fontSize = 12.sp, color = Color(0xFF475569))
                                Text(
                                    text = when {
                                        isCreator && isOp -> if (isTamil) "பதிவு & இயக்கம் இரண்டும் நீங்கள்" else "Entered By Me & Operated By Me"
                                        isCreator -> if (isTamil) "நீங்கள் பதிவு செய்தது" else "Entry By Me"
                                        else -> if (isTamil) "உங்களுக்காக இயக்கப்பட்டது" else "Entry For Operator (Me)"
                                    },
                                    fontSize = 11.5.sp,
                                    color = Color(0xFF15803D),
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            MyAccountSection.MY_COLLECTIONS -> {
                if (snapshot.collectionsSummary.paymentsCollectedByMe.isEmpty()) {
                    item { EmptyMyAccountCard(if (isTamil) "நீங்கள் வசூலித்த பதிவுகள் எதுவும் இல்லை" else "No collections recorded by you yet.") }
                } else {
                    items(snapshot.collectionsSummary.paymentsCollectedByMe, key = { "my_pay_${it.id}" }) { p ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(p.customerName.ifBlank { "Customer" }, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("${p.paymentMethod} · ${formatDate(p.collectedAt.takeIf { it > 0L } ?: p.createdAt)}", fontSize = 12.sp, color = Color(0xFF475569))
                                }
                                Text(formatInr(p.amount, snapshot.currency), fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = Color(0xFF15803D))
                            }
                        }
                    }
                }
            }

            MyAccountSection.MY_EXPENSES -> {
                val combined = (snapshot.expensesSummary.personallyPaidByMe + snapshot.expensesSummary.businessPaidByMe)
                    .distinctBy { it.id }
                    .sortedByDescending { it.dateTimestamp.takeIf { ts -> ts > 0L } ?: it.createdAt }
                if (combined.isEmpty()) {
                    item { EmptyMyAccountCard(if (isTamil) "நீங்கள் பதிந்த செலவுகள் எதுவும் இல்லை" else "No expenses recorded under your account.") }
                } else {
                    items(combined, key = { "my_exp_${it.id}" }) { e ->
                        val isPersonal = e.paidBy.equals("I Paid", ignoreCase = true)
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(e.expenseType, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(
                                        text = (if (isPersonal) (if (isTamil) "நான் நேரடியாகச் செலுத்தியது" else "Personal (To Receive)")
                                        else (if (isTamil) "வணிக ரொக்கச் செலவு" else "Business Paid")) +
                                            " · ${formatDate(e.dateTimestamp.takeIf { it > 0L } ?: e.createdAt)}",
                                        fontSize = 12.sp,
                                        color = if (isPersonal) Color(0xFF1D4ED8) else Color(0xFF475569)
                                    )
                                }
                                Text(formatInr(e.amount, snapshot.currency), fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color(0xFFDC2626))
                            }
                        }
                    }
                }
            }

            MyAccountSection.MY_WITHDRAWALS -> {
                if (snapshot.withdrawalsSummary.receivedByMe.isEmpty()) {
                    item { EmptyMyAccountCard(if (isTamil) "எடுப்புப் பதிவுகள் எதுவும் இல்லை" else "No withdrawals recorded for your account.") }
                } else {
                    items(snapshot.withdrawalsSummary.receivedByMe, key = { "my_w_${it.id}" }) { w ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(w.category, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(formatDate(w.timestamp.takeIf { it > 0L } ?: w.createdAt), fontSize = 12.sp, color = Color(0xFF475569))
                                    if (w.note.isNotBlank()) Text(w.note, fontSize = 11.5.sp, color = Color(0xFF64748B))
                                }
                                Text(formatInr(w.amount, snapshot.currency), fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color(0xFF0F172A))
                            }
                        }
                    }
                }
            }

            MyAccountSection.MY_ADVANCES -> {
                val acc = snapshot.signedAccount
                item(key = "my_advances_status") {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = if (isTamil) "என் முன்பணம் & வரலாற்று சரிபார்ப்பு" else "My Advances & Historical Review",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A)
                            )
                            SummaryMetricRow(
                                label = if (isTamil) "உறுதிப்படுத்தப்பட்ட முன்பணம்" else "Confirmed Advance Issued",
                                value = formatInr(acc?.confirmedAdvanceIssued ?: 0.0, snapshot.currency)
                            )
                            SummaryMetricRow(
                                label = if (isTamil) "ரொக்கமாக திருப்பிச் செலுத்தியது" else "Cash Repaid",
                                value = formatInr(acc?.advanceCashRepaid ?: 0.0, snapshot.currency),
                                valueColor = Color(0xFF15803D)
                            )
                            SummaryMetricRow(
                                label = if (isTamil) "லாபப் பங்கில் ஈடுசெய்தது" else "Recovered From Profit",
                                value = formatInr(acc?.advanceProfitRecovered ?: 0.0, snapshot.currency)
                            )
                            SummaryMetricRow(
                                label = if (isTamil) "தற்போதைய முன்பண பாக்கி" else "Current Advance Balance",
                                value = formatInr(acc?.confirmedAdvanceOutstanding ?: 0.0, snapshot.currency),
                                valueColor = if ((acc?.confirmedAdvanceOutstanding ?: 0.0) > 0.0) Color(0xFFDC2626) else Color(0xFF15803D),
                                boldValue = true
                            )
                            if (acc?.hasHistoricalExcess == true) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0xFFFEF3C7),
                                    border = BorderStroke(1.dp, Color(0xFFFCD34D)),
                                    modifier = Modifier.fillMaxWidth().testTag("my_account_historical_excess_banner")
                                ) {
                                    Text(
                                        text = if (isTamil)
                                            "வரலாற்று வேறுபாடு (சரிபார்ப்பு தேவை): ${formatInr(acc.historicalExcessRequiringReview, snapshot.currency)}. இது தானாக முன்பணமாக மாற்றப்படவில்லை."
                                        else
                                            "Historical Difference Requiring Review: ${formatInr(acc.historicalExcessRequiringReview, snapshot.currency)}. Past excess withdrawals are kept separate and never auto-converted into a confirmed advance.",
                                        fontSize = 12.sp,
                                        color = Color(0xFF92400E),
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                            if (!FinancialFeatureAvailability.partnerAdvanceEnabled) {
                                Text(
                                    text = FinancialFeatureAvailability.partnerAdvanceGateNotice(isTamil),
                                    fontSize = 11.5.sp,
                                    color = Color(0xFF64748B)
                                )
                            }
                        }
                    }
                }
            }

            MyAccountSection.MY_ACTIVITIES -> {
                item(key = "my_activities_filters") {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReportDateFilterControl(
                                filter = dateFilter,
                                isTamil = isTamil,
                                onChange = { dateFilter = it },
                                hasUndated = false
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                MyActivityCategory.entries.forEach { cat ->
                                    FilterChip(
                                        selected = categoryFilter == cat,
                                        onClick = { categoryFilter = cat },
                                        label = { Text(cat.label(isTamil), fontSize = 11.sp) }
                                    )
                                }
                            }
                        }
                    }
                }

                if (snapshot.activities.isEmpty()) {
                    item { EmptyMyAccountCard(if (isTamil) "தேர்ந்தெடுத்த காலத்தில் செயல்பாடுகள் எதுவும் இல்லை" else "No activities found for the selected filter.") }
                } else {
                    items(snapshot.activities, key = { it.id }) { act ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(act.title(isTamil), fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = Color(0xFF0F172A))
                                    Text(act.subtitle(isTamil), fontSize = 12.sp, color = Color(0xFF475569))
                                    Text(
                                        text = buildString {
                                            append(formatDateTime(act.timestampMillis))
                                            act.shortRef?.let { append(" · $it") }
                                        },
                                        fontSize = 11.sp,
                                        color = Color(0xFF64748B)
                                    )
                                }
                                act.amount?.let { amt ->
                                    Text(
                                        text = formatInr(amt, snapshot.currency),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = if (act.isInflow == true) Color(0xFF15803D) else Color(0xFF0F172A)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Return Amount (Advance Cash Repayment) Dialog
    if (showReturnAdvanceDialog && snapshot.signedAccount != null) {
        ReturnAdvanceDialog(
            account = snapshot.signedAccount,
            currency = snapshot.currency,
            isTamil = isTamil,
            onDismiss = { showReturnAdvanceDialog = false }
        )
    }

    // PDF / Excel Export Dialog for My Account Statement & My Activity Report
    exportDialogMode?.let { mode ->
        val isStatement = mode == "STATEMENT"
        PdfOptionsDialog(
            title = if (isStatement) {
                if (isTamil) "எனது கணக்கு அறிக்கை (PDF / Excel)" else "My Account Statement (PDF / Excel)"
            } else {
                if (isTamil) "எனது செயல்பாட்டு அறிக்கை (PDF / Excel)" else "My Activity Report (PDF / Excel)"
            },
            subtitle = if (isStatement) {
                if (isTamil) "உங்கள் லாபப் பங்கு, செலவு திரும்பப் பெறுதல் மற்றும் எடுப்பு விவரங்களைப் பகிரவும்"
                else "Export your individual Partner financial statement as PDF or Excel (.xlsx)"
            } else {
                if (isTamil) "உங்கள் வேலை, வசூல் மற்றும் செயல்பாட்டு வரலாற்றை ஏற்றுமதி செய்யவும்"
                else "Export your chronological activity report as PDF or Excel (.xlsx)"
            },
            isTamil = isTamil,
            onSharePdf = {
                val file = if (isStatement) onExportMyAccountPdf?.invoke(snapshot) else onExportMyActivityPdf?.invoke(snapshot)
                file?.let {
                    com.example.pdf.PdfGeneratorHelper.sharePdf(
                        context, it,
                        if (isStatement) "My Account Statement" else "My Activity Report"
                    )
                }
                exportDialogMode = null
            },
            onDownloadPdf = {
                val file = if (isStatement) onExportMyAccountPdf?.invoke(snapshot) else onExportMyActivityPdf?.invoke(snapshot)
                file?.let {
                    val name = (if (isStatement) "My_Account_Statement_" else "My_Activity_Report_") + System.currentTimeMillis()
                    com.example.pdf.PdfGeneratorHelper.downloadPdfToDownloads(context, it, name, isTamil)
                }
                exportDialogMode = null
            },
            onShareExcel = {
                val file = if (isStatement) onExportMyAccountExcel?.invoke(snapshot) else onExportMyActivityExcel?.invoke(snapshot)
                file?.let {
                    com.example.excel.ExcelGeneratorHelper.shareExcel(
                        context, it,
                        if (isStatement) "My Account Statement (.xlsx)" else "My Activity Report (.xlsx)"
                    )
                }
                exportDialogMode = null
            },
            onDownloadExcel = {
                val file = if (isStatement) onExportMyAccountExcel?.invoke(snapshot) else onExportMyActivityExcel?.invoke(snapshot)
                file?.let {
                    val name = (if (isStatement) "My_Account_Statement_" else "My_Activity_Report_") + System.currentTimeMillis()
                    com.example.excel.ExcelGeneratorHelper.downloadExcelToDownloads(context, it, name, isTamil)
                }
                exportDialogMode = null
            },
            onDismiss = { exportDialogMode = null }
        )
    }
}

@Composable
private fun MyAccountFinancialSummaryCard(
    account: SignedPartnerAccount,
    cashProjection: com.example.ui.util.AuthoritativeCashProjection?,
    currency: String,
    isTamil: Boolean
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        modifier = Modifier.fillMaxWidth().testTag("my_account_financial_summary")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (isTamil) "நிதி சுருக்கம் (அனைத்து காலம்)" else "Financial Summary (All Time)",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF0F172A)
            )
            SummaryMetricRow(
                label = if (isTamil) "ஈட்டிய லாபப் பங்கு" else "Earned Profit Share",
                value = formatInr(account.totalEarnedProfit, currency)
            )
            SummaryMetricRow(
                label = if (isTamil) "எடுத்த லாபப் பங்கு" else "Profit Taken",
                value = formatInr(account.profitTaken, currency)
            )
            SummaryMetricRow(
                label = if (isTamil) "மீதமுள்ள லாபப் பங்கு" else "Remaining Profit Share",
                value = formatInr(account.signedRemainingProfit, currency),
                valueColor = if (account.signedRemainingProfit < 0.0) Color(0xFFDC2626) else Color(0xFF15803D),
                boldValue = true
            )
            HorizontalDivider(color = Color(0xFFF1F5F9))
            SummaryMetricRow(
                label = if (isTamil) "நேரடிச் செலவு திரும்பப் பெற வேண்டியது" else "Personal Expenses to Receive",
                value = formatInr(account.reimbursementRemaining, currency),
                valueColor = Color(0xFF1D4ED8)
            )
            if (account.hasConfirmedAdvance) {
                SummaryMetricRow(
                    label = if (isTamil) "உறுதிப்படுத்தப்பட்ட முன்பண பாக்கி" else "Confirmed Advance Balance",
                    value = "-${formatInr(account.confirmedAdvanceOutstanding, currency)}",
                    valueColor = Color(0xFFDC2626),
                    boldValue = true
                )
            }
            if (account.hasHistoricalExcess) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFFFEF3C7),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isTamil)
                            "வரலாற்று வேறுபாடு (சரிபார்ப்பு தேவை): ${formatInr(account.historicalExcessRequiringReview, currency)}"
                        else
                            "Historical Difference Requiring Review: ${formatInr(account.historicalExcessRequiringReview, currency)}",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF92400E),
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
            HorizontalDivider(color = Color(0xFFF1F5F9))
            SummaryMetricRow(
                label = if (isTamil) "இப்போது எடுக்கக்கூடிய தொகை" else "Available to Take Now",
                value = formatInr(account.availableToTakeFromSharedCashNow, currency),
                valueColor = Color(0xFF072D18),
                boldValue = true
            )
            if (cashProjection != null) {
                SummaryMetricRow(
                    label = if (isTamil) "வணிக கையிருப்பு ரொக்கம்" else "Shared Business Cash Available",
                    value = formatInr(cashProjection.authoritativeAvailableCash, currency)
                )
            }
            if (account.sharedCashShortage > 0.005) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFFFFF7ED),
                    border = BorderStroke(1.dp, Color(0xFFFED7AA)),
                    modifier = Modifier.fillMaxWidth().testTag("my_account_cash_shortage_notice")
                ) {
                    Text(
                        text = if (isTamil)
                            "உங்கள் பங்கு ${formatInr(account.availableFromOwnEntitlement, currency)} உள்ளது, ஆனால் வணிக கையிருப்பில் தற்போது ${formatInr(account.availableToTakeFromSharedCashNow, currency)} மட்டுமே உள்ளது."
                        else
                            "Your balance is ${formatInr(account.availableFromOwnEntitlement, currency)}, but only ${formatInr(account.availableToTakeFromSharedCashNow, currency)} shared cash is currently available.",
                        fontSize = 11.5.sp,
                        color = Color(0xFF9A3412),
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ReturnAdvanceDialog(
    account: SignedPartnerAccount,
    currency: String,
    isTamil: Boolean,
    onDismiss: () -> Unit
) {
    var amountText by remember { mutableStateOf("") }
    val parsedAmount = amountText.toDoubleOrNull() ?: 0.0
    val plan = remember(account, parsedAmount) {
        PartnerAccountEngine.calculateCashRepaymentPlan(account, parsedAmount, currency)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        containerColor = Color.White,
        title = {
            Text(
                text = if (isTamil) "முன்பணம் திருப்பிச் செலுத்து" else "Return Amount (Advance Repayment)",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (isTamil)
                        "உறுதிப்படுத்தப்பட்ட முன்பண பாக்கி: ${formatInr(account.confirmedAdvanceOutstanding, currency)}"
                    else
                        "Confirmed Advance Balance: ${formatInr(account.confirmedAdvanceOutstanding, currency)}",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF0F172A)
                )
                Text(
                    text = if (isTamil)
                        "திருப்பிச் செலுத்தும் தொகை வணிக ரொக்கத்தை அதிகரிக்கும்; இது வணிக வருமானம் அல்லது லாபமாக கணக்கிடப்படாது."
                    else
                        "Returning cash increases shared business cash and reduces your advance balance. It is never counted as revenue or profit.",
                    fontSize = 12.sp,
                    color = Color(0xFF475569)
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text(if (isTamil) "திருப்பிச் செலுத்தும் தொகை" else "Amount to return") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("return_advance_amount_input")
                )
                if (amountText.isNotBlank()) {
                    when (plan) {
                        is AdvanceCashRepaymentResult.Allowed -> {
                            Text(
                                text = if (isTamil)
                                    "மீதமுள்ள முன்பண பாக்கி: ${formatInr(plan.advanceOutstandingAfter, currency)}"
                                else
                                    "Remaining advance after return: ${formatInr(plan.advanceOutstandingAfter, currency)}",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF15803D)
                            )
                        }
                        is AdvanceCashRepaymentResult.Blocked -> {
                            Text(
                                text = plan.message(isTamil),
                                fontSize = 12.sp,
                                color = Color(0xFFDC2626)
                            )
                        }
                    }
                }
                if (!FinancialFeatureAvailability.partnerAdvanceEnabled) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFFFEF3C7),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = FinancialFeatureAvailability.partnerAdvanceGateNotice(isTamil),
                            fontSize = 11.5.sp,
                            color = Color(0xFF92400E),
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isTamil) "மூடு" else "Close")
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                enabled = FinancialFeatureAvailability.partnerAdvanceEnabled && plan is AdvanceCashRepaymentResult.Allowed,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF072D18))
            ) {
                Text(if (isTamil) "சேமி" else "Record Return", color = Color.White)
            }
        }
    )
}

@Composable
private fun SummaryMetricRow(
    label: String,
    value: String,
    valueColor: Color = Color(0xFF0F172A),
    boldValue: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            color = Color(0xFF475569),
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            fontSize = 13.5.sp,
            fontWeight = if (boldValue) FontWeight.Bold else FontWeight.SemiBold,
            color = valueColor
        )
    }
}

@Composable
private fun EmptyMyAccountCard(message: String) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            fontSize = 13.sp,
            color = Color(0xFF64748B),
            modifier = Modifier.padding(20.dp)
        )
    }
}
