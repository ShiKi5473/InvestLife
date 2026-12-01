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
    private val MC = BigDecimalMath.MATH_CONTEXT
    private val DAYS_IN_YEAR = BigDecimal("365")
    private val HUNDRED = BigDecimal("100")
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
     */
    fun calculateXirrPercent(
        cashFlows: List<DatedCashFlow>,
        initialGuess: BigDecimal = DEFAULT_GUESS,
    ): BigDecimal {
        val rate = calculateXirrRate(cashFlows, initialGuess)
        return rate.multiply(HUNDRED, MC).setScale(2, RoundingMode.HALF_UP)
    }

    /**
     * 計算 XIRR 小數報酬率（例如 12.34% -> 0.123400，保留 6 位小數）。
     */
    fun calculateXirrRate(
        cashFlows: List<DatedCashFlow>,
        initialGuess: BigDecimal = DEFAULT_GUESS,
    ): BigDecimal {
        // 只有投入、沒有任何回收（期末淨值 ≤ 0 時期末現金流被濾除）＝全損，報酬率為 −100%
        if (isTotalLoss(cashFlows)) return TOTAL_LOSS_RATE
        val normalized = normalizeCashFlows(cashFlows) ?: return BigDecimal.ZERO
        val newtonResult = solveByNewtonRaphson(normalized, initialGuess)
        val solved = newtonResult ?: solveByBisection(normalized) ?: return BigDecimal.ZERO
        return solved.setScale(6, RoundingMode.HALF_UP)
    }

    internal data class NormalizedCashFlow(
        val yearFraction: BigDecimal,
        val amount: BigDecimal,
    )

    /**
     * 依日期合併後仍有投入（負值），但完全沒有回收或期末價值（正值）。
     * 同日投入與期末價值相抵為 0 的情況（例如剛建立的帳戶）不視為全損。
     */
    internal fun isTotalLoss(cashFlows: List<DatedCashFlow>): Boolean {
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
        for (i in 0 until MAX_NEWTON_ITERATIONS) {
            val (npv, derivative) = evaluateNpvAndDerivative(flows, r) ?: return null
            if (npv.abs() <= NPV_TOLERANCE) return r
            if (derivative.abs() <= DERIVATIVE_EPSILON) return null

            val nextR = r.subtract(npv.divide(derivative, MC), MC)
            if (nextR <= MIN_RATE || nextR > MAX_RATE) return null

            if (nextR.subtract(r, MC).abs() <= STEP_TOLERANCE) {
                val (checkNpv, _) = evaluateNpvAndDerivative(flows, nextR) ?: return null
                return if (checkNpv.abs() <= BigDecimal("1e-4")) nextR else null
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

        val two = BigDecimal("2")
        for (i in 0 until MAX_BISECTION_ITERATIONS) {
            val mid = low.add(high, MC).divide(two, MC)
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
        return low.add(high, MC).divide(two, MC)
    }

    private fun evaluateNpv(
        flows: List<NormalizedCashFlow>,
        rate: BigDecimal,
    ): BigDecimal? {
        val base = BigDecimal.ONE.add(rate, MC)
        if (base.signum() <= 0) return null
        var sum = BigDecimal.ZERO
        for (flow in flows) {
            if (flow.yearFraction.signum() == 0) {
                sum = sum.add(flow.amount, MC)
            } else {
                val discount = BigDecimalMath.powOrNull(base, flow.yearFraction.negate()) ?: return null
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
        var npv = BigDecimal.ZERO
        var derivative = BigDecimal.ZERO

        for (flow in flows) {
            if (flow.yearFraction.signum() == 0) {
                npv = npv.add(flow.amount, MC)
            } else {
                val discount = BigDecimalMath.powOrNull(base, flow.yearFraction.negate()) ?: return null
                val pv = flow.amount.multiply(discount, MC)
                npv = npv.add(pv, MC)

                val dTerm = pv.multiply(flow.yearFraction.negate(), MC)
                    .divide(base, MC)
                derivative = derivative.add(dTerm, MC)
            }
        }
        return npv to derivative
    }

    private fun BigDecimal.coerceInRange(): BigDecimal = when {
        this <= MIN_RATE -> BigDecimal("-0.95")
        this > MAX_RATE -> MAX_RATE
        else -> this
    }
}
