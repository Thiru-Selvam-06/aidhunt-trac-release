package com.example.printing

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Private, device-local storage for print-attempt history and original receipt fingerprints.
 *
 * Design guarantees:
 * - Zero Room v24 database changes or migrations.
 * - Scoped by workspaceId so one workspace never sees another's print history.
 * - Stores only non-sensitive metadata & structural fingerprints (never uploads or writes public files).
 * - Resolves accurate reprint classification:
 *   - DUPLICATE_COPY when record matches original printed fingerprint.
 *   - REVISED_COPY when record was edited after original print.
 *   - CURRENT_RECORD_COPY when no original local print snapshot exists on this device.
 */
class PrintAttemptStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun recordAttempt(attempt: PrintAttemptRecord) {
        val current = loadAttempts(attempt.workspaceId).toMutableList()
        current.add(0, attempt)
        val trimmed = current.take(MAX_RECORDS_PER_WORKSPACE)
        val arr = JSONArray()
        trimmed.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("workspaceId", r.workspaceId)
                    put("transactionKey", r.transactionKey)
                    put("receiptReference", r.receiptReference)
                    put("receiptType", r.receiptType.name)
                    put("printerAddress", r.printerAddress)
                    put("printerName", r.printerName)
                    put("timestampMillis", r.timestampMillis)
                    put("outcomeLabel", r.outcomeLabel)
                    put("isReprint", r.isReprint)
                    put("copyMode", r.copyMode.name)
                    put("recordFingerprint", r.recordFingerprint)
                }
            )
        }
        prefs.edit().putString(attemptsKey(attempt.workspaceId), arr.toString()).apply()

        // Save first original fingerprint for duplicate vs revised detection
        if (!attempt.isReprint && attempt.outcomeLabel == OUTCOME_SENT) {
            val snapKey = snapshotKey(attempt.workspaceId, attempt.transactionKey)
            if (!prefs.contains(snapKey)) {
                prefs.edit().putString(snapKey, attempt.recordFingerprint).apply()
            }
        }
    }

    fun loadAttempts(workspaceId: String): List<PrintAttemptRecord> {
        val raw = prefs.getString(attemptsKey(workspaceId), null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val type = runCatching { ReceiptType.valueOf(obj.optString("receiptType")) }.getOrNull() ?: continue
                    val copy = runCatching { ReceiptCopyMode.valueOf(obj.optString("copyMode")) }.getOrDefault(ReceiptCopyMode.ORIGINAL)
                    add(
                        PrintAttemptRecord(
                            workspaceId = obj.optString("workspaceId"),
                            transactionKey = obj.optString("transactionKey"),
                            receiptReference = obj.optString("receiptReference"),
                            receiptType = type,
                            printerAddress = obj.optString("printerAddress"),
                            printerName = obj.optString("printerName"),
                            timestampMillis = obj.optLong("timestampMillis", 0L),
                            outcomeLabel = obj.optString("outcomeLabel"),
                            isReprint = obj.optBoolean("isReprint", false),
                            copyMode = copy,
                            recordFingerprint = obj.optString("recordFingerprint")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun hasDispatchedAutoPrint(workspaceId: String, transactionKey: String): Boolean =
        loadAttempts(workspaceId).any {
            it.transactionKey == transactionKey && !it.isReprint &&
                (it.outcomeLabel == OUTCOME_SENT || it.outcomeLabel == OUTCOME_UNCERTAIN)
        }

    /**
     * Determines the honest copy mode for a reprint request on this device.
     */
    fun resolveReprintCopyMode(
        workspaceId: String,
        transactionKey: String,
        currentFingerprint: String
    ): ReceiptCopyMode {
        val originalFingerprint = prefs.getString(snapshotKey(workspaceId, transactionKey), null)
            ?: return ReceiptCopyMode.CURRENT_RECORD_COPY
        return if (originalFingerprint == currentFingerprint) {
            ReceiptCopyMode.DUPLICATE_COPY
        } else {
            ReceiptCopyMode.REVISED_COPY
        }
    }

    fun clearAllForTesting() {
        prefs.edit().clear().apply()
    }

    private fun attemptsKey(workspaceId: String): String =
        "attempts_${workspaceId.trim().ifBlank { "default" }}"

    private fun snapshotKey(workspaceId: String, transactionKey: String): String =
        "snap_${workspaceId.trim().ifBlank { "default" }}_${transactionKey.hashCode()}"

    companion object {
        private const val PREFS_NAME = "trac_print_attempts_v1"
        private const val MAX_RECORDS_PER_WORKSPACE = 100
        const val OUTCOME_SENT = "SENT"
        const val OUTCOME_UNCERTAIN = "UNCERTAIN"
        const val OUTCOME_FAILED = "FAILED"
    }
}
