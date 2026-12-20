package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthorizationManager
import com.example.data.auth.RoleUtils
import com.example.data.database.AppDatabase
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.CustomerEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.PendingOperationEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.AuthState
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.FirebaseAuthService
import com.example.data.firebase.FirestoreRepository
import com.example.data.firebase.WorkspaceMember
import com.example.data.reporting.OpeningBalanceBasis
import com.example.data.reporting.ReportPeriodMode
import com.example.data.reporting.ReportPeriodSpec
import com.example.data.reporting.ReportTimeZone
import com.example.data.reporting.ReportingProjectionEngine
import com.example.data.reporting.ReportingSnapshotInput
import com.example.data.repository.WorkspaceRepository
import com.example.data.repository.WorkspaceRequestFence
import com.example.excel.ExcelGeneratorHelper
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.util.FinancialFeatureAvailability
import com.example.ui.util.FinancialScope
import com.example.ui.util.FinancialScopeMode
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Final Release Candidate Regression Suite.
 *
 * Verifies:
 * 1. FirebaseAuthService / FirestoreRepository / WorkspaceRepository initialization fix:
 *    - Fails closed when FirebaseApp is absent (no crash, no auth bypass, no mock session).
 *    - Preserves pre-existing local Room v24 data & pending sync queue without wiping anything.
 *    - Resolves live FirebaseAuth / FirebaseFirestore normally when FirebaseApp IS configured.
 * 2. WorkspaceRequestFence.Ticket @ConsistentCopyVisibility fix:
 *    - Preserves strict workspace selection fencing, identity checks, and superseding semantics.
 * 3. All 11 PDF and all 11 Excel (.xlsx) report types are wired in the actual Android UI,
 *    including the newly wired New & Old Entry History export in BusinessOverviewScreen,
 *    with strict role & workspace authorization enforcement.
 * 4. Frozen loan/settlement feature availability remains disabled and production release
 *    build configuration (applicationId, version 1.0.19 / 20, Room v24, signing gate) is intact.
 */
@RunWith(RobolectricTestRunner::class)
class FinalReleaseCandidateRegressionTest {

    private lateinit var context: Context
    private val workspaceId = "ws_rc_verify_01"
    private val ownerUid = "uid_rc_owner_01"
    private val partnerUid = "uid_rc_partner_01"
    private val operatorUid = "uid_rc_operator_01"
    private val removedUid = "uid_rc_removed_01"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        clearFirebaseApps()
        PdfGeneratorHelper.testActorUidOverride = null
        ExcelGeneratorHelper.testActorUidOverride = null
    }

    @After
    fun tearDown() {
        clearFirebaseApps()
        PdfGeneratorHelper.testActorUidOverride = null
        ExcelGeneratorHelper.testActorUidOverride = null
    }

    private fun clearFirebaseApps() {
        FirebaseApp.getApps(context).toList().forEach { app ->
            runCatching { app.delete() }
        }
    }

    private fun configureSession(actorUid: String, role: String = "OWNER", status: String = "ACTIVE") {
        PdfGeneratorHelper.testActorUidOverride = actorUid
        ExcelGeneratorHelper.testActorUidOverride = actorUid
        val prefs = context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE)
        val membersJson = """[
            {"uid":"$ownerUid","workspaceId":"$workspaceId","role":"OWNER","status":"ACTIVE"},
            {"uid":"$partnerUid","workspaceId":"$workspaceId","role":"PARTNER","status":"ACTIVE"},
            {"uid":"$operatorUid","workspaceId":"$workspaceId","role":"OPERATOR","status":"ACTIVE"},
            {"uid":"$removedUid","workspaceId":"$workspaceId","role":"PARTNER","status":"REMOVED"}
        ]""".trimIndent()
        prefs.edit()
            .putString("uid", actorUid)
            .putString("workspaceId", workspaceId)
            .putString("members", membersJson)
            .putString("role", role)
            .putString("status", status)
            .commit()
    }

    // =========================================================================
    // 1. Firebase Initialization Fix — Fail-Closed & Local Data Preservation
    // =========================================================================
    @Test
    fun verify01_firebaseInitFix_uninitializedApp_failsClosedWithoutAuthBypassOrDataLoss() = runBlocking {
        assertTrue("Test precondition: no FirebaseApp initialized", FirebaseApp.getApps(context).isEmpty())

        // Pre-populate Room v24 local data & pending offline operation before touching Firebase services
        val db = AppDatabase.getInstance(context)
        val seededCustomer = CustomerEntity(
            id = 91001L,
            workspaceId = workspaceId,
            name = "Muthu Vel",
            phone = "9876500111",
            location = "Madurai",
            totalBilled = 6000.0,
            totalPaid = 2000.0,
            balanceDue = 4000.0,
            updatedAt = 1775039400000L,
            isSynced = true
        )
        val seededJob = JobEntryEntity(
            id = 92001L,
            workspaceId = workspaceId,
            customerId = 91001L,
            customerName = "Muthu Vel",
            customerPhone = "9876500111",
            customerLocation = "Madurai",
            tractorLabel = "Swaraj 744",
            workType = "Rotavator",
            operatorName = "Ramesh",
            addedByPartner = "Selvam",
            startTimeMillis = 1775039400000L,
            endTimeMillis = 1775046600000L,
            durationMinutes = 120L,
            createdAt = 1775039400000L,
            totalAmount = 6000.0,
            amountReceived = 2000.0,
            pendingAmount = 4000.0,
            isHistorical = false,
            entryForUid = ownerUid,
            createdByUid = ownerUid,
            financialAttributionUid = ownerUid,
            isSynced = true
        )
        val seededPendingOp = PendingOperationEntity(
            operationId = "op_rc_preserve_001",
            workspaceId = workspaceId,
            actorUid = ownerUid,
            entityType = "JOB",
            entityId = 92001L,
            mutationType = "UPSERT",
            sequence = 1L,
            actionTime = 1775039400000L,
            payloadJson = """{"id":92001,"totalAmount":6000.0}""",
            state = "PENDING",
            attempts = 0,
            failureReason = ""
        )
        db.customerDao().insertCustomer(seededCustomer)
        db.jobEntryDao().insertJob(seededJob)
        db.pendingOperationDao().insert(seededPendingOp)

        // Instantiate FirebaseAuthService, FirestoreRepository, and WorkspaceRepository with no FirebaseApp
        val authService = FirebaseAuthService(context)
        assertNull("currentUid must be null when FirebaseApp is absent (never bypass auth)", authService.currentUid)
        assertEquals("AuthState must remain Idle (never Authenticated)", AuthState.Idle, authService.authState.value)

        // startAuthStateListener must safely no-op without throwing or authenticating
        authService.startAuthStateListener()
        assertNull(authService.currentUid)
        assertEquals(AuthState.Idle, authService.authState.value)

        // Google Sign-In must fail closed cleanly rather than throwing or faking authentication
        val signInResult = authService.signInWithGoogle(context, webClientId = null)
        assertTrue("signInWithGoogle must return Result.failure when Firebase is uninitialized", signInResult.isFailure)
        assertNull("currentUid must remain null after failed sign-in", authService.currentUid)

        // FirestoreRepository & WorkspaceRepository must instantiate cleanly and fail closed on identity
        val firestoreRepo = FirestoreRepository(context)
        val workspaceRepo = WorkspaceRepository(context, db, firestoreRepo)
        assertNull("getEffectiveActorUid must return null when FirebaseAuth is uninitialized", workspaceRepo.getEffectiveActorUid())
        assertNull("getActiveUid must return null when FirebaseAuth is uninitialized", workspaceRepo.getActiveUid())

        // Verify zero local data loss — all seeded Room v24 records and pending sync queue remain 100% intact
        val customersAfter = db.customerDao().getCustomersForWorkspace(workspaceId).first()
        val jobsAfter = db.jobEntryDao().getJobsForWorkspace(workspaceId).first()
        val pendingAfter = db.pendingOperationDao().outstandingOperations(workspaceId)
        assertTrue("Customer record must survive uninitialized Firebase boot", customersAfter.any { it.id == 91001L && it.balanceDue == 4000.0 })
        assertTrue("Job record must survive uninitialized Firebase boot", jobsAfter.any { it.id == 92001L && it.totalAmount == 6000.0 })
        assertTrue("Pending sync operation must survive uninitialized Firebase boot", pendingAfter.any { it.operationId == "op_rc_preserve_001" && it.state == "PENDING" })
    }

    @Test
    fun verify02_firebaseInitFix_configuredProductionOptions_initializesAuthAndFirestoreNormally() {
        val options = FirebaseOptions.Builder()
            .setProjectId("trac-aidhunt")
            .setApplicationId("1:123456789000:android:abcdef1234567890")
            .setApiKey("AIzaSyTestOnlyPlaceholderKeyForUnitInitCheck")
            .build()
        // A named invitation/replica app can exist before the default app. Repositories
        // must stay bound to the default Auth session, independently of registry order.
        FirebaseApp.initializeApp(context, options, "secondary-replica")
        val initializedApp = FirebaseApp.initializeApp(context, options)
        assertNotNull("FirebaseApp should initialize when valid options are present", initializedApp)
        assertEquals("trac-aidhunt", initializedApp.options.projectId)

        val authService = FirebaseAuthService(context)
        val authField = FirebaseAuthService::class.java.getDeclaredField("auth\$delegate")
        authField.isAccessible = true
        val lazyAuth = authField.get(authService) as Lazy<*>
        assertNotNull("FirebaseAuth must resolve when FirebaseApp is initialized (production auth active)", lazyAuth.value)
        assertEquals(initializedApp, (lazyAuth.value as com.google.firebase.auth.FirebaseAuth).app)

        // Still fails closed until a real user signs in
        assertNull("Authenticated user must still be null before sign-in", authService.currentUid)

        val firestoreRepo = FirestoreRepository(context)
        val dbField = FirestoreRepository::class.java.getDeclaredField("db\$delegate")
        dbField.isAccessible = true
        val lazyDb = dbField.get(firestoreRepo) as Lazy<*>
        assertNotNull("FirebaseFirestore must resolve when FirebaseApp is initialized (production sync active)", lazyDb.value)
        assertEquals(initializedApp, (lazyDb.value as com.google.firebase.firestore.FirebaseFirestore).app)
    }

    // =========================================================================
    // 2. WorkspaceRequestFence.Ticket @ConsistentCopyVisibility Verification
    // =========================================================================
    @Test
    fun verify03_workspaceRequestFenceTicket_preservesFencingAndConsistentVisibility() {
        var uid: String? = ownerUid
        val fence = WorkspaceRequestFence { uid }

        val firstTicket = fence.begin(ownerUid)
        fence.check(firstTicket)

        // Superseding selection must reject stale ticket
        val secondTicket = fence.begin(ownerUid)
        assertThrows(CancellationException::class.java) { fence.check(firstTicket) }
        fence.check(secondTicket)

        // Identity switch must reject active ticket
        uid = partnerUid
        assertThrows(CancellationException::class.java) { fence.check(secondTicket) }

        // Unauthenticated or mismatched identity cannot start workspace request
        uid = null
        assertThrows(SecurityException::class.java) { fence.begin(ownerUid) }

        // Verify @ConsistentCopyVisibility is declared on WorkspaceRequestFence.Ticket source
        val sourceFile = findRepoFile("app/src/main/java/com/example/data/repository/WorkspaceRequestFence.kt")
        val content = sourceFile.readText()
        assertTrue(
            "WorkspaceRequestFence.Ticket must retain @ConsistentCopyVisibility",
            content.contains("@ConsistentCopyVisibility") &&
                content.contains("data class Ticket internal constructor")
        )
    }

    // =========================================================================
    // 3. All 11 PDF & All 11 Excel Reports Wired in UI + Entry History Role Gate
    // =========================================================================
    @Test
    fun verify04_all11PdfAndAll11ExcelGenerators_areWiredInActiveAndroidUi() {
        val uiRoot = findRepoFile("app/src/main/java/com/example/ui")
        val allUiSource = uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }

        val requiredPdfGenerators = listOf(
            "generateBusinessOverviewPdf(",
            "generateMonthlyBusinessStatementPdf(",
            "generateBulkCustomerDuesPdf(",
            "generateCustomerStatementPdf(",
            "generateCollectionHistoryPdf(",
            "generateExpensesReportPdf(",
            "generateWithdrawalReportPdf(",
            "generateBalanceSheetPdf(",
            "generateEntryHistoryPdf(",
            "generatePartnerAccountStatementPdf(",
            "generateCashAdjustmentAuditPdf("
        )
        val requiredExcelGenerators = listOf(
            "generateBusinessOverviewExcel(",
            "generateMonthlyBusinessStatementExcel(",
            "generateBulkCustomerDuesExcel(",
            "generateCustomerStatementExcel(",
            "generateCollectionHistoryExcel(",
            "generateExpensesReportExcel(",
            "generateWithdrawalReportExcel(",
            "generateBalanceSheetExcel(",
            "generateEntryHistoryExcel(",
            "generatePartnerAccountStatementExcel(",
            "generateCashAdjustmentAuditExcel("
        )

        requiredPdfGenerators.forEach { method ->
            assertTrue("Missing UI wiring for PDF report generator: $method", allUiSource.contains(method))
        }
        requiredExcelGenerators.forEach { method ->
            assertTrue("Missing UI wiring for Excel report generator: $method", allUiSource.contains(method))
        }
    }

    @Test
    fun verify05_entryHistory11thReport_roleAndWorkspaceAuthorizationEnforcedForPdfAndExcel() {
        val settings = AppSettingsEntity(
            workspaceId = workspaceId,
            businessName = "AIDHUNT Tractor Services",
            ownerName = "Selvam",
            currency = "₹",
            language = "EN"
        )
        val jobs = listOf(
            JobEntryEntity(
                id = 101L,
                workspaceId = workspaceId,
                customerId = 1L,
                customerName = "Karthik",
                customerPhone = "9876543210",
                customerLocation = "Thanjavur",
                tractorLabel = "Swaraj 744",
                workType = "Cultivator",
                operatorName = "Ramesh",
                addedByPartner = "Selvam",
                startTimeMillis = 1775039400000L,
                endTimeMillis = 1775046600000L,
                durationMinutes = 120L,
                createdAt = 1775039400000L,
                totalAmount = 3200.0,
                amountReceived = 3200.0,
                pendingAmount = 0.0,
                isHistorical = false,
                entryForUid = ownerUid,
                createdByUid = ownerUid,
                financialAttributionUid = ownerUid,
                isSynced = true
            ),
            JobEntryEntity(
                id = 102L,
                workspaceId = workspaceId,
                customerId = 2L,
                customerName = "Senthil",
                customerPhone = "9876543211",
                customerLocation = "Trichy",
                tractorLabel = "Mahindra 575",
                workType = "Rotavator",
                operatorName = "Kumar",
                addedByPartner = "Arjun",
                startTimeMillis = 1774002600000L,
                endTimeMillis = 1774013400000L,
                durationMinutes = 180L,
                createdAt = 1775039500000L,
                totalAmount = 4500.0,
                amountReceived = 1500.0,
                pendingAmount = 3000.0,
                isHistorical = true,
                entryForUid = partnerUid,
                createdByUid = ownerUid,
                financialAttributionUid = partnerUid,
                isSynced = true
            )
        )

        // OWNER allowed for both PDF and Excel
        configureSession(ownerUid, role = "OWNER", status = "ACTIVE")
        val ownerPdf = PdfGeneratorHelper.generateEntryHistoryPdf(context, settings, jobs)
        val ownerXlsx = ExcelGeneratorHelper.generateEntryHistoryExcel(context, settings, jobs)
        assertNotNull("OWNER must be able to export New & Old Entry History PDF", ownerPdf)
        assertNotNull("OWNER must be able to export New & Old Entry History Excel", ownerXlsx)
        assertTrue(ownerPdf!!.length() > 0L)
        assertTrue(ownerXlsx!!.length() > 0L)

        // PARTNER allowed for both PDF and Excel
        configureSession(partnerUid, role = "PARTNER", status = "ACTIVE")
        val partnerPdf = PdfGeneratorHelper.generateEntryHistoryPdf(context, settings, jobs)
        val partnerXlsx = ExcelGeneratorHelper.generateEntryHistoryExcel(context, settings, jobs)
        assertNotNull("PARTNER must be able to export New & Old Entry History PDF", partnerPdf)
        assertNotNull("PARTNER must be able to export New & Old Entry History Excel", partnerXlsx)

        // OPERATOR denied for both PDF and Excel
        configureSession(operatorUid, role = "OPERATOR", status = "ACTIVE")
        assertNull("OPERATOR must be blocked from Entry History PDF export", PdfGeneratorHelper.generateEntryHistoryPdf(context, settings, jobs))
        assertNull("OPERATOR must be blocked from Entry History Excel export", ExcelGeneratorHelper.generateEntryHistoryExcel(context, settings, jobs))

        // REMOVED member denied for both PDF and Excel
        configureSession(removedUid, role = "PARTNER", status = "REMOVED")
        assertNull("REMOVED member must be blocked from Entry History PDF export", PdfGeneratorHelper.generateEntryHistoryPdf(context, settings, jobs))
        assertNull("REMOVED member must be blocked from Entry History Excel export", ExcelGeneratorHelper.generateEntryHistoryExcel(context, settings, jobs))

        // Cross-workspace record denied even for OWNER
        configureSession(ownerUid, role = "OWNER", status = "ACTIVE")
        val foreignJobs = jobs + jobs.first().copy(id = 999L, workspaceId = "ws_foreign_other")
        assertNull("Cross-workspace jobs must be rejected in PDF export", PdfGeneratorHelper.generateEntryHistoryPdf(context, settings, foreignJobs))
        assertNull("Cross-workspace jobs must be rejected in Excel export", ExcelGeneratorHelper.generateEntryHistoryExcel(context, settings, foreignJobs))
    }

    // =========================================================================
    // 4. Frozen Loan/Settlement & Release Configuration Integrity
    // =========================================================================
    @Test
    fun verify06_frozenLoanSettlementFeatures_andAuthorizationAndReleaseBuildConfigIntact() {
        // Loan & settlement new transactions remain frozen
        assertFalse(
            "Frozen loan/settlement transactions must remain disabled",
            FinancialFeatureAvailability.newLoanTransactionsEnabled
        )

        // AuthorizationManager continues to protect financial reports & old entries from operators
        assertFalse(AuthorizationManager.canAccessPage(AuthorizationManager.PAGE_REPORT, isOwner = false, lockedPages = emptySet(), role = RoleUtils.ROLE_OPERATOR))
        assertFalse(AuthorizationManager.canAccessPage(AuthorizationManager.PAGE_MONTHLY_BUSINESS_STATEMENT, isOwner = false, lockedPages = emptySet(), role = RoleUtils.ROLE_OPERATOR))
        assertFalse(AuthorizationManager.canCreateOldEntry(isOwner = false, role = RoleUtils.ROLE_OPERATOR))
        assertTrue(AuthorizationManager.canAccessPage(AuthorizationManager.PAGE_REPORT, isOwner = true, lockedPages = emptySet(), role = RoleUtils.ROLE_OWNER))
        assertTrue(AuthorizationManager.canAccessPage(AuthorizationManager.PAGE_REPORT, isOwner = false, lockedPages = emptySet(), role = RoleUtils.ROLE_PARTNER))
        assertTrue(AuthorizationManager.canCreateOldEntry(isOwner = true, role = RoleUtils.ROLE_OWNER))
        assertTrue(AuthorizationManager.canCreateOldEntry(isOwner = false, role = RoleUtils.ROLE_PARTNER))

        // Verify original release configuration & signing gate remain unmodified
        val gradleText = findRepoFile("app/build.gradle.kts").readText()
        assertTrue(gradleText.contains("applicationId = \"com.aistudio.aidhunttrac.cedlir\""))
        assertTrue(gradleText.contains("versionCode = 20"))
        assertTrue(gradleText.contains("versionName = \"1.0.19\""))
        assertTrue(gradleText.contains("buildConfigField(\"boolean\", \"SHARED_PARTNER_JOB_DELETION\", \"true\")"))
        assertTrue(gradleText.contains("validateReleaseCredentials"))
        assertTrue(gradleText.contains("no fallback is permitted"))
    }

    @Test
    fun verify07_generateRepresentativeSamplePdfAndExcelReports() {
        configureSession(ownerUid, role = "OWNER", status = "ACTIVE")
        val settings = AppSettingsEntity(
            workspaceId = workspaceId,
            businessName = "AIDHUNT Trac Demo Farm Services",
            ownerName = "Thiru Selvam",
            businessPhone = "9000000001",
            businessAddress = "Salem, Tamil Nadu",
            currency = "₹",
            language = "EN"
        )
        val members = listOf(
            WorkspaceMember(workspaceId = workspaceId, uid = ownerUid, displayName = "Thiru Selvam", role = "OWNER", status = "ACTIVE"),
            WorkspaceMember(workspaceId = workspaceId, uid = partnerUid, displayName = "Partner Arjun", role = "PARTNER", status = "ACTIVE")
        )
        val partners = listOf(
            PartnerEntity(id = 1L, workspaceId = workspaceId, name = "Thiru Selvam", phone = "9000000001", role = "Owner", firebaseUid = ownerUid),
            PartnerEntity(id = 2L, workspaceId = workspaceId, name = "Partner Arjun", phone = "9000000002", role = "Partner", firebaseUid = partnerUid)
        )
        val tNov10 = ReportTimeZone.istDayStart(2026, 11, 10) + 10L * 3600_000L
        val tNov12 = ReportTimeZone.istDayStart(2026, 11, 12) + 14L * 3600_000L
        val tOct15 = ReportTimeZone.istDayStart(2026, 10, 15) + 9L * 3600_000L
        val customers = listOf(
            CustomerEntity(id = 1L, workspaceId = workspaceId, name = "Senthil Gounder", phone = "9842700001", location = "Attur", totalBilled = 7500.0, totalPaid = 4500.0, balanceDue = 3000.0, updatedAt = tNov10),
            CustomerEntity(id = 2L, workspaceId = workspaceId, name = "Meenakshi Farms", phone = "9842700002", location = "Rasipuram", totalBilled = 4000.0, totalPaid = 4000.0, balanceDue = 0.0, updatedAt = tNov12)
        )
        val jobs = listOf(
            JobEntryEntity(
                id = 201L, workspaceId = workspaceId, customerId = 1L, customerName = "Senthil Gounder",
                customerPhone = "9842700001", customerLocation = "Attur", tractorLabel = "Swaraj 744",
                workType = "Cultivator", operatorName = "Ramesh", addedByPartner = "Thiru Selvam",
                startTimeMillis = tNov10, endTimeMillis = tNov10 + 5L * 3600_000L, durationMinutes = 300L,
                createdAt = tNov10, hourlyRate = 1500.0, totalAmount = 7500.0, amountReceived = 4500.0,
                pendingAmount = 3000.0, isHistorical = false, entryForUid = ownerUid,
                createdByUid = ownerUid, financialAttributionUid = ownerUid, isSynced = true
            ),
            JobEntryEntity(
                id = 202L, workspaceId = workspaceId, customerId = 2L, customerName = "Meenakshi Farms",
                customerPhone = "9842700002", customerLocation = "Rasipuram", tractorLabel = "Mahindra 575",
                workType = "Rotavator", operatorName = "Kumar", addedByPartner = "Partner Arjun",
                startTimeMillis = tOct15, endTimeMillis = tOct15 + 3L * 3600_000L, durationMinutes = 180L,
                createdAt = tNov12, hourlyRate = 1333.33, totalAmount = 4000.0, amountReceived = 4000.0,
                pendingAmount = 0.0, isHistorical = true, entryForUid = partnerUid,
                createdByUid = ownerUid, financialAttributionUid = partnerUid, isSynced = true
            )
        )
        val payments = listOf(
            PaymentEntity(
                id = 301L, workspaceId = workspaceId, jobEntryId = 201L, customerId = 1L,
                customerName = "Senthil Gounder", tractorLabel = "Swaraj 744", amount = 4500.0,
                paymentMethod = "Cash", collectedByUid = ownerUid, collectedByName = "Thiru Selvam",
                collectedAt = tNov10 + 3600_000L, status = "ACTIVE", isSynced = true
            ),
            PaymentEntity(
                id = 302L, workspaceId = workspaceId, jobEntryId = 202L, customerId = 2L,
                customerName = "Meenakshi Farms", tractorLabel = "Mahindra 575", amount = 4000.0,
                paymentMethod = "UPI", collectedByUid = partnerUid, collectedByName = "Partner Arjun",
                collectedAt = tNov12, status = "ACTIVE", isSynced = true
            )
        )
        val expenses = listOf(
            ExpenseEntity(
                id = 401L, workspaceId = workspaceId, expenseType = "Diesel", amount = 1500.0,
                paidBy = "Business Paid", addedByPartner = "Thiru Selvam", paidByUid = ownerUid,
                tractorLabel = "Swaraj 744", operatorName = "Ramesh", description = "Diesel fill",
                dateTimestamp = tNov10 + 7200_000L, isSynced = true
            ),
            ExpenseEntity(
                id = 402L, workspaceId = workspaceId, expenseType = "Maintenance", amount = 900.0,
                paidBy = "I Paid", addedByPartner = "Partner Arjun", paidByUid = partnerUid,
                tractorLabel = "Mahindra 575", operatorName = "Kumar", description = "Filter service",
                dateTimestamp = tNov12 + 3600_000L, isSynced = true
            )
        )
        val withdrawals = listOf(
            WithdrawalEntity(
                id = 501L, workspaceId = workspaceId, partnerName = "Thiru Selvam",
                targetPartnerUid = ownerUid, category = "Share", amount = 1000.0,
                note = "Monthly share withdrawal", timestamp = tNov12 + 7200_000L, isSynced = true
            )
        )
        val cashState = CashBalanceState(
            workspaceId = workspaceId, enabled = true, loaded = true, confirmed = true,
            totalAdjustmentPaise = 25000L, revision = 1L,
            edits = listOf(
                CashBalanceEdit(
                    id = "edit_rc_1", workspaceId = workspaceId, revision = 1L,
                    beforePaise = 100000L, deltaPaise = 25000L, afterPaise = 125000L,
                    reason = "Opening petty cash reconciliation",
                    actorUid = ownerUid, actorName = "Thiru Selvam", confirmedAt = tNov10
                )
            )
        )
        val snapshotInput = ReportingSnapshotInput(
            workspaceId = workspaceId, businessName = settings.businessName, currency = settings.currency,
            isTamil = false, jobs = jobs, payments = payments, customers = customers, expenses = expenses,
            withdrawals = withdrawals, partners = partners, workspaceMembers = members,
            cashBalanceState = cashState, openingBalanceBasis = OpeningBalanceBasis.Unknown
        )
        val monthSpec = ReportPeriodSpec.forMonth(2026, 11)
        val monthlySnapshot = ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = snapshotInput, periodSpec = monthSpec
        )
        val overviewSnapshot = ReportingProjectionEngine.projectBusinessOverview(
            input = snapshotInput, scope = FinancialScope(mode = FinancialScopeMode.OVERALL, workspaceId = workspaceId)
        )

        val generated = linkedMapOf(
            "Sample_Monthly_Business_Statement.pdf" to PdfGeneratorHelper.generateMonthlyBusinessStatementPdf(context, settings, monthlySnapshot),
            "Sample_Monthly_Business_Statement.xlsx" to ExcelGeneratorHelper.generateMonthlyBusinessStatementExcel(context, settings, monthlySnapshot),
            "Sample_Business_Overview.pdf" to PdfGeneratorHelper.generateBusinessOverviewPdf(context, settings, overviewSnapshot),
            "Sample_Business_Overview.xlsx" to ExcelGeneratorHelper.generateBusinessOverviewExcel(context, settings, overviewSnapshot),
            "Sample_Entry_History.pdf" to PdfGeneratorHelper.generateEntryHistoryPdf(context, settings, jobs),
            "Sample_Entry_History.xlsx" to ExcelGeneratorHelper.generateEntryHistoryExcel(context, settings, jobs)
        )
        generated.forEach { (name, file) ->
            assertNotNull("Sample artifact $name must be generated", file)
            assertTrue("Sample artifact $name must be non-empty", file!!.length() > 0L)
        }

        val exportDirProp = System.getProperty("rcSampleOutputDir")
        if (!exportDirProp.isNullOrBlank()) {
            val outDir = File(exportDirProp).apply { mkdirs() }
            generated.forEach { (name, src) ->
                src!!.copyTo(File(outDir, name), overwrite = true)
            }
        }
    }

    private fun findRepoFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("../$relativePath"),
            File("../../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate repository file '$relativePath' from cwd=${File(".").absolutePath}")
    }
}
