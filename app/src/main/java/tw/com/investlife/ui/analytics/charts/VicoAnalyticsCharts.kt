package tw.com.investlife.ui.analytics.charts

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberBottom
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberStart
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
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
import com.patrykandpatrick.vico.core.cartesian.marker.LineCartesianLayerMarkerTarget
import com.patrykandpatrick.vico.core.cartesian.marker.DefaultCartesianMarker
import com.patrykandpatrick.vico.core.common.data.ExtraStore
import com.patrykandpatrick.vico.core.common.shape.CorneredShape
import tw.com.investlife.domain.analytics.AnalyticsSeriesPoint
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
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
        "${point.fullDateLabel} ••••••"
    } else {
        "${point.fullDateLabel}  $primaryLabel NT$ ${point.value.toPlainString()}"
    }
}

/**
 * Vico 期間資金長條圖（點擊／拖曳資料點顯示精確日期與金額浮動 Tooltip）
 */
@Composable
fun PeriodFundsColumnChart(
    points: List<AnalyticsSeriesPoint>,
    isPrivacyMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    if (points.isEmpty()) {
        Text(
            text = "暫無期間資金資料",
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        return
    }

    val modelProducer = remember { CartesianChartModelProducer() }
    var highlightedIndex by remember(points) { mutableStateOf<Int?>(null) }

    LaunchedEffect(points) {
        modelProducer.runTransaction {
            columnSeries {
                series(points.map { it.value.toDouble() })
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
    val startAxisFormatter = remember(isPrivacyMode) {
        CartesianValueFormatter { _, value, _ ->
            if (isPrivacyMode) "••" else value.toLong().toString()
        }
    }

    val marker = rememberAnalyticsMarker(
        points = points,
        primaryLabel = "期間淨流入",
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

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChartTooltipBanner(
            point = highlightedIndex?.let { points.getOrNull(it) },
            primaryTitle = "期間淨資金",
            secondaryTitle = null,
            isPrivacyMode = isPrivacyMode,
        )

        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberColumnCartesianLayer(
                    columnProvider = ColumnCartesianLayer.ColumnProvider.series(
                        rememberLineComponent(
                            fill = fill(colors.brandAccent),
                            thickness = 14.dp,
                            shape = CorneredShape.rounded(topLeftPercent = 30, topRightPercent = 30),
                        ),
                    ),
                ),
                startAxis = VerticalAxis.rememberStart(
                    label = rememberTextComponent(color = colors.textSecondary),
                    valueFormatter = startAxisFormatter,
                ),
                bottomAxis = HorizontalAxis.rememberBottom(
                    label = rememberTextComponent(color = colors.textSecondary),
                    valueFormatter = bottomFormatter,
                ),
                marker = marker,
                markerVisibilityListener = markerListener,
            ),
            modelProducer = modelProducer,
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp),
        )
    }
}

/**
 * Vico 面積折線圖（支援單線累積資金與雙線總市值／歷史損益對照，含浮動 Tooltip）
 */
@Composable
fun AnalyticsAreaLineChart(
    points: List<AnalyticsSeriesPoint>,
    primaryTitle: String,
    secondaryTitle: String?,
    isPrivacyMode: Boolean,
    primaryColor: Color = InvestLifeTheme.colors.brandAccent,
    secondaryColor: Color = InvestLifeTheme.colors.profit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    if (points.isEmpty()) {
        Text(
            text = "暫無趨勢資料",
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        return
    }

    val modelProducer = remember { CartesianChartModelProducer() }
    var highlightedIndex by remember(points) { mutableStateOf<Int?>(null) }
    val showSecondary = secondaryTitle != null && points.any { it.secondaryValue.signum() != 0 }

    LaunchedEffect(points, showSecondary) {
        modelProducer.runTransaction {
            lineSeries {
                series(points.map { it.value.toDouble() })
                if (showSecondary) {
                    series(points.map { it.secondaryValue.toDouble() })
                }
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
    val startAxisFormatter = remember(isPrivacyMode) {
        CartesianValueFormatter { _, value, _ ->
            if (isPrivacyMode) "••" else value.toLong().toString()
        }
    }

    val marker = rememberAnalyticsMarker(
        points = points,
        primaryLabel = primaryTitle,
        isPrivacyMode = isPrivacyMode,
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

    val primaryLine = LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(fill(primaryColor)),
        areaFill = LineCartesianLayer.AreaFill.single(
            fill(primaryColor.copy(alpha = 0.20f)),
        ),
    )
    val secondaryLine = LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(fill(secondaryColor)),
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChartTooltipBanner(
            point = highlightedIndex?.let { points.getOrNull(it) },
            primaryTitle = primaryTitle,
            secondaryTitle = if (showSecondary) secondaryTitle else null,
            isPrivacyMode = isPrivacyMode,
        )

        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberLineCartesianLayer(
                    lineProvider = if (showSecondary) {
                        LineCartesianLayer.LineProvider.series(primaryLine, secondaryLine)
                    } else {
                        LineCartesianLayer.LineProvider.series(primaryLine)
                    },
                ),
                startAxis = VerticalAxis.rememberStart(
                    label = rememberTextComponent(color = colors.textSecondary),
                    valueFormatter = startAxisFormatter,
                ),
                bottomAxis = HorizontalAxis.rememberBottom(
                    label = rememberTextComponent(color = colors.textSecondary),
                    valueFormatter = bottomFormatter,
                ),
                marker = marker,
                markerVisibilityListener = markerListener,
            ),
            modelProducer = modelProducer,
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp),
        )
    }
}

@Composable
private fun rememberAnalyticsMarker(
    points: List<AnalyticsSeriesPoint>,
    primaryLabel: String,
    isPrivacyMode: Boolean,
): DefaultCartesianMarker {
    val colors = InvestLifeTheme.colors
    val formatter = remember(points, primaryLabel, isPrivacyMode) {
        DefaultCartesianMarker.ValueFormatter { context, targets ->
            val xIndex = when (val first = targets.firstOrNull()) {
                is ColumnCartesianLayerMarkerTarget -> first.columns.firstOrNull()?.entry?.x?.let { round(it).toInt() }
                is LineCartesianLayerMarkerTarget -> first.points.firstOrNull()?.entry?.x?.let { round(it).toInt() }
                else -> null
            }
            formatAnalyticsMarkerLabel(
                modelPoints = context.model.extraStore.getOrNull(AnalyticsPointsExtraKey),
                fallbackPoints = points,
                xIndex = xIndex,
                primaryLabel = primaryLabel,
                isPrivacyMode = isPrivacyMode,
            )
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
private fun ChartTooltipBanner(
    point: AnalyticsSeriesPoint?,
    primaryTitle: String,
    secondaryTitle: String?,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    AnimatedVisibility(visible = point != null) {
        if (point != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.brandAccent.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FinancialText(
                        text = point.fullDateLabel,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.brandAccent,
                    )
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
    }
}
