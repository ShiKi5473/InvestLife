package tw.com.investlife.ui.credit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.CreditLoanPrepaymentMode
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.usecase.CreditLoanSchedulePeriod
import tw.com.investlife.domain.usecase.PrepaymentSimulation
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.RecordRow
import tw.com.investlife.ui.components.RecordRowGap
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.ShowAllButton
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.components.formatPrice
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.ThousandsSeparatorVisualTransformation
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal
import java.time.format.DateTimeFormatter

private const val COLLAPSED_PERIOD_COUNT = 12

/** 還款計畫：依實際還款推算到還清；另可切換看核貸時的原始攤還表。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreditLoanPlanSheet(
    card: CreditLoanCardUiModel,
    isPrivacyMode: Boolean,
    onDismiss: () -> Unit,
) {
    var showOriginal by rememberSaveable { mutableStateOf(card.remaining.isEmpty()) }
    var showAll by rememberSaveable(showOriginal) { mutableStateOf(false) }
    val periods = if (showOriginal) card.schedule else card.remaining
    val visiblePeriods = if (showAll) periods else periods.take(COLLAPSED_PERIOD_COUNT)
    val totalInterest = remember(periods) { periods.sumOf { it.scheduledInterest } }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.credit_loan_schedule_title_format, card.loan.name),
        subtitle = stringResource(
            R.string.credit_loan_schedule_summary_format,
            periods.size,
            if (isPrivacyMode) SHORT_PRIVACY_MASK else totalInterest.formatFinancial(),
        ),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !showOriginal,
                enabled = card.remaining.isNotEmpty(),
                onClick = { showOriginal = false },
                label = { Text(stringResource(R.string.credit_loan_plan_remaining)) },
            )
            FilterChip(
                selected = showOriginal,
                onClick = { showOriginal = true },
                label = { Text(stringResource(R.string.credit_loan_plan_original)) },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(RecordRowGap)) {
            visiblePeriods.forEachIndexed { index, period ->
                PlanPeriodRow(
                    period = period,
                    // 利率只在換段的那一期標示
                    showRate = index == 0 || periods[index - 1].annualRate.compareTo(period.annualRate) != 0,
                    index = index,
                    count = visiblePeriods.size,
                    isPrivacyMode = isPrivacyMode,
                )
            }
        }
        if (periods.size > COLLAPSED_PERIOD_COUNT) {
            ShowAllButton(showAll, periods.size) { showAll = !showAll }
        }
    }
}

@Composable
private fun PlanPeriodRow(
    period: CreditLoanSchedulePeriod,
    showRate: Boolean,
    index: Int,
    count: Int,
    isPrivacyMode: Boolean,
) {
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val masked = { amount: BigDecimal -> if (isPrivacyMode) SHORT_PRIVACY_MASK else amount.formatFinancial() }
    RecordRow(
        title = listOfNotNull(
            stringResource(R.string.credit_loan_schedule_period_format, period.periodNo),
            period.dueDate.format(dateFormatter),
            if (period.isGracePeriod) stringResource(R.string.credit_loan_schedule_grace_badge) else null,
        ).joinToString(" · "),
        supporting = stringResource(
            R.string.credit_loan_schedule_row_format,
            masked(period.scheduledPrincipal),
            masked(period.scheduledInterest),
            masked(period.endingBalance),
        ),
        index = index,
        count = count,
    ) {
        PrivacyMaskableText(
            amount = period.scheduledPayment,
            style = InvestLifeTheme.financialTypography.listValue,
            isMasked = isPrivacyMode,
        )
        if (showRate) {
            Text(
                text = stringResource(
                    R.string.credit_loan_rate_format,
                    period.annualRate.multiply(FinancialConstants.HUNDRED).formatPrice(),
                ),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = InvestLifeTheme.colors.textMuted,
            )
        }
    }
}

/** 提前還本試算：只推算結果，不會寫入任何紀錄。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PrepaymentSimulationSheet(
    card: CreditLoanCardUiModel,
    isPrivacyMode: Boolean,
    onSimulate: (BigDecimal) -> PrepaymentSimulation?,
    onDismiss: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    var amountText by rememberSaveable { mutableStateOf("") }
    val amount = amountText.toDecimalInputOrNull()?.takeIf { it.signum() > 0 }
    val exceedsOutstanding = amount != null && amount > card.outstandingPrincipal
    val simulation = remember(card, amount) { amount?.takeUnless { exceedsOutstanding }?.let(onSimulate) }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.credit_loan_simulate_button),
        subtitle = stringResource(
            when (card.loan.prepaymentMode) {
                CreditLoanPrepaymentMode.SHORTEN_TERM -> R.string.credit_loan_simulate_mode_shorten
                CreditLoanPrepaymentMode.REDUCE_PAYMENT -> R.string.credit_loan_simulate_mode_reduce
            },
        ),
    ) {
        OutlinedTextField(
            value = amountText,
            onValueChange = { amountText = it },
            label = { Text(stringResource(R.string.credit_loan_simulate_amount_label)) },
            singleLine = true,
            isError = exceedsOutstanding,
            supportingText = {
                Text(
                    stringResource(
                        R.string.credit_loan_simulate_outstanding_format,
                        if (isPrivacyMode) SHORT_PRIVACY_MASK else card.outstandingPrincipal.formatFinancial(),
                    ),
                )
            },
            visualTransformation = ThousandsSeparatorVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        card.loan.lockInEndDate?.takeIf { it >= card.today }?.let {
            Text(
                text = stringResource(R.string.credit_loan_simulate_lockin_warning, it.format(dateFormatter)),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.warning,
            )
        }
        if (simulation != null) {
            MetricCard(title = stringResource(R.string.credit_loan_simulate_saved_interest), featured = true) {
                PrivacyMaskableText(
                    amount = simulation.savedInterest,
                    style = InvestLifeTheme.financialTypography.primaryAsset,
                    color = colors.brandAccent,
                    isMasked = isPrivacyMode,
                    prefix = "NT$ ",
                )
                val after = simulation.after
                if (after == null) {
                    Text(
                        text = stringResource(R.string.credit_loan_simulate_paid_off),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                } else {
                    SimulationChange(
                        label = stringResource(R.string.credit_loan_simulate_payoff_label),
                        before = simulation.before.payoffDate.format(dateFormatter),
                        after = after.payoffDate.format(dateFormatter),
                    )
                    SimulationChange(
                        label = stringResource(R.string.credit_loan_simulate_periods_label),
                        before = simulation.before.periodCount.toString(),
                        after = after.periodCount.toString(),
                    )
                    SimulationChange(
                        label = stringResource(R.string.credit_loan_simulate_payment_label),
                        before = if (isPrivacyMode) SHORT_PRIVACY_MASK else simulation.before.regularPayment.formatFinancial(),
                        after = if (isPrivacyMode) SHORT_PRIVACY_MASK else after.regularPayment.formatFinancial(),
                    )
                }
            }
        }
        Text(
            text = stringResource(R.string.credit_loan_simulate_note),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textMuted,
        )
    }
}

@Composable
private fun SimulationChange(label: String, before: String, after: String) {
    val colors = InvestLifeTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        FinancialText(
            text = if (before == after) after else "$before → $after",
            style = InvestLifeTheme.financialTypography.listValue,
        )
    }
}
