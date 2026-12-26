package tw.com.investlife.ui.analytics

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.AnalyticsSeriesPoint
import tw.com.investlife.domain.analytics.DailyValuePoint
import tw.com.investlife.ui.analytics.charts.AnalyticsAreaLineChart
import tw.com.investlife.ui.components.DropdownChip
import tw.com.investlife.ui.components.DropdownOption
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.components.OverflowMenu
import tw.com.investlife.ui.components.OverflowMenuItem
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.RecordRow
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.worker.WorkScheduler
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 每日市值紀錄的查看區間。
 */
enum class DailyValueRange(@param:StringRes val labelRes: Int, val days: Long?) {
    DAYS_30(R.string.analytics_daily_mv_range_30, 30),
    DAYS_90(R.string.analytics_daily_mv_range_90, 90),
    DAYS_365(R.string.analytics_daily_mv_range_365, 365),
    ALL(R.string.analytics_daily_mv_range_all, null),
}

private const val INITIAL_VISIBLE_ROWS = 5
private const val ROWS_PER_PAGE = 30

private val SHORT_DATE = DateTimeFormatter.ofPattern("M/d")
private val FULL_DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd")
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.TAIWAN)

/** 每日市值的檢視狀態；換帳戶時列數與展開列重設，區間保留。 */
@Stable
internal class DailyMarketValueState(
    private val rangeState: MutableState<DailyValueRange>,
    private val visibleRowsState: MutableIntState,
    private val expandedDateState: MutableState<LocalDate?>,
) {
    val range: DailyValueRange get() = rangeState.value
    val visibleRows: Int get() = visibleRowsState.intValue
    val expandedDate: LocalDate? get() = expandedDateState.value

    fun selectRange(range: DailyValueRange) {
        rangeState.value = range
        visibleRowsState.intValue = INITIAL_VISIBLE_ROWS
    }

    fun showMore() {
        visibleRowsState.intValue += ROWS_PER_PAGE
    }

    fun toggle(date: LocalDate) {
        expandedDateState.value = date.takeIf { it != expandedDate }
    }
}

@Composable
internal fun rememberDailyMarketValueState(selectionKey: Any?): DailyMarketValueState {
    val range = rememberSaveable { mutableStateOf(DailyValueRange.DAYS_90) }
    val visibleRows = rememberSaveable(selectionKey) { mutableIntStateOf(INITIAL_VISIBLE_ROWS) }
    val expandedDate = rememberSaveable(selectionKey) { mutableStateOf<LocalDate?>(null) }
    return remember(range, visibleRows, expandedDate) { DailyMarketValueState(range, visibleRows, expandedDate) }
}

/**
 * 每日市值：走勢圖與逐日列表（新到舊，逐列載入）；點一列看成本、現金與淨資產。
 *
 * @param points 依日期由舊到新排列的每日彙總快照
 * @param today 區間計算基準日
 */
internal fun LazyListScope.dailyMarketValueItems(
    state: DailyMarketValueState,
    points: List<DailyValuePoint>,
    isPrivacyMode: Boolean,
    firstTransactionDate: LocalDate?,
    backfillState: HistoryBackfillUiState,
    onStartBackfill: () -> Unit,
    today: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
) {
    val rangePoints = state.range.days
        ?.let { days -> points.filter { it.date.isAfter(today.minusDays(days)) } }
        ?: points
    item(key = "daily_mv_chart", contentType = "DailyMvChart") {
        DailyValueChartCard(
            state = state,
            points = points,
            rangePoints = rangePoints,
            isPrivacyMode = isPrivacyMode,
            firstTransactionDate = firstTransactionDate,
            backfillState = backfillState,
            onStartBackfill = onStartBackfill,
        )
    }
    val rows = rangePoints.asReversed().take(state.visibleRows)
    itemsIndexed(rows, key = { _, point -> "daily_mv_${point.date}" }, contentType = { _, _ -> "DailyMvRow" }) { index, point ->
        DailyValueRow(
            point = point,
            index = index,
            count = rows.size,
            isExpanded = state.expandedDate == point.date,
            isPrivacyMode = isPrivacyMode,
            onClick = { state.toggle(point.date) },
        )
    }
    val remaining = rangePoints.size - rows.size
    if (remaining > 0) {
        item(key = "daily_mv_more", contentType = "DailyMvMore") {
            TextButton(onClick = state::showMore) {
                Text(stringResource(R.string.analytics_daily_mv_show_more, remaining))
            }
        }
    }
    if (rows.any { it.isEstimated }) {
        item(key = "daily_mv_estimated_note", contentType = "DailyMvNote") {
            Text(
                text = stringResource(R.string.analytics_history_estimated_note),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = InvestLifeTheme.colors.textMuted,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun DailyValueChartCard(
    state: DailyMarketValueState,
    points: List<DailyValuePoint>,
    rangePoints: List<DailyValuePoint>,
    isPrivacyMode: Boolean,
    firstTransactionDate: LocalDate?,
    backfillState: HistoryBackfillUiState,
    onStartBackfill: () -> Unit,
) {
    val canRecalculate = !backfillState.isVisible && points.any { it.isEstimated }
    MetricCard(
        title = stringResource(R.string.analytics_daily_mv_title),
        headerTrailing = {
            DropdownChip(
                label = stringResource(state.range.labelRes),
                options = DailyValueRange.entries.map { DropdownOption(it, stringResource(it.labelRes)) },
                selected = state.range,
                onSelect = state::selectRange,
                contentDescription = stringResource(R.string.detail_date_range_desc),
            )
            if (canRecalculate) {
                OverflowMenu(
                    contentDescription = stringResource(R.string.common_more_actions),
                    items = listOf(
                        OverflowMenuItem(
                            label = stringResource(R.string.analytics_history_recalc_button),
                            onClick = onStartBackfill,
                        ),
                    ),
                )
            }
        },
    ) {
        HistoryBackfillSection(
            firstTransactionDate = firstTransactionDate,
            firstRecordedDate = points.firstOrNull()?.date,
            state = backfillState,
            dateText = { it.format(FULL_DATE) },
            onStartBackfill = onStartBackfill,
        )
        if (rangePoints.isEmpty()) {
            Text(
                text = stringResource(R.string.analytics_daily_mv_empty),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = InvestLifeTheme.colors.textSecondary,
            )
        } else {
            val chartPoints = remember(rangePoints) {
                rangePoints.map { point ->
                    AnalyticsSeriesPoint(
                        label = point.date.format(SHORT_DATE),
                        fullDateLabel = point.date.format(FULL_DATE),
                        value = point.stockMarketValue,
                        secondaryValue = point.unrealizedPnl,
                    )
                }
            }
            AnalyticsAreaLineChart(
                points = chartPoints,
                primaryTitle = stringResource(R.string.analytics_daily_mv_metric_mv),
                secondaryTitle = stringResource(R.string.analytics_daily_mv_metric_unrealized),
                isPrivacyMode = isPrivacyMode,
                selectionKey = state.range,
                fitToWidth = true,
                focusOnChange = true,
            )
        }
    }
}

/**
 * 歷史市值回補提示與操作：缺少早期市值時提示回補、執行中顯示進度；重新計算放在卡片選單。
 */
@Composable
private fun HistoryBackfillSection(
    firstTransactionDate: LocalDate?,
    firstRecordedDate: LocalDate?,
    state: HistoryBackfillUiState,
    dateText: (LocalDate) -> String,
    onStartBackfill: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val typography = InvestLifeTheme.financialTypography
    val missingHistory = firstTransactionDate != null &&
        (firstRecordedDate == null || firstRecordedDate.isAfter(firstTransactionDate.plusDays(7)))
    val backfillButtonLabel = stringResource(R.string.analytics_history_backfill_button)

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
    }
}

@Composable
private fun DailyValueRow(
    point: DailyValuePoint,
    index: Int,
    count: Int,
    isExpanded: Boolean,
    isPrivacyMode: Boolean,
    onClick: () -> Unit,
) {
    val typography = InvestLifeTheme.financialTypography
    RecordRow(
        title = point.date.format(FULL_DATE),
        supporting = listOfNotNull(
            point.date.format(WEEKDAY),
            if (point.isEstimated) stringResource(R.string.analytics_daily_mv_estimated_badge) else null,
            if (point.isPartial) stringResource(R.string.analytics_daily_mv_partial_short) else null,
        ).joinToString(" · "),
        index = index,
        count = count,
        isExpanded = isExpanded,
        onClick = onClick,
        details = {
            MetricGrid(
                items = buildList {
                    add(GridMetric(stringResource(R.string.analytics_daily_mv_cost), point.totalCost))
                    add(GridMetric(stringResource(R.string.analytics_daily_mv_cash), point.cashBalance))
                    point.netAssetValue?.let { add(GridMetric(stringResource(R.string.analytics_daily_mv_nav), it)) }
                },
                isMasked = isPrivacyMode,
            )
            if (point.isPartial) {
                Text(
                    text = stringResource(R.string.analytics_daily_mv_partial),
                    style = typography.secondaryLabel,
                    color = InvestLifeTheme.colors.warning,
                )
            }
        },
    ) {
        PrivacyMaskableText(
            amount = point.stockMarketValue,
            style = typography.listValue,
            isMasked = isPrivacyMode,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.analytics_ranking_unrealized),
                style = typography.secondaryLabel,
                color = InvestLifeTheme.colors.textSecondary,
            )
            PrivacyMaskableText(
                amount = point.unrealizedPnl,
                style = typography.secondaryLabel,
                trendColoring = true,
                isMasked = isPrivacyMode,
            )
        }
    }
}
