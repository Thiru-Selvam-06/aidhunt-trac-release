package com.example.ui.util

import com.example.data.entity.ExpenseEntity

/**
 * Feature availability gates enforcing Phase 0.9 persistence & security safety:
 * - External Loans, Partner-to-Partner Borrowing, and legacy Settlements remain frozen
 *   (`newLoanTransactionsEnabled = false`).
 * - Live Firestore/Room v25 Partner Advance & Advance Settlement writes remain gated
 *   (`partnerAdvanceEnabled = false`) until schema/rules rollout approval is granted.
 */
object FinancialFeatureAvailability {
    val newLoanTransactionsEnabled: Boolean = false

    /** Narrowly scoped Partner Advance & Advance Return write gate (Phase 0.9 approval gate). */
    val partnerAdvanceEnabled: Boolean = false

    fun comingSoon(isTamil: Boolean): String = if (isTamil) "விரைவில்" else "Coming Soon"

    fun partnerAdvanceGateNotice(isTamil: Boolean): String = if (isTamil) {
        "பங்குதாரர் முன்பணம் மற்றும் திருப்பிச் செலுத்தல் கணக்கீடு தயார் நிலையில் உள்ளது. புதிய தரவுத்தள மற்றும் பாதுகாப்பு விதி அங்கீகாரத்திற்குப் பிறகு சேமிப்பு செயல்படும்."
    } else {
        "Partner Advance calculation is ready. Saving new advances and advance repayments activates after database and security rule approval."
    }

    fun canChangeExpense(expense: ExpenseEntity): Boolean = newLoanTransactionsEnabled ||
        !(expense.fundingSource.equals("EXTERNAL_LOAN", ignoreCase = true) ||
            expense.paidBy.trim().equals("Loan Funded", ignoreCase = true) ||
            expense.externalLoanId != 0L)
}
