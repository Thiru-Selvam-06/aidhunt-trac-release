package com.example.ui.screens.printer

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Power
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.printing.BluetoothPrinterManager
import com.example.printing.PaperWidthMm
import com.example.printing.PrintTransmissionOutcome
import com.example.printing.PrinterConnectionState
import com.example.printing.PrinterPreferences
import com.example.printing.ReceiptLanguagePreference
import com.example.printing.ThermalPrinterProfile
import com.example.printing.UnicodeRasterRenderer
import com.example.ui.theme.AppTheme
import com.example.ui.theme.BrandDarkGreen
import com.example.ui.theme.SoftSageGreen

enum class PrinterSubRoute {
    MAIN,
    DISCOVERY,
    CONNECTING,
    SAVED_PRINTERS,
    CONFIGURATION
}

/**
 * Root coordinator for Account -> Preferences -> Printer Settings.
 * Keeps Phase 1 completely self-contained without touching transaction screens.
 */
@Composable
fun PrinterSettingsRoot(
    printerManager: BluetoothPrinterManager,
    isTamil: Boolean,
    onExitToAccount: () -> Unit,
    onHeaderTitleChange: (String) -> Unit = {}
) {
    val savedProfiles by printerManager.savedProfiles.collectAsState()
    val savedPreferences by printerManager.preferences.collectAsState()
    val connectionState by printerManager.connectionState.collectAsState()
    val pairedDevices by printerManager.pairedDevices.collectAsState()
    val nearbyDevices by printerManager.nearbyDevices.collectAsState()
    val isScanning by printerManager.isScanning.collectAsState()
    val lastOutcome by printerManager.lastTransmissionOutcome.collectAsState()

    var subRoute by remember { mutableStateOf(PrinterSubRoute.MAIN) }
    var configTargetAddress by remember { mutableStateOf<String?>(null) }
    var showSampleDialog by remember { mutableStateOf(false) }

    LaunchedEffect(subRoute, isTamil) {
        val title = when (subRoute) {
            PrinterSubRoute.MAIN -> if (isTamil) "பிரிண்டர் அமைப்புகள்" else "Printer Settings"
            PrinterSubRoute.DISCOVERY -> if (isTamil) "புளூடூத் சாதனங்கள்" else "Bluetooth Devices"
            PrinterSubRoute.CONNECTING -> if (isTamil) "பிரிண்டரை இணை" else "Connect Printer"
            PrinterSubRoute.SAVED_PRINTERS -> if (isTamil) "சேமிக்கப்பட்ட பிரிண்டர்கள்" else "Saved Printers"
            PrinterSubRoute.CONFIGURATION -> if (isTamil) "பிரிண்டர் அளவுத்திருத்தம்" else "Printer Configuration"
        }
        onHeaderTitleChange(title)
    }

    LaunchedEffect(Unit) {
        printerManager.refreshBluetoothAvailability()
    }

    when (subRoute) {
        PrinterSubRoute.MAIN -> {
            PrinterSettingsMainScreen(
                savedProfiles = savedProfiles,
                savedPreferences = savedPreferences,
                connectionState = connectionState,
                isTamil = isTamil,
                onSavePreferences = { updatedPrefs, selectedPaperWidth ->
                    printerManager.savePreferences(updatedPrefs)
                    val activeAddr = (connectionState as? PrinterConnectionState.Connected)?.profile?.address
                        ?: updatedPrefs.defaultPrinterAddress
                    val profile = savedProfiles.firstOrNull { it.address.equals(activeAddr, ignoreCase = true) }
                    if (profile != null && profile.paperWidth != selectedPaperWidth) {
                        printerManager.updateProfileConfiguration(
                            address = profile.address,
                            paperWidth = selectedPaperWidth,
                            printableDotsWidth = selectedPaperWidth.defaultPrintableDots,
                            protocol = profile.protocol,
                            feedLinesAfterPrint = profile.feedLinesAfterPrint
                        )
                    }
                },
                onCancel = onExitToAccount,
                onOpenDiscovery = { subRoute = PrinterSubRoute.DISCOVERY },
                onReconnect = {
                    val target = savedProfiles.firstOrNull {
                        it.address.equals(savedPreferences.defaultPrinterAddress, ignoreCase = true)
                    } ?: savedProfiles.firstOrNull()
                    if (target != null) {
                        printerManager.connectToDevice(target.address, target.displayName)
                        subRoute = PrinterSubRoute.CONNECTING
                    } else {
                        subRoute = PrinterSubRoute.DISCOVERY
                    }
                },
                onDisconnect = { printerManager.disconnect() },
                onOpenSavedPrinters = { subRoute = PrinterSubRoute.SAVED_PRINTERS },
                onOpenConfiguration = { profile ->
                    configTargetAddress = profile.address
                    subRoute = PrinterSubRoute.CONFIGURATION
                },
                onPrintCompatibilityTest = { printerManager.sendCompatibilityTest() },
                onViewSampleReceipt = { showSampleDialog = true }
            )
        }

        PrinterSubRoute.DISCOVERY -> {
            PrinterDiscoveryScreen(
                connectionState = connectionState,
                savedProfiles = savedProfiles,
                defaultPrinterAddress = savedPreferences.defaultPrinterAddress,
                pairedDevices = pairedDevices,
                nearbyDevices = nearbyDevices,
                isScanning = isScanning,
                isBluetoothAvailable = printerManager.isBluetoothHardwareAvailable(),
                isBluetoothEnabled = printerManager.isBluetoothEnabled(),
                isTamil = isTamil,
                onRefreshPaired = { printerManager.refreshPairedDevices() },
                onStartScan = { printerManager.startDiscovery() },
                onStopScan = { printerManager.stopDiscovery() },
                onSelectDevice = { address, name ->
                    printerManager.connectToDevice(address, name)
                    subRoute = PrinterSubRoute.CONNECTING
                },
                onBack = { subRoute = PrinterSubRoute.MAIN }
            )
        }

        PrinterSubRoute.CONNECTING -> {
            PrinterConnectionScreen(
                connectionState = connectionState,
                isTamil = isTamil,
                onCancel = {
                    printerManager.cancelConnecting()
                    subRoute = PrinterSubRoute.DISCOVERY
                },
                onRetry = { address, name -> printerManager.connectToDevice(address, name) },
                onChooseAnother = { subRoute = PrinterSubRoute.DISCOVERY },
                onRunTestPrint = { printerManager.sendCompatibilityTest() },
                onDone = { subRoute = PrinterSubRoute.MAIN }
            )
        }

        PrinterSubRoute.SAVED_PRINTERS -> {
            SavedPrintersScreen(
                savedProfiles = savedProfiles,
                defaultPrinterAddress = savedPreferences.defaultPrinterAddress,
                connectionState = connectionState,
                isTamil = isTamil,
                onAddPrinter = { subRoute = PrinterSubRoute.DISCOVERY },
                onConnect = { profile ->
                    printerManager.connectToDevice(profile.address, profile.displayName)
                    subRoute = PrinterSubRoute.CONNECTING
                },
                onDisconnect = { printerManager.disconnect() },
                onSetDefault = { printerManager.setDefaultPrinter(it) },
                onRename = { addr, nick -> printerManager.renameSavedPrinter(addr, nick) },
                onConfigure = { profile ->
                    configTargetAddress = profile.address
                    subRoute = PrinterSubRoute.CONFIGURATION
                },
                onTestPrint = { profile -> printerManager.sendCompatibilityTest(targetProfile = profile) },
                onRemove = { printerManager.removeSavedPrinter(it) },
                onBack = { subRoute = PrinterSubRoute.MAIN }
            )
        }

        PrinterSubRoute.CONFIGURATION -> {
            val target = savedProfiles.firstOrNull {
                it.address.equals(configTargetAddress, ignoreCase = true)
            } ?: (connectionState as? PrinterConnectionState.Connected)?.profile
                ?: savedProfiles.firstOrNull()
            if (target == null) {
                subRoute = PrinterSubRoute.DISCOVERY
            } else {
                PrinterConfigurationScreen(
                    profile = target,
                    isTamil = isTamil,
                    onSave = { paper, dots, proto, feed ->
                        printerManager.updateProfileConfiguration(target.address, paper, dots, proto, feed)
                        subRoute = PrinterSubRoute.MAIN
                    },
                    onBack = { subRoute = PrinterSubRoute.MAIN }
                )
            }
        }
    }

    // Post-transmission confirmation / error dialog (NEVER claims "Receipt Printed" before user confirmation)
    lastOutcome?.let { outcome ->
        val activeProfile = (connectionState as? PrinterConnectionState.Connected)?.profile
            ?: savedProfiles.firstOrNull { it.address.equals(savedPreferences.defaultPrinterAddress, ignoreCase = true) }
        TransmissionOutcomeDialog(
            outcome = outcome,
            profile = activeProfile,
            isTamil = isTamil,
            onConfirmPrintedClearly = {
                activeProfile?.let { printerManager.confirmCompatibilityTestResult(it.address, printedClearly = true) }
                printerManager.clearLastTransmissionOutcome()
            },
            onReportGarbled = {
                activeProfile?.let {
                    printerManager.confirmCompatibilityTestResult(it.address, printedClearly = false)
                    configTargetAddress = it.address
                }
                printerManager.clearLastTransmissionOutcome()
                subRoute = PrinterSubRoute.CONFIGURATION
            },
            onDismiss = { printerManager.clearLastTransmissionOutcome() }
        )
    }

    if (showSampleDialog) {
        val activeProfile = (connectionState as? PrinterConnectionState.Connected)?.profile
            ?: savedProfiles.firstOrNull { it.address.equals(savedPreferences.defaultPrinterAddress, ignoreCase = true) }
        SampleCompatibilityReceiptDialog(
            initialPaperWidth = activeProfile?.paperWidth ?: PaperWidthMm.MM_58,
            initialPrintableDots = activeProfile?.clampedPrintableDots() ?: PaperWidthMm.MM_58.defaultPrintableDots,
            isTamil = isTamil,
            onDismiss = { showSampleDialog = false }
        )
    }
}

/**
 * Main Printer Settings screen faithful to Reference #1 with every mandatory written correction:
 * - Auto-print work bill & auto-print collection receipt default OFF and are independent.
 * - Unicode Raster (Tamil Safe) is the default; no customer-facing UTF-8 code-page selector.
 * - Essential receipt content is displayed as always included and non-disableable.
 * - Battery percentage is displayed ONLY when actually reported by hardware.
 * - No hardcoded printer/business/customer/notification data.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrinterSettingsMainScreen(
    savedProfiles: List<ThermalPrinterProfile>,
    savedPreferences: PrinterPreferences,
    connectionState: PrinterConnectionState,
    isTamil: Boolean,
    onSavePreferences: (PrinterPreferences, PaperWidthMm) -> Unit,
    onCancel: () -> Unit,
    onOpenDiscovery: () -> Unit,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenSavedPrinters: () -> Unit,
    onOpenConfiguration: (ThermalPrinterProfile) -> Unit,
    onPrintCompatibilityTest: () -> Unit,
    onViewSampleReceipt: () -> Unit
) {
    BackHandler { onCancel() }

    val activeProfile = (connectionState as? PrinterConnectionState.Connected)?.profile
        ?: savedProfiles.firstOrNull { it.address.equals(savedPreferences.defaultPrinterAddress, ignoreCase = true) }
        ?: savedProfiles.firstOrNull()

    var draftPrefs by remember(savedPreferences) { mutableStateOf(savedPreferences) }
    var draftPaperWidth by remember(activeProfile?.address, activeProfile?.paperWidth) {
        mutableStateOf(activeProfile?.paperWidth ?: PaperWidthMm.MM_58)
    }
    var savedBannerVisible by remember { mutableStateOf(false) }

    var prefsExpanded by remember { mutableStateOf(true) }
    var contentExpanded by remember { mutableStateOf(true) }
    var testingExpanded by remember { mutableStateOf(true) }

    val isConnected = connectionState is PrinterConnectionState.Connected
    val batteryPercent = (connectionState as? PrinterConnectionState.Connected)?.batteryPercent

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.cardBg)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 92.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Dynamic Active / Saved Printer Header Card (matches Reference #1 top card)
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("card_printer_status_header"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ThermalPrinterVectorArt(
                            isConnected = isConnected,
                            modifier = Modifier.size(72.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = activeProfile?.displayName ?: if (isTamil) {
                                        "பிரிண்டர் அமைக்கப்படவில்லை"
                                    } else {
                                        "No Printer Configured"
                                    },
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppTheme.colors.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (activeProfile != null) {
                                    IconButton(
                                        onClick = { onOpenConfiguration(activeProfile) },
                                        modifier = Modifier.size(36.dp).testTag("btn_header_printer_info")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Info,
                                            contentDescription = "Printer configuration details",
                                            tint = BrandDarkGreen,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }

                            // Status pills: strictly mutually exclusive
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = SoftSageGreen
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Bluetooth,
                                            contentDescription = null,
                                            tint = BrandDarkGreen,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = if (isTamil) "புளூடூத்" else "Bluetooth",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = BrandDarkGreen
                                        )
                                    }
                                }

                                val (statusText, statusBg, statusFg) = when (connectionState) {
                                    is PrinterConnectionState.Connected -> Triple(
                                        if (isTamil) "இணைக்கப்பட்டது" else "Connected",
                                        AppTheme.colors.successBg,
                                        AppTheme.colors.success
                                    )
                                    is PrinterConnectionState.Connecting -> Triple(
                                        if (isTamil) "இணைக்கிறது…" else "Connecting…",
                                        AppTheme.colors.goldBg,
                                        AppTheme.colors.gold
                                    )
                                    is PrinterConnectionState.BluetoothDisabled -> Triple(
                                        if (isTamil) "புளூடூத் அணைப்பு" else "Bluetooth OFF",
                                        AppTheme.colors.alertBg,
                                        AppTheme.colors.alert
                                    )
                                    is PrinterConnectionState.BluetoothUnavailable -> Triple(
                                        if (isTamil) "புளூடூத் இல்லை" else "Unavailable",
                                        AppTheme.colors.alertBg,
                                        AppTheme.colors.alert
                                    )
                                    is PrinterConnectionState.Failed -> Triple(
                                        if (isTamil) "இணைப்பு தோல்வி" else "Failed",
                                        AppTheme.colors.alertBg,
                                        AppTheme.colors.alert
                                    )
                                    else -> Triple(
                                        if (activeProfile == null) {
                                            if (isTamil) "அமைக்கப்படவில்லை" else "Not Configured"
                                        } else {
                                            if (isTamil) "துண்டிக்கப்பட்டது" else "Disconnected"
                                        },
                                        AppTheme.colors.cardBg,
                                        AppTheme.colors.textSecondary
                                    )
                                }

                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = statusBg,
                                    modifier = Modifier.testTag("pill_printer_status")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Link,
                                            contentDescription = null,
                                            tint = statusFg,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = statusText,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = statusFg
                                        )
                                    }
                                }
                            }

                            // Battery indicator ONLY when actually reported by hardware (never fabricated)
                            if (batteryPercent != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.testTag("row_printer_battery")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.BatteryStd,
                                        contentDescription = null,
                                        tint = BrandDarkGreen,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (isTamil) "பேட்டரி: $batteryPercent%" else "Battery: $batteryPercent%",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = AppTheme.colors.textPrimary
                                    )
                                }
                            } else if (activeProfile != null) {
                                Text(
                                    text = "${if (isTamil) draftPaperWidth.labelTa else draftPaperWidth.labelEn} · ${activeProfile.clampedPrintableDots()} dots · ${if (isTamil) activeProfile.compatibilityStatus.labelTa else activeProfile.compatibilityStatus.labelEn}",
                                    fontSize = 11.sp,
                                    color = AppTheme.colors.textSecondary
                                )
                            } else {
                                Text(
                                    text = if (isTamil) {
                                        "58 மி.மீ / 80 மி.மீ புளூடூத் தெர்மல் பிரிண்டரைத் தேடி இணைக்கவும்."
                                    } else {
                                        "Scan and pair a 58 mm or 80 mm Bluetooth thermal printer."
                                    },
                                    fontSize = 12.sp,
                                    color = AppTheme.colors.textSecondary
                                )
                            }
                        }
                    }
                }

                if (savedBannerVisible) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().testTag("banner_settings_saved"),
                        shape = RoundedCornerShape(12.dp),
                        color = AppTheme.colors.successBg,
                        border = BorderStroke(1.dp, AppTheme.colors.success.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = AppTheme.colors.success, modifier = Modifier.size(18.dp))
                            Text(
                                text = if (isTamil) "பிரிண்டர் அமைப்புகள் சேமிக்கப்பட்டன." else "Printer settings saved.",
                                color = AppTheme.colors.success,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                // 2. Collapsible Printer Preferences Card (matches Reference #1 Section 1)
                CollapsiblePrinterCard(
                    title = if (isTamil) "பிரிண்டர் விருப்பங்கள்" else "Printer Preferences",
                    icon = Icons.Default.Tune,
                    expanded = prefsExpanded,
                    onToggleExpand = { prefsExpanded = !prefsExpanded },
                    headerTag = "section_printer_preferences"
                ) {
                    PrinterSwitchRow(
                        icon = Icons.Default.Print,
                        title = if (isTamil) "ரசீது அச்சிடுதலை இயக்கு" else "Enable receipt printing",
                        checked = draftPrefs.printingEnabled,
                        tag = "switch_printer_enable",
                        onCheckedChange = {
                            savedBannerVisible = false
                            draftPrefs = draftPrefs.copy(printingEnabled = it)
                        }
                    )
                    HorizontalDivider(color = AppTheme.colors.divider)

                    PrinterSwitchRow(
                        icon = Icons.Default.Sync,
                        title = if (isTamil) "வேலை சேமித்தவுடன் தானியங்கி அச்சு" else "Auto-print after saving work",
                        subtitle = if (isTamil) "சேமித்தவுடன் சுருக்கமான வேலை ரசீதை அச்சிடும்" else "Prints compact tractor work bill automatically",
                        checked = draftPrefs.autoPrintWorkBill,
                        enabled = draftPrefs.printingEnabled,
                        tag = "switch_auto_print_work",
                        onCheckedChange = {
                            savedBannerVisible = false
                            draftPrefs = draftPrefs.copy(autoPrintWorkBill = it)
                        }
                    )
                    HorizontalDivider(color = AppTheme.colors.divider)

                    PrinterSwitchRow(
                        icon = Icons.Default.Payments,
                        title = if (isTamil) "வசூல் பதிந்தவுடன் தானியங்கி அச்சு" else "Auto-print after collecting payment",
                        subtitle = if (isTamil) "வசூல் பதிந்தவுடன் ரசீதை அச்சிடும்" else "Prints collection receipt automatically",
                        checked = draftPrefs.autoPrintCollectionReceipt,
                        enabled = draftPrefs.printingEnabled,
                        tag = "switch_auto_print_collection",
                        onCheckedChange = {
                            savedBannerVisible = false
                            draftPrefs = draftPrefs.copy(autoPrintCollectionReceipt = it)
                        }
                    )
                    HorizontalDivider(color = AppTheme.colors.divider)

                    PrinterSwitchRow(
                        icon = Icons.Default.Visibility,
                        title = if (isTamil) "அச்சிடும் முன் முன்னோட்டம் காட்டு" else "Show preview before manual printing",
                        checked = draftPrefs.showPreviewBeforeManualPrint,
                        enabled = draftPrefs.printingEnabled,
                        tag = "switch_show_print_preview",
                        onCheckedChange = {
                            savedBannerVisible = false
                            draftPrefs = draftPrefs.copy(showPreviewBeforeManualPrint = it)
                        }
                    )
                    HorizontalDivider(color = AppTheme.colors.divider)

                    PrinterSwitchRow(
                        icon = Icons.Default.Refresh,
                        title = if (isTamil) "தானாக மீண்டும் இணை" else "Automatically reconnect",
                        checked = draftPrefs.autoReconnect,
                        enabled = draftPrefs.printingEnabled,
                        tag = "switch_auto_reconnect",
                        onCheckedChange = {
                            savedBannerVisible = false
                            draftPrefs = draftPrefs.copy(autoReconnect = it)
                        }
                    )
                    HorizontalDivider(color = AppTheme.colors.divider)

                    // Paper Size Pills (58 mm / 80 mm) matching Reference #1
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SoftIconCircle(Icons.Default.Description)
                            Text(
                                text = if (isTamil) "காகித அளவு" else "Paper Size",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppTheme.colors.textPrimary
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PaperWidthMm.entries.forEach { preset ->
                                val active = draftPaperWidth == preset
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            savedBannerVisible = false
                                            draftPaperWidth = preset
                                        }
                                        .testTag("btn_paper_${preset.widthMm}mm"),
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (active) SoftSageGreen else Color.White,
                                    border = BorderStroke(1.dp, if (active) BrandDarkGreen else AppTheme.colors.cardBorder)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (active) {
                                            Icon(Icons.Default.Check, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(14.dp))
                                        }
                                        Text(
                                            text = if (isTamil) preset.labelTa else preset.labelEn,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (active) BrandDarkGreen else AppTheme.colors.textSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = AppTheme.colors.divider)

                    // Copies (1-3)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SoftIconCircle(Icons.Default.Print)
                            Text(
                                text = if (isTamil) "நகல்கள்" else "Copies",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppTheme.colors.textPrimary
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(1, 2, 3).forEach { count ->
                                val active = draftPrefs.copies == count
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            savedBannerVisible = false
                                            draftPrefs = draftPrefs.copy(copies = count)
                                        }
                                        .testTag("btn_copies_$count"),
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (active) SoftSageGreen else Color.White,
                                    border = BorderStroke(1.dp, if (active) BrandDarkGreen else AppTheme.colors.cardBorder)
                                ) {
                                    Text(
                                        text = "$count",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (active) BrandDarkGreen else AppTheme.colors.textSecondary,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }
                    AnimatedVisibility(visible = draftPrefs.copies > 1) {
                        Column {
                            HorizontalDivider(color = AppTheme.colors.divider)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("section_copy_pause_selector"),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (isTamil) "நகல்களுக்கு இடையே இடைவெளி (கிழிக்கும் நேரம்)" else "Pause between copies (tear-off time)",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppTheme.colors.textPrimary
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    PrinterPreferences.VALID_COPY_PAUSE_SECONDS.forEach { sec ->
                                        val active = draftPrefs.sanitizedCopyPauseSeconds() == sec
                                        Surface(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    savedBannerVisible = false
                                                    draftPrefs = draftPrefs.copy(copyPauseSeconds = sec)
                                                }
                                                .testTag("btn_copy_pause_$sec"),
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (active) SoftSageGreen else Color.White,
                                            border = BorderStroke(1.dp, if (active) BrandDarkGreen else AppTheme.colors.cardBorder)
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(vertical = 8.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = if (isTamil) "${sec}வி" else "${sec}s",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (active) BrandDarkGreen else AppTheme.colors.textSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = AppTheme.colors.divider)

                    // Receipt Language (Follow App / English / Tamil)
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SoftIconCircle(Icons.Default.Translate)
                            Text(
                                text = if (isTamil) "ரசீது மொழி" else "Receipt Language",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppTheme.colors.textPrimary
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ReceiptLanguagePreference.entries.forEach { lang ->
                                val active = draftPrefs.receiptLanguage == lang
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            savedBannerVisible = false
                                            draftPrefs = draftPrefs.copy(receiptLanguage = lang)
                                        }
                                        .testTag("btn_receipt_lang_${lang.name}"),
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (active) SoftSageGreen else Color.White,
                                    border = BorderStroke(1.dp, if (active) BrandDarkGreen else AppTheme.colors.cardBorder)
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (isTamil) lang.labelTa else lang.labelEn,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (active) BrandDarkGreen else AppTheme.colors.textSecondary,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = AppTheme.colors.divider)

                    // Unicode Raster (Tamil Safe) read-only indicator — NO raw UTF-8 code-page control
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("row_unicode_raster_mode"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(SoftSageGreen),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("அ", color = BrandDarkGreen, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                            Column {
                                Text(
                                    text = if (isTamil) "அச்சு முறை" else "Print Language Handling",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AppTheme.colors.textPrimary
                                )
                                Text(
                                    text = if (isTamil) "தமிழ் மற்றும் ₹ பிழையின்றி அச்சிடப்படும்"
                                    else "Monochrome graphics — safe for Tamil & ₹",
                                    fontSize = 11.sp,
                                    color = AppTheme.colors.textSecondary
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = SoftSageGreen,
                            border = BorderStroke(1.dp, BrandDarkGreen.copy(alpha = 0.25f))
                        ) {
                            Text(
                                text = if (isTamil) "தமிழ் பாதுகாப்பான படம்" else "Unicode Raster",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = BrandDarkGreen,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // 3. Collapsible Receipt Content Card (Mandatory Always-Included + Optional Toggles)
                CollapsiblePrinterCard(
                    title = if (isTamil) "ரசீது உள்ளடக்கம்" else "Receipt Content",
                    icon = Icons.Default.Description,
                    expanded = contentExpanded,
                    onToggleExpand = { contentExpanded = !contentExpanded },
                    headerTag = "section_receipt_content"
                ) {
                    // Always Included (Required) — CANNOT be turned off
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("block_required_receipt_fields"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(15.dp))
                            Text(
                                text = if (isTamil) "எப்போதும் சேர்க்கப்படும் (கட்டாயம்)" else "Always Included (Required)",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = BrandDarkGreen
                            )
                        }
                        val requiredFields = if (isTamil) {
                            listOf("நிறுவனப் பெயர்", "ரசீது எண்", "தேதி & நேரம்", "வாடிக்கையாளர்", "வேலை / வசூல் விவரம்", "தொகை & நிலுவை")
                        } else {
                            listOf("Business name", "Bill / Receipt no.", "Date & time", "Customer name", "Work / Payment details", "Totals & balance due")
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            requiredFields.forEach { label ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = SoftSageGreen
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = BrandDarkGreen,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = AppTheme.colors.divider)

                    // Optional content toggles with exact spec defaults
                    Text(
                        text = if (isTamil) "விருப்ப விவரங்கள்" else "Optional Details",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppTheme.colors.textSecondary,
                        modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 2.dp)
                    )

                    val content = draftPrefs.contentPreferences
                    OptionalContentToggle(
                        title = if (isTamil) "நிறுவன தொலைபேசி எண்" else "Business phone number",
                        checked = content.showBusinessPhone,
                        tag = "switch_content_business_phone",
                        onCheckedChange = {
                            savedBannerVisible = false
                            draftPrefs = draftPrefs.copy(contentPreferences = content.copy(showBusinessPhone = it))
                        }
                    )
                    OptionalContentToggle(
                        title = if (isTamil) "நிறுவன முகவரி" else "Business address",
                        checked = content.showBusinessAddress,
                        tag = "switch_content_business_address",
                        onCheckedChange = {
                            savedBannerVisible = false
                            draftPrefs = draftPrefs.copy(contentPreferences = content.copy(showBusinessAddress = it))
                        }
                    )
                    OptionalContentToggle(
                        title = if (isTamil) "உரிமையாளர் / பதிவு செய்தவர்" else "Owner / Recorded by",
                        checked = content.showOwnerOrRecordedBy,
                        tag = "switch_content_owner",
                        onCheckedChange = {
                            savedBannerVisible = false
                            draftPrefs = draftPrefs.copy(contentPreferences = content.copy(showOwnerOrRecordedBy = it))
                        }
                    )
                    OptionalContentToggle(
                        title = if (isTamil) "வாடிக்கையாளர் தொலைபேசி" else "Customer phone",
                        checked = content.showCustomerPhone,
                        tag = "switch_content_customer_phone",
                        onCheckedChange = {
                            savedBannerVisible = false
                            draftPrefs = draftPrefs.copy(contentPreferences = content.copy(showCustomerPhone = it))
                        }
                    )
                    OptionalContentToggle(
                        title = if (isTamil) "நிறுவன சின்னம் (லோகோ)" else "Business logo (if configured)",
                        checked = content.showBusinessLogo,
                        tag = "switch_content_logo",
                        onCheckedChange = {
                            savedBannerVisible = false
                            draftPrefs = draftPrefs.copy(contentPreferences = content.copy(showBusinessLogo = it))
                        }
                    )
                    OptionalContentToggle(
                        title = if (isTamil) "கீழ்க்குறிப்பு (Footer note)" else "Footer note",
                        checked = content.showFooterNote,
                        tag = "switch_content_footer",
                        onCheckedChange = {
                            savedBannerVisible = false
                            draftPrefs = draftPrefs.copy(contentPreferences = content.copy(showFooterNote = it))
                        }
                    )

                    if (content.showFooterNote) {
                        OutlinedTextField(
                            value = content.footerNoteText,
                            onValueChange = {
                                savedBannerVisible = false
                                draftPrefs = draftPrefs.copy(
                                    contentPreferences = content.copy(footerNoteText = it.take(80))
                                )
                            },
                            label = { Text(if (isTamil) "விருப்ப கீழ்க்குறிப்பு" else "Optional footer note") },
                            placeholder = { Text(if (isTamil) "எ.கா: நன்றி!" else "e.g., Thank you!") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .testTag("input_footer_note")
                        )
                    }
                }

                // 4. Collapsible Connection & Testing Card (matches Reference #1 Section 3)
                CollapsiblePrinterCard(
                    title = if (isTamil) "இணைப்பு & சோதனை" else "Connection & Testing",
                    icon = Icons.Default.Power,
                    expanded = testingExpanded,
                    onToggleExpand = { testingExpanded = !testingExpanded },
                    headerTag = "section_connection_testing"
                ) {
                    ActionNavRow(
                        icon = Icons.Default.Search,
                        title = if (isTamil) "பிரிண்டர்களைத் தேடு" else "Scan Printers",
                        subtitle = if (isTamil) "புளூடூத் பிரிண்டர்களைக் கண்டறிந்து இணை" else "Find and pair available Bluetooth printers",
                        tag = "btn_printer_scan_devices",
                        onClick = onOpenDiscovery
                    )
                    HorizontalDivider(color = AppTheme.colors.divider)

                    ActionNavRow(
                        icon = Icons.Default.Refresh,
                        title = if (isConnected) {
                            if (isTamil) "பிரிண்டரைத் துண்டி" else "Disconnect Printer"
                        } else {
                            if (isTamil) "மீண்டும் இணை" else "Reconnect"
                        },
                        subtitle = if (isConnected) {
                            if (isTamil) "தற்போதைய புளூடூத் இணைப்பைத் துண்டிக்கவும்" else "Close the active Bluetooth connection"
                        } else {
                            if (isTamil) "சேமிக்கப்பட்ட பிரிண்டருடன் மீண்டும் இணை" else "Reconnect to the default saved printer"
                        },
                        tag = "btn_printer_reconnect",
                        onClick = { if (isConnected) onDisconnect() else onReconnect() }
                    )
                    HorizontalDivider(color = AppTheme.colors.divider)

                    ActionNavRow(
                        icon = Icons.Default.Settings,
                        title = if (isTamil) "சேமிக்கப்பட்ட பிரிண்டர்கள் (${savedProfiles.size})" else "Saved Printers (${savedProfiles.size})",
                        subtitle = if (isTamil) "இயல்புநிலை தேர்வு, பெயர் மாற்றம் மற்றும் நீக்கம்" else "Set default, rename, or remove local printer profiles",
                        tag = "btn_printer_saved_list",
                        onClick = onOpenSavedPrinters
                    )
                    HorizontalDivider(color = AppTheme.colors.divider)

                    if (activeProfile != null) {
                        ActionNavRow(
                            icon = Icons.Default.Tune,
                            title = if (isTamil) "பிரிண்டர் அளவுத்திருத்தம்" else "Printer Configuration & Calibration",
                            subtitle = "${activeProfile.clampedPrintableDots()} dots · ${if (isTamil) activeProfile.protocol.labelTa else activeProfile.protocol.labelEn}",
                            tag = "btn_printer_configure",
                            onClick = { onOpenConfiguration(activeProfile) }
                        )
                        HorizontalDivider(color = AppTheme.colors.divider)
                    }

                    ActionNavRow(
                        icon = Icons.Default.Print,
                        title = if (isTamil) "சோதனைப் பக்கம் அச்சிடு" else "Print Compatibility Test",
                        subtitle = if (isTamil) "தமிழ், ஆங்கிலம் & ₹ அச்சை சரிபார்க்கவும் (தரவு சேமிக்கப்படாது)"
                        else "Print synthetic Tamil/English/₹ test page (no record saved)",
                        tag = "btn_printer_print_test",
                        onClick = onPrintCompatibilityTest
                    )
                    HorizontalDivider(color = AppTheme.colors.divider)

                    ActionNavRow(
                        icon = Icons.Default.Description,
                        title = if (isTamil) "மாதிரி சோதனை ரசீதைப் பார்" else "View Sample Compatibility Receipt",
                        subtitle = if (isTamil) "58 மி.மீ / 80 மி.மீ அச்சு பட முன்னோட்டத்தைப் பார்"
                        else "Inspect exact 58 mm / 80 mm monochrome raster output",
                        tag = "btn_printer_view_sample",
                        onClick = onViewSampleReceipt
                    )
                }

                // 5. Tamil-Safe Rendering Info Callout (matches Reference #1 bottom callout)
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("callout_tamil_safe_info"),
                    shape = RoundedCornerShape(14.dp),
                    color = SoftSageGreen,
                    border = BorderStroke(1.dp, BrandDarkGreen.copy(alpha = 0.2f))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = BrandDarkGreen,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = if (isTamil) {
                                "தமிழ் மற்றும் ஆங்கிலப் பெயர்கள் பிழையின்றி அச்சிடப்பட, அவை பாதுகாப்பான யூனிகோட் கருப்பு-வெள்ளை படமாக (Raster) அனுப்பப்படுகின்றன."
                            } else {
                                "Tamil and English names are rendered safely as monochrome Unicode graphics so they print accurately instead of garbled characters."
                            },
                            fontSize = 13.sp,
                            color = BrandDarkGreen,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        }

        // Sticky bottom Cancel + Save Settings footer matching Reference #1
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            color = Color.White,
            shadowElevation = 6.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("btn_printer_settings_cancel"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                ) {
                    Text(
                        text = if (isTamil) "ரத்து" else "Cancel",
                        color = BrandDarkGreen,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                }
                Button(
                    onClick = {
                        onSavePreferences(draftPrefs, draftPaperWidth)
                        savedBannerVisible = true
                    },
                    modifier = Modifier
                        .weight(1.35f)
                        .height(48.dp)
                        .testTag("btn_printer_settings_save"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isTamil) "சேமி" else "Save Settings",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun CollapsiblePrinterCard(
    title: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    headerTag: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .testTag(headerTag),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SoftIconCircle(icon)
                    Text(
                        text = title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = BrandDarkGreen
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse section" else "Expand section",
                    tint = BrandDarkGreen
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = AppTheme.colors.divider)
                    content()
                }
            }
        }
    }
}

@Composable
private fun SoftIconCircle(icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(SoftSageGreen),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun PrinterSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SoftIconCircle(icon)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (enabled) AppTheme.colors.textPrimary else AppTheme.colors.textMuted
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        fontSize = 11.sp,
                        color = AppTheme.colors.textSecondary
                    )
                }
            }
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = BrandDarkGreen
            )
        )
    }
}

@Composable
private fun OptionalContentToggle(
    title: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            color = AppTheme.colors.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = BrandDarkGreen
            )
        )
    }
}

@Composable
private fun ActionNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SoftIconCircle(icon)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.colors.textPrimary)
            Text(text = subtitle, fontSize = 12.sp, color = AppTheme.colors.textSecondary)
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = AppTheme.colors.textMuted
        )
    }
}

@Composable
private fun TransmissionOutcomeDialog(
    outcome: PrintTransmissionOutcome,
    profile: ThermalPrinterProfile?,
    isTamil: Boolean,
    onConfirmPrintedClearly: () -> Unit,
    onReportGarbled: () -> Unit,
    onDismiss: () -> Unit
) {
    when (outcome) {
        is PrintTransmissionOutcome.SentToPrinter -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = { Icon(Icons.Default.Print, contentDescription = null, tint = BrandDarkGreen) },
                title = {
                    Text(
                        text = if (isTamil) "சோதனைப் பக்கம் பிரிண்டருக்கு அனுப்பப்பட்டது"
                        else "Test page sent to printer",
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = if (isTamil) {
                            "${outcome.bytesSent} பைட்கள் அனுப்பப்பட்டன. காகிதத்தில் தமிழ், ஆங்கிலம் மற்றும் ₹ தெளிவாகவும் ஓரங்கள் வெட்டப்படாமலும் அச்சிடப்பட்டதா?"
                        } else {
                            "Sent ${outcome.bytesSent} bytes. Please inspect the printed paper — did Tamil, English, and ₹ print clearly without clipping?"
                        },
                        lineHeight = 20.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = onConfirmPrintedClearly,
                        colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen),
                        modifier = Modifier.testTag("btn_test_confirm_clear")
                    ) {
                        Text(if (isTamil) "ஆம், தெளிவாக அச்சானது" else "Yes, Printed Clearly")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = onReportGarbled,
                        modifier = Modifier.testTag("btn_test_report_garbled")
                    ) {
                        Text(if (isTamil) "பிழை / சரிசெய்யவும்" else "Garbled / Calibrate")
                    }
                }
            )
        }

        is PrintTransmissionOutcome.UncertainPartialTransmission -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = AppTheme.colors.alert) },
                title = {
                    Text(if (isTamil) "பகுதி பரிமாற்றம்" else "Connection Interrupted Mid-Print")
                },
                text = {
                    Text(
                        if (isTamil) {
                            "${outcome.bytesSent} / ${outcome.totalBytes} பைட்கள் அனுப்பப்பட்ட பிறகு இணைப்பு துண்டிக்கப்பட்டது. மீண்டும் முயற்சிப்பதற்கு முன் காகிதத்தைச் சரிபார்க்கவும்."
                        } else {
                            "Connection dropped after sending ${outcome.bytesSent} of ${outcome.totalBytes} bytes. Check paper output before retrying to avoid duplicate prints."
                        }
                    )
                },
                confirmButton = {
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                    ) {
                        Text(if (isTamil) "சரி" else "OK")
                    }
                }
            )
        }

        is PrintTransmissionOutcome.Failed -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = AppTheme.colors.alert) },
                title = {
                    Text(if (isTamil) "அச்சு தோல்வியடைந்தது" else "Could Not Send Test Print")
                },
                text = {
                    Text(
                        if (isTamil) outcome.reason.labelTa else outcome.reason.labelEn
                    )
                },
                confirmButton = {
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                    ) {
                        Text(if (isTamil) "சரி" else "OK")
                    }
                }
            )
        }
    }
}

/**
 * Renders and displays the exact monochrome Bitmap produced by UnicodeRasterRenderer
 * so users see the actual dot-for-dot thermal output for 58 mm and 80 mm paper.
 */
@Composable
fun SampleCompatibilityReceiptDialog(
    initialPaperWidth: PaperWidthMm,
    initialPrintableDots: Int,
    isTamil: Boolean,
    onDismiss: () -> Unit
) {
    var previewPaper by remember { mutableStateOf(initialPaperWidth) }
    val previewDots = if (previewPaper == initialPaperWidth) {
        initialPrintableDots
    } else {
        previewPaper.defaultPrintableDots
    }

    val bitmap: Bitmap = remember(previewPaper, previewDots) {
        UnicodeRasterRenderer.renderCompatibilityTestBitmap(
            paperWidth = previewPaper,
            printableDotsWidth = previewDots
        )
    }

    DisposableEffect(bitmap) {
        onDispose {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth().testTag("dialog_sample_compatibility_receipt"),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (isTamil) "மாதிரி சோதனை ரசீது முன்னோட்டம்" else "Compatibility Test Receipt Preview",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = BrandDarkGreen
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaperWidthMm.entries.forEach { preset ->
                        val active = previewPaper == preset
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { previewPaper = preset }
                                .testTag("btn_sample_paper_${preset.widthMm}"),
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) SoftSageGreen else AppTheme.colors.cardBg,
                            border = BorderStroke(1.dp, if (active) BrandDarkGreen else AppTheme.colors.cardBorder)
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${if (isTamil) preset.labelTa else preset.labelEn} (${preset.defaultPrintableDots} px)",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) BrandDarkGreen else AppTheme.colors.textSecondary
                                )
                            }
                        }
                    }
                }

                // Actual rasterized monochrome bitmap inside thermal-paper frame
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
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color.White,
                        shadowElevation = 2.dp
                    ) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "Monochrome Unicode compatibility test bitmap",
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("img_compatibility_bitmap")
                        )
                    }
                }

                Text(
                    text = if (isTamil) {
                        "அச்சுப் பட அளவு: ${bitmap.width} × ${bitmap.height} புள்ளிகள் (கருப்பு-வெள்ளை யூனிகோட் ராஸ்டர்)."
                    } else {
                        "Rendered bitmap: ${bitmap.width} × ${bitmap.height} dots (1-bit monochrome Unicode raster)."
                    },
                    fontSize = 11.sp,
                    color = AppTheme.colors.textSecondary
                )

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_close_sample_receipt"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                ) {
                    Text(if (isTamil) "மூடு" else "Close", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
