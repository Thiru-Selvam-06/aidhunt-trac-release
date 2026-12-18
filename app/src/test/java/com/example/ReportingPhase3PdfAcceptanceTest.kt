package com.example

import android.content.Context
import android.graphics.Bitmap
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
import com.example.data.reporting.OpeningBalanceBasis
import com.example.data.reporting.ReportFilterCriteria
import com.example.data.reporting.ReportPeriodMode
import com.example.data.reporting.ReportPeriodSpec
import com.example.data.reporting.ReportTimeZone
import com.example.data.reporting.ReportingProjectionEngine
import com.example.data.reporting.ReportingSnapshotInput
import com.example.pdf.BalanceSheetRow
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.util.FinancialScope
import com.example.ui.util.FinancialScopeMode
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.ReportPeriod
import org.json.JSONArray
import org.json.JSONObject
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReportingPhase3PdfAcceptanceTest {

    private lateinit var context: Context
    private val workspaceId = "ws-phase3-pdf"
    private val ownerUid = "uid-owner-1"
    private val partnerUid = "uid-partner-2"

    private val defaultSettings = AppSettingsEntity(
        workspaceId = workspaceId,
        businessName = "Sri Murugan Tractor Services",
        businessPhone = "9876543210",
        businessAddress = "Main Road, Madurai, Tamil Nadu",
        currency = "₹",
        language = "en",
        ownerName = "Thiru Owner",
        activePartnerName = "Thiru Owner"
    )

    private fun istTimestamp(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long {
        val cal = ReportTimeZone.calendar(ReportTimeZone.istDayStart(year, month, day))
        cal.set(java.util.Calendar.HOUR_OF_DAY, hour)
        cal.set(java.util.Calendar.MINUTE, minute)
        return cal.timeInMillis
    }

    private val workspaceMembers = listOf(
        WorkspaceMember(
            workspaceId = workspaceId,
            uid = ownerUid,
            displayName = "Thiru Owner",
            role = "OWNER",
            status = "ACTIVE"
        ),
        WorkspaceMember(
            workspaceId = workspaceId,
            uid = partnerUid,
            displayName = "Selvam Partner",
            role = "PARTNER",
            status = "ACTIVE"
        )
    )

    private val partners = listOf(
        PartnerEntity(id = 1L, workspaceId = workspaceId, name = "Thiru Owner", phone = "9876543210", firebaseUid = ownerUid),
        PartnerEntity(id = 2L, workspaceId = workspaceId, name = "Selvam Partner", phone = "9876543211", firebaseUid = partnerUid)
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        configureAuthorizedSession(actorUid = ownerUid, role = "OWNER", status = "ACTIVE", wsId = workspaceId)
    }

    @After
    fun tearDown() {
        PdfGeneratorHelper.testActorUidOverride = null
    }

    private fun configureAuthorizedSession(
        actorUid: String,
        role: String,
        status: String,
        wsId: String = workspaceId,
        verifiedUid: String = actorUid
    ) {
        PdfGeneratorHelper.testActorUidOverride = actorUid
        val prefs = context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE)
        val memberArr = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("uid", actorUid)
                    put("workspaceId", wsId)
                    put("role", role)
                    put("status", status)
                }
            )
        }
        prefs.edit()
            .putString("uid", verifiedUid)
            .putString("workspaceId", wsId)
            .putString("members", memberArr.toString())
            .commit()
    }

    private fun assertValidPdfFile(file: File?): File {
        assertNotNull("Expected non-null generated PDF file", file)
        val nonNull = file!!
        assertTrue("Expected PDF file to exist on disk", nonNull.exists())
        assertTrue("Expected PDF file to be non-empty", nonNull.length() > 100L)
        val headerBytes = nonNull.inputStream().use { inp ->
            val buf = ByteArray(5)
            inp.read(buf)
            String(buf, Charsets.US_ASCII)
        }
        assertEquals("%PDF-", headerBytes)
        return nonNull
    }

    // =========================================================================
    // SCENARIO 1: 99-Customer Dataset Multi-Page Export (Zero Truncation)
    // =========================================================================
    @Test
    fun scenario01_99CustomerDatasetExportsAcrossMultiplePagesWithoutTruncation() {
        val customers99 = (1..99).map { idx ->
            val code = String.format("CUST-%03d", idx)
            val billed = idx * 1000.0
            val paid = idx * 400.0
            val due = billed - paid
            CustomerEntity(
                id = idx.toLong(),
                workspaceId = workspaceId,
                name = "$code Farmer Karuppasamy",
                phone = String.format("98765%05d", idx),
                location = "Village-$idx",
                totalBilled = billed,
                totalPaid = paid,
                balanceDue = due,
                isSynced = true
            )
        }

        val input = ReportingSnapshotInput(
            workspaceId = workspaceId,
            businessName = defaultSettings.businessName,
            customers = customers99,
            workspaceMembers = workspaceMembers
        )
        val duesSnap = ReportingProjectionEngine.projectCustomerDues(
            input = input,
            partnerUid = null,
            periodSpec = ReportPeriodSpec.overall(),
            isTamil = false
        )

        val pdfFile = PdfGeneratorHelper.generateBulkCustomerDuesPdf(
            context = context,
            settings = defaultSettings,
            customers = customers99,
            duesSnapshot = duesSnap,
            statusFilterLabel = "Pending Due"
        )
        assertValidPdfFile(pdfFile)

        val report = PdfGeneratorHelper.lastRenderReport
        assertNotNull(report)
        assertTrue("Expected 99 customers to span at least 3 pages, got ${report!!.pageCount}", report.pageCount >= 3)
        // 99 customer rows + 1 totals row = 100 table rows rendered
        assertEquals(100, report.totalTableRowsRendered)

        val allRowTexts = report.pages.flatMap { it.rowTexts }
        for (idx in 1..99) {
            val code = String.format("CUST-%03d", idx)
            assertTrue("Expected customer $code in rendered PDF rows", allRowTexts.any { it.contains(code) })
        }
    }

    // =========================================================================
    // SCENARIO 2: 500-Transaction Report Multi-Page Export (Zero Truncation)
    // =========================================================================
    @Test
    fun scenario02_500TransactionReportExportsAcrossMultiplePagesWithoutTruncation() {
        val baseTime = istTimestamp(2026, 11, 1, 9, 0)
        val expenses500 = (1..500).map { idx ->
            val code = String.format("EXP-TX-%04d", idx)
            ExpenseEntity(
                id = idx.toLong(),
                workspaceId = workspaceId,
                expenseType = if (idx % 2 == 0) "Diesel" else "Repair",
                amount = 250.0 + idx,
                tractorId = 1L,
                tractorLabel = "John Deere 5310",
                operatorName = "Ramasamy",
                description = "$code Fuel & filter replacement",
                addedByPartner = "Thiru Owner",
                dateTimestamp = baseTime + idx * 60_000L,
                isSynced = true,
                paidBy = if (idx % 3 == 0) "I Paid" else "Business Paid",
                paidByPartner = if (idx % 3 == 0) "Selvam Partner" else "",
                paidByUid = if (idx % 3 == 0) partnerUid else ownerUid,
                createdByUid = ownerUid
            )
        }

        val input = ReportingSnapshotInput(
            workspaceId = workspaceId,
            businessName = defaultSettings.businessName,
            expenses = expenses500,
            partners = partners,
            workspaceMembers = workspaceMembers
        )
        val expSnap = ReportingProjectionEngine.projectExpensesReport(
            input = input,
            dateFilter = ReportDateFilter(ReportPeriod.ALL_TIME)
        )

        val pdfFile = PdfGeneratorHelper.generateExpensesReportPdf(
            context = context,
            settings = defaultSettings,
            expenses = expSnap.confirmedFilteredExpenses,
            filterDescription = "All 500 Confirmed Expenses",
            expensesSnapshot = expSnap
        )
        assertValidPdfFile(pdfFile)

        val report = PdfGeneratorHelper.lastRenderReport!!
        assertTrue("Expected 500 transactions to span at least 15 pages, got ${report.pageCount}", report.pageCount >= 15)
        // 2 category breakdown rows + (500 expense rows + 1 totals row) = 503 table rows
        assertEquals(503, report.totalTableRowsRendered)

        val allRowTexts = report.pages.flatMap { it.rowTexts }
        for (idx in 1..500) {
            val code = String.format("EXP-TX-%04d", idx)
            assertTrue("Expected transaction $code in rendered PDF", allRowTexts.any { it.contains(code) })
        }

        // Also verify Cash Adjustment Audit PDF exports >100 revisions without the UI's 100-item display cap
        val edits140 = (1..140).map { rev ->
            CashBalanceEdit(
                id = "adj-$rev",
                workspaceId = workspaceId,
                revision = rev.toLong(),
                beforePaise = (rev - 1) * 10_000L,
                deltaPaise = 10_000L,
                afterPaise = rev * 10_000L,
                reason = String.format("AUDIT-REV-%03d physical cash verification", rev),
                actorUid = ownerUid,
                actorName = "Thiru Owner",
                confirmedAt = baseTime + rev * 60_000L
            )
        }
        val cashState = CashBalanceState(
            workspaceId = workspaceId,
            enabled = true,
            totalAdjustmentPaise = 140 * 10_000L,
            revision = 140L,
            loaded = true,
            confirmed = true,
            edits = edits140
        )
        val auditPdf = PdfGeneratorHelper.generateCashAdjustmentAuditPdf(
            context = context,
            settings = defaultSettings,
            cashState = cashState,
            calculatedBaseCash = 25_000.0
        )
        assertValidPdfFile(auditPdf)
        val auditReport = PdfGeneratorHelper.lastRenderReport!!
        assertEquals(141, auditReport.totalTableRowsRendered) // 140 revisions + 1 totals row
        val auditRows = auditReport.pages.flatMap { it.rowTexts }
        assertTrue(auditRows.any { it.contains("AUDIT-REV-001") })
        assertTrue(auditRows.any { it.contains("AUDIT-REV-140") })
    }

    // =========================================================================
    // SCENARIO 3: No Omitted or Duplicated Rows Across Page Boundaries + Repeated Headers & Page X of Y
    // =========================================================================
    @Test
    fun scenario03_noOmittedOrDuplicatedRowsAcrossPageBoundariesAndRepeatedHeaders() {
        val customers99 = (1..99).map { idx ->
            val code = String.format("ROW-ID-%03d", idx)
            CustomerEntity(
                id = idx.toLong(),
                workspaceId = workspaceId,
                name = code,
                phone = "9000000000",
                location = "Madurai",
                totalBilled = 500.0,
                totalPaid = 100.0,
                balanceDue = 400.0,
                isSynced = true
            )
        }

        val pdfFile = PdfGeneratorHelper.generateBulkCustomerDuesPdf(
            context = context,
            settings = defaultSettings,
            customers = customers99
        )
        assertValidPdfFile(pdfFile)

        val report = PdfGeneratorHelper.lastRenderReport!!
        val dataRows = report.pages.flatMap { it.rowTexts }.filter { it.contains("ROW-ID-") }
        assertEquals("Expected exact 99 data rows with zero omissions or duplicates", 99, dataRows.size)

        val extractedIds = dataRows.map { row ->
            Regex("ROW-ID-\\d{3}").find(row)!!.value
        }
        val expectedIds = (1..99).map { String.format("ROW-ID-%03d", it) }
        assertEquals("Row sequence across page breaks must be 1-to-1 ordered without duplication", expectedIds, extractedIds)

        // Verify every page has "Page X of Y" footer and continuation pages repeat table headers
        val totalPages = report.pageCount
        report.pages.forEachIndexed { index, page ->
            val expectedFooter = "Page ${index + 1} of $totalPages"
            assertTrue(
                "Expected footer '$expectedFooter' on page ${index + 1}",
                page.allDrawnTexts.any { it.contains(expectedFooter) }
            )
            assertTrue(
                "Expected repeated table column header 'CUSTOMER NAME' on page ${index + 1}",
                page.allDrawnTexts.any { it.contains("CUSTOMER NAME") }
            )
            if (index > 0) {
                assertTrue(
                    "Expected '(Continued)' header on continuation page ${index + 1}",
                    page.allDrawnTexts.any { it.contains("(Continued)") }
                )
            }
        }
    }

    // =========================================================================
    // SCENARIO 4: PDF Totals Reconcile to ReportingProjectionEngine to Exact Paisa
    // =========================================================================
    @Test
    fun scenario04_pdfTotalsReconcileToReportingProjectionEngineToExactPaisa() {
        val nov15 = istTimestamp(2026, 11, 15, 10, 30)
        val nov18 = istTimestamp(2026, 11, 18, 14, 0)

        val jobs = listOf(
            JobEntryEntity(
                id = 10L,
                workspaceId = workspaceId,
                customerId = 1L,
                customerName = "Muthuvel",
                operatorName = "Thiru Owner",
                tractorId = 1L,
                tractorLabel = "Swaraj 855",
                workType = "Rotavator",
                startTimeMillis = nov15,
                endTimeMillis = nov15 + 7_200_000L,
                durationMinutes = 120L,
                hourlyRate = 1200.0,
                totalAmount = 2400.0,
                amountReceived = 1500.0,
                pendingAmount = 900.0,
                addedByPartner = "Thiru Owner",
                createdByUid = ownerUid,
                isSynced = true
            )
        )
        val payments = listOf(
            PaymentEntity(
                id = 20L,
                workspaceId = workspaceId,
                jobEntryId = 10L,
                customerId = 1L,
                customerName = "Muthuvel",
                tractorId = 1L,
                tractorLabel = "Swaraj 855",
                amount = 1500.0,
                paymentMethod = "Cash",
                collectedByUid = ownerUid,
                collectedByName = "Thiru Owner",
                collectedAt = nov15 + 3_600_000L,
                isSynced = true,
                status = "ACTIVE"
            )
        )
        val expenses = listOf(
            ExpenseEntity(
                id = 30L,
                workspaceId = workspaceId,
                expenseType = "Diesel",
                amount = 400.0,
                tractorId = 1L,
                tractorLabel = "Swaraj 855",
                addedByPartner = "Thiru Owner",
                dateTimestamp = nov15,
                paidBy = "Business Paid",
                paidByUid = ownerUid,
                createdByUid = ownerUid,
                isSynced = true
            ),
            ExpenseEntity(
                id = 31L,
                workspaceId = workspaceId,
                expenseType = "Spare Parts",
                amount = 250.0,
                tractorId = 1L,
                tractorLabel = "Swaraj 855",
                addedByPartner = "Selvam Partner",
                dateTimestamp = nov18,
                paidBy = "I Paid",
                paidByPartner = "Selvam Partner",
                paidByUid = partnerUid,
                createdByUid = partnerUid,
                isSynced = true
            )
        )
        val withdrawals = listOf(
            WithdrawalEntity(
                id = 40L,
                workspaceId = workspaceId,
                partnerId = 1L,
                partnerName = "Thiru Owner",
                amount = 300.0,
                category = "Profit Share",
                timestamp = nov18,
                targetPartnerUid = ownerUid,
                createdByUid = ownerUid,
                isSynced = true
            )
        )

        val input = ReportingSnapshotInput(
            workspaceId = workspaceId,
            businessName = defaultSettings.businessName,
            jobs = jobs,
            payments = payments,
            expenses = expenses,
            withdrawals = withdrawals,
            partners = partners,
            workspaceMembers = workspaceMembers,
            profitShareAllocations = mapOf(ownerUid to 50, partnerUid to 50),
            openingBalanceBasis = OpeningBalanceBasis.VerifiedBaseline(1000.0)
        )
        val periodSpec = ReportPeriodSpec(mode = ReportPeriodMode.MONTH_YEAR, year = 2026, month = 11)
        val statement = ReportingProjectionEngine.projectMonthlyBusinessStatement(input, periodSpec)

        // Expected projection values:
        // Work Billed = 2400.00, Collections = 1500.00
        // Business Paid = 400.00, I Paid = 250.00, Total Operating Expenses = 650.00
        // Cash-Only Net = 1500 - 400 = 1100.00
        // Total Operating Net = 1500 - 650 = 850.00
        // Opening Cash = 1000.00, Net Cash Movement = 1500 - 400 - 300 = +800.00, Closing Cash = 1800.00
        assertEquals(2400.0, statement.profitability.workBilled, 0.001)
        assertEquals(1500.0, statement.profitability.totalCollections, 0.001)
        assertEquals(1100.0, statement.profitability.cashOnlyNet, 0.001)
        assertEquals(850.0, statement.profitability.totalOperatingNet, 0.001)

        val monthlyPdf = PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(
            context = context,
            settings = defaultSettings,
            snapshot = statement
        )
        assertValidPdfFile(monthlyPdf)
        val texts = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.allDrawnTexts }
        assertTrue(texts.any { it.contains("₹2,400.00") })
        assertTrue(texts.any { it.contains("₹1,500.00") })
        assertFalse(texts.any { it.contains("Cash Received Less Business-Paid Expenses") })
        assertTrue(texts.any { it.contains("₹850.00") })   // Business Profit
        assertTrue(texts.any { it.contains("₹1,800.00") }) // Closing Cash

        // Also verify Business Overview PDF, Balance Sheet PDF, Partner Account Statement PDF, Entry History PDF
        val overviewSnap = ReportingProjectionEngine.projectBusinessOverview(
            input = input,
            scope = FinancialScope(mode = FinancialScopeMode.MONTHLY, year = 2026, month = 11, workspaceId = workspaceId)
        )
        assertValidPdfFile(PdfGeneratorHelper.generateBusinessOverviewPdf(context, defaultSettings, overviewSnap))

        val bsSnap = ReportingProjectionEngine.projectBalanceSheet(input, ReportPeriodMode.MONTH_YEAR)
        assertValidPdfFile(
            PdfGeneratorHelper.generateBalanceSheetPdf(
                context = context,
                settings = defaultSettings,
                totalSales = bsSnap.profitability.totalCollections,
                totalExpenses = bsSnap.profitability.totalOperatingExpensesNet,
                netBalance = bsSnap.profitability.totalOperatingNet,
                periodSummary = emptyList(),
                balanceSheetSnapshot = bsSnap
            )
        )

        assertValidPdfFile(PdfGeneratorHelper.generatePartnerAccountStatementPdf(context, defaultSettings, statement, partnerUid))
        assertValidPdfFile(PdfGeneratorHelper.generateEntryHistoryPdf(context, defaultSettings, jobs))
    }

    // =========================================================================
    // SCENARIO 5: Customer Credit Dues PDF Supports Pending Due, Fully Paid, and All Accounts
    // =========================================================================
    @Test
    fun scenario05_customerCreditDuesPdfSupportsPendingDueFullyPaidAndAllAccounts() {
        val pendingCust = CustomerEntity(
            id = 1L,
            workspaceId = workspaceId,
            name = "PENDING-FARMER-ARUN",
            phone = "9000011111",
            totalBilled = 3000.0,
            totalPaid = 1000.0,
            balanceDue = 2000.0,
            isSynced = true
        )
        val paidCust = CustomerEntity(
            id = 2L,
            workspaceId = workspaceId,
            name = "FULLY-PAID-BALA",
            phone = "9000022222",
            totalBilled = 4500.0,
            totalPaid = 4500.0,
            balanceDue = 0.0,
            isSynced = true
        )

        // 5A. Pending Due only
        val pendingPdf = PdfGeneratorHelper.generateBulkCustomerDuesPdf(
            context = context,
            settings = defaultSettings,
            customers = listOf(pendingCust),
            statusFilterLabel = "Pending Due"
        )
        assertValidPdfFile(pendingPdf)
        val pendingRows = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.rowTexts }
        assertTrue(pendingRows.any { it.contains("PENDING-FARMER-ARUN") })
        assertFalse(pendingRows.any { it.contains("FULLY-PAID-BALA") })

        // 5B. Fully Paid only (balanceDue == 0.0 must NOT be dropped!)
        val paidPdf = PdfGeneratorHelper.generateBulkCustomerDuesPdf(
            context = context,
            settings = defaultSettings,
            customers = listOf(paidCust),
            statusFilterLabel = "Fully Paid"
        )
        assertValidPdfFile(paidPdf)
        val paidRows = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.rowTexts }
        assertTrue("Fully Paid customer must appear in Fully Paid PDF export", paidRows.any { it.contains("FULLY-PAID-BALA") })
        assertFalse(paidRows.any { it.contains("PENDING-FARMER-ARUN") })

        // 5C. All Accounts (both Pending Due and Fully Paid)
        val allPdf = PdfGeneratorHelper.generateBulkCustomerDuesPdf(
            context = context,
            settings = defaultSettings,
            customers = listOf(pendingCust, paidCust),
            statusFilterLabel = "All Accounts"
        )
        assertValidPdfFile(allPdf)
        val allRows = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.rowTexts }
        assertTrue(allRows.any { it.contains("PENDING-FARMER-ARUN") })
        assertTrue(allRows.any { it.contains("FULLY-PAID-BALA") })
    }

    // =========================================================================
    // SCENARIO 6: Cross-Month Billing and Collections Preserve Work Date & Receipt Date
    // =========================================================================
    @Test
    fun scenario06_crossMonthBillingAndCollectionsPreserveWorkDateAndReceiptDate() {
        val nov18 = istTimestamp(2026, 11, 18, 11, 0)
        val dec05 = istTimestamp(2026, 12, 5, 16, 15)

        val novJob = JobEntryEntity(
            id = 101L,
            workspaceId = workspaceId,
            customerId = 7L,
            customerName = "Senthil Kumar",
            operatorName = "Thiru Owner",
            tractorId = 1L,
            tractorLabel = "Mahindra 575",
            workType = "Cultivator",
            startTimeMillis = nov18,
            endTimeMillis = nov18 + 7_200_000L,
            durationMinutes = 120L,
            hourlyRate = 2200.0,
            totalAmount = 4400.0,
            amountReceived = 4400.0,
            pendingAmount = 0.0,
            addedByPartner = "Thiru Owner",
            createdByUid = ownerUid,
            isSynced = true
        )
        val decPayment = PaymentEntity(
            id = 201L,
            workspaceId = workspaceId,
            jobEntryId = 101L,
            customerId = 7L,
            customerName = "Senthil Kumar",
            tractorId = 1L,
            tractorLabel = "Mahindra 575",
            amount = 4400.0,
            paymentMethod = "UPI",
            collectedByUid = ownerUid,
            collectedByName = "Thiru Owner",
            collectedAt = dec05,
            isSynced = true,
            status = "ACTIVE"
        )

        val input = ReportingSnapshotInput(
            workspaceId = workspaceId,
            businessName = defaultSettings.businessName,
            jobs = listOf(novJob),
            payments = listOf(decPayment),
            partners = partners,
            workspaceMembers = workspaceMembers
        )

        // November 2026 Statement PDF: Work Billed has #101 (18 Nov 2026), Collections is empty
        val novStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = input,
            periodSpec = ReportPeriodSpec(mode = ReportPeriodMode.MONTH_YEAR, year = 2026, month = 11)
        )
        assertValidPdfFile(PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(context, defaultSettings, novStmt))
        val novRows = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.rowTexts }
        assertTrue("November PDF must include Job #101 dated 18 Nov 2026", novRows.any { it.contains("#101 • 18 Nov 2026") })
        assertFalse("November PDF must not include December Receipt R#201", novRows.any { it.contains("R#201") })

        // December 2026 Statement PDF: Collections has R#201 (05 Dec 2026) attributed to Prior Period Dues
        val decStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = input,
            periodSpec = ReportPeriodSpec(mode = ReportPeriodMode.MONTH_YEAR, year = 2026, month = 12)
        )
        assertValidPdfFile(PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(context, defaultSettings, decStmt))
        val decRows = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.rowTexts }
        assertTrue("December PDF must include Receipt R#201 dated 05 Dec 2026", decRows.any { it.contains("R#201 • 05 Dec 2026") })
        assertTrue("December PDF must label collection as Prior Period Dues", decRows.any { it.contains("Prior: ₹4,400.00") })
        assertFalse("December PDF must not list November Job #101 in December Work Billed", decRows.any { it.contains("#101 • 18 Nov 2026") })
    }

    // =========================================================================
    // SCENARIO 7: Partner and Custom-Date Filters Match Exported Records & Totals
    // =========================================================================
    @Test
    fun scenario07_partnerAndCustomDateFiltersMatchExportedRecordsAndTotals() {
        val nov20 = istTimestamp(2026, 11, 20, 10, 0)
        val nov28 = istTimestamp(2026, 11, 28, 10, 0)
        val dec03 = istTimestamp(2026, 12, 3, 10, 0)

        val jobs = listOf(
            JobEntryEntity(
                id = 1L, workspaceId = workspaceId, customerId = 1L, customerName = "OwnerEarlyJob",
                operatorName = "Thiru Owner", tractorLabel = "T1", workType = "Ploughing",
                startTimeMillis = nov20, endTimeMillis = nov20 + 3600000L, durationMinutes = 60L,
                totalAmount = 1000.0, amountReceived = 1000.0, pendingAmount = 0.0,
                addedByPartner = "Thiru Owner", createdByUid = ownerUid,
                entryForUid = ownerUid, financialAttributionUid = ownerUid, isSynced = true
            ),
            JobEntryEntity(
                id = 2L, workspaceId = workspaceId, customerId = 2L, customerName = "PartnerRangeJob",
                operatorName = "Selvam Partner", tractorLabel = "T2", workType = "Rotavator",
                startTimeMillis = nov28, endTimeMillis = nov28 + 3600000L, durationMinutes = 60L,
                totalAmount = 2500.0, amountReceived = 2500.0, pendingAmount = 0.0,
                addedByPartner = "Selvam Partner", createdByUid = partnerUid,
                entryForUid = partnerUid, financialAttributionUid = partnerUid, isSynced = true
            ),
            JobEntryEntity(
                id = 3L, workspaceId = workspaceId, customerId = 3L, customerName = "OwnerDecRangeJob",
                operatorName = "Thiru Owner", tractorLabel = "T1", workType = "Harvester",
                startTimeMillis = dec03, endTimeMillis = dec03 + 3600000L, durationMinutes = 60L,
                totalAmount = 3200.0, amountReceived = 3200.0, pendingAmount = 0.0,
                addedByPartner = "Thiru Owner", createdByUid = ownerUid,
                entryForUid = ownerUid, financialAttributionUid = ownerUid, isSynced = true
            )
        )

        val input = ReportingSnapshotInput(
            workspaceId = workspaceId,
            businessName = defaultSettings.businessName,
            jobs = jobs,
            partners = partners,
            workspaceMembers = workspaceMembers,
            profitShareAllocations = mapOf(ownerUid to 50, partnerUid to 50)
        )

        // Custom range: 25 Nov 2026 to 05 Dec 2026 AND Partner filter = partnerUid
        val rangeStart = ReportTimeZone.istDayStart(2026, 11, 25)
        val rangeEnd = ReportTimeZone.istDayStart(2026, 12, 5)
        val filteredStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = input,
            periodSpec = ReportPeriodSpec.forCustomRange(rangeStart, rangeEnd),
            filterCriteria = ReportFilterCriteria(partnerUid = partnerUid)
        )

        val pdfFile = PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(
            context = context,
            settings = defaultSettings,
            snapshot = filteredStmt,
            appliedFiltersLabel = "Custom Range: 25 Nov 2026 - 05 Dec 2026 • Partner: Selvam Partner"
        )
        assertValidPdfFile(pdfFile)
        val renderedRows = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.rowTexts }
        assertTrue("Partner-filtered custom-range PDF must include PartnerRangeJob", renderedRows.any { it.contains("PartnerRangeJob") })
        assertFalse("Must exclude out-of-range OwnerEarlyJob", renderedRows.any { it.contains("OwnerEarlyJob") })
        assertFalse("Must exclude other partner's OwnerDecRangeJob", renderedRows.any { it.contains("OwnerDecRangeJob") })
    }

    // =========================================================================
    // SCENARIO 8: Long Names, Tamil Text, Large Amounts, and Multiline Descriptions (Zero Overlap / Clipping)
    // =========================================================================
    @Test
    fun scenario08_longNamesTamilTextLargeAmountsAndMultilineDescriptionsNeverOverlapOrClip() {
        val tamilSettings = defaultSettings.copy(
            businessName = "ஸ்ரீ முருகன் டிராக்டர் சர்வீசஸ் & விவசாயப் பணிகள் - மதுரை மாவட்டம்",
            language = "ta"
        )
        val customer = CustomerEntity(
            id = 88L,
            workspaceId = workspaceId,
            name = "திரு. கருப்பசாமி நாடார் மற்றும் சகோதரர்கள் - பெரியகுளம் தெற்கு தோட்டம் விவசாய பண்ணை",
            phone = "+91-9876543210",
            location = "வடக்கு தெரு, பெரியகுளம், தேனி மாவட்டம், தமிழ்நாடு",
            totalBilled = 99_88_77_665.50,
            totalPaid = 55_44_33_221.25,
            balanceDue = 44_44_44_444.25,
            isSynced = true
        )

        val baseTime = istTimestamp(2026, 11, 10, 8, 0)
        val jobs35 = (1..35).map { idx ->
            JobEntryEntity(
                id = idx.toLong(),
                workspaceId = workspaceId,
                customerId = 88L,
                customerName = customer.name,
                customerPhone = customer.phone,
                customerLocation = customer.location,
                operatorName = "முருகேசன் (மூத்த ஓட்டுநர்)",
                tractorId = 1L,
                tractorLabel = "John Deere 5310 4WD Periyakulam Unit #09",
                workType = "ரோட்டாவேட்டர் மற்றும் ஆழமான உழவுப் பணி (Deep Ploughing & Rotavator)",
                startTimeMillis = baseTime + idx * 86_400_000L,
                endTimeMillis = baseTime + idx * 86_400_000L + 14_400_000L,
                durationMinutes = 240L,
                hourlyRate = 25_000.0,
                totalAmount = 1_00_000.0 + idx * 1000.0,
                amountReceived = 50_000.0,
                pendingAmount = 50_000.0 + idx * 1000.0,
                addedByPartner = "திரு. செல்வம்",
                notes = "Line 1: கடுமையான களிமண் நிலம் உழவு செய்யப்பட்டது.\nLine 2: கூடுதல் டீசல் மற்றும் கலப்பை மாற்று வேலை.\nLine 3: வாடிக்கையாளர் அடுத்த வாரம் மீதி தொகை தருவதாக கூறினார்.",
                createdByUid = ownerUid,
                isSynced = true
            )
        }

        val custPdf = PdfGeneratorHelper.generateCustomerStatementPdf(
            context = context,
            settings = tamilSettings,
            customer = customer,
            jobs = jobs35
        )
        assertValidPdfFile(custPdf)
        val report = PdfGeneratorHelper.lastRenderReport!!
        assertTrue("Expected 35 multiline Tamil jobs to paginate across multiple pages", report.pageCount >= 2)
        assertFalse("Expected zero horizontal column overlap", report.hadColumnOverlap)
        assertFalse("Expected zero vertical page clipping", report.hadVerticalClipping)
        assertEquals(36, report.totalTableRowsRendered) // 35 jobs + 1 totals row

        // Also test single Job Receipt PDF with multiline Tamil note
        val receiptPdf = PdfGeneratorHelper.generateJobReceiptPdf(context, tamilSettings, jobs35.first())
        assertValidPdfFile(receiptPdf)
    }

    // =========================================================================
    // SCENARIO 9: Empty Reports Produce Valid Explanatory PDF Document Without Crash
    // =========================================================================
    @Test
    fun scenario09_emptyReportsProduceValidExplanatoryPdfWithoutCrash() {
        val emptyInput = ReportingSnapshotInput(
            workspaceId = workspaceId,
            businessName = defaultSettings.businessName,
            workspaceMembers = workspaceMembers
        )
        val emptyStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = emptyInput,
            periodSpec = ReportPeriodSpec(mode = ReportPeriodMode.MONTH_YEAR, year = 2026, month = 11)
        )

        val stmtPdf = PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(context, defaultSettings, emptyStmt)
        assertValidPdfFile(stmtPdf)
        val stmtReport = PdfGeneratorHelper.lastRenderReport!!
        assertTrue(stmtReport.pageCount >= 1)
        assertTrue(
            stmtReport.pages.flatMap { it.allDrawnTexts }.any {
                it.contains("No matching confirmed records")
            }
        )

        assertValidPdfFile(PdfGeneratorHelper.generateBulkCustomerDuesPdf(context, defaultSettings, emptyList()))
        assertValidPdfFile(PdfGeneratorHelper.generateExpensesReportPdf(context, defaultSettings, emptyList(), "Empty Period"))
        assertValidPdfFile(PdfGeneratorHelper.generateWithdrawalReportPdf(context, defaultSettings, 0.0, 0.0, emptyList()))
        assertValidPdfFile(PdfGeneratorHelper.generateCollectionHistoryPdf(context, defaultSettings, emptyList()))
        assertValidPdfFile(PdfGeneratorHelper.generateEntryHistoryPdf(context, defaultSettings, emptyList()))
        assertValidPdfFile(
            PdfGeneratorHelper.generateBalanceSheetPdf(
                context = context,
                settings = defaultSettings,
                totalSales = 0.0,
                totalExpenses = 0.0,
                netBalance = 0.0,
                periodSummary = emptyList()
            )
        )
    }

    // =========================================================================
    // SCENARIO 10: Pending and Unverified Balances Explicitly Disclosed & Never Shown as Zero
    // =========================================================================
    @Test
    fun scenario10_pendingAndUnverifiedBalancesAreExplicitlyDisclosedAndNeverShownAsZero() {
        val nov15 = istTimestamp(2026, 11, 15, 12, 0)
        val unsyncedPayment = PaymentEntity(
            id = 901L,
            workspaceId = workspaceId,
            customerId = 1L,
            customerName = "Unsynced Farmer",
            amount = 9999.0,
            paymentMethod = "Cash",
            collectedAt = nov15,
            isSynced = false, // Pending sync!
            status = "ACTIVE"
        )
        val rejectedOp = PendingOperationEntity(
            operationId = "op-rejected-1",
            workspaceId = workspaceId,
            actorUid = ownerUid,
            entityType = "EXPENSE",
            entityId = 777L,
            mutationType = "UPSERT",
            sequence = 1L,
            actionTime = nov15,
            payloadJson = "{}",
            state = "REJECTED"
        )
        val unconfirmedCash = CashBalanceState(
            workspaceId = workspaceId,
            enabled = true,
            totalAdjustmentPaise = 50_000L,
            revision = 1L,
            loaded = true,
            confirmed = false // Unconfirmed cloud cash adjustment!
        )

        val input = ReportingSnapshotInput(
            workspaceId = workspaceId,
            businessName = defaultSettings.businessName,
            payments = listOf(unsyncedPayment),
            pendingOperations = listOf(rejectedOp),
            cashBalanceState = unconfirmedCash,
            workspaceMembers = workspaceMembers,
            openingBalanceBasis = OpeningBalanceBasis.Unknown // Unknown opening baseline!
        )
        val stmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = input,
            periodSpec = ReportPeriodSpec(mode = ReportPeriodMode.MONTH_YEAR, year = 2026, month = 11)
        )

        val pdfFile = PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(context, defaultSettings, stmt)
        assertValidPdfFile(pdfFile)

        val allTexts = PdfGeneratorHelper.lastRenderReport!!.pages.flatMap { it.allDrawnTexts }
        // Opening & Closing cash must render plain-language unverified status, never ₹0.00
        assertTrue(
            "PDF must display plain unverified status for unknown opening cash",
            allTexts.any { it.contains("Opening Cash: Starting cash not recorded") || it.contains("Opening Cash: Cash update waiting to sync") }
        )
        assertTrue(
            "PDF must display plain unverified status for unknown closing cash",
            allTexts.any { it.contains("Closing Cash: Closing cash cannot be established") || it.contains("Closing Cash: Cash update waiting to sync") }
        )
        assertFalse(
            "PDF must never fabricate Opening Cash as ₹0.00",
            allTexts.any { it.contains("Opening Cash: ₹0.00") }
        )
        assertTrue(
            "PDF must include DATA COMPLETENESS & RECONCILIATION DISCLOSURES",
            allTexts.any { it.contains("DATA COMPLETENESS & RECONCILIATION DISCLOSURES") }
        )
        assertTrue(
            "PDF must disclose excluded pending payment count",
            allTexts.any { it.contains("1 payment(s)") }
        )
        assertTrue(
            "PDF must disclose rejected operation in sync queue",
            allTexts.any { it.contains("1 rejected") }
        )
    }

    // =========================================================================
    // SCENARIO 11: Unauthorized Users and Cross-Workspace Records Cannot Export PDFs
    // =========================================================================
    @Test
    fun scenario11_unauthorizedUsersAndCrossWorkspaceRecordsCannotExportPdfs() {
        val sampleCust = CustomerEntity(id = 1L, workspaceId = workspaceId, name = "Test", phone = "9000000000", balanceDue = 100.0)
        val sampleJob = JobEntryEntity(
            id = 1L, workspaceId = workspaceId, customerName = "Test", operatorName = "Op",
            tractorLabel = "T1", workType = "Ploughing", startTimeMillis = 1000L, endTimeMillis = 2000L,
            durationMinutes = 60L, totalAmount = 500.0, amountReceived = 500.0, pendingAmount = 0.0,
            addedByPartner = "Owner"
        )

        // 11A. OPERATOR role is denied
        configureAuthorizedSession(actorUid = "uid-op", role = "OPERATOR", status = "ACTIVE")
        assertNull(PdfGeneratorHelper.generateBulkCustomerDuesPdf(context, defaultSettings, listOf(sampleCust)))
        assertNull(PdfGeneratorHelper.generateJobReceiptPdf(context, defaultSettings, sampleJob))

        // 11B. REMOVED Partner is denied
        configureAuthorizedSession(actorUid = partnerUid, role = "PARTNER", status = "REMOVED")
        assertNull(PdfGeneratorHelper.generateBulkCustomerDuesPdf(context, defaultSettings, listOf(sampleCust)))

        // 11C. Unauthenticated user (blank actorUid) is denied
        configureAuthorizedSession(actorUid = "", role = "OWNER", status = "ACTIVE")
        assertNull(PdfGeneratorHelper.generateBulkCustomerDuesPdf(context, defaultSettings, listOf(sampleCust)))

        // 11D. Mismatched workspace session vs requested settings.workspaceId is denied
        configureAuthorizedSession(actorUid = ownerUid, role = "OWNER", status = "ACTIVE", wsId = "ws-other")
        assertNull(PdfGeneratorHelper.generateBulkCustomerDuesPdf(context, defaultSettings, listOf(sampleCust)))

        // 11E. Authorized session, but record belongs to a foreign workspace -> denied
        configureAuthorizedSession(actorUid = ownerUid, role = "OWNER", status = "ACTIVE", wsId = workspaceId)
        val foreignCust = sampleCust.copy(workspaceId = "ws-foreign-hijack")
        assertNull(PdfGeneratorHelper.generateBulkCustomerDuesPdf(context, defaultSettings, listOf(sampleCust, foreignCust)))
    }

    // =========================================================================
    // SCENARIO 12: Render & Save Sample Multi-Page PDF Pages to PNGs for Visual Inspection
    // =========================================================================
    @Test
    fun scenario12_renderAndSaveSampleMultiPagePdfBitmapsForVisualInspection() {
        val outDir = File("src/test/screenshots/phase3_pdf_samples")
        if (!outDir.exists()) outDir.mkdirs()

        val nov15 = istTimestamp(2026, 11, 15, 10, 0)
        val jobs = (1..22).map { idx ->
            JobEntryEntity(
                id = idx.toLong(),
                workspaceId = workspaceId,
                customerId = idx.toLong(),
                customerName = "Farmer #$idx (Periyakulam South)",
                operatorName = "Thiru Owner",
                tractorId = 1L,
                tractorLabel = "John Deere 5310",
                workType = if (idx % 2 == 0) "Rotavator" else "Cultivator",
                startTimeMillis = nov15 + idx * 3_600_000L,
                endTimeMillis = nov15 + idx * 3_600_000L + 5_400_000L,
                durationMinutes = 90L,
                hourlyRate = 1200.0,
                totalAmount = 1800.0,
                amountReceived = 1200.0,
                pendingAmount = 600.0,
                addedByPartner = if (idx % 2 == 0) "Thiru Owner" else "Selvam Partner",
                createdByUid = if (idx % 2 == 0) ownerUid else partnerUid,
                isSynced = true
            )
        }
        val payments = (1..18).map { idx ->
            PaymentEntity(
                id = (100 + idx).toLong(),
                workspaceId = workspaceId,
                jobEntryId = idx.toLong(),
                customerId = idx.toLong(),
                customerName = "Farmer #$idx (Periyakulam South)",
                tractorId = 1L,
                tractorLabel = "John Deere 5310",
                amount = 1200.0,
                paymentMethod = if (idx % 3 == 0) "UPI" else "Cash",
                collectedByUid = ownerUid,
                collectedByName = "Thiru Owner",
                collectedAt = nov15 + idx * 3_600_000L + 1_800_000L,
                isSynced = true,
                status = "ACTIVE"
            )
        }
        val expenses = (1..16).map { idx ->
            ExpenseEntity(
                id = (200 + idx).toLong(),
                workspaceId = workspaceId,
                expenseType = if (idx % 2 == 0) "Diesel" else "Spare Parts",
                amount = 450.0 + idx * 25.0,
                tractorId = 1L,
                tractorLabel = "John Deere 5310",
                operatorName = "Ramasamy",
                description = "Field maintenance & diesel refill #$idx",
                addedByPartner = "Thiru Owner",
                dateTimestamp = nov15 + idx * 3_600_000L,
                paidBy = if (idx % 3 == 0) "I Paid" else "Business Paid",
                paidByPartner = if (idx % 3 == 0) "Selvam Partner" else "",
                paidByUid = if (idx % 3 == 0) partnerUid else ownerUid,
                createdByUid = ownerUid,
                isSynced = true
            )
        }

        val inputEn = ReportingSnapshotInput(
            workspaceId = workspaceId,
            businessName = defaultSettings.businessName,
            jobs = jobs,
            payments = payments,
            expenses = expenses,
            partners = partners,
            workspaceMembers = workspaceMembers,
            profitShareAllocations = mapOf(ownerUid to 60, partnerUid to 40)
        )
        val stmtEn = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = inputEn,
            periodSpec = ReportPeriodSpec(mode = ReportPeriodMode.MONTH_YEAR, year = 2026, month = 11)
        )

        val enBitmaps = mutableListOf<Bitmap>()
        val enPdf = PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(
            context = context,
            settings = defaultSettings,
            snapshot = stmtEn,
            previewBitmapsOut = enBitmaps
        )
        assertValidPdfFile(enPdf)
        assertTrue("Expected multi-page English Monthly Statement bitmaps", enBitmaps.size >= 2)
        enBitmaps.forEachIndexed { i, bmp ->
            assertEquals(595, bmp.width)
            assertEquals(842, bmp.height)
            val pngFile = File(outDir, "monthly_statement_en_page_${i + 1}.png")
            FileOutputStream(pngFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            assertTrue(pngFile.exists() && pngFile.length() > 1000L)
        }

        // Render Tamil sample page bitmap as well
        val tamilSettings = defaultSettings.copy(
            businessName = "ஸ்ரீ முருகன் டிராக்டர் சர்வீசஸ்",
            language = "ta"
        )
        val stmtTa = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = inputEn.copy(isTamil = true, businessName = tamilSettings.businessName),
            periodSpec = ReportPeriodSpec(mode = ReportPeriodMode.MONTH_YEAR, year = 2026, month = 11)
        )
        val taBitmaps = mutableListOf<Bitmap>()
        val taPdf = PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(
            context = context,
            settings = tamilSettings,
            snapshot = stmtTa,
            previewBitmapsOut = taBitmaps
        )
        assertValidPdfFile(taPdf)
        assertTrue(taBitmaps.isNotEmpty())
        val taPngFile = File(outDir, "monthly_statement_ta_page_1.png")
        FileOutputStream(taPngFile).use { out ->
            taBitmaps.first().compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        assertTrue(taPngFile.exists() && taPngFile.length() > 1000L)
    }
}
