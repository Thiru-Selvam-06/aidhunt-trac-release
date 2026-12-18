package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import com.example.data.entity.AppSettingsEntity
import com.example.printing.BluetoothPermissionHelper
import com.example.printing.BluetoothPrinterManager
import com.example.printing.CompatibilityStatus
import com.example.printing.ConnectionStage
import com.example.printing.DiscoveredBluetoothDevice
import com.example.printing.PaperWidthMm
import com.example.printing.PrintTransmissionOutcome
import com.example.printing.PrinterConnectionState
import com.example.printing.PrinterErrorReason
import com.example.printing.PrinterPreferences
import com.example.printing.PrinterPreferencesRepository
import com.example.printing.PrinterProtocol
import com.example.printing.PrinterTransport
import com.example.printing.ReceiptLanguagePreference
import com.example.printing.RenderingMode
import com.example.printing.ThermalPrinterProfile
import com.example.printing.UnicodeRasterRenderer
import com.example.ui.screens.account.AccountMainDashboard
import com.example.ui.screens.printer.PrinterConfigurationScreen
import com.example.ui.screens.printer.PrinterConnectionScreen
import com.example.ui.screens.printer.PrinterDiscoveryScreen
import com.example.ui.screens.printer.PrinterSettingsMainScreen
import com.example.ui.screens.printer.SampleCompatibilityReceiptDialog
import com.example.ui.theme.BrandDarkGreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.AccountSubPage
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Phase 1 Bluetooth Thermal Printing System verification & visual screenshot capture suite.
 *
 * Covers:
 * - Safe preference defaults (auto-print OFF, Unicode raster default, optional content defaults)
 * - Device-local saved printer CRUD & workspace-scoped preference isolation
 * - Android version-aware Bluetooth permission resolution (API 30 vs API 31+)
 * - Unicode monochrome raster rendering (58 mm / 384 dots & 80 mm / 576 dots) and ESC/POS encoding
 * - Simulated BluetoothPrinterManager lifecycle (connect, fail, test print awaiting confirmation,
 *   partial transmission, session cleanup) with zero financial/Room mutation
 * - Rendered Compose screenshots of Account -> Printer Settings, Printer Settings (EN & TA),
 *   Bluetooth Discovery, Connecting Animation, Connection Failed, Configuration/Calibration,
 *   and actual 58 mm / 80 mm Compatibility Test bitmaps.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi", application = LedgerUiTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThermalPrinterPhase1Test {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("trac_thermal_printer_device_v1", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("trac_thermal_printer_ws_v1", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun captureDirOrNull(): File? {
        val raw = System.getenv("THERMAL_PHASE1_OUTPUT_DIR")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("thermalPhase1OutputDir")?.takeIf { it.isNotBlank() }
        return raw?.let { File(it).apply { mkdirs() } }
    }

    private fun outputDir(): File =
        captureDirOrNull() ?: File(context.cacheDir, "thermal-printer-phase1-screenshots").apply { mkdirs() }

    private fun captureScreen(fileName: String, isDialogCapture: Boolean = false) {
        compose.waitForIdle()
        captureDirOrNull()?.let { dir ->
            val out = File(dir, fileName)
            if (isDialogCapture) {
                compose.onNode(isDialog()).captureRoboImage(out.absolutePath)
            } else {
                compose.onRoot().captureRoboImage(out.absolutePath)
            }
            assertTrue("Screenshot $fileName should exist and be non-empty", out.exists() && out.length() > 1_000L)
        }
    }

    private fun saveBitmapPng(bitmap: Bitmap, fileName: String): File {
        val out = File(outputDir(), fileName)
        FileOutputStream(out).use { fos ->
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos))
        }
        assertTrue("Bitmap PNG $fileName should exist and be non-empty", out.exists() && out.length() > 500L)
        return out
    }

    private class FakePrinterTransport : PrinterTransport {
        var nextConnectResult: Result<Unit> = Result.success(Unit)
        var nextWriteOutcome: PrintTransmissionOutcome? = null
        var reportedBattery: Int? = null
        var lastPayload: ByteArray? = null
        var disconnectCalls: Int = 0

        override var isConnected: Boolean = false
        override var connectedAddress: String? = null

        override suspend fun connect(address: String, timeoutMillis: Long): Result<Unit> {
            return nextConnectResult.onSuccess {
                isConnected = true
                connectedAddress = address
            }.onFailure {
                isConnected = false
                connectedAddress = null
            }
        }

        override suspend fun writeChunked(
            payload: ByteArray,
            chunkSize: Int,
            interChunkDelayMillis: Long,
            isCompatibilityTest: Boolean
        ): PrintTransmissionOutcome {
            lastPayload = payload
            return nextWriteOutcome ?: PrintTransmissionOutcome.SentToPrinter(
                bytesSent = payload.size,
                sentAtMillis = 1765584000000L,
                isCompatibilityTest = isCompatibilityTest
            )
        }

        override fun readBatteryPercentOrNull(): Int? = reportedBattery

        override suspend fun disconnect() {
            disconnectCalls++
            isConnected = false
            connectedAddress = null
        }
    }

    @Composable
    private fun PreviewFrame(title: String, content: @Composable () -> Unit) {
        MyApplicationTheme {
            Column(modifier = Modifier.fillMaxSize().background(Color(0xFFF9FAFB))) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BrandDarkGreen)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    content()
                }
            }
        }
    }

    @Test
    fun defaultsAndRepositoryPersistence_respectAllSafetyRules() {
        val repo = PrinterPreferencesRepository(context)
        val initial = repo.loadPreferences("ws_alpha")

        // Final approved defaults: auto-print work bill & collection ON, Unicode raster default, copies = 1
        assertTrue(initial.printingEnabled)
        assertTrue(initial.autoPrintWorkBill)
        assertTrue(initial.autoPrintCollectionReceipt)
        assertTrue(initial.showPreviewBeforeManualPrint)
        assertEquals(1, initial.copies)
        assertEquals(ReceiptLanguagePreference.FOLLOW_APP, initial.receiptLanguage)
        assertTrue(initial.autoReconnect)
        assertEquals(RenderingMode.UNICODE_RASTER, initial.renderingMode)
        assertNull(initial.defaultPrinterAddress)

        // Optional content defaults
        assertTrue(initial.contentPreferences.showBusinessPhone)
        assertFalse(initial.contentPreferences.showBusinessAddress)
        assertFalse(initial.contentPreferences.showOwnerOrRecordedBy)
        assertFalse(initial.contentPreferences.showCustomerPhone)
        assertFalse(initial.contentPreferences.showBusinessLogo)
        assertFalse(initial.contentPreferences.showFooterNote)

        // Multiple saved profiles (device-local), rename, calibration clamping, default switch, remove
        val srs = ThermalPrinterProfile(
            address = "AA:BB:CC:11:22:33",
            deviceName = "SRS588",
            paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 384
        )
        val pos80 = ThermalPrinterProfile(
            address = "DD:EE:FF:44:55:66",
            deviceName = "POS-80B",
            paperWidth = PaperWidthMm.MM_80,
            printableDotsWidth = 576
        )
        repo.saveOrUpdateProfile(srs, setAsDefaultIfFirst = true)
        repo.saveOrUpdateProfile(pos80, setAsDefaultIfFirst = true)

        assertEquals(2, repo.loadSavedProfiles().size)
        assertEquals("AA:BB:CC:11:22:33", repo.getDefaultPrinterAddress())

        repo.renameProfile("AA:BB:CC:11:22:33", "Office SRS588")
        assertEquals("Office SRS588", repo.getDefaultProfile()?.displayName)

        // Calibration clamping stays within safe 58 mm bounds
        repo.updateProfileConfiguration(
            address = "AA:BB:CC:11:22:33",
            paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 999,
            protocol = PrinterProtocol.ESC_POS_BIT_IMAGE_ESC_STAR,
            feedLinesAfterPrint = 99
        )
        val updated = repo.getDefaultProfile()!!
        assertEquals(384, PaperWidthMm.MM_58.maxCalibratedDots)
        assertEquals(PaperWidthMm.MM_58.maxCalibratedDots, updated.printableDotsWidth)
        assertEquals(PrinterProtocol.ESC_POS_BIT_IMAGE_ESC_STAR, updated.protocol)
        assertEquals(6, updated.feedLinesAfterPrint)

        // Workspace preference isolation: ws_alpha changes do not leak into ws_beta
        repo.savePreferences("ws_alpha", initial.copy(autoPrintWorkBill = false, copies = 2))
        assertFalse(repo.loadPreferences("ws_alpha").autoPrintWorkBill)
        assertEquals(2, repo.loadPreferences("ws_alpha").copies)
        assertTrue(repo.loadPreferences("ws_beta").autoPrintWorkBill)
        assertEquals(1, repo.loadPreferences("ws_beta").copies)

        // Removing default reassigns default to remaining profile
        repo.removeProfile("AA:BB:CC:11:22:33")
        assertEquals(1, repo.loadSavedProfiles().size)
        assertEquals("DD:EE:FF:44:55:66", repo.getDefaultPrinterAddress())
    }

    @Test
    fun versionAwareBluetoothPermissions_matchAndroid11AndAndroid12Rules() {
        val legacyConnect = BluetoothPermissionHelper.requiredConnectPermissions(Build.VERSION_CODES.R)
        val legacyDiscovery = BluetoothPermissionHelper.requiredDiscoveryPermissions(Build.VERSION_CODES.R)
        assertTrue(legacyConnect.isEmpty())
        assertEquals(listOf(android.Manifest.permission.ACCESS_FINE_LOCATION), legacyDiscovery)

        val modernConnect = BluetoothPermissionHelper.requiredConnectPermissions(Build.VERSION_CODES.S)
        val modernDiscovery = BluetoothPermissionHelper.requiredDiscoveryPermissions(Build.VERSION_CODES.S)
        assertEquals(listOf(android.Manifest.permission.BLUETOOTH_CONNECT), modernConnect)
        assertEquals(
            listOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT),
            modernDiscovery
        )
        assertFalse(modernDiscovery.contains(android.Manifest.permission.ACCESS_FINE_LOCATION))
    }

    @Test
    fun unicodeRasterRenderer_renders58mmAnd80mmMonochromeBitmapsAndSafeEscPos() {
        val bmp58 = UnicodeRasterRenderer.renderCompatibilityTestBitmap(PaperWidthMm.MM_58, 384)
        val bmp80 = UnicodeRasterRenderer.renderCompatibilityTestBitmap(PaperWidthMm.MM_80, 576)

        assertEquals(384, bmp58.width)
        assertEquals(576, bmp80.width)
        assertTrue("58mm bitmap height should be substantial", bmp58.height >= 240)
        assertTrue("80mm bitmap height should be substantial", bmp80.height >= 240)

        // Verify strictly 1-bit monochrome (black & white only) and non-blank ink coverage
        fun assertMonochromeWithInk(bmp: Bitmap) {
            val pixels = IntArray(bmp.width * bmp.height)
            bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            var blackCount = 0
            var whiteCount = 0
            for (p in pixels) {
                when (p) {
                    AndroidColor.BLACK -> blackCount++
                    AndroidColor.WHITE -> whiteCount++
                    else -> throw AssertionError("Expected pure monochrome pixel, got 0x${Integer.toHexString(p)}")
                }
            }
            assertTrue("Expected non-zero black ink pixels", blackCount > 2_000)
            assertTrue("Expected white thermal paper background", whiteCount > blackCount)
        }
        assertMonochromeWithInk(bmp58)
        assertMonochromeWithInk(bmp80)

        // Export actual rendered monochrome bitmaps for visual inspection
        saveBitmapPng(bmp58, "09_compatibility_test_bitmap_58mm.png")
        saveBitmapPng(bmp80, "10_compatibility_test_bitmap_80mm.png")

        // Verify GS v 0 encoding: ESC @ header, GS v 0 raster command, ESC d feed, NO cutter/drawer
        val gsV0 = UnicodeRasterRenderer.encodeEscPos(bmp58, PrinterProtocol.ESC_POS_RASTER_GS_V0, feedLinesAfterPrint = 3)
        assertEquals(0x1B.toByte(), gsV0[0])
        assertEquals(0x40.toByte(), gsV0[1])
        assertTrue("Payload must contain GS v 0 command", containsSequence(gsV0, byteArrayOf(0x1D, 0x76, 0x30, 0x00)))
        assertFalse("Must NOT send GS V paper-cut command", containsSequence(gsV0, byteArrayOf(0x1D, 0x56)))
        assertFalse("Must NOT send ESC p cash-drawer command", containsSequence(gsV0, byteArrayOf(0x1B, 0x70)))
        assertEquals(0x1B.toByte(), gsV0[gsV0.size - 3])
        assertEquals(0x64.toByte(), gsV0[gsV0.size - 2])
        assertEquals(0x03.toByte(), gsV0[gsV0.size - 1])

        // Verify ESC * fallback encoding
        val escStar = UnicodeRasterRenderer.encodeEscPos(bmp58, PrinterProtocol.ESC_POS_BIT_IMAGE_ESC_STAR, feedLinesAfterPrint = 4)
        assertTrue("Payload must contain ESC * 33 command", containsSequence(escStar, byteArrayOf(0x1B, 0x2A, 33)))
        assertEquals(0x04.toByte(), escStar[escStar.size - 1])

        // Verify chunking preserves exact payload bytes
        val chunks = UnicodeRasterRenderer.chunkPayload(gsV0, chunkSize = 512)
        assertTrue(chunks.size > 1)
        val reassembled = chunks.fold(ByteArray(0)) { acc, part -> acc + part }
        assertArrayEquals(gsV0, reassembled)

        bmp58.recycle()
        bmp80.recycle()
    }

    @Test
    fun printerManager_compatibilityTestRequiresUserConfirmationAndHandlesPartialFailure() = runBlocking {
        val fakeTransport = FakePrinterTransport()
        val repo = PrinterPreferencesRepository(context)
        val profile = ThermalPrinterProfile(
            address = "11:22:33:44:55:66",
            deviceName = "SRS588",
            paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 384
        )
        repo.saveOrUpdateProfile(profile, setAsDefaultIfFirst = true)

        val manager = BluetoothPrinterManager(
            context = context,
            repository = repo,
            transportFactory = { fakeTransport },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        )
        manager.bindWorkspace("ws_test_1")

        // Send compatibility test: must mark TEST_SENT_AWAITING_CONFIRMATION (never auto-USER_CONFIRMED)
        var capturedOutcome: PrintTransmissionOutcome? = null
        manager.sendCompatibilityTest(targetProfile = profile) { capturedOutcome = it }

        assertTrue(capturedOutcome is PrintTransmissionOutcome.SentToPrinter)
        assertNotNull(fakeTransport.lastPayload)
        val awaiting = manager.savedProfiles.value.first { it.address == profile.address }
        assertEquals(CompatibilityStatus.TEST_SENT_AWAITING_CONFIRMATION, awaiting.compatibilityStatus)

        // Connected state must NOT fabricate battery when hardware reports null
        val connected = manager.connectionState.value as PrinterConnectionState.Connected
        assertNull(connected.batteryPercent)

        // User confirms physical output -> USER_CONFIRMED
        manager.confirmCompatibilityTestResult(profile.address, printedClearly = true)
        val confirmed = manager.savedProfiles.value.first { it.address == profile.address }
        assertEquals(CompatibilityStatus.USER_CONFIRMED, confirmed.compatibilityStatus)

        // Simulate partial transmission drop
        fakeTransport.nextWriteOutcome = PrintTransmissionOutcome.UncertainPartialTransmission(
            bytesSent = 1024,
            totalBytes = 4096,
            detail = "Socket broken pipe"
        )
        manager.sendCompatibilityTest(targetProfile = profile) { capturedOutcome = it }
        assertTrue(capturedOutcome is PrintTransmissionOutcome.UncertainPartialTransmission)

        // Session cleared disconnects cleanly
        manager.onSessionCleared()
        assertTrue(fakeTransport.disconnectCalls >= 1)
        assertEquals(PrinterConnectionState.Idle, manager.connectionState.value)
    }

    @Test
    fun uiScreenshot01_accountPreferencesPlacement_betweenBusinessPreferencesAndRoomSqlite() {
        var navigatedTo: AccountSubPage? = null
        val syntheticSettings = AppSettingsEntity(
            workspaceId = "ws_preview",
            businessName = "Sample Agro Services",
            ownerName = "Owner",
            activePartnerName = "Owner",
            defaultHourlyRate = 1100.0,
            currency = "₹",
            language = "EN"
        )
        compose.setContent {
            PreviewFrame("Account") {
                AccountMainDashboard(
                    settings = syntheticSettings,
                    partners = emptyList(),
                    tractors = emptyList(),
                    isSyncing = false,
                    onNavigate = { navigatedTo = it },
                    onTriggerSync = {},
                    onUpdateSettings = {},
                    onLogout = {},
                    authenticatedUserName = "Owner",
                    authenticatedUserRole = "OWNER",
                    printerSummaryBadge = "Not configured"
                )
            }
        }
        compose.waitForIdle()
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasTestTag("btn_nav_printer_settings"))
        compose.onNodeWithTag("btn_nav_printer_settings").assertIsDisplayed()
        compose.onNodeWithText("Printer Settings").assertIsDisplayed()
        compose.onNodeWithText("Not configured").assertIsDisplayed()
        captureScreen("01_account_printer_settings_nav.png")

        compose.onNodeWithTag("btn_nav_printer_settings").performClick()
        assertEquals(AccountSubPage.PRINTER_SETTINGS, navigatedTo)
    }

    @Test
    fun uiScreenshot02_printerSettingsMain_english_enforcesAllMandatoryCorrections() {
        val profile = ThermalPrinterProfile(
            address = "AA:BB:CC:11:22:33",
            deviceName = "SRS588",
            paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 384,
            compatibilityStatus = CompatibilityStatus.USER_CONFIRMED
        )
        var savedPrefs: PrinterPreferences? = null
        compose.setContent {
            PreviewFrame("Printer Settings") {
                PrinterSettingsMainScreen(
                    savedProfiles = listOf(profile),
                    savedPreferences = PrinterPreferences(defaultPrinterAddress = profile.address),
                    connectionState = PrinterConnectionState.Connected(profile = profile, batteryPercent = null),
                    isTamil = false,
                    onSavePreferences = { prefs, _ -> savedPrefs = prefs },
                    onCancel = {},
                    onOpenDiscovery = {},
                    onReconnect = {},
                    onDisconnect = {},
                    onOpenSavedPrinters = {},
                    onOpenConfiguration = {},
                    onPrintCompatibilityTest = {},
                    onViewSampleReceipt = {}
                )
            }
        }
        compose.waitForIdle()

        // Verify mandatory written corrections:
        // 1. Battery MUST NOT be displayed when batteryPercent == null
        compose.onNodeWithTag("row_printer_battery").assertDoesNotExist()
        // 2. Auto-print toggles default ON and are independent
        compose.onNodeWithTag("switch_auto_print_work").assertIsOn()
        compose.onNodeWithTag("switch_auto_print_collection").assertIsOn()
        // 3. Unicode Raster indicator shown (no raw UTF-8 selector)
        compose.onNodeWithTag("row_unicode_raster_mode").performScrollTo().assertIsDisplayed()
        // 4. Required receipt content block is shown without disable toggles
        compose.onNodeWithTag("block_required_receipt_fields").performScrollTo().assertIsDisplayed()
        // 5. Optional content defaults
        compose.onNodeWithTag("switch_content_business_phone").performScrollTo().assertIsOn()
        compose.onNodeWithTag("switch_content_business_address").performScrollTo().assertIsOff()

        // Scroll back to top for clean screenshot matching Reference #1
        compose.onNodeWithTag("card_printer_status_header").performScrollTo()
        compose.waitForIdle()
        captureScreen("02_printer_settings_main_en.png")

        // Scroll to lower sections (Receipt Content + Connection & Testing + Tamil-safe callout)
        compose.onNodeWithTag("callout_tamil_safe_info").performScrollTo()
        compose.waitForIdle()
        captureScreen("02b_printer_settings_lower_sections.png")

        // Tap Save Settings and verify callback fires
        compose.onNodeWithTag("btn_printer_settings_save").performClick()
        assertNotNull(savedPrefs)
        assertTrue(savedPrefs!!.autoPrintWorkBill)
        assertTrue(savedPrefs!!.autoPrintCollectionReceipt)
    }

    @Test
    fun uiScreenshot03_printerSettingsMain_tamil() {
        val profile = ThermalPrinterProfile(
            address = "AA:BB:CC:11:22:33",
            deviceName = "SRS588",
            paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 384,
            compatibilityStatus = CompatibilityStatus.UNVERIFIED
        )
        compose.setContent {
            PreviewFrame("பிரிண்டர் அமைப்புகள்") {
                PrinterSettingsMainScreen(
                    savedProfiles = listOf(profile),
                    savedPreferences = PrinterPreferences(defaultPrinterAddress = profile.address),
                    connectionState = PrinterConnectionState.Disconnected(profile),
                    isTamil = true,
                    onSavePreferences = { _, _ -> },
                    onCancel = {},
                    onOpenDiscovery = {},
                    onReconnect = {},
                    onDisconnect = {},
                    onOpenSavedPrinters = {},
                    onOpenConfiguration = {},
                    onPrintCompatibilityTest = {},
                    onViewSampleReceipt = {}
                )
            }
        }
        compose.waitForIdle()
        captureScreen("03_printer_settings_main_ta.png")
    }

    @Test
    fun uiScreenshot04_bluetoothDiscovery_withSavedPairedAndNearbyDevices() {
        val saved = listOf(
            ThermalPrinterProfile(address = "AA:BB:CC:11:22:33", deviceName = "SRS588", paperWidth = PaperWidthMm.MM_58)
        )
        val paired = listOf(
            DiscoveredBluetoothDevice(address = "AA:BB:CC:11:22:33", name = "SRS588", isPaired = true, isSaved = true)
        )
        val nearby = listOf(
            DiscoveredBluetoothDevice(address = "10:20:30:40:50:60", name = "POS-5802", isPaired = false),
            DiscoveredBluetoothDevice(address = "10:20:30:40:50:61", name = "BT-Printer-80", isPaired = false)
        )
        compose.setContent {
            PreviewFrame("Bluetooth Devices") {
                PrinterDiscoveryScreen(
                    connectionState = PrinterConnectionState.Idle,
                    savedProfiles = saved,
                    defaultPrinterAddress = "AA:BB:CC:11:22:33",
                    pairedDevices = paired,
                    nearbyDevices = nearby,
                    isScanning = false,
                    isBluetoothAvailable = true,
                    isBluetoothEnabled = true,
                    isTamil = false,
                    onRefreshPaired = {},
                    onStartScan = {},
                    onStopScan = {},
                    onSelectDevice = { _, _ -> },
                    onBack = {}
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("banner_bluetooth_guidance").assertIsDisplayed()
        captureScreen("04_printer_discovery_permission_gate.png")
    }

    @Test
    fun uiScreenshot04b_bluetoothDiscovery_populatedSavedPairedAndNearbyLists() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        Shadows.shadowOf(app).grantPermissions(
            android.Manifest.permission.BLUETOOTH_SCAN,
            android.Manifest.permission.BLUETOOTH_CONNECT
        )
        val saved = listOf(
            ThermalPrinterProfile(address = "AA:BB:CC:11:22:33", deviceName = "SRS588", paperWidth = PaperWidthMm.MM_58)
        )
        val paired = listOf(
            DiscoveredBluetoothDevice(address = "AA:BB:CC:11:22:33", name = "SRS588", isPaired = true, isSaved = true)
        )
        val nearby = listOf(
            DiscoveredBluetoothDevice(address = "10:20:30:40:50:60", name = "POS-5802", isPaired = false),
            DiscoveredBluetoothDevice(address = "10:20:30:40:50:61", name = "BT-Printer-80", isPaired = false)
        )
        compose.setContent {
            PreviewFrame("Bluetooth Devices") {
                PrinterDiscoveryScreen(
                    connectionState = PrinterConnectionState.Connected(saved.first(), batteryPercent = null),
                    savedProfiles = saved,
                    defaultPrinterAddress = "AA:BB:CC:11:22:33",
                    pairedDevices = paired,
                    nearbyDevices = nearby,
                    isScanning = false,
                    isBluetoothAvailable = true,
                    isBluetoothEnabled = true,
                    isTamil = false,
                    onRefreshPaired = {},
                    onStartScan = {},
                    onStopScan = {},
                    onSelectDevice = { _, _ -> },
                    onBack = {}
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("section_saved_printers").assertIsDisplayed()
        compose.onNodeWithTag("section_paired_devices").assertIsDisplayed()
        compose.onNodeWithTag("section_nearby_devices").assertIsDisplayed()
        captureScreen("04b_printer_discovery_devices.png")
    }

    @Test
    fun uiScreenshot05_connectingAnimation_and_uiScreenshot06_mutuallyExclusiveFailure() {
        compose.setContent {
            PreviewFrame("Connect Printer") {
                PrinterConnectionScreen(
                    connectionState = PrinterConnectionState.Connecting(
                        deviceName = "SRS588",
                        address = "AA:BB:CC:11:22:33",
                        stage = ConnectionStage.CONNECTING
                    ),
                    isTamil = false,
                    onCancel = {},
                    onRetry = { _, _ -> },
                    onChooseAnother = {},
                    onRunTestPrint = {},
                    onDone = {}
                )
            }
        }
        compose.mainClock.advanceTimeBy(350L)
        compose.waitForIdle()
        compose.onNodeWithTag("card_printer_connecting").assertIsDisplayed()
        compose.onNodeWithTag("card_printer_failed").assertDoesNotExist()
        captureScreen("05_printer_connecting.png")
    }

    @Test
    fun uiScreenshot06_connectionFailed_neverShowsConnectedSimultaneously() {
        compose.setContent {
            PreviewFrame("Connect Printer") {
                PrinterConnectionScreen(
                    connectionState = PrinterConnectionState.Failed(
                        deviceName = "SRS588",
                        address = "AA:BB:CC:11:22:33",
                        reason = PrinterErrorReason.CONNECTION_TIMEOUT
                    ),
                    isTamil = false,
                    onCancel = {},
                    onRetry = { _, _ -> },
                    onChooseAnother = {},
                    onRunTestPrint = {},
                    onDone = {}
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("card_printer_failed").assertIsDisplayed()
        compose.onNodeWithTag("card_printer_connected").assertDoesNotExist()
        compose.onNodeWithTag("btn_printer_retry_connect").assertIsDisplayed()
        compose.onNodeWithTag("btn_printer_choose_another").assertIsDisplayed()
        compose.onNodeWithTag("btn_printer_open_bt_settings").assertIsDisplayed()
        captureScreen("06_printer_connection_failed.png")
    }

    @Test
    fun uiScreenshot07_printerConfigurationAndCalibration() {
        val profile = ThermalPrinterProfile(
            address = "AA:BB:CC:11:22:33",
            deviceName = "SRS588",
            paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 384,
            protocol = PrinterProtocol.ESC_POS_RASTER_GS_V0,
            feedLinesAfterPrint = 3,
            compatibilityStatus = CompatibilityStatus.UNVERIFIED
        )
        compose.setContent {
            PreviewFrame("Printer Configuration") {
                PrinterConfigurationScreen(
                    profile = profile,
                    isTamil = false,
                    onSave = { _, _, _, _ -> },
                    onBack = {}
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("card_printer_calibration").assertIsDisplayed()
        captureScreen("07_printer_configuration.png")
    }

    @Test
    fun uiScreenshot08_sampleCompatibilityReceiptDialog_displaysActualRasterBitmap() {
        compose.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.fillMaxSize().background(Color(0xFFF3F4F6))) {
                    SampleCompatibilityReceiptDialog(
                        initialPaperWidth = PaperWidthMm.MM_58,
                        initialPrintableDots = 384,
                        isTamil = false,
                        onDismiss = {}
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("dialog_sample_compatibility_receipt").assertIsDisplayed()
        compose.onNodeWithTag("img_compatibility_bitmap").assertIsDisplayed()
        captureScreen("08_compatibility_test_preview_dialog.png", isDialogCapture = true)
    }

    private fun containsSequence(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }
}
