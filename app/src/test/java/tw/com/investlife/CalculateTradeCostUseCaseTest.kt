package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.TaiwanTickSize
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import java.math.BigDecimal
import java.time.LocalDate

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

    @Test
    fun dayTradeTax_appliesMatchedCashDayTradeRules() {
        // 1. 同日現股當沖（1,000 股全部沖同日現股）：0.15% = 150
        val sameDay = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("100"),
            tradeType = TradeType.SELL_CASH,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = "2330",
            dayTradeEligibleShares = BigDecimal("1000"),
        )
        assertEquals(BigDecimal("150"), sameDay.tax)

        // 2. 跨日沖銷（0 股同日現股）：0.3% = 300
        val crossDay = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("100"),
            tradeType = TradeType.DAY_TRADE_SELL_FIRST,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = "2330",
            dayTradeEligibleShares = BigDecimal.ZERO,
        )
        assertEquals(BigDecimal("300"), crossDay.tax)

        // 3. 混合沖銷（500 股當沖 + 500 股跨日）：floor(50,000 * 0.0015) + floor(50,000 * 0.003) = 75 + 150 = 225
        val mixed = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("100"),
            tradeType = TradeType.SELL_CASH,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = "2330",
            dayTradeEligibleShares = BigDecimal("500"),
        )
        assertEquals(BigDecimal("225"), mixed.tax)

        // 4. 資券當沖：固定 0.3% = 300
        val marginShortDayTrade = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("100"),
            tradeType = TradeType.DAY_TRADE_SHORT_SELL,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = "2330",
        )
        assertEquals(BigDecimal("300"), marginShortDayTrade.tax)
    }

    @Test
    fun bondEtfTax_exemptUntilPolicyDeadlineAndTaxedAfter() {
        // 停徵期限內（2027-12-31）：00679B 證交稅為 0
        val exemptTrade = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("100"),
            tradeType = TradeType.SELL_CASH,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = "00679B",
            tradeDate = LocalDate.of(2027, 12, 31),
        )
        assertEquals(BigDecimal.ZERO, exemptTrade.tax)

        // 期限屆滿後（2028-01-02）：恢復課徵 0.1% ETF 證交稅 = 100
        val taxedAfter = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal("100"),
            tradeType = TradeType.SELL_CASH,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = "00679B",
            tradeDate = LocalDate.of(2028, 1, 2),
        )
        assertEquals(BigDecimal("100"), taxedAfter.tax)
    }

    @Test
    fun taiwanTickSize_transitionsAtEveryStockAndEtfBracket() {
        assertEquals(0, BigDecimal("10.00").compareTo(TaiwanTickSize.nextTickPrice(BigDecimal("9.99"), isEtf = false)))
        assertEquals(0, BigDecimal("10.05").compareTo(TaiwanTickSize.nextTickPrice(BigDecimal("10.00"), isEtf = false)))
        assertEquals(0, BigDecimal("50.00").compareTo(TaiwanTickSize.nextTickPrice(BigDecimal("49.95"), isEtf = false)))
        assertEquals(0, BigDecimal("50.1").compareTo(TaiwanTickSize.nextTickPrice(BigDecimal("50.00"), isEtf = false)))
        assertEquals(0, BigDecimal("50.05").compareTo(TaiwanTickSize.nextTickPrice(BigDecimal("50.00"), isEtf = true)))
        assertEquals(0, BigDecimal("100.5").compareTo(TaiwanTickSize.nextTickPrice(BigDecimal("100.0"), isEtf = false)))
        assertEquals(0, BigDecimal("501").compareTo(TaiwanTickSize.nextTickPrice(BigDecimal("500"), isEtf = false)))
        assertEquals(0, BigDecimal("1005").compareTo(TaiwanTickSize.nextTickPrice(BigDecimal("1000"), isEtf = false)))
    }

    @Test
    fun taiwanTickSize_calculateBreakevenPrice_findsMinimalProfitableTick() {
        val shares = BigDecimal("1000")
        val buyPrice = BigDecimal("100")
        val buyCost = useCase(
            shares = shares,
            price = buyPrice,
            tradeType = TradeType.BUY_CASH,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = "2330",
        )
        val breakeven = TaiwanTickSize.calculateBreakevenPrice(
            buyPrice = buyPrice,
            isEtf = false,
        ) { sellPrice ->
            useCase(
                shares = shares,
                price = sellPrice,
                tradeType = TradeType.SELL_CASH,
                feeDiscount = BigDecimal("0.28"),
                stockSymbol = "2330",
            ).netAmount.subtract(buyCost.netAmount)
        }
        assertNotNull(breakeven)
        // 100 元級距一跳為 0.5 元：100.5 成交金額 100,500，扣手續費 40 與稅 301 後淨額 100,159 > 買進 100,039
        assertEquals(0, BigDecimal("100.5").compareTo(breakeven))
        val prevTickPnl = useCase(
            shares = shares,
            price = buyPrice,
            tradeType = TradeType.SELL_CASH,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = "2330",
        ).netAmount.subtract(buyCost.netAmount)
        assertTrue(prevTickPnl.signum() < 0)
    }
}
