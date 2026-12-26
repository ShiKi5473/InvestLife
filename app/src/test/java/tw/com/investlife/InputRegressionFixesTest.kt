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

        for ((label, sample) in listOf("clean" to clean, "homoglyph" to homoglyph)) {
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
        val withdraw = LedgerIntentParser.parse("提領 5萬", catalog = catalog, referenceToday = today).draft as LedgerDraft.CashFlowDraft
        assertTrue(withdraw.isWithdrawal)
        assertEquals(0, BigDecimal("50000").compareTo(withdraw.amount))

        // I12: 五十二塊三 keeps decimal
        val spokenPrice = LedgerIntentParser.parse("買三張半聯電五十二塊三", catalog = catalog, referenceToday = today).draft as LedgerDraft.TradeDraft
        assertEquals("2303", spokenPrice.stockSymbol)
        assertEquals(0, BigDecimal("3500").compareTo(spokenPrice.shares))
        assertEquals(0, BigDecimal("52.3").compareTo(spokenPrice.price))

        // I14: 買台積電1張2115 does not mistake 2115 for 六暉-KY
        val highPrice = LedgerIntentParser.parse("買台積電1張2115", catalog = catalog, referenceToday = today).draft as LedgerDraft.TradeDraft
        assertEquals("2330", highPrice.stockSymbol)
        assertEquals(0, BigDecimal("2115").compareTo(highPrice.price))

        // I15: 買入金像電 is a stock buy, not a cash deposit
        val buyJin = LedgerIntentParser.parse("買入金像電 2張 300", catalog = catalog, referenceToday = today).draft
        assertTrue("Expected TradeDraft, got $buyJin", buyJin is LedgerDraft.TradeDraft)
        assertEquals("2368", (buyJin as LedgerDraft.TradeDraft).stockSymbol)

        // I16: 3萬5000 mixed Chinese+digits
        val mixed = LedgerIntentParser.parse("入金 3萬5000", catalog = catalog, referenceToday = today).draft as LedgerDraft.CashFlowDraft
        assertEquals(0, BigDecimal("35000").compareTo(mixed.amount))

        // I20: full-width commas
        val fullWidth = LedgerIntentParser.parse("買進 2317，2張，205", catalog = catalog, referenceToday = today).draft as LedgerDraft.TradeDraft
        assertEquals("2317", fullWidth.stockSymbol)
        assertEquals(0, BigDecimal("2000").compareTo(fullWidth.shares))
        assertEquals(0, BigDecimal("205").compareTo(fullWidth.price))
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
