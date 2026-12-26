package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateTodayPnlUseCase
import tw.com.investlife.domain.usecase.SymbolTodayPnl
import java.math.BigDecimal
import java.time.LocalDate

class HomeTodayPnlTest {

    private val today = LocalDate.of(2026, 12, 24)
    private val yesterday = today.minusDays(1)
    private val useCase = CalculateTodayPnlUseCase(ApplyStockSplitUseCase())

    private fun tx(id: Long, type: TradeType, shares: String, price: String, date: LocalDate, symbol: String = "2330") =
        Transaction(
            id = id,
            accountId = 1L,
            stockSymbol = symbol,
            stockName = symbol,
            tradeType = type,
            shares = BigDecimal(shares),
            price = BigDecimal(price),
            fee = BigDecimal.ZERO,
            tax = BigDecimal.ZERO,
            netAmount = BigDecimal(shares).multiply(BigDecimal(price)),
            date = date,
        )

    private fun lot(openingTx: Transaction, remaining: String) = InventoryLot(
        id = openingTx.id,
        accountId = 1L,
        stockSymbol = openingTx.stockSymbol,
        buyTxId = openingTx.id,
        originalShares = openingTx.shares,
        remainingShares = BigDecimal(remaining),
        unitCost = openingTx.price,
        buyDate = openingTx.date,
    )

    /** 昨收 100、現價 110 */
    private fun quote(symbol: String = "2330", date: LocalDate? = today) = StockQuote(
        symbol = symbol,
        name = symbol,
        market = "TSE",
        lastPrice = BigDecimal("110"),
        previousClose = BigDecimal("100"),
        changeAmount = BigDecimal("10"),
        changePercent = BigDecimal("10"),
        quoteDate = date,
    )

    private fun calculate(
        lots: List<InventoryLot>,
        txs: List<Transaction>,
        quote: StockQuote = quote(),
        asOfDate: LocalDate = today,
    ): SymbolTodayPnl = useCase(
        openLots = lots,
        transactions = txs,
        splits = emptyList(),
        quotes = mapOf(quote.symbol to quote),
        asOfDate = asOfDate,
    ).getValue(quote.symbol)

    private fun assertAmount(expected: String, actual: BigDecimal) =
        assertEquals("expected $expected but was $actual", 0, BigDecimal(expected).compareTo(actual))

    @Test
    fun heldLongAndShort_useChangeFromPreviousClose() {
        val longTx = tx(1L, TradeType.BUY_CASH, "1000", "90", yesterday)
        val shortTx = tx(2L, TradeType.SELL_SHORT, "1500", "120", yesterday, symbol = "2454")
        val result = useCase(
            openLots = listOf(lot(longTx, "1000"), lot(shortTx, "1500")),
            transactions = listOf(longTx, shortTx),
            splits = emptyList(),
            quotes = mapOf("2330" to quote(), "2454" to quote("2454")),
            asOfDate = today,
        )
        assertAmount("10000", result.getValue("2330").heldLong)
        assertAmount("-15000", result.getValue("2454").heldShort)
        assertAmount("-5000", result.values.fold(BigDecimal.ZERO) { acc, item -> acc.add(item.total) })
    }

    @Test
    fun boughtToday_startsFromTradePrice() {
        val buy = tx(1L, TradeType.BUY_CASH, "1000", "109", today)
        val result = calculate(listOf(lot(buy, "1000")), listOf(buy))
        assertAmount("1000", result.heldLong)
        assertAmount("1000", result.total)
        assertAmount("0", result.closed)
    }

    @Test
    fun boughtOnLastTradingDay_viewedOnWeekend_keepsSameResult() {
        val friday = LocalDate.of(2026, 12, 18)
        val buy = tx(1L, TradeType.BUY_CASH, "1000", "109", friday)
        val result = calculate(
            lots = listOf(lot(buy, "1000")),
            txs = listOf(buy),
            quote = quote(date = friday),
            asOfDate = friday.plusDays(1),
        )
        assertAmount("1000", result.total)
    }

    @Test
    fun quoteWithoutDate_fallsBackToValuationDate() {
        val buy = tx(1L, TradeType.BUY_CASH, "1000", "109", today)
        assertAmount("1000", calculate(listOf(lot(buy, "1000")), listOf(buy), quote(date = null)).total)
    }

    @Test
    fun soldToday_countsGainFromPreviousCloseAndKeepsPercentBase() {
        val buy = tx(1L, TradeType.BUY_CASH, "1000", "90", yesterday)
        val sell = tx(2L, TradeType.SELL_CASH, "500", "108", today)
        val result = calculate(listOf(lot(buy, "500")), listOf(buy, sell))
        assertAmount("5000", result.heldLong)
        assertAmount("4000", result.closed)
        assertAmount("100000", result.base)
    }

    @Test
    fun dayTradeFullyClosed_countsRoundTripProfit() {
        val buy = tx(1L, TradeType.DAY_TRADE_BUY_FIRST, "1000", "109", today)
        val sell = tx(2L, TradeType.SELL_CASH, "1000", "112", today)
        val result = calculate(emptyList(), listOf(buy, sell))
        assertAmount("3000", result.total)
        assertAmount("3000", result.closed)
        assertAmount("109000", result.base)
    }

    @Test
    fun dayTradeSellFirst_countsOpeningAmountAsBase() {
        val sell = tx(1L, TradeType.DAY_TRADE_SELL_FIRST, "1000", "112", today)
        val buyBack = tx(2L, TradeType.DAY_TRADE_BUY_FIRST, "1000", "109", today).copy(realizedPnl = BigDecimal("3000"))
        val result = calculate(emptyList(), listOf(sell, buyBack))
        assertAmount("3000", result.total)
        assertAmount("112000", result.base)
    }

    @Test
    fun boughtTodayWhileItsQuoteIsStillYesterday_hasNoPnlUntilPriced() {
        // 2454 昨日收盤 110，今天以 119 買進 1000 股、以 121 賣出其中 400 股，今天的現價還不知道
        val buy = tx(1L, TradeType.BUY_CASH, "1000", "119", today, symbol = "2454")
        val sell = tx(2L, TradeType.SELL_CASH, "400", "121", today, symbol = "2454")
        val result = useCase(
            openLots = listOf(lot(buy, "600")),
            transactions = listOf(buy, sell),
            splits = emptyList(),
            quotes = mapOf("2330" to quote(), "2454" to quote("2454", date = yesterday)),
            asOfDate = today,
        ).getValue("2454")
        assertAmount("0", result.heldLong)
        assertAmount("800", result.closed)
        assertAmount("800", result.total)
    }

    @Test
    fun shortOpenedToday_andShortCoveredToday() {
        val open = tx(1L, TradeType.SELL_SHORT, "1000", "109", today)
        val opened = calculate(listOf(lot(open, "1000")), listOf(open))
        assertAmount("-1000", opened.heldShort)
        assertAmount("109000", opened.base)

        val oldShort = tx(2L, TradeType.SELL_SHORT, "1000", "120", yesterday)
        val cover = tx(3L, TradeType.BUY_SHORT, "1000", "104", today)
        val covered = calculate(emptyList(), listOf(oldShort, cover))
        assertAmount("-4000", covered.total)
        // 昨日為空單，淨市值為負，回補不算新投入的資金
        assertAmount("-100000", covered.base)
    }

    @Test
    fun tradesAfterQuoteDate_doNotAffectThatDay() {
        val old = tx(1L, TradeType.BUY_CASH, "1000", "90", yesterday.minusDays(1))
        val buyToday = tx(2L, TradeType.BUY_CASH, "2000", "111", today)
        val result = calculate(
            lots = listOf(lot(old, "1000"), lot(buyToday, "2000")),
            txs = listOf(old, buyToday),
            quote = quote(date = yesterday),
        )
        assertAmount("10000", result.total)
        assertAmount("0", result.closed)
        assertAmount("100000", result.base)
    }

    @Test
    fun soldOutYesterday_isNotCountedAgainOnceMarketMovesToToday() {
        val buyX = tx(1L, TradeType.BUY_CASH, "1000", "90", yesterday.minusDays(1), symbol = "2454")
        val sellX = tx(2L, TradeType.SELL_CASH, "1000", "108", yesterday, symbol = "2454")
        val buyY = tx(3L, TradeType.BUY_CASH, "1000", "90", yesterday.minusDays(1))
        val result = useCase(
            openLots = listOf(lot(buyY, "1000")),
            transactions = listOf(buyX, sellX, buyY),
            splits = emptyList(),
            quotes = mapOf("2330" to quote(), "2454" to quote("2454", date = yesterday)),
            asOfDate = today,
        )
        assertAmount("0", result.getValue("2454").total)
        assertAmount("0", result.getValue("2454").base)
        assertAmount("10000", result.values.fold(BigDecimal.ZERO) { acc, item -> acc.add(item.total) })
    }

    @Test
    fun soldTodayWhileItsQuoteIsStillYesterday_startsFromYesterdayClose() {
        // 2454 的報價仍是昨天：昨收 100、昨日收盤 110，今天以 118 賣光
        val buyX = tx(1L, TradeType.BUY_CASH, "1000", "90", yesterday.minusDays(1), symbol = "2454")
        val sellX = tx(2L, TradeType.SELL_CASH, "1000", "118", today, symbol = "2454")
        val result = useCase(
            openLots = emptyList(),
            transactions = listOf(buyX, sellX),
            splits = emptyList(),
            quotes = mapOf("2330" to quote(), "2454" to quote("2454", date = yesterday)),
            asOfDate = today,
        ).getValue("2454")
        assertAmount("8000", result.total)
        assertAmount("110000", result.base)
    }

    @Test
    fun longAndShortTogether_baseFollowsOpenOrCloseOfEachTrade() {
        val short = tx(1L, TradeType.SELL_SHORT, "1000", "120", yesterday)
        val buyLong = tx(2L, TradeType.BUY_CASH, "3000", "105", today)
        val opened = calculate(listOf(lot(short, "1000"), lot(buyLong, "3000")), listOf(short, buyLong))
        assertAmount("5000", opened.total)
        assertAmount("215000", opened.base)

        val oldLong = tx(3L, TradeType.BUY_CASH, "2000", "90", yesterday)
        val cover = tx(4L, TradeType.BUY_SHORT, "1000", "104", today)
        val covered = calculate(listOf(lot(oldLong, "2000")), listOf(short, oldLong, cover))
        assertAmount("16000", covered.total)
        assertAmount("100000", covered.base)
    }

    @Test
    fun splitEffectiveToday_usesConsistentShareAndPriceBasis() {
        val buy = tx(1L, TradeType.BUY_CASH, "1000", "90", yesterday.minusDays(1))
        val split = StockSplit(
            stockSymbol = "2330",
            effectiveDate = today,
            numerator = BigDecimal("4"),
            denominator = BigDecimal.ONE,
        )
        fun pnl(lots: List<InventoryLot>, txs: List<Transaction>, quotes: Map<String, StockQuote>) = useCase(
            openLots = lots,
            transactions = txs,
            splits = listOf(split),
            quotes = quotes,
            asOfDate = today,
        ).getValue("2330")

        // 整個市場仍停在昨天：以分割前 1000 股計，今天賣出的 2000 股（分割後）等於分割前 500 股
        val sell = tx(2L, TradeType.SELL_CASH, "2000", "28", today)
        val beforeOpen = pnl(listOf(lot(buy, "500")), listOf(buy, sell), mapOf("2330" to quote(date = yesterday)))
        assertAmount("10000", beforeOpen.total)
        assertAmount("100000", beforeOpen.base)

        // 其他標的已更新到今天：昨收 110 換算為分割後 27.5，賣出 2000 股賺 1000
        val afterOpen = pnl(
            listOf(lot(buy, "500")),
            listOf(buy, sell),
            mapOf("2330" to quote(date = yesterday), "2454" to quote("2454")),
        )
        assertAmount("1000", afterOpen.total)
        assertAmount("110000", afterOpen.base)
    }

    @Test
    fun stockDividendReceivedToday_isTreatedAsHeldAllDay() {
        val dividend = tx(1L, TradeType.STOCK_DIVIDEND, "100", "0", today)
        val result = calculate(listOf(lot(dividend, "100")), listOf(dividend))
        assertAmount("1000", result.heldLong)
        assertAmount("1000", result.total)
    }

    @Test
    fun manualQuoteWithoutQuoteDate_countsOnlyOnEntryDay() {
        val buy = tx(1L, TradeType.BUY_CASH, "1000", "100", yesterday)
        val day1Millis = yesterday.atTime(10, 0)
            .atZone(tw.com.investlife.domain.usecase.RecurringScheduleProcessor.TAIPEI_ZONE)
            .toInstant()
            .toEpochMilli()
        val manualQuote = quote(date = null).copy(updatedAtEpochMillis = day1Millis)
        val freshMarketQuote = quote(symbol = "2454", date = today)

        // 輸入當天（yesterday）無較新市場報價 → 計入今日損益
        val onEntryDay = useCase(
            openLots = listOf(lot(buy, "1000")),
            transactions = listOf(buy),
            splits = emptyList(),
            quotes = mapOf("2330" to manualQuote),
            asOfDate = yesterday,
        ).getValue("2330")
        assertAmount("10000", onEntryDay.heldLong)

        // 隔天（today）市場行情日期已前進 → 手動報價視為過期，不再重複計入漲跌
        val nextDay = useCase(
            openLots = listOf(lot(buy, "1000")),
            transactions = listOf(buy),
            splits = emptyList(),
            quotes = mapOf("2330" to manualQuote, "2454" to freshMarketQuote),
            asOfDate = today,
        ).getValue("2330")
        assertAmount("0", nextDay.heldLong)
        assertAmount("0", nextDay.total)
    }
}
