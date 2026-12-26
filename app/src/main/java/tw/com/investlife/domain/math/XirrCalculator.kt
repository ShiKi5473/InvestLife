package tw.com.investlife.domain.math

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 含日期的現金流項目（投入為負、領回／期末現值為正）
 */
data class DatedCashFlow(
    val date: LocalDate,
    val amount: BigDecimal,
)

/**
 * 純 BigDecimal XIRR（年化報酬率）求解器。
 * 優先採用牛頓法（Newton-Raphson）快速收斂；若導數趨近零或發散，自動退回二分法（Bisection）保證穩定收斂。
 */
object XirrCalculator {
    /** 資金平均投入滿這麼多天才年化；期間太短時，小幅漲跌會被放大成沒有參考價值的數字 */
    const val MIN_PERIOD_DAYS = 30L

    private val MC = BigDecimalMath.MATH_CONTEXT
    private val DAYS_IN_YEAR = BigDecimal("365")
    private val HUNDRED = BigDecimal("100")
    private val TWO = BigDecimal("2")
    private val DEFAULT_GUESS = BigDecimal("0.1")
    private val TOTAL_LOSS_RATE = BigDecimal("-1.000000")

    private val MIN_RATE = BigDecimal("-0.999999")
    private val MAX_RATE = BigDecimal("1000")
    private val NPV_TOLERANCE = BigDecimal("1e-7")
    private val STEP_TOLERANCE = BigDecimal("1e-9")
    private val DERIVATIVE_EPSILON = BigDecimal("1e-12")

    private const val MAX_NEWTON_ITERATIONS = 50
    private const val MAX_BISECTION_ITERATIONS = 120

    private val CANDIDATE_GRID: List<BigDecimal> = listOf(
        "-0.9999", "-0.95", "-0.9", "-0.75", "-0.5", "-0.25", "-0.1",
        "0.0", "0.1", "0.25", "0.5", "1.0", "2.0", "5.0",
        "10.0", "25.0", "50.0", "100.0", "250.0", "500.0", "1000.0",
    ).map(::BigDecimal)

    /**
     * 計算 XIRR 百分比數值（例如 0.1234 -> 12.34，四捨五入至小數第 2 位）。
     * 資金平均投入不足 [MIN_PERIOD_DAYS] 天或無解時回傳 null。
     */
    fun calculateXirrPercent(
        cashFlows: List<DatedCashFlow>,
        initialGuess: BigDecimal = DEFAULT_GUESS,
    ): BigDecimal? =
        calculateXirrRate(cashFlows, initialGuess)?.multiply(HUNDRED, MC)?.setScale(2, RoundingMode.HALF_UP)

    /**
     * 計算 XIRR 小數報酬率（例如 12.34% -> 0.123400，保留 6 位小數）；無法計算時回傳 null。
     */
    fun calculateXirrRate(
        cashFlows: List<DatedCashFlow>,
        initialGuess: BigDecimal = DEFAULT_GUESS,
    ): BigDecimal? {
        if (isPeriodTooShort(cashFlows)) return null
        if (isTotalLoss(cashFlows)) return TOTAL_LOSS_RATE
        val normalized = normalizeCashFlows(cashFlows) ?: return null
        val solved = solveByNewtonRaphson(normalized, initialGuess) ?: solveByBisection(normalized)
        return solved?.setScale(6, RoundingMode.HALF_UP)
    }

    /**
     * 依金額加權，各筆投入到期末平均不足 [MIN_PERIOD_DAYS] 天；沒有投入紀錄時為 false。
     * 只看第一筆的話，很早以前投入一點、最近才存入大筆資金時，仍會把幾天的漲跌年化。
     */
    fun isPeriodTooShort(cashFlows: List<DatedCashFlow>): Boolean {
        val investments = cashFlows.filter { it.amount.signum() < 0 }
        if (investments.isEmpty()) return false
        val closingDate = cashFlows.maxOf { it.date }
        val amountDays = investments.sumOf {
            it.amount.negate().multiply(BigDecimal.valueOf(ChronoUnit.DAYS.between(it.date, closingDate)))
        }
        return amountDays < investments.sumOf { it.amount.negate() }.multiply(BigDecimal.valueOf(MIN_PERIOD_DAYS))
    }

    internal data class NormalizedCashFlow(
        val yearFraction: BigDecimal,
        val amount: BigDecimal,
    )

    /**
     * 期末淨值 ≤ 0，且依日期合併後只有投入（負值）、沒有任何回收（正值）。
     * 期末當天有投入時，合併後的淨額可能是負的，所以期末價值要在合併前判斷。
     */
    internal fun isTotalLoss(cashFlows: List<DatedCashFlow>): Boolean {
        val closingDate = cashFlows.maxOfOrNull { it.date } ?: return false
        if (cashFlows.any { it.date == closingDate && it.amount.signum() > 0 }) return false
        val netByDate = cashFlows
            .groupBy { it.date }
            .mapValues { (_, items) -> items.fold(BigDecimal.ZERO) { acc, item -> acc + item.amount } }
            .values
            .filter { it.signum() != 0 }
        return netByDate.any { it.signum() < 0 } && netByDate.none { it.signum() > 0 }
    }

    internal fun normalizeCashFlows(cashFlows: List<DatedCashFlow>): List<NormalizedCashFlow>? {
        val grouped = cashFlows
            .filter { it.amount.signum() != 0 }
            .groupBy { it.date }
            .mapValues { (_, items) -> items.fold(BigDecimal.ZERO) { acc, item -> acc + item.amount } }
            .filterValues { it.signum() != 0 }

        if (grouped.size < 2) return null

        val hasPositive = grouped.values.any { it.signum() > 0 }
        val hasNegative = grouped.values.any { it.signum() < 0 }
        if (!hasPositive || !hasNegative) return null

        val sortedDates = grouped.keys.sorted()
        val startDate = sortedDates.first()
        val endDate = sortedDates.last()
        if (ChronoUnit.DAYS.between(startDate, endDate) <= 0L) return null

        return sortedDates.map { date ->
            val days = BigDecimal.valueOf(ChronoUnit.DAYS.between(startDate, date))
            NormalizedCashFlow(
                yearFraction = days.divide(DAYS_IN_YEAR, MC),
                amount = grouped.getValue(date),
            )
        }
    }

    internal fun solveByNewtonRaphson(
        flows: List<NormalizedCashFlow>,
        initialGuess: BigDecimal = DEFAULT_GUESS,
    ): BigDecimal? {
        var r = initialGuess.coerceInRange()
        // 先投入、後領回時 NPV 隨報酬率遞減：NPV > 0 表示解在右側，反之在左側
        var low = MIN_RATE
        var high = MAX_RATE
        for (i in 0 until MAX_NEWTON_ITERATIONS) {
            val (npv, derivative) = evaluateNpvAndDerivative(flows, r) ?: return null
            if (npv.abs() <= NPV_TOLERANCE) return r
            if (derivative.abs() <= DERIVATIVE_EPSILON) return null
            if (npv.signum() > 0) low = r else high = r

            // 虧損時第一步常會跨過 −100%；改取範圍中點繼續，不必退回較慢的二分法
            val newtonR = r.subtract(npv.divide(derivative, MC), MC)
            val nextR = if (newtonR > low && newtonR < high) newtonR else low.add(high, MC).divide(TWO, MC)

            if (nextR.subtract(r, MC).abs() <= STEP_TOLERANCE) {
                val (checkNpv, _) = evaluateNpvAndDerivative(flows, nextR) ?: return null
                // 極深虧損時 (1+r)^(-t) 會放大現值量級，以相對誤差判斷是否已收斂
                val scale = maxPresentValueMagnitude(flows, nextR)
                val tolerance = BigDecimal("1e-4").max(scale.multiply(BigDecimal("1e-6"), MC))
                return if (checkNpv.abs() <= tolerance) nextR else null
            }
            r = nextR
        }
        return null
    }

    internal fun solveByBisection(flows: List<NormalizedCashFlow>): BigDecimal? {
        val evaluated = CANDIDATE_GRID.mapNotNull { r ->
            evaluateNpv(flows, r)?.let { r to it }
        }

        evaluated.firstOrNull { (_, npv) -> npv.abs() <= NPV_TOLERANCE }?.let { (r, _) ->
            return r
        }

        // 找出所有變號區間，並優先挑選最接近 0%（財務最合理根）的區間
        val brackets = evaluated.zipWithNext()
            .filter { (left, right) ->
                (left.second.signum() > 0 && right.second.signum() < 0) ||
                    (left.second.signum() < 0 && right.second.signum() > 0)
            }
            .sortedBy { (left, right) ->
                left.first.add(right.first, MC).abs()
            }

        val chosen = brackets.firstOrNull() ?: return null
        var low = chosen.first.first
        var lowNpv = chosen.first.second
        var high = chosen.second.first

        for (i in 0 until MAX_BISECTION_ITERATIONS) {
            val mid = low.add(high, MC).divide(TWO, MC)
            val midNpv = evaluateNpv(flows, mid)
            if (midNpv == null) {
                if (low < BigDecimal.ZERO) {
                    low = mid
                } else {
                    high = mid
                }
                continue
            }

            if (midNpv.abs() <= NPV_TOLERANCE || high.subtract(low, MC).abs() <= STEP_TOLERANCE) {
                return mid
            }

            if (lowNpv.signum() == midNpv.signum()) {
                low = mid
                lowNpv = midNpv
            } else {
                high = mid
            }
        }
        return low.add(high, MC).divide(TWO, MC)
    }

    private fun evaluateNpv(
        flows: List<NormalizedCashFlow>,
        rate: BigDecimal,
    ): BigDecimal? {
        val base = BigDecimal.ONE.add(rate, MC)
        if (base.signum() <= 0) return null
        val lnBase = BigDecimalMath.ln(base)
        var sum = BigDecimal.ZERO
        for (flow in flows) {
            if (flow.yearFraction.signum() == 0) {
                sum = sum.add(flow.amount, MC)
            } else {
                val discount = discountFactorOrNull(lnBase, flow.yearFraction) ?: return null
                sum = sum.add(flow.amount.multiply(discount, MC), MC)
            }
        }
        return sum
    }

    private fun evaluateNpvAndDerivative(
        flows: List<NormalizedCashFlow>,
        rate: BigDecimal,
    ): Pair<BigDecimal, BigDecimal>? {
        val base = BigDecimal.ONE.add(rate, MC)
        if (base.signum() <= 0) return null
        val lnBase = BigDecimalMath.ln(base)
        var npv = BigDecimal.ZERO
        var derivative = BigDecimal.ZERO

        for (flow in flows) {
            if (flow.yearFraction.signum() == 0) {
                npv = npv.add(flow.amount, MC)
            } else {
                val discount = discountFactorOrNull(lnBase, flow.yearFraction) ?: return null
                val pv = flow.amount.multiply(discount, MC)
                npv = npv.add(pv, MC)

                val dTerm = pv.multiply(flow.yearFraction.negate(), MC)
                    .divide(base, MC)
                derivative = derivative.add(dTerm, MC)
            }
        }
        return npv to derivative
    }

    private fun maxPresentValueMagnitude(
        flows: List<NormalizedCashFlow>,
        rate: BigDecimal,
    ): BigDecimal {
        val base = BigDecimal.ONE.add(rate, MC)
        if (base.signum() <= 0) return BigDecimal.ZERO
        val lnBase = BigDecimalMath.ln(base)
        var maxMag = BigDecimal.ZERO
        for (flow in flows) {
            val mag = if (flow.yearFraction.signum() == 0) {
                flow.amount.abs()
            } else {
                val discount = discountFactorOrNull(lnBase, flow.yearFraction) ?: return BigDecimal.ZERO
                flow.amount.multiply(discount, MC).abs()
            }
            if (mag > maxMag) maxMag = mag
        }
        return maxMag
    }

    /** (1 + r)^(−t)；ln(1 + r) 由呼叫端每輪只算一次，超出可計算範圍時為 null。 */
    private fun discountFactorOrNull(lnBase: BigDecimal, yearFraction: BigDecimal): BigDecimal? =
        BigDecimalMath.expOrNull(lnBase.multiply(yearFraction, MC).negate())

    private fun BigDecimal.coerceInRange(): BigDecimal = when {
        this <= MIN_RATE -> BigDecimal("-0.95")
        this > MAX_RATE -> MAX_RATE
        else -> this
    }
}
