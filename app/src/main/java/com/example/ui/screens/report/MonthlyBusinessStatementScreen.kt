package com.example.ui.screens.report

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.auth.RoleUtils
import com.example.data.entity.AppSettingsEntity
import com.example.data.reporting.ReportFilterCriteria
import com.example.data.reporting.ReportPeriodMode
import com.example.data.reporting.ReportPeriodSpec
import com.example.data.reporting.ReportTimeZone
import com.example.data.reporting.ReportingProjectionEngine
import com.example.data.reporting.ReportingSnapshotInput
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.components.PdfOptionsDialog
import com.example.ui.components.ReportPeriodDialog
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.ReportPeriod
import com.example.ui.util.reportDay
import java.util.Calendar

@Composable
fun MonthlyBusinessStatementScreen(
    snapshotInput: ReportingSnapshotInput,
    initialPeriodSpec: ReportPeriodSpec = ReportPeriodSpec.defaultCurrentIstMonth(),
    onPeriodSpecChanged: (ReportPeriodSpec) -> Unit = {}
) {
    val isTamil = snapshotInput.isTamil
    val context = LocalContext.current
    var periodSpec by remember(snapshotInput.workspaceId) { mutableStateOf(initialPeriodSpec) }
    var selectedPartnerUid by remember(snapshotInput.workspaceId) { mutableStateOf<String?>(null) }
    var periodMenuOpen by remember { mutableStateOf(false) }
    var dialogPeriod by remember { mutableStateOf<ReportPeriod?>(null) }
    var yearPickerOpen by remember { mutableStateOf(false) }
    var showPdfDialog by remember { mutableStateOf(false) }

    val partnerChoices = remember(snapshotInput.workspaceId, snapshotInput.workspaceMembers) {
        snapshotInput.workspaceMembers
            .filter {
                it.workspaceId == snapshotInput.workspaceId &&
                    it.uid.isNotBlank() &&
                    RoleUtils.normalizeRole(it.role) in setOf(RoleUtils.ROLE_OWNER, RoleUtils.ROLE_PARTNER)
            }
            .distinctBy { it.uid }
    }

    LaunchedEffect(snapshotInput.workspaceId, partnerChoices) {
        if (selectedPartnerUid != null && partnerChoices.none { it.uid == selectedPartnerUid }) {
            selectedPartnerUid = null
        }
    }

    val statement = remember(snapshotInput, periodSpec, selectedPartnerUid) {
        ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = snapshotInput,
            periodSpec = periodSpec,
            filterCriteria = ReportFilterCriteria(partnerUid = selectedPartnerUid)
        )
    }

    val selectedPartnerLabel = remember(selectedPartnerUid, partnerChoices, isTamil) {
        if (selectedPartnerUid == null) {
            if (isTamil) "அனைத்து பங்குதாரர்கள்" else "All Partners"
        } else {
            val m = partnerChoices.firstOrNull { it.uid == selectedPartnerUid }
            m?.displayName?.ifBlank { null } ?: m?.phoneNumber ?: selectedPartnerUid.orEmpty()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF6F8F6))
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("monthly_business_statement_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF072D18)),
                    modifier = Modifier.fillMaxWidth().testTag("monthly_statement_header_card")
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = if (isTamil) "மாதாந்திர வணிக அறிக்கை" else "Monthly Business Statement",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = if (isTamil) "உறுதிப்படுத்தப்பட்ட வேலை, வசூல், செலவு & பண இருப்பு" else "Confirmed work, collections, funding & cash reconciliation",
                            fontSize = 12.sp,
                            color = Color(0xFFA5D6A7)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color.White,
                                    border = BorderStroke(1.dp, Color(0xFF86EFAC)),
                                    modifier = Modifier
                                        .clickable { periodMenuOpen = true }
                                        .testTag("statement_period_selector")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CalendarMonth,
                                            contentDescription = null,
                                            tint = Color(0xFF15803D),
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = statement.metadata.period.label(isTamil),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF0F172A)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.Default.KeyboardArrowDown,
                                            contentDescription = null,
                                            tint = Color(0xFF15803D),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                DropdownMenu(expanded = periodMenuOpen, onDismissRequest = { periodMenuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text(if (isTamil) "மாதம் & ஆண்டு" else "Month & Year") },
                                        modifier = Modifier.testTag("statement_period_MONTH_YEAR"),
                                        onClick = {
                                            periodMenuOpen = false
                                            dialogPeriod = ReportPeriod.MONTH_YEAR
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (isTamil) "ஆண்டு" else "Yearly") },
                                        modifier = Modifier.testTag("statement_period_YEARLY"),
                                        onClick = {
                                            periodMenuOpen = false
                                            yearPickerOpen = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (isTamil) "குறிப்பிட்ட தேதி" else "Specific Date") },
                                        modifier = Modifier.testTag("statement_period_SPECIFIC_DATE"),
                                        onClick = {
                                            periodMenuOpen = false
                                            val curCal = ReportTimeZone.calendar(
                                                periodSpec.anchorMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
                                            )
                                            android.app.DatePickerDialog(
                                                context,
                                                { _, y, m, d ->
                                                    val updated = ReportPeriodSpec.forDay(y, m + 1, d)
                                                    periodSpec = updated
                                                    onPeriodSpecChanged(updated)
                                                },
                                                curCal.get(Calendar.YEAR),
                                                curCal.get(Calendar.MONTH),
                                                curCal.get(Calendar.DAY_OF_MONTH)
                                            ).show()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (isTamil) "தேதி வரம்பு" else "Custom Date Range") },
                                        modifier = Modifier.testTag("statement_period_CUSTOM_RANGE"),
                                        onClick = {
                                            periodMenuOpen = false
                                            dialogPeriod = ReportPeriod.CUSTOM_RANGE
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (isTamil) "அனைத்து காலம்" else "All Time") },
                                        modifier = Modifier.testTag("statement_period_OVERALL"),
                                        onClick = {
                                            periodMenuOpen = false
                                            val updated = ReportPeriodSpec.overall()
                                            periodSpec = updated
                                            onPeriodSpecChanged(updated)
                                        }
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { showPdfDialog = true },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, Color(0xFF86EFAC)),
                                    colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("btn_export_monthly_statement_pdf")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PictureAsPdf,
                                        contentDescription = "Export PDF or Excel",
                                        tint = Color(0xFFDC2626),
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "PDF / Excel",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF0F172A),
                                        maxLines = 1
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0xFF0F5132)
                                ) {
                                    Text(
                                        text = "IST",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFA5D6A7),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (partnerChoices.size > 1) {
                item {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().testTag("statement_partner_filter_row")
                    ) {
                        item {
                            FilterChip(
                                selected = selectedPartnerUid == null,
                                onClick = { selectedPartnerUid = null },
                                label = { Text(if (isTamil) "அனைத்து பங்குதாரர்கள்" else "All Partners") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF0F5132),
                                    selectedLabelColor = Color.White
                                ),
                                modifier = Modifier.testTag("statement_partner_all")
                            )
                        }
                        items(partnerChoices, key = { it.uid }) { member ->
                            val label = member.displayName?.ifBlank { null } ?: member.phoneNumber ?: member.uid
                            FilterChip(
                                selected = selectedPartnerUid == member.uid,
                                onClick = { selectedPartnerUid = member.uid },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF0F5132),
                                    selectedLabelColor = Color.White
                                ),
                                modifier = Modifier.testTag("statement_partner_${member.uid}")
                            )
                        }
                    }
                }
            }

            item { StatementProfitabilityCard(statement, snapshotInput.currency, isTamil) }
            item { StatementWorkAndCollectionsCard(statement, snapshotInput.currency, isTamil) }
            item { StatementExpensesFundingCard(statement, snapshotInput.currency, isTamil) }
            item { StatementCashReconciliationCard(statement, snapshotInput.currency, isTamil) }
            item { StatementPartnerAccountsCard(statement, snapshotInput.currency, isTamil) }
            item { StatementReceivablesAndDisclosuresCard(statement, snapshotInput.currency, isTamil) }
        }
    }

    dialogPeriod?.let { period ->
        val (curY, curM, curD) = ReportTimeZone.currentDate()
        val initial = when (period) {
            ReportPeriod.MONTH_YEAR -> {
                val targetY = if (periodSpec.year > 0) periodSpec.year else curY
                val targetM = if (periodSpec.month in 1..12) periodSpec.month else curM
                ReportDateFilter(ReportPeriod.MONTH_YEAR, reportDay(targetY, targetM - 1, 1))
            }
            ReportPeriod.CUSTOM_RANGE -> {
                val todayMs = reportDay(curY, curM - 1, curD)
                val s = periodSpec.customStartMillis.takeIf { it > 0L } ?: todayMs
                val e = periodSpec.customEndMillis.takeIf { it > 0L } ?: todayMs
                ReportDateFilter(ReportPeriod.CUSTOM_RANGE, s, e)
            }
            else -> ReportDateFilter(period, reportDay(curY, curM - 1, curD))
        }
        ReportPeriodDialog(
            initial = initial,
            isTamil = isTamil,
            onDismiss = { dialogPeriod = null },
            onApply = { filter ->
                val updated = ReportingProjectionEngine.periodSpecFromDateFilter(filter)
                periodSpec = updated
                onPeriodSpecChanged(updated)
                dialogPeriod = null
            }
        )
    }

    if (showPdfDialog) {
        val pdfSettings = remember(snapshotInput) {
            AppSettingsEntity(
                workspaceId = snapshotInput.workspaceId,
                businessName = snapshotInput.businessName,
                currency = snapshotInput.currency,
                language = if (isTamil) "ta" else "en"
            )
        }
        val filterDesc = remember(statement.metadata.period, selectedPartnerLabel, isTamil) {
            "${statement.metadata.period.label(isTamil)} • ${if (isTamil) "பங்குதாரர்" else "Partner"}: $selectedPartnerLabel"
        }
        fun buildStatementPdf() = if (selectedPartnerUid != null) {
            PdfGeneratorHelper.generatePartnerAccountStatementPdf(
                context = context,
                settings = pdfSettings,
                statement = statement,
                partnerUid = selectedPartnerUid
            )
        } else {
            PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(
                context = context,
                settings = pdfSettings,
                snapshot = statement,
                appliedFiltersLabel = filterDesc
            )
        }

        fun buildStatementExcel() = if (selectedPartnerUid != null) {
            com.example.excel.ExcelGeneratorHelper.generatePartnerAccountStatementExcel(
                context = context,
                settings = pdfSettings,
                statement = statement,
                partnerUid = selectedPartnerUid
            )
        } else {
            com.example.excel.ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(
                context = context,
                settings = pdfSettings,
                snapshot = statement,
                appliedFiltersLabel = filterDesc
            )
        }

        PdfOptionsDialog(
            title = if (selectedPartnerUid != null) {
                if (isTamil) "பங்குதாரர் கணக்கு அறிக்கை (PDF / Excel)" else "Partner Account Statement (PDF / Excel)"
            } else {
                if (isTamil) "மாதாந்திர வணிக அறிக்கை (PDF / Excel)" else "Monthly Business Statement (PDF / Excel)"
            },
            subtitle = if (isTamil) "உறுதிப்படுத்தப்பட்ட அறிக்கையை PDF அல்லது Excel (.xlsx) ஆக பகிரவும் / சேமிக்கவும்" else "Share or download confirmed statement as multi-page PDF or 11-sheet Excel (.xlsx)",
            isTamil = isTamil,
            onSharePdf = {
                buildStatementPdf()?.let {
                    PdfGeneratorHelper.sharePdf(context, it, "Business Statement - ${snapshotInput.businessName}")
                }
                showPdfDialog = false
            },
            onDownloadPdf = {
                buildStatementPdf()?.let {
                    val baseName = if (selectedPartnerUid != null) "Partner_Account_Statement" else "Monthly_Business_Statement"
                    PdfGeneratorHelper.downloadPdfToDownloads(context, it, "${baseName}_${System.currentTimeMillis()}", isTamil)
                }
                showPdfDialog = false
            },
            onShareExcel = {
                buildStatementExcel()?.let {
                    com.example.excel.ExcelGeneratorHelper.shareExcel(context, it, "Business Statement (.xlsx) - ${snapshotInput.businessName}")
                }
                showPdfDialog = false
            },
            onDownloadExcel = {
                buildStatementExcel()?.let {
                    val baseName = if (selectedPartnerUid != null) "Partner_Account_Statement" else "Monthly_Business_Statement"
                    com.example.excel.ExcelGeneratorHelper.downloadExcelToDownloads(context, it, "${baseName}_${System.currentTimeMillis()}", isTamil)
                }
                showPdfDialog = false
            },
            onDismiss = { showPdfDialog = false }
        )
    }

    if (yearPickerOpen) {
        val currentIstYear = ReportTimeZone.currentDate().first
        val initYear = periodSpec.year.takeIf { it > 0 } ?: currentIstYear
        StatementYearDialog(
            initialYear = initYear,
            isTamil = isTamil,
            onDismiss = { yearPickerOpen = false },
            onApply = { chosenYear ->
                val updated = ReportPeriodSpec.forYear(chosenYear)
                periodSpec = updated
                onPeriodSpecChanged(updated)
                yearPickerOpen = false
            }
        )
    }
}

@Composable
private fun StatementYearDialog(
    initialYear: Int,
    isTamil: Boolean,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit
) {
    var year by remember { mutableStateOf(initialYear) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isTamil) "ஆண்டைத் தேர்ந்தெடுக்கவும்" else "Select Year") },
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.TextButton(
                    onClick = { year-- },
                    modifier = Modifier.testTag("statement_year_prev")
                ) { Text("◀") }
                Text(
                    text = year.toString(),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("statement_year_label")
                )
                androidx.compose.material3.TextButton(
                    onClick = { year++ },
                    modifier = Modifier.testTag("statement_year_next")
                ) { Text("▶") }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                onClick = { onApply(year) },
                modifier = Modifier.testTag("statement_year_apply")
            ) { Text(if (isTamil) "பயன்படுத்து" else "Apply") }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text(if (isTamil) "ரத்து" else "Cancel")
            }
        }
    )
}
