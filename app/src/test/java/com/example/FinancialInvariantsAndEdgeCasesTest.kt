package com.example

import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.firebase.CashBalanceEdit
import com.example.data.firebase.CashBalanceState
import com.example.data.firebase.WorkspaceMember
import com.example.ui.screens.account.MyAccountProjectionEngine
import com.example.ui.screens.report.collectionCustomerHistory
import com.example.ui.screens.report.formatTruthfulCollectionDate
import com.example.ui.util.AdvanceCashRepaymentResult
import com.example.ui.util.AdvanceProfitRecoveryResult
import com.example.ui.util.CashAdjustmentStructuredReason
import com.example.ui.util.CashFreshnessStatus
import com.example.ui.util.FinancialFeatureAvailability
import com.example.ui.util.PartnerAccountEngine
import com.example.ui.util.PartnerAdvancePlanResult
import com.example.ui.util.PartnerAdvanceSettlementEntry
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.ReportPeriod
import com.example.ui.util.UnifiedCashProjection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.Random
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.round

/**
 * Comprehensive Financial Calculation, Cash Reconciliation, Partner Advance,
 * Reimbursement Protection, Input Edge-Case & Seeded Property-Based Test Suite
 * covering Sections 3, 4, 5, 7, 12, 13, 19 and 25 of the QA Verification Plan.
 */
class FinancialInvariantsAndEdgeCasesTest {

    private val ws = "ws_qa_invariants_synth"
    private val u1 = "uid_owner_qa"
    private val u2 = "uid_partner_b_qa"
    private val u3 = "uid_partner_c_qa"
    private val u4 = "uid_partner_d_qa"
    private val opUid = "uid_operator_qa"
    private val originalTz: TimeZone = TimeZone.getDefault()

    private fun istMillis(year: Int, monthZero: Int, day: Int, hour: Int = 0, min: Int = 0): Long {
        return Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")).apply {
            clear()
            set(year, monthZero, day, hour, min, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun activeMembers(count: Int): List<WorkspaceMember> {
        val base = listOf(
            WorkspaceMember(uid = u1, workspaceId = ws, role = "OWNER", status = "ACTIVE", displayName = "Muniyappan"),
            WorkspaceMember(uid = u2, workspaceId = ws, role = "PARTNER", status = "ACTIVE", displayName = "Kumar"),
            WorkspaceMember(uid = u3, workspaceId = ws, role = "PARTNER", status = "ACTIVE", displayName = "Sriram"),
            WorkspaceMember(uid = u4, workspaceId = ws, role = "PARTNER", status = "ACTIVE", displayName = "Karthikeyan")
        )
        return base.take(count)
    }

    private fun makeJob(
        id: Long,
        total: Double,
        received: Double,
        customerId: Long = 101L,
        customerName: String = "Farmer $customerId",
        ts: Long = istMillis(2026, Calendar.DECEMBER, 5, 10, 0),
        createdBy: String = u1,
        entryFor: String = u1,
        workType: String = "Rotavator"
    ): JobEntryEntity = JobEntryEntity(
        id = id,
        workspaceId = ws,
        customerId = customerId,
        customerName = customerName,
        operatorName = "Operator",
        tractorId = 1L,
        tractorLabel = "Swaraj 855",
        workType = workType,
        startTimeMillis = ts,
        endTimeMillis = ts + 3_600_000L,
        durationMinutes = 60L,
        hourlyRate = 1100.0,
        totalAmount = total,
        amountReceived = received,
        pendingAmount = round((total - received) * 100.0) / 100.0,
        addedByPartner = "Muniyappan",
        createdAt = ts,
        createdByUid = createdBy,
        entryForUid = entryFor,
        financialAttributionUid = entryFor
    )

    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalTz)
    }

    // =========================================================================
    // SECTION 3.1, 3.2 & 3.3: Monetary Precision, Profit & Percentage Splits
    // =========================================================================

    @Test
    fun section3_zeroOneMultipleLargeFractionalAndOnePaisaPrecision() {
        // Zero transactions
        val zeroSummary = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws, jobs = emptyList(), expenses = emptyList(), withdrawals = emptyList(),
            workspaceMembers = activeMembers(3), authoritativeSpendableCash = 0.0
        )
        assertEquals(0.0, zeroSummary.totalReceived, 0.001)
        assertEquals(0.0, zeroSummary.totalDistributableProfit, 0.001)
        assertEquals(0.0, zeroSummary.sumOfPartnerEarnedProfit, 0.001)

        // One-paisa precision (₹0.01 across 3 partners -> 0.01 + 0.00 + 0.00 == 0.01)
        val onePaisaSummary = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws,
            jobs = listOf(makeJob(1L, total = 0.01, received = 0.01)),
            expenses = emptyList(),
            withdrawals = emptyList(),
            workspaceMembers = activeMembers(3),
            authoritativeSpendableCash = 0.01
        )
        assertEquals(0.01, onePaisaSummary.totalDistributableProfit, 0.0001)
        assertEquals(0.01, onePaisaSummary.sumOfPartnerEarnedProfit, 0.0001)

        // Large monetary values (₹99,99,999.99 across 3 partners)
        val largeSummary = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws,
            jobs = listOf(makeJob(2L, total = 9_999_999.99, received = 9_999_999.99)),
            expenses = emptyList(),
            withdrawals = emptyList(),
            workspaceMembers = activeMembers(3),
            authoritativeSpendableCash = 9_999_999.99
        )
        assertEquals(9_999_999.99, largeSummary.sumOfPartnerEarnedProfit, 0.001)
        largeSummary.accounts.forEach { assertEquals(3_333_333.33, it.totalEarnedProfit, 0.001) }

        // Exact ₹27,290.00 across 3 equal partners -> 9096.67 + 9096.67 + 9096.66 == 27290.00
        val exact3 = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws,
            jobs = listOf(makeJob(3L, total = 30290.0, received = 30290.0)),
            expenses = listOf(
                ExpenseEntity(id = 1L, workspaceId = ws, tractorLabel = "Swaraj 855", expenseType = "Diesel", amount = 2000.0, paidBy = "Business Paid", addedByPartner = "Muniyappan"),
                ExpenseEntity(id = 2L, workspaceId = ws, tractorLabel = "Swaraj 855", expenseType = "Parts", amount = 1000.0, paidBy = "I Paid", paidByUid = u1, addedByPartner = "Muniyappan")
            ),
            withdrawals = emptyList(),
            workspaceMembers = activeMembers(3),
            authoritativeSpendableCash = 28290.0
        )
        val shares = exact3.accounts.map { it.totalEarnedProfit }.sortedDescending()
        assertEquals(listOf(9096.67, 9096.67, 9096.66), shares)
        assertEquals(27290.0, exact3.sumOfPartnerEarnedProfit, 0.0001)

        // Negative operating results -> distributable profit clamped to 0.0 (never negative profit share)
        val lossSummary = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws,
            jobs = listOf(makeJob(4L, total = 5000.0, received = 1000.0)),
            expenses = listOf(ExpenseEntity(id = 3L, workspaceId = ws, tractorLabel = "Swaraj 855", expenseType = "Repair", amount = 4500.0, paidBy = "Business Paid", addedByPartner = "Muniyappan")),
            withdrawals = emptyList(),
            workspaceMembers = activeMembers(3),
            authoritativeSpendableCash = 0.0
        )
        assertEquals(0.0, lossSummary.totalDistributableProfit, 0.0001)
        assertEquals(0.0, lossSummary.sumOfPartnerEarnedProfit, 0.0001)
    }

    @Test
    fun section3_3_partnerCountsCustomPercentagesInvalidInputsInactiveAndDuplicateMembers() {
        val jobs = listOf(makeJob(1L, total = 1000.0, received = 1000.0))

        // 1, 2, 3, 4 equal partners
        for (n in 1..4) {
            val s = PartnerAccountEngine.calculateSignedAccounts(
                workspaceId = ws, jobs = jobs, expenses = emptyList(), withdrawals = emptyList(),
                workspaceMembers = activeMembers(n), authoritativeSpendableCash = 1000.0
            )
            assertEquals(n, s.accounts.size)
            assertEquals(1000.0, s.sumOfPartnerEarnedProfit, 0.001)
        }

        // Custom allocations (50 / 30 / 20)
        val custom = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws, jobs = jobs, expenses = emptyList(), withdrawals = emptyList(),
            workspaceMembers = activeMembers(3),
            profitShareAllocations = mapOf(u1 to 50, u2 to 30, u3 to 20),
            authoritativeSpendableCash = 1000.0
        )
        assertFalse(custom.isEqualSplit)
        assertEquals(500.0, custom.accounts.first { it.partnerUid == u1 }.totalEarnedProfit, 0.001)
        assertEquals(300.0, custom.accounts.first { it.partnerUid == u2 }.totalEarnedProfit, 0.001)
        assertEquals(200.0, custom.accounts.first { it.partnerUid == u3 }.totalEarnedProfit, 0.001)

        // Zero-share member (60 / 40 / 0)
        val zeroShare = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws, jobs = jobs, expenses = emptyList(), withdrawals = emptyList(),
            workspaceMembers = activeMembers(3),
            profitShareAllocations = mapOf(u1 to 60, u2 to 40, u3 to 0),
            authoritativeSpendableCash = 1000.0
        )
        assertEquals(0.0, zeroShare.accounts.first { it.partnerUid == u3 }.totalEarnedProfit, 0.001)
        assertEquals(1000.0, zeroShare.sumOfPartnerEarnedProfit, 0.001)

        // Invalid percentage inputs (<0, >100, invalid sum 120) safely fall back to equal split with exact conservation
        for (invalidAlloc in listOf(
            mapOf(u1 to -10, u2 to 60, u3 to 50),
            mapOf(u1 to 150, u2 to -25, u3 to -25),
            mapOf(u1 to 50, u2 to 50, u3 to 20)
        )) {
            val res = PartnerAccountEngine.calculateSignedAccounts(
                workspaceId = ws, jobs = jobs, expenses = emptyList(), withdrawals = emptyList(),
                workspaceMembers = activeMembers(3),
                profitShareAllocations = invalidAlloc,
                authoritativeSpendableCash = 1000.0
            )
            assertEquals(1000.0, res.sumOfPartnerEarnedProfit, 0.001)
            assertTrue(res.accounts.all { it.totalEarnedProfit >= 0.0 })
        }

        // Duplicate UIDs, inactive members, and operators are excluded/deduplicated cleanly
        val messyMembers = activeMembers(2) + listOf(
            WorkspaceMember(uid = u1, workspaceId = ws, role = "OWNER", status = "ACTIVE", displayName = "Muniyappan Renamed"),
            WorkspaceMember(uid = u3, workspaceId = ws, role = "PARTNER", status = "REMOVED", displayName = "Removed Partner"),
            WorkspaceMember(uid = opUid, workspaceId = ws, role = "OPERATOR", status = "ACTIVE", displayName = "Field Op")
        )
        val dedup = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws, jobs = jobs, expenses = emptyList(), withdrawals = emptyList(),
            workspaceMembers = messyMembers, authoritativeSpendableCash = 1000.0
        )
        assertEquals(2, dedup.accounts.size)
        assertEquals(1000.0, dedup.sumOfPartnerEarnedProfit, 0.001)
    }

    @Test
    fun section3_4_dateFilteringDoesNotAlterCumulativeWithdrawalEligibility() {
        val novJob = makeJob(1L, total = 15000.0, received = 15000.0, ts = istMillis(2026, Calendar.NOVEMBER, 10, 9, 0))
        val decJob = makeJob(2L, total = 6000.0, received = 6000.0, ts = istMillis(2026, Calendar.DECEMBER, 10, 9, 0))
        val members = activeMembers(3)

        val allTimeSnap = MyAccountProjectionEngine.project(
            workspaceId = ws, businessName = "Aidhunt Farm", currency = "₹",
            currentUid = u1, currentRole = "OWNER", authenticatedUserName = "Muniyappan",
            jobs = listOf(novJob, decJob), payments = emptyList(), expenses = emptyList(),
            withdrawals = emptyList(), workspaceMembers = members, partners = emptyList(),
            cashBalanceState = CashBalanceState(workspaceId = ws, enabled = true, loaded = true, confirmed = true),
            baseCalculatedCash = 21000.0,
            dateFilter = ReportDateFilter(period = ReportPeriod.ALL_TIME),
            nowMillis = istMillis(2026, Calendar.DECEMBER, 20, 12, 0)
        )
        val decOnlySnap = MyAccountProjectionEngine.project(
            workspaceId = ws, businessName = "Aidhunt Farm", currency = "₹",
            currentUid = u1, currentRole = "OWNER", authenticatedUserName = "Muniyappan",
            jobs = listOf(novJob, decJob), payments = emptyList(), expenses = emptyList(),
            withdrawals = emptyList(), workspaceMembers = members, partners = emptyList(),
            cashBalanceState = CashBalanceState(workspaceId = ws, enabled = true, loaded = true, confirmed = true),
            baseCalculatedCash = 21000.0,
            dateFilter = ReportDateFilter(
                period = ReportPeriod.CUSTOM_RANGE,
                from = istMillis(2026, Calendar.DECEMBER, 1, 0, 0),
                to = istMillis(2026, Calendar.DECEMBER, 31, 23, 59)
            ),
            nowMillis = istMillis(2026, Calendar.DECEMBER, 20, 12, 0)
        )

        // Period activity filters down to December only, while cumulative profit & withdrawal eligibility remain all-time (₹7,000)!
        assertEquals(2, allTimeSnap.activities.size)
        assertEquals(1, decOnlySnap.activities.size)
        assertEquals(7000.0, allTimeSnap.signedAccount!!.withdrawableProfit, 0.01)
        assertEquals(7000.0, decOnlySnap.signedAccount!!.withdrawableProfit, 0.01)
    }

    // =========================================================================
    // SECTION 4: Cash Reconciliation, 11 Historical Revisions & Cached Retention
    // =========================================================================

    @Test
    fun section4_historicalElevenRevisionsEightZeroNetAnd4500ReversalPreserved() {
        // Synthetic regression fixture mirroring the 11 audited historical revisions:
        // 8 zero-net November adjustments (+4500 / -4500 + 6 paired zero-net) and 3 net -₹690 adjustments
        val edits = listOf(
            CashBalanceEdit("e1", ws, 1L, 500000L, 950000L, +450000L, "Temporary legacy unrecorded", u1, "Muniyappan", confirmedAt = istMillis(2026, Calendar.NOVEMBER, 18, 10, 0)),
            CashBalanceEdit("e2", ws, 2L, 950000L, 500000L, -450000L, "Reversed after 7 legacy receipts", u1, "Muniyappan", confirmedAt = istMillis(2026, Calendar.NOVEMBER, 22, 11, 0)),
            CashBalanceEdit("e3", ws, 3L, 500000L, 510000L, +10000L, "Test +100", u1, "Muniyappan", confirmedAt = istMillis(2026, Calendar.NOVEMBER, 22, 12, 0)),
            CashBalanceEdit("e4", ws, 4L, 510000L, 500000L, -10000L, "Reverse test -100", u1, "Muniyappan", confirmedAt = istMillis(2026, Calendar.NOVEMBER, 22, 12, 5)),
            CashBalanceEdit("e5", ws, 5L, 500000L, 520000L, +20000L, "Count check +200", u2, "Kumar", confirmedAt = istMillis(2026, Calendar.NOVEMBER, 23, 9, 0)),
            CashBalanceEdit("e6", ws, 6L, 520000L, 500000L, -20000L, "Count check reverse -200", u2, "Kumar", confirmedAt = istMillis(2026, Calendar.NOVEMBER, 23, 9, 10)),
            CashBalanceEdit("e7", ws, 7L, 500000L, 505000L, +5000L, "Drawer audit +50", u2, "Kumar", confirmedAt = istMillis(2026, Calendar.NOVEMBER, 24, 15, 0)),
            CashBalanceEdit("e8", ws, 8L, 505000L, 500000L, -5000L, "Drawer audit reverse -50", u2, "Kumar", confirmedAt = istMillis(2026, Calendar.NOVEMBER, 24, 15, 5)),
            CashBalanceEdit("e9", ws, 9L, 119000L, 69000L, -50000L, "Physical cash shortage", u1, "Muniyappan", confirmedAt = istMillis(2026, Calendar.DECEMBER, 5, 18, 0)),
            CashBalanceEdit("e10", ws, 10L, 69000L, 59000L, -10000L, "Counting correction", u1, "Muniyappan", confirmedAt = istMillis(2026, Calendar.DECEMBER, 8, 18, 0)),
            CashBalanceEdit("e11", ws, 11L, 59000L, 50000L, -9000L, "Cash counting correction", u2, "Kumar", confirmedAt = istMillis(2026, Calendar.DECEMBER, 10, 18, 0))
        )

        val liveState = CashBalanceState(workspaceId = ws, enabled = true, loaded = true, confirmed = true, servedFromCache = false, edits = edits)
        val cachedState = CashBalanceState(workspaceId = ws, enabled = true, loaded = true, confirmed = false, servedFromCache = true, edits = edits)
        val errorState = CashBalanceState(workspaceId = ws, enabled = true, loaded = true, confirmed = false, error = "Permission denied", edits = edits)
        val pendingState = CashBalanceState(workspaceId = ws, enabled = true, loaded = true, confirmed = false, servedFromCache = false, edits = edits)

        val liveProj = UnifiedCashProjection.project(ws, 1190.0, liveState)
        assertEquals(11, liveProj.confirmedEdits.size)
        assertEquals(0L, edits.take(8).sumOf { it.deltaPaise })
        assertEquals(-690.0, liveProj.confirmedAdjustmentsDelta, 0.001)
        assertEquals(500.0, liveProj.authoritativeAvailableCash, 0.001)
        assertEquals(CashFreshnessStatus.LIVE_CONFIRMED, liveProj.freshness)
        assertTrue(liveProj.allowsNewPartnerAdvance)

        // Cached state retains all 11 confirmed adjustments (-₹690 -> ₹500) without disappearing offline!
        val cachedProj = UnifiedCashProjection.project(ws, 1190.0, cachedState)
        assertEquals(11, cachedProj.confirmedEdits.size)
        assertEquals(500.0, cachedProj.authoritativeAvailableCash, 0.001)
        assertEquals(CashFreshnessStatus.LAST_CONFIRMED_CACHED, cachedProj.freshness)
        assertFalse(cachedProj.allowsNewPartnerAdvance)

        // Error state flags NEEDS_CHECK and blocks advances
        val errorProj = UnifiedCashProjection.project(ws, 1190.0, errorState)
        assertEquals(CashFreshnessStatus.NEEDS_CHECK, errorProj.freshness)
        assertFalse(errorProj.allowsNewPartnerAdvance)

        // Unconfirmed non-cache state waits to sync and blocks advances
        val pendingProj = UnifiedCashProjection.project(ws, 1190.0, pendingState)
        assertEquals(CashFreshnessStatus.WAITING_TO_SYNC, pendingProj.freshness)
        assertFalse(pendingProj.allowsNewPartnerAdvance)

        // Structured reason formatting
        assertEquals("Cash shortage: Petrol petty cash", CashAdjustmentStructuredReason.CASH_SHORTAGE.buildAuditReason("Petrol petty cash"))
        assertEquals("Reason not yet known", CashAdjustmentStructuredReason.REASON_UNKNOWN.buildAuditReason("   "))
    }

    // =========================================================================
    // SECTION 5 & 7: Financial Conservation, Advance Lifecycle & Reimbursement Protection
    // =========================================================================

    @Test
    fun section5_3_exactFinancialConservation_30000Cash_10000Profit_15000Request() {
        // Business cash: ₹30,000; 3 equal partners earn ₹10,000 each from ₹30,000 collected
        val summary = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws,
            jobs = listOf(makeJob(1L, total = 30000.0, received = 30000.0)),
            expenses = emptyList(),
            withdrawals = emptyList(),
            workspaceMembers = activeMembers(3),
            authoritativeSpendableCash = 30000.0
        )
        val partnerA = summary.accounts.first { it.partnerUid == u1 }
        val partnerB = summary.accounts.first { it.partnerUid == u2 }
        assertEquals(10000.0, partnerA.withdrawableProfit, 0.001)

        val liveCash = UnifiedCashProjection.project(
            ws, 30000.0, CashBalanceState(workspaceId = ws, enabled = true, loaded = true, confirmed = true)
        )
        val plan = PartnerAccountEngine.calculateAdvanceWithdrawalPlan(
            account = partnerA, requestedAmount = 15000.0, cashProjection = liveCash
        )
        assertTrue(plan is PartnerAdvancePlanResult.Allowed)
        val allowed = plan as PartnerAdvancePlanResult.Allowed
        assertEquals(10000.0, allowed.normalProfitPortion, 0.001)
        assertEquals(5000.0, allowed.additionalAdvancePortion, 0.001)
        assertEquals(15000.0, allowed.spendableCashAfter, 0.001)
        assertEquals(0.0, allowed.partnerRemainingProfitAfter, 0.001)
        assertEquals(5000.0, allowed.partnerAdvanceOutstandingAfter, 0.001)
        assertTrue(allowed.requiresAdvanceRecord)

        // Apply the split cleanly (10k normal withdrawal + 5k advance) -> verify zero double-deduction & Partner B untouched
        val after = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws,
            jobs = listOf(makeJob(1L, total = 30000.0, received = 30000.0)),
            expenses = emptyList(),
            withdrawals = listOf(
                WithdrawalEntity(id = 1L, workspaceId = ws, partnerName = "Muniyappan", targetPartnerUid = u1, amount = 10000.0, category = "Share Taking"),
                WithdrawalEntity(id = 2L, workspaceId = ws, partnerName = "Muniyappan", targetPartnerUid = u1, amount = 5000.0, category = "Partner Advance")
            ),
            workspaceMembers = activeMembers(3),
            authoritativeSpendableCash = 15000.0
        )
        val partnerAAfter = after.accounts.first { it.partnerUid == u1 }
        val partnerBAfter = after.accounts.first { it.partnerUid == u2 }
        assertEquals(0.0, partnerAAfter.signedRemainingProfit, 0.001)
        assertEquals(5000.0, partnerAAfter.confirmedAdvanceOutstanding, 0.001)
        assertEquals(partnerB.totalEarnedProfit, partnerBAfter.totalEarnedProfit, 0.001)
        assertEquals(partnerB.withdrawableProfit, partnerBAfter.withdrawableProfit, 0.001)
        assertEquals(30000.0, after.totalDistributableProfit, 0.001)

        // Invalid request amounts (zero, negative, NaN, Infinity, > available cash)
        for (bad in listOf(0.0, -100.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            val res = PartnerAccountEngine.calculateAdvanceWithdrawalPlan(partnerA, bad, liveCash)
            assertTrue("Expected Blocked for $bad", res is PartnerAdvancePlanResult.Blocked)
            assertEquals("INVALID_AMOUNT", (res as PartnerAdvancePlanResult.Blocked).reasonCode)
        }
        val overCash = PartnerAccountEngine.calculateAdvanceWithdrawalPlan(partnerA, 30000.01, liveCash)
        assertTrue(overCash is PartnerAdvancePlanResult.Blocked)
        assertEquals("INSUFFICIENT_BUSINESS_CASH", (overCash as PartnerAdvancePlanResult.Blocked).reasonCode)
    }

    @Test
    fun section7_3_personalReimbursementIsProtectedFromAutomaticAdvanceRecovery() {
        // Partner has: ₹1,000 remaining profit + ₹2,500 personally paid business expense + ₹5,000 confirmed advance!
        // Total received ₹9,000 - ₹2,500 personal expense - ₹3,500 biz expense = ₹3,000 profit -> ₹1,000 each for 3 partners
        val summary = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws,
            jobs = listOf(makeJob(1L, total = 9000.0, received = 9000.0)),
            expenses = listOf(
                ExpenseEntity(id = 1L, workspaceId = ws, tractorLabel = "Swaraj 855", expenseType = "Diesel", amount = 3500.0, paidBy = "Business Paid", addedByPartner = "Muniyappan"),
                ExpenseEntity(id = 2L, workspaceId = ws, tractorLabel = "Swaraj 855", expenseType = "Spare Parts", amount = 2500.0, paidBy = "I Paid", paidByUid = u1, addedByPartner = "Muniyappan")
            ),
            withdrawals = listOf(
                WithdrawalEntity(id = 10L, workspaceId = ws, partnerName = "Muniyappan", targetPartnerUid = u1, amount = 5000.0, category = "Partner Advance")
            ),
            workspaceMembers = activeMembers(3),
            authoritativeSpendableCash = 5500.0
        )
        val partner = summary.accounts.first { it.partnerUid == u1 }
        assertEquals(1000.0, partner.withdrawableProfit, 0.01)
        assertEquals(2500.0, partner.reimbursementRemaining, 0.01)
        assertEquals(5000.0, partner.confirmedAdvanceOutstanding, 0.01)

        // CRITICAL SECTION 7.3 INVARIANT:
        // Personal reimbursement (₹2,500) MUST NOT be consumed to offset the ₹5,000 advance!
        assertEquals(2500.0, partner.availableFromOwnEntitlement, 0.01)
        assertEquals(2500.0, partner.availableToTakeFromSharedCashNow, 0.01)

        // Explicit profit recovery applies ONLY to available new profit (₹1,000), leaving personal reimbursement ₹2,500 intact
        val rec = PartnerAccountEngine.calculateProfitRecoveryPlan(
            account = partner,
            availableNewProfit = partner.withdrawableProfit,
            recoveryKey = "rec_sec73_1",
            alreadyAppliedRecoveryKeys = emptySet()
        )
        assertTrue(rec is AdvanceProfitRecoveryResult.Applied)
        assertEquals(1000.0, (rec as AdvanceProfitRecoveryResult.Applied).recoveredAmount, 0.01)
        assertEquals(4000.0, rec.advanceOutstandingAfter, 0.01)
        assertEquals(0.0, rec.businessCashChange, 0.001)
    }

    @Test
    fun section7_1_and_7_2_repaymentAndProfitRecoveryBoundaryCases() {
        val summary = PartnerAccountEngine.calculateSignedAccounts(
            workspaceId = ws,
            jobs = listOf(makeJob(1L, total = 6000.0, received = 6000.0)),
            expenses = emptyList(),
            withdrawals = listOf(
                WithdrawalEntity(id = 1L, workspaceId = ws, partnerName = "Kumar", targetPartnerUid = u2, amount = 3000.0, category = "Partner Advance")
            ),
            workspaceMembers = activeMembers(3),
            authoritativeSpendableCash = 3000.0
        )
        val kumar = summary.accounts.first { it.partnerUid == u2 }
        val sriram = summary.accounts.first { it.partnerUid == u3 }

        // Zero, negative, overpayment, and no-outstanding-advance cases
        assertEquals("INVALID_AMOUNT", (PartnerAccountEngine.calculateCashRepaymentPlan(kumar, 0.0) as AdvanceCashRepaymentResult.Blocked).reasonCode)
        assertEquals("INVALID_AMOUNT", (PartnerAccountEngine.calculateCashRepaymentPlan(kumar, -50.0) as AdvanceCashRepaymentResult.Blocked).reasonCode)
        assertEquals("OVER_REPAYMENT", (PartnerAccountEngine.calculateCashRepaymentPlan(kumar, 3000.01) as AdvanceCashRepaymentResult.Blocked).reasonCode)
        assertEquals("NO_OUTSTANDING_ADVANCE", (PartnerAccountEngine.calculateCashRepaymentPlan(sriram, 100.0) as AdvanceCashRepaymentResult.Blocked).reasonCode)

        // Full repayment exact boundary
        val full = PartnerAccountEngine.calculateCashRepaymentPlan(kumar, 3000.0) as AdvanceCashRepaymentResult.Allowed
        assertEquals(0.0, full.advanceOutstandingAfter, 0.001)
        assertEquals(3000.0, full.businessCashIncrease, 0.001)
        assertEquals(0.0, full.revenueImpact, 0.001)
        assertEquals(0.0, full.profitImpact, 0.001)

        // Profit recovery boundary cases: blank key, duplicate key, zero new profit, profit > advance
        assertEquals("MISSING_RECOVERY_KEY", (PartnerAccountEngine.calculateProfitRecoveryPlan(kumar, 500.0, "  ", emptySet()) as AdvanceProfitRecoveryResult.NoOp).reasonCode)
        assertEquals("ALREADY_APPLIED", (PartnerAccountEngine.calculateProfitRecoveryPlan(kumar, 500.0, "k1", setOf("k1")) as AdvanceProfitRecoveryResult.NoOp).reasonCode)
        assertEquals("NOTHING_TO_RECOVER", (PartnerAccountEngine.calculateProfitRecoveryPlan(kumar, 0.0, "k2", emptySet()) as AdvanceProfitRecoveryResult.NoOp).reasonCode)

        val excessProfitRec = PartnerAccountEngine.calculateProfitRecoveryPlan(kumar, 5000.0, "k3", emptySet()) as AdvanceProfitRecoveryResult.Applied
        assertEquals(3000.0, excessProfitRec.recoveredAmount, 0.001)
        assertEquals(0.0, excessProfitRec.advanceOutstandingAfter, 0.001)
        assertEquals(2000.0, excessProfitRec.remainingNewProfitAfter, 0.001)
    }

    // =========================================================================
    // SECTION 13 & 19: Collection History Edge Cases & Timezone/Unicode Safety
    // =========================================================================

    @Test
    fun section13_and_19_nonIstTimezoneLeapYearMidnightAndDuplicateCustomerNames() {
        // Switch JVM timezone to America/New_York to prove IST formatting & dates stay anchored!
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))

        // Leap year date 29 Feb 2028 midnight IST -> date-only (no fabricated 12:00 AM)
        val leapMidnightIst = istMillis(2028, Calendar.FEBRUARY, 29, 0, 0)
        val formattedLeap = formatTruthfulCollectionDate(leapMidnightIst, leapMidnightIst + 36_000_000L)
        assertEquals("29 Feb 2028", formattedLeap)
        assertFalse(formattedLeap.contains("12:00 AM"))

        // Year-end 31 Dec 2026 23:55 IST stays 31 Dec 2026 (even though UTC/New_York differs)
        val yearEndIst = istMillis(2026, Calendar.DECEMBER, 31, 23, 55)
        val formattedYearEnd = formatTruthfulCollectionDate(yearEndIst, yearEndIst)
        assertTrue(formattedYearEnd.startsWith("31 Dec 2026"))

        // Customers with identical Tamil/English names & identical phone numbers kept distinct by canonical customerId
        val jobs = listOf(
            makeJob(10L, total = 5000.0, received = 3000.0, customerId = 901L, customerName = "முருகன் / Murugan 🚜"),
            makeJob(11L, total = 4000.0, received = 1500.0, customerId = 902L, customerName = "முருகன் / Murugan 🚜")
        )
        val payments = listOf(
            PaymentEntity(
                id = 1L, workspaceId = ws, jobEntryId = 10L, customerId = 901L, customerName = "முருகன் / Murugan 🚜",
                amount = 3000.0, paymentMethod = "Cash", collectedAt = leapMidnightIst, createdAt = leapMidnightIst,
                collectorUid = u1, collectorName = "Muniyappan", status = "ACTIVE"
            ),
            PaymentEntity(
                id = 2L, workspaceId = ws, jobEntryId = 11L, customerId = 902L, customerName = "முருகன் / Murugan 🚜",
                amount = 1500.0, paymentMethod = "UPI / GPay", collectedAt = yearEndIst, createdAt = yearEndIst,
                collectorUid = u2, collectorName = "Kumar", status = "ACTIVE"
            ),
            PaymentEntity(
                id = 3L, workspaceId = ws, jobEntryId = 11L, customerId = 902L, customerName = "முருகன் / Murugan 🚜",
                amount = 999.0, paymentMethod = "Cash", collectedAt = yearEndIst, createdAt = yearEndIst,
                collectorUid = u2, collectorName = "Kumar", status = "REVERSED"
            )
        )
        val groups = collectionCustomerHistory(ws, payments, jobs)
        assertEquals(2, groups.size)
        assertEquals(3000.0, groups.first { it.customerId == 901L }.totalCollectedAllTime, 0.01)
        assertEquals(1500.0, groups.first { it.customerId == 902L }.totalCollectedAllTime, 0.01)
        // Reversed payment excluded from active collection total
        assertEquals(4500.0, groups.sumOf { it.totalCollectedAllTime }, 0.01)
    }

    // =========================================================================
    // SECTION 25: Reproducible Seeded Property-Based Financial Sequence Testing
    // =========================================================================

    @Test
    fun section25_seededPropertyBased200RandomizedFinancialSequencesConserveAllInvariants() {
        val rng = Random(20261215L) // Fixed reproducible seed
        val members = activeMembers(3)
        val uids = listOf(u1, u2, u3)

        for (trial in 1..200) {
            val jobCount = 1 + rng.nextInt(10)
            val jobs = (1..jobCount).map { idx ->
                val totalPaise = 100L + rng.nextInt(500_000)
                val recvPaise = rng.nextInt(totalPaise.toInt() + 1).toLong()
                makeJob(
                    id = idx.toLong(),
                    total = totalPaise / 100.0,
                    received = recvPaise / 100.0,
                    customerId = 100L + idx
                )
            }
            val expCount = rng.nextInt(6)
            val expenses = (1..expCount).map { idx ->
                val biz = rng.nextBoolean()
                ExpenseEntity(
                    id = idx.toLong(),
                    workspaceId = ws,
                    tractorLabel = "Swaraj 855",
                    expenseType = if (biz) "Diesel" else "Parts",
                    amount = (50 + rng.nextInt(100_000)) / 100.0,
                    paidBy = if (biz) "Business Paid" else "I Paid",
                    paidByUid = uids[rng.nextInt(uids.size)],
                    addedByPartner = "Muniyappan"
                )
            }
            val totalRecv = jobs.sumOf { it.amountReceived }
            val bizExp = expenses.filter { it.paidBy == "Business Paid" }.sumOf { it.amount }
            var currentCash = round(maxOf(0.0, totalRecv - bizExp) * 100.0) / 100.0

            val withdrawals = mutableListOf<WithdrawalEntity>()
            val settlements = mutableListOf<PartnerAdvanceSettlementEntry>()
            val appliedKeys = mutableSetOf<String>()

            // Run 5 random partner actions per trial (withdraw/advance, repay, profit recovery)
            var nextWId = 1L
            for (step in 1..5) {
                val snap = PartnerAccountEngine.calculateSignedAccounts(
                    workspaceId = ws,
                    jobs = jobs,
                    expenses = expenses,
                    withdrawals = withdrawals,
                    workspaceMembers = members,
                    authoritativeSpendableCash = currentCash,
                    advanceSettlements = settlements
                )
                // Invariant 1: Exact paise conservation of distributable profit across all partners
                assertEquals(
                    "Trial $trial step $step: profit split must conserve exact paise",
                    snap.totalDistributableProfit,
                    snap.sumOfPartnerEarnedProfit,
                    0.001
                )

                val actorUid = uids[rng.nextInt(uids.size)]
                val acc = snap.accounts.first { it.partnerUid == actorUid }
                val liveCash = UnifiedCashProjection.project(
                    ws, currentCash, CashBalanceState(workspaceId = ws, enabled = true, loaded = true, confirmed = true)
                )

                // Invariant 2: Personal reimbursement is NEVER consumed by advance
                assertTrue(
                    "Trial $trial step $step: availableFromOwnEntitlement must >= reimbursementRemaining",
                    acc.availableFromOwnEntitlement + 0.001 >= acc.reimbursementRemaining
                )

                when (rng.nextInt(3)) {
                    0 -> {
                        // Attempt withdrawal/advance
                        val req = (1 + rng.nextInt(200_000)) / 100.0
                        val plan = PartnerAccountEngine.calculateAdvanceWithdrawalPlan(acc, req, liveCash)
                        if (req > currentCash + 0.001) {
                            assertTrue("Over-cash request must be blocked", plan is PartnerAdvancePlanResult.Blocked)
                        } else if (plan is PartnerAdvancePlanResult.Allowed) {
                            assertEquals(req, plan.normalProfitPortion + plan.reimbursementPortion + plan.additionalAdvancePortion, 0.01)
                            assertTrue("Spendable cash after must be non-negative", plan.spendableCashAfter >= -0.001)
                            if (plan.normalProfitPortion > 0.005) {
                                withdrawals.add(WithdrawalEntity(id = nextWId++, workspaceId = ws, partnerName = acc.partnerName, targetPartnerUid = actorUid, amount = plan.normalProfitPortion, category = "Share Taking"))
                            }
                            if (plan.additionalAdvancePortion > 0.005) {
                                withdrawals.add(WithdrawalEntity(id = nextWId++, workspaceId = ws, partnerName = acc.partnerName, targetPartnerUid = actorUid, amount = plan.additionalAdvancePortion, category = "Partner Advance"))
                            }
                            currentCash = plan.spendableCashAfter
                        }
                    }
                    1 -> {
                        // Attempt cash repayment
                        val repay = (1 + rng.nextInt(100_000)) / 100.0
                        val res = PartnerAccountEngine.calculateCashRepaymentPlan(acc, repay)
                        if (res is AdvanceCashRepaymentResult.Allowed) {
                            assertEquals(0.0, res.revenueImpact, 0.001)
                            assertEquals(0.0, res.profitImpact, 0.001)
                            settlements.add(PartnerAdvanceSettlementEntry("s_${trial}_$step", ws, actorUid, res.repaymentAmount, isProfitRecovery = false))
                            currentCash = round((currentCash + res.businessCashIncrease) * 100.0) / 100.0
                        }
                    }
                    2 -> {
                        // Attempt profit recovery (and verify replay is a NoOp)
                        val key = "rk_${trial}_$step"
                        val rec = PartnerAccountEngine.calculateProfitRecoveryPlan(acc, acc.withdrawableProfit, key, appliedKeys)
                        if (rec is AdvanceProfitRecoveryResult.Applied) {
                            assertEquals(0.0, rec.businessCashChange, 0.001)
                            appliedKeys.add(key)
                            settlements.add(PartnerAdvanceSettlementEntry("r_${trial}_$step", ws, actorUid, rec.recoveredAmount, isProfitRecovery = true, recoveryKey = key))
                            val replay = PartnerAccountEngine.calculateProfitRecoveryPlan(acc, acc.withdrawableProfit, key, appliedKeys)
                            assertTrue(replay is AdvanceProfitRecoveryResult.NoOp)
                        }
                    }
                }
            }
            assertTrue("Trial $trial final cash must never go negative", currentCash >= -0.001)
            assertFalse("Production advance flag must remain gated false", FinancialFeatureAvailability.partnerAdvanceEnabled)
        }
    }
}
