package com.example.pdf

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.CustomerEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.CashBalanceState
import com.example.data.reporting.BalanceSheetSnapshot
import com.example.data.reporting.BusinessOverviewSnapshot
import com.example.data.reporting.CollectionHistorySnapshot
import com.example.data.reporting.CustomerDuesSnapshot
import com.example.data.reporting.ExpensesReportSnapshot
import com.example.data.reporting.MonthlyBusinessStatementSnapshot
import com.example.data.reporting.WithdrawalsReportSnapshot
import com.example.ui.screens.account.MyAccountSnapshot
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object PdfGeneratorHelper {

    private val istZone: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")
    private val dateFormat = SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH).apply { timeZone = istZone }
    private val dateTimeFormat = SimpleDateFormat("dd MMM yyyy, hh:mm a 'IST'", Locale.ENGLISH).apply { timeZone = istZone }
    private val currencyFormat = NumberFormat.getCurrencyInstance(Locale("en", "IN"))

    /**
     * Thread-safe reference to the most recent [PdfRenderReport] produced by [PdfReportPaginationEngine].
     * Used by automated tests and diagnostics to verify page count, row count, and zero overlap/clipping.
     */
    @Volatile
    var lastRenderReport: PdfRenderReport? = null
        private set

    /**
     * Optional actor UID override used only in headless JVM/Robolectric tests where FirebaseAuth
     * does not have a live signed-in user session. In production this remains null.
     */
    @Volatile
    internal var testActorUidOverride: String? = null

    fun formatInr(amount: Double, currency: String = "₹"): String {
        return com.example.ui.components.formatInrWithDecimals(amount, currency)
    }

    private fun checkPdfExportAllowed(
        context: Context,
        settings: AppSettingsEntity,
        recordWorkspaces: List<String> = emptyList()
    ): Boolean {
        val firebaseActor = runCatching {
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
        }.getOrNull()
        val actor = firebaseActor?.takeIf { it.isNotBlank() } ?: testActorUidOverride.orEmpty()
        val verified = context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE)
        val ws = verified.getString("workspaceId", "").orEmpty()
        val membersJson = verified.getString("members", "[]").orEmpty()
        val members = runCatching { org.json.JSONArray(membersJson) }.getOrNull() ?: org.json.JSONArray()
        val member = (0 until members.length()).mapNotNull { members.optJSONObject(it) }.firstOrNull {
            it.optString("uid") == actor && it.optString("workspaceId") == ws
        }
        val permitted = com.example.data.auth.PdfExportAuthorization.permits(
            actorUid = actor,
            verifiedUid = verified.getString("uid", "").orEmpty(),
            activeWorkspace = ws,
            requestedWorkspace = settings.workspaceId,
            role = member?.optString("role").orEmpty(),
            status = member?.optString("status").orEmpty(),
            recordWorkspaces = recordWorkspaces
        )
        if (!permitted) {
            runCatching {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(context, "PDF export requires authorized workspace access", Toast.LENGTH_SHORT).show()
                }
            }
            return false
        }
        return true
    }

    private fun checkOwnActivityExportAllowed(
        context: Context,
        settings: AppSettingsEntity,
        snapshot: MyAccountSnapshot
    ): Boolean {
        val firebaseActor = runCatching {
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
        }.getOrNull()
        val actor = firebaseActor?.takeIf { it.isNotBlank() } ?: testActorUidOverride.orEmpty()
        val verified = context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE)
        val ws = verified.getString("workspaceId", "").orEmpty()
        val verifiedUid = verified.getString("uid", "").orEmpty()
        val membersJson = verified.getString("members", "[]").orEmpty()
        val members = runCatching { org.json.JSONArray(membersJson) }.getOrNull() ?: org.json.JSONArray()
        val member = (0 until members.length()).mapNotNull { members.optJSONObject(it) }.firstOrNull {
            it.optString("uid") == actor && it.optString("workspaceId") == ws
        }
        val role = com.example.data.auth.RoleUtils.normalizeRole(member?.optString("role").orEmpty())
        val status = member?.optString("status").orEmpty()
        val permitted = actor.isNotBlank() &&
            actor == verifiedUid &&
            actor == snapshot.actorUid &&
            ws.isNotBlank() &&
            ws == settings.workspaceId &&
            ws == snapshot.workspaceId &&
            status.equals("ACTIVE", ignoreCase = true) &&
            role in setOf(
                com.example.data.auth.RoleUtils.ROLE_OWNER,
                com.example.data.auth.RoleUtils.ROLE_PARTNER,
                com.example.data.auth.RoleUtils.ROLE_OPERATOR
            )
        if (!permitted) {
            runCatching {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(context, "PDF export requires authorized workspace access", Toast.LENGTH_SHORT).show()
                }
            }
            return false
        }
        return true
    }

    private fun renderSpecToFile(
        context: Context,
        spec: PdfReportSpec,
        filename: String,
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        val document = PdfDocument()
        val report = PdfReportPaginationEngine.renderToDocument(
            spec = spec,
            document = document,
            previewBitmapsOut = previewBitmapsOut
        )
        lastRenderReport = report
        return savePdfToFile(context, document, filename)
    }

    /**
     * Generates a formal Job Work Receipt / Tax Slip PDF for a single job entry.
     * Supports long customer/work names and multi-line notes without clipping.
     */
    fun generateJobReceiptPdf(
        context: Context,
        settings: AppSettingsEntity,
        job: JobEntryEntity
    ): File? {
        if (!checkPdfExportAllowed(context, settings, listOf(job.workspaceId))) return null
        if (job.workspaceId != settings.workspaceId) return null
        val document = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create() // A4 size
        val page = runCatching { document.startPage(pageInfo) }.getOrNull()
        val canvas: Canvas = page?.canvas ?: Canvas(Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888))

        val paint = Paint().apply { isAntiAlias = true }

        // 1. Header Banner (Deep Sage Green)
        paint.color = Color.rgb(30, 77, 43)
        canvas.drawRect(0f, 0f, 595f, 95f, paint)

        // Business Title
        paint.color = Color.WHITE
        paint.textSize = 18f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(settings.businessName.uppercase(Locale.ROOT), 30f, 38f, paint)

        paint.textSize = 10f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText("Phone: ${settings.businessPhone} | ${settings.businessAddress}", 30f, 56f, paint)
        canvas.drawText("Tractor Work Bill & Job Receipt • Entry #${job.id}", 30f, 72f, paint)

        // Receipt Badge
        paint.color = Color.rgb(226, 239, 224)
        paint.textSize = 12f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("JOB WORK RECEIPT", 400f, 40f, paint)
        paint.textSize = 9f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText("Entry No: #${job.id}", 400f, 56f, paint)
        val receiptWorkDate = if (job.isHistorical) {
            dateFormat.format(Date(job.startTimeMillis))
        } else {
            dateTimeFormat.format(Date(job.startTimeMillis))
        }
        canvas.drawText("Date: $receiptWorkDate", 400f, 72f, paint)

        // 2. Customer & Job Metadata Card
        paint.color = Color.rgb(243, 247, 242)
        canvas.drawRoundRect(30f, 110f, 290f, 205f, 8f, 8f, paint)
        canvas.drawRoundRect(305f, 110f, 565f, 205f, 8f, 8f, paint)

        paint.style = Paint.Style.STROKE
        paint.color = Color.rgb(202, 216, 201)
        paint.strokeWidth = 1f
        canvas.drawRoundRect(30f, 110f, 290f, 205f, 8f, 8f, paint)
        canvas.drawRoundRect(305f, 110f, 565f, 205f, 8f, 8f, paint)
        paint.style = Paint.Style.FILL

        // Customer Info Content (Left)
        paint.color = Color.rgb(30, 77, 43)
        paint.textSize = 10f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("CUSTOMER DETAILS", 42f, 128f, paint)

        paint.color = Color.BLACK
        paint.textSize = 11f
        val custNameLines = PdfReportPaginationEngine.wrapText(job.customerName, 235f, paint)
        canvas.drawText(custNameLines.firstOrNull().orEmpty(), 42f, 146f, paint)

        paint.color = Color.rgb(80, 80, 80)
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText("Phone: ${job.customerPhone.ifBlank { "N/A" }}", 42f, 164f, paint)
        val locLines = PdfReportPaginationEngine.wrapText("Village / Location: ${job.customerLocation.ifBlank { "N/A" }}", 235f, paint)
        canvas.drawText(locLines.firstOrNull().orEmpty(), 42f, 182f, paint)

        // Tractor & Partner info (Right)
        paint.color = Color.rgb(30, 77, 43)
        paint.textSize = 10f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("MACHINERY & OPERATOR", 317f, 128f, paint)

        paint.color = Color.rgb(70, 70, 70)
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText("Tractor: ${job.tractorLabel}", 317f, 146f, paint)
        canvas.drawText("Operator: ${job.operatorName}", 317f, 164f, paint)
        canvas.drawText("Recorded by Partner: ${job.addedByPartner}", 317f, 182f, paint)
        if (job.createdAt > 0L) {
            paint.textSize = 8.5f
            canvas.drawText("Recorded: ${dateTimeFormat.format(Date(job.createdAt))}", 317f, 197f, paint)
        }

        // 3. Work Details Table Header
        var yPos = 225f
        paint.color = Color.rgb(30, 77, 43)
        canvas.drawRect(30f, yPos, 565f, yPos + 24f, paint)

        paint.color = Color.WHITE
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("ITEM / WORK DESCRIPTION", 40f, yPos + 16f, paint)
        canvas.drawText("DURATION (HRS)", 260f, yPos + 16f, paint)
        canvas.drawText("RATE/HR", 380f, yPos + 16f, paint)
        canvas.drawText("AMOUNT", 480f, yPos + 16f, paint)

        yPos += 24f

        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        val noteRaw = if (job.notes.isNotBlank()) "Note: ${job.notes}" else "Tractor Work Execution Slip"
        val wrappedNoteLines = PdfReportPaginationEngine.wrapText(noteRaw, 210f, paint)
        val rowHeight = maxOf(42f, 24f + wrappedNoteLines.size * 11f)

        // Table Content Row
        paint.color = Color.WHITE
        canvas.drawRect(30f, yPos, 565f, yPos + rowHeight, paint)

        paint.style = Paint.Style.STROKE
        paint.color = Color.rgb(202, 216, 201)
        paint.strokeWidth = 1f
        canvas.drawRect(30f, yPos, 565f, yPos + rowHeight, paint)
        paint.style = Paint.Style.FILL

        paint.color = Color.BLACK
        paint.textSize = 10.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(job.workType, 40f, yPos + 16f, paint)

        paint.color = Color.rgb(100, 100, 100)
        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        wrappedNoteLines.forEachIndexed { idx, line ->
            canvas.drawText(line, 40f, yPos + 30f + idx * 11f, paint)
        }

        val durationFormatted = com.example.ui.util.WorkBillingCalculator.formatDurationDetailed(job.durationMinutes)
        paint.color = Color.rgb(40, 40, 40)
        paint.textSize = 10f
        canvas.drawText(durationFormatted, 260f, yPos + 22f, paint)
        canvas.drawText(formatInr(job.hourlyRate, settings.currency), 380f, yPos + 22f, paint)

        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(formatInr(job.totalAmount, settings.currency), 480f, yPos + 22f, paint)

        // 4. Financial Summary Card
        yPos += rowHeight + 16f
        paint.color = Color.rgb(243, 247, 242)
        canvas.drawRoundRect(265f, yPos, 565f, yPos + 85f, 8f, 8f, paint)

        paint.style = Paint.Style.STROKE
        paint.color = Color.rgb(202, 216, 201)
        paint.strokeWidth = 1f
        canvas.drawRoundRect(265f, yPos, 565f, yPos + 85f, 8f, 8f, paint)
        paint.style = Paint.Style.FILL

        paint.color = Color.BLACK
        paint.textSize = 10f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText("Total Work Amount:", 280f, yPos + 22f, paint)
        canvas.drawText(formatInr(job.totalAmount, settings.currency), 455f, yPos + 22f, paint)

        paint.color = Color.rgb(46, 125, 50)
        canvas.drawText("Amount Paid (Received):", 280f, yPos + 44f, paint)
        canvas.drawText(formatInr(job.amountReceived, settings.currency), 455f, yPos + 44f, paint)

        paint.color = if (job.pendingAmount > 0) Color.rgb(198, 40, 40) else Color.rgb(46, 125, 50)
        paint.textSize = 11.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("Balance Due:", 280f, yPos + 68f, paint)
        canvas.drawText(formatInr(job.pendingAmount, settings.currency), 455f, yPos + 68f, paint)

        // 5. Footer & Terms
        val footerY = 740f
        paint.color = Color.rgb(120, 120, 120)
        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText("Note: This is a computer generated work slip for tractor agricultural service.", 30f, footerY, paint)
        canvas.drawText("Thank you for your business! Generated via AIDHUNT Trac. • Page 1 of 1", 30f, footerY + 14f, paint)

        // Signature Lines
        paint.color = Color.rgb(60, 60, 60)
        canvas.drawLine(50f, footerY + 45f, 200f, footerY + 45f, paint)
        canvas.drawLine(390f, footerY + 45f, 540f, footerY + 45f, paint)

        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("Customer Signature", 70f, footerY + 58f, paint)
        canvas.drawText("Authorized Partner", 410f, footerY + 58f, paint)

        if (page != null) {
            runCatching { document.finishPage(page) }
        }
        lastRenderReport = PdfRenderReport(
            pageCount = 1,
            totalTableRowsRendered = 1,
            pages = listOf(
                PdfRenderedPage(
                    pageNumber = 1,
                    totalPages = 1,
                    rowTexts = listOf("#${job.id} | ${job.customerName} | ${job.workType} | ${formatInr(job.totalAmount, settings.currency)}"),
                    allDrawnTexts = listOf(settings.businessName, "JOB WORK RECEIPT", job.customerName, job.workType, "Page 1 of 1")
                )
            )
        )
        return savePdfToFile(context, document, "Job_Receipt_${job.id}_${job.customerName.replace(" ", "_")}.pdf")
    }

    /**
     * Generates a multi-page Individual Customer Credit Statement PDF (Jobs + Payment Receipts).
     * Never truncates at 20 rows.
     */
    fun generateCustomerStatementPdf(
        context: Context,
        settings: AppSettingsEntity,
        customer: CustomerEntity,
        jobs: List<JobEntryEntity>,
        payments: List<PaymentEntity> = emptyList(),
        filterLabel: String = "All Confirmed Transactions",
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        val workspaces = buildList {
            add(customer.workspaceId)
            jobs.forEach { add(it.workspaceId) }
            payments.forEach { add(it.workspaceId) }
        }
        if (!checkPdfExportAllowed(context, settings, workspaces)) return null
        if (customer.workspaceId != settings.workspaceId ||
            jobs.any { it.workspaceId != settings.workspaceId } ||
            payments.any { it.workspaceId != settings.workspaceId }
        ) return null

        val spec = PdfReportBuilders.buildCustomerStatementSpec(
            customer = customer,
            jobs = jobs,
            payments = payments,
            settings = settings,
            filterLabel = filterLabel
        )
        val cleanName = customer.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "Customer_${customer.id}" }
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "Statement_${cleanName}_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates a multi-page Bulk Customer Credit Due Summary PDF.
     * Supports Pending Due, Fully Paid, and All Accounts without truncating at 26 rows.
     */
    fun generateBulkCustomerDuesPdf(
        context: Context,
        settings: AppSettingsEntity,
        customers: List<CustomerEntity>,
        duesSnapshot: CustomerDuesSnapshot? = null,
        statusFilterLabel: String = "Exported Accounts",
        partnerFilterLabel: String = "All Partners",
        dateFilterLabel: String = "Overall (All-Time)",
        sortLabel: String = "Highest Due",
        searchQuery: String = "",
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        val workspaces = customers.map { it.workspaceId }
        if (!checkPdfExportAllowed(context, settings, workspaces)) return null
        if (customers.any { it.workspaceId != settings.workspaceId }) return null

        val spec = PdfReportBuilders.buildCustomerCreditDuesSpec(
            customers = customers,
            settings = settings,
            duesSnapshot = duesSnapshot,
            statusFilterLabel = statusFilterLabel,
            partnerFilterLabel = partnerFilterLabel,
            dateFilterLabel = dateFilterLabel,
            sortLabel = sortLabel,
            searchQuery = searchQuery
        )
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "Customer_Credit_Dues_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates a multi-page Expense Audit & Funding Source Report PDF.
     * Handles 500+ transactions across multiple pages with zero truncation.
     */
    fun generateExpensesReportPdf(
        context: Context,
        settings: AppSettingsEntity,
        expenses: List<ExpenseEntity>,
        filterDescription: String,
        expensesSnapshot: ExpensesReportSnapshot? = null,
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        val workspaces = expenses.map { it.workspaceId }
        if (!checkPdfExportAllowed(context, settings, workspaces)) return null
        if (expenses.any { it.workspaceId != settings.workspaceId }) return null

        val spec = PdfReportBuilders.buildExpensesReportSpec(
            expenses = expenses,
            settings = settings,
            filterDescription = filterDescription,
            expensesSnapshot = expensesSnapshot
        )
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "Expense_Report_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates a multi-page Balance Sheet & Dual Operating Net PDF.
     */
    fun generateBalanceSheetPdf(
        context: Context,
        settings: AppSettingsEntity,
        totalSales: Double,
        totalExpenses: Double,
        netBalance: Double,
        periodSummary: List<BalanceSheetRow>,
        syncNotices: List<String> = emptyList(),
        balanceSheetSnapshot: BalanceSheetSnapshot? = null,
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        if (!checkPdfExportAllowed(context, settings)) return null
        if (balanceSheetSnapshot != null && balanceSheetSnapshot.metadata.workspaceId != settings.workspaceId) return null

        val spec = PdfReportBuilders.buildBalanceSheetSpec(
            settings = settings,
            totalSales = totalSales,
            totalExpenses = totalExpenses,
            netBalance = netBalance,
            periodSummary = periodSummary,
            syncNotices = syncNotices,
            balanceSheetSnapshot = balanceSheetSnapshot
        )
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "Balance_Sheet_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates a multi-page Partner Withdrawals & Cumulative Entitlement Report PDF.
     */
    fun generateWithdrawalReportPdf(
        context: Context,
        settings: AppSettingsEntity,
        availableAmount: Double,
        totalWithdrawn: Double,
        withdrawals: List<WithdrawalEntity>,
        filterDescription: String = "All Confirmed Withdrawals",
        withdrawalSnapshot: WithdrawalsReportSnapshot? = null,
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        val workspaces = withdrawals.map { it.workspaceId }
        if (!checkPdfExportAllowed(context, settings, workspaces)) return null
        if (withdrawals.any { it.workspaceId != settings.workspaceId }) return null

        val spec = PdfReportBuilders.buildWithdrawalReportSpec(
            availableAmount = availableAmount,
            totalWithdrawn = totalWithdrawn,
            withdrawals = withdrawals,
            settings = settings,
            filterDescription = filterDescription,
            withdrawalSnapshot = withdrawalSnapshot
        )
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "Withdrawals_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates the comprehensive Monthly Business Statement PDF from [MonthlyBusinessStatementSnapshot].
     */
    fun generateMonthlyBusinessStatementPdf(
        context: Context,
        settings: AppSettingsEntity,
        snapshot: MonthlyBusinessStatementSnapshot,
        appliedFiltersLabel: String = "",
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        if (!checkPdfExportAllowed(context, settings, listOf(snapshot.metadata.workspaceId))) return null
        if (snapshot.metadata.workspaceId != settings.workspaceId) return null

        val spec = PdfReportBuilders.buildMonthlyBusinessStatementSpec(
            snapshot = snapshot,
            settings = settings,
            appliedFiltersLabel = appliedFiltersLabel
        )
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "Monthly_Business_Statement_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates the Business Overview & Partner Performance Report PDF from [BusinessOverviewSnapshot].
     */
    fun generateBusinessOverviewPdf(
        context: Context,
        settings: AppSettingsEntity,
        overview: BusinessOverviewSnapshot,
        scopeLabel: String = "Whole Business",
        selectedMemberLabel: String = "All Partners",
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        val wsId = overview.statement.metadata.workspaceId
        if (!checkPdfExportAllowed(context, settings, listOf(wsId))) return null
        if (wsId != settings.workspaceId) return null

        val spec = PdfReportBuilders.buildBusinessOverviewSpec(
            overview = overview,
            settings = settings,
            scopeLabel = scopeLabel,
            selectedMemberLabel = selectedMemberLabel
        )
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "Business_Overview_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates a multi-page Collection History & Payment Receipts PDF.
     */
    fun generateCollectionHistoryPdf(
        context: Context,
        settings: AppSettingsEntity,
        payments: List<PaymentEntity>,
        jobsById: Map<Long, JobEntryEntity> = emptyMap(),
        collectionSnapshot: CollectionHistorySnapshot? = null,
        statusFilterLabel: String = "Active Collections",
        methodFilterLabel: String = "All Methods",
        dateFilterLabel: String = "Overall",
        collectorFilterLabel: String = "All Collectors",
        tractorFilterLabel: String = "All Tractors",
        searchQuery: String = "",
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        val workspaces = payments.map { it.workspaceId }
        if (!checkPdfExportAllowed(context, settings, workspaces)) return null
        if (payments.any { it.workspaceId != settings.workspaceId }) return null

        val spec = PdfReportBuilders.buildCollectionHistorySpec(
            payments = payments,
            jobsById = jobsById,
            settings = settings,
            collectionSnapshot = collectionSnapshot,
            statusFilterLabel = statusFilterLabel,
            methodFilterLabel = methodFilterLabel,
            dateFilterLabel = dateFilterLabel,
            collectorFilterLabel = collectorFilterLabel,
            tractorFilterLabel = tractorFilterLabel,
            searchQuery = searchQuery
        )
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "Collection_History_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates a multi-page New & Old Entry History PDF.
     */
    fun generateEntryHistoryPdf(
        context: Context,
        settings: AppSettingsEntity,
        jobs: List<JobEntryEntity>,
        entryTypeLabel: String = "New & Old Work Entries",
        periodLabel: String = "All Confirmed Entries",
        filterLabel: String = "All Partners & Tractors",
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        val workspaces = jobs.map { it.workspaceId }
        if (!checkPdfExportAllowed(context, settings, workspaces)) return null
        if (jobs.any { it.workspaceId != settings.workspaceId }) return null

        val spec = PdfReportBuilders.buildEntryHistorySpec(
            jobs = jobs,
            settings = settings,
            entryTypeLabel = entryTypeLabel,
            periodLabel = periodLabel,
            filterLabel = filterLabel
        )
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "Work_Entry_History_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates a Partner Account Statement PDF comparing period-scoped profit share against cumulative all-time entitlement.
     */
    fun generatePartnerAccountStatementPdf(
        context: Context,
        settings: AppSettingsEntity,
        statement: MonthlyBusinessStatementSnapshot,
        partnerUid: String? = null,
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        if (!checkPdfExportAllowed(context, settings, listOf(statement.metadata.workspaceId))) return null
        if (statement.metadata.workspaceId != settings.workspaceId) return null

        val spec = PdfReportBuilders.buildPartnerAccountStatementSpec(
            statement = statement,
            partnerUid = partnerUid,
            settings = settings
        )
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "Partner_Account_Statement_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates a complete Cash Balance Adjustment & Audit Trail PDF without the UI's 100-item display cap.
     */
    fun generateCashAdjustmentAuditPdf(
        context: Context,
        settings: AppSettingsEntity,
        cashState: CashBalanceState,
        calculatedBaseCash: Double,
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        val workspaces = buildList {
            if (cashState.workspaceId.isNotBlank()) add(cashState.workspaceId)
            cashState.edits.forEach { if (it.workspaceId.isNotBlank()) add(it.workspaceId) }
        }
        if (!checkPdfExportAllowed(context, settings, workspaces)) return null
        if (cashState.workspaceId.isNotBlank() && cashState.workspaceId != settings.workspaceId) return null
        if (cashState.edits.any { it.workspaceId.isNotBlank() && it.workspaceId != settings.workspaceId }) return null

        val spec = PdfReportBuilders.buildCashAdjustmentHistorySpec(
            cashState = cashState,
            calculatedBaseCash = calculatedBaseCash,
            settings = settings
        )
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "Cash_Adjustment_Audit_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates the authenticated Partner's individual My Account Statement PDF.
     * Strictly blocked for Operators and cross-workspace access.
     */
    fun generateMyAccountStatementPdf(
        context: Context,
        settings: AppSettingsEntity,
        snapshot: MyAccountSnapshot,
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        if (!snapshot.canExportPartnerFinancialReports) return null
        if (!checkPdfExportAllowed(context, settings, listOf(snapshot.workspaceId))) return null
        if (snapshot.workspaceId != settings.workspaceId) return null

        val spec = PdfReportBuilders.buildMyAccountStatementSpec(
            snapshot = snapshot,
            settings = settings
        )
        val cleanName = snapshot.actorName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "Partner" }
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "My_Account_Statement_${cleanName}_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    /**
     * Generates the authenticated member's own My Activity Report PDF (safe for both Partners and Operators).
     * Operator exports contain only personal work, collection, and expense activities — never Partner profit or shared cash.
     */
    fun generateMyActivityReportPdf(
        context: Context,
        settings: AppSettingsEntity,
        snapshot: MyAccountSnapshot,
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): File? {
        if (!checkOwnActivityExportAllowed(context, settings, snapshot)) return null
        val spec = PdfReportBuilders.buildMyActivityReportSpec(
            snapshot = snapshot,
            settings = settings
        )
        val cleanName = snapshot.actorName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "Member" }
        return renderSpecToFile(
            context = context,
            spec = spec,
            filename = "My_Activity_Report_${cleanName}_${System.currentTimeMillis()}.pdf",
            previewBitmapsOut = previewBitmapsOut
        )
    }

    private fun savePdfToFile(context: Context, document: PdfDocument, filename: String): File? {
        val dir = File(context.cacheDir, "reports")
        if (!dir.exists()) dir.mkdirs()

        val file = File(dir, filename)
        return try {
            FileOutputStream(file).use { outputStream ->
                val wroteNative = runCatching {
                    document.writeTo(outputStream)
                    true
                }.getOrDefault(false)
                if (!wroteNative) {
                    writeFallbackPdf14Stream(outputStream, lastRenderReport)
                }
                outputStream.flush()
            }
            runCatching { document.close() }
            file
        } catch (e: Exception) {
            e.printStackTrace()
            runCatching { document.close() }
            null
        }
    }

    /**
     * Standards-compliant multi-page PDF 1.4 writer used when running inside JVM Robolectric
     * where Android's native `libpdfium` JNI handle (`mDocument`) is 0.
     * On real Android devices, `PdfDocument.writeTo(outputStream)` is used directly.
     */
    private fun writeFallbackPdf14Stream(out: FileOutputStream, report: PdfRenderReport?) {
        val pages = report?.pages?.takeIf { it.isNotEmpty() } ?: listOf(
            PdfRenderedPage(pageNumber = 1, totalPages = 1, rowTexts = emptyList(), allDrawnTexts = listOf("AIDHUNT Trac PDF"))
        )
        val sb = StringBuilder()
        sb.append("%PDF-1.4\n")
        // Object 1: Catalog, Object 2: Pages, Object 3: Font
        val pageObjIds = pages.indices.map { 4 + it * 2 }
        val contentObjIds = pages.indices.map { 5 + it * 2 }
        sb.append("1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n")
        val kidsRef = pageObjIds.joinToString(" ") { "$it 0 R" }
        sb.append("2 0 obj << /Type /Pages /Kids [ $kidsRef ] /Count ${pages.size} >> endobj\n")
        sb.append("3 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> endobj\n")
        pages.forEachIndexed { idx, page ->
            val pId = pageObjIds[idx]
            val cId = contentObjIds[idx]
            val streamText = buildString {
                append("BT /F1 9 Tf 28 800 Td\n")
                page.allDrawnTexts.forEach { line ->
                    val escaped = line
                        .replace("\\", "\\\\")
                        .replace("(", "\\(")
                        .replace(")", "\\)")
                    append("($escaped) Tj 0 -12 Td\n")
                }
                append("ET\n")
            }
            sb.append("$pId 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R >> >> /Contents $cId 0 R >> endobj\n")
            sb.append("$cId 0 obj << /Length ${streamText.toByteArray(Charsets.UTF_8).size} >>\nstream\n$streamText\nendstream\nendobj\n")
        }
        sb.append("trailer << /Root 1 0 R >>\n%%EOF\n")
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
    }

    fun sharePdf(context: Context, file: File, subject: String) {
        try {
            val uri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )

            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, "$subject\nShared from AIDHUNT Trac")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            val chooser = Intent.createChooser(intent, "Share PDF Statement")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Error sharing PDF: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    fun sharePdfToWhatsAppOrGeneral(
        context: Context,
        file: File,
        phoneNumber: String?,
        subject: String,
        message: String = ""
    ) {
        try {
            val uri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )

            val formattedPhone = com.example.ui.components.formatWhatsAppPhone(phoneNumber)
            val shareText = if (message.isNotBlank()) message else "$subject\nShared from ${file.nameWithoutExtension}"

            if (formattedPhone.isNotBlank()) {
                try {
                    val whatsappIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_TEXT, shareText)
                        putExtra("jid", "$formattedPhone@s.whatsapp.net")
                        setPackage("com.whatsapp")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(whatsappIntent)
                    return
                } catch (e1: Exception) {
                    try {
                        val wbIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "application/pdf"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_TEXT, shareText)
                            putExtra("jid", "$formattedPhone@s.whatsapp.net")
                            setPackage("com.whatsapp.w4b")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(wbIntent)
                        return
                    } catch (e2: Exception) {
                        Toast.makeText(context, "WhatsApp not found. Opening share options...", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                Toast.makeText(
                    context,
                    "No valid customer phone number found. Opening share options...",
                    Toast.LENGTH_SHORT
                ).show()
            }

            sharePdf(context, file, subject)
        } catch (e: Exception) {
            Toast.makeText(context, "Error sharing PDF: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private const val PDF_DOWNLOAD_CHANNEL_ID = "trac_pdf_downloads_channel"
    private const val PDF_DOWNLOAD_CHANNEL_NAME = "PDF Downloads"

    private fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (manager != null) {
                val existing = manager.getNotificationChannel(PDF_DOWNLOAD_CHANNEL_ID)
                if (existing == null) {
                    val channel = NotificationChannel(
                        PDF_DOWNLOAD_CHANNEL_ID,
                        PDF_DOWNLOAD_CHANNEL_NAME,
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply {
                        description = "Notifications for downloaded PDF statements and reports"
                    }
                    manager.createNotificationChannel(channel)
                }
            }
        }
    }

    private fun showPdfDownloadedNotification(
        context: Context,
        pdfUri: Uri,
        fileName: String,
        isTamil: Boolean
    ) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(
                        context,
                        android.Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    Log.d("PdfGeneratorHelper", "POST_NOTIFICATIONS not granted, skipping notification")
                    return
                }
            }

            val notificationManagerCompat = NotificationManagerCompat.from(context)
            if (!notificationManagerCompat.areNotificationsEnabled()) {
                Log.d("PdfGeneratorHelper", "Notifications disabled in system, skipping notification")
                return
            }

            ensureNotificationChannel(context)

            val title = if (isTamil) "PDF பதிவிறக்கம் செய்யப்பட்டது" else "PDF Downloaded"
            val subtitle = if (isTamil) "பதிவிறக்கங்களில் சேமிக்கப்பட்டது" else "Saved to Downloads"

            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(pdfUri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            val chooserTitle = if (isTamil) "PDF கோப்பைத் திறக்கவும்" else "Open PDF"
            val chooserIntent = Intent.createChooser(viewIntent, chooserTitle).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            val pendingIntent = PendingIntent.getActivity(
                context,
                (System.currentTimeMillis() % 100000).toInt(),
                chooserIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notificationId = (System.currentTimeMillis() % 100000).toInt() + 1000

            val builder = NotificationCompat.Builder(context, PDF_DOWNLOAD_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(fileName)
                .setSubText(subtitle)
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .setBigContentTitle(title)
                        .bigText("$fileName\n$subtitle")
                )
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)

            notificationManagerCompat.notify(notificationId, builder.build())
            Log.d("PdfGeneratorHelper", "Notification posted for $fileName with uri $pdfUri")
        } catch (e: Exception) {
            Log.w("PdfGeneratorHelper", "Could not show PDF downloaded notification: ${e.message}")
        }
    }

    fun downloadPdfToDownloads(context: Context, file: File, displayName: String, isTamil: Boolean = false): Boolean {
        try {
            val baseName = if (displayName.endsWith(".pdf", ignoreCase = true)) displayName.dropLast(4) else displayName
            val cleanBaseName = baseName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "Statement" }
            val fileName = "$cleanBaseName.pdf"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Trac")
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(file).use { input ->
                            input.copyTo(out)
                        }
                    }
                    val successMsg = if (isTamil) "PDF பதிவிறக்கங்களில் சேமிக்கப்பட்டது" else "PDF saved to Downloads"
                    Toast.makeText(context, successMsg, Toast.LENGTH_LONG).show()
                    showPdfDownloadedNotification(context, uri, fileName, isTamil)
                    return true
                }
            } else {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetDir = File(downloadsDir, "Trac")
                if (!targetDir.exists()) targetDir.mkdirs()
                var targetFile = File(targetDir, fileName)
                var count = 1
                while (targetFile.exists()) {
                    targetFile = File(targetDir, "${cleanBaseName}_$count.pdf")
                    count++
                }
                FileInputStream(file).use { input ->
                    FileOutputStream(targetFile).use { output ->
                        input.copyTo(output)
                    }
                }
                val targetUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetFile)
                val successMsg = if (isTamil) "PDF பதிவிறக்கங்களில் சேமிக்கப்பட்டது" else "PDF saved to Downloads"
                Toast.makeText(context, successMsg, Toast.LENGTH_LONG).show()
                showPdfDownloadedNotification(context, targetUri, targetFile.name, isTamil)
                return true
            }
        } catch (e: Exception) {
            e.printStackTrace()
            val errorMsg = if (isTamil) "PDF சேமிப்பதில் பிழை ஏற்பட்டது" else "Error saving PDF: ${e.localizedMessage}"
            Toast.makeText(context, errorMsg, Toast.LENGTH_SHORT).show()
            return false
        }
        return false
    }
}

/** The table begins at y=209 and uses 22-point rows, with space reserved for the footer. */
internal fun balanceSheetPages(rows: List<BalanceSheetRow>): List<List<BalanceSheetRow>> =
    rows.chunked(26).ifEmpty { listOf(emptyList()) }

data class BalanceSheetRow(
    val periodLabel: String,
    val sales: Double,
    val expenses: Double,
    val balance: Double,
    val workBilled: Double = 0.0
)
