package com.example.printing

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Paper width presets for portable thermal printers.
 * Printable dot counts and DPI are typical starting defaults, not hardware guarantees;
 * users can calibrate printable width in Printer Configuration.
 */
enum class PaperWidthMm(
    val widthMm: Int,
    val defaultPrintableDots: Int,
    val typicalDpi: Int,
    val minCalibratedDots: Int,
    val maxCalibratedDots: Int,
    val labelEn: String,
    val labelTa: String
) {
    MM_58(
        widthMm = 58,
        defaultPrintableDots = 384,
        typicalDpi = 203,
        minCalibratedDots = 320,
        maxCalibratedDots = 384,
        labelEn = "58 mm",
        labelTa = "58 மி.மீ"
    ),
    MM_80(
        widthMm = 80,
        defaultPrintableDots = 576,
        typicalDpi = 203,
        minCalibratedDots = 512,
        maxCalibratedDots = 608,
        labelEn = "80 mm",
        labelTa = "80 மி.மீ"
    );

    companion object {
        fun fromMm(mm: Int): PaperWidthMm = if (mm >= 72) MM_80 else MM_58
    }
}

/**
 * Rendering strategy for thermal printing.
 * UNICODE_RASTER is the mandatory default so Tamil combining glyphs and ₹ render accurately
 * without relying on printer-internal character tables.
 */
enum class RenderingMode(val labelEn: String, val labelTa: String) {
    UNICODE_RASTER(
        labelEn = "Unicode Raster (Tamil Safe)",
        labelTa = "யூனிகோட் பட அச்சு (தமிழ் பாதுகாப்பானது)"
    ),
    ESC_POS_ASCII_ONLY(
        labelEn = "Direct ASCII Text (English Only)",
        labelTa = "நேரடி ஆங்கில உரை மட்டும்"
    )
}

enum class ReceiptLanguagePreference(val labelEn: String, val labelTa: String) {
    FOLLOW_APP("Follow App", "செயலி மொழி"),
    ENGLISH("English", "ஆங்கிலம்"),
    TAMIL("Tamil", "தமிழ்")
}

enum class PrinterProtocol(val labelEn: String, val labelTa: String) {
    ESC_POS_RASTER_GS_V0("ESC/POS Raster (GS v 0)", "ESC/POS ராஸ்டர் (GS v 0)"),
    ESC_POS_BIT_IMAGE_ESC_STAR("ESC/POS Bit-Image (ESC *)", "ESC/POS பிட்-படம் (ESC *)")
}

enum class CompatibilityStatus(val labelEn: String, val labelTa: String) {
    UNVERIFIED("Not Verified", "சரிபார்க்கப்படவில்லை"),
    TEST_SENT_AWAITING_CONFIRMATION("Test Sent — Confirm Output", "சோதனை அனுப்பப்பட்டது — உறுதிசெய்க"),
    USER_CONFIRMED("Verified by User", "பயனரால் உறுதிசெய்யப்பட்டது"),
    INCOMPATIBLE("Needs Adjustment / Unsupported", "சரிசெய்தல் தேவை / ஆதரவில்லை")
}

/**
 * Locally stored Bluetooth thermal printer profile.
 * Strictly device-local: never synced globally across Partners.
 */
data class ThermalPrinterProfile(
    val address: String,
    val deviceName: String,
    val nickname: String = "",
    val paperWidth: PaperWidthMm = PaperWidthMm.MM_58,
    val printableDotsWidth: Int = paperWidth.defaultPrintableDots,
    val dpi: Int = paperWidth.typicalDpi,
    val protocol: PrinterProtocol = PrinterProtocol.ESC_POS_RASTER_GS_V0,
    val feedLinesAfterPrint: Int = 2,
    val compatibilityStatus: CompatibilityStatus = CompatibilityStatus.UNVERIFIED,
    val verifiedConfigFingerprint: String = "",
    val lastVerifiedAtMillis: Long = 0L,
    val lastConnectedAtMillis: Long = 0L,
    val savedAtMillis: Long = System.currentTimeMillis()
) {
    val displayName: String
        get() = nickname.trim().ifBlank { deviceName.trim().ifBlank { address } }

    fun clampedPrintableDots(): Int =
        printableDotsWidth.coerceIn(paperWidth.minCalibratedDots, paperWidth.maxCalibratedDots)

    fun configFingerprint(): String =
        "${address.trim().uppercase()}|${paperWidth.name}|${clampedPrintableDots()}|${protocol.name}"

    fun isVerifiedForCurrentConfig(): Boolean =
        compatibilityStatus == CompatibilityStatus.USER_CONFIRMED &&
            (verifiedConfigFingerprint.isBlank() || verifiedConfigFingerprint == configFingerprint())

    /**
     * Genuine 80 mm thermal printers have not been physically hardware-verified yet.
     * Require a separate physical Compatibility Test confirmation for the active 80 mm
     * configuration before allowing customer financial receipt printing.
     */
    fun requiresPhysicalVerificationBeforeFinancialPrint(): Boolean =
        paperWidth == PaperWidthMm.MM_80 && !isVerifiedForCurrentConfig()

    /**
     * Blocks customer financial receipts from printing through a configuration known to clip
     * content, marked incompatible on physical hardware, or an unverified 80 mm profile.
     */
    fun isBlockedForFinancialReceipt(): Boolean =
        compatibilityStatus == CompatibilityStatus.INCOMPATIBLE ||
            printableDotsWidth > paperWidth.maxCalibratedDots ||
            printableDotsWidth < paperWidth.minCalibratedDots ||
            requiresPhysicalVerificationBeforeFinancialPrint()
}

/**
 * Optional receipt content preferences.
 * Essential transaction identity (business name, bill/receipt ref, date, customer name,
 * work/payment details, amounts & balance due) are always included and cannot be disabled.
 */
data class ReceiptContentPreferences(
    val showBusinessPhone: Boolean = true,
    val showBusinessAddress: Boolean = false,
    val showOwnerOrRecordedBy: Boolean = false,
    val showCustomerPhone: Boolean = false,
    val showBusinessLogo: Boolean = false,
    val showFooterNote: Boolean = false,
    val footerNoteText: String = ""
)

/**
 * Receipt and printing preferences.
 * Automatic work-bill and collection printing default to ON (independently toggleable);
 * Unicode raster remains the default rendering mode.
 */
data class PrinterPreferences(
    val printingEnabled: Boolean = true,
    val autoPrintWorkBill: Boolean = true,
    val autoPrintCollectionReceipt: Boolean = true,
    val showPreviewBeforeManualPrint: Boolean = true,
    val copies: Int = 1,
    val copyPauseSeconds: Int = DEFAULT_COPY_PAUSE_SECONDS,
    val receiptLanguage: ReceiptLanguagePreference = ReceiptLanguagePreference.FOLLOW_APP,
    val autoReconnect: Boolean = true,
    val renderingMode: RenderingMode = RenderingMode.UNICODE_RASTER,
    val defaultPrinterAddress: String? = null,
    val contentPreferences: ReceiptContentPreferences = ReceiptContentPreferences()
) {
    fun sanitizedCopyPauseSeconds(): Int =
        if (copyPauseSeconds in VALID_COPY_PAUSE_SECONDS) copyPauseSeconds else DEFAULT_COPY_PAUSE_SECONDS

    companion object {
        const val DEFAULT_COPY_PAUSE_SECONDS = 5
        val VALID_COPY_PAUSE_SECONDS = listOf(3, 5, 7, 10)
    }
}

data class DiscoveredBluetoothDevice(
    val address: String,
    val name: String,
    val isPaired: Boolean,
    val isSaved: Boolean = false,
    val deviceClassLabel: String = ""
) {
    val displayName: String
        get() = name.trim().ifBlank { address }
}

enum class ConnectionStage(val labelEn: String, val labelTa: String) {
    PAIRING("Pairing with thermal printer…", "பிரிண்டருடன் இணைக்கிறது…"),
    CONNECTING("Establishing Bluetooth connection…", "புளூடூத் இணைப்பை ஏற்படுத்துகிறது…")
}

enum class PrinterErrorReason(val labelEn: String, val labelTa: String) {
    BLUETOOTH_UNAVAILABLE("Bluetooth hardware is unavailable on this device.", "இந்த சாதனத்தில் புளூடூத் வசதி இல்லை."),
    BLUETOOTH_DISABLED("Bluetooth is turned off. Turn on Bluetooth to connect.", "புளூடூத் அணைக்கப்பட்டுள்ளது. இணைக்க புளூடூத்தை இயக்கவும்."),
    PERMISSION_DENIED("Bluetooth permission is required to find or connect printers.", "பிரிண்டரைக் கண்டறிய அல்லது இணைக்க புளூடூத் அனுமதி தேவை."),
    PAIRING_REJECTED("Bluetooth pairing was cancelled or rejected. For SRS588, enter PIN 0000 when prompted.", "புளூடூத் இணைப்பு ரத்து செய்யப்பட்டது. SRS588 பிரிண்டருக்கு PIN 0000 உள்ளிடவும்."),
    CONNECTION_TIMEOUT("Connection timed out. Check that the printer is switched on and nearby.", "இணைப்பு நேரம் முடிந்தது. பிரிண்டர் இயக்கப்பட்டு அருகில் உள்ளதா எனச் சரிபார்க்கவும்."),
    PRINTER_UNREACHABLE("Could not reach the printer. Check power, range, or another active connection.", "பிரிண்டரை அணுக முடியவில்லை. மின்சாரம், தூரம் அல்லது பிற இணைப்பைச் சரிபார்க்கவும்."),
    UNSUPPORTED_PROTOCOL("This printer did not accept the selected thermal printing protocol.", "தேர்ந்தெடுக்கப்பட்ட அச்சு நெறிமுறையை இந்த பிரிண்டர் ஏற்கவில்லை."),
    PARTIAL_TRANSMISSION("Print outcome uncertain. Check your printer before retrying.", "அச்சு முடிவு நிச்சயமற்றது. மீண்டும் முயற்சிப்பதற்கு முன் பிரிண்டரைச் சரிபார்க்கவும்."),
    NO_PRINTER_SELECTED("Select and connect a Bluetooth thermal printer first.", "முதலில் ஒரு புளூடூத் தெர்மல் பிரிண்டரைத் தேர்ந்தெடுத்து இணைக்கவும்."),
    INCOMPATIBLE_CONFIGURATION("This printer configuration clipped or failed compatibility verification. Adjust printable width and run the Compatibility Test before printing customer receipts.", "இந்த பிரிண்டர் அமைப்பு சோதனையில் தோல்வியடைந்தது அல்லது ஓரம் வெட்டப்பட்டது. வாடிக்கையாளர் ரசீது அச்சிடும் முன் அகலத்தைச் சரிசெய்து சோதனைப் பக்கம் அச்சிடவும்."),
    UNAUTHORIZED_WORKSPACE("This receipt cannot be printed because workspace authorization changed.", "பணியிட அனுமதி மாறியதால் இந்த ரசீதை அச்சிட முடியாது.")
}

/**
 * Mutually exclusive Bluetooth connection state.
 * Never represents connected and failed states simultaneously.
 */
sealed class PrinterConnectionState {
    data object Idle : PrinterConnectionState()
    data object BluetoothUnavailable : PrinterConnectionState()
    data object BluetoothDisabled : PrinterConnectionState()
    data class PermissionRequired(
        val missingPermissions: List<String>,
        val permanentlyDenied: Boolean = false
    ) : PrinterConnectionState()
    data object Scanning : PrinterConnectionState()
    data class Connecting(
        val deviceName: String,
        val address: String,
        val stage: ConnectionStage
    ) : PrinterConnectionState()
    data class Connected(
        val profile: ThermalPrinterProfile,
        /** Strictly null unless actual hardware reports a real battery level. */
        val batteryPercent: Int? = null
    ) : PrinterConnectionState()
    data class Disconnected(
        val lastProfile: ThermalPrinterProfile? = null
    ) : PrinterConnectionState()
    data class Failed(
        val deviceName: String?,
        val address: String?,
        val reason: PrinterErrorReason,
        val detail: String = "",
        val canOpenBluetoothSettings: Boolean = true
    ) : PrinterConnectionState()
}

sealed class PrintTransmissionOutcome {
    data class SentToPrinter(
        val bytesSent: Int,
        val sentAtMillis: Long,
        val isCompatibilityTest: Boolean
    ) : PrintTransmissionOutcome()

    data class UncertainPartialTransmission(
        val bytesSent: Int,
        val totalBytes: Int,
        val detail: String
    ) : PrintTransmissionOutcome()

    data class Failed(
        val reason: PrinterErrorReason,
        val detail: String = ""
    ) : PrintTransmissionOutcome()
}

/**
 * Version-aware Android Bluetooth permission resolver.
 * Never requests permissions at app startup; callers invoke this only inside printer flows.
 */
object BluetoothPermissionHelper {

    fun requiredConnectPermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
        if (sdkInt >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyList()
        }

    fun requiredDiscoveryPermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
        if (sdkInt >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun missingPermissions(context: Context, permissions: List<String>): List<String> =
        permissions.filter { perm ->
            ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
        }

    fun hasConnectPermission(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        missingPermissions(context, requiredConnectPermissions(sdkInt)).isEmpty()

    fun hasDiscoveryPermissions(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        missingPermissions(context, requiredDiscoveryPermissions(sdkInt)).isEmpty()
}
