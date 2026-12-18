package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.example.data.entity.*
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.WorkspaceMember
import com.example.data.reporting.*
import com.example.excel.ExcelGeneratorHelper
import com.example.pdf.PdfGeneratorHelper
import com.example.pdf.PdfReportBuilders
import com.example.ui.components.CashBalanceEditor
import com.example.ui.screens.report.*
import com.example.ui.theme.AppTheme
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.util.FinancialFeatureAvailability
import com.example.ui.util.FinancialScope
import com.example.ui.util.FinancialScopeMode
import com.example.ui.viewmodel.ReportSubPage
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
import java.io.FileOutputStream
import java.time.Instant
import java.util.TimeZone
import java.util.zip.ZipFile

/**
 * Visual Reporting Acceptance & Sample Document Capture Harness.
 *
 * Strictly test-only (lives under app/src/test and never ships in production APKs).
 * Uses synthetic tractor business fixtures to render the actual implemented Compose
 * reporting components via Robolectric Native Graphics, verifies discoverable PDF / Excel
 * export buttons and the four-option export dialog, confirms frozen loan/borrow/settlement
 * controls remain disabled, and generates downloadable sample PDF and Excel (.xlsx) files.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi", application = LedgerUiTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReportingVisualAcceptanceCaptureTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private val originalTz: TimeZone = TimeZone.getDefault()
    private val ws = "ws_visual_acceptance_synthetic"
    private val ownerUid = "uid_owner_synth"
    private val partnerUid = "uid_partner_synth"

    private val owner = WorkspaceMember(
        uid = ownerUid,
        workspaceId = ws,
        role = "OWNER",
        status = "ACTIVE",
        displayName = "Thiru Owner"
    )
    private val partner = WorkspaceMember(
        uid = partnerUid,
        workspaceId = ws,
        role = "PARTNER",
        status = "ACTIVE",
        displayName = "Murugan Partner"
    )
    private val members = listOf(owner, partner)

    private val settings = AppSettingsEntity(
        workspaceId = ws,
        businessName = "Cauvery Agri Tractor Services",
        ownerName = "Thiru Owner",
        businessPhone = "9842701100",
        businessAddress = "Attur Main Road, Salem, TN",
        activePartnerName = "Thiru Owner",
        currency = "₹",
        language = "EN"
    )

    private val partners = listOf(
        PartnerEntity(id = 1L, workspaceId = ws, name = "Thiru Owner", phone = "9842701100", role = "Owner", firebaseUid = ownerUid),
        PartnerEntity(id = 2L, workspaceId = ws, name = "Murugan Partner", phone = "9842702200", role = "Partner", firebaseUid = partnerUid)
    )

    private val tractors = listOf(
        TractorEntity(id = 1L, workspaceId = ws, label = "John Deere 5050D", chassisNo = "JD-5050D-TN30-5050", modelYear = "2023", operatorName = "Ramesh"),
        TractorEntity(id = 2L, workspaceId = ws, label = "Swaraj 744 FE", chassisNo = "SW-744FE-TN30-7440", modelYear = "2024", operatorName = "Kumar")
    )

    private val allocations = mapOf(ownerUid to 60, partnerUid to 40)

    private fun at(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private fun captureDirOrNull(): File? {
        val raw = System.getenv("VISUAL_ACCEPTANCE_OUTPUT_DIR")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("visualAcceptanceOutputDir")?.takeIf { it.isNotBlank() }
        return raw?.let { File(it).apply { mkdirs() } }
    }

    private fun outputRootDir(): File {
        return captureDirOrNull() ?: File(context.cacheDir, "visual-acceptance").apply { mkdirs() }
    }

    private fun screenshotsDir(): File = File(outputRootDir(), "screenshots").apply { mkdirs() }
    private fun samplesDir(): File = File(outputRootDir(), "samples").apply { mkdirs() }

    private fun savePng(bitmap: Bitmap, fileName: String): File {
        val outFile = File(screenshotsDir(), fileName)
        FileOutputStream(outFile).use { fos ->
            assertTrue("PNG compression must succeed for $fileName", bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos))
        }
        assertTrue("Screenshot $fileName must exist and be non-empty", outFile.exists() && outFile.length() > 4_000L)
        return outFile
    }

    private fun captureRootPng(fileName: String) {
        compose.waitForIdle()
        captureDirOrNull()?.let {
            val outFile = File(screenshotsDir(), fileName)
            compose.onRoot().captureRoboImage(filePath = outFile.path)
            assertTrue("Screenshot $fileName must exist and be non-empty", outFile.exists() && outFile.length() > 2_000L)
        }
    }

    private fun captureDialogOverBackdropPng(fileName: String) {
        compose.waitForIdle()
        captureDirOrNull()?.let {
            val outFile = File(screenshotsDir(), fileName)
            compose.onNode(isDialog()).captureRoboImage(filePath = outFile.path)
            assertTrue("Dialog screenshot $fileName must exist and be non-empty", outFile.exists() && outFile.length() > 2_000L)
        }
    }

    private fun configureAuthorizedSession() {
        PdfGeneratorHelper.testActorUidOverride = ownerUid
        ExcelGeneratorHelper.testActorUidOverride = ownerUid
        val prefs = context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE)
        val membersJson = """[
            {"uid":"$ownerUid","workspaceId":"$ws","role":"OWNER","status":"ACTIVE"},
            {"uid":"$partnerUid","workspaceId":"$ws","role":"PARTNER","status":"ACTIVE"}
        ]""".trimIndent()
        prefs.edit()
            .putString("uid", ownerUid)
            .putString("workspaceId", ws)
            .putString("members", membersJson)
            .putString("role", "OWNER")
            .putString("status", "ACTIVE")
            .commit()
    }

    private data class SyntheticDataset(
        val customers: List<CustomerEntity>,
        val jobs: List<JobEntryEntity>,
        val payments: List<PaymentEntity>,
        val expenses: List<ExpenseEntity>,
        val withdrawals: List<WithdrawalEntity>,
        val cashState: CashBalanceState,
        val snapshotInput: ReportingSnapshotInput
    )

    private fun buildRichSyntheticDataset(): SyntheticDataset {
        val villageNames = listOf(
            "Attur", "Rasipuram", "Vazhapadi", "Omalur", "Namakkal",
            "Mettur", "Edappadi", "Sankari", "Yercaud Foothills", "Gangavalli"
        )
        val farmerNames = listOf(
            "Selvam Farms", "Vetri Vel Agro", "Senthil Gounder", "Meenakshi Estates",
            "Karthikeyan Paddy", "Palanisamy Fields", "Ramasamy Orchards", "Kandasamy Agro",
            "Periyasamy Sugarcane", "Anandhan Farms", "Natarajan Lands", "Arumugam Estate",
            "Balasubramanian Agro", "Chinnasamy Farms", "Dhanapal Fields", "Elangovan Estates",
            "Ganesan Paddy", "Hariharan Agro", "Ilango Sugarcane", "Jayaprakash Farms",
            "Kannan Orchards", "Lakshmanan Agro", "Manikandan Fields", "Nallathambi Farms",
            "Ponnusamy Estate", "Rajendran Agro", "Shanmugam Paddy", "Tamilselvan Farms",
            "Udhayakumar Fields", "Velmurugan Agro", "Yuvaraj Estates", "Sivakumar Farms"
        )

        val customers = mutableListOf<CustomerEntity>()
        val jobs = mutableListOf<JobEntryEntity>()
        val payments = mutableListOf<PaymentEntity>()

        // 32 eligible customers with positive dues (guaranteeing multi-page Customer Credit Dues PDF!)
        // First 6 have detailed multi-job / cross-month history for rich Monthly Statement & Collection History.
        val decBase = ReportTimeZone.istDayStart(2025, 12, 2) + 8L * 3600_000L
        val novBase = ReportTimeZone.istDayStart(2025, 11, 18) + 9L * 3600_000L

        var jobId = 1001L
        var payId = 2001L

        farmerNames.forEachIndexed { idx, name ->
            val custId = 101L + idx
            val village = villageNames[idx % villageNames.size]
            val phone = "98427${(10001 + idx)}"
            val attrUid = if (idx % 3 == 0) partnerUid else ownerUid
            val partnerName = if (attrUid == partnerUid) "Murugan Partner" else "Thiru Owner"
            val tractorName = if (idx % 2 == 0) "John Deere 5050D" else "Swaraj 744 FE"
            val workType = when (idx % 4) {
                0 -> "Rotavator"
                1 -> "Cultivator"
                2 -> "Ploughing"
                else -> "Cage Wheel"
            }

            val dayOffset = (idx % 20) * 86_400_000L
            val billed = 3500.0 + (idx % 7) * 850.0
            val paid = if (idx % 5 == 0) 0.0 else (billed * 0.45).let { kotlin.math.round(it / 100.0) * 100.0 }
            val due = (billed - paid).coerceAtLeast(500.0)
            val isOldHistorical = idx in listOf(2, 5, 9, 14)
            val workStart = if (isOldHistorical) novBase + (idx % 8) * 86_400_000L else decBase + dayOffset
            val durationMin = 120L + (idx % 4) * 45L

            customers += CustomerEntity(
                id = custId,
                workspaceId = ws,
                name = name,
                phone = phone,
                location = village,
                totalBilled = billed,
                totalPaid = paid,
                balanceDue = due,
                updatedAt = workStart,
                isSynced = true
            )

            jobs += JobEntryEntity(
                id = jobId,
                workspaceId = ws,
                customerId = custId,
                customerName = name,
                customerPhone = phone,
                customerLocation = village,
                tractorId = if (idx % 2 == 0) 1L else 2L,
                tractorLabel = tractorName,
                workType = workType,
                operatorName = if (idx % 2 == 0) "Ramesh" else "Kumar",
                addedByPartner = partnerName,
                startTimeMillis = workStart,
                endTimeMillis = workStart + durationMin * 60_000L,
                durationMinutes = durationMin,
                createdAt = if (isOldHistorical) decBase + 2 * 86_400_000L else workStart,
                hourlyRate = 1200.0,
                totalAmount = billed,
                amountReceived = paid,
                pendingAmount = due,
                isHistorical = isOldHistorical,
                entryForUid = attrUid,
                createdByUid = ownerUid,
                financialAttributionUid = attrUid,
                isSynced = true
            )

            if (paid > 0.0) {
                val collectAt = decBase + dayOffset + 5L * 3600_000L
                val method = if (idx % 3 == 0) "UPI" else "Cash"
                payments += PaymentEntity(
                    id = payId,
                    workspaceId = ws,
                    jobEntryId = jobId,
                    customerId = custId,
                    customerName = name,
                    tractorLabel = tractorName,
                    amount = paid,
                    paymentMethod = method,
                    collectedByUid = attrUid,
                    collectedByName = partnerName,
                    collectedByRole = if (attrUid == ownerUid) "Owner" else "Partner",
                    collectedAt = collectAt,
                    status = "ACTIVE",
                    isSynced = true,
                    createdAt = collectAt
                )
                payId++
            }
            jobId++
        }

        // Extra second job + partial payment for customer #1 (Selvam Farms) for rich Individual Customer Statement
        val extraWorkStart = decBase + 11 * 86_400_000L
        jobs += JobEntryEntity(
            id = jobId,
            workspaceId = ws,
            customerId = 101L,
            customerName = "Selvam Farms",
            customerPhone = "9842710001",
            customerLocation = "Attur",
            tractorId = 1L,
            tractorLabel = "John Deere 5050D",
            workType = "Harvester",
            operatorName = "Ramesh",
            addedByPartner = "Thiru Owner",
            startTimeMillis = extraWorkStart,
            endTimeMillis = extraWorkStart + 180L * 60_000L,
            durationMinutes = 180L,
            createdAt = extraWorkStart,
            hourlyRate = 1500.0,
            totalAmount = 4500.0,
            amountReceived = 2500.0,
            pendingAmount = 2000.0,
            isHistorical = false,
            entryForUid = ownerUid,
            createdByUid = ownerUid,
            financialAttributionUid = ownerUid,
            isSynced = true
        )
        payments += PaymentEntity(
            id = payId,
            workspaceId = ws,
            jobEntryId = jobId,
            customerId = 101L,
            customerName = "Selvam Farms",
            tractorLabel = "John Deere 5050D",
            amount = 2500.0,
            paymentMethod = "UPI",
            collectedByUid = ownerUid,
            collectedByName = "Thiru Owner",
            collectedByRole = "Owner",
            collectedAt = extraWorkStart + 3600_000L,
            status = "ACTIVE",
            isSynced = true,
            createdAt = extraWorkStart + 3600_000L
        )
        // Synchronize customer #1 totals
        customers[0] = customers[0].copy(
            totalBilled = customers[0].totalBilled + 4500.0,
            totalPaid = customers[0].totalPaid + 2500.0,
            balanceDue = customers[0].balanceDue + 2000.0
        )

        val expenses = listOf(
            ExpenseEntity(
                id = 3001L, workspaceId = ws, expenseType = "Diesel", amount = 8400.0,
                tractorLabel = "John Deere 5050D", operatorName = "Ramesh", addedByPartner = "Thiru Owner",
                description = "Full tank diesel refill (Attur IndianOil)", dateTimestamp = decBase + 1 * 86_400_000L,
                createdAt = decBase + 1 * 86_400_000L, paidBy = "Business Paid", paidByUid = ownerUid, isSynced = true
            ),
            ExpenseEntity(
                id = 3002L, workspaceId = ws, expenseType = "Diesel", amount = 6200.0,
                tractorLabel = "Swaraj 744 FE", operatorName = "Kumar", addedByPartner = "Murugan Partner",
                description = "Field diesel top-up", dateTimestamp = decBase + 5 * 86_400_000L,
                createdAt = decBase + 5 * 86_400_000L, paidBy = "Business Paid", paidByUid = partnerUid, isSynced = true
            ),
            ExpenseEntity(
                id = 3003L, workspaceId = ws, expenseType = "Maintenance", amount = 3250.0,
                tractorLabel = "John Deere 5050D", operatorName = "Ramesh", addedByPartner = "Murugan Partner",
                description = "Rotavator blade set & hydraulic filter", dateTimestamp = decBase + 8 * 86_400_000L,
                createdAt = decBase + 8 * 86_400_000L, paidBy = "I Paid", paidByUid = partnerUid,
                paidByPartner = "Murugan Partner", isSynced = true
            ),
            ExpenseEntity(
                id = 3004L, workspaceId = ws, expenseType = "Driver Salary", amount = 9500.0,
                tractorLabel = "Swaraj 744 FE", operatorName = "Kumar", addedByPartner = "Thiru Owner",
                description = "Monthly operator wage", dateTimestamp = decBase + 14 * 86_400_000L,
                createdAt = decBase + 14 * 86_400_000L, paidBy = "Business Paid", paidByUid = ownerUid, isSynced = true
            ),
            ExpenseEntity(
                id = 3005L, workspaceId = ws, expenseType = "Spare Parts", amount = 1850.0,
                tractorLabel = "Swaraj 744 FE", operatorName = "Kumar", addedByPartner = "Thiru Owner",
                description = "Fan belt & grease cartridges", dateTimestamp = decBase + 17 * 86_400_000L,
                createdAt = decBase + 17 * 86_400_000L, paidBy = "Business Paid", paidByUid = ownerUid, isSynced = true
            )
        )

        val withdrawals = listOf(
            WithdrawalEntity(
                id = 4001L, workspaceId = ws, partnerId = 1L, partnerName = "Thiru Owner",
                amount = 12000.0, category = "Share", note = "December partner profit draw",
                timestamp = decBase + 10 * 86_400_000L, createdAt = decBase + 10 * 86_400_000L,
                targetPartnerUid = ownerUid, isSynced = true
            ),
            WithdrawalEntity(
                id = 4002L, workspaceId = ws, partnerId = 2L, partnerName = "Murugan Partner",
                amount = 7500.0, category = "Share", note = "Mid-month partner draw",
                timestamp = decBase + 16 * 86_400_000L, createdAt = decBase + 16 * 86_400_000L,
                targetPartnerUid = partnerUid, isSynced = true
            )
        )

        val cashState = CashBalanceState(
            workspaceId = ws,
            enabled = true,
            loaded = true,
            confirmed = true,
            totalAdjustmentPaise = 450000L,
            revision = 2L,
            edits = listOf(
                CashBalanceEdit(
                    id = "adj_02",
                    workspaceId = ws,
                    revision = 2L,
                    beforePaise = 2850000L,
                    deltaPaise = 200000L,
                    afterPaise = 3050000L,
                    reason = "Added petty cash float after fuel rebate",
                    actorUid = ownerUid,
                    actorName = "Thiru Owner",
                    confirmedAt = decBase + 15 * 86_400_000L
                ),
                CashBalanceEdit(
                    id = "adj_01",
                    workspaceId = ws,
                    revision = 1L,
                    beforePaise = 2600000L,
                    deltaPaise = 250000L,
                    afterPaise = 2850000L,
                    reason = "Opening cash drawer reconciliation for Dec 2025",
                    actorUid = ownerUid,
                    actorName = "Thiru Owner",
                    confirmedAt = decBase + 1 * 86_400_000L
                )
            )
        )

        val snapshotInput = ReportingSnapshotInput(
            workspaceId = ws,
            businessName = settings.businessName,
            currency = settings.currency,
            isTamil = false,
            jobs = jobs,
            payments = payments,
            customers = customers,
            expenses = expenses,
            withdrawals = withdrawals,
            partners = partners,
            workspaceMembers = members,
            profitShareAllocations = allocations,
            cashBalanceState = cashState,
            openingBalanceBasis = OpeningBalanceBasis.VerifiedBaseline(openingCash = 25000.0)
        )

        return SyntheticDataset(
            customers = customers,
            jobs = jobs,
            payments = payments,
            expenses = expenses,
            withdrawals = withdrawals,
            cashState = cashState,
            snapshotInput = snapshotInput
        )
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        configureAuthorizedSession()
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalTz)
        PdfGeneratorHelper.testActorUidOverride = null
        ExcelGeneratorHelper.testActorUidOverride = null
    }

    // =========================================================================
    // SCREENSHOT 01: Reports Main Menu (+ Frozen Loan/Settlement Gate Check)
    // =========================================================================
    @Test
    fun capture01_reportsMainMenu_andFrozenFeatureGate() {
        assertFalse(
            "External Loans, Borrow and Partner Settlements must remain frozen",
            FinancialFeatureAvailability.newLoanTransactionsEnabled
        )
        val ds = buildRichSyntheticDataset()
        val totalExp = ds.expenses.sumOf { it.amount }
        val totalPaid = ds.payments.sumOf { it.amount }
        val totalWd = ds.withdrawals.sumOf { it.amount }
        val netBal = totalPaid - ds.expenses.filter { it.paidBy == "Business Paid" }.sumOf { it.amount } - totalWd

        compose.setContent {
            MyApplicationTheme {
                ReportScreen(
                    currentSubPage = ReportSubPage.MENU,
                    onSubPageSelected = {},
                    settings = settings,
                    expenses = ds.expenses,
                    jobs = ds.jobs,
                    customers = ds.customers,
                    withdrawals = ds.withdrawals,
                    partners = partners,
                    tractors = tractors,
                    totalSales = ds.jobs.sumOf { it.totalAmount },
                    totalExpenses = totalExp,
                    netBalance = netBal,
                    availableAmount = netBal,
                    totalWithdrawn = totalWd,
                    onAddExpense = {},
                    onUpdateExpense = {},
                    onDeleteExpense = {},
                    onAddWithdrawal = {},
                    onDeleteWithdrawal = {},
                    isOwner = true,
                    actorName = "Thiru Owner",
                    currentUid = ownerUid,
                    workspaceMembers = members,
                    payments = ds.payments,
                    profitShareAllocations = allocations,
                    currentRole = "Owner",
                    cashBalanceState = ds.cashState
                )
            }
        }
        compose.onNodeWithTag("report_menu_card_monthly_statement").assertExists()
        captureRootPng("01_reports_main_menu.png")
    }

    // =========================================================================
    // SCREENSHOT 02 + 13: Monthly Business Statement + Four-Option Export Dialog
    // =========================================================================
    @Test
    fun capture02_and13_monthlyBusinessStatement_andFourOptionExportDialog() {
        val ds = buildRichSyntheticDataset()
        compose.setContent {
            MyApplicationTheme {
                MonthlyBusinessStatementScreen(
                    snapshotInput = ds.snapshotInput,
                    initialPeriodSpec = ReportPeriodSpec.forMonth(2025, 12)
                )
            }
        }
        compose.onNodeWithTag("btn_export_monthly_statement_pdf")
            .assertIsDisplayed()
            .assertTextContains("PDF / Excel", substring = true)
        captureRootPng("02_monthly_business_statement.png")

        // Tap export button to demonstrate the 4-option PDF + Excel dialog
        compose.onNodeWithTag("btn_export_monthly_statement_pdf").performClick()
        compose.onNodeWithTag("btn_pdf_option_share").assertIsDisplayed()
        compose.onNodeWithTag("btn_pdf_option_download").assertIsDisplayed()
        compose.onNodeWithTag("btn_excel_option_share").assertIsDisplayed()
        compose.onNodeWithTag("btn_excel_option_download").assertIsDisplayed()
        captureDialogOverBackdropPng("13_four_option_export_dialog.png")
    }

    // =========================================================================
    // SCREENSHOT 03: Business Overview
    // =========================================================================
    @Test
    fun capture03_businessOverview() {
        val ds = buildRichSyntheticDataset()
        val totalExp = ds.expenses.sumOf { it.amount }
        val totalPaid = ds.payments.sumOf { it.amount }
        val totalWd = ds.withdrawals.sumOf { it.amount }
        val netBal = totalPaid - ds.expenses.filter { it.paidBy == "Business Paid" }.sumOf { it.amount } - totalWd

        compose.setContent {
            MyApplicationTheme {
                BusinessOverviewScreen(
                    settings = settings,
                    jobs = ds.jobs,
                    expenses = ds.expenses,
                    withdrawals = ds.withdrawals,
                    partners = partners,
                    workspaceMembers = members,
                    customers = ds.customers,
                    payments = ds.payments,
                    totalSales = ds.jobs.sumOf { it.totalAmount },
                    totalExpenses = totalExp,
                    netBalance = netBal,
                    initialScope = FinancialScope(mode = FinancialScopeMode.MONTHLY, year = 2025, month = 12, workspaceId = ws),
                    isOwner = true,
                    currentUid = ownerUid,
                    cashBalanceState = ds.cashState,
                    cashAdjustments = ds.cashState.edits
                )
            }
        }
        compose.onNodeWithTag("btn_export_business_overview_pdf")
            .assertIsDisplayed()
            .assertTextContains("PDF / Excel", substring = true)
        captureRootPng("03_business_overview.png")
    }

    // =========================================================================
    // SCREENSHOT 04 + 05: Customer Credit Dues & Individual Customer Statement
    // =========================================================================
    @Test
    fun capture04_and05_customerCreditDues_andIndividualCustomerStatement() {
        val ds = buildRichSyntheticDataset()
        compose.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.fillMaxSize().background(AppTheme.colors.background)) {
                    CustomerCreditDueTab(
                        settings = settings,
                        customers = ds.customers,
                        jobs = ds.jobs,
                        payments = ds.payments,
                        workspaceMembers = members,
                        partners = partners,
                        isOwner = true,
                        actorName = "Thiru Owner",
                        actorUid = ownerUid
                    )
                }
            }
        }
        compose.onNodeWithTag("btn_bulk_export_dues")
            .assertIsDisplayed()
            .assertTextContains("PDF / Excel", substring = true)
        captureRootPng("04_customer_credit_dues.png")

        // Open Individual Customer Statement for Customer #1 (Selvam Farms) by tapping the customer card
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Selvam Farms"))
        compose.onNodeWithText("Selvam Farms").performClick()
        compose.onNodeWithTag("btn_share_customer_statement_pdf")
            .assertIsDisplayed()
            .assertTextContains("PDF / Excel", substring = true)
        captureRootPng("05_individual_customer_statement.png")
    }

    // =========================================================================
    // SCREENSHOT 06: Collection History
    // =========================================================================
    @Test
    fun capture06_collectionHistory() {
        val ds = buildRichSyntheticDataset()
        compose.setContent {
            MyApplicationTheme {
                Box(modifier = Modifier.fillMaxSize().background(AppTheme.colors.background)) {
                    CollectionHistoryTab(
                        settings = settings,
                        payments = ds.payments,
                        jobs = ds.jobs,
                        workspaceMembers = members,
                        partners = partners,
                        isOwner = true,
                        currentUid = ownerUid,
                        ownerName = "Thiru Owner"
                    )
                }
            }
        }
        compose.onNodeWithTag("btn_export_collection_pdf")
            .assertIsDisplayed()
            .assertTextContains("PDF / Excel", substring = true)
        captureRootPng("06_collection_history.png")
    }

    // =========================================================================
    // SCREENSHOT 07: Expenses (with immediately discoverable PDF / Excel button)
    // =========================================================================
    @Test
    fun capture07_expenses() {
        val ds = buildRichSyntheticDataset()
        compose.setContent {
            MyApplicationTheme {
                ExpensesTab(
                    settings = settings,
                    expenses = ds.expenses,
                    jobs = ds.jobs,
                    tractors = tractors,
                    partners = partners,
                    workspaceMembers = members,
                    isOwner = true,
                    actorName = "Thiru Owner",
                    currentUid = ownerUid,
                    onAddExpense = {},
                    onUpdateExpense = {},
                    onDeleteExpense = {}
                )
            }
        }
        compose.onNodeWithTag("expense_report_list")
            .performScrollToNode(hasTestTag("btn_export_expenses_pdf"))
        compose.onNodeWithTag("btn_export_expenses_pdf")
            .assertIsDisplayed()
            .assertTextContains("PDF / Excel", substring = true)
        captureRootPng("07_expenses.png")
    }

    // =========================================================================
    // SCREENSHOT 08: Partner Withdrawals
    // =========================================================================
    @Test
    fun capture08_partnerWithdrawals() {
        val ds = buildRichSyntheticDataset()
        val totalPaid = ds.payments.sumOf { it.amount }
        val businessExp = ds.expenses.filter { it.paidBy == "Business Paid" }.sumOf { it.amount }
        val totalWd = ds.withdrawals.sumOf { it.amount }
        val available = totalPaid - businessExp - totalWd

        compose.setContent {
            MyApplicationTheme {
                WithdrawalTab(
                    settings = settings,
                    withdrawals = ds.withdrawals,
                    partners = partners,
                    availableAmount = available,
                    totalWithdrawn = totalWd,
                    onAddWithdrawal = {},
                    onDeleteWithdrawal = {},
                    jobs = ds.jobs,
                    payments = ds.payments,
                    expenses = ds.expenses,
                    workspaceMembers = members,
                    isOwner = true,
                    currentUserName = "Thiru Owner",
                    currentUid = ownerUid,
                    profitShareAllocations = allocations,
                    currentRole = "Owner"
                )
            }
        }
        compose.onNodeWithTag("btn_export_withdrawal_pdf")
            .assertIsDisplayed()
            .assertTextContains("PDF / Excel", substring = true)
        captureRootPng("08_partner_withdrawals.png")
    }

    // =========================================================================
    // SCREENSHOT 09: Balance Sheet
    // =========================================================================
    @Test
    fun capture09_balanceSheet() {
        val ds = buildRichSyntheticDataset()
        val totalExp = ds.expenses.sumOf { it.amount }
        val totalPaid = ds.payments.sumOf { it.amount }
        val totalWd = ds.withdrawals.sumOf { it.amount }
        val netBal = totalPaid - ds.expenses.filter { it.paidBy == "Business Paid" }.sumOf { it.amount } - totalWd

        compose.setContent {
            MyApplicationTheme {
                BalanceSheetTab(
                    settings = settings,
                    jobs = ds.jobs,
                    expenses = ds.expenses,
                    withdrawals = ds.withdrawals,
                    partners = partners,
                    workspaceMembers = members,
                    customers = ds.customers,
                    payments = ds.payments,
                    totalSales = ds.jobs.sumOf { it.totalAmount },
                    totalExpenses = totalExp,
                    netBalance = netBal,
                    initialScope = FinancialScope(mode = FinancialScopeMode.MONTHLY, year = 2025, month = 12, workspaceId = ws),
                    cashBalanceState = ds.cashState
                )
            }
        }
        compose.onNodeWithTag("btn_export_balance_pdf")
            .assertIsDisplayed()
            .assertTextContains("PDF / Excel", substring = true)
        captureRootPng("09_balance_sheet.png")
    }

    // =========================================================================
    // SCREENSHOT 10: New and Old Entry History
    // =========================================================================
    @Test
    fun capture10_newAndOldEntryHistory() {
        val ds = buildRichSyntheticDataset()
        val totalExp = ds.expenses.sumOf { it.amount }
        val totalPaid = ds.payments.sumOf { it.amount }
        val totalWd = ds.withdrawals.sumOf { it.amount }
        val netBal = totalPaid - ds.expenses.filter { it.paidBy == "Business Paid" }.sumOf { it.amount } - totalWd

        compose.setContent {
            MyApplicationTheme {
                BusinessOverviewScreen(
                    settings = settings,
                    jobs = ds.jobs,
                    expenses = ds.expenses,
                    withdrawals = ds.withdrawals,
                    partners = partners,
                    workspaceMembers = members,
                    customers = ds.customers,
                    payments = ds.payments,
                    totalSales = ds.jobs.sumOf { it.totalAmount },
                    totalExpenses = totalExp,
                    netBalance = netBal,
                    initialScope = FinancialScope(mode = FinancialScopeMode.OVERALL, workspaceId = ws),
                    isOwner = true,
                    currentUid = ownerUid,
                    cashBalanceState = ds.cashState,
                    cashAdjustments = ds.cashState.edits
                )
            }
        }
        // Scroll BusinessOverviewScreen's main list directly to the New & Old Entry History section
        val mainList = compose.onAllNodes(hasScrollAction()).onFirst()
        mainList.performScrollToNode(hasTestTag("btn_export_entry_history"))
        compose.waitForIdle()
        // Gently bring the Entry History header up into the upper third so work entries appear beneath it
        mainList.performTouchInput {
            val midY = centerY
            swipeUp(startY = midY + 260f, endY = midY - 260f, durationMillis = 300)
        }
        compose.waitForIdle()
        // Re-ensure btn_export_entry_history is displayed if it overshot
        if (compose.onAllNodesWithTag("btn_export_entry_history").fetchSemanticsNodes().isEmpty()) {
            mainList.performScrollToNode(hasTestTag("btn_export_entry_history"))
        }
        compose.onNodeWithTag("btn_export_entry_history")
            .assertIsDisplayed()
            .assertTextContains("PDF / Excel", substring = true)
        captureRootPng("10_new_and_old_entry_history.png")
    }

    // =========================================================================
    // SCREENSHOT 11: Partner Account Statement
    // =========================================================================
    @Test
    fun capture11_partnerAccountStatement() {
        val ds = buildRichSyntheticDataset()
        compose.setContent {
            MyApplicationTheme {
                MonthlyBusinessStatementScreen(
                    snapshotInput = ds.snapshotInput,
                    initialPeriodSpec = ReportPeriodSpec.forMonth(2025, 12)
                )
            }
        }
        compose.onNodeWithTag("statement_partner_$partnerUid").performClick()
        compose.onNodeWithTag("btn_export_monthly_statement_pdf")
            .assertIsDisplayed()
            .assertTextContains("PDF / Excel", substring = true)
        captureRootPng("11_partner_account_statement.png")
    }

    // =========================================================================
    // SCREENSHOT 12: Cash Adjustment History
    // =========================================================================
    @Test
    fun capture12_cashAdjustmentHistory() {
        val ds = buildRichSyntheticDataset()
        compose.setContent {
            MyApplicationTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFFF8FAFC))
                ) {
                    CashBalanceEditor(
                        state = ds.cashState,
                        calculatedBalance = 26000.0,
                        isTamil = false,
                        online = true,
                        canEdit = false,
                        onDismiss = {},
                        onSave = { _, _, _, _, _, _ -> }
                    )
                }
            }
        }
        compose.onNodeWithTag("btn_export_cash_audit_pdf")
            .assertIsDisplayed()
            .assertTextContains("PDF / Excel", substring = true)
        captureDialogOverBackdropPng("12_cash_adjustment_history.png")
    }

    // =========================================================================
    // SAMPLE DOCUMENTS: Complete Monthly Statement PDF + 11-Sheet XLSX +
    // Multi-Page Customer Credit Dues PDF (all 32 customers) +
    // Detailed Collection History PDF & XLSX
    // =========================================================================
    @Test
    fun generate14_allDownloadableSampleDocuments() {
        val ds = buildRichSyntheticDataset()
        val decSpec = ReportPeriodSpec.forMonth(2025, 12)
        val monthlySnapshot = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = ds.snapshotInput,
            periodSpec = decSpec
        )
        val duesSnapshot = ReportingProjectionEngine.projectCustomerDues(
            input = ds.snapshotInput
        )
        val collectionSnapshot = ReportingProjectionEngine.projectCollectionHistory(
            input = ds.snapshotInput
        )
        val jobsById = ds.jobs.associateBy { it.id }

        // 1. Complete Monthly Business Statement PDF
        val monthlyPdfBitmaps = mutableListOf<Bitmap>()
        val monthlyPdf = PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(
            context = context,
            settings = settings,
            snapshot = monthlySnapshot,
            appliedFiltersLabel = "December 2025 · All Partners",
            previewBitmapsOut = monthlyPdfBitmaps
        )
        assertNotNull("Monthly Business Statement PDF must be generated", monthlyPdf)
        assertTrue("Monthly PDF must have >= 1 page", monthlyPdfBitmaps.isNotEmpty())
        val monthlyPdfDest = File(samplesDir(), "Monthly_Business_Statement_Dec_2025.pdf")
        monthlyPdf!!.copyTo(monthlyPdfDest, overwrite = true)

        // 2. Matching 11-sheet Excel workbook
        val monthlyXlsx = ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(
            context = context,
            settings = settings,
            snapshot = monthlySnapshot,
            appliedFiltersLabel = "December 2025 · All Partners"
        )
        assertNotNull("Monthly Business Statement 11-sheet Excel must be generated", monthlyXlsx)
        val monthlyXlsxDest = File(samplesDir(), "Monthly_Business_Statement_Dec_2025_11_Sheets.xlsx")
        monthlyXlsx!!.copyTo(monthlyXlsxDest, overwrite = true)
        ZipFile(monthlyXlsxDest).use { zip ->
            val sheetEntries = zip.entries().toList().filter {
                it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml")
            }
            assertEquals(
                "Monthly Business Statement Excel workbook MUST contain exactly 11 worksheets",
                11,
                sheetEntries.size
            )
        }

        // 3. Multi-page Customer Credit Dues PDF containing EVERY eligible customer (all 32)
        assertEquals("Synthetic dataset must have all 32 eligible due customers", 32, duesSnapshot.liveDueCustomersCount)
        val duesSpec = PdfReportBuilders.buildCustomerCreditDuesSpec(
            customers = ds.customers,
            settings = settings,
            duesSnapshot = duesSnapshot,
            statusFilterLabel = "Pending Dues Only",
            partnerFilterLabel = "All Partners",
            dateFilterLabel = "Overall (All-Time)",
            sortLabel = "Highest Due"
        )
        val allDueTableText = duesSpec.blocks.flatMap { block ->
            if (block is com.example.pdf.PdfSectionBlock.TableSection) {
                block.rows.map { row -> row.cells.joinToString(" ") { it.text } }
            } else emptyList()
        }.joinToString(" | ")
        ds.customers.forEach { customer ->
            assertTrue(
                "Every eligible customer (${customer.name}) must appear in Customer Credit Dues PDF",
                allDueTableText.contains(customer.name)
            )
        }
        val duesPdfBitmaps = mutableListOf<Bitmap>()
        val duesPdf = PdfGeneratorHelper.generateBulkCustomerDuesPdf(
            context = context,
            settings = settings,
            customers = ds.customers,
            duesSnapshot = duesSnapshot,
            statusFilterLabel = "Pending Dues Only",
            partnerFilterLabel = "All Partners",
            dateFilterLabel = "Overall (All-Time)",
            sortLabel = "Highest Due",
            previewBitmapsOut = duesPdfBitmaps
        )
        assertNotNull("Customer Credit Dues multi-page PDF must be generated", duesPdf)
        assertTrue(
            "Customer Credit Dues PDF with 32 customers must span multiple pages (actual=${duesPdfBitmaps.size})",
            duesPdfBitmaps.size >= 2
        )
        val duesPdfDest = File(samplesDir(), "Customer_Credit_Dues_MultiPage_All_32_Customers.pdf")
        duesPdf!!.copyTo(duesPdfDest, overwrite = true)

        // 4. Detailed Collection History PDF and Excel
        val colPdfBitmaps = mutableListOf<Bitmap>()
        val colPdf = PdfGeneratorHelper.generateCollectionHistoryPdf(
            context = context,
            settings = settings,
            payments = ds.payments,
            jobsById = jobsById,
            collectionSnapshot = collectionSnapshot,
            statusFilterLabel = "Active Collections",
            methodFilterLabel = "All Methods",
            dateFilterLabel = "December 2025",
            previewBitmapsOut = colPdfBitmaps
        )
        assertNotNull("Collection History PDF must be generated", colPdf)
        assertTrue("Collection History PDF must have >= 1 page", colPdfBitmaps.isNotEmpty())
        val colPdfDest = File(samplesDir(), "Collection_History_Detailed.pdf")
        colPdf!!.copyTo(colPdfDest, overwrite = true)

        val colXlsx = ExcelGeneratorHelper.generateCollectionHistoryExcel(
            context = context,
            settings = settings,
            payments = ds.payments,
            jobsById = jobsById,
            collectionSnapshot = collectionSnapshot,
            statusFilterLabel = "Active Collections",
            methodFilterLabel = "All Methods",
            dateFilterLabel = "December 2025"
        )
        assertNotNull("Collection History Excel must be generated", colXlsx)
        val colXlsxDest = File(samplesDir(), "Collection_History_Detailed.xlsx")
        colXlsx!!.copyTo(colXlsxDest, overwrite = true)

        // Also save rendered PDF page 1 previews so visual inspection covers both UI and PDF layout
        savePng(monthlyPdfBitmaps.first(), "pdf_preview_monthly_statement_p1.png")
        savePng(duesPdfBitmaps.first(), "pdf_preview_customer_dues_p1.png")
        savePng(duesPdfBitmaps.last(), "pdf_preview_customer_dues_pLast.png")
        savePng(colPdfBitmaps.first(), "pdf_preview_collection_history_p1.png")
    }
}
