package com.example.printing

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates authorized receipt previewing, serialized print dispatch, duplicate auto-print
 * suppression, timed pause between multiple copies, per-copy retry (never repeating Copy 1),
 * uncertain-outcome protection, and workspace/session invalidation.
 *
 * Strictly read-only with respect to all financial records.
 */
class PrintJobCoordinator(
    context: Context,
    private val printerManager: BluetoothPrinterManager,
    val attemptStore: PrintAttemptStore = PrintAttemptStore(context),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val delayMillisFn: suspend (Long) -> Unit = { delay(it) }
) {
    private val dispatchMutex = Mutex()
    private val inMemoryAutoPrintDispatched = mutableSetOf<String>()

    @Volatile
    private var activeAuthorizedWorkspaceId: String? = null

    private val _printJobState = MutableStateFlow<PrintJobState>(PrintJobState.Idle)
    val printJobState: StateFlow<PrintJobState> = _printJobState.asStateFlow()

    private val _recentAttempts = MutableStateFlow<List<PrintAttemptRecord>>(emptyList())
    val recentAttempts: StateFlow<List<PrintAttemptRecord>> = _recentAttempts.asStateFlow()

    fun bindWorkspace(workspaceId: String?) {
        if (activeAuthorizedWorkspaceId != workspaceId) {
            _printJobState.value = PrintJobState.Idle
            inMemoryAutoPrintDispatched.clear()
        }
        activeAuthorizedWorkspaceId = workspaceId
        _recentAttempts.value = if (workspaceId.isNullOrBlank()) {
            emptyList()
        } else {
            attemptStore.loadAttempts(workspaceId)
        }
    }

    /**
     * Immediately invalidates in-memory preview/job state on logout or workspace switch
     * so sensitive customer receipts can never leak across sessions.
     */
    fun onSessionCleared() {
        activeAuthorizedWorkspaceId = null
        inMemoryAutoPrintDispatched.clear()
        _printJobState.value = PrintJobState.Idle
        _recentAttempts.value = emptyList()
    }

    fun resetJobState() {
        _printJobState.value = PrintJobState.Idle
    }

    fun resolveReprintCopyMode(
        workspaceId: String,
        transactionKey: String,
        currentFingerprint: String
    ): ReceiptCopyMode = attemptStore.resolveReprintCopyMode(workspaceId, transactionKey, currentFingerprint)

    fun resolveActivePrinterProfile(): ThermalPrinterProfile? {
        val connected = (printerManager.connectionState.value as? PrinterConnectionState.Connected)?.profile
        if (connected != null) return connected
        val defaultAddr = printerManager.preferences.value.defaultPrinterAddress
        return printerManager.savedProfiles.value.firstOrNull {
            it.address.equals(defaultAddr, ignoreCase = true)
        } ?: printerManager.savedProfiles.value.firstOrNull()
    }

    /**
     * Dispatches an authorized receipt print job.
     * - Enforces active workspace match (prevents cross-workspace receipt printing).
     * - Suppresses duplicate automatic printing for the same transactionKey across double-taps,
     *   Compose recomposition, screen rotation, or Firestore listener callbacks.
     * - Prints multi-copy receipts one copy at a time with a configurable tear-off pause
     *   (3s, 5s, 7s, 10s) and tracks completedCopies so retrying Copy 2 never repeats Copy 1.
     * - Never auto-retries when previous transmission outcome was uncertain.
     */
    fun dispatchPrint(
        document: ThermalReceiptDocument,
        targetProfile: ThermalPrinterProfile? = null,
        copies: Int = printerManager.preferences.value.copies,
        isAutoPrint: Boolean = false,
        isReprint: Boolean = false,
        copyPauseSeconds: Int = printerManager.preferences.value.sanitizedCopyPauseSeconds(),
        startFromCopyIndex: Int = 0,
        onComplete: (PrintJobState) -> Unit = {}
    ) {
        scope.launch {
            dispatchMutex.withLock {
                val safeTotalCopies = copies.coerceIn(1, 3)
                val safeCompletedStart = startFromCopyIndex.coerceIn(0, safeTotalCopies - 1)
                val safePause = if (copyPauseSeconds in PrinterPreferences.VALID_COPY_PAUSE_SECONDS) {
                    copyPauseSeconds
                } else {
                    PrinterPreferences.DEFAULT_COPY_PAUSE_SECONDS
                }

                // 1. Revalidate workspace authorization before dispatching
                val authorizedWs = activeAuthorizedWorkspaceId
                if (authorizedWs.isNullOrBlank() || document.workspaceId != authorizedWs) {
                    val failed = PrintJobState.Failed(
                        document = document,
                        reason = PrinterErrorReason.UNAUTHORIZED_WORKSPACE,
                        completedCopies = safeCompletedStart,
                        totalCopies = safeTotalCopies
                    )
                    _printJobState.value = failed
                    onComplete(failed)
                    return@withLock
                }

                // 2. Prevent duplicate automatic printing for the same transaction
                if (isAutoPrint && !isReprint && safeCompletedStart == 0) {
                    val dedupKey = "${document.workspaceId}|${document.transactionKey}"
                    if (dedupKey in inMemoryAutoPrintDispatched ||
                        attemptStore.hasDispatchedAutoPrint(document.workspaceId, document.transactionKey)
                    ) {
                        onComplete(_printJobState.value)
                        return@withLock
                    }
                    inMemoryAutoPrintDispatched.add(dedupKey)
                }

                val profile = targetProfile ?: resolveActivePrinterProfile()
                if (profile == null) {
                    val failed = PrintJobState.Failed(
                        document = document,
                        reason = PrinterErrorReason.NO_PRINTER_SELECTED,
                        completedCopies = safeCompletedStart,
                        totalCopies = safeTotalCopies
                    )
                    _printJobState.value = failed
                    onComplete(failed)
                    return@withLock
                }

                // 3. Enforce calibration & 80 mm hardware-verification safety gate
                if (profile.isBlockedForFinancialReceipt()) {
                    val detailMsg = if (profile.requiresPhysicalVerificationBeforeFinancialPrint()) {
                        "80 mm profile requires separate physical Compatibility Test verification before printing customer financial receipts."
                    } else {
                        "Blocked clipping/incompatible configuration (${profile.paperWidth.widthMm}mm / ${profile.printableDotsWidth}px)."
                    }
                    val failed = PrintJobState.Failed(
                        document = document,
                        reason = PrinterErrorReason.INCOMPATIBLE_CONFIGURATION,
                        detail = detailMsg,
                        completedCopies = safeCompletedStart,
                        totalCopies = safeTotalCopies
                    )
                    _printJobState.value = failed
                    onComplete(failed)
                    return@withLock
                }

                var completedCopies = safeCompletedStart
                var totalBytesSent = 0
                var lastSentAtMillis = System.currentTimeMillis()
                var finalState: PrintJobState? = null

                for (copyNumber in (safeCompletedStart + 1)..safeTotalCopies) {
                    // Revalidate workspace before each copy so logout mid-pause cannot print Copy 2
                    if (activeAuthorizedWorkspaceId != document.workspaceId) {
                        finalState = PrintJobState.Failed(
                            document = document,
                            reason = PrinterErrorReason.UNAUTHORIZED_WORKSPACE,
                            completedCopies = completedCopies,
                            totalCopies = safeTotalCopies
                        )
                        break
                    }

                    _printJobState.value = PrintJobState.Sending(
                        document = document,
                        printerName = profile.displayName,
                        currentCopy = copyNumber,
                        totalCopies = safeTotalCopies
                    )

                    val outcome = printerManager.printRasterDocument(
                        elements = document.elements,
                        targetProfile = profile,
                        copies = 1
                    )

                    when (outcome) {
                        is PrintTransmissionOutcome.SentToPrinter -> {
                            completedCopies = copyNumber
                            totalBytesSent += outcome.bytesSent
                            lastSentAtMillis = outcome.sentAtMillis
                            if (copyNumber < safeTotalCopies) {
                                // Configurable tear-off pause between copies (e.g., 5s countdown)
                                for (remaining in safePause downTo 1) {
                                    _printJobState.value = PrintJobState.WaitingBetweenCopies(
                                        document = document,
                                        printerName = profile.displayName,
                                        completedCopies = completedCopies,
                                        totalCopies = safeTotalCopies,
                                        remainingSeconds = remaining
                                    )
                                    delayMillisFn(1_000L)
                                }
                            }
                        }

                        is PrintTransmissionOutcome.UncertainPartialTransmission -> {
                            attemptStore.recordAttempt(
                                PrintAttemptRecord(
                                    workspaceId = document.workspaceId,
                                    transactionKey = document.transactionKey,
                                    receiptReference = document.receiptReference,
                                    receiptType = document.receiptType,
                                    printerAddress = profile.address,
                                    printerName = profile.displayName,
                                    timestampMillis = System.currentTimeMillis(),
                                    outcomeLabel = PrintAttemptStore.OUTCOME_UNCERTAIN,
                                    isReprint = isReprint,
                                    copyMode = document.copyMode,
                                    recordFingerprint = document.recordFingerprint
                                )
                            )
                            finalState = PrintJobState.UncertainOutcome(
                                document = document,
                                printerName = profile.displayName,
                                bytesSent = outcome.bytesSent,
                                totalBytes = outcome.totalBytes,
                                completedCopies = completedCopies,
                                totalCopies = safeTotalCopies
                            )
                            break
                        }

                        is PrintTransmissionOutcome.Failed -> {
                            attemptStore.recordAttempt(
                                PrintAttemptRecord(
                                    workspaceId = document.workspaceId,
                                    transactionKey = document.transactionKey,
                                    receiptReference = document.receiptReference,
                                    receiptType = document.receiptType,
                                    printerAddress = profile.address,
                                    printerName = profile.displayName,
                                    timestampMillis = System.currentTimeMillis(),
                                    outcomeLabel = PrintAttemptStore.OUTCOME_FAILED,
                                    isReprint = isReprint,
                                    copyMode = document.copyMode,
                                    recordFingerprint = document.recordFingerprint
                                )
                            )
                            finalState = PrintJobState.Failed(
                                document = document,
                                reason = outcome.reason,
                                detail = outcome.detail,
                                completedCopies = completedCopies,
                                totalCopies = safeTotalCopies
                            )
                            break
                        }
                    }
                }

                val nextState = finalState ?: run {
                    attemptStore.recordAttempt(
                        PrintAttemptRecord(
                            workspaceId = document.workspaceId,
                            transactionKey = document.transactionKey,
                            receiptReference = document.receiptReference,
                            receiptType = document.receiptType,
                            printerAddress = profile.address,
                            printerName = profile.displayName,
                            timestampMillis = lastSentAtMillis,
                            outcomeLabel = PrintAttemptStore.OUTCOME_SENT,
                            isReprint = isReprint,
                            copyMode = document.copyMode,
                            recordFingerprint = document.recordFingerprint
                        )
                    )
                    PrintJobState.SentToPrinter(
                        document = document,
                        printerName = profile.displayName,
                        bytesSent = totalBytesSent,
                        sentAtMillis = lastSentAtMillis,
                        completedCopies = completedCopies,
                        totalCopies = safeTotalCopies
                    )
                }

                _recentAttempts.value = attemptStore.loadAttempts(document.workspaceId)
                _printJobState.value = nextState
                onComplete(nextState)
            }
        }
    }

    /**
     * Retries only the remaining unprinted copies after a partial multi-copy failure
     * (e.g., if Copy 1 succeeded and Copy 2 failed, retries ONLY Copy 2 — never repeats Copy 1).
     */
    fun retryRemainingCopies(
        document: ThermalReceiptDocument,
        targetProfile: ThermalPrinterProfile? = null,
        totalCopies: Int,
        completedCopies: Int,
        copyPauseSeconds: Int = printerManager.preferences.value.sanitizedCopyPauseSeconds(),
        isReprint: Boolean = false,
        onComplete: (PrintJobState) -> Unit = {}
    ) {
        val safeTotal = totalCopies.coerceIn(1, 3)
        val safeStart = completedCopies.coerceIn(0, safeTotal - 1)
        dispatchPrint(
            document = document,
            targetProfile = targetProfile,
            copies = safeTotal,
            isAutoPrint = false,
            isReprint = isReprint,
            copyPauseSeconds = copyPauseSeconds,
            startFromCopyIndex = safeStart,
            onComplete = onComplete
        )
    }

    fun confirmPhysicalPrintCompleted() {
        val current = _printJobState.value
        if (current is PrintJobState.SentToPrinter) {
            _printJobState.value = PrintJobState.PhysicalConfirmed(
                document = current.document,
                printerName = current.printerName,
                confirmedAtMillis = System.currentTimeMillis()
            )
        }
    }
}
