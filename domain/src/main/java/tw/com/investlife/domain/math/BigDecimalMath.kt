package tw.com.investlife.domain.math

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * 純 BigDecimal 高精度數學函式庫（Domain 層嚴禁使用 Double / kotlin.math）。
 * 用於 XIRR 迭代中的自然對數、指數與任意實數次方計算。
 */
object BigDecimalMath {
    val MATH_CONTEXT: MathContext = MathContext(28, RoundingMode.HALF_UP)

    private val TWO = BigDecimal("2")
    private val MIN_REDUCED = BigDecimal("0.7")
    private val MAX_REDUCED = BigDecimal("1.4")
    private val EPSILON = BigDecimal("1e-26")
    private val EXP_OVERFLOW_BOUND = BigDecimal("70")
    private val EXP_UNDERFLOW_BOUND = BigDecimal("-70")
    private val LN2 = BigDecimal("0.69314718055994530941723212145818")

    /**
     * 計算自然對數 ln(x)，x 必須嚴格大於 0。
     * 先透過除以／乘以 2 的冪次將參數縮放至 [0.7, 1.4]，再使用雙曲反正切級數收斂。
     */
    fun ln(x: BigDecimal): BigDecimal {
        require(x > BigDecimal.ZERO) { "ln(x) 的輸入必須大於 0，實際為 $x" }
        if (x.compareTo(BigDecimal.ONE) == 0) return BigDecimal.ZERO

        var m = x
        var k = 0
        while (m > MAX_REDUCED) {
            m = m.divide(TWO, MATH_CONTEXT)
            k++
        }
        while (m < MIN_REDUCED) {
            m = m.multiply(TWO, MATH_CONTEXT)
            k--
        }

        val u = m.subtract(BigDecimal.ONE, MATH_CONTEXT)
            .divide(m.add(BigDecimal.ONE, MATH_CONTEXT), MATH_CONTEXT)
        val u2 = u.multiply(u, MATH_CONTEXT)

        var sum = BigDecimal.ZERO
        var term = u
        var denom = 1L
        var iter = 0
        while (term.abs() > EPSILON && iter < 200) {
            sum = sum.add(term.divide(BigDecimal.valueOf(denom), MATH_CONTEXT), MATH_CONTEXT)
            term = term.multiply(u2, MATH_CONTEXT)
            denom += 2L
            iter++
        }

        val lnM = TWO.multiply(sum, MATH_CONTEXT)
        return if (k == 0) {
            lnM
        } else {
            lnM.add(BigDecimal.valueOf(k.toLong()).multiply(LN2, MATH_CONTEXT), MATH_CONTEXT)
        }
    }

    /**
     * 計算指數 e^x。
     * 利用 x = k * ln(2) + r（|r| <= 0.35）縮放後進行泰勒級數展開，確保快速收斂。
     */
    fun exp(x: BigDecimal): BigDecimal {
        if (x.signum() == 0) return BigDecimal.ONE
        if (x < EXP_UNDERFLOW_BOUND) return BigDecimal.ZERO
        require(x <= EXP_OVERFLOW_BOUND) { "exp(x) 超出合理範圍：$x" }

        val k = x.divide(LN2, 0, RoundingMode.HALF_UP).toInt()
        val r = x.subtract(BigDecimal.valueOf(k.toLong()).multiply(LN2, MATH_CONTEXT), MATH_CONTEXT)

        var sum = BigDecimal.ONE
        var term = BigDecimal.ONE
        var n = 1
        while (term.abs() > EPSILON && n <= 120) {
            term = term.multiply(r, MATH_CONTEXT)
                .divide(BigDecimal.valueOf(n.toLong()), MATH_CONTEXT)
            sum = sum.add(term, MATH_CONTEXT)
            n++
        }

        return when {
            k > 0 -> sum.multiply(TWO.pow(k, MATH_CONTEXT), MATH_CONTEXT)
            k < 0 -> sum.divide(TWO.pow(-k, MATH_CONTEXT), MATH_CONTEXT)
            else -> sum
        }
    }

    /**
     * 安全計算指數 e^x；超出合理範圍 [EXP_OVERFLOW_BOUND] 時回傳 null，避免極端虧損試算拋出例外。
     */
    fun expOrNull(x: BigDecimal): BigDecimal? {
        if (x.signum() == 0) return BigDecimal.ONE
        if (x < EXP_UNDERFLOW_BOUND) return BigDecimal.ZERO
        if (x > EXP_OVERFLOW_BOUND) return null
        return exp(x)
    }

    /**
     * 計算實數次方 base^exponent（base > 0）。
     */
    fun pow(base: BigDecimal, exponent: BigDecimal): BigDecimal {
        if (exponent.signum() == 0) return BigDecimal.ONE
        if (base.signum() == 0) return BigDecimal.ZERO
        require(base > BigDecimal.ZERO) { "pow(base, exponent) 的底數必須大於 0，實際為 $base" }
        if (base.compareTo(BigDecimal.ONE) == 0) return BigDecimal.ONE

        return exp(exponent.multiply(ln(base), MATH_CONTEXT))
    }

    /**
     * 安全計算實數次方 base^exponent；底數 <= 0 或指數溢位時回傳 null。
     */
    fun powOrNull(base: BigDecimal, exponent: BigDecimal): BigDecimal? {
        if (exponent.signum() == 0) return BigDecimal.ONE
        if (base.signum() == 0) return BigDecimal.ZERO
        if (base.signum() <= 0) return null
        if (base.compareTo(BigDecimal.ONE) == 0) return BigDecimal.ONE

        return expOrNull(exponent.multiply(ln(base), MATH_CONTEXT))
    }
}
