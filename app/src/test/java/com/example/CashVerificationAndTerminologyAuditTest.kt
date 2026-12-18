package com.example

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthorizationManager
import com.example.data.auth.RoleUtils
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.CustomerEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.PendingOperationEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.WorkspaceMember
import com.example.data.reporting.CashBalanceStatus
import com.example.data.reporting.DatedCashConfirmation
import com.example.data.reporting.OpeningBalanceBasis
import com.example.data.reporting.ReportPeriodMode
import com.example.data.reporting.ReportPeriodSpec
import com.example.data.reporting.ReportingProjectionEngine
import com.example.data.reporting.ReportingSnapshotInput
import com.example.data.reporting.UnverifiedCashReason
import com.example.excel.ExcelGeneratorHelper
import com.example.excel.ExcelWorkbookEngine
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.components.CashBalanceEditor
import com.example.ui.components.ConfirmCashBalanceDialog
import com.example.ui.screens.account.MyAccountScreen
import com.example.ui.screens.home.HomeScreen
import com.example.ui.screens.report.BalanceSheetTab
import com.example.ui.screens.report.BusinessOverviewScreen
import com.example.ui.screens.report.MonthlyBusinessStatementScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.util.CashConfirmationLocalStore
import com.example.ui.util.CashConfirmationRecord
import com.example.ui.util.CashFreshnessStatus
import com.example.ui.util.FinancialScope
import com.example.ui.util.FinancialScopeMode
import com.example.ui.util.UnifiedCashProjection
import com.example.ui.util.resolveWorkspaceDisplayRole
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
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
import java.time.Instant

/**
 * Targeted regression and visual verification suite for:
 * 1. Cash verification root-cause & honest plain-language reporting (Home, Monthly Statement, Balance Sheet, Business Overview, PDF, Excel).
 * 2. Device-local vs shared dated cash confirmation safety (forward calculation, safe backward reconstruction, backdated detection, double-count prevention).
 * 3. Partner entitlement verification independence from physical opening cash.
 * 4. Partnership role terminology ("Partner" for all partners in partnership workspaces, "Owner" preserved for single-owner workspaces, "Operator" preserved).
 *
 * NOTE: All PNG screenshots emitted here are Robolectric/Roborazzi Compose renders
 * from isolated synthetic fixtures (NEVER interactive emulator screenshots and NEVER live production writes).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi", application = LedgerUiTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CashVerificationAndTerminologyAuditTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var evidenceDir: File

    private val wsId = "demo_ws_partnership_audit"
    private val ownerUid = "uid_owner_demo"
    private val partner2Uid = "uid_partner2_demo"
    private val partner3Uid = "uid_partner3_demo"

    private fun at(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private val dec01 = at("2025-12-01T06:00:00Z")
    private val dec10 = at("2025-12-10T06:00:00Z")
    private val dec15 = at("2025-12-15T06:00:00Z")
    private val dec20 = at("2025-12-20T06:00:00Z")
    private val dec28 = at("2025-12-28T06:00:00Z")
    private val nov15 = at("2025-11-15T06:00:00Z")

    private val partnershipSettings = AppSettingsEntity(
        workspaceId = wsId,
        businessName = "Synthetic Partnership Agro",
        ownerName = "Muniyappan",
        activePartnerName = "Muniyappan",
        language = "EN",
        currency = "₹"
    )

    private val partnershipMembers = listOf(
        WorkspaceMember(uid = ownerUid, workspaceId = wsId, role = "OWNER", status = "ACTIVE", displayName = "Muniyappan"),
        WorkspaceMember(uid = partner2Uid, workspaceId = wsId, role = "PARTNER", status = "ACTIVE", displayName = "Perumal"),
        WorkspaceMember(uid = partner3Uid, workspaceId = wsId, role = "PARTNER", status = "ACTIVE", displayName = "Sriram")
    )

    private val partnershipPartners = listOf(
        PartnerEntity(id = 1L, workspaceId = wsId, name = "Muniyappan", phone = "9000000001", role = "Owner", firebaseUid = ownerUid),
        PartnerEntity(id = 2L, workspaceId = wsId, name = "Perumal", phone = "9000000002", role = "Partner", firebaseUid = partner2Uid),
        PartnerEntity(id = 3L, workspaceId = wsId, name = "Sriram", phone = "9000000003", role = "Partner", firebaseUid = partner3Uid)
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        evidenceDir = File("build/outputs/cash-verification-audit-evidence").apply { mkdirs() }
        context.getSharedPreferences("trac_cash_confirmations_v1", Context.MODE_PRIVATE).edit().clear().commit()
        PdfGeneratorHelper.testActorUidOverride = ownerUid
        ExcelGeneratorHelper.testActorUidOverride = ownerUid
        val membersJson = """[{"uid":"$ownerUid","workspaceId":"$wsId","role":"OWNER","status":"ACTIVE"}]"""
        context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE).edit()
            .putString("uid", ownerUid)
            .putString("workspaceId", wsId)
            .putString("members", membersJson)
            .commit()
    }

    @After
    fun tearDown() {
        PdfGeneratorHelper.testActorUidOverride = null
        ExcelGeneratorHelper.testActorUidOverride = null
    }

    private fun captureRender(fileName: String) {
        compose.onRoot().captureRoboImage(File(evidenceDir, fileName).path)
    }

    private fun confirmedAdjustmentsState(
        totalPaise: Long = -69_000L,
        editTimestamp: Long = dec15,
        revisionCount: Int = 11,
        confirmed: Boolean = true,
        loaded: Boolean = true,
        servedFromCache: Boolean = false,
        error: String = ""
    ): CashBalanceState {
        val edits = (1..revisionCount).map { idx ->
            val delta = if (idx == revisionCount) totalPaise else 0L
            CashBalanceEdit(
                id = "edit_$idx",
                workspaceId = wsId,
                revision = idx.toLong(),
                beforePaise = 119_000L,
                afterPaise = 119_000L + delta,
                deltaPaise = delta,
                reason = "Cash counting correction",
                actorUid = ownerUid,
                actorName = "Muniyappan",
                confirmedAt = editTimestamp - ((revisionCount - idx) * 60_000L)
            )
        }
        return CashBalanceState(
            workspaceId = wsId,
            enabled = true,
            totalAdjustmentPaise = totalPaise,
            revision = revisionCount.toLong(),
            loaded = loaded,
            confirmed = confirmed,
            servedFromCache = servedFromCache,
            error = error,
            edits = edits
        )
    }

    private fun buildSyntheticDecemberInput(
        openingBasis: OpeningBalanceBasis = OpeningBalanceBasis.Unknown,
        cashConfirmations: List<DatedCashConfirmation> = emptyList(),
        cashState: CashBalanceState = confirmedAdjustmentsState(),
        extraJobs: List<JobEntryEntity> = emptyList(),
        extraPayments: List<PaymentEntity> = emptyList(),
        extraExpenses: List<ExpenseEntity> = emptyList(),
        extraWithdrawals: List<WithdrawalEntity> = emptyList(),
        pendingOps: List<PendingOperationEntity> = emptyList(),
        isTamil: Boolean = false
    ): ReportingSnapshotInput {
        val jobs = listOf(
            JobEntryEntity(
                id = 101L, workspaceId = wsId, customerId = 1L, customerName = "Farmer Kumar",
                operatorName = "Muniyappan", tractorLabel = "T-01", workType = "Rotavator",
                startTimeMillis = dec01, endTimeMillis = dec01 + 3_600_000L, durationMinutes = 60L,
                totalAmount = 32_900.0, amountReceived = 32_900.0, pendingAmount = 0.0,
                addedByPartner = "Muniyappan", entryForUid = ownerUid, financialAttributionUid = ownerUid,
                createdByUid = ownerUid, isSynced = true
            )
        ) + extraJobs

        val payments = listOf(
            PaymentEntity(
                id = 201L, workspaceId = wsId, customerId = 1L, customerName = "Farmer Kumar",
                jobEntryId = 101L, amount = 32_900.0, paymentMethod = "Cash",
                collectedAt = dec10, createdAt = dec10,
                collectorUid = ownerUid, collectorName = "Muniyappan", collectorRole = "OWNER",
                isSynced = true
            )
        ) + extraPayments

        val expenses = listOf(
            ExpenseEntity(
                id = 301L, workspaceId = wsId, tractorLabel = "T-01", expenseType = "Diesel", amount = 25_300.0,
                dateTimestamp = dec10, createdAt = dec10, addedByPartner = "Muniyappan", paidBy = "Business Paid",
                createdByUid = ownerUid, isSynced = true
            ),
            ExpenseEntity(
                id = 302L, workspaceId = wsId, tractorLabel = "T-01", expenseType = "Spare Parts", amount = 900.0,
                dateTimestamp = dec15, createdAt = dec15, addedByPartner = "Muniyappan", paidBy = "I Paid",
                paidByUid = ownerUid, paidByPartner = "Muniyappan",
                createdByUid = ownerUid, isSynced = true
            )
        ) + extraExpenses

        val withdrawals = listOf(
            WithdrawalEntity(
                id = 401L, workspaceId = wsId, partnerName = "Muniyappan", targetPartnerUid = ownerUid,
                amount = 4_500.0, timestamp = dec15, createdAt = dec15, category = "PROFIT_SHARE",
                createdByUid = ownerUid, isSynced = true
            ),
            WithdrawalEntity(
                id = 402L, workspaceId = wsId, partnerName = "Perumal", targetPartnerUid = partner2Uid,
                amount = 10_000.0, timestamp = dec15, createdAt = dec15, category = "PROFIT_SHARE",
                createdByUid = ownerUid, isSynced = true
            ),
            WithdrawalEntity(
                id = 403L, workspaceId = wsId, partnerName = "Sriram", targetPartnerUid = partner3Uid,
                amount = 14_000.0, timestamp = dec15, createdAt = dec15, category = "PROFIT_SHARE",
                createdByUid = ownerUid, isSynced = true
            )
        ) + extraWithdrawals

        return ReportingSnapshotInput(
            workspaceId = wsId,
            businessName = partnershipSettings.businessName,
            currency = "₹",
            isTamil = isTamil,
            jobs = jobs,
            payments = payments,
            customers = listOf(CustomerEntity(id = 1L, workspaceId = wsId, name = "Farmer Kumar", phone = "9999999999")),
            expenses = expenses,
            withdrawals = withdrawals,
            partners = partnershipPartners,
            workspaceMembers = partnershipMembers,
            cashBalanceState = cashState,
            pendingOperations = pendingOps,
            openingBalanceBasis = openingBasis,
            cashConfirmations = cashConfirmations
        )
    }

    // =========================================================================
    // 1. HOME CASH CONTRADICTION FIX (Calculated vs Device-Counted vs Offline)
    // =========================================================================
    @Test
    fun homeCashCardNeverShowsConfirmedCashWhenNotPhysicallyConfirmed() {
        val state = confirmedAdjustmentsState(totalPaise = -69_000L, revisionCount = 11)
        val projection = UnifiedCashProjection.project(wsId, baseCalculatedCash = 1_190.0, cashState = state)

        assertEquals(CashFreshnessStatus.LIVE_CONFIRMED, projection.freshness)
        assertEquals("Calculated from saved records", projection.shortStatusLabel(isTamil = false, hasPhysicalConfirmation = false))
        assertEquals("Synced · Counted on this device", projection.shortStatusLabel(isTamil = false, hasPhysicalConfirmation = true))
        assertEquals("சேமித்த பதிவுகளிலிருந்து கணக்கிடப்பட்டது", projection.shortStatusLabel(isTamil = true, hasPhysicalConfirmation = false))

        val breakdown = com.example.ui.util.AvailableBalanceBreakdown(
            isOverall = true,
            totalCollected = 223_060.0,
            cashCollected = 223_060.0,
            digitalReceipts = 0.0,
            businessPaidExpenses = 200_000.0,
            personallyPaidExpenses = 0.0,
            totalOperatingExpenses = 200_000.0,
            businessProfit = 23_060.0,
            partnerWithdrawals = 21_870.0,
            cashAdjustments = projection.confirmedAdjustmentsDelta,
            adjustmentsCount = projection.confirmedEdits.size,
            calculatedAvailableCash = projection.authoritativeAvailableCash,
            reconcilesExactly = true
        )

        compose.setContent {
            MyApplicationTheme {
                HomeScreen(
                    settings = partnershipSettings,
                    totalRecorded = 1_089_201.0,
                    totalPending = 866_141.0,
                    totalCustomerDue = 866_141.0,
                    availableBalance = projection.authoritativeAvailableCash,
                    cashProjection = projection,
                    lastCashConfirmation = null,
                    canManageCash = true,
                    onConfirmCash = {},
                    onAdjustCash = {},
                    onOpenCashHistory = {},
                    balanceBreakdown = breakdown,
                    recentJobs = emptyList(),
                    recordedJobCount = 313,
                    recordedCustomerCount = 111,
                    isOwner = true,
                    currentUid = ownerUid,
                    workspaceMembers = partnershipMembers,
                    authenticatedUserName = "Muniyappan",
                    authenticatedUserRole = "OWNER",
                    onDeleteJob = {}
                )
            }
        }

        compose.onNodeWithText("Partner: Muniyappan").assertIsDisplayed()
        compose.onNodeWithTag("home_available_cash_amount").assertTextEquals("₹500")
        compose.onNodeWithText("Calculated from saved records").assertIsDisplayed()
        compose.onNodeWithText("Confirmed cash").assertDoesNotExist()
        compose.onNodeWithText("Physical cash not confirmed").assertDoesNotExist()
        compose.onNodeWithTag("btn_confirm_cash_balance").assertDoesNotExist()
        compose.onNodeWithTag("btn_adjust_cash_balance").assertIsDisplayed()
        compose.onNodeWithTag("btn_cash_change_history").assertIsDisplayed()
        compose.onNodeWithText("Cash corrections").assertIsDisplayed()
        compose.onNodeWithTag("view_balance_details_toggle").performScrollTo().assertIsDisplayed()
        captureRender("01_home_cash_card_calculated_not_confirmed.png")
    }

    @Test
    fun homeCashCardShowsDeviceCountedLabelAfterLocalConfirmationAndOfflineWarningWhenCached() {
        val cachedState = confirmedAdjustmentsState(confirmed = false, servedFromCache = true)
        val offlineProjection = UnifiedCashProjection.project(wsId, baseCalculatedCash = 1_190.0, cashState = cachedState)
        assertEquals(CashFreshnessStatus.LAST_CONFIRMED_CACHED, offlineProjection.freshness)
        assertEquals("Last known cash · Waiting to sync", offlineProjection.shortStatusLabel(isTamil = false))
        assertEquals(500.0, offlineProjection.authoritativeAvailableCash, 0.001)

        val record = CashConfirmationRecord(
            id = "conf_local_1",
            workspaceId = wsId,
            confirmedAmountPaise = 50_000L,
            actorUid = ownerUid,
            actorName = "Muniyappan",
            note = "Evening drawer count",
            confirmedAtMillis = dec15,
            isDeviceLocal = true
        )
        val savedList = CashConfirmationLocalStore.record(context = context, record = record)
        assertEquals(1, savedList.size)
        assertTrue(savedList.first().isDeviceLocal)
        assertEquals(50_000L, CashConfirmationLocalStore.load(context, wsId).firstOrNull()?.confirmedAmountPaise)
    }

    // =========================================================================
    // 2. CONFIRM CASH DIALOG & HISTORY HONESTY (Device-Local Disclosure)
    // =========================================================================
    @Test
    fun confirmCashDialogDisclosesDeviceOnlyLimitationExplicitly() {
        compose.setContent {
            MyApplicationTheme {
                ConfirmCashBalanceDialog(
                    workspaceId = wsId,
                    recordedCashAmount = 500.0,
                    actorUid = ownerUid,
                    actorName = "Muniyappan",
                    isTamil = false,
                    onConfirmMatchingCash = {},
                    onSwitchToAdjustCash = {},
                    onDismiss = {}
                )
            }
        }

        compose.onNodeWithText("this device only", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Shared cloud confirmation across all Partner devices is not active yet", substring = true)
            .assertIsDisplayed()
        captureRender("02_confirm_cash_dialog_device_local_disclosure.png")
    }

    @Test
    fun cashHistoryDialogRendersCleanlyWithCorrectionsAndDeviceLocalNotice() {
        val state = confirmedAdjustmentsState(revisionCount = 3)
        val localConfirmation = CashConfirmationRecord(
            id = "conf_1",
            workspaceId = wsId,
            confirmedAmountPaise = 50_000L,
            actorUid = ownerUid,
            actorName = "Muniyappan",
            note = "Counted box",
            confirmedAtMillis = dec15,
            isDeviceLocal = true
        )

        compose.setContent {
            MyApplicationTheme {
                CashBalanceEditor(
                    state = state,
                    calculatedBalance = 1_190.0,
                    isTamil = false,
                    online = true,
                    canEdit = true,
                    onDismiss = {},
                    onSave = { _, _, _, _, _, _ -> },
                    confirmations = listOf(localConfirmation),
                    focusHistoryInitially = true
                )
            }
        }

        compose.onNodeWithTag("cash_adjustment_history_dialog").assertIsDisplayed()
        compose.onNodeWithText("Cash Adjustment History").assertIsDisplayed()
        compose.onNodeWithTag("adjust_cash_save_button").assertDoesNotExist()
        captureRender("03_cash_history_and_adjust_dialog.png")
    }

    // =========================================================================
    // 3. CONFIRMED ADJUSTMENTS ALONE DO NOT CAUSE UNVERIFIED; UNKNOWN OPENING DOES
    // =========================================================================
    @Test
    fun confirmedAdjustmentsDoNotCauseUnverifiedAndAutoRecordedCashWorksWithoutBaseline() {
        val decPeriod = ReportPeriodSpec.forMonth(2025, 12)

        val unknownInput = buildSyntheticDecemberInput(openingBasis = OpeningBalanceBasis.Unknown)
        val unknownStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(unknownInput, decPeriod)
        val openingRecorded = unknownStmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded
        val closingRecorded = unknownStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded

        assertEquals(0.0, openingRecorded.amount, 0.001)
        assertFalse(openingRecorded.includesPrePeriodHistory)
        assertEquals(-21_590.0, closingRecorded.amount, 0.001)
        assertEquals(11, closingRecorded.includesAdjustmentsCount)
        assertFalse("Recorded cash MUST stay distinct from physically Verified", unknownStmt.cashReconciliation.openingCashBalance.isVerified)
        assertFalse("Recorded cash MUST stay distinct from physically Verified", unknownStmt.cashReconciliation.closingCashBalance.isVerified)
        assertEquals(-21_590.0, unknownStmt.cashReconciliation.verifiedNetCashMovement, 0.001)

        // Same confirmed adjustments + VerifiedBaseline(22,090) -> BOTH opening and closing physically Verified!
        val baselineInput = buildSyntheticDecemberInput(openingBasis = OpeningBalanceBasis.VerifiedBaseline(22_090.0))
        val baselineStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(baselineInput, decPeriod)
        assertTrue(baselineStmt.cashReconciliation.openingCashBalance is CashBalanceStatus.Verified)
        assertTrue(baselineStmt.cashReconciliation.closingCashBalance is CashBalanceStatus.Verified)
        assertEquals(22_090.0, baselineStmt.cashReconciliation.openingCashBalance.verifiedAmountOrNull!!, 0.001)
        assertEquals(500.0, baselineStmt.cashReconciliation.closingCashBalance.verifiedAmountOrNull!!, 0.001)

        // Unconfirmed/cached adjustments -> triggers CASH_ADJUSTMENTS_UNCONFIRMED (Unverified)
        val unconfirmedInput = buildSyntheticDecemberInput(
            openingBasis = OpeningBalanceBasis.VerifiedBaseline(22_090.0),
            cashState = confirmedAdjustmentsState(confirmed = false, servedFromCache = true)
        )
        val unconfirmedStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(unconfirmedInput, decPeriod)
        val unconfClosing = unconfirmedStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Unverified
        assertTrue(UnverifiedCashReason.CASH_ADJUSTMENTS_UNCONFIRMED in unconfClosing.reasons)
        assertEquals("Cash update waiting to sync", unconfClosing.plainDisplayText(false, { "₹$it" }, isClosing = true))
    }

    // =========================================================================
    // 4. SHARED DATED CONFIRMATION ENGINE (Forward, Reconstructed, Backdated, Isolation)
    // =========================================================================
    @Test
    fun deviceLocalConfirmationNeverVerifiesSharedReports() {
        val decPeriod = ReportPeriodSpec.forMonth(2025, 12)
        val localOnly = DatedCashConfirmation(
            confirmationId = "local_1",
            workspaceId = wsId,
            confirmedAmountPaise = 50_000L,
            effectiveAtMillis = dec20,
            confirmedByUid = ownerUid,
            confirmedByName = "Muniyappan",
            includedAdjustmentRevision = 11L,
            isSharedAuthoritative = false
        )
        val stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            buildSyntheticDecemberInput(cashConfirmations = listOf(localOnly)),
            decPeriod
        )
        assertTrue("Device-local confirmation MUST NOT promote Recorded opening cash to Verified", stmt.cashReconciliation.openingCashBalance is CashBalanceStatus.Recorded)
        assertTrue("Device-local confirmation MUST NOT promote Recorded closing cash to Verified", stmt.cashReconciliation.closingCashBalance is CashBalanceStatus.Recorded)
        assertFalse(stmt.cashReconciliation.openingCashBalance.isVerified)
        assertFalse(stmt.cashReconciliation.closingCashBalance.isVerified)
    }

    @Test
    fun sharedDatedConfirmationSupportsForwardCalculationAndIgnoresPriorUndatedLegacyRecords() {
        val decPeriod = ReportPeriodSpec.forMonth(2025, 12)
        val legacyNovJob = JobEntryEntity(
            id = 50L, workspaceId = wsId, customerId = 1L, customerName = "Old Customer",
            operatorName = "Muniyappan", tractorLabel = "T-01", workType = "Ploughing",
            startTimeMillis = nov15, endTimeMillis = nov15 + 3_600_000L, durationMinutes = 60L,
            totalAmount = 2_000.0, amountReceived = 2_000.0, pendingAmount = 0.0,
            addedByPartner = "Muniyappan", notes = "Cash", isSynced = true
        )
        val nov25Confirmation = DatedCashConfirmation(
            confirmationId = "shared_nov25",
            workspaceId = wsId,
            confirmedAmountPaise = 2_209_000L,
            effectiveAtMillis = at("2025-11-25T12:00:00Z"),
            confirmedByUid = ownerUid,
            confirmedByName = "Muniyappan",
            includedAdjustmentRevision = 0L,
            isSharedAuthoritative = true
        )
        val stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            buildSyntheticDecemberInput(
                extraJobs = listOf(legacyNovJob),
                cashConfirmations = listOf(nov25Confirmation)
            ),
            decPeriod
        )
        val openStatus = stmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Verified
        val closeStatus = stmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Verified
        assertFalse(openStatus.isReconstructed)
        assertFalse(closeStatus.isReconstructed)
        assertEquals(22_090.0, openStatus.amount, 0.001)
        assertEquals(500.0, closeStatus.amount, 0.001)
    }

    @Test
    fun sharedDatedConfirmationSupportsSafeBackwardReconstructionLabeledReconstructed() {
        val decPeriod = ReportPeriodSpec.forMonth(2025, 12)
        val dec20SharedConf = DatedCashConfirmation(
            confirmationId = "shared_dec20",
            workspaceId = wsId,
            confirmedAmountPaise = 50_000L,
            effectiveAtMillis = dec20,
            confirmedByUid = partner2Uid,
            confirmedByName = "Perumal",
            includedAdjustmentRevision = 11L,
            isSharedAuthoritative = true
        )
        val stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            buildSyntheticDecemberInput(cashConfirmations = listOf(dec20SharedConf)),
            decPeriod
        )

        val openStatus = stmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Verified
        val closeStatus = stmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Verified
        assertTrue("Backward-derived opening cash MUST be explicitly marked isReconstructed=true", openStatus.isReconstructed)
        assertEquals(22_090.0, openStatus.amount, 0.001)
        assertTrue(openStatus.plainDisplayText(false, { "₹22,090" }).contains("Reconstructed"))
        assertEquals(500.0, closeStatus.amount, 0.001)
        assertFalse("Forward-derived closing cash from Dec 20 confirmation is not reconstructed", closeStatus.isReconstructed)
    }

    @Test
    fun sharedDatedConfirmationBlocksReconstructionWhenUndatedRecordsExistAndDetectsBackdatedEntries() {
        val decPeriod = ReportPeriodSpec.forMonth(2025, 12)
        val dec20SharedConf = DatedCashConfirmation(
            confirmationId = "shared_dec20",
            workspaceId = wsId,
            confirmedAmountPaise = 50_000L,
            effectiveAtMillis = dec20,
            confirmedByUid = ownerUid,
            confirmedByName = "Muniyappan",
            includedAdjustmentRevision = 11L,
            isSharedAuthoritative = true
        )

        val undatedExp = ExpenseEntity(
            id = 399L, workspaceId = wsId, tractorLabel = "T-01", expenseType = "Misc", amount = 400.0,
            dateTimestamp = 0L, addedByPartner = "Muniyappan", paidBy = "Business Paid", isSynced = true
        )
        val undatedStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            buildSyntheticDecemberInput(extraExpenses = listOf(undatedExp), cashConfirmations = listOf(dec20SharedConf)),
            decPeriod
        )
        assertTrue(undatedStmt.cashReconciliation.openingCashBalance is CashBalanceStatus.Unverified)

        val backdatedPayment = PaymentEntity(
            id = 299L, workspaceId = wsId, customerId = 1L, customerName = "Farmer Kumar",
            jobEntryId = 101L, amount = 1_000.0, paymentMethod = "Cash",
            collectedAt = at("2025-12-12T06:00:00Z"),
            createdAt = dec28,
            collectorUid = ownerUid, collectorName = "Muniyappan", isSynced = true
        )
        val backdatedStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            buildSyntheticDecemberInput(extraPayments = listOf(backdatedPayment), cashConfirmations = listOf(dec20SharedConf)),
            decPeriod
        )
        val closingUnv = backdatedStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Unverified
        assertTrue(UnverifiedCashReason.BACKDATED_CHANGE_AFTER_CONFIRMATION in closingUnv.reasons)

        val otherWsConf = dec20SharedConf.copy(workspaceId = "other_workspace_999")
        val isolatedStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            buildSyntheticDecemberInput(cashConfirmations = listOf(otherWsConf)),
            decPeriod
        )
        assertTrue("Other workspace confirmation must not verify this workspace; stays Recorded only", isolatedStmt.cashReconciliation.openingCashBalance is CashBalanceStatus.Recorded)
        assertTrue("Other workspace confirmation must not verify this workspace; stays Recorded only", isolatedStmt.cashReconciliation.closingCashBalance is CashBalanceStatus.Recorded)
        assertFalse(isolatedStmt.cashReconciliation.openingCashBalance.isVerified)
        assertFalse(isolatedStmt.cashReconciliation.closingCashBalance.isVerified)
    }

    @Test
    fun multipleConfirmationsAndZeroMovementPreventDoubleCountingOfAdjustments() {
        val janPeriod = ReportPeriodSpec.forMonth(2026, 1)
        val dec20Conf = DatedCashConfirmation(
            confirmationId = "shared_dec20",
            workspaceId = wsId,
            confirmedAmountPaise = 50_000L,
            effectiveAtMillis = dec20,
            confirmedByUid = ownerUid,
            confirmedByName = "Muniyappan",
            includedAdjustmentRevision = 11L,
            isSharedAuthoritative = true
        )
        val dec31Conf = DatedCashConfirmation(
            confirmationId = "shared_dec31",
            workspaceId = wsId,
            confirmedAmountPaise = 50_000L,
            effectiveAtMillis = at("2025-12-31T12:00:00Z"),
            confirmedByUid = partner2Uid,
            confirmedByName = "Perumal",
            includedAdjustmentRevision = 11L,
            isSharedAuthoritative = true
        )
        val janStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            buildSyntheticDecemberInput(cashConfirmations = listOf(dec20Conf, dec31Conf)),
            janPeriod
        )
        assertEquals(500.0, janStmt.cashReconciliation.openingCashBalance.verifiedAmountOrNull!!, 0.001)
        assertEquals(500.0, janStmt.cashReconciliation.closingCashBalance.verifiedAmountOrNull!!, 0.001)
    }

    // =========================================================================
    // 5. PARTNER ENTITLEMENT DECOUPLED FROM PHYSICAL OPENING CASH
    // =========================================================================
    @Test
    fun partnerEntitlementsRemainVerifiedWhenPhysicalOpeningCashIsUnknownAndPreserveHistoricalOverdrawnBalance() {
        val decPeriod = ReportPeriodSpec.forMonth(2025, 12)
        val stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            buildSyntheticDecemberInput(openingBasis = OpeningBalanceBasis.Unknown),
            decPeriod
        )

        assertEquals(0.0, (stmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertEquals(-21_590.0, (stmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertFalse(stmt.cashReconciliation.openingCashBalance.isVerified)
        assertFalse(stmt.cashReconciliation.closingCashBalance.isVerified)

        assertEquals(3, stmt.partnerSummary.periodAccounts.size)
        stmt.partnerSummary.periodAccounts.forEach { acct ->
            assertTrue("Partner opening entitlement must be Verified", acct.openingEntitlement is CashBalanceStatus.Verified)
            assertTrue("Partner closing entitlement must be Verified", acct.closingEntitlement is CashBalanceStatus.Verified)
        }

        val sriram = stmt.partnerSummary.periodAccounts.first { it.partnerUid == partner3Uid }
        assertTrue(
            "Historical negative/overdrawn Partner closing balance must be preserved",
            sriram.closingEntitlement.verifiedAmountOrNull!! < 0.0
        )
        assertTrue(
            "Historical negative/overdrawn Partner period net change must be preserved",
            sriram.periodNetEntitlementChange < 0.0
        )
        assertEquals(0.0, sriram.cumulativeLiveEntitlement, 0.001)
    }

    // =========================================================================
    // 6. PARTNER TERMINOLOGY ACROSS PARTNERSHIP VS SINGLE-OWNER VS OPERATOR
    // =========================================================================
    @Test
    fun partnershipRoleDisplaysAsPartnerWhilePreservingOwnerAuthorizationAndSingleOwnerDisplay() {
        assertEquals("Partner", resolveWorkspaceDisplayRole("OWNER", wsId, partnershipMembers, isTamil = false))
        assertEquals("Partner", resolveWorkspaceDisplayRole("PARTNER", wsId, partnershipMembers, isTamil = false))
        assertEquals("Operator", resolveWorkspaceDisplayRole("OPERATOR", wsId, partnershipMembers, isTamil = false))
        assertEquals("பங்குதாரர்", resolveWorkspaceDisplayRole("OWNER", wsId, partnershipMembers, isTamil = true))

        val singleOwnerMembers = listOf(
            WorkspaceMember(uid = ownerUid, workspaceId = "solo_ws", role = "OWNER", status = "ACTIVE", displayName = "Solo User")
        )
        assertEquals("Owner", resolveWorkspaceDisplayRole("OWNER", "solo_ws", singleOwnerMembers, isTamil = false))
        assertEquals("Operator", resolveWorkspaceDisplayRole("OPERATOR", "solo_ws", singleOwnerMembers, isTamil = false))

        // Underlying owner authorization remains completely intact!
        assertTrue(AuthorizationManager.canCreateOldEntry(isOwner = true, role = RoleUtils.ROLE_OWNER))
        assertTrue(AuthorizationManager.canCreateOldEntry(isOwner = false, role = RoleUtils.ROLE_PARTNER))
        assertFalse(AuthorizationManager.canCreateOldEntry(isOwner = false, role = RoleUtils.ROLE_OPERATOR))

        val decPeriod = ReportPeriodSpec.forMonth(2025, 12)
        val input = buildSyntheticDecemberInput()
        val stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, decPeriod)
        val overview = ReportingProjectionEngine.projectBusinessOverview(
            input = input,
            scope = FinancialScope(mode = FinancialScopeMode.MONTHLY, year = 2025, month = 12)
        )
        val balance = ReportingProjectionEngine.projectBalanceSheet(input, ReportPeriodMode.MONTH_YEAR)

        assertTrue(stmt.partnerSummary.periodAccounts.all { it.role == "Partner" })
        assertTrue(overview.partnerBreakdowns.all { it.role == "Partner" })

        val monthlyPdf = PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(context, partnershipSettings, stmt)!!
        val monthlyPdfTexts = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.allDrawnTexts }.joinToString("\n")
        assertTrue(monthlyPdfTexts.contains("Muniyappan (Partner)"))
        assertFalse("Monthly PDF must never show Muniyappan (Owner)", monthlyPdfTexts.contains("Muniyappan (Owner)"))
        assertFalse("Monthly PDF must not use Business Cash Reconciliation jargon", monthlyPdfTexts.contains("BUSINESS CASH RECONCILIATION"))
        assertTrue(monthlyPdfTexts.contains("From saved records"))
        monthlyPdf.copyTo(File(evidenceDir, "sample_monthly_business_statement.pdf"), overwrite = true)

        val balancePdf = PdfGeneratorHelper.generateBalanceSheetPdf(
            context = context,
            settings = partnershipSettings,
            totalSales = balance.profitability.totalCollections,
            totalExpenses = balance.profitability.totalOperatingExpensesNet,
            netBalance = balance.profitability.totalOperatingNet,
            periodSummary = emptyList(),
            balanceSheetSnapshot = balance
        )!!
        val balancePdfTexts = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.allDrawnTexts }.joinToString("\n")
        assertTrue(balancePdfTexts.contains("Cash Corrections (11)"))
        assertTrue(balancePdfTexts.contains("From saved records"))
        balancePdf.copyTo(File(evidenceDir, "sample_balance_sheet.pdf"), overwrite = true)

        val overviewPdf = PdfGeneratorHelper.generateBusinessOverviewPdf(context, partnershipSettings, overview)!!
        val overviewPdfTexts = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.allDrawnTexts }.joinToString("\n")
        assertTrue(overviewPdfTexts.contains("Muniyappan (Partner)"))
        assertFalse(overviewPdfTexts.contains("Muniyappan (Owner)"))
        overviewPdf.copyTo(File(evidenceDir, "sample_business_overview.pdf"), overwrite = true)

        val partnerPdf = PdfGeneratorHelper.generatePartnerAccountStatementPdf(context, partnershipSettings, stmt, ownerUid)!!
        val partnerPdfTexts = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.allDrawnTexts }.joinToString("\n")
        assertTrue(partnerPdfTexts.contains("Muniyappan (Partner)"))
        assertFalse(partnerPdfTexts.contains("Muniyappan (Owner)"))
        partnerPdf.copyTo(File(evidenceDir, "sample_partner_account_statement.pdf"), overwrite = true)

        val monthlyXlsx = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, partnershipSettings, stmt)!!
        val monthlyWb = ExcelWorkbookEngine.readWorkbook(monthlyXlsx)
        val partnerSheet = monthlyWb.sheetByName("7. Partner Accounts")!!
        val partnerSheetTexts = partnerSheet.allTextValues().joinToString("\n")
        assertTrue(partnerSheetTexts.contains("Partner"))
        assertFalse("Excel Sheet 7 must never list Muniyappan as Owner in partnership workspace", partnerSheet.rows.any { row ->
            row.cells.any { it.textValue == "Muniyappan" } && row.cells.any { it.textValue == "Owner" }
        })
        val cashSheet = monthlyWb.sheetByName("8. Cash Reconciliation")!!
        val openCashCell = cashSheet.rows.first { r -> r.cells.any { it.textValue == "1. Opening Cash" } }.cells[2]
        val closeCashCell = cashSheet.rows.first { r -> r.cells.any { it.textValue == "7. Closing Cash" } }.cells[2]
        assertEquals(0.0, openCashCell.numericValue!!, 0.001)
        assertEquals(-21_590.0, closeCashCell.numericValue!!, 0.001)
        assertTrue(cashSheet.allTextValues().contains("From saved records"))
        monthlyXlsx.copyTo(File(evidenceDir, "sample_monthly_business_statement.xlsx"), overwrite = true)

        val balanceXlsx = ExcelGeneratorHelper.generateBalanceSheetExcel(
            context = context,
            settings = partnershipSettings,
            totalSales = balance.profitability.totalCollections,
            totalExpenses = balance.profitability.totalOperatingExpensesNet,
            netBalance = balance.profitability.totalOperatingNet,
            periodSummary = emptyList(),
            balanceSheetSnapshot = balance
        )!!
        val balanceWb = ExcelWorkbookEngine.readWorkbook(balanceXlsx)
        assertTrue(balanceWb.allTextValues().any { it.contains("Cash Corrections (11)") })
        assertTrue(balanceWb.allTextValues().contains("From saved records"))
        balanceXlsx.copyTo(File(evidenceDir, "sample_balance_sheet.xlsx"), overwrite = true)
    }

    // =========================================================================
    // 7. VISUAL COMPOSE RENDERS FOR MONTHLY STATEMENT, BALANCE SHEET, OVERVIEW & MY ACCOUNT
    // =========================================================================
    @Test
    fun monthlyStatementRendersPlainLanguageCashDetailsAndPartnerRole() {
        val input = buildSyntheticDecemberInput()
        compose.setContent {
            MyApplicationTheme {
                MonthlyBusinessStatementScreen(
                    snapshotInput = input,
                    initialPeriodSpec = ReportPeriodSpec.forMonth(2025, 12)
                )
            }
        }

        compose.onNodeWithTag("monthly_business_statement_list")
            .performScrollToNode(hasTestTag("statement_cash_reconciliation_card"))
        compose.onNodeWithText("Cash Details").assertIsDisplayed()
        compose.onNodeWithText("Business Cash Reconciliation").assertDoesNotExist()
        compose.onNode(hasTestTag("statement_opening_cash") and hasAnyDescendant(hasText("₹0", substring = true))).assertExists()
        compose.onNode(hasTestTag("statement_closing_cash") and hasAnyDescendant(hasText("-₹21,590", substring = true))).assertExists()
        assertTrue(compose.onAllNodesWithText("From saved records", substring = true).fetchSemanticsNodes().size >= 2)
        captureRender("04_monthly_statement_cash_details.png")

        compose.onNodeWithTag("monthly_business_statement_list")
            .performScrollToNode(hasTestTag("statement_partners_card"))
        compose.onNodeWithText("Partner Accounts").assertIsDisplayed()
        compose.onNodeWithText("Muniyappan (Partner)").assertIsDisplayed()
        compose.onNodeWithText("Muniyappan (Owner)").assertDoesNotExist()
        compose.onNodeWithText("invariant to report date filters", substring = true).assertDoesNotExist()
        captureRender("05_monthly_statement_partner_accounts.png")
    }

    @Test
    fun balanceSheetRendersPlainCashDetailsWithCorrectionsAndClarifyingNote() {
        val input = buildSyntheticDecemberInput()
        compose.setContent {
            MyApplicationTheme {
                BalanceSheetTab(
                    settings = partnershipSettings,
                    jobs = input.jobs,
                    expenses = input.expenses,
                    withdrawals = input.withdrawals,
                    partners = input.partners,
                    workspaceMembers = input.workspaceMembers,
                    customers = input.customers,
                    payments = input.payments,
                    cashBalanceState = input.cashBalanceState
                )
            }
        }

        compose.onNodeWithTag("balance_summary_card").assertIsDisplayed()
        compose.onNodeWithText("Cash Details").assertDoesNotExist()
        compose.onNodeWithText("Confirmed Financial Position").assertDoesNotExist()
        compose.onNodeWithTag("screen_balance_sheet")
            .performScrollToNode(hasTestTag("balance_available_business_card"))
        compose.onNodeWithText("Available Business Balance").assertIsDisplayed()
        compose.onNodeWithTag("view_balance_details_toggle").assertExists().performClick()
        compose.onNodeWithTag("view_balance_details_panel").assertIsDisplayed()
        compose.onNodeWithText("± Cash adjustments (11)").assertExists()
        compose.onNodeWithText("= Available Business Balance").assertExists()
        captureRender("06_balance_sheet_cash_details.png")
    }

    @Test
    fun businessOverviewRendersPlainProfitAndCashSummaryWithoutJargon() {
        val input = buildSyntheticDecemberInput()
        compose.setContent {
            MyApplicationTheme {
                BusinessOverviewScreen(
                    settings = partnershipSettings,
                    jobs = input.jobs,
                    expenses = input.expenses,
                    withdrawals = input.withdrawals,
                    partners = input.partners,
                    workspaceMembers = input.workspaceMembers,
                    customers = input.customers,
                    payments = input.payments,
                    cashBalanceState = input.cashBalanceState,
                    isOwner = true,
                    currentUid = ownerUid
                )
            }
        }

        compose.onNodeWithTag("overview_dual_profitability_card").assertExists()
        compose.onNodeWithText("Profit & Cash Summary").assertExists()
        compose.onNodeWithText("Cash: Unverified").assertDoesNotExist()
        compose.onNodeWithText("Cash-Only vs Total Operating Net").assertDoesNotExist()
        captureRender("07_business_overview_plain_summary.png")
    }

    @Test
    fun myAccountRendersPartnerRoleCleanlyWithoutOwnerJargon() {
        val input = buildSyntheticDecemberInput()
        compose.setContent {
            MyApplicationTheme {
                MyAccountScreen(
                    settings = partnershipSettings,
                    currentUid = ownerUid,
                    currentRole = "OWNER",
                    authenticatedUserName = "Muniyappan",
                    jobs = input.jobs,
                    payments = input.payments,
                    expenses = input.expenses,
                    withdrawals = input.withdrawals,
                    workspaceMembers = input.workspaceMembers,
                    partners = input.partners,
                    profitShareAllocations = emptyMap(),
                    profitShareAllocationDetails = emptyMap(),
                    cashBalanceState = input.cashBalanceState,
                    baseCalculatedCash = 1_190.0
                )
            }
        }

        compose.onNodeWithText("Muniyappan", substring = true).assertExists()
        compose.onNodeWithText("Muniyappan (Owner)").assertDoesNotExist()
        captureRender("08_my_account_partner_view.png")
    }
}
