package com.example

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.data.entity.*
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.WorkspaceMember
import com.example.data.reporting.ReportPeriodMode
import com.example.data.reporting.ReportingProjectionEngine
import com.example.data.reporting.ReportingSnapshotInput
import com.example.excel.ExcelGeneratorHelper
import com.example.excel.ExcelWorkbookEngine
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.components.formatInr
import com.example.ui.screens.report.BalanceSheetTab
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.util.FinancialScope
import com.example.ui.util.FinancialScopeMode
import com.example.ui.util.UnifiedCashProjection
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.time.Instant
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi", application = LedgerUiTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BalanceSheetSimplificationAndWorkBilledTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private val originalTz: TimeZone = TimeZone.getDefault()

    private val wsA = "ws_bs_verify_a"
    private val wsB = "ws_bs_verify_b"
    private val ownerUid = "uid_owner_bs"
    private val partnerUid = "uid_partner_bs"

    private val members = listOf(
        WorkspaceMember(uid = ownerUid, workspaceId = wsA, role = "OWNER", status = "ACTIVE", displayName = "Muniyappan"),
        WorkspaceMember(uid = partnerUid, workspaceId = wsA, role = "PARTNER", status = "ACTIVE", displayName = "Perumal")
    )

    private val partners = listOf(
        PartnerEntity(id = 1L, workspaceId = wsA, name = "Muniyappan", phone = "9876543210", role = "Owner", firebaseUid = ownerUid),
        PartnerEntity(id = 2L, workspaceId = wsA, name = "Perumal", phone = "9876543211", role = "Partner", firebaseUid = partnerUid)
    )

    private fun ist(iso: String): Long = Instant.parse(iso).toEpochMilli()

    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        context = ApplicationProvider.getApplicationContext()
        PdfGeneratorHelper.testActorUidOverride = ownerUid
        ExcelGeneratorHelper.testActorUidOverride = ownerUid
        val prefs = context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("uid", ownerUid)
            .putString("workspaceId", wsA)
            .putString(
                "members",
                """[
                    {"uid":"$ownerUid","workspaceId":"$wsA","role":"OWNER","status":"ACTIVE"},
                    {"uid":"$partnerUid","workspaceId":"$wsA","role":"PARTNER","status":"ACTIVE"}
                ]""".trimIndent()
            )
            .apply()
    }

    @After
    fun tearDown() {
        PdfGeneratorHelper.testActorUidOverride = null
        ExcelGeneratorHelper.testActorUidOverride = null
        TimeZone.setDefault(originalTz)
    }

    private fun settings(ws: String = wsA, lang: String = "EN"): AppSettingsEntity = AppSettingsEntity(
        workspaceId = ws,
        businessName = "PMS Tractor Services",
        ownerName = "Muniyappan",
        businessPhone = "9876543210",
        businessAddress = "Salem, TN",
        activePartnerName = "Muniyappan",
        currency = "₹",
        language = lang
    )

    private fun buildRichFixture(): ReportingSnapshotInput {
        val nov15Work = ist("2025-11-15T10:00:00+05:30")
        val novCreatedLate = ist("2025-12-08T12:00:00+05:30") // createdAt in Dec, startTime in Nov!
        val dec02Work = ist("2025-12-02T09:00:00+05:30")
        val dec02Pay = ist("2025-12-02T17:00:00+05:30")
        val dec05Work = ist("2025-12-05T11:00:00+05:30")
        val dec05Exp = ist("2025-12-05T14:00:00+05:30")
        val dec06Pay = ist("2025-12-06T16:00:00+05:30")
        val janWork = ist("2026-01-10T10:00:00+05:30")
        val janExp = ist("2026-01-10T18:00:00+05:30")

        val customers = listOf(
            CustomerEntity(id = 1L, workspaceId = wsA, name = "Ramasamy", phone = "9000000001", isSynced = true),
            CustomerEntity(id = 2L, workspaceId = wsA, name = "Karthik", phone = "9000000002", isSynced = true)
        )

        val jobs = listOf(
            // Old Entry in Nov, createdAt in Dec -> MUST bucket in Nov (2025-11) by startTimeMillis! Unpaid completely
            JobEntryEntity(
                id = 101L, workspaceId = wsA, customerId = 1L, customerName = "Ramasamy",
                operatorName = "Muniyappan", tractorLabel = "T-1", workType = "Old Ploughing",
                startTimeMillis = nov15Work, endTimeMillis = nov15Work + 3600000, durationMinutes = 60,
                totalAmount = 5000.0, amountReceived = 2000.0, pendingAmount = 3000.0,
                addedByPartner = "Muniyappan", isHistorical = true, createdAt = novCreatedLate, isSynced = true
            ),
            // New Entry in Dec 02, partial payment on Dec 02
            JobEntryEntity(
                id = 102L, workspaceId = wsA, customerId = 1L, customerName = "Ramasamy",
                operatorName = "Perumal", tractorLabel = "T-1", workType = "Rotavator",
                startTimeMillis = dec02Work, endTimeMillis = dec02Work + 7200000, durationMinutes = 120,
                totalAmount = 4000.0, amountReceived = 2500.0, pendingAmount = 1500.0,
                addedByPartner = "Perumal", isHistorical = false, isSynced = true
            ),
            // New Entry in Dec 05, completely unpaid
            JobEntryEntity(
                id = 103L, workspaceId = wsA, customerId = 2L, customerName = "Karthik",
                operatorName = "Muniyappan", tractorLabel = "T-1", workType = "Cultivator",
                startTimeMillis = dec05Work, endTimeMillis = dec05Work + 3600000, durationMinutes = 60,
                totalAmount = 3000.0, amountReceived = 0.0, pendingAmount = 3000.0,
                addedByPartner = "Muniyappan", isHistorical = false, isSynced = true
            ),
            // New Entry in Jan 2026, fully paid
            JobEntryEntity(
                id = 104L, workspaceId = wsA, customerId = 2L, customerName = "Karthik",
                operatorName = "Muniyappan", tractorLabel = "T-1", workType = "Harvester",
                startTimeMillis = janWork, endTimeMillis = janWork + 3600000, durationMinutes = 60,
                totalAmount = 12000.0, amountReceived = 12000.0, pendingAmount = 0.0,
                addedByPartner = "Muniyappan", isHistorical = false, isSynced = true
            ),
            // Pending unsynced job -> MUST be excluded from confirmed Work Billed
            JobEntryEntity(
                id = 105L, workspaceId = wsA, customerId = 2L, customerName = "Unsynced Farmer",
                operatorName = "Muniyappan", tractorLabel = "T-1", workType = "Seeder",
                startTimeMillis = dec05Work, endTimeMillis = dec05Work + 3600000, durationMinutes = 60,
                totalAmount = 9999.0, amountReceived = 0.0, pendingAmount = 9999.0,
                addedByPartner = "Muniyappan", isSynced = false
            )
        )

        val payments = listOf(
            // Cash receipt on Dec 02 paying off Old Nov job 101 -> appears in Dec Amount Received without inflating Dec Work Billed
            PaymentEntity(
                id = 201L, workspaceId = wsA, customerId = 1L, customerName = "Ramasamy",
                jobEntryId = 101L, amount = 2000.0, paymentMethod = "Cash",
                collectedByUid = ownerUid, collectedByName = "Muniyappan",
                collectedAt = dec02Pay, status = "ACTIVE", isSynced = true
            ),
            // UPI receipt on Dec 06 for Dec 02 job 102
            PaymentEntity(
                id = 202L, workspaceId = wsA, customerId = 1L, customerName = "Ramasamy",
                jobEntryId = 102L, amount = 2500.0, paymentMethod = "UPI",
                collectedByUid = partnerUid, collectedByName = "Perumal",
                collectedAt = dec06Pay, status = "ACTIVE", isSynced = true
            ),
            // Cash receipt in Jan 2026 for Job 104
            PaymentEntity(
                id = 203L, workspaceId = wsA, customerId = 2L, customerName = "Karthik",
                jobEntryId = 104L, amount = 12000.0, paymentMethod = "Cash",
                collectedByUid = ownerUid, collectedByName = "Muniyappan",
                collectedAt = janWork, status = "ACTIVE", isSynced = true
            ),
            // Reversed receipt -> MUST be excluded
            PaymentEntity(
                id = 204L, workspaceId = wsA, customerId = 2L, customerName = "Karthik",
                jobEntryId = 103L, amount = 5555.0, paymentMethod = "Cash",
                collectedAt = dec06Pay, status = "REVERSED", isSynced = true
            )
        )

        val expenses = listOf(
            // Dec 05: Business Paid diesel 3000 + Personally Paid 500 = 3500 total expenses in Dec
            ExpenseEntity(
                id = 301L, workspaceId = wsA, expenseType = "Diesel", amount = 3000.0,
                description = "Pump Diesel", tractorLabel = "T-1", addedByPartner = "Muniyappan",
                dateTimestamp = dec05Exp, paidBy = "Business Paid", paidByUid = ownerUid, isSynced = true
            ),
            ExpenseEntity(
                id = 302L, workspaceId = wsA, expenseType = "Spare Parts", amount = 500.0,
                description = "Bolt Set", tractorLabel = "T-1", addedByPartner = "Perumal",
                dateTimestamp = dec05Exp, paidBy = "I Paid", paidByUid = partnerUid, isSynced = true
            ),
            // Jan 10: Expense 12000 -> Jan Net Balance = 12000 - 12000 = 0 (neutral color!)
            ExpenseEntity(
                id = 303L, workspaceId = wsA, expenseType = "Repair", amount = 12000.0,
                description = "Full Overhaul", tractorLabel = "T-1", addedByPartner = "Muniyappan",
                dateTimestamp = janExp, paidBy = "Business Paid", paidByUid = ownerUid, isSynced = true
            ),
            // Negative balance day: Dec 05 has 0 receipts and 3500 expenses -> Net Balance = -3500 (red!)
        )

        val withdrawals = listOf(
            WithdrawalEntity(
                id = 401L, workspaceId = wsA, targetPartnerUid = partnerUid, partnerName = "Perumal",
                category = "Profit Share", amount = 1000.0, note = "Draw", timestamp = dec06Pay, isSynced = true
            )
        )

        val cashState = CashBalanceState(
            workspaceId = wsA,
            enabled = true,
            loaded = true,
            confirmed = true,
            edits = listOf(
                CashBalanceEdit(
                    id = "adj1", workspaceId = wsA, revision = 1L,
                    beforePaise = 100000L, afterPaise = 50000L, deltaPaise = -50000L,
                    reason = "Opening adjustment", actorUid = ownerUid, actorName = "Muniyappan", confirmedAt = dec06Pay
                )
            )
        )

        return ReportingSnapshotInput(
            workspaceId = wsA,
            businessName = "PMS Tractor Services",
            currency = "₹",
            jobs = jobs,
            payments = payments,
            customers = customers,
            expenses = expenses,
            withdrawals = withdrawals,
            partners = partners,
            workspaceMembers = members,
            cashBalanceState = cashState
        )
    }

    @Test
    fun phase1And2And3_collapsedByDefault_2x2WorkBilled_accurateGroupingAndPreservedExpansion() {
        val input = buildRichFixture()
        val lang = mutableStateOf("EN")
        val ws = mutableStateOf(wsA)
        val scope = mutableStateOf(FinancialScope(mode = FinancialScopeMode.OVERALL, workspaceId = wsA))
        val jobsState = mutableStateOf(input.jobs)
        val showReport = mutableStateOf(true)

        compose.setContent {
            MyApplicationTheme {
                if (showReport.value) {
                    BalanceSheetTab(
                        settings = settings(ws = ws.value, lang = lang.value),
                        jobs = if (ws.value == wsA) jobsState.value else emptyList(),
                        expenses = if (ws.value == wsA) input.expenses else emptyList(),
                        withdrawals = if (ws.value == wsA) input.withdrawals else emptyList(),
                        partners = partners,
                        workspaceMembers = members,
                        customers = input.customers,
                        payments = if (ws.value == wsA) input.payments else emptyList(),
                        initialScope = scope.value,
                        cashBalanceState = if (ws.value == wsA) input.cashBalanceState else CashBalanceState()
                    )
                }
            }
        }

        val dailySnap = ReportingProjectionEngine.projectBalanceSheet(input, ReportPeriodMode.TODAY)
        assertTrue(dailySnap.buckets.isNotEmpty())
        val dec05Key = ist("2025-12-05T00:00:00+05:30").toString()
        val dec02Key = ist("2025-12-02T00:00:00+05:30").toString()
        val jan10Key = ist("2026-01-10T00:00:00+05:30").toString()

        // Phase 1: ALL breakdown cards + View Balance Details must be collapsed by default
        dailySnap.buckets.forEach { b ->
            compose.onNodeWithTag("expanded_details_${b.key}").assertDoesNotExist()
        }
        compose.onNodeWithTag("view_balance_details_panel").assertDoesNotExist()

        // Phase 2 & 3: Check 2x2 grid values even when collapsed!
        // Dec 02: Job 102 (4000 billed), Receipt 201 (2000 cash for Nov job 101!) -> Work Billed=4000, Amount Received=2000, Expenses=0, Net Balance=2000
        compose.onNodeWithTag("screen_balance_sheet").performScrollToNode(hasTestTag("card_period_$dec02Key"))
        compose.onNode(hasTestTag("metric_work_billed_$dec02Key") and hasAnyDescendant(hasText(formatInr(4000.0))), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("metric_amount_received_$dec02Key") and hasAnyDescendant(hasText(formatInr(2000.0))), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("metric_expenses_$dec02Key") and hasAnyDescendant(hasText(formatInr(0.0))), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("metric_net_balance_$dec02Key") and hasAnyDescendant(hasText(formatInr(2000.0))), useUnmergedTree = true).assertExists()

        // Dec 05: Job 103 (3000 billed, unpaid, pending Job 105 excluded!), 0 received, 3500 expenses -> Net Balance = -3500 (not Work Billed - Expenses!)
        compose.onNodeWithTag("screen_balance_sheet").performScrollToNode(hasTestTag("card_period_$dec05Key"))
        compose.onNode(hasTestTag("metric_work_billed_$dec05Key") and hasAnyDescendant(hasText(formatInr(3000.0))), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("metric_amount_received_$dec05Key") and hasAnyDescendant(hasText(formatInr(0.0))), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("metric_expenses_$dec05Key") and hasAnyDescendant(hasText(formatInr(3500.0))), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("metric_net_balance_$dec05Key") and hasAnyDescendant(hasText(formatInr(-3500.0))), useUnmergedTree = true).assertExists()

        // Expand Dec 05 manually and verify expansion shows Work Records and Expenses AND survives sync refresh
        compose.onNodeWithTag("card_period_$dec05Key").performClick()
        compose.onNodeWithTag("expanded_details_$dec05Key", useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("expanded_details_$dec05Key") and hasAnyDescendant(hasText("Work Records:", substring = true)), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("expanded_details_$dec05Key") and hasAnyDescendant(hasText("Expenses:", substring = true)), useUnmergedTree = true).assertExists()

        // Simulate ordinary sync refresh adding an extra synced note/recomposition -> expansion MUST stay preserved!
        compose.runOnIdle {
            jobsState.value = jobsState.value.map { if (it.id == 104L) it.copy(notes = "Synced refresh") else it }
        }
        compose.onNodeWithTag("expanded_details_$dec05Key", useUnmergedTree = true).assertExists()

        // Switch Daily -> Monthly -> all monthly cards start collapsed! Check Nov 2025 includes Old Entry job 101 by startTimeMillis (not Dec createdAt)
        val monthlySnap = ReportingProjectionEngine.projectBalanceSheet(input, ReportPeriodMode.MONTH_YEAR)
        val novKey = ist("2025-11-01T00:00:00+05:30").toString()
        val decKey = ist("2025-12-01T00:00:00+05:30").toString()
        compose.onNodeWithTag("screen_balance_sheet").performScrollToNode(hasTestTag("tab_mode_MONTHLY"))
        compose.onNodeWithTag("tab_mode_MONTHLY").performClick()
        monthlySnap.buckets.forEach { b ->
            compose.onNodeWithTag("expanded_details_${b.key}", useUnmergedTree = true).assertDoesNotExist()
        }
        compose.onNodeWithTag("screen_balance_sheet").performScrollToNode(hasTestTag("card_period_$novKey"))
        compose.onNode(hasTestTag("metric_work_billed_$novKey") and hasAnyDescendant(hasText(formatInr(5000.0))), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("metric_amount_received_$novKey") and hasAnyDescendant(hasText(formatInr(0.0))), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("screen_balance_sheet").performScrollToNode(hasTestTag("card_period_$decKey"))
        compose.onNode(hasTestTag("metric_work_billed_$decKey") and hasAnyDescendant(hasText(formatInr(7000.0))), useUnmergedTree = true).assertExists() // 4000 + 3000 (excl unsynced 9999)
        compose.onNode(hasTestTag("metric_amount_received_$decKey") and hasAnyDescendant(hasText(formatInr(4500.0))), useUnmergedTree = true).assertExists() // 2000 cash + 2500 UPI

        // Expand Dec monthly card, then switch Yearly -> collapsed; return to Monthly -> still collapsed
        compose.onNodeWithTag("card_period_$decKey").performClick()
        compose.onNodeWithTag("expanded_details_$decKey", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("screen_balance_sheet").performScrollToNode(hasTestTag("tab_mode_YEARLY"))
        compose.onNodeWithTag("tab_mode_YEARLY").performClick()
        val yearlySnap = ReportingProjectionEngine.projectBalanceSheet(input, ReportPeriodMode.YEARLY)
        yearlySnap.buckets.forEach { b ->
            compose.onNodeWithTag("expanded_details_${b.key}", useUnmergedTree = true).assertDoesNotExist()
        }

        // Expand 2025 year card, then change date scope / workspace / reopen report -> all reset to collapsed!
        val y2025Key = ist("2025-01-01T00:00:00+05:30").toString()
        compose.onNodeWithTag("screen_balance_sheet").performScrollToNode(hasTestTag("card_period_$y2025Key"))
        compose.onNodeWithTag("card_period_$y2025Key").performClick()
        compose.onNodeWithTag("expanded_details_$y2025Key", useUnmergedTree = true).assertExists()

        // Scope change resets cleanly
        compose.runOnIdle { scope.value = FinancialScope(mode = FinancialScopeMode.MONTHLY, year = 2025, month = 12, workspaceId = wsA) }
        compose.onNodeWithTag("expanded_details_$y2025Key", useUnmergedTree = true).assertDoesNotExist()

        // Workspace switch resets cleanly
        compose.onNodeWithTag("card_period_$y2025Key").performClick()
        compose.onNodeWithTag("expanded_details_$y2025Key", useUnmergedTree = true).assertExists()
        compose.runOnIdle { ws.value = wsB }
        compose.onNodeWithText("No records found").assertExists()
        compose.runOnIdle { ws.value = wsA }
        dailySnap.buckets.forEach { b -> compose.onNodeWithTag("expanded_details_${b.key}", useUnmergedTree = true).assertDoesNotExist() }

        // Reopen report resets cleanly
        compose.onNodeWithTag("screen_balance_sheet").performScrollToNode(hasTestTag("card_period_$jan10Key"))
        compose.onNodeWithTag("card_period_$jan10Key").performClick()
        compose.onNodeWithTag("expanded_details_$jan10Key", useUnmergedTree = true).assertExists()
        compose.runOnIdle { showReport.value = false }
        compose.waitForIdle()
        compose.runOnIdle { showReport.value = true }
        compose.waitForIdle()
        dailySnap.buckets.forEach { b -> compose.onNodeWithTag("expanded_details_${b.key}", useUnmergedTree = true).assertDoesNotExist() }
    }

    @Test
    fun phase4And5_simplified3Sections_pmsScaleReconciliationStartsFromNetBalance() {
        // Construct realistic PMS-scale figures dynamically from saved records (not hardcoded in UI!):
        // Work Billed = 10,89,201; Amount Received = 2,23,060 (2,09,610 Cash + 13,450 UPI);
        // Expenses = 1,80,820 (1,79,920 Business Paid + 900 I Paid) -> Net Balance = 42,240;
        // Partner Withdrawal = 28,500; 11 Cash Adjustments = -690;
        // Available Business Balance = 42,240 + 900 - 13,450 - 28,500 - 690 = 500
        val nov = ist("2025-11-15T10:00:00+05:30")
        val dec = ist("2025-12-10T10:00:00+05:30")
        val edits = (1..10).map { i ->
            CashBalanceEdit(id = "e$i", workspaceId = wsA, revision = i.toLong(), beforePaise = 0L, afterPaise = -6000L, deltaPaise = -6000L, reason = "Adj $i", actorUid = ownerUid, actorName = "Muniyappan", confirmedAt = dec + i)
        } + CashBalanceEdit(id = "e11", workspaceId = wsA, revision = 11L, beforePaise = 0L, afterPaise = -9000L, deltaPaise = -9000L, reason = "Adj 11", actorUid = ownerUid, actorName = "Muniyappan", confirmedAt = dec + 11)

        val pmsInput = ReportingSnapshotInput(
            workspaceId = wsA,
            businessName = "PMS",
            currency = "₹",
            jobs = listOf(
                JobEntryEntity(id = 1L, workspaceId = wsA, customerId = 1L, customerName = "C1", operatorName = "Muniyappan", tractorLabel = "T-1", workType = "Ploughing", durationMinutes = 60, totalAmount = 1089201.0, amountReceived = 223060.0, pendingAmount = 866141.0, addedByPartner = "Muniyappan", startTimeMillis = nov, endTimeMillis = nov + 3600000, isSynced = true)
            ),
            payments = listOf(
                PaymentEntity(id = 1L, workspaceId = wsA, customerId = 1L, customerName = "C1", jobEntryId = 1L, amount = 209610.0, paymentMethod = "Cash", collectedAt = dec, status = "ACTIVE", isSynced = true),
                PaymentEntity(id = 2L, workspaceId = wsA, customerId = 1L, customerName = "C1", jobEntryId = 1L, amount = 13450.0, paymentMethod = "UPI", collectedAt = dec, status = "ACTIVE", isSynced = true)
            ),
            expenses = listOf(
                ExpenseEntity(id = 1L, workspaceId = wsA, expenseType = "Diesel", amount = 179920.0, tractorLabel = "T-1", addedByPartner = "Muniyappan", dateTimestamp = dec, paidBy = "Business Paid", paidByUid = ownerUid, isSynced = true),
                ExpenseEntity(id = 2L, workspaceId = wsA, expenseType = "Parts", amount = 900.0, tractorLabel = "T-1", addedByPartner = "Muniyappan", dateTimestamp = dec, paidBy = "I Paid", paidByUid = ownerUid, isSynced = true)
            ),
            withdrawals = listOf(
                WithdrawalEntity(id = 1L, workspaceId = wsA, targetPartnerUid = ownerUid, partnerName = "Muniyappan", category = "Profit Share", amount = 28500.0, timestamp = dec, isSynced = true)
            ),
            partners = partners,
            workspaceMembers = members,
            cashBalanceState = CashBalanceState(workspaceId = wsA, enabled = true, loaded = true, confirmed = true, edits = edits)
        )

        val snap = ReportingProjectionEngine.projectBalanceSheet(pmsInput, ReportPeriodMode.MONTH_YEAR)
        val breakdown = UnifiedCashProjection.breakdownFromBalanceSheet(snap)
        assertEquals(1089201.0, snap.profitability.workBilled, 0.001)
        assertEquals(223060.0, snap.profitability.totalCollections, 0.001)
        assertEquals(180820.0, snap.profitability.totalOperatingExpensesNet, 0.001)
        assertEquals(42240.0, snap.profitability.totalOperatingNet, 0.001)
        assertEquals(500.0, breakdown.calculatedAvailableCash, 0.001)
        assertTrue(breakdown.reconcilesExactly)

        compose.setContent {
            MyApplicationTheme {
                BalanceSheetTab(
                    settings = settings(),
                    jobs = pmsInput.jobs,
                    expenses = pmsInput.expenses,
                    withdrawals = pmsInput.withdrawals,
                    partners = pmsInput.partners,
                    workspaceMembers = pmsInput.workspaceMembers,
                    payments = pmsInput.payments,
                    cashBalanceState = pmsInput.cashBalanceState
                )
            }
        }

        // Section 1: Balance Summary only (Amount Received, Total Expenses, Net Balance) - NO Business Profit duplicate!
        compose.onNodeWithTag("balance_summary_card").assertExists()
        compose.onNode(hasTestTag("balance_summary_card") and hasAnyDescendant(hasText("Amount Received"))).assertExists()
        compose.onNode(hasTestTag("balance_summary_card") and hasAnyDescendant(hasText(formatInr(223060.0)))).assertExists()
        compose.onNode(hasTestTag("balance_summary_card") and hasAnyDescendant(hasText("Total Expenses"))).assertExists()
        compose.onNode(hasTestTag("balance_summary_card") and hasAnyDescendant(hasText(formatInr(180820.0)))).assertExists()
        compose.onNode(hasTestTag("balance_summary_card") and hasAnyDescendant(hasText("Net Balance:"))).assertExists()
        compose.onNode(hasTestTag("balance_summary_card") and hasAnyDescendant(hasText(formatInr(42240.0)))).assertExists()
        compose.onNodeWithText("Business Profit").assertDoesNotExist()
        compose.onNodeWithText("Cash Details").assertDoesNotExist()
        compose.onNodeWithText("Recorded Cash Movement", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Closing Cash", substring = true).assertDoesNotExist()

        // Section 2: Available Business Balance + single View Balance Details collapsed by default
        compose.onNodeWithTag("balance_available_business_card").assertExists()
        compose.onNodeWithTag("balance_available_business_amount").assertTextContains(formatInr(500.0))
        compose.onNodeWithTag("view_balance_details_panel").assertDoesNotExist()

        // Expand View Balance Details -> starts directly from Net Balance and reconciles cleanly to Available Business Balance
        compose.onNodeWithTag("view_balance_details_toggle").performClick()
        compose.onNodeWithTag("view_balance_details_panel").assertExists()
        compose.onNode(hasTestTag("view_balance_details_panel") and hasAnyDescendant(hasText("Net Balance", substring = true))).assertExists()
        compose.onNode(hasTestTag("view_balance_details_panel") and hasAnyDescendant(hasText("= Available Business Balance", substring = true))).assertExists()
        compose.onNodeWithText("= Business Profit").assertDoesNotExist()
    }

    @Test
    fun phase6_pdfAndExcel_includeWorkBilled_matchUiExactly_andPreserveAllDetailsWithoutSummingCash() {
        val input = buildRichFixture()
        listOf(ReportPeriodMode.TODAY, ReportPeriodMode.MONTH_YEAR, ReportPeriodMode.YEARLY).forEach { mode ->
            val snap = ReportingProjectionEngine.projectBalanceSheet(input, mode)
            val rows = snap.buckets.map {
                com.example.pdf.BalanceSheetRow(it.title(false), it.totalCollected, it.totalOperatingExpensesNet, it.totalOperatingNet, it.workBilled)
            }

            val pdf = PdfGeneratorHelper.generateBalanceSheetPdf(
                context = context,
                settings = settings(),
                totalSales = snap.profitability.totalCollections,
                totalExpenses = snap.profitability.totalOperatingExpensesNet,
                netBalance = snap.profitability.totalOperatingNet,
                periodSummary = rows,
                syncNotices = snap.disclosure.notices(false),
                balanceSheetSnapshot = snap
            )
            assertNotNull("PDF must generate for $mode", pdf)
            val pdfTexts = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.allDrawnTexts }.joinToString("\n")
            assertTrue(pdfTexts.contains("WORK BILLED"))
            assertTrue(pdfTexts.contains("AMOUNT RECEIVED"))
            assertTrue(pdfTexts.contains("EXPENSES"))
            assertTrue(pdfTexts.contains("NET BALANCE"))
            assertTrue(pdfTexts.contains("WORK RECORDS SCHEDULE"))
            assertTrue(pdfTexts.contains("COLLECTIONS SCHEDULE"))
            assertTrue(pdfTexts.contains("OPERATING EXPENSES SCHEDULE"))
            assertFalse("PDF must not show Opening Cash duplicate", pdfTexts.contains("Opening Cash"))
            assertFalse("PDF must not show Business Profit duplicate", pdfTexts.contains("Business Profit"))
            assertEquals(snap.buckets.size, rows.size)

            val xlsx = ExcelGeneratorHelper.generateBalanceSheetExcel(
                context = context,
                settings = settings(),
                totalSales = snap.profitability.totalCollections,
                totalExpenses = snap.profitability.totalOperatingExpensesNet,
                netBalance = snap.profitability.totalOperatingNet,
                periodSummary = rows,
                syncNotices = snap.disclosure.notices(false),
                balanceSheetSnapshot = snap
            )
            assertNotNull("Excel must generate for $mode", xlsx)
            val wb = ExcelWorkbookEngine.readWorkbook(xlsx!!)
            val s1 = wb.sheetByName("Balance Sheet")!!
            val s1Headers = s1.rows.first { it.cells.any { c -> c.textValue == "PERIOD" } }.cells.map { it.textValue }
            assertEquals(listOf("PERIOD", "PERIOD START (IST)", "WORK BILLED (INR)", "AMOUNT RECEIVED (INR)", "EXPENSES (INR)", "NET BALANCE (INR)"), s1Headers)
            val totalRow = s1.rows.last()
            assertEquals(snap.profitability.workBilled, totalRow.cells[2].numericValue!!, 0.001)
            assertEquals(snap.profitability.totalCollections, totalRow.cells[3].numericValue!!, 0.001)
            assertEquals(snap.profitability.totalOperatingExpensesNet, totalRow.cells[4].numericValue!!, 0.001)
            assertEquals(snap.profitability.totalOperatingNet, totalRow.cells[5].numericValue!!, 0.001)
            assertEquals(snap.buckets.sumOf { it.workBilled }, totalRow.cells[2].numericValue!!, 0.001)

            assertNotNull(wb.sheetByName("2. Work Records"))
            assertNotNull(wb.sheetByName("3. Collections"))
            assertNotNull(wb.sheetByName("4. Expenses"))
        }
    }

    @Test
    fun phase7_visualCapture_englishAndTamil_collapsedExpandedAndReconciled() {
        val outDir = System.getenv("BALANCE_SHEET_AFTER_DIR")?.takeIf { it.isNotBlank() }
            ?: "build/outputs/balance_sheet_after/screenshots"
        val dirFile = File(outDir).apply { mkdirs() }

        val input = buildRichFixture()
        val lang = mutableStateOf("EN")
        compose.setContent {
            MyApplicationTheme {
                BalanceSheetTab(
                    settings = settings(lang = lang.value),
                    jobs = input.jobs,
                    expenses = input.expenses,
                    withdrawals = input.withdrawals,
                    partners = partners,
                    workspaceMembers = members,
                    customers = input.customers,
                    payments = input.payments,
                    cashBalanceState = input.cashBalanceState
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(filePath = File(dirFile, "after_en_collapsed_default.png").path)

        // Expand View Balance Details + first breakdown card
        val dailySnap = ReportingProjectionEngine.projectBalanceSheet(input, ReportPeriodMode.TODAY)
        val firstKey = dailySnap.buckets.first().key
        compose.onNodeWithTag("view_balance_details_toggle").performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(filePath = File(dirFile, "after_en_expanded_details.png").path)

        compose.onNodeWithTag("screen_balance_sheet").performScrollToNode(hasTestTag("card_period_$firstKey"))
        compose.onNodeWithTag("card_period_$firstKey").performClick()
        compose.onNodeWithTag("screen_balance_sheet").performScrollToIndex(3)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(filePath = File(dirFile, "after_en_expanded_card.png").path)

        // Switch to Tamil and verify Tamil labels render without truncation
        compose.runOnIdle { lang.value = "TA" }
        compose.waitForIdle()
        compose.onNodeWithTag("screen_balance_sheet").performScrollToIndex(0)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(filePath = File(dirFile, "after_ta_collapsed_default.png").path)
    }
}
