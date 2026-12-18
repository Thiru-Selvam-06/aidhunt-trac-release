package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.CustomerEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.WorkspaceMember
import com.example.data.reporting.ReportingProjectionEngine
import com.example.data.reporting.ReportingSnapshotInput
import com.example.excel.ExcelGeneratorHelper
import com.example.pdf.PdfGeneratorHelper
import com.example.pdf.PdfReportBuilders
import com.example.pdf.PdfSectionBlock
import com.example.printing.BalanceScope
import com.example.printing.BluetoothPrinterManager
import com.example.printing.CollectionReceiptBuilder
import com.example.printing.CompatibilityStatus
import com.example.printing.PaperWidthMm
import com.example.printing.PrintAttemptStore
import com.example.printing.PrintJobCoordinator
import com.example.printing.PrintJobState
import com.example.printing.PrintTransmissionOutcome
import com.example.printing.PrinterErrorReason
import com.example.printing.PrinterPreferences
import com.example.printing.PrinterPreferencesRepository
import com.example.printing.PrinterProtocol
import com.example.printing.PrinterTransport
import com.example.printing.ReceiptContentPreferences
import com.example.printing.ReceiptCopyMode
import com.example.printing.ReceiptDataBuilder
import com.example.printing.ReceiptFormatters
import com.example.printing.ThermalPrinterProfile
import com.example.printing.UnicodeRasterRenderer
import com.example.printing.WorkBillReceiptBuilder
import com.example.ui.util.CashAdjustmentStructuredReason
import com.example.ui.components.ConfirmCashBalanceDialog
import com.example.ui.screens.account.MyAccountProjectionEngine
import com.example.ui.screens.account.MyAccountScreen
import com.example.ui.screens.printer.PrinterSettingsRoot
import com.example.ui.screens.report.CollectionHistoryTab
import com.example.ui.screens.report.CollectionViewMode
import com.example.ui.screens.report.WithdrawalTab
import com.example.ui.screens.report.collectionCustomerHistory
import com.example.ui.screens.report.formatTruthfulCollectionDate
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.util.AdvanceCashRepaymentResult
import com.example.ui.util.AdvanceProfitRecoveryResult
import com.example.ui.util.CashFreshnessStatus
import com.example.ui.util.FinancialFeatureAvailability
import com.example.ui.util.PartnerAccountEngine
import com.example.ui.util.PartnerAdvancePlanResult
import com.example.ui.util.PartnerAdvanceSettlementEntry
import com.example.ui.util.PartnerShareDisplayMode
import com.example.printing.ReceiptReferenceFormatter
import com.example.ui.util.UnifiedCashProjection
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.ZipFile

/**
 * Phase 10 Master Verification & Visual Evidence Suite covering Phases 1–9.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi", application = LedgerUiTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MasterFinancialAndAccountUpgradeTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private val originalTz: TimeZone = TimeZone.getDefault()

    private val wsId = "ws_master_upgrade_synth"
    private val muniyappanUid = "uid_muniyappan_synth"
    private val kumarUid = "uid_kumar_synth"
    private val sriramUid = "uid_sriram_synth"
    private val operatorUid = "uid_ravi_operator_synth"

    private val evidenceDir: File
        get() = File("build/outputs/master-upgrade-evidence").apply { mkdirs() }

    private fun istMillis(year: Int, monthZeroBased: Int, day: Int, hour: Int = 0, minute: Int = 0): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"))
        cal.clear()
        cal.set(year, monthZeroBased, day, hour, minute, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private val settingsEn = AppSettingsEntity(
        workspaceId = wsId,
        businessName = "PMS",
        ownerName = "Muniyappan",
        businessPhone = "9876543210",
        businessAddress = "Salem, TN",
        language = "EN",
        currency = "₹",
        defaultHourlyRate = 1100.0
    )
    private val settingsTa = settingsEn.copy(language = "TA")

    private val members = listOf(
        WorkspaceMember(uid = muniyappanUid, workspaceId = wsId, role = "OWNER", status = "ACTIVE", displayName = "Muniyappan"),
        WorkspaceMember(uid = kumarUid, workspaceId = wsId, role = "PARTNER", status = "ACTIVE", displayName = "Kumar"),
        WorkspaceMember(uid = sriramUid, workspaceId = wsId, role = "PARTNER", status = "ACTIVE", displayName = "Sriram"),
        WorkspaceMember(uid = operatorUid, workspaceId = wsId, role = "OPERATOR", status = "ACTIVE", displayName = "Ravi Operator")
    )

    private val partners = listOf(
        PartnerEntity(id = 1L, workspaceId = wsId, name = "Muniyappan", phone = "9876543210", firebaseUid = muniyappanUid),
        PartnerEntity(id = 2L, workspaceId = wsId, name = "Kumar", phone = "9876543211", firebaseUid = kumarUid),
        PartnerEntity(id = 3L, workspaceId = wsId, name = "Sriram", phone = "9876543212", firebaseUid = sriramUid)
    )

    private val customers = listOf(
        CustomerEntity(
            id = 101L, workspaceId = wsId, name = "Karthik", phone = "9000011111", location = "Attur",
            totalBilled = 18000.0, totalPaid = 18000.0, balanceDue = 0.0
        ),
        CustomerEntity(
            id = 102L, workspaceId = wsId, name = "Karthik", phone = "9000022222", location = "Rasipuram",
            totalBilled = 15000.0, totalPaid = 10290.0, balanceDue = 4710.0
        ),
        CustomerEntity(
            id = 103L, workspaceId = wsId, name = "Senthil Murugan", phone = "9000033333", location = "Namakkal",
            totalBilled = 4000.0, totalPaid = 2000.0, balanceDue = 2000.0
        )
    )

    private val jobs = listOf(
        JobEntryEntity(
            id = 201L, workspaceId = wsId, customerId = 101L, customerName = "Karthik",
            customerPhone = "9000011111", operatorName = "Muniyappan",
            tractorId = 1L, tractorLabel = "Swaraj 855", workType = "Rotavator",
            startTimeMillis = istMillis(2026, Calendar.DECEMBER, 2, 9, 30),
            endTimeMillis = istMillis(2026, Calendar.DECEMBER, 2, 11, 30),
            durationMinutes = 120, hourlyRate = 1100.0, totalAmount = 18000.0,
            amountReceived = 18000.0, pendingAmount = 0.0, addedByPartner = "Muniyappan",
            createdAt = istMillis(2026, Calendar.DECEMBER, 2, 11, 30),
            createdByUid = muniyappanUid, createdByRole = "OWNER",
            entryForUid = muniyappanUid, financialAttributionUid = muniyappanUid
        ),
        JobEntryEntity(
            id = 202L, workspaceId = wsId, customerId = 102L, customerName = "Karthik",
            customerPhone = "9000022222", operatorName = "Muniyappan",
            tractorId = 1L, tractorLabel = "Swaraj 855", workType = "Cultivator",
            startTimeMillis = istMillis(2026, Calendar.DECEMBER, 5, 14, 0),
            endTimeMillis = istMillis(2026, Calendar.DECEMBER, 5, 15, 30),
            durationMinutes = 90, hourlyRate = 1100.0, totalAmount = 15000.0,
            amountReceived = 10290.0, pendingAmount = 4710.0, addedByPartner = "Ravi Operator",
            createdAt = istMillis(2026, Calendar.DECEMBER, 5, 15, 30),
            createdByUid = operatorUid, createdByRole = "OPERATOR",
            entryForUid = muniyappanUid, financialAttributionUid = muniyappanUid
        ),
        JobEntryEntity(
            id = 203L, workspaceId = wsId, customerId = 103L, customerName = "Senthil Murugan",
            customerPhone = "9000033333", operatorName = "Ravi Operator",
            tractorId = 2L, tractorLabel = "Mahindra 575", workType = "Ploughing",
            startTimeMillis = istMillis(2026, Calendar.DECEMBER, 10, 10, 15),
            endTimeMillis = istMillis(2026, Calendar.DECEMBER, 10, 11, 15),
            durationMinutes = 60, hourlyRate = 1100.0, totalAmount = 4000.0,
            amountReceived = 2000.0, pendingAmount = 2000.0, addedByPartner = "Ravi Operator",
            createdAt = istMillis(2026, Calendar.DECEMBER, 10, 11, 15),
            createdByUid = operatorUid, createdByRole = "OPERATOR",
            entryForUid = operatorUid, financialAttributionUid = kumarUid
        )
    )

    // Total collected = 18000 + 10290 + 2000 = 30,290.0
    private val payments = listOf(
        PaymentEntity(
            id = 301L, workspaceId = wsId, jobEntryId = 201L, customerId = 101L, customerName = "Karthik",
            amount = 10000.0, paymentMethod = "Cash",
            collectedAt = istMillis(2026, Calendar.DECEMBER, 3, 0, 0),
            createdAt = istMillis(2026, Calendar.DECEMBER, 3, 18, 45),
            collectorUid = muniyappanUid, collectorName = "Muniyappan", collectorRole = "OWNER",
            collectedByUid = muniyappanUid, collectedByName = "Muniyappan", collectedByRole = "OWNER",
            notes = "Part payment 1", status = "ACTIVE"
        ),
        PaymentEntity(
            id = 302L, workspaceId = wsId, jobEntryId = 201L, customerId = 101L, customerName = "Karthik",
            amount = 8000.0, paymentMethod = "Cash",
            collectedAt = istMillis(2026, Calendar.DECEMBER, 8, 16, 20),
            createdAt = istMillis(2026, Calendar.DECEMBER, 8, 16, 20),
            collectorUid = kumarUid, collectorName = "Kumar", collectorRole = "PARTNER",
            collectedByUid = kumarUid, collectedByName = "Kumar", collectedByRole = "PARTNER",
            notes = "Final settlement", status = "ACTIVE"
        ),
        PaymentEntity(
            id = 303L, workspaceId = wsId, jobEntryId = 202L, customerId = 102L, customerName = "Karthik",
            amount = 10290.0, paymentMethod = "Cash",
            collectedAt = istMillis(2026, Calendar.DECEMBER, 9, 11, 10),
            createdAt = istMillis(2026, Calendar.DECEMBER, 9, 11, 10),
            collectorUid = muniyappanUid, collectorName = "Muniyappan", collectorRole = "OWNER",
            collectedByUid = muniyappanUid, collectedByName = "Muniyappan", collectedByRole = "OWNER",
            notes = "Field cash collection", status = "ACTIVE"
        ),
        PaymentEntity(
            id = 304L, workspaceId = wsId, jobEntryId = 203L, customerId = 103L, customerName = "Senthil Murugan",
            amount = 2000.0, paymentMethod = "Cash",
            collectedAt = istMillis(2026, Calendar.DECEMBER, 11, 17, 5),
            createdAt = istMillis(2026, Calendar.DECEMBER, 11, 17, 5),
            collectorUid = operatorUid, collectorName = "Ravi Operator", collectorRole = "OPERATOR",
            collectedByUid = operatorUid, collectedByName = "Ravi Operator", collectedByRole = "OPERATOR",
            notes = "Operator field receipt", status = "ACTIVE"
        )
    )

    // Total operating expenses = 3,000.0 (2,000 Business Paid + 1,000 I Paid by Muniyappan)
    // Distributable profit = 30,290 - 3,000 = 27,290.0
    // Equal 3-way split = 9,096.67 + 9,096.67 + 9,096.66 = 27,290.00
    private val expenses = listOf(
        ExpenseEntity(
            id = 401L, workspaceId = wsId, tractorId = 1L, tractorLabel = "Swaraj 855",
            expenseType = "Diesel", amount = 2000.0, paidBy = "Business Paid",
            addedByPartner = "Muniyappan", paidByPartner = "Muniyappan", paidByUid = muniyappanUid,
            dateTimestamp = istMillis(2026, Calendar.DECEMBER, 4, 10, 0),
            createdAt = istMillis(2026, Calendar.DECEMBER, 4, 10, 0),
            createdByUid = muniyappanUid, createdByRole = "OWNER",
            description = "Fuel refill"
        ),
        ExpenseEntity(
            id = 402L, workspaceId = wsId, tractorId = 1L, tractorLabel = "Swaraj 855",
            expenseType = "Spare Parts", amount = 1000.0, paidBy = "I Paid",
            addedByPartner = "Muniyappan", paidByPartner = "Muniyappan", paidByUid = muniyappanUid,
            dateTimestamp = istMillis(2026, Calendar.DECEMBER, 6, 12, 30),
            createdAt = istMillis(2026, Calendar.DECEMBER, 6, 12, 30),
            createdByUid = muniyappanUid, createdByRole = "OWNER",
            description = "Rotavator blades paid personally"
        )
    )

    // Base calculated cash = 30,290 - 2,000 (Biz expense) - 27,100 (Withdrawals) = ₹1,190.00
    // Confirmed adjustment = -₹690.00 -> Authoritative cash = ₹500.00!
    private val withdrawals = listOf(
        WithdrawalEntity(
            id = 501L, workspaceId = wsId, partnerName = "Sriram", targetPartnerUid = sriramUid,
            amount = 24000.0, category = "Share Taking",
            timestamp = istMillis(2026, Calendar.DECEMBER, 7, 15, 0),
            createdAt = istMillis(2026, Calendar.DECEMBER, 7, 15, 0),
            createdByUid = muniyappanUid, createdByRole = "OWNER",
            note = "Historical payout"
        ),
        WithdrawalEntity(
            id = 502L, workspaceId = wsId, partnerName = "Muniyappan", targetPartnerUid = muniyappanUid,
            amount = 3100.0, category = "Share Taking",
            timestamp = istMillis(2026, Calendar.DECEMBER, 10, 18, 0),
            createdAt = istMillis(2026, Calendar.DECEMBER, 10, 18, 0),
            createdByUid = muniyappanUid, createdByRole = "OWNER",
            note = "Share withdrawal"
        )
    )

    private val minus690Edit = CashBalanceEdit(
        id = "edit_rev_1",
        workspaceId = wsId,
        revision = 1L,
        beforePaise = 119000L,
        afterPaise = 50000L,
        deltaPaise = -69000L,
        reason = "Physical cash count difference",
        actorUid = muniyappanUid,
        actorName = "Muniyappan",
        confirmedAt = istMillis(2026, Calendar.DECEMBER, 12, 19, 0)
    )

    private val liveConfirmedCashState = CashBalanceState(
        workspaceId = wsId,
        enabled = true,
        loaded = true,
        confirmed = true,
        servedFromCache = false,
        edits = listOf(minus690Edit)
    )

    private val cachedMinus690CashState = CashBalanceState(
        workspaceId = wsId,
        enabled = true,
        loaded = true,
        confirmed = false,
        servedFromCache = true,
        edits = listOf(minus690Edit)
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        configureSession(muniyappanUid, "OWNER")
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalTz)
        PdfGeneratorHelper.testActorUidOverride = null
        ExcelGeneratorHelper.testActorUidOverride = null
    }

    private fun configureSession(actorUid: String, role: String, status: String = "ACTIVE") {
        PdfGeneratorHelper.testActorUidOverride = actorUid
        ExcelGeneratorHelper.testActorUidOverride = actorUid
        val prefs = context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE)
        val arr = JSONArray().apply {
            put(JSONObject().apply {
                put("uid", actorUid)
                put("workspaceId", wsId)
                put("role", role)
                put("status", status)
            })
        }
        prefs.edit()
            .putString("uid", actorUid)
            .putString("workspaceId", wsId)
            .putString("members", arr.toString())
            .commit()
    }

    private fun captureScreen(
        filename: String,
        isDialogNode: Boolean = false,
        content: @Composable () -> Unit
    ) {
        compose.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.fillMaxSize().background(Color(0xFFF6F8F5))) {
                    content()
                }
            }
        }
        compose.waitForIdle()
        val outFile = File(evidenceDir, filename)
        if (isDialogNode) {
            compose.onNode(isDialog()).captureRoboImage(filePath = outFile.absolutePath)
        } else {
            compose.onRoot().captureRoboImage(filePath = outFile.absolutePath)
        }
        if (outFile.exists()) {
            assertTrue("Screenshot $filename must be non-empty", outFile.length() > 1_000L)
        }
    }

    private fun saveBitmap(bitmap: Bitmap, filename: String): File {
        val out = File(evidenceDir, filename)
        FileOutputStream(out).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        assertTrue("Bitmap $filename must be saved", out.exists() && out.length() > 500L)
        return out
    }

    // =========================================================================
    // PHASE 1: Cash Balance Unity (₹1,190 - ₹690 = ₹500 on Live AND Cached!)
    // =========================================================================
    @Test
    fun phase1_cashBalanceUnity_cachedSnapshotPreservesConfirmedAdjustmentAcrossAllSurfaces() {
        val baseCash = 1190.0

        val cachedProjection = UnifiedCashProjection.project(
            workspaceId = wsId,
            baseCalculatedCash = baseCash,
            cashState = cachedMinus690CashState
        )
        assertEquals(500.0, cachedProjection.authoritativeAvailableCash, 0.01)
        assertEquals(-690.0, cachedProjection.confirmedAdjustmentsDelta, 0.01)
        assertEquals(CashFreshnessStatus.LAST_CONFIRMED_CACHED, cachedProjection.freshness)
        assertFalse("Stale cached cash must block new Partner Advances", cachedProjection.allowsNewPartnerAdvance)
        assertFalse(
            "Plain status label must avoid confusing raw Unverified jargon",
            cachedProjection.shortStatusLabel(isTamil = false).contains("Unverified", ignoreCase = true)
        )

        val liveProjection = UnifiedCashProjection.project(
            workspaceId = wsId,
            baseCalculatedCash = baseCash,
            cashState = liveConfirmedCashState
        )
        assertEquals(500.0, liveProjection.authoritativeAvailableCash, 0.01)
        assertEquals(CashFreshnessStatus.LIVE_CONFIRMED, liveProjection.freshness)
        assertTrue(liveProjection.allowsNewPartnerAdvance)

        val inputCached = ReportingSnapshotInput(
            workspaceId = wsId,
            businessName = settingsEn.businessName,
            currency = "₹",
            isTamil = false,
            jobs = jobs,
            payments = payments,
            expenses = expenses,
            withdrawals = withdrawals,
            partners = partners,
            workspaceMembers = members,
            cashBalanceState = cachedMinus690CashState
        )
        val overview = ReportingProjectionEngine.projectBusinessOverview(inputCached)
        val balanceSheet = ReportingProjectionEngine.projectBalanceSheet(inputCached)

        assertEquals(500.0, overview.availableBusinessCash, 0.01)
        assertEquals(-690.0, balanceSheet.cashReconciliation.verifiedCashAdjustments, 0.01)
        balanceSheet.cashReconciliation.closingCashBalance.verifiedAmountOrNull?.let { closingCash ->
            assertEquals(500.0, closingCash, 0.01)
        }
        assertTrue(CashAdjustmentStructuredReason.entries.size >= 5)
    }

    @Test
    fun phase1b_confirmCashBalanceDialog_visualCaptureAndSubmit() {
        var confirmedCount = 0
        captureScreen("05_confirm_cash_balance_dialog.png", isDialogNode = true) {
            ConfirmCashBalanceDialog(
                workspaceId = wsId,
                recordedCashAmount = 500.0,
                actorUid = muniyappanUid,
                actorName = "Muniyappan",
                isTamil = false,
                onConfirmMatchingCash = { confirmedCount++ },
                onSwitchToAdjustCash = {},
                onDismiss = {}
            )
        }
        compose.onNodeWithTag("btn_confirm_cash_submit").assertIsDisplayed().performClick()
        assertEquals(1, confirmedCount)
    }

    // =========================================================================
    // PHASE 2: Exact Paise Split & Signed Partner Accounts (Sriram −₹14,903.34)
    // =========================================================================
    @Test
    fun phase2_signedPartnerAccounts_exactPaiseConservationAndHistoricalExcessIsolation() {
        val summary = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = wsId,
            jobs = jobs,
            expenses = expenses,
            withdrawals = withdrawals,
            workspaceMembers = members,
            partners = partners,
            authoritativeSpendableCash = 500.0
        )

        assertTrue(summary.isEqualSplit)
        assertEquals(27290.0, summary.totalDistributableProfit, 0.01)
        assertEquals(27290.0, summary.sumOfPartnerEarnedProfit, 0.001)
        assertEquals(3, summary.accounts.size)

        val muniyappan = summary.accounts.first { it.partnerUid == muniyappanUid }
        val kumar = summary.accounts.first { it.partnerUid == kumarUid }
        val sriram = summary.accounts.first { it.partnerUid == sriramUid }

        assertEquals(27290.0, muniyappan.totalEarnedProfit + kumar.totalEarnedProfit + sriram.totalEarnedProfit, 0.001)
        assertEquals(PartnerShareDisplayMode.EQUAL_SHARE, muniyappan.shareDisplayMode)
        assertTrue(muniyappan.shareBadgeLabel(false).contains("⅓"))

        assertEquals(-14903.34, sriram.signedRemainingProfit, 0.02)
        assertEquals(0.0, sriram.withdrawableProfit, 0.001)
        assertTrue(sriram.hasHistoricalExcess)
        assertEquals(14903.34, sriram.historicalExcessRequiringReview, 0.02)
        assertEquals(0.0, sriram.confirmedAdvanceOutstanding, 0.001)

        assertEquals(1000.0, muniyappan.personalExpensesPaid, 0.01)
        assertEquals(1000.0, muniyappan.reimbursementRemaining, 0.01)
        assertTrue(muniyappan.availableFromOwnEntitlement > 500.0)
        assertEquals(500.0, muniyappan.availableToTakeFromSharedCashNow, 0.01)
        assertTrue(muniyappan.sharedCashShortage > 0.0)
    }

    // =========================================================================
    // PHASES 3 & 4: Partner Advance Auto-Split, Cash Ceiling, Repayment & Recovery
    // =========================================================================
    @Test
    fun phases3And4_partnerAdvanceEngine_repaymentAndIdempotentRecoveryAndSchemaGate() {
        assertFalse(FinancialFeatureAvailability.partnerAdvanceEnabled)
        assertFalse(FinancialFeatureAvailability.newLoanTransactionsEnabled)

        val liveCash = UnifiedCashProjection.project(
            workspaceId = wsId,
            baseCalculatedCash = 10000.0,
            cashState = CashBalanceState(workspaceId = wsId, enabled = true, loaded = true, confirmed = true)
        )
        val staleCash = UnifiedCashProjection.project(
            workspaceId = wsId,
            baseCalculatedCash = 10000.0,
            cashState = cachedMinus690CashState
        )

        val summary = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = wsId,
            jobs = jobs,
            expenses = expenses,
            withdrawals = withdrawals,
            workspaceMembers = members,
            partners = partners,
            authoritativeSpendableCash = 10000.0
        )
        val muniyappan = summary.accounts.first { it.partnerUid == muniyappanUid }
        val kumarBefore = summary.accounts.first { it.partnerUid == kumarUid }

        val lowCash = UnifiedCashProjection.project(
            workspaceId = wsId,
            baseCalculatedCash = 500.0,
            cashState = CashBalanceState(workspaceId = wsId, enabled = true, loaded = true, confirmed = true)
        )
        val blockedLowCash = PartnerAccountEngine.calculateAdvanceWithdrawalPlan(
            account = muniyappan,
            requestedAmount = 800.0,
            cashProjection = lowCash
        )
        assertTrue(blockedLowCash is PartnerAdvancePlanResult.Blocked)
        assertEquals("INSUFFICIENT_BUSINESS_CASH", (blockedLowCash as PartnerAdvancePlanResult.Blocked).reasonCode)
        assertEquals("Only ₹500 cash is currently available.", blockedLowCash.messageEn)

        val plan = PartnerAccountEngine.calculateAdvanceWithdrawalPlan(
            account = muniyappan,
            requestedAmount = 8000.0,
            cashProjection = liveCash
        )
        assertTrue(plan is PartnerAdvancePlanResult.Allowed)
        val allowed = plan as PartnerAdvancePlanResult.Allowed
        assertEquals(muniyappan.withdrawableProfit, allowed.normalProfitPortion, 0.01)
        assertEquals(8000.0 - muniyappan.withdrawableProfit, allowed.additionalAdvancePortion, 0.01)
        assertTrue(allowed.requiresAdvanceRecord)
        assertEquals(2000.0, allowed.spendableCashAfter, 0.01)

        val blockedStale = PartnerAccountEngine.calculateAdvanceWithdrawalPlan(
            account = muniyappan,
            requestedAmount = 8000.0,
            cashProjection = staleCash
        )
        assertTrue(blockedStale is PartnerAdvancePlanResult.Blocked)
        assertEquals("STALE_OR_UNCONFIRMED_CASH", (blockedStale as PartnerAdvancePlanResult.Blocked).reasonCode)

        val afterAdvanceWithdrawals = withdrawals + WithdrawalEntity(
            id = 599L, workspaceId = wsId, partnerName = "Muniyappan", targetPartnerUid = muniyappanUid,
            amount = allowed.additionalAdvancePortion, category = "Partner Advance",
            timestamp = istMillis(2026, Calendar.DECEMBER, 13, 10, 0),
            createdAt = istMillis(2026, Calendar.DECEMBER, 13, 10, 0)
        )
        val summaryAfterAdvance = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = wsId,
            jobs = jobs,
            expenses = expenses,
            withdrawals = afterAdvanceWithdrawals,
            workspaceMembers = members,
            partners = partners,
            authoritativeSpendableCash = 2000.0
        )
        val kumarAfter = summaryAfterAdvance.accounts.first { it.partnerUid == kumarUid }
        assertEquals(kumarBefore.totalEarnedProfit, kumarAfter.totalEarnedProfit, 0.001)

        val muniWithAdvance = summaryAfterAdvance.accounts.first { it.partnerUid == muniyappanUid }
        assertEquals(allowed.additionalAdvancePortion, muniWithAdvance.confirmedAdvanceOutstanding, 0.01)

        val overRepay = PartnerAccountEngine.calculateCashRepaymentPlan(muniWithAdvance, muniWithAdvance.confirmedAdvanceOutstanding + 500.0)
        assertTrue(overRepay is AdvanceCashRepaymentResult.Blocked)
        assertEquals("OVER_REPAYMENT", (overRepay as AdvanceCashRepaymentResult.Blocked).reasonCode)

        val validRepay = PartnerAccountEngine.calculateCashRepaymentPlan(muniWithAdvance, 1000.0)
        assertTrue(validRepay is AdvanceCashRepaymentResult.Allowed)
        val repayAllowed = validRepay as AdvanceCashRepaymentResult.Allowed
        assertEquals(1000.0, repayAllowed.businessCashIncrease, 0.01)
        assertEquals(0.0, repayAllowed.revenueImpact, 0.001)
        assertEquals(0.0, repayAllowed.profitImpact, 0.001)

        val key = "recovery_2026_12_muni"
        val recovery1 = PartnerAccountEngine.calculateProfitRecoveryPlan(
            account = muniWithAdvance,
            availableNewProfit = 1500.0,
            recoveryKey = key,
            alreadyAppliedRecoveryKeys = emptySet()
        )
        assertTrue(recovery1 is AdvanceProfitRecoveryResult.Applied)
        val applied = recovery1 as AdvanceProfitRecoveryResult.Applied
        assertEquals(0.0, applied.businessCashChange, 0.001)
        assertEquals(1500.0, applied.recoveredAmount, 0.01)

        val recoveryReplay = PartnerAccountEngine.calculateProfitRecoveryPlan(
            account = muniWithAdvance,
            availableNewProfit = 1500.0,
            recoveryKey = key,
            alreadyAppliedRecoveryKeys = setOf(key)
        )
        assertTrue(recoveryReplay is AdvanceProfitRecoveryResult.NoOp)
        assertEquals("ALREADY_APPLIED", (recoveryReplay as AdvanceProfitRecoveryResult.NoOp).reasonCode)

        val summaryWithSettlement = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = wsId,
            jobs = jobs,
            expenses = expenses,
            withdrawals = afterAdvanceWithdrawals,
            workspaceMembers = members,
            partners = partners,
            authoritativeSpendableCash = 3000.0,
            advanceSettlements = listOf(
                PartnerAdvanceSettlementEntry(
                    id = "s1", workspaceId = wsId, partnerUid = muniyappanUid,
                    amount = 1000.0, isProfitRecovery = false, timestampMillis = istMillis(2026, Calendar.DECEMBER, 14, 9, 0)
                )
            )
        )
        val muniAfterReturn = summaryWithSettlement.accounts.first { it.partnerUid == muniyappanUid }
        assertEquals(allowed.additionalAdvancePortion - 1000.0, muniAfterReturn.confirmedAdvanceOutstanding, 0.02)
    }

    // =========================================================================
    // PHASE 5: Individual "My Account" (EN/TA Partner + Operator Privacy)
    // =========================================================================
    @Test
    fun phase5a_myAccount_partnerProjectionAndEnglishVisualCapture() {
        val muniSnapshot = MyAccountProjectionEngine.project(
            workspaceId = wsId,
            businessName = settingsEn.businessName,
            currency = "₹",
            currentUid = muniyappanUid,
            currentRole = "OWNER",
            authenticatedUserName = "Muniyappan",
            jobs = jobs,
            payments = payments,
            expenses = expenses,
            withdrawals = withdrawals,
            workspaceMembers = members,
            partners = partners,
            cashBalanceState = cachedMinus690CashState,
            baseCalculatedCash = 1190.0
        )
        assertTrue(muniSnapshot.isAuthorizedPartner)
        assertNotNull(muniSnapshot.signedAccount)
        assertNotNull(muniSnapshot.cashProjection)
        assertEquals(500.0, muniSnapshot.cashProjection!!.authoritativeAvailableCash, 0.01)
        assertEquals(1, muniSnapshot.workSummary.entriesCreatedByMe.size)
        assertEquals(2, muniSnapshot.workSummary.entriesForMeAsOperator.size)
        assertEquals("Entry By + Entry For must deduplicate by job.id", 2, muniSnapshot.workSummary.uniqueJobs.size)
        assertEquals(2, muniSnapshot.collectionsSummary.paymentsCollectedByMe.size)
        assertEquals(1000.0, muniSnapshot.expensesSummary.totalPersonallyPaid, 0.01)
        assertEquals(2000.0, muniSnapshot.expensesSummary.totalBusinessPaid, 0.01)

        captureScreen("01_my_account_partner_en.png") {
            MyAccountScreen(
                settings = settingsEn,
                currentUid = muniyappanUid,
                currentRole = "OWNER",
                authenticatedUserName = "Muniyappan",
                jobs = jobs,
                payments = payments,
                expenses = expenses,
                withdrawals = withdrawals,
                workspaceMembers = members,
                partners = partners,
                profitShareAllocations = emptyMap(),
                profitShareAllocationDetails = emptyMap(),
                cashBalanceState = cachedMinus690CashState,
                baseCalculatedCash = 1190.0
            )
        }
        compose.onNodeWithTag("my_account_header_card").assertIsDisplayed()
    }

    @Test
    fun phase5b_myAccount_partnerTamilVisualCapture() {
        captureScreen("02_my_account_partner_ta.png") {
            MyAccountScreen(
                settings = settingsTa,
                currentUid = muniyappanUid,
                currentRole = "OWNER",
                authenticatedUserName = "Muniyappan",
                jobs = jobs,
                payments = payments,
                expenses = expenses,
                withdrawals = withdrawals,
                workspaceMembers = members,
                partners = partners,
                profitShareAllocations = emptyMap(),
                profitShareAllocationDetails = emptyMap(),
                cashBalanceState = cachedMinus690CashState,
                baseCalculatedCash = 1190.0
            )
        }
        compose.onNodeWithTag("my_account_header_card").assertIsDisplayed()
    }

    @Test
    fun phase5c_myAccount_operatorPrivacyVisualCapture() {
        val operatorSnapshot = MyAccountProjectionEngine.project(
            workspaceId = wsId,
            businessName = settingsEn.businessName,
            currency = "₹",
            currentUid = operatorUid,
            currentRole = "OPERATOR",
            authenticatedUserName = "Ravi Operator",
            jobs = jobs,
            payments = payments,
            expenses = expenses,
            withdrawals = withdrawals,
            workspaceMembers = members,
            partners = partners,
            cashBalanceState = liveConfirmedCashState,
            baseCalculatedCash = 1190.0
        )
        assertFalse(operatorSnapshot.isAuthorizedPartner)
        assertNull(operatorSnapshot.signedAccount)
        assertNull(operatorSnapshot.cashProjection)
        assertFalse(operatorSnapshot.canExportPartnerFinancialReports)
        assertEquals(2, operatorSnapshot.workSummary.uniqueJobs.size)
        assertEquals(1, operatorSnapshot.collectionsSummary.paymentsCollectedByMe.size)

        captureScreen("03_my_account_operator_en.png") {
            MyAccountScreen(
                settings = settingsEn,
                currentUid = operatorUid,
                currentRole = "OPERATOR",
                authenticatedUserName = "Ravi Operator",
                jobs = jobs,
                payments = payments,
                expenses = expenses,
                withdrawals = withdrawals,
                workspaceMembers = members,
                partners = partners,
                profitShareAllocations = emptyMap(),
                profitShareAllocationDetails = emptyMap(),
                cashBalanceState = liveConfirmedCashState,
                baseCalculatedCash = 1190.0
            )
        }
        compose.onNodeWithTag("my_account_header_card").assertIsDisplayed()
    }

    // =========================================================================
    // PHASE 6: Upgraded Partner Cards & Withdrawals Visual Verification
    // =========================================================================
    @Test
    fun phase6_partnerCardsAndWithdrawals_visualCapture() {
        captureScreen("04_partner_cards_withdrawals_en.png") {
            WithdrawalTab(
                settings = settingsEn,
                withdrawals = withdrawals,
                partners = partners,
                availableAmount = 500.0,
                totalWithdrawn = 27100.0,
                onAddWithdrawal = {},
                onDeleteWithdrawal = {},
                expenses = expenses,
                jobs = jobs,
                workspaceMembers = members,
                isOwner = true,
                currentUserName = "Muniyappan",
                currentUid = muniyappanUid,
                currentRole = "OWNER",
                payments = payments,
                cashBalanceState = cachedMinus690CashState
            )
        }
        compose.onAllNodesWithText("Muniyappan", substring = true).onFirst().assertIsDisplayed()
    }

    // =========================================================================
    // PHASE 7: Customer-Wise Collection History (Identity, Dedup, Truthful Dates)
    // =========================================================================
    @Test
    fun phase7_customerWiseCollectionHistory_identityGroupingAndTruthfulDatesAndVisuals() {
        val dateOnlyFormatted = formatTruthfulCollectionDate(
            collectedAtMillis = istMillis(2026, Calendar.DECEMBER, 3, 0, 0),
            createdAtMillis = istMillis(2026, Calendar.DECEMBER, 3, 18, 45)
        )
        assertEquals("03 Dec 2026", dateOnlyFormatted)
        assertFalse(dateOnlyFormatted.contains("12:00 AM"))

        val timedFormatted = formatTruthfulCollectionDate(
            collectedAtMillis = istMillis(2026, Calendar.DECEMBER, 8, 16, 20),
            createdAtMillis = istMillis(2026, Calendar.DECEMBER, 8, 16, 20)
        )
        assertTrue(timedFormatted.contains("08 Dec 2026"))
        assertTrue(timedFormatted.contains("04:20 PM"))

        val paymentsWithDuplicateSplit = payments + payments.first()
        val groups = collectionCustomerHistory(
            workspaceId = wsId,
            payments = paymentsWithDuplicateSplit,
            jobs = jobs
        )
        assertEquals(3, groups.size)

        val karthik101 = groups.first { it.customerId == 101L }
        val karthik102 = groups.first { it.customerId == 102L }
        assertEquals(18000.0, karthik101.totalCollectedAllTime, 0.01)
        assertEquals(0.0, karthik101.remainingDue, 0.01)
        assertEquals(2, karthik101.timelineOldestFirst.size)
        assertEquals(301L, karthik101.timelineOldestFirst[0].payment.id)
        assertEquals(302L, karthik101.timelineOldestFirst[1].payment.id)

        assertEquals(10290.0, karthik102.totalCollectedAllTime, 0.01)
        assertEquals(4710.0, karthik102.remainingDue, 0.01)

        captureScreen("06_collection_history_by_customer_collapsed.png") {
            CollectionHistoryTab(
                settings = settingsEn,
                payments = payments,
                jobs = jobs,
                workspaceMembers = members,
                partners = partners,
                isOwner = true,
                currentUid = muniyappanUid,
                ownerName = "Muniyappan",
                initialViewMode = CollectionViewMode.BY_CUSTOMER
            )
        }
        compose.onNodeWithTag("collection_mode_by_customer").assertIsDisplayed()

        compose.onNodeWithTag("expand_customer_card_101").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("collection_history_list").performTouchInput {
            swipeUp(startY = centerY + 320f, endY = centerY - 320f, durationMillis = 250)
        }
        compose.waitForIdle()
        val expandedOut = File(evidenceDir, "07_collection_history_by_customer_expanded.png")
        compose.onRoot().captureRoboImage(filePath = expandedOut.absolutePath)
        if (expandedOut.exists()) {
            assertTrue(expandedOut.length() > 1_000L)
        }
    }

    // =========================================================================
    // PHASE 8: Upgraded PDF & Excel Reports (+ My Account & My Activity + Security)
    // =========================================================================
    @Test
    fun phase8_upgradedPdfAndExcelReports_generationValidationAndRoleSecurity() {
        val partnerSnapEn = MyAccountProjectionEngine.project(
            workspaceId = wsId,
            businessName = settingsEn.businessName,
            currency = "₹",
            currentUid = muniyappanUid,
            currentRole = "OWNER",
            authenticatedUserName = "Muniyappan",
            jobs = jobs,
            payments = payments,
            expenses = expenses,
            withdrawals = withdrawals,
            workspaceMembers = members,
            partners = partners,
            cashBalanceState = cachedMinus690CashState,
            baseCalculatedCash = 1190.0
        )
        val operatorSnap = MyAccountProjectionEngine.project(
            workspaceId = wsId,
            businessName = settingsEn.businessName,
            currency = "₹",
            currentUid = operatorUid,
            currentRole = "OPERATOR",
            authenticatedUserName = "Ravi Operator",
            jobs = jobs,
            payments = payments,
            expenses = expenses,
            withdrawals = withdrawals,
            workspaceMembers = members,
            partners = partners,
            cashBalanceState = liveConfirmedCashState,
            baseCalculatedCash = 1190.0
        )

        configureSession(muniyappanUid, "OWNER")
        val previewPages = mutableListOf<Bitmap>()
        val myAccPdfEn = PdfGeneratorHelper.generateMyAccountStatementPdf(
            context = context,
            settings = settingsEn,
            snapshot = partnerSnapEn,
            previewBitmapsOut = previewPages
        )
        assertNotNull(myAccPdfEn)
        assertTrue(myAccPdfEn!!.length() > 2_000L)
        myAccPdfEn.copyTo(File(evidenceDir, "My_Account_Statement_Partner_EN.pdf"), overwrite = true)
        if (previewPages.isNotEmpty()) {
            saveBitmap(previewPages.first(), "08_pdf_my_account_statement_en.png")
        }

        val myAccPdfTa = PdfGeneratorHelper.generateMyAccountStatementPdf(
            context = context,
            settings = settingsTa,
            snapshot = partnerSnapEn
        )
        assertNotNull(myAccPdfTa)
        myAccPdfTa!!.copyTo(File(evidenceDir, "My_Account_Statement_Partner_TA.pdf"), overwrite = true)

        val myAccXlsxEn = ExcelGeneratorHelper.generateMyAccountStatementExcel(
            context = context,
            settings = settingsEn,
            snapshot = partnerSnapEn
        )
        assertNotNull(myAccXlsxEn)
        myAccXlsxEn!!.copyTo(File(evidenceDir, "My_Account_Statement_Partner_EN.xlsx"), overwrite = true)
        ZipFile(myAccXlsxEn).use { zip ->
            val workbookXml = zip.getInputStream(zip.getEntry("xl/workbook.xml")).bufferedReader().readText()
            assertTrue(workbookXml.contains("1. My Account Summary"))
            assertTrue(workbookXml.contains("2. My Work"))
            assertTrue(workbookXml.contains("3. My Collections"))
            assertTrue(workbookXml.contains("4. My Expenses"))
            assertTrue(workbookXml.contains("5. My Withdrawals"))
        }

        configureSession(operatorUid, "OPERATOR")
        assertNull(PdfGeneratorHelper.generateMyAccountStatementPdf(context, settingsEn, operatorSnap))
        assertNull(ExcelGeneratorHelper.generateMyAccountStatementExcel(context, settingsEn, operatorSnap))
        val opActivityPdf = PdfGeneratorHelper.generateMyActivityReportPdf(context, settingsEn, operatorSnap)
        assertNotNull(opActivityPdf)
        opActivityPdf!!.copyTo(File(evidenceDir, "My_Activity_Report_Operator_EN.pdf"), overwrite = true)

        val opActivityXlsx = ExcelGeneratorHelper.generateMyActivityReportExcel(context, settingsEn, operatorSnap)
        assertNotNull(opActivityXlsx)
        opActivityXlsx!!.copyTo(File(evidenceDir, "My_Activity_Report_Operator_EN.xlsx"), overwrite = true)
        ZipFile(opActivityXlsx).use { zip ->
            val sheet1Xml = zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")).bufferedReader().readText()
            assertFalse(sheet1Xml.contains("Profit Share Earned"))
            assertFalse(sheet1Xml.contains("Shared Business Cash"))
        }

        configureSession(muniyappanUid, "OWNER")
        val input = ReportingSnapshotInput(
            workspaceId = wsId,
            businessName = settingsEn.businessName,
            currency = "₹",
            isTamil = false,
            jobs = jobs,
            payments = payments,
            expenses = expenses,
            withdrawals = withdrawals,
            partners = partners,
            workspaceMembers = members,
            cashBalanceState = cachedMinus690CashState
        )
        val overviewSnap = ReportingProjectionEngine.projectBusinessOverview(input)
        val overviewSpec = PdfReportBuilders.buildBusinessOverviewSpec(
            overview = overviewSnap,
            settings = settingsEn
        )
        val workTable = overviewSpec.blocks.filterIsInstance<PdfSectionBlock.TableSection>()
            .first { it.sectionTitle.contains("WORK BILLED SCHEDULE", ignoreCase = true) }
        assertTrue(workTable.rows.last().isTotalsRow)

        val duesSnap = ReportingProjectionEngine.projectCustomerDues(input)
        val duesSpec = PdfReportBuilders.buildCustomerCreditDuesSpec(
            customers = customers,
            settings = settingsEn,
            duesSnapshot = duesSnap
        )
        val allDisclosureText = duesSpec.blocks
            .filterIsInstance<PdfSectionBlock.DisclosureBox>()
            .flatMap { it.lines }
            .joinToString(" ")
        assertFalse(allDisclosureText.contains("opening cash balance", ignoreCase = true))
    }

    // =========================================================================
    // PHASE 9: Thermal Printing Upgrades (Short Refs, 1 min, Pause + Per-Copy Retry, Bitmaps)
    // =========================================================================
    @Test
    fun phase9_thermalPrintingUpgrades_shortRefsCompactLayoutTimedPauseAndBitmaps() {
        val wb1 = ReceiptReferenceFormatter.workBillRef(wsId, 201L)
        val wb2 = ReceiptReferenceFormatter.workBillRef(wsId, 202L)
        val wbOtherWs = ReceiptReferenceFormatter.workBillRef("ws_other_business", 201L)
        val pr1 = ReceiptReferenceFormatter.paymentReceiptRef(wsId, 301L)
        assertTrue(wb1.startsWith("WB-"))
        assertTrue(pr1.startsWith("PR-"))
        assertNotEquals(wb1, wb2)
        assertNotEquals(wb1, wbOtherWs)
        assertEquals(wb1, ReceiptReferenceFormatter.workBillRef(wsId, 201L))

        assertEquals("1 min", ReceiptFormatters.formatDuration(1L, isTamil = false))
        assertEquals("2 mins", ReceiptFormatters.formatDuration(2L, isTamil = false))

        val prefs = ReceiptContentPreferences(
            showBusinessPhone = true,
            showBusinessAddress = true,
            showOwnerOrRecordedBy = true,
            showCustomerPhone = true,
            showFooterNote = true,
            footerNoteText = "Thank you!"
        )
        val oneMinJob = jobs.first().copy(
            id = 205L,
            durationMinutes = 1L,
            totalAmount = 18.33,
            amountReceived = 0.0,
            pendingAmount = 18.33,
            isSynced = false
        )
        val workDocEn = WorkBillReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settingsEn, prefs),
            data = ReceiptDataBuilder.fromJobEntry(oneMinJob, prefs, paymentMethod = "Cash"),
            paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 384,
            isTamil = false,
            copyMode = ReceiptCopyMode.ORIGINAL
        )
        val workTextEn = extractRasterText(workDocEn.elements)
        assertTrue("Work bill ref must start with WB-: ${workDocEn.receiptReference}", workDocEn.receiptReference.startsWith("WB-"))
        assertTrue("Work bill must show singular '1 min'", workTextEn.contains("1 min"))
        assertFalse("Work bill must not show '1 mins'", workTextEn.contains("1 mins"))
        assertTrue("Offline work bill must show 'Saved offline'", workTextEn.contains("Saved offline"))
        assertFalse("Customer receipt must omit 'Pending cloud sync' jargon", workTextEn.contains("Pending cloud sync", ignoreCase = true))
        assertEquals(1, Regex("Powered by Aidhunt Trac").findAll(workTextEn).count())

        val workDocTa = WorkBillReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settingsTa, prefs),
            data = ReceiptDataBuilder.fromJobEntry(oneMinJob, prefs, paymentMethod = "Cash"),
            paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 384,
            isTamil = true,
            copyMode = ReceiptCopyMode.ORIGINAL
        )
        val workTextTa = extractRasterText(workDocTa.elements)
        assertEquals(1, Regex("Powered by Aidhunt Trac").findAll(workTextTa).count())

        val payData = ReceiptDataBuilder.fromPaymentEntity(
            payment = payments.first(),
            contentPrefs = prefs,
            customerPhone = "9000011111",
            previousBalance = 18000.0,
            remainingBalance = 8000.0,
            balanceScope = BalanceScope.CUSTOMER_TOTAL,
            balanceHistoryUnverified = false
        )
        val payDocEn = CollectionReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settingsEn, prefs),
            data = payData,
            paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 384,
            isTamil = false,
            copyMode = ReceiptCopyMode.ORIGINAL
        )
        val payTextEn = extractRasterText(payDocEn.elements)
        assertTrue(payDocEn.receiptReference.startsWith("PR-"))
        assertTrue(payTextEn.contains("RECEIVED:"))
        assertTrue(payTextEn.contains("Customer Balance"))
        assertEquals(1, Regex("Powered by Aidhunt Trac").findAll(payTextEn).count())

        val payDocTa = CollectionReceiptBuilder.build(
            header = ReceiptDataBuilder.buildBusinessHeader(settingsTa, prefs),
            data = payData,
            paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 384,
            isTamil = true,
            copyMode = ReceiptCopyMode.ORIGINAL
        )
        val payTextTa = extractRasterText(payDocTa.elements)
        assertEquals(1, Regex("Powered by Aidhunt Trac").findAll(payTextTa).count())

        // Render & save monochrome 58 mm thermal receipt bitmaps (EN & TA)
        saveBitmap(UnicodeRasterRenderer.renderMonochromeBitmap(workDocEn.elements, 384), "09_thermal_work_bill_en_58mm.png")
        saveBitmap(UnicodeRasterRenderer.renderMonochromeBitmap(workDocTa.elements, 384), "10_thermal_work_bill_ta_58mm.png")
        saveBitmap(UnicodeRasterRenderer.renderMonochromeBitmap(payDocEn.elements, 384), "11_thermal_payment_receipt_en_58mm.png")
        saveBitmap(UnicodeRasterRenderer.renderMonochromeBitmap(payDocTa.elements, 384), "12_thermal_payment_receipt_ta_58mm.png")

        // Timed multi-copy pause (5s) + Copy 2 partial failure + retryRemainingCopies (never repeats Copy 1!)
        val fakeProfile = ThermalPrinterProfile(
            address = "AA:BB:CC:DD:EE:01",
            deviceName = "SRS588 58mm",
            paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 384,
            protocol = PrinterProtocol.ESC_POS_RASTER_GS_V0,
            compatibilityStatus = CompatibilityStatus.UNVERIFIED
        )
        var failSecondWriteOnce = true
        val fakeTransport = object : PrinterTransport {
            var connectedAddr: String? = null
            var writeCount = 0
            override val isConnected: Boolean get() = connectedAddr != null
            override val connectedAddress: String? get() = connectedAddr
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
                writeCount++
                if (writeCount == 2 && failSecondWriteOnce) {
                    failSecondWriteOnce = false
                    return PrintTransmissionOutcome.Failed(PrinterErrorReason.PRINTER_UNREACHABLE, "Paper cover opened")
                }
                return PrintTransmissionOutcome.SentToPrinter(payload.size, System.currentTimeMillis(), isCompatibilityTest)
            }
            override suspend fun disconnect() {
                connectedAddr = null
            }
        }
        val prefsRepo = PrinterPreferencesRepository(context)
        prefsRepo.saveOrUpdateProfile(fakeProfile, setAsDefaultIfFirst = true)
        prefsRepo.savePreferences(
            workspaceId = wsId,
            preferences = PrinterPreferences(
                printingEnabled = true,
                autoPrintWorkBill = true,
                autoPrintCollectionReceipt = true,
                copies = 2,
                copyPauseSeconds = 5,
                defaultPrinterAddress = fakeProfile.address
            )
        )
        assertEquals(5, prefsRepo.loadPreferences(wsId).copyPauseSeconds)

        val printerManager = BluetoothPrinterManager(
            context = context,
            repository = prefsRepo,
            transportFactory = { fakeTransport }
        )
        printerManager.bindWorkspace(wsId)
        val attemptStore = PrintAttemptStore(context)
        var pauseDelayTicks = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val coordinator = PrintJobCoordinator(
            context = context,
            printerManager = printerManager,
            attemptStore = attemptStore,
            scope = scope,
            delayMillisFn = { pauseDelayTicks++ }
        )
        coordinator.bindWorkspace(wsId)

        runBlocking {
            val firstDone = CompletableDeferred<PrintJobState>()
            coordinator.dispatchPrint(
                document = workDocEn,
                targetProfile = fakeProfile,
                copies = 2,
                copyPauseSeconds = 5,
                onComplete = { firstDone.complete(it) }
            )
            val stateAfterFirst = withTimeout(5_000L) { firstDone.await() }
            assertTrue("Copy 2 failure must surface Failed", stateAfterFirst is PrintJobState.Failed)
            val failed = stateAfterFirst as PrintJobState.Failed
            assertEquals("Copy 1 succeeded before Copy 2 failed", 1, failed.completedCopies)
            assertEquals(2, failed.totalCopies)
            assertEquals("5-second pause between Copy 1 and Copy 2 must run 5 countdown ticks", 5, pauseDelayTicks)
            assertEquals(2, fakeTransport.writeCount)

            val retryDone = CompletableDeferred<PrintJobState>()
            coordinator.retryRemainingCopies(
                document = workDocEn,
                targetProfile = fakeProfile,
                totalCopies = failed.totalCopies,
                completedCopies = failed.completedCopies,
                copyPauseSeconds = 5,
                onComplete = { retryDone.complete(it) }
            )
            val stateAfterRetry = withTimeout(5_000L) { retryDone.await() }
            assertTrue("Retrying remaining copy must succeed", stateAfterRetry is PrintJobState.SentToPrinter)
            val sent = stateAfterRetry as PrintJobState.SentToPrinter
            assertEquals("Retrying Copy 2 must never re-print Copy 1", 3, fakeTransport.writeCount)
            assertEquals(2, sent.completedCopies)
            assertEquals(2, sent.totalCopies)
        }

        // Visual capture of PrinterSettingsRoot scrolled to Copies = 2 & Pause between copies (3s/5s/7s/10s)
        val previewPrinterManager = BluetoothPrinterManager(
            context = context,
            repository = prefsRepo,
            transportFactory = { fakeTransport }
        ).apply { bindWorkspace(wsId) }
        compose.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.fillMaxSize().background(Color(0xFFF6F8F5))) {
                    PrinterSettingsRoot(
                        printerManager = previewPrinterManager,
                        isTamil = false,
                        onExitToAccount = {}
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("section_copy_pause_selector").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("btn_copy_pause_5").performScrollTo().assertIsDisplayed()
        compose.waitForIdle()
        val copyPauseOut = File(evidenceDir, "13_printer_settings_copy_pause.png")
        compose.onRoot().captureRoboImage(filePath = copyPauseOut.absolutePath)
        if (copyPauseOut.exists()) {
            assertTrue(copyPauseOut.length() > 1_000L)
        }
    }

    private fun extractRasterText(elements: List<UnicodeRasterRenderer.RasterElement>): String =
        elements.joinToString("\n") { el ->
            when (el) {
                is UnicodeRasterRenderer.RasterElement.Heading -> el.text
                is UnicodeRasterRenderer.RasterElement.SubHeading -> el.text
                is UnicodeRasterRenderer.RasterElement.BodyLine -> el.text
                is UnicodeRasterRenderer.RasterElement.KeyValueRow -> "${el.label} ${el.value}"
                is UnicodeRasterRenderer.RasterElement.TotalRow -> "${el.label} ${el.value}"
                is UnicodeRasterRenderer.RasterElement.StatusBadge -> el.text
                is UnicodeRasterRenderer.RasterElement.BrandingFooter -> el.text
                is UnicodeRasterRenderer.RasterElement.AlignmentBar -> el.label
                is UnicodeRasterRenderer.RasterElement.Divider -> "---"
                is UnicodeRasterRenderer.RasterElement.Spacer -> ""
            }
        }
}
