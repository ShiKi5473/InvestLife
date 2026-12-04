package tw.com.investlife

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.ai.LlmLedgerDraftMapper
import tw.com.investlife.domain.ai.LlmLedgerMapResult
import tw.com.investlife.domain.ai.LlmLedgerPromptBuilder
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import java.math.BigDecimal
import java.time.LocalDate

class LlmLedgerDraftMapperTest {

    @Test
    fun mapAndVerify_markdownFencedMultiTradeJson_mapsAllDraftsAndResolvesNames() {
        val rawInput = "今天早盤用1045現沖買一張2330，尾盤在1060沖掉同一張"
        val llmOutput = """
            ```json
            {
              "status": "OK",
              "rejectionReason": null,
              "items": [
                {
                  "kind": "TRADE",
                  "stockSymbol": "2330",
                  "tradeType": "DAY_TRADE_BUY_FIRST",
                  "shares": "1000",
                  "price": "1045",
                  "date": "2026-12-02",
                  "needsLotCheck": false
                },
                {
                  "kind": "TRADE",
                  "stockSymbol": "2330",
                  "tradeType": "DAY_TRADE_SELL_FIRST",
                  "shares": "1000",
                  "price": "1060",
                  "date": "2026-12-02",
                  "needsLotCheck": false
                }
              ],
              "missingFields": [],
              "ambiguousSymbols": []
            }
            ```
        """.trimIndent()

        val result = LlmLedgerDraftMapper.mapAndVerify(rawInput, llmOutput)
        assertTrue(result is LlmLedgerMapResult.Success)
        val success = result as LlmLedgerMapResult.Success
        assertEquals(2, success.items.size)
        val first = success.items[0].draft as LedgerDraft.TradeDraft
        assertEquals("2330", first.stockSymbol)
        assertEquals("台積電", first.stockName)
        assertEquals(TradeType.DAY_TRADE_BUY_FIRST, first.tradeType)
        assertEquals(0, BigDecimal("1000").compareTo(first.shares))
        assertEquals(0, BigDecimal("1045").compareTo(first.price))
        assertEquals(LocalDate.of(2026, 12, 2), first.date)
    }

    @Test
    fun mapAndVerify_dayTradeShortSellInJson_isSafelyRejectedWithoutThrowing() {
        val llmOutput = """
            {
              "status": "OK",
              "items": [
                {
                  "kind": "TRADE",
                  "stockSymbol": "2603",
                  "tradeType": "DAY_TRADE_SHORT_SELL",
                  "shares": "2000",
                  "price": "210",
                  "date": "2026-12-02"
                }
              ]
            }
        """.trimIndent()

        val result = LlmLedgerDraftMapper.mapAndVerify(
            rawInput = "今天空長榮兩張210再用融資回補",
            rawLlmOutput = llmOutput,
        )
        assertTrue(result is LlmLedgerMapResult.Rejected)
        assertEquals(LlmLedgerDraftMapper.REJECTION_DAY_TRADE_SHORT_SELL, (result as LlmLedgerMapResult.Rejected).reason)
    }

    @Test
    fun mapAndVerify_sellCash_enforcesNeedsLotCheckTrue() {
        val llmOutput = """
            {
              "status": "OK",
              "items": [
                {
                  "kind": "TRADE",
                  "stockSymbol": "2317",
                  "tradeType": "SELL_CASH",
                  "shares": "2000",
                  "price": "212",
                  "date": "2026-11-30",
                  "needsLotCheck": false
                }
              ]
            }
        """.trimIndent()

        val result = LlmLedgerDraftMapper.mapAndVerify(
            rawInput = "把手上兩張鴻海趁反彈在212出清了，這禮拜一的事",
            rawLlmOutput = llmOutput,
        )
        assertTrue(result is LlmLedgerMapResult.Success)
        assertTrue((result as LlmLedgerMapResult.Success).items.single().needsLotCheck)
    }

    @Test
    fun mapAndVerify_hallucinatedNumberInJson_failsNumericVerification() {
        val llmOutput = """
            {
              "status": "OK",
              "items": [
                {
                  "kind": "CASH_FLOW",
                  "cashFlowType": "ADD_CAPITAL",
                  "amount": "95000",
                  "date": "2026-12-02"
                }
              ]
            }
        """.trimIndent()

        val result = LlmLedgerDraftMapper.mapAndVerify(
            rawInput = "剛剛從薪轉戶匯了8萬塊到證券交割戶準備買股",
            rawLlmOutput = llmOutput,
        )
        assertTrue(result is LlmLedgerMapResult.NumericVerificationFailed)
        assertEquals(
            0,
            BigDecimal("95000").compareTo((result as LlmLedgerMapResult.NumericVerificationFailed).ungrounded.first().value),
        )
    }

    @Test
    fun mapAndVerify_dividendAndCashFlow_parseCorrectly() {
        val divResult = LlmLedgerDraftMapper.mapAndVerify(
            rawInput = "00878 配息每股 0.55 元 持有 10000 股",
            rawLlmOutput = """
                {"status":"OK","items":[{"kind":"DIVIDEND","stockSymbol":"00878","exDate":"2026-11-18","payDate":"2026-12-12","cashPerShare":"0.55","heldShares":"10000"}]}
            """.trimIndent(),
        )
        assertTrue(divResult is LlmLedgerMapResult.Success)
        val divDraft = (divResult as LlmLedgerMapResult.Success).items.single().draft as LedgerDraft.DividendDraft
        assertEquals("00878", divDraft.stockSymbol)
        assertEquals(0, BigDecimal("0.55").compareTo(divDraft.cashPerShare))

        val cfResult = LlmLedgerDraftMapper.mapAndVerify(
            rawInput = "昨天領出賺到的三萬六",
            rawLlmOutput = """
                {"status":"OK","items":[{"kind":"CASH_FLOW","cashFlowType":"WITHDRAW_PROFIT","amount":"36000","date":"2026-12-01"}]}
            """.trimIndent(),
        )
        assertTrue(cfResult is LlmLedgerMapResult.Success)
        val cfDraft = (cfResult as LlmLedgerMapResult.Success).items.single().draft as LedgerDraft.CashFlowDraft
        assertEquals(CashFlowType.WITHDRAW_PROFIT, cfDraft.type)
        assertEquals(0, BigDecimal("36000").compareTo(cfDraft.amount))
    }

    @Test
    fun mapAndVerify_needsClarificationAndInvalidJson_handledGracefully() {
        val clarify = LlmLedgerDraftMapper.mapAndVerify(
            rawInput = "買富邦一張",
            rawLlmOutput = """{"status":"NEEDS_CLARIFICATION","items":[],"missingFields":["STOCK_SYMBOL","PRICE"],"ambiguousSymbols":["006208","2881"]}""",
        )
        assertTrue(clarify is LlmLedgerMapResult.NeedsClarification)
        assertEquals(listOf("STOCK_SYMBOL", "PRICE"), (clarify as LlmLedgerMapResult.NeedsClarification).missingFields)

        val badJson = LlmLedgerDraftMapper.mapAndVerify("abc", "這不是JSON")
        assertTrue(badJson is LlmLedgerMapResult.ParseError)
    }

    @Test
    fun promptBuilder_includesWeekdayTableAndValidJsonSchema() {
        val prompt = LlmLedgerPromptBuilder.buildLedgerSystemPrompt(LocalDate.of(2026, 12, 2))
        assertTrue(prompt.contains("星期三"))
        assertTrue(prompt.contains("這禮拜一=2026-11-30"))
        assertTrue(prompt.contains("昨=2026-12-01"))

        val parsedSchema = Json.parseToJsonElement(LlmLedgerPromptBuilder.LEDGER_RESPONSE_JSON_SCHEMA)
        assertTrue(parsedSchema.toString().contains("DAY_TRADE_BUY_FIRST"))
    }

    @Test
    fun statementOcrPromptBuilder_includesAntiFalseRejectedGuardrailAndTradeDividendExamples() {
        val prompt = LlmLedgerPromptBuilder.buildStatementOcrSystemPrompt(LocalDate.of(2026, 12, 4))
        assertTrue(prompt.contains("絕不可回傳REJECTED"))
        assertTrue(prompt.contains("BUY_CASH"))
        assertTrue(prompt.contains("SELL_CASH"))
        assertTrue(prompt.contains("DIVIDEND"))
        assertTrue(prompt.contains("2026-12-02"))
    }

    @Test
    fun mapAndVerify_omittedDate_fallsBackToDefaultDate() {
        val defaultToday = LocalDate.of(2026, 12, 2)
        val cfResult = LlmLedgerDraftMapper.mapAndVerify(
            rawInput = "剛剛從薪轉戶匯了8萬塊到證券交割戶準備買股",
            rawLlmOutput = """{"status":"OK","items":[{"kind":"CASH_FLOW","cashFlowType":"ADD_CAPITAL","amount":"80000","note":"準備買股"}]}""",
            defaultDate = defaultToday,
        )
        assertTrue(cfResult is LlmLedgerMapResult.Success)
        val cfDraft = (cfResult as LlmLedgerMapResult.Success).items.single().draft as LedgerDraft.CashFlowDraft
        assertEquals(defaultToday, cfDraft.date)
    }
}
