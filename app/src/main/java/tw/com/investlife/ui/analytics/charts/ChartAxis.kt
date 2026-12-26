package tw.com.investlife.ui.analytics.charts

import com.patrykandpatrick.vico.core.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.core.common.data.ExtraStore
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** 縱軸範圍與刻度間距；[min]、[max] 都是 [step] 的整數倍。 */
internal data class ChartAxisRange(val min: Double, val max: Double, val step: Double)

internal val ChartAxisRangeKey = ExtraStore.Key<ChartAxisRange>()

private const val TARGET_INTERVALS = 4

/** 刻度只取 1、2、2.5、5 的倍數，讓標籤好讀 */
private val NICE_STEPS = listOf(1.0, 2.0, 2.5, 5.0, 10.0)

/**
 * 約 4 格的整數刻度。
 *
 * @param includeZero 長條與面積圖必須從 0 開始，長度才能代表大小；折線圖可只看變化區間
 */
internal fun chartAxisRange(values: List<Double>, includeZero: Boolean): ChartAxisRange {
    val finite = values.filter { it.isFinite() }
    if (finite.isEmpty()) return ChartAxisRange(0.0, 1.0, 1.0)
    val low = if (includeZero) min(finite.min(), 0.0) else finite.min()
    val high = if (includeZero) max(finite.max(), 0.0) else finite.max()
    if (high <= low) {
        if (low == 0.0) return ChartAxisRange(0.0, 1.0, 1.0)
        // 只有一個數值時，讓線落在中間
        val step = niceStep(kotlin.math.abs(low) / TARGET_INTERVALS)
        return ChartAxisRange(floor(low / step) * step - step, ceil(high / step) * step + step, step)
    }
    val step = niceStep((high - low) / TARGET_INTERVALS)
    return ChartAxisRange(floor(low / step) * step, ceil(high / step) * step, step)
}

private fun niceStep(raw: Double): Double {
    val magnitude = 10.0.pow(floor(log10(raw)))
    return NICE_STEPS.first { it * magnitude >= raw * (1 - 1e-9) } * magnitude
}

/** 依模型內附的 [ChartAxisRange] 決定縱軸範圍，與刻度使用同一組數字。 */
internal object NiceRangeProvider : CartesianLayerRangeProvider {
    override fun getMinY(minY: Double, maxY: Double, extraStore: ExtraStore): Double =
        extraStore.getOrNull(ChartAxisRangeKey)?.min ?: minY

    override fun getMaxY(minY: Double, maxY: Double, extraStore: ExtraStore): Double =
        extraStore.getOrNull(ChartAxisRangeKey)?.max ?: maxY
}
