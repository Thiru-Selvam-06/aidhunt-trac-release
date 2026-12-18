package com.example.printing

import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PaymentEntity
import org.json.JSONArray
import java.util.UUID
import kotlin.math.ceil

/**
 * Shared builders for all 4 mandatory customer-facing thermal receipts:
 * - Type A: Work Bill (New Entry & Old Entry)
 * - Type B: Customer Collection / Payment Receipt
 * - Type C: Customer Outstanding Dues Slip (read-only)
 * - Type D: Individual Customer Account Statement (Summary & Detailed, read-only)
 *
 * Enforces:
 * - Dynamic business profile verbatim (never appends "Tractor Services" / "Company" / etc.).
 * - Omission of disabled or empty optional fields without blank placeholders.
 * - Mandatory single-line centered footer "Powered by Aidhunt Trac" exactly once per receipt,
 *   preserved verbatim in both English and Tamil modes.
 * - Exact saved financial values with 2-decimal currency precision (never recalculates totals).
 */
object ReceiptDataBuilder {

    fun buildBusinessHeader(
        settings: AppSettingsEntity,
        contentPrefs: ReceiptContentPreferences,
        recordedByFallback: String? = null
    ): BusinessPrintHeader {
        val exactName = settings.businessName.trim()
        val phone = if (contentPrefs.showBusinessPhone) settings.businessPhone.trim().ifBlank { null } else null
        val address = if (contentPrefs.showBusinessAddress) settings.businessAddress.trim().ifBlank { null } else null
        val owner = if (contentPrefs.showOwnerOrRecordedBy) {
            recordedByFallback?.trim()?.ifBlank { null }
                ?: settings.ownerName.trim().ifBlank { null }
        } else null
        val customFooter = if (contentPrefs.showFooterNote) {
            contentPrefs.footerNoteText.trim().ifBlank { null }
        } else null
        return BusinessPrintHeader(
            businessName = exactName,
            businessPhone = phone,
            businessAddress = address,
            ownerOrRecordedBy = owner,
            customFooterNote = customFooter,
            currencySymbol = settings.currency.trim().ifBlank { "₹" }
        )
    }

    fun fromJobEntry(
        job: JobEntryEntity,
        contentPrefs: ReceiptContentPreferences,
        paymentMethod: String? = null,
        additionalCharges: Double = 0.0,
        discountAmount: Double = 0.0
    ): WorkBillReceiptData {
        val showCustomerPhone = contentPrefs.showCustomerPhone
        val cleanPhone = if (showCustomerPhone) job.customerPhone.trim().ifBlank { null } else null
        val cleanRecorder = if (contentPrefs.showOwnerOrRecordedBy) {
            job.addedByPartner.trim().ifBlank { job.operatorName.trim().ifBlank { null } }
        } else null
        val safePaymentMethod = if (job.amountReceived > 0.005) {
            paymentMethod?.trim()?.ifBlank { null }
        } else {
            null
        }
        return WorkBillReceiptData(
            workspaceId = job.workspaceId,
            jobId = job.id,
            billReference = ReceiptFormatters.stableBillRef(job.workspaceId, job.id),
            workDateMillis = job.startTimeMillis.takeIf { it > 0L } ?: job.createdAt,
            recordedAtMillis = job.createdAt,
            isHistoricalOldEntry = job.isHistorical,
            customerName = job.customerName.trim(),
            customerPhone = cleanPhone,
            tractorLabel = job.tractorLabel.trim(),
            workType = job.workType.trim(),
            durationMinutes = job.durationMinutes,
            hourlyRate = job.hourlyRate.takeIf { it > 0.0 },
            additionalCharges = additionalCharges,
            discountAmount = discountAmount,
            totalAmount = job.totalAmount,
            amountReceived = job.amountReceived,
            balanceDue = job.pendingAmount,
            paymentMethod = safePaymentMethod,
            recordedByName = cleanRecorder,
            isSynced = job.isSynced,
            updatedAtMillis = job.updatedAt
        )
    }

    fun fromPaymentEntity(
        payment: PaymentEntity,
        contentPrefs: ReceiptContentPreferences,
        customerPhone: String? = null,
        previousBalance: Double? = null,
        remainingBalance: Double? = null,
        balanceScope: BalanceScope = BalanceScope.CUSTOMER_TOTAL,
        balanceHistoryUnverified: Boolean = (previousBalance == null || remainingBalance == null)
    ): CollectionReceiptData {
        val parsedAllocations = parseAllocations(payment.allocationsJson, payment.workspaceId)
        val againstBill = when {
            parsedAllocations.size == 1 -> parsedAllocations.first().billReference
            payment.jobEntryId > 0L -> ReceiptFormatters.stableBillRef(payment.workspaceId, payment.jobEntryId)
            else -> null
        }
        val cleanRecorder = if (contentPrefs.showOwnerOrRecordedBy) {
            payment.collectorName.trim().ifBlank { payment.collectedByName.trim().ifBlank { null } }
        } else null
        return CollectionReceiptData(
            workspaceId = payment.workspaceId,
            paymentId = payment.id,
            receiptReference = ReceiptFormatters.stablePaymentRef(payment.workspaceId, payment.id),
            collectionDateMillis = payment.collectedAt.takeIf { it > 0L } ?: payment.createdAt,
            customerName = payment.customerName.trim(),
            customerPhone = if (contentPrefs.showCustomerPhone) customerPhone?.trim()?.ifBlank { null } else null,
            againstBillReference = againstBill,
            allocations = parsedAllocations,
            amountReceived = payment.amount,
            paymentMethod = payment.paymentMethod.trim().ifBlank { null },
            previousBalance = previousBalance,
            remainingBalance = remainingBalance,
            balanceScope = balanceScope,
            balanceHistoryUnverified = balanceHistoryUnverified,
            collectedByName = cleanRecorder,
            isSynced = payment.isSynced,
            status = payment.status
        )
    }

    fun parseAllocations(allocationsJson: String, workspaceId: String = ""): List<PaymentAllocationLine> {
        if (allocationsJson.isBlank() || allocationsJson.trim() == "[]") return emptyList()
        return runCatching {
            val arr = JSONArray(allocationsJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val jobId = obj.optLong("jobId", obj.optLong("jobEntryId", 0L))
                    val amount = obj.optDouble("amount", obj.optDouble("allocatedAmount", 0.0))
                    if (jobId > 0L && amount > 0.005) {
                        add(PaymentAllocationLine(ReceiptFormatters.stableBillRef(workspaceId, jobId), amount))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
}

private fun appendBusinessHeader(
    out: MutableList<UnicodeRasterRenderer.RasterElement>,
    header: BusinessPrintHeader,
    title: String,
    copyMode: ReceiptCopyMode,
    isTamil: Boolean,
    isWide: Boolean
) {
    val headingSize = if (isWide) 27f else 23f
    val subSize = if (isWide) 20f else 18f
    val detailSize = if (isWide) 18.5f else 16.5f

    if (header.businessName.isNotBlank()) {
        out.add(UnicodeRasterRenderer.RasterElement.Heading(header.businessName, sizeSp = headingSize, centered = true))
    }
    header.businessPhone?.takeIf { it.isNotBlank() }?.let { phone ->
        out.add(UnicodeRasterRenderer.RasterElement.BodyLine(phone, sizeSp = detailSize, centered = true))
    }
    header.businessAddress?.takeIf { it.isNotBlank() }?.let { address ->
        out.add(UnicodeRasterRenderer.RasterElement.BodyLine(address, sizeSp = detailSize, centered = true))
    }
    out.add(UnicodeRasterRenderer.RasterElement.Spacer(3))
    out.add(UnicodeRasterRenderer.RasterElement.SubHeading(title, sizeSp = subSize, centered = true, bold = true))

    val copyBadge = if (isTamil) copyMode.badgeTa else copyMode.badgeEn
    if (!copyBadge.isNullOrBlank()) {
        out.add(UnicodeRasterRenderer.RasterElement.StatusBadge(copyBadge, sizeSp = detailSize))
    }
    out.add(UnicodeRasterRenderer.RasterElement.Divider(dashed = false))
}

/**
 * Appends optional customer custom footer (separate from software branding)
 * followed by the mandatory single-line centered "Powered by Aidhunt Trac" footer
 * exactly once per complete receipt.
 */
private fun appendMandatoryBrandingFooter(
    out: MutableList<UnicodeRasterRenderer.RasterElement>,
    header: BusinessPrintHeader,
    isOfflinePendingSync: Boolean,
    isTamil: Boolean,
    isWide: Boolean,
    reprintTimestampMillis: Long? = null
) {
    val smallSize = if (isWide) 17.5f else 15.5f
    if (isOfflinePendingSync) {
        out.add(
            UnicodeRasterRenderer.RasterElement.BodyLine(
                text = if (isTamil) "ஆஃப்லைனில் சேமிக்கப்பட்டது"
                else "Saved offline",
                sizeSp = smallSize,
                centered = true
            )
        )
    }
    if (reprintTimestampMillis != null) {
        out.add(
            UnicodeRasterRenderer.RasterElement.BodyLine(
                text = if (isTamil) "மறுஅச்சு: ${ReceiptFormatters.formatDateTime(reprintTimestampMillis)}"
                else "Reprinted: ${ReceiptFormatters.formatDateTime(reprintTimestampMillis)}",
                sizeSp = smallSize,
                centered = true
            )
        )
    }
    header.customFooterNote?.takeIf { it.isNotBlank() }?.let { custom ->
        out.add(UnicodeRasterRenderer.RasterElement.Spacer(3))
        out.add(UnicodeRasterRenderer.RasterElement.BodyLine(custom, sizeSp = smallSize + 0.5f, centered = true))
    }
    out.add(UnicodeRasterRenderer.RasterElement.Spacer(4))
    out.add(
        UnicodeRasterRenderer.RasterElement.BrandingFooter(
            text = UnicodeRasterRenderer.MANDATORY_BRANDING_FOOTER,
            sizeSp = if (isWide) 16.5f else 15f
        )
    )
}

private fun estimatePaperMm(elements: List<UnicodeRasterRenderer.RasterElement>, dpi: Int = 203): Int {
    val approxDots = elements.sumOf { el ->
        when (el) {
            is UnicodeRasterRenderer.RasterElement.Heading -> 34
            is UnicodeRasterRenderer.RasterElement.SubHeading -> 26
            is UnicodeRasterRenderer.RasterElement.TotalRow -> 30
            is UnicodeRasterRenderer.RasterElement.KeyValueRow -> 25
            is UnicodeRasterRenderer.RasterElement.StatusBadge -> 32
            is UnicodeRasterRenderer.RasterElement.BodyLine -> 24
            is UnicodeRasterRenderer.RasterElement.Divider -> 12
            is UnicodeRasterRenderer.RasterElement.AlignmentBar -> 32
            is UnicodeRasterRenderer.RasterElement.Spacer -> el.heightDots
            is UnicodeRasterRenderer.RasterElement.BrandingFooter -> 24
        }
    } + 60 // margins + 2-line feed
    return ceil((approxDots.toDouble() / dpi.coerceAtLeast(180)) * 25.4).toInt().coerceAtLeast(25)
}

/**
 * Receipt Type A — Compact Tractor Work Bill (supports New Entry & Old Entry).
 */
object WorkBillReceiptBuilder {

    fun build(
        header: BusinessPrintHeader,
        data: WorkBillReceiptData,
        paperWidth: PaperWidthMm,
        printableDotsWidth: Int,
        isTamil: Boolean,
        copyMode: ReceiptCopyMode = ReceiptCopyMode.ORIGINAL,
        reprintTimestampMillis: Long? = null
    ): ThermalReceiptDocument {
        val isWide = paperWidth == PaperWidthMm.MM_80
        val bodySize = if (isWide) 20f else if (printableDotsWidth <= 360) 17.5f else 18.5f
        val totalSize = if (isWide) 22.5f else if (printableDotsWidth <= 360) 19.5f else 21f
        val sym = header.currencySymbol

        val elements = mutableListOf<UnicodeRasterRenderer.RasterElement>()
        val title = if (data.isHistoricalOldEntry) {
            if (isTamil) "பழைய வேலை ரசீது" else "WORK BILL (OLD ENTRY)"
        } else {
            if (isTamil) ReceiptType.WORK_BILL.labelTa else ReceiptType.WORK_BILL.labelEn
        }
        appendBusinessHeader(elements, header, title, copyMode, isTamil, isWide)

        elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "ரசீது எண்:" else "Bill:", data.billReference, bodySize, boldValue = true))
        elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "வேலை தேதி:" else "Work Date:", ReceiptFormatters.formatDate(data.workDateMillis), bodySize))
        if (data.isHistoricalOldEntry && data.recordedAtMillis > 0L) {
            elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "பதிவு தேதி:" else "Recorded:", ReceiptFormatters.formatDate(data.recordedAtMillis), bodySize))
        }
        elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "வாடிக்கையாளர்:" else "Customer:", data.customerName, bodySize, boldValue = true))
        data.customerPhone?.takeIf { it.isNotBlank() }?.let { phone ->
            elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "தொலைபேசி:" else "Cust. Phone:", phone, bodySize))
        }
        elements.add(UnicodeRasterRenderer.RasterElement.Divider(dashed = true))

        if (data.tractorLabel.isNotBlank()) {
            elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "டிராக்டர்:" else "Tractor:", data.tractorLabel, bodySize))
        }
        if (data.workType.isNotBlank()) {
            elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "வேலை:" else "Work:", data.workType, bodySize))
        }
        val durationText = data.billingUnitDescription?.takeIf { it.isNotBlank() }
            ?: if (data.durationMinutes > 0L) ReceiptFormatters.formatDuration(data.durationMinutes, isTamil) else null
        if (durationText != null) {
            elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "நேரம் / அளவு:" else "Duration:", durationText, bodySize))
        }
        if (data.hourlyRate != null && data.hourlyRate > 0.0 && data.billingUnitDescription.isNullOrBlank()) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    if (isTamil) "கட்டணம்/மணி:" else "Rate/hr:",
                    ReceiptFormatters.formatCurrency(data.hourlyRate, sym),
                    bodySize
                )
            )
        }
        if (data.additionalCharges > 0.005) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    if (isTamil) "கூடுதல் கட்டணம்:" else "Extra Charges:",
                    ReceiptFormatters.formatCurrency(data.additionalCharges, sym),
                    bodySize
                )
            )
        }
        if (data.discountAmount > 0.005) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    if (isTamil) "தள்ளுபடி:" else "Discount:",
                    "-${ReceiptFormatters.formatCurrency(data.discountAmount, sym)}",
                    bodySize
                )
            )
        }
        elements.add(UnicodeRasterRenderer.RasterElement.Divider(dashed = false))

        elements.add(
            UnicodeRasterRenderer.RasterElement.TotalRow(
                label = if (isTamil) "மொத்தத் தொகை:" else "TOTAL:",
                value = ReceiptFormatters.formatCurrency(data.totalAmount, sym),
                sizeSp = totalSize
            )
        )
        val receivedLabel = if (!data.paymentMethod.isNullOrBlank() && data.amountReceived > 0.005) {
            if (isTamil) "பெற்றது (${data.paymentMethod}):" else "Received (${data.paymentMethod}):"
        } else {
            if (isTamil) "பெற்ற தொகை:" else "Received:"
        }
        elements.add(
            UnicodeRasterRenderer.RasterElement.KeyValueRow(
                label = receivedLabel,
                value = ReceiptFormatters.formatCurrency(data.amountReceived, sym),
                sizeSp = bodySize,
                boldValue = true
            )
        )
        elements.add(
            UnicodeRasterRenderer.RasterElement.TotalRow(
                label = if (isTamil) "நிலுவை:" else "BALANCE DUE:",
                value = ReceiptFormatters.formatCurrency(data.balanceDue, sym),
                sizeSp = totalSize
            )
        )
        elements.add(UnicodeRasterRenderer.RasterElement.Spacer(2))
        elements.add(
            UnicodeRasterRenderer.RasterElement.StatusBadge(
                text = if (isTamil) data.paymentStatusTa else data.paymentStatusEn,
                sizeSp = bodySize - 0.5f
            )
        )

        val recorder = data.recordedByName?.takeIf { it.isNotBlank() } ?: header.ownerOrRecordedBy
        recorder?.let { rec ->
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    label = if (isTamil) "பதிவு செய்தவர்:" else "Recorded By:",
                    value = rec,
                    sizeSp = bodySize - 1f
                )
            )
        }

        appendMandatoryBrandingFooter(
            out = elements,
            header = header,
            isOfflinePendingSync = !data.isSynced,
            isTamil = isTamil,
            isWide = isWide,
            reprintTimestampMillis = reprintTimestampMillis
        )

        val dots = printableDotsWidth.coerceIn(paperWidth.minCalibratedDots, paperWidth.maxCalibratedDots)
        return ThermalReceiptDocument(
            documentId = UUID.randomUUID().toString(),
            workspaceId = data.workspaceId,
            transactionKey = "WORK_BILL:${data.workspaceId}:${data.jobId}",
            receiptType = ReceiptType.WORK_BILL,
            receiptReference = data.billReference,
            copyMode = copyMode,
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamilLabels = isTamil,
            isOfflinePendingSync = !data.isSynced,
            recordFingerprint = data.recordFingerprint(),
            generatedAtMillis = System.currentTimeMillis(),
            estimatedPaperMm = estimatePaperMm(elements, paperWidth.typicalDpi),
            elements = elements
        )
    }
}

/**
 * Receipt Type B — Customer Collection / Payment Receipt.
 */
object CollectionReceiptBuilder {

    fun build(
        header: BusinessPrintHeader,
        data: CollectionReceiptData,
        paperWidth: PaperWidthMm,
        printableDotsWidth: Int,
        isTamil: Boolean,
        copyMode: ReceiptCopyMode = ReceiptCopyMode.ORIGINAL,
        reprintTimestampMillis: Long? = null
    ): ThermalReceiptDocument {
        val isWide = paperWidth == PaperWidthMm.MM_80
        val bodySize = if (isWide) 20f else if (printableDotsWidth <= 360) 17.5f else 18.5f
        val totalSize = if (isWide) 22.5f else if (printableDotsWidth <= 360) 19.5f else 21f
        val sym = header.currencySymbol

        val elements = mutableListOf<UnicodeRasterRenderer.RasterElement>()
        appendBusinessHeader(
            elements,
            header,
            if (isTamil) ReceiptType.COLLECTION_RECEIPT.labelTa else ReceiptType.COLLECTION_RECEIPT.labelEn,
            copyMode,
            isTamil,
            isWide
        )

        elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "ரசீது எண்:" else "Receipt:", data.receiptReference, bodySize, boldValue = true))
        elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "வசூல் தேதி:" else "Date:", ReceiptFormatters.formatDate(data.collectionDateMillis), bodySize))
        elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "வாடிக்கையாளர்:" else "Customer:", data.customerName, bodySize, boldValue = true))
        data.customerPhone?.takeIf { it.isNotBlank() }?.let { phone ->
            elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "தொலைபேசி:" else "Cust. Phone:", phone, bodySize))
        }

        if (data.allocations.size > 1) {
            elements.add(UnicodeRasterRenderer.RasterElement.Divider(dashed = true))
            elements.add(
                UnicodeRasterRenderer.RasterElement.BodyLine(
                    text = if (isTamil) "பகிர்வு விவரம் (${data.allocations.size} வேலைகள்):"
                    else "Allocated Across ${data.allocations.size} Bills:",
                    sizeSp = bodySize - 0.5f,
                    bold = true
                )
            )
            data.allocations.forEach { alloc ->
                elements.add(
                    UnicodeRasterRenderer.RasterElement.KeyValueRow(
                        label = alloc.billReference,
                        value = ReceiptFormatters.formatCurrency(alloc.allocatedAmount, sym),
                        sizeSp = bodySize - 0.5f
                    )
                )
            }
        } else if (!data.againstBillReference.isNullOrBlank()) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    if (isTamil) "வேலை ரசீது:" else "Against Bill:",
                    data.againstBillReference,
                    bodySize
                )
            )
        }

        elements.add(UnicodeRasterRenderer.RasterElement.Divider(dashed = false))

        // Show compact customer-friendly balance scope
        val compactScopeText = when (data.balanceScope) {
            BalanceScope.CUSTOMER_TOTAL -> if (isTamil) "வாடிக்கையாளர் நிலுவை" else "Customer Balance"
            BalanceScope.SINGLE_JOB -> if (isTamil) "வேலை நிலுவை" else "Job Balance"
            BalanceScope.SELECTED_JOBS -> if (isTamil) "தேர்ந்தெடுத்த வேலைகள்" else "Selected Jobs"
            BalanceScope.PERIOD_ACTIVITY -> if (isTamil) "கால நிலுவை" else "Period Balance"
        }
        elements.add(
            UnicodeRasterRenderer.RasterElement.BodyLine(
                text = compactScopeText,
                sizeSp = bodySize - 1.5f
            )
        )

        if (data.previousBalance != null && !data.balanceHistoryUnverified) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    if (isTamil) "முந்தைய நிலுவை:" else "Previous Due:",
                    ReceiptFormatters.formatCurrency(data.previousBalance, sym),
                    bodySize
                )
            )
        }

        elements.add(
            UnicodeRasterRenderer.RasterElement.TotalRow(
                label = if (isTamil) "பெற்ற தொகை:" else "RECEIVED:",
                value = ReceiptFormatters.formatCurrency(data.amountReceived, sym),
                sizeSp = totalSize
            )
        )

        data.paymentMethod?.takeIf { it.isNotBlank() }?.let { method ->
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    if (isTamil) "முறை:" else "Method:",
                    method,
                    bodySize
                )
            )
        }

        if (data.remainingBalance != null && !data.balanceHistoryUnverified) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.TotalRow(
                    label = if (isTamil) "மீதமுள்ள நிலுவை:" else "BALANCE DUE:",
                    value = ReceiptFormatters.formatCurrency(data.remainingBalance, sym),
                    sizeSp = totalSize
                )
            )
        } else if (data.balanceHistoryUnverified) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.BodyLine(
                    text = if (isTamil) "முந்தைய நிலுவை விவரம் கிடைக்கவில்லை"
                    else "Historical balance unavailable",
                    sizeSp = bodySize - 1.5f
                )
            )
        }

        if (data.status.equals("REVERSED", ignoreCase = true)) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.StatusBadge(
                    text = if (isTamil) "ரத்து செய்யப்பட்ட வசூல் (REVERSED)" else "REVERSED PAYMENT",
                    sizeSp = bodySize - 0.5f
                )
            )
        }

        val collector = data.collectedByName?.takeIf { it.isNotBlank() } ?: header.ownerOrRecordedBy
        collector?.let { col ->
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    if (isTamil) "வசூலித்தவர்:" else "Collected By:",
                    col,
                    bodySize - 1f
                )
            )
        }

        appendMandatoryBrandingFooter(
            out = elements,
            header = header,
            isOfflinePendingSync = !data.isSynced,
            isTamil = isTamil,
            isWide = isWide,
            reprintTimestampMillis = reprintTimestampMillis
        )

        val dots = printableDotsWidth.coerceIn(paperWidth.minCalibratedDots, paperWidth.maxCalibratedDots)
        return ThermalReceiptDocument(
            documentId = UUID.randomUUID().toString(),
            workspaceId = data.workspaceId,
            transactionKey = "PAYMENT:${data.workspaceId}:${data.paymentId}",
            receiptType = ReceiptType.COLLECTION_RECEIPT,
            receiptReference = data.receiptReference,
            copyMode = copyMode,
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamilLabels = isTamil,
            isOfflinePendingSync = !data.isSynced,
            recordFingerprint = data.recordFingerprint(),
            generatedAtMillis = System.currentTimeMillis(),
            estimatedPaperMm = estimatePaperMm(elements, paperWidth.typicalDpi),
            elements = elements
        )
    }
}

/**
 * Receipt Type C — Customer Outstanding Dues Slip (strictly read-only statement, not a payment receipt).
 */
object CustomerDuesReceiptBuilder {

    fun build(
        header: BusinessPrintHeader,
        data: CustomerDuesReceiptData,
        paperWidth: PaperWidthMm,
        printableDotsWidth: Int,
        isTamil: Boolean
    ): ThermalReceiptDocument {
        val isWide = paperWidth == PaperWidthMm.MM_80
        val bodySize = if (isWide) 20f else if (printableDotsWidth <= 360) 17.5f else 18.5f
        val totalSize = if (isWide) 22.5f else if (printableDotsWidth <= 360) 19.5f else 21f
        val sym = header.currencySymbol

        val elements = mutableListOf<UnicodeRasterRenderer.RasterElement>()
        appendBusinessHeader(
            elements,
            header,
            if (isTamil) ReceiptType.CUSTOMER_DUES_SLIP.labelTa else ReceiptType.CUSTOMER_DUES_SLIP.labelEn,
            ReceiptCopyMode.ORIGINAL,
            isTamil,
            isWide
        )

        elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "வாடிக்கையாளர்:" else "Customer:", data.customerName, bodySize, boldValue = true))
        data.customerPhone?.takeIf { it.isNotBlank() }?.let { phone ->
            elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "தொலைபேசி:" else "Cust. Phone:", phone, bodySize))
        }
        elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "நிலவர தேதி:" else "As of:", ReceiptFormatters.formatDate(data.asOfDateMillis), bodySize))
        elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "வகை:" else "Scope:", data.scopeDescription, bodySize - 1f))
        elements.add(UnicodeRasterRenderer.RasterElement.Divider(dashed = true))

        if (data.unpaidItems.isEmpty()) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.BodyLine(
                    text = if (isTamil) "நிலுவையில் உள்ள வேலைகள் இல்லை." else "No pending unpaid jobs.",
                    sizeSp = bodySize,
                    centered = true
                )
            )
        } else {
            data.unpaidItems.forEach { item ->
                val leftText = buildString {
                    append(ReceiptFormatters.formatDate(item.jobDateMillis))
                    if (!item.billReference.isNullOrBlank()) {
                        append(" ")
                        append(item.billReference)
                    }
                    if (item.isPendingSync) append("*")
                }
                elements.add(
                    UnicodeRasterRenderer.RasterElement.KeyValueRow(
                        label = leftText,
                        value = ReceiptFormatters.formatCurrency(item.outstandingAmount, sym),
                        sizeSp = bodySize - 0.5f,
                        boldValue = true
                    )
                )
            }
        }

        elements.add(UnicodeRasterRenderer.RasterElement.Divider(dashed = false))
        elements.add(
            UnicodeRasterRenderer.RasterElement.KeyValueRow(
                if (isTamil) "நிலுவை வேலைகள்:" else "Pending Jobs:",
                data.unpaidItems.size.toString(),
                bodySize
            )
        )
        elements.add(
            UnicodeRasterRenderer.RasterElement.TotalRow(
                label = if (isTamil) "மொத்த நிலுவை:" else "TOTAL OUTSTANDING:",
                value = ReceiptFormatters.formatCurrency(data.totalOutstanding, sym),
                sizeSp = totalSize
            )
        )
        elements.add(
            UnicodeRasterRenderer.RasterElement.BodyLine(
                text = if (isTamil) "குறிப்பு: இது நிலுவை விவரம் மட்டுமே; பண வசூல் ரசீது அல்ல."
                else "Not a payment receipt.",
                sizeSp = bodySize - 1.5f,
                bold = true,
                centered = true
            )
        )
        if (data.hasPendingOrUnverifiedItems) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.BodyLine(
                    text = data.disclosureNote?.takeIf { it.isNotBlank() }
                        ?: if (isTamil) "* ஆஃப்லைனில் சேமிக்கப்பட்ட பதிவுகள் உள்ளன."
                        else "* Includes records saved offline.",
                    sizeSp = bodySize - 2f,
                    centered = true
                )
            )
        }

        appendMandatoryBrandingFooter(
            out = elements,
            header = header,
            isOfflinePendingSync = false,
            isTamil = isTamil,
            isWide = isWide
        )

        val dots = printableDotsWidth.coerceIn(paperWidth.minCalibratedDots, paperWidth.maxCalibratedDots)
        return ThermalReceiptDocument(
            documentId = UUID.randomUUID().toString(),
            workspaceId = data.workspaceId,
            transactionKey = "DUES:${data.workspaceId}:${data.customerName}:${data.generatedAtMillis}",
            receiptType = ReceiptType.CUSTOMER_DUES_SLIP,
            receiptReference = "DUES-${ReceiptFormatters.formatDate(data.asOfDateMillis)}",
            copyMode = ReceiptCopyMode.ORIGINAL,
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamilLabels = isTamil,
            isOfflinePendingSync = data.hasPendingOrUnverifiedItems,
            recordFingerprint = "DUES|${data.customerName}|${data.unpaidItems.size}|${ReceiptFormatters.rawAmountKey(data.totalOutstanding)}",
            generatedAtMillis = data.generatedAtMillis,
            estimatedPaperMm = estimatePaperMm(elements, paperWidth.typicalDpi),
            elements = elements
        )
    }
}

/**
 * Receipt Type D — Individual Customer Account Statement (Summary & Detailed, read-only).
 */
object CustomerStatementReceiptBuilder {

    fun build(
        header: BusinessPrintHeader,
        data: CustomerStatementReceiptData,
        paperWidth: PaperWidthMm,
        printableDotsWidth: Int,
        isTamil: Boolean
    ): ThermalReceiptDocument {
        val isWide = paperWidth == PaperWidthMm.MM_80
        val bodySize = if (isWide) 19.5f else if (printableDotsWidth <= 360) 17f else 18f
        val totalSize = if (isWide) 22f else if (printableDotsWidth <= 360) 19.5f else 20.5f
        val sym = header.currencySymbol

        val elements = mutableListOf<UnicodeRasterRenderer.RasterElement>()
        appendBusinessHeader(
            elements,
            header,
            if (isTamil) ReceiptType.CUSTOMER_ACCOUNT_STATEMENT.labelTa else ReceiptType.CUSTOMER_ACCOUNT_STATEMENT.labelEn,
            ReceiptCopyMode.ORIGINAL,
            isTamil,
            isWide
        )

        elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "வாடிக்கையாளர்:" else "Customer:", data.customerName, bodySize, boldValue = true))
        data.customerPhone?.takeIf { it.isNotBlank() }?.let { phone ->
            elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "தொலைபேசி:" else "Cust. Phone:", phone, bodySize))
        }
        elements.add(UnicodeRasterRenderer.RasterElement.KeyValueRow(if (isTamil) "காலம்:" else "Period:", data.periodLabel, bodySize))
        elements.add(
            UnicodeRasterRenderer.RasterElement.KeyValueRow(
                if (isTamil) "முறை:" else "Mode:",
                if (isTamil) data.statementMode.labelTa else data.statementMode.labelEn,
                bodySize - 1f
            )
        )
        elements.add(UnicodeRasterRenderer.RasterElement.Divider(dashed = false))

        // Opening balance (never fabricated)
        if (data.openingBalance != null && !data.openingBalanceUnverified) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    if (isTamil) "தொடக்க நிலுவை:" else "Opening Bal:",
                    ReceiptFormatters.formatCurrency(data.openingBalance, sym),
                    bodySize
                )
            )
        } else if (data.openingBalanceUnverified) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    if (isTamil) "தொடக்க நிலுவை:" else "Opening Bal:",
                    if (isTamil) "சரிபார்க்கப்படவில்லை" else "Unverified",
                    bodySize - 0.5f
                )
            )
        }

        // Period activity summary (clearly separated from lifetime closing balance)
        elements.add(
            UnicodeRasterRenderer.RasterElement.KeyValueRow(
                if (isTamil) "கால வேலை மொத்தம்:" else "Period Billed:",
                ReceiptFormatters.formatCurrency(data.periodTotalBilled, sym),
                bodySize
            )
        )
        elements.add(
            UnicodeRasterRenderer.RasterElement.KeyValueRow(
                if (isTamil) "கால வசூல் மொத்தம்:" else "Period Collected:",
                ReceiptFormatters.formatCurrency(data.periodTotalCollected, sym),
                bodySize
            )
        )

        // Detailed mode: include ALL eligible entries without silently dropping any
        if (data.statementMode == ReceiptStatementMode.DETAILED && data.entries.isNotEmpty()) {
            elements.add(UnicodeRasterRenderer.RasterElement.Divider(dashed = true))
            elements.add(
                UnicodeRasterRenderer.RasterElement.BodyLine(
                    text = if (isTamil) "பரிவர்த்தனை விவரம் (${data.entries.size}):" else "Transactions (${data.entries.size}):",
                    sizeSp = bodySize - 0.5f,
                    bold = true
                )
            )
            data.entries.forEach { entry ->
                val dateAndRef = "${ReceiptFormatters.formatDate(entry.dateMillis)} ${entry.reference}".trim()
                val amountText = when {
                    entry.debitWorkAmount > 0.005 -> "+${ReceiptFormatters.formatCurrency(entry.debitWorkAmount, sym)}"
                    entry.creditPaymentAmount > 0.005 -> "-${ReceiptFormatters.formatCurrency(entry.creditPaymentAmount, sym)}"
                    else -> ReceiptFormatters.formatCurrency(0.0, sym)
                }
                elements.add(
                    UnicodeRasterRenderer.RasterElement.KeyValueRow(
                        label = dateAndRef,
                        value = amountText,
                        sizeSp = bodySize - 1f,
                        boldValue = true
                    )
                )
                if (entry.description.isNotBlank()) {
                    elements.add(
                        UnicodeRasterRenderer.RasterElement.BodyLine(
                            text = if (entry.isPendingSync) "${entry.description} *" else entry.description,
                            sizeSp = bodySize - 2f
                        )
                    )
                }
            }
        } else {
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    if (isTamil) "மொத்த பதிவுகள்:" else "Entries in Period:",
                    data.entries.size.toString(),
                    bodySize - 0.5f
                )
            )
        }

        elements.add(UnicodeRasterRenderer.RasterElement.Divider(dashed = false))
        if (data.closingOutstandingBalance != null && !data.closingBalanceUnverified) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.BodyLine(
                    text = if (isTamil) "நிலுவை வகை: ${data.closingBalanceScope.labelTa}" else "Balance Scope: ${data.closingBalanceScope.labelEn}",
                    sizeSp = bodySize - 2f
                )
            )
            elements.add(
                UnicodeRasterRenderer.RasterElement.TotalRow(
                    label = if (isTamil) "இறுதி நிலுவை:" else "CLOSING DUE:",
                    value = ReceiptFormatters.formatCurrency(data.closingOutstandingBalance, sym),
                    sizeSp = totalSize
                )
            )
        } else {
            elements.add(
                UnicodeRasterRenderer.RasterElement.KeyValueRow(
                    if (isTamil) "இறுதி நிலுவை:" else "Closing Due:",
                    if (isTamil) "சரிபார்க்கப்படவில்லை" else "Unverified",
                    bodySize
                )
            )
        }

        val anyPending = data.entries.any { it.isPendingSync }
        if (anyPending) {
            elements.add(
                UnicodeRasterRenderer.RasterElement.BodyLine(
                    text = if (isTamil) "* ஆஃப்லைனில் சேமிக்கப்பட்டது" else "* Saved offline",
                    sizeSp = bodySize - 2f,
                    centered = true
                )
            )
        }

        appendMandatoryBrandingFooter(
            out = elements,
            header = header,
            isOfflinePendingSync = false,
            isTamil = isTamil,
            isWide = isWide
        )

        val dots = printableDotsWidth.coerceIn(paperWidth.minCalibratedDots, paperWidth.maxCalibratedDots)
        return ThermalReceiptDocument(
            documentId = UUID.randomUUID().toString(),
            workspaceId = data.workspaceId,
            transactionKey = "STMT:${data.workspaceId}:${data.customerName}:${data.periodLabel}:${data.statementMode.name}",
            receiptType = ReceiptType.CUSTOMER_ACCOUNT_STATEMENT,
            receiptReference = "STMT-${ReceiptFormatters.formatDate(data.generatedAtMillis)}",
            copyMode = ReceiptCopyMode.ORIGINAL,
            paperWidth = paperWidth,
            printableDotsWidth = dots,
            isTamilLabels = isTamil,
            isOfflinePendingSync = anyPending,
            recordFingerprint = "STMT|${data.customerName}|${data.periodLabel}|${data.entries.size}|${
                ReceiptFormatters.rawAmountKey(data.periodTotalBilled)
            }|${ReceiptFormatters.rawAmountKey(data.periodTotalCollected)}",
            generatedAtMillis = data.generatedAtMillis,
            estimatedPaperMm = estimatePaperMm(elements, paperWidth.typicalDpi),
            elements = elements
        )
    }
}
