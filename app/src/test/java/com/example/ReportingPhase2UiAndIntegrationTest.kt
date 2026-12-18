package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.auth.AuthorizationManager
import com.example.data.entity.*
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.WorkspaceMember
import com.example.data.reporting.*
import com.example.ui.components.ReportDateFilterControl
import com.example.ui.components.ReportPeriodDialog
import com.example.ui.screens.report.*
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.util.FinancialScope
import com.example.ui.util.FinancialScopeMode
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.ReportPeriod
import com.example.ui.util.reportDay
import com.example.ui.viewmodel.ReportSubPage
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp", application = LedgerUiTestApplication::class)
class ReportingPhase2UiAndIntegrationTest {

    @get:Rule
    val compose = createComposeRule()

    private val originalTz: TimeZone = TimeZone.getDefault()
    private val ws = "ws_phase2"

    @After
    fun tearDown() {
        TimeZone.setDefault(originalTz)
    }

    private fun at(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private val owner = WorkspaceMember(uid = "owner_1", workspaceId = ws, role = "OWNER", status = "ACTIVE", displayName = "Thiru Owner")
    private val partner = WorkspaceMember(uid = "partner_1", workspaceId = ws, role = "PARTNER", status = "ACTIVE", displayName = "Murugan Partner")
    private val operatorMember = WorkspaceMember(uid = "op_1", workspaceId = ws, role = "OPERATOR", status = "ACTIVE", displayName = "Ravi Operator")
    private val settingsEn = AppSettingsEntity(workspaceId = ws, businessName = "Cauvery Tractors", ownerName = "Thiru Owner", activePartnerName = "Thiru Owner", language = "EN")
    private val settingsTa = settingsEn.copy(language = "TA")
    private val partners = listOf(
        PartnerEntity(id = 1, workspaceId = ws, name = "Thiru Owner", phone = "", firebaseUid = "owner_1"),
        PartnerEntity(id = 2, workspaceId = ws, name = "Murugan Partner", phone = "", firebaseUid = "partner_1")
    )
    private val allocations = mapOf("owner_1" to 60, "partner_1" to 40)

    private fun job(
        id: Long,
        workAt: Long,
        billed: Double,
        paid: Double = 0.0,
        customerId: Long = 10L,
        customerName: String = "Selvam Farms",
        entryForUid: String = "owner_1",
        financialAttrUid: String = entryForUid,
        isSynced: Boolean = true,
        workspaceId: String = ws
    ) = JobEntryEntity(
        id = id,
        workspaceId = workspaceId,
        customerId = customerId,
        customerName = customerName,
        operatorName = "Thiru Owner",
        tractorLabel = "JD 5050D",
        tractorId = 1L,
        workType = "Rotavator",
        startTimeMillis = workAt,
        endTimeMillis = workAt + 3_600_000L,
        durationMinutes = 60L,
        totalAmount = billed,
        amountReceived = paid,
        pendingAmount = (billed - paid).coerceAtLeast(0.0),
        addedByPartner = "Thiru Owner",
        createdAt = workAt,
        createdByUid = "owner_1",
        entryForUid = entryForUid,
        financialAttributionUid = financialAttrUid,
        isSynced = isSynced
    )

    private fun payment(
        id: Long,
        collectedAt: Long,
        amount: Double,
        jobId: Long = 1L,
        customerId: Long = 10L,
        customerName: String = "Selvam Farms",
        method: String = "Cash",
        status: String = "ACTIVE",
        isSynced: Boolean = true,
        workspaceId: String = ws
    ) = PaymentEntity(
        id = id,
        workspaceId = workspaceId,
        jobEntryId = jobId,
        customerId = customerId,
        customerName = customerName,
        tractorLabel = "JD 5050D",
        amount = amount,
        paymentMethod = method,
        collectedByUid = "owner_1",
        collectedByName = "Thiru Owner",
        collectedByRole = "Owner",
        collectedAt = collectedAt,
        status = status,
        isSynced = isSynced,
        createdAt = collectedAt
    )

    private fun expense(
        id: Long,
        dateAt: Long,
        amount: Double,
        paidBy: String = "Business Paid",
        paidByUid: String = "owner_1",
        type: String = "Diesel",
        isSynced: Boolean = true,
        workspaceId: String = ws
    ) = ExpenseEntity(
        id = id,
        workspaceId = workspaceId,
        expenseType = type,
        amount = amount,
        tractorLabel = "JD 5050D",
        operatorName = "Thiru Owner",
        addedByPartner = "Thiru Owner",
        dateTimestamp = dateAt,
        createdAt = dateAt,
        paidBy = paidBy,
        paidByUid = paidByUid,
        paidByPartner = if (paidBy == "I Paid") "Murugan Partner" else "",
        isSynced = isSynced
    )

    private fun withdrawal(
        id: Long,
        atMillis: Long,
        targetUid: String,
        amount: Double,
        category: String = "Withdrawal",
        isSynced: Boolean = true,
        workspaceId: String = ws
    ) = WithdrawalEntity(
        id = id,
        workspaceId = workspaceId,
        partnerId = 1L,
        partnerName = if (targetUid == "owner_1") "Thiru Owner" else "Murugan Partner",
        amount = amount,
        category = category,
        timestamp = atMillis,
        createdAt = atMillis,
        targetPartnerUid = targetUid,
        isSynced = isSynced
    )

    @Test
    fun scenario01_crossMonthJobInNovPaidInDecMatchesAcrossStatementOverviewBalanceSheetAndCollections() {
        val novWork = at("2025-11-15T06:00:00Z")
        val decPay = at("2025-12-05T06:00:00Z")
        val jobsList = listOf(job(1L, novWork, 15000.0, paid = 9000.0))
        val paymentsList = listOf(payment(101L, decPay, 9000.0, jobId = 1L, method = "Cash"))
        val customersList = listOf(CustomerEntity(id = 10L, workspaceId = ws, name = "Selvam Farms", phone = "", totalBilled = 15000.0, totalPaid = 9000.0, balanceDue = 6000.0))

        val input = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = settingsEn.businessName,
            currency = "₹",
            jobs = jobsList,
            payments = paymentsList,
            customers = customersList,
            partners = partners,
            workspaceMembers = listOf(owner, partner),
            profitShareAllocations = allocations
        )

        // MonthlyBusinessStatementScreen for Dec 2025: Work Billed ₹0, Total Collected ₹9,000
        compose.setContent {
            MyApplicationTheme {
                MonthlyBusinessStatementScreen(
                    snapshotInput = input,
                    initialPeriodSpec = ReportPeriodSpec.forMonth(2025, 12)
                )
            }
        }
        compose.onNodeWithTag("statement_period_selector").assertTextContains("December 2025", substring = true)
        compose.onNodeWithTag("monthly_business_statement_list").performScrollToNode(hasTestTag("statement_work_collections_card"))
        compose.onNode(hasTestTag("statement_work_collections_card") and hasAnyDescendant(hasText("₹0", substring = true))).assertExists()
        compose.onNode(hasTestTag("statement_work_collections_card") and hasAnyDescendant(hasText("₹9,000", substring = true))).assertExists()

        // BusinessOverviewScreen scoped to Dec 2025
        val decProjection = ReportingProjectionEngine.projectBusinessOverview(
            input = input,
            scope = FinancialScope(mode = FinancialScopeMode.MONTHLY, year = 2025, month = 12, workspaceId = ws)
        )
        assertEquals(0.0, decProjection.statement.workSummary.totalWorkBilled, 0.01)
        assertEquals(9000.0, decProjection.statement.collectionSummary.datedTotalCollected, 0.01)
        assertEquals(9000.0, decProjection.statement.profitability.cashOnlyNet, 0.01)
    }

    @Test
    fun scenario02_istBoundaryMidnightUtcVsIstRespectsIstCalendarMonthAcrossScreens() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        // 2025-11-30T18:45:00Z == 2025-12-01 00:15 IST (belongs to Dec 2025 in IST, Nov 2025 in UTC!)
        val decIstMidnightPlus15 = at("2025-11-30T18:45:00Z")
        val input = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = settingsEn.businessName,
            jobs = listOf(job(1L, decIstMidnightPlus15, 7000.0, paid = 7000.0)),
            payments = listOf(payment(1L, decIstMidnightPlus15, 7000.0)),
            workspaceMembers = listOf(owner)
        )
        val novSnapshot = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forMonth(2025, 11))
        val decSnapshot = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forMonth(2025, 12))
        assertEquals(0.0, novSnapshot.workSummary.totalWorkBilled, 0.01)
        assertEquals(7000.0, decSnapshot.workSummary.totalWorkBilled, 0.01)
        assertEquals(7000.0, decSnapshot.collectionSummary.datedTotalCollected, 0.01)

        // Yearly 2025 check in MonthlyBusinessStatementScreen
        compose.setContent {
            MyApplicationTheme {
                MonthlyBusinessStatementScreen(
                    snapshotInput = input,
                    initialPeriodSpec = ReportPeriodSpec.forYear(2025)
                )
            }
        }
        compose.onNodeWithTag("statement_period_selector").assertTextContains("2025", substring = true)
        compose.onNodeWithTag("monthly_business_statement_list").performScrollToNode(hasTestTag("statement_profitability_card"))
        compose.onNode(hasTestTag("statement_profitability_card") and hasAnyDescendant(hasText("₹7,000", substring = true))).assertExists()
    }

    @Test
    fun scenario03_personallyFundedIPaidExpenseReducesOperatingNetNotBusinessCashAndFiltersOnExpensesTab() {
        val decDate = at("2025-12-10T06:00:00Z")
        val expList = listOf(
            expense(1L, decDate, 2000.0, paidBy = "Business Paid"),
            expense(2L, decDate, 1500.0, paidBy = "I Paid", paidByUid = "partner_1")
        )
        val payList = listOf(payment(1L, decDate, 10000.0, method = "Cash"))
        val jobsList = listOf(job(1L, decDate, 10000.0, paid = 10000.0))

        val input = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = settingsEn.businessName,
            jobs = jobsList,
            payments = payList,
            expenses = expList,
            partners = partners,
            workspaceMembers = listOf(owner, partner),
            profitShareAllocations = allocations
        )
        val stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forMonth(2025, 12))
        // Cash-Only Net = 10,000 - 2,000 = 8,000; Total Operating Net = 10,000 - 3,500 = 6,500
        assertEquals(8000.0, stmt.profitability.cashOnlyNet, 0.01)
        assertEquals(6500.0, stmt.profitability.totalOperatingNet, 0.01)

        // Render ExpensesTab & test funding source chips (Business Paid vs I Paid)
        compose.setContent {
            MyApplicationTheme {
                ExpensesTab(
                    settings = settingsEn,
                    expenses = expList,
                    jobs = jobsList,
                    tractors = emptyList(),
                    partners = partners,
                    workspaceMembers = listOf(owner, partner),
                    isOwner = true,
                    currentUid = "owner_1",
                    onAddExpense = {},
                    onUpdateExpense = {},
                    onDeleteExpense = {}
                )
            }
        }
        val list = compose.onNodeWithTag("expense_report_list")
        list.performScrollToNode(hasTestTag("expense_funding_chip_PERSONAL"))
        compose.onNodeWithTag("expense_funding_chip_PERSONAL").performClick()
        list.performScrollToNode(hasTestTag("expense_item_2"))
        compose.onNodeWithTag("expense_item_2").assertExists()
        compose.onNodeWithTag("expense_item_1").assertDoesNotExist()
    }

    @Test
    fun scenario04_withdrawalTabDateFilterDoesNotChangeCumulativePartnerEntitlement() {
        val nov = at("2025-11-12T06:00:00Z")
        val dec = at("2025-12-12T06:00:00Z")
        val jobsList = listOf(job(1L, nov, 10000.0, paid = 10000.0))
        val withdrawalsList = listOf(
            withdrawal(1L, nov, "partner_1", 1000.0),
            withdrawal(2L, dec, "partner_1", 500.0)
        )

        compose.setContent {
            MyApplicationTheme {
                WithdrawalTab(
                    settings = settingsEn,
                    withdrawals = withdrawalsList,
                    partners = partners,
                    availableAmount = 8500.0,
                    totalWithdrawn = 1500.0,
                    onAddWithdrawal = {},
                    onDeleteWithdrawal = {},
                    jobs = jobsList,
                    workspaceMembers = listOf(owner, partner),
                    isOwner = true,
                    currentUserName = "Thiru Owner",
                    currentUid = "owner_1",
                    profitShareAllocations = allocations,
                    currentRole = "Owner"
                )
            }
        }
        val list = compose.onNodeWithTag("withdrawal_report_list")
        list.performScrollToNode(hasTestTag("withdrawal_cumulative_entitlement_note"))
        compose.onNodeWithTag("withdrawal_cumulative_entitlement_note").assertExists()
        // Partner 1 cumulative share is 40% of 10,000 = ₹4,000, taken ₹1,500, remaining ₹2,500 ("Get ₹2,500")
        list.performScrollToNode(hasText("Get ₹2,500"))
        compose.onNodeWithText("Get ₹2,500").assertExists()

        // Filter withdrawals to December 2025 -> filtered records drop to 1 (₹500), yet Partner entitlement stays "Get ₹2,500"
        list.performScrollToNode(hasText("Filter Records"))
        compose.onNodeWithText("Filter Records").performClick()
        list.performScrollToNode(hasTestTag("report_date_filter"))
        compose.onNodeWithTag("report_date_filter").performClick()
        compose.onNodeWithTag("report_period_MONTH_YEAR").performClick()
        // Pick December 2025 using year/month controls
        val nowYear = ReportTimeZone.currentDate().first
        var targetY = nowYear
        while (targetY > 2025) {
            compose.onNodeWithTag("report_previous_year").performClick()
            targetY--
        }
        compose.onNodeWithTag("report_month_11").performClick()
        compose.onNodeWithTag("apply_report_dates").performClick()
        list.performScrollToNode(hasText("Apply Filters"))
        compose.onNodeWithText("Apply Filters").performClick()

        // Cumulative entitlement MUST remain ₹2,500!
        list.performScrollToNode(hasText("Get ₹2,500"))
        compose.onNodeWithText("Get ₹2,500").assertExists()

        list.performScrollToNode(hasTestTag("view_withdrawal_records"))
        compose.onNodeWithTag("view_withdrawal_records").performClick()
        compose.onNodeWithTag("withdrawal_filtered_summary").assertTextContains("1 record · ₹500")
    }

    @Test
    fun scenario05_customerDuesTabShowsLiveDuesClarificationBannerAndUsesFinancialAttributionUid() {
        val nowMs = System.currentTimeMillis()
        val cust1 = CustomerEntity(id = 10L, workspaceId = ws, name = "Selvam Farms", phone = "")
        val cust2 = CustomerEntity(id = 11L, workspaceId = ws, name = "Vetri Farms", phone = "")
        // Cust 1 entered for partner_1, but financialAttributionUid is owner_1
        val jobsList = listOf(
            job(1L, nowMs - 86_400_000L * 40, 5000.0, paid = 1000.0, customerId = 10L, customerName = "Selvam Farms", entryForUid = "partner_1", financialAttrUid = "owner_1"),
            job(2L, nowMs - 1_000_000L, 3000.0, paid = 0.0, customerId = 11L, customerName = "Vetri Farms", entryForUid = "partner_1", financialAttrUid = "partner_1")
        )

        compose.setContent {
            MyApplicationTheme {
                CustomerCreditDueTab(
                    settings = settingsEn,
                    customers = listOf(cust1, cust2),
                    jobs = jobsList,
                    workspaceMembers = listOf(owner, partner),
                    partners = partners,
                    isOwner = true,
                    actorName = "Thiru Owner",
                    actorUid = "owner_1"
                )
            }
        }
        // Filter by partner_1 -> ONLY Vetri Farms (financialAttributionUid = partner_1) should match, NOT Selvam Farms!
        compose.onNodeWithTag("dues_partner_partner_1").performClick()
        compose.onNodeWithText("Vetri Farms").assertExists()
        compose.onNodeWithText("Selvam Farms").assertDoesNotExist()

        // Expand Filters & select THIS_MONTH -> Period clarification banner should appear
        compose.onNodeWithTag("btn_toggle_customer_due_filters").performClick()
        compose.onNodeWithText("This Month").performClick()
        compose.onNodeWithTag("dues_period_clarification_banner").assertExists()
    }

    @Test
    fun scenario06_unverifiedVsVerifiedOpeningAndClosingCashBadgesRenderProperly() {
        val decDate = at("2025-12-10T06:00:00Z")
        val baseInput = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = settingsEn.businessName,
            jobs = listOf(job(1L, decDate, 5000.0, paid = 5000.0)),
            payments = listOf(payment(1L, decDate, 5000.0, method = "Cash")),
            workspaceMembers = listOf(owner)
        )
        // Clean history without baseline -> automatic Recorded opening (₹0) and closing (₹5,000) with "From saved records"
        var inputState by mutableStateOf(baseInput)
        compose.setContent {
            MyApplicationTheme {
                MonthlyBusinessStatementScreen(
                    snapshotInput = inputState,
                    initialPeriodSpec = ReportPeriodSpec.forMonth(2025, 12)
                )
            }
        }
        compose.onNodeWithTag("monthly_business_statement_list").performScrollToNode(hasTestTag("statement_cash_reconciliation_card"))
        compose.onNode(hasTestTag("statement_opening_cash") and hasAnyDescendant(hasText("₹0", substring = true))).assertExists()
        compose.onNode(hasTestTag("statement_closing_cash") and hasAnyDescendant(hasText("₹5,000", substring = true))).assertExists()
        assertTrue(compose.onAllNodesWithText("From saved records", substring = true).fetchSemanticsNodes().size >= 2)

        // Undated transaction -> bounded period shows plain Unverified warning (never fabricated zero)
        inputState = baseInput.copy(expenses = listOf(expense(9L, 0L, 400.0)))
        compose.waitForIdle()
        compose.onNode(hasTestTag("statement_opening_cash") and hasAnyDescendant(hasText("Some older cash records need checking", substring = true))).assertExists()
        compose.onNode(hasTestTag("statement_closing_cash") and hasAnyDescendant(hasText("Some older cash records need checking", substring = true))).assertExists()

        // Supply VerifiedBaseline + no undated/pending blockers -> rows display physically verified rupee balances
        inputState = baseInput.copy(openingBalanceBasis = OpeningBalanceBasis.VerifiedBaseline(openingCash = 1000.0))
        compose.waitForIdle()
        compose.onNode(hasTestTag("statement_opening_cash") and hasAnyDescendant(hasText("₹1,000", substring = true))).assertExists()
        compose.onNode(hasTestTag("statement_closing_cash") and hasAnyDescendant(hasText("₹6,000", substring = true))).assertExists()
        assertTrue(compose.onAllNodesWithText("Physically verified", substring = true).fetchSemanticsNodes().size >= 2)
    }

    @Test
    fun scenario07_pendingAndRejectedOperationsExcludedFromTotalsAndDisclosedOnReportScreens() {
        val decDate = at("2025-12-10T06:00:00Z")
        val jobsList = listOf(job(1L, decDate, 6000.0, paid = 6000.0, isSynced = true))
        val confirmedPay = payment(1L, decDate, 6000.0, isSynced = true)
        val pendingPay = payment(2L, decDate, 4000.0, isSynced = false)
        val confirmedExp = expense(1L, decDate, 1000.0, isSynced = true)
        val pendingExp = expense(2L, decDate, 900.0, isSynced = false)
        val confirmedWd = withdrawal(1L, decDate, "owner_1", 500.0, isSynced = true)
        val pendingWd = withdrawal(2L, decDate, "owner_1", 300.0, isSynced = false)
        val rejectedOp = PendingOperationEntity(
            operationId = "op_rej_1", workspaceId = ws, actorUid = "owner_1", entityType = "EXPENSE", entityId = 1L,
            mutationType = "UPSERT", sequence = 1L, actionTime = decDate, payloadJson = "{}", state = "REJECTED"
        )

        // Check ExpensesTab excludes pending & rejected
        compose.setContent {
            MyApplicationTheme {
                ExpensesTab(
                    settings = settingsEn,
                    expenses = listOf(confirmedExp, pendingExp),
                    jobs = jobsList,
                    tractors = emptyList(),
                    partners = partners,
                    workspaceMembers = listOf(owner, partner),
                    isOwner = true,
                    currentUid = "owner_1",
                    pendingActions = listOf(rejectedOp),
                    onAddExpense = {}, onUpdateExpense = {}, onDeleteExpense = {}
                )
            }
        }
        compose.onNodeWithTag("expense_report_list").performScrollToNode(hasTestTag("expense_pending_disclosure"))
        compose.onNodeWithTag("expense_pending_disclosure").assertExists()
        compose.onNodeWithTag("expense_item_1").assertDoesNotExist()
        compose.onNodeWithTag("expense_item_2").assertDoesNotExist()

        // Verify engine summary excludes pendingPay (4000) and counts only confirmedPay (6000)
        val snapshot = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            ReportingSnapshotInput(
                workspaceId = ws,
                businessName = settingsEn.businessName,
                jobs = jobsList,
                payments = listOf(confirmedPay, pendingPay),
                expenses = listOf(confirmedExp, pendingExp),
                withdrawals = listOf(confirmedWd, pendingWd),
                workspaceMembers = listOf(owner, partner),
                pendingOperations = listOf(rejectedOp)
            ),
            ReportPeriodSpec.forMonth(2025, 12)
        )
        assertEquals(6000.0, snapshot.collectionSummary.datedTotalCollected, 0.01)
        assertEquals(0.0, snapshot.expenseSummary.combinedOperating.netAmount, 0.01) // exp 1 had rejected UPSERT, exp 2 had isSynced=false!
        assertEquals(500.0, snapshot.withdrawalSummary.totalWithdrawals, 0.01)
        assertEquals(1, snapshot.disclosure.pendingAndRejected.pendingPaymentCount)
    }

    @Test
    fun scenario08_emptyAndLargeDatasetsReconcileHeaderTotalsWithVisibleRowCounts() {
        val baseInput = ReportingSnapshotInput(workspaceId = ws, businessName = settingsEn.businessName, workspaceMembers = listOf(owner))
        val emptyProj = ReportingProjectionEngine.projectExpensesReport(baseInput, ReportDateFilter())
        assertEquals(0, emptyProj.totalCount)
        assertEquals(0.0, emptyProj.totalAmount, 0.01)

        val decDate = at("2025-12-01T06:00:00Z")
        val largeExpenses = (1L..18L).map { idx ->
            expense(idx, decDate + idx * 3_600_000L, 100.0 * idx)
        }
        val largeProj = ReportingProjectionEngine.projectExpensesReport(baseInput.copy(expenses = largeExpenses), ReportDateFilter())
        assertEquals(18, largeProj.totalCount)
        assertEquals(18, largeProj.confirmedFilteredExpenses.size)
        assertEquals(17100.0, largeProj.totalAmount, 0.01)

        compose.setContent {
            MyApplicationTheme {
                ExpensesTab(
                    settings = settingsEn,
                    expenses = largeExpenses,
                    tractors = emptyList(),
                    partners = partners,
                    workspaceMembers = listOf(owner),
                    isOwner = true,
                    currentUid = "owner_1",
                    onAddExpense = {}, onUpdateExpense = {}, onDeleteExpense = {}
                )
            }
        }
        compose.onAllNodesWithText("₹17,100").onFirst().assertExists()
        compose.onAllNodesWithText("18").onFirst().assertExists()
    }

    @Test
    fun scenario09_monthlyBusinessStatementRendersLocalizedEnglishAndTamilLabels() {
        val decDate = at("2025-12-10T06:00:00Z")
        val input = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = settingsTa.businessName,
            isTamil = true,
            jobs = listOf(job(1L, decDate, 5000.0, paid = 5000.0)),
            payments = listOf(payment(1L, decDate, 5000.0)),
            workspaceMembers = listOf(owner)
        )
        compose.setContent {
            MyApplicationTheme {
                MonthlyBusinessStatementScreen(
                    snapshotInput = input,
                    initialPeriodSpec = ReportPeriodSpec.forMonth(2025, 12)
                )
            }
        }
        compose.onNode(hasTestTag("monthly_statement_header_card") and hasAnyDescendant(hasText("மாதாந்திர வணிக அறிக்கை", substring = true))).assertExists()
        compose.onNodeWithTag("monthly_business_statement_list").performScrollToNode(hasTestTag("statement_profitability_card"))
        compose.onNode(hasTestTag("statement_profitability_card") and hasAnyDescendant(hasText("வணிக லாபம்", substring = true))).assertExists()
    }

    @Test
    fun scenario10_rbacEnforcesOwnerAndPartnerOnlyForMonthlyStatementPageAndMenuCard() {
        assertTrue(AuthorizationManager.canAccessPage(AuthorizationManager.PAGE_MONTHLY_BUSINESS_STATEMENT, isOwner = true, lockedPages = emptySet(), role = "Owner"))
        assertTrue(AuthorizationManager.canAccessPage(AuthorizationManager.PAGE_MONTHLY_BUSINESS_STATEMENT, isOwner = false, lockedPages = emptySet(), role = "Partner"))
        assertFalse(AuthorizationManager.canAccessPage(AuthorizationManager.PAGE_MONTHLY_BUSINESS_STATEMENT, isOwner = false, lockedPages = emptySet(), role = "Operator"))

        // Operator should not see Monthly Business Statement menu card
        compose.setContent {
            MyApplicationTheme {
                ReportMenuDashboard(
                    settings = settingsEn,
                    expensesCount = 0,
                    totalExpenses = 0.0,
                    netBalance = 0.0,
                    totalWithdrawn = 0.0,
                    totalPendingDue = 0.0,
                    pendingCustomersCount = 0,
                    workspaceMembers = listOf(owner, partner, operatorMember),
                    currentUid = "op_1",
                    isOwner = false,
                    currentRole = "Operator",
                    onNavigate = {}
                )
            }
        }
        compose.onNodeWithTag("report_menu_card_monthly_statement").assertDoesNotExist()
    }

    @Test
    fun scenario11_workspaceIsolationExcludesForeignWorkspaceRecords() {
        val decDate = at("2025-12-10T06:00:00Z")
        val input = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = settingsEn.businessName,
            jobs = listOf(
                job(1L, decDate, 4000.0, paid = 4000.0, workspaceId = ws),
                job(2L, decDate, 99000.0, paid = 99000.0, workspaceId = "ws_foreign")
            ),
            payments = listOf(
                payment(1L, decDate, 4000.0, workspaceId = ws),
                payment(2L, decDate, 99000.0, workspaceId = "ws_foreign")
            ),
            expenses = listOf(
                expense(1L, decDate, 500.0, workspaceId = ws),
                expense(2L, decDate, 77000.0, workspaceId = "ws_foreign")
            ),
            workspaceMembers = listOf(owner)
        )
        val stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forMonth(2025, 12))
        assertEquals(4000.0, stmt.workSummary.totalWorkBilled, 0.01)
        assertEquals(4000.0, stmt.collectionSummary.datedTotalCollected, 0.01)
        assertEquals(500.0, stmt.expenseSummary.combinedOperating.netAmount, 0.01)
    }

    @Test
    fun scenario12_reportDateFilterControlIstDefaultsInvalidRangeRejectedAndCancelPreservesPriorFilter() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        val dec15 = reportDay(2025, 11, 15)
        val dec05 = reportDay(2025, 11, 5)
        val initialConfirmed = ReportDateFilter(ReportPeriod.THIS_MONTH)
        var currentFilter by mutableStateOf(initialConfirmed)

        // 1. Verify ReportPeriodDialog rejects inverted custom range (from Dec 15 > to Dec 5) and Cancel preserves prior filter
        var dismissed = false
        compose.setContent {
            MyApplicationTheme {
                ReportPeriodDialog(
                    initial = ReportDateFilter(ReportPeriod.CUSTOM_RANGE, from = dec15, to = dec05),
                    isTamil = false,
                    onDismiss = { dismissed = true },
                    onApply = { currentFilter = it }
                )
            }
        }
        compose.onNodeWithText("From Date must be on or before To Date.").assertExists()
        compose.onNodeWithTag("apply_report_dates").assertIsNotEnabled()
        compose.onNodeWithTag("cancel_report_dates").performClick()
        assertTrue(dismissed)
        assertEquals(initialConfirmed, currentFilter)

        // 2. Verify ReportPeriodSpec.defaultCurrentIstMonth() resolves to IST current month even under America/Los_Angeles JVM TZ
        val (istYear, istMonth, _) = ReportTimeZone.currentDate()
        val istSpec = ReportPeriodSpec.defaultCurrentIstMonth()
        assertEquals(istYear, istSpec.year)
        assertEquals(istMonth, istSpec.month)
    }
}
