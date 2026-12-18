package com.example.ui.screens.report

import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PaymentEntity
import org.json.JSONArray
import java.math.BigDecimal

internal data class CollectionHistoryEvent(val payment: PaymentEntity, val amount: Double)
internal data class CollectionJobHistory(
    val key: String,
    val jobId: Long?,
    val job: JobEntryEntity?,
    val events: List<CollectionHistoryEvent>,
    val allocationNeedsReview: Boolean = false
)

/** History cards require a retained source job; stored receipts and reversals remain audit data. */
internal fun visibleCollectionJobHistory(groups: List<CollectionJobHistory>): List<CollectionJobHistory> =
    groups.filter { it.job != null && it.events.isNotEmpty() }

/** One projection for report history and cash balances; explicit receipts are never counted twice. */
internal fun reconciledLegacyReceiptJobs(workspaceId: String, payments: List<PaymentEntity>, jobs: List<JobEntryEntity>): List<JobEntryEntity> {
    if (workspaceId.isBlank()) return emptyList()
    val history = collectionJobHistory(workspaceId, payments, jobs)
    val represented = history.filter { it.jobId != null }.associate { group ->
        group.jobId to group.events.filter { it.payment.status == "ACTIVE" }.sumOf { it.amount }
    }
    val ambiguous = history.filter { it.jobId == null }.flatMap { it.events }
        .map { it.payment.customerId }.filter { it > 0 }.toSet()
    return jobs.filter { it.workspaceId == workspaceId && it.amountReceived > 0 }.mapNotNull { job ->
        if (job.customerId in ambiguous) null else (job.amountReceived - (represented[job.id] ?: 0.0))
            .takeIf { it > 0.000001 }?.let { job.copy(amountReceived = it) }
    }
}

internal fun recordedLegacyPaymentMethod(notes: String): String = when {
    notes.contains("UPI", true) || notes.contains("GPay", true) -> "UPI / GPay"
    notes.contains("Bank", true) || notes.contains("Transfer", true) -> "Bank Transfer"
    notes.contains("Cheque", true) -> "Cheque"
    notes.contains("Cash", true) -> "Cash"
    else -> "Method not recorded"
}

/** Read-only presentation projection. No payment, allocation, or Entry balance is mutated.
 * Missing/invalid relationships stay separate rather than grouping unrelated customer payments.
 */
internal fun collectionJobHistory(
    workspaceId: String,
    payments: List<PaymentEntity>,
    jobs: List<JobEntryEntity>
): List<CollectionJobHistory> {
    if (workspaceId.isBlank()) return emptyList()
    val scopedJobs = jobs.filter { it.workspaceId == workspaceId }.associateBy { it.id }
    data class Projected(val jobId: Long?, val event: CollectionHistoryEvent, val invalid: Boolean)
    val projected = payments.filter { it.workspaceId == workspaceId }.distinctBy { it.id }.flatMap { payment ->
        val allocations = runCatching {
            val array = JSONArray(payment.allocationsJson)
            (0 until array.length()).map { index ->
                val row = array.getJSONObject(index)
                // Parse the decimal identifier directly, never through Double (IDs exceed 2^53).
                val id = row.get("jobId").toString().toLong()
                val amount = BigDecimal(row.get("amount").toString())
                require(id > 0 && amount > BigDecimal.ZERO)
                id to amount
            }.also { rows ->
                if (rows.isNotEmpty()) {
                    require(rows.map { it.first }.distinct().size == rows.size)
                    // Stored amounts are Doubles; tolerate representation noise, not missing money.
                    require((rows.fold(BigDecimal.ZERO) { sum, row -> sum + row.second } - BigDecimal.valueOf(payment.amount)).abs() <= BigDecimal("0.000001"))
                    require(payment.jobEntryId <= 0 || rows.any { it.first == payment.jobEntryId })
                }
            }
        }.getOrNull()
        when {
            allocations == null -> listOf(Projected(null, CollectionHistoryEvent(payment, payment.amount), true))
            allocations.isNotEmpty() -> allocations.map { (id, amount) -> Projected(id, CollectionHistoryEvent(payment, amount.toDouble()), false) }
            else -> listOf(Projected(payment.jobEntryId.takeIf { it > 0 }, CollectionHistoryEvent(payment, payment.amount), false))
        }
    }
    return projected.groupBy { it.jobId?.let { id -> "$workspaceId:job:$id" } ?: "$workspaceId:unlinked:${it.event.payment.id}" }
        .map { (key, rows) ->
            val id = rows.first().jobId
            CollectionJobHistory(key, id, id?.let(scopedJobs::get),
                rows.map { it.event }.sortedWith(compareBy({ it.payment.collectedAt }, { it.payment.id })), rows.any { it.invalid })
        }.sortedWith(compareByDescending<CollectionJobHistory> { it.events.maxOf { event -> event.payment.collectedAt } }.thenBy { it.key })
}

internal enum class CollectionSort(val english: String, val tamil: String) {
    NEWEST("Date — Newest First", "தேதி — புதியவை முதலில்"),
    OLDEST("Date — Oldest First", "தேதி — பழையவை முதலில்"),
    HIGHEST("Amount Collected — High to Low", "வசூல் தொகை — அதிகத்திலிருந்து குறைவு"),
    LOWEST("Amount Collected — Low to High", "வசூல் தொகை — குறைவிலிருந்து அதிகம்");

    fun label(isTamil: Boolean): String = if (isTamil) tamil else english
}

internal fun sortCollectionHistory(
    groups: List<CollectionJobHistory>,
    matching: Map<String, List<PaymentDisplayModel>>,
    order: CollectionSort
): List<CollectionJobHistory> {
    data class MatchedGroup(val group: CollectionJobHistory, val latest: Long?, val amount: BigDecimal)
    val filtered = groups.mapNotNull { group ->
        val rows = matching[group.key]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        MatchedGroup(group, rows.maxOf { it.collectedAt }.takeIf { it > 0 },
            rows.fold(BigDecimal.ZERO) { total, row -> total + BigDecimal.valueOf(row.amount.takeIf { it.isFinite() } ?: 0.0) })
    }
    val datedFirst = compareBy<MatchedGroup> { it.latest == null }
    val comparator = when (order) {
        CollectionSort.NEWEST -> datedFirst.thenByDescending { it.latest }
        CollectionSort.OLDEST -> datedFirst.thenBy { it.latest }
        CollectionSort.HIGHEST -> compareByDescending { it.amount }
        CollectionSort.LOWEST -> compareBy { it.amount }
    }
    return filtered.sortedWith(comparator.thenBy { it.group.key }).map { it.group }
}

enum class CollectionViewMode(val labelEn: String, val labelTa: String) {
    BY_CUSTOMER("By Customer", "வாடிக்கையாளர் வாரியாக"),
    BY_JOB("By Job", "வேலை வாரியாக");

    fun label(isTamil: Boolean): String = if (isTamil) labelTa else labelEn
}

data class CustomerCollectionTimelineItem(
    val payment: PaymentEntity,
    val displayAmount: Double,
    val linkedJobCount: Int,
    val shortRef: String
)

data class CustomerCollectionGroup(
    val key: String,
    val workspaceId: String,
    val customerId: Long?,
    val customerName: String,
    val totalBilled: Double,
    val totalCollectedAllTime: Double,
    val matchingCollected: Double,
    val remainingDue: Double,
    val jobCount: Int,
    val latestCollectedAt: Long,
    val timelineOldestFirst: List<CustomerCollectionTimelineItem>
)

/**
 * Formats a collection timestamp truthfully in IST:
 * - Date-only picker records (IST 00:00:00 midnight where no explicit time-of-day was recorded)
 *   display date-only ("14 Dec 2026") and NEVER invent "12:00 AM".
 * - Genuine timed timestamps display "14 Dec 2026, 02:35 PM".
 */
internal fun formatTruthfulCollectionDate(
    collectedAtMillis: Long,
    createdAtMillis: Long = 0L,
    isTamil: Boolean = false
): String {
    if (collectedAtMillis <= 0L) {
        return if (isTamil) "தேதி பதிவு செய்யப்படவில்லை" else "Date not recorded"
    }
    val tz = java.util.TimeZone.getTimeZone("Asia/Kolkata")
    val cal = java.util.Calendar.getInstance(tz).apply { timeInMillis = collectedAtMillis }
    val isExactMidnight = cal.get(java.util.Calendar.HOUR_OF_DAY) == 0 &&
        cal.get(java.util.Calendar.MINUTE) == 0 &&
        cal.get(java.util.Calendar.SECOND) == 0
    val createdIsNotMidnight = if (createdAtMillis > 0L) {
        val cCal = java.util.Calendar.getInstance(tz).apply { timeInMillis = createdAtMillis }
        cCal.get(java.util.Calendar.HOUR_OF_DAY) != 0 || cCal.get(java.util.Calendar.MINUTE) != 0
    } else {
        true
    }
    val pattern = if (isExactMidnight && createdIsNotMidnight) "dd MMM yyyy" else "dd MMM yyyy, hh:mm a"
    return java.text.SimpleDateFormat(pattern, java.util.Locale.ENGLISH).apply {
        timeZone = tz
    }.format(java.util.Date(collectedAtMillis))
}

/**
 * Groups collections strictly by canonical `(workspaceId, customerId)` identity.
 * - Never merges distinct customers by name or phone alone.
 * - Unlinked / missing `customerId <= 0` payments remain isolated per payment.
 * - Deduplicates multi-job split payments by `payment.id` so each payment counts ONCE.
 * - Orders customer cards latest-collection-first and payments oldest-first within each card.
 */
internal fun collectionCustomerHistory(
    workspaceId: String,
    payments: List<PaymentEntity>,
    jobs: List<JobEntryEntity>,
    sortOrder: CollectionSort = CollectionSort.NEWEST
): List<CustomerCollectionGroup> {
    if (workspaceId.isBlank()) return emptyList()
    val scopedJobs = jobs.filter {
        it.workspaceId == workspaceId && !com.example.ui.util.FinancialCalculationEngine.isSyntheticPayment(it)
    }
    val jobsById = scopedJobs.associateBy { it.id }
    val jobsByCustomerId = scopedJobs.filter { it.customerId > 0L }.groupBy { it.customerId }

    val uniquePayments = payments
        .filter { it.workspaceId == workspaceId }
        .distinctBy { it.id }

    fun resolveCustomerId(p: PaymentEntity): Long? {
        if (p.customerId > 0L) return p.customerId
        val linkedJob = jobsById[p.jobEntryId]
        return linkedJob?.customerId?.takeIf { it > 0L }
    }

    fun linkedJobCount(p: PaymentEntity): Int {
        val allocCount = runCatching { JSONArray(p.allocationsJson).length() }.getOrDefault(0)
        return when {
            allocCount > 0 -> allocCount
            p.jobEntryId > 0L -> 1
            else -> 0
        }
    }

    val grouped = uniquePayments.groupBy { p ->
        val cid = resolveCustomerId(p)
        if (cid != null) "$workspaceId:customer:$cid" else "$workspaceId:unlinked_payment:${p.id}"
    }

    val groups = grouped.map { (key, custPayments) ->
        val cid = resolveCustomerId(custPayments.first())
        val custJobs = if (cid != null) jobsByCustomerId[cid].orEmpty() else emptyList()
        val displayName = custJobs.firstOrNull { it.customerName.isNotBlank() }?.customerName
            ?: custPayments.firstOrNull { it.customerName.isNotBlank() }?.customerName
            ?: "Customer"
        val totalBilled = com.example.ui.util.roundMoney(custJobs.sumOf { it.totalAmount })
        val totalJobReceived = com.example.ui.util.roundMoney(custJobs.sumOf { it.amountReceived })
        val matchingCollected = com.example.ui.util.roundMoney(
            custPayments.filter { it.status.equals("ACTIVE", true) }.sumOf { it.amount }
        )
        val remainingDue = if (custJobs.isNotEmpty()) {
            com.example.ui.util.roundMoney(custJobs.sumOf { maxOf(0.0, it.pendingAmount) })
        } else {
            0.0
        }
        val latestTs = custPayments.maxOfOrNull { it.collectedAt } ?: 0L
        val timeline = custPayments
            .sortedWith(compareBy<PaymentEntity> { it.collectedAt.takeIf { ts -> ts > 0L } ?: Long.MAX_VALUE }.thenBy { it.id })
            .map { p ->
                CustomerCollectionTimelineItem(
                    payment = p,
                    displayAmount = com.example.ui.util.roundMoney(p.amount),
                    linkedJobCount = linkedJobCount(p),
                    shortRef = if (p.id > 0L) {
                        com.example.printing.ReceiptReferenceFormatter.paymentReceiptRef(workspaceId, p.id)
                    } else {
                        com.example.printing.ReceiptReferenceFormatter.workBillRef(workspaceId, -p.id)
                    }
                )
            }

        CustomerCollectionGroup(
            key = key,
            workspaceId = workspaceId,
            customerId = cid,
            customerName = displayName,
            totalBilled = totalBilled,
            totalCollectedAllTime = maxOf(totalJobReceived, matchingCollected),
            matchingCollected = matchingCollected,
            remainingDue = remainingDue,
            jobCount = custJobs.size,
            latestCollectedAt = latestTs,
            timelineOldestFirst = timeline
        )
    }

    val comparator = when (sortOrder) {
        CollectionSort.NEWEST -> compareBy<CustomerCollectionGroup> { it.latestCollectedAt <= 0L }
            .thenByDescending { it.latestCollectedAt }
        CollectionSort.OLDEST -> compareBy<CustomerCollectionGroup> { it.latestCollectedAt <= 0L }
            .thenBy { it.latestCollectedAt }
        CollectionSort.HIGHEST -> compareByDescending<CustomerCollectionGroup> { it.matchingCollected }
        CollectionSort.LOWEST -> compareBy<CustomerCollectionGroup> { it.matchingCollected }
    }
    return groups.sortedWith(comparator.thenBy { it.key })
}

