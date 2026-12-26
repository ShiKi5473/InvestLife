package tw.com.investlife.ui.analytics.charts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberBottom
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberStart
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberShapeComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import com.patrykandpatrick.vico.compose.common.fill
import com.patrykandpatrick.vico.compose.common.insets
import com.patrykandpatrick.vico.core.cartesian.Zoom
import com.patrykandpatrick.vico.core.cartesian.axis.Axis
import com.patrykandpatrick.vico.core.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.core.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.core.cartesian.data.columnSeries
import com.patrykandpatrick.vico.core.cartesian.data.lineSeries
import com.patrykandpatrick.vico.core.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.core.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.core.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.core.cartesian.marker.CartesianMarkerVisibilityListener
import com.patrykandpatrick.vico.core.cartesian.marker.ColumnCartesianLayerMarkerTarget
import com.patrykandpatrick.vico.core.cartesian.marker.DefaultCartesianMarker
import com.patrykandpatrick.vico.core.cartesian.marker.LineCartesianLayerMarkerTarget
import com.patrykandpatrick.vico.core.common.data.ExtraStore
import com.patrykandpatrick.vico.core.common.shape.CorneredShape
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.AnalyticsSeriesPoint
import tw.com.investlife.ui.components.DEFAULT_PRIVACY_MASK
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.round

internal val AnalyticsPointsExtraKey = ExtraStore.Key<List<AnalyticsSeriesPoint>>()

private val CHART_HEIGHT = 180.dp
private const val AREA_ALPHA = 0.10f

internal fun formatAnalyticsBottomLabel(
    modelPoints: List<AnalyticsSeriesPoint>?,
    fallbackPoints: List<AnalyticsSeriesPoint>,
    value: Double,
): CharSequence {
    val activePoints = modelPoints ?: fallbackPoints
    val index = round(value).toInt()
    if (abs(value - index.toDouble()) > 0.001) return " "
    val label = activePoints.getOrNull(index)?.label
    return if (label.isNullOrEmpty()) " " else label
}

internal fun formatAnalyticsMarkerLabel(
    modelPoints: List<AnalyticsSeriesPoint>?,
    fallbackPoints: List<AnalyticsSeriesPoint>,
    xIndex: Int?,
    primaryLabel: String,
    isPrivacyMode: Boolean,
): CharSequence {
    val activePoints = modelPoints ?: fallbackPoints
    val point = xIndex?.let { activePoints.getOrNull(it) } ?: return " "
    return if (isPrivacyMode) {
        "${point.fullDateLabel} $DEFAULT_PRIVACY_MASK"
    } else {
        "${point.fullDateLabel}  $primaryLabel NT$ ${point.value.formatFinancial()}"
    }
}

internal fun formatCompactTwdAxisValue(
    value: Double,
    yiSuffix: String,
    wanSuffix: String,
): String {
    if (value.isNaN() || value.isInfinite()) return "0"
    val absVal = abs(value)
    val sign = if (value < 0) "-" else ""
    return when {
        absVal >= 100_000_000.0 -> {
            val yi = absVal / 100_000_000.0
            val bd = BigDecimal.valueOf(yi).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros()
            "$sign${bd.toPlainString()}$yiSuffix"
        }
        absVal >= 1_000_000.0 -> {
            val wan = round(absVal / 10_000.0).toLong()
            "$sign${BigDecimal.valueOf(wan).formatFinancial()}$wanSuffix"
        }
        absVal >= 10_000.0 -> {
            val wan = absVal / 10_000.0
            val bd = BigDecimal.valueOf(wan).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros()
            "$sign${bd.toPlainString()}$wanSuffix"
        }
        else -> BigDecimal.valueOf(round(value).toLong()).formatFinancial()
    }
}

private fun computeBottomAxisSpacing(count: Int): Int = when {
    count <= 6 -> 1
    count <= 12 -> 2
    count <= 24 -> 4
    else -> (count / 5).coerceAtLeast(1)
}

/**
 * 期間資金長條圖：向上為淨流入、向下為淨流出。
 */
@Composable
fun PeriodFundsColumnChart(
    points: List<AnalyticsSeriesPoint>,
    isPrivacyMode: Boolean,
    selectionKey: Any? = Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    if (points.isEmpty()) {
        ChartEmptyText(stringResource(R.string.analytics_funds_no_data))
        return
    }

    val modelProducer = remember { CartesianChartModelProducer() }
    var highlightedIndex by remember(selectionKey) { mutableStateOf<Int?>(null) }

    LaunchedEffect(points) {
        modelProducer.runTransaction {
            val values = points.map { it.value.toDouble() }
            columnSeries {
                series(values.map { it.coerceAtLeast(0.0) })
                series(values.map { it.coerceAtMost(0.0) })
            }
            extras { extraStore ->
                extraStore[AnalyticsPointsExtraKey] = points
                extraStore[ChartAxisRangeKey] = chartAxisRange(values, includeZero = true)
            }
        }
    }

    val flowTitle = stringResource(R.string.analytics_funds_period_flow_label)
    val marker = rememberAnalyticsMarker(points = points, primaryLabel = flowTitle, isPrivacyMode = isPrivacyMode)
    val markerListener = remember(points, selectionKey) { HighlightListener { highlightedIndex = it } }

    val selectedPoint = highlightedIndex?.let { points.getOrNull(it) }
    val activePoint = selectedPoint ?: points.last()
    val accessibilitySummary = if (isPrivacyMode) {
        stringResource(R.string.chart_flow_a11y_masked_format, flowTitle, points.size)
    } else {
        stringResource(
            R.string.chart_flow_a11y_format,
            flowTitle,
            points.size,
            points.minOf { it.value }.formatFinancial(prefix = "NT$ "),
            points.maxOf { it.value }.formatFinancial(prefix = "NT$ "),
            points.last().fullDateLabel,
            points.last().value.formatFinancial(prefix = "NT$ "),
        )
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartReadout(
            dateLabel = activePoint.fullDateLabel,
            valueLabel = stringResource(
                if (activePoint.value.signum() < 0) {
                    R.string.analytics_chart_legend_outflow
                } else {
                    R.string.analytics_chart_legend_inflow
                },
            ),
            amount = activePoint.value.abs(),
            isSelected = selectedPoint != null,
            isPrivacyMode = isPrivacyMode,
        )
        val inflowColumn = rememberLineComponent(
            fill = fill(colors.brandAccent),
            thickness = 14.dp,
            shape = CorneredShape.rounded(topLeftPercent = 30, topRightPercent = 30),
        )
        val outflowColumn = rememberLineComponent(
            fill = fill(colors.warning),
            thickness = 14.dp,
            shape = CorneredShape.rounded(bottomLeftPercent = 30, bottomRightPercent = 30),
        )
        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberColumnCartesianLayer(
                    columnProvider = ColumnCartesianLayer.ColumnProvider.series(inflowColumn, outflowColumn),
                    mergeMode = { ColumnCartesianLayer.MergeMode.Stacked },
                    rangeProvider = NiceRangeProvider,
                ),
                startAxis = rememberAmountAxis(isPrivacyMode),
                bottomAxis = rememberPeriodAxis(points),
                marker = marker,
                markerVisibilityListener = markerListener,
            ),
            modelProducer = modelProducer,
            modifier = Modifier
                .fillMaxWidth()
                .height(CHART_HEIGHT)
                .semantics { contentDescription = accessibilitySummary },
        )
    }
}

/**
 * 折線圖；有第二個指標時以選項切換，不共用縱軸，避免損益被市值壓扁。
 *
 * @param focusOnChange true 時縱軸只涵蓋資料範圍且不填色，適合看每日變化；false 時從 0 開始並填色
 */
@Composable
fun AnalyticsAreaLineChart(
    points: List<AnalyticsSeriesPoint>,
    primaryTitle: String,
    secondaryTitle: String?,
    isPrivacyMode: Boolean,
    selectionKey: Any? = Unit,
    modifier: Modifier = Modifier,
    fitToWidth: Boolean = false,
    focusOnChange: Boolean = false,
) {
    val colors = InvestLifeTheme.colors
    // fitToWidth：每日資料點多，整段縮放進圖寬、不可捲動；其餘維持 Vico 預設捲動與縮放
    val defaultScrollState = rememberVicoScrollState()
    val defaultZoomState = rememberVicoZoomState()
    val fitScrollState = rememberVicoScrollState(scrollEnabled = false)
    val fitZoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content)
    if (points.isEmpty()) {
        ChartEmptyText(stringResource(R.string.analytics_trend_no_data))
        return
    }

    val modelProducer = remember { CartesianChartModelProducer() }
    var highlightedIndex by remember(selectionKey) { mutableStateOf<Int?>(null) }
    val showSecondary = secondaryTitle != null && points.any { it.secondaryValue.signum() != 0 }
    var showSecondarySeries by rememberSaveable { mutableStateOf(false) }
    val plottingSecondary = showSecondary && showSecondarySeries

    LaunchedEffect(points, plottingSecondary) {
        modelProducer.runTransaction {
            val values = points.map { (if (plottingSecondary) it.secondaryValue else it.value).toDouble() }
            lineSeries { series(values) }
            extras { extraStore ->
                extraStore[AnalyticsPointsExtraKey] = points
                extraStore[ChartAxisRangeKey] = chartAxisRange(values, includeZero = !focusOnChange)
            }
        }
    }

    val activeMetricLabel = if (plottingSecondary) secondaryTitle else primaryTitle
    val marker = rememberAnalyticsMarker(
        points = points,
        primaryLabel = activeMetricLabel,
        isPrivacyMode = isPrivacyMode,
        useSecondaryValue = plottingSecondary,
    )
    val markerListener = remember(points, selectionKey) { HighlightListener { highlightedIndex = it } }

    val latestSecondarySign = points.last().secondaryValue.signum()
    val lineColor = when {
        !plottingSecondary -> colors.brandAccent
        latestSecondarySign > 0 -> colors.profit
        latestSecondarySign < 0 -> colors.loss
        else -> colors.flat
    }
    val singlePointMarker = LineCartesianLayer.Point(
        component = rememberShapeComponent(fill = fill(lineColor), shape = CorneredShape.Pill),
        sizeDp = 8f,
    )
    val line = LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(fill(lineColor)),
        areaFill = if (focusOnChange) {
            null
        } else {
            LineCartesianLayer.AreaFill.single(fill(lineColor.copy(alpha = AREA_ALPHA)))
        },
        pointProvider = if (points.size == 1) {
            LineCartesianLayer.PointProvider.single(singlePointMarker)
        } else {
            null
        },
    )

    val selectedPoint = highlightedIndex?.let { points.getOrNull(it) }
    val activePoint = selectedPoint ?: points.last()
    val valueOf = { point: AnalyticsSeriesPoint -> if (plottingSecondary) point.secondaryValue else point.value }
    val accessibilitySummary = if (isPrivacyMode) {
        stringResource(R.string.chart_trend_a11y_masked_format, activeMetricLabel, points.size)
    } else {
        stringResource(
            R.string.chart_trend_a11y_format,
            activeMetricLabel,
            points.size,
            points.minOf(valueOf).formatFinancial(prefix = "NT$ "),
            points.maxOf(valueOf).formatFinancial(prefix = "NT$ "),
            points.last().fullDateLabel,
            valueOf(points.last()).formatFinancial(prefix = "NT$ "),
        )
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showSecondary) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !showSecondarySeries,
                    onClick = { showSecondarySeries = false },
                    label = { Text(primaryTitle) },
                )
                FilterChip(
                    selected = showSecondarySeries,
                    onClick = { showSecondarySeries = true },
                    label = { Text(secondaryTitle) },
                )
            }
        }
        ChartReadout(
            dateLabel = activePoint.fullDateLabel,
            valueLabel = if (showSecondary) null else activeMetricLabel,
            amount = valueOf(activePoint),
            isSelected = selectedPoint != null,
            isPrivacyMode = isPrivacyMode,
            trendColoring = plottingSecondary,
        )
        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberLineCartesianLayer(
                    lineProvider = LineCartesianLayer.LineProvider.series(line),
                    rangeProvider = NiceRangeProvider,
                ),
                startAxis = rememberAmountAxis(isPrivacyMode),
                bottomAxis = rememberPeriodAxis(points),
                marker = marker,
                markerVisibilityListener = markerListener,
            ),
            modelProducer = modelProducer,
            scrollState = if (fitToWidth) fitScrollState else defaultScrollState,
            zoomState = if (fitToWidth) fitZoomState else defaultZoomState,
            modifier = Modifier
                .fillMaxWidth()
                .height(CHART_HEIGHT)
                .semantics { contentDescription = accessibilitySummary },
        )
    }
}

/** 金額軸：只留淡色水平格線與約 5 個整數刻度。 */
@Composable
private fun rememberAmountAxis(isPrivacyMode: Boolean): VerticalAxis<Axis.Position.Vertical.Start> {
    val colors = InvestLifeTheme.colors
    val yiSuffix = stringResource(R.string.chart_unit_yi)
    val wanSuffix = stringResource(R.string.chart_unit_wan)
    val formatter = remember(isPrivacyMode, yiSuffix, wanSuffix) {
        CartesianValueFormatter { _, value, _ ->
            if (isPrivacyMode) "••" else formatCompactTwdAxisValue(value, yiSuffix, wanSuffix)
        }
    }
    return VerticalAxis.rememberStart(
        line = null,
        tick = null,
        label = rememberTextComponent(color = colors.textMuted),
        guideline = rememberLineComponent(fill = fill(colors.cardBorder), thickness = 1.dp),
        valueFormatter = formatter,
        itemPlacer = remember { VerticalAxis.ItemPlacer.step({ it.getOrNull(ChartAxisRangeKey)?.step }) },
    )
}

@Composable
private fun rememberPeriodAxis(points: List<AnalyticsSeriesPoint>): HorizontalAxis<Axis.Position.Horizontal.Bottom> {
    val colors = InvestLifeTheme.colors
    val spacing = remember(points.size) { computeBottomAxisSpacing(points.size) }
    val formatter = remember(points) {
        CartesianValueFormatter { context, value, _ ->
            formatAnalyticsBottomLabel(
                modelPoints = context.model.extraStore.getOrNull(AnalyticsPointsExtraKey),
                fallbackPoints = points,
                value = value,
            )
        }
    }
    return HorizontalAxis.rememberBottom(
        line = null,
        tick = null,
        guideline = null,
        label = rememberTextComponent(color = colors.textMuted),
        valueFormatter = formatter,
        itemPlacer = remember(spacing, points.size) {
            // 最後一個標籤留在終點前半格，才不會在圖的右緣被截斷
            val offset = if (spacing > 1) (points.size - 1 - spacing / 2).coerceAtLeast(0) % spacing else 0
            HorizontalAxis.ItemPlacer.aligned(spacing = { spacing }, offset = { offset })
        },
    )
}

/** 把圖表選取的位置換成資料索引；放開後回到最新一期。 */
private class HighlightListener(private val onHighlight: (Int?) -> Unit) : CartesianMarkerVisibilityListener {
    override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) = onHighlight(indexOf(targets))

    override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) = onHighlight(indexOf(targets))

    override fun onHidden(marker: CartesianMarker) = onHighlight(null)

    private fun indexOf(targets: List<CartesianMarker.Target>): Int? = targets.firstOrNull()?.x?.let { round(it).toInt() }
}

@Composable
private fun rememberAnalyticsMarker(
    points: List<AnalyticsSeriesPoint>,
    primaryLabel: String,
    isPrivacyMode: Boolean,
    useSecondaryValue: Boolean = false,
): DefaultCartesianMarker {
    val colors = InvestLifeTheme.colors
    val formatter = remember(points, primaryLabel, isPrivacyMode, useSecondaryValue) {
        DefaultCartesianMarker.ValueFormatter { context, targets ->
            val xIndex = when (val first = targets.firstOrNull()) {
                is ColumnCartesianLayerMarkerTarget -> first.columns.firstOrNull()?.entry?.x?.let { round(it).toInt() }
                is LineCartesianLayerMarkerTarget -> first.points.firstOrNull()?.entry?.x?.let { round(it).toInt() }
                else -> null
            }
            if (!useSecondaryValue) {
                formatAnalyticsMarkerLabel(
                    modelPoints = context.model.extraStore.getOrNull(AnalyticsPointsExtraKey),
                    fallbackPoints = points,
                    xIndex = xIndex,
                    primaryLabel = primaryLabel,
                    isPrivacyMode = isPrivacyMode,
                )
            } else {
                val activePoints = context.model.extraStore.getOrNull(AnalyticsPointsExtraKey) ?: points
                val point = xIndex?.let { activePoints.getOrNull(it) } ?: return@ValueFormatter " "
                if (isPrivacyMode) {
                    "${point.fullDateLabel} $DEFAULT_PRIVACY_MASK"
                } else {
                    "${point.fullDateLabel}  $primaryLabel NT$ ${point.secondaryValue.formatFinancial()}"
                }
            }
        }
    }

    return rememberDefaultCartesianMarker(
        label = rememberTextComponent(
            color = colors.textPrimary,
            background = rememberShapeComponent(
                fill = fill(colors.surfaceElevated),
                shape = CorneredShape.rounded(allPercent = 25),
            ),
            padding = insets(horizontal = 8.dp, vertical = 4.dp),
        ),
        valueFormatter = formatter,
        guideline = rememberLineComponent(fill = fill(colors.textMuted.copy(alpha = 0.45f))),
    )
}

/** 圖表上方的讀數：平常顯示最新一期，按住圖表時顯示選取的那一期。 */
@Composable
private fun ChartReadout(
    dateLabel: String,
    valueLabel: String?,
    amount: BigDecimal,
    isSelected: Boolean,
    isPrivacyMode: Boolean,
    trendColoring: Boolean = false,
) {
    val colors = InvestLifeTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FinancialText(
            text = if (valueLabel == null) dateLabel else "$dateLabel $valueLabel",
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = if (isSelected) colors.brandAccent else colors.textSecondary,
        )
        PrivacyMaskableText(
            amount = amount,
            style = InvestLifeTheme.financialTypography.listValue,
            trendColoring = trendColoring,
            isMasked = isPrivacyMode,
            prefix = "NT$ ",
        )
    }
}

@Composable
private fun ChartEmptyText(text: String) {
    Text(
        text = text,
        style = InvestLifeTheme.financialTypography.secondaryLabel,
        color = InvestLifeTheme.colors.textSecondary,
    )
}
