package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.util.AvailableBalanceBreakdown
import kotlin.math.abs

/**
 * Collapsed-by-default reconciliation panel explaining how [AvailableBalanceBreakdown.businessProfit]
 * reconciles to [AvailableBalanceBreakdown.calculatedAvailableCash] from saved business records.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ViewBalanceDetailsCard(
    breakdown: AvailableBalanceBreakdown,
    currency: String = "₹",
    isTamil: Boolean = false,
    finalLabelOverride: String? = null,
    startFromNetBalanceOnly: Boolean = false,
    onOpenCollections: (() -> Unit)? = null,
    onOpenExpenses: (() -> Unit)? = null,
    onOpenWithdrawals: (() -> Unit)? = null,
    onOpenCashHistory: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    fun signedAmount(value: Double): String {
        val absFormatted = formatInr(abs(value), currency)
        return when {
            value > 0.0 -> "+$absFormatted"
            value < 0.0 -> "−$absFormatted"
            else -> formatInr(0.0, currency)
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFFF8FAFC),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("view_balance_details_toggle"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isTamil) "இருப்பு விவரங்களைக் காண்க" else "View Balance Details",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF0F172A)
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) {
                        if (isTamil) "விவரங்களை சுருக்கு" else "Collapse balance details"
                    } else {
                        if (isTamil) "விவரங்களை விரி" else "Expand balance details"
                    },
                    tint = Color(0xFF475569),
                    modifier = Modifier.size(20.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                        .testTag("view_balance_details_panel"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(color = Color(0xFFE2E8F0))

                    if (!breakdown.isOverall && breakdown.openingCashBalance != 0.0) {
                        BalanceDetailRow(
                            label = if (isTamil) "தொடக்க ரொக்கம்" else "Opening cash",
                            value = formatInr(breakdown.openingCashBalance, currency),
                            valueColor = Color(0xFF0F172A)
                        )
                    }

                    if (startFromNetBalanceOnly) {
                        BalanceDetailRow(
                            label = if (isTamil) "நிகர இருப்பு" else "Net Balance",
                            value = formatInr(breakdown.businessProfit, currency),
                            valueColor = when {
                                breakdown.businessProfit > 0.0 -> Color(0xFF15803D)
                                breakdown.businessProfit < 0.0 -> Color(0xFFDC2626)
                                else -> Color(0xFF475569)
                            },
                            bold = true
                        )
                    } else {
                        BalanceDetailRow(
                            label = if (isTamil) "மொத்த வசூல்" else "Total Collected",
                            value = formatInr(breakdown.totalCollected, currency),
                            valueColor = Color(0xFF0F172A)
                        )
                        BalanceDetailRow(
                            label = if (isTamil) "− மொத்த இயக்கச் செலவுகள்" else "− Total Operating Expenses",
                            value = "−${formatInr(breakdown.totalOperatingExpenses, currency)}",
                            valueColor = Color(0xFF475569)
                        )
                        BalanceDetailRow(
                            label = if (isTamil) "= வணிக லாபம்" else "= Business Profit",
                            value = formatInr(breakdown.businessProfit, currency),
                            valueColor = if (breakdown.businessProfit >= 0.0) Color(0xFF15803D) else Color(0xFFDC2626),
                            bold = true
                        )
                    }

                    HorizontalDivider(color = Color(0xFFE2E8F0), modifier = Modifier.padding(vertical = 2.dp))

                    BalanceDetailRow(
                        label = if (isTamil) "+ தனிப்பட்ட முறையில் செலுத்திய செலவுகள் (வணிக ரொக்கத்தில் உள்ளது)"
                        else "+ Personally paid expenses (still in business cash)",
                        value = "+${formatInr(breakdown.personallyPaidExpenses, currency)}",
                        valueColor = Color(0xFF15803D)
                    )
                    if (breakdown.otherNonCashFundedExpenses != 0.0) {
                        BalanceDetailRow(
                            label = if (isTamil) "+ கடன் / பிற பணமில்லா செலவுகள்" else "+ Loan / other non-cash expenses",
                            value = "+${formatInr(breakdown.otherNonCashFundedExpenses, currency)}",
                            valueColor = Color(0xFF15803D)
                        )
                    }
                    BalanceDetailRow(
                        label = if (isTamil) "− டிஜிட்டல் / வங்கி வசூல் (ரொக்கத்தில் இல்லை)"
                        else "− Digital receipts (UPI / bank — not in cash)",
                        value = "−${formatInr(breakdown.digitalReceipts, currency)}",
                        valueColor = Color(0xFFB45309)
                    )
                    BalanceDetailRow(
                        label = if (isTamil) "− பங்குதாரர் எடுத்தது" else "− Partner Withdrawal",
                        value = "−${formatInr(breakdown.partnerWithdrawals, currency)}",
                        valueColor = Color(0xFFDC2626)
                    )
                    BalanceDetailRow(
                        label = buildString {
                            append(if (isTamil) "± ரொக்க திருத்தங்கள்" else "± Cash adjustments")
                            if (breakdown.adjustmentsCount > 0) append(" (${breakdown.adjustmentsCount})")
                        },
                        value = signedAmount(breakdown.cashAdjustments),
                        valueColor = when {
                            breakdown.cashAdjustments > 0.0 -> Color(0xFF15803D)
                            breakdown.cashAdjustments < 0.0 -> Color(0xFFDC2626)
                            else -> Color(0xFF64748B)
                        }
                    )
                    if (breakdown.stage3CashDelta != 0.0) {
                        BalanceDetailRow(
                            label = if (isTamil) "± கடன் / தீர்வு ரொக்க நகர்வுகள்" else "± Loan / settlement cash movements",
                            value = signedAmount(breakdown.stage3CashDelta),
                            valueColor = if (breakdown.stage3CashDelta >= 0.0) Color(0xFF15803D) else Color(0xFFDC2626)
                        )
                    }

                    HorizontalDivider(color = Color(0xFFCBD5E1), modifier = Modifier.padding(vertical = 2.dp))

                    val finalLabel = finalLabelOverride ?: if (breakdown.isOverall) {
                        if (isTamil) "= கிடைக்கக்கூடிய வணிக இருப்பு" else "= Available Business Balance"
                    } else {
                        if (isTamil) "= இறுதி ரொக்க இருப்பு" else "= Closing Cash Balance"
                    }
                    BalanceDetailRow(
                        label = finalLabel,
                        value = formatInr(breakdown.calculatedAvailableCash, currency),
                        valueColor = if (breakdown.calculatedAvailableCash >= 0.0) Color(0xFF072D18) else Color(0xFFDC2626),
                        bold = true
                    )

                    val hasLinks = onOpenCollections != null || onOpenExpenses != null ||
                        onOpenWithdrawals != null || onOpenCashHistory != null
                    if (hasLinks) {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (onOpenCollections != null) {
                                AssistChip(
                                    onClick = onOpenCollections,
                                    label = {
                                        Text(
                                            text = if (isTamil) "வசூல் வரலாறு" else "Collection History",
                                            fontSize = 11.sp
                                        )
                                    },
                                    modifier = Modifier.testTag("balance_detail_link_collections")
                                )
                            }
                            if (onOpenExpenses != null) {
                                AssistChip(
                                    onClick = onOpenExpenses,
                                    label = {
                                        Text(
                                            text = if (isTamil) "செலவுகள்" else "Expenses",
                                            fontSize = 11.sp
                                        )
                                    },
                                    modifier = Modifier.testTag("balance_detail_link_expenses")
                                )
                            }
                            if (onOpenWithdrawals != null) {
                                AssistChip(
                                    onClick = onOpenWithdrawals,
                                    label = {
                                        Text(
                                            text = if (isTamil) "பங்குதாரர் எடுத்தது" else "Partner Withdrawal",
                                            fontSize = 11.sp
                                        )
                                    },
                                    modifier = Modifier.testTag("balance_detail_link_withdrawals")
                                )
                            }
                            if (onOpenCashHistory != null) {
                                AssistChip(
                                    onClick = onOpenCashHistory,
                                    label = {
                                        Text(
                                            text = if (isTamil) "பண வரலாறு" else "History",
                                            fontSize = 11.sp
                                        )
                                    },
                                    modifier = Modifier.testTag("balance_detail_link_history")
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BalanceDetailRow(
    label: String,
    value: String,
    valueColor: Color,
    bold: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            fontSize = if (bold) 12.sp else 11.5.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            color = if (bold) Color(0xFF0F172A) else Color(0xFF475569),
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )
        Text(
            text = value,
            fontSize = if (bold) 12.5.sp else 12.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold,
            color = valueColor
        )
    }
}
