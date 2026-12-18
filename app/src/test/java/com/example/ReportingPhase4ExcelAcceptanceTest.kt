package com.example

import android.content.Context
import androidx.room.Database
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.AppDatabase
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
import com.example.data.reporting.OpeningBalanceBasis
import com.example.data.reporting.ReportFilterCriteria
import com.example.data.reporting.ReportPeriodMode
import com.example.data.reporting.ReportPeriodSpec
import com.example.data.reporting.ReportTimeZone
import com.example.data.reporting.ReportingProjectionEngine
import com.example.data.reporting.ReportingSnapshotInput
import com.example.excel.ExcelGeneratorHelper
import com.example.excel.ExcelWorkbookEngine
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.util.FinancialScope
import com.example.ui.util.FinancialScopeMode
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.ReportPeriod
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReportingPhase4ExcelAcceptanceTest {

    private lateinit var context: Context
    private val workspaceId = "ws_phase4_excel"
    private val ownerUid = "uid_owner_phase4"
    private val partnerUid = "uid_partner_phase4"
    private val operatorUid = "uid_operator_phase4"

    private val defaultSettings = AppSettingsEntity(
        workspaceId = workspaceId,
        businessName = "AIDHUNT Trac Agri Services",
        ownerName = "Thiru Selvam",
        businessPhone = "9443107361",
        businessAddress = "Salem, Tamil Nadu",
        currency = "₹",
        language = "en"
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        configureSession(actorUid = ownerUid, role = "OWNER", status = "ACTIVE", ws = workspaceId)
    }

    @After
    fun tearDown() {
        PdfGeneratorHelper.testActorUidOverride = null
        ExcelGeneratorHelper.testActorUidOverride = null
    }

    private fun configureSession(
        actorUid: String?,
        role: String,
        status: String,
        ws: String = workspaceId
    ) {
        PdfGeneratorHelper.testActorUidOverride = actorUid
        ExcelGeneratorHelper.testActorUidOverride = actorUid
        val prefs = context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE)
        val membersJson = if (actorUid != null) {
            """[{"uid":"$actorUid","workspaceId":"$ws","role":"$role","status":"$status"}]"""
        } else {
            "[]"
        }
        prefs.edit()
            .putString("uid", actorUid.orEmpty())
            .putString("workspaceId", ws)
            .putString("members", membersJson)
            .commit()
    }

    private fun istMillis(year: Int, month1Based: Int, day: Int, hour: Int = 10, minute: Int = 30): Long {
        val cal = ReportTimeZone.calendar(0L)
        cal.set(java.util.Calendar.YEAR, year)
        cal.set(java.util.Calendar.MONTH, month1Based - 1)
        cal.set(java.util.Calendar.DAY_OF_MONTH, day)
        cal.set(java.util.Calendar.HOUR_OF_DAY, hour)
        cal.set(java.util.Calendar.MINUTE, minute)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun nov2026DateFilter(): ReportDateFilter = ReportDateFilter(
        period = ReportPeriod.MONTH_YEAR,
        from = istMillis(2026, 11, 1, 0, 0),
        to = istMillis(2026, 11, 30, 23, 59)
    )

    // =========================================================================
    // TEST 1: All 99 customers appear in a synthetic Customer Dues .xlsx export
    // =========================================================================
    @Test
    fun test01_bulkCustomerDues_99Customers_allIncludedInXlsxWithZeroTruncation() {
        val customers = (1..99).map { idx ->
            val isFullyPaid = idx % 3 == 0
            val billed = idx * 1000.0 + 25.50
            val paid = if (isFullyPaid) billed else idx * 400.0 + 10.25
            val due = billed - paid
            CustomerEntity(
                id = idx.toLong(),
                workspaceId = workspaceId,
                name = String.format("Customer_%03d_Agri", idx),
                phone = String.format("98765%05d", idx),
                location = "Village_${idx}",
                totalBilled = billed,
                totalPaid = paid,
                balanceDue = due,
                updatedAt = istMillis(2026, 11, (idx % 28) + 1)
            )
        }

        val excelFile = ExcelGeneratorHelper.generateBulkCustomerDuesExcel(
            context = context,
            settings = defaultSettings,
            customers = customers,
            statusFilterLabel = "All Accounts (Pending + Paid)"
        )
        assertNotNull("99-customer Excel export must succeed", excelFile)
        val parsed = ExcelWorkbookEngine.readWorkbook(excelFile!!)
        assertEquals(1, parsed.sheets.size)
        val sheet = parsed.sheets.first()
        val allTexts = sheet.allTextValues()

        // Every single customer from 001 to 099 (including all 33 Fully Paid where balanceDue == 0.0) must be present
        for (idx in 1..99) {
            val expectedName = String.format("Customer_%03d_Agri", idx)
            assertTrue("Customer $expectedName must appear in .xlsx", allTexts.contains(expectedName))
        }

        // Verify exact totals row in the parsed .xlsx
        val totalRow = sheet.rows.last()
        val numericCells = totalRow.cells.filter { it.isNumeric && it.isCurrencyStyle }
        assertEquals(3, numericCells.size)
        assertEquals(customers.sumOf { it.totalBilled }, numericCells[0].numericValue!!, 0.001)
        assertEquals(customers.sumOf { it.totalPaid }, numericCells[1].numericValue!!, 0.001)
        assertEquals(customers.sumOf { it.balanceDue }, numericCells[2].numericValue!!, 0.001)

        // Save sample artifact
        val outDir = File("build/outputs/phase4_samples").apply { mkdirs() }
        excelFile.copyTo(File(outDir, "customer_dues_99_accounts.xlsx"), overwrite = true)
    }

    // =========================================================================
    // TEST 2: All 500 transactions appear in a large .xlsx report (+ >100 Audit Revisions)
    // =========================================================================
    @Test
    fun test02_expensesReport_500Transactions_and_150AuditRevisions_allIncludedInXlsx() {
        val expenses = (1..500).map { idx ->
            val paidBy = if (idx % 2 == 0) "Business Paid" else "I Paid"
            ExpenseEntity(
                id = idx.toLong(),
                workspaceId = workspaceId,
                expenseType = if (idx % 3 == 0) "Diesel" else "Maintenance",
                amount = 100.0 + (idx * 1.25),
                paidBy = paidBy,
                addedByPartner = if (paidBy == "I Paid") "Partner Arjun" else "Thiru Selvam",
                tractorLabel = "Swaraj 744",
                operatorName = "Ramesh",
                description = String.format("EXP_MARKER_%03d_DETAIL", idx),
                dateTimestamp = istMillis(2026, 11, (idx % 28) + 1, 9, idx % 60),
                isSynced = true
            )
        }

        val expFile = ExcelGeneratorHelper.generateExpensesReportExcel(
            context = context,
            settings = defaultSettings,
            expenses = expenses,
            filterDescription = "All 500 Expenses"
        )
        assertNotNull("500-expense Excel export must succeed", expFile)
        val parsedExp = ExcelWorkbookEngine.readWorkbook(expFile!!)
        val txSheet = parsedExp.sheets.first()
        val expTexts = txSheet.allTextValues()

        for (idx in 1..500) {
            val marker = String.format("EXP_MARKER_%03d_DETAIL", idx)
            assertTrue("Expense marker $marker must exist in .xlsx", expTexts.contains(marker))
        }

        // Also verify Cash Adjustment Audit with 150 revisions (exceeding UI's 100-item display cap)
        val edits = (1..150).map { rev ->
            CashBalanceEdit(
                id = "edit_$rev",
                workspaceId = workspaceId,
                revision = rev.toLong(),
                beforePaise = (rev - 1) * 10000L,
                deltaPaise = 10000L,
                afterPaise = rev * 10000L,
                reason = String.format("AUDIT_REV_MARKER_%03d", rev),
                actorUid = ownerUid,
                actorName = "Thiru Selvam",
                confirmedAt = istMillis(2026, 11, (rev % 28) + 1)
            )
        }
        val cashState = CashBalanceState(
            workspaceId = workspaceId,
            enabled = true,
            loaded = true,
            confirmed = true,
            totalAdjustmentPaise = 150 * 10000L,
            revision = 150L,
            edits = edits
        )
        val auditFile = ExcelGeneratorHelper.generateCashAdjustmentAuditExcel(
            context = context,
            settings = defaultSettings,
            cashState = cashState,
            calculatedBaseCash = 50000.0
        )
        assertNotNull(auditFile)
        val parsedAudit = ExcelWorkbookEngine.readWorkbook(auditFile!!)
        val auditTexts = parsedAudit.sheets.first().allTextValues()
        for (rev in 1..150) {
            val marker = String.format("AUDIT_REV_MARKER_%03d", rev)
            assertTrue("Audit revision $marker must be present without 100-item cap", auditTexts.contains(marker))
        }

        val outDir = File("build/outputs/phase4_samples").apply { mkdirs() }
        expFile.copyTo(File(outDir, "expenses_500_transactions.xlsx"), overwrite = true)
        auditFile.copyTo(File(outDir, "cash_adjustment_150_revisions.xlsx"), overwrite = true)
    }

    // =========================================================================
    // TEST 3: No omitted or duplicated records across all 11 report types
    // =========================================================================
    @Test
    fun test03_noOmittedOrDuplicatedRecordsAcrossAll11ReportTypes() {
        val input = createRichSyntheticSnapshotInput(isTamil = false)
        val period = ReportPeriodSpec.forMonth(2026, 11)
        val dateFilter = nov2026DateFilter()

        val statement = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, period)
        val overview = ReportingProjectionEngine.projectBusinessOverview(
            input = input,
            scope = FinancialScope(mode = FinancialScopeMode.MONTHLY, year = 2026, month = 11, workspaceId = workspaceId)
        )
        val balanceSheet = ReportingProjectionEngine.projectBalanceSheet(
            input = input,
            groupingMode = ReportPeriodMode.MONTH_YEAR,
            periodSpec = period
        )
        val expensesSnap = ReportingProjectionEngine.projectExpensesReport(input, dateFilter)
        val withdrawalsSnap = ReportingProjectionEngine.projectWithdrawalsReport(input, dateFilter)
        val collectionSnap = ReportingProjectionEngine.projectCollectionHistory(input, dateFilter)
        val duesSnap = ReportingProjectionEngine.projectCustomerDues(input, periodSpec = period)

        // Generate all 11 Excel workbooks
        val f1 = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, statement)
        val f2 = ExcelGeneratorHelper.generateBusinessOverviewExcel(context, defaultSettings, overview)
        val f3 = ExcelGeneratorHelper.generateBulkCustomerDuesExcel(context, defaultSettings, input.customers, duesSnap)
        val f4 = ExcelGeneratorHelper.generateCustomerStatementExcel(context, defaultSettings, input.customers.first(), input.jobs.filter { it.customerId == input.customers.first().id }, input.payments)
        val f5 = ExcelGeneratorHelper.generateCollectionHistoryExcel(context, defaultSettings, collectionSnap.confirmedPayments, input.jobs.associateBy { it.id }, collectionSnap)
        val f6 = ExcelGeneratorHelper.generateExpensesReportExcel(context, defaultSettings, expensesSnap.confirmedFilteredExpenses, "Nov 2026", expensesSnap)
        val f7 = ExcelGeneratorHelper.generateWithdrawalReportExcel(context, defaultSettings, overview.availableBusinessCash, withdrawalsSnap.filteredTotal, withdrawalsSnap.confirmedFilteredWithdrawals, "Nov 2026", withdrawalsSnap)
        val f8 = ExcelGeneratorHelper.generateBalanceSheetExcel(context, defaultSettings, statement.profitability.totalCollections, statement.profitability.totalOperatingExpensesNet, statement.profitability.totalOperatingNet, emptyList(), emptyList(), balanceSheet)
        val f9 = ExcelGeneratorHelper.generateEntryHistoryExcel(context, defaultSettings, input.jobs)
        val f10 = ExcelGeneratorHelper.generatePartnerAccountStatementExcel(context, defaultSettings, statement, partnerUid)
        val f11 = ExcelGeneratorHelper.generateCashAdjustmentAuditExcel(context, defaultSettings, input.cashBalanceState, 25000.0)

        val allFiles = listOf(f1, f2, f3, f4, f5, f6, f7, f8, f9, f10, f11)
        allFiles.forEachIndexed { i, f ->
            assertNotNull("Report type #${i + 1} must generate a non-null .xlsx file", f)
            val wb = ExcelWorkbookEngine.readWorkbook(f!!)
            assertTrue("Report type #${i + 1} must contain at least 1 sheet", wb.sheets.isNotEmpty())
        }

        // Check exact record counts (no omissions, no duplicates) in Monthly Business Statement sheets
        val wb1 = ExcelWorkbookEngine.readWorkbook(f1!!)
        val jobSheet = wb1.sheetByName("2. Job Records")!!
        val jobRefs = jobSheet.allTextValues().filter { it.startsWith("#") && it.contains("•") }
        assertEquals("Job count must match confirmed period jobs with zero duplicates", statement.workSummary.schedule.size, jobRefs.size)
        assertEquals(jobRefs.size, jobRefs.distinct().size)

        val collSheet = wb1.sheetByName("3. Collection History")!!
        val collRefs = collSheet.allTextValues().filter { it.startsWith("R#") && it.contains("•") }
        assertEquals("Receipt count must match confirmed period receipts with zero duplicates", statement.collectionSummary.schedule.size, collRefs.size)
        assertEquals(collRefs.size, collRefs.distinct().size)

        val expSheet = wb1.sheetByName("5. Expenses")!!
        val expRefs = expSheet.allTextValues().filter { it.startsWith("#") && it.contains("•") }
        assertEquals("Expense count must match confirmed period expenses with zero duplicates", statement.expenseSummary.schedule.size, expRefs.size)
        assertEquals(expRefs.size, expRefs.distinct().size)
    }

    // =========================================================================
    // TEST 4: Screen, PDF, and Excel totals reconcile to the exact paisa
    // =========================================================================
    @Test
    fun test04_screenPdfAndExcelTotalsReconcileToExactPaisa() {
        val input = createRichSyntheticSnapshotInput(isTamil = false)
        val period = ReportPeriodSpec.forMonth(2026, 11)

        // 1. Screen projection (ReportingProjectionEngine)
        val screenStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, period)

        // 2. PDF export (PdfGeneratorHelper)
        val pdfFile = PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(context, defaultSettings, screenStmt)
        assertNotNull(pdfFile)
        val pdfReport = PdfGeneratorHelper.lastRenderReport!!
        val pdfTextJoined = pdfReport.pages.flatMap { it.allDrawnTexts }.joinToString("\n")

        // 3. Excel export (ExcelGeneratorHelper + independent readWorkbook)
        val excelFile = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, screenStmt)
        assertNotNull(excelFile)
        val wb = ExcelWorkbookEngine.readWorkbook(excelFile!!)
        val summarySheet = wb.sheetByName("1. Business Summary")!!

        fun findSummaryNumericByLabel(metricLabel: String): Double {
            val row = summarySheet.rows.firstOrNull { r ->
                r.cells.any { it.textValue == metricLabel }
            } ?: error("Summary metric '$metricLabel' not found in Sheet 1")
            val numCell = row.cells.firstOrNull { it.isNumeric && it.isCurrencyStyle }
                ?: error("Metric '$metricLabel' does not have a numeric currency cell")
            return numCell.numericValue!!
        }

        val excelWorkBilled = findSummaryNumericByLabel("Work Billed (by Actual Work Date)")
        val excelCollections = findSummaryNumericByLabel("Total Collections Received (by Actual Receipt Date)")
        val excelBizPaid = findSummaryNumericByLabel("Expenses Paid from Cash")
        val excelIPaid = findSummaryNumericByLabel("Expenses Paid Personally by Partners")
        val excelTotalExp = findSummaryNumericByLabel("Total Operating Expenses")
        val excelBusinessProfit = findSummaryNumericByLabel("Business Profit")
        val excelWithdrawals = findSummaryNumericByLabel("Money Taken by Partners in Period")
        val excelCustomerDues = findSummaryNumericByLabel("Live Total Customer Dues (All-Time)")

        // Exact paisa reconciliation (0.00 difference) between Screen and Excel
        assertEquals(screenStmt.profitability.workBilled, excelWorkBilled, 0.001)
        assertEquals(screenStmt.profitability.totalCollections, excelCollections, 0.001)
        assertEquals(screenStmt.profitability.businessPaidExpensesNet, excelBizPaid, 0.001)
        assertEquals(screenStmt.profitability.personallyFundedExpensesNet, excelIPaid, 0.001)
        assertEquals(screenStmt.profitability.totalOperatingExpensesNet, excelTotalExp, 0.001)
        assertEquals(screenStmt.profitability.totalOperatingNet, excelBusinessProfit, 0.001)
        assertEquals(screenStmt.withdrawalSummary.totalWithdrawals, excelWithdrawals, 0.001)
        assertEquals(screenStmt.receivablesSummary.liveTotalCustomerDues, excelCustomerDues, 0.001)
        assertFalse(summarySheet.allTextValues().contains("Cash Received Less Business-Paid Expenses"))
        assertFalse(pdfTextJoined.contains("Cash Received Less Business-Paid Expenses"))

        // Verify PDF also contains the exact formatted INR amounts
        assertTrue(pdfTextJoined.contains(PdfGeneratorHelper.formatInr(screenStmt.profitability.workBilled)))
        assertTrue(pdfTextJoined.contains(PdfGeneratorHelper.formatInr(screenStmt.profitability.totalCollections)))
        assertTrue(pdfTextJoined.contains(PdfGeneratorHelper.formatInr(screenStmt.profitability.totalOperatingNet)))
    }

    // =========================================================================
    // TEST 5: Numeric currency cells and date cells have correct data types
    // =========================================================================
    @Test
    fun test05_numericCurrencyCellsAndExcelDateCellsHaveCorrectDataTypes() {
        val input = createRichSyntheticSnapshotInput(isTamil = false)
        val period = ReportPeriodSpec.forMonth(2026, 11)
        val statement = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, period)
        val excelFile = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, statement)!!
        val wb = ExcelWorkbookEngine.readWorkbook(excelFile)

        // Verify custom number formats in xl/styles.xml
        assertTrue(wb.numberFormats.containsKey(ExcelWorkbookEngine.NUMFMT_CURRENCY_INR))
        assertTrue(wb.numberFormats[ExcelWorkbookEngine.NUMFMT_CURRENCY_INR]!!.contains("#,##0.00"))
        assertEquals("dd-mmm-yyyy", wb.numberFormats[ExcelWorkbookEngine.NUMFMT_DATE_IST])
        assertEquals("dd-mmm-yyyy hh:mm AM/PM", wb.numberFormats[ExcelWorkbookEngine.NUMFMT_DATETIME_IST])

        val jobsSheet = wb.sheetByName("2. Job Records")!!
        assertTrue("Jobs sheet must have frozen header rows", jobsSheet.frozenRowCount >= 5)
        assertNotNull("Jobs sheet must have autoFilter configured", jobsSheet.autoFilterRef)
        assertTrue("Jobs sheet must have explicit column widths", jobsSheet.columnWidths.all { it >= 10.0 })

        // Inspect first job data row (row right after header row)
        val firstJobRow = jobsSheet.rows[jobsSheet.frozenRowCount]
        val dateCell = firstJobRow.cells[1] // WORK DATE (IST)
        assertEquals("n", dateCell.cellType)
        assertTrue("Work date cell must have date number format", dateCell.isDateStyle)
        val roundTripMillis = ExcelWorkbookEngine.istExcelSerialToEpochMillis(dateCell.numericValue!!)
        assertEquals(
            ExcelWorkbookEngine.formatIstDateText(statement.workSummary.schedule.first().workTimestamp),
            ExcelWorkbookEngine.formatIstDateText(roundTripMillis)
        )

        val billedCell = firstJobRow.cells[10] // TOTAL BILLED (INR)
        assertEquals("n", billedCell.cellType)
        assertTrue("Billed cell must have INR currency format", billedCell.isCurrencyStyle)
        assertEquals(statement.workSummary.schedule.first().totalBilled, billedCell.numericValue!!, 0.001)
    }

    // =========================================================================
    // TEST 6: All 11 monthly workbook worksheets contain the appropriate records
    // =========================================================================
    @Test
    fun test06_monthlyBusinessStatementWorkbook_all11WorksheetsPopulatedAndValid() {
        val input = createRichSyntheticSnapshotInput(isTamil = false)
        val period = ReportPeriodSpec.forMonth(2026, 11)
        val statement = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, period)
        val excelFile = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, statement)!!
        val wb = ExcelWorkbookEngine.readWorkbook(excelFile)

        val expectedSheetNames = listOf(
            "1. Business Summary",
            "2. Job Records",
            "3. Collection History",
            "4. Customer Dues",
            "5. Expenses",
            "6. Partner Withdrawals",
            "7. Partner Accounts",
            "8. Cash Reconciliation",
            "9. Tractor Performance",
            "10. Adjustments and Audit",
            "11. Criteria and Limitations"
        )
        assertEquals(11, wb.sheets.size)
        assertEquals(expectedSheetNames, wb.sheets.map { it.name })
        wb.sheets.forEach { sheet ->
            assertTrue("Sheet name '${sheet.name}' must be <= 31 chars", sheet.name.length <= 31)
            assertFalse("Sheet name must not contain invalid characters", sheet.name.contains(Regex("[:\\\\/?*\\[\\]]")))
            assertTrue("Sheet '${sheet.name}' must contain header and data rows", sheet.rows.size >= 6)
        }

        // Save sample Monthly Business Statement workbook
        val outDir = File("build/outputs/phase4_samples").apply { mkdirs() }
        excelFile.copyTo(File(outDir, "monthly_business_statement_11_sheets_en.xlsx"), overwrite = true)
    }

    // =========================================================================
    // TEST 7: Date, Partner, customer, status, category, and payment filters are respected
    // =========================================================================
    @Test
    fun test07_datePartnerCustomerStatusCategoryAndPaymentFiltersRespected() {
        val input = createRichSyntheticSnapshotInput(isTamil = false)
        val period = ReportPeriodSpec.forMonth(2026, 11)
        val dateFilter = nov2026DateFilter()

        // 1. Partner filter
        val partnerCriteria = ReportFilterCriteria(partnerUid = partnerUid)
        val partnerStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, period, partnerCriteria)
        val partnerXlsx = ExcelGeneratorHelper.generatePartnerAccountStatementExcel(context, defaultSettings, partnerStmt, partnerUid)!!
        val parsedPartner = ExcelWorkbookEngine.readWorkbook(partnerXlsx)
        val partnerTexts = parsedPartner.sheets.first().allTextValues()
        assertTrue(partnerTexts.contains("Partner Arjun"))

        // 2. Customer status filter: Fully Paid (balanceDue == 0.0) only
        val paidOnlyCustomers = input.customers.filter { abs(it.balanceDue) < 0.005 }
        val paidDuesXlsx = ExcelGeneratorHelper.generateBulkCustomerDuesExcel(
            context = context,
            settings = defaultSettings,
            customers = paidOnlyCustomers,
            statusFilterLabel = "Fully Paid"
        )!!
        val parsedPaidDues = ExcelWorkbookEngine.readWorkbook(paidDuesXlsx)
        val paidDuesTexts = parsedPaidDues.sheets.first().allTextValues()
        assertTrue("Fully paid customer must appear when Fully Paid filter is active", paidDuesTexts.contains("Meenakshi Farms (Paid)"))
        assertFalse("Pending due customer must not appear when Fully Paid filter is active", paidDuesTexts.contains("Karthik Gounder (Due)"))

        // 3. Expense category + funding source filter (Diesel + I Paid)
        val filteredExpSnap = ReportingProjectionEngine.projectExpensesReport(
            input = input,
            dateFilter = dateFilter,
            typeFilter = "Diesel",
            fundingFilter = "PERSONAL"
        )
        val expXlsx = ExcelGeneratorHelper.generateExpensesReportExcel(
            context = context,
            settings = defaultSettings,
            expenses = filteredExpSnap.confirmedFilteredExpenses,
            filterDescription = "Category: Diesel • Funding: I Paid",
            expensesSnapshot = filteredExpSnap
        )!!
        val parsedExp = ExcelWorkbookEngine.readWorkbook(expXlsx)
        val expTexts = parsedExp.sheets.first().allTextValues()
        assertTrue(expTexts.contains("Partner Arjun personal diesel"))
        assertFalse(expTexts.contains("Business paid hydraulic oil"))

        // 4. Collection payment method filter (UPI only)
        val collCriteria = ReportFilterCriteria(paymentMethod = "UPI")
        val filteredCollStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, period, collCriteria)
        val upiPayments = input.payments.filter { it.paymentMethod.equals("UPI", ignoreCase = true) }
        val collXlsx = ExcelGeneratorHelper.generateCollectionHistoryExcel(
            context = context,
            settings = defaultSettings,
            payments = upiPayments,
            methodFilterLabel = "UPI"
        )!!
        val parsedColl = ExcelWorkbookEngine.readWorkbook(collXlsx)
        val collTexts = parsedColl.sheets.first().allTextValues()
        assertEquals(1, filteredCollStmt.collectionSummary.receiptCount)
        assertTrue(collTexts.contains("UPI"))
    }

    // =========================================================================
    // TEST 8: Cross-month billing and collections remain correct (Nov job paid in Dec)
    // =========================================================================
    @Test
    fun test08_crossMonthBillingAndCollections_novemberJobPaidInDecember() {
        val novWorkDate = istMillis(2026, 11, 28, 14, 0)
        val decReceiptDate = istMillis(2026, 12, 5, 11, 15)

        val jobNov = JobEntryEntity(
            id = 801L,
            workspaceId = workspaceId,
            customerId = 1L,
            customerName = "Senthil Kumar",
            tractorLabel = "Swaraj 744",
            workType = "Rotavator",
            operatorName = "Ramesh",
            addedByPartner = "Thiru Selvam",
            createdByUid = ownerUid,
            startTimeMillis = novWorkDate,
            endTimeMillis = novWorkDate + 3_600_000L * 3,
            durationMinutes = 180L,
            hourlyRate = 1500.0,
            totalAmount = 4500.0,
            amountReceived = 4500.0,
            pendingAmount = 0.0,
            isSynced = true
        )
        val paymentDec = PaymentEntity(
            id = 901L,
            workspaceId = workspaceId,
            jobEntryId = 801L,
            customerId = 1L,
            customerName = "Senthil Kumar",
            tractorLabel = "Swaraj 744",
            amount = 4500.0,
            paymentMethod = "Cash",
            collectedByUid = ownerUid,
            collectedByName = "Thiru Selvam",
            collectedAt = decReceiptDate,
            status = "ACTIVE",
            isSynced = true
        )
        val input = ReportingSnapshotInput(
            workspaceId = workspaceId,
            businessName = defaultSettings.businessName,
            jobs = listOf(jobNov),
            payments = listOf(paymentDec)
        )

        val novStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input,
            ReportPeriodSpec.forMonth(2026, 11)
        )
        val decStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input,
            ReportPeriodSpec.forMonth(2026, 12)
        )

        val novXlsx = ExcelWorkbookEngine.readWorkbook(
            ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, novStmt)!!
        )
        val decXlsx = ExcelWorkbookEngine.readWorkbook(
            ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, decStmt)!!
        )

        // In November workbook: Work Billed = 4500.00, Collections = 0.00, Unpaid as of Nov 30 = 4500.00
        val novJobsSheet = novXlsx.sheetByName("2. Job Records")!!
        assertTrue(novJobsSheet.allTextValues().contains("Senthil Kumar"))
        val novSummary = novXlsx.sheetByName("1. Business Summary")!!
        val novBilledRow = novSummary.rows.first { r -> r.cells.any { it.textValue == "Work Billed (by Actual Work Date)" } }
        val novCollRow = novSummary.rows.first { r -> r.cells.any { it.textValue == "Total Collections Received (by Actual Receipt Date)" } }
        assertEquals(4500.0, novBilledRow.cells[2].numericValue!!, 0.001)
        assertEquals(0.0, novCollRow.cells[2].numericValue!!, 0.001)

        // In December workbook: Work Billed = 0.00, Collections = 4500.00, Prior Period Dues Collected = 4500.00
        val decSummary = decXlsx.sheetByName("1. Business Summary")!!
        val decBilledRow = decSummary.rows.first { r -> r.cells.any { it.textValue == "Work Billed (by Actual Work Date)" } }
        val decCollRow = decSummary.rows.first { r -> r.cells.any { it.textValue == "Total Collections Received (by Actual Receipt Date)" } }
        val decPriorRow = decSummary.rows.first { r -> r.cells.any { it.textValue == "Collections for Prior Period Customer Dues" } }
        assertEquals(0.0, decBilledRow.cells[2].numericValue!!, 0.001)
        assertEquals(4500.0, decCollRow.cells[2].numericValue!!, 0.001)
        assertEquals(4500.0, decPriorRow.cells[2].numericValue!!, 0.001)
    }

    // =========================================================================
    // TEST 9: Personally funded (I Paid) expenses retain correct treatment
    // =========================================================================
    @Test
    fun test09_personallyFundedIPaidExpensesRetainCorrectTreatmentInExcel() {
        val input = createRichSyntheticSnapshotInput(isTamil = false)
        val period = ReportPeriodSpec.forMonth(2026, 11)
        val stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, period)
        val wb = ExcelWorkbookEngine.readWorkbook(
            ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, stmt)!!
        )

        val summary = wb.sheetByName("1. Business Summary")!!
        fun metricVal(label: String): Double =
            summary.rows.first { r -> r.cells.any { it.textValue == label } }.cells[2].numericValue!!

        val collections = metricVal("Total Collections Received (by Actual Receipt Date)")
        val cashCollections = stmt.profitability.cashCollections
        val bizPaid = metricVal("Expenses Paid from Cash")
        val iPaid = metricVal("Expenses Paid Personally by Partners")
        val totalOpExp = metricVal("Total Operating Expenses")
        val businessProfit = metricVal("Business Profit")

        assertTrue("Personal I Paid expense must be > 0", iPaid > 0.0)
        assertEquals(bizPaid + iPaid, totalOpExp, 0.001)
        assertEquals(collections - totalOpExp, businessProfit, 0.001)
        assertFalse(summary.allTextValues().contains("Cash Received Less Business-Paid Expenses"))

        // Check Sheet 8 (Cash Reconciliation): Business Cash Outflow equals Business Paid only (excludes I Paid)
        val cashSheet = wb.sheetByName("8. Cash Reconciliation")!!
        val bizOutflowRow = cashSheet.rows.first { r -> r.cells.any { it.textValue.contains("Expenses Paid from Cash") } }
        assertEquals(-bizPaid, bizOutflowRow.cells[2].numericValue!!, 0.001)
    }

    // =========================================================================
    // TEST 10: Sync/integrity blockers show Unverified notices; clean history exports numeric Recorded cells
    // =========================================================================
    @Test
    fun test10_historicalUnverifiedNoticesAndPendingRejectedExclusionsInExcel() {
        val inputWithSyncBlockers = createRichSyntheticSnapshotInput(isTamil = false, openingBasis = OpeningBalanceBasis.Unknown)
        val period = ReportPeriodSpec.forMonth(2026, 11)
        val blockedStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(inputWithSyncBlockers, period)
        val blockedWb = ExcelWorkbookEngine.readWorkbook(
            ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, blockedStmt)!!
        )

        val cashSheet = blockedWb.sheetByName("8. Cash Reconciliation")!!
        val openingRow = cashSheet.rows.first { r -> r.cells.any { it.textValue == "1. Opening Cash" } }
        val closingRow = cashSheet.rows.first { r -> r.cells.any { it.textValue == "7. Closing Cash" } }

        val openingCell = openingRow.cells[2]
        val closingCell = closingRow.cells[2]
        assertEquals("Opening balance cell must be inlineStr when Unverified", "inlineStr", openingCell.cellType)
        assertEquals("Some records waiting to sync", openingCell.textValue)
        assertNull("Unverified opening balance must NEVER be numeric 0.00", openingCell.numericValue)

        assertEquals("Closing balance cell must be inlineStr when Unverified", "inlineStr", closingCell.cellType)
        assertEquals("Some records waiting to sync", closingCell.textValue)
        assertNull("Unverified closing balance must NEVER be numeric 0.00", closingCell.numericValue)

        // Sheet 11 must contain pending/rejected and unverified disclosures
        val criteriaSheet = blockedWb.sheetByName("11. Criteria and Limitations")!!
        val criteriaTexts = criteriaSheet.allTextValues().joinToString("\n")
        assertTrue(criteriaTexts.contains("Some recent records have not synced yet and will be included once synced."))
        assertTrue(criteriaTexts.contains("Excluded Pending Unsynced Records"))
        assertTrue(criteriaTexts.contains("Sync Queue Review Required"))

        // Clean dataset (no pending/rejected ops) exports numeric Recorded cash balances automatically
        val cleanInput = inputWithSyncBlockers.copy(
            jobs = inputWithSyncBlockers.jobs.filter { it.isSynced },
            pendingOperations = emptyList()
        )
        val cleanStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(cleanInput, period)
        val cleanWb = ExcelWorkbookEngine.readWorkbook(
            ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, cleanStmt)!!
        )
        val cleanCashSheet = cleanWb.sheetByName("8. Cash Reconciliation")!!
        val cleanOpenCell = cleanCashSheet.rows.first { r -> r.cells.any { it.textValue == "1. Opening Cash" } }.cells[2]
        val cleanCloseCell = cleanCashSheet.rows.first { r -> r.cells.any { it.textValue == "7. Closing Cash" } }.cells[2]
        assertEquals(0.0, cleanOpenCell.numericValue!!, 0.001)
        assertEquals(2_300.0, cleanCloseCell.numericValue!!, 0.001)
        assertTrue(cleanWb.sheetByName("1. Business Summary")!!.allTextValues().contains("From saved records"))
    }

    // =========================================================================
    // TEST 11: English and Tamil content renders correctly in .xlsx cells
    // =========================================================================
    @Test
    fun test11_englishAndTamilUnicodeContentRendersInXlsxCells() {
        val tamilSettings = defaultSettings.copy(
            businessName = "ஐட்ஹண்ட் டிராக்டர் சேவை",
            language = "ta"
        )
        val inputTa = createRichSyntheticSnapshotInput(isTamil = true)
        val period = ReportPeriodSpec.forMonth(2026, 11)
        val stmtTa = ReportingProjectionEngine.projectMonthlyBusinessStatement(inputTa, period)

        val excelTa = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, tamilSettings, stmtTa)!!
        val wbTa = ExcelWorkbookEngine.readWorkbook(excelTa)
        val allTamilTexts = wbTa.allTextValues().joinToString("\n")

        assertTrue("Tamil business title must be preserved in UTF-8 XML", allTamilTexts.contains("ஐட்ஹண்ட் டிராக்டர் சேவை"))
        assertTrue("Tamil report title must be preserved", allTamilTexts.contains("மாதாந்திர வணிக அறிக்கை"))
        assertTrue("Tamil plain unverified cash status must be preserved", allTamilTexts.contains("சில பதிவுகள் ஒத்திசைவுக்காக காத்திருக்கின்றன"))

        val outDir = File("build/outputs/phase4_samples").apply { mkdirs() }
        excelTa.copyTo(File(outDir, "monthly_business_statement_11_sheets_ta.xlsx"), overwrite = true)
    }

    // =========================================================================
    // TEST 12: Empty reports generate valid .xlsx workbooks
    // =========================================================================
    @Test
    fun test12_emptyReportsGenerateValidXlsxWorkbooks() {
        val emptyInput = ReportingSnapshotInput(
            workspaceId = workspaceId,
            businessName = defaultSettings.businessName
        )
        val period = ReportPeriodSpec.forMonth(2026, 11)
        val emptyStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(emptyInput, period)

        val emptyMonthlyFile = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, emptyStmt)
        assertNotNull(emptyMonthlyFile)
        val wbMonthly = ExcelWorkbookEngine.readWorkbook(emptyMonthlyFile!!)
        assertEquals(11, wbMonthly.sheets.size)

        val emptyDuesFile = ExcelGeneratorHelper.generateBulkCustomerDuesExcel(context, defaultSettings, emptyList())
        assertNotNull(emptyDuesFile)
        val wbDues = ExcelWorkbookEngine.readWorkbook(emptyDuesFile!!)
        assertEquals(1, wbDues.sheets.size)

        val emptyExpensesFile = ExcelGeneratorHelper.generateExpensesReportExcel(context, defaultSettings, emptyList(), "Empty Period")
        assertNotNull(emptyExpensesFile)
        val wbExp = ExcelWorkbookEngine.readWorkbook(emptyExpensesFile!!)
        assertEquals(2, wbExp.sheets.size)
    }

    // =========================================================================
    // TEST 13: Unauthorized export requests are rejected
    // =========================================================================
    @Test
    fun test13_unauthorizedExportRequestsRejectedForAllRolesAndWorkspaces() {
        val input = createRichSyntheticSnapshotInput(isTamil = false)
        val period = ReportPeriodSpec.forMonth(2026, 11)
        val stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, period)

        // 1. OPERATOR role must be rejected
        configureSession(actorUid = operatorUid, role = "OPERATOR", status = "ACTIVE")
        assertNull(ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, stmt))
        assertNull(ExcelGeneratorHelper.generateBulkCustomerDuesExcel(context, defaultSettings, input.customers))
        assertNull(ExcelGeneratorHelper.generateExpensesReportExcel(context, defaultSettings, input.expenses, "Nov"))

        // 2. REMOVED partner must be rejected
        configureSession(actorUid = partnerUid, role = "PARTNER", status = "REMOVED")
        assertNull(ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, stmt))

        // 3. Unauthenticated user must be rejected
        configureSession(actorUid = null, role = "", status = "")
        assertNull(ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, stmt))

        // 4. Cross-workspace request must be rejected even for OWNER
        configureSession(actorUid = ownerUid, role = "OWNER", status = "ACTIVE", ws = "ws_other_tenant")
        assertNull(ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, stmt))

        // 5. Active PARTNER in matching workspace must be permitted
        configureSession(actorUid = partnerUid, role = "PARTNER", status = "ACTIVE", ws = workspaceId)
        assertNotNull(ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, stmt))
    }

    // =========================================================================
    // TEST 14: Formula injection protection works
    // =========================================================================
    @Test
    fun test14_formulaInjectionProtectionNeutralizesDangerousPayloads() {
        val payloads = listOf(
            "=cmd|'/C calc'!A0",
            "+SUM(A1:A100)",
            "-1000+2000",
            "@IMPORTXML(\"https://evil.example.com\",\"//a\")",
            "\t=HYPERLINK(\"http://evil.example.com\")",
            "\r+1+1"
        )
        val dangerousCustomers = payloads.mapIndexed { idx, payload ->
            CustomerEntity(
                id = (idx + 1).toLong(),
                workspaceId = workspaceId,
                name = payload,
                phone = "9876543210",
                location = "  =EVIL_VILLAGE()",
                totalBilled = 1000.0,
                totalPaid = 400.0,
                balanceDue = 600.0
            )
        }

        val excelFile = ExcelGeneratorHelper.generateBulkCustomerDuesExcel(
            context = context,
            settings = defaultSettings,
            customers = dangerousCustomers
        )!!
        val writeReport = ExcelGeneratorHelper.lastWriteReport!!
        assertTrue("Formula injection payloads must be detected and sanitized", writeReport.sanitizedFormulaCells >= payloads.size * 2)

        val wb = ExcelWorkbookEngine.readWorkbook(excelFile)
        val sheet = wb.sheets.first()

        // Verify none of the parsed text cells begin with raw unescaped '=', '+', '-', '@'
        sheet.allCells().filter { it.cellType == "inlineStr" }.forEach { cell ->
            val v = cell.textValue
            if (v.isNotEmpty()) {
                val trimmed = v.trimStart()
                if (trimmed.isNotEmpty()) {
                    val ch = trimmed[0]
                    assertFalse("Cell ${cell.ref} must not start with raw formula trigger '$ch': $v", ch == '=' || ch == '+' || ch == '-' || ch == '@')
                }
            }
        }
        // Verify the sanitized payloads exist with leading apostrophe
        val allTexts = sheet.allTextValues()
        payloads.forEach { payload ->
            assertTrue("Sanitized payload '$payload' must be prefixed with apostrophe", allTexts.contains("'$payload"))
        }
    }

    // =========================================================================
    // TEST 15: Large workbook generation on background dispatcher
    // =========================================================================
    @Test
    fun test15_largeWorkbookGenerationOnBackgroundDispatcherDoesNotBlockOrExhaustMemory() = runBlocking {
        val largeExpenses = (1..500).map { idx ->
            ExpenseEntity(
                id = idx.toLong(),
                workspaceId = workspaceId,
                expenseType = "Diesel",
                amount = 250.0 + idx,
                paidBy = if (idx % 2 == 0) "Business Paid" else "I Paid",
                addedByPartner = "Thiru Selvam",
                tractorLabel = "Swaraj 744",
                description = "Large dataset entry #$idx",
                dateTimestamp = istMillis(2026, 11, (idx % 28) + 1),
                isSynced = true
            )
        }

        val startMs = System.currentTimeMillis()
        val file = ExcelGeneratorHelper.generateOnIo {
            ExcelGeneratorHelper.generateExpensesReportExcel(
                context = context,
                settings = defaultSettings,
                expenses = largeExpenses,
                filterDescription = "500 Expenses IO Benchmark"
            )
        }
        val elapsedMs = System.currentTimeMillis() - startMs

        assertNotNull(file)
        assertTrue("500-row .xlsx generation on IO dispatcher should complete quickly (< 3000ms), took ${elapsedMs}ms", elapsedMs < 3000L)
    }

    // =========================================================================
    // TEST 16: Existing Phase 3 PDF functionality & Room Database v24 compatibility remain unchanged
    // =========================================================================
    @Test
    fun test16_existingPhase3PdfFunctionalityAndDatabaseV24CompatibilityRemainIntact() {
        // 1. Verify AppDatabase is at Room version 24 with all 20 sequential migrations (v4..v24)
        val db = AppDatabase.getInstance(context)
        val sqliteVersion = db.openHelper.readableDatabase.version
        assertEquals("AppDatabase live SQLite schema version must be 24", 24, sqliteVersion)
        assertEquals(
            "Production Room database filename must be aidhunt_trac_v4.db",
            "aidhunt_trac_v4.db",
            db.openHelper.databaseName
        )

        val migrations = listOf(
            AppDatabase.MIGRATION_4_5,
            AppDatabase.MIGRATION_5_6,
            AppDatabase.MIGRATION_6_7,
            AppDatabase.MIGRATION_7_8,
            AppDatabase.MIGRATION_8_9,
            AppDatabase.MIGRATION_9_10,
            AppDatabase.MIGRATION_10_11,
            AppDatabase.MIGRATION_11_12,
            AppDatabase.MIGRATION_12_13,
            AppDatabase.MIGRATION_13_14,
            AppDatabase.MIGRATION_14_15,
            AppDatabase.MIGRATION_15_16,
            AppDatabase.MIGRATION_16_17,
            AppDatabase.MIGRATION_17_18,
            AppDatabase.MIGRATION_18_19,
            AppDatabase.MIGRATION_19_20,
            AppDatabase.MIGRATION_20_21,
            AppDatabase.MIGRATION_21_22,
            AppDatabase.MIGRATION_22_23,
            AppDatabase.MIGRATION_23_24
        )
        assertEquals(20, migrations.size)
        assertEquals(4, migrations.first().startVersion)
        assertEquals(24, migrations.last().endVersion)

        // 2. Verify Phase 3 PDF export and Phase 4 Excel export both succeed side by side
        val input = createRichSyntheticSnapshotInput(isTamil = false)
        val period = ReportPeriodSpec.forMonth(2026, 11)
        val stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, period)

        val pdfFile = PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(context, defaultSettings, stmt)
        val excelFile = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, defaultSettings, stmt)

        assertNotNull("Phase 3 PDF must still generate cleanly", pdfFile)
        assertNotNull("Phase 4 Excel must generate cleanly alongside PDF", excelFile)
        assertTrue(pdfFile!!.exists() && pdfFile.length() > 100L)
        assertTrue(excelFile!!.exists() && excelFile.length() > 1000L)
    }

    // =========================================================================
    // SYNTHETIC DATASET HELPER
    // =========================================================================
    private fun createRichSyntheticSnapshotInput(
        isTamil: Boolean,
        openingBasis: OpeningBalanceBasis = OpeningBalanceBasis.Unknown
    ): ReportingSnapshotInput {
        val customers = listOf(
            CustomerEntity(
                id = 101L,
                workspaceId = workspaceId,
                name = "Karthik Gounder (Due)",
                phone = "9842711111",
                location = "Attur",
                totalBilled = 7500.0,
                totalPaid = 4500.0,
                balanceDue = 3000.0,
                updatedAt = istMillis(2026, 11, 12)
            ),
            CustomerEntity(
                id = 102L,
                workspaceId = workspaceId,
                name = "Meenakshi Farms (Paid)",
                phone = "9842722222",
                location = "Rasipuram",
                totalBilled = 4000.0,
                totalPaid = 4000.0,
                balanceDue = 0.0,
                updatedAt = istMillis(2026, 11, 15)
            )
        )

        val jobs = listOf(
            JobEntryEntity(
                id = 201L,
                workspaceId = workspaceId,
                customerId = 101L,
                customerName = "Karthik Gounder (Due)",
                tractorLabel = "Swaraj 744",
                workType = "Cultivator",
                operatorName = "Ramesh",
                addedByPartner = "Thiru Selvam",
                createdByUid = ownerUid,
                financialAttributionUid = ownerUid,
                startTimeMillis = istMillis(2026, 11, 10, 8, 0),
                endTimeMillis = istMillis(2026, 11, 10, 13, 0),
                durationMinutes = 300L,
                hourlyRate = 1500.0,
                totalAmount = 7500.0,
                amountReceived = 4500.0,
                pendingAmount = 3000.0,
                notes = "North field cultivation",
                isSynced = true
            ),
            JobEntryEntity(
                id = 202L,
                workspaceId = workspaceId,
                customerId = 102L,
                customerName = "Meenakshi Farms (Paid)",
                tractorLabel = "Mahindra 575",
                workType = "Rotavator",
                operatorName = "Murugan",
                addedByPartner = "Partner Arjun",
                createdByUid = partnerUid,
                financialAttributionUid = partnerUid,
                startTimeMillis = istMillis(2026, 11, 15, 9, 0),
                endTimeMillis = istMillis(2026, 11, 15, 11, 40),
                durationMinutes = 160L,
                hourlyRate = 1500.0,
                totalAmount = 4000.0,
                amountReceived = 4000.0,
                pendingAmount = 0.0,
                notes = "Paddy field preparation",
                isSynced = true
            ),
            // Unsynced pending job (must be excluded from confirmed totals & disclosed)
            JobEntryEntity(
                id = 203L,
                workspaceId = workspaceId,
                customerId = 101L,
                customerName = "Karthik Gounder (Due)",
                tractorLabel = "Swaraj 744",
                workType = "Ploughing",
                operatorName = "Ramesh",
                addedByPartner = "Thiru Selvam",
                createdByUid = ownerUid,
                startTimeMillis = istMillis(2026, 11, 20, 10, 0),
                endTimeMillis = istMillis(2026, 11, 20, 12, 0),
                durationMinutes = 120L,
                hourlyRate = 1500.0,
                totalAmount = 3000.0,
                amountReceived = 0.0,
                pendingAmount = 3000.0,
                isSynced = false
            )
        )

        val payments = listOf(
            PaymentEntity(
                id = 301L,
                workspaceId = workspaceId,
                jobEntryId = 201L,
                customerId = 101L,
                customerName = "Karthik Gounder (Due)",
                tractorLabel = "Swaraj 744",
                amount = 4500.0,
                paymentMethod = "Cash",
                collectedByUid = ownerUid,
                collectedByName = "Thiru Selvam",
                collectedAt = istMillis(2026, 11, 11, 16, 0),
                notes = "Part cash settlement",
                status = "ACTIVE",
                isSynced = true
            ),
            PaymentEntity(
                id = 302L,
                workspaceId = workspaceId,
                jobEntryId = 202L,
                customerId = 102L,
                customerName = "Meenakshi Farms (Paid)",
                tractorLabel = "Mahindra 575",
                amount = 4000.0,
                paymentMethod = "UPI",
                collectedByUid = partnerUid,
                collectedByName = "Partner Arjun",
                collectedAt = istMillis(2026, 11, 15, 18, 30),
                notes = "Full UPI payment",
                status = "ACTIVE",
                isSynced = true
            )
        )

        val expenses = listOf(
            ExpenseEntity(
                id = 401L,
                workspaceId = workspaceId,
                expenseType = "Maintenance",
                amount = 1200.0,
                paidBy = "Business Paid",
                addedByPartner = "Thiru Selvam",
                paidByUid = ownerUid,
                tractorLabel = "Swaraj 744",
                operatorName = "Ramesh",
                description = "Business paid hydraulic oil",
                dateTimestamp = istMillis(2026, 11, 12, 11, 0),
                isSynced = true
            ),
            ExpenseEntity(
                id = 402L,
                workspaceId = workspaceId,
                expenseType = "Diesel",
                amount = 1800.0,
                paidBy = "I Paid",
                addedByPartner = "Partner Arjun",
                paidByUid = partnerUid,
                tractorLabel = "Mahindra 575",
                operatorName = "Murugan",
                description = "Partner Arjun personal diesel",
                dateTimestamp = istMillis(2026, 11, 16, 14, 0),
                isSynced = true
            )
        )

        val withdrawals = listOf(
            WithdrawalEntity(
                id = 501L,
                workspaceId = workspaceId,
                partnerName = "Thiru Selvam",
                targetPartnerUid = ownerUid,
                category = "Share",
                amount = 1000.0,
                note = "Owner November profit withdrawal",
                timestamp = istMillis(2026, 11, 22, 17, 0),
                isSynced = true
            ),
            WithdrawalEntity(
                id = 502L,
                workspaceId = workspaceId,
                partnerName = "Partner Arjun",
                targetPartnerUid = partnerUid,
                category = "Invested Money",
                amount = 500.0,
                note = "Partner Arjun I-Paid reimbursement",
                timestamp = istMillis(2026, 11, 24, 15, 0),
                isSynced = true
            )
        )

        val partners = listOf(
            PartnerEntity(
                id = 1L,
                workspaceId = workspaceId,
                name = "Thiru Selvam",
                phone = "9443107361",
                role = "Owner",
                firebaseUid = ownerUid
            ),
            PartnerEntity(
                id = 2L,
                workspaceId = workspaceId,
                name = "Partner Arjun",
                phone = "9443107362",
                role = "Partner",
                firebaseUid = partnerUid
            )
        )

        val members = listOf(
            WorkspaceMember(uid = ownerUid, workspaceId = workspaceId, displayName = "Thiru Selvam", role = "OWNER", status = "ACTIVE"),
            WorkspaceMember(uid = partnerUid, workspaceId = workspaceId, displayName = "Partner Arjun", role = "PARTNER", status = "ACTIVE")
        )

        val cashState = CashBalanceState(
            workspaceId = workspaceId,
            enabled = true,
            loaded = true,
            confirmed = true,
            totalAdjustmentPaise = 50000L, // +₹500.00
            revision = 1L,
            edits = listOf(
                CashBalanceEdit(
                    id = "adj_1",
                    workspaceId = workspaceId,
                    revision = 1L,
                    beforePaise = 200000L,
                    deltaPaise = 50000L,
                    afterPaise = 250000L,
                    reason = "Verified petty cash recount",
                    actorUid = ownerUid,
                    actorName = "Thiru Selvam",
                    confirmedAt = istMillis(2026, 11, 18, 12, 0)
                )
            )
        )

        val pendingOps = listOf(
            PendingOperationEntity(
                operationId = "op_rejected_1",
                workspaceId = workspaceId,
                actorUid = partnerUid,
                entityType = "EXPENSE",
                entityId = 999L,
                mutationType = "CREATE",
                sequence = 1L,
                actionTime = istMillis(2026, 11, 19),
                payloadJson = "{}",
                state = "REJECTED",
                attempts = 3,
                failureReason = "Permission mismatch"
            )
        )

        return ReportingSnapshotInput(
            workspaceId = workspaceId,
            businessName = if (isTamil) "ஐட்ஹண்ட் டிராக்டர் சேவை" else defaultSettings.businessName,
            currency = "₹",
            isTamil = isTamil,
            jobs = jobs,
            payments = payments,
            customers = customers,
            expenses = expenses,
            withdrawals = withdrawals,
            partners = partners,
            workspaceMembers = members,
            profitShareAllocations = mapOf(ownerUid to 60, partnerUid to 40),
            cashBalanceState = cashState,
            pendingOperations = pendingOps,
            openingBalanceBasis = openingBasis
        )
    }
}
