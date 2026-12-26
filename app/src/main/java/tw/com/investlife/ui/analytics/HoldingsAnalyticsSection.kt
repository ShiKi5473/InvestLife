package tw.com.investlife.ui.analytics

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.HoldingsAnalyticsReport
import tw.com.investlife.ui.analytics.charts.AnalyticsAreaLineChart
import tw.com.investlife.ui.analytics.charts.HoldingsDonutChart
import tw.com.investlife.ui.components.DropdownChip
import tw.com.investlife.ui.components.DropdownOption
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal

private val CONCENTRATION_WARNING_PERCENT = BigDecimal("40")

/** 走勢圖的範圍：全部、目前持有，或某一檔股票 */
private data class TrendTarget(val scope: HoldingTrendScope, val symbol: String? = null)

internal fun LazyListScope.holdingsAnalyticsItems(
    uiState: AnalyticsUiState,
    report: HoldingsAnalyticsReport,
    onSelectTrendPeriod: (AnalyticsPeriod) -> Unit,
    onSelectTrendScope: (HoldingTrendScope) -> Unit,
    onSelectTrendSymbol: (String) -> Unit,
    onSelectDonutDimension: (DonutDimension) -> Unit,
    itemModifier: Modifier,
) {
    item(key = "holdings_trend_chart", contentType = "HoldingsTrendChart") {
        HoldingsTrendCard(uiState, report, onSelectTrendPeriod, onSelectTrendScope, onSelectTrendSymbol, itemModifier)
    }
    item(key = "holdings_donut_chart", contentType = "HoldingsDonutChart") {
        MetricCard(title = stringResource(R.string.analytics_holdings_donut_title), modifier = itemModifier) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(DonutDimension.entries, key = { it.name }) { dimension ->
                    FilterChip(
                        selected = uiState.donutDimension == dimension,
                        onClick = { onSelectDonutDimension(dimension) },
                        label = { Text(dimension.label) },
                    )
                }
            }
            HoldingsDonutChart(
                slices = report.donutSlices,
                totalAmount = report.donutTotal,
                dimensionLabel = uiState.donutDimension.label,
                isPrivacyMode = InvestLifeTheme.isPrivacyMode,
                selectionKey = uiState.selectedAccountId,
            )
        }
    }
    item(key = "holdings_concentration", contentType = "HoldingsConcentration") {
        ConcentrationCard(report, itemModifier)
    }
    if (report.topUnrealizedPnl.isNotEmpty()) {
        item(key = "holdings_ranking", contentType = "HoldingsRanking") {
            PnlRankingCard(report, InvestLifeTheme.isPrivacyMode, itemModifier)
        }
    }
}

@Composable
private fun HoldingsTrendCard(
    uiState: AnalyticsUiState,
    report: HoldingsAnalyticsReport,
    onSelectPeriod: (AnalyticsPeriod) -> Unit,
    onSelectScope: (HoldingTrendScope) -> Unit,
    onSelectSymbol: (String) -> Unit,
    modifier: Modifier,
) {
    val options = remember(report.availableTrendSymbols) {
        listOf(HoldingTrendScope.ALL_HISTORICAL, HoldingTrendScope.CURRENT_HELD)
            .map { DropdownOption(TrendTarget(it), it.label) } +
            report.availableTrendSymbols.map { (symbol, name) ->
                DropdownOption(TrendTarget(HoldingTrendScope.SINGLE_STOCK, symbol), "$symbol $name".trim())
            }
    }
    val selected = if (uiState.trendScope == HoldingTrendScope.SINGLE_STOCK) {
        TrendTarget(uiState.trendScope, uiState.selectedTrendSymbol ?: report.availableTrendSymbols.firstOrNull()?.first)
    } else {
        TrendTarget(uiState.trendScope)
    }
    MetricCard(
        title = stringResource(R.string.analytics_holdings_trend_title),
        modifier = modifier,
        headerTrailing = {
            DropdownChip(
                label = options.firstOrNull { it.value == selected }?.label ?: uiState.trendScope.label,
                options = options,
                selected = selected,
                onSelect = { target ->
                    target.symbol?.let(onSelectSymbol)
                    onSelectScope(target.scope)
                },
                contentDescription = stringResource(R.string.analytics_trend_scope_desc),
                modifier = Modifier.widthIn(max = 200.dp),
            )
        },
    ) {
        PeriodSegmentedSelector(
            selected = uiState.trendPeriod,
            onSelect = onSelectPeriod,
            modifier = Modifier.fillMaxWidth(),
        )
        AnalyticsAreaLineChart(
            points = report.trendSeries,
            primaryTitle = stringResource(R.string.analytics_trend_metric_mv),
            secondaryTitle = stringResource(R.string.analytics_trend_metric_pnl),
            isPrivacyMode = InvestLifeTheme.isPrivacyMode,
            selectionKey = listOf(uiState.selectedAccountId, uiState.trendPeriod, selected),
            // 期數拉長到涵蓋最早資料後，超過 12 期改為整段縮放到圖寬
            fitToWidth = report.trendSeries.size > 12,
        )
    }
}

@Composable
private fun ConcentrationCard(report: HoldingsAnalyticsReport, modifier: Modifier) {
    val colors = InvestLifeTheme.colors
    val barColors = listOf(colors.brandAccent, colors.chartNeutral, colors.warning)
    val categories = report.categoryBreakdown.withIndex().filter { it.value.ratioPercent.signum() > 0 }
    MetricCard(title = stringResource(R.string.analytics_holdings_insight_title), modifier = modifier) {
        MetricGrid(
            items = listOf(
                percentMetric(R.string.analytics_top1_label, report.top1RatioPercent),
                percentMetric(R.string.analytics_top3_label, report.top3RatioPercent),
                percentMetric(R.string.analytics_top5_label, report.top5RatioPercent),
            ),
            isMasked = false,
        )
        if (report.top1RatioPercent >= CONCENTRATION_WARNING_PERCENT) {
            Text(
                text = stringResource(R.string.analytics_concentration_warning),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.warning,
            )
        }
        if (categories.isEmpty()) return@MetricCard
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            categories.forEach { (index, category) ->
                Box(
                    modifier = Modifier
                        .weight(category.ratioPercent.toFloat())
                        .fillMaxHeight()
                        .background(barColors[index % barColors.size]),
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            categories.forEach { (index, category) ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(barColors[index % barColors.size]),
                    )
                    FinancialText(
                        text = "${category.label} ${category.ratioPercent.formatFinancial(scale = 1)}%",
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun percentMetric(@StringRes labelRes: Int, percent: BigDecimal) =
    GridMetric(label = stringResource(labelRes), amount = percent, isPercent = true, scale = 1)

@Composable
private fun PnlRankingCard(report: HoldingsAnalyticsReport, isPrivacyMode: Boolean, modifier: Modifier) {
    val colors = InvestLifeTheme.colors
    var showToday by rememberSaveable { mutableStateOf(false) }
    val items = if (showToday) report.topTodayPnl else report.topUnrealizedPnl
    MetricCard(title = stringResource(R.string.analytics_ranking_title), modifier = modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !showToday,
                onClick = { showToday = false },
                label = { Text(stringResource(R.string.analytics_ranking_unrealized)) },
            )
            FilterChip(
                selected = showToday,
                onClick = { showToday = true },
                label = { Text(stringResource(R.string.analytics_ranking_today)) },
            )
        }
        items.forEach { item ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${item.stockSymbol} ${item.stockName}".trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                PrivacyMaskableText(
                    amount = item.value,
                    style = InvestLifeTheme.financialTypography.listValue,
                    trendColoring = true,
                    isMasked = isPrivacyMode,
                )
            }
        }
    }
}

@Composable
internal fun PeriodSegmentedSelector(
    selected: AnalyticsPeriod,
    onSelect: (AnalyticsPeriod) -> Unit,
    modifier: Modifier = Modifier,
    options: List<AnalyticsPeriod> = AnalyticsPeriod.entries,
) {
    SingleChoiceSegmentedButtonRow(modifier = modifier) {
        options.forEachIndexed { index, period ->
            SegmentedButton(
                selected = selected == period,
                onClick = { onSelect(period) },
                shape = SegmentedButtonDefaults.itemShape(
                    index = index,
                    count = options.size,
                ),
                label = { Text(period.label) },
            )
        }
    }
}
