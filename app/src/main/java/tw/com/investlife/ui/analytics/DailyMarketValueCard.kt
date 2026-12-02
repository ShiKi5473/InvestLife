package tw.com.investlife.ui.analytics

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.AnalyticsSeriesPoint
import tw.com.investlife.domain.analytics.DailyValuePoint
import tw.com.investlife.ui.analytics.charts.AnalyticsAreaLineChart
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 每日市值紀錄的查看區間。
 */
enum class DailyValueRange(@param:StringRes val labelRes: Int, val days: Long?) {
    DAYS_30(R.string.analytics_daily_mv_range_30, 30),
    DAYS_90(R.string.analytics_daily_mv_range_90, 90),
    DAYS_365(R.string.analytics_daily_mv_range_365, 365),
    ALL(R.string.analytics_daily_mv_range_all, null),
}

private const val INITIAL_VISIBLE_ROWS = 10
private const val ROWS_PER_PAGE = 30

/**
 * 每日市值紀錄：區間切換、股票市值日線圖（可切換未實現損益）與每日明細（新到舊）。
 *
 * @param points 依日期由舊到新排列的每日彙總快照
 * @param today 區間計算基準日
 */
@Composable
internal fun DailyMarketValueCard(
    points: List<DailyValuePoint>,
    isPrivacyMode: Boolean,
    selectionKey: Any?,
    today: LocalDate = LocalDate.now(),
    firstTransactionDate: LocalDate? = null,
    staticBundleEnabled: Boolean = false,
    backfillState: HistoryBackfillUiState = HistoryBackfillUiState(),
    onStartBackfill: () -> Unit = {},
) {
    val colors = InvestLifeTheme.colors
    var range by rememberSaveable { mutableStateOf(DailyValueRange.DAYS_90) }
    var visibleRows by rememberSaveable(range, selectionKey) { mutableIntStateOf(INITIAL_VISIBLE_ROWS) }
    val shortFormatter = remember { DateTimeFormatter.ofPattern("M/d") }
    val fullFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    val rangePoints = remember(points, range, today) {
        val days = range.days
        if (days == null) points else points.filter { it.date.isAfter(today.minusDays(days)) }
    }
    val chartPoints = remember(rangePoints) {
        rangePoints.map { point ->
            AnalyticsSeriesPoint(
                label = point.date.format(shortFormatter),
                fullDateLabel = point.date.format(fullFormatter),
                value = point.stockMarketValue,
                secondaryValue = point.unrealizedPnl,
            )
        }
    }
    val rowsNewestFirst = remember(rangePoints) { rangePoints.asReversed() }

    MetricCard(title = stringResource(R.string.analytics_daily_mv_title)) {
        HistoryBackfillSection(
            firstTransactionDate = firstTransactionDate,
            firstRecordedDate = points.firstOrNull()?.date,
            hasEstimated = points.any { it.isEstimated },
            staticBundleEnabled = staticBundleEnabled,
            state = backfillState,
            dateText = { it.format(fullFormatter) },
            onStartBackfill = onStartBackfill,
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(DailyValueRange.entries, key = { it.name }) { option ->
                FilterChip(
                    selected = range == option,
                    onClick = { range = option },
                    label = { Text(stringResource(option.labelRes)) },
                )
            }
        }

        if (rangePoints.isEmpty()) {
            Text(
                text = stringResource(R.string.analytics_daily_mv_empty),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        } else {
            AnalyticsAreaLineChart(
                points = chartPoints,
                primaryTitle = stringResource(R.string.analytics_daily_mv_metric_mv),
                secondaryTitle = stringResource(R.string.analytics_daily_mv_metric_unrealized),
                isPrivacyMode = isPrivacyMode,
                selectionKey = listOf(selectionKey, range),
                fitToWidth = true,
            )

            rowsNewestFirst.take(visibleRows).forEach { point ->
                HorizontalDivider(color = colors.cardBorder)
                DailyValueRow(
                    point = point,
                    dateText = point.date.format(fullFormatter),
                    isPrivacyMode = isPrivacyMode,
                )
            }

            val remaining = rowsNewestFirst.size - visibleRows
            if (remaining > 0) {
                TextButton(
                    onClick = { visibleRows += ROWS_PER_PAGE },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.analytics_daily_mv_show_more, remaining))
                }
            }
        }
    }
}

/**
 * 歷史市值回補提示與操作：缺少早期市值時提示回補、執行中顯示進度、已有推估資料時提供重新計算。
 */
@Composable
private fun HistoryBackfillSection(
    firstTransactionDate: LocalDate?,
    firstRecordedDate: LocalDate?,
    hasEstimated: Boolean,
    staticBundleEnabled: Boolean,
    state: HistoryBackfillUiState,
    dateText: (LocalDate) -> String,
    onStartBackfill: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val typography = InvestLifeTheme.financialTypography
    val missingHistory = firstTransactionDate != null &&
        (firstRecordedDate == null || firstRecordedDate.isAfter(firstTransactionDate.plusDays(7)))
    val backfillButtonLabel = stringResource(
        if (staticBundleEnabled) {
            R.string.analytics_history_backfill_from_bundle_button
        } else {
            R.string.analytics_history_backfill_button
        },
    )

    when {
        // 下載中／重建中／等待續傳／失敗：顯示完整進度面板（含各檔月份進度）
        state.isVisible -> {
            HistoryBackfillProgressPanel(state = state)
            if (state.isRunning) {
                Text(
                    text = stringResource(R.string.analytics_history_running_hint),
                    style = typography.secondaryLabel,
                    color = colors.textSecondary,
                )
            }
            if (state.lastFailed) {
                Button(onClick = onStartBackfill, modifier = Modifier.fillMaxWidth()) {
                    Text(backfillButtonLabel)
                }
            }
            // 等待續傳時可手動提前（例如已確認證交所解除限制）；已下載的月份不會重抓
            if (state.hasPendingRetry) {
                TextButton(onClick = onStartBackfill) {
                    Text(stringResource(R.string.analytics_history_resume_now_button))
                }
            }
        }
        missingHistory -> {
            Text(
                text = if (firstRecordedDate == null) {
                    stringResource(R.string.analytics_history_missing_none, dateText(firstTransactionDate))
                } else {
                    stringResource(
                        R.string.analytics_history_missing,
                        dateText(firstTransactionDate),
                        dateText(firstRecordedDate),
                    )
                },
                style = typography.secondaryLabel,
                color = colors.textSecondary,
            )
            Button(onClick = onStartBackfill, modifier = Modifier.fillMaxWidth()) {
                Text(backfillButtonLabel)
            }
        }
        hasEstimated -> {
            Text(
                text = stringResource(R.string.analytics_history_estimated_note),
                style = typography.secondaryLabel,
                color = colors.textSecondary,
            )
            TextButton(onClick = onStartBackfill) {
                Text(
                    stringResource(
                        if (staticBundleEnabled) {
                            R.string.analytics_history_backfill_from_bundle_button
                        } else {
                            R.string.analytics_history_recalc_button
                        },
                    ),
                )
            }
        }
    }
}

@Composable
private fun DailyValueRow(
    point: DailyValuePoint,
    dateText: String,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    val typography = InvestLifeTheme.financialTypography
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = dateText,
                    style = typography.listValue,
                    color = colors.textPrimary,
                )
                if (point.isEstimated) {
                    ProfitLossBadge(
                        text = stringResource(R.string.analytics_daily_mv_estimated_badge),
                        tone = BadgeTone.FLAT,
                        isMasked = false,
                    )
                }
            }
            PrivacyMaskableText(
                amount = point.stockMarketValue,
                style = typography.listValue,
                isMasked = isPrivacyMode,
                prefix = "NT$ ",
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LabeledAmount(
                label = stringResource(R.string.analytics_daily_mv_cost),
                amount = point.totalCost,
                isPrivacyMode = isPrivacyMode,
            )
            PrivacyMaskableText(
                amount = point.unrealizedPnl,
                style = typography.secondaryLabel,
                trendColoring = true,
                isMasked = isPrivacyMode,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LabeledAmount(
                label = stringResource(R.string.analytics_daily_mv_cash),
                amount = point.cashBalance,
                isPrivacyMode = isPrivacyMode,
            )
            point.netAssetValue?.let { nav ->
                LabeledAmount(
                    label = stringResource(R.string.analytics_daily_mv_nav),
                    amount = nav,
                    isPrivacyMode = isPrivacyMode,
                )
            }
        }
        if (point.isPartial) {
            Text(
                text = stringResource(R.string.analytics_daily_mv_partial),
                style = typography.secondaryLabel,
                color = colors.warning,
            )
        }
    }
}

@Composable
private fun LabeledAmount(
    label: String,
    amount: java.math.BigDecimal,
    isPrivacyMode: Boolean,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.textSecondary,
        )
        PrivacyMaskableText(
            amount = amount,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.textSecondary,
            isMasked = isPrivacyMode,
        )
    }
}
