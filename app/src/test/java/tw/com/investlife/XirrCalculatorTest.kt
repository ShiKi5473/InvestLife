package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val xirrPercent = XirrCalculator.calculateXirrPercent(flows)!!
        // 聯立方程式 2.3*x^2 - x - 1 = 0 => (1+r)^(-0.5) ≈ 0.91168 => XIRR ≈ 20.31%
        assertTrue(
            "預期約 20.31%，實際為 $xirrPercent",
            xirrPercent >= BigDecimal("20.25") && xirrPercent <= BigDecimal("20.40"),
        )
    }

    @Test
    fun xirr_newtonStepOutOfRange_isShortenedAndMatchesBisection() {
        val flows = listOf(
            DatedCashFlow(LocalDate.of(2025, 1, 1), BigDecimal("-100000")),
            DatedCashFlow(LocalDate.of(2025, 7, 2), BigDecimal("120000")),
            DatedCashFlow(LocalDate.of(2026, 1, 1), BigDecimal("10000")),
        )
        val normalized = XirrCalculator.normalizeCashFlows(flows)!!

        // 從 r = 999 出發時第一步會跨過 −100%，縮短步長後仍要收斂到同一個解
        val newtonRate = XirrCalculator.solveByNewtonRaphson(normalized, BigDecimal("999"))
        val bisectionRate = XirrCalculator.solveByBisection(normalized)
        assertNotNull(newtonRate)
        assertNotNull(bisectionRate)
        assertTrue((newtonRate!! - bisectionRate!!).abs() < BigDecimal("0.000001"))
        assertEquals(
            XirrCalculator.calculateXirrPercent(flows),
            XirrCalculator.calculateXirrPercent(flows, initialGuess = BigDecimal("999")),
        )
    }

    @Test
    fun xirr_losingMonthlyDeposits_convergesByNewtonAndMatchesBisection() {
        val start = LocalDate.of(2022, 1, 1)
        val deposits = (0L until 48L).map { DatedCashFlow(start.plusMonths(it), BigDecimal("-10000")) }
        for (closingValue in listOf("440000", "360000", "240000", "20000")) {
            val flows = deposits + DatedCashFlow(start.plusMonths(48), BigDecimal(closingValue))
            val normalized = XirrCalculator.normalizeCashFlows(flows)!!
            val newtonRate = XirrCalculator.solveByNewtonRaphson(normalized)
            val bisectionRate = XirrCalculator.solveByBisection(normalized)!!
            assertNotNull("期末 $closingValue 應由牛頓法求解", newtonRate)
            assertTrue(newtonRate!!.signum() < 0)
            assertTrue((newtonRate - bisectionRate).abs() < BigDecimal("0.000001"))
        }
    }

    @Test
    fun xirr_periodUnder30Days_isNullInsteadOfZeroOrInflated() {
        val today = LocalDate.of(2026, 12, 26)
        // (期末淨值, 天數)：投入 100,000 後短期漲跌，年化會變成 0、−100% 或上萬 %
        val shortCases = listOf("99900" to 0L, "95000" to 1L, "103000" to 1L, "110000" to 6L, "90000" to 5L, "50000" to 26L, "101000" to 29L)
        for ((closingValue, days) in shortCases) {
            val flows = listOf(
                DatedCashFlow(today.minusDays(days), BigDecimal("-100000")),
                DatedCashFlow(today, BigDecimal(closingValue)),
            )
            assertNull("$days 天、期末 $closingValue", XirrCalculator.calculateXirrPercent(flows))
            assertTrue(XirrCalculator.isPeriodTooShort(flows))
        }

        val thirtyDays = listOf(
            DatedCashFlow(today.minusDays(30), BigDecimal("-100000")),
            DatedCashFlow(today, BigDecimal("101000")),
        )
        assertFalse(XirrCalculator.isPeriodTooShort(thirtyDays))
        // 1.01^(365/30) − 1
        assertEquals(BigDecimal("12.87"), XirrCalculator.calculateXirrPercent(thirtyDays))
    }

    @Test
    fun xirr_largeRecentDeposit_isTooShortInsteadOfExtremeRate() {
        val today = LocalDate.of(2026, 12, 26)
        // (早期投入, 幾天前, 大額投入, 幾天前, 期末淨值)：只看第一筆會得到 −94% 或 +822%
        val cases = listOf(
            listOf("-1000", "60", "-300000", "0", "298500"),
            listOf("-1000", "32", "-300000", "1", "298500"),
            listOf("-10000", "40", "-1000000", "2", "1025000"),
        )
        for ((early, earlyDays, large, largeDays, closing) in cases) {
            val flows = listOf(
                DatedCashFlow(today.minusDays(earlyDays.toLong()), BigDecimal(early)),
                DatedCashFlow(today.minusDays(largeDays.toLong()), BigDecimal(large)),
                DatedCashFlow(today, BigDecimal(closing)),
            )
            assertNull(XirrCalculator.calculateXirrPercent(flows))
            assertTrue(XirrCalculator.isPeriodTooShort(flows))
        }

        // 長期投入的大筆資金不會因為最近小額加碼而停止計算
        val longTerm = listOf(
            DatedCashFlow(today.minusDays(365), BigDecimal("-1000000")),
            DatedCashFlow(today.minusDays(1), BigDecimal("-100000")),
            DatedCashFlow(today, BigDecimal("1200000")),
        )
        assertFalse(XirrCalculator.isPeriodTooShort(longTerm))
        assertEquals(BigDecimal("10.00"), XirrCalculator.calculateXirrPercent(longTerm))
    }

    @Test
    fun xirr_noRateSatisfiesTheFlows_isNull() {
        // 提領後又投入更多、期末仍有剩：任何報酬率都無法讓淨現值歸零
        val flows = listOf(
            DatedCashFlow(LocalDate.of(2024, 1, 1), BigDecimal("100000")),
            DatedCashFlow(LocalDate.of(2025, 1, 1), BigDecimal("-100000")),
            DatedCashFlow(LocalDate.of(2026, 1, 1), BigDecimal("100000")),
        )
        assertNull(XirrCalculator.calculateXirrPercent(flows))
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
    fun xirr_onlyWithdrawals_isNull() {
        val flows = listOf(
            DatedCashFlow(LocalDate.of(2025, 1, 1), BigDecimal("100000")),
            DatedCashFlow(LocalDate.of(2026, 1, 1), BigDecimal("50000")),
        )
        assertNull(XirrCalculator.calculateXirrPercent(flows))
    }

    @Test
    fun xirr_eightYearHeavyLoss_doesNotOverflowAndReturnsNegativeRate() {
        // 超過 7.6 年的大幅虧損現金流：確保二分法與牛頓法都不會因 exp(x) > 70 拋出例外
        val flows = listOf(
            DatedCashFlow(LocalDate.of(2017, 1, 1), BigDecimal("-1000000")),
            DatedCashFlow(LocalDate.of(2025, 6, 1), BigDecimal("500")),
        )
        val xirrPercent = XirrCalculator.calculateXirrPercent(flows)!!
        assertTrue("長期大幅虧損應回傳負年化報酬率，實際為 $xirrPercent", xirrPercent < BigDecimal.ZERO)
    }
}
