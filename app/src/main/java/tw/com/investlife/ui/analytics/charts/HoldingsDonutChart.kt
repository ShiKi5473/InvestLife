package tw.com.investlife.ui.analytics.charts

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.domain.analytics.DonutSliceData
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import kotlin.math.atan2
import kotlin.math.hypot

private val DonutPalette = listOf(
    Color(0xFFC8B07D), // 香檳刷金 (對應品牌 Logo 右側金柱)
    Color(0xFFF0E8DA), // 溫潤象牙白 (對應品牌 Logo 左側礦物白柱)
    Color(0xFF9E824C), // 古銅金 (對應品牌 Logo 流線金帶)
    Color(0xFFF05A5A), // 朱砂紅
    Color(0xFF18B87A), // 翡翠綠
    Color(0xFF7B93A4), // 霧鋼藍
    Color(0xFFD98A4E), // 暖赤銅
    Color(0xFF9683B0), // 煙燻紫晶
)

/**
 * Compose Canvas 自繪互動式甜甜圈圓餅圖（Donut Chart）：
 * - 點擊扇形區或明細列可觸發彈性放大高亮動畫，並於中心顯示該標的明細
 */
@Composable
fun HoldingsDonutChart(
    slices: List<DonutSliceData>,
    totalAmount: BigDecimal,
    dimensionLabel: String,
    isPrivacyMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    if (slices.isEmpty() || totalAmount <= BigDecimal.ZERO) {
        Text(
            text = "此維度（$dimensionLabel）目前無持股資料",
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        return
    }

    var selectedSymbol by remember(slices, dimensionLabel) { mutableStateOf<String?>(null) }
    val selectedSlice = slices.firstOrNull { it.symbol == selectedSymbol }

    // 預先計算每個扇形區的角度區間（0..360，從 -90° 開始）
    val sweepAngles = remember(slices) {
        val raw = slices.map { slice ->
            (slice.ratioPercent.toPlainString().toFloatOrNull() ?: 0f) * 3.6f
        }
        raw
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(176.dp),
            contentAlignment = Alignment.Center,
        ) {
            val animScales = slices.map { slice ->
                val isSelected = slice.symbol == selectedSymbol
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

            Canvas(
                modifier = Modifier
                    .size(176.dp)
                    .pointerInput(slices, sweepAngles) {
                        detectTapGestures { tapOffset ->
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val dx = tapOffset.x - center.x
                            val dy = tapOffset.y - center.y
                            val dist = hypot(dx, dy)
                            val outerLimit = minOf(size.width, size.height) / 2f
                            val innerLimit = outerLimit * 0.48f

                            if (dist in innerLimit..outerLimit) {
                                // 將 atan2 角度轉換為順時針從 12 點鐘方向起算 (0..360)
                                val deg = ((Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 450.0) % 360.0).toFloat()
                                var acc = 0f
                                var hitSymbol: String? = null
                                for (i in slices.indices) {
                                    val sweep = sweepAngles[i]
                                    if (deg >= acc && deg <= acc + sweep) {
                                        hitSymbol = slices[i].symbol
                                        break
                                    }
                                    acc += sweep
                                }
                                selectedSymbol = if (hitSymbol == selectedSymbol) null else hitSymbol
                            } else {
                                selectedSymbol = null
                            }
                        }
                    },
            ) {
                val baseStrokePx = 26.dp.toPx()
                val highlightExtraPx = 7.dp.toPx()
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
                slices.forEachIndexed { index, slice ->
                    val sweep = sweepAngles[index].coerceAtLeast(1.5f)
                    val color = DonutPalette[slice.colorIndex % DonutPalette.size]
                    val zoomProgress = animScales[index]
                    val dimmedAlpha = if (selectedSymbol == null || slice.symbol == selectedSymbol) {
                        1f
                    } else {
                        0.38f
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
                modifier = Modifier.padding(horizontal = 24.dp),
            ) {
                Text(
                    text = selectedSlice?.symbol ?: "合計$dimensionLabel",
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            slices.take(6).forEach { slice ->
                val dotColor = DonutPalette[slice.colorIndex % DonutPalette.size]
                val isSelected = slice.symbol == selectedSymbol
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isSelected) colors.brandAccentContainer else Color.Transparent,
                        )
                        .clickable {
                            selectedSymbol = if (isSelected) null else slice.symbol
                        }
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
                            text = "${slice.symbol} ${slice.name}".trim(),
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
