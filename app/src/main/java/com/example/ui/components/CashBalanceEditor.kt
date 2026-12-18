package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material.icons.filled.SwapVert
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.firebase.BalanceDisplayPolicy
import com.example.data.firebase.CashBalanceState
import com.example.ui.util.CashAdjustmentStructuredReason
import com.example.ui.util.CashConfirmationLocalStore
import com.example.ui.util.CashConfirmationRecord
import java.util.UUID

/**
 * Compatibility router that opens either the focused [AdjustCashBalanceDialog]
 * or the read-only [CashAdjustmentHistoryDialog].
 */
@Composable
fun CashBalanceEditor(
    state: CashBalanceState,
    calculatedBalance: Double,
    isTamil: Boolean,
    online: Boolean,
    canEdit: Boolean,
    onDismiss: () -> Unit,
    onSave: (Long, Long, Long, String, String, (String?) -> Unit) -> Unit,
    initialTargetPaise: Long? = null,
    confirmations: List<CashConfirmationRecord>? = null,
    focusHistoryInitially: Boolean = false
) {
    if (focusHistoryInitially || !canEdit) {
        CashAdjustmentHistoryDialog(
            state = state,
            calculatedBalance = calculatedBalance,
            isTamil = isTamil,
            onDismiss = onDismiss
        )
    } else {
        AdjustCashBalanceDialog(
            state = state,
            calculatedBalance = calculatedBalance,
            isTamil = isTamil,
            online = online,
            onDismiss = onDismiss,
            onSave = onSave,
            initialTargetPaise = initialTargetPaise
        )
    }
}

/**
 * Phase 5 — Focused Adjust Cash Balance modal.
 * Contains ONLY cash adjustment inputs (Current balance, New cash amount, Reason, optional note,
 * live difference, live new available amount, Cancel, Save) with zero confirmation or history feed clutter.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdjustCashBalanceDialog(
    state: CashBalanceState,
    calculatedBalance: Double,
    isTamil: Boolean,
    online: Boolean,
    onDismiss: () -> Unit,
    onSave: (Long, Long, Long, String, String, (String?) -> Unit) -> Unit,
    initialTargetPaise: Long? = null
) {
    val latestBase = BalanceDisplayPolicy.parsePaise(
        java.math.BigDecimal.valueOf(calculatedBalance)
            .setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
    )
    val base = remember { latestBase }
    val revision = remember { state.revision }
    val changed = base != latestBase || revision != state.revision
    val operationId = remember { UUID.randomUUID().toString() }
    val currentPaise = base + state.totalAdjustmentPaise
    var amount by remember { mutableStateOf(BalanceDisplayPolicy.amount(initialTargetPaise ?: currentPaise)) }
    var selectedReasonType by remember { mutableStateOf<CashAdjustmentStructuredReason?>(null) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    val effectiveReason = remember(selectedReasonType, note) {
        selectedReasonType?.buildAuditReason(note) ?: note.trim()
    }
    val target = runCatching { BalanceDisplayPolicy.parsePaise(amount) }.getOrNull()
    val valid = target != null && target != currentPaise &&
        runCatching { BalanceDisplayPolicy.reason(effectiveReason) }.isSuccess

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(24.dp),
        containerColor = Color.White,
        tonalElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("adjust_cash_balance_dialog"),
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isTamil) "ரொக்கத்தை சரிசெய்" else "Adjust Cash Balance",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { if (!busy) onDismiss() },
                    modifier = Modifier.testTag("adjust_cash_close")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = if (isTamil) "மூடு" else "Close",
                        tint = Color(0xFF1F2937),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (isTamil) "இந்தத் திருத்தம் கையில் உள்ள வணிக ரொக்கத்தை மட்டும் மாற்றும். வாடிக்கையாளர் பாக்கி, வசூல் மற்றும் லாபம் மாறாது."
                    else "Updates Available Business Balance only. Customer dues, recorded collections, and earned profit stay unchanged.",
                    fontSize = 12.5.sp,
                    color = Color(0xFF4B5563),
                    lineHeight = 17.sp
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFF8FAFC),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (isTamil) "தற்போதைய வணிக ரொக்கம்" else "Current Available Business Balance",
                                fontSize = 12.sp,
                                color = Color(0xFF475569),
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Text(
                                text = formatInr(currentPaise / 100.0),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF072D18),
                                modifier = Modifier.testTag("adjust_cash_current_balance")
                            )
                        }
                        if (target != null) {
                            val deltaPaise = target - currentPaise
                            val deltaColor = when {
                                deltaPaise > 0 -> Color(0xFF16A34A)
                                deltaPaise < 0 -> Color(0xFFDC2626)
                                else -> Color(0xFF111827)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (isTamil) "திருத்த வேறுபாடு" else "Adjustment difference",
                                    fontSize = 12.sp,
                                    color = Color(0xFF475569)
                                )
                                Text(
                                    text = (if (deltaPaise > 0) "+" else "") + formatInr(deltaPaise / 100.0),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = deltaColor,
                                    modifier = Modifier.testTag("adjust_cash_difference")
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (isTamil) "புதிய கிடைக்கும் தொகை" else "New available amount",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF0F172A)
                                )
                                Text(
                                    text = formatInr(target / 100.0),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF072D18),
                                    modifier = Modifier.testTag("adjust_cash_new_amount")
                                )
                            }
                        }
                    }
                }

                if (!state.enabled) {
                    Text(
                        text = if (isTamil) "அனைத்து பங்குதாரர் செயலிகளும் புதுப்பிக்கப்பட்ட பின் பாதுகாப்பான செயலாக்கம் தேவை. இதுவரை எந்த இருப்பும் மாற்றப்படவில்லை."
                        else "Activation is required after all partner apps are updated. No cash balance has been changed.",
                        fontSize = 12.5.sp,
                        color = Color(0xFFD97706)
                    )
                }

                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    enabled = !busy && state.enabled,
                    label = {
                        Text(
                            text = if (isTamil) "புதிய ரொக்கத் தொகை" else "New cash amount",
                            fontSize = 13.sp
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF16A34A),
                        unfocusedBorderColor = Color(0xFF86EFAC),
                        focusedContainerColor = Color(0xFFF0FDF4),
                        unfocusedContainerColor = Color(0xFFF9FDF9),
                        focusedTextColor = Color(0xFF111827),
                        unfocusedTextColor = Color(0xFF111827),
                        focusedLabelColor = Color(0xFF16A34A),
                        unfocusedLabelColor = Color(0xFF374151)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cash_balance_amount"),
                    singleLine = true
                )

                Text(
                    text = if (isTamil) "காரணத்தைத் தேர்ந்தெடுக்கவும்" else "Reason",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF334155)
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CashAdjustmentStructuredReason.entries.forEach { option ->
                        val selected = selectedReasonType == option
                        FilterChip(
                            selected = selected,
                            onClick = {
                                selectedReasonType = if (selected) null else option
                            },
                            label = {
                                Text(
                                    text = option.label(isTamil),
                                    fontSize = 11.5.sp
                                )
                            },
                            modifier = Modifier.testTag("cash_reason_chip_${option.code.lowercase()}")
                        )
                    }
                }

                if (selectedReasonType?.suggestMissingTransaction == true) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFFEF3C7),
                        border = BorderStroke(1.dp, Color(0xFFFCD34D)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cash_missing_tx_guidance")
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = Color(0xFFB45309),
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (isTamil)
                                    "ஒரு செலவு, வசூல் அல்லது பணம் எடுப்பு விடுபட்டிருந்தால், முதலில் அந்தப் பதிவை நேரடியாக சேர்ப்பது சிறந்தது."
                                else
                                    "Tip: If an expense, collection, or withdrawal was missed, recording that entry directly keeps reports accurate.",
                                fontSize = 12.sp,
                                color = Color(0xFF92400E),
                                lineHeight = 16.sp
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    enabled = !busy && state.enabled,
                    label = {
                        Text(
                            text = if (selectedReasonType != null && selectedReasonType != CashAdjustmentStructuredReason.OTHER) {
                                if (isTamil) "குறிப்பு (விருப்பம்)" else "Optional note"
                            } else {
                                if (isTamil) "காரணம் (கட்டாயம்)" else "Reason or note (required)"
                            },
                            fontSize = 13.sp
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF072D18),
                        unfocusedBorderColor = Color(0xFFD1D5DB),
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                        focusedTextColor = Color(0xFF111827),
                        unfocusedTextColor = Color(0xFF111827),
                        focusedLabelColor = Color(0xFF072D18),
                        unfocusedLabelColor = Color(0xFF374151)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cash_balance_reason"),
                    maxLines = 3
                )

                if (changed) {
                    Text(
                        text = if (isTamil) "இருப்பு மாறியுள்ளது. மூடிவிட்டு மீண்டும் திறந்து சரிபார்க்கவும்."
                        else "The balance changed. Close and reopen to review the latest amount.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (state.enabled && (!online || !state.confirmed)) {
                    Text(
                        text = if (isTamil) "சேமிக்க இணைய இணைப்பும் சேவையக உறுதிப்படுத்தலும் தேவை."
                        else "Saving requires internet and a synced cash balance.",
                        fontSize = 12.sp,
                        color = Color(0xFFD97706)
                    )
                }

                if (error.isNotBlank()) {
                    Text(text = error, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.error)
                }
                if (state.error.isNotBlank()) {
                    Text(text = state.error, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy,
                modifier = Modifier.testTag("adjust_cash_cancel")
            ) {
                Text(
                    text = if (isTamil) "ரத்து செய்" else "Cancel",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF475569)
                )
            }
        },
        confirmButton = {
            val canSave = valid && !busy && !changed && online && state.enabled && state.loaded && state.confirmed
            Button(
                modifier = Modifier.testTag("cash_balance_save"),
                enabled = canSave,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF072D18),
                    contentColor = Color.White,
                    disabledContainerColor = Color(0xFFE5E7EB),
                    disabledContentColor = Color(0xFF9CA3AF)
                ),
                shape = RoundedCornerShape(10.dp),
                onClick = {
                    busy = true
                    error = ""
                    onSave(requireNotNull(target), base, revision, effectiveReason, operationId) { failure ->
                        busy = false
                        if (failure == null) onDismiss() else error = failure
                    }
                }
            ) {
                Text(
                    text = if (busy) (if (isTamil) "சேமிக்கிறது…" else "Saving…") else (if (isTamil) "சேமி" else "Save"),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    )
}

/**
 * Phase 5 — Pure read-only Cash Adjustment History modal.
 * Shows every historical cash adjustment (Previous, New, Difference, Changed by, IST Date & time,
 * verbatim Reason) plus PDF & Excel export, with ZERO editable inputs, Save, or Confirm Cash controls.
 */
@Composable
fun CashAdjustmentHistoryDialog(
    state: CashBalanceState,
    calculatedBalance: Double,
    isTamil: Boolean,
    onDismiss: () -> Unit
) {
    val localContext = LocalContext.current
    val sortedEdits = remember(state.edits) { state.edits.sortedByDescending { it.revision } }
    var showAuditPdfDialog by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = Color.White,
        tonalElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("cash_adjustment_history_dialog"),
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = null,
                        tint = Color(0xFF072D18),
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = if (isTamil) "பண திருத்த வரலாறு" else "Cash Adjustment History",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF111827)
                    )
                }
                OutlinedButton(
                    onClick = { showAuditPdfDialog = true },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_export_cash_audit_pdf")
                ) {
                    Text(
                        text = "PDF / Excel",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF072D18),
                        maxLines = 1
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (state.error.isNotBlank()) {
                    Text(text = state.error, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.error)
                }

                if (sortedEdits.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFF8FAFC),
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cash_history_empty_state")
                    ) {
                        Text(
                            text = if (isTamil) "இதுவரை பண இருப்புத் திருத்தங்கள் எதுவும் இல்லை."
                            else "No cash adjustments recorded yet.",
                            fontSize = 13.sp,
                            color = Color(0xFF64748B),
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                } else {
                    sortedEdits.forEach { edit ->
                        val time = remember(edit.confirmedAt) {
                            java.text.SimpleDateFormat("dd MMM yyyy, hh:mm a 'IST'", java.util.Locale.ENGLISH).apply {
                                timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
                            }.format(java.util.Date(edit.confirmedAt))
                        }

                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFE5E7EB)),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cash_history_entry_${edit.revision}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (edit.deltaPaise < 0) Color(0xFFFEE2E2) else Color(0xFFDCFCE7)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SwapVert,
                                        contentDescription = null,
                                        tint = if (edit.deltaPaise < 0) Color(0xFFDC2626) else Color(0xFF16A34A),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = if (isTamil) "முந்தையது: ${formatInr(edit.beforePaise / 100.0)}"
                                            else "Previous: ${formatInr(edit.beforePaise / 100.0)}",
                                            fontSize = 12.sp,
                                            color = Color(0xFF475569)
                                        )
                                        Text(
                                            text = if (isTamil) "புதியது: ${formatInr(edit.afterPaise / 100.0)}"
                                            else "New: ${formatInr(edit.afterPaise / 100.0)}",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF111827)
                                        )
                                    }

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = if (isTamil) "வேறுபாடு: " else "Difference: ",
                                            fontSize = 12.5.sp,
                                            color = Color(0xFF4B5563)
                                        )
                                        val (diffBg, diffTextColor) = when {
                                            edit.deltaPaise < 0 -> Color(0xFFFEE2E2) to Color(0xFFDC2626)
                                            edit.deltaPaise > 0 -> Color(0xFFDCFCE7) to Color(0xFF16A34A)
                                            else -> Color(0xFFF3F4F6) to Color(0xFF374151)
                                        }
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(diffBg)
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = (if (edit.deltaPaise > 0) "+" else "") + formatInr(edit.deltaPaise / 100.0),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = diffTextColor
                                            )
                                        }
                                    }

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PersonOutline,
                                            contentDescription = null,
                                            tint = Color(0xFF6B7280),
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = if (isTamil) "மாற்றியவர்: ${edit.actorName.ifBlank { edit.actorUid }} · $time"
                                            else "Changed by ${edit.actorName.ifBlank { edit.actorUid }} · $time",
                                            fontSize = 11.5.sp,
                                            color = Color(0xFF6B7280)
                                        )
                                    }

                                    if (edit.reason.isNotBlank()) {
                                        Row(
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Description,
                                                contentDescription = null,
                                                tint = Color(0xFF6B7280),
                                                modifier = Modifier
                                                    .padding(top = 2.dp)
                                                    .size(13.dp)
                                            )
                                            Text(
                                                text = edit.reason,
                                                fontSize = 12.sp,
                                                color = Color(0xFF374151),
                                                lineHeight = 16.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showAuditPdfDialog) {
                    val auditSettings = remember(state.workspaceId, isTamil) {
                        com.example.data.entity.AppSettingsEntity(
                            workspaceId = state.workspaceId,
                            language = if (isTamil) "ta" else "en"
                        )
                    }
                    fun buildAuditPdf() = com.example.pdf.PdfGeneratorHelper.generateCashAdjustmentAuditPdf(
                        context = localContext,
                        settings = auditSettings,
                        cashState = state,
                        calculatedBaseCash = calculatedBalance
                    )
                    fun buildAuditExcel() = com.example.excel.ExcelGeneratorHelper.generateCashAdjustmentAuditExcel(
                        context = localContext,
                        settings = auditSettings,
                        cashState = state,
                        calculatedBaseCash = calculatedBalance
                    )
                    PdfOptionsDialog(
                        title = if (isTamil) "பண இருப்புத் திருத்த வரலாறு (PDF / Excel)" else "Cash Change History (PDF / Excel)",
                        subtitle = if (isTamil) "அனைத்து பண இருப்புத் திருத்தங்களையும் PDF அல்லது Excel (.xlsx) ஆக ஏற்றுமதி செய்க" else "Export complete cash adjustment history as PDF or Excel (.xlsx)",
                        isTamil = isTamil,
                        onSharePdf = {
                            buildAuditPdf()?.let {
                                com.example.pdf.PdfGeneratorHelper.sharePdf(localContext, it, "Cash Change History")
                            }
                            showAuditPdfDialog = false
                        },
                        onDownloadPdf = {
                            buildAuditPdf()?.let {
                                val displayName = "Cash_Change_History_${System.currentTimeMillis()}"
                                com.example.pdf.PdfGeneratorHelper.downloadPdfToDownloads(localContext, it, displayName, isTamil)
                            }
                            showAuditPdfDialog = false
                        },
                        onShareExcel = {
                            buildAuditExcel()?.let {
                                com.example.excel.ExcelGeneratorHelper.shareExcel(localContext, it, "Cash Change History (.xlsx)")
                            }
                            showAuditPdfDialog = false
                        },
                        onDownloadExcel = {
                            buildAuditExcel()?.let {
                                val displayName = "Cash_Change_History_${System.currentTimeMillis()}"
                                com.example.excel.ExcelGeneratorHelper.downloadExcelToDownloads(localContext, it, displayName, isTamil)
                            }
                            showAuditPdfDialog = false
                        },
                        onDismiss = { showAuditPdfDialog = false }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cash_history_close")
            ) {
                Text(
                    text = if (isTamil) "மூடு" else "Close",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF072D18)
                )
            }
        }
    )
}

/**
 * Phase 1.3 — Confirm Cash Balance workflow.
 * - If counted cash matches recorded cash: records an explicit zero-change confirmation audit entry.
 * - If counted cash differs: clearly displays the difference and guides the Partner directly to
 *   Adjust Cash Balance (pre-filled with counted cash) or to check for a missing transaction.
 */
@Composable
fun ConfirmCashBalanceDialog(
    workspaceId: String,
    recordedCashAmount: Double,
    actorUid: String,
    actorName: String,
    isTamil: Boolean,
    onConfirmMatchingCash: (CashConfirmationRecord) -> Unit,
    onSwitchToAdjustCash: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val recordedPaise = remember(recordedCashAmount) {
        BalanceDisplayPolicy.parsePaise(
            java.math.BigDecimal.valueOf(recordedCashAmount)
                .setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
        )
    }
    var countedText by remember { mutableStateOf(BalanceDisplayPolicy.amount(recordedPaise)) }
    var note by remember { mutableStateOf("") }
    val countedPaise = runCatching { BalanceDisplayPolicy.parsePaise(countedText) }.getOrNull()
    val diffPaise = if (countedPaise != null) countedPaise - recordedPaise else null
    val matches = diffPaise == 0L

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = Color.White,
        tonalElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF15803D),
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = if (isTamil) "பண இருப்பை உறுதிப்படுத்து" else "Confirm Cash Balance",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = if (isTamil) "மூடு" else "Close",
                        tint = Color(0xFF1F2937)
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFF0FDF4),
                    border = BorderStroke(1.dp, Color(0xFFBBF7D0)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isTamil) "பதிவான வணிக ரொக்கம்" else "Recorded business cash",
                            fontSize = 13.sp,
                            color = Color(0xFF166534)
                        )
                        Text(
                            text = formatInr(recordedPaise / 100.0),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF072D18)
                        )
                    }
                }

                OutlinedTextField(
                    value = countedText,
                    onValueChange = { countedText = it },
                    label = {
                        Text(
                            text = if (isTamil) "கையில் எண்ணிய ரொக்கம்" else "Actual cash counted in hand",
                            fontSize = 13.sp
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("confirm_cash_counted_input")
                )

                if (diffPaise != null && matches) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFDCFCE7),
                        modifier = Modifier.fillMaxWidth().testTag("confirm_cash_match_banner")
                    ) {
                        Text(
                            text = if (isTamil)
                                "ரொக்கம் சரியாகப் பொருந்துகிறது. இதை உறுதிப்படுத்தினால் பண மாற்றம் (₹0) இன்றி இந்த சாதனத்தில் சரிபார்ப்பு நேரம் மட்டும் பதிவாகும். பகிரப்பட்ட மேக உறுதிப்படுத்தல் இன்னும் செயல்படுத்தப்படவில்லை."
                            else
                                "Counted cash matches recorded cash. Confirming saves a zero-change check on this device only. Shared cloud confirmation across all Partner devices is not active yet, so shared financial reports will not mark historical balances verified from this check alone.",
                            fontSize = 12.sp,
                            color = Color(0xFF14532D),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text(if (isTamil) "குறிப்பு (விருப்பம்)" else "Optional note", fontSize = 12.5.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("confirm_cash_note_input")
                    )
                } else if (diffPaise != null && !matches) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFFEF3C7),
                        border = BorderStroke(1.dp, Color(0xFFFCD34D)),
                        modifier = Modifier.fillMaxWidth().testTag("confirm_cash_mismatch_banner")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (isTamil)
                                    "வேறுபாடு: ${(if (diffPaise > 0) "+" else "") + formatInr(diffPaise / 100.0)}"
                                else
                                    "Difference detected: ${(if (diffPaise > 0) "+" else "") + formatInr(diffPaise / 100.0)}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF92400E)
                            )
                            Text(
                                text = if (isTamil)
                                    "கையில் உள்ள ரொக்கம் வேறுபடுகிறது. முதலில் விடுபட்ட செலவு, வசூல் அல்லது எடுப்பு உள்ளதா எனப் பார்த்து, தேவைப்பட்டால் பண இருப்பைத் திருத்தவும்."
                                else
                                    "Counted cash differs from recorded cash. Check for any missing expense, collection, or withdrawal first, or adjust the cash balance with a clear reason.",
                                fontSize = 12.sp,
                                color = Color(0xFF78350F),
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = if (isTamil) "ரத்து" else "Cancel",
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF475569)
                )
            }
        },
        confirmButton = {
            if (matches && countedPaise != null) {
                Button(
                    onClick = {
                        onConfirmMatchingCash(
                            CashConfirmationRecord(
                                workspaceId = workspaceId,
                                confirmedAmountPaise = countedPaise,
                                actorUid = actorUid,
                                actorName = actorName,
                                note = note.trim(),
                                confirmedAtMillis = System.currentTimeMillis(),
                                isDeviceLocal = true
                            )
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF072D18)),
                    modifier = Modifier.testTag("btn_confirm_cash_submit")
                ) {
                    Text(
                        text = if (isTamil) "உறுதிப்படுத்து" else "Confirm Cash",
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            } else if (countedPaise != null) {
                Button(
                    onClick = { onSwitchToAdjustCash(countedPaise) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB45309)),
                    modifier = Modifier.testTag("btn_confirm_cash_switch_adjust")
                ) {
                    Text(
                        text = if (isTamil) "பண இருப்பைத் திருத்து" else "Adjust Cash Balance",
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }
    )
}
