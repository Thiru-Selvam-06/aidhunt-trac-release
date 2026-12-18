package com.example.ui.screens.printer

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.printing.BluetoothPermissionHelper
import com.example.printing.DiscoveredBluetoothDevice
import com.example.printing.PrinterConnectionState
import com.example.printing.ThermalPrinterProfile
import com.example.ui.theme.AppTheme
import com.example.ui.theme.BrandDarkGreen
import com.example.ui.theme.SoftSageGreen

/**
 * Bluetooth Devices discovery screen modeled on approved Mobile Printer Flow (Panel 3),
 * with Android version-aware permission requests, Bluetooth enablement, SRS588 PIN guidance,
 * Saved Printers, Previously Paired Devices, and Nearby Devices sections.
 */
@Composable
fun PrinterDiscoveryScreen(
    connectionState: PrinterConnectionState,
    savedProfiles: List<ThermalPrinterProfile>,
    defaultPrinterAddress: String?,
    pairedDevices: List<DiscoveredBluetoothDevice>,
    nearbyDevices: List<DiscoveredBluetoothDevice>,
    isScanning: Boolean,
    isBluetoothAvailable: Boolean,
    isBluetoothEnabled: Boolean,
    isTamil: Boolean,
    onRefreshPaired: () -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onSelectDevice: (address: String, name: String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var permissionDeniedOnce by remember { mutableStateOf(false) }
    var hasPermissions by remember {
        mutableStateOf(BluetoothPermissionHelper.hasDiscoveryPermissions(context))
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = BluetoothPermissionHelper.hasDiscoveryPermissions(context) ||
            (results.isNotEmpty() && results.values.all { it })
        hasPermissions = granted
        if (granted) {
            permissionDeniedOnce = false
            onRefreshPaired()
            if (isBluetoothEnabled) onStartScan()
        } else {
            permissionDeniedOnce = true
        }
    }

    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        onRefreshPaired()
        if (BluetoothPermissionHelper.hasDiscoveryPermissions(context)) {
            onStartScan()
        }
    }

    LaunchedEffect(hasPermissions, isBluetoothEnabled) {
        if (hasPermissions && isBluetoothEnabled) {
            onRefreshPaired()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onStopScan()
        }
    }

    BackHandler {
        onStopScan()
        onBack()
    }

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
            // Top guidance banner matching Reference #2 Panel 3
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("banner_bluetooth_guidance"),
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFFEFF6FF),
                border = BorderStroke(1.dp, Color(0xFFBFDBFE))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFDBEAFE)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bluetooth,
                            contentDescription = null,
                            tint = Color(0xFF1D4ED8),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = if (isTamil) {
                                "உங்கள் தெர்மல் பிரிண்டரை இணைக்க புளூடூத் அனுமதியை வழங்கவும் (58 மி.மீ / 80 மி.மீ)."
                            } else {
                                "Allow Bluetooth permission and pair with your thermal printer (58 mm / 80 mm supported)."
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF1E3A8A),
                            lineHeight = 18.sp
                        )
                        Text(
                            text = if (isTamil) {
                                "ஆண்ட்ராய்டு இணைப்பு PIN கேட்டால், 0000 உள்ளிடவும்."
                            } else {
                                "If Android requests a pairing PIN, enter 0000."
                            },
                            fontSize = 12.sp,
                            color = Color(0xFF1D4ED8)
                        )
                    }
                }
            }

            // Hardware / Bluetooth / Permission blocking cards (mutually exclusive & actionable)
            if (!isBluetoothAvailable || connectionState is PrinterConnectionState.BluetoothUnavailable) {
                DiscoveryStatusCard(
                    tag = "card_bt_unavailable",
                    icon = Icons.Default.BluetoothDisabled,
                    iconTint = AppTheme.colors.alert,
                    iconBg = AppTheme.colors.alertBg,
                    title = if (isTamil) "புளூடூத் கிடைக்கவில்லை" else "Bluetooth Unavailable",
                    body = if (isTamil) {
                        "இந்த சாதனத்தில் புளூடூத் வன்பொருள் இல்லை. பிரிண்டரை இணைக்க புளூடூத் ஆதரவுள்ள ஆண்ட்ராய்டு தொலைபேசியைப் பயன்படுத்தவும்."
                    } else {
                        "Bluetooth hardware is not available on this device. Use a Bluetooth-capable Android phone to connect a thermal printer."
                    }
                )
            } else if (!hasPermissions || connectionState is PrinterConnectionState.PermissionRequired) {
                DiscoveryStatusCard(
                    tag = "card_bt_permission_required",
                    icon = Icons.Default.Bluetooth,
                    iconTint = BrandDarkGreen,
                    iconBg = SoftSageGreen,
                    title = if (isTamil) "புளூடூத் அனுமதி தேவை" else "Bluetooth Permission Required",
                    body = if (isTamil) {
                        "அருகிலுள்ள பிரிண்டர்களைத் தேட மற்றும் இணைக்க ஆண்ட்ராய்டு புளூடூத் அனுமதி தேவை."
                    } else {
                        "Grant Bluetooth permission to discover nearby printers and connect to paired thermal printers."
                    },
                    primaryLabel = if (isTamil) "புளூடூத் அனுமதி வழங்கு" else "Allow Bluetooth Permission",
                    primaryTag = "btn_printer_grant_permission",
                    onPrimary = {
                        val missing = BluetoothPermissionHelper.missingPermissions(
                            context,
                            BluetoothPermissionHelper.requiredDiscoveryPermissions()
                        )
                        if (missing.isEmpty()) {
                            hasPermissions = true
                            onRefreshPaired()
                            if (isBluetoothEnabled) onStartScan()
                        } else {
                            permissionLauncher.launch(missing.toTypedArray())
                        }
                    },
                    secondaryLabel = if (permissionDeniedOnce) {
                        if (isTamil) "செயலி அமைப்புகளைத் திற" else "Open App Settings"
                    } else null,
                    secondaryTag = "btn_printer_open_app_settings",
                    onSecondary = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)
                                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                            )
                        }
                    }
                )
            } else if (!isBluetoothEnabled || connectionState is PrinterConnectionState.BluetoothDisabled) {
                DiscoveryStatusCard(
                    tag = "card_bt_disabled",
                    icon = Icons.Default.BluetoothDisabled,
                    iconTint = AppTheme.colors.alert,
                    iconBg = AppTheme.colors.alertBg,
                    title = if (isTamil) "புளூடூத் அணைக்கப்பட்டுள்ளது" else "Bluetooth Is Turned Off",
                    body = if (isTamil) {
                        "அருகிலுள்ள தெர்மல் பிரிண்டர்களைக் கண்டறிய புளூடூத்தை இயக்கவும்."
                    } else {
                        "Turn on Bluetooth to see paired devices and scan for nearby thermal printers."
                    },
                    primaryLabel = if (isTamil) "புளூடூத்தை இயக்கு" else "Turn On Bluetooth",
                    primaryTag = "btn_printer_enable_bt",
                    onPrimary = {
                        runCatching {
                            enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                        }
                    },
                    secondaryLabel = if (isTamil) "புளூடூத் அமைப்புகள்" else "Bluetooth Settings",
                    secondaryTag = "btn_printer_open_bt_settings_discovery",
                    onSecondary = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            )
                        }
                    }
                )
            } else {
                // Section 1: Saved Printers (device-local profiles)
                if (savedProfiles.isNotEmpty()) {
                    DeviceSectionCard(
                        title = if (isTamil) "சேமிக்கப்பட்ட பிரிண்டர்கள்" else "Saved Printers",
                        tag = "section_saved_printers"
                    ) {
                        savedProfiles.forEachIndexed { idx, profile ->
                            val isConnected = connectedAddress.equals(profile.address, ignoreCase = true)
                            val isDefault = defaultPrinterAddress.equals(profile.address, ignoreCase = true)
                            val subtitle = buildString {
                                append(if (isTamil) profile.paperWidth.labelTa else profile.paperWidth.labelEn)
                                append(" · ")
                                append(
                                    when {
                                        isConnected -> if (isTamil) "இணைக்கப்பட்டது" else "Connected"
                                        isDefault -> if (isTamil) "இயல்புநிலை · இணைக்க தட்டவும்" else "Default · Tap to connect"
                                        else -> if (isTamil) "சேமிக்கப்பட்டது · இணைக்க தட்டவும்" else "Saved · Tap to connect"
                                    }
                                )
                            }
                            BluetoothDeviceRow(
                                name = profile.displayName,
                                address = profile.address,
                                subtitle = subtitle,
                                isSelected = isConnected,
                                tag = "saved_printer_row_${idx}",
                                onClick = { onSelectDevice(profile.address, profile.displayName) }
                            )
                            if (idx < savedProfiles.lastIndex) {
                                HorizontalDivider(color = AppTheme.colors.divider)
                            }
                        }
                    }
                }

                // Section 2: Previously Paired Devices
                DeviceSectionCard(
                    title = if (isTamil) "முன்பு இணைக்கப்பட்ட சாதனங்கள்" else "Previously Paired Devices",
                    tag = "section_paired_devices"
                ) {
                    if (pairedDevices.isEmpty()) {
                        Text(
                            text = if (isTamil) {
                                "இணைக்கப்பட்ட புளூடூத் சாதனங்கள் எதுவும் இல்லை."
                            } else {
                                "No previously paired Bluetooth devices found."
                            },
                            fontSize = 13.sp,
                            color = AppTheme.colors.textSecondary,
                            modifier = Modifier.padding(14.dp)
                        )
                    } else {
                        pairedDevices.forEachIndexed { idx, device ->
                            val isConnected = connectedAddress.equals(device.address, ignoreCase = true)
                            val subtitle = when {
                                isConnected -> if (isTamil) "இணைக்கப்பட்டது · தயார்" else "Connected · Ready"
                                device.isSaved -> if (isTamil) "இணைக்கப்பட்டது · சேமிக்கப்பட்டது" else "Paired · Saved"
                                else -> if (isTamil) "இணைக்கப்பட்டது · தயார்" else "Paired · Ready"
                            }
                            BluetoothDeviceRow(
                                name = device.displayName,
                                address = device.address,
                                subtitle = subtitle,
                                isSelected = isConnected,
                                tag = "paired_device_row_${idx}",
                                onClick = { onSelectDevice(device.address, device.displayName) }
                            )
                            if (idx < pairedDevices.lastIndex) {
                                HorizontalDivider(color = AppTheme.colors.divider)
                            }
                        }
                    }
                }

                // Section 3: Nearby Devices (with scan refresh / stop control)
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("section_nearby_devices"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (isTamil) "அருகிலுள்ள சாதனங்கள்" else "Nearby Devices",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppTheme.colors.textPrimary
                                )
                                if (isScanning) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = BrandDarkGreen
                                    )
                                }
                            }
                            IconButton(
                                onClick = { if (isScanning) onStopScan() else onStartScan() },
                                modifier = Modifier.size(48.dp).testTag("btn_printer_scan_toggle")
                            ) {
                                Icon(
                                    imageVector = if (isScanning) Icons.Default.Stop else Icons.Default.Refresh,
                                    contentDescription = if (isScanning) "Stop scanning" else "Scan nearby printers",
                                    tint = BrandDarkGreen
                                )
                            }
                        }
                        HorizontalDivider(color = AppTheme.colors.divider)

                        val filteredNearby = nearbyDevices.filterNot { n ->
                            pairedDevices.any { it.address.equals(n.address, ignoreCase = true) }
                        }

                        if (filteredNearby.isEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (isScanning) {
                                        if (isTamil) "அருகிலுள்ள புளூடூத் பிரிண்டர்களைத் தேடுகிறது…"
                                        else "Scanning for nearby Bluetooth printers…"
                                    } else {
                                        if (isTamil) "புதிய அருகிலுள்ள சாதனங்கள் எதுவும் கிடைக்கவில்லை."
                                        else "No new nearby devices found yet."
                                    },
                                    fontSize = 13.sp,
                                    color = AppTheme.colors.textSecondary
                                )
                                Text(
                                    text = if (isTamil) {
                                        "பிரிண்டர் இயக்கப்பட்டு அருகில் உள்ளதா என்பதை உறுதிசெய்து, மீண்டும் தேட தட்டவும்."
                                    } else {
                                        "Make sure your thermal printer is powered on and nearby, then tap Scan."
                                    },
                                    fontSize = 12.sp,
                                    color = AppTheme.colors.textMuted
                                )
                                if (!isScanning) {
                                    OutlinedButton(
                                        onClick = onStartScan,
                                        modifier = Modifier.height(48.dp).testTag("btn_printer_scan_empty"),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, BrandDarkGreen.copy(alpha = 0.35f))
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = if (isTamil) "அருகிலுள்ள பிரிண்டர்களைத் தேடு" else "Scan Nearby Printers",
                                            color = BrandDarkGreen,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        } else {
                            filteredNearby.forEachIndexed { idx, device ->
                                BluetoothDeviceRow(
                                    name = device.displayName,
                                    address = device.address,
                                    subtitle = if (device.isPaired) {
                                        if (isTamil) "இணைக்கப்பட்டது · தயார்" else "Paired · Ready"
                                    } else {
                                        if (isTamil) "இணைக்க தட்டவும்" else "Tap to pair"
                                    },
                                    isSelected = false,
                                    tag = "nearby_device_row_${idx}",
                                    onClick = { onSelectDevice(device.address, device.displayName) }
                                )
                                if (idx < filteredNearby.lastIndex) {
                                    HorizontalDivider(color = AppTheme.colors.divider)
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
private fun DeviceSectionCard(
    title: String,
    tag: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = AppTheme.colors.textPrimary,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
            )
            HorizontalDivider(color = AppTheme.colors.divider)
            content()
        }
    }
}

@Composable
private fun BluetoothDeviceRow(
    name: String,
    address: String,
    subtitle: String,
    isSelected: Boolean,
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
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(SoftSageGreen),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Print,
                contentDescription = null,
                tint = BrandDarkGreen,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = name,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.colors.textPrimary
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = if (isSelected) AppTheme.colors.success else AppTheme.colors.textSecondary
            )
            Text(
                text = address,
                fontSize = 11.sp,
                color = AppTheme.colors.textMuted
            )
        }
        Icon(
            imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = if (isSelected) "Connected" else "Select printer",
            tint = if (isSelected) BrandDarkGreen else AppTheme.colors.textMuted,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun DiscoveryStatusCard(
    tag: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    iconBg: Color,
    title: String,
    body: String,
    primaryLabel: String? = null,
    primaryTag: String? = null,
    onPrimary: (() -> Unit)? = null,
    secondaryLabel: String? = null,
    secondaryTag: String? = null,
    onSecondary: (() -> Unit)? = null
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier.size(52.dp).clip(CircleShape).background(iconBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(26.dp))
            }
            Text(text = title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.colors.textPrimary)
            Text(text = body, fontSize = 13.sp, color = AppTheme.colors.textSecondary, lineHeight = 19.sp)
            if (primaryLabel != null && onPrimary != null) {
                Button(
                    onClick = onPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .then(if (primaryTag != null) Modifier.testTag(primaryTag) else Modifier),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                ) {
                    Text(primaryLabel, fontWeight = FontWeight.SemiBold)
                }
            }
            if (secondaryLabel != null && onSecondary != null) {
                OutlinedButton(
                    onClick = onSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .then(if (secondaryTag != null) Modifier.testTag(secondaryTag) else Modifier),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = BrandDarkGreen, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(secondaryLabel, color = BrandDarkGreen, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
