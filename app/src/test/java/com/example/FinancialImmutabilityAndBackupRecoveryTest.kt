package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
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
import com.example.data.reporting.ReportPeriodMode
import com.example.data.reporting.ReportPeriodSpec
import com.example.data.reporting.ReportingProjectionEngine
import com.example.data.reporting.ReportingSnapshotInput
import com.example.ui.util.ReportDateFilter
import com.example.excel.ExcelGeneratorHelper
import com.example.excel.ExcelWorkbookEngine
import com.example.pdf.PdfGeneratorHelper
import com.example.printing.BalanceScope
import com.example.printing.CompatibilityStatus
import com.example.printing.PaperWidthMm
import com.example.printing.PrinterPreferences
import com.example.printing.ReceiptContentPreferences
import com.example.printing.ReceiptCopyMode
import com.example.printing.ReceiptDataBuilder
import com.example.printing.ReceiptReferenceFormatter
import com.example.printing.ThermalPrinterProfile
import com.example.printing.UnicodeRasterRenderer
import com.example.printing.WorkBillReceiptBuilder
import com.example.ui.screens.account.MyAccountProjectionEngine
import com.example.ui.screens.report.collectionCustomerHistory
import com.example.ui.util.CashConfirmationLocalStore
import com.example.ui.util.CashConfirmationRecord
import com.example.ui.util.PartnerAccountEngine
import com.example.ui.util.UnifiedCashProjection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.ZipFile

/**
 * Mandatory Verification Suite covering:
 * - Section 8 & 22: Backup/Restoration, Interrupted Migration Rollback & Field-by-Field Integrity
 * - Section 14 & 15: Complete PDF & Excel Generation (all report types), Large Pagination (311+ rows),
 *   Historical Nov/Dec Reconciliation Fixtures, and Spreadsheet Formula Injection Protection
 * - Section 16 & 17: Permanent Receipt References, Printer Profiles (58mm 384/360/400/576 & unverified 80mm),
 *   Unicode Rendering & Dynamic Branding ("Powered by Aidhunt Trac" exactly once)
 * - Section 20: Measured Performance on 100 / 1,000 / 5,000 / 10,000 Synthetic Records
 * - Section 24: Strict Financial Immutability Across Read-Only Flows, Reports, Filters & Printing
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = LedgerUiTestApplication::class)
class FinancialImmutabilityAndBackupRecoveryTest {

    private lateinit var context: Context
    private val originalTz: TimeZone = TimeZone.getDefault()
    private val ws = "ws_qa_immutability"
    private val ownerUid = "uid_owner_imm"
    private val partnerUid = "uid_partner_imm"

    private val evidenceDir: File
        get() = File("build/outputs/qa-verification-evidence").apply { mkdirs() }

    private fun istMillis(year: Int, monthZero: Int, day: Int, hour: Int = 10, min: Int = 0): Long {
        return Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")).apply {
            clear()
            set(year, monthZero, day, hour, min, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun configureOwnerSession() {
        PdfGeneratorHelper.testActorUidOverride = ownerUid
        ExcelGeneratorHelper.testActorUidOverride = ownerUid
        val prefs = context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE)
        val membersJson = JSONArray().put(
            JSONObject()
                .put("uid", ownerUid)
                .put("workspaceId", ws)
                .put("role", "OWNER")
                .put("status", "ACTIVE")
        ).toString()
        prefs.edit()
            .putString("uid", ownerUid)
            .putString("workspaceId", ws)
            .putString("members", membersJson)
            .commit()
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        configureOwnerSession()
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalTz)
        PdfGeneratorHelper.testActorUidOverride = null
        ExcelGeneratorHelper.testActorUidOverride = null
    }

    // =========================================================================
    // SECTION 24: Mandatory Financial Immutability Test
    // =========================================================================

    @Test
    fun section24_readOnlyViewsReportsFiltersConfirmationsAndPrintingNeverMutateFinancialTables() = runBlocking {
        val dbName = "qa_immutability_test.db"
        context.deleteDatabase(dbName)
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            val ts = istMillis(2026, Calendar.DECEMBER, 5, 11, 0)
            val settings = AppSettingsEntity(
                workspaceId = ws, businessName = "Sri Murugan Agri Works", ownerName = "Muniyappan",
                businessPhone = "9876543210", businessAddress = "Salem, TN", language = "EN", currency = "₹"
            )
            db.appSettingsDao().insertOrUpdateSettings(settings)
            db.partnerDao().insertPartner(PartnerEntity(id = 1L, workspaceId = ws, name = "Muniyappan", phone = "9876543210", firebaseUid = ownerUid))
            db.partnerDao().insertPartner(PartnerEntity(id = 2L, workspaceId = ws, name = "Kumar", phone = "9876543211", firebaseUid = partnerUid))
            db.customerDao().insertCustomer(
                CustomerEntity(id = 101L, workspaceId = ws, name = "Karthik", phone = "9000011111", totalBilled = 10000.0, totalPaid = 6000.0, balanceDue = 4000.0)
            )
            db.jobEntryDao().insertJob(
                JobEntryEntity(
                    id = 201L, workspaceId = ws, customerId = 101L, customerName = "Karthik",
                    operatorName = "Muniyappan", tractorId = 1L, tractorLabel = "Swaraj 855", workType = "Rotavator",
                    startTimeMillis = ts, endTimeMillis = ts + 3_600_000L, durationMinutes = 60L,
                    hourlyRate = 1000.0, totalAmount = 10000.0, amountReceived = 6000.0, pendingAmount = 4000.0,
                    addedByPartner = "Muniyappan", createdAt = ts, createdByUid = ownerUid,
                    entryForUid = ownerUid, financialAttributionUid = ownerUid
                )
            )
            db.paymentDao().insertPayment(
                PaymentEntity(
                    id = 301L, workspaceId = ws, jobEntryId = 201L, customerId = 101L, customerName = "Karthik",
                    amount = 6000.0, paymentMethod = "Cash", collectedAt = ts + 1000L, createdAt = ts + 1000L,
                    collectorUid = ownerUid, collectorName = "Muniyappan", status = "ACTIVE"
                )
            )
            db.expenseDao().insertExpense(
                ExpenseEntity(
                    id = 401L, workspaceId = ws, tractorLabel = "Swaraj 855", expenseType = "Diesel",
                    amount = 1500.0, paidBy = "Business Paid", addedByPartner = "Muniyappan",
                    dateTimestamp = ts + 2000L, createdAt = ts + 2000L, createdByUid = ownerUid
                )
            )
            db.withdrawalDao().insertWithdrawal(
                WithdrawalEntity(
                    id = 501L, workspaceId = ws, partnerName = "Muniyappan", targetPartnerUid = ownerUid,
                    amount = 2000.0, category = "Share Taking", timestamp = ts + 3000L, createdAt = ts + 3000L, createdByUid = ownerUid
                )
            )
            db.pendingOperationDao().insert(
                PendingOperationEntity(
                    operationId = "op_existing_1", workspaceId = ws, actorUid = ownerUid,
                    entityType = "JOB", entityId = 201L, mutationType = "UPSERT", sequence = 1L,
                    actionTime = ts, payloadJson = "{}", state = "PENDING"
                )
            )

            // Snapshot EVERY financial table + pending_operations BEFORE read-only workflows
            suspend fun captureLedgerFingerprint(): String {
                val c = db.customerDao().getAllCustomers().first().filter { it.workspaceId == ws }
                val j = db.jobEntryDao().getAllJobs().first().filter { it.workspaceId == ws }
                val p = db.paymentDao().getPaymentsForWorkspace(ws).first()
                val e = db.expenseDao().getAllExpenses().first().filter { it.workspaceId == ws }
                val w = db.withdrawalDao().getWithdrawalsForWorkspaceOnce(ws)
                val ops = db.pendingOperationDao().nextBatch(ws, ownerUid)
                return listOf(c.toString(), j.toString(), p.toString(), e.toString(), w.toString(), ops.toString()).joinToString("|")
            }
            val beforeFingerprint = captureLedgerFingerprint()

            // Execute ALL read-only views, date filters, cash confirmation, PDFs, Excels & receipt renders
            val customers = db.customerDao().getAllCustomers().first().filter { it.workspaceId == ws }
            val jobs = db.jobEntryDao().getAllJobs().first().filter { it.workspaceId == ws }
            val payments = db.paymentDao().getPaymentsForWorkspace(ws).first()
            val expenses = db.expenseDao().getAllExpenses().first().filter { it.workspaceId == ws }
            val withdrawals = db.withdrawalDao().getWithdrawalsForWorkspaceOnce(ws)
            val partners = db.partnerDao().getAllPartners().first().filter { it.workspaceId == ws }
            val members = listOf(
                WorkspaceMember(uid = ownerUid, workspaceId = ws, role = "OWNER", status = "ACTIVE", displayName = "Muniyappan"),
                WorkspaceMember(uid = partnerUid, workspaceId = ws, role = "PARTNER", status = "ACTIVE", displayName = "Kumar")
            )
            val cashState = CashBalanceState(workspaceId = ws, enabled = true, loaded = true, confirmed = true)

            UnifiedCashProjection.project(ws, 2500.0, cashState)
            PartnerAccountEngine.calculateSignedAccounts(ws, jobs, expenses, withdrawals, members, partners, authoritativeSpendableCash = 2500.0)
            CashConfirmationLocalStore.record(
                context,
                CashConfirmationRecord(workspaceId = ws, confirmedAmountPaise = 250_000L, actorUid = ownerUid, actorName = "Muniyappan", note = "Matched drawer")
            )
            collectionCustomerHistory(ws, payments, jobs)
            val myAcc = MyAccountProjectionEngine.project(
                ws, settings.businessName, "₹", ownerUid, "OWNER", "Muniyappan",
                jobs, payments, expenses, withdrawals, members, partners, cashBalanceState = cashState, baseCalculatedCash = 2500.0
            )
            val snapInput = ReportingSnapshotInput(
                workspaceId = ws, businessName = settings.businessName, currency = "₹", isTamil = false,
                jobs = jobs, payments = payments, customers = customers, expenses = expenses, withdrawals = withdrawals,
                partners = partners, workspaceMembers = members, cashBalanceState = cashState
            )
            val overview = ReportingProjectionEngine.projectBusinessOverview(snapInput)
            val monthly = ReportingProjectionEngine.projectMonthlyBusinessStatement(snapInput, ReportPeriodSpec.overall())
            val balanceSheet = ReportingProjectionEngine.projectBalanceSheet(snapInput, ReportPeriodMode.MONTH_YEAR)
            val dues = ReportingProjectionEngine.projectCustomerDues(snapInput)
            val coll = ReportingProjectionEngine.projectCollectionHistory(snapInput)
            val expRep = ReportingProjectionEngine.projectExpensesReport(snapInput, ReportDateFilter())
            val withRep = ReportingProjectionEngine.projectWithdrawalsReport(snapInput, ReportDateFilter())

            assertNotNull(PdfGeneratorHelper.generateBusinessOverviewPdf(context, settings, overview))
            assertNotNull(PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(context, settings, monthly))
            assertNotNull(PdfGeneratorHelper.generateBalanceSheetPdf(context, settings, 10000.0, 1500.0, 8500.0, emptyList(), balanceSheetSnapshot = balanceSheet))
            assertNotNull(PdfGeneratorHelper.generateBulkCustomerDuesPdf(context, settings, customers, dues))
            assertNotNull(PdfGeneratorHelper.generateCollectionHistoryPdf(context, settings, payments, jobs.associateBy { it.id }, coll))
            assertNotNull(PdfGeneratorHelper.generateExpensesReportPdf(context, settings, expenses, "All Confirmed Expenses", expRep))
            assertNotNull(PdfGeneratorHelper.generateWithdrawalReportPdf(context, settings, 2500.0, 2000.0, withdrawals, "All Withdrawals", withRep))
            assertNotNull(PdfGeneratorHelper.generateMyAccountStatementPdf(context, settings, myAcc))

            assertNotNull(ExcelGeneratorHelper.generateBusinessOverviewExcel(context, settings, overview))
            assertNotNull(ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, settings, monthly))
            assertNotNull(ExcelGeneratorHelper.generateBalanceSheetExcel(context, settings, 10000.0, 1500.0, 8500.0, emptyList(), balanceSheetSnapshot = balanceSheet))
            assertNotNull(ExcelGeneratorHelper.generateBulkCustomerDuesExcel(context, settings, customers, dues))
            assertNotNull(ExcelGeneratorHelper.generateCollectionHistoryExcel(context, settings, payments, jobs.associateBy { it.id }, coll))
            assertNotNull(ExcelGeneratorHelper.generateExpensesReportExcel(context, settings, expenses, "All Confirmed Expenses", expRep))
            assertNotNull(ExcelGeneratorHelper.generateWithdrawalReportExcel(context, settings, 2500.0, 2000.0, withdrawals, "All Withdrawals", withRep))
            assertNotNull(ExcelGeneratorHelper.generateMyAccountStatementExcel(context, settings, myAcc))

            val contentPrefs = ReceiptContentPreferences()
            val bill = WorkBillReceiptBuilder.build(
                header = ReceiptDataBuilder.buildBusinessHeader(settings, contentPrefs),
                data = ReceiptDataBuilder.fromJobEntry(jobs.first(), contentPrefs, paymentMethod = "Cash"),
                paperWidth = PaperWidthMm.MM_58,
                printableDotsWidth = 384,
                isTamil = false,
                copyMode = ReceiptCopyMode.ORIGINAL
            )
            assertNotNull(UnicodeRasterRenderer.renderMonochromeBitmap(bill.elements, 384))

            // Assert ZERO financial mutation across EVERY table and pending_operations!
            val afterFingerprint = captureLedgerFingerprint()
            assertEquals("Read-only flows, reports, confirmations, and printing MUST NOT mutate any financial table", beforeFingerprint, afterFingerprint)
        } finally {
            db.close()
            context.deleteDatabase(dbName)
        }
    }

    // =========================================================================
    // SECTION 14 & 15: Complete PDF/Excel Formula Injection, Pagination & Reconciliation
    // =========================================================================

    @Test
    fun section14_and_15_formulaInjectionProtectionLargePaginationAndHistoricalReconciliation() {
        // 1. Formula injection protection across ALL 6 dangerous prefixes (=, +, -, @, \t, \r)
        val dangerousInputs = listOf("=SUM(A1:A10)", "+cmd|' /C calc'!A0", "-1+1", "@SUM(1+1)", "\t=1+1", "\r=1+1")
        dangerousInputs.forEach { raw ->
            assertTrue("Expected formula trigger detection for [$raw]", ExcelWorkbookEngine.isFormulaInjectionTrigger(raw))
            val sanitized = ExcelWorkbookEngine.sanitizeFormulaInjection(raw)
            assertTrue("Sanitized value must prefix single quote for [$raw]", sanitized.startsWith("'"))
        }

        val settings = AppSettingsEntity(
            workspaceId = ws, businessName = "Aidhunt Agri Services", ownerName = "Muniyappan",
            businessPhone = "9876543210", language = "EN", currency = "₹"
        )
        val members = listOf(
            WorkspaceMember(uid = ownerUid, workspaceId = ws, role = "OWNER", status = "ACTIVE", displayName = "Muniyappan"),
            WorkspaceMember(uid = partnerUid, workspaceId = ws, role = "PARTNER", status = "ACTIVE", displayName = "Kumar")
        )

        // 2. Large pagination stress dataset (311 jobs across 96 customers + dangerous customer name + Tamil Unicode)
        val baseTs = istMillis(2026, Calendar.DECEMBER, 1, 9, 0)
        val customers96 = (1..96).map { i ->
            val cname = when (i) {
                1 -> "=HYPERLINK(\"http://evil\",\"Karthik\")"
                2 -> "செந்தில் முருகன் / Senthil"
                else -> "Customer $i"
            }
            CustomerEntity(
                id = i.toLong(), workspaceId = ws, name = cname, phone = "900000${1000 + i}",
                totalBilled = 3000.0, totalPaid = 1000.0, balanceDue = 2000.0
            )
        }
        val jobs311 = (1..311).map { i ->
            val cid = ((i - 1) % 96) + 1
            val cname = customers96[cid - 1].name
            JobEntryEntity(
                id = i.toLong(), workspaceId = ws, customerId = cid.toLong(), customerName = cname,
                operatorName = "Muniyappan", tractorId = 1L, tractorLabel = "Swaraj 855", workType = "Rotavator",
                startTimeMillis = baseTs + i * 60_000L, endTimeMillis = baseTs + i * 60_000L + 3_600_000L,
                durationMinutes = 60L, hourlyRate = 1000.0, totalAmount = 1000.0,
                amountReceived = 300.0, pendingAmount = 700.0, addedByPartner = "Muniyappan",
                createdAt = baseTs + i * 60_000L, createdByUid = ownerUid, entryForUid = ownerUid,
                financialAttributionUid = ownerUid
            )
        }
        val input311 = ReportingSnapshotInput(
            workspaceId = ws, businessName = settings.businessName, currency = "₹", isTamil = false,
            jobs = jobs311, payments = emptyList(), customers = customers96, expenses = emptyList(), withdrawals = emptyList(),
            partners = emptyList(), workspaceMembers = members,
            cashBalanceState = CashBalanceState(workspaceId = ws, enabled = true, loaded = true, confirmed = true)
        )
        val overview311 = ReportingProjectionEngine.projectBusinessOverview(input311)
        assertEquals(311, overview311.statement.workSummary.schedule.size)

        val pdf311 = PdfGeneratorHelper.generateBusinessOverviewPdf(context, settings, overview311)
        assertNotNull(pdf311)
        assertTrue("311-job PDF must be multi-page and non-trivial", pdf311!!.length() > 15_000L)
        pdf311.copyTo(File(evidenceDir, "Business_Overview_311_Jobs_Pagination.pdf"), overwrite = true)

        val xlsx311 = ExcelGeneratorHelper.generateBusinessOverviewExcel(context, settings, overview311)
        assertNotNull(xlsx311)
        xlsx311!!.copyTo(File(evidenceDir, "Business_Overview_311_Jobs_FormulaSafe.xlsx"), overwrite = true)
        ZipFile(xlsx311).use { zip ->
            assertNotNull(zip.getEntry("xl/workbook.xml"))
            val allSheetXml = zip.entries().asSequence()
                .filter { it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml") }
                .joinToString("\n") { zip.getInputStream(it).bufferedReader().readText() }
            assertTrue("Tamil Unicode must survive inside XLSX XML", allSheetXml.contains("செந்தில் முருகன்"))
            assertTrue("Formula payload must be neutralized with XML-escaped leading apostrophe", allSheetXml.contains("&apos;=HYPERLINK(") || allSheetXml.contains("'=HYPERLINK("))
            assertFalse("Raw unescaped formula tag must not appear", allSheetXml.contains("<f>=HYPERLINK"))
        }

        // 3. Historical November/December Reconciliation Regression Fixture (Section 14.4)
        // Nov work ₹1,09,500 unpaid at Nov month-end; ₹1,700 collected in Dec against Nov work -> Current pending ₹1,07,800
        // Dec cash movement: +₹1,700 cash collection - ₹23,290 biz expense = -₹21,590; cash adjustments -₹690
        val novTs = istMillis(2026, Calendar.NOVEMBER, 15, 10, 0)
        val decTs = istMillis(2026, Calendar.DECEMBER, 5, 10, 0)
        val histJobs = listOf(
            JobEntryEntity(
                id = 9001L, workspaceId = ws, customerId = 1L, customerName = "Nov Customer",
                operatorName = "Muniyappan", tractorId = 1L, tractorLabel = "Swaraj 855", workType = "Ploughing",
                startTimeMillis = novTs, endTimeMillis = novTs + 3_600_000L, durationMinutes = 60L,
                hourlyRate = 1000.0, totalAmount = 109_500.0, amountReceived = 1_700.0, pendingAmount = 107_800.0,
                addedByPartner = "Muniyappan", createdAt = novTs, createdByUid = ownerUid,
                entryForUid = ownerUid, financialAttributionUid = ownerUid
            )
        )
        val histPayments = listOf(
            PaymentEntity(
                id = 9101L, workspaceId = ws, jobEntryId = 9001L, customerId = 1L, customerName = "Nov Customer",
                amount = 1_700.0, paymentMethod = "Cash", collectedAt = decTs, createdAt = decTs,
                collectorUid = ownerUid, collectorName = "Muniyappan", status = "ACTIVE"
            )
        )
        val histExpenses = listOf(
            ExpenseEntity(
                id = 9201L, workspaceId = ws, tractorLabel = "Swaraj 855", expenseType = "Major Overhaul",
                amount = 23_290.0, paidBy = "Business Paid", addedByPartner = "Muniyappan",
                dateTimestamp = decTs, createdAt = decTs, createdByUid = ownerUid
            )
        )
        val histCashState = CashBalanceState(
            workspaceId = ws, enabled = true, loaded = true, confirmed = true,
            edits = listOf(
                CashBalanceEdit("h1", ws, 1L, 119000L, 50000L, -69000L, "Historical physical audit", ownerUid, "Muniyappan", confirmedAt = decTs)
            )
        )
        val histInput = ReportingSnapshotInput(
            workspaceId = ws, businessName = settings.businessName, currency = "₹", isTamil = false,
            jobs = histJobs, payments = histPayments, expenses = histExpenses,
            withdrawals = emptyList(), partners = emptyList(), workspaceMembers = members, cashBalanceState = histCashState
        )
        val novStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = histInput,
            periodSpec = ReportPeriodSpec.forMonth(2026, 11),
            nowMillis = decTs
        )
        assertEquals(109_500.0, novStmt.workSummary.unpaidOnPeriodWorkAsOfPeriodEnd, 0.01)
        assertEquals(1_700.0, novStmt.workSummary.currentPaidOnPeriodWork, 0.01)
        assertEquals(107_800.0, novStmt.workSummary.currentUnpaidOnPeriodWork, 0.01)

        val decStmt = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = histInput,
            periodSpec = ReportPeriodSpec.forMonth(2026, 12),
            nowMillis = decTs
        )
        assertEquals(1_700.0, decStmt.cashReconciliation.verifiedCashInflows, 0.01)
        assertEquals(23_290.0, decStmt.cashReconciliation.verifiedBusinessCashOutflows, 0.01)
        val netBeforeAdj = decStmt.cashReconciliation.verifiedCashInflows - decStmt.cashReconciliation.verifiedBusinessCashOutflows - decStmt.cashReconciliation.verifiedWithdrawalsOutflows
        assertEquals(-21_590.0, netBeforeAdj, 0.01)
        assertEquals(-690.0, decStmt.cashReconciliation.verifiedCashAdjustments, 0.01)
        assertEquals(-22_280.0, decStmt.cashReconciliation.verifiedNetCashMovement, 0.01)
    }

    // =========================================================================
    // SECTION 16 & 17: Receipt References, Profiles, Multi-Copy & Dynamic Branding
    // =========================================================================

    @Test
    fun section16_and_17_receiptReferencesPrinterProfilesAndDynamicBranding() {
        // 1. Deterministic, permanent, separate WB-/PR- references scoped by workspace + recordId
        val wb1 = ReceiptReferenceFormatter.workBillRef(ws, 201L)
        val wb1Reprint = ReceiptReferenceFormatter.workBillRef(ws, 201L)
        val wb2 = ReceiptReferenceFormatter.workBillRef(ws, 202L)
        val pr1 = ReceiptReferenceFormatter.paymentReceiptRef(ws, 201L)
        val wbOtherWs = ReceiptReferenceFormatter.workBillRef("ws_other_business", 201L)
        assertTrue(wb1.startsWith("WB-"))
        assertTrue(pr1.startsWith("PR-"))
        assertEquals("Reprint must keep identical bill reference", wb1, wb1Reprint)
        assertNotEquals(wb1, wb2)
        assertNotEquals("Work bill & payment receipt must use separate series", wb1, pr1)
        assertNotEquals("Different businesses must not collide", wb1, wbOtherWs)

        // 2. Printer profile validation (Section 17.2)
        val verified58_384 = ThermalPrinterProfile(
            address = "AA:BB:CC:DD:EE:01", deviceName = "SRS588", paperWidth = PaperWidthMm.MM_58,
            printableDotsWidth = 384, compatibilityStatus = CompatibilityStatus.USER_CONFIRMED
        )
        val verified58_360 = verified58_384.copy(printableDotsWidth = 360)
        val bad58_400 = verified58_384.copy(printableDotsWidth = 400)
        val bad58_576 = verified58_384.copy(printableDotsWidth = 576)
        val unverified80 = ThermalPrinterProfile(
            address = "AA:BB:CC:DD:EE:02", deviceName = "BT-80", paperWidth = PaperWidthMm.MM_80,
            printableDotsWidth = 576, compatibilityStatus = CompatibilityStatus.UNVERIFIED
        )
        assertFalse(verified58_384.isBlockedForFinancialReceipt())
        assertFalse(verified58_360.isBlockedForFinancialReceipt())
        assertTrue("Unsupported 400-dot on 58mm must be rejected", bad58_400.isBlockedForFinancialReceipt())
        assertTrue("Unsupported 576-dot on 58mm must be rejected", bad58_576.isBlockedForFinancialReceipt())
        assertTrue("Unverified 80mm profile must require separate physical acceptance", unverified80.isBlockedForFinancialReceipt())

        // 3. Default preferences (1 copy, 5s pause, valid 3/5/7/10s pauses)
        val prefs = PrinterPreferences()
        assertEquals(1, prefs.copies)
        assertEquals(5, prefs.sanitizedCopyPauseSeconds())
        assertEquals(listOf(3, 5, 7, 10), PrinterPreferences.VALID_COPY_PAUSE_SECONDS)
        assertEquals(5, prefs.copy(copyPauseSeconds = 99).sanitizedCopyPauseSeconds())

        // 4. Receipt branding: "Powered by Aidhunt Trac" appears EXACTLY ONCE and custom business name is preserved (no hardcoded PMS)
        val customSettings = AppSettingsEntity(
            workspaceId = ws, businessName = "Kaveri Agro Custom Works", ownerName = "Arun",
            businessPhone = "9443000001", language = "TA", currency = "₹"
        )
        val ts = istMillis(2026, Calendar.DECEMBER, 14, 15, 30)
        val job = JobEntryEntity(
            id = 888L, workspaceId = ws, customerId = 1L, customerName = "முருகேசன் / Murugesan",
            operatorName = "Arun", tractorId = 1L, tractorLabel = "Mahindra 575", workType = "Rotavator",
            startTimeMillis = ts, endTimeMillis = ts + 60_000L, durationMinutes = 1L,
            hourlyRate = 1200.0, totalAmount = 1200.50, amountReceived = 500.25, pendingAmount = 700.25,
            addedByPartner = "Arun", createdAt = ts, createdByUid = ownerUid
        )
        val contentPrefs = ReceiptContentPreferences()
        for (isTa in listOf(false, true)) {
            val langSettings = customSettings.copy(language = if (isTa) "TA" else "EN")
            val doc = WorkBillReceiptBuilder.build(
                header = ReceiptDataBuilder.buildBusinessHeader(langSettings, contentPrefs),
                data = ReceiptDataBuilder.fromJobEntry(job, contentPrefs, paymentMethod = "Cash"),
                paperWidth = PaperWidthMm.MM_58,
                printableDotsWidth = 384,
                isTamil = isTa,
                copyMode = ReceiptCopyMode.DUPLICATE_COPY
            )
            val allText = doc.elements.joinToString("\n") { el ->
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
            assertTrue("Business name must reflect customer workspace, not hardcoded PMS", allText.contains("Kaveri Agro Custom Works"))
            assertFalse("Must never hardcode PMS", allText.contains("PMS"))
            val brandCount = Regex("Powered by Aidhunt Trac").findAll(allText).count()
            assertEquals("Branding footer must appear exactly once (isTamil=$isTa)", 1, brandCount)
        }
    }

    // =========================================================================
    // SECTION 8 & 22: Backup, Isolated Restoration & Interrupted Migration Rollback
    // =========================================================================

    @Test
    fun section8_and_22_backupRestoreIntegrityAndInterruptedMigrationRollbackSafety() = runBlocking {
        val srcName = "qa_backup_src_v24.db"
        val restoredName = "qa_backup_restored_v24.db"
        val interruptedName = "qa_interrupted_mig_v24.db"
        listOf(srcName, restoredName, interruptedName).forEach { context.deleteDatabase(it) }

        val srcDb = Room.databaseBuilder(context, AppDatabase::class.java, srcName)
            .allowMainThreadQueries().build()
        val ts = istMillis(2026, Calendar.DECEMBER, 10, 14, 0)
        try {
            srcDb.customerDao().insertCustomer(CustomerEntity(id = 1L, workspaceId = ws, name = "Backup Farmer", phone = "9000012345", totalBilled = 5000.0, totalPaid = 2000.0, balanceDue = 3000.0))
            srcDb.jobEntryDao().insertJob(
                JobEntryEntity(
                    id = 10L, workspaceId = ws, customerId = 1L, customerName = "Backup Farmer",
                    operatorName = "Muniyappan", tractorId = 1L, tractorLabel = "Swaraj 855", workType = "Cultivator",
                    startTimeMillis = ts, endTimeMillis = ts + 3_600_000L, durationMinutes = 60L,
                    hourlyRate = 1000.0, totalAmount = 5000.0, amountReceived = 2000.0, pendingAmount = 3000.0,
                    addedByPartner = "Muniyappan", createdAt = ts, createdByUid = ownerUid
                )
            )
            srcDb.pendingOperationDao().insert(
                PendingOperationEntity("op_backup_1", ws, ownerUid, "JOB", 10L, "UPSERT", 1L, ts, """{"id":10}""", "PENDING")
            )
        } finally {
            srcDb.close()
        }

        // 1. Create backup file + verify SHA-256 + restore into isolated DB file
        val srcFile = context.getDatabasePath(srcName)
        val backupFile = File(evidenceDir, "synthetic_v24_backup.db")
        srcFile.copyTo(backupFile, overwrite = true)
        val backupHash = sha256(backupFile)
        val restoredFile = context.getDatabasePath(restoredName)
        backupFile.copyTo(restoredFile, overwrite = true)
        assertEquals(backupHash, sha256(restoredFile))

        val restoredDb = Room.databaseBuilder(context, AppDatabase::class.java, restoredName)
            .allowMainThreadQueries().build()
        try {
            assertEquals(24, restoredDb.openHelper.readableDatabase.version)
            val cust = restoredDb.customerDao().getAllCustomers().first().filter { it.workspaceId == ws }.single()
            assertEquals("Backup Farmer", cust.name)
            assertEquals(3000.0, cust.balanceDue, 0.01)
            val job = restoredDb.jobEntryDao().getAllJobs().first().filter { it.workspaceId == ws }.single()
            assertEquals(5000.0, job.totalAmount, 0.01)
            val pending = restoredDb.pendingOperationDao().nextBatch(ws, ownerUid).single()
            assertEquals("op_backup_1", pending.operationId)
        } finally {
            restoredDb.close()
        }

        // 2. Simulate an interrupted v24 -> v25 migration crash mid-transaction: SQLite must roll back cleanly to intact v24!
        val interruptedFile = context.getDatabasePath(interruptedName)
        backupFile.copyTo(interruptedFile, overwrite = true)
        val failingHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(interruptedName)
                .callback(object : SupportSQLiteOpenHelper.Callback(25) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `partner_advances` (`id` TEXT NOT NULL PRIMARY KEY)")
                        throw IllegalStateException("Simulated power loss / disk full mid-migration")
                    }
                }).build()
        )
        var caughtCrash = false
        try {
            failingHelper.writableDatabase
        } catch (e: IllegalStateException) {
            caughtCrash = true
        } finally {
            failingHelper.close()
        }
        assertTrue("Simulated migration crash must propagate", caughtCrash)

        // Verify SQLite rolled back the failed migration: version is STILL 24 and ALL rows are intact!
        val checkRo = SQLiteDatabase.openDatabase(interruptedFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        checkRo.use { sqlite ->
            assertEquals("Interrupted migration must roll back to v24", 24, sqlite.version)
            sqlite.rawQuery("SELECT COUNT(*) FROM job_entries WHERE workspaceId=?", arrayOf(ws)).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1L, c.getLong(0))
            }
            sqlite.rawQuery("SELECT COUNT(*) FROM pending_operations WHERE operationId='op_backup_1'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1L, c.getLong(0))
            }
        }
        listOf(srcName, restoredName, interruptedName).forEach { context.deleteDatabase(it) }
    }

    // =========================================================================
    // SECTION 20: Measured Performance Stress Benchmarks (100 / 1k / 5k / 10k)
    // =========================================================================

    @Test
    fun section20_measuredPerformanceAcross100_1000_5000_10000SyntheticRecords() {
        val members = listOf(
            WorkspaceMember(uid = ownerUid, workspaceId = ws, role = "OWNER", status = "ACTIVE", displayName = "Muniyappan"),
            WorkspaceMember(uid = partnerUid, workspaceId = ws, role = "PARTNER", status = "ACTIVE", displayName = "Kumar")
        )
        val cashState = CashBalanceState(workspaceId = ws, enabled = true, loaded = true, confirmed = true)
        val baseTs = istMillis(2026, Calendar.JANUARY, 1, 8, 0)
        val perfLines = mutableListOf<String>()

        for (tier in listOf(100, 1_000, 5_000, 10_000)) {
            val jobs = (1..tier).map { i ->
                JobEntryEntity(
                    id = i.toLong(), workspaceId = ws, customerId = ((i % 200) + 1).toLong(),
                    customerName = "Farmer ${(i % 200) + 1}", operatorName = "Muniyappan",
                    tractorId = 1L, tractorLabel = "Swaraj 855",
                    workType = "Rotavator", startTimeMillis = baseTs + i * 60_000L,
                    endTimeMillis = baseTs + i * 60_000L + 3_600_000L, durationMinutes = 60L,
                    hourlyRate = 1000.0, totalAmount = 1000.0, amountReceived = 500.0, pendingAmount = 500.0,
                    addedByPartner = "Muniyappan", createdAt = baseTs + i * 60_000L, createdByUid = ownerUid,
                    entryForUid = ownerUid, financialAttributionUid = ownerUid
                )
            }
            val payments = (1..tier).map { i ->
                PaymentEntity(
                    id = i.toLong(), workspaceId = ws, jobEntryId = i.toLong(),
                    customerId = ((i % 200) + 1).toLong(), customerName = "Farmer ${(i % 200) + 1}",
                    amount = 500.0, paymentMethod = "Cash", collectedAt = baseTs + i * 60_000L,
                    createdAt = baseTs + i * 60_000L, collectorUid = ownerUid, collectorName = "Muniyappan", status = "ACTIVE"
                )
            }
            val t0 = System.nanoTime()
            val accounts = PartnerAccountEngine.calculateSignedAccounts(ws, jobs, emptyList(), emptyList(), members, authoritativeSpendableCash = tier * 500.0)
            val t1 = System.nanoTime()
            val grouped = collectionCustomerHistory(ws, payments, jobs)
            val t2 = System.nanoTime()
            val myAcc = MyAccountProjectionEngine.project(
                ws, "Perf Farm", "₹", ownerUid, "OWNER", "Muniyappan",
                jobs, payments, emptyList(), emptyList(), members, emptyList(),
                cashBalanceState = cashState, baseCalculatedCash = tier * 500.0
            )
            val t3 = System.nanoTime()

            val accMs = (t1 - t0) / 1_000_000.0
            val groupMs = (t2 - t1) / 1_000_000.0
            val myAccMs = (t3 - t2) / 1_000_000.0
            assertEquals(tier * 500.0, accounts.totalDistributableProfit, 0.01)
            assertEquals(tier * 500.0, grouped.sumOf { it.totalCollectedAllTime }, 0.01)
            assertEquals(tier, myAcc.workSummary.uniqueJobs.size)

            val usedMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024.0 * 1024.0)
            val line = "TIER=$tier | PartnerAccountEngine=${"%.2f".format(accMs)}ms | CollectionGrouping=${"%.2f".format(groupMs)}ms | MyAccount=${"%.2f".format(myAccMs)}ms | HeapUsed=${"%.1f".format(usedMb)}MB"
            perfLines.add(line)
            println("QA_PERF: $line")
        }
        File(evidenceDir, "performance_measurements.txt").writeText(perfLines.joinToString("\n") + "\n")
    }
}
