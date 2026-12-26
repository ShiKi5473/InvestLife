package tw.com.investlife.ui.credit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanStatus
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.InlineLabeledAmount
import tw.com.investlife.ui.components.OverflowMenu
import tw.com.investlife.ui.components.OverflowMenuItem
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.RecordActions
import tw.com.investlife.ui.components.RecordRow
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.components.formatPrice
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.format.DateTimeFormatter

/** 信貸卡：先回答「還欠多少、下一期繳多少、何時還清」，貸款條件收在最後一行。 */
@Composable
internal fun CreditLoanCard(
    card: CreditLoanCardUiModel,
    isPrivacyMode: Boolean,
    onEditLoan: () -> Unit,
    onDeleteLoan: () -> Unit,
    onViewPlan: () -> Unit,
    onSimulatePrepayment: () -> Unit,
    onAddPayment: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val loan = card.loan
    val isRepaid = card.remaining.isEmpty()
    val isDisbursed = !card.today.isBefore(loan.startDate)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(spacing.cardCornerRadius),
        color = colors.cardBackground,
        border = BorderStroke(1.dp, colors.cardBorder),
    ) {
        Column(modifier = Modifier.padding(start = spacing.cardPadding, top = 4.dp, bottom = spacing.cardPadding)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${loan.name}（${loan.bank}）",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (loan.status == CreditLoanStatus.CLOSED) {
                    ProfitLossBadge(
                        text = stringResource(R.string.credit_loan_status_closed),
                        tone = BadgeTone.SAFE,
                        isMasked = false,
                    )
                }
                OverflowMenu(
                    contentDescription = stringResource(R.string.common_more_actions),
                    items = buildList {
                        if (!isRepaid && isDisbursed) {
                            add(
                                OverflowMenuItem(
                                    label = stringResource(R.string.credit_loan_simulate_button),
                                    onClick = onSimulatePrepayment,
                                ),
                            )
                        }
                        add(
                            OverflowMenuItem(
                                label = stringResource(R.string.credit_loan_form_edit_title),
                                onClick = onEditLoan,
                            ),
                        )
                        add(
                            OverflowMenuItem(
                                label = stringResource(R.string.credit_loan_delete_loan_desc),
                                isDestructive = true,
                                onClick = onDeleteLoan,
                            ),
                        )
                    },
                )
            }
            Column(
                modifier = Modifier.padding(end = spacing.cardPadding),
                verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
            ) {
                if (isDisbursed) OutstandingSection(card, isPrivacyMode) else NotDisbursedSection(card, isPrivacyMode)
                if (!isRepaid) RemainingPlanSection(card, isPrivacyMode)
                Text(
                    text = loanTermsText(card),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onViewPlan, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.credit_loan_schedule_button))
                    }
                    Button(onClick = onAddPayment, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.credit_loan_add_payment_button))
                    }
                }
            }
        }
    }
}

@Composable
private fun NotDisbursedSection(card: CreditLoanCardUiModel, isPrivacyMode: Boolean) {
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PrivacyMaskableText(
            amount = card.loan.principal,
            style = InvestLifeTheme.financialTypography.primaryAsset,
            isMasked = isPrivacyMode,
            prefix = "NT$ ",
        )
        Text(
            text = stringResource(R.string.credit_loan_not_disbursed_format, card.loan.startDate.format(dateFormatter)),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun OutstandingSection(card: CreditLoanCardUiModel, isPrivacyMode: Boolean) {
    val colors = InvestLifeTheme.colors
    val principal = card.loan.principal
    val repaidRatio = if (principal.signum() > 0) {
        (principal - card.outstandingPrincipal).divide(principal, 4, RoundingMode.HALF_UP).coerceIn(BigDecimal.ZERO, BigDecimal.ONE)
    } else {
        BigDecimal.ZERO
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PrivacyMaskableText(
            amount = card.outstandingPrincipal,
            style = InvestLifeTheme.financialTypography.primaryAsset,
            isMasked = isPrivacyMode,
            prefix = "NT$ ",
        )
        LinearProgressIndicator(
            progress = { repaidRatio.toFloat() },
            modifier = Modifier.fillMaxWidth(),
            color = colors.brandAccent,
            trackColor = colors.surfaceElevated,
            drawStopIndicator = {},
        )
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = stringResource(
                    R.string.credit_loan_repaid_ratio_format,
                    repaidRatio.multiply(FinancialConstants.HUNDRED).formatFinancial(),
                ),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
            InlineLabeledAmount(
                label = stringResource(R.string.credit_loan_principal_total_label),
                amount = principal,
                isMasked = isPrivacyMode,
            )
        }
    }
}

@Composable
private fun RemainingPlanSection(card: CreditLoanCardUiModel, isPrivacyMode: Boolean) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val next = card.remaining.first()
    val isOverdue = next.dueDate.isBefore(card.today)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PlanLine(
            label = stringResource(R.string.credit_loan_next_payment_format, next.periodNo, next.dueDate.format(dateFormatter)),
            amount = next.scheduledPayment,
            isPrivacyMode = isPrivacyMode,
        )
        if (isOverdue) {
            Text(
                text = stringResource(R.string.credit_loan_next_payment_overdue),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.warning,
            )
        }
        PlanLine(
            label = stringResource(
                R.string.credit_loan_payoff_format,
                card.remaining.last().dueDate.format(dateFormatter),
                card.remaining.size,
            ),
            amount = card.remaining.sumOf { it.scheduledInterest },
            amountLabel = stringResource(R.string.credit_loan_remaining_interest_label),
            isPrivacyMode = isPrivacyMode,
        )
    }
}

@Composable
private fun PlanLine(label: String, amount: BigDecimal, isPrivacyMode: Boolean, amountLabel: String? = null) {
    val labelStyle = InvestLifeTheme.financialTypography.secondaryLabel
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FinancialText(
            text = label,
            style = labelStyle,
            color = InvestLifeTheme.colors.textSecondary,
            modifier = Modifier.weight(1f),
            maxLines = 2,
        )
        if (amountLabel == null) {
            PrivacyMaskableText(
                amount = amount,
                style = InvestLifeTheme.financialTypography.listValue,
                isMasked = isPrivacyMode,
            )
        } else {
            InlineLabeledAmount(label = amountLabel, amount = amount, isMasked = isPrivacyMode)
        }
    }
}

/** 例如「年利率 2.88% · 84 期 · 每月 20 日 · 撥入國泰證券」；已過期的綁約不再顯示。 */
@Composable
private fun loanTermsText(card: CreditLoanCardUiModel): String {
    val loan = card.loan
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    return buildList {
        add(stringResource(R.string.credit_loan_rate_format, card.currentAnnualRatePercent.formatPrice()))
        add(stringResource(R.string.credit_loan_term_format, loan.termMonths, loan.paymentDay))
        if (loan.gracePeriodMonths > 0) add(stringResource(R.string.credit_loan_grace_format, loan.gracePeriodMonths))
        loan.lockInEndDate?.takeIf { it >= card.today }?.let {
            add(stringResource(R.string.credit_loan_lockin_format, it.format(dateFormatter)))
        }
        card.depositAccountName?.let { add(stringResource(R.string.credit_loan_deposited_badge_format, it)) }
    }.joinToString(" · ")
}

@Composable
internal fun CreditLoanPaymentRow(
    payment: CreditLoanPayment,
    index: Int,
    count: Int,
    isExpanded: Boolean,
    isPrivacyMode: Boolean,
    dateText: String,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val masked = { amount: BigDecimal -> if (isPrivacyMode) SHORT_PRIVACY_MASK else amount.formatFinancial() }
    val periodNo = payment.periodNo
    RecordRow(
        title = when {
            periodNo != null -> stringResource(R.string.credit_loan_schedule_period_format, periodNo)
            payment.principal.signum() > 0 -> stringResource(R.string.credit_loan_payment_type_prepayment)
            payment.interest.signum() > 0 -> stringResource(R.string.credit_loan_payment_type_interest)
            else -> stringResource(R.string.credit_loan_payment_type_other)
        },
        supporting = buildList {
            add(dateText)
            // 只有一種款項時與右側總額相同，不重複
            val total = payment.totalCashOutflow
            if (payment.principal.signum() > 0 && payment.principal < total) {
                add(stringResource(R.string.credit_loan_payment_principal_format, masked(payment.principal)))
            }
            if (payment.interest.signum() > 0 && payment.interest < total) {
                add(stringResource(R.string.credit_loan_payment_interest_format, masked(payment.interest)))
            }
        }.joinToString(" · "),
        index = index,
        count = count,
        isExpanded = isExpanded,
        onClick = onClick,
        details = {
            HorizontalDivider(color = InvestLifeTheme.colors.cardBorder)
            val extraCost = payment.penalty + payment.fee
            Text(
                text = listOfNotNull(
                    stringResource(
                        when (payment.fundSource) {
                            CreditLoanFundSource.EXTERNAL_FUNDS -> R.string.credit_loan_fund_external
                            CreditLoanFundSource.ACCOUNT_CASH -> R.string.credit_loan_fund_account_cash
                        },
                    ),
                    if (extraCost.signum() > 0) {
                        stringResource(R.string.credit_loan_payment_extra_cost_format, masked(extraCost))
                    } else {
                        null
                    },
                    payment.note.takeIf { it.isNotBlank() },
                ).joinToString(" · "),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = InvestLifeTheme.colors.textSecondary,
            )
            RecordActions(onDelete = onDelete, onEdit = onEdit)
        },
    ) {
        PrivacyMaskableText(
            amount = payment.totalCashOutflow,
            style = InvestLifeTheme.financialTypography.listValue,
            isMasked = isPrivacyMode,
        )
    }
}
