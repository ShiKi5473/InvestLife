package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.input.StockLookupEntry
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.ocr.StatementImportParserUseCase
import java.math.BigDecimal
import java.time.LocalDate

class InputRegressionFixesTest {

    private val parser = StatementImportParserUseCase()
    private val catalog = listOf(
        StockLookupEntry("2330", "台積電", BigDecimal("1050")),
        StockLookupEntry("0056", "元大高股息", BigDecimal("38.5")),
        StockLookupEntry("2317", "鴻海", BigDecimal("205")),
        StockLookupEntry("2303", "聯電", BigDecimal("52.3")),
        StockLookupEntry("0050", "元大台灣50", BigDecimal("185")),
        StockLookupEntry("00685L", "群益臺灣加權正2", BigDecimal("8.92")),
        StockLookupEntry("00923", "群益台ESG低碳50", BigDecimal("24.35")),
        StockLookupEntry("00646", "元大S&P500", BigDecimal("64.35")),
        StockLookupEntry("2603", "長榮", BigDecimal("210")),
        StockLookupEntry("2115", "六暉-KY", BigDecimal("40")),
        StockLookupEntry("8926", "台汽電", BigDecimal("42")),
        StockLookupEntry("2027", "大成鋼", BigDecimal("35")),
        StockLookupEntry("2368", "金像電", BigDecimal("300")),
    )

    @Test
    fun ocrPng_cleanAndHomoglyphCorrupted_parsesBothTrades() = runTest {
        val clean = """
            成交明細
            2026/12/24
            台積電 2330  現股買進
            成交股數 1,000   成交價 1,050.00
            手續費 598   應付金額 1,050,598
            2026/12/23
            元大高股息 0056  現股賣出
            成交股數 2,000   成交價 38.50
        """.trimIndent()

        val homoglyph = """
            成交明細
            2026/12/24
            台積電 2330  現服買進
            成交服數 1,000   成交償 1,050.00
            手纜費 598   應付金額 1,050,598
            2026/12/23
            元大高股息 0056  現股責出
            成交服數 2,000   成交償 38.50
        """.trimIndent()

        // 模擬器上 ML Kit 對同一張圖的實際輸出
        val mlKitOutput = """
            成交明細
            2026/12/24
            台積電2330 現股實進
            成交服數1000 成交償 1,050.00
            手纜費 598 應付金額1,050,598
            2026/12/23
            元大高股息 0056 現服賣出
            成交服數2,000 成交償 38.50
        """.trimIndent()

        for ((label, sample) in listOf("clean" to clean, "homoglyph" to homoglyph, "ML Kit" to mlKitOutput)) {
            val outcome = parser.parse(
                rawOcrText = sample,
                catalog = catalog,
                referenceToday = LocalDate.of(2026, 12, 26),
            )
            assertEquals("$label should yield 2 trades", 2, outcome.candidates.size)
            val first = outcome.candidates[0].draft as LedgerDraft.TradeDraft
            val second = outcome.candidates[1].draft as LedgerDraft.TradeDraft
            assertEquals("2330", first.stockSymbol)
            assertEquals(TradeType.BUY_CASH, first.tradeType)
            assertEquals(0, BigDecimal("1000").compareTo(first.shares))
            assertEquals(0, BigDecimal("1050").compareTo(first.price))
            assertEquals(LocalDate.of(2026, 12, 24), first.date)

            assertEquals("0056", second.stockSymbol)
            assertEquals(TradeType.SELL_CASH, second.tradeType)
            assertEquals(0, BigDecimal("2000").compareTo(second.shares))
            assertEquals(0, BigDecimal("38.5").compareTo(second.price))
            assertEquals(LocalDate.of(2026, 12, 23), second.date)
        }
    }

    @Test
    fun ocr_i2_nameBeforeFourDigitAmount_andDecoratedYearHeader() = runTest {
        val sample = """
            2027年 v
            群益臺灣
            2026/12/23 加權正2 1,000 8926
            現買
            成交單價8.92 成交價金8920
        """.trimIndent()
        val outcome = parser.parse(
            rawOcrText = sample,
            catalog = catalog,
            referenceToday = LocalDate.of(2026, 12, 26),
        )
        assertEquals(1, outcome.candidates.size)
        val draft = outcome.candidates.single().draft as LedgerDraft.TradeDraft
        assertEquals("00685L", draft.stockSymbol)
        assertEquals(TradeType.BUY_CASH, draft.tradeType)
        assertEquals(0, BigDecimal("1000").compareTo(draft.shares))
        assertEquals(0, BigDecimal("8.92").compareTo(draft.price))
    }

    @Test
    fun ocr_i3_and_i5_stripsDatesTimesIndicesOrderIdsAndNameDigits() = runTest {
        val sample = """
            1 09:01:23 A0912 115.12.24 2330 台積電 現買 1,000 1,050.00
            00923 群益台ESG低碳 50 現買 1,000 24.35
            00646 元大標普500 現買 1,000 64.35
        """.trimIndent()
        val outcome = parser.parse(
            rawOcrText = sample,
            catalog = catalog,
            referenceToday = LocalDate.of(2026, 12, 26),
        )
        assertEquals(3, outcome.candidates.size)
        val r1 = outcome.candidates[0].draft as LedgerDraft.TradeDraft
        assertEquals("2330", r1.stockSymbol)
        assertEquals(0, BigDecimal("1000").compareTo(r1.shares))
        assertEquals(0, BigDecimal("1050").compareTo(r1.price))
        assertEquals(LocalDate.of(2026, 12, 24), r1.date)

        val r2 = outcome.candidates[1].draft as LedgerDraft.TradeDraft
        assertEquals("00923", r2.stockSymbol)
        assertEquals(0, BigDecimal("1000").compareTo(r2.shares))
        assertEquals(0, BigDecimal("24.35").compareTo(r2.price))

        val r3 = outcome.candidates[2].draft as LedgerDraft.TradeDraft
        assertEquals("00646", r3.stockSymbol)
        assertEquals(0, BigDecimal("1000").compareTo(r3.shares))
        assertEquals(0, BigDecimal("64.35").compareTo(r3.price))
    }

    @Test
    fun ocr_i6_separatedMarginAndSide_and_i7_futureMonthDayRollsBack() = runTest {
        val sample = """
            2026/12/30
            2603 長榮
            交易別 融資
            買賣別 買進
            成交股數 1,000 成交價 210.00
        """.trimIndent()
        val outcome = parser.parse(
            rawOcrText = sample,
            catalog = catalog,
            referenceToday = LocalDate.of(2027, 1, 4),
        )
        assertEquals(1, outcome.candidates.size)
        val draft = outcome.candidates.single().draft as LedgerDraft.TradeDraft
        assertEquals(TradeType.BUY_MARGIN, draft.tradeType)

        val shortDateSample = """
            2317 鴻海
            12/30 現股買進
            成交股數 1,000 成交價 205.00
        """.trimIndent()
        val shortDateOutcome = parser.parse(
            rawOcrText = shortDateSample,
            catalog = catalog,
            referenceToday = LocalDate.of(2027, 1, 4),
        )
        assertEquals(1, shortDateOutcome.candidates.size)
        assertEquals(LocalDate.of(2026, 12, 30), (shortDateOutcome.candidates.single().draft as LedgerDraft.TradeDraft).date)
    }

    @Test
    fun ocr_i8_dividendMissingExDate_isNotDefaultedToTodayAndNotPreselected() = runTest {
        val sample = """
            股利發放通知書
            2330 台積電
            每股現金股利 4.50
            持有股數 1,000
            發放日 2027/01/15
        """.trimIndent()
        val outcome = parser.parse(
            rawOcrText = sample,
            catalog = catalog,
            referenceToday = LocalDate.of(2026, 12, 26),
        )
        assertEquals(1, outcome.candidates.size)
        val candidate = outcome.candidates.single()
        val draft = candidate.draft as LedgerDraft.DividendDraft
        assertNull(draft.exDate)
        assertFalse(candidate.selected)
        assertTrue(candidate.numericWarnings.any { it.contains("除息日") })
    }

    @Test
    fun nl_i11_i12_i14_i15_i16_i20_coreRegressions() {
        val today = LocalDate.of(2027, 1, 3)

        // I11: 提領 5萬 preserves withdrawal direction
        val withdraw = LedgerIntentParser.parse("提領 5萬", catalog = catalog, today = today).draft as LedgerDraft.CashFlowDraft
        assertTrue(withdraw.isWithdrawal)
        assertEquals(0, BigDecimal("50000").compareTo(withdraw.amount))

        // I12: 五十二塊三 keeps decimal
        val spokenPrice = LedgerIntentParser.parse("買三張半聯電五十二塊三", catalog = catalog, today = today).draft as LedgerDraft.TradeDraft
        assertEquals("2303", spokenPrice.stockSymbol)
        assertEquals(0, BigDecimal("3500").compareTo(spokenPrice.shares))
        assertEquals(0, BigDecimal("52.3").compareTo(spokenPrice.price))

        // I14: 買台積電1張2115 does not mistake 2115 for 六暉-KY
        val highPrice = LedgerIntentParser.parse("買台積電1張2115", catalog = catalog, today = today).draft as LedgerDraft.TradeDraft
        assertEquals("2330", highPrice.stockSymbol)
        assertEquals(0, BigDecimal("2115").compareTo(highPrice.price))

        // I15: 買入金像電 is a stock buy, not a cash deposit
        val buyJin = LedgerIntentParser.parse("買入金像電 2張 300", catalog = catalog, today = today).draft
        assertTrue("Expected TradeDraft, got $buyJin", buyJin is LedgerDraft.TradeDraft)
        assertEquals("2368", (buyJin as LedgerDraft.TradeDraft).stockSymbol)

        // I16: 3萬5000 mixed Chinese+digits
        val mixed = LedgerIntentParser.parse("入金 3萬5000", catalog = catalog, today = today).draft as LedgerDraft.CashFlowDraft
        assertEquals(0, BigDecimal("35000").compareTo(mixed.amount))

        // I20: full-width commas
        val fullWidth = LedgerIntentParser.parse("買進 2317，2張，205", catalog = catalog, today = today).draft as LedgerDraft.TradeDraft
        assertEquals("2317", fullWidth.stockSymbol)
        assertEquals(0, BigDecimal("2000").compareTo(fullWidth.shares))
        assertEquals(0, BigDecimal("205").compareTo(fullWidth.price))
    }

    private fun parseTrade(sentence: String, today: LocalDate = LocalDate.of(2026, 12, 26)): LedgerDraft.TradeDraft =
        LedgerIntentParser.parse(sentence, catalog = catalog, today = today).draft as LedgerDraft.TradeDraft

    private fun assertTrade(sentence: String, symbol: String, shares: String, price: String) {
        val draft = parseTrade(sentence)
        assertEquals(sentence, symbol, draft.stockSymbol)
        assertEquals("$sentence 股數 ${draft.shares}", 0, BigDecimal(shares).compareTo(draft.shares ?: BigDecimal.ZERO))
        assertEquals("$sentence 價格 ${draft.price}", 0, BigDecimal(price).compareTo(draft.price ?: BigDecimal.ZERO))
    }

    private fun assertCashPerShare(sentence: String, cash: String, stock: String? = null) {
        val draft = LedgerIntentParser.parse(sentence, catalog = catalog, today = LocalDate.of(2026, 12, 26)).draft
            as LedgerDraft.DividendDraft
        assertEquals(sentence, 0, BigDecimal(cash).compareTo(draft.cashPerShare ?: BigDecimal.ZERO))
        assertEquals(sentence, 0, BigDecimal(stock ?: "0").compareTo(draft.stockPerShare ?: BigDecimal.ZERO))
    }

    @Test
    fun nl_feeAfterPrice_doesNotReplaceThePrice() {
        assertTrade("買台積電1張1050元手續費20元", "2330", "1000", "1050")
        assertTrade("買進鴻海 5張 205.5 手續費 20", "2317", "5000", "205.5")
        assertTrade("買聯電3張 52塊 手續費20塊", "2303", "3000", "52")
        assertTrade("賣出鴻海 5張 205.5元 手續費 292元 稅 3000元", "2317", "5000", "205.5")
        assertTrade("買台積電1張1050 手續費免", "2330", "1000", "1050")
        // 數字在標籤前面、後面沒有別的數字時才是手續費
        assertTrade("買台積電1張1050 20元手續費", "2330", "1000", "1050")
        val deposit = LedgerIntentParser.parse("存入50,000元匯費15元", catalog = catalog).draft as LedgerDraft.CashFlowDraft
        assertEquals(0, BigDecimal("50000").compareTo(deposit.amount))
    }

    @Test
    fun nl_commaAndOddLotWords_keepSharesAndPrice() {
        assertTrade("賣出鴻海，2張，205.5", "2317", "2000", "205.5")
        assertTrade("買進鴻海，1張500股，205", "2317", "1500", "205")
        assertTrade("買 2330, 1張, 1050", "2330", "1000", "1050")
        assertTrade("買台積電1,000股,1,050元", "2330", "1000", "1050")
        assertTrade("買台積電 零股 50股 @1050", "2330", "50", "1050")
        assertTrade("昨天 買進 零股500 台積電 一千零五十元", "2330", "500", "1050")
    }

    @Test
    fun nl_dividendPerShare_isReadInFull() {
        assertCashPerShare("2330 配息 4元", "4")
        assertCashPerShare("2330 配息 4元 持有 2000 股", "4")
        assertCashPerShare("2317 股利 每股 1.8 元", "1.8")
        assertCashPerShare("2317 現金股利 1.2 股票股利 0.2", "1.2", "0.2")
        assertCashPerShare("2317 現金股利0.5股票股利0.5", "0.5", "0.5")
        assertCashPerShare("收到台積電配息 4.5元", "4.5")
    }

    @Test
    fun nl_depositAmount_isNotMistakenForAccountNumber() {
        fun amountOf(sentence: String) =
            (LedgerIntentParser.parse(sentence, catalog = catalog).draft as LedgerDraft.CashFlowDraft).amount
        assertEquals(0, BigDecimal("50000").compareTo(amountOf("存入帳戶50000")))
        assertEquals(0, BigDecimal("50000").compareTo(amountOf("存入國泰帳戶5萬")))
        assertEquals(0, BigDecimal("30000").compareTo(amountOf("存入帳戶 8888 30000")))
        assertEquals(0, BigDecimal("50000").compareTo(amountOf("入金 50k")))
        val negative = LedgerIntentParser.parse("入金 -5000", catalog = catalog)
        assertTrue(negative.warnings.any { it.contains("「-5000」") })
    }

    @Test
    fun nl_dateFewDaysAhead_isReportedInsteadOfSilentlyLastYear() {
        val today = LocalDate.of(2026, 12, 26)
        val trade = LedgerIntentParser.parse("12/28 買鴻海2張205", catalog = catalog, today = today)
        assertEquals(LocalDate.of(2025, 12, 28), (trade.draft as LedgerDraft.TradeDraft).date)
        assertTrue(trade.warnings.any { it.contains("2025-12-28") })

        // 除息日會提早公告，最近的那一天比較可能
        val dividend = LedgerIntentParser.parse("12/28 2330 除息 5元", catalog = catalog, today = today)
        assertEquals(LocalDate.of(2026, 12, 28), (dividend.draft as LedgerDraft.DividendDraft).exDate)
        assertTrue(dividend.warnings.any { it.contains("2026-12-28") })

        // 年初補記去年底的交易很平常，不用提醒
        val newYear = LedgerIntentParser.parse("12/31 買鴻海2張205", catalog = catalog, today = LocalDate.of(2027, 1, 3))
        assertEquals(LocalDate.of(2026, 12, 31), (newYear.draft as LedgerDraft.TradeDraft).date)
        assertTrue(newYear.warnings.isEmpty())

        val nextWeek = LedgerIntentParser.parse("下週一買鴻海2張205", catalog = catalog, today = today)
        assertNull((nextWeek.draft as LedgerDraft.TradeDraft).date)
        assertTrue(nextWeek.warnings.any { it.contains("2026-12-28") })
    }

    @Test
    fun nl_shortCreditWords_setTradeType() {
        assertEquals(TradeType.BUY_MARGIN, parseTrade("資買 2603 1張 205").tradeType)
        assertEquals(TradeType.SELL_MARGIN, parseTrade("資賣 2603 1張 205").tradeType)
        assertEquals(TradeType.SELL_SHORT, parseTrade("券賣 2603 1張 205").tradeType)
        assertEquals(TradeType.BUY_SHORT, parseTrade("券買 2603 1張 205").tradeType)
        // 「投資買」「證券賣出」不是信用交易
        assertEquals(TradeType.BUY_CASH, parseTrade("投資買 0050 1張 185").tradeType)
        assertEquals(TradeType.SELL_CASH, parseTrade("元大證券賣出 台積電 1張 1050").tradeType)
    }

    @Test
    fun i19_dayTradeBuyFirst_routesBasedOnExistingSellFirstLot() {
        val draft = LedgerDraft.TradeDraft(
            stockSymbol = "2603",
            stockName = "長榮",
            tradeType = TradeType.DAY_TRADE_BUY_FIRST,
            shares = BigDecimal("2000"),
            price = BigDecimal("210"),
            date = LocalDate.of(2027, 1, 3),
        )
        // 無先賣後買待回補部位 → 改以 BUY_CASH 開倉，導入買進表單
        val noSellFirst = tw.com.investlife.ui.account.detail.resolveTradeDraftForAccount(
            draft = draft,
            needsLotCheck = false,
            sellableHoldings = emptyList(),
        )
        assertEquals(TradeType.BUY_CASH, noSellFirst.tradeType)
        assertTrue(tw.com.investlife.ui.account.detail.isOpenTradeSheetType(noSellFirst.tradeType))

        // 已有先賣後買待回補部位 → 保留 DAY_TRADE_BUY_FIRST，導入平倉表單
        val withSellFirstLot = tw.com.investlife.ui.account.detail.SellableHoldingOption(
            stockSymbol = "2603",
            stockName = "長榮",
            totalAvailableShares = BigDecimal("2000"),
            latestPrice = BigDecimal("210"),
            latestTradeDate = LocalDate.of(2027, 1, 3),
            lots = emptyList(),
            lotOriginTypeById = mapOf(1L to TradeType.DAY_TRADE_SELL_FIRST),
        )
        val hasSellFirst = tw.com.investlife.ui.account.detail.resolveTradeDraftForAccount(
            draft = draft,
            needsLotCheck = false,
            sellableHoldings = listOf(withSellFirstLot),
        )
        assertEquals(TradeType.DAY_TRADE_BUY_FIRST, hasSellFirst.tradeType)
        assertFalse(tw.com.investlife.ui.account.detail.isOpenTradeSheetType(hasSellFirst.tradeType))
    }
}
