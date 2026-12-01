package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import java.math.BigDecimal

class CalculateDividendNhiUseCaseTest {

    private val calculate = CalculateDividendNhiUseCase()

    @Test
    fun stockShares_fractionBelowWholeShare_isNotRoundedUp() {
        // 9,999.95 股 × 每股配 1 元面額 / 10 = 999.995 股 → 顯示 999.99，整股 999
        val result = calculate(
            heldShares = BigDecimal("9999.95"),
            cashPerShare = BigDecimal.ZERO,
            stockPerShare = BigDecimal("1"),
        )
        assertEquals(0, BigDecimal("999.99").compareTo(result.stockSharesReceived))
    }

    @Test
    fun nhi_triggersAtTwentyThousand_withRate211() {
        val below = calculate(heldShares = BigDecimal("19999"), cashPerShare = BigDecimal("1"), stockPerShare = BigDecimal.ZERO)
        assertFalse(below.isNhiTriggered)
        assertEquals(0, BigDecimal.ZERO.compareTo(below.suggestedNhiFee))

        val at = calculate(heldShares = BigDecimal("20000"), cashPerShare = BigDecimal("1"), stockPerShare = BigDecimal.ZERO)
        assertTrue(at.isNhiTriggered)
        assertEquals(0, BigDecimal("422").compareTo(at.suggestedNhiFee))
        assertEquals(0, BigDecimal("19578").compareTo(at.netCash))
    }

    @Test
    fun nhi_premiumBaseIsCappedAtTenMillionPerPayment() {
        // 股利 1,200 萬元 → 計費基礎上限 1,000 萬 × 2.11% = 211,000
        val result = calculate(
            heldShares = BigDecimal("12000000"),
            cashPerShare = BigDecimal("1"),
            stockPerShare = BigDecimal.ZERO,
        )
        assertEquals(0, BigDecimal("211000").compareTo(result.suggestedNhiFee))
    }
}
