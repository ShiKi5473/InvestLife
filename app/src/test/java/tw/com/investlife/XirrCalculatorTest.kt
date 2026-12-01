package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.math.BigDecimalMath
import tw.com.investlife.domain.math.DatedCashFlow
import tw.com.investlife.domain.math.XirrCalculator
import java.math.BigDecimal
import java.time.LocalDate

class XirrCalculatorTest {

    @Test
    fun pureBigDecimalMath_lnAndExpAreAccurate() {
        val x = BigDecimal("1.25")
        val lnX = BigDecimalMath.ln(x)
        val roundTrip = BigDecimalMath.exp(lnX)
        assertTrue(roundTrip.subtract(x).abs() < BigDecimal("1e-18"))
    }

    @Test
    fun xirr_oneYearExactTenPercentReturn_convergesViaNewton() {
        val flows = listOf(
            DatedCashFlow(LocalDate.of(2025, 1, 1), BigDecimal("-100000")),
            DatedCashFlow(LocalDate.of(2026, 1, 1), BigDecimal("110000")),
        )
        val xirrPercent = XirrCalculator.calculateXirrPercent(flows)
        assertEquals(BigDecimal("10.00"), xirrPercent)
    }

    @Test
    fun xirr_multiCashFlows_producesAccurateRate() {
        // 期初 -100,000，半年後再投入 -100,000，滿一年總回收 230,000
        val flows = listOf(
            DatedCashFlow(LocalDate.of(2025, 1, 1), BigDecimal("-100000")),
            DatedCashFlow(LocalDate.of(2025, 7, 2), BigDecimal("-100000")),
            DatedCashFlow(LocalDate.of(2026, 1, 1), BigDecimal("230000")),
        )
        val xirrPercent = XirrCalculator.calculateXirrPercent(flows)
        // 聯立方程式 2.3*x^2 - x - 1 = 0 => (1+r)^(-0.5) ≈ 0.91168 => XIRR ≈ 20.31%
        assertTrue(
            "預期約 20.31%，實際為 $xirrPercent",
            xirrPercent >= BigDecimal("20.25") && xirrPercent <= BigDecimal("20.40"),
        )
    }

    @Test
    fun xirr_newtonFailureFallsBackToBisectionCleanly() {
        // 極端負猜測值或使牛頓法溢位/發散的現金流：直接驗證二分法與退回機制
        val flows = listOf(
            DatedCashFlow(LocalDate.of(2025, 1, 1), BigDecimal("-100000")),
            DatedCashFlow(LocalDate.of(2025, 7, 2), BigDecimal("120000")),
            DatedCashFlow(LocalDate.of(2026, 1, 1), BigDecimal("10000")),
        )
        val normalized = XirrCalculator.normalizeCashFlows(flows)!!

        // 給予極端初始猜測 r = 999 使牛頓法跨出合理邊界並回傳 null
        val newtonBadGuess = XirrCalculator.solveByNewtonRaphson(normalized, BigDecimal("999"))
        assertNull(newtonBadGuess)

        // 二分法必須仍能準確收斂
        val bisectionRate = XirrCalculator.solveByBisection(normalized)
        assertNotNull(bisectionRate)

        // 整體 API 自動退回二分法並回傳正確百分比
        val percentFromFallback = XirrCalculator.calculateXirrPercent(flows, initialGuess = BigDecimal("999"))
        val percentStandard = XirrCalculator.calculateXirrPercent(flows)
        assertEquals(percentStandard, percentFromFallback)
    }

    @Test
    fun xirr_onlyInvestmentsWithNoReturn_isTotalLoss() {
        // 只有投入、沒有任何回收或期末價值（淨值歸零時期末現金流為 0 被濾除）
        val flows = listOf(
            DatedCashFlow(LocalDate.of(2025, 1, 1), BigDecimal("-100000")),
            DatedCashFlow(LocalDate.of(2026, 1, 1), BigDecimal("-50000")),
            DatedCashFlow(LocalDate.of(2026, 6, 1), BigDecimal.ZERO),
        )
        assertEquals(BigDecimal("-100.00"), XirrCalculator.calculateXirrPercent(flows))
    }

    @Test
    fun xirr_onlyWithdrawals_returnsZero() {
        val flows = listOf(
            DatedCashFlow(LocalDate.of(2025, 1, 1), BigDecimal("100000")),
            DatedCashFlow(LocalDate.of(2026, 1, 1), BigDecimal("50000")),
        )
        assertEquals(BigDecimal("0.00"), XirrCalculator.calculateXirrPercent(flows))
    }

    @Test
    fun xirr_sameDayInvestmentAndValueCancelOut_isNotTotalLoss() {
        val flows = listOf(
            DatedCashFlow(LocalDate.of(2026, 12, 1), BigDecimal("-100000")),
            DatedCashFlow(LocalDate.of(2026, 12, 1), BigDecimal("100000")),
        )
        assertEquals(BigDecimal("0.00"), XirrCalculator.calculateXirrPercent(flows))
    }

    @Test
    fun xirr_eightYearHeavyLoss_doesNotOverflowAndReturnsNegativeRate() {
        // 超過 7.6 年的大幅虧損現金流：確保二分法與牛頓法都不會因 exp(x) > 70 拋出例外
        val flows = listOf(
            DatedCashFlow(LocalDate.of(2017, 1, 1), BigDecimal("-1000000")),
            DatedCashFlow(LocalDate.of(2025, 6, 1), BigDecimal("500")),
        )
        val xirrPercent = XirrCalculator.calculateXirrPercent(flows)
        assertTrue("長期大幅虧損應回傳負年化報酬率，實際為 $xirrPercent", xirrPercent < BigDecimal.ZERO)
    }
}
