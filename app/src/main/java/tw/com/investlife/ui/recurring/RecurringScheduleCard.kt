package tw.com.investlife.ui.recurring

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.RecurringExecutionMode
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringHolidayPolicy
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.OverflowMenu
import tw.com.investlife.ui.components.OverflowMenuItem
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.components.formatShares
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** 排程卡：先看買什麼、多久一次、下次哪天；過往執行紀錄按需展開。 */
@Composable
internal fun RecurringScheduleCard(
    card: RecurringScheduleCardUiModel,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val schedule = card.schedule
    var showHistory by rememberSaveable(schedule.id) { mutableStateOf(false) }
    val visibleOccurrences = if (showHistory) card.recentOccurrences else card.recentOccurrences.take(1)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(spacing.cardCornerRadius),
        color = colors.cardBackground,
        border = BorderStroke(1.dp, colors.cardBorder),
    ) {
        Column(modifier = Modifier.padding(start = spacing.cardPadding, top = 4.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = card.targetTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val enabledLabel = stringResource(R.string.recurring_enabled_switch)
                Switch(
                    checked = schedule.isEnabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .semantics { contentDescription = enabledLabel },
                )
                OverflowMenu(
                    contentDescription = stringResource(R.string.common_more_actions),
                    items = listOf(
                        OverflowMenuItem(label = stringResource(R.string.recurring_form_edit_title), onClick = onEdit),
                        OverflowMenuItem(
                            label = stringResource(R.string.recurring_delete_desc),
                            isDestructive = true,
                            onClick = onDelete,
                        ),
                    ),
                )
            }
            Column(
                modifier = Modifier.padding(end = spacing.cardPadding),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = scheduleSummary(card),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                NextOccurrenceText(card)
                if (visibleOccurrences.isNotEmpty()) {
                    HorizontalDivider(color = colors.cardBorder, modifier = Modifier.padding(top = 4.dp))
                    visibleOccurrences.forEach { OccurrenceRow(it) }
                    if (card.recentOccurrences.size > 1) {
                        TextButton(
                            onClick = { showHistory = !showHistory },
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Text(
                                if (showHistory) {
                                    stringResource(R.string.common_show_less)
                                } else {
                                    stringResource(R.string.recurring_show_history_format, card.recentOccurrences.size)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 例如「定期定額 · 每月 6、16 日 · NT$ 5,000 · 元大證券」；預設值不顯示。 */
@Composable
private fun scheduleSummary(card: RecurringScheduleCardUiModel): String {
    val schedule = card.schedule
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    return buildList {
        val shares = schedule.shares
        val amount = schedule.amount
        add(
            stringResource(
                when {
                    schedule.scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT -> R.string.recurring_type_credit
                    shares != null -> R.string.recurring_kind_by_shares
                    else -> R.string.recurring_kind_by_amount
                },
            ),
        )
        when (schedule.frequencyType) {
            RecurringFrequencyType.MONTHLY_DAYS ->
                add(stringResource(R.string.recurring_monthly_format, card.monthlyDays.joinToString("、")))
            RecurringFrequencyType.WEEKLY_DAYS -> add(
                stringResource(
                    R.string.recurring_weekly_format,
                    card.weeklyDays.joinToString("、") { it.getDisplayName(TextStyle.NARROW, Locale.TAIWAN) },
                ),
            )
        }
        when {
            schedule.scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT -> add(
                stringResource(
                    when (schedule.fundSource) {
                        CreditLoanFundSource.ACCOUNT_CASH -> R.string.credit_loan_fund_account_cash
                        CreditLoanFundSource.EXTERNAL_FUNDS -> R.string.credit_loan_fund_external
                    },
                ),
            )
            shares != null -> add(
                (if (InvestLifeTheme.isPrivacyMode) SHORT_PRIVACY_MASK else shares.formatShares()) +
                    stringResource(R.string.common_shares_suffix),
            )
            amount != null -> {
                val amountText = if (InvestLifeTheme.isPrivacyMode) SHORT_PRIVACY_MASK else amount.formatFinancial()
                add("NT$ $amountText")
            }
        }
        if (schedule.scheduleType == RecurringScheduleType.STOCK_DCA) {
            if (card.targetSubtitle.isNotBlank()) add(card.targetSubtitle)
            if (schedule.executionMode == RecurringExecutionMode.AUTO_EXECUTE) {
                add(stringResource(R.string.recurring_mode_auto))
            }
        }
        when (schedule.holidayPolicy) {
            RecurringHolidayPolicy.NEXT_TRADING_DAY -> Unit
            RecurringHolidayPolicy.PREVIOUS_TRADING_DAY -> add(stringResource(R.string.recurring_holiday_prev))
            RecurringHolidayPolicy.CALENDAR_DAY -> add(stringResource(R.string.recurring_holiday_calendar))
        }
        schedule.endDate?.let { add(stringResource(R.string.recurring_until_format, it.format(dateFormatter))) }
    }.joinToString(" · ")
}

@Composable
private fun NextOccurrenceText(card: RecurringScheduleCardUiModel) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd（E）", Locale.TAIWAN) }
    val next = card.nextOccurrence
    if (!card.schedule.isEnabled || next == null) {
        Text(
            text = stringResource(
                when {
                    !card.schedule.isEnabled -> R.string.recurring_next_paused
                    card.isLoanRepaid -> R.string.recurring_next_loan_repaid
                    else -> R.string.recurring_next_none
                },
            ),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textMuted,
        )
        return
    }
    FinancialText(
        text = stringResource(R.string.recurring_next_format, next.scheduledFor.format(dateFormatter)),
        style = InvestLifeTheme.financialTypography.listValue,
        color = colors.textPrimary,
    )
    val notes = buildList {
        if (card.runsAfterCloseToday) add(stringResource(R.string.recurring_next_after_close))
        if (next.dueDate != next.scheduledFor) {
            add(stringResource(R.string.recurring_next_moved_format, next.dueDate.monthValue, next.dueDate.dayOfMonth))
        }
        if (!next.calendarConfirmed) add(stringResource(R.string.recurring_next_unconfirmed))
    }
    if (notes.isNotEmpty()) {
        Text(
            text = notes.joinToString(" · "),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textMuted,
        )
    }
}

@Composable
private fun OccurrenceRow(occurrence: RecurringOccurrence) {
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val dateText = occurrence.scheduledFor.format(dateFormatter)
        FinancialText(
            text = if (occurrence.dueDate == occurrence.scheduledFor) {
                dateText
            } else {
                stringResource(
                    R.string.recurring_occurrence_moved_format,
                    dateText,
                    occurrence.dueDate.monthValue,
                    occurrence.dueDate.dayOfMonth,
                )
            },
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.textSecondary,
        )
        val (statusRes, tone) = when (occurrence.status) {
            RecurringOccurrenceStatus.PENDING -> R.string.recurring_status_pending to BadgeTone.WARNING
            RecurringOccurrenceStatus.DONE -> R.string.recurring_status_done to BadgeTone.SAFE
            RecurringOccurrenceStatus.SKIPPED -> R.string.recurring_status_skipped to BadgeTone.FLAT
            RecurringOccurrenceStatus.INSUFFICIENT_CASH -> R.string.recurring_status_insufficient_cash to BadgeTone.DANGER
            RecurringOccurrenceStatus.FAILED -> R.string.recurring_status_failed to BadgeTone.DANGER
        }
        ProfitLossBadge(text = stringResource(statusRes), tone = tone, isMasked = false)
    }
}
