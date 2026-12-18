package com.example

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.RoleUtils
import com.example.data.database.AppDatabase
import com.example.data.entity.*
import com.example.data.firebase.*
import com.example.data.reporting.*
import com.example.data.repository.WorkspaceRepository
import com.example.data.sync.OwnerVisitKey
import com.example.excel.ExcelGeneratorHelper
import com.example.excel.ExcelWorkbookEngine
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.components.AdjustCashBalanceDialog
import com.example.ui.components.AppTopHeader
import com.example.ui.components.CashAdjustmentHistoryDialog
import com.example.ui.components.ViewBalanceDetailsCard
import com.example.ui.screens.home.HomeScreen
import com.example.ui.screens.report.*
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.util.*
import com.example.ui.viewmodel.ReportSubPage
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.TimeZone

/**
 * Comprehensive verification suite for Customer Experience, Simplified Financial Presentation,
 * View Balance Details Reconciliation, Separated Adjust Cash & History Workflows,
 * Partnership Terminology, Creator-Only Notification Control, and PDF/Excel Consistency.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi", application = LedgerUiTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CustomerExperienceAndNotificationVerificationTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private val originalTz: TimeZone = TimeZone.getDefault()

    private val wsId = "ws_pms_cx_verify"
    private val creatorUid = "uid_muniyappan_creator"
    private val partnerUid = "uid_perumal_partner"
    private val operatorUid = "uid_kumar_operator"

    private val creatorMember = WorkspaceMember(
        uid = creatorUid, workspaceId = wsId, role = "OWNER", status = "ACTIVE", displayName = "Muniyappan"
    )
    private val partnerMember = WorkspaceMember(
        uid = partnerUid, workspaceId = wsId, role = "PARTNER", status = "ACTIVE", displayName = "Perumal"
    )
    private val operatorMember = WorkspaceMember(
        uid = operatorUid, workspaceId = wsId, role = "OPERATOR", status = "ACTIVE", displayName = "Kumar"
    )
    private val members = listOf(creatorMember, partnerMember, operatorMember)

    private val partners = listOf(
        PartnerEntity(id = 1L, workspaceId = wsId, name = "Muniyappan", phone = "9842700001", role = "Owner", firebaseUid = creatorUid),
        PartnerEntity(id = 2L, workspaceId = wsId, name = "Perumal", phone = "9842700002", role = "Partner", firebaseUid = partnerUid)
    )

    private val settingsEn = AppSettingsEntity(
        workspaceId = wsId,
        businessName = "PMS",
        ownerName = "Muniyappan",
        activePartnerName = "Muniyappan",
        currency = "₹",
        language = "EN"
    )
    private val settingsTa = settingsEn.copy(language = "TA")

    private fun ist(year: Int, month: Int, day: Int, hour: Int = 10, min: Int = 0): Long {
        val cal = ReportTimeZone.calendar(ReportTimeZone.istDayStart(year, month, day))
        cal.set(java.util.Calendar.HOUR_OF_DAY, hour)
        cal.set(java.util.Calendar.MINUTE, min)
        return cal.timeInMillis
    }

    private fun captureIfDirConfigured(fileName: String, isDialog: Boolean = false) {
        compose.waitForIdle()
        val raw = System.getenv("CX_VERIFICATION_SCREENSHOT_DIR")?.takeIf { it.isNotBlank() } ?: return
        val dir = File(raw).apply { mkdirs() }
        val file = File(dir, fileName)
        if (isDialog) {
            compose.onNode(isDialog()).captureRoboImage(filePath = file.path)
        } else {
            compose.onRoot().captureRoboImage(filePath = file.path)
        }
        val recording = System.getProperty("roborazzi.test.record")?.equals("true", ignoreCase = true) == true
        if (recording) {
            assertTrue("Expected screenshot $fileName to be generated during Roborazzi record", file.exists() && file.length() > 1_000L)
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        PdfGeneratorHelper.testActorUidOverride = creatorUid
        ExcelGeneratorHelper.testActorUidOverride = creatorUid
        val prefs = context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE)
        val arr = JSONArray().apply {
            put(JSONObject().put("uid", creatorUid).put("workspaceId", wsId).put("role", "OWNER").put("status", "ACTIVE"))
            put(JSONObject().put("uid", partnerUid).put("workspaceId", wsId).put("role", "PARTNER").put("status", "ACTIVE"))
        }
        prefs.edit()
            .putString("uid", creatorUid)
            .putString("workspaceId", wsId)
            .putString("members", arr.toString())
            .commit()
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalTz)
        PdfGeneratorHelper.testActorUidOverride = null
        ExcelGeneratorHelper.testActorUidOverride = null
    }

    private fun buildReferenceSnapshotInput(isTamil: Boolean = false): ReportingSnapshotInput {
        val dec02 = ist(2025, 12, 2, 9, 0)
        val dec10 = ist(2025, 12, 10, 11, 0)
        val dec12 = ist(2025, 12, 12, 15, 0)
        val dec15 = ist(2025, 12, 15, 17, 0)

        // Total Collected = ₹32,900 (Cash ₹30,900 + UPI ₹2,000)
        // Business Paid Expenses = ₹1,210; Personally Paid Expense = ₹900; Total Expenses = ₹2,110
        // Business Profit = ₹32,900 - ₹2,110 = ₹30,790
        // Partner Withdrawals = ₹28,500
        // Base Calculated Cash = ₹30,900 - ₹1,210 - ₹28,500 = ₹1,190
        // Cash Corrections = -₹690 (11 revisions -> net -69000 paise)
        // Available Business Balance = ₹1,190 - ₹690 = ₹500
        // Exact Breakdown:
        //   Business Profit (₹30,790) + Personal Expenses (₹900) - Digital UPI (₹2,000)
        //   - Partner Withdrawals (₹28,500) + Cash Corrections (-₹690) = ₹500!
        val jobs = listOf(
            JobEntryEntity(
                id = 1L, workspaceId = wsId, customerId = 1L, customerName = "Farmer Selvam",
                tractorId = 1L, tractorLabel = "John Deere", workType = "Rotavator",
                operatorName = "Kumar", addedByPartner = "Muniyappan",
                startTimeMillis = dec02, endTimeMillis = dec02 + 7_200_000L, durationMinutes = 120L,
                totalAmount = 40_000.0, amountReceived = 32_900.0, pendingAmount = 7_100.0,
                createdAt = dec02, createdByUid = creatorUid, entryForUid = creatorUid,
                financialAttributionUid = creatorUid, isSynced = true
            )
        )
        val payments = listOf(
            PaymentEntity(
                id = 10L, workspaceId = wsId, jobEntryId = 1L, customerId = 1L, customerName = "Farmer Selvam",
                amount = 30_900.0, paymentMethod = "Cash", collectedAt = dec10, createdAt = dec10,
                collectorUid = creatorUid, collectorName = "Muniyappan", isSynced = true
            ),
            PaymentEntity(
                id = 11L, workspaceId = wsId, jobEntryId = 1L, customerId = 1L, customerName = "Farmer Selvam",
                amount = 2_000.0, paymentMethod = "UPI", collectedAt = dec10 + 3_600_000L, createdAt = dec10 + 3_600_000L,
                collectorUid = partnerUid, collectorName = "Perumal", isSynced = true
            )
        )
        val expenses = listOf(
            ExpenseEntity(
                id = 20L, workspaceId = wsId, tractorLabel = "John Deere", expenseType = "Diesel",
                amount = 1_210.0, dateTimestamp = dec12, createdAt = dec12,
                addedByPartner = "Muniyappan", paidBy = "Business Paid", createdByUid = creatorUid, isSynced = true
            ),
            ExpenseEntity(
                id = 21L, workspaceId = wsId, tractorLabel = "John Deere", expenseType = "Repair",
                amount = 900.0, dateTimestamp = dec12 + 3_600_000L, createdAt = dec12 + 3_600_000L,
                addedByPartner = "Muniyappan", paidBy = "I Paid", paidByUid = creatorUid,
                paidByPartner = "Muniyappan", createdByUid = creatorUid, isSynced = true
            )
        )
        val withdrawals = listOf(
            WithdrawalEntity(
                id = 30L, workspaceId = wsId, partnerId = 1L, partnerName = "Muniyappan",
                targetPartnerUid = creatorUid, amount = 18_500.0, timestamp = dec15, createdAt = dec15, isSynced = true
            ),
            WithdrawalEntity(
                id = 31L, workspaceId = wsId, partnerId = 2L, partnerName = "Perumal",
                targetPartnerUid = partnerUid, amount = 10_000.0, timestamp = dec15 + 1_800_000L, createdAt = dec15 + 1_800_000L, isSynced = true
            )
        )
        val edits = listOf(
            CashBalanceEdit(
                id = "adj_11", workspaceId = wsId, revision = 11L,
                beforePaise = 119_000L, deltaPaise = -69_000L, afterPaise = 50_000L,
                reason = "Drawer mismatch adjustment", actorUid = creatorUid, actorName = "Muniyappan",
                confirmedAt = dec15 + 3_600_000L
            )
        )
        val cashState = CashBalanceState(
            workspaceId = wsId, enabled = true, loaded = true, confirmed = true,
            totalAdjustmentPaise = -69_000L, revision = 11L, edits = edits
        )
        return ReportingSnapshotInput(
            workspaceId = wsId,
            businessName = "PMS",
            isTamil = isTamil,
            jobs = jobs,
            payments = payments,
            customers = listOf(
                CustomerEntity(
                    id = 1L, workspaceId = wsId, name = "Farmer Selvam", phone = "9842799999",
                    totalBilled = 40_000.0, totalPaid = 32_900.0, balanceDue = 7_100.0, isSynced = true
                )
            ),
            expenses = expenses,
            withdrawals = withdrawals,
            partners = partners,
            workspaceMembers = members,
            cashBalanceState = cashState,
            openingBalanceBasis = OpeningBalanceBasis.Unknown
        )
    }

    // =========================================================================
    // TEST 1: EXACT PAISE RECONCILIATION (AvailableBalanceBreakdown)
    // =========================================================================
    @Test
    fun availableBalanceBreakdownReconcilesBusinessProfitToAvailableCashAtExactPaise() {
        val input = buildReferenceSnapshotInput()
        val projection = UnifiedCashProjection.project(wsId, baseCalculatedCash = 1_190.0, cashState = input.cashBalanceState)
        val homeBreakdown = UnifiedCashProjection.buildAvailableBalanceBreakdown(
            workspaceId = wsId,
            jobs = input.jobs,
            payments = input.payments,
            expenses = input.expenses,
            withdrawals = input.withdrawals,
            cashProjection = projection
        )

        assertTrue(homeBreakdown.reconcilesExactly)
        assertEquals(0L, homeBreakdown.reconciliationDeltaPaise)
        assertEquals(32_900.0, homeBreakdown.totalCollected, 0.001)
        assertEquals(30_900.0, homeBreakdown.cashCollected, 0.001)
        assertEquals(2_000.0, homeBreakdown.digitalReceipts, 0.001)
        assertEquals(2_110.0, homeBreakdown.totalOperatingExpenses, 0.001)
        assertEquals(30_790.0, homeBreakdown.businessProfit, 0.001)
        assertEquals(900.0, homeBreakdown.personallyPaidExpenses, 0.001)
        assertEquals(28_500.0, homeBreakdown.partnerWithdrawals, 0.001)
        assertEquals(-690.0, homeBreakdown.cashAdjustments, 0.001)
        assertEquals(500.0, homeBreakdown.calculatedAvailableCash, 0.001)

        // Statement & Balance Sheet breakdown match Home breakdown identically for Overall
        val overallStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.overall())
        val stmtBreakdown = UnifiedCashProjection.breakdownFromStatement(overallStmt)
        assertTrue(stmtBreakdown.reconcilesExactly)
        assertEquals(0L, stmtBreakdown.reconciliationDeltaPaise)
        assertEquals(500.0, stmtBreakdown.calculatedAvailableCash, 0.001)
        assertEquals(30_790.0, stmtBreakdown.businessProfit, 0.001)

        val bs = ReportingProjectionEngine.projectBalanceSheet(input, ReportPeriodMode.MONTH_YEAR)
        val bsBreakdown = UnifiedCashProjection.breakdownFromBalanceSheet(bs)
        assertTrue(bsBreakdown.reconcilesExactly)
        assertEquals(0L, bsBreakdown.reconciliationDeltaPaise)
        assertEquals(500.0, bsBreakdown.calculatedAvailableCash, 0.001)

        // Fractional paise stress test (1234.56 + 789.45)
        val fractionalPayment = input.payments.first().copy(id = 99L, amount = 1234.56)
        val fractionalExpense = input.expenses.first().copy(id = 99L, amount = 345.67, paidBy = "Business Paid")
        val fractionalProjection = UnifiedCashProjection.project(
            wsId, baseCalculatedCash = 1234.56 - 345.67,
            cashState = CashBalanceState(workspaceId = wsId, enabled = true, loaded = true, confirmed = true)
        )
        val fracBreakdown = UnifiedCashProjection.buildAvailableBalanceBreakdown(
            workspaceId = wsId,
            jobs = emptyList(),
            payments = listOf(fractionalPayment),
            expenses = listOf(fractionalExpense),
            withdrawals = emptyList(),
            cashProjection = fractionalProjection
        )
        assertTrue(fracBreakdown.reconcilesExactly)
        assertEquals(0L, fracBreakdown.reconciliationDeltaPaise)
        assertEquals(888.89, fracBreakdown.calculatedAvailableCash, 0.001)
    }

    // =========================================================================
    // TEST 2: SIMPLIFIED HOME CASH CARD & VIEW BALANCE DETAILS ACCORDION
    // =========================================================================
    @Test
    fun homeCashCardHidesConfirmCashAndExpandsViewBalanceDetailsCorrectly() {
        val input = buildReferenceSnapshotInput()
        val projection = UnifiedCashProjection.project(wsId, baseCalculatedCash = 1_190.0, cashState = input.cashBalanceState)
        val breakdown = UnifiedCashProjection.buildAvailableBalanceBreakdown(
            workspaceId = wsId,
            jobs = input.jobs,
            payments = input.payments,
            expenses = input.expenses,
            withdrawals = input.withdrawals,
            cashProjection = projection
        )
        var collectionsClicked = false
        var expensesClicked = false
        var withdrawalsClicked = false
        var historyClicked = false

        compose.setContent {
            MyApplicationTheme {
                HomeScreen(
                    settings = settingsEn,
                    totalRecorded = 40_000.0,
                    totalPending = 7_100.0,
                    totalCustomerDue = 7_100.0,
                    availableBalance = projection.authoritativeAvailableCash,
                    cashProjection = projection,
                    balanceBreakdown = breakdown,
                    canManageCash = true,
                    onAdjustCash = {},
                    onOpenCashHistory = { historyClicked = true },
                    onOpenCollectionsReport = { collectionsClicked = true },
                    onOpenExpensesReport = { expensesClicked = true },
                    onOpenWithdrawalsReport = { withdrawalsClicked = true },
                    recentJobs = emptyList(),
                    recordedJobCount = 1,
                    recordedCustomerCount = 1,
                    isOwner = true,
                    currentUid = creatorUid,
                    workspaceMembers = members,
                    authenticatedUserName = "Muniyappan",
                    authenticatedUserRole = "OWNER",
                    onDeleteJob = {}
                )
            }
        }

        // Phase 4 assertions: Confirm Cash & Physical cash not confirmed removed
        compose.onNodeWithTag("home_available_cash_amount").assertTextEquals("₹500")
        compose.onNodeWithText("Calculated from saved records").assertIsDisplayed()
        compose.onNodeWithTag("btn_confirm_cash_balance").assertDoesNotExist()
        compose.onNodeWithText("Confirm Cash").assertDoesNotExist()
        compose.onNodeWithText("Physical cash not confirmed").assertDoesNotExist()
        compose.onNodeWithTag("home_last_confirmed_cash").assertDoesNotExist()
        compose.onNodeWithTag("btn_adjust_cash_balance").assertIsDisplayed()
        compose.onNodeWithTag("btn_cash_change_history").assertIsDisplayed()

        // Phase 3 assertions: View Balance Details collapsed by default, then expands cleanly
        compose.onNodeWithTag("view_balance_details_toggle").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("view_balance_details_panel").assertDoesNotExist()
        captureIfDirConfigured("cx_01_home_collapsed.png")

        compose.onNodeWithTag("view_balance_details_toggle").performClick()
        compose.onNodeWithTag("view_balance_details_panel").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("= Business Profit", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Digital receipts", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Personally paid expenses", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("− Partner Withdrawal").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cash adjustments", substring = true).performScrollTo().assertIsDisplayed()
        captureIfDirConfigured("cx_02_home_expanded_details.png")

        // Verify navigation chips work
        compose.onNodeWithTag("balance_detail_link_collections").performScrollTo().performClick()
        compose.onNodeWithTag("balance_detail_link_expenses").performScrollTo().performClick()
        compose.onNodeWithTag("balance_detail_link_withdrawals").performScrollTo().performClick()
        compose.onNodeWithTag("balance_detail_link_history").performScrollTo().performClick()
        assertTrue(collectionsClicked)
        assertTrue(expensesClicked)
        assertTrue(withdrawalsClicked)
        assertTrue(historyClicked)
    }

    // =========================================================================
    // TEST 3: SEPARATED ADJUST CASH & READ-ONLY HISTORY WORKFLOWS
    // =========================================================================
    @Test
    fun adjustCashDialogIsFocusedWithoutHistoryOrConfirmCash() {
        val input = buildReferenceSnapshotInput()
        var savedTarget: Long? = null

        compose.setContent {
            MyApplicationTheme {
                AdjustCashBalanceDialog(
                    state = input.cashBalanceState,
                    calculatedBalance = 1_190.0,
                    isTamil = false,
                    online = true,
                    onDismiss = {},
                    onSave = { target, _, _, _, _, onDone ->
                        savedTarget = target
                        onDone(null)
                    }
                )
            }
        }
        compose.onNodeWithTag("adjust_cash_balance_dialog").assertIsDisplayed()
        compose.onNodeWithTag("cash_adjustment_history_dialog").assertDoesNotExist()
        compose.onNodeWithTag("btn_confirm_cash_balance").assertDoesNotExist()
        compose.onNodeWithTag("cash_balance_amount").performTextReplacement("750.50")
        compose.onNodeWithTag("cash_reason_chip_counting_correction").performScrollTo().performClick()
        compose.onNodeWithTag("cash_balance_save").assertIsEnabled().performClick()
        assertEquals(75_050L, savedTarget)
        captureIfDirConfigured("cx_03_adjust_cash_dialog.png", isDialog = true)
    }

    @Test
    fun cashHistoryDialogIsStrictlyReadOnlyWithZeroEditControls() {
        val input = buildReferenceSnapshotInput()
        compose.setContent {
            MyApplicationTheme {
                CashAdjustmentHistoryDialog(
                    state = input.cashBalanceState,
                    calculatedBalance = 1_190.0,
                    isTamil = false,
                    onDismiss = {}
                )
            }
        }
        compose.onNodeWithTag("cash_adjustment_history_dialog").assertIsDisplayed()
        compose.onNodeWithText("Drawer mismatch adjustment").assertIsDisplayed()
        compose.onNodeWithTag("cash_balance_amount").assertDoesNotExist()
        compose.onNodeWithTag("cash_balance_save").assertDoesNotExist()
        compose.onNodeWithTag("btn_confirm_cash_balance").assertDoesNotExist()
        captureIfDirConfigured("cx_04_cash_history_readonly_dialog.png", isDialog = true)
    }

    // =========================================================================
    // TEST 4: SIMPLIFIED REPORTS (OVERVIEW, MONTHLY STATEMENT, BALANCE SHEET, MENU)
    // =========================================================================
    @Test
    fun reportMenuPreservesFamiliarLabelsAndUpdatedMonthlyStatementSubtitle() {
        val input = buildReferenceSnapshotInput()
        compose.setContent {
            MyApplicationTheme {
                ReportScreen(
                    currentSubPage = ReportSubPage.MENU,
                    onSubPageSelected = {},
                    settings = settingsEn,
                    expenses = input.expenses,
                    jobs = input.jobs,
                    customers = input.customers,
                    withdrawals = input.withdrawals,
                    partners = input.partners,
                    tractors = emptyList(),
                    totalSales = 40_000.0,
                    totalExpenses = 2_110.0,
                    netBalance = 30_790.0,
                    availableAmount = 500.0,
                    totalWithdrawn = 28_500.0,
                    onAddExpense = {},
                    onUpdateExpense = {},
                    onDeleteExpense = {},
                    onAddWithdrawal = {},
                    onDeleteWithdrawal = {},
                    isOwner = true,
                    actorName = "Muniyappan",
                    currentUid = creatorUid,
                    workspaceMembers = members,
                    payments = input.payments,
                    cashBalanceState = input.cashBalanceState
                )
            }
        }
        compose.onNodeWithText("Profit summary, cash movement & partner accounts").assertIsDisplayed()
        compose.onNodeWithText("Withdrawal").assertExists()
        compose.onNodeWithText("Balance Sheet").assertExists()
    }

    @Test
    fun businessOverviewShowsSingleBusinessProfitClarifiedDriverSubtitleAndViewBalanceDetails() {
        val input = buildReferenceSnapshotInput()
        compose.setContent {
            MyApplicationTheme {
                BusinessOverviewScreen(
                    settings = settingsEn,
                    jobs = input.jobs,
                    expenses = input.expenses,
                    withdrawals = input.withdrawals,
                    partners = input.partners,
                    workspaceMembers = members,
                    customers = input.customers,
                    payments = input.payments,
                    initialScope = FinancialScope(mode = FinancialScopeMode.MONTHLY, year = 2025, month = 12, workspaceId = wsId),
                    isOwner = true,
                    currentUid = creatorUid,
                    cashBalanceState = input.cashBalanceState
                )
            }
        }
        compose.onNodeWithText("Period Cash Net").assertDoesNotExist()
        compose.onNodeWithText("Cash Received Less Business-Paid Expenses").assertDoesNotExist()
        compose.onAllNodesWithText("Business Profit", useUnmergedTree = true).onFirst().assertExists()
        compose.onNodeWithText("Cash-Only vs Total Operating Net").assertDoesNotExist()
        compose.onNodeWithTag("view_balance_details_toggle").assertExists()
        compose.onNodeWithText("Recorded work value by driver / operator (not personal payout)").assertExists()
        compose.onNodeWithText("Muniyappan (Owner)").assertDoesNotExist()
    }

    @Test
    fun monthlyStatementOverallOmitsOpeningCashUsesBusinessProfitAndPartnerRole() {
        val input = buildReferenceSnapshotInput()
        compose.setContent {
            MyApplicationTheme {
                MonthlyBusinessStatementScreen(
                    snapshotInput = input,
                    initialPeriodSpec = ReportPeriodSpec.overall()
                )
            }
        }
        compose.onNodeWithTag("monthly_business_statement_list")
            .performScrollToNode(hasTestTag("statement_business_profit"))
        compose.onNodeWithTag("statement_business_profit").assertExists()
        compose.onNodeWithTag("statement_cash_only_net").assertDoesNotExist()
        compose.onNodeWithTag("monthly_business_statement_list")
            .performScrollToNode(hasTestTag("statement_cash_reconciliation_card"))
        compose.onNodeWithTag("statement_opening_cash").assertDoesNotExist()
        compose.onNodeWithTag("view_balance_details_toggle").assertExists()
        compose.onNodeWithTag("monthly_business_statement_list")
            .performScrollToNode(hasTestTag("statement_partners_card"))
        compose.onNodeWithText("Muniyappan (Partner)").assertIsDisplayed()
        compose.onNodeWithText("Muniyappan (Owner)").assertDoesNotExist()
        captureIfDirConfigured("cx_05_monthly_statement_overall.png")
    }

    @Test
    fun balanceSheetOverallOmitsOpeningCashShowsBusinessProfitAndViewBalanceDetails() {
        val input = buildReferenceSnapshotInput()
        compose.setContent {
            MyApplicationTheme {
                BalanceSheetTab(
                    settings = settingsEn,
                    jobs = input.jobs,
                    expenses = input.expenses,
                    withdrawals = input.withdrawals,
                    partners = input.partners,
                    workspaceMembers = members,
                    customers = input.customers,
                    payments = input.payments,
                    cashBalanceState = input.cashBalanceState
                )
            }
        }
        compose.onNodeWithTag("balance_summary_card").assertExists()
        compose.onNodeWithText("Net Balance:").assertExists()
        compose.onNodeWithText("Business Profit").assertDoesNotExist()
        compose.onNodeWithText("Cash Details").assertDoesNotExist()
        compose.onNodeWithTag("screen_balance_sheet")
            .performScrollToNode(hasTestTag("balance_available_business_card"))
        compose.onNodeWithTag("balance_available_business_amount").assertExists()
        compose.onNodeWithText("Opening Cash").assertDoesNotExist()
        compose.onNodeWithText("Cash received less business-paid expenses").assertDoesNotExist()
        compose.onNodeWithTag("view_balance_details_toggle").assertExists()
        compose.onNodeWithTag("view_balance_details_panel").assertDoesNotExist()
        captureIfDirConfigured("cx_06_balance_sheet_overall.png")
    }

    // =========================================================================
    // TEST 5: CREATOR-ONLY NOTIFICATION CONTROL (ALL CRITICAL GATES)
    // =========================================================================
    @Test
    fun nonCreatorTopHeaderHidesNotificationBellAndUnreadBadge() {
        compose.setContent {
            MyApplicationTheme {
                AppTopHeader(
                    settings = settingsEn,
                    isSyncing = false,
                    showNotificationBell = false,
                    notificationUnreadCount = 5,
                    onNotificationBellClick = {}
                )
            }
        }
        compose.onNodeWithTag("notification_bell_button").assertDoesNotExist()
        compose.onNodeWithTag("notification_unread_badge", useUnmergedTree = true).assertDoesNotExist()
        captureIfDirConfigured("cx_07_partner_header_no_bell.png")
    }

    @Test
    fun businessNotificationsAreStrictlyRestrictedToOriginalWorkspaceCreator() = runBlocking {
        // 1. Policy checks across Creator, Invited Partner, Operator, and spoofed role
        val workspace = Workspace(workspaceId = wsId, name = "PMS", ownerUid = creatorUid, accessRole = "OWNER")
        val secondPartnerWs = Workspace(workspaceId = "ws_other_partner", name = "Other Biz", ownerUid = "uid_someone_else", accessRole = "PARTNER")

        assertTrue(OwnerActivityPolicy.isOriginalWorkspaceCreator(creatorUid, wsId, workspace, RoleUtils.ROLE_OWNER))
        assertFalse(OwnerActivityPolicy.isOriginalWorkspaceCreator(partnerUid, wsId, workspace, RoleUtils.ROLE_PARTNER))
        assertFalse(OwnerActivityPolicy.isOriginalWorkspaceCreator(operatorUid, wsId, workspace, RoleUtils.ROLE_OPERATOR))
        // Even if someone passes ROLE_OWNER with a non-creator UID, ownerUid check blocks it
        assertFalse(OwnerActivityPolicy.isOriginalWorkspaceCreator(partnerUid, wsId, workspace, RoleUtils.ROLE_OWNER))
        // Switching to a workspace owned by someone else returns false
        assertFalse(OwnerActivityPolicy.isOriginalWorkspaceCreator(creatorUid, secondPartnerWs.workspaceId, secondPartnerWs, RoleUtils.ROLE_PARTNER))
        // Blank UID / blank workspace / logged-out returns false
        assertFalse(OwnerActivityPolicy.isOriginalWorkspaceCreator(null, wsId, workspace, RoleUtils.ROLE_OWNER))
        assertFalse(OwnerActivityPolicy.isOriginalWorkspaceCreator(creatorUid, "", workspace, RoleUtils.ROLE_OWNER))

        // 2. Push notification destination matching blocks non-creators
        val dest = OwnerActivityDestination(creatorUid, wsId, "a".repeat(64))
        assertTrue(dest.matches(creatorUid, wsId, originalOwner = true))
        assertFalse(dest.matches(creatorUid, wsId, originalOwner = false))
        assertFalse(dest.matches(partnerUid, wsId, originalOwner = false))

        // 3. Creator top header displays bell + unread badge
        compose.setContent {
            MyApplicationTheme {
                AppTopHeader(
                    settings = settingsEn,
                    isSyncing = false,
                    showNotificationBell = true,
                    notificationUnreadCount = 5,
                    onNotificationBellClick = {}
                )
            }
        }
        compose.onNodeWithTag("notification_bell_button").assertIsDisplayed()
        compose.onNodeWithTag("notification_unread_badge", useUnmergedTree = true).assertExists()

        // 4. Repository + DAO gating: non-creators get empty notification streams and cannot mark notifications read
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = WorkspaceRepository(context, db, FirestoreRepository(context))
            val notif = AppNotificationEntity(
                id = "notif_creator_1",
                workspaceId = wsId,
                operationId = "op_1",
                recipientUid = creatorUid,
                targetAudience = AppNotificationEntity.AUDIENCE_OWNER_ONLY,
                actorUid = partnerUid,
                actorName = "Perumal",
                eventType = AppNotificationEntity.EVENT_JOB_CREATED,
                entityType = "JOB",
                entityId = 1L,
                amount = 1500.0,
                counterpartyName = "Farmer",
                createdAt = System.currentTimeMillis(),
                isRead = false
            )
            db.appNotificationDao().upsertPreservingReadState(listOf(notif))

            // DAO directly isolates notifications to creator UID + isOwner == true
            val daoCreatorVisible = db.appNotificationDao().observeVisibleNotifications(wsId, creatorUid, true).first()
            assertEquals(1, daoCreatorVisible.size)
            assertTrue(db.appNotificationDao().observeVisibleNotifications(wsId, partnerUid, false).first().isEmpty())
            assertTrue(db.appNotificationDao().observeVisibleNotifications(wsId, partnerUid, true).first().isEmpty())

            // WorkspaceRepository denies getVisibleNotificationsFlow, markNotificationRead, markAllNotificationsRead for non-creator
            assertTrue(repo.getVisibleNotificationsFlow(wsId, partnerUid, isOwner = false).first().isEmpty())
            repo.markNotificationRead(wsId, notif.id)
            repo.markAllNotificationsRead(wsId)
            // Creator's unread notification remains unread because non-creator is gated out
            val afterNonCreatorAttempt = db.appNotificationDao().observeVisibleNotifications(wsId, creatorUid, true).first()
            assertEquals(1, afterNonCreatorAttempt.size)
            assertFalse(afterNonCreatorAttempt.first().isRead)
        } finally {
            db.close()
        }
    }

    // =========================================================================
    // TEST 6: PDF & EXCEL EXPORTS ALIGNMENT + TAMIL PARTNERSHIP ROLE
    // =========================================================================
    @Test
    fun pdfAndExcelExportsUseBusinessProfitOmitDualCashNetAndPreserveTamilPartnerLabel() {
        val inputEn = buildReferenceSnapshotInput(isTamil = false)
        val stmtEn = ReportingProjectionEngine.projectMonthlyBusinessStatement(inputEn, ReportPeriodSpec.overall())
        val overviewEn = ReportingProjectionEngine.projectBusinessOverview(
            inputEn,
            FinancialScope(mode = FinancialScopeMode.OVERALL, workspaceId = wsId)
        )
        val balanceEn = ReportingProjectionEngine.projectBalanceSheet(inputEn, ReportPeriodMode.MONTH_YEAR)

        // Monthly Statement PDF & Excel
        PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(context, settingsEn, stmtEn)!!
        val monthlyPdfText = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.allDrawnTexts }.joinToString("\n")
        assertTrue(monthlyPdfText.contains("Business Profit"))
        assertTrue(monthlyPdfText.contains("Muniyappan (Partner)"))
        assertFalse(monthlyPdfText.contains("Muniyappan (Owner)"))
        assertFalse(monthlyPdfText.contains("Cash Received Less Business-Paid Expenses"))

        val monthlyXlsx = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, settingsEn, stmtEn)!!
        val monthlyWb = ExcelWorkbookEngine.readWorkbook(monthlyXlsx)
        val summaryTexts = monthlyWb.sheetByName("1. Business Summary")!!.allTextValues()
        assertTrue(summaryTexts.contains("Business Profit"))
        assertFalse(summaryTexts.contains("Cash Received Less Business-Paid Expenses"))
        assertFalse(summaryTexts.contains("Opening Cash"))
        val cashSheetTexts = monthlyWb.sheetByName("8. Cash Reconciliation")!!.allTextValues()
        assertFalse(cashSheetTexts.contains("1. Opening Cash"))
        val partnerSheetTexts = monthlyWb.sheetByName("7. Partner Accounts")!!.allTextValues()
        assertTrue(partnerSheetTexts.contains("Partner"))
        assertFalse(partnerSheetTexts.contains("Owner"))

        // Business Overview & Balance Sheet PDFs
        PdfGeneratorHelper.generateBusinessOverviewPdf(context, settingsEn, overviewEn)!!
        val overviewPdfText = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.allDrawnTexts }.joinToString("\n")
        assertTrue(overviewPdfText.contains("Business Profit"))
        assertFalse(overviewPdfText.contains("Cash Received Less Business-Paid Expenses"))
        assertFalse(overviewPdfText.contains("Muniyappan (Owner)"))

        PdfGeneratorHelper.generateBalanceSheetPdf(
            context = context,
            settings = settingsEn,
            totalSales = balanceEn.profitability.totalCollections,
            totalExpenses = balanceEn.profitability.totalOperatingExpensesNet,
            netBalance = balanceEn.profitability.totalOperatingNet,
            periodSummary = emptyList(),
            balanceSheetSnapshot = balanceEn
        )!!
        val balancePdfText = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.allDrawnTexts }.joinToString("\n")
        assertTrue(balancePdfText.contains("Work Billed"))
        assertTrue(balancePdfText.contains("Amount Received"))
        assertTrue(balancePdfText.contains("Net Balance"))
        assertTrue(balancePdfText.contains("Available Business Balance"))
        assertFalse(balancePdfText.contains("Cash Received Less Business-Paid Expenses"))

        // Tamil Excel verification ("பங்குதாரர்", never "உரிமையாளர்", in multi-partner workspace)
        val inputTa = buildReferenceSnapshotInput(isTamil = true)
        val stmtTa = ReportingProjectionEngine.projectMonthlyBusinessStatement(inputTa, ReportPeriodSpec.overall())
        val taXlsx = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, settingsTa, stmtTa)!!
        val taWb = ExcelWorkbookEngine.readWorkbook(taXlsx)
        val taPartnerTexts = taWb.sheetByName("7. Partner Accounts")!!.allTextValues()
        assertTrue(taPartnerTexts.contains("பங்குதாரர்"))
        assertFalse(taPartnerTexts.contains("உரிமையாளர்"))
    }
}
