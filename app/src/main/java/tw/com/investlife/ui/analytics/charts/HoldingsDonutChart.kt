package tw.com.investlife.ui.analytics.charts

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.DonutSliceData
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import kotlin.math.atan2
import kotlin.math.hypot

private const val OTHER_SLICE_SYMBOL = "__OTHERS__"

/**
 * Compose Canvas 自繪互動式甜甜圈圓餅圖（Donut Chart）：
 * - 自動將第 7 檔以後持股彙整為「其他」，確保圖例與調色盤一一對應
 * - 繪製與點擊命中測試共用正規化角度，精準不偏移
 * - 使用高對比色覺友善主題色票，並具備完整無障礙語意描述
 */
@Composable
fun HoldingsDonutChart(
    slices: List<DonutSliceData>,
    totalAmount: BigDecimal,
    dimensionLabel: String,
    isPrivacyMode: Boolean,
    selectionKey: Any? = Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val palette = colors.chartPalette
    if (slices.isEmpty() || totalAmount <= BigDecimal.ZERO) {
        Text(
            text = stringResource(R.string.analytics_donut_no_data, dimensionLabel),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        return
    }

    val othersCountText = if (slices.size > 7) {
        stringResource(R.string.analytics_donut_others_count, slices.size - 6)
    } else {
        ""
    }
    val displaySlices = remember(slices, othersCountText) {
        if (slices.size <= 7) {
            slices.mapIndexed { idx, slice -> slice.copy(colorIndex = idx) }
        } else {
            val topSix = slices.take(6).mapIndexed { idx, slice -> slice.copy(colorIndex = idx) }
            val rest = slices.drop(6)
            val restValue = rest.fold(BigDecimal.ZERO) { acc, s -> acc.add(s.value) }
            val restRatio = rest.fold(BigDecimal.ZERO) { acc, s -> acc.add(s.ratioPercent) }
            topSix + DonutSliceData(
                symbol = OTHER_SLICE_SYMBOL,
                name = othersCountText,
                value = restValue,
                ratioPercent = restRatio,
                colorIndex = 6,
            )
        }
    }

    var selectedSymbol by remember(selectionKey, dimensionLabel) { mutableStateOf<String?>(null) }
    val selectedSlice = displaySlices.firstOrNull { it.symbol == selectedSymbol }
    val activeSelectedSymbol = selectedSlice?.symbol
    val othersLabel = stringResource(R.string.analytics_donut_others)

    // 繪製與點擊命中測試共用正規化後的 360° 扇形角度
    val normalizedSweeps = remember(displaySlices) {
        val raw = displaySlices.map { slice ->
            ((slice.ratioPercent.toPlainString().toFloatOrNull() ?: 0f) * 3.6f).coerceAtLeast(3f)
        }
        val total = raw.sum().coerceAtLeast(1f)
        raw.map { it / total * 360f }
    }

    val maskedCanvasSummary = stringResource(
        R.string.chart_donut_a11y_masked_format,
        dimensionLabel,
        displaySlices.size,
    )
    val summaryText = remember(displaySlices, othersLabel) {
        displaySlices.joinToString("，") { slice ->
            val title = if (slice.symbol == OTHER_SLICE_SYMBOL) othersLabel else "${slice.symbol} ${slice.name}".trim()
            "$title ${slice.ratioPercent.formatFinancial(scale = 1)}%"
        }
    }
    val unmaskedCanvasSummary = stringResource(
        R.string.chart_donut_a11y_format,
        dimensionLabel,
        summaryText,
    )
    val canvasSemantics = if (isPrivacyMode) maskedCanvasSummary else unmaskedCanvasSummary

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(156.dp),
            contentAlignment = Alignment.Center,
        ) {
            val animScales = displaySlices.map { slice ->
                val isSelected = slice.symbol == activeSelectedSymbol
                val animated by animateFloatAsState(
                    targetValue = if (isSelected) 1.0f else 0.0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                    label = "DonutSliceZoom_${slice.symbol}",
                )
                animated
            }

            val currentSelectedSymbol by rememberUpdatedState(selectedSymbol)
            Canvas(
                modifier = Modifier
                    .size(156.dp)
                    .clearAndSetSemantics { contentDescription = canvasSemantics }
                    .pointerInput(displaySlices, normalizedSweeps) {
                        detectTapGestures { tapOffset ->
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val dx = tapOffset.x - center.x
                            val dy = tapOffset.y - center.y
                            val dist = hypot(dx, dy)
                            val outerLimit = minOf(size.width, size.height) / 2f
                            val innerLimit = outerLimit * 0.48f

                            if (dist in innerLimit..outerLimit) {
                                val deg = ((Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 450.0) % 360.0).toFloat()
                                var acc = 0f
                                var hitSymbol: String? = null
                                for (i in displaySlices.indices) {
                                    val sweep = normalizedSweeps[i]
                                    if (deg >= acc && deg <= acc + sweep) {
                                        hitSymbol = displaySlices[i].symbol
                                        break
                                    }
                                    acc += sweep
                                }
                                selectedSymbol = if (hitSymbol == currentSelectedSymbol) null else hitSymbol
                            } else {
                                selectedSymbol = null
                            }
                        }
                    },
            ) {
                val baseStrokePx = 22.dp.toPx()
                val highlightExtraPx = 6.dp.toPx()
                val inset = baseStrokePx / 2f + highlightExtraPx + 4.dp.toPx()
                val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                val topLeft = Offset(inset, inset)

                // 呼應品牌 Logo 外圈細金環設計
                drawCircle(
                    color = colors.heroBorder,
                    radius = minOf(size.width, size.height) / 2f - 1.dp.toPx(),
                    style = Stroke(width = 1.dp.toPx()),
                )

                var startAngle = -90f
                displaySlices.forEachIndexed { index, slice ->
                    val sweep = normalizedSweeps[index]
                    val color = palette[slice.colorIndex % palette.size]
                    val zoomProgress = animScales[index]
                    val dimmedAlpha = if (activeSelectedSymbol == null || slice.symbol == activeSelectedSymbol) {
                        1f
                    } else {
                        0.35f
                    }

                    drawArc(
                        color = color.copy(alpha = dimmedAlpha),
                        startAngle = startAngle,
                        sweepAngle = (sweep - 1.5f).coerceAtLeast(1f),
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(
                            width = baseStrokePx + highlightExtraPx * zoomProgress,
                            cap = StrokeCap.Butt,
                        ),
                    )
                    startAngle += sweep
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 20.dp),
            ) {
                Text(
                    text = selectedSlice?.let {
                        if (it.symbol == OTHER_SLICE_SYMBOL) othersLabel else it.symbol
                    } ?: stringResource(R.string.analytics_donut_total_prefix, dimensionLabel),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selectedSlice != null && selectedSlice.name.isNotBlank()) {
                    Text(
                        text = selectedSlice.name,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                PrivacyMaskableText(
                    amount = selectedSlice?.value ?: totalAmount,
                    style = InvestLifeTheme.financialTypography.listValue,
                    isMasked = isPrivacyMode,
                )
                if (selectedSlice != null) {
                    FinancialText(
                        amount = selectedSlice.ratioPercent,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.brandAccent,
                        scale = 2,
                        suffix = "%",
                    )
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
        ) {
            displaySlices.forEach { slice ->
                val dotColor = palette[slice.colorIndex % palette.size]
                val isSelected = slice.symbol == activeSelectedSymbol
                val legendTitle = if (slice.symbol == OTHER_SLICE_SYMBOL) {
                    "$othersLabel (${slice.name})"
                } else {
                    "${slice.symbol} ${slice.name}".trim()
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isSelected) colors.brandAccentContainer else Color.Transparent,
                        )
                        .selectable(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = {
                                selectedSymbol = if (isSelected) null else slice.symbol
                            },
                        )
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Text(
                            text = legendTitle,
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FinancialText(
                        amount = slice.ratioPercent,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                        scale = 1,
                        suffix = "%",
                    )
                }
            }
        }
    }
}
