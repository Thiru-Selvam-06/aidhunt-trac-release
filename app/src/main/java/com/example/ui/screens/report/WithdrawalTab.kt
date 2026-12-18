package com.example.ui.screens.report

import com.example.ui.components.ReportDateFilterControl
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.ReportPeriod
import com.example.ui.util.reportDate
import com.example.ui.util.reportDateMatches
import com.example.ui.util.FinancialFeatureAvailability

import android.app.DatePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.view.WindowManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.WorkspaceMember
import com.example.data.firebase.ProfitShareAllocation
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.ui.util.FinancialCalculationEngine
import com.example.ui.util.PartnerShareInvestmentStatus
import java.util.Calendar
import java.util.Locale

val WithdrawalCategories = listOf(
    "Withdrawal",
    "Investment"
)

data class ProfitShareParticipant(
    val uid: String,
    val displayName: String,
    val role: String,
    val isOwner: Boolean
)

fun getEligibleProfitShareParticipants(
    workspaceMembers: List<WorkspaceMember>,
    partners: List<PartnerEntity>,
    settings: AppSettingsEntity,
    isTamil: Boolean,
    hasBusinessPartnership: Boolean = com.example.ui.util.hasBusinessPartnershipHistory(settings.workspaceId, workspaceMembers)
): List<ProfitShareParticipant> {
    return workspaceMembers.filter { it.workspaceId == settings.workspaceId && it.uid.isNotBlank() && it.status.equals("active", true) &&
        com.example.data.auth.RoleUtils.normalizeRole(it.role) in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER)
    }.distinctBy { it.uid }.map { member ->
        val owner = com.example.data.auth.RoleUtils.isOwner(member.role)
        ProfitShareParticipant(member.uid, member.displayName.orEmpty().ifBlank { "Member" },
            com.example.data.auth.RoleUtils.getRoleDisplayName(com.example.ui.util.businessDisplayRole(member.role, hasBusinessPartnership), isTamil), owner)
    }.sortedByDescending { it.isOwner }
}

data class ProfitShareDisplayItem(
    val uid: String,
    val displayName: String,
    val percentage: Double,
    val isActive: Boolean
)

fun getLocalizedWithdrawalCategory(category: String, isTamil: Boolean): String {
    if (!isTamil) return category
    return when (category.trim().lowercase()) {
        "withdrawal", "withdrawal (share)", "profit share" -> "பங்கு எடுப்பு (லாபம்)"
        "investment" -> "முதலீடு திரும்பப் பெறுதல்"
        "share & investment", "share & investment (settlement)" -> "பங்கு & முதலீடு"
        "personal use / advance", "personal use", "advance" -> "தனிப்பட்ட பயன்பாடு / முன்பணம்"
        "salary" -> "சம்பளம்"
        "fuel advance" -> "எரிபொருள் முன்பணம்"
        "emergency" -> "அவசர தேவை"
        "maintenance advance" -> "பராமரிப்பு முன்பணம்"
        "other" -> "இதர"
        else -> category
    }
}

val PartnerDistributionColors = listOf(
    Color(0xFF0F9D58), // Green (Muniyappan)
    Color(0xFF2563EB), // Blue (Perumal)
    Color(0xFFF97316), // Orange (Sriram)
    Color(0xFF8B5CF6), // Purple
    Color(0xFFEC4899), // Pink
    Color(0xFF06B6D4)  // Teal
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WithdrawalTab(
    settings: AppSettingsEntity,
    withdrawals: List<WithdrawalEntity>,
    partners: List<PartnerEntity>,
    availableAmount: Double,
    totalWithdrawn: Double,
    onAddWithdrawal: (WithdrawalEntity) -> Unit,
    onDeleteWithdrawal: (WithdrawalEntity) -> Unit,
    expenses: List<ExpenseEntity> = emptyList(),
    jobs: List<JobEntryEntity> = emptyList(),
    workspaceMembers: List<WorkspaceMember> = emptyList(),
    isOwner: Boolean = false,
    currentUserName: String = "",
    currentUid: String = "",
    partnerPercentages: Map<String, Int> = emptyMap(),
    onUpdatePartnerPercentages: (Map<String, Int>) -> Unit = {},
    profitShareAllocations: Map<String, Int> = emptyMap(),
    profitShareAllocationDetails: Map<String, com.example.data.firebase.ProfitShareAllocation> = emptyMap(),
    onUpdateProfitShareAllocations: (Map<String, Int>, Map<String, com.example.data.firebase.ProfitShareAllocation>) -> Unit = { _, _ -> },
    borrowingOverview: com.example.ui.util.WorkspaceBorrowingOverview = com.example.ui.util.WorkspaceBorrowingOverview(0.0, 0.0, 0.0, 0.0, 0.0, emptyMap()),
    borrowingRequests: List<com.example.data.entity.BorrowingRequestEntity> = emptyList(),
    currentRole: String = "",
    onRequestBorrowing: ((String, String, Double, String, String, () -> Unit, (String) -> Unit) -> Unit)? = null,
    onApproveBorrowing: ((Long, () -> Unit, (String) -> Unit) -> Unit)? = null,
    onRejectBorrowing: ((Long, String, () -> Unit, (String) -> Unit) -> Unit)? = null,
    onExecuteBorrowing: ((Long, () -> Unit, (String) -> Unit) -> Unit)? = null,
    onCancelBorrowing: ((Long, String, () -> Unit, (String) -> Unit) -> Unit)? = null,
    onOpenSettlements: (() -> Unit)? = null,
    payments: List<com.example.data.entity.PaymentEntity> = emptyList(),
    pendingActions: List<com.example.data.entity.PendingOperationEntity> = emptyList(),
    cashBalanceState: com.example.data.firebase.CashBalanceState = com.example.data.firebase.CashBalanceState(),
    externalLoans: List<com.example.data.entity.ExternalLoanEntity> = emptyList(),
    externalLoanRepayments: List<com.example.data.entity.ExternalLoanRepaymentEntity> = emptyList(),
    settlementRepayments: List<com.example.data.entity.SettlementRepaymentEntity> = emptyList()
) {
    val context = LocalContext.current
    val isTamil = settings.language.equals("TA", ignoreCase = true)
    var takeAmountTargetStatus by remember { mutableStateOf<PartnerShareInvestmentStatus?>(null) }
    var showTakeAmountDialog by remember { mutableStateOf(false) }
    val canStartBorrowing = FinancialFeatureAvailability.newLoanTransactionsEnabled && onRequestBorrowing != null
    var showBorrowDialog by remember { mutableStateOf(false) }
    var borrowActionError by remember { mutableStateOf("") }
    var showPdfOptionsDialog by remember { mutableStateOf(false) }
    var selectedPartnerFilter by remember(settings.workspaceId, currentUid) { mutableStateOf("All") }
    var draftPartnerFilter by remember(settings.workspaceId, currentUid) { mutableStateOf("All") }
    var dateFilter by remember(settings.workspaceId, currentUid) { mutableStateOf(ReportDateFilter()) }
    var draftDateFilter by remember(settings.workspaceId, currentUid) { mutableStateOf(ReportDateFilter()) }
    var isFilterExpanded by remember { mutableStateOf(false) }
    var withdrawalToDelete by remember { mutableStateOf<WithdrawalEntity?>(null) }
    val effectiveUid = if (currentUid.isNotBlank()) currentUid else (try { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid } catch (_: Exception) { null } ?: "")

    var showWithdrawalHistory by remember(settings.workspaceId, currentUid) { mutableStateOf(false) }
    val distributionMembers = workspaceMembers.filter {
        it.uid.isNotBlank() && it.workspaceId == settings.workspaceId && it.status.equals("active", true) &&
            com.example.data.auth.RoleUtils.normalizeRole(it.role) in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER)
    }.distinctBy { it.uid }

    val withdrawalSnapshotInput = remember(
        settings,
        jobs,
        payments,
        expenses,
        withdrawals,
        partners,
        workspaceMembers,
        profitShareAllocations,
        profitShareAllocationDetails,
        cashBalanceState,
        pendingActions,
        externalLoans,
        externalLoanRepayments,
        settlementRepayments,
        borrowingOverview.reservedCash,
        isTamil
    ) {
        com.example.data.reporting.ReportingSnapshotInput(
            workspaceId = settings.workspaceId,
            businessName = settings.businessName,
            currency = settings.currency,
            isTamil = isTamil,
            jobs = jobs,
            payments = payments,
            expenses = expenses,
            withdrawals = withdrawals,
            partners = partners,
            workspaceMembers = workspaceMembers,
            profitShareAllocations = profitShareAllocations,
            profitShareAllocationDetails = profitShareAllocationDetails,
            cashBalanceState = cashBalanceState,
            pendingOperations = pendingActions,
            externalLoans = externalLoans,
            externalLoanRepayments = externalLoanRepayments,
            settlementRepayments = settlementRepayments,
            reservedCash = borrowingOverview.reservedCash
        )
    }
    val withdrawalReport = remember(withdrawalSnapshotInput, dateFilter, selectedPartnerFilter) {
        com.example.data.reporting.ReportingProjectionEngine.projectWithdrawalsReport(
            input = withdrawalSnapshotInput,
            dateFilter = dateFilter,
            selectedPartnerUid = selectedPartnerFilter
        )
    }
    val filteredWithdrawals = withdrawalReport.confirmedFilteredWithdrawals
    val currentFilteredTotal = withdrawalReport.filteredTotal

    val hasPartnership = com.example.ui.util.rememberBusinessPartnership(settings.workspaceId, workspaceMembers)
    // Canonical participant list for withdrawals (strictly exclude business name)
    val allWorkspacePersons = remember(workspaceMembers, partners, settings.workspaceId, settings.activePartnerName, settings.ownerName, settings.businessName, isTamil, hasPartnership) {
        val personMap = linkedMapOf<String, String>()
        val bizName = settings.businessName.trim()
        workspaceMembers
            .filter {
                it.uid.isNotBlank() && it.workspaceId == settings.workspaceId && it.status.equals("active", ignoreCase = true) &&
                    com.example.data.auth.RoleUtils.normalizeRole(it.role) in setOf(
                        com.example.data.auth.RoleUtils.ROLE_OWNER,
                        com.example.data.auth.RoleUtils.ROLE_PARTNER
                    )
            }
            .forEach { member ->
                val memberName = member.displayName?.trim().orEmpty()
                if (memberName.isNotBlank() && !memberName.equals(bizName, ignoreCase = true)) {
                    personMap.putIfAbsent(
                        memberName,
                        com.example.data.auth.RoleUtils.getRoleDisplayName(
                            com.example.ui.util.businessDisplayRole(member.role, hasPartnership),
                            isTamil
                        )
                    )
                }
            }

        if (personMap.isEmpty()) {
            val currentActor = settings.activePartnerName.trim()
            if (currentActor.isNotBlank() && !currentActor.equals(bizName, ignoreCase = true)) {
                personMap[currentActor] = if (isTamil) "பங்குதாரர்" else "Partner"
            }
            val owner = settings.ownerName.trim()
            if (owner.isNotBlank() && !owner.equals(bizName, ignoreCase = true)) {
                personMap.putIfAbsent(owner, com.example.data.auth.RoleUtils.getRoleDisplayName(com.example.ui.util.businessDisplayRole("Owner", hasPartnership), isTamil))
            }
            partners.forEach { p ->
                val pName = p.name.trim()
                if (pName.isNotBlank() && !pName.equals(bizName, ignoreCase = true)) {
                    personMap.putIfAbsent(pName, p.role.ifBlank { if (isTamil) "பங்குதாரர்" else "Partner" })
                }
            }
        }
        personMap
    }

    // Authoritative eligible participants for Profit Share Allocation
    // Derived strictly from actual eligible workspace members (OWNER and PARTNER, never OPERATOR or Business Name)
    val eligibleProfitShareParticipants = remember(workspaceMembers, partners, settings, isTamil, hasPartnership) {
        getEligibleProfitShareParticipants(workspaceMembers, partners, settings, isTamil, hasPartnership)
    }

    // Cumulative All-Time Partner Share & Investment Statuses (strictly invariant to date filter)
    val partnerShareInvestmentStatuses = withdrawalReport.partnerSummary.cumulativeWithdrawalStatuses

    // Dynamic items for Profit-Share Percentage Allocation meter and legend
    val displayedProfitShareItems = remember(eligibleProfitShareParticipants, profitShareAllocations, profitShareAllocationDetails, partnerShareInvestmentStatuses, settings.businessName) {
        val bizName = settings.businessName.trim()
        val items = mutableListOf<ProfitShareDisplayItem>()
        val hasConfig = profitShareAllocations.isNotEmpty() && profitShareAllocations.values.sum() == 100

        eligibleProfitShareParticipants.forEach { p ->
            val name = p.displayName
            if (!name.equals(bizName, ignoreCase = true)) {
                val pct = partnerShareInvestmentStatuses.firstOrNull { it.partnerUid == p.uid }?.percentage ?: 0.0
                val detail = profitShareAllocationDetails[p.uid]
                val isActive = detail?.isActive ?: (pct > 0 || !hasConfig)
                items.add(
                    ProfitShareDisplayItem(
                        uid = p.uid,
                        displayName = name,
                        percentage = pct,
                        isActive = isActive
                    )
                )
            }
        }
        items
    }

    val distribution = com.example.ui.util.withdrawalDistribution(settings.workspaceId, filteredWithdrawals, workspaceMembers)
    val pieSlices = distribution.participants.filter { it.amount > 0 }.mapIndexed { index, participant ->
        PieChartSlice(
            name = participant.displayName,
            value = participant.amount,
            color = PartnerDistributionColors[index % PartnerDistributionColors.size],
            subText = if (isTamil) "${participant.count} பரிவர்த்தனைகள்" else "${participant.count} txns"
        )
    } + if (distribution.unresolvedAmount > 0) listOf(
        // Accounting remainder, not an invented member. Keep the original ledger total visible.
        PieChartSlice(if (isTamil) "தீர்க்கப்படாத பதிவுகள்" else "Unresolved records", distribution.unresolvedAmount, Color(0xFF64748B))
    ) else emptyList()
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFFF8FAFC))) {
        // 1. Two Action Buttons: Left "+ Take Amount", Right "PDF Report"
        Surface(
            color = Color.White,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        takeAmountTargetStatus = null
                        showTakeAmountDialog = true
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("btn_take_amount"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0B532E))
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isTamil) "எடுப்புப் பதிவு செய்க" else "Take Amount",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp,
                        color = Color.White
                    )
                }
                OutlinedButton(
                    onClick = { showPdfOptionsDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("btn_export_withdrawal_pdf"),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White)
                ) {
                    Icon(
                        Icons.Default.PictureAsPdf,
                        contentDescription = "Export PDF or Excel",
                        tint = Color(0xFFDC2626),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "PDF / Excel",
                        color = Color(0xFF0F172A),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        maxLines = 1
                    )
                }
            }
            if (canStartBorrowing || onOpenSettlements != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (canStartBorrowing) {
                        OutlinedButton(
                            onClick = { showBorrowDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xFF0B532E)),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = Color(0xFFF0FDF4)),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_borrow_amount")
                        ) {
                            Icon(
                                Icons.Default.Handshake,
                                contentDescription = null,
                                tint = Color(0xFF0B532E),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isTamil) "கடன் பெறுக" else "Borrow",
                                color = Color(0xFF0B532E),
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp
                            )
                        }
                    }
                    if (onOpenSettlements != null) {
                        OutlinedButton(
                            onClick = onOpenSettlements,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_open_settlements")
                        ) {
                            Icon(
                                Icons.Default.AccountBalance,
                                contentDescription = null,
                                tint = Color(0xFF475569),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isTamil) "கடன் பதிவுகள்" else "Settlement history",
                                color = Color(0xFF0F172A),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("withdrawal_report_list"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 10.dp,
                bottom = 100.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 2. Top Summary Card: Available Cash (Green wallet) + Total Withdrawals (Orange trending)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Left Card: Available Cash
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFFF0FDF4),
                        border = BorderStroke(1.dp, Color(0xFFDCFCE7)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFDCFCE7),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.AccountBalanceWallet,
                                        contentDescription = null,
                                        tint = Color(0xFF16A34A),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = if (isTamil) "கிடைக்கும் ரொக்கம்" else "Available Cash",
                                    fontSize = 11.5.sp,
                                    color = Color(0xFF64748B),
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = formatInr(availableAmount),
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0B532E)
                                )
                                if (borrowingOverview.reservedCash > 0.0) {
                                    Text(
                                        text = if (isTamil) "முன்பதிவு: ${formatInr(borrowingOverview.reservedCash)}" else "Reserved: ${formatInr(borrowingOverview.reservedCash)}",
                                        fontSize = 10.5.sp,
                                        color = Color(0xFFB45309),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    // Right Card: Total Withdrawals
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFFFFFBEB),
                        border = BorderStroke(1.dp, Color(0xFFFEF3C7)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFFEF3C7),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.TrendingUp,
                                        contentDescription = null,
                                        tint = Color(0xFFD97706),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = if (isTamil) "மொத்த எடுப்புகள்" else "Total Withdrawals",
                                    fontSize = 11.5.sp,
                                    color = Color(0xFF64748B),
                                    fontWeight = FontWeight.Medium
                                )
                                val displayDrawings = if (dateFilter.period != ReportPeriod.ALL_TIME || selectedPartnerFilter != "All" || withdrawalReport.excludedPendingCount > 0) currentFilteredTotal else totalWithdrawn
                                Text(
                                    text = formatInr(displayDrawings),
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFD97706)
                                )
                            }
                        }
                    }
                }
            }

            if (withdrawalReport.excludedPendingCount > 0) {
                item(key = "withdrawal_pending_disclosure") {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFFFFBEB),
                        border = BorderStroke(1.dp, Color(0xFFFDE68A)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("withdrawal_pending_disclosure")
                    ) {
                        Text(
                            text = if (isTamil) {
                                "${withdrawalReport.excludedPendingCount} நிலுவை/நிராகரிக்கப்பட்ட எடுப்பு(கள்) (${formatInr(withdrawalReport.excludedPendingAmount, settings.currency)}) உறுதிப்படுத்தப்பட்ட மொத்தத்தில் சேர்க்கப்படவில்லை."
                            } else {
                                "${withdrawalReport.excludedPendingCount} pending/rejected withdrawal(s) (${formatInr(withdrawalReport.excludedPendingAmount, settings.currency)}) excluded from confirmed totals."
                            },
                            fontSize = 11.5.sp,
                            color = Color(0xFF92400E),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            val activeBorrowingRequests = borrowingRequests.filter { it.status in setOf("PENDING_APPROVAL", "APPROVED_RESERVED") }
            if (borrowActionError.isNotBlank()) {
                item(key = "borrow_action_error") {
                    Surface(
                        color = Color(0xFFFEF2F2),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = borrowActionError,
                            color = Color(0xFFDC2626),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
            if (activeBorrowingRequests.isNotEmpty()) {
                item(key = "active_borrowing_header") {
                    Text(
                        text = if (isTamil) "நிலுவையில் உள்ள கடன் கோரிக்கைகள் (${activeBorrowingRequests.size})"
                        else "Active Borrowing Requests (${activeBorrowingRequests.size})",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F172A)
                    )
                }
                items(activeBorrowingRequests, key = { "withdraw_borrow_${it.id}" }) { req ->
                    BorrowingRequestCard(
                        req = req,
                        currency = settings.currency,
                        isTamil = isTamil,
                        isOwner = isOwner,
                        currentUid = effectiveUid,
                        currentRole = currentRole,
                        onApprove = {
                            borrowActionError = ""
                            onApproveBorrowing?.invoke(req.id, {}, { borrowActionError = it })
                        },
                        onReject = {
                            borrowActionError = ""
                            onRejectBorrowing?.invoke(req.id, "", {}, { borrowActionError = it })
                        },
                        onExecute = {
                            borrowActionError = ""
                            onExecuteBorrowing?.invoke(req.id, {}, { borrowActionError = it })
                        },
                        onCancel = {
                            borrowActionError = ""
                            onCancelBorrowing?.invoke(req.id, "", {}, { borrowActionError = it })
                        }
                    )
                }
            }

            // 3. Filter Records (Collapsible)
            item {
                CollapsibleFilterCard(
                    isExpanded = isFilterExpanded,
                    onToggleExpand = {
                        if (!isFilterExpanded) {
                            draftPartnerFilter = selectedPartnerFilter
                            draftDateFilter = dateFilter
                        }
                        isFilterExpanded = !isFilterExpanded
                    },
                    activeFiltersCount = (if (selectedPartnerFilter != "All") 1 else 0) + (if (dateFilter.period != ReportPeriod.ALL_TIME) 1 else 0),
                    onClearFilters = {
                        draftPartnerFilter = "All"
                        draftDateFilter = ReportDateFilter()
                        selectedPartnerFilter = "All"
                        dateFilter = ReportDateFilter()
                        isFilterExpanded = false
                    },
                    onApplyFilters = {
                        selectedPartnerFilter = draftPartnerFilter
                        dateFilter = draftDateFilter
                        isFilterExpanded = false
                    },
                    isTamil = isTamil
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReportDateFilterControl(draftDateFilter, isTamil, { draftDateFilter = it },
                            withdrawals.any { it.workspaceId == settings.workspaceId && it.timestamp <= 0 })
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (isTamil) "பங்குதாரர் மூலம் வடிகட்டு:" else "Filter by Partner:",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF475569)
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            FilterChip(
                                selected = draftPartnerFilter == "All",
                                onClick = { draftPartnerFilter = "All" },
                                label = { Text(if (isTamil) "அனைத்து பங்குதாரர்கள்" else "All Partners", fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Color(0xFFDCFCE7))
                            )
                            distributionMembers.forEach { member ->
                                FilterChip(
                                    selected = draftPartnerFilter == member.uid,
                                    onClick = { draftPartnerFilter = if (draftPartnerFilter == member.uid) "All" else member.uid },
                                    label = { Text(member.displayName?.ifBlank { null } ?: member.uid, fontSize = 11.sp) },
                                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Color(0xFFDCFCE7))
                                )
                            }
                        }
                    }
                }
            }

            // 4. Partner Withdrawal Distribution Donut Chart
            if (currentFilteredTotal > 0 && pieSlices.any { it.value > 0 }) {
                item {
                    PartnerWithdrawalPieChart(
                        slices = pieSlices,
                        totalAmount = currentFilteredTotal
                    )
                }
            }

            // 5. Past Withdrawals Ledger
            item(key = "section_past_withdrawals_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isTamil) "கடந்த எடுப்புப் பதிவேடு" else "Past Withdrawals Ledger",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F172A)
                    )
                    Text(
                        text = if (dateFilter.period == ReportPeriod.ALL_TIME && selectedPartnerFilter == "All") {
                            if (isTamil) "அனைத்தும் பார் >" else "View All >"
                        } else if (isTamil) "பதிவுகளைப் பார்க்கவும்" else "View records",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0B532E),
                        modifier = Modifier.testTag("view_withdrawal_records").clickable { showWithdrawalHistory = true }
                    )
                }
            }

            // 5.5. Profit-Share Percentage Allocation Meter
            item(key = "section_profit_share_percentage_meter") {
                val meterColors = listOf(
                    Color(0xFF059669),
                    Color(0xFF2563EB),
                    Color(0xFFD97706),
                    Color(0xFF7C3AED),
                    Color(0xFFDB2777),
                    Color(0xFF0891B2)
                )
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    modifier = Modifier.fillMaxWidth().testTag("profit_share_percentage_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(
                                    imageVector = Icons.Default.PieChart,
                                    contentDescription = null,
                                    tint = Color(0xFF0B532E),
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (isTamil) "லாபப் பங்கு சதவீத ஒதுக்கீடு" else "Profit-Share Allocation",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F172A)
                                )
                            }
                        }

                        // Segmented Percentage Bar
                        val activeMeterItems = displayedProfitShareItems.filter { it.percentage > 0 }
                        if (activeMeterItems.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(12.dp)
                                    .clip(RoundedCornerShape(6.dp))
                            ) {
                                activeMeterItems.forEachIndexed { index, item ->
                                    val col = meterColors[index % meterColors.size]
                                    Box(
                                        modifier = Modifier
                                            .weight(item.percentage.toFloat())
                                            .fillMaxHeight()
                                            .background(col)
                                    )
                                }
                            }
                        }

                        // Legend with Person Names and Percentages (Never Business Name)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            displayedProfitShareItems.forEachIndexed { index, item ->
                                val pct = item.percentage
                                val col = if (pct > 0) meterColors[index % meterColors.size] else Color(0xFF94A3B8)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(col))
                                    Text(
                                        text = item.displayName,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (pct > 0) Color(0xFF334155) else Color(0xFF64748B)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = if (pct > 0) col.copy(alpha = 0.12f) else Color(0xFFF1F5F9)
                                    ) {
                                        Text(
                                            text = com.example.ui.util.formatSharePercentage(pct),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = col,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 6. Partner Share & Investment Section (Horizontal Cards — Cumulative All-Time Entitlement)
            item(key = "section_partner_share_investment_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = if (isTamil) "பங்குதாரர் பங்கு & முதலீடு" else "Partner Share & Investment",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F172A)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF0B532E)))
                            Text(text = if (isTamil) "எடுக்கப்பட்டது" else "Taken", fontSize = 11.sp, color = Color(0xFF475569))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF86EFAC)))
                            Text(text = if (isTamil) "மீதம்" else "Remaining", fontSize = 11.sp, color = Color(0xFF475569))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF2563EB)))
                            Text(text = if (isTamil) "முதலீடு" else "Investment", fontSize = 11.sp, color = Color(0xFF475569))
                        }
                    }
                    Text(
                        text = androidx.compose.ui.res.stringResource(com.example.R.string.report_cumulative_entitlement_note),
                        fontSize = 11.sp,
                        color = Color(0xFF475569),
                        modifier = Modifier.testTag("withdrawal_cumulative_entitlement_note")
                    )
                }
            }

            items(partnerShareInvestmentStatuses, key = {
                "partner_share_inv_${it.partnerUid.ifBlank { it.partnerName }}"
            }) { status ->
                // Partners only see the "Get" action on their OWN card
                val isOwnCard = isOwner ||
                    (currentUid.isNotBlank() && status.partnerUid == currentUid) ||
                    (currentUid.isBlank() && status.partnerName.trim().equals(currentUserName.trim(), ignoreCase = true))
                val openDebt = borrowingOverview.partnerSummaries[status.partnerUid]?.openBorrowingDebt ?: 0.0
                PartnerShareInvestmentCard(
                    status = status,
                    isTamil = isTamil,
                    isOwner = isOwner,
                    isOwnCard = isOwnCard,
                    openBorrowingDebt = openDebt,
                    onTakeAmount = { targetStatus ->
                        takeAmountTargetStatus = targetStatus
                        showTakeAmountDialog = true
                    }
                )
            }
        }
    }

    // Screen 2: Take Amount Modal / Bottom Sheet
    if (showTakeAmountDialog) {
        val unreservedCashForWithdrawal = maxOf(0.0, availableAmount - borrowingOverview.reservedCash)
        TakeAmountDialog(
            partners = partners,
            allPersons = allWorkspacePersons,
            partnerStatuses = partnerShareInvestmentStatuses,
            initialTargetStatus = takeAmountTargetStatus,
            availableAmount = unreservedCashForWithdrawal,
            currency = settings.currency,
            isTamil = isTamil,
            isOwner = isOwner,
            currentUserName = currentUserName,
            currentUid = currentUid,
            workspaceMembers = workspaceMembers,
            workspaceId = settings.workspaceId,
            onDismiss = {
                showTakeAmountDialog = false
                takeAmountTargetStatus = null
            },
            onConfirm = { withdrawalsToSave ->
                withdrawalsToSave.forEach { onAddWithdrawal(it) }
                showTakeAmountDialog = false
                takeAmountTargetStatus = null
            }
        )
    }

    if (canStartBorrowing && showBorrowDialog && onRequestBorrowing != null) {
        BorrowDialog(
            workspaceId = settings.workspaceId,
            workspaceMembers = workspaceMembers,
            borrowingOverview = borrowingOverview,
            currency = settings.currency,
            isTamil = isTamil,
            isOwner = isOwner,
            currentUid = effectiveUid,
            onDismiss = { showBorrowDialog = false },
            onSubmit = { sourceType, lenderUid, amt, borrowNote, borrowerUid, onErr ->
                onRequestBorrowing(sourceType, lenderUid, amt, borrowNote, borrowerUid, {
                    showBorrowDialog = false
                }, onErr)
            }
        )
    }

    if (showWithdrawalHistory) {
        Dialog(onDismissRequest = { showWithdrawalHistory = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF8FAFC)) {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (isTamil) "கடந்த எடுப்புப் பதிவேடு" else "Past Withdrawals Ledger", fontWeight = FontWeight.Bold)
                        TextButton(onClick = { showWithdrawalHistory = false }) { Text(if (isTamil) "மூடு" else "Close") }
                    }
                    val countLabel = if (isTamil) "பதிவுகள்" else if (filteredWithdrawals.size == 1) "record" else "records"
                    Text(
                        text = "${filteredWithdrawals.size} $countLabel · ${formatInr(currentFilteredTotal, settings.currency)}",
                        modifier = Modifier.padding(bottom = 8.dp).testTag("withdrawal_filtered_summary"),
                        fontSize = 13.sp
                    )
                    LazyColumn(Modifier.weight(1f).testTag("withdrawal_history"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (filteredWithdrawals.isEmpty()) {
                item(key = "section_empty_withdrawals") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .padding(28.dp)
                                .fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Description,
                                contentDescription = null,
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = if (isTamil) "எடுப்புப் பதிவுகள் எதுவும் இல்லை" else "No withdrawal records found",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF334155),
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (isTamil) "எடுப்புகள் இங்கு தோன்றும்" else "Withdrawals will appear here",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                items(filteredWithdrawals, key = { "withdrawal_entry_${it.id}_${it.timestamp}" }) { w ->
                    val archived = com.example.data.auth.ArchivedRecordAuthorization.isReadOnly(w.workspaceId, w.createdByUid, w.targetPartnerUid, workspaceMembers)
                    val canDelete = !archived && com.example.data.auth.AuthorizationManager.canDeleteWithdrawal(
                        withdrawal = w,
                        isOwner = isOwner,
                        currentActorName = currentUserName,
                        currentUid = effectiveUid, role = com.example.data.auth.RoleUtils.normalizeRole(workspaceMembers.firstOrNull { it.uid == effectiveUid && it.workspaceId == settings.workspaceId && it.status.equals("active", true) }?.role)
                    )
                    WithdrawalItemCard(
                        withdrawal = w.copy(partnerName = distributionMembers.firstOrNull { it.uid == w.targetPartnerUid }?.displayName?.takeIf { it.isNotBlank() } ?: w.partnerName),
                        isTamil = isTamil,
                        canDelete = canDelete,
                        isArchived = archived,
                        onDelete = { withdrawalToDelete = w },
                        onShareWhatsApp = {
                            val shareText = buildWithdrawalWhatsAppMessage(w, settings.businessName, isTamil)
                            sendWhatsAppMessage(context, null, shareText)
                        }
                    )
                }
            }

                    }
                }
            }
        }
    }
    // Confirm Delete Dialog
    withdrawalToDelete?.let { w ->
        AlertDialog(
            onDismissRequest = { withdrawalToDelete = null },
            title = { Text(if (isTamil) "எடுப்புப் பதிவை நீக்கவா?" else "Delete Withdrawal Record?", fontWeight = FontWeight.Bold, color = ForestGreenHeader) },
            text = {
                Text(
                    text = if (isTamil) "${w.partnerName} என்பவரால் எடுக்கப்பட்ட ரூ. ${formatInr(w.amount)} எடுப்புப் பதிவை நிச்சயமாக நீக்க விரும்புகிறீர்களா?"
                    else "Are you sure you want to delete the withdrawal entry of ${formatInr(w.amount)} taken by ${w.partnerName}?"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteWithdrawal(w)
                        withdrawalToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AlertDueRed)
                ) {
                    Text(if (isTamil) "நீக்கு" else "Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { withdrawalToDelete = null }) {
                    Text(if (isTamil) "ரத்து" else "Cancel")
                }
            }
        )
    }

    // PDF Options Dialog
    if (showPdfOptionsDialog) {
        val partnerFilterLabel = if (selectedPartnerFilter == "All") {
            if (isTamil) "அனைத்து பங்குதாரர்கள்" else "All Partners"
        } else {
            distributionMembers.firstOrNull { it.uid == selectedPartnerFilter }?.displayName?.ifBlank { null } ?: selectedPartnerFilter
        }
        val filterDesc = "${dateFilter.selectionLabel(isTamil)} • $partnerFilterLabel"
        fun buildWithdrawalExcel() = com.example.excel.ExcelGeneratorHelper.generateWithdrawalReportExcel(
            context = context,
            settings = settings,
            availableAmount = availableAmount,
            totalWithdrawn = totalWithdrawn,
            withdrawals = filteredWithdrawals,
            withdrawalSnapshot = withdrawalReport,
            filterDescription = filterDesc
        )
        PdfOptionsDialog(
            title = if (isTamil) "எடுப்பு அறிக்கை (PDF / Excel)" else "Withdrawal Report (PDF / Excel)",
            subtitle = if (isTamil) "பங்குதாரர் எடுப்பு அறிக்கையை PDF அல்லது Excel (.xlsx) ஆக பகிரவும் / சேமிக்கவும்" else "Share or save partner withdrawal report as PDF or Excel (.xlsx)",
            isTamil = isTamil,
            onSharePdf = {
                val file = PdfGeneratorHelper.generateWithdrawalReportPdf(
                    context = context,
                    settings = settings,
                    availableAmount = availableAmount,
                    totalWithdrawn = totalWithdrawn,
                    withdrawals = filteredWithdrawals,
                    withdrawalSnapshot = withdrawalReport,
                    filterDescription = filterDesc
                )
                file?.let {
                    PdfGeneratorHelper.sharePdf(context, it, "Partner Withdrawal Report - ${settings.businessName}")
                }
            },
            onDownloadPdf = {
                val file = PdfGeneratorHelper.generateWithdrawalReportPdf(
                    context = context,
                    settings = settings,
                    availableAmount = availableAmount,
                    totalWithdrawn = totalWithdrawn,
                    withdrawals = filteredWithdrawals,
                    withdrawalSnapshot = withdrawalReport,
                    filterDescription = filterDesc
                )
                file?.let {
                    val displayName = "Withdrawal_Report_${settings.businessName.ifBlank { "Business" }}"
                    PdfGeneratorHelper.downloadPdfToDownloads(context, it, displayName, isTamil)
                }
            },
            onShareExcel = {
                buildWithdrawalExcel()?.let {
                    com.example.excel.ExcelGeneratorHelper.shareExcel(context, it, "Partner Withdrawal Report (.xlsx) - ${settings.businessName}")
                }
            },
            onDownloadExcel = {
                buildWithdrawalExcel()?.let {
                    val displayName = "Withdrawal_Report_${settings.businessName.ifBlank { "Business" }}"
                    com.example.excel.ExcelGeneratorHelper.downloadExcelToDownloads(context, it, displayName, isTamil)
                }
            },
            onDismiss = { showPdfOptionsDialog = false }
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// COMPONENT: HORIZONTAL PARTNER SHARE & INVESTMENT CARD (REFERENCE IMAGE 1)
// ─────────────────────────────────────────────────────────────────────────────
@Composable
private fun PartnerShareInvestmentCard(
    status: PartnerShareInvestmentStatus,
    isTamil: Boolean,
    isOwner: Boolean = false,
    isOwnCard: Boolean = true,
    openBorrowingDebt: Double = 0.0,
    onTakeAmount: (PartnerShareInvestmentStatus) -> Unit
) {
    val signedRemainingShare = com.example.ui.util.roundMoney(status.totalShare - status.takenShare)
    val historicalExcess = com.example.ui.util.roundMoney(maxOf(0.0, -signedRemainingShare))
    val shareFractionLabel = when {
        kotlin.math.abs(status.percentage - (100.0 / 3.0)) < 0.1 -> if (isTamil) "சம பங்கு · ⅓" else "Equal Share · ⅓ each"
        kotlin.math.abs(status.percentage - 50.0) < 0.1 -> if (isTamil) "சம பங்கு · ½" else "Equal Share · ½ each"
        kotlin.math.abs(status.percentage - 25.0) < 0.1 -> if (isTamil) "சம பங்கு · ¼" else "Equal Share · ¼ each"
        else -> com.example.ui.util.formatSharePercentage(status.percentage)
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("partner_account_card_${status.partnerUid.ifBlank { status.partnerName }}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top Row: Avatar + Full Partner Name + Share Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFFDCFCE7),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = status.partnerName.take(1).uppercase(Locale.getDefault()),
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF15803D),
                                fontSize = 14.sp
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = status.partnerName,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0F172A),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = shareFractionLabel,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF15803D)
                        )
                    }
                }
                if (openBorrowingDebt > 0.0) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFFFEF2F2),
                        border = BorderStroke(1.dp, Color(0xFFFECACA)),
                        modifier = Modifier.testTag("partner_debt_badge_${status.partnerUid}")
                    ) {
                        Text(
                            text = if (isTamil) "தீர்க்க வேண்டியது: -${formatInr(openBorrowingDebt)}"
                            else "-${formatInr(openBorrowingDebt)} Amount to Repay",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFDC2626),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (status.businessFundedCost > 0) {
                Text(
                    text = "${if (isTamil) "வணிகம் செலுத்திய செலவுப் பங்கு" else "Business-funded cost"}: ${formatInr(status.businessFundedCost)}",
                    fontSize = 11.5.sp,
                    color = Color(0xFF475569)
                )
            }

            // Clean Vertical Row 1: Profit Share
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFFF8FAFC),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isTamil) "லாபப் பங்கு" else "Profit Share",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF334155)
                        )
                        Text(
                            text = formatInr(status.totalShare),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0F172A)
                        )
                    }
                    val shareTakenFrac = if (status.totalShare > 0) (status.takenShare / status.totalShare).toFloat().coerceIn(0f, 1f) else 0f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF86EFAC))
                    ) {
                        if (shareTakenFrac > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(shareTakenFrac)
                                    .background(if (historicalExcess > 0.0) Color(0xFFDC2626) else Color(0xFF0B532E))
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${if (isTamil) "எடுக்கப்பட்டது" else "Taken"}: ${formatInr(status.takenShare)}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF334155)
                        )
                        Text(
                            text = "${if (isTamil) "மீதம்" else "Remaining"}: ${formatInr(signedRemainingShare)}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (signedRemainingShare < 0.0) Color(0xFFDC2626) else Color(0xFF15803D)
                        )
                    }
                }
            }

            // Signed Historical Excess Notice (preserved separately, never auto-converted to an advance)
            if (historicalExcess > 0.005) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFFFEF3C7),
                    border = BorderStroke(1.dp, Color(0xFFFCD34D)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("partner_historical_excess_${status.partnerUid}")
                ) {
                    Text(
                        text = if (isTamil)
                            "வரலாற்று வேறுபாடு (சரிபார்ப்பு தேவை): ${formatInr(historicalExcess)} கூடுதலாக எடுக்கப்பட்டுள்ளது."
                        else
                            "Historical difference requiring review: ${formatInr(historicalExcess)} taken above earned profit share.",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF92400E),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // Clean Vertical Row 2: Personal Expenses to Receive (Investment Reimbursement)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFFF8FAFC),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isTamil) "நேரடிச் செலவு திரும்பப் பெற வேண்டியது" else "Personal Expenses to Receive",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF334155)
                        )
                        Text(
                            text = formatInr(status.totalInvestment),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF1D4ED8)
                        )
                    }
                    val invTakenFrac = if (status.totalInvestment > 0) (status.takenInvestment / status.totalInvestment).toFloat().coerceIn(0f, 1f) else 0f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (status.totalInvestment > 0) Color(0xFFBFDBFE) else Color(0xFFE2E8F0))
                    ) {
                        if (invTakenFrac > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(invTakenFrac)
                                    .background(Color(0xFF2563EB))
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${if (isTamil) "பெற்றது" else "Received"}: ${formatInr(status.takenInvestment)}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF334155)
                        )
                        Text(
                            text = "${if (isTamil) "மீதம்" else "Remaining"}: ${formatInr(status.remainingInvestment)}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (status.totalInvestment > 0) Color(0xFF2563EB) else Color(0xFF64748B)
                        )
                    }
                }
            }

            // Bottom Full-Width Action Bar: Total to get / Take Amount
            if (isOwnCard) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFF0FDF4),
                    border = BorderStroke(1.dp, Color(0xFFBBF7D0)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onTakeAmount(status) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = if (isTamil) "பெறவேண்டியது" else "Total to get",
                                fontSize = 11.sp,
                                color = Color(0xFF166534),
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (status.totalToGet > 0) {
                                    if (isTamil) "${formatInr(status.totalToGet)} பெறுக" else "Get ${formatInr(status.totalToGet)}"
                                } else formatInr(0.0),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0B532E)
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = Color(0xFF15803D),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFF8FAFC),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isTamil) "பெறவேண்டியது" else "Total to get",
                            fontSize = 11.5.sp,
                            color = Color(0xFF64748B),
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = formatInr(status.totalToGet),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF475569)
                        )
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// COMPONENT: SCREEN 2 — TAKE AMOUNT MODAL (REFERENCE IMAGE 2)
// ─────────────────────────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TakeAmountDialog(
    partners: List<PartnerEntity>,
    allPersons: Map<String, String> = emptyMap(),
    partnerStatuses: List<PartnerShareInvestmentStatus> = emptyList(),
    initialTargetStatus: PartnerShareInvestmentStatus? = null,
    availableAmount: Double = 0.0,
    currency: String = "₹",
    isTamil: Boolean = false,
    isOwner: Boolean = false,
    currentUserName: String = "",
    currentUid: String = "",
    workspaceMembers: List<WorkspaceMember> = emptyList(),
    workspaceId: String = "",
    onDismiss: () -> Unit,
    onConfirm: (List<WithdrawalEntity>) -> Unit
) {
    val context = LocalContext.current
    // Owners see all partners; Partners see only themselves
    val eligibleMemberOptions = workspaceMembers.filter { it.uid.isNotBlank() && (workspaceId.isBlank() || it.workspaceId == workspaceId) && it.status.equals("active", true) &&
        com.example.data.auth.RoleUtils.normalizeRole(it.role) in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER) && (isOwner || it.uid == currentUid) }
    val personOptions = eligibleMemberOptions.map { it.displayName.orEmpty().ifBlank { "Member" } to it.role }

    var selectedPartnerUid by remember(initialTargetStatus, currentUid) {
        mutableStateOf(initialTargetStatus?.partnerUid?.takeIf { it.isNotBlank() } ?: currentUid)
    }

    var selectedPartner by remember(initialTargetStatus) {
        mutableStateOf(
            if (initialTargetStatus != null && initialTargetStatus.partnerName.isNotBlank()) {
                val matchedOption = personOptions.find { it.first.trim().equals(initialTargetStatus.partnerName.trim(), ignoreCase = true) }
                matchedOption?.first ?: initialTargetStatus.partnerName.trim()
            } else {
                personOptions.firstOrNull()?.first ?: ""
            }
        )
    }

    var selectedCategory by remember(initialTargetStatus) {
        mutableStateOf(
            when {
                initialTargetStatus == null -> "Withdrawal"
                initialTargetStatus.remainingInvestment > 0 && initialTargetStatus.remainingShare <= 0 -> "Investment"
                else -> "Withdrawal"
            }
        )
    }

    var amountText by remember(initialTargetStatus) {
        mutableStateOf(
            if (initialTargetStatus != null && initialTargetStatus.totalToGet > 0) {
                com.example.ui.util.storedMoneyInput(initialTargetStatus.totalToGet)
            } else ""
        )
    }
    var note by remember { mutableStateOf("") }
    var selectedDateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var isDateCustom by remember { mutableStateOf(false) }

    var partnerDropdownExpanded by remember { mutableStateOf(false) }
    var categoryDropdownExpanded by remember { mutableStateOf(false) }
    var hasAttemptedSubmit by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }

    val enteredAmount = amountText.replace(",", "").toDoubleOrNull() ?: 0.0
    val matchedStatus = remember(selectedPartner, selectedPartnerUid, partnerStatuses) {
        partnerStatuses.firstOrNull { selectedPartnerUid.isNotBlank() && it.partnerUid == selectedPartnerUid }
            ?: partnerStatuses.firstOrNull {
                it.partnerUid.isBlank() && it.partnerName.trim().equals(selectedPartner.trim(), ignoreCase = true)
            }
    }

    val remShare = matchedStatus?.remainingShare ?: 0.0
    val remInv = matchedStatus?.remainingInvestment ?: 0.0
    val totalToGet = matchedStatus?.totalToGet ?: 0.0

    val maxAvailableFromSource = when {
        selectedCategory.contains("invest", ignoreCase = true) -> remInv
        else -> remShare
    }

    val isAmountZeroOrNegative = enteredAmount <= 0.0
    val isAmountExceedsSource = when {
        selectedCategory.contains("invest", ignoreCase = true) -> {
            enteredAmount > remInv
        }
        else -> {
            enteredAmount > remShare
        }
    }
    val isAmountExceedsCash = enteredAmount > availableAmount
    val isAmountInvalid = isAmountZeroOrNegative || isAmountExceedsSource || isAmountExceedsCash
    val isPartnerInvalid = selectedPartner.isBlank()

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        sheetState = sheetState,
        containerColor = Color.White,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .verticalScroll(rememberScrollState())
        ) {
                    // Top Drag Handle Bar
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(36.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFFCBD5E1))
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // Header Row: "Take Amount" | Date pill "Today ▼" | "X" Close Button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isTamil) "பணம் எடுத்தல்" else "Take Amount",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0F172A)
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Date selector pill
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFF8FAFC),
                                border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                                modifier = Modifier.clickable {
                                    val cal = com.example.data.reporting.ReportTimeZone.calendar(selectedDateMillis)
                                    DatePickerDialog(
                                        context,
                                        { _, y, m, d ->
                                            selectedDateMillis = com.example.data.reporting.ReportTimeZone.istDayStart(y, m + 1, d)
                                            isDateCustom = true
                                        },
                                        cal.get(Calendar.YEAR),
                                        cal.get(Calendar.MONTH),
                                        cal.get(Calendar.DAY_OF_MONTH)
                                    ).show()
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CalendarToday,
                                        contentDescription = null,
                                        tint = Color(0xFF475569),
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = if (isDateCustom) com.example.data.reporting.ReportTimeZone.formatDate(selectedDateMillis, isTamil) else (if (isTamil) "இன்று ▼" else "Today ▼"),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF334155)
                                    )
                                }
                            }

                            // Close "X" Button
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(32.dp)
                                    .background(Color(0xFFF1F5F9), CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close",
                                    tint = Color(0xFF475569),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // 1. Partner Dropdown Field
                    Text(
                        text = if (isTamil) "பங்குதாரர்" else "Partner",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF475569)
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    // Partners cannot change partner — dropdown is locked for them
                    val canChangePartner = isOwner && personOptions.size > 1
                    ExposedDropdownMenuBox(
                        expanded = partnerDropdownExpanded,
                        onExpandedChange = { if (!isSubmitting && canChangePartner) partnerDropdownExpanded = !partnerDropdownExpanded }
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .menuAnchor()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0xFFDCFCE7),
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = selectedPartner.take(1).uppercase(Locale.getDefault()),
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF15803D),
                                            fontSize = 13.sp
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = selectedPartner.ifBlank { if (isTamil) "பங்குதாரரைத் தேர்ந்தெடுக்கவும்" else "Select Partner" },
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F172A),
                                    modifier = Modifier.weight(1f)
                                )
                                if (canChangePartner) {
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = Color(0xFF64748B)
                                    )
                                }
                            }
                        }
                        ExposedDropdownMenu(
                            expanded = partnerDropdownExpanded,
                            onDismissRequest = { partnerDropdownExpanded = false }
                        ) {
                            eligibleMemberOptions.forEach { member ->
                                val personName = member.displayName.orEmpty().ifBlank { "Member" }
                                val personRole = com.example.ui.util.businessRoleDisplayName(member.role, workspaceId, workspaceMembers, isTamil)
                                DropdownMenuItem(
                                    text = { Text("$personName ($personRole)", fontWeight = FontWeight.Medium) },
                                    onClick = {
                                        selectedPartner = personName
                                        selectedPartnerUid = member.uid
                                        partnerDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // 2. Category Dropdown Field
                    Text(
                        text = if (isTamil) "வகை" else "Category",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF475569)
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    ExposedDropdownMenuBox(
                        expanded = categoryDropdownExpanded,
                        onExpandedChange = { if (!isSubmitting) categoryDropdownExpanded = !categoryDropdownExpanded }
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .menuAnchor()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0xFFDCFCE7),
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.AccountBalanceWallet,
                                            contentDescription = null,
                                            tint = Color(0xFF16A34A),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = getLocalizedWithdrawalCategory(selectedCategory, isTamil),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF0F172A),
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = Color(0xFF64748B)
                                )
                            }
                        }
                        ExposedDropdownMenu(
                            expanded = categoryDropdownExpanded,
                            onDismissRequest = { categoryDropdownExpanded = false }
                        ) {
                            WithdrawalCategories.forEach { cat ->
                                DropdownMenuItem(
                                    text = { Text(getLocalizedWithdrawalCategory(cat, isTamil), fontWeight = FontWeight.Medium) },
                                    onClick = {
                                        selectedCategory = cat
                                        categoryDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // 3. Amount Field
                    Text(
                        text = if (isTamil) "தொகை" else "Amount",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF475569)
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White,
                        border = BorderStroke(
                            1.dp,
                            if (hasAttemptedSubmit && isAmountInvalid) Color(0xFFDC2626) else Color(0xFFE2E8F0)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFFDCFCE7),
                                modifier = Modifier.size(28.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "₹",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp,
                                        color = Color(0xFF16A34A)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            BasicTextField(
                                value = amountText,
                                onValueChange = { amountText = it },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                textStyle = TextStyle(
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF0F172A)
                                ),
                                decorationBox = { innerTextField ->
                                    if (amountText.isEmpty()) {
                                        Text(
                                            text = if (isTamil) "தொகையை உள்ளிடவும்" else "Enter amount",
                                            fontSize = 14.sp,
                                            color = Color(0xFF94A3B8)
                                        )
                                    }
                                    innerTextField()
                                },
                                modifier = Modifier.fillMaxWidth().testTag("take_amount_input")
                            )
                        }
                    }

                    // Human-readable validation message
                    val showCashWarning = isAmountExceedsCash && enteredAmount > 0
                    if (showCashWarning || (hasAttemptedSubmit && (isAmountInvalid || isPartnerInvalid))) {
                        Spacer(modifier = Modifier.height(4.dp))
                        val validationMsg = when {
                            isPartnerInvalid -> if (isTamil) "பங்குதாரரைத் தேர்ந்தெடுக்கவும்" else "Please select a partner"
                            isAmountZeroOrNegative -> if (isTamil) "செல்லுபடியான தொகையை உள்ளிடவும்" else "Please enter a valid amount"
                            isAmountExceedsCash -> {
                                if (availableAmount <= 0.0) {
                                    if (isTamil) "தற்போது ₹0 ரொக்கம் மட்டுமே கையிருப்பில் உள்ளது. முதலில் பாக்கியை வசூலிக்கவும்."
                                    else "Only ${formatInr(0.0, currency)} cash is currently available. Collect due amounts first."
                                } else {
                                    if (isTamil) "தற்போது ${formatInr(availableAmount, currency)} ரொக்கம் மட்டுமே கையிருப்பில் உள்ளது."
                                    else "Only ${formatInr(availableAmount, currency)} cash is currently available."
                                }
                            }
                            isAmountExceedsSource -> {
                                if (selectedCategory.contains("invest", true)) {
                                    if (isTamil) "நேரடிச் செலவு திரும்பப் பெற ${formatInr(remInv, currency)} மட்டுமே உள்ளது"
                                    else "Only ${formatInr(remInv, currency)} available in Personal Expenses to Receive"
                                } else {
                                    if (isTamil) "லாபப் பங்கில் ${formatInr(remShare, currency)} மட்டுமே உள்ளது. கூடுதல் தொகைக்கு பங்குதாரர் முன்பணம் தேவை."
                                    else "Only ${formatInr(remShare, currency)} available in Profit Share. Any extra amount would be a Partner Advance."
                                }
                            }
                            else -> "Invalid amount"
                        }
                        Text(
                            text = validationMsg,
                            color = Color(0xFFDC2626),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("take_amount_validation_msg")
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // 4. Notes (Optional)
                    Text(
                        text = if (isTamil) "குறிப்புகள் (விருப்பத்தேர்வு)" else "Notes (Optional)",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF475569)
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Description,
                                    contentDescription = null,
                                    tint = Color(0xFF94A3B8),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                BasicTextField(
                                    value = note,
                                    onValueChange = { if (it.length <= 100) note = it },
                                    maxLines = 2,
                                    textStyle = TextStyle(
                                        fontSize = 13.5.sp,
                                        color = Color(0xFF0F172A)
                                    ),
                                    decorationBox = { innerTextField ->
                                        if (note.isEmpty()) {
                                            Text(
                                                text = if (isTamil) "குறிப்பு சேர்க்க..." else "Add a note...",
                                                fontSize = 13.sp,
                                                color = Color(0xFF94A3B8)
                                            )
                                        }
                                        innerTextField()
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Text(
                                text = "${note.length}/100",
                                fontSize = 10.sp,
                                color = Color(0xFF94A3B8),
                                modifier = Modifier.align(Alignment.BottomEnd)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Available Cash Card at Bottom of modal
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFFF0FDF4),
                        border = BorderStroke(1.dp, Color(0xFFDCFCE7)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFFDCFCE7),
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.AccountBalanceWallet,
                                        contentDescription = null,
                                        tint = Color(0xFF16A34A),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = if (isTamil) "கிடைக்கும் ரொக்கம்" else "Available Cash",
                                    fontSize = 11.5.sp,
                                    color = Color(0xFF64748B),
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = formatInr(availableAmount),
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0B532E)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    // Confirm Button: "Confirm Take Amount"
                    Button(
                        onClick = {
                            hasAttemptedSubmit = true
                            val amt = amountText.replace(",", "").toDoubleOrNull() ?: 0.0
                            if (amt > 0 && !isAmountInvalid && selectedPartner.isNotBlank() && !isSubmitting) {
                                isSubmitting = true
                                val matchedPartner = partners.find { it.name.trim().equals(selectedPartner.trim(), ignoreCase = true) }
                                val pId = matchedPartner?.id ?: 0
                                val targetUid = if (isOwner) selectedPartnerUid else currentUid
                                val withdrawalsToRecord = mutableListOf<WithdrawalEntity>()
                                withdrawalsToRecord.add(
                                    WithdrawalEntity(
                                        partnerId = pId,
                                        partnerName = selectedPartner,
                                        amount = amt,
                                        category = selectedCategory,
                                        note = note,
                                        timestamp = selectedDateMillis,
                                        targetPartnerUid = targetUid
                                    )
                                )
                                onConfirm(withdrawalsToRecord)
                            }
                        },
                        enabled = !isSubmitting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("confirm_take_amount_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0B532E))
                    ) {
                        Text(
                            text = if (isTamil) "எடுப்பை உறுதிசெய்" else "Confirm Take Amount",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
    }
}

@Composable
fun WithdrawalItemCard(
    withdrawal: WithdrawalEntity,
    isTamil: Boolean = false,
    canDelete: Boolean = true,
    onDelete: () -> Unit,
    onShareWhatsApp: () -> Unit,
    isArchived: Boolean = false
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = if (isArchived) Color(0xFFE9E9E9) else Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("withdrawal_card_${withdrawal.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFEF3C7)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.AccountBalanceWallet,
                        contentDescription = null,
                        tint = Color(0xFFD97706),
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = withdrawal.partnerName,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0F172A)
                        )
                        Text(
                            text = formatInr(withdrawal.amount),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFD97706)
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isTamil) "வகை: ${getLocalizedWithdrawalCategory(withdrawal.category, isTamil)}" else "Category: ${withdrawal.category}",
                        fontSize = 11.5.sp,
                        color = Color(0xFF64748B)
                    )
                    if (withdrawal.note.isNotBlank()) {
                        Text(
                            text = if (isTamil) "குறிப்பு: ${withdrawal.note}" else "Note: ${withdrawal.note}",
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8),
                            maxLines = 1
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = Color(0xFFF1F5F9))
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = reportDate(withdrawal.timestamp, isTamil, "dd MMM yyyy, hh:mm a"),
                    fontSize = 10.sp,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.weight(1f, fill = false)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    FlatShareIconButton(
                        onClick = onShareWhatsApp,
                        modifier = Modifier.testTag("btn_share_withdrawal_${withdrawal.id}"),
                        contentDescription = if (isTamil) "வாட்ஸ்அப் மூலம் பகிரவும்" else "Share Withdrawal via WhatsApp",
                        tint = SuccessPaidGreen,
                        iconSize = 18.dp
                    )
                    if (canDelete) {
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier
                                .size(28.dp)
                                .testTag("btn_delete_withdrawal_${withdrawal.id}")
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Delete",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// COMPONENT: CONFIGURE PROFIT-SHARE PERCENTAGES DIALOG (OWNER ONLY)
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun ConfigurePercentagesDialog(
    eligibleParticipants: List<ProfitShareParticipant>,
    currentAllocations: Map<String, Int>,
    currentDetails: Map<String, ProfitShareAllocation>,
    isTamil: Boolean,
    isReadOnly: Boolean = false,
    onDismiss: () -> Unit,
    onApply: (Map<String, Int>, Map<String, ProfitShareAllocation>) -> Unit = { _, _ -> }
) {
    val selectedMap = remember(eligibleParticipants, currentAllocations, currentDetails) {
        val map = mutableStateMapOf<String, Boolean>()
        val hasConfig = currentAllocations.isNotEmpty() && currentAllocations.values.sum() == 100
        eligibleParticipants.forEach { p ->
            if (hasConfig) {
                val detail = currentDetails[p.uid]
                val pct = currentAllocations[p.uid] ?: 0
                // Participant is selected if explicitly active or percentage > 0
                map[p.uid] = detail?.isActive == true || pct > 0
            } else {
                // Default: all eligible participants initially selected
                map[p.uid] = true
            }
        }
        map
    }

    val draftPercentages = remember(eligibleParticipants, currentAllocations) {
        val map = mutableStateMapOf<String, Int>()
        val hasConfig = currentAllocations.isNotEmpty() && currentAllocations.values.sum() == 100
        if (hasConfig) {
            eligibleParticipants.forEach { p ->
                map[p.uid] = currentAllocations[p.uid] ?: 0
            }
        } else {
            val count = eligibleParticipants.size
            val base = if (count > 0) 100 / count else 0
            val rem = if (count > 0) 100 % count else 0
            eligibleParticipants.forEachIndexed { i, p ->
                map[p.uid] = base + (if (i < rem) 1 else 0)
            }
        }
        map
    }

    val selectedCount = eligibleParticipants.count { selectedMap[it.uid] == true }
    val totalSum = eligibleParticipants.filter { selectedMap[it.uid] == true }.sumOf { draftPercentages[it.uid] ?: 0 }
    val isValid = totalSum == 100 && selectedCount > 0
    var customEditor by remember { mutableStateOf(false) }
    val equalDisplay = !customEditor && selectedCount == eligibleParticipants.size &&
        com.example.ui.util.isEqualShareAllocation(eligibleParticipants.map { it.uid }.toSet(), draftPercentages.toMap())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = null,
                    tint = Color(0xFF0B532E),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isReadOnly) (if (isTamil) "லாபப் பங்கு ஒதுக்கீடு" else "Profit Share Allocation")
                           else (if (isTamil) "லாபப் பங்கு சதவீதத்தை அமைக்கவும்" else "Configure Profit Share"),
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = Color(0xFF0F172A)
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (isReadOnly) (if (isTamil) "பங்குபெறும் நபர்கள் மற்றும் அவர்களின் ஒதுக்கப்பட்ட சதவீத விவரம்." else "Participating members and their allocated share percentages.")
                           else (if (isTamil) "பங்குபெறும் நபர்களைத் தேர்ந்தெடுத்து சதவீதங்களை உள்ளிடவும். மொத்த ஒதுக்கீடு சரியாக 100% இருக்க வேண்டும்."
                           else "Select participating members and configure their share percentage. Total allocation must equal exactly 100%."),
                    fontSize = 12.sp,
                    color = Color(0xFF64748B)
                )

                // Quick Action Bar: Selected count and Equal Share Button (only in editable mode)
                if (!isReadOnly) {
                    if (equalDisplay) TextButton(onClick = { customEditor = true }) {
                        Text(if (isTamil) "தனிப்பயன் சதவீதங்கள்" else "Custom percentages")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isTamil) "$selectedCount நபர்கள் தேர்வு" else "$selectedCount selected",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF475569)
                        )
                        OutlinedButton(
                            onClick = {
                                customEditor = false
                                val selectedList = eligibleParticipants.filter { selectedMap[it.uid] == true }
                                if (selectedList.isNotEmpty()) {
                                    val count = selectedList.size
                                    val base = 100 / count
                                    val rem = 100 % count
                                    selectedList.forEachIndexed { i, p ->
                                        draftPercentages[p.uid] = base + (if (i < rem) 1 else 0)
                                    }
                                    eligibleParticipants.filter { selectedMap[it.uid] != true }.forEach { p ->
                                        draftPercentages[p.uid] = 0
                                    }
                                }
                            },
                            enabled = selectedCount > 0,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF0B532E)),
                            border = BorderStroke(1.dp, Color(0xFF0B532E))
                        ) {
                            Text(
                                text = if (isTamil) "சம பங்கு" else "Equal Share",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Participant List
                eligibleParticipants.forEach { participant ->
                    val isSelected = selectedMap[participant.uid] == true
                    val currentVal = draftPercentages[participant.uid] ?: 0

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) Color(0xFFF8FAFC) else Color(0xFFF1F5F9),
                        border = BorderStroke(1.dp, if (isSelected) Color(0xFFCBD5E1) else Color(0xFFE2E8F0)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Checkbox + Name + Role
                            val checkModifier = if (!isReadOnly) {
                                Modifier.clickable {
                                    val newState = !isSelected
                                    selectedMap[participant.uid] = newState
                                    if (newState) {
                                        val curSum = eligibleParticipants.filter { selectedMap[it.uid] == true && it.uid != participant.uid }.sumOf { draftPercentages[it.uid] ?: 0 }
                                        draftPercentages[participant.uid] = maxOf(0, 100 - curSum)
                                    } else {
                                        draftPercentages[participant.uid] = 0
                                    }
                                }
                            } else Modifier

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .weight(1f)
                                    .then(checkModifier)
                            ) {
                                Checkbox(
                                    checked = isSelected,
                                    enabled = !isReadOnly,
                                    onCheckedChange = { checked ->
                                        if (!isReadOnly) {
                                            selectedMap[participant.uid] = checked
                                            if (checked) {
                                                val curSum = eligibleParticipants.filter { selectedMap[it.uid] == true && it.uid != participant.uid }.sumOf { draftPercentages[it.uid] ?: 0 }
                                                draftPercentages[participant.uid] = maxOf(0, 100 - curSum)
                                            } else {
                                                draftPercentages[participant.uid] = 0
                                            }
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = Color(0xFF0B532E))
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Column {
                                    Text(
                                        text = participant.displayName,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp,
                                        color = if (isSelected) Color(0xFF1E293B) else Color(0xFF64748B)
                                    )
                                    Text(
                                        text = participant.role,
                                        fontSize = 11.sp,
                                        color = if (isSelected) Color(0xFF64748B) else Color(0xFF94A3B8)
                                    )
                                }
                            }

                            // Controls or Excluded label
                            if (isSelected) {
                                if (isReadOnly || equalDisplay) {
                                    Text(
                                        text = if (equalDisplay) com.example.ui.util.formatSharePercentage(100.0 / selectedCount) else "$currentVal%",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF0B532E),
                                        modifier = Modifier.padding(end = 8.dp)
                                    )
                                } else {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        // -5 button
                                        Surface(
                                            shape = CircleShape,
                                            color = Color(0xFFE2E8F0),
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clickable {
                                                    draftPercentages[participant.uid] = maxOf(0, currentVal - 5)
                                                }
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text("-", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color(0xFF334155))
                                            }
                                        }

                                        var textInput by remember(currentVal) { mutableStateOf(currentVal.toString()) }
                                        BasicTextField(
                                            value = textInput,
                                            onValueChange = { input ->
                                                if (input.all { it.isDigit() } && input.length <= 3) {
                                                    textInput = input
                                                    val parsed = input.toIntOrNull() ?: 0
                                                    draftPercentages[participant.uid] = parsed.coerceIn(0, 100)
                                                }
                                            },
                                            textStyle = TextStyle(
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF0B532E),
                                                textAlign = TextAlign.Center
                                            ),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier
                                                .width(44.dp)
                                                .background(Color.White, RoundedCornerShape(6.dp))
                                                .border(1.dp, Color(0xFFCBD5E1), RoundedCornerShape(6.dp))
                                                .padding(vertical = 4.dp)
                                        )

                                        Text("%", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF64748B))

                                        // +5 button
                                        Surface(
                                            shape = CircleShape,
                                            color = Color(0xFFDCFCE7),
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clickable {
                                                    draftPercentages[participant.uid] = minOf(100, currentVal + 5)
                                                }
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text("+", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color(0xFF0B532E))
                                            }
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = if (isTamil) "0% (பங்கேற்கவில்லை)" else "0% (Excluded)",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF94A3B8),
                                    modifier = Modifier.padding(end = 4.dp)
                                )
                            }
                        }
                    }
                }

                // Total allocation sum indicator
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isValid) Color(0xFFF0FDF4) else Color(0xFFFEF2F2),
                    border = BorderStroke(1.dp, if (isValid) Color(0xFF86EFAC) else Color(0xFFFECACA)),
                    modifier = Modifier.fillMaxWidth().testTag("percentage_total_indicator")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isTamil) "மொத்த சதவீதம்:" else "Total Allocation:",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF334155)
                        )
                        Text(
                            text = when {
                                selectedCount == 0 -> if (isTamil) "குறைந்தது ஒருவரை தேர்வு செய்யவும்" else "Select at least 1 member"
                                isValid -> "100% ✓"
                                else -> "$totalSum% (Must equal 100%)"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isValid) Color(0xFF16A34A) else Color(0xFFDC2626)
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (!isReadOnly) {
                Button(
                    onClick = {
                        if (isValid) {
                            val newAllocations = mutableMapOf<String, Int>()
                            val newDetails = mutableMapOf<String, ProfitShareAllocation>()
                            eligibleParticipants.forEach { p ->
                                val isSelected = selectedMap[p.uid] == true
                                val pct = if (isSelected) (draftPercentages[p.uid] ?: 0) else 0
                                newAllocations[p.uid] = pct
                                newDetails[p.uid] = ProfitShareAllocation(
                                    participantUid = p.uid,
                                    percentage = pct,
                                    displayName = p.displayName,
                                    role = if (p.isOwner) "owner" else "partner",
                                    isActive = isSelected
                                )
                            }
                            onApply(newAllocations, newDetails)
                        }
                    },
                    enabled = isValid,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0B532E)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("btn_save_percentages")
                ) {
                    Text(if (isTamil) "பயன்படுத்து" else "Apply", fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = if (isReadOnly) (if (isTamil) "மூடு" else "Close") else (if (isTamil) "ரத்து" else "Cancel"),
                    color = Color(0xFF64748B)
                )
            }
        }
    )
}
