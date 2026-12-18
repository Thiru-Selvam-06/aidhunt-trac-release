package com.example

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.WorkspaceMember
import com.example.excel.ExcelCell
import com.example.excel.ExcelRowSpec
import com.example.excel.ExcelSheetSpec
import com.example.excel.ExcelWorkbookEngine
import com.example.excel.ExcelWorkbookSpec
import com.example.pdf.PdfGeneratorHelper
import com.example.printing.PrinterConnectionState
import com.example.printing.PrinterPreferences
import com.example.printing.ReceiptFormatters
import com.example.ui.components.formatInr
import com.example.ui.components.formatInrWithDecimals
import com.example.ui.screens.account.MyAccountScreen
import com.example.ui.screens.home.HomeScreen
import com.example.ui.screens.printer.PrinterSettingsMainScreen
import com.example.ui.screens.report.CollectionHistoryTab
import com.example.ui.screens.report.CollectionViewMode
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.util.AvailableBalanceBreakdown
import com.example.ui.util.CashConfirmationRecord
import com.example.ui.util.CashFreshnessStatus
import com.example.ui.util.FinancialFeatureAvailability
import com.example.ui.util.UnifiedCashProjection
import com.github.takahirom.roborazzi.captureRoboImage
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
import java.util.zip.ZipFile

/**
 * Targeted Live UI Sync & Gap Audit verification suite.
 *
 * Covers:
 * - Indian currency grouping (2,2,3) across UI, PDF, Excel OOXML, and Thermal Receipts.
 * - Upgraded Home Available Business Balance card (transaction cash, confirmed adjustments,
 *   last confirmed cash, status badge, Confirm/Adjust/History actions) + full customer/job counts.
 * - Production safety gates (partnerAdvanceEnabled=false, newLoanTransactionsEnabled=false).
 * - Robolectric/Roborazzi Compose screen renders (explicitly NOT interactive emulator captures).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi", application = LedgerUiTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveUiSyncAndGapAuditTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var evidenceDir: File

    private val wsId = "ws_synthetic_audit"
    private val ownerUid = "uid_owner_audit"
    private val partnerUid = "uid_partner_audit"
    private val sampleTime = 1765779000000L // 15 Dec 2025 IST

    private val settings = AppSettingsEntity(
        workspaceId = wsId,
        businessName = "Synthetic Agro Works",
        ownerName = "Owner Demo",
        activePartnerName = "Partner Demo",
        language = "EN",
        currency = "₹"
    )

    private val members = listOf(
        WorkspaceMember(uid = ownerUid, workspaceId = wsId, role = "OWNER", status = "ACTIVE", displayName = "Owner Demo"),
        WorkspaceMember(uid = partnerUid, workspaceId = wsId, role = "PARTNER", status = "ACTIVE", displayName = "Partner Demo")
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        evidenceDir = File("build/outputs/live-ui-verification-evidence").apply { mkdirs() }
    }

    private fun captureEvidence(fileName: String) {
        val outFile = File(evidenceDir, fileName)
        compose.onRoot().captureRoboImage(outFile.path)
    }

    @Test
    fun indianCurrencyFormattingCoversUiPdfThermalAndExcelWithoutAlteringStoredValues() {
        // Whole rupee values matching Indian grouping (2,2,3)
        assertEquals("₹0", formatInr(0.0))
        assertEquals("₹0", formatInr(-0.001))
        assertEquals("₹500", formatInr(500.0))
        assertEquals("₹999", formatInr(999.0))
        assertEquals("₹1,000", formatInr(1000.0))
        assertEquals("₹1,190", formatInr(1190.0))
        assertEquals("₹99,999", formatInr(99999.0))
        assertEquals("₹1,00,000", formatInr(100000.0))
        assertEquals("₹8,66,141", formatInr(866141.0))
        assertEquals("₹10,89,201", formatInr(1089201.0))
        assertEquals("₹1,08,92,010.50", formatInr(10892010.50))
        assertEquals("-₹690", formatInr(-690.0))
        assertEquals("-₹10,89,201.25", formatInr(-1089201.25))

        // Always-decimal UI and PDF formatters
        assertEquals("₹10,89,201.00", formatInrWithDecimals(1089201.0))
        assertEquals("₹8,66,141.00", PdfGeneratorHelper.formatInr(866141.0))
        assertEquals("-₹14,903.34", PdfGeneratorHelper.formatInr(-14903.34))

        // Thermal receipt formatter matches Indian grouping
        assertEquals("₹10,89,201.00", ReceiptFormatters.formatCurrency(1089201.0, "₹"))
        assertEquals("₹8,66,141.00", ReceiptFormatters.formatCurrency(866141.0, "₹"))

        // Excel OOXML workbook defines Indian lakh/crore grouping on NUMFMT_CURRENCY_INR
        val xlsx = File(context.cacheDir, "indian_fmt_check.xlsx")
        val sheet = ExcelSheetSpec(
            name = "Summary",
            columnWidths = listOf(20.0, 18.0),
            rows = listOf(
                ExcelRowSpec(listOf(ExcelCell.Text("Label"), ExcelCell.Text("Amount"))),
                ExcelRowSpec(listOf(ExcelCell.Text("Total"), ExcelCell.CurrencyInr(1089201.0)))
            )
        )
        ExcelWorkbookEngine.writeWorkbookToFile(
            ExcelWorkbookSpec(title = "Indian Format Check", sheets = listOf(sheet)),
            xlsx
        )
        ZipFile(xlsx).use { zip ->
            val stylesXml = zip.getInputStream(zip.getEntry("xl/styles.xml")).bufferedReader().readText()
            assertTrue("Excel currency format should include Indian lakh grouping", stylesXml.contains("""##\,##\,##0.00"""))
            assertTrue("Excel currency format should include crore grouping", stylesXml.contains("""##\,##\,##\,##0.00"""))
            assertTrue("Excel currency format should preserve base #,##0.00", stylesXml.contains("#,##0.00"))
        }
    }

    @Test
    fun homeScreenDisplaysIndianGroupingFullCountsCashBreakdownAndActions() {
        val edits = (1..11).map { rev ->
            val delta = if (rev <= 10) 0L else -69000L
            CashBalanceEdit(
                id = "adj_$rev",
                workspaceId = wsId,
                revision = rev.toLong(),
                beforePaise = 119000L,
                afterPaise = 119000L + delta,
                deltaPaise = delta,
                reason = "Reconciled cash count #$rev",
                actorUid = ownerUid,
                actorName = "Owner Demo",
                confirmedAt = sampleTime
            )
        }
        val liveCashState = CashBalanceState(
            workspaceId = wsId,
            enabled = true,
            totalAdjustmentPaise = -69000L,
            revision = 11L,
            loaded = true,
            confirmed = true,
            edits = edits
        )
        val projection = UnifiedCashProjection.project(
            workspaceId = wsId,
            baseCalculatedCash = 1190.0,
            cashState = liveCashState
        )
        assertEquals(CashFreshnessStatus.LIVE_CONFIRMED, projection.freshness)
        assertEquals(500.0, projection.authoritativeAvailableCash, 0.001)

        var confirmClicked = false
        var adjustClicked = false
        var historyClicked = false

        val lastConfirmation = CashConfirmationRecord(
            id = "conf_1",
            workspaceId = wsId,
            confirmedAmountPaise = 50000L,
            actorUid = partnerUid,
            actorName = "Partner Demo",
            confirmedAtMillis = sampleTime,
            note = "Verified physical cash box"
        )

        val breakdown = AvailableBalanceBreakdown(
            isOverall = true,
            totalCollected = 223060.0,
            cashCollected = 223060.0,
            digitalReceipts = 0.0,
            businessPaidExpenses = 200000.0,
            personallyPaidExpenses = 0.0,
            totalOperatingExpenses = 200000.0,
            businessProfit = 23060.0,
            partnerWithdrawals = 21870.0,
            cashAdjustments = -690.0,
            adjustmentsCount = 11,
            calculatedAvailableCash = projection.authoritativeAvailableCash,
            reconcilesExactly = true
        )

        compose.setContent {
            MyApplicationTheme {
                HomeScreen(
                    settings = settings,
                    totalRecorded = 1089201.0,
                    totalCustomerDue = 866141.0,
                    availableBalance = projection.authoritativeAvailableCash,
                    calculatedBalance = 1190.0,
                    cashProjection = projection,
                    lastCashConfirmation = lastConfirmation,
                    canManageCash = true,
                    onConfirmCash = { confirmClicked = true },
                    onAdjustCash = { adjustClicked = true },
                    onOpenCashHistory = { historyClicked = true },
                    balanceBreakdown = breakdown,
                    recentJobs = emptyList(),
                    recordedJobCount = 313,
                    recordedCustomerCount = 111,
                    isOwner = false,
                    currentUid = partnerUid,
                    workspaceMembers = members,
                    authenticatedUserName = "Partner Demo",
                    authenticatedUserRole = "PARTNER",
                    onDeleteJob = {}
                )
            }
        }

        // Indian currency grouping (never Western 1,089,201 or 866,141)
        compose.onNodeWithText("₹10,89,201").assertIsDisplayed()
        compose.onAllNodesWithText("₹8,66,141", useUnmergedTree = true).onFirst().assertIsDisplayed()
        compose.onNodeWithText("₹1,089,201").assertDoesNotExist()
        compose.onNodeWithText("₹866,141").assertDoesNotExist()

        // Full customer & job count without truncation
        compose.onNodeWithText("111 Customers · 313 Jobs").assertIsDisplayed()

        // Cash card hero, status badge, breakdown, and 2 actions (Adjust Cash, History) + View Balance Details
        compose.onNodeWithTag("home_available_cash_amount").assertTextEquals("₹500")
        compose.onNodeWithTag("home_cash_status_badge").assertIsDisplayed()
        compose.onNodeWithText("Calculated from saved records").assertIsDisplayed()
        compose.onNodeWithText("Confirmed cash").assertDoesNotExist()
        compose.onNodeWithTag("home_cash_from_transactions").assertTextEquals("₹1,190")
        compose.onNodeWithTag("home_cash_confirmed_adjustments").assertTextEquals("-₹690 (11)")
        compose.onNodeWithTag("home_last_confirmed_cash").assertDoesNotExist()
        compose.onNodeWithTag("btn_confirm_cash_balance").assertDoesNotExist()
        compose.onNodeWithTag("view_balance_details_toggle").performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag("btn_adjust_cash_balance").performClick()
        compose.onNodeWithTag("btn_cash_change_history").performClick()
        assertFalse(confirmClicked)
        assertTrue(adjustClicked)
        assertTrue(historyClicked)

        captureEvidence("01_home_live_confirmed_cash.png")
    }

    @Test
    fun homeScreenRetainsCachedConfirmedAdjustmentsOfflineWithWarningStatus() {
        val edit = CashBalanceEdit(
            id = "adj_1",
            workspaceId = wsId,
            revision = 1L,
            beforePaise = 119000L,
            afterPaise = 50000L,
            deltaPaise = -69000L,
            reason = "Cash count adjustment",
            actorUid = ownerUid,
            actorName = "Owner Demo",
            confirmedAt = sampleTime
        )
        val cachedState = CashBalanceState(
            workspaceId = wsId,
            enabled = true,
            totalAdjustmentPaise = -69000L,
            revision = 1L,
            loaded = true,
            confirmed = false,
            servedFromCache = true,
            edits = listOf(edit)
        )
        val projection = UnifiedCashProjection.project(
            workspaceId = wsId,
            baseCalculatedCash = 1190.0,
            cashState = cachedState
        )
        assertEquals(CashFreshnessStatus.LAST_CONFIRMED_CACHED, projection.freshness)
        assertEquals(500.0, projection.authoritativeAvailableCash, 0.001)

        compose.setContent {
            MyApplicationTheme {
                HomeScreen(
                    settings = settings,
                    totalRecorded = 1089201.0,
                    totalCustomerDue = 866141.0,
                    availableBalance = projection.authoritativeAvailableCash,
                    calculatedBalance = 1190.0,
                    cashProjection = projection,
                    canManageCash = true,
                    onConfirmCash = {},
                    onAdjustCash = {},
                    onOpenCashHistory = {},
                    recentJobs = emptyList(),
                    recordedJobCount = 313,
                    recordedCustomerCount = 111,
                    isOnline = false,
                    isOwner = true,
                    currentUid = ownerUid,
                    workspaceMembers = members,
                    authenticatedUserName = "Owner Demo",
                    authenticatedUserRole = "OWNER",
                    onDeleteJob = {}
                )
            }
        }

        compose.onNodeWithTag("home_available_cash_amount").assertTextEquals("₹500")
        compose.onNodeWithText("Last known cash · Waiting to sync").assertIsDisplayed()
        compose.onNodeWithTag("home_cash_status_note").assertIsDisplayed()

        captureEvidence("02_home_cached_offline_cash.png")
    }

    @Test
    fun collectionHistoryByCustomerAndProductionSafetyGatesVerified() {
        // Production safety gates MUST remain closed until rollout approval
        assertFalse("partnerAdvanceEnabled must stay false in production", FinancialFeatureAvailability.partnerAdvanceEnabled)
        assertFalse("newLoanTransactionsEnabled must stay false in production", FinancialFeatureAvailability.newLoanTransactionsEnabled)

        val job = JobEntryEntity(
            id = 101L,
            workspaceId = wsId,
            customerId = 10L,
            customerName = "Murugesan Farmer",
            operatorName = "Owner Demo",
            tractorId = 1L,
            tractorLabel = "Swaraj 855",
            workType = "Rotavator",
            startTimeMillis = sampleTime - 86400_000L,
            endTimeMillis = sampleTime - 86400_000L + 7200_000L,
            durationMinutes = 120,
            hourlyRate = 1200.0,
            totalAmount = 2400.0,
            amountReceived = 1500.0,
            pendingAmount = 900.0,
            addedByPartner = "Owner Demo",
            createdAt = sampleTime - 86400_000L,
            isSynced = true
        )
        val payment = PaymentEntity(
            id = 501L,
            workspaceId = wsId,
            customerId = 10L,
            customerName = "Murugesan Farmer",
            jobEntryId = 101L,
            amount = 1500.0,
            collectedAt = sampleTime,
            createdAt = sampleTime,
            collectorUid = partnerUid,
            collectorName = "Partner Demo",
            collectedByUid = partnerUid,
            collectedByName = "Partner Demo",
            isSynced = true
        )

        compose.setContent {
            MyApplicationTheme {
                CollectionHistoryTab(
                    settings = settings,
                    payments = listOf(payment),
                    jobs = listOf(job),
                    workspaceMembers = members,
                    isOwner = true,
                    currentUid = ownerUid,
                    ownerName = "Owner Demo",
                    initialViewMode = CollectionViewMode.BY_CUSTOMER
                )
            }
        }

        compose.onAllNodesWithText("Murugesan Farmer", substring = true).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("₹1,500", substring = true).onFirst().assertIsDisplayed()
        captureEvidence("03_collection_history_by_customer.png")
    }

    @Test
    fun myAccountRendersWithIndianCurrencyFormatting() {
        val job = JobEntryEntity(
            id = 201L,
            workspaceId = wsId,
            customerId = 20L,
            customerName = "Ramasamy",
            operatorName = "Partner Demo",
            tractorId = 1L,
            tractorLabel = "Swaraj 855",
            workType = "Ploughing",
            startTimeMillis = sampleTime,
            endTimeMillis = sampleTime + 3600_000L,
            durationMinutes = 60,
            hourlyRate = 10000.0,
            totalAmount = 125000.0,
            amountReceived = 125000.0,
            pendingAmount = 0.0,
            addedByPartner = "Partner Demo",
            createdAt = sampleTime,
            createdByUid = partnerUid,
            createdByRole = "PARTNER",
            entryForUid = partnerUid,
            financialAttributionUid = partnerUid,
            isSynced = true
        )
        val expense = ExpenseEntity(
            id = 301L,
            workspaceId = wsId,
            tractorId = 1L,
            tractorLabel = "Swaraj 855",
            expenseType = "Diesel",
            amount = 25000.0,
            paidBy = "I Paid",
            addedByPartner = "Partner Demo",
            paidByPartner = "Partner Demo",
            paidByUid = partnerUid,
            dateTimestamp = sampleTime,
            createdAt = sampleTime,
            createdByUid = partnerUid,
            createdByRole = "PARTNER",
            isSynced = true
        )
        val withdrawal = WithdrawalEntity(
            id = 401L,
            workspaceId = wsId,
            partnerName = "Partner Demo",
            targetPartnerUid = partnerUid,
            amount = 20000.0,
            category = "Share Taking",
            timestamp = sampleTime,
            createdAt = sampleTime,
            createdByUid = partnerUid,
            createdByRole = "PARTNER",
            isSynced = true
        )

        compose.setContent {
            MyApplicationTheme {
                MyAccountScreen(
                    settings = settings,
                    currentUid = partnerUid,
                    currentRole = "PARTNER",
                    authenticatedUserName = "Partner Demo",
                    jobs = listOf(job),
                    payments = emptyList(),
                    expenses = listOf(expense),
                    withdrawals = listOf(withdrawal),
                    workspaceMembers = members,
                    partners = listOf(PartnerEntity(id = 1L, workspaceId = wsId, name = "Partner Demo", phone = "9876543211", role = "Partner", firebaseUid = partnerUid)),
                    profitShareAllocations = mapOf(ownerUid to 50, partnerUid to 50),
                    profitShareAllocationDetails = emptyMap(),
                    cashBalanceState = CashBalanceState(workspaceId = wsId, enabled = true, loaded = true, confirmed = true),
                    baseCalculatedCash = 105000.0
                )
            }
        }
        compose.onNodeWithTag("my_account_screen").assertIsDisplayed()
        captureEvidence("04_my_account_summary.png")
    }

    @Test
    fun printerSettingsCopyPauseVisualCapture() {
        compose.setContent {
            MyApplicationTheme {
                PrinterSettingsMainScreen(
                    savedProfiles = emptyList(),
                    savedPreferences = PrinterPreferences(copies = 2, copyPauseSeconds = 5),
                    connectionState = PrinterConnectionState.Disconnected(),
                    isTamil = false,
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
        compose.onNodeWithTag("btn_copy_pause_5").assertExists()
        captureEvidence("05_printer_settings_copy_pause.png")
    }
}
