package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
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
import com.example.data.reporting.ReportPeriodMode
import com.example.data.reporting.ReportPeriodSpec
import com.example.data.reporting.ReportingProjectionEngine
import com.example.data.reporting.ReportingSnapshotInput
import com.example.data.reporting.UnverifiedCashReason
import com.example.excel.ExcelGeneratorHelper
import com.example.excel.ExcelWorkbookEngine
import com.example.pdf.PdfGeneratorHelper
import com.example.printing.ReceiptContentPreferences
import com.example.printing.ReceiptDataBuilder
import com.example.printing.ReceiptFormatters
import com.example.ui.screens.account.MyAccountProjectionEngine
import com.example.ui.screens.home.HomeScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.util.FinancialCalculationEngine
import com.example.ui.util.FinancialScope
import com.example.ui.util.FinancialScopeMode
import com.example.ui.util.PlainCashStatusFormatter
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.ReportPeriod
import com.example.ui.util.UnifiedCashProjection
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
import java.time.ZonedDateTime
import java.util.TimeZone

/**
 * End-to-end verification suite for the automatic recorded running cash balance
 * and unified financial reporting correction:
 * - Old Entry financial & receipt integrity (unpaid, partial cash, partial UPI, fully paid)
 * - Continuous IST running balance chain across Daily / Weekly / Monthly / Yearly / Custom / All-Time
 * - PMS-scale synthetic reference dataset verification without hardcoded target numbers
 * - Strict Recorded vs Verified vs Reconstructed vs Unverified separation
 * - Negative balances, paise rounding, offline cache, pending/rejected exclusions, partner filter invariance
 * - Full reconciliation across Home, Statement, Balance Sheet, Overview, Withdrawals,
 *   Collection History, Customer Dues, Expenses, My Account, PDF, Excel, and Thermal Receipts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FinalAutomaticCashAndReportingVerificationTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var originalTimeZone: TimeZone

    private val ws = "demo_ws_final_audit"
    private val ownerUid = "uid_muniyappan"
    private val partner2Uid = "uid_perumal"
    private val partner3Uid = "uid_sriram"

    private val settingsEn = AppSettingsEntity(
        workspaceId = ws,
        businessName = "PMS",
        ownerName = "Muniyappan",
        activePartnerName = "Muniyappan",
        language = "EN",
        currency = "₹"
    )

    private val members = listOf(
        WorkspaceMember(uid = ownerUid, workspaceId = ws, role = "OWNER", status = "ACTIVE", displayName = "Muniyappan"),
        WorkspaceMember(uid = partner2Uid, workspaceId = ws, role = "PARTNER", status = "ACTIVE", displayName = "Perumal"),
        WorkspaceMember(uid = partner3Uid, workspaceId = ws, role = "PARTNER", status = "ACTIVE", displayName = "Sriram")
    )

    private val partners = listOf(
        PartnerEntity(id = 1L, workspaceId = ws, name = "Muniyappan", phone = "9000000001", role = "Owner", firebaseUid = ownerUid),
        PartnerEntity(id = 2L, workspaceId = ws, name = "Perumal", phone = "9000000002", role = "Partner", firebaseUid = partner2Uid),
        PartnerEntity(id = 3L, workspaceId = ws, name = "Sriram", phone = "9000000003", role = "Partner", firebaseUid = partner3Uid)
    )

    private fun ist(year: Int, month: Int, day: Int, hour: Int = 10, min: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, min, 0, 0, java.time.ZoneId.of("Asia/Kolkata"))
            .toInstant()
            .toEpochMilli()

    @Before
    fun setUp() {
        originalTimeZone = TimeZone.getDefault()
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("trac_cash_confirmations_v1", Context.MODE_PRIVATE).edit().clear().commit()
        PdfGeneratorHelper.testActorUidOverride = ownerUid
        ExcelGeneratorHelper.testActorUidOverride = ownerUid
        val membersJson = """[{"uid":"$ownerUid","workspaceId":"$ws","role":"OWNER","status":"ACTIVE"}]"""
        context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE).edit()
            .putString("uid", ownerUid)
            .putString("workspaceId", ws)
            .putString("members", membersJson)
            .commit()
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalTimeZone)
        PdfGeneratorHelper.testActorUidOverride = null
        ExcelGeneratorHelper.testActorUidOverride = null
    }

    // =========================================================================
    // 1. OLD ENTRY INTEGRITY (Unpaid, Partial Cash, Partial UPI, No Double Count)
    // =========================================================================
    @Test
    fun oldEntryUnpaidPartialCashPartialUpiAndReceiptIntegrityNeverDoubleCounted() {
        val nov10 = ist(2025, 11, 10, 9, 0)
        val nov12 = ist(2025, 11, 12, 14, 0)
        val nov15 = ist(2025, 11, 15, 16, 0)

        val customers = listOf(
            CustomerEntity(id = 1L, workspaceId = ws, name = "Velu Farmer", phone = "9842700001"),
            CustomerEntity(id = 2L, workspaceId = ws, name = "Selvam Farmer", phone = "9842700002"),
            CustomerEntity(id = 3L, workspaceId = ws, name = "Raja Farmer", phone = "9842700003")
        )
        // Old Entry 1: ₹10,000 unpaid -> Due = ₹10,000, Cash = ₹0
        // Old Entry 2: ₹10,000 with ₹4,000 Cash -> Due = ₹6,000, Cash = ₹4,000
        // Old Entry 3: ₹10,000 with ₹4,000 UPI -> Due = ₹6,000, Cash = ₹0, Bank/UPI = ₹4,000
        val jobs = listOf(
            JobEntryEntity(
                id = 101L, workspaceId = ws, customerId = 1L, customerName = "Velu Farmer",
                tractorLabel = "T-1", workType = "Old Entry", operatorName = "Muniyappan",
                startTimeMillis = nov10, endTimeMillis = nov10 + 36_000_000L, durationMinutes = 600L,
                hourlyRate = 1_000.0, totalAmount = 10_000.0, amountReceived = 0.0, pendingAmount = 10_000.0,
                isHistorical = true, createdAt = nov10, addedByPartner = "Muniyappan", isSynced = true
            ),
            JobEntryEntity(
                id = 102L, workspaceId = ws, customerId = 2L, customerName = "Selvam Farmer",
                tractorLabel = "T-1", workType = "Old Entry", operatorName = "Muniyappan",
                startTimeMillis = nov12, endTimeMillis = nov12 + 36_000_000L, durationMinutes = 600L,
                hourlyRate = 1_000.0, totalAmount = 10_000.0, amountReceived = 4_000.0, pendingAmount = 6_000.0,
                isHistorical = true, createdAt = nov12, addedByPartner = "Muniyappan", isSynced = true
            ),
            JobEntryEntity(
                id = 103L, workspaceId = ws, customerId = 3L, customerName = "Raja Farmer",
                tractorLabel = "T-1", workType = "Old Entry", operatorName = "Muniyappan",
                startTimeMillis = nov15, endTimeMillis = nov15 + 36_000_000L, durationMinutes = 600L,
                hourlyRate = 1_000.0, totalAmount = 10_000.0, amountReceived = 4_000.0, pendingAmount = 6_000.0,
                isHistorical = true, createdAt = nov15, addedByPartner = "Muniyappan", isSynced = true
            )
        )
        val payments = listOf(
            PaymentEntity(
                id = 201L, workspaceId = ws, customerId = 2L, customerName = "Selvam Farmer",
                jobEntryId = 102L, amount = 4_000.0, paymentMethod = "Cash",
                collectedAt = nov12, createdAt = nov12, isSynced = true
            ),
            PaymentEntity(
                id = 202L, workspaceId = ws, customerId = 3L, customerName = "Raja Farmer",
                jobEntryId = 103L, amount = 4_000.0, paymentMethod = "UPI",
                collectedAt = nov15, createdAt = nov15, isSynced = true
            )
        )
        val input = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = "PMS",
            customers = customers,
            jobs = jobs,
            payments = payments,
            workspaceMembers = members,
            partners = partners
        )

        val novStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forMonth(2025, 11))
        assertEquals(30_000.0, novStmt.profitability.workBilled, 0.001)
        assertEquals(4_000.0, novStmt.collectionSummary.cashCollected, 0.001)
        assertEquals(4_000.0, novStmt.collectionSummary.nonCashCollected, 0.001)
        assertEquals(8_000.0, novStmt.collectionSummary.datedTotalCollected, 0.001)
        assertEquals(22_000.0, novStmt.receivablesSummary.liveTotalCustomerDues, 0.001)
        assertEquals(0.0, (novStmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertEquals(4_000.0, (novStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertEquals(0.0, novStmt.disclosure.undated.undatedLegacyReceiptsAmount, 0.001)

        // Verify Dec opens automatically at ₹4,000 Recorded from Nov Old Entry cash receipt!
        val decStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forMonth(2025, 12))
        assertEquals(4_000.0, (decStmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertEquals(4_000.0, (decStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)

        // Verify thermal receipt builder on Old Entry preserves stable reference & exact figures
        val bill = ReceiptDataBuilder.fromJobEntry(jobs[1], ReceiptContentPreferences(), paymentMethod = "Cash")
        assertTrue(bill.isHistoricalOldEntry)
        assertEquals(ReceiptFormatters.stableBillRef(ws, 102L), bill.billReference)
        assertEquals(10_000.0, bill.totalAmount, 0.001)
        assertEquals(4_000.0, bill.amountReceived, 0.001)
        assertEquals(6_000.0, bill.balanceDue, 0.001)
    }

    // =========================================================================
    // 2. PMS SYNTHETIC REFERENCE DATASET RECONCILIATION (All-Time, Dec, Jan, Screens, PDF, Excel)
    // =========================================================================
    @Test
    fun pmsSyntheticReferenceDatasetReconcilesAcrossAllReportsAndExportsWithoutHardcoding() {
        val input = buildPmsReferenceInput()

        // All-Time (OVERALL)
        val overallStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.overall())
        assertEquals(2_23_060.0, overallStmt.collectionSummary.totalIncludingUndatedForOverall, 0.001)
        assertEquals(2_000.0, overallStmt.collectionSummary.nonCashCollected, 0.001)
        assertEquals(2_21_060.0, overallStmt.collectionSummary.cashCollected, 0.001)
        assertEquals(1_91_370.0, overallStmt.profitability.businessPaidExpensesNet, 0.001)
        assertEquals(4_400.0, overallStmt.profitability.personallyFundedExpensesNet, 0.001)
        assertEquals(28_500.0, overallStmt.withdrawalSummary.totalWithdrawals, 0.001)
        assertEquals(11, overallStmt.cashReconciliation.adjustmentsCount)
        assertEquals(-690.0, overallStmt.cashReconciliation.verifiedCashAdjustments, 0.001)
        assertEquals(500.0, overallStmt.cashReconciliation.verifiedNetCashMovement, 0.001) // 1,190 tx cash - 690 adj
        val overallOpen = overallStmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded
        val overallClose = overallStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded
        assertEquals(0.0, overallOpen.amount, 0.001)
        assertEquals(500.0, overallClose.amount, 0.001)
        assertFalse(overallClose.isVerified)

        // Dec 2025 bounded month
        val decStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forMonth(2025, 12))
        val decOpen = decStmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded
        val decClose = decStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded
        assertEquals(22_090.0, decOpen.amount, 0.001)
        assertTrue(decOpen.includesPrePeriodHistory)
        assertEquals(32_900.0, decStmt.cashReconciliation.verifiedCashInflows, 0.001)
        assertEquals(25_300.0, decStmt.cashReconciliation.verifiedBusinessCashOutflows, 0.001)
        assertEquals(28_500.0, decStmt.cashReconciliation.verifiedWithdrawalsOutflows, 0.001)
        assertEquals(-690.0, decStmt.cashReconciliation.verifiedCashAdjustments, 0.001)
        assertEquals(-21_590.0, decStmt.cashReconciliation.verifiedNetCashMovement, 0.001)
        assertEquals(500.0, decClose.amount, 0.001)

        // Jan 2026 consecutive month: zero Jan movement -> opens at ₹500 Recorded and closes at ₹500 Recorded
        val janStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forMonth(2026, 1))
        val janOpen = janStmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded
        val janClose = janStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded
        assertEquals(500.0, janOpen.amount, 0.001)
        assertEquals(0.0, janStmt.cashReconciliation.verifiedNetCashMovement, 0.001)
        assertEquals(500.0, janClose.amount, 0.001)

        // Home projection matches ₹1,190 tx cash + (-₹690) adj = ₹500
        val baseTxCash = FinancialCalculationEngine.cashAvailableWithStage3(
            payments = input.payments,
            expenses = input.expenses,
            withdrawals = input.withdrawals,
            scope = FinancialScope(mode = FinancialScopeMode.OVERALL, workspaceId = ws),
            jobs = input.jobs
        )
        assertEquals(1_190.0, baseTxCash, 0.001)
        val homeCash = UnifiedCashProjection.project(ws, baseTxCash, input.cashBalanceState)
        assertEquals(500.0, homeCash.authoritativeAvailableCash, 0.001)

        // Business Overview (filtered by partner2Uid in Dec AND overall) preserves whole-business ₹500 cash & Recorded ₹22,090..₹500
        val overviewFiltered = ReportingProjectionEngine.projectBusinessOverview(
            input = input,
            scope = FinancialScope(mode = FinancialScopeMode.MONTHLY, year = 2025, month = 12),
            selectedMemberUid = partner2Uid
        )
        assertEquals(500.0, overviewFiltered.availableBusinessCash, 0.001)
        assertEquals(22_090.0, (overviewFiltered.statement.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertEquals(500.0, (overviewFiltered.statement.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)

        // Withdrawals Report filtered by Perumal keeps All-Time availableCashReference = ₹500
        val wdFiltered = ReportingProjectionEngine.projectWithdrawalsReport(
            input = input,
            dateFilter = ReportDateFilter(period = ReportPeriod.MONTH_YEAR, from = ist(2025, 12, 1), to = ist(2025, 12, 31)),
            selectedPartnerUid = partner2Uid
        )
        assertEquals(10_000.0, wdFiltered.filteredTotal, 0.001)
        assertEquals(500.0, wdFiltered.availableCashReference, 0.001)

        // Balance Sheet matches Dec cash reconciliation and overall profitability
        val balanceSheet = ReportingProjectionEngine.projectBalanceSheet(input, ReportPeriodMode.MONTH_YEAR)
        assertEquals(2_23_060.0, balanceSheet.profitability.totalCollections, 0.001)
        assertEquals(1_95_770.0, balanceSheet.profitability.totalOperatingExpensesNet, 0.001)
        assertEquals(500.0, (balanceSheet.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)

        // My Account preserves exact ₹500 cash and Partner role label ("Partner", never "Owner")
        val myAcc = MyAccountProjectionEngine.project(
            workspaceId = ws,
            businessName = "PMS",
            currency = "₹",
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
            baseCalculatedCash = baseTxCash,
            dateFilter = ReportDateFilter(period = ReportPeriod.ALL_TIME)
        )
        assertEquals(500.0, myAcc.cashProjection!!.authoritativeAvailableCash, 0.001)
        assertEquals("Partner", myAcc.displayRole(isTamil = false))
        assertTrue(myAcc.activities.isNotEmpty())

        // PDF exports (Statement)
        val monthlyPdf = PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(context, settingsEn, decStmt)!!
        val monthlyPdfText = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.allDrawnTexts }.joinToString("\n")
        assertTrue(monthlyPdfText.contains("From saved records"))
        assertTrue(monthlyPdfText.contains("Muniyappan (Partner)"))
        assertFalse(monthlyPdfText.contains("Muniyappan (Owner)"))
        assertTrue(monthlyPdf.length() > 1000L)

        // Excel export (Monthly Statement Sheet 8 & Balance Sheet)
        val monthlyXlsx = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, settingsEn, decStmt)!!
        val monthlyWb = ExcelWorkbookEngine.readWorkbook(monthlyXlsx)
        val sheet8 = monthlyWb.sheetByName("8. Cash Reconciliation")!!
        val s8Open = sheet8.rows.first { r -> r.cells.any { it.textValue == "1. Opening Cash" } }.cells[2]
        val s8Close = sheet8.rows.first { r -> r.cells.any { it.textValue == "7. Closing Cash" } }.cells[2]
        assertEquals(22_090.0, s8Open.numericValue!!, 0.001)
        assertEquals(500.0, s8Close.numericValue!!, 0.001)
        assertTrue(sheet8.allTextValues().contains("From saved records"))

        val balXlsx = ExcelGeneratorHelper.generateBalanceSheetExcel(
            context = context,
            settings = settingsEn,
            totalSales = balanceSheet.profitability.totalCollections,
            totalExpenses = balanceSheet.profitability.totalOperatingExpensesNet,
            netBalance = balanceSheet.profitability.totalOperatingNet,
            periodSummary = emptyList(),
            balanceSheetSnapshot = balanceSheet
        )!!
        val balWb = ExcelWorkbookEngine.readWorkbook(balXlsx)
        assertTrue(balWb.allTextValues().contains("From saved records"))
    }

    // =========================================================================
    // 3. CONTINUOUS IST CHAIN ACROSS ALL TIME SCOPES + DEVICE TIMEZONE INVARIANCE
    // =========================================================================
    @Test
    fun continuousRunningChainAcrossDailyWeeklyMonthlyYearlyCustomAndAllTimeInIst() {
        val d1 = ist(2026, 3, 2, 23, 59)  // March 2 IST
        val d2 = ist(2026, 3, 3, 0, 5)    // March 3 00:05 IST (= March 2 18:35 UTC)
        val d3 = ist(2026, 3, 10, 12, 0)  // March 10 IST

        val input = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = "PMS",
            jobs = listOf(
                JobEntryEntity(id = 1L, workspaceId = ws, customerId = 1L, customerName = "C1", operatorName = "Muniyappan", tractorLabel = "T-1", workType = "Ploughing", durationMinutes = 60L, totalAmount = 1_000.0, amountReceived = 1_000.0, pendingAmount = 0.0, addedByPartner = "Muniyappan", startTimeMillis = d1, endTimeMillis = d1, isSynced = true),
                JobEntryEntity(id = 2L, workspaceId = ws, customerId = 1L, customerName = "C1", operatorName = "Muniyappan", tractorLabel = "T-1", workType = "Ploughing", durationMinutes = 60L, totalAmount = 2_000.0, amountReceived = 2_000.0, pendingAmount = 0.0, addedByPartner = "Muniyappan", startTimeMillis = d2, endTimeMillis = d2, isSynced = true),
                JobEntryEntity(id = 3L, workspaceId = ws, customerId = 1L, customerName = "C1", operatorName = "Muniyappan", tractorLabel = "T-1", workType = "Ploughing", durationMinutes = 60L, totalAmount = 500.0, amountReceived = 500.0, pendingAmount = 0.0, addedByPartner = "Muniyappan", startTimeMillis = d3, endTimeMillis = d3, isSynced = true)
            ),
            payments = listOf(
                PaymentEntity(id = 11L, workspaceId = ws, customerId = 1L, customerName = "C1", jobEntryId = 1L, amount = 1_000.0, paymentMethod = "Cash", collectedAt = d1, createdAt = d1, isSynced = true),
                PaymentEntity(id = 12L, workspaceId = ws, customerId = 1L, customerName = "C1", jobEntryId = 2L, amount = 2_000.0, paymentMethod = "Cash", collectedAt = d2, createdAt = d2, isSynced = true),
                PaymentEntity(id = 13L, workspaceId = ws, customerId = 1L, customerName = "C1", jobEntryId = 3L, amount = 500.0, paymentMethod = "Cash", collectedAt = d3, createdAt = d3, isSynced = true)
            ),
            expenses = listOf(
                ExpenseEntity(id = 21L, workspaceId = ws, tractorLabel = "T-1", expenseType = "Diesel", amount = 300.0, paidBy = "Business Paid", addedByPartner = "Muniyappan", dateTimestamp = d2, createdAt = d2, isSynced = true)
            ),
            workspaceMembers = members,
            partners = partners
        )

        // Force JVM timezone to Los Angeles (-08:00) to prove IST invariance!
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))

        val day2Stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input, ReportPeriodSpec(ReportPeriodMode.SPECIFIC_DATE, anchorMillis = d1)
        )
        assertEquals(0.0, (day2Stmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertEquals(1_000.0, (day2Stmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)

        val day3Stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input, ReportPeriodSpec(ReportPeriodMode.SPECIFIC_DATE, anchorMillis = d2)
        )
        assertEquals(1_000.0, (day3Stmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertEquals(2_700.0, (day3Stmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001) // 1000 + 2000 - 300

        val weekStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input, ReportPeriodSpec.forCustomRange(ist(2026, 3, 2, 0, 0), ist(2026, 3, 8, 23, 59))
        )
        assertEquals(0.0, (weekStmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertEquals(2_700.0, (weekStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)

        val customAfterStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input, ReportPeriodSpec.forCustomRange(ist(2026, 3, 9, 0, 0), ist(2026, 3, 15, 23, 59))
        )
        assertEquals(2_700.0, (customAfterStmt.cashReconciliation.openingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertEquals(3_200.0, (customAfterStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)

        val monthStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forMonth(2026, 3))
        val yearStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.forYear(2026))
        val allStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, ReportPeriodSpec.overall())
        assertEquals(3_200.0, (monthStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertEquals(3_200.0, (yearStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
        assertEquals(3_200.0, (allStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded).amount, 0.001)
    }

    // =========================================================================
    // 4. EDGE CASES: Negative Balance, Paise Precision, Offline Cache, Pending/Rejected, Backdated Confirmation
    // =========================================================================
    @Test
    fun edgeCasesNegativeBalancePaisePrecisionOfflineCacheAndBackdatedConfirmation() {
        // 4a. Negative recorded cash (-₹250) and exact paise precision across 300 fractional entries (₹0.33 * 300 = ₹99.00)
        val mar5 = ist(2026, 3, 5, 11, 0)
        val fractionalPayments = (1..300).map { i ->
            PaymentEntity(
                id = i.toLong(), workspaceId = ws, customerId = 1L, customerName = "C1",
                jobEntryId = 1L, amount = 0.33, paymentMethod = "Cash", collectedAt = mar5, createdAt = mar5, isSynced = true
            )
        }
        val fractionalInput = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = "PMS",
            jobs = listOf(JobEntryEntity(id = 1L, workspaceId = ws, customerId = 1L, customerName = "C1", operatorName = "Muniyappan", tractorLabel = "T-1", workType = "Ploughing", durationMinutes = 60L, totalAmount = 99.0, amountReceived = 99.0, pendingAmount = 0.0, addedByPartner = "Muniyappan", startTimeMillis = mar5, endTimeMillis = mar5, isSynced = true)),
            payments = fractionalPayments,
            expenses = listOf(ExpenseEntity(id = 1L, workspaceId = ws, tractorLabel = "T-1", expenseType = "Repair", amount = 349.0, paidBy = "Business Paid", addedByPartner = "Muniyappan", dateTimestamp = mar5, createdAt = mar5, isSynced = true)),
            workspaceMembers = members
        )
        val negStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(fractionalInput, ReportPeriodSpec.forMonth(2026, 3))
        val negClosing = negStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Recorded
        assertEquals(-250.0, negClosing.amount, 0.0) // 99.00 - 349.00 exact zero float drift!

        // 4b. Cached offline cash adjustments (servedFromCache=true, confirmed=false) are preserved and clearly disclosed
        val cachedState = CashBalanceState(
            workspaceId = ws,
            enabled = true,
            totalAdjustmentPaise = -69_000L,
            revision = 11L,
            loaded = true,
            confirmed = false,
            servedFromCache = true,
            edits = listOf(
                CashBalanceEdit(
                    id = "c1", workspaceId = ws, revision = 11L,
                    beforePaise = 119_000L, deltaPaise = -69_000L, afterPaise = 50_000L,
                    reason = "Recount", actorUid = ownerUid, actorName = "Muniyappan",
                    confirmedAt = mar5
                )
            )
        )
        val homeCached = UnifiedCashProjection.project(ws, 1_190.0, cachedState)
        assertEquals(500.0, homeCached.authoritativeAvailableCash, 0.001)
        assertEquals("Last known cash · Waiting to sync", homeCached.shortStatusLabel(isTamil = false, hasPhysicalConfirmation = false))

        // 4c. Pending/rejected operations block automatic Recorded closing and require review
        val pendingInput = fractionalInput.copy(
            pendingOperations = listOf(
                PendingOperationEntity(
                    operationId = "p1", workspaceId = ws, actorUid = ownerUid,
                    entityType = "EXPENSE", entityId = 999L, mutationType = "UPSERT",
                    sequence = 1L, actionTime = mar5, payloadJson = "{}", state = "PENDING"
                )
            )
        )
        val pendingStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(pendingInput, ReportPeriodSpec.overall())
        assertTrue(pendingStmt.cashReconciliation.closingCashBalance is CashBalanceStatus.Unverified)
        assertTrue(UnverifiedCashReason.PENDING_SYNC_OPERATIONS in (pendingStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Unverified).reasons)

        // 4d. Tamil status badge labels distinguish Recorded vs Physically Verified cleanly
        assertEquals("சேமித்த பதிவுகளிலிருந்து", PlainCashStatusFormatter.statusBadgeLabel(negClosing, isTamil = true))
        assertEquals(
            "நேரில் உறுதிப்படுத்தப்பட்டது",
            PlainCashStatusFormatter.statusBadgeLabel(CashBalanceStatus.Verified(500.0), isTamil = true)
        )

        // 4e. Backdated cash entry added after shared confirmation still triggers BACKDATED_CHANGE_AFTER_CONFIRMATION
        val conf = DatedCashConfirmation(
            confirmationId = "c_shared", workspaceId = ws,
            confirmedAmountPaise = 50_000L, effectiveAtMillis = ist(2026, 3, 6, 10, 0),
            confirmedByUid = ownerUid, confirmedByName = "Muniyappan", isSharedAuthoritative = true
        )
        val backdatedStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            fractionalInput.copy(
                payments = fractionalInput.payments + PaymentEntity(
                    id = 999L, workspaceId = ws, customerId = 1L, customerName = "Late Entry",
                    jobEntryId = 1L, amount = 100.0, paymentMethod = "Cash",
                    collectedAt = mar5, createdAt = ist(2026, 3, 8, 9, 0), isSynced = true
                ),
                cashConfirmations = listOf(conf)
            ),
            ReportPeriodSpec.overall()
        )
        val backdatedClosing = backdatedStmt.cashReconciliation.closingCashBalance as CashBalanceStatus.Unverified
        assertTrue(UnverifiedCashReason.BACKDATED_CHANGE_AFTER_CONFIRMATION in backdatedClosing.reasons)
    }

    // =========================================================================
    // 5. LIVE UI VERIFICATION ON HOME, STATEMENT & BALANCE SHEET
    // =========================================================================
    @Test
    fun homeUiRendersConsistentRecordedCashAndPartnerRoleWithoutHardcoding() {
        val input = buildPmsReferenceInput()
        val homeProj = UnifiedCashProjection.project(ws, 1_190.0, input.cashBalanceState)
        val homeBreakdown = UnifiedCashProjection.buildAvailableBalanceBreakdown(
            workspaceId = ws,
            jobs = input.jobs,
            payments = input.payments,
            expenses = input.expenses,
            withdrawals = input.withdrawals,
            cashProjection = homeProj
        )

        compose.setContent {
            MyApplicationTheme {
                HomeScreen(
                    settings = settingsEn,
                    totalRecorded = 1_089_201.0,
                    totalPending = 866_141.0,
                    totalCustomerDue = 866_141.0,
                    availableBalance = homeProj.authoritativeAvailableCash,
                    cashProjection = homeProj,
                    lastCashConfirmation = null,
                    canManageCash = true,
                    onConfirmCash = {},
                    onAdjustCash = {},
                    onOpenCashHistory = {},
                    balanceBreakdown = homeBreakdown,
                    recentJobs = emptyList(),
                    recordedJobCount = 313,
                    recordedCustomerCount = 111,
                    isOwner = true,
                    currentUid = ownerUid,
                    workspaceMembers = members,
                    authenticatedUserName = "Muniyappan",
                    authenticatedUserRole = "OWNER",
                    onDeleteJob = {}
                )
            }
        }
        compose.onNodeWithText("Partner: Muniyappan").assertExists()
        assertTrue(compose.onAllNodesWithText("₹500").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("Calculated from saved records").assertExists()
        compose.onNodeWithText("Physical cash not confirmed").assertDoesNotExist()
        compose.onNodeWithTag("btn_confirm_cash_balance").assertDoesNotExist()
        compose.onNodeWithTag("view_balance_details_toggle").performScrollTo().assertExists()
    }

    @Test
    fun statementAndBalanceSheetUiRenderRecordedOpeningAndClosingCashWithPartnerTerminology() {
        val input = buildPmsReferenceInput()
        compose.setContent {
            MyApplicationTheme {
                com.example.ui.screens.report.MonthlyBusinessStatementScreen(
                    snapshotInput = input,
                    initialPeriodSpec = ReportPeriodSpec.forMonth(2025, 12)
                )
            }
        }
        compose.onNodeWithTag("monthly_business_statement_list")
            .performScrollToNode(androidx.compose.ui.test.hasTestTag("statement_cash_reconciliation_card"))
        compose.onNode(
            androidx.compose.ui.test.hasTestTag("statement_opening_cash") and
                androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("₹22,090", substring = true))
        ).assertExists()
        compose.onNode(
            androidx.compose.ui.test.hasTestTag("statement_closing_cash") and
                androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("₹500", substring = true))
        ).assertExists()
        assertTrue(compose.onAllNodesWithText("From saved records", substring = true).fetchSemanticsNodes().size >= 2)
    }

    private fun buildPmsReferenceInput(): ReportingSnapshotInput {
        val nov10 = ist(2025, 11, 10, 9, 0)
        val nov20 = ist(2025, 11, 20, 14, 0)
        val dec01 = ist(2025, 12, 1, 9, 0)
        val dec10 = ist(2025, 12, 10, 12, 0)
        val dec15 = ist(2025, 12, 15, 16, 0)

        val jobs = listOf(
            JobEntryEntity(
                id = 1L, workspaceId = ws, customerId = 1L, customerName = "Pre-Dec Old Entry Work",
                tractorLabel = "T-01", workType = "Old Entry", operatorName = "Muniyappan",
                startTimeMillis = nov10, endTimeMillis = nov10 + 3_600_000L, durationMinutes = 600L,
                totalAmount = 1_90_160.0, amountReceived = 1_90_160.0, pendingAmount = 0.0,
                isHistorical = true, createdAt = nov10, addedByPartner = "Muniyappan",
                entryForUid = ownerUid, financialAttributionUid = ownerUid, createdByUid = ownerUid, isSynced = true
            ),
            JobEntryEntity(
                id = 2L, workspaceId = ws, customerId = 2L, customerName = "December Farmer",
                tractorLabel = "T-01", workType = "Rotavator", operatorName = "Muniyappan",
                startTimeMillis = dec01, endTimeMillis = dec01 + 3_600_000L, durationMinutes = 120L,
                totalAmount = 32_900.0, amountReceived = 32_900.0, pendingAmount = 0.0,
                createdAt = dec01, addedByPartner = "Muniyappan",
                entryForUid = ownerUid, financialAttributionUid = ownerUid, createdByUid = ownerUid, isSynced = true
            )
        )

        val payments = listOf(
            PaymentEntity(
                id = 11L, workspaceId = ws, customerId = 1L, customerName = "Pre-Dec Old Entry Work",
                jobEntryId = 1L, amount = 1_88_160.0, paymentMethod = "Cash",
                collectedAt = nov10, createdAt = nov10, collectorUid = ownerUid, collectorName = "Muniyappan", isSynced = true
            ),
            PaymentEntity(
                id = 12L, workspaceId = ws, customerId = 1L, customerName = "Pre-Dec Old Entry Work",
                jobEntryId = 1L, amount = 2_000.0, paymentMethod = "UPI",
                collectedAt = nov20, createdAt = nov20, collectorUid = ownerUid, collectorName = "Muniyappan", isSynced = true
            ),
            PaymentEntity(
                id = 13L, workspaceId = ws, customerId = 2L, customerName = "December Farmer",
                jobEntryId = 2L, amount = 32_900.0, paymentMethod = "Cash",
                collectedAt = dec10, createdAt = dec10, collectorUid = ownerUid, collectorName = "Muniyappan", isSynced = true
            )
        )

        val expenses = listOf(
            ExpenseEntity(
                id = 21L, workspaceId = ws, tractorLabel = "T-01", expenseType = "Diesel",
                amount = 1_66_070.0, dateTimestamp = nov20, createdAt = nov20,
                addedByPartner = "Muniyappan", paidBy = "Business Paid", createdByUid = ownerUid, isSynced = true
            ),
            ExpenseEntity(
                id = 22L, workspaceId = ws, tractorLabel = "T-01", expenseType = "Spare Parts",
                amount = 3_500.0, dateTimestamp = nov20, createdAt = nov20,
                addedByPartner = "Muniyappan", paidBy = "I Paid", paidByUid = ownerUid, paidByPartner = "Muniyappan", createdByUid = ownerUid, isSynced = true
            ),
            ExpenseEntity(
                id = 23L, workspaceId = ws, tractorLabel = "T-01", expenseType = "Diesel",
                amount = 25_300.0, dateTimestamp = dec10, createdAt = dec10,
                addedByPartner = "Muniyappan", paidBy = "Business Paid", createdByUid = ownerUid, isSynced = true
            ),
            ExpenseEntity(
                id = 24L, workspaceId = ws, tractorLabel = "T-01", expenseType = "Spare Parts",
                amount = 900.0, dateTimestamp = dec15, createdAt = dec15,
                addedByPartner = "Muniyappan", paidBy = "I Paid", paidByUid = ownerUid, paidByPartner = "Muniyappan", createdByUid = ownerUid, isSynced = true
            )
        )

        val withdrawals = listOf(
            WithdrawalEntity(id = 31L, workspaceId = ws, partnerName = "Muniyappan", targetPartnerUid = ownerUid, amount = 4_500.0, timestamp = dec15, createdAt = dec15, category = "PROFIT_SHARE", createdByUid = ownerUid, isSynced = true),
            WithdrawalEntity(id = 32L, workspaceId = ws, partnerName = "Perumal", targetPartnerUid = partner2Uid, amount = 10_000.0, timestamp = dec15, createdAt = dec15, category = "PROFIT_SHARE", createdByUid = ownerUid, isSynced = true),
            WithdrawalEntity(id = 33L, workspaceId = ws, partnerName = "Sriram", targetPartnerUid = partner3Uid, amount = 14_000.0, timestamp = dec15, createdAt = dec15, category = "PROFIT_SHARE", createdByUid = ownerUid, isSynced = true)
        )

        // 11 realistic cash adjustment revisions including Rev 5 (+₹4,500) & Rev 6 (-₹4,500) summing to -₹690
        val deltasPaise = listOf(-10_000L, -5_000L, 2_000L, -6_000L, 450_000L, -450_000L, -15_000L, 5_000L, -20_000L, -10_000L, -10_000L)
        var running = 119_000L
        val edits = deltasPaise.mapIndexed { index, delta ->
            val rev = (index + 1).toLong()
            val before = running
            running += delta
            CashBalanceEdit(
                id = "pms_rev_$rev",
                workspaceId = ws,
                revision = rev,
                beforePaise = before,
                afterPaise = running,
                deltaPaise = delta,
                reason = if (rev == 5L || rev == 6L) "Test adjustment and reversal" else "Cash drawer correction",
                actorUid = ownerUid,
                actorName = "Muniyappan",
                confirmedAt = dec15 + (rev * 60_000L)
            )
        }
        val cashState = CashBalanceState(
            workspaceId = ws,
            enabled = true,
            totalAdjustmentPaise = -69_000L,
            revision = 11L,
            loaded = true,
            confirmed = true,
            servedFromCache = false,
            edits = edits
        )

        return ReportingSnapshotInput(
            workspaceId = ws,
            businessName = "PMS",
            currency = "₹",
            jobs = jobs,
            payments = payments,
            customers = listOf(
                CustomerEntity(id = 1L, workspaceId = ws, name = "Pre-Dec Old Entry Work", phone = "9000000011"),
                CustomerEntity(id = 2L, workspaceId = ws, name = "December Farmer", phone = "9000000012")
            ),
            expenses = expenses,
            withdrawals = withdrawals,
            partners = partners,
            workspaceMembers = members,
            cashBalanceState = cashState
        )
    }
}
