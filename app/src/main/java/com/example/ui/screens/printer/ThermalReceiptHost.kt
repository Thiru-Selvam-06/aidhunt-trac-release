package com.example.ui.screens.printer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.CustomerEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PaymentEntity
import com.example.printing.BalanceScope
import com.example.printing.BluetoothPrinterManager
import com.example.printing.CollectionReceiptBuilder
import com.example.printing.CustomerDueItemLine
import com.example.printing.CustomerDuesReceiptBuilder
import com.example.printing.CustomerDuesReceiptData
import com.example.printing.CustomerStatementEntryLine
import com.example.printing.CustomerStatementReceiptBuilder
import com.example.printing.CustomerStatementReceiptData
import com.example.printing.PaperWidthMm
import com.example.printing.PrintJobCoordinator
import com.example.printing.PrintJobState
import com.example.printing.ReceiptCopyMode
import com.example.printing.ReceiptDataBuilder
import com.example.printing.ReceiptFormatters
import com.example.printing.ReceiptStatementMode
import com.example.printing.ThermalReceiptDocument
import com.example.printing.WorkBillReceiptBuilder
import com.example.ui.util.FinancialCalculationEngine
import kotlinx.coroutines.delay

/**
 * Active post-save or on-demand thermal printing modal request.
 * Hosted above tab navigation so dismissing a form or switching tabs never cancels a print job
 * and retrying a failed print can NEVER re-invoke financial persistence.
 */
sealed class ActiveThermalModal {
    data class PostSaveWorkBill(
        val savedJob: JobEntryEntity,
        val autoPrintRequested: Boolean,
        val isOldEntry: Boolean
    ) : ActiveThermalModal()

    data class PostSaveCollection(
        val savedPayment: PaymentEntity,
        val customer: CustomerEntity,
        val previousDue: Double,
        val remainingDue: Double,
        val autoPrintRequested: Boolean,
        val balanceScope: BalanceScope = BalanceScope.CUSTOMER_TOTAL
    ) : ActiveThermalModal()

    data class ReprintWorkBill(
        val job: JobEntryEntity
    ) : ActiveThermalModal()

    data class ReprintCollection(
        val payment: PaymentEntity,
        val customerPhone: String = "",
        val customerLocation: String = "",
        val currentCustomerDue: Double? = null
    ) : ActiveThermalModal()

    data class CustomerDuesSlip(
        val customer: CustomerEntity,
        val customerJobs: List<JobEntryEntity>,
        val scope: BalanceScope = BalanceScope.CUSTOMER_TOTAL
    ) : ActiveThermalModal()

    data class CustomerStatement(
        val customer: CustomerEntity,
        val customerJobs: List<JobEntryEntity>,
        val customerPayments: List<PaymentEntity>,
        val initialMode: ReceiptStatementMode = ReceiptStatementMode.COMPACT_SUMMARY,
        val scope: BalanceScope = BalanceScope.CUSTOMER_TOTAL
    ) : ActiveThermalModal()
}

@Composable
fun ThermalReceiptModalHost(
    activeModal: ActiveThermalModal?,
    settings: AppSettingsEntity,
    printerManager: BluetoothPrinterManager,
    printJobCoordinator: PrintJobCoordinator,
    onDismiss: () -> Unit,
    onOpenPrinterSettings: () -> Unit
) {
    if (activeModal == null) return

    val appIsTamil = settings.language.equals("TA", ignoreCase = true)
    val preferences by printerManager.preferences.collectAsState()
    val savedProfiles by printerManager.savedProfiles.collectAsState()
    val connectionState by printerManager.connectionState.collectAsState()
    val printJobState by printJobCoordinator.printJobState.collectAsState()

    val isTamilLabels = remember(preferences.receiptLanguage, appIsTamil) {
        ReceiptFormatters.resolveTamilLabels(preferences.receiptLanguage, appIsTamil)
    }

    val activeProfile = remember(connectionState, savedProfiles, preferences.defaultPrinterAddress) {
        printJobCoordinator.resolveActivePrinterProfile()
    }
    val paperWidth = activeProfile?.paperWidth ?: PaperWidthMm.MM_58
    val printableDotsWidth = activeProfile?.clampedPrintableDots() ?: paperWidth.defaultPrintableDots

    val header = remember(settings, preferences.contentPreferences) {
        ReceiptDataBuilder.buildBusinessHeader(settings, preferences.contentPreferences)
    }

    var showPreviewFromPostSave by remember(activeModal) { mutableStateOf(false) }
    var statementMode by remember(activeModal) {
        mutableStateOf(
            (activeModal as? ActiveThermalModal.CustomerStatement)?.initialMode
                ?: ReceiptStatementMode.COMPACT_SUMMARY
        )
    }

    val document: ThermalReceiptDocument = remember(
        activeModal,
        header,
        preferences.contentPreferences,
        paperWidth,
        printableDotsWidth,
        isTamilLabels,
        statementMode
    ) {
        val contentPrefs = preferences.contentPreferences
        when (activeModal) {
            is ActiveThermalModal.PostSaveWorkBill -> {
                val data = ReceiptDataBuilder.fromJobEntry(
                    job = activeModal.savedJob,
                    contentPrefs = contentPrefs
                )
                WorkBillReceiptBuilder.build(
                    header = header,
                    data = data,
                    paperWidth = paperWidth,
                    printableDotsWidth = printableDotsWidth,
                    isTamil = isTamilLabels,
                    copyMode = ReceiptCopyMode.ORIGINAL
                )
            }

            is ActiveThermalModal.PostSaveCollection -> {
                val data = ReceiptDataBuilder.fromPaymentEntity(
                    payment = activeModal.savedPayment,
                    contentPrefs = contentPrefs,
                    customerPhone = activeModal.customer.phone,
                    previousBalance = activeModal.previousDue,
                    remainingBalance = activeModal.remainingDue,
                    balanceScope = activeModal.balanceScope,
                    balanceHistoryUnverified = false
                )
                CollectionReceiptBuilder.build(
                    header = header,
                    data = data,
                    paperWidth = paperWidth,
                    printableDotsWidth = printableDotsWidth,
                    isTamil = isTamilLabels,
                    copyMode = ReceiptCopyMode.ORIGINAL
                )
            }

            is ActiveThermalModal.ReprintWorkBill -> {
                val data = ReceiptDataBuilder.fromJobEntry(
                    job = activeModal.job,
                    contentPrefs = contentPrefs
                )
                val txKey = "WORK_BILL:${data.workspaceId}:${data.jobId}"
                val copyMode = printJobCoordinator.resolveReprintCopyMode(
                    workspaceId = data.workspaceId,
                    transactionKey = txKey,
                    currentFingerprint = data.recordFingerprint()
                )
                WorkBillReceiptBuilder.build(
                    header = header,
                    data = data,
                    paperWidth = paperWidth,
                    printableDotsWidth = printableDotsWidth,
                    isTamil = isTamilLabels,
                    copyMode = copyMode,
                    reprintTimestampMillis = System.currentTimeMillis()
                )
            }

            is ActiveThermalModal.ReprintCollection -> {
                // Historical before/after balances on past collections are never fabricated
                val data = ReceiptDataBuilder.fromPaymentEntity(
                    payment = activeModal.payment,
                    contentPrefs = contentPrefs,
                    customerPhone = activeModal.customerPhone,
                    previousBalance = null,
                    remainingBalance = null,
                    balanceScope = BalanceScope.CUSTOMER_TOTAL,
                    balanceHistoryUnverified = true
                )
                val txKey = "PAYMENT:${data.workspaceId}:${data.paymentId}"
                val copyMode = printJobCoordinator.resolveReprintCopyMode(
                    workspaceId = data.workspaceId,
                    transactionKey = txKey,
                    currentFingerprint = data.recordFingerprint()
                )
                CollectionReceiptBuilder.build(
                    header = header,
                    data = data,
                    paperWidth = paperWidth,
                    printableDotsWidth = printableDotsWidth,
                    isTamil = isTamilLabels,
                    copyMode = copyMode,
                    reprintTimestampMillis = System.currentTimeMillis()
                )
            }

            is ActiveThermalModal.CustomerDuesSlip -> {
                val now = System.currentTimeMillis()
                val workJobs = activeModal.customerJobs.filterNot { FinancialCalculationEngine.isSyntheticPayment(it) }
                val unpaidItems = workJobs
                    .filter { FinancialCalculationEngine.roundNonNegativeMoney(it.pendingAmount) > 0.0 }
                    .sortedByDescending { it.startTimeMillis }
                    .map { j ->
                        CustomerDueItemLine(
                            jobDateMillis = j.startTimeMillis.takeIf { it > 0L } ?: j.createdAt,
                            billReference = ReceiptFormatters.stableBillRef(j.workspaceId, j.id),
                            workLabel = j.workType,
                            outstandingAmount = FinancialCalculationEngine.roundNonNegativeMoney(j.pendingAmount),
                            isPendingSync = !j.isSynced
                        )
                    }
                val totalOutstanding = FinancialCalculationEngine.roundNonNegativeMoney(
                    if (unpaidItems.isNotEmpty()) unpaidItems.sumOf { it.outstandingAmount } else activeModal.customer.balanceDue
                )
                val data = CustomerDuesReceiptData(
                    workspaceId = activeModal.customer.workspaceId,
                    customerName = activeModal.customer.name.trim(),
                    customerPhone = if (contentPrefs.showCustomerPhone) activeModal.customer.phone.trim().ifBlank { null } else null,
                    generatedAtMillis = now,
                    asOfDateMillis = now,
                    scopeDescription = if (isTamilLabels) activeModal.scope.labelTa else activeModal.scope.labelEn,
                    unpaidItems = unpaidItems,
                    totalOutstanding = totalOutstanding,
                    hasPendingOrUnverifiedItems = unpaidItems.any { it.isPendingSync }
                )
                CustomerDuesReceiptBuilder.build(
                    header = header,
                    data = data,
                    paperWidth = paperWidth,
                    printableDotsWidth = printableDotsWidth,
                    isTamil = isTamilLabels
                )
            }

            is ActiveThermalModal.CustomerStatement -> {
                val now = System.currentTimeMillis()
                val workJobs = activeModal.customerJobs.filterNot { FinancialCalculationEngine.isSyntheticPayment(it) }
                val activePayments = activeModal.customerPayments.filter { !it.status.equals("REVERSED", ignoreCase = true) }
                val totalBilled = FinancialCalculationEngine.roundNonNegativeMoney(
                    workJobs.sumOf { it.totalAmount }.takeIf { it > 0.0 } ?: activeModal.customer.totalBilled
                )
                val totalCollected = FinancialCalculationEngine.roundNonNegativeMoney(
                    workJobs.sumOf { it.amountReceived }.takeIf { workJobs.isNotEmpty() } ?: activeModal.customer.totalPaid
                )
                val closingDue = FinancialCalculationEngine.roundNonNegativeMoney(
                    workJobs.sumOf { it.pendingAmount }.takeIf { workJobs.isNotEmpty() } ?: activeModal.customer.balanceDue
                )
                val jobEntries = workJobs.map { j ->
                    CustomerStatementEntryLine(
                        dateMillis = j.startTimeMillis.takeIf { it > 0L } ?: j.createdAt,
                        reference = ReceiptFormatters.stableBillRef(j.workspaceId, j.id),
                        description = listOfNotNull(
                            j.workType.takeIf { it.isNotBlank() },
                            j.tractorLabel.takeIf { it.isNotBlank() }
                        ).joinToString(" · "),
                        debitWorkAmount = FinancialCalculationEngine.roundNonNegativeMoney(j.totalAmount),
                        creditPaymentAmount = 0.0,
                        isPendingSync = !j.isSynced
                    )
                }
                val paymentEntries = activePayments.map { p ->
                    CustomerStatementEntryLine(
                        dateMillis = p.collectedAt.takeIf { it > 0L } ?: p.createdAt,
                        reference = ReceiptFormatters.stablePaymentRef(p.workspaceId, p.id),
                        description = if (isTamilLabels) "வசூல் (${p.paymentMethod})" else "Collection (${p.paymentMethod})",
                        debitWorkAmount = 0.0,
                        creditPaymentAmount = FinancialCalculationEngine.roundNonNegativeMoney(p.amount),
                        isPendingSync = !p.isSynced
                    )
                }
                val allEntries = (jobEntries + paymentEntries).sortedByDescending { it.dateMillis }
                val data = CustomerStatementReceiptData(
                    workspaceId = activeModal.customer.workspaceId,
                    customerName = activeModal.customer.name.trim(),
                    customerPhone = if (contentPrefs.showCustomerPhone) activeModal.customer.phone.trim().ifBlank { null } else null,
                    periodLabel = if (isTamilLabels) "முழு கணக்கு" else "All Recorded Activity",
                    generatedAtMillis = now,
                    statementMode = statementMode,
                    openingBalance = 0.0,
                    openingBalanceUnverified = false,
                    periodTotalBilled = totalBilled,
                    periodTotalCollected = totalCollected,
                    closingOutstandingBalance = closingDue,
                    closingBalanceScope = activeModal.scope,
                    closingBalanceUnverified = false,
                    entries = allEntries
                )
                CustomerStatementReceiptBuilder.build(
                    header = header,
                    data = data,
                    paperWidth = paperWidth,
                    printableDotsWidth = printableDotsWidth,
                    isTamil = isTamilLabels
                )
            }
        }
    }

    // Trigger auto-print ONCE per saved transaction if requested (protected by transactionKey dedup)
    LaunchedEffect(activeModal) {
        printJobCoordinator.resetJobState()
        when (activeModal) {
            is ActiveThermalModal.PostSaveWorkBill -> {
                if (activeModal.autoPrintRequested) {
                    if (activeProfile == null) {
                        // Normal silent save when no printer is configured
                        onDismiss()
                        return@LaunchedEffect
                    }
                    if (preferences.showPreviewBeforeManualPrint) {
                        showPreviewFromPostSave = true
                    } else {
                        printJobCoordinator.dispatchPrint(
                            document = document,
                            targetProfile = activeProfile,
                            copies = preferences.copies,
                            isAutoPrint = true,
                            isReprint = false,
                            copyPauseSeconds = preferences.sanitizedCopyPauseSeconds()
                        )
                    }
                }
            }

            is ActiveThermalModal.PostSaveCollection -> {
                if (activeModal.autoPrintRequested) {
                    if (activeProfile == null) {
                        // Normal silent save when no printer is configured
                        onDismiss()
                        return@LaunchedEffect
                    }
                    if (preferences.showPreviewBeforeManualPrint) {
                        showPreviewFromPostSave = true
                    } else {
                        printJobCoordinator.dispatchPrint(
                            document = document,
                            targetProfile = activeProfile,
                            copies = preferences.copies,
                            isAutoPrint = true,
                            isReprint = false,
                            copyPauseSeconds = preferences.sanitizedCopyPauseSeconds()
                        )
                    }
                }
            }

            else -> Unit
        }
    }

    val isPostSave = activeModal is ActiveThermalModal.PostSaveWorkBill || activeModal is ActiveThermalModal.PostSaveCollection
    val isDirectAutoPrint = when (activeModal) {
        is ActiveThermalModal.PostSaveWorkBill -> activeModal.autoPrintRequested && !preferences.showPreviewBeforeManualPrint
        is ActiveThermalModal.PostSaveCollection -> activeModal.autoPrintRequested && !preferences.showPreviewBeforeManualPrint
        else -> false
    }

    // Simplified automatic printing UX: auto-dismiss after brief truthful confirmation on direct auto-print success
    LaunchedEffect(isDirectAutoPrint, printJobState, showPreviewFromPostSave) {
        if (isDirectAutoPrint && !showPreviewFromPostSave && printJobState is PrintJobState.SentToPrinter) {
            delay(1_800L)
            printJobCoordinator.resetJobState()
            onDismiss()
        }
    }

    if (isPostSave && !showPreviewFromPostSave) {
        val isWorkBill = activeModal is ActiveThermalModal.PostSaveWorkBill
        val savedHeadline = if (isWorkBill) {
            if (appIsTamil) "வேலைப் பதிவு சேமிக்கப்பட்டது" else "Entry Saved"
        } else {
            if (appIsTamil) "கட்டணம் சேமிக்கப்பட்டது" else "Payment Saved"
        }
        val savedSummaryLine = when (activeModal) {
            is ActiveThermalModal.PostSaveWorkBill -> {
                val amt = ReceiptFormatters.formatCurrency(activeModal.savedJob.totalAmount, settings.currency)
                if (appIsTamil) "${activeModal.savedJob.customerName} · $amt பாதுகாப்பாக சேமிக்கப்பட்டது."
                else "${activeModal.savedJob.customerName} · $amt saved safely."
            }

            is ActiveThermalModal.PostSaveCollection -> {
                val amt = ReceiptFormatters.formatCurrency(activeModal.savedPayment.amount, settings.currency)
                if (appIsTamil) "${activeModal.customer.name} · $amt வசூல் சேமிக்கப்பட்டது."
                else "${activeModal.customer.name} · $amt saved safely."
            }

            else -> ""
        }
        val printRequested = when (activeModal) {
            is ActiveThermalModal.PostSaveWorkBill -> activeModal.autoPrintRequested
            is ActiveThermalModal.PostSaveCollection -> activeModal.autoPrintRequested
            else -> false
        }
        PostSavePrintOutcomeDialog(
            savedHeadline = savedHeadline,
            savedSummaryLine = savedSummaryLine,
            isOfflinePendingSync = document.isOfflinePendingSync,
            printRequested = printRequested,
            printJobState = printJobState,
            isTamil = appIsTamil,
            onPrintNow = {
                printJobCoordinator.dispatchPrint(
                    document = document,
                    targetProfile = activeProfile,
                    copies = preferences.copies,
                    isAutoPrint = false,
                    isReprint = false,
                    copyPauseSeconds = preferences.sanitizedCopyPauseSeconds()
                )
            },
            onViewReceipt = { showPreviewFromPostSave = true },
            onRetryPrint = {
                val failedState = printJobState as? PrintJobState.Failed
                if (failedState != null && failedState.completedCopies > 0 && failedState.totalCopies > 1) {
                    printJobCoordinator.retryRemainingCopies(
                        document = document,
                        targetProfile = activeProfile,
                        totalCopies = failedState.totalCopies,
                        completedCopies = failedState.completedCopies,
                        copyPauseSeconds = preferences.sanitizedCopyPauseSeconds(),
                        isReprint = false
                    )
                } else {
                    printJobCoordinator.dispatchPrint(
                        document = document,
                        targetProfile = activeProfile,
                        copies = preferences.copies,
                        isAutoPrint = false,
                        isReprint = true,
                        copyPauseSeconds = preferences.sanitizedCopyPauseSeconds()
                    )
                }
            },
            onChangePrinter = {
                onDismiss()
                onOpenPrinterSettings()
            },
            onConfirmPhysicalPrinted = {
                printJobCoordinator.confirmPhysicalPrintCompleted()
            },
            onDone = {
                printJobCoordinator.resetJobState()
                onDismiss()
            }
        )
    } else {
        val isReprintModal = activeModal is ActiveThermalModal.ReprintWorkBill ||
            activeModal is ActiveThermalModal.ReprintCollection
        ReceiptPreviewDialog(
            document = document,
            selectedPrinter = activeProfile,
            connectionState = connectionState,
            printJobState = printJobState,
            defaultCopies = preferences.copies,
            isTamil = appIsTamil,
            statementMode = if (activeModal is ActiveThermalModal.CustomerStatement) statementMode else null,
            onStatementModeChange = if (activeModal is ActiveThermalModal.CustomerStatement) {
                { mode -> statementMode = mode }
            } else null,
            onChangePrinter = {
                onDismiss()
                onOpenPrinterSettings()
            },
            onPrint = { copies ->
                printJobCoordinator.dispatchPrint(
                    document = document,
                    targetProfile = activeProfile,
                    copies = copies,
                    isAutoPrint = false,
                    isReprint = isReprintModal
                )
            },
            onConfirmPhysicalPrinted = {
                printJobCoordinator.confirmPhysicalPrintCompleted()
            },
            onDismiss = {
                if (isPostSave && showPreviewFromPostSave) {
                    showPreviewFromPostSave = false
                } else {
                    printJobCoordinator.resetJobState()
                    onDismiss()
                }
            }
        )
    }
}
