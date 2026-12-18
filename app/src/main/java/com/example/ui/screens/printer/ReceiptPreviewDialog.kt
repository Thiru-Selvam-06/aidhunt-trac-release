package com.example.ui.screens.printer

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.printing.PaperWidthMm
import com.example.printing.PrintJobState
import com.example.printing.PrinterConnectionState
import com.example.printing.ReceiptStatementMode
import com.example.printing.ThermalPrinterProfile
import com.example.printing.ThermalReceiptDocument
import com.example.printing.UnicodeRasterRenderer
import com.example.ui.theme.AppTheme
import com.example.ui.theme.BrandDarkGreen
import com.example.ui.theme.SoftSageGreen

/**
 * Reusable compact printer section for Review Entry (Phase 3) and Payment Confirmation (Phase 4).
 * Never blocks saving when Bluetooth is off or no printer is configured.
 */
@Composable
fun InlineSavePrintControlCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    selectedPrinter: ThermalPrinterProfile?,
    connectionState: PrinterConnectionState,
    isTamil: Boolean,
    onChangePrinter: () -> Unit,
    switchTag: String = "switch_print_after_save",
    changePrinterTag: String = "btn_inline_change_printer"
) {
    val isConnected = connectionState is PrinterConnectionState.Connected
    val statusText = when {
        selectedPrinter == null -> if (isTamil) "பிரிண்டர் அமைக்கப்படவில்லை" else "No printer configured"
        isConnected -> if (isTamil) "இணைக்கப்பட்டது · ${selectedPrinter.paperWidth.labelTa}" else "Connected · ${selectedPrinter.paperWidth.labelEn}"
        connectionState is PrinterConnectionState.BluetoothDisabled -> if (isTamil) "புளூடூத் அணைப்பு" else "Bluetooth OFF"
        else -> if (isTamil) "துண்டிக்கப்பட்டது · சேமிப்பு பாதிக்கப்படாது" else "Disconnected · Save still works"
    }

    Card(
        modifier = Modifier.fillMaxWidth().testTag("card_inline_save_print"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, if (checked) BrandDarkGreen.copy(alpha = 0.45f) else AppTheme.colors.cardBorder)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(SoftSageGreen),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(18.dp))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.colors.textPrimary)
                        Text(subtitle, fontSize = 11.sp, color = AppTheme.colors.textSecondary)
                    }
                }
                Switch(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    modifier = Modifier.testTag(switchTag),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = BrandDarkGreen
                    )
                )
            }

            HorizontalDivider(color = AppTheme.colors.divider)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Bluetooth,
                        contentDescription = null,
                        tint = if (isConnected) AppTheme.colors.success else AppTheme.colors.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Column {
                        Text(
                            text = selectedPrinter?.displayName ?: if (isTamil) "பிரிண்டர் இல்லை" else "No Saved Printer",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppTheme.colors.textPrimary
                        )
                        Text(
                            text = statusText,
                            fontSize = 11.sp,
                            color = if (isConnected) AppTheme.colors.success else AppTheme.colors.textSecondary
                        )
                    }
                }
                TextButton(
                    onClick = onChangePrinter,
                    modifier = Modifier.testTag(changePrinterTag)
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (isTamil) "பிரிண்டர்" else "Change Printer",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandDarkGreen
                    )
                }
            }
        }
    }
}

/**
 * Receipt Preview & Print Dialog displaying the exact monochrome Unicode raster bitmap
 * transmitted to the thermal printer — never a different styled fake preview.
 */
@Composable
fun ReceiptPreviewDialog(
    document: ThermalReceiptDocument,
    selectedPrinter: ThermalPrinterProfile?,
    connectionState: PrinterConnectionState,
    printJobState: PrintJobState,
    defaultCopies: Int = 1,
    isTamil: Boolean,
    statementMode: ReceiptStatementMode? = null,
    onStatementModeChange: ((ReceiptStatementMode) -> Unit)? = null,
    onChangePrinter: () -> Unit,
    onPrint: (copies: Int) -> Unit,
    onConfirmPhysicalPrinted: () -> Unit,
    onDismiss: () -> Unit
) {
    var copies by remember(document.documentId) { mutableIntStateOf(defaultCopies.coerceIn(1, 3)) }

    val bitmap: Bitmap = remember(document.documentId, document.printableDotsWidth, document.elements) {
        UnicodeRasterRenderer.renderMonochromeBitmap(
            elements = document.elements,
            printableDotsWidth = document.printableDotsWidth
        )
    }

    DisposableEffect(bitmap) {
        onDispose {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    val isSending = printJobState is PrintJobState.Sending || printJobState is PrintJobState.WaitingBetweenCopies
    val isHardwareUnverified80 = document.paperWidth == PaperWidthMm.MM_80 &&
        selectedPrinter?.isVerifiedForCurrentConfig() != true

    Dialog(
        onDismissRequest = { if (!isSending) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .testTag("dialog_receipt_preview"),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isTamil) document.receiptType.labelTa else document.receiptType.labelEn,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = BrandDarkGreen
                        )
                        Text(
                            text = "${document.receiptReference} · ${document.paperWidth.widthMm} mm (${document.printableDotsWidth} px) · ~${document.estimatedPaperMm} mm",
                            fontSize = 11.sp,
                            color = AppTheme.colors.textSecondary
                        )
                    }
                    TextButton(
                        onClick = onChangePrinter,
                        modifier = Modifier.testTag("btn_preview_change_printer")
                    ) {
                        Text(if (isTamil) "மாற்று" else "Change Printer", color = BrandDarkGreen, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                // Active printer pill + 80mm unverified label if applicable
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusChip(
                        text = selectedPrinter?.displayName ?: if (isTamil) "பிரிண்டர் இல்லை" else "No Printer Selected",
                        bg = SoftSageGreen,
                        fg = BrandDarkGreen
                    )
                    val isConnected = connectionState is PrinterConnectionState.Connected
                    StatusChip(
                        text = if (isConnected) {
                            if (isTamil) "இணைக்கப்பட்டது" else "Connected"
                        } else {
                            if (isTamil) "துண்டிக்கப்பட்டது" else "Disconnected"
                        },
                        bg = if (isConnected) AppTheme.colors.successBg else AppTheme.colors.cardBg,
                        fg = if (isConnected) AppTheme.colors.success else AppTheme.colors.textSecondary
                    )
                    if (isHardwareUnverified80) {
                        StatusChip(
                            text = if (isTamil) "80 மி.மீ சரிபார்க்கப்படவில்லை" else "80 mm Unverified",
                            bg = AppTheme.colors.goldBg,
                            fg = AppTheme.colors.gold
                        )
                    }
                }

                // Optional Summary / Detailed toggle for Customer Account Statement
                if (statementMode != null && onStatementModeChange != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ReceiptStatementMode.entries.forEach { mode ->
                            val active = statementMode == mode
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onStatementModeChange(mode) }
                                    .testTag("btn_statement_mode_${mode.name}"),
                                shape = RoundedCornerShape(8.dp),
                                color = if (active) SoftSageGreen else AppTheme.colors.cardBg,
                                border = BorderStroke(1.dp, if (active) BrandDarkGreen else AppTheme.colors.cardBorder)
                            ) {
                                Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = if (isTamil) mode.labelTa else mode.labelEn,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (active) BrandDarkGreen else AppTheme.colors.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }

                // Exact Monochrome Raster Bitmap Thermal Paper Frame
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFE5E7EB))
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Surface(shape = RoundedCornerShape(4.dp), color = Color.White, shadowElevation = 2.dp) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "Exact thermal receipt raster preview",
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("img_receipt_preview_bitmap")
                        )
                    }
                }

                // Independent PrintJobState Banner
                PrintJobStateBanner(
                    printJobState = printJobState,
                    isTamil = isTamil,
                    onConfirmPhysicalPrinted = onConfirmPhysicalPrinted
                )

                // Copies selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isTamil) "நகல்கள்" else "Copies",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppTheme.colors.textPrimary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1, 2, 3).forEach { count ->
                            val active = copies == count
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !isSending) { copies = count }
                                    .testTag("btn_preview_copies_$count"),
                                shape = RoundedCornerShape(8.dp),
                                color = if (active) SoftSageGreen else Color.White,
                                border = BorderStroke(1.dp, if (active) BrandDarkGreen else AppTheme.colors.cardBorder)
                            ) {
                                Text(
                                    text = "$count",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) BrandDarkGreen else AppTheme.colors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                // Primary Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isSending,
                        modifier = Modifier.weight(1f).height(48.dp).testTag("btn_preview_close"),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                    ) {
                        Text(if (isTamil) "மூடு" else "Close", color = BrandDarkGreen, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { onPrint(copies) },
                        enabled = !isSending,
                        modifier = Modifier.weight(1.3f).height(48.dp).testTag("btn_preview_print"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                    ) {
                        if (isSending) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text(if (isTamil) "அனுப்புகிறது…" else "Sending…")
                        } else {
                            Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = when (printJobState) {
                                    is PrintJobState.SentToPrinter,
                                    is PrintJobState.PhysicalConfirmed,
                                    is PrintJobState.UncertainOutcome -> if (isTamil) "மறுஅச்சு" else "Reprint"
                                    is PrintJobState.Failed -> if (isTamil) "மீண்டும் முயற்சி" else "Retry Print"
                                    else -> if (isTamil) "அச்சிடு" else "Print Receipt"
                                },
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Post-Save confirmation dialog separating Financial Save success from Print transmission outcome.
 * Retry Print NEVER re-executes the financial save operation.
 */
@Composable
fun PostSavePrintOutcomeDialog(
    savedHeadline: String,
    savedSummaryLine: String,
    isOfflinePendingSync: Boolean,
    printRequested: Boolean,
    printJobState: PrintJobState,
    isTamil: Boolean,
    onPrintNow: () -> Unit,
    onViewReceipt: () -> Unit,
    onRetryPrint: () -> Unit,
    onChangePrinter: () -> Unit,
    onConfirmPhysicalPrinted: () -> Unit,
    onDone: () -> Unit
) {
    val isSending = printJobState is PrintJobState.Sending || printJobState is PrintJobState.WaitingBetweenCopies

    Dialog(
        onDismissRequest = { if (!isSending) onDone() },
        properties = DialogProperties(dismissOnBackPress = !isSending, dismissOnClickOutside = !isSending)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth().testTag("dialog_post_save_outcome"),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Financial Save Status (always confirmed independently of printing)
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("banner_financial_saved"),
                    shape = RoundedCornerShape(12.dp),
                    color = AppTheme.colors.successBg,
                    border = BorderStroke(1.dp, AppTheme.colors.success.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = AppTheme.colors.success, modifier = Modifier.size(22.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(savedHeadline, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = AppTheme.colors.success)
                            Text(savedSummaryLine, fontSize = 12.sp, color = AppTheme.colors.textPrimary)
                            if (isOfflinePendingSync) {
                                Text(
                                    text = if (isTamil) "ஆஃப்லைனில் சேமிக்கப்பட்டது"
                                    else "Saved offline",
                                    fontSize = 11.sp,
                                    color = AppTheme.colors.textSecondary
                                )
                            }
                        }
                    }
                }

                // 2. Separate Print Status Banner
                if (printRequested || printJobState !is PrintJobState.Idle) {
                    PrintJobStateBanner(
                        printJobState = printJobState,
                        isTamil = isTamil,
                        onConfirmPhysicalPrinted = onConfirmPhysicalPrinted
                    )
                }

                // 3. Actions tailored to PrintJobState (NEVER triggers financial save again)
                when (printJobState) {
                    is PrintJobState.Sending -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = BrandDarkGreen)
                            Spacer(Modifier.width(10.dp))
                            val copySuffix = if (printJobState.totalCopies > 1) {
                                if (isTamil) " (${printJobState.currentCopy}/${printJobState.totalCopies})"
                                else " (Copy ${printJobState.currentCopy} of ${printJobState.totalCopies})"
                            } else ""
                            Text(
                                text = (if (isTamil) "பிரிண்டருக்கு அனுப்புகிறது" else "Sending receipt to printer") + copySuffix,
                                fontSize = 13.sp,
                                color = AppTheme.colors.textSecondary
                            )
                        }
                    }

                    is PrintJobState.WaitingBetweenCopies -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth().testTag("banner_waiting_between_copies"),
                            shape = RoundedCornerShape(12.dp),
                            color = SoftSageGreen,
                            border = BorderStroke(1.dp, BrandDarkGreen.copy(alpha = 0.3f))
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = BrandDarkGreen)
                                Text(
                                    text = if (isTamil) {
                                        "நகல் ${printJobState.completedCopies} / ${printJobState.totalCopies} முடிந்தது — ரசீதை கிழிக்கவும் — அடுத்த நகல் ${printJobState.remainingSeconds} வினாடிகளில்"
                                    } else {
                                        "Copy ${printJobState.completedCopies} of ${printJobState.totalCopies} — Tear receipt — next copy in ${printJobState.remainingSeconds}s"
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = BrandDarkGreen
                                )
                            }
                        }
                    }

                    is PrintJobState.Failed -> {
                        val remainingCopies = (printJobState.totalCopies - printJobState.completedCopies).coerceAtLeast(1)
                        val retryLabel = if (printJobState.completedCopies > 0 && printJobState.totalCopies > 1) {
                            if (isTamil) "மீதமுள்ள நகலை அச்சிடு ($remainingCopies)" else "Retry Remaining ($remainingCopies)"
                        } else {
                            if (isTamil) "மீண்டும் அச்சிடு" else "Retry Print"
                        }
                        Button(
                            onClick = onRetryPrint,
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_post_save_retry_print"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(retryLabel, fontWeight = FontWeight.SemiBold)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onChangePrinter,
                                modifier = Modifier.weight(1f).height(46.dp).testTag("btn_post_save_change_printer"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (isTamil) "பிரிண்டர் அமைப்பு" else "Printer Settings", color = BrandDarkGreen, fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = onDone,
                                modifier = Modifier.weight(1f).height(46.dp).testTag("btn_post_save_skip_print"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (isTamil) "தொடரவும்" else "Continue", color = AppTheme.colors.textSecondary, fontSize = 12.sp)
                            }
                        }
                    }

                    is PrintJobState.SentToPrinter,
                    is PrintJobState.PhysicalConfirmed,
                    is PrintJobState.UncertainOutcome -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onViewReceipt,
                                modifier = Modifier.weight(1f).height(46.dp).testTag("btn_post_save_view_receipt"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (isTamil) "ரசீதைப் பார்" else "View Receipt", color = BrandDarkGreen, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = onRetryPrint,
                                modifier = Modifier.weight(1f).height(46.dp).testTag("btn_post_save_reprint"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (isTamil) "மறுஅச்சு" else "Reprint", color = BrandDarkGreen, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Button(
                            onClick = onDone,
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_post_save_done"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                        ) {
                            Text(if (isTamil) "முடிந்தது" else "Done", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    else -> {
                        OutlinedButton(
                            onClick = onPrintNow,
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_post_save_print_now"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, BrandDarkGreen)
                        ) {
                            Icon(Icons.Default.Print, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isTamil) "ரசீது அச்சிடு" else "Print Receipt", color = BrandDarkGreen, fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            onClick = onDone,
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_post_save_done"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                        ) {
                            Text(if (isTamil) "முடிந்தது" else "Done", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrintJobStateBanner(
    printJobState: PrintJobState,
    isTamil: Boolean,
    onConfirmPhysicalPrinted: () -> Unit
) {
    when (printJobState) {
        is PrintJobState.WaitingBetweenCopies -> {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("banner_print_copy_pause"),
                shape = RoundedCornerShape(12.dp),
                color = SoftSageGreen,
                border = BorderStroke(1.dp, BrandDarkGreen.copy(alpha = 0.3f))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Print, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(18.dp))
                    Text(
                        text = if (isTamil) {
                            "நகல் ${printJobState.completedCopies}/${printJobState.totalCopies} — ரசீதை கிழிக்கவும் — அடுத்த நகல் ${printJobState.remainingSeconds}வி"
                        } else {
                            "Copy ${printJobState.completedCopies} of ${printJobState.totalCopies} — Tear receipt — next copy in ${printJobState.remainingSeconds}s"
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = BrandDarkGreen
                    )
                }
            }
        }

        is PrintJobState.SentToPrinter -> {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("banner_print_sent"),
                shape = RoundedCornerShape(12.dp),
                color = SoftSageGreen,
                border = BorderStroke(1.dp, BrandDarkGreen.copy(alpha = 0.3f))
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Print, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(18.dp))
                        Text(
                            text = if (isTamil) "ரசீது பிரிண்டருக்கு அனுப்பப்பட்டது" else "Receipt sent to printer",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = BrandDarkGreen
                        )
                    }
                    Text(
                        text = if (isTamil) {
                            "${printJobState.printerName} — காகித அச்சு முடிந்ததா எனச் சரிபார்க்கவும்."
                        } else {
                            "${printJobState.printerName} (${printJobState.bytesSent} bytes sent). Verify paper output."
                        },
                        fontSize = 12.sp,
                        color = AppTheme.colors.textSecondary
                    )
                    TextButton(
                        onClick = onConfirmPhysicalPrinted,
                        modifier = Modifier.testTag("btn_confirm_physical_print")
                    ) {
                        Text(
                            text = if (isTamil) "அச்சு முடிந்ததை உறுதிசெய்க" else "Mark Print Confirmed",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = BrandDarkGreen
                        )
                    }
                }
            }
        }

        is PrintJobState.PhysicalConfirmed -> {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("banner_print_confirmed"),
                shape = RoundedCornerShape(12.dp),
                color = AppTheme.colors.successBg
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = AppTheme.colors.success, modifier = Modifier.size(18.dp))
                    Text(
                        text = if (isTamil) "அச்சு உறுதிசெய்யப்பட்டது" else "Receipt Printed (Confirmed)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = AppTheme.colors.success
                    )
                }
            }
        }

        is PrintJobState.UncertainOutcome -> {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("banner_print_uncertain"),
                shape = RoundedCornerShape(12.dp),
                color = AppTheme.colors.goldBg,
                border = BorderStroke(1.dp, AppTheme.colors.gold.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = AppTheme.colors.gold, modifier = Modifier.size(18.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (isTamil) "அச்சு முடிவு நிச்சயமற்றது. மீண்டும் முயற்சிப்பதற்கு முன் பிரிண்டரைச் சரிபார்க்கவும்."
                            else "Print outcome uncertain. Check your printer before retrying.",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = AppTheme.colors.gold
                        )
                        Text(
                            text = "${printJobState.bytesSent} / ${printJobState.totalBytes} bytes sent before disconnect.",
                            fontSize = 11.sp,
                            color = AppTheme.colors.textSecondary
                        )
                    }
                }
            }
        }

        is PrintJobState.Failed -> {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("banner_print_failed"),
                shape = RoundedCornerShape(12.dp),
                color = AppTheme.colors.alertBg,
                border = BorderStroke(1.dp, AppTheme.colors.alert.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = AppTheme.colors.alert, modifier = Modifier.size(18.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (isTamil) "அச்சிடுதலை முடிக்க முடியவில்லை" else "Printing could not be completed",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = AppTheme.colors.alert
                        )
                        Text(
                            text = if (isTamil) printJobState.reason.labelTa else printJobState.reason.labelEn,
                            fontSize = 12.sp,
                            color = AppTheme.colors.textPrimary
                        )
                    }
                }
            }
        }

        else -> Unit
    }
}
