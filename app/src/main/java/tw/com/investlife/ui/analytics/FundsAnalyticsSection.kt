package tw.com.investlife.ui.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.FundsAnalyticsReport
import tw.com.investlife.domain.analytics.WithdrawalHealthStatus
import tw.com.investlife.ui.analytics.charts.AnalyticsAreaLineChart
import tw.com.investlife.ui.analytics.charts.PeriodFundsColumnChart
import tw.com.investlife.ui.components.CollapsibleCard
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.InlineLabeledAmount
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.theme.InvestLifeTheme

/** 資金進出以月／季／年彙總，不提供逐日 */
private val FUNDS_PERIOD_OPTIONS = listOf(AnalyticsPeriod.MONTH, AnalyticsPeriod.QUARTER, AnalyticsPeriod.YEAR)

internal fun LazyListScope.fundsAnalyticsItems(
    report: FundsAnalyticsReport,
    period: AnalyticsPeriod,
    selectionKey: Any?,
    isPrivacyMode: Boolean,
    onSelectPeriod: (AnalyticsPeriod) -> Unit,
    itemModifier: Modifier,
) {
    item(key = "funds_summary", contentType = "FundsSummary") {
        FundsSummaryCard(report, isPrivacyMode, itemModifier)
    }
    item(key = "funds_chart", contentType = "FundsChart") {
        var showCumulative by rememberSaveable { mutableStateOf(false) }
        MetricCard(
            title = stringResource(R.string.analytics_funds_chart_title),
            modifier = itemModifier,
            headerTrailing = {
                FilterChip(
                    selected = !showCumulative,
                    onClick = { showCumulative = false },
                    label = { Text(stringResource(R.string.analytics_funds_period_flow_label)) },
                )
                FilterChip(
                    selected = showCumulative,
                    onClick = { showCumulative = true },
                    label = { Text(stringResource(R.string.analytics_funds_cumulative_label)) },
                )
            },
        ) {
            PeriodSegmentedSelector(
                selected = period,
                onSelect = onSelectPeriod,
                modifier = Modifier.fillMaxWidth(),
                options = FUNDS_PERIOD_OPTIONS,
            )
            if (showCumulative) {
                AnalyticsAreaLineChart(
                    points = report.cumulativeCapitalSeries,
                    primaryTitle = stringResource(R.string.analytics_funds_cumulative_label),
                    secondaryTitle = null,
                    isPrivacyMode = isPrivacyMode,
                    selectionKey = selectionKey,
                )
            } else {
                PeriodFundsColumnChart(
                    points = report.periodFlowSeries,
                    isPrivacyMode = isPrivacyMode,
                    selectionKey = selectionKey,
                )
            }
        }
    }
    item(key = "funds_withdrawal", contentType = "FundsWithdrawal") {
        WithdrawalCard(report, isPrivacyMode, itemModifier)
    }
}

@Composable
private fun FundsSummaryCard(report: FundsAnalyticsReport, isPrivacyMode: Boolean, modifier: Modifier) {
    val colors = InvestLifeTheme.colors
    MetricCard(
        title = stringResource(R.string.analytics_net_inflow),
        modifier = modifier,
        featured = true,
    ) {
        PrivacyMaskableText(
            amount = report.netInflow,
            style = InvestLifeTheme.financialTypography.primaryAsset,
            color = if (report.netInflow.signum() >= 0) colors.textPrimary else colors.warning,
            isMasked = isPrivacyMode,
            prefix = "NT$ ",
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            InlineLabeledAmount(
                label = stringResource(R.string.analytics_total_deposited),
                amount = report.totalDeposited,
                isMasked = isPrivacyMode,
            )
            if (report.totalWithdrawn.signum() > 0) {
                InlineLabeledAmount(
                    label = stringResource(R.string.analytics_total_withdrawn),
                    amount = report.totalWithdrawn,
                    isMasked = isPrivacyMode,
                )
            }
        }
        HorizontalDivider(color = colors.cardBorder)
        MetricGrid(
            items = buildList {
                add(GridMetric(stringResource(R.string.analytics_total_net_asset), report.totalNetAssetValue))
                if (report.totalLiabilities.signum() > 0) {
                    add(GridMetric(stringResource(R.string.analytics_outstanding_liabilities), report.totalLiabilities))
                }
            },
            columns = 2,
            isMasked = isPrivacyMode,
        )
    }
}

/** 提領的錢來自獲利還是本金；動用本金時預設展開。 */
@Composable
private fun WithdrawalCard(report: FundsAnalyticsReport, isPrivacyMode: Boolean, modifier: Modifier) {
    val colors = InvestLifeTheme.colors
    val secondaryLabel = InvestLifeTheme.financialTypography.secondaryLabel
    CollapsibleCard(
        title = stringResource(R.string.analytics_withdrawal_title),
        modifier = modifier,
        summary = "${report.healthStatus.label} · ${report.activityLevel.label}",
        initiallyExpanded = report.healthStatus != WithdrawalHealthStatus.HEALTHY,
    ) {
        Text(
            text = when (report.healthStatus) {
                WithdrawalHealthStatus.WARNING -> stringResource(
                    R.string.analytics_withdrawal_advice_warning,
                    maskedAmount(report.pendingReplenishAmount, isPrivacyMode),
                )
                WithdrawalHealthStatus.CAUTION -> stringResource(R.string.analytics_withdrawal_advice_caution)
                WithdrawalHealthStatus.HEALTHY -> stringResource(R.string.analytics_withdrawal_advice_healthy)
            },
            style = secondaryLabel,
            color = if (report.healthStatus == WithdrawalHealthStatus.HEALTHY) colors.textSecondary else colors.warning,
        )
        val hasWithdrawal = report.withdrawnProfitNet.signum() > 0 || report.withdrawnCapitalTotal.signum() > 0
        if (hasWithdrawal || report.pendingReplenishAmount.signum() > 0) {
            MetricGrid(
                items = buildList {
                    add(GridMetric(stringResource(R.string.analytics_withdrawn_profit_label), report.withdrawnProfitNet))
                    add(GridMetric(stringResource(R.string.analytics_withdrawn_capital_label), report.withdrawnCapitalTotal))
                    add(GridMetric(stringResource(R.string.analytics_pending_replenish_label), report.pendingReplenishAmount))
                },
                isMasked = isPrivacyMode,
            )
        }
        Text(text = report.activityDescription, style = secondaryLabel, color = colors.textSecondary)
    }
}
