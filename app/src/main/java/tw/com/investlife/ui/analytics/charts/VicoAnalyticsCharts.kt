package tw.com.investlife.ui.analytics.charts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.patrykandpatrick.vico.core.cartesian.Zoom
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberShapeComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import com.patrykandpatrick.vico.compose.common.fill
import com.patrykandpatrick.vico.compose.common.insets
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
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.DEFAULT_PRIVACY_MASK
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.round

internal val AnalyticsPointsExtraKey = ExtraStore.Key<List<AnalyticsSeriesPoint>>()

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
    else -> (count / 6).coerceAtLeast(1)
}

/**
 * Vico 期間資金長條圖（區分淨流入／淨流出語意色，固定高度查價列避免滑動跳動）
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
        Text(
            text = stringResource(R.string.analytics_funds_no_data),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        return
    }

    val modelProducer = remember { CartesianChartModelProducer() }
    var highlightedIndex by remember(selectionKey) { mutableStateOf<Int?>(null) }

    LaunchedEffect(points) {
        modelProducer.runTransaction {
            columnSeries {
                series(points.map { if (it.value.signum() >= 0) it.value.toDouble() else 0.0 })
                series(points.map { if (it.value.signum() < 0) it.value.toDouble() else 0.0 })
            }
            extras { extraStore ->
                extraStore[AnalyticsPointsExtraKey] = points
            }
        }
    }

    val bottomFormatter = remember(points) {
        CartesianValueFormatter { context, value, _ ->
            formatAnalyticsBottomLabel(
                modelPoints = context.model.extraStore.getOrNull(AnalyticsPointsExtraKey),
                fallbackPoints = points,
                value = value,
            )
        }
    }
    val yiSuffix = stringResource(R.string.chart_unit_yi)
    val wanSuffix = stringResource(R.string.chart_unit_wan)
    val startAxisFormatter = remember(isPrivacyMode, yiSuffix, wanSuffix) {
        CartesianValueFormatter { _, value, _ ->
            if (isPrivacyMode) "••" else formatCompactTwdAxisValue(value, yiSuffix, wanSuffix)
        }
    }

    val flowTitle = stringResource(R.string.analytics_funds_period_flow_label)
    val marker = rememberAnalyticsMarker(
        points = points,
        primaryLabel = flowTitle,
        isPrivacyMode = isPrivacyMode,
    )

    val markerListener = remember(points) {
        object : CartesianMarkerVisibilityListener {
            override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                highlightedIndex = (targets.firstOrNull() as? ColumnCartesianLayerMarkerTarget)
                    ?.columns?.firstOrNull()?.entry?.x?.toInt()
            }

            override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                highlightedIndex = (targets.firstOrNull() as? ColumnCartesianLayerMarkerTarget)
                    ?.columns?.firstOrNull()?.entry?.x?.toInt()
            }

            override fun onHidden(marker: CartesianMarker) {
                highlightedIndex = null
            }
        }
    }

    val activePoint = highlightedIndex?.let { points.getOrNull(it) } ?: points.last()
    val isUserSelected = highlightedIndex != null && points.getOrNull(highlightedIndex!!) != null
    val xSpacing = remember(points.size) { computeBottomAxisSpacing(points.size) }
    val flowMinVal = remember(points) { points.minOf { it.value }.formatFinancial(prefix = "NT$ ") }
    val flowMaxVal = remember(points) { points.maxOf { it.value }.formatFinancial(prefix = "NT$ ") }
    val flowLatest = points.last()
    val chartAccessibilitySummary = if (isPrivacyMode) {
        stringResource(R.string.chart_flow_a11y_masked_format, flowTitle, points.size)
    } else {
        stringResource(
            R.string.chart_flow_a11y_format,
            flowTitle,
            points.size,
            flowMinVal,
            flowMaxVal,
            flowLatest.fullDateLabel,
            flowLatest.value.formatFinancial(prefix = "NT$ "),
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChartInfoBanner(
            point = activePoint,
            isSelected = isUserSelected,
            primaryTitle = flowTitle,
            secondaryTitle = null,
            isPrivacyMode = isPrivacyMode,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LegendDotLabel(
                    color = colors.brandAccent,
                    label = stringResource(R.string.analytics_chart_legend_inflow),
                )
                LegendDotLabel(
                    color = colors.warning,
                    label = stringResource(R.string.analytics_chart_legend_outflow),
                )
            }
            Text(
                text = stringResource(R.string.analytics_chart_unit_twd),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        }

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
                ),
                startAxis = VerticalAxis.rememberStart(
                    label = rememberTextComponent(color = colors.textSecondary),
                    valueFormatter = startAxisFormatter,
                ),
                bottomAxis = HorizontalAxis.rememberBottom(
                    label = rememberTextComponent(color = colors.textSecondary),
                    valueFormatter = bottomFormatter,
                    itemPlacer = remember(xSpacing) {
                        HorizontalAxis.ItemPlacer.aligned(spacing = { xSpacing })
                    },
                ),
                marker = marker,
                markerVisibilityListener = markerListener,
            ),
            modelProducer = modelProducer,
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .semantics { contentDescription = chartAccessibilitySummary },
        )
    }
}

/**
 * Vico 面積折線圖（支援單線累積資金與雙指標切換檢視：獨立 Y 軸量級避免損益被市值壓扁）
 */
@Composable
fun AnalyticsAreaLineChart(
    points: List<AnalyticsSeriesPoint>,
    primaryTitle: String,
    secondaryTitle: String?,
    isPrivacyMode: Boolean,
    selectionKey: Any? = Unit,
    primaryColor: Color = InvestLifeTheme.colors.brandAccent,
    secondaryColor: Color = InvestLifeTheme.colors.profit,
    modifier: Modifier = Modifier,
    fitToWidth: Boolean = false,
) {
    val colors = InvestLifeTheme.colors
    // fitToWidth：每日資料點多，整段縮放進圖寬、不可捲動；其餘維持 Vico 預設捲動與縮放
    val defaultScrollState = rememberVicoScrollState()
    val defaultZoomState = rememberVicoZoomState()
    val fitScrollState = rememberVicoScrollState(scrollEnabled = false)
    val fitZoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content)
    if (points.isEmpty()) {
        Text(
            text = stringResource(R.string.analytics_trend_no_data),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        return
    }

    val modelProducer = remember { CartesianChartModelProducer() }
    var highlightedIndex by remember(selectionKey) { mutableStateOf<Int?>(null) }
    val showSecondary = secondaryTitle != null && points.any { it.secondaryValue.signum() != 0 }
    var showSecondarySeries by remember(selectionKey) { mutableStateOf(false) }
    val plottingSecondary = showSecondary && showSecondarySeries

    LaunchedEffect(points, plottingSecondary) {
        modelProducer.runTransaction {
            lineSeries {
                series(
                    points.map {
                        if (plottingSecondary) it.secondaryValue.toDouble() else it.value.toDouble()
                    },
                )
            }
            extras { extraStore ->
                extraStore[AnalyticsPointsExtraKey] = points
            }
        }
    }

    val bottomFormatter = remember(points) {
        CartesianValueFormatter { context, value, _ ->
            formatAnalyticsBottomLabel(
                modelPoints = context.model.extraStore.getOrNull(AnalyticsPointsExtraKey),
                fallbackPoints = points,
                value = value,
            )
        }
    }
    val yiSuffix = stringResource(R.string.chart_unit_yi)
    val wanSuffix = stringResource(R.string.chart_unit_wan)
    val startAxisFormatter = remember(isPrivacyMode, yiSuffix, wanSuffix) {
        CartesianValueFormatter { _, value, _ ->
            if (isPrivacyMode) "••" else formatCompactTwdAxisValue(value, yiSuffix, wanSuffix)
        }
    }

    val activeMetricLabel = if (plottingSecondary) secondaryTitle else primaryTitle
    val marker = rememberAnalyticsMarker(
        points = points,
        primaryLabel = activeMetricLabel,
        isPrivacyMode = isPrivacyMode,
        useSecondaryValue = plottingSecondary,
    )

    val markerListener = remember(points) {
        object : CartesianMarkerVisibilityListener {
            override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                highlightedIndex = (targets.firstOrNull() as? LineCartesianLayerMarkerTarget)
                    ?.points?.firstOrNull()?.entry?.x?.toInt()
            }

            override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                highlightedIndex = (targets.firstOrNull() as? LineCartesianLayerMarkerTarget)
                    ?.points?.firstOrNull()?.entry?.x?.toInt()
            }

            override fun onHidden(marker: CartesianMarker) {
                highlightedIndex = null
            }
        }
    }

    val activeLineColor = if (!plottingSecondary) {
        primaryColor
    } else {
        when (points.last().secondaryValue.signum().compareTo(0)) {
            1 -> colors.profit
            -1 -> colors.loss
            else -> colors.flat
        }
    }

    val activeLine = LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(fill(activeLineColor)),
        areaFill = LineCartesianLayer.AreaFill.single(
            fill(activeLineColor.copy(alpha = 0.20f)),
        ),
    )

    val activePoint = highlightedIndex?.let { points.getOrNull(it) } ?: points.last()
    val isUserSelected = highlightedIndex != null && points.getOrNull(highlightedIndex!!) != null
    val xSpacing = remember(points.size) { computeBottomAxisSpacing(points.size) }
    val trendMinVal = remember(points, plottingSecondary) {
        points.minOf { if (plottingSecondary) it.secondaryValue else it.value }.formatFinancial(prefix = "NT$ ")
    }
    val trendMaxVal = remember(points, plottingSecondary) {
        points.maxOf { if (plottingSecondary) it.secondaryValue else it.value }.formatFinancial(prefix = "NT$ ")
    }
    val trendLatest = points.last()
    val trendLatestVal = (if (plottingSecondary) trendLatest.secondaryValue else trendLatest.value)
        .formatFinancial(prefix = "NT$ ")
    val chartAccessibilitySummary = if (isPrivacyMode) {
        stringResource(R.string.chart_trend_a11y_masked_format, activeMetricLabel, points.size)
    } else {
        stringResource(
            R.string.chart_trend_a11y_format,
            activeMetricLabel,
            points.size,
            trendMinVal,
            trendMaxVal,
            trendLatest.fullDateLabel,
            trendLatestVal,
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChartInfoBanner(
            point = activePoint,
            isSelected = isUserSelected,
            primaryTitle = primaryTitle,
            secondaryTitle = if (showSecondary) secondaryTitle else null,
            isPrivacyMode = isPrivacyMode,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showSecondary) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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
            } else {
                LegendDotLabel(color = activeLineColor, label = primaryTitle)
            }
            Text(
                text = stringResource(R.string.analytics_chart_unit_twd),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        }

        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberLineCartesianLayer(
                    lineProvider = LineCartesianLayer.LineProvider.series(activeLine),
                ),
                startAxis = VerticalAxis.rememberStart(
                    label = rememberTextComponent(color = colors.textSecondary),
                    valueFormatter = startAxisFormatter,
                ),
                bottomAxis = HorizontalAxis.rememberBottom(
                    label = rememberTextComponent(color = colors.textSecondary),
                    valueFormatter = bottomFormatter,
                    itemPlacer = remember(xSpacing) {
                        HorizontalAxis.ItemPlacer.aligned(spacing = { xSpacing })
                    },
                ),
                marker = marker,
                markerVisibilityListener = markerListener,
            ),
            modelProducer = modelProducer,
            scrollState = if (fitToWidth) fitScrollState else defaultScrollState,
            zoomState = if (fitToWidth) fitZoomState else defaultZoomState,
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .semantics { contentDescription = chartAccessibilitySummary },
        )
    }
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

@Composable
private fun LegendDotLabel(
    color: Color,
    label: String,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun ChartInfoBanner(
    point: AnalyticsSeriesPoint,
    isSelected: Boolean,
    primaryTitle: String,
    secondaryTitle: String?,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(
            width = 1.dp,
            color = if (isSelected) colors.brandAccent.copy(alpha = 0.65f) else colors.cardBorder,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProfitLossBadge(
                    text = stringResource(
                        if (isSelected) R.string.analytics_chart_selected_tag else R.string.analytics_chart_latest_tag,
                    ),
                    tone = if (isSelected) BadgeTone.BRAND else BadgeTone.FLAT,
                    isMasked = false,
                )
                FinancialText(
                    text = point.fullDateLabel,
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = if (isSelected) colors.brandAccent else colors.textPrimary,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                PrivacyMaskableText(
                    amount = point.value,
                    style = InvestLifeTheme.financialTypography.listValue,
                    isMasked = isPrivacyMode,
                    prefix = "$primaryTitle NT$ ",
                )
                if (secondaryTitle != null) {
                    PrivacyMaskableText(
                        amount = point.secondaryValue,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        trendColoring = true,
                        isMasked = isPrivacyMode,
                        prefix = "$secondaryTitle NT$ ",
                    )
                }
            }
        }
    }
}
