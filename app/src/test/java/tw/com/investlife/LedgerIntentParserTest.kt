package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.input.ChineseNumberParser
import tw.com.investlife.domain.input.DraftField
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.input.StockLookupEntry
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.ui.account.detail.SellableHoldingOption
import tw.com.investlife.ui.account.detail.isOpenTradeSheetType
import tw.com.investlife.ui.account.detail.resolveTradeDraftForAccount
import tw.com.investlife.ui.input.isZhTwLocaleTag
import java.math.BigDecimal
import java.time.LocalDate

class LedgerIntentParserTest {

    private val refToday = LocalDate.of(2026, 12, 2) // 週三

    @Test
    fun chineseNumberParser_handlesStandardMixedAndTaiwanColloquialForms() {
        assertBigDecimal("1050", ChineseNumberParser.parse("一千零五十"))
        assertBigDecimal("1005", ChineseNumberParser.parse("一千零五"))
        assertBigDecimal("15000", ChineseNumberParser.parse("一萬五"))
        assertBigDecimal("2500", ChineseNumberParser.parse("兩千五"))
        assertBigDecimal("350", ChineseNumberParser.parse("三百五"))
        assertBigDecimal("105000", ChineseNumberParser.parse("十萬五"))
        assertBigDecimal("50000", ChineseNumberParser.parse("5萬"))
        assertBigDecimal("15000", ChineseNumberParser.parse("1.5萬"))
        assertBigDecimal("0.5", ChineseNumberParser.parse("零點五"))
        assertBigDecimal("0.5", ChineseNumberParser.parse("半"))
        assertBigDecimal("50000", ChineseNumberParser.parse("50,000"))
        assertBigDecimal("1050", ChineseNumberParser.parse("１０５０"))
        assertNull(ChineseNumberParser.parse(""))
        assertNull(ChineseNumberParser.parse("台積電"))
        assertNull(ChineseNumberParser.parse("二三"))
    }

    @Test
    fun dateParsing_supportsLastWeekdayAndIgnoresInvalidCalendarDates() {
        val monday = LedgerIntentParser.parse("上週一 2330 現買 1張 1050", today = refToday)
        assertEquals(LocalDate.of(2026, 11, 23), (monday.draft as LedgerDraft.TradeDraft).date)

        val sunday = LedgerIntentParser.parse("上週日 2330 現買 1張 1050", today = refToday)
        assertEquals(LocalDate.of(2026, 11, 29), (sunday.draft as LedgerDraft.TradeDraft).date)

        // 無效日曆日期 2/30 不可崩潰，也不可默默當成今天，留空並提醒使用者
        val invalidDate = LedgerIntentParser.parse("2/30 2330 現買 1張 1050", today = refToday)
        assertNull((invalidDate.draft as LedgerDraft.TradeDraft).date)
        assertTrue(DraftField.DATE in invalidDate.missingFields)
        assertTrue(invalidDate.warnings.any { it.contains("2/30") })
    }

    @Test
    fun dayTradeShortSell_isRejectedWithClearPrompt() {
        val result = LedgerIntentParser.parse("今天 資券當沖 2330 一張 1050", today = refToday)
        assertNull(result.draft)
        assertNotNull(result.rejectionMessage)
        assertTrue(result.rejectionMessage!!.contains("資券當沖"))
        assertTrue(result.isFailureForLogging)
    }

    @Test
    fun quoteCacheCustomCatalog_resolvesUniqueHitAndReportsAmbiguity() {
        val customCatalog = listOf(
            StockLookupEntry("3661", "世芯-KY"),
            StockLookupEntry("6415", "矽力*-KY"),
            StockLookupEntry("6488", "環球晶"),
            StockLookupEntry("6515", "穎威"),
        )
        val unique = LedgerIntentParser.parse("買 環球晶 1張 380", catalog = customCatalog, today = refToday)
        val trade = unique.draft as LedgerDraft.TradeDraft
        assertEquals("6488", trade.stockSymbol)
        assertEquals("環球晶", trade.stockName)
        assertTrue(unique.isComplete)

        val multi = LedgerIntentParser.parse("買 -KY 1張 3000元", catalog = customCatalog, today = refToday)
        val multiTrade = multi.draft as LedgerDraft.TradeDraft
        assertNull(multiTrade.stockSymbol)
        assertBigDecimal("3000", multiTrade.price)
        assertTrue(DraftField.STOCK_SYMBOL in multi.missingFields)
        assertEquals(1, multi.ambiguities.size)
        assertEquals(listOf("3661", "6415"), multi.ambiguities.first().candidates.map { it.symbol })
    }

    @Test
    fun resolveTradeDraftForAccount_switchesSellCashToSellMarginWhenOnlyMarginLotsExist() {
        val parsed = LedgerIntentParser.parse("賣出 2330 1張 1080", today = refToday)
        assertTrue(parsed.needsLotCheck)
        val baseDraft = parsed.draft as LedgerDraft.TradeDraft
        assertEquals(TradeType.SELL_CASH, baseDraft.tradeType)

        val marginOnlyHolding = SellableHoldingOption(
            stockSymbol = "2330",
            stockName = "台積電",
            totalAvailableShares = BigDecimal(1000),
            latestPrice = BigDecimal("1080"),
            latestTradeDate = refToday.minusDays(5),
            lots = emptyList(),
            rawLots = listOf(
                InventoryLot(
                    id = 10L,
                    accountId = 1L,
                    stockSymbol = "2330",
                    buyTxId = 100L,
                    buyDate = refToday.minusDays(5),
                    unitCost = BigDecimal("1000"),
                    originalShares = BigDecimal(1000),
                    remainingShares = BigDecimal(1000),
                ),
            ),
            lotOriginTypeById = mapOf(10L to TradeType.BUY_MARGIN),
        )

        val resolvedMargin = resolveTradeDraftForAccount(
            draft = baseDraft,
            needsLotCheck = parsed.needsLotCheck,
            sellableHoldings = listOf(marginOnlyHolding),
        )
        assertEquals(TradeType.SELL_MARGIN, resolvedMargin.tradeType)
        assertFalse(isOpenTradeSheetType(resolvedMargin.tradeType))

        val spotHolding = marginOnlyHolding.copy(
            lotOriginTypeById = mapOf(10L to TradeType.BUY_CASH),
        )
        val resolvedSpot = resolveTradeDraftForAccount(
            draft = baseDraft,
            needsLotCheck = parsed.needsLotCheck,
            sellableHoldings = listOf(spotHolding),
        )
        assertEquals(TradeType.SELL_CASH, resolvedSpot.tradeType)
    }

    @Test
    fun sheetRoutingAndZhTwLocaleHelpers_behaveAsExpected() {
        assertTrue(isOpenTradeSheetType(TradeType.BUY_CASH))
        assertTrue(isOpenTradeSheetType(TradeType.BUY_MARGIN))
        assertTrue(isOpenTradeSheetType(TradeType.SELL_SHORT))
        assertTrue(isOpenTradeSheetType(TradeType.DAY_TRADE_SELL_FIRST))
        assertFalse(isOpenTradeSheetType(TradeType.SELL_CASH))
        assertFalse(isOpenTradeSheetType(TradeType.SELL_MARGIN))
        assertFalse(isOpenTradeSheetType(TradeType.BUY_SHORT))
        assertFalse(isOpenTradeSheetType(TradeType.DAY_TRADE_BUY_FIRST))

        assertTrue(isZhTwLocaleTag("zh-TW"))
        assertTrue(isZhTwLocaleTag("zh_tw"))
        assertTrue(isZhTwLocaleTag("zh-Hant-TW"))
        assertFalse(isZhTwLocaleTag("zh-CN"))
        assertFalse(isZhTwLocaleTag("en-US"))
    }

    private fun assertBigDecimal(expected: String, actual: BigDecimal?) {
        assertNotNull("預期 $expected 但為 null", actual)
        assertEquals(0, BigDecimal(expected).compareTo(actual))
    }
}
