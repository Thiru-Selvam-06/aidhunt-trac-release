package com.example.excel

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import com.example.data.auth.PdfExportAuthorization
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
import com.example.pdf.BalanceSheetRow
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.screens.account.MyAccountSnapshot
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Authorization-enforced Excel (.xlsx) report generator and Android Share/Download helper
 * for all 11 active AIDHUNT Trac report types.
 */
object ExcelGeneratorHelper {

    @Volatile
    var lastWriteReport: ExcelWriteReport? = null
        private set

    @Volatile
    internal var testActorUidOverride: String? = null

    private const val STALE_TEMP_FILE_MAX_AGE_MS = 24L * 60L * 60L * 1000L // 24 hours

    private fun checkExcelExportAllowed(
        context: Context,
        settings: AppSettingsEntity,
        recordWorkspaces: List<String> = emptyList()
    ): Boolean {
        val firebaseActor = runCatching {
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
        }.getOrNull()
        val actor = firebaseActor?.takeIf { it.isNotBlank() }
            ?: testActorUidOverride?.takeIf { it.isNotBlank() }
            ?: PdfGeneratorHelper.testActorUidOverride.orEmpty()

        val verified = context.getSharedPreferences("verified_workspace_session", Context.MODE_PRIVATE)
        val ws = verified.getString("workspaceId", "").orEmpty()
        val membersJson = verified.getString("members", "[]").orEmpty()
        val members = runCatching { org.json.JSONArray(membersJson) }.getOrNull() ?: org.json.JSONArray()
        val member = (0 until members.length()).mapNotNull { members.optJSONObject(it) }.firstOrNull {
            it.optString("uid") == actor && it.optString("workspaceId") == ws
        }
        val permitted = PdfExportAuthorization.permits(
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
                    Toast.makeText(context, "Excel export requires authorized workspace access", Toast.LENGTH_SHORT).show()
                }
            }
            return false
        }
        return true
    }

    private fun checkOwnActivityExcelAllowed(
        context: Context,
        settings: AppSettingsEntity,
        snapshot: MyAccountSnapshot
    ): Boolean {
        val firebaseActor = runCatching {
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
        }.getOrNull()
        val actor = firebaseActor?.takeIf { it.isNotBlank() }
            ?: testActorUidOverride?.takeIf { it.isNotBlank() }
            ?: PdfGeneratorHelper.testActorUidOverride.orEmpty()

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
                    Toast.makeText(context, "Excel export requires authorized workspace access", Toast.LENGTH_SHORT).show()
                }
            }
            return false
        }
        return true
    }

    private fun cleanupStaleTempExcelFiles(reportsDir: File) {
        runCatching {
            val cutoff = System.currentTimeMillis() - STALE_TEMP_FILE_MAX_AGE_MS
            reportsDir.listFiles { f -> f.isFile && f.name.endsWith(".xlsx", ignoreCase = true) }
                ?.forEach { file ->
                    if (file.lastModified() in 1 until cutoff) {
                        file.delete()
                    }
                }
        }
    }

    private fun writeSpecToCacheFile(
        context: Context,
        spec: ExcelWorkbookSpec,
        filename: String
    ): File? {
        val dir = File(context.cacheDir, "reports")
        if (!dir.exists()) dir.mkdirs()
        cleanupStaleTempExcelFiles(dir)

        val safeFilename = if (filename.endsWith(".xlsx", ignoreCase = true)) filename else "$filename.xlsx"
        val file = File(dir, safeFilename)
        return try {
            val report = ExcelWorkbookEngine.writeWorkbookToFile(spec, file)
            lastWriteReport = report
            file
        } catch (e: Exception) {
            Log.e("ExcelGeneratorHelper", "Failed to write Excel workbook: ${e.message}", e)
            null
        }
    }

    /**
     * Executes an Excel generation block on [Dispatchers.IO] so large 500+ row workbooks
     * never block the main UI thread.
     */
    suspend fun generateOnIo(block: () -> File?): File? = withContext(Dispatchers.IO) {
        block()
    }

    // =========================================================================
    // 1. MONTHLY BUSINESS STATEMENT (.xlsx — 11 Worksheets)
    // =========================================================================
    fun generateMonthlyBusinessStatementExcel(
        context: Context,
        settings: AppSettingsEntity,
        snapshot: MonthlyBusinessStatementSnapshot,
        appliedFiltersLabel: String = ""
    ): File? {
        if (!checkExcelExportAllowed(context, settings, listOf(snapshot.metadata.workspaceId))) return null
        if (snapshot.metadata.workspaceId != settings.workspaceId) return null

        val spec = ExcelReportBuilders.buildMonthlyBusinessStatementWorkbook(
            snapshot = snapshot,
            settings = settings,
            appliedFiltersLabel = appliedFiltersLabel
        )
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "Monthly_Business_Statement_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 2. BUSINESS OVERVIEW (.xlsx)
    // =========================================================================
    fun generateBusinessOverviewExcel(
        context: Context,
        settings: AppSettingsEntity,
        overview: BusinessOverviewSnapshot,
        scopeLabel: String = "Whole Business",
        selectedMemberLabel: String = "All Partners"
    ): File? {
        val wsId = overview.statement.metadata.workspaceId
        if (!checkExcelExportAllowed(context, settings, listOf(wsId))) return null
        if (wsId != settings.workspaceId) return null

        val spec = ExcelReportBuilders.buildBusinessOverviewWorkbook(
            overview = overview,
            settings = settings,
            scopeLabel = scopeLabel,
            selectedMemberLabel = selectedMemberLabel
        )
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "Business_Overview_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 3. BULK CUSTOMER CREDIT DUES (.xlsx)
    // =========================================================================
    fun generateBulkCustomerDuesExcel(
        context: Context,
        settings: AppSettingsEntity,
        customers: List<CustomerEntity>,
        duesSnapshot: CustomerDuesSnapshot? = null,
        statusFilterLabel: String = "Exported Accounts",
        partnerFilterLabel: String = "All Partners",
        dateFilterLabel: String = "Overall (All-Time)",
        sortLabel: String = "Highest Due",
        searchQuery: String = ""
    ): File? {
        val workspaces = customers.map { it.workspaceId }
        if (!checkExcelExportAllowed(context, settings, workspaces)) return null
        if (customers.any { it.workspaceId != settings.workspaceId }) return null

        val spec = ExcelReportBuilders.buildCustomerCreditDuesWorkbook(
            customers = customers,
            settings = settings,
            duesSnapshot = duesSnapshot,
            statusFilterLabel = statusFilterLabel,
            partnerFilterLabel = partnerFilterLabel,
            dateFilterLabel = dateFilterLabel,
            sortLabel = sortLabel,
            searchQuery = searchQuery
        )
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "Customer_Credit_Dues_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 4. INDIVIDUAL CUSTOMER STATEMENT (.xlsx)
    // =========================================================================
    fun generateCustomerStatementExcel(
        context: Context,
        settings: AppSettingsEntity,
        customer: CustomerEntity,
        jobs: List<JobEntryEntity>,
        payments: List<PaymentEntity> = emptyList(),
        filterLabel: String = "All Confirmed Transactions"
    ): File? {
        val workspaces = buildList {
            add(customer.workspaceId)
            jobs.forEach { add(it.workspaceId) }
            payments.forEach { add(it.workspaceId) }
        }
        if (!checkExcelExportAllowed(context, settings, workspaces)) return null
        if (customer.workspaceId != settings.workspaceId ||
            jobs.any { it.workspaceId != settings.workspaceId } ||
            payments.any { it.workspaceId != settings.workspaceId }
        ) return null

        val spec = ExcelReportBuilders.buildCustomerStatementWorkbook(
            customer = customer,
            jobs = jobs,
            payments = payments,
            settings = settings,
            filterLabel = filterLabel
        )
        val cleanName = customer.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "Customer_${customer.id}" }
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "Statement_${cleanName}_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 5. COLLECTION HISTORY (.xlsx)
    // =========================================================================
    fun generateCollectionHistoryExcel(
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
        searchQuery: String = ""
    ): File? {
        val workspaces = payments.map { it.workspaceId }
        if (!checkExcelExportAllowed(context, settings, workspaces)) return null
        if (payments.any { it.workspaceId != settings.workspaceId }) return null

        val spec = ExcelReportBuilders.buildCollectionHistoryWorkbook(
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
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "Collection_History_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 6. EXPENSES REPORT (.xlsx)
    // =========================================================================
    fun generateExpensesReportExcel(
        context: Context,
        settings: AppSettingsEntity,
        expenses: List<ExpenseEntity>,
        filterDescription: String,
        expensesSnapshot: ExpensesReportSnapshot? = null
    ): File? {
        val workspaces = expenses.map { it.workspaceId }
        if (!checkExcelExportAllowed(context, settings, workspaces)) return null
        if (expenses.any { it.workspaceId != settings.workspaceId }) return null

        val spec = ExcelReportBuilders.buildExpensesReportWorkbook(
            expenses = expenses,
            settings = settings,
            filterDescription = filterDescription,
            expensesSnapshot = expensesSnapshot
        )
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "Expense_Report_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 7. PARTNER WITHDRAWALS REPORT (.xlsx)
    // =========================================================================
    fun generateWithdrawalReportExcel(
        context: Context,
        settings: AppSettingsEntity,
        availableAmount: Double,
        totalWithdrawn: Double,
        withdrawals: List<WithdrawalEntity>,
        filterDescription: String = "All Confirmed Withdrawals",
        withdrawalSnapshot: WithdrawalsReportSnapshot? = null
    ): File? {
        val workspaces = withdrawals.map { it.workspaceId }
        if (!checkExcelExportAllowed(context, settings, workspaces)) return null
        if (withdrawals.any { it.workspaceId != settings.workspaceId }) return null

        val spec = ExcelReportBuilders.buildWithdrawalReportWorkbook(
            availableAmount = availableAmount,
            totalWithdrawn = totalWithdrawn,
            withdrawals = withdrawals,
            settings = settings,
            filterDescription = filterDescription,
            withdrawalSnapshot = withdrawalSnapshot
        )
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "Withdrawals_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 8. BALANCE SHEET REPORT (.xlsx)
    // =========================================================================
    fun generateBalanceSheetExcel(
        context: Context,
        settings: AppSettingsEntity,
        totalSales: Double,
        totalExpenses: Double,
        netBalance: Double,
        periodSummary: List<BalanceSheetRow>,
        syncNotices: List<String> = emptyList(),
        balanceSheetSnapshot: BalanceSheetSnapshot? = null
    ): File? {
        if (!checkExcelExportAllowed(context, settings)) return null
        if (balanceSheetSnapshot != null && balanceSheetSnapshot.metadata.workspaceId != settings.workspaceId) return null

        val spec = ExcelReportBuilders.buildBalanceSheetWorkbook(
            settings = settings,
            totalSales = totalSales,
            totalExpenses = totalExpenses,
            netBalance = netBalance,
            periodSummary = periodSummary,
            syncNotices = syncNotices,
            balanceSheetSnapshot = balanceSheetSnapshot
        )
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "Balance_Sheet_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 9. NEW AND OLD ENTRY HISTORY (.xlsx)
    // =========================================================================
    fun generateEntryHistoryExcel(
        context: Context,
        settings: AppSettingsEntity,
        jobs: List<JobEntryEntity>,
        entryTypeLabel: String = "New & Old Work Entries",
        periodLabel: String = "All Confirmed Entries",
        filterLabel: String = "All Partners & Tractors"
    ): File? {
        val workspaces = jobs.map { it.workspaceId }
        if (!checkExcelExportAllowed(context, settings, workspaces)) return null
        if (jobs.any { it.workspaceId != settings.workspaceId }) return null

        val spec = ExcelReportBuilders.buildEntryHistoryWorkbook(
            jobs = jobs,
            settings = settings,
            entryTypeLabel = entryTypeLabel,
            periodLabel = periodLabel,
            filterLabel = filterLabel
        )
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "Work_Entry_History_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 10. PARTNER ACCOUNT STATEMENT (.xlsx)
    // =========================================================================
    fun generatePartnerAccountStatementExcel(
        context: Context,
        settings: AppSettingsEntity,
        statement: MonthlyBusinessStatementSnapshot,
        partnerUid: String? = null
    ): File? {
        if (!checkExcelExportAllowed(context, settings, listOf(statement.metadata.workspaceId))) return null
        if (statement.metadata.workspaceId != settings.workspaceId) return null

        val spec = ExcelReportBuilders.buildPartnerAccountStatementWorkbook(
            statement = statement,
            partnerUid = partnerUid,
            settings = settings
        )
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "Partner_Account_Statement_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 11. CASH ADJUSTMENT AND AUDIT HISTORY (.xlsx — Uncapped)
    // =========================================================================
    fun generateCashAdjustmentAuditExcel(
        context: Context,
        settings: AppSettingsEntity,
        cashState: CashBalanceState,
        calculatedBaseCash: Double
    ): File? {
        val workspaces = buildList {
            if (cashState.workspaceId.isNotBlank()) add(cashState.workspaceId)
            cashState.edits.forEach { if (it.workspaceId.isNotBlank()) add(it.workspaceId) }
        }
        if (!checkExcelExportAllowed(context, settings, workspaces)) return null
        if (cashState.workspaceId.isNotBlank() && cashState.workspaceId != settings.workspaceId) return null
        if (cashState.edits.any { it.workspaceId.isNotBlank() && it.workspaceId != settings.workspaceId }) return null

        val spec = ExcelReportBuilders.buildCashAdjustmentAuditWorkbook(
            cashState = cashState,
            calculatedBaseCash = calculatedBaseCash,
            settings = settings
        )
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "Cash_Adjustment_Audit_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 12. MY ACCOUNT STATEMENT (.xlsx — Partner Only)
    // =========================================================================
    fun generateMyAccountStatementExcel(
        context: Context,
        settings: AppSettingsEntity,
        snapshot: MyAccountSnapshot
    ): File? {
        if (!snapshot.canExportPartnerFinancialReports) return null
        if (!checkExcelExportAllowed(context, settings, listOf(snapshot.workspaceId))) return null
        if (snapshot.workspaceId != settings.workspaceId) return null

        val spec = ExcelReportBuilders.buildMyAccountStatementWorkbook(
            snapshot = snapshot,
            settings = settings
        )
        val cleanName = snapshot.actorName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "Partner" }
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "My_Account_Statement_${cleanName}_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // 13. MY ACTIVITY REPORT (.xlsx — Partner & Operator Safe)
    // =========================================================================
    fun generateMyActivityReportExcel(
        context: Context,
        settings: AppSettingsEntity,
        snapshot: MyAccountSnapshot
    ): File? {
        if (!checkOwnActivityExcelAllowed(context, settings, snapshot)) return null
        val spec = ExcelReportBuilders.buildMyActivityReportWorkbook(
            snapshot = snapshot,
            settings = settings
        )
        val cleanName = snapshot.actorName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "Member" }
        return writeSpecToCacheFile(
            context = context,
            spec = spec,
            filename = "My_Activity_Report_${cleanName}_${System.currentTimeMillis()}.xlsx"
        )
    }

    // =========================================================================
    // SHARE & DOWNLOAD HELPERS (FileProvider & MediaStore Downloads/Trac)
    // =========================================================================

    fun shareExcel(context: Context, file: File, subject: String) {
        try {
            val uri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )

            val intent = Intent(Intent.ACTION_SEND).apply {
                type = ExcelWorkbookEngine.XLSX_MIME_TYPE
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, "$subject\nShared from AIDHUNT Trac")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            val chooser = Intent.createChooser(intent, "Share Excel Workbook (.xlsx)")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Error sharing Excel file: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private const val EXCEL_DOWNLOAD_CHANNEL_ID = "trac_excel_downloads_channel"
    private const val EXCEL_DOWNLOAD_CHANNEL_NAME = "Excel Report Downloads"

    private fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (manager != null && manager.getNotificationChannel(EXCEL_DOWNLOAD_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    EXCEL_DOWNLOAD_CHANNEL_ID,
                    EXCEL_DOWNLOAD_CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifications for downloaded Excel (.xlsx) statements and reports"
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun showExcelDownloadedNotification(
        context: Context,
        excelUri: Uri,
        fileName: String,
        isTamil: Boolean
    ) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val notificationManagerCompat = NotificationManagerCompat.from(context)
            if (!notificationManagerCompat.areNotificationsEnabled()) return

            ensureNotificationChannel(context)

            val title = if (isTamil) "Excel (.xlsx) பதிவிறக்கம் செய்யப்பட்டது" else "Excel (.xlsx) Downloaded"
            val subtitle = if (isTamil) "பதிவிறக்கங்களில் சேமிக்கப்பட்டது" else "Saved to Downloads/Trac"

            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(excelUri, ExcelWorkbookEngine.XLSX_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooserIntent = Intent.createChooser(
                viewIntent,
                if (isTamil) "Excel கோப்பைத் திறக்கவும்" else "Open Excel Workbook"
            ).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            val pendingIntent = PendingIntent.getActivity(
                context,
                (System.currentTimeMillis() % 100000).toInt(),
                chooserIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notificationId = (System.currentTimeMillis() % 100000).toInt() + 2000
            val builder = NotificationCompat.Builder(context, EXCEL_DOWNLOAD_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(fileName)
                .setSubText(subtitle)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)

            notificationManagerCompat.notify(notificationId, builder.build())
        } catch (e: Exception) {
            Log.w("ExcelGeneratorHelper", "Could not show Excel downloaded notification: ${e.message}")
        }
    }

    fun downloadExcelToDownloads(
        context: Context,
        file: File,
        displayName: String,
        isTamil: Boolean = false
    ): Boolean {
        try {
            val baseName = if (displayName.endsWith(".xlsx", ignoreCase = true)) displayName.dropLast(5) else displayName
            val cleanBaseName = baseName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "Report" }
            val fileName = "$cleanBaseName.xlsx"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, ExcelWorkbookEngine.XLSX_MIME_TYPE)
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
                    val successMsg = if (isTamil) "Excel (.xlsx) பதிவிறக்கங்களில் சேமிக்கப்பட்டது" else "Excel (.xlsx) saved to Downloads"
                    Toast.makeText(context, successMsg, Toast.LENGTH_LONG).show()
                    showExcelDownloadedNotification(context, uri, fileName, isTamil)
                    return true
                }
            } else {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetDir = File(downloadsDir, "Trac")
                if (!targetDir.exists()) targetDir.mkdirs()
                var targetFile = File(targetDir, fileName)
                var count = 1
                while (targetFile.exists()) {
                    targetFile = File(targetDir, "${cleanBaseName}_$count.xlsx")
                    count++
                }
                FileInputStream(file).use { input ->
                    FileOutputStream(targetFile).use { output ->
                        input.copyTo(output)
                    }
                }
                val targetUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetFile)
                val successMsg = if (isTamil) "Excel (.xlsx) பதிவிறக்கங்களில் சேமிக்கப்பட்டது" else "Excel (.xlsx) saved to Downloads"
                Toast.makeText(context, successMsg, Toast.LENGTH_LONG).show()
                showExcelDownloadedNotification(context, targetUri, targetFile.name, isTamil)
                return true
            }
        } catch (e: Exception) {
            Log.e("ExcelGeneratorHelper", "Error saving Excel to Downloads: ${e.message}", e)
            val errorMsg = if (isTamil) "Excel சேமிப்பதில் பிழை ஏற்பட்டது" else "Error saving Excel: ${e.localizedMessage}"
            Toast.makeText(context, errorMsg, Toast.LENGTH_SHORT).show()
            return false
        }
        return false
    }
}
