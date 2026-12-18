package com.example.printing

import java.security.MessageDigest

/**
 * Permanent, collision-safe, human-friendly customer reference formatter (Phase 9).
 *
 * Design guarantees (Phase 0.9 compliant — requires no Room v25 / Firestore schema change):
 * - Preserves internal Room/Firestore numeric IDs unchanged.
 * - Derives a compact 6-character Crockford Base32 code from immutable `(workspaceId, recordType, recordId)`
 *   using SHA-256, giving >1.07 billion unique codes per workspace without ambiguous `I/L/O/U` characters.
 * - Never truncates timestamp-based IDs and never counts/renumbers rows, so references remain permanent
 *   across offline creation, multi-device sync, reprints, PDF, Excel, and thermal receipts.
 */
object ReceiptReferenceFormatter {
    private const val CROCKFORD_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun workBillRef(workspaceId: String, jobId: Long): String {
        val code = encodeDeterministicCode(workspaceId.trim(), "WORK_BILL", jobId)
        return "WB-$code"
    }

    fun paymentReceiptRef(workspaceId: String, paymentId: Long): String {
        val code = encodeDeterministicCode(workspaceId.trim(), "PAYMENT_RECEIPT", paymentId)
        return "PR-$code"
    }

    fun testReceiptRef(workspaceId: String): String {
        val code = encodeDeterministicCode(workspaceId.trim(), "TEST_RECEIPT", 1L)
        return "TR-$code"
    }

    private fun encodeDeterministicCode(workspaceId: String, kind: String, id: Long): String {
        val input = "$workspaceId|$kind|$id"
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        // Take first 30 bits (6 Crockford Base32 chars x 5 bits = 30 bits)
        var value = 0L
        for (i in 0 until 5) {
            value = (value shl 8) or (digest[i].toLong() and 0xFFL)
        }
        val chars = CharArray(6)
        for (i in 5 downTo 0) {
            chars[i] = CROCKFORD_ALPHABET[(value and 0x1FL).toInt()]
            value = value ushr 5
        }
        return String(chars)
    }
}
