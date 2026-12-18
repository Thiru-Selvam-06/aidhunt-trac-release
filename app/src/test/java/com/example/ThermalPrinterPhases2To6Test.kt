package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.AppDatabase
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.CustomerEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.PendingOperationEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.WorkspaceMember
import com.example.printing.BalanceScope
import com.example.printing.BluetoothPrinterManager
import com.example.printing.CollectionReceiptBuilder
import com.example.printing.CompatibilityStatus
import com.example.printing.CustomerDueItemLine
import com.example.printing.CustomerDuesReceiptBuilder
import com.example.printing.CustomerDuesReceiptData
import com.example.printing.CustomerStatementEntryLine
import com.example.printing.CustomerStatementReceiptBuilder
import com.example.printing.CustomerStatementReceiptData
import com.example.printing.PaperWidthMm
import com.example.printing.PaymentAllocationLine
import com.example.printing.PrintAttemptStore
import com.example.printing.PrintJobCoordinator
import com.example.printing.PrintJobState
import com.example.printing.PrintTransmissionOutcome
import com.example.printing.PrinterConnectionState
import com.example.printing.PrinterErrorReason
import com.example.printing.PrinterPreferencesRepository
import com.example.printing.PrinterProtocol
import com.example.printing.PrinterTransport
import com.example.printing.ReceiptContentPreferences
import com.example.printing.ReceiptCopyMode
import com.example.printing.ReceiptDataBuilder
import com.example.printing.ReceiptFormatters
import com.example.printing.ReceiptStatementMode
import com.example.printing.ThermalPrinterProfile
import com.example.printing.ThermalReceiptDocument
import com.example.printing.UnicodeRasterRenderer
import com.example.printing.WorkBillReceiptBuilder
import com.example.ui.components.PdfOptionsDialog
import com.example.ui.screens.entry.FullReviewAndSaveScreen
import com.example.ui.screens.printer.PostSavePrintOutcomeDialog
import com.example.ui.screens.printer.ReceiptPreviewDialog
import com.example.ui.screens.report.RecordCustomerPaymentDialog
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Comprehensive verification & visual/bitmap evidence suite for Phases 1 Closure through 6
 * of the AIDHUNT TRAC Bluetooth Thermal Printing System.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi", application = LedgerUiTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThermalPrinterPhases2To6Test {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context

    private val wsId = "ws_thermal_test"
    private val sampleSettingsEn = AppSettingsEntity(
        workspaceId = wsId,
        businessName = "PMS",
        ownerName = "Muniyappan",
        businessPhone = "9876543210",
        businessAddress = "Salem, TN",
        language = "EN",
        currency = "₹",
        defaultHourlyRate = 1100.0
    )
    private val sampleSettingsTa = sampleSettingsEn.copy(language = "TA")

    private val sampleContentPrefs = ReceiptContentPreferences(
        showBusinessPhone = true,
        showBusinessAddress = true,
        showOwnerOrRecordedBy = true,
        showCustomerPhone = true,
        showFooterNote = true,
        footerNoteText = "Thank you for your business!"
    )

    private val sampleProfile58 = ThermalPrinterProfile(
        address = "AA:BB:CC:11:22:33",
        deviceName = "SRS588",
        nickname = "SRS588 / 58mm Thermal Printer",
        paperWidth = PaperWidthMm.MM_58,
        printableDotsWidth = 384,
        protocol = PrinterProtocol.ESC_POS_RASTER_GS_V0,
        feedLinesAfterPrint = 2,
        compatibilityStatus = CompatibilityStatus.USER_CONFIRMED,
        verifiedConfigFingerprint = "AA:BB:CC:11:22:33|MM_58|384|ESC_POS_RASTER_GS_V0"
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("trac_thermal_printer_device_v1", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("trac_thermal_printer_ws_v1", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("trac_print_attempts_v1", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun captureDirOrNull(): File? {
        val raw = System.getenv("THERMAL_FINAL_OUTPUT_DIR")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("thermal.final.output.dir")?.takeIf { it.isNotBlank() }
            ?: return null
        return File(raw).also { it.mkdirs() }
    }

    private fun captureIfEnabled(fileName: String, isDialogNode: Boolean = false) {
        val dir = captureDirOrNull() ?: return
        val target = File(dir, fileName)
        if (isDialogNode) {
            compose.onNode(isDialog()).captureRoboImage(target.absolutePath)
        } else {
            compose.onRoot().captureRoboImage(target.absolutePath)
        }
    }

    private fun saveBitmapIfEnabled(bitmap: Bitmap, fileName: String) {
        val dir = captureDirOrNull() ?: return
        val out = File(dir, fileName)
        FileOutputStream(out).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
    }

    private fun assertValidMonochromeReceipt(bitmap: Bitmap, expectedDots: Int, label: String) {
        assertEquals("$label width must match calibrated dots", expectedDots, bitmap.width)
        assertTrue("$label height must be substantial", bitmap.height >= 160)
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var black = 0
        var white = 0
        for (p in pixels) {
            if (p == AndroidColor.BLACK) black++
            else if (p == AndroidColor.WHITE) white++
            else throw AssertionError("$label contains non-monochrome pixel: $p")
        }
        assertTrue("$label must have visible black ink", black > 200)
        assertTrue("$label must have white paper margin", white > 200)
    }

    private fun assertMandatoryBrandingPresentOnce(doc: ThermalReceiptDocument, label: String) {
        val brandingElements = doc.elements.filterIsInstance<UnicodeRasterRenderer.RasterElement.BrandingFooter>()
        assertEquals("$label must include mandatory branding footer exactly once", 1, brandingElements.size)
        assertEquals(
            "$label must preserve exact branding text 'Powered by Aidhunt Trac'",
            "Powered by Aidhunt Trac",
            brandingElements.single().text
        )
        assertTrue(
            "$label branding footer must be placed at the very bottom",
            doc.elements.last() is UnicodeRasterRenderer.RasterElement.BrandingFooter
        )
    }

    private suspend fun awaitDispatch(
        coordinator: PrintJobCoordinator,
        document: ThermalReceiptDocument,
        targetProfile: ThermalPrinterProfile? = null,
        copies: Int = 1,
        isAutoPrint: Boolean = false,
        isReprint: Boolean = false
    ): PrintJobState {
        val deferred = CompletableDeferred<PrintJobState>()
        coordinator.dispatchPrint(
            document = document,
            targetProfile = targetProfile,
            copies = copies,
            isAutoPrint = isAutoPrint,
            isReprint = isReprint
        ) { state -> deferred.complete(state) }
        return withTimeout(5_000L) { deferred.await() }
    }

    // -------------------------------------------------------------------------
    // PHASE 1 CLOSURE: Calibration Enforcement & Incompatible Config Protection
    // -------------------------------------------------------------------------

    @Test
    fun phase1Closure_clampsFailed58mmWidthsResetsVerificationOnChangeAndBlocksIncompatible() = runBlocking {
        val repo = PrinterPreferencesRepository(context)
        assertEquals(384, PaperWidthMm.MM_58.maxCalibratedDots)
        assertEquals(384, PaperWidthMm.MM_58.defaultPrintableDots)
        assertEquals(320, PaperWidthMm.MM_58.minCalibratedDots)
        assertEquals(576, PaperWidthMm.MM_80.defaultPrintableDots)

        // Save verified 58mm/384 profile
        repo.saveOrUpdateProfile(sampleProfile58, setAsDefaultIfFirst = true)
        assertTrue(repo.getDefaultProfile()!!.isVerifiedForCurrentConfig())

        // Attempting failed 400 or 576 dots on 58 mm must clamp to 384
        repo.updateProfileConfiguration("AA:BB:CC:11:22:33", PaperWidthMm.MM_58, 400, PrinterProtocol.ESC_POS_RASTER_GS_V0, 2)
        assertEquals(384, repo.getDefaultProfile()!!.printableDotsWidth)

        repo.updateProfileConfiguration("AA:BB:CC:11:22:33", PaperWidthMm.MM_58, 576, PrinterProtocol.ESC_POS_RASTER_GS_V0, 2)
        assertEquals(384, repo.getDefaultProfile()!!.printableDotsWidth)

        // Switching to acceptable 360 dots must reset compatibilityStatus to UNVERIFIED
        repo.updateProfileConfiguration("AA:BB:CC:11:22:33", PaperWidthMm.MM_58, 360, PrinterProtocol.ESC_POS_RASTER_GS_V0, 2)
        val afterWidthChange = repo.getDefaultProfile()!!
        assertEquals(360, afterWidthChange.printableDotsWidth)
        assertEquals(CompatibilityStatus.UNVERIFIED, afterWidthChange.compatibilityStatus)
        assertFalse(afterWidthChange.isVerifiedForCurrentConfig())

        // Marking incompatible blocks customer financial receipt dispatch
        val transport = FakePhase5Transport()
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val manager = BluetoothPrinterManager(context, repo, { transport }, testScope)
        manager.bindWorkspace(wsId)
        manager.confirmCompatibilityTestResult("AA:BB:CC:11:22:33", printedClearly = false)
        assertTrue(repo.getDefaultProfile()!!.isBlockedForFinancialReceipt())

        val coordinator = PrintJobCoordinator(context, manager, PrintAttemptStore(context), testScope)
        coordinator.bindWorkspace(wsId)
        val doc = buildFullyPaidWorkBill(sampleSettingsEn)
        val outcome = awaitDispatch(coordinator, doc, targetProfile = repo.getDefaultProfile(), copies = 1, isAutoPrint = false)
        assertTrue("Incompatible printer must block financial receipt", outcome is PrintJobState.Failed)
        assertEquals(
            PrinterErrorReason.INCOMPATIBLE_CONFIGURATION,
            (outcome as PrintJobState.Failed).reason
        )
        assertEquals(0, transport.sentPayloads.size)

        // Genuine 80 mm profile must require separate physical compatibility verification before financial printing
        val unverified80 = ThermalPrinterProfile(
            address = "DD:EE:FF:44:55:66",
            deviceName = "POS-80B",
            paperWidth = PaperWidthMm.MM_80,
            printableDotsWidth = 576,
            compatibilityStatus = CompatibilityStatus.UNVERIFIED
        )
        repo.saveOrUpdateProfile(unverified80, setAsDefaultIfFirst = false)
        assertTrue(unverified80.requiresPhysicalVerificationBeforeFinancialPrint())
        assertTrue(unverified80.isBlockedForFinancialReceipt())
        val blocked80Outcome = awaitDispatch(coordinator, doc, targetProfile = unverified80, copies = 1, isAutoPrint = false)
        assertTrue("Unverified 80 mm printer must block financial receipt", blocked80Outcome is PrintJobState.Failed)
        assertEquals(
            PrinterErrorReason.INCOMPATIBLE_CONFIGURATION,
            (blocked80Outcome as PrintJobState.Failed).reason
        )
        assertEquals(0, transport.sentPayloads.size)

        // Once physically verified on genuine 80 mm hardware, financial printing is unlocked for that exact config
        manager.confirmCompatibilityTestResult("DD:EE:FF:44:55:66", printedClearly = true)
        val verified80 = repo.loadSavedProfiles().first { it.address == "DD:EE:FF:44:55:66" }
        assertFalse(verified80.requiresPhysicalVerificationBeforeFinancialPrint())
        assertFalse(verified80.isBlockedForFinancialReceipt())
        val verified80Outcome = awaitDispatch(coordinator, doc, targetProfile = verified80, copies = 1, isAutoPrint = false)
        assertTrue("Physically verified 80 mm profile should transmit cleanly", verified80Outcome is PrintJobState.SentToPrinter)
        assertEquals(1, transport.sentPayloads.size)

        // Changing 80 mm width resets verification and re-blocks financial printing until re-verified
        repo.updateProfileConfiguration("DD:EE:FF:44:55:66", PaperWidthMm.MM_80, 544, PrinterProtocol.ESC_POS_RASTER_GS_V0, 2)
        val changed80 = repo.loadSavedProfiles().first { it.address == "DD:EE:FF:44:55:66" }
        assertTrue(changed80.requiresPhysicalVerificationBeforeFinancialPrint())
        assertTrue(changed80.isBlockedForFinancialReceipt())
    }

    // -------------------------------------------------------------------------
    // PHASE 2: All 8 Mandatory Receipt Bitmaps (384 px, 360 px, 80 mm Unverified)
    //          + Mandatory "Powered by Aidhunt Trac" Branding & Precision Checks
    // -------------------------------------------------------------------------

    @Test
    fun phase2_all8ReceiptTypesRenderCleanlyAt384And360And80mmWithMandatoryBranding() {
        val paidWorkEn = buildFullyPaidWorkBill(sampleSettingsEn)
        val paidWorkTa = buildFullyPaidWorkBill(sampleSettingsTa)
        val partialWorkEn = buildPartiallyPaidWorkBill(sampleSettingsEn)
        val unpaidWorkEn = buildUnpaidWorkBill(sampleSettingsEn)
        val oldEntryEn = buildHistoricalOldEntryWorkBill(sampleSettingsEn)
        val partialCollectionEn = buildPartialCollectionReceipt(sampleSettingsEn)
        val fullCollectionEn = buildFullCollectionReceipt(sampleSettingsEn)
        val duesSlipEn = buildCustomerDuesSlip(sampleSettingsEn)
        val statementSummaryEn = buildCustomerStatement(sampleSettingsEn, ReceiptStatementMode.COMPACT_SUMMARY)
        val statementDetailedEn = buildCustomerStatement(sampleSettingsEn, ReceiptStatementMode.DETAILED)

        val allDocs = listOf(
            "01_work_bill_paid_en" to paidWorkEn,
            "01b_work_bill_paid_ta" to paidWorkTa,
            "02_work_bill_partial_en" to partialWorkEn,
            "03_work_bill_unpaid_en" to unpaidWorkEn,
            "04_work_bill_old_entry_en" to oldEntryEn,
            "05_collection_partial_en" to partialCollectionEn,
            "06_collection_full_multi_job_en" to fullCollectionEn,
            "07_customer_dues_slip_en" to duesSlipEn,
            "08a_customer_statement_summary_en" to statementSummaryEn,
            "08b_customer_statement_detailed_en" to statementDetailedEn
        )

        // Check mandatory branding + exact dynamic business name on EVERY receipt
        allDocs.forEach { (name, doc) ->
            assertMandatoryBrandingPresentOnce(doc, name)
            val heading = doc.elements.filterIsInstance<UnicodeRasterRenderer.RasterElement.Heading>().first()
            assertEquals("$name must use dynamic business name verbatim", "PMS", heading.text)
            assertFalse("$name must never hardcode 'Tractor Services'", heading.text.contains("Tractor Services", ignoreCase = true))

            // Render & export 58 mm / 384 dots (Preferred)
            val bmp384 = UnicodeRasterRenderer.renderMonochromeBitmap(doc.elements, 384)
            assertValidMonochromeReceipt(bmp384, 384, "${name}_384")
            saveBitmapIfEnabled(bmp384, "bitmap_${name}_58mm_384dots.png")

            // Encode ESC/POS GS v 0 payload & verify valid header
            val payload384 = UnicodeRasterRenderer.encodeEscPos(
                bitmap = bmp384,
                protocol = PrinterProtocol.ESC_POS_RASTER_GS_V0,
                feedLinesAfterPrint = 2
            )
            assertTrue(payload384.size > 100)
        }

        // Export 58 mm / 360 dots alternative calibrated width bitmaps
        listOf(
            "01_work_bill_paid_en" to buildFullyPaidWorkBill(sampleSettingsEn, PaperWidthMm.MM_58, 360),
            "02_work_bill_partial_en" to buildPartiallyPaidWorkBill(sampleSettingsEn, paperWidth = PaperWidthMm.MM_58, dots = 360),
            "05_collection_partial_en" to buildPartialCollectionReceipt(sampleSettingsEn, paperWidth = PaperWidthMm.MM_58, dots = 360),
            "07_customer_dues_slip_en" to buildCustomerDuesSlip(sampleSettingsEn, PaperWidthMm.MM_58, 360),
            "08a_customer_statement_summary_en" to buildCustomerStatement(sampleSettingsEn, ReceiptStatementMode.COMPACT_SUMMARY, PaperWidthMm.MM_58, 360)
        ).forEach { (name, doc) ->
            assertMandatoryBrandingPresentOnce(doc, "${name}_360")
            val bmp360 = UnicodeRasterRenderer.renderMonochromeBitmap(doc.elements, 360)
            assertValidMonochromeReceipt(bmp360, 360, "${name}_360")
            saveBitmapIfEnabled(bmp360, "bitmap_${name}_58mm_360dots.png")
        }

        // Export 80 mm / 576 dots (Explicitly labeled HARDWARE-UNVERIFIED)
        listOf(
            "01_work_bill_paid_en" to buildFullyPaidWorkBill(sampleSettingsEn, PaperWidthMm.MM_80, 576),
            "08b_customer_statement_detailed_en" to buildCustomerStatement(sampleSettingsEn, ReceiptStatementMode.DETAILED, PaperWidthMm.MM_80, 576)
        ).forEach { (name, doc) ->
            assertMandatoryBrandingPresentOnce(doc, "${name}_576")
            val bmp576 = UnicodeRasterRenderer.renderMonochromeBitmap(doc.elements, 576)
            assertValidMonochromeReceipt(bmp576, 576, "${name}_576")
            saveBitmapIfEnabled(bmp576, "bitmap_${name}_80mm_576dots_HARDWARE_UNVERIFIED.png")
        }

        // Unpaid work bill must NEVER print a payment method qualifier
        val unpaidText = unpaidWorkEn.elements.filterIsInstance<UnicodeRasterRenderer.RasterElement.KeyValueRow>()
            .joinToString("\n") { "${it.label}:${it.value}" }
        assertFalse("Unpaid work bill must omit payment method", unpaidText.contains("Cash", ignoreCase = true))
        assertFalse("Unpaid work bill must omit payment method", unpaidText.contains("UPI", ignoreCase = true))

        // Historical Old Entry must distinguish original work date from recorded date
        val oldEntryLabels = oldEntryEn.elements.filterIsInstance<UnicodeRasterRenderer.RasterElement.KeyValueRow>()
            .map { it.label }
        assertTrue(oldEntryLabels.any { it.contains("Work Date", ignoreCase = true) })
        assertTrue(oldEntryLabels.any { it.contains("Recorded", ignoreCase = true) })

        // Dues Slip must clearly declare "Not a payment receipt"
        val duesNotices = duesSlipEn.elements.filterIsInstance<UnicodeRasterRenderer.RasterElement.BodyLine>()
            .map { it.text }
        assertTrue(duesNotices.any { it.contains("Not a payment receipt", ignoreCase = true) })

        // Exact 2-decimal monetary precision check (₹18.33 on unpaid bill, ₹1,100.00 on paid bill)
        val paidTotals = paidWorkEn.elements.filterIsInstance<UnicodeRasterRenderer.RasterElement.TotalRow>()
            .map { it.value }
        assertTrue("Work bill must preserve exact 2-decimal formatting", paidTotals.any { it.contains("1,100.00") })
        val unpaidTotals = unpaidWorkEn.elements.filterIsInstance<UnicodeRasterRenderer.RasterElement.TotalRow>()
            .map { it.value }
        assertTrue("Unpaid bill must preserve ₹18.33 exact 2-decimal precision", unpaidTotals.any { it.contains("18.33") })
    }

    // -------------------------------------------------------------------------
    // PHASE 5: Financial DB Immutability, Duplicate Suppression, Uncertain State,
    //          Reprint Copy Modes, Offline Printing, Workspace Security
    // -------------------------------------------------------------------------

    @Test
    fun phase5_printingRetryingAndReprintingMutatesZeroRoomFinancialTables() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val cust = CustomerEntity(
                id = 501L, workspaceId = wsId, name = "Murugan", phone = "9876543210",
                location = "Attur", totalBilled = 1500.0, totalPaid = 500.0, balanceDue = 1000.0, isSynced = false
            )
            val job = JobEntryEntity(
                id = 1001L, workspaceId = wsId, customerId = 501L, customerName = "Murugan",
                customerPhone = "9876543210", tractorId = 1L, tractorLabel = "TN-30-AB-1234",
                operatorName = "Muniyappan", addedByPartner = "Muniyappan", workType = "Rotavator",
                startTimeMillis = 1765500000000L, endTimeMillis = 1765505400000L,
                hourlyRate = 1000.0, durationMinutes = 90L, totalAmount = 1500.0,
                amountReceived = 500.0, pendingAmount = 1000.0, isSynced = false
            )
            val payment = PaymentEntity(
                id = 2001L, workspaceId = wsId, jobEntryId = 1001L, customerId = 501L,
                customerName = "Murugan", amount = 500.0, paymentMethod = "Cash",
                collectedByUid = "u1", collectedByName = "Muniyappan", collectedByRole = "OWNER",
                collectorUid = "u1", collectorName = "Muniyappan", collectorRole = "OWNER",
                collectedAt = 1765506000000L, createdAt = 1765506000000L, isSynced = false, status = "ACTIVE"
            )
            val expense = ExpenseEntity(
                id = 3001L, workspaceId = wsId, expenseType = "Diesel", amount = 300.0,
                tractorLabel = "TN-30-AB-1234", addedByPartner = "Muniyappan",
                dateTimestamp = 1765500000000L, isSynced = false
            )
            val withdrawal = WithdrawalEntity(
                id = 4001L, workspaceId = wsId, partnerName = "Muniyappan", amount = 200.0,
                timestamp = 1765506500000L, isSynced = false
            )
            val pending = PendingOperationEntity(
                operationId = "op-1", workspaceId = wsId, actorUid = "u1",
                entityType = "JOB", entityId = 1001L, mutationType = "UPSERT",
                sequence = 1L, actionTime = 1765500000000L, payloadJson = "{}", state = "PENDING"
            )

            db.customerDao().insertCustomer(cust)
            db.jobEntryDao().insertJob(job)
            db.paymentDao().insertPayment(payment)
            db.expenseDao().insertExpense(expense)
            db.withdrawalDao().insertWithdrawal(withdrawal)
            db.pendingOperationDao().insert(pending)

            // Snapshot BEFORE printing
            val beforeJobs = db.jobEntryDao().getJobsForWorkspaceOnce(wsId)
            val beforeCustomers = db.customerDao().getCustomersForWorkspaceOnce(wsId)
            val beforePayment = db.paymentDao().getPaymentById(wsId, 2001L)
            val beforeExpenses = db.expenseDao().getExpensesForWorkspaceOnce(wsId)
            val beforeWithdrawals = db.withdrawalDao().getWithdrawalsForWorkspaceOnce(wsId)
            val beforePending = db.pendingOperationDao().getOperation("op-1")

            // Perform full print, failure, retry, and reprint lifecycle
            val repo = PrinterPreferencesRepository(context)
            repo.saveOrUpdateProfile(sampleProfile58, setAsDefaultIfFirst = true)
            val transport = FakePhase5Transport().apply { connectedAddr = sampleProfile58.address }
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val manager = BluetoothPrinterManager(context, repo, { transport }, testScope)
            manager.bindWorkspace(wsId)
            val coordinator = PrintJobCoordinator(context, manager, PrintAttemptStore(context), testScope, delayMillisFn = {})
            coordinator.bindWorkspace(wsId)

            val header = ReceiptDataBuilder.buildBusinessHeader(sampleSettingsEn, sampleContentPrefs)
            val workDoc = WorkBillReceiptBuilder.build(
                header = header,
                data = ReceiptDataBuilder.fromJobEntry(job, sampleContentPrefs, paymentMethod = "Cash"),
                paperWidth = PaperWidthMm.MM_58,
                printableDotsWidth = 384,
                isTamil = false
            )
            awaitDispatch(coordinator, workDoc, targetProfile = sampleProfile58, copies = 1, isAutoPrint = true)
            transport.nextWriteOutcome = PrintTransmissionOutcome.Failed(PrinterErrorReason.PRINTER_UNREACHABLE, "Dropped")
            awaitDispatch(coordinator, workDoc, targetProfile = sampleProfile58, copies = 1, isAutoPrint = false, isReprint = true)
            transport.nextWriteOutcome = PrintTransmissionOutcome.SentToPrinter(120, System.currentTimeMillis(), false)
            awaitDispatch(coordinator, workDoc, targetProfile = sampleProfile58, copies = 2, isAutoPrint = false, isReprint = true)

            // Snapshot AFTER printing — ZERO financial rows or sync queues mutated
            assertEquals(beforeJobs, db.jobEntryDao().getJobsForWorkspaceOnce(wsId))
            assertEquals(beforeCustomers, db.customerDao().getCustomersForWorkspaceOnce(wsId))
            assertEquals(beforePayment, db.paymentDao().getPaymentById(wsId, 2001L))
            assertEquals(beforeExpenses, db.expenseDao().getExpensesForWorkspaceOnce(wsId))
            assertEquals(beforeWithdrawals, db.withdrawalDao().getWithdrawalsForWorkspaceOnce(wsId))
            assertEquals(beforePending, db.pendingOperationDao().getOperation("op-1"))
        } finally {
            db.close()
        }
    }

    @Test
    fun phase5_duplicateAutoPrintSuppressionUncertainOutcomeReprintModesAndWorkspaceSecurity() = runBlocking {
        val repo = PrinterPreferencesRepository(context)
        repo.saveOrUpdateProfile(sampleProfile58, setAsDefaultIfFirst = true)
        val transport = FakePhase5Transport().apply { connectedAddr = sampleProfile58.address }
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val manager = BluetoothPrinterManager(context, repo, { transport }, testScope)
        manager.bindWorkspace(wsId)

        val attemptStore = PrintAttemptStore(context)
        val coordinator = PrintJobCoordinator(context, manager, attemptStore, testScope)
        coordinator.bindWorkspace(wsId)

        val workDoc = buildFullyPaidWorkBill(sampleSettingsEn)

        // 1. Reprint copy mode before any prior local print -> CURRENT_RECORD_COPY
        assertEquals(
            ReceiptCopyMode.CURRENT_RECORD_COPY,
            coordinator.resolveReprintCopyMode(wsId, workDoc.transactionKey, workDoc.recordFingerprint)
        )

        // 2. Auto-print duplicate suppression (double-tap / recomposition / sync callback)
        val first = awaitDispatch(coordinator, workDoc, targetProfile = sampleProfile58, copies = 1, isAutoPrint = true)
        assertTrue(first is PrintJobState.SentToPrinter)
        val second = awaitDispatch(coordinator, workDoc, targetProfile = sampleProfile58, copies = 1, isAutoPrint = true)
        assertTrue(second is PrintJobState.SentToPrinter)
        assertEquals("Auto-print must dispatch at most once per transaction key", 1, transport.sentPayloads.size)

        // User confirms physical receipt printed
        coordinator.confirmPhysicalPrintCompleted()
        assertTrue(coordinator.printJobState.value is PrintJobState.PhysicalConfirmed)

        // 3. Reprint classification: unchanged -> DUPLICATE_COPY; modified -> REVISED_COPY
        assertEquals(
            ReceiptCopyMode.DUPLICATE_COPY,
            coordinator.resolveReprintCopyMode(wsId, workDoc.transactionKey, workDoc.recordFingerprint)
        )
        assertEquals(
            ReceiptCopyMode.REVISED_COPY,
            coordinator.resolveReprintCopyMode(wsId, workDoc.transactionKey, "edited-fingerprint-v2")
        )

        // 4. Uncertain partial transmission: never auto-retries
        transport.nextWriteOutcome = PrintTransmissionOutcome.UncertainPartialTransmission(64, 240, "Socket closed mid-stream")
        val uncertain = awaitDispatch(coordinator, workDoc, targetProfile = sampleProfile58, copies = 1, isAutoPrint = false, isReprint = true)
        assertTrue(uncertain is PrintJobState.UncertainOutcome)
        assertEquals("Uncertain transmission must never auto-retry", 2, transport.sentPayloads.size)

        // 5. Offline printing disclosure when record is unsynced
        val offlineDoc = buildPartiallyPaidWorkBill(sampleSettingsEn, isSynced = false)
        val offlineNotices = offlineDoc.elements.filterIsInstance<UnicodeRasterRenderer.RasterElement.BodyLine>().map { it.text }
        assertTrue(offlineNotices.any { it.contains("Saved offline", ignoreCase = true) })

        // 6. Cross-workspace security rejection & session cleanup
        val foreignDoc = workDoc.copy(workspaceId = "ws_other_tenant")
        val rejected = awaitDispatch(coordinator, foreignDoc, targetProfile = sampleProfile58, copies = 1, isAutoPrint = false)
        assertTrue(rejected is PrintJobState.Failed)
        assertEquals(PrinterErrorReason.UNAUTHORIZED_WORKSPACE, (rejected as PrintJobState.Failed).reason)

        coordinator.onSessionCleared()
        assertEquals(PrintJobState.Idle, coordinator.printJobState.value)
        val afterLogout = awaitDispatch(coordinator, workDoc, targetProfile = sampleProfile58, copies = 1, isAutoPrint = false)
        assertTrue(afterLogout is PrintJobState.Failed)
        assertEquals(PrinterErrorReason.UNAUTHORIZED_WORKSPACE, (afterLogout as PrintJobState.Failed).reason)
    }

    // -------------------------------------------------------------------------
    // PHASE 6: Rendered Compose UI Screenshots (All Critical Customer Flows)
    // -------------------------------------------------------------------------

    @Test
    fun phase6_ui_reviewEntryPrintControls_en() {
        setContentScreen {
            FullReviewAndSaveScreen(
                settings = sampleSettingsEn,
                partnerName = "Muniyappan",
                tractorLabel = "855",
                workType = "Rotavator",
                customerName = "Murugan",
                customerPhone = "9876543210",
                customerLocation = "Salem",
                durationMinutes = 60L,
                hourlyRate = 1100.0,
                workAmount = 1100.0,
                extraCharges = 0.0,
                totalAmount = 1100.0,
                amountReceived = 500.0,
                pendingAmount = 600.0,
                notes = "Paddy field",
                linkedExpense = null,
                showPrinterSection = true,
                activePrinter = sampleProfile58,
                printerConnectionState = PrinterConnectionState.Connected(sampleProfile58, batteryPercent = null),
                printAfterSave = true,
                onPrintAfterSaveChange = {},
                onChangePrinter = {},
                onBackToEdit = {},
                onConfirmSave = {}
            )
        }
        compose.onNodeWithTag("card_inline_save_print").assertIsDisplayed()
        compose.onNodeWithText("Save & Print").assertIsDisplayed()
        captureIfEnabled("ui_01_review_entry_print_controls_en.png")
    }

    @Test
    fun phase6_ui_reviewEntryPrintControls_tamil() {
        setContentScreen {
            FullReviewAndSaveScreen(
                settings = sampleSettingsTa,
                partnerName = "முனியப்பன்",
                tractorLabel = "855",
                workType = "ரோட்டவேட்டர்",
                customerName = "முருகன்",
                customerPhone = "9876543210",
                customerLocation = "சேலம்",
                durationMinutes = 60L,
                hourlyRate = 1100.0,
                workAmount = 1100.0,
                extraCharges = 0.0,
                totalAmount = 1100.0,
                amountReceived = 1100.0,
                pendingAmount = 0.0,
                notes = "",
                linkedExpense = null,
                showPrinterSection = true,
                activePrinter = sampleProfile58,
                printerConnectionState = PrinterConnectionState.Connected(sampleProfile58, batteryPercent = null),
                printAfterSave = true,
                onPrintAfterSaveChange = {},
                onChangePrinter = {},
                onBackToEdit = {},
                onConfirmSave = {}
            )
        }
        compose.onNodeWithTag("card_inline_save_print").assertIsDisplayed()
        compose.onNodeWithText("சேமி & அச்சிடு").assertIsDisplayed()
        captureIfEnabled("ui_02_review_entry_print_controls_ta.png")
    }

    @Test
    fun phase6_ui_postSaveEntryPrinted() {
        val doc = buildFullyPaidWorkBill(sampleSettingsEn)
        setContentScreen {
            PostSavePrintOutcomeDialog(
                savedHeadline = "Entry Saved",
                savedSummaryLine = "Murugan · ₹1,100.00 saved safely. Printing is independent of saving.",
                isOfflinePendingSync = false,
                printRequested = true,
                printJobState = PrintJobState.SentToPrinter(doc, sampleProfile58.displayName, 2418, System.currentTimeMillis()),
                isTamil = false,
                onPrintNow = {},
                onViewReceipt = {},
                onRetryPrint = {},
                onChangePrinter = {},
                onConfirmPhysicalPrinted = {},
                onDone = {}
            )
        }
        compose.onNodeWithTag("dialog_post_save_outcome").assertIsDisplayed()
        compose.onNodeWithTag("banner_financial_saved").assertIsDisplayed()
        captureIfEnabled("ui_03_post_save_entry_printed.png", isDialogNode = true)
    }

    @Test
    fun phase6_ui_postSavePrintFailureRecovery() {
        val doc = buildFullyPaidWorkBill(sampleSettingsEn)
        setContentScreen {
            PostSavePrintOutcomeDialog(
                savedHeadline = "Entry Saved",
                savedSummaryLine = "Murugan · ₹1,100.00 saved safely. Printing is independent of saving.",
                isOfflinePendingSync = true,
                printRequested = true,
                printJobState = PrintJobState.Failed(
                    document = doc,
                    reason = PrinterErrorReason.BLUETOOTH_DISABLED,
                    detail = "Bluetooth OFF"
                ),
                isTamil = false,
                onPrintNow = {},
                onViewReceipt = {},
                onRetryPrint = {},
                onChangePrinter = {},
                onConfirmPhysicalPrinted = {},
                onDone = {}
            )
        }
        compose.onNodeWithTag("btn_post_save_retry_print").assertIsDisplayed()
        compose.onNodeWithTag("btn_post_save_change_printer").assertIsDisplayed()
        compose.onNodeWithTag("btn_post_save_skip_print").assertIsDisplayed()
        captureIfEnabled("ui_04_post_save_print_failure_recovery.png", isDialogNode = true)
    }

    @Test
    fun phase6_ui_paymentConfirmPrintControls() {
        val customer = CustomerEntity(
            id = 501L, workspaceId = wsId, name = "Murugan", phone = "9876543210",
            totalBilled = 2500.0, totalPaid = 500.0, balanceDue = 2000.0
        )
        val members = listOf(
            WorkspaceMember(uid = "owner-1", workspaceId = wsId, displayName = "Muniyappan", role = "OWNER", status = "active")
        )
        val sourceJob = JobEntryEntity(
            id = 453L, workspaceId = wsId, customerId = 501L, customerName = "Murugan",
            customerPhone = "9876543210", tractorId = 1L, tractorLabel = "855",
            operatorName = "Muniyappan", addedByPartner = "Muniyappan", workType = "Rotavator",
            startTimeMillis = 1765500000000L, endTimeMillis = 1765505400000L,
            hourlyRate = 1000.0, durationMinutes = 150L, totalAmount = 2500.0,
            amountReceived = 500.0, pendingAmount = 2000.0, isSynced = true
        )
        setContentScreen {
            RecordCustomerPaymentDialog(
                customer = customer,
                settings = sampleSettingsEn,
                actorName = "Muniyappan",
                isOwner = true,
                workspaceMembers = members,
                actorUid = "owner-1",
                sourceJobs = listOf(sourceJob),
                showPrinterSection = true,
                activePrinter = sampleProfile58,
                printerConnectionState = PrinterConnectionState.Connected(sampleProfile58, batteryPercent = null),
                defaultPrintAfterSave = true,
                onChangePrinter = {},
                onDismiss = {},
                onConfirm = { _, _, _, _, _, _, _ -> }
            )
        }
        compose.onNodeWithTag("card_inline_save_print").assertIsDisplayed()
        compose.onNodeWithText("Save & Print").assertIsDisplayed()
        captureIfEnabled("ui_05_payment_confirm_print_controls.png", isDialogNode = true)
    }

    @Test
    fun phase6_ui_postSavePaymentPrinted() {
        val doc = buildPartialCollectionReceipt(sampleSettingsEn)
        setContentScreen {
            PostSavePrintOutcomeDialog(
                savedHeadline = "Payment Saved",
                savedSummaryLine = "Karthik · ₹500.00 saved safely. Printing is independent of saving.",
                isOfflinePendingSync = false,
                printRequested = true,
                printJobState = PrintJobState.SentToPrinter(doc, sampleProfile58.displayName, 2110, System.currentTimeMillis()),
                isTamil = false,
                onPrintNow = {},
                onViewReceipt = {},
                onRetryPrint = {},
                onChangePrinter = {},
                onConfirmPhysicalPrinted = {},
                onDone = {}
            )
        }
        compose.onNodeWithTag("dialog_post_save_outcome").assertIsDisplayed()
        captureIfEnabled("ui_06_post_save_payment_printed.png", isDialogNode = true)
    }

    @Test
    fun phase6_ui_receiptPreviewWorkBillEn() {
        val workEn = buildFullyPaidWorkBill(sampleSettingsEn)
        setContentScreen {
            ReceiptPreviewDialog(
                document = workEn,
                selectedPrinter = sampleProfile58,
                connectionState = PrinterConnectionState.Connected(sampleProfile58, null),
                printJobState = PrintJobState.Idle,
                isTamil = false,
                onChangePrinter = {},
                onPrint = {},
                onConfirmPhysicalPrinted = {},
                onDismiss = {}
            )
        }
        compose.onNodeWithTag("img_receipt_preview_bitmap").assertIsDisplayed()
        captureIfEnabled("ui_07_receipt_preview_work_bill_en.png", isDialogNode = true)
    }

    @Test
    fun phase6_ui_receiptPreviewWorkBillTamil() {
        val workTa = buildFullyPaidWorkBill(sampleSettingsTa)
        setContentScreen {
            ReceiptPreviewDialog(
                document = workTa,
                selectedPrinter = sampleProfile58,
                connectionState = PrinterConnectionState.Connected(sampleProfile58, null),
                printJobState = PrintJobState.Idle,
                isTamil = true,
                onChangePrinter = {},
                onPrint = {},
                onConfirmPhysicalPrinted = {},
                onDismiss = {}
            )
        }
        compose.onNodeWithTag("img_receipt_preview_bitmap").assertIsDisplayed()
        captureIfEnabled("ui_08_receipt_preview_work_bill_ta.png", isDialogNode = true)
    }

    @Test
    fun phase6_ui_receiptPreviewCollectionDuplicate() {
        val duplicateCollection = buildPartialCollectionReceipt(sampleSettingsEn, copyMode = ReceiptCopyMode.DUPLICATE_COPY)
        setContentScreen {
            ReceiptPreviewDialog(
                document = duplicateCollection,
                selectedPrinter = sampleProfile58,
                connectionState = PrinterConnectionState.Connected(sampleProfile58, null),
                printJobState = PrintJobState.Idle,
                isTamil = false,
                onChangePrinter = {},
                onPrint = {},
                onConfirmPhysicalPrinted = {},
                onDismiss = {}
            )
        }
        compose.onNodeWithTag("img_receipt_preview_bitmap").assertIsDisplayed()
        captureIfEnabled("ui_09_receipt_preview_collection_duplicate.png", isDialogNode = true)
    }

    @Test
    fun phase6_ui_receiptPreviewWorkBillRevised() {
        val revisedWork = buildPartiallyPaidWorkBill(sampleSettingsEn, copyMode = ReceiptCopyMode.REVISED_COPY)
        setContentScreen {
            ReceiptPreviewDialog(
                document = revisedWork,
                selectedPrinter = sampleProfile58,
                connectionState = PrinterConnectionState.Connected(sampleProfile58, null),
                printJobState = PrintJobState.Idle,
                isTamil = false,
                onChangePrinter = {},
                onPrint = {},
                onConfirmPhysicalPrinted = {},
                onDismiss = {}
            )
        }
        compose.onNodeWithTag("img_receipt_preview_bitmap").assertIsDisplayed()
        captureIfEnabled("ui_10_receipt_preview_work_bill_revised.png", isDialogNode = true)
    }

    @Test
    fun phase6_ui_receiptPreviewDuesSlip() {
        val duesDoc = buildCustomerDuesSlip(sampleSettingsEn)
        setContentScreen {
            ReceiptPreviewDialog(
                document = duesDoc,
                selectedPrinter = sampleProfile58,
                connectionState = PrinterConnectionState.Connected(sampleProfile58, null),
                printJobState = PrintJobState.Idle,
                isTamil = false,
                onChangePrinter = {},
                onPrint = {},
                onConfirmPhysicalPrinted = {},
                onDismiss = {}
            )
        }
        compose.onNodeWithTag("img_receipt_preview_bitmap").assertIsDisplayed()
        captureIfEnabled("ui_11_receipt_preview_customer_dues.png", isDialogNode = true)
    }

    @Test
    fun phase6_ui_receiptPreviewStatement() {
        val statementDoc = buildCustomerStatement(sampleSettingsEn, ReceiptStatementMode.DETAILED)
        setContentScreen {
            ReceiptPreviewDialog(
                document = statementDoc,
                selectedPrinter = sampleProfile58,
                connectionState = PrinterConnectionState.Connected(sampleProfile58, null),
                printJobState = PrintJobState.Idle,
                isTamil = false,
                statementMode = ReceiptStatementMode.DETAILED,
                onStatementModeChange = {},
                onChangePrinter = {},
                onPrint = {},
                onConfirmPhysicalPrinted = {},
                onDismiss = {}
            )
        }
        compose.onNodeWithTag("btn_statement_mode_COMPACT_SUMMARY").assertIsDisplayed()
        compose.onNodeWithTag("btn_statement_mode_DETAILED").assertIsDisplayed()
        captureIfEnabled("ui_12_receipt_preview_customer_statement.png", isDialogNode = true)
    }

    @Test
    fun phase6_ui_customerStatementExportDialogPreservesPdfExcelAndAddsThermal() {
        var thermalClicked = false
        setContentScreen {
            PdfOptionsDialog(
                title = "Customer Statement (PDF / Excel)",
                subtitle = "Statement for Murugan",
                isTamil = false,
                onSharePdf = {},
                onDownloadPdf = {},
                onShareExcel = {},
                onDownloadExcel = {},
                onThermalPrint = { thermalClicked = true },
                onDismiss = {}
            )
        }
        compose.onNodeWithTag("btn_pdf_option_share").assertIsDisplayed()
        compose.onNodeWithTag("btn_pdf_option_download").assertIsDisplayed()
        compose.onNodeWithTag("btn_excel_option_share").assertIsDisplayed()
        compose.onNodeWithTag("btn_excel_option_download").assertIsDisplayed()
        compose.onNodeWithTag("btn_thermal_print_statement").assertIsDisplayed()
        captureIfEnabled("ui_13_customer_statement_export_pdf_excel_thermal.png", isDialogNode = true)
        compose.onNodeWithTag("btn_thermal_print_statement").performClick()
        assertTrue(thermalClicked)
    }

    // -------------------------------------------------------------------------
    // Fixture Helpers
    // -------------------------------------------------------------------------

    private fun setContentScreen(content: @Composable () -> Unit) {
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFFF3F6F3))
                ) {
                    content()
                }
            }
        }
    }

    private fun buildFullyPaidWorkBill(
        settings: AppSettingsEntity,
        paperWidth: PaperWidthMm = PaperWidthMm.MM_58,
        dots: Int = paperWidth.defaultPrintableDots
    ): ThermalReceiptDocument {
        val isTa = settings.language == "TA"
        val prefs = if (isTa) sampleContentPrefs.copy(footerNoteText = "நன்றி! மீண்டும் வருக!") else sampleContentPrefs
        val job = JobEntryEntity(
            id = 452L, workspaceId = wsId, customerId = 10L,
            customerName = if (isTa) "முருகன்" else "Murugan",
            customerPhone = "9876543210", tractorLabel = "855",
            operatorName = if (isTa) "முனியப்பன்" else "Muniyappan",
            addedByPartner = if (isTa) "முனியப்பன்" else "Muniyappan",
            workType = if (isTa) "ரோட்டவேட்டர்" else "Rotavator",
            startTimeMillis = 1765500000000L, endTimeMillis = 1765503600000L,
            hourlyRate = 1100.0, durationMinutes = 60L, totalAmount = 1100.0,
            amountReceived = 1100.0, pendingAmount = 0.0, isSynced = true
        )
        return WorkBillReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settings, prefs),
            data = ReceiptDataBuilder.fromJobEntry(job, prefs, paymentMethod = "Cash"),
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamil = isTa
        )
    }

    private fun buildPartiallyPaidWorkBill(
        settings: AppSettingsEntity,
        isSynced: Boolean = true,
        copyMode: ReceiptCopyMode = ReceiptCopyMode.ORIGINAL,
        paperWidth: PaperWidthMm = PaperWidthMm.MM_58,
        dots: Int = paperWidth.defaultPrintableDots
    ): ThermalReceiptDocument {
        val job = JobEntryEntity(
            id = 453L, workspaceId = wsId, customerId = 11L,
            customerName = "Karthik", customerPhone = "9842100011",
            tractorLabel = "TN-30-AB-1234", operatorName = "Muniyappan", addedByPartner = "Muniyappan",
            workType = "Cultivator", startTimeMillis = 1765500000000L,
            endTimeMillis = 1765505400000L, hourlyRate = 1000.0,
            durationMinutes = 90L, totalAmount = 1500.0, amountReceived = 500.0,
            pendingAmount = 1000.0, isSynced = isSynced
        )
        return WorkBillReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settings, sampleContentPrefs),
            data = ReceiptDataBuilder.fromJobEntry(job, sampleContentPrefs, paymentMethod = "UPI / GPay"),
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamil = settings.language == "TA",
            copyMode = copyMode,
            reprintTimestampMillis = if (copyMode != ReceiptCopyMode.ORIGINAL) 1765520000000L else null
        )
    }

    private fun buildUnpaidWorkBill(
        settings: AppSettingsEntity,
        paperWidth: PaperWidthMm = PaperWidthMm.MM_58,
        dots: Int = paperWidth.defaultPrintableDots
    ): ThermalReceiptDocument {
        val job = JobEntryEntity(
            id = 454L, workspaceId = wsId, customerId = 12L,
            customerName = "Senthil", customerPhone = "",
            tractorLabel = "855", operatorName = "Muniyappan", addedByPartner = "Muniyappan",
            workType = "Ploughing", startTimeMillis = 1765500000000L,
            endTimeMillis = 1765500060000L, hourlyRate = 1100.0,
            durationMinutes = 1L, totalAmount = 18.33, amountReceived = 0.0,
            pendingAmount = 18.33, isSynced = true
        )
        return WorkBillReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settings, sampleContentPrefs),
            data = ReceiptDataBuilder.fromJobEntry(job, sampleContentPrefs, paymentMethod = "Cash"),
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamil = settings.language == "TA"
        )
    }

    private fun buildHistoricalOldEntryWorkBill(
        settings: AppSettingsEntity,
        paperWidth: PaperWidthMm = PaperWidthMm.MM_58,
        dots: Int = paperWidth.defaultPrintableDots
    ): ThermalReceiptDocument {
        val job = JobEntryEntity(
            id = 455L, workspaceId = wsId, customerId = 13L,
            customerName = "Selvam", customerPhone = "9000111222",
            tractorLabel = "855", operatorName = "Muniyappan", addedByPartner = "Muniyappan",
            workType = "Rotavator", startTimeMillis = 1762000000000L,
            endTimeMillis = 1762007200000L, hourlyRate = 1100.0,
            durationMinutes = 120L, totalAmount = 2200.0, amountReceived = 1000.0,
            pendingAmount = 1200.0, isHistorical = true, createdAt = 1765500000000L,
            isSynced = true
        )
        return WorkBillReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settings, sampleContentPrefs),
            data = ReceiptDataBuilder.fromJobEntry(job, sampleContentPrefs, paymentMethod = "Cash"),
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamil = settings.language == "TA"
        )
    }

    private fun buildPartialCollectionReceipt(
        settings: AppSettingsEntity,
        copyMode: ReceiptCopyMode = ReceiptCopyMode.ORIGINAL,
        paperWidth: PaperWidthMm = PaperWidthMm.MM_58,
        dots: Int = paperWidth.defaultPrintableDots
    ): ThermalReceiptDocument {
        val payment = PaymentEntity(
            id = 2001L, workspaceId = wsId, jobEntryId = 453L, customerId = 11L,
            customerName = "Karthik", amount = 500.0, paymentMethod = "UPI / GPay",
            collectorUid = "u1", collectorName = "Muniyappan",
            collectorRole = "OWNER", collectedAt = 1765510000000L, createdAt = 1765510000000L,
            isSynced = true, status = "ACTIVE"
        )
        val data = ReceiptDataBuilder.fromPaymentEntity(
            payment = payment,
            contentPrefs = sampleContentPrefs,
            customerPhone = "9842100011",
            previousBalance = 1000.0,
            remainingBalance = 500.0,
            balanceScope = BalanceScope.CUSTOMER_TOTAL,
            balanceHistoryUnverified = false
        )
        return CollectionReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settings, sampleContentPrefs),
            data = data,
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamil = settings.language == "TA",
            copyMode = copyMode,
            reprintTimestampMillis = if (copyMode != ReceiptCopyMode.ORIGINAL) 1765520000000L else null
        )
    }

    private fun buildFullCollectionReceipt(
        settings: AppSettingsEntity,
        paperWidth: PaperWidthMm = PaperWidthMm.MM_58,
        dots: Int = paperWidth.defaultPrintableDots
    ): ThermalReceiptDocument {
        val payment = PaymentEntity(
            id = 2002L, workspaceId = wsId, jobEntryId = 453L, customerId = 11L,
            customerName = "Karthik", amount = 1700.0, paymentMethod = "Cash",
            collectorUid = "u1", collectorName = "Muniyappan",
            collectorRole = "OWNER", collectedAt = 1765520000000L, createdAt = 1765520000000L,
            isSynced = true, status = "ACTIVE"
        )
        val data = ReceiptDataBuilder.fromPaymentEntity(
            payment = payment,
            contentPrefs = sampleContentPrefs,
            customerPhone = "9842100011",
            previousBalance = 1700.0,
            remainingBalance = 0.0,
            balanceScope = BalanceScope.CUSTOMER_TOTAL,
            balanceHistoryUnverified = false
        ).copy(
            allocations = listOf(
                PaymentAllocationLine(ReceiptFormatters.stableBillRef(453L), 500.0),
                PaymentAllocationLine(ReceiptFormatters.stableBillRef(455L), 1200.0)
            )
        )
        return CollectionReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settings, sampleContentPrefs),
            data = data,
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamil = settings.language == "TA"
        )
    }

    private fun buildCustomerDuesSlip(
        settings: AppSettingsEntity,
        paperWidth: PaperWidthMm = PaperWidthMm.MM_58,
        dots: Int = paperWidth.defaultPrintableDots
    ): ThermalReceiptDocument {
        val data = CustomerDuesReceiptData(
            workspaceId = wsId,
            customerName = "Karthik",
            customerPhone = "9842100011",
            generatedAtMillis = 1765520000000L,
            asOfDateMillis = 1765520000000L,
            scopeDescription = BalanceScope.CUSTOMER_TOTAL.labelEn,
            unpaidItems = listOf(
                CustomerDueItemLine(1765500000000L, ReceiptFormatters.stableBillRef(453L), "Cultivator", 500.0, false),
                CustomerDueItemLine(1762000000000L, ReceiptFormatters.stableBillRef(455L), "Rotavator", 1200.0, true)
            ),
            totalOutstanding = 1700.0,
            hasPendingOrUnverifiedItems = true
        )
        return CustomerDuesReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settings, sampleContentPrefs),
            data = data,
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamil = settings.language == "TA"
        )
    }

    private fun buildCustomerStatement(
        settings: AppSettingsEntity,
        mode: ReceiptStatementMode,
        paperWidth: PaperWidthMm = PaperWidthMm.MM_58,
        dots: Int = paperWidth.defaultPrintableDots
    ): ThermalReceiptDocument {
        val data = CustomerStatementReceiptData(
            workspaceId = wsId,
            customerName = "Karthik",
            customerPhone = "9842100011",
            periodLabel = "01/12/2026 - 14/12/2026",
            generatedAtMillis = 1765520000000L,
            statementMode = mode,
            openingBalance = 0.0,
            openingBalanceUnverified = false,
            periodTotalBilled = 3700.0,
            periodTotalCollected = 2000.0,
            closingOutstandingBalance = 1700.0,
            closingBalanceScope = BalanceScope.CUSTOMER_TOTAL,
            closingBalanceUnverified = false,
            entries = listOf(
                CustomerStatementEntryLine(1765520000000L, "PR-2002", "Collection (Cash)", 0.0, 1500.0, false),
                CustomerStatementEntryLine(1765510000000L, "PR-2001", "Collection (UPI / GPay)", 0.0, 500.0, false),
                CustomerStatementEntryLine(1765500000000L, "TR-0453", "Cultivator · 855", 1500.0, 0.0, false),
                CustomerStatementEntryLine(1762000000000L, "TR-0455", "Rotavator · 855", 2200.0, 0.0, true)
            )
        )
        return CustomerStatementReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settings, sampleContentPrefs),
            data = data,
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamil = settings.language == "TA"
        )
    }

    private class FakePhase5Transport : PrinterTransport {
        var connectedAddr: String? = null
        val sentPayloads = mutableListOf<ByteArray>()
        var nextWriteOutcome: PrintTransmissionOutcome? = null

        override val isConnected: Boolean
            get() = connectedAddr != null

        override val connectedAddress: String?
            get() = connectedAddr

        override suspend fun connect(address: String, timeoutMillis: Long): Result<Unit> {
            connectedAddr = address.trim().uppercase()
            return Result.success(Unit)
        }

        override suspend fun writeChunked(
            payload: ByteArray,
            chunkSize: Int,
            interChunkDelayMillis: Long,
            isCompatibilityTest: Boolean
        ): PrintTransmissionOutcome {
            sentPayloads.add(payload)
            return nextWriteOutcome ?: PrintTransmissionOutcome.SentToPrinter(
                bytesSent = payload.size,
                sentAtMillis = System.currentTimeMillis(),
                isCompatibilityTest = isCompatibilityTest
            )
        }

        override suspend fun disconnect() {
            connectedAddr = null
        }
    }
}
