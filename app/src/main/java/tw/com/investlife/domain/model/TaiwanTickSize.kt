package tw.com.investlife.domain.model

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 台股最小跳動單位（升降單位）與損益兩平試算工具，全程使用 BigDecimal。
 */
object TaiwanTickSize {
    private val TEN = BigDecimal("10")
    private val FIFTY = BigDecimal("50")
    private val HUNDRED = BigDecimal("100")
    private val FIVE_HUNDRED = BigDecimal("500")
    private val THOUSAND = BigDecimal("1000")

    private val TICK_0_01 = BigDecimal("0.01")
    private val TICK_0_05 = BigDecimal("0.05")
    private val TICK_0_1 = BigDecimal("0.1")
    private val TICK_0_5 = BigDecimal("0.5")
    private val TICK_1 = BigDecimal("1")
    private val TICK_5 = BigDecimal("5")

    fun tickSizeForPrice(price: BigDecimal, isEtf: Boolean): BigDecimal {
        if (isEtf) {
            return if (price < FIFTY) TICK_0_01 else TICK_0_05
        }
        return when {
            price < TEN -> TICK_0_01
            price < FIFTY -> TICK_0_05
            price < HUNDRED -> TICK_0_1
            price < FIVE_HUNDRED -> TICK_0_5
            price < THOUSAND -> TICK_1
            else -> TICK_5
        }
    }

    fun nextTickPrice(price: BigDecimal, isEtf: Boolean): BigDecimal {
        val tick = tickSizeForPrice(price, isEtf)
        val remainder = price.remainder(tick)
        val rawNext = if (remainder.signum() == 0) {
            price.add(tick)
        } else {
            price.subtract(remainder).add(tick)
        }
        val nextScale = tickSizeForPrice(rawNext, isEtf).scale().coerceAtLeast(0)
        return rawNext.setScale(nextScale, RoundingMode.HALF_UP)
    }

    fun calculateBreakevenPrice(
        buyPrice: BigDecimal,
        isEtf: Boolean,
        maxSteps: Int = 10_000,
        netPnlAtSellPrice: (BigDecimal) -> BigDecimal,
    ): BigDecimal? {
        if (buyPrice.signum() <= 0) return null
        var candidate = buyPrice
        if (netPnlAtSellPrice(candidate).signum() >= 0) {
            return candidate
        }
        repeat(maxSteps) {
            candidate = nextTickPrice(candidate, isEtf)
            if (netPnlAtSellPrice(candidate).signum() >= 0) {
                return candidate
            }
        }
        return null
    }
}
