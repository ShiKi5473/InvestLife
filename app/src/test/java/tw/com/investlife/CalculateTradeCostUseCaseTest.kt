package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import java.math.BigDecimal

class CalculateTradeCostUseCaseTest {

    private val useCase = CalculateTradeCostUseCase()

    @Test
    fun feeRoundingModes_floorHalfUpCeiling_behaveCorrectly() {
        // 成交金額 = 1000 * 105 = 105,000
        // 原始手續費 = 105,000 * 0.001425 * 0.28 = 41.895
        val floorResult = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("105"),
            tradeType = TradeType.BUY_CASH,
            feeDiscount = BigDecimal("0.28"),
            feeRoundingMode = FeeRoundingMode.FLOOR,
            stockSymbol = "2330",
        )
        val halfUpResult = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("105"),
            tradeType = TradeType.BUY_CASH,
            feeDiscount = BigDecimal("0.28"),
            feeRoundingMode = FeeRoundingMode.HALF_UP,
            stockSymbol = "2330",
        )
        val ceilingResult = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("105"),
            tradeType = TradeType.BUY_CASH,
            feeDiscount = BigDecimal("0.28"),
            feeRoundingMode = FeeRoundingMode.CEILING,
            stockSymbol = "2330",
        )

        assertEquals(BigDecimal("41"), floorResult.fee)
        assertEquals(BigDecimal("42"), halfUpResult.fee)
        assertEquals(BigDecimal("42"), ceilingResult.fee)
        assertEquals(BigDecimal.ZERO, floorResult.tax)
        assertEquals(BigDecimal("105041"), floorResult.netAmount)
        assertEquals(BigDecimal("-105041"), floorResult.signedCashFlow)
    }

    @Test
    fun minimumFee_appliesRegularVsOddLotThreshold() {
        // 整股 1000 股 * 10 元 = 10,000 -> 10,000 * 0.001425 * 0.28 = 3.99 -> 套用整股低消 20 元
        val regularLow = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("10"),
            tradeType = TradeType.BUY_CASH,
            feeDiscount = BigDecimal("0.28"),
            minFeeRegular = BigDecimal("20"),
            minFeeOddLot = BigDecimal("1"),
            stockSymbol = "2884",
        )
        assertEquals(BigDecimal("20"), regularLow.fee)

        // 零股 100 股 * 10 元 = 1,000 -> 1,000 * 0.001425 * 0.28 = 0.399 -> 套用零股低消 1 元
        val oddLotLow = useCase(
            shares = BigDecimal("100"),
            price = BigDecimal("10"),
            tradeType = TradeType.BUY_CASH,
            feeDiscount = BigDecimal("0.28"),
            minFeeRegular = BigDecimal("20"),
            minFeeOddLot = BigDecimal("1"),
            stockSymbol = "2884",
        )
        assertEquals(BigDecimal("1"), oddLotLow.fee)
    }

    @Test
    fun securitiesTax_appliesNormalEtfAndDayTradeRates() {
        // 成交金額 = 100,000
        val regularSell = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("100"),
            tradeType = TradeType.SELL_CASH,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = "2330",
        )
        // 100,000 * 0.003 = 300; fee = floor(100,000 * 0.001425 * 0.28) = floor(39.9) = 39
        assertEquals(BigDecimal("39"), regularSell.fee)
        assertEquals(BigDecimal("300"), regularSell.tax)
        assertEquals(BigDecimal("99661"), regularSell.netAmount)

        val etfSell = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("100"),
            tradeType = TradeType.SELL_CASH,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = "0050",
        )
        // 100,000 * 0.001 = 100
        assertEquals(BigDecimal("100"), etfSell.tax)

        val dayTradeSell = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("100"),
            tradeType = TradeType.DAY_TRADE_SELL_FIRST,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = "2330",
        )
        // 100,000 * 0.0015 = 150
        assertEquals(BigDecimal("150"), dayTradeSell.tax)
    }
}
