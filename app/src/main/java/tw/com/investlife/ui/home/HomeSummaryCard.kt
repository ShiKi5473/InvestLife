package tw.com.investlife.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.math.XirrCalculator
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.InlineLabeledAmount
import tw.com.investlife.ui.components.LabeledAmount
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.QuoteStatusText
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.LocalDate

@Composable
internal fun HomeHeroSummaryCard(
    summary: HomeSummaryUiModel,
    isRefreshingQuotes: Boolean,
    lastQuoteUpdatedMillis: Long?,
    isIntradayQuote: Boolean,
    quoteDate: LocalDate?,
    onOpenLiabilities: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing

    MetricCard(
        title = stringResource(R.string.home_summary_card_title_format, summary.includedAccountCount),
        featured = true,
        headerTrailing = if (summary.showAnnualizedReturn) {
            {
                ProfitLossBadge(text = summary.xirrBadgeText(), tone = BadgeTone.BRAND)
            }
        } else {
            null
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.microSpacing)) {
            PrivacyMaskableText(
                amount = summary.totalPresentValue,
                style = InvestLifeTheme.financialTypography.primaryAsset,
                prefix = "NT$ ",
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                InlineLabeledAmount(
                    label = stringResource(R.string.home_invested_capital),
                    amount = summary.totalInvestedCapital,
                )
                if (summary.totalLiabilities.signum() > 0) {
                    LiabilityChip(summary, onOpenLiabilities)
                }
            }
        }

        HorizontalDivider(color = colors.cardBorder)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            LabeledAmount(
                label = stringResource(R.string.home_today_pnl),
                amount = summary.todayPnl,
                percent = summary.todayPnlPercent,
                trendColoring = true,
                style = InvestLifeTheme.financialTypography.cardMetric,
                modifier = Modifier.weight(1f),
            )
            LabeledAmount(
                label = stringResource(R.string.home_account_total_pnl),
                amount = summary.totalPnl,
                percent = summary.totalReturnRatePercent,
                trendColoring = true,
                style = InvestLifeTheme.financialTypography.cardMetric,
                modifier = Modifier.weight(1f),
            )
        }

        QuoteStatusText(isRefreshingQuotes, lastQuoteUpdatedMillis, isIntradayQuote, quoteDate)
    }
}

@Composable
private fun HomeSummaryUiModel.xirrBadgeText(): String = when {
    annualizedXirrPercent != null ->
        stringResource(R.string.home_xirr_badge_format, annualizedXirrPercent.toPlainString())
    isXirrPeriodTooShort -> stringResource(R.string.home_xirr_badge_too_short_format, XirrCalculator.MIN_PERIOD_DAYS)
    else -> stringResource(R.string.home_xirr_badge_unavailable)
}

@Composable
private fun LiabilityChip(summary: HomeSummaryUiModel, onClick: () -> Unit) {
    val colors = InvestLifeTheme.colors
    Surface(onClick = onClick, shape = RoundedCornerShape(8.dp), color = colors.warningContainer) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.home_outstanding_liabilities),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.warning,
            )
            PrivacyMaskableText(
                amount = summary.totalLiabilities,
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textPrimary,
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = stringResource(R.string.home_liabilities_tap_hint),
                tint = colors.warning,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
