package com.example.ui.screens.printer

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsBluetooth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.printing.ConnectionStage
import com.example.printing.PrinterConnectionState
import com.example.ui.theme.AppTheme
import com.example.ui.theme.BrandDarkGreen
import com.example.ui.theme.SoftSageGreen

/**
 * Crisp portable thermal printer vector thumbnail matching the clean TRAC hardware style.
 */
@Composable
fun ThermalPrinterVectorArt(
    isConnected: Boolean,
    modifier: Modifier = Modifier
) {
    val bgTint = if (isConnected) SoftSageGreen else AppTheme.colors.cardBg
    val ledColor = if (isConnected) AppTheme.colors.success else AppTheme.colors.textMuted

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bgTint),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
            val w = size.width
            val h = size.height

            // Emerging thermal paper slip
            val paperLeft = w * 0.28f
            val paperWidth = w * 0.44f
            val paperHeight = h * 0.34f
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(paperLeft, h * 0.08f),
                size = Size(paperWidth, paperHeight),
                cornerRadius = CornerRadius(4f, 4f)
            )
            drawRoundRect(
                color = Color(0xFFD1D5DB),
                topLeft = Offset(paperLeft, h * 0.08f),
                size = Size(paperWidth, paperHeight),
                cornerRadius = CornerRadius(4f, 4f),
                style = Stroke(width = 2f)
            )
            // Receipt text lines on slip
            val lineColor = Color(0xFF9CA3AF)
            drawLine(lineColor, Offset(paperLeft + 8f, h * 0.16f), Offset(paperLeft + paperWidth - 8f, h * 0.16f), strokeWidth = 2.5f)
            drawLine(lineColor, Offset(paperLeft + 8f, h * 0.23f), Offset(paperLeft + paperWidth - 14f, h * 0.23f), strokeWidth = 2f)
            drawLine(lineColor, Offset(paperLeft + 8f, h * 0.30f), Offset(paperLeft + paperWidth - 10f, h * 0.30f), strokeWidth = 2f)

            // Main charcoal body
            val bodyTop = h * 0.36f
            val bodyHeight = h * 0.54f
            drawRoundRect(
                color = Color(0xFF1F2937),
                topLeft = Offset(w * 0.12f, bodyTop),
                size = Size(w * 0.76f, bodyHeight),
                cornerRadius = CornerRadius(14f, 14f)
            )

            // Paper slot bar
            drawRoundRect(
                color = Color(0xFF111827),
                topLeft = Offset(w * 0.22f, bodyTop + 6f),
                size = Size(w * 0.56f, 8f),
                cornerRadius = CornerRadius(4f, 4f)
            )

            // Control panel band
            drawRoundRect(
                color = Color(0xFF374151),
                topLeft = Offset(w * 0.20f, bodyTop + bodyHeight * 0.42f),
                size = Size(w * 0.60f, bodyHeight * 0.38f),
                cornerRadius = CornerRadius(8f, 8f)
            )

            // Power / status / feed LEDs
            val ledY = bodyTop + bodyHeight * 0.61f
            drawCircle(color = ledColor, radius = 5f, center = Offset(w * 0.34f, ledY))
            drawCircle(color = Color(0xFF60A5FA), radius = 4f, center = Offset(w * 0.50f, ledY))
            drawCircle(color = Color(0xFFD1D5DB), radius = 4f, center = Offset(w * 0.66f, ledY))
        }
    }
}

/**
 * Animated Mobile Phone -> Bluetooth Signal -> Portable Thermal Printer graphic.
 */
@Composable
fun PrinterConnectingIllustration(
    isError: Boolean,
    isConnected: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "bt_wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "bt_wave_phase"
    )

    val primaryColor = when {
        isError -> AppTheme.colors.alert
        isConnected -> AppTheme.colors.success
        else -> BrandDarkGreen
    }
    val softTint = when {
        isError -> AppTheme.colors.alertBg
        isConnected -> AppTheme.colors.successBg
        else -> SoftSageGreen
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val centerY = h * 0.52f

        // Left: Mobile Phone silhouette
        val phoneW = w * 0.20f
        val phoneH = h * 0.62f
        val phoneLeft = w * 0.08f
        val phoneTop = centerY - phoneH / 2f
        drawRoundRect(
            color = Color(0xFF1F2937),
            topLeft = Offset(phoneLeft, phoneTop),
            size = Size(phoneW, phoneH),
            cornerRadius = CornerRadius(16f, 16f)
        )
        drawRoundRect(
            color = SoftSageGreen,
            topLeft = Offset(phoneLeft + 7f, phoneTop + 14f),
            size = Size(phoneW - 14f, phoneH - 28f),
            cornerRadius = CornerRadius(8f, 8f)
        )
        // Mini header on phone screen
        drawRoundRect(
            color = BrandDarkGreen,
            topLeft = Offset(phoneLeft + 7f, phoneTop + 14f),
            size = Size(phoneW - 14f, 16f),
            cornerRadius = CornerRadius(6f, 6f)
        )

        // Center: Bluetooth waves / connection bridge
        val bridgeStart = phoneLeft + phoneW + w * 0.04f
        val bridgeEnd = w * 0.68f
        val bridgeCenterX = (bridgeStart + bridgeEnd) / 2f

        // Dashed path connecting Phone and Printer
        val dotCount = 5
        for (i in 0 until dotCount) {
            val t = i.toFloat() / (dotCount - 1).coerceAtLeast(1)
            val x = bridgeStart + (bridgeEnd - bridgeStart) * t
            val pulse = if (!isError && !isConnected) {
                val dist = ((phase * dotCount) - i + dotCount) % dotCount
                if (dist < 1.2f) 1f else 0.30f
            } else {
                0.85f
            }
            drawCircle(
                color = primaryColor.copy(alpha = pulse),
                radius = if (!isError && !isConnected && pulse > 0.7f) 7f else 5f,
                center = Offset(x, centerY)
            )
        }

        // Center Bluetooth medallion with animated halo
        if (!isError && !isConnected) {
            val haloRadius = 26f + phase * 22f
            drawCircle(
                color = primaryColor.copy(alpha = (1f - phase) * 0.28f),
                radius = haloRadius,
                center = Offset(bridgeCenterX, centerY)
            )
        }
        drawCircle(
            color = softTint,
            radius = 28f,
            center = Offset(bridgeCenterX, centerY)
        )
        drawCircle(
            color = primaryColor,
            radius = 28f,
            center = Offset(bridgeCenterX, centerY),
            style = Stroke(width = 3f)
        )
        // Simple geometric Bluetooth rune inside medallion
        val rune = Path().apply {
            val cx = bridgeCenterX
            val cy = centerY
            moveTo(cx - 6f, cy - 8f)
            lineTo(cx + 7f, cy + 5f)
            lineTo(cx, cy + 12f)
            lineTo(cx, cy - 12f)
            lineTo(cx + 7f, cy - 5f)
            lineTo(cx - 6f, cy + 8f)
        }
        drawPath(
            path = rune,
            color = primaryColor,
            style = Stroke(width = 3f, cap = StrokeCap.Round)
        )

        // Right: Portable Thermal Printer silhouette
        val printerW = w * 0.24f
        val printerH = h * 0.42f
        val printerLeft = w * 0.70f
        val printerTop = centerY - printerH * 0.28f

        // Paper emerging from printer
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(printerLeft + printerW * 0.18f, printerTop - printerH * 0.46f),
            size = Size(printerW * 0.64f, printerH * 0.52f),
            cornerRadius = CornerRadius(6f, 6f)
        )
        drawRoundRect(
            color = Color(0xFFD1D5DB),
            topLeft = Offset(printerLeft + printerW * 0.18f, printerTop - printerH * 0.46f),
            size = Size(printerW * 0.64f, printerH * 0.52f),
            cornerRadius = CornerRadius(6f, 6f),
            style = Stroke(width = 2f)
        )
        drawRoundRect(
            color = Color(0xFF1F2937),
            topLeft = Offset(printerLeft, printerTop),
            size = Size(printerW, printerH),
            cornerRadius = CornerRadius(14f, 14f)
        )
        // Status LED on printer
        drawCircle(
            color = primaryColor,
            radius = 6f,
            center = Offset(printerLeft + printerW * 0.28f, printerTop + printerH * 0.62f)
        )
    }
}

/**
 * Dedicated Bluetooth printer connection screen displaying mutually exclusive
 * Connecting, Connected, or Failed states with real device labels and SRS588 PIN guidance.
 */
@Composable
fun PrinterConnectionScreen(
    connectionState: PrinterConnectionState,
    isTamil: Boolean,
    onCancel: () -> Unit,
    onRetry: (address: String, deviceName: String) -> Unit,
    onChooseAnother: () -> Unit,
    onRunTestPrint: () -> Unit,
    onDone: () -> Unit
) {
    val context = LocalContext.current

    BackHandler {
        if (connectionState is PrinterConnectionState.Connecting) {
            onCancel()
        } else {
            onDone()
        }
    }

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
            when (connectionState) {
                is PrinterConnectionState.Connecting -> {
                    Card(
                        modifier = Modifier.fillMaxWidth().testTag("card_printer_connecting"),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            PrinterConnectingIllustration(
                                isError = false,
                                isConnected = false,
                                modifier = Modifier.fillMaxWidth().height(150.dp)
                            )

                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = SoftSageGreen
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Bluetooth,
                                        contentDescription = null,
                                        tint = BrandDarkGreen,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (connectionState.stage == ConnectionStage.PAIRING) {
                                            if (isTamil) "இணைப்பு சரிபார்ப்பு" else "Bluetooth Pairing"
                                        } else {
                                            if (isTamil) "இணைக்கிறது" else "Connecting"
                                        },
                                        color = BrandDarkGreen,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    )
                                }
                            }

                            Text(
                                text = connectionState.deviceName,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppTheme.colors.textPrimary,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = connectionState.address,
                                fontSize = 12.sp,
                                color = AppTheme.colors.textSecondary
                            )

                            Text(
                                text = if (isTamil) connectionState.stage.labelTa else connectionState.stage.labelEn,
                                fontSize = 14.sp,
                                color = AppTheme.colors.textSecondary,
                                textAlign = TextAlign.Center
                            )

                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                                color = BrandDarkGreen,
                                trackColor = SoftSageGreen
                            )

                            // SRS588 PIN guidance (never auto-injected silently)
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = SoftSageGreen,
                                border = BorderStroke(1.dp, BrandDarkGreen.copy(alpha = 0.2f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = null,
                                        tint = BrandDarkGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = if (isTamil) {
                                            "ஆண்ட்ராய்டு இணைப்பு PIN கேட்டால், 0000 உள்ளிடவும் (SRS588 இயல்புநிலை PIN)."
                                        } else {
                                            "If Android requests a pairing PIN, enter 0000 (standard SRS588 pairing PIN)."
                                        },
                                        fontSize = 13.sp,
                                        color = BrandDarkGreen,
                                        lineHeight = 18.sp
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = onCancel,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("btn_printer_cancel_connect"),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                            ) {
                                Text(
                                    text = if (isTamil) "இணைப்பை ரத்து செய்" else "Cancel Connection",
                                    color = AppTheme.colors.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                is PrinterConnectionState.Connected -> {
                    Card(
                        modifier = Modifier.fillMaxWidth().testTag("card_printer_connected"),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, AppTheme.colors.success.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PrinterConnectingIllustration(
                                isError = false,
                                isConnected = true,
                                modifier = Modifier.fillMaxWidth().height(140.dp)
                            )

                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = AppTheme.colors.successBg
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = AppTheme.colors.success,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (isTamil) "இணைக்கப்பட்டது" else "Connected",
                                        color = AppTheme.colors.success,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }
                            }

                            Text(
                                text = connectionState.profile.displayName,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppTheme.colors.textPrimary,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "${connectionState.profile.address} · ${if (isTamil) connectionState.profile.paperWidth.labelTa else connectionState.profile.paperWidth.labelEn} (${connectionState.profile.clampedPrintableDots()} dots)",
                                fontSize = 13.sp,
                                color = AppTheme.colors.textSecondary,
                                textAlign = TextAlign.Center
                            )

                            // Strictly conditional battery indicator — shown ONLY if hardware reported a real value
                            connectionState.batteryPercent?.let { pct ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.testTag("printer_connected_battery")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.BatteryStd,
                                        contentDescription = null,
                                        tint = BrandDarkGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = if (isTamil) "பேட்டரி: $pct%" else "Battery: $pct%",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = AppTheme.colors.textPrimary
                                    )
                                }
                            }

                            Button(
                                onClick = onRunTestPrint,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("btn_printer_connected_test_print"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                            ) {
                                Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (isTamil) "சோதனைப் பக்கம் அச்சிடு" else "Print Compatibility Test",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            OutlinedButton(
                                onClick = onDone,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("btn_printer_connected_done"),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                            ) {
                                Text(
                                    text = if (isTamil) "பிரிண்டர் அமைப்புகளுக்குத் திரும்பு" else "Back to Printer Settings",
                                    color = BrandDarkGreen,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                is PrinterConnectionState.Failed -> {
                    Card(
                        modifier = Modifier.fillMaxWidth().testTag("card_printer_failed"),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, AppTheme.colors.alert.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PrinterConnectingIllustration(
                                isError = true,
                                isConnected = false,
                                modifier = Modifier.fillMaxWidth().height(140.dp)
                            )

                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = AppTheme.colors.alertBg
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = AppTheme.colors.alert,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (isTamil) "இணைப்பு தோல்வி" else "Connection Failed",
                                        color = AppTheme.colors.alert,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }
                            }

                            if (!connectionState.deviceName.isNullOrBlank()) {
                                Text(
                                    text = connectionState.deviceName,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AppTheme.colors.textPrimary,
                                    textAlign = TextAlign.Center
                                )
                            }

                            Text(
                                text = if (isTamil) connectionState.reason.labelTa else connectionState.reason.labelEn,
                                fontSize = 14.sp,
                                color = AppTheme.colors.textSecondary,
                                textAlign = TextAlign.Center,
                                lineHeight = 20.sp
                            )

                            if (connectionState.address != null) {
                                Button(
                                    onClick = {
                                        onRetry(
                                            connectionState.address,
                                            connectionState.deviceName ?: connectionState.address
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("btn_printer_retry_connect"),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (isTamil) "மீண்டும் முயற்சி" else "Try Again",
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = onChooseAnother,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("btn_printer_choose_another"),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                            ) {
                                Text(
                                    text = if (isTamil) "வேறொரு பிரிண்டரைத் தேர்ந்தெடு" else "Choose Another Printer",
                                    color = AppTheme.colors.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            if (connectionState.canOpenBluetoothSettings) {
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                }
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("btn_printer_open_bt_settings"),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, BrandDarkGreen.copy(alpha = 0.35f))
                                ) {
                                    Icon(
                                        Icons.Default.SettingsBluetooth,
                                        contentDescription = null,
                                        tint = BrandDarkGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (isTamil) "புளூடூத் அமைப்புகளைத் திற" else "Open Bluetooth Settings",
                                        color = BrandDarkGreen,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, AppTheme.colors.cardBorder)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = if (isTamil) "இணைப்பு தயாராக உள்ளது" else "Ready to connect a Bluetooth printer",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppTheme.colors.textPrimary
                            )
                            Button(
                                onClick = onChooseAnother,
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = BrandDarkGreen)
                            ) {
                                Text(if (isTamil) "பிரிண்டர்களைத் தேடு" else "Scan Printers")
                            }
                        }
                    }
                }
            }
        }
    }
}
