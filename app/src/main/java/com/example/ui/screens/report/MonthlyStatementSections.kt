package com.example.ui.screens.report

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PendingActions
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.reporting.CashBalanceStatus
import com.example.data.reporting.MonthlyBusinessStatementSnapshot
import com.example.ui.components.formatInr

@Composable
internal fun StatementProfitabilityCard(
    snapshot: MonthlyBusinessStatementSnapshot,
    currency: String,
    isTamil: Boolean
) {
    val profit = snapshot.profitability
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        modifier = Modifier.fillMaxWidth().testTag("statement_profitability_card")
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StatementCardTitle(
                icon = Icons.Default.TrendingUp,
                title = if (isTamil) "லாப சுருக்கம்" else "Profit Summary",
                tint = Color(0xFF0F5132)
            )
            val displayedCollected = if (snapshot.metadata.period.isOverall) {
                snapshot.collectionSummary.totalIncludingUndatedForOverall
            } else {
                snapshot.collectionSummary.datedTotalCollected
            }
            MetricBox(
                label = if (isTamil) "வணிக லாபம்" else "Business Profit",
                value = formatInr(profit.totalOperatingNet, currency),
                hint = if (isTamil) "மொத்த வசூல் − மொத்த இயக்கச் செலவுகள்" else "Total Collected − Total Operating Expenses",
                accent = if (profit.totalOperatingNet >= 0) Color(0xFF15803D) else Color(0xFFDC2626),
                bg = Color(0xFFF0FDF4),
                border = Color(0xFFBBF7D0),
                modifier = Modifier.fillMaxWidth().testTag("statement_business_profit")
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricBox(
                    label = if (isTamil) "மொத்த வசூல்" else "Total Collected",
                    value = formatInr(displayedCollected, currency),
                    hint = if (isTamil) "ரொக்கம் + UPI / வங்கி" else "Cash + Digital receipts",
                    accent = Color(0xFF0369A1),
                    bg = Color(0xFFF0F9FF),
                    border = Color(0xFFBAE6FD),
                    modifier = Modifier.weight(1f).testTag("statement_total_collected")
                )
                MetricBox(
                    label = if (isTamil) "மொத்த செலவுகள்" else "Total Operating Expenses",
                    value = formatInr(profit.totalOperatingExpensesNet, currency),
                    hint = if (isTamil) "ரொக்கம் + சொந்தச் செலவு" else "Business cash + personally paid",
                    accent = Color(0xFFDC2626),
                    bg = Color(0xFFFEF2F2),
                    border = Color(0xFFFECACA),
                    modifier = Modifier.weight(1f).testTag("statement_total_operating_expenses")
                )
            }
            Text(
                text = if (isTamil) {
                    "வணிக லாபம் அனைத்து இயக்கச் செலவுகளையும் கழித்த பிறகான தொகையாகும் (பங்குதாரர் எடுப்புகளுக்கு முன்)."
                } else {
                    "Business Profit equals Total Collected minus all operating expenses (before Partner withdrawals and cash adjustments)."
                },
                fontSize = 11.5.sp,
                color = Color(0xFF64748B)
            )
        }
    }
}

@Composable
internal fun StatementWorkAndCollectionsCard(
    snapshot: MonthlyBusinessStatementSnapshot,
    currency: String,
    isTamil: Boolean
) {
    val work = snapshot.workSummary
    val coll = snapshot.collectionSummary
    val isOverall = snapshot.metadata.period.isOverall
    val displayedCollections = if (isOverall) coll.totalIncludingUndatedForOverall else coll.datedTotalCollected
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        modifier = Modifier.fillMaxWidth().testTag("statement_work_collections_card")
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatementCardTitle(
                icon = Icons.Default.Payments,
                title = if (isTamil) "வேலை வருமானம் & வசூல்" else "Work Billed & Collections",
                tint = Color(0xFF0284C7)
            )
            StatementKeyValueRow(
                label = if (isTamil) "வேலை வருமானம் (${work.jobCount} பணிகள்)" else "Work Billed (${work.jobCount} jobs)",
                value = formatInr(work.totalWorkBilled, currency),
                valueColor = Color(0xFF0F172A),
                bold = true
            )
            StatementKeyValueRow(
                label = if (isTamil) "கால முடிவில் பெறப்படாத வேலைத் தொகை" else "Period Work Unpaid as of Period End",
                value = formatInr(work.unpaidOnPeriodWorkAsOfPeriodEnd, currency),
                valueColor = Color(0xFFD97706)
            )
            HorizontalDivider(color = Color(0xFFF1F5F9))
            StatementKeyValueRow(
                label = if (isTamil) "வசூல் தேதியில் பெற்ற தொகை (${coll.receiptCount} ரசீது)" else "Collections by Receipt Date (${coll.receiptCount} receipts)",
                value = formatInr(displayedCollections, currency),
                valueColor = Color(0xFF15803D),
                bold = true
            )
            StatementKeyValueRow(
                label = if (isTamil) "• ரொக்க வசூல் (Cash)" else "• Cash Collected",
                value = formatInr(coll.cashCollected, currency)
            )
            StatementKeyValueRow(
                label = if (isTamil) "• ரொக்கமற்ற வசூல் (UPI / வங்கி)" else "• Non-Cash (UPI / Bank / Cheque)",
                value = formatInr(coll.nonCashCollected, currency)
            )
            if (!isOverall) {
                StatementKeyValueRow(
                    label = if (isTamil) "• இந்தக் கால வேலைக்காக" else "• Applied to Current Period Work",
                    value = formatInr(coll.collectedForCurrentPeriodWork, currency)
                )
                StatementKeyValueRow(
                    label = if (isTamil) "• முந்தைய பாக்கி வசூல்" else "• Collected for Prior Period Dues",
                    value = formatInr(coll.collectedForPriorPeriodDues, currency),
                    valueColor = Color(0xFF0369A1)
                )
            }
            if (coll.undatedLegacyCollected > 0.0) {
                StatementKeyValueRow(
                    label = if (isTamil) "தேதியற்ற பழைய வசூல் (Overall மட்டும்)" else "Undated Legacy Receipts (Overall-only)",
                    value = formatInr(coll.undatedLegacyCollected, currency),
                    valueColor = Color(0xFF92400E)
                )
            }
        }
    }
}

@Composable
internal fun StatementExpensesFundingCard(
    snapshot: MonthlyBusinessStatementSnapshot,
    currency: String,
    isTamil: Boolean
) {
    val exp = snapshot.expenseSummary
    val profit = snapshot.profitability
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        modifier = Modifier.fillMaxWidth().testTag("statement_expenses_funding_card")
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatementCardTitle(
                icon = Icons.Default.LocalGasStation,
                title = if (isTamil) "நிதி மூலம் வாரியான செலவுகள்" else "Expenses by Funding Source",
                tint = Color(0xFFDC2626)
            )
            StatementKeyValueRow(
                label = "${exp.businessPaid.label(isTamil)} (${exp.businessPaid.count})",
                value = formatInr(profit.businessPaidExpensesNet, currency),
                valueColor = Color(0xFFDC2626)
            )
            StatementKeyValueRow(
                label = "${exp.personallyFundedIPaid.label(isTamil)} (${exp.personallyFundedIPaid.count})",
                value = formatInr(profit.personallyFundedExpensesNet, currency),
                valueColor = Color(0xFF7C3AED)
            )
            if (profit.loanFundedExpensesNet != 0.0 || exp.loanFunded.count > 0) {
                StatementKeyValueRow(
                    label = "${exp.loanFunded.label(isTamil)} (${exp.loanFunded.count})",
                    value = formatInr(profit.loanFundedExpensesNet, currency)
                )
            }
            if (profit.unknownFundingExpensesNet != 0.0 || exp.unknownFunding.count > 0) {
                StatementKeyValueRow(
                    label = "${exp.unknownFunding.label(isTamil)} (${exp.unknownFunding.count})",
                    value = formatInr(profit.unknownFundingExpensesNet, currency),
                    valueColor = Color(0xFF92400E)
                )
            }
            HorizontalDivider(color = Color(0xFFF1F5F9))
            StatementKeyValueRow(
                label = exp.combinedOperating.label(isTamil),
                value = formatInr(profit.totalOperatingExpensesNet, currency),
                valueColor = Color(0xFF0F172A),
                bold = true
            )
        }
    }
}

@Composable
internal fun StatementCashReconciliationCard(
    snapshot: MonthlyBusinessStatementSnapshot,
    currency: String,
    isTamil: Boolean
) {
    val cash = snapshot.cashReconciliation
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        modifier = Modifier.fillMaxWidth().testTag("statement_cash_reconciliation_card")
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatementCardTitle(
                icon = Icons.Default.AccountBalanceWallet,
                title = if (isTamil) "ரொக்க விவரம்" else "Cash Details",
                tint = Color(0xFF0F5132)
            )
            if (!snapshot.metadata.period.isOverall) {
                CashStatusRow(
                    label = if (isTamil) "தொடக்க ரொக்கம்" else "Opening Cash",
                    status = cash.openingCashBalance,
                    currency = currency,
                    isTamil = isTamil,
                    isClosing = false,
                    testTag = "statement_opening_cash"
                )
            }
            StatementKeyValueRow(
                label = if (isTamil) "+ பெற்ற ரொக்கம்" else "+ Cash received",
                value = formatInr(cash.verifiedCashInflows, currency),
                valueColor = Color(0xFF15803D)
            )
            StatementKeyValueRow(
                label = if (isTamil) "− ரொக்கத்திலிருந்து செலுத்திய செலவுகள்" else "− Expenses paid from cash",
                value = formatInr(cash.verifiedBusinessCashOutflows, currency),
                valueColor = Color(0xFFDC2626)
            )
            StatementKeyValueRow(
                label = if (isTamil) "− பங்குதாரர்கள் எடுத்த தொகை" else "− Money taken by Partners",
                value = formatInr(cash.verifiedWithdrawalsOutflows, currency),
                valueColor = Color(0xFFD97706)
            )
            if (cash.verifiedCashAdjustments != 0.0 || cash.adjustmentsCount > 0) {
                StatementKeyValueRow(
                    label = if (isTamil) "± ரொக்க திருத்தங்கள் (${cash.adjustmentsCount})" else "± Cash corrections (${cash.adjustmentsCount})",
                    value = formatInr(cash.verifiedCashAdjustments, currency)
                )
            }
            if (cash.verifiedStage3CashDelta != 0.0) {
                StatementKeyValueRow(
                    label = if (isTamil) "± கடன் / தீர்வு ரொக்க மாற்றம்" else "± Loan / settlement cash change",
                    value = formatInr(cash.verifiedStage3CashDelta, currency)
                )
            }
            StatementKeyValueRow(
                label = if (isTamil) "ரொக்க அதிகரிப்பு / குறைவு" else "Cash increased or decreased",
                value = formatInr(cash.verifiedNetCashMovement, currency),
                valueColor = if (cash.verifiedNetCashMovement >= 0) Color(0xFF15803D) else Color(0xFFDC2626),
                bold = true
            )
            HorizontalDivider(color = Color(0xFFF1F5F9))
            CashStatusRow(
                label = if (isTamil) "இறுதி ரொக்கம்" else "Closing Cash",
                status = cash.closingCashBalance,
                currency = currency,
                isTamil = isTamil,
                isClosing = true,
                testTag = "statement_closing_cash"
            )
            val primaryCashReason = (cash.closingCashBalance as? CashBalanceStatus.Unverified)?.reasons?.firstOrNull()
                ?: (cash.openingCashBalance as? CashBalanceStatus.Unverified)?.reasons?.firstOrNull()
            if (primaryCashReason != null) {
                Text(
                    text = com.example.ui.util.PlainCashStatusFormatter.plainReasonDetail(primaryCashReason, isTamil),
                    fontSize = 11.5.sp,
                    color = Color(0xFF64748B),
                    modifier = Modifier.testTag("statement_cash_plain_explanation")
                )
            } else if (cash.openingCashBalance is CashBalanceStatus.Recorded || cash.closingCashBalance is CashBalanceStatus.Recorded) {
                Text(
                    text = com.example.ui.util.PlainCashStatusFormatter.recordedCashExplanation(
                        isTamil = isTamil,
                        isOverall = snapshot.metadata.period.isOverall
                    ),
                    fontSize = 11.5.sp,
                    color = Color(0xFF475569),
                    modifier = Modifier.testTag("statement_cash_plain_explanation")
                )
            }
            com.example.ui.components.ViewBalanceDetailsCard(
                breakdown = com.example.ui.util.UnifiedCashProjection.breakdownFromStatement(snapshot),
                currency = currency,
                isTamil = isTamil
            )
        }
    }
}

@Composable
internal fun StatementPartnerAccountsCard(
    snapshot: MonthlyBusinessStatementSnapshot,
    currency: String,
    isTamil: Boolean
) {
    val partnerSummary = snapshot.partnerSummary
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        modifier = Modifier.fillMaxWidth().testTag("statement_partners_card")
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatementCardTitle(
                icon = Icons.Default.Group,
                title = if (isTamil) "பங்குதாரர் கணக்குகள்" else "Partner Accounts",
                tint = Color(0xFF7C3AED)
            )
            StatementKeyValueRow(
                label = if (isTamil) "இந்தக் கால பகிர்வு லாபம்" else "Profit to share this period",
                value = formatInr(partnerSummary.periodDistributableProfit, currency),
                valueColor = Color(0xFF0F5132),
                bold = true
            )
            Text(
                text = if (isTamil) {
                    "தேதி வடிகட்டியை மாற்றினாலும் அனைத்து கால மீதித் தொகை மாறாது."
                } else {
                    "All-time remaining amounts stay the same even when you change the date filter."
                },
                fontSize = 11.sp,
                color = Color(0xFF64748B)
            )
            if (partnerSummary.periodAccounts.isEmpty()) {
                Text(
                    text = if (isTamil) "பங்குதாரர் கணக்குகள் இல்லை" else "No partner accounts recorded for this filter.",
                    fontSize = 12.5.sp,
                    color = Color(0xFF64748B)
                )
            } else {
                val isMultiPartner = partnerSummary.periodAccounts.size > 1
                partnerSummary.periodAccounts.forEach { acct ->
                    val resolvedRole = com.example.ui.util.businessDisplayRole(acct.role, isMultiPartner)
                    val localizedRole = com.example.data.auth.RoleUtils.getRoleDisplayName(resolvedRole, isTamil)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFF8FAFC),
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    text = "${acct.partnerName} ($localizedRole)",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F172A)
                                )
                                Text(
                                    text = "${String.format(java.util.Locale.ENGLISH, "%.1f", acct.profitSharePercentage)}%",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF0F5132)
                                )
                            }
                            StatementKeyValueRow(
                                label = if (isTamil) "இந்தக் கால லாபப் பங்கு" else "Profit earned this period",
                                value = formatInr(acct.periodEarnedProfitShare, currency)
                            )
                            StatementKeyValueRow(
                                label = if (isTamil) "சொந்தமாகச் செலுத்திய செலவுகள்" else "Personal expenses paid",
                                value = formatInr(acct.periodPersonalInvestmentsIPaid, currency)
                            )
                            StatementKeyValueRow(
                                label = if (isTamil) "இந்தக் காலத்தில் எடுத்த தொகை" else "Money taken this period",
                                value = formatInr(acct.periodTotalWithdrawals, currency),
                                valueColor = Color(0xFFD97706)
                            )
                            StatementKeyValueRow(
                                label = if (isTamil) "அனைத்து கால மீதிப் பெற வேண்டிய தொகை" else "Remaining amount to receive — All time",
                                value = formatInr(acct.cumulativeLiveEntitlement, currency),
                                valueColor = if (acct.cumulativeLiveEntitlement >= 0.0) Color(0xFF0F5132) else Color(0xFFDC2626),
                                bold = true
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StatementReceivablesAndDisclosuresCard(
    snapshot: MonthlyBusinessStatementSnapshot,
    currency: String,
    isTamil: Boolean
) {
    val rec = snapshot.receivablesSummary
    val disc = snapshot.disclosure
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
            modifier = Modifier.fillMaxWidth().testTag("statement_receivables_card")
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatementCardTitle(
                    icon = Icons.Default.PendingActions,
                    title = if (isTamil) "வாடிக்கையாளர் பாக்கி சுருக்கம்" else "Customer Receivables Summary",
                    tint = Color(0xFFE11D48)
                )
                StatementKeyValueRow(
                    label = if (isTamil) "தற்போதைய மொத்த வாடிக்கையாளர் பாக்கி (${rec.liveDueCustomerCount})" else "Live Total Customer Dues (${rec.liveDueCustomerCount})",
                    value = formatInr(rec.liveTotalCustomerDues, currency),
                    valueColor = Color(0xFFDC2626),
                    bold = true
                )
                StatementKeyValueRow(
                    label = if (isTamil) "இந்தக் காலத்தில் செலுத்தப்படாத புதிய வேலை" else "Period Unpaid Work (as of Period End)",
                    value = formatInr(rec.periodNewUnpaidWorkAsOfPeriodEnd, currency)
                )
            }
        }

        val notices = disc.notices(isTamil)
        val p = disc.pendingAndRejected
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFFFFBEB)),
            border = BorderStroke(1.dp, Color(0xFFFDE68A)),
            modifier = Modifier.fillMaxWidth().testTag("statement_disclosures_card")
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatementCardTitle(
                    icon = if (p.hasPending || p.needsReview) Icons.Default.WarningAmber else Icons.Default.Info,
                    title = if (isTamil) "தரவு முழுமை & அறிக்கை குறிப்புகள்" else "Data Completeness & Reporting Criteria",
                    tint = Color(0xFF92400E)
                )
                if (p.hasPending || p.needsReview) {
                    Text(
                        text = if (isTamil) {
                            "விலக்கப்பட்ட நிலுவை/நிராகரிக்கப்பட்டவை: பணிகள் ${p.pendingJobCount}, வசூல் ${p.pendingPaymentCount}, செலவு ${p.pendingExpenseCount}, எடுப்பு ${p.pendingWithdrawalCount}, நிராகரிப்பு ${p.rejectedQueueOpCount}"
                        } else {
                            "Excluded pending/unconfirmed: Jobs ${p.pendingJobCount}, Receipts ${p.pendingPaymentCount}, Expenses ${p.pendingExpenseCount}, Withdrawals ${p.pendingWithdrawalCount}, Rejected ${p.rejectedQueueOpCount}"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF92400E)
                    )
                }
                notices.forEach { n ->
                    Text(text = "• $n", fontSize = 11.5.sp, color = Color(0xFF78350F))
                }
                snapshot.metadata.reportingCriteriaNotes.filter { it !in notices }.take(4).forEach { note ->
                    Text(text = "• $note", fontSize = 11.5.sp, color = Color(0xFF475569))
                }
            }
        }
    }
}

@Composable
private fun CashStatusRow(
    label: String,
    status: CashBalanceStatus,
    currency: String,
    isTamil: Boolean,
    isClosing: Boolean = false,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth().testTag(testTag),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF0F172A),
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        when (status) {
            is CashBalanceStatus.Verified -> Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = status.plainDisplayText(isTamil, { formatInr(it, currency) }, isClosing = isClosing),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (status.isReconstructed) Color(0xFF0369A1) else Color(0xFF15803D)
                )
                Text(
                    text = com.example.ui.util.PlainCashStatusFormatter.statusBadgeLabel(status, isTamil),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (status.isReconstructed) Color(0xFF0369A1) else Color(0xFF15803D)
                )
            }
            is CashBalanceStatus.Recorded -> Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = status.plainDisplayText(isTamil, { formatInr(it, currency) }, isClosing = isClosing),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0F172A)
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color(0xFFE0F2FE)
                ) {
                    Text(
                        text = com.example.ui.util.PlainCashStatusFormatter.statusBadgeLabel(status, isTamil),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF0369A1),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
            is CashBalanceStatus.Unverified -> Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFFFEF3C7),
                border = BorderStroke(1.dp, Color(0xFFF59E0B))
            ) {
                Text(
                    text = status.plainDisplayText(isTamil, { formatInr(it, currency) }, isClosing = isClosing),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF92400E),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun StatementCardTitle(icon: ImageVector, title: String, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
        Text(text = title, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
    }
}

@Composable
private fun MetricBox(
    label: String,
    value: String,
    hint: String,
    accent: Color,
    bg: Color,
    border: Color,
    modifier: Modifier = Modifier
) {
    Surface(shape = RoundedCornerShape(12.dp), color = bg, border = BorderStroke(1.dp, border), modifier = modifier) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(text = label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF334155))
            Text(text = value, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = accent)
            Text(text = hint, fontSize = 10.sp, color = Color(0xFF64748B))
        }
    }
}

@Composable
internal fun StatementKeyValueRow(
    label: String,
    value: String,
    valueColor: Color = Color(0xFF334155),
    bold: Boolean = false
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            color = if (bold) Color(0xFF0F172A) else Color(0xFF475569),
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            fontSize = if (bold) 13.5.sp else 12.5.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold,
            color = valueColor
        )
    }
}
