package tw.com.investlife.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.LabeledAmount
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.worker.WorkScheduler
import java.time.Instant
import java.time.format.DateTimeFormatter

@Composable
internal fun HomeHeroSummaryCard(
    summary: HomeSummaryUiModel,
    isRefreshingQuotes: Boolean,
    lastQuoteUpdatedMillis: Long?,
    isIntradayQuote: Boolean,
    onOpenLiabilities: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing

    MetricCard(
        title = stringResource(R.string.home_summary_card_title_format, summary.includedAccountCount),
        featured = true,
        headerTrailing = if (summary.showAnnualizedReturn) {
            {
                ProfitLossBadge(
                    text = "XIRR ${summary.annualizedXirrPercent.toPlainString()}%",
                    tone = BadgeTone.BRAND,
                )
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.home_invested_capital),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = summary.totalInvestedCapital,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                }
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

        QuoteStatusText(isRefreshingQuotes, lastQuoteUpdatedMillis, isIntradayQuote)
    }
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

@Composable
private fun QuoteStatusText(isRefreshing: Boolean, updatedMillis: Long?, isIntraday: Boolean) {
    val timeFormatter = remember { DateTimeFormatter.ofPattern("MM/dd HH:mm") }
    val text = when {
        isRefreshing -> stringResource(R.string.quote_refreshing)
        updatedMillis != null -> stringResource(
            if (isIntraday) R.string.quote_updated_intraday else R.string.quote_updated_closing,
            Instant.ofEpochMilli(updatedMillis).atZone(WorkScheduler.TAIPEI_ZONE).format(timeFormatter),
        )
        else -> return
    }
    Text(
        text = text,
        style = InvestLifeTheme.financialTypography.secondaryLabel,
        color = InvestLifeTheme.colors.textMuted,
    )
}
