package com.example.printing

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ReceiptType(val labelEn: String, val labelTa: String) {
    WORK_BILL("WORK BILL", "வேலை ரசீது"),
    COLLECTION_RECEIPT("PAYMENT RECEIPT", "வசூல் ரசீது"),
    CUSTOMER_DUES_SLIP("CUSTOMER OUTSTANDING DUES", "வாடிக்கையாளர் நிலுவை விவரம்"),
    CUSTOMER_ACCOUNT_STATEMENT("CUSTOMER ACCOUNT STATEMENT", "வாடிக்கையாளர் கணக்கு அறிக்கை")
}

enum class ReceiptCopyMode(val badgeEn: String?, val badgeTa: String?) {
    ORIGINAL(null, null),
    DUPLICATE_COPY("DUPLICATE COPY", "நகல் ரசீது (DUPLICATE COPY)"),
    REVISED_COPY("REVISED COPY", "திருத்தப்பட்ட நகல் (REVISED COPY)"),
    CURRENT_RECORD_COPY("CURRENT RECORD COPY", "தற்போதைய பதிவு நகல்")
}

enum class ReceiptStatementMode(val labelEn: String, val labelTa: String) {
    COMPACT_SUMMARY("Summary", "சுருக்கம்"),
    DETAILED("Detailed", "விரிவான")
}

enum class BalanceScope(val labelEn: String, val labelTa: String) {
    SINGLE_JOB("Job Balance", "வேலை நிலுவை"),
    SELECTED_JOBS("Selected Jobs Balance", "தேர்ந்தெடுக்கப்பட்ட வேலைகள் நிலுவை"),
    CUSTOMER_TOTAL("Customer Total Outstanding", "வாடிக்கையாளர் மொத்த நிலுவை"),
    PERIOD_ACTIVITY("Selected Period Activity", "தேர்ந்தெடுக்கப்பட்ட கால செயல்பாடு")
}

/**
 * Independent print-job lifecycle state — strictly separate from Bluetooth connection state
 * and strictly separate from financial-save state.
 */
sealed class PrintJobState {
    data object Idle : PrintJobState()
    data object Generating : PrintJobState()
    data class Ready(val document: ThermalReceiptDocument) : PrintJobState()
    data class Sending(
        val document: ThermalReceiptDocument,
        val printerName: String,
        val currentCopy: Int = 1,
        val totalCopies: Int = 1
    ) : PrintJobState()
    data class WaitingBetweenCopies(
        val document: ThermalReceiptDocument,
        val printerName: String,
        val completedCopies: Int,
        val totalCopies: Int,
        val remainingSeconds: Int
    ) : PrintJobState()
    data class SentToPrinter(
        val document: ThermalReceiptDocument,
        val printerName: String,
        val bytesSent: Int,
        val sentAtMillis: Long,
        val completedCopies: Int = 1,
        val totalCopies: Int = 1
    ) : PrintJobState()
    data class PhysicalConfirmed(
        val document: ThermalReceiptDocument,
        val printerName: String,
        val confirmedAtMillis: Long
    ) : PrintJobState()
    data class UncertainOutcome(
        val document: ThermalReceiptDocument,
        val printerName: String,
        val bytesSent: Int,
        val totalBytes: Int,
        val completedCopies: Int = 0,
        val totalCopies: Int = 1
    ) : PrintJobState()
    data class Failed(
        val document: ThermalReceiptDocument?,
        val reason: PrinterErrorReason,
        val detail: String = "",
        val completedCopies: Int = 0,
        val totalCopies: Int = 1
    ) : PrintJobState()
    data object Cancelled : PrintJobState()
}

/**
 * Strictly dynamic business profile header derived from authorized workspace settings.
 * Never appends invented descriptions ("Tractor Services", "Company", etc.).
 */
data class BusinessPrintHeader(
    val businessName: String,
    val businessPhone: String? = null,
    val businessAddress: String? = null,
    val ownerOrRecordedBy: String? = null,
    val customFooterNote: String? = null,
    val currencySymbol: String = "₹"
)

data class WorkBillReceiptData(
    val workspaceId: String,
    val jobId: Long,
    val billReference: String,
    val workDateMillis: Long,
    val recordedAtMillis: Long,
    val isHistoricalOldEntry: Boolean,
    val customerName: String,
    val customerPhone: String? = null,
    val tractorLabel: String,
    val workType: String,
    val durationMinutes: Long,
    val billingUnitDescription: String? = null,
    val hourlyRate: Double? = null,
    val additionalCharges: Double = 0.0,
    val discountAmount: Double = 0.0,
    val totalAmount: Double,
    val amountReceived: Double,
    val balanceDue: Double,
    val paymentMethod: String? = null,
    val recordedByName: String? = null,
    val isSynced: Boolean = true,
    val updatedAtMillis: Long = 0L
) {
    val paymentStatusEn: String
        get() = when {
            balanceDue <= 0.005 -> "FULLY PAID"
            amountReceived > 0.005 -> "PARTIALLY PAID"
            else -> "UNPAID"
        }

    val paymentStatusTa: String
        get() = when {
            balanceDue <= 0.005 -> "முழுமையாக செலுத்தப்பட்டது"
            amountReceived > 0.005 -> "பகுதியாக செலுத்தப்பட்டது"
            else -> "செலுத்தப்படவில்லை"
        }

    fun recordFingerprint(): String =
        "JOB|$jobId|$workDateMillis|$customerName|$tractorLabel|$workType|$durationMinutes|${
            ReceiptFormatters.rawAmountKey(totalAmount)
        }|${ReceiptFormatters.rawAmountKey(amountReceived)}|${ReceiptFormatters.rawAmountKey(balanceDue)}|$updatedAtMillis"
}

data class PaymentAllocationLine(
    val billReference: String,
    val allocatedAmount: Double
)

data class CollectionReceiptData(
    val workspaceId: String,
    val paymentId: Long,
    val receiptReference: String,
    val collectionDateMillis: Long,
    val customerName: String,
    val customerPhone: String? = null,
    val againstBillReference: String? = null,
    val allocations: List<PaymentAllocationLine> = emptyList(),
    val amountReceived: Double,
    val paymentMethod: String? = null,
    /** Null when historical pre-payment balance cannot be reliably established. */
    val previousBalance: Double? = null,
    /** Null when post-payment balance cannot be reliably established. */
    val remainingBalance: Double? = null,
    val balanceScope: BalanceScope = BalanceScope.CUSTOMER_TOTAL,
    val balanceHistoryUnverified: Boolean = false,
    val collectedByName: String? = null,
    val isSynced: Boolean = true,
    val status: String = "ACTIVE"
) {
    fun recordFingerprint(): String =
        "PAY|$paymentId|$collectionDateMillis|$customerName|${ReceiptFormatters.rawAmountKey(amountReceived)}|${
            paymentMethod.orEmpty()
        }|$status|${allocations.joinToString(",") { "${it.billReference}:${ReceiptFormatters.rawAmountKey(it.allocatedAmount)}" }}"
}

data class CustomerDueItemLine(
    val jobDateMillis: Long,
    val billReference: String?,
    val workLabel: String?,
    val outstandingAmount: Double,
    val isPendingSync: Boolean = false
)

data class CustomerDuesReceiptData(
    val workspaceId: String,
    val customerName: String,
    val customerPhone: String? = null,
    val generatedAtMillis: Long,
    val asOfDateMillis: Long,
    val scopeDescription: String,
    val unpaidItems: List<CustomerDueItemLine>,
    val totalOutstanding: Double,
    val hasPendingOrUnverifiedItems: Boolean = false,
    val disclosureNote: String? = null
)

data class CustomerStatementEntryLine(
    val dateMillis: Long,
    val reference: String,
    val description: String,
    val debitWorkAmount: Double = 0.0,
    val creditPaymentAmount: Double = 0.0,
    val isPendingSync: Boolean = false
)

data class CustomerStatementReceiptData(
    val workspaceId: String,
    val customerName: String,
    val customerPhone: String? = null,
    val periodLabel: String,
    val generatedAtMillis: Long,
    val statementMode: ReceiptStatementMode = ReceiptStatementMode.COMPACT_SUMMARY,
    val openingBalance: Double? = null,
    val openingBalanceUnverified: Boolean = false,
    val periodTotalBilled: Double,
    val periodTotalCollected: Double,
    val closingOutstandingBalance: Double?,
    val closingBalanceScope: BalanceScope = BalanceScope.CUSTOMER_TOTAL,
    val closingBalanceUnverified: Boolean = false,
    val entries: List<CustomerStatementEntryLine>
)

data class ThermalReceiptDocument(
    val documentId: String,
    val workspaceId: String,
    val transactionKey: String,
    val receiptType: ReceiptType,
    val receiptReference: String,
    val copyMode: ReceiptCopyMode,
    val paperWidth: PaperWidthMm,
    val printableDotsWidth: Int,
    val isTamilLabels: Boolean,
    val isOfflinePendingSync: Boolean,
    val recordFingerprint: String,
    val generatedAtMillis: Long,
    val estimatedPaperMm: Int,
    val elements: List<UnicodeRasterRenderer.RasterElement>
)

data class PrintAttemptRecord(
    val workspaceId: String,
    val transactionKey: String,
    val receiptReference: String,
    val receiptType: ReceiptType,
    val printerAddress: String,
    val printerName: String,
    val timestampMillis: Long,
    val outcomeLabel: String,
    val isReprint: Boolean,
    val copyMode: ReceiptCopyMode,
    val recordFingerprint: String
)

object ReceiptFormatters {
    private val indianAmountSymbols = DecimalFormatSymbols(Locale.US)

    /**
     * Formats exact two-decimal currency amount with Indian grouping (e.g., ₹1,25,450.50),
     * keeping currency symbol attached cleanly to the value.
     */
    fun formatCurrency(amount: Double, symbol: String = "₹"): String {
        val safe = if (amount.isNaN() || amount.isInfinite()) 0.0 else amount
        val neg = safe < -0.0005
        val abs = kotlin.math.abs(safe)
        val df = DecimalFormat("0.00", indianAmountSymbols)
        val raw = df.format(abs)
        val parts = raw.split('.')
        val intPart = parts[0]
        val decPart = parts.getOrElse(1) { "00" }
        val grouped = formatIndianInteger(intPart)
        val prefix = if (neg) "-" else ""
        val cleanSym = symbol.ifBlank { "₹" }
        return "$prefix$cleanSym$grouped.$decPart"
    }

    private fun formatIndianInteger(digits: String): String {
        if (digits.length <= 3) return digits
        val lastThree = digits.takeLast(3)
        val rest = digits.dropLast(3)
        val sb = StringBuilder()
        var i = rest.length % 2
        if (i > 0) {
            sb.append(rest.substring(0, i))
            sb.append(',')
        }
        while (i < rest.length) {
            sb.append(rest.substring(i, i + 2))
            sb.append(',')
            i += 2
        }
        sb.append(lastThree)
        return sb.toString()
    }

    fun rawAmountKey(amount: Double): String =
        String.format(Locale.US, "%.2f", if (amount.isNaN() || amount.isInfinite()) 0.0 else amount)

    fun formatDate(millis: Long): String =
        SimpleDateFormat("dd/MM/yyyy", Locale.US).format(Date(millis))

    fun formatDateTime(millis: Long): String =
        SimpleDateFormat("dd/MM/yyyy, hh:mm a", Locale.US).format(Date(millis))

    fun formatDuration(durationMinutes: Long, isTamil: Boolean): String {
        val safe = durationMinutes.coerceAtLeast(0L)
        val hrs = safe / 60L
        val mins = safe % 60L
        return if (isTamil) {
            when {
                hrs > 0L && mins > 0L -> "$hrs மணி $mins நிமிடம்"
                hrs > 0L -> "$hrs மணி"
                else -> "$mins நிமிடம்"
            }
        } else {
            when {
                hrs > 0L && mins > 0L -> "${hrs}h ${mins}m"
                hrs > 0L -> if (hrs == 1L) "1 hr" else "$hrs hrs"
                mins == 1L -> "1 min"
                else -> "$mins mins"
            }
        }
    }

    fun stableBillRef(jobId: Long): String =
        ReceiptReferenceFormatter.workBillRef(workspaceId = "", jobId = jobId)

    fun stableBillRef(workspaceId: String, jobId: Long): String =
        ReceiptReferenceFormatter.workBillRef(workspaceId = workspaceId, jobId = jobId)

    fun stablePaymentRef(paymentId: Long): String =
        ReceiptReferenceFormatter.paymentReceiptRef(workspaceId = "", paymentId = paymentId)

    fun stablePaymentRef(workspaceId: String, paymentId: Long): String =
        ReceiptReferenceFormatter.paymentReceiptRef(workspaceId = workspaceId, paymentId = paymentId)

    fun resolveTamilLabels(pref: ReceiptLanguagePreference, appIsTamil: Boolean): Boolean =
        when (pref) {
            ReceiptLanguagePreference.FOLLOW_APP -> appIsTamil
            ReceiptLanguagePreference.ENGLISH -> false
            ReceiptLanguagePreference.TAMIL -> true
        }
}
