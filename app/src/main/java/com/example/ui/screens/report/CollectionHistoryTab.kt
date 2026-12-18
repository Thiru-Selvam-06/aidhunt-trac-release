package com.example.ui.screens.report

import com.example.ui.components.ReportDateFilterControl
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.reportDate
import com.example.ui.util.reportDateMatches
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Paid
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Print
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.formatDate
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import com.example.data.auth.RoleUtils
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.PaymentEntity
import com.example.data.firebase.WorkspaceMember
import com.example.ui.components.formatInr
import com.example.ui.theme.AppTheme
import com.example.ui.theme.DeepSageGreen
import com.example.ui.theme.ForestGreenHeader
import com.example.ui.theme.SageCardBg
import com.example.ui.theme.SoftSageGreen
import com.example.ui.theme.SuccessPaidGreen
import com.example.ui.theme.SuccessPaidGreenBg
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextSecondaryDark
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CollectionHistoryTab(
    settings: AppSettingsEntity,
    payments: List<PaymentEntity>,
    jobs: List<JobEntryEntity> = emptyList(),
    workspaceMembers: List<WorkspaceMember> = emptyList(),
    partners: List<PartnerEntity> = emptyList(),
    isOwner: Boolean = false,
    currentUid: String = "",
    ownerName: String = "",
    onDeleteCollection: ((Long) -> Unit)? = null,
    pendingActions: List<com.example.data.entity.PendingOperationEntity> = emptyList(),
    onReprintCollection: ((PaymentEntity) -> Unit)? = null,
    initialViewMode: CollectionViewMode = CollectionViewMode.BY_JOB
) {
    val isTamil = settings.language.equals("TA", ignoreCase = true)
    val context = LocalContext.current
    val responsive = com.example.ui.theme.rememberResponsiveDimensions()

    var dateFilter by remember(settings.workspaceId) { mutableStateOf(ReportDateFilter()) }
    val snapshotInput = remember(
        settings,
        payments,
        jobs,
        partners,
        workspaceMembers,
        pendingActions,
        isTamil
    ) {
        com.example.data.reporting.ReportingSnapshotInput(
            workspaceId = settings.workspaceId,
            businessName = settings.businessName,
            currency = settings.currency,
            isTamil = isTamil,
            jobs = jobs,
            payments = payments,
            partners = partners,
            workspaceMembers = workspaceMembers,
            pendingOperations = pendingActions
        )
    }
    val collectionSnapshot = remember(snapshotInput, dateFilter) {
        com.example.data.reporting.ReportingProjectionEngine.projectCollectionHistory(
            input = snapshotInput,
            dateFilter = dateFilter
        )
    }
    val confirmedJobsForSource = remember(settings.workspaceId, jobs, pendingActions) {
        val unconfirmedJobUpserts = pendingActions
            .filter {
                it.workspaceId == settings.workspaceId &&
                    it.state.uppercase() in setOf("PENDING", "BLOCKED", "REJECTED") &&
                    it.mutationType.equals("UPSERT", ignoreCase = true) &&
                    it.entityType.equals("JOB", ignoreCase = true)
            }
            .map { it.entityId }
            .toSet()
        jobs.filter { it.workspaceId == settings.workspaceId && it.isSynced && it.id !in unconfirmedJobUpserts }
    }

    // Upgraded workspaces can contain both explicit Collections and older Entry receipts.
    // Reconcile their amounts for display without storing synthetic Collections.
    val source = remember(settings.workspaceId, collectionSnapshot.confirmedPayments, confirmedJobsForSource, workspaceMembers, isOwner, currentUid) {
        authorizedCollectionSource(
            workspaceId = settings.workspaceId,
            payments = collectionSnapshot.confirmedPayments,
            jobs = confirmedJobsForSource,
            workspaceMembers = workspaceMembers,
            isOwner = isOwner,
            currentUid = currentUid
        )
    }
    val effectivePayments = source.payments + source.legacyJobs.map { j ->
        val (role, name) = RoleUtils.resolveCreatorRoleAndName(j, ownerName, workspaceMembers, partners)
        PaymentEntity(id = -j.id, workspaceId = j.workspaceId, jobEntryId = j.id,
            customerId = j.customerId,
            customerName = j.customerName, amount = j.amountReceived,
            paymentMethod = recordedLegacyPaymentMethod(j.notes),
            collectedAt = 0L, // Embedded legacy receipts do not have a recorded collection timestamp.
            collectedByUid = j.createdByUid, collectedByName = name,
            collectedByRole = j.createdByRole.ifBlank { role }, notes = j.notes,
            tractorId = j.tractorId, tractorLabel = j.tractorLabel, isSynced = j.isSynced, createdAt = j.createdAt)
    }
    val jobHistory = remember(settings.workspaceId, effectivePayments, confirmedJobsForSource) {
        visibleCollectionJobHistory(collectionJobHistory(settings.workspaceId, effectivePayments, confirmedJobsForSource))
    }
    val storedPaymentIds = source.payments.map { it.id }.toSet()
    val displayPayments = jobHistory.flatMap { group -> group.events.map { event ->
        val p = event.payment
        val collector = com.example.data.auth.CollectionPolicy.collector(p, workspaceMembers)
        val recorder = com.example.data.auth.CollectionPolicy.recorder(p, workspaceMembers)
        PaymentDisplayModel(
            id = p.id, groupKey = group.key, customerName = p.customerName.ifBlank { "Customer" },
            amount = event.amount, originalAmount = p.amount, paymentMethod = p.paymentMethod,
            collectedAt = p.collectedAt, collectorUid = collector.uid, collectorName = collector.name,
            collectorRole = collector.role, recordedByName = recorder.name, recordedByUid = recorder.uid,
            notes = p.notes, tractorId = p.tractorId, tractorLabel = p.tractorLabel, status = p.status,
            jobEntryId = group.jobId ?: 0, reversedAt = p.reversedAt, reversedByUid = p.reversedByUid,
            isSynced = p.isSynced,
            canReverse = p.id in storedPaymentIds && com.example.data.auth.AuthorizationManager.canReverseCollection(p, isOwner, currentUid, if (isOwner) "Owner" else "Partner")
        )
    } }

    var selectedMethodFilter by remember { mutableStateOf("All") }
    var selectedStatusFilter by remember(settings.workspaceId) { mutableStateOf("ACTIVE") }
    var viewMode by rememberSaveable(settings.workspaceId, initialViewMode) { mutableStateOf(initialViewMode) }
    var sortOrder by remember(settings.workspaceId) { mutableStateOf(CollectionSort.NEWEST) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    val dateBounds = dateFilter.bounds(System.currentTimeMillis())
    var searchQuery by remember { mutableStateOf("") }
    var selectedCollectorFilter by remember { mutableStateOf<String?>(null) }
    var selectedTractorFilter by remember { mutableStateOf<String?>(null) }
    var collectorDropdownExpanded by remember { mutableStateOf(false) }
    var tractorDropdownExpanded by remember { mutableStateOf(false) }

    val fallbackCollectorRole = com.example.ui.util.resolveWorkspaceDisplayRole(
        role = com.example.data.auth.RoleUtils.ROLE_OWNER,
        workspaceId = settings.workspaceId,
        members = workspaceMembers,
        isTamil = false
    )
    val uniqueCollectors = remember(displayPayments, fallbackCollectorRole) {
        displayPayments.map {
            val key = if (it.collectorUid.isNotBlank()) it.collectorUid else it.collectorName.ifBlank { fallbackCollectorRole }
            key to it.collectorName.ifBlank { fallbackCollectorRole }
        }.distinctBy { it.first }
    }

    val uniqueTractors = remember(displayPayments) {
        displayPayments.map {
            val key = if (it.tractorId > 0L) it.tractorId.toString() else it.tractorLabel.ifBlank { "No Tractor" }
            key to it.tractorLabel.ifBlank { "No Tractor" }
        }.distinctBy { it.first }
    }

    val filteredPayments = remember(displayPayments, selectedStatusFilter, selectedMethodFilter, dateBounds, searchQuery, selectedCollectorFilter, selectedTractorFilter) {
        displayPayments.filter { payment ->
            val matchesStatus = payment.status == selectedStatusFilter
            val matchesSearch = if (searchQuery.isBlank()) {
                true
            } else {
                com.example.ui.util.CustomerIdentity.matches(payment.customerName, searchQuery) ||
                com.example.ui.util.CustomerIdentity.matches(payment.collectorName, searchQuery) ||
                com.example.ui.util.CustomerIdentity.matches(payment.notes, searchQuery)
            }

            val matchesMethod = when (selectedMethodFilter) {
                "All" -> true
                "Cash" -> payment.paymentMethod.contains("Cash", ignoreCase = true) || payment.paymentMethod.isBlank()
                "UPI" -> payment.paymentMethod.contains("UPI", ignoreCase = true) || payment.paymentMethod.contains("GPay", ignoreCase = true)
                "Bank" -> payment.paymentMethod.contains("Bank", ignoreCase = true) || payment.paymentMethod.contains("Transfer", ignoreCase = true)
                "Cheque" -> payment.paymentMethod.contains("Cheque", ignoreCase = true)
                else -> true
            }

            val matchesDate = reportDateMatches(payment.collectedAt, dateBounds)

            val matchesCollector = if (selectedCollectorFilter == null) {
                true
            } else {
                payment.collectorUid == selectedCollectorFilter || (payment.collectorUid.isBlank() && payment.collectorName == selectedCollectorFilter)
            }

            val matchesTractor = if (selectedTractorFilter == null) {
                true
            } else {
                payment.tractorId.toString() == selectedTractorFilter || payment.tractorLabel == selectedTractorFilter
            }

            matchesStatus && matchesSearch && matchesMethod && matchesDate && matchesCollector && matchesTractor
        }
    }

    val matchingTotal = filteredPayments.sumOf { it.amount }
    val filteredGroups = filteredPayments.groupBy { it.groupKey }
    val visibleJobHistory = sortCollectionHistory(jobHistory, filteredGroups, sortOrder)
    val paymentById = remember(effectivePayments) { effectivePayments.associateBy { it.id } }
    val filteredUniquePaymentIds = remember(filteredPayments) { filteredPayments.map { it.id }.toSet() }
    val visibleCustomerHistory = remember(settings.workspaceId, effectivePayments, filteredUniquePaymentIds, confirmedJobsForSource, sortOrder) {
        val matchingEntities = effectivePayments.filter { it.id in filteredUniquePaymentIds }
        collectionCustomerHistory(settings.workspaceId, matchingEntities, confirmedJobsForSource, sortOrder)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("collection_history_list"),
        contentPadding = PaddingValues(
            horizontal = responsive.screenPaddingHorizontal,
            vertical = responsive.screenPaddingVertical
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Summary Header Card + Export PDF Button
        item {
            var showCollectionPdfDialog by remember { mutableStateOf(false) }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = SageCardBg),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = if (selectedStatusFilter == "REVERSED") {
                                    if (isTamil) "திரும்பப் பெற்ற மொத்தத் தொகை" else "Total Reversed"
                                } else if (isTamil) "மொத்த வசூல் தொகை" else "Total Collected",
                                fontSize = 12.sp,
                                color = TextSecondaryDark,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = formatInr(matchingTotal, settings.currency),
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = SuccessPaidGreen
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = SuccessPaidGreenBg
                        ) {
                            Text(
                                text = if (isTamil) "${visibleJobHistory.size} வேலைகள் · ${filteredPayments.distinctBy { it.id }.size} கட்டணங்கள்" else "${visibleJobHistory.size} Jobs · ${filteredPayments.distinctBy { it.id }.size} Payments",
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = SuccessPaidGreen
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CollectionViewMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = viewMode == mode,
                                    onClick = { viewMode = mode },
                                    label = {
                                        Text(
                                            text = mode.label(isTamil),
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF072D18),
                                        selectedLabelColor = Color.White
                                    ),
                                    modifier = Modifier.testTag(
                                        if (mode == CollectionViewMode.BY_CUSTOMER) "collection_mode_by_customer" else "collection_mode_by_job"
                                    )
                                )
                            }
                        }
                        androidx.compose.material3.OutlinedButton(
                            onClick = { showCollectionPdfDialog = true },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, DeepSageGreen.copy(alpha = 0.25f)),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                            modifier = Modifier.testTag("btn_export_collection_pdf")
                        ) {
                            Text(
                                text = if (isTamil) "PDF / Excel" else "PDF / Excel",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = ForestGreenHeader,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (showCollectionPdfDialog) {
                val filterDesc = remember(
                    dateFilter,
                    selectedStatusFilter,
                    selectedMethodFilter,
                    selectedCollectorFilter,
                    selectedTractorFilter,
                    searchQuery,
                    isTamil
                ) {
                    buildList {
                        add(dateFilter.selectionLabel(isTamil))
                        add("Status: $selectedStatusFilter")
                        if (selectedMethodFilter != "All") add("Method: $selectedMethodFilter")
                        if (!selectedCollectorFilter.isNullOrBlank()) add("Collector: $selectedCollectorFilter")
                        if (!selectedTractorFilter.isNullOrBlank()) add("Tractor: $selectedTractorFilter")
                        if (searchQuery.isNotBlank()) add("Search: $searchQuery")
                    }.joinToString(" • ")
                }
                val exportEntities = remember(filteredPayments, settings.workspaceId) {
                    filteredPayments.distinctBy { it.id }.map { p ->
                        PaymentEntity(
                            id = p.id,
                            workspaceId = settings.workspaceId,
                            jobEntryId = p.jobEntryId,
                            customerName = p.customerName,
                            tractorId = p.tractorId,
                            tractorLabel = p.tractorLabel,
                            amount = p.amount,
                            paymentMethod = p.paymentMethod,
                            collectedByUid = p.collectorUid,
                            collectedByName = p.collectorName,
                            collectedByRole = p.collectorRole,
                            collectedAt = p.collectedAt,
                            notes = p.notes,
                            isSynced = p.isSynced,
                            status = p.status,
                            reversedAt = p.reversedAt,
                            reversedByUid = p.reversedByUid
                        )
                    }
                }
                fun buildCollectionPdf() = com.example.pdf.PdfGeneratorHelper.generateCollectionHistoryPdf(
                    context = context,
                    settings = settings,
                    payments = exportEntities,
                    collectionSnapshot = collectionSnapshot,
                    statusFilterLabel = selectedStatusFilter,
                    methodFilterLabel = selectedMethodFilter,
                    dateFilterLabel = dateFilter.selectionLabel(isTamil),
                    collectorFilterLabel = selectedCollectorFilter ?: "All Collectors",
                    tractorFilterLabel = selectedTractorFilter ?: "All Tractors",
                    searchQuery = searchQuery
                )
                fun buildCollectionExcel() = com.example.excel.ExcelGeneratorHelper.generateCollectionHistoryExcel(
                    context = context,
                    settings = settings,
                    payments = exportEntities,
                    collectionSnapshot = collectionSnapshot,
                    statusFilterLabel = selectedStatusFilter,
                    methodFilterLabel = selectedMethodFilter,
                    dateFilterLabel = dateFilter.selectionLabel(isTamil),
                    collectorFilterLabel = selectedCollectorFilter ?: "All Collectors",
                    tractorFilterLabel = selectedTractorFilter ?: "All Tractors",
                    searchQuery = searchQuery
                )
                com.example.ui.components.PdfOptionsDialog(
                    title = if (isTamil) "வசூல் வரலாறு அறிக்கை (PDF / Excel)" else "Collection History (PDF / Excel)",
                    subtitle = if (isTamil) "வசூல் அறிக்கையை PDF அல்லது Excel (.xlsx) ஆக பகிரவும் / சேமிக்கவும்" else "Share or download collection history as PDF or Excel (.xlsx)",
                    isTamil = isTamil,
                    onSharePdf = {
                        buildCollectionPdf()?.let {
                            com.example.pdf.PdfGeneratorHelper.sharePdf(context, it, "Collection History - ${settings.businessName}")
                        }
                        showCollectionPdfDialog = false
                    },
                    onDownloadPdf = {
                        buildCollectionPdf()?.let {
                            val displayName = "Collection_History_${settings.businessName.ifBlank { "Business" }}_${System.currentTimeMillis()}"
                            com.example.pdf.PdfGeneratorHelper.downloadPdfToDownloads(context, it, displayName, isTamil)
                        }
                        showCollectionPdfDialog = false
                    },
                    onShareExcel = {
                        buildCollectionExcel()?.let {
                            com.example.excel.ExcelGeneratorHelper.shareExcel(context, it, "Collection History (.xlsx) - ${settings.businessName}")
                        }
                        showCollectionPdfDialog = false
                    },
                    onDownloadExcel = {
                        buildCollectionExcel()?.let {
                            val displayName = "Collection_History_${settings.businessName.ifBlank { "Business" }}_${System.currentTimeMillis()}"
                            com.example.excel.ExcelGeneratorHelper.downloadExcelToDownloads(context, it, displayName, isTamil)
                        }
                        showCollectionPdfDialog = false
                    },
                    onDismiss = { showCollectionPdfDialog = false }
                )
            }
        }

        if (collectionSnapshot.excludedPendingCount > 0 || collectionSnapshot.disclosure.pendingAndRejected.pendingJobCount > 0) {
            item {
                val pendingTotalCount = collectionSnapshot.excludedPendingCount + collectionSnapshot.disclosure.pendingAndRejected.pendingJobCount
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFFFFFBEB),
                    border = BorderStroke(1.dp, Color(0xFFFDE68A)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("collection_pending_notice")
                ) {
                    Text(
                        text = if (isTamil) {
                            "$pendingTotalCount நிலுவை/நிராகரிக்கப்பட்ட வசூல்/வேலை பதிவு(கள்) உறுதிப்படுத்தப்பட்ட மொத்தத்தில் சேர்க்கப்படவில்லை."
                        } else {
                            "$pendingTotalCount pending/rejected collection or job record(s) excluded from confirmed totals."
                        },
                        fontSize = 11.5.sp,
                        color = Color(0xFF92400E),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }

        val hasUndatedReceipts = collectionSnapshot.collectionSummary.undatedExplicitCollected > 0.0 ||
            collectionSnapshot.collectionSummary.undatedLegacyCollected > 0.0
        if (dateFilter.period != com.example.ui.util.ReportPeriod.ALL_TIME && hasUndatedReceipts) {
            item {
                val undatedTotal = collectionSnapshot.collectionSummary.undatedExplicitCollected +
                    collectionSnapshot.collectionSummary.undatedLegacyCollected
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SoftSageGreen.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, DeepSageGreen.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("collection_undated_notice")
                ) {
                    Text(
                        text = if (isTamil) {
                            "தேதி இல்லாத பழைய வசூல்கள் (${formatInr(undatedTotal, settings.currency)}) தேதி வடிகட்டலில் சேர்க்கப்படவில்லை; மொத்த காலத்தில் காணலாம்."
                        } else {
                            "Undated/historical receipts (${formatInr(undatedTotal, settings.currency)}) are omitted when filtering by date and shown under All Time."
                        },
                        fontSize = 11.5.sp,
                        color = ForestGreenHeader,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }

        // Simple Filters Section
        if (displayPayments.isNotEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = selectedStatusFilter == "ACTIVE",
                            onClick = { selectedStatusFilter = "ACTIVE" },
                            label = { Text(if (isTamil) "செயலில்" else "Active") },
                            modifier = Modifier.testTag("collection_filter_active")
                        )
                        FilterChip(
                            selected = selectedStatusFilter == "REVERSED",
                            onClick = { selectedStatusFilter = "REVERSED" },
                            label = { Text(if (isTamil) "திரும்பப் பெற்றவை" else "Reversed audit") },
                            modifier = Modifier.testTag("collection_filter_reversed")
                        )
                    }
                    ReportDateFilterControl(dateFilter, isTamil, { dateFilter = it }, displayPayments.any { it.collectedAt <= 0 })
                    Box {
                        androidx.compose.material3.OutlinedButton(onClick = { sortMenuOpen = true }, modifier = Modifier.testTag("collection_sort")) {
                            Text("${if (isTamil) "வரிசைப்படுத்து" else "Sort by"}: ${sortOrder.label(isTamil)}")
                        }
                        DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                            CollectionSort.entries.forEach { order ->
                                DropdownMenuItem(
                                    text = { Text(order.label(isTamil)) },
                                    modifier = Modifier.testTag("collection_sort_$order"),
                                    onClick = { sortOrder = order; sortMenuOpen = false }
                                )
                            }
                        }
                    }

                    // Search field
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text(
                                text = if (isTamil) "வாடிக்கையாளர், வசூலித்தவர் அல்லது குறிப்பைத் தேடு..." else "Search customer, collector or note...",
                                fontSize = 13.sp,
                                color = TextMutedDark
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("search_payments_input"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DeepSageGreen,
                            unfocusedBorderColor = SoftSageGreen,
                            cursorColor = DeepSageGreen,
                            focusedContainerColor = Color.White,
                            unfocusedContainerColor = Color.White
                        ),
                        singleLine = true,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = DeepSageGreen,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = Icons.Default.Clear,
                                        contentDescription = "Clear",
                                        tint = TextMutedDark,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        } else null
                    )

                    // Dropdowns for Collected By and Tractor
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Collector Dropdown
                        Box(modifier = Modifier.weight(1f)) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = SoftSageGreen.copy(alpha = 0.5f),
                                border = BorderStroke(1.dp, DeepSageGreen.copy(alpha = 0.15f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { collectorDropdownExpanded = true }
                                    .testTag("filter_collector_dropdown")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    val currentCollectorLabel = if (selectedCollectorFilter == null) {
                                        if (isTamil) "வசூலித்தவர்: அனைத்தும்" else "Collected By: All"
                                    } else {
                                        val name = uniqueCollectors.find { it.first == selectedCollectorFilter }?.second ?: "Collector"
                                        if (isTamil) "வசூலித்தவர்: $name" else "By: $name"
                                    }
                                    Text(
                                        text = currentCollectorLabel,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = ForestGreenHeader,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        tint = DeepSageGreen,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = collectorDropdownExpanded,
                                onDismissRequest = { collectorDropdownExpanded = false },
                                modifier = Modifier.background(Color.White)
                            ) {
                                DropdownMenuItem(
                                    text = { Text(if (isTamil) "அனைத்து வசூலிப்பாளர்கள்" else "All Collectors", fontSize = 13.sp) },
                                    onClick = {
                                        selectedCollectorFilter = null
                                        collectorDropdownExpanded = false
                                    }
                                )
                                uniqueCollectors.forEach { (uid, name) ->
                                    DropdownMenuItem(
                                        text = { Text(name, fontSize = 13.sp) },
                                        onClick = {
                                            selectedCollectorFilter = uid
                                            collectorDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }

                        // Tractor Dropdown
                        Box(modifier = Modifier.weight(1f)) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = SoftSageGreen.copy(alpha = 0.5f),
                                border = BorderStroke(1.dp, DeepSageGreen.copy(alpha = 0.15f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { tractorDropdownExpanded = true }
                                    .testTag("filter_tractor_dropdown")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    val currentTractorLabel = if (selectedTractorFilter == null) {
                                        if (isTamil) "டிராக்டர்: அனைத்தும்" else "Tractor: All"
                                    } else {
                                        val label = uniqueTractors.find { it.first == selectedTractorFilter }?.second ?: "Tractor"
                                        if (isTamil) "டிராக்டர்: $label" else "Tractor: $label"
                                    }
                                    Text(
                                        text = currentTractorLabel,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = ForestGreenHeader,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        tint = DeepSageGreen,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = tractorDropdownExpanded,
                                onDismissRequest = { tractorDropdownExpanded = false },
                                modifier = Modifier.background(Color.White)
                            ) {
                                DropdownMenuItem(
                                    text = { Text(if (isTamil) "அனைத்து டிராக்டர்கள்" else "All Tractors", fontSize = 13.sp) },
                                    onClick = {
                                        selectedTractorFilter = null
                                        tractorDropdownExpanded = false
                                    }
                                )
                                uniqueTractors.forEach { (tid, label) ->
                                    DropdownMenuItem(
                                        text = { Text(label, fontSize = 13.sp) },
                                        onClick = {
                                            selectedTractorFilter = tid
                                            tractorDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Method filter horizontal row
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val filterOptions = listOf(
                            "All" to (if (isTamil) "அனைத்தும்" else "All"),
                            "Cash" to (if (isTamil) "ரொக்கம்" else "Cash"),
                            "UPI" to "UPI",
                            "Bank" to (if (isTamil) "வங்கி" else "Bank"),
                            "Cheque" to (if (isTamil) "காசோலை" else "Cheque")
                        )
                        items(filterOptions) { (key, label) ->
                            val isSelected = selectedMethodFilter == key
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) DeepSageGreen else SoftSageGreen.copy(alpha = 0.5f),
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (isSelected) DeepSageGreen else DeepSageGreen.copy(alpha = 0.15f)
                                ),
                                modifier = Modifier
                                    .clickable { selectedMethodFilter = key }
                                    .testTag("filter_chip_$key")
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) Color.White else ForestGreenHeader,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (displayPayments.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = SageCardBg)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ReceiptLong,
                            contentDescription = null,
                            tint = TextMutedDark,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (isTamil) "வசூல் பதிவுகள் எதுவும் இல்லை" else "No Collection Records Found",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextSecondaryDark
                        )
                    }
                }
            }
        } else if (filteredPayments.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = SageCardBg)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ReceiptLong,
                            contentDescription = null,
                            tint = TextMutedDark,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (isTamil) "பொருந்தும் வசூல் பதிவுகள் எதுவும் இல்லை" else "No Matching Collection Records Found",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextSecondaryDark
                        )
                    }
                }
            }
        } else if (viewMode == CollectionViewMode.BY_CUSTOMER) {
            items(visibleCustomerHistory, key = { it.key }) { custGroup ->
                val displayByPaymentId = remember(filteredPayments) { filteredPayments.associateBy { it.id } }
                CollectionCustomerCard(
                    group = custGroup,
                    displayByPaymentId = displayByPaymentId,
                    settings = settings,
                    workspaceMembers = workspaceMembers,
                    partners = partners,
                    ownerName = ownerName,
                    isTamil = isTamil,
                    isOwner = isOwner,
                    onDeleteCollection = onDeleteCollection,
                    onReprintPayment = onReprintCollection?.let { cb ->
                        { displayModel ->
                            paymentById[displayModel.id]?.let(cb)
                        }
                    }
                )
            }
        } else {
            items(visibleJobHistory, key = { it.key }) { group ->
                CollectionJobCard(
                    group = group,
                    events = filteredGroups.getValue(group.key),
                    settings = settings,
                    workspaceMembers = workspaceMembers,
                    partners = partners,
                    ownerName = ownerName,
                    isTamil = isTamil,
                    isOwner = isOwner,
                    onDeleteCollection = onDeleteCollection,
                    onReprintPayment = onReprintCollection?.let { cb ->
                        { displayModel ->
                            paymentById[displayModel.id]?.let(cb)
                        }
                    }
                )
            }
        }
    }
}

internal data class AuthorizedCollectionSource(
    val payments: List<PaymentEntity>,
    val legacyJobs: List<JobEntryEntity>
)

/** Builds the single authorized dataset shared by Collection History summary and detail. */
internal fun authorizedCollectionSource(
    workspaceId: String,
    payments: List<PaymentEntity>,
    jobs: List<JobEntryEntity>,
    workspaceMembers: List<WorkspaceMember>,
    isOwner: Boolean,
    currentUid: String
): AuthorizedCollectionSource {
    if (!isOwner && workspaceMembers.none {
            it.uid == currentUid && it.workspaceId == workspaceId &&
                it.status.equals("active", ignoreCase = true) &&
                RoleUtils.normalizeRole(it.role) == RoleUtils.ROLE_PARTNER
        }) return AuthorizedCollectionSource(emptyList(), emptyList())

    fun inWorkspace(recordWorkspaceId: String): Boolean =
        workspaceId.isNotBlank() && recordWorkspaceId == workspaceId

    val scopedPayments = payments.filter {
        inWorkspace(it.workspaceId)
    }
    // An upgraded workspace can contain both entry-only receipts and Collections.
    // Subtract only receipts explicitly allocated to this Entry, never a different
    // customer's payment or a reversed event. Do not invent dates for missing history:
    // the remaining legacy amount has no independently recorded collection date.
    val scopedLegacyJobs = reconciledLegacyReceiptJobs(workspaceId, scopedPayments, jobs)
    return AuthorizedCollectionSource(scopedPayments, scopedLegacyJobs)
}

internal data class PaymentDisplayModel(
    val id: Long,
    val groupKey: String,
    val originalAmount: Double,
    val isSynced: Boolean,
    val customerName: String,
    val amount: Double,
    val paymentMethod: String,
    val collectedAt: Long,
    val collectorUid: String,
    val collectorName: String,
    val collectorRole: String,
    val notes: String,
    val tractorId: Long = 0L,
    val tractorLabel: String = "",
    val status: String = "ACTIVE",
    val jobEntryId: Long = 0,
    val reversedAt: Long = 0,
    val reversedByUid: String = "",
    val canReverse: Boolean = false,
    val recordedByName: String = "",
    val recordedByUid: String = ""
)

@Composable
private fun CollectionHistoryCard(
    payment: PaymentDisplayModel,
    settings: AppSettingsEntity,
    workspaceMembers: List<WorkspaceMember>,
    partners: List<PartnerEntity>,
    ownerName: String,
    isTamil: Boolean,
    isOwner: Boolean = false,
    onDeleteCollection: ((Long) -> Unit)? = null,
    onReprintPayment: ((PaymentDisplayModel) -> Unit)? = null
) {
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showDetails by remember(payment.id) { mutableStateOf(false) }

    if (showDetails) {
        val dateFormat = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).apply { timeZone = com.example.data.auth.CollectionPolicy.timeZone } }
        AlertDialog(
            onDismissRequest = { showDetails = false },
            title = { Text(if (isTamil) "வசூல் விவரங்கள்" else "Collection Details", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${if (isTamil) "நிலை" else "Status"}: ${payment.status}")
                    Text("${if (isTamil) "வாடிக்கையாளர்" else "Customer"}: ${payment.customerName}")
                    Text("${if (isTamil) "தொகை" else "Amount"}: ${formatInr(payment.originalAmount, settings.currency)}")
                    Text("${if (isTamil) "தேதி" else "Collected"}: ${reportDate(payment.collectedAt, isTamil, "dd MMM yyyy, hh:mm a")}")
                    Text("${if (isTamil) "வசூல் செய்தவர்" else "Collected by"}: ${payment.collectorName}")
                    if (payment.recordedByUid.isNotBlank() && payment.recordedByUid != payment.collectorUid)
                        Text("${if (isTamil) "பதிவு செய்தவர்" else "Recorded by"}: ${payment.recordedByName}")
                    if (payment.originalAmount != payment.amount) Text("Allocated to this job: ${formatInr(payment.amount, settings.currency)}")
                    if (payment.status == "REVERSED") {
                        if (payment.reversedAt > 0) Text("${if (isTamil) "திரும்பப் பெற்ற தேதி" else "Reversed"}: ${dateFormat.format(Date(payment.reversedAt))}")
                        if (payment.reversedByUid.isNotBlank()) Text("${if (isTamil) "திரும்பப் பெற்றவர்" else "Reversed by"}: ${payment.reversedByUid}")
                    }
                    if (payment.notes.isNotBlank()) Text("${if (isTamil) "குறிப்பு" else "Note"}: ${payment.notes}")
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onReprintPayment != null && payment.status == "ACTIVE") {
                        TextButton(
                            onClick = {
                                showDetails = false
                                onReprintPayment(payment)
                            },
                            modifier = Modifier.testTag("btn_detail_reprint_collection_${payment.id}")
                        ) {
                            Text(if (isTamil) "மறுஅச்சு" else "Reprint Receipt", color = DeepSageGreen, fontWeight = FontWeight.Bold)
                        }
                    }
                    TextButton(onClick = { showDetails = false }) { Text(if (isTamil) "மூடு" else "Close") }
                }
            },
            containerColor = Color.White
        )
    }

    if (showDeleteDialog) {
        val dateStr = reportDate(payment.collectedAt, isTamil)
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = {
                Text(
                    text = if (isTamil) "வசூலைத் திரும்பப் பெறவா?" else "Reverse Collection?",
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0F172A)
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "${if (isTamil) "வாடிக்கையாளர்" else "Customer"}: ${payment.customerName}",
                        fontSize = 14.sp,
                        color = Color(0xFF334155)
                    )
                    Text(
                        text = "${if (isTamil) "தொகை" else "Amount"}: +${com.example.ui.components.formatInr(payment.originalAmount, settings.currency)}",
                        fontSize = 14.sp,
                        color = com.example.ui.theme.SuccessPaidGreen,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${if (isTamil) "தேதி" else "Date"}: $dateStr",
                        fontSize = 14.sp,
                        color = Color(0xFF334155)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                    text = if (isTamil) "இந்த வசூல் திரும்பப் பெறப்பட்டு, வாடிக்கையாளர் நிலுவை மீண்டும் கணக்கிடப்படும். வேலைப் பதிவு நீக்கப்படாது." else "This entire collection, including all job allocations, will be reversed and the customer's due recalculated. The job entries will not be deleted.",
                        fontSize = 12.sp,
                        color = Color(0xFF64748B)
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onDeleteCollection?.invoke(payment.id)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = com.example.ui.theme.AlertDueRed)
                ) {
                    Text(
                        text = if (isTamil) "திரும்பப் பெறு" else "Reverse",
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(if (isTamil) "ரத்து செய்" else "Cancel")
                }
            },
            containerColor = Color.White
        )
    }
    val dateTimeStr = formatTruthfulCollectionDate(payment.collectedAt, isTamil = isTamil)
    val shortRef = remember(settings.workspaceId, payment.id) {
        if (payment.id > 0L) com.example.printing.ReceiptReferenceFormatter.paymentReceiptRef(settings.workspaceId, payment.id)
        else com.example.printing.ReceiptReferenceFormatter.workBillRef(settings.workspaceId, -payment.id)
    }

    val hasPartnership = com.example.ui.util.rememberBusinessPartnership(settings.workspaceId, workspaceMembers)
    val collectorDisplay = remember(payment, workspaceMembers, partners, ownerName, isTamil, hasPartnership) {
        val role = RoleUtils.normalizeRole(payment.collectorRole)
        val displayRole = com.example.ui.util.businessDisplayRole(role, hasPartnership)
        val fallbackName = ownerName.ifBlank { RoleUtils.getRoleDisplayName(displayRole, isTamil) }
        val name = payment.collectorName.ifBlank { fallbackName }
        RoleUtils.formatRoleAndName(displayRole, name, isTamil)
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 8.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(DeepSageGreen))
            Box(Modifier.width(1.dp).height(84.dp).background(SoftSageGreen))
        }
        Column(
            modifier = Modifier.weight(1f).clickable { showDetails = true }
                .testTag("collection_history_card_${payment.id}").padding(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Top Row: Short Ref + Sync Label, Amount & Spaced Print / Delete buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (payment.isSynced) shortRef else "$shortRef · ${if (isTamil) "ஒத்திசைவு நிலுவை" else "Recorded offline"}",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextSecondaryDark,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${if (payment.status == "ACTIVE") "+" else ""}${formatInr(payment.amount, settings.currency)}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = if (payment.status == "REVERSED") TextSecondaryDark else SuccessPaidGreen
                    )
                    if (payment.status == "REVERSED") {
                        Text("REVERSED", fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            color = com.example.ui.theme.AlertDueRed,
                            modifier = Modifier.testTag("reversed_collection_${payment.id}"))
                    }
                    if (payment.status == "ACTIVE" && onReprintPayment != null) {
                        IconButton(
                            onClick = { onReprintPayment(payment) },
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("reprint_collection_${payment.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Print,
                                contentDescription = if (isTamil) "வசூல் ரசீது மறுஅச்சு" else "Reprint Collection Receipt",
                                tint = DeepSageGreen,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    if (payment.canReverse && onDeleteCollection != null) {
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = { showDeleteDialog = true },
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("reverse_collection_${payment.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = if (isTamil) "வசூலைத் திரும்பப் பெறு" else "Reverse Collection",
                                tint = com.example.ui.theme.AlertDueRed,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            // Middle Row: Payment Method Chip & Date/Time
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = SoftSageGreen
                ) {
                    Text(
                        text = payment.paymentMethod.ifBlank { "Cash" },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = DeepSageGreen,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                Text(
                    text = dateTimeStr,
                    fontSize = 11.sp,
                    color = TextMutedDark
                )
            }

            // Bottom Row: Collected By Attribution
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = DeepSageGreen,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "${if (isTamil) "வசூல் செய்தவர்" else "Collected by"}: $collectorDisplay",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextSecondaryDark
                )
            }

            if (payment.notes.isNotBlank() && !payment.notes.startsWith("Payment Method:")) {
                Text(
                    text = "${if (isTamil) "குறிப்பு" else "Note"}: ${payment.notes}",
                    fontSize = 11.sp,
                    color = TextMutedDark,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun CollectionJobCard(
    group: CollectionJobHistory, events: List<PaymentDisplayModel>, settings: AppSettingsEntity,
    workspaceMembers: List<WorkspaceMember>, partners: List<PartnerEntity>, ownerName: String,
    isTamil: Boolean, isOwner: Boolean, onDeleteCollection: ((Long) -> Unit)?,
    initiallyExpanded: Boolean = false,
    onReprintPayment: ((PaymentDisplayModel) -> Unit)? = null
) {
    var isExpanded by rememberSaveable(group.key) { mutableStateOf(initiallyExpanded) }
    val job = group.job
    val totals = remember(job) { job?.let {
        com.example.ui.util.FinancialCalculationEngine.calculateSummary(listOf(it), emptyList(), emptyList(),
            com.example.ui.util.FinancialScope(workspaceId = it.workspaceId))
    } }
    val identifierTag = group.jobId?.toString() ?: events.firstOrNull()?.id?.toString() ?: group.key

    Card(Modifier.fillMaxWidth().testTag("collection_job_card_${group.key}"), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = SageCardBg),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Compact Header Row: Customer Name & Work Type + Expand/Collapse Control
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("collection_card_header_${group.key}"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = job?.customerName?.ifBlank { null } ?: events.first().customerName,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = ForestGreenHeader,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (group.jobId != null) job?.workType?.takeIf { it.isNotBlank() }
                            ?: if (isTamil) "வேலை" else "Job"
                            else if (isTamil) "இணைக்கப்படாத வசூல்" else "Unlinked collection",
                        fontSize = 12.sp,
                        color = TextSecondaryDark
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "${events.size} ${if (events.size == 1) (if (isTamil) "பணம்" else "payment") else (if (isTamil) "பணங்கள்" else "payments")}",
                        fontSize = 11.sp,
                        color = TextMutedDark
                    )
                    IconButton(
                        onClick = { isExpanded = !isExpanded },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("expand_job_card_$identifierTag")
                    ) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (isExpanded) "Collapse collection history" else "Expand collection history",
                            tint = DeepSageGreen
                        )
                    }
                }
            }

            // Collection dates are independent of when the original job was worked.
            if (job != null) {
                Text(RoleUtils.getCreatedByDisplay(job, workspaceMembers, partners, isTamil),
                    fontSize = 11.sp, color = TextSecondaryDark)
                Text(
                    text = RoleUtils.getEntryForDisplay(job, workspaceMembers, partners, isTamil)
                        ?: if (isTamil) "வேலை இயக்குபவர்: அடையாளம் கிடைக்கவில்லை" else "Entry for Operator: Attribution unavailable",
                    fontSize = 11.sp, color = TextSecondaryDark, modifier = Modifier.testTag("collection_entry_for_$identifierTag")
                )
            }
            val latestCollection = events.maxOf { it.collectedAt }
            Text(
                text = "${if (isTamil) "சமீபத்திய வசூல்" else "Latest matching collection"}: ${formatTruthfulCollectionDate(latestCollection, isTamil = isTamil)}",
                fontSize = 11.sp, color = TextSecondaryDark
            )
            if (job != null) Text(
                text = "${if (isTamil) "வேலை தேதி" else "Work date"}: ${reportDate(job.startTimeMillis, isTamil)}",
                fontSize = 11.sp, color = TextMutedDark
            )
            Text(
                text = "${if (isTamil) "பொருந்திய தொகை" else "Matching payments"}: ${formatInr(events.sumOf { it.amount }, settings.currency)}",
                fontSize = 11.sp, color = TextSecondaryDark
            )
            if (job?.isSynced == false) {
                Text(
                    text = if (isTamil) "ஒத்திசைக்காத மாற்றங்கள் உள்ளன" else "Includes pending changes",
                    fontSize = 11.sp,
                    color = TextSecondaryDark
                )
            }

            // Summary Totals: Billed, Collected, Outstanding (always visible in compact state)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (isTamil) "மொத்தம்" else "Billed", fontSize = 11.sp, color = TextSecondaryDark)
                    Text(totals?.let { formatInr(it.totalRecorded, settings.currency) } ?: "—", fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f)) {
                    Text(if (isTamil) "வேலை மொத்த வசூல்" else "Job total collected", fontSize = 11.sp, color = TextSecondaryDark)
                    Text(totals?.let { formatInr(it.totalReceived, settings.currency) } ?: "—", fontWeight = FontWeight.Bold, color = SuccessPaidGreen)
                }
                Column(Modifier.weight(1f)) {
                    val dueAmt = totals?.totalDue ?: 0.0
                    val isFullyPaid = totals != null && dueAmt <= 0.005
                    Text(if (isTamil) "நிலுவை" else "Outstanding", fontSize = 11.sp, color = TextSecondaryDark)
                    Text(
                        text = when {
                            totals == null -> "—"
                            isFullyPaid -> if (isTamil) "முழுவதும் செலுத்தப்பட்டது · ${formatInr(0.0, settings.currency)}" else "Paid · ${formatInr(0.0, settings.currency)}"
                            else -> formatInr(dueAmt, settings.currency)
                        },
                        fontWeight = FontWeight.Bold,
                        color = if (isFullyPaid) SuccessPaidGreen else com.example.ui.theme.AlertDueRed
                    )
                }
            }
            if (job == null) {
                Text(
                    text = if (isTamil) "வேலை விவரங்கள் கிடைக்கவில்லை; வசூல் வரலாறு தக்கவைக்கப்பட்டுள்ளது." else
                        "Job details unavailable; payment history retained.",
                    fontSize = 11.sp,
                    color = TextMutedDark
                )
            }
            if (group.allocationNeedsReview) {
                Text(
                    text = "Payment allocation unavailable; original collection retained.",
                    fontSize = 11.sp,
                    color = com.example.ui.theme.AlertDueRed
                )
            }

            // Expanded Payment Timeline Section (only displayed when expanded)
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(
                        color = DeepSageGreen.copy(alpha = 0.25f),
                        thickness = 1.dp,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                    Text(
                        text = if (isTamil) "கட்டண காலவரிசை" else "Payment timeline · oldest first",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = DeepSageGreen
                    )
                    events.sortedWith(compareBy<PaymentDisplayModel> { it.collectedAt.takeIf { time -> time > 0 } ?: Long.MAX_VALUE }.thenBy { it.id }).forEach { payment ->
                        androidx.compose.runtime.key(payment.id) {
                            CollectionHistoryCard(payment, settings, workspaceMembers, partners, ownerName, isTamil, isOwner, onDeleteCollection, onReprintPayment)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionCustomerCard(
    group: CustomerCollectionGroup,
    displayByPaymentId: Map<Long, PaymentDisplayModel>,
    settings: AppSettingsEntity,
    workspaceMembers: List<WorkspaceMember>,
    partners: List<PartnerEntity>,
    ownerName: String,
    isTamil: Boolean,
    isOwner: Boolean,
    onDeleteCollection: ((Long) -> Unit)?,
    onReprintPayment: ((PaymentDisplayModel) -> Unit)? = null
) {
    var isExpanded by rememberSaveable(group.key) { mutableStateOf(false) }
    val idTag = group.customerId?.toString() ?: group.key
    val isPaidOff = group.remainingDue <= 0.005

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("collection_customer_card_$idTag"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.customerName,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = ForestGreenHeader,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isTamil)
                            "${group.timelineOldestFirst.size} வசூல் பதிவுகள் · சமீபத்தியது: ${formatTruthfulCollectionDate(group.latestCollectedAt, isTamil = true)}"
                        else
                            "${group.timelineOldestFirst.size} ${if (group.timelineOldestFirst.size == 1) "payment" else "payments"} · Latest: ${formatTruthfulCollectionDate(group.latestCollectedAt, isTamil = false)}",
                        fontSize = 11.5.sp,
                        color = TextSecondaryDark
                    )
                }
                IconButton(
                    onClick = { isExpanded = !isExpanded },
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("expand_customer_card_$idTag")
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isExpanded) "Collapse customer timeline" else "Expand customer timeline",
                        tint = DeepSageGreen
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (isTamil) "மொத்த பில்" else "Total Billed", fontSize = 11.sp, color = TextSecondaryDark)
                    Text(
                        text = if (group.jobCount > 0) formatInr(group.totalBilled, settings.currency) else "—",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        color = Color(0xFF0F172A)
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(if (isTamil) "வசூலித்தது" else "Collected", fontSize = 11.sp, color = TextSecondaryDark)
                    Text(
                        text = formatInr(group.matchingCollected, settings.currency),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        color = SuccessPaidGreen
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(if (isTamil) "பாக்கி" else "Balance Due", fontSize = 11.sp, color = TextSecondaryDark)
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isPaidOff) SuccessPaidGreenBg else Color(0xFFFEF2F2),
                        modifier = Modifier.testTag("customer_due_badge_$idTag")
                    ) {
                        Text(
                            text = if (isPaidOff) {
                                if (isTamil) "செலுத்தியது · ${formatInr(0.0, settings.currency)}" else "Paid · ${formatInr(0.0, settings.currency)}"
                            } else {
                                formatInr(group.remainingDue, settings.currency)
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isPaidOff) SuccessPaidGreen else com.example.ui.theme.AlertDueRed,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(
                        color = DeepSageGreen.copy(alpha = 0.2f),
                        thickness = 1.dp,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                    Text(
                        text = if (isTamil) "முழு கட்டண காலவரிசை · பழையவை முதலில்" else "Complete payment timeline · oldest first",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = DeepSageGreen
                    )
                    group.timelineOldestFirst.forEach { item ->
                        val p = item.payment
                        val displayModel = displayByPaymentId[p.id]?.copy(amount = item.displayAmount) ?: PaymentDisplayModel(
                            id = p.id,
                            groupKey = group.key,
                            originalAmount = p.amount,
                            isSynced = p.isSynced,
                            customerName = p.customerName.ifBlank { group.customerName },
                            amount = item.displayAmount,
                            paymentMethod = p.paymentMethod,
                            collectedAt = p.collectedAt,
                            collectorUid = p.collectorUid.ifBlank { p.collectedByUid },
                            collectorName = p.collectorName.ifBlank { p.collectedByName },
                            collectorRole = p.collectorRole.ifBlank { p.collectedByRole },
                            notes = p.notes,
                            tractorId = p.tractorId,
                            tractorLabel = p.tractorLabel,
                            status = p.status,
                            jobEntryId = p.jobEntryId,
                            reversedAt = p.reversedAt,
                            reversedByUid = p.reversedByUid
                        )
                        androidx.compose.runtime.key(p.id) {
                            CollectionHistoryCard(
                                payment = displayModel,
                                settings = settings,
                                workspaceMembers = workspaceMembers,
                                partners = partners,
                                ownerName = ownerName,
                                isTamil = isTamil,
                                isOwner = isOwner,
                                onDeleteCollection = onDeleteCollection,
                                onReprintPayment = onReprintPayment
                            )
                        }
                    }
                }
            }
        }
    }
}

