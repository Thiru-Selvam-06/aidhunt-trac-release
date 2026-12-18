package com.example.ui.screens.printer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.printing.CompatibilityStatus
import com.example.printing.PaperWidthMm
import com.example.printing.PrinterConnectionState
import com.example.printing.PrinterProtocol
import com.example.printing.ThermalPrinterProfile
import com.example.ui.theme.AppTheme
import com.example.ui.theme.BrandDarkGreen
import com.example.ui.theme.SoftSageGreen

/**
 * Saved Printers management screen: view all locally saved printers on this phone,
 * set default, rename nickname, connect/disconnect, configure paper/calibration,
 * test print, or remove local profile (without unpairing Android Bluetooth).
 */
@Composable
fun SavedPrintersScreen(
    savedProfiles: List<ThermalPrinterProfile>,
    defaultPrinterAddress: String?,
    connectionState: PrinterConnectionState,
    isTamil: Boolean,
    onAddPrinter: () -> Unit,
    onConnect: (ThermalPrinterProfile) -> Unit,
    onDisconnect: () -> Unit,
    onSetDefault: (String) -> Unit,
    onRename: (address: String, nickname: String) -> Unit,
    onConfigure: (ThermalPrinterProfile) -> Unit,
    onTestPrint: (ThermalPrinterProfile) -> Unit,
    onRemove: (String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    var renameTarget by remember { mutableStateOf<ThermalPrinterProfile?>(null) }
    var renameText by remember { mutableStateOf("") }
    var removeTarget by remember { mutableStateOf<ThermalPrinterProfile?>(null) }

    val connectedAddress = (connectionState as? PrinterConnectionState.Connected)?.profile?.address

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.cardBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (savedProfiles.isEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("card_no_saved_printers"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ThermalPrinterVectorArt(
                            isConnected = false,
                            modifier = Modifier.size(72.dp)
                        )
                        Text(
                            text = if (isTamil) "சேமிக்கப்பட்ட பிரிண்டர்கள் இல்லை" else "No Saved Printers Yet",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppTheme.colors.textPrimary
                        )
                        Text(
                            text = if (isTamil) {
                                "உங்கள் புளூடூத் தெர்மல் பிரிண்டரைத் தேடி இணைத்து இந்த சாதனத்தில் சேமிக்கவும்."
                            } else {
                                "Scan and connect a Bluetooth thermal printer to save its profile on this phone."
                            },
                            fontSize = 13.sp,
                            color = AppTheme.colors.textSecondary
                        )
                        Button(
                            onClick = onAddPrinter,
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_saved_add_printer"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isTamil) "பிரிண்டரைச் சேர்" else "Scan & Add Printer", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else {
                savedProfiles.forEachIndexed { idx, profile ->
                    val isConnected = connectedAddress.equals(profile.address, ignoreCase = true)
                    val isDefault = defaultPrinterAddress.equals(profile.address, ignoreCase = true)

                    Card(
                        modifier = Modifier.fillMaxWidth().testTag("saved_printer_card_$idx"),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(
                            1.dp,
                            if (isConnected) AppTheme.colors.success.copy(alpha = 0.45f) else AppTheme.colors.cardBorder
                        )
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ThermalPrinterVectorArt(
                                    isConnected = isConnected,
                                    modifier = Modifier.size(52.dp)
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = profile.displayName,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AppTheme.colors.textPrimary
                                    )
                                    Text(
                                        text = "${profile.address} · ${if (isTamil) profile.paperWidth.labelTa else profile.paperWidth.labelEn} (${profile.clampedPrintableDots()} dots)",
                                        fontSize = 12.sp,
                                        color = AppTheme.colors.textSecondary
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (isConnected) {
                                            StatusChip(
                                                text = if (isTamil) "இணைக்கப்பட்டது" else "Connected",
                                                bg = AppTheme.colors.successBg,
                                                fg = AppTheme.colors.success
                                            )
                                        }
                                        if (isDefault) {
                                            StatusChip(
                                                text = if (isTamil) "இயல்புநிலை" else "Default",
                                                bg = SoftSageGreen,
                                                fg = BrandDarkGreen
                                            )
                                        }
                                        CompatibilityBadge(profile.compatibilityStatus, isTamil)
                                    }
                                }
                            }

                            HorizontalDivider(color = AppTheme.colors.divider)

                            // Row 1: Connect/Disconnect + Configure + Test Print
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { if (isConnected) onDisconnect() else onConnect(profile) },
                                    modifier = Modifier.weight(1f).height(44.dp).testTag("btn_saved_connect_$idx"),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isConnected) AppTheme.colors.textSecondary else BrandDarkGreen
                                    )
                                ) {
                                    Text(
                                        text = if (isConnected) {
                                            if (isTamil) "துண்டி" else "Disconnect"
                                        } else {
                                            if (isTamil) "இணை" else "Connect"
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onConfigure(profile) },
                                    modifier = Modifier.weight(1f).height(44.dp).testTag("btn_saved_config_$idx"),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = if (isTamil) "அமைப்பு" else "Configure",
                                        color = BrandDarkGreen,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            // Row 2: Set Default + Rename + Test Print + Remove
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!isDefault) {
                                    TextButton(
                                        onClick = { onSetDefault(profile.address) },
                                        modifier = Modifier.testTag("btn_saved_default_$idx")
                                    ) {
                                        Icon(Icons.Default.Star, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (isTamil) "இயல்புநிலை" else "Set Default", color = BrandDarkGreen, fontSize = 12.sp)
                                    }
                                } else {
                                    Spacer(Modifier.width(4.dp))
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    IconButton(
                                        onClick = { onTestPrint(profile) },
                                        modifier = Modifier.size(44.dp).testTag("btn_saved_test_$idx")
                                    ) {
                                        Icon(Icons.Default.Print, contentDescription = "Test print", tint = BrandDarkGreen, modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(
                                        onClick = {
                                            renameTarget = profile
                                            renameText = profile.nickname.ifBlank { profile.deviceName }
                                        },
                                        modifier = Modifier.size(44.dp).testTag("btn_saved_rename_$idx")
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = "Rename printer", tint = AppTheme.colors.textSecondary, modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(
                                        onClick = { removeTarget = profile },
                                        modifier = Modifier.size(44.dp).testTag("btn_saved_remove_$idx")
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Remove saved printer", tint = AppTheme.colors.alert, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onAddPrinter,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_saved_add_another"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, BrandDarkGreen)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isTamil) "மற்றொரு பிரிண்டரைச் சேர்" else "Add Another Printer", color = BrandDarkGreen, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(if (isTamil) "பிரிண்டர் பெயரை மாற்று" else "Rename Saved Printer") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it.take(40) },
                    label = { Text(if (isTamil) "பெயர்" else "Nickname") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("input_printer_rename")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRename(target.address, renameText.trim())
                        renameTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen),
                    modifier = Modifier.testTag("btn_confirm_printer_rename")
                ) {
                    Text(if (isTamil) "சேமி" else "Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(if (isTamil) "ரத்து" else "Cancel")
                }
            }
        )
    }

    removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text(if (isTamil) "பிரிண்டரை நீக்கவா?" else "Remove Saved Printer?") },
            text = {
                Text(
                    if (isTamil) {
                        "\"${target.displayName}\" இந்த செயலியின் சேமிக்கப்பட்ட பட்டியலிலிருந்து மட்டும் நீக்கப்படும். ஆண்ட்ராய்டு புளூடூத் இணைப்பு பாதிக்கப்படாது."
                    } else {
                        "\"${target.displayName}\" will be removed from TRAC on this phone only. Android system Bluetooth pairing will not be removed."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRemove(target.address)
                        removeTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.colors.alert),
                    modifier = Modifier.testTag("btn_confirm_printer_remove")
                ) {
                    Text(if (isTamil) "நீக்கு" else "Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) {
                    Text(if (isTamil) "ரத்து" else "Cancel")
                }
            }
        )
    }
}

/**
 * Per-printer paper width, printable dot-width calibration, ESC/POS raster protocol,
 * and paper feed configuration screen.
 */
@Composable
fun PrinterConfigurationScreen(
    profile: ThermalPrinterProfile,
    isTamil: Boolean,
    onSave: (paperWidth: PaperWidthMm, printableDots: Int, protocol: PrinterProtocol, feedLines: Int) -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    var selectedPaper by remember(profile.address) { mutableStateOf(profile.paperWidth) }
    var printableDots by remember(profile.address) { mutableIntStateOf(profile.clampedPrintableDots()) }
    var selectedProtocol by remember(profile.address) { mutableStateOf(profile.protocol) }
    var feedLines by remember(profile.address) { mutableIntStateOf(profile.feedLinesAfterPrint.coerceIn(1, 6)) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.cardBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Printer identity header
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ThermalPrinterVectorArt(isConnected = true, modifier = Modifier.size(54.dp))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(profile.displayName, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.colors.textPrimary)
                        Text(profile.address, fontSize = 12.sp, color = AppTheme.colors.textSecondary)
                        CompatibilityBadge(profile.compatibilityStatus, isTamil)
                    }
                }
            }

            // Paper Size & Printable Dots Calibration
            Card(
                modifier = Modifier.fillMaxWidth().testTag("card_printer_calibration"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = if (isTamil) "காகித அளவு & அகல அளவுத்திருத்தம்" else "Paper Width & Dot Calibration",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = BrandDarkGreen
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PaperWidthMm.entries.forEach { preset ->
                            val active = selectedPaper == preset
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        selectedPaper = preset
                                        printableDots = preset.defaultPrintableDots
                                    }
                                    .testTag("btn_config_paper_${preset.widthMm}"),
                                shape = RoundedCornerShape(10.dp),
                                color = if (active) SoftSageGreen else Color.White,
                                border = BorderStroke(1.2.dp, if (active) BrandDarkGreen else AppTheme.colors.cardBorder)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (active) {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Text(
                                        text = if (isTamil) preset.labelTa else preset.labelEn,
                                        color = if (active) BrandDarkGreen else AppTheme.colors.textPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = if (isTamil) "அச்சிடக்கூடிய புள்ளிகள்" else "Printable Width (dots)",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppTheme.colors.textPrimary
                            )
                            Text(
                                text = if (isTamil) {
                                    "இயல்புநிலை: ${selectedPaper.defaultPrintableDots} dots (~${selectedPaper.typicalDpi} DPI)"
                                } else {
                                    "Typical default: ${selectedPaper.defaultPrintableDots} dots (~${selectedPaper.typicalDpi} DPI)"
                                },
                                fontSize = 12.sp,
                                color = AppTheme.colors.textSecondary
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconButton(
                                onClick = {
                                    printableDots = (printableDots - 8).coerceIn(
                                        selectedPaper.minCalibratedDots,
                                        selectedPaper.maxCalibratedDots
                                    )
                                },
                                modifier = Modifier.size(44.dp).testTag("btn_dots_minus")
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = "Decrease printable dots", tint = BrandDarkGreen)
                            }
                            Text(
                                text = "$printableDots",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = BrandDarkGreen,
                                modifier = Modifier.testTag("txt_printable_dots")
                            )
                            IconButton(
                                onClick = {
                                    printableDots = (printableDots + 8).coerceIn(
                                        selectedPaper.minCalibratedDots,
                                        selectedPaper.maxCalibratedDots
                                    )
                                },
                                modifier = Modifier.size(44.dp).testTag("btn_dots_plus")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Increase printable dots", tint = BrandDarkGreen)
                            }
                        }
                    }

                    // Quick calibration presets: 58 mm physically validated at 384 px (preferred) & 360 px (narrower);
                    // 400 px and 576 px are prevented on 58 mm profiles due to clipping.
                    val presets = if (selectedPaper == PaperWidthMm.MM_58) listOf(360, 384) else listOf(544, 576, 600)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        presets.forEach { presetDots ->
                            val active = printableDots == presetDots
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { printableDots = presetDots }
                                    .testTag("btn_dots_preset_$presetDots"),
                                shape = RoundedCornerShape(8.dp),
                                color = if (active) SoftSageGreen else AppTheme.colors.cardBg,
                                border = BorderStroke(1.dp, if (active) BrandDarkGreen else AppTheme.colors.cardBorder)
                            ) {
                                Text(
                                    text = if (selectedPaper == PaperWidthMm.MM_58 && presetDots == 384) {
                                        "384 px (Preferred)"
                                    } else {
                                        "$presetDots px"
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) BrandDarkGreen else AppTheme.colors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    if (selectedPaper == PaperWidthMm.MM_80) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().testTag("banner_80mm_unverified"),
                            shape = RoundedCornerShape(10.dp),
                            color = AppTheme.colors.goldBg
                        ) {
                            Text(
                                text = if (isTamil) {
                                    "80 மி.மீ அமைப்பு உண்மையான 80 மி.மீ பிரிண்டரில் சோதனைப் பக்கம் அச்சிடும் வரை சரிபார்க்கப்படாததாகக் கருதப்படும்."
                                } else {
                                    "80 mm profile is hardware-unverified until tested with a Compatibility Test on a genuine 80 mm printer. Do not use 80 mm on a 58 mm printer."
                                },
                                fontSize = 11.sp,
                                color = AppTheme.colors.gold,
                                lineHeight = 16.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }

            // Protocol & Feed lines
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = if (isTamil) "அச்சு நெறிமுறை & காகித நகர்வு" else "Thermal Protocol & Paper Feed",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = BrandDarkGreen
                    )

                    PrinterProtocol.entries.forEach { proto ->
                        val active = selectedProtocol == proto
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { selectedProtocol = proto }
                                .testTag("btn_protocol_${proto.name}"),
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) SoftSageGreen else Color.White,
                            border = BorderStroke(1.dp, if (active) BrandDarkGreen else AppTheme.colors.cardBorder)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isTamil) proto.labelTa else proto.labelEn,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (active) BrandDarkGreen else AppTheme.colors.textPrimary
                                    )
                                    Text(
                                        text = if (proto == PrinterProtocol.ESC_POS_RASTER_GS_V0) {
                                            if (isTamil) "பெரும்பாலான 58/80 மி.மீ ESC/POS பிரிண்டர்களுக்கு பரிந்துரைக்கப்படுகிறது"
                                            else "Recommended for most 58 mm / 80 mm ESC/POS printers (including SRS588)"
                                        } else {
                                            if (isTamil) "GS v 0 ஆதரிக்காத பழைய பிரிண்டர்களுக்கான மாற்று முறை"
                                            else "Fallback for older ESC/POS printers that do not support GS v 0"
                                        },
                                        fontSize = 12.sp,
                                        color = AppTheme.colors.textSecondary
                                    )
                                }
                                if (active) {
                                    Icon(Icons.Default.Check, contentDescription = null, tint = BrandDarkGreen)
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = AppTheme.colors.divider)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = if (isTamil) "அச்சிற்குப் பின் காகித வரிகள்" else "Feed Lines After Print",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppTheme.colors.textPrimary
                            )
                            Text(
                                text = if (isTamil) "காகிதத்தைக் கிழிக்க வசதியான இடைவெளி (1–6)"
                                else "Minimal paper advance for clean tear-off (1–6)",
                                fontSize = 12.sp,
                                color = AppTheme.colors.textSecondary
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconButton(
                                onClick = { feedLines = (feedLines - 1).coerceIn(1, 6) },
                                modifier = Modifier.size(44.dp).testTag("btn_feed_minus")
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = "Decrease feed lines", tint = BrandDarkGreen)
                            }
                            Text(
                                text = "$feedLines",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = BrandDarkGreen,
                                modifier = Modifier.testTag("txt_feed_lines")
                            )
                            IconButton(
                                onClick = { feedLines = (feedLines + 1).coerceIn(1, 6) },
                                modifier = Modifier.size(44.dp).testTag("btn_feed_plus")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Increase feed lines", tint = BrandDarkGreen)
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = SoftSageGreen
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(Icons.Default.Info, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(16.dp))
                            Text(
                                text = if (isTamil) {
                                    "கட்டர் அல்லது கேஷ்-டிராயர் கட்டளைகள் அனுப்பப்படாது. தமிழ் பாதுகாப்பான யூனிகோட் பட அச்சு இயல்புநிலையாகப் பயன்படுத்தப்படும்."
                                } else {
                                    "No auto-cutter or cash-drawer commands are sent. Unicode monochrome raster rendering is used so Tamil and ₹ print cleanly."
                                },
                                fontSize = 12.sp,
                                color = BrandDarkGreen,
                                lineHeight = 17.sp
                            )
                        }
                    }
                }
            }

            Button(
                onClick = { onSave(selectedPaper, printableDots, selectedProtocol, feedLines) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("btn_printer_save_config"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isTamil) "பிரிண்டர் அமைப்பைச் சேமி" else "Save Printer Configuration",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
            }
        }
    }
}

@Composable
fun StatusChip(text: String, bg: Color, fg: Color) {
    Surface(shape = RoundedCornerShape(999.dp), color = bg) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun CompatibilityBadge(status: CompatibilityStatus, isTamil: Boolean) {
    val (bg, fg) = when (status) {
        CompatibilityStatus.USER_CONFIRMED -> AppTheme.colors.successBg to AppTheme.colors.success
        CompatibilityStatus.TEST_SENT_AWAITING_CONFIRMATION -> AppTheme.colors.goldBg to AppTheme.colors.gold
        CompatibilityStatus.INCOMPATIBLE -> AppTheme.colors.alertBg to AppTheme.colors.alert
        CompatibilityStatus.UNVERIFIED -> AppTheme.colors.cardBg to AppTheme.colors.textSecondary
    }
    StatusChip(text = if (isTamil) status.labelTa else status.labelEn, bg = bg, fg = fg)
}
