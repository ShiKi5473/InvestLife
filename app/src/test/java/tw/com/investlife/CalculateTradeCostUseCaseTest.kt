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
            tradeDate = LocalDate.of(2026, 12, 1),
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
            tradeDate = LocalDate.of(2026, 12, 1),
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
            tradeDate = LocalDate.of(2026, 12, 1),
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
            tradeDate = LocalDate.of(2026, 12, 1),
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
            tradeDate = LocalDate.of(2026, 12, 1),
        )
        assertEquals(BigDecimal("300"), marginShortDayTrade.tax)
    }

    private fun taxOnSell(
        stockSymbol: String,
        tradeDate: LocalDate,
        tradeType: TradeType = TradeType.SELL_CASH,
        dayTradeEligibleShares: BigDecimal? = null,
    ): BigDecimal = useCase(
        shares = BigDecimal("1000"),
        price = BigDecimal("100"),
        tradeType = tradeType,
        feeDiscount = BigDecimal("0.28"),
        stockSymbol = stockSymbol,
        tradeDate = tradeDate,
        dayTradeEligibleShares = dayTradeEligibleShares,
    ).tax

    @Test
    fun bondEtfTax_exemptUntilPolicyDeadlineAndTaxedAfter() {
        assertEquals(BigDecimal.ZERO, taxOnSell("00679B", LocalDate.of(2026, 12, 31)))
        // 停徵期限延長至 2036-12-31
        assertEquals(BigDecimal.ZERO, taxOnSell("00679B", LocalDate.of(2028, 1, 3)))
        assertEquals(BigDecimal.ZERO, taxOnSell("00679B", LocalDate.of(2036, 12, 31)))
        // 外幣計價的債券 ETF 同樣停徵
        assertEquals(BigDecimal.ZERO, taxOnSell("00687C", LocalDate.of(2026, 12, 31)))
        // 期限屆滿後恢復課徵 0.1% ETF 證交稅 = 100
        assertEquals(BigDecimal("100"), taxOnSell("00679B", LocalDate.of(2037, 1, 2)))
    }

    @Test
    fun activeBondEtfTax_exemptOnlyFrom2027() {
        assertEquals(BigDecimal("100"), taxOnSell("00981D", LocalDate.of(2026, 12, 31)))
        assertEquals(BigDecimal.ZERO, taxOnSell("00981D", LocalDate.of(2027, 1, 1)))
        assertEquals(BigDecimal.ZERO, taxOnSell("00981D", LocalDate.of(2036, 12, 31)))
        assertEquals(BigDecimal("100"), taxOnSell("00981D", LocalDate.of(2037, 1, 2)))
    }

    @Test
    fun bondEtfTaxExemption_excludesActiveStockAndLeveragedOrInverseEtfs() {
        val date = LocalDate.of(2027, 1, 4)
        // 主動式股票 ETF、槓桿型與反向型債券 ETF 不適用停徵
        for (symbol in listOf("00981A", "00680L", "00681R")) {
            assertEquals(symbol, BigDecimal("100"), taxOnSell(symbol, date))
        }
    }

    @Test
    fun dayTradeTax_returnsToNormalRateAfterReductionExpires() {
        val lastReducedDay = LocalDate.of(2027, 12, 31)
        val afterExpiry = LocalDate.of(2028, 1, 3)
        val allShares = BigDecimal("1000")
        // 減半稅率適用至 2027-12-31，之後恢復 0.3%
        assertEquals(BigDecimal("150"), taxOnSell("2330", lastReducedDay, TradeType.SELL_CASH, allShares))
        assertEquals(BigDecimal("300"), taxOnSell("2330", afterExpiry, TradeType.SELL_CASH, allShares))
        assertEquals(BigDecimal("300"), taxOnSell("2330", afterExpiry, TradeType.SELL_CASH, BigDecimal("333")))
        assertEquals(BigDecimal("150"), taxOnSell("2330", lastReducedDay, TradeType.DAY_TRADE_SELL_FIRST))
        assertEquals(BigDecimal("300"), taxOnSell("2330", afterExpiry, TradeType.DAY_TRADE_SELL_FIRST))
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

    @Test
    fun securitiesTax_appliesReitExemptAndEtnTdrWarrantPointOnePercent() {
        fun sellTax(symbol: String, price: String = "100"): BigDecimal = useCase(
            shares = BigDecimal("1000"),
            price = BigDecimal(price),
            tradeType = TradeType.SELL_CASH,
            feeDiscount = BigDecimal("0.28"),
            stockSymbol = symbol,
            tradeDate = LocalDate.of(2026, 12, 24),
        ).tax

        // REIT (01xxxT): 不動產證券化條例第 49 條免稅
        assertEquals(BigDecimal.ZERO, sellTax("01001T"))
        assertEquals(BigDecimal.ZERO, sellTax("01009T"))
        // ETN (02xxxx): 0.1%
        assertEquals(BigDecimal("20"), sellTax("020029", price = "20"))
        // TDR (91 開頭 4 碼或 6 碼): 0.1%
        assertEquals(BigDecimal("100"), sellTax("9105"))
        assertEquals(BigDecimal("100"), sellTax("910322"))
        // 權證 (上市 03-08 / 上櫃 70-73 六碼): 0.1%
        assertEquals(BigDecimal("100"), sellTax("030001"))
        assertEquals(BigDecimal("100"), sellTax("080123"))
        assertEquals(BigDecimal("100"), sellTax("700001"))
        assertEquals(BigDecimal("100"), sellTax("739999"))
        // 一般股票仍為 0.3%
        assertEquals(BigDecimal("300"), sellTax("2330"))
        // ETF 與債券 ETF
        assertEquals(BigDecimal("100"), sellTax("0050"))
        assertEquals(BigDecimal.ZERO, sellTax("00679B"))
    }
}
