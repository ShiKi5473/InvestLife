package tw.com.investlife

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.ai.LlmBackendPreference
import tw.com.investlife.domain.ai.LlmEngineState
import tw.com.investlife.domain.ai.LlmGenerationRequest
import tw.com.investlife.domain.ai.LlmGenerationResult
import tw.com.investlife.domain.ai.OnDeviceLlmEngine
import tw.com.investlife.domain.ai.OnDeviceModelInfo
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.input.StockLookupEntry
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.domain.ocr.StatementImportParserUseCase
import tw.com.investlife.domain.ocr.StatementParseSource
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 使用完整 5,641 檔股票清單與最近股價驗證 reviews/input.md 的 R7–R12、S1–S10 與 S9 補充項目。
 */
class StatementImportReviewFixesTest {

    private val parser = StatementImportParserUseCase()
    private val today = LocalDate.of(2026, 12, 26)
    private val janToday = LocalDate.of(2027, 1, 4)

    private val lastPrices = mapOf(
        "2330" to BigDecimal("1050"),
        "2317" to BigDecimal("205"),
        "2303" to BigDecimal("52.3"),
        "2603" to BigDecimal("205"),
        "3008" to BigDecimal("2500"),
        "0050" to BigDecimal("185"),
        "0056" to BigDecimal("38.5"),
        "00646" to BigDecimal("64.35"),
        "00685L" to BigDecimal("8.92"),
        "00878" to BigDecimal("22.85"),
        "2881" to BigDecimal("95.3"),
    )

    private val fullCatalog: List<StockLookupEntry> by lazy {
        val map = linkedMapOf<String, StockLookupEntry>()
        TwStockCatalog.seeds.forEach {
            val sym = it.symbol.uppercase()
            map[sym] = StockLookupEntry(sym, it.name, lastPrices[sym])
        }
        val stream = checkNotNull(javaClass.getResourceAsStream("/tw_stock_catalog_test.tsv")) {
            "Missing /tw_stock_catalog_test.tsv resource"
        }
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { line ->
                if (line.isBlank()) return@forEach
                val parts = line.split('\t')
                if (parts.size >= 2) {
                    val sym = parts[0].uppercase()
                    map[sym] = StockLookupEntry(sym, parts[1], lastPrices[sym])
                }
            }
        }
        map.values.sortedBy { it.symbol }
    }

    private fun assertDecimal(expected: String, actual: BigDecimal?, label: String) {
        assertNotNull("$label 不應為 null", actual)
        assertEquals("$label 應為 $expected，實際為 $actual", 0, BigDecimal(expected).compareTo(actual!!))
    }

    private fun assertNoRawEnglishFieldNames(warnings: List<String>) {
        val joined = warnings.joinToString("\n")
        assertFalse("警告不應包含 price (: $joined", joined.contains("price ("))
        assertFalse("警告不應包含 stockSymbol: $joined", joined.contains("stockSymbol"))
        assertFalse("警告不應包含 DAY_TRADE_SHORT_SELL: $joined", joined.contains("DAY_TRADE_SHORT_SELL"))
    }

    @Test
    fun r7_evergreenNeverMatchesRongchengAcrossLines() = runTest {
        val samples = listOf(
            """
                2026/12/24
                2603 長榮 現股買進
                成交股數 1,000 成交價 205.00
            """.trimIndent(),
            """
                2026年
                2603 12/02
                長榮
                成交股數 2,000
                淨收付金額 -410,100
                買賣別 現買
                成交價 205
                成本 410,000
            """.trimIndent(),
            """
                日期|股名|成交股數|淨收付
                2026/12/03 長榮 2,000 -410,100
                現買
                成交單價205 成交價金410,000
                手續費100 交易稅 0
            """.trimIndent(),
        )
        for (sample in samples) {
            val outcome = parser.parse(sample, catalog = fullCatalog, referenceToday = today)
            assertEquals(sample, 1, outcome.candidates.size)
            val draft = outcome.candidates.single().draft as LedgerDraft.TradeDraft
            assertEquals(sample, "2603", draft.stockSymbol)
            assertTrue(sample, outcome.candidates.single().selected)
        }
    }

    @Test
    fun r8_brokerAndBranchHeadersAreNeverMistakenForStocks() = runTest {
        val cases = listOf(
            "永豐金證券\n2026/12/24\n2603 長榮 現股買進\n成交股數 1,000 成交價 205.00" to "2603",
            "群益證券 成交回報\n2026/12/24\n2317 鴻海 現股買進\n成交股數 1,000 成交價 205.00" to "2317",
            "統一證券\n2317 鴻海\n買賣別 現股買進\n成交日期 2026/12/24\n成交股數 1,000\n成交價 205.00" to "2317",
            "信義分公司\n2026/12/24\n2330 台積電 現股買進\n成交股數 1,000 成交價 1,050.00" to "2330",
        )
        for ((text, expectedSymbol) in cases) {
            val outcome = parser.parse(text, catalog = fullCatalog, referenceToday = today)
            assertEquals(text, 1, outcome.candidates.size)
            val draft = outcome.candidates.single().draft as LedgerDraft.TradeDraft
            assertEquals(text, expectedSymbol, draft.stockSymbol)
        }
    }

    @Test
    fun r9_actionAtEndAndSharesOrPriceBeforeActionAndSeparatedWords() = runTest {
        val sample = """
            2027/01/06 成交回報
            2330 台積電 1,000 1,050.00 現買
            2330 台積電 1,000股 現買 1,050.00
            2330 台積電 1,050.00 現買 1,000 1,050,000
            2317 鴻海 現股 賣出 1,000 205.00
            2603 長榮 融資 買進 1,000 205.00
        """.trimIndent()
        val outcome = parser.parse(sample, catalog = fullCatalog, referenceToday = janToday)
        assertEquals(5, outcome.candidates.size)

        val d0 = outcome.candidates[0].draft as LedgerDraft.TradeDraft
        assertEquals("2330", d0.stockSymbol); assertDecimal("1000", d0.shares, "d0.shares"); assertDecimal("1050", d0.price, "d0.price")
        val d1 = outcome.candidates[1].draft as LedgerDraft.TradeDraft
        assertEquals("2330", d1.stockSymbol); assertDecimal("1000", d1.shares, "d1.shares"); assertDecimal("1050", d1.price, "d1.price")
        val d2 = outcome.candidates[2].draft as LedgerDraft.TradeDraft
        assertEquals("2330", d2.stockSymbol); assertDecimal("1000", d2.shares, "d2.shares"); assertDecimal("1050", d2.price, "d2.price")
        val d3 = outcome.candidates[3].draft as LedgerDraft.TradeDraft
        assertEquals(TradeType.SELL_CASH, d3.tradeType); assertEquals("2317", d3.stockSymbol)
        val d4 = outcome.candidates[4].draft as LedgerDraft.TradeDraft
        assertEquals(TradeType.BUY_MARGIN, d4.tradeType); assertEquals("2603", d4.stockSymbol)
    }

    @Test
    fun r10_dateRangeHeaderTwoDatesSettlementAndGroupDates() = runTest {
        val rangeSample = """
            查詢期間 2026/12/01 - 2026/12/26
            12/24 2330 台積電 現買 1,000 1,050
            12/23 2317 鴻海 現買 2,000 205
        """.trimIndent()
        val rangeOut = parser.parse(rangeSample, catalog = fullCatalog, referenceToday = today)
        assertEquals(2, rangeOut.candidates.size)
        assertEquals(LocalDate.of(2026, 12, 24), (rangeOut.candidates[0].draft as LedgerDraft.TradeDraft).date)
        assertEquals(LocalDate.of(2026, 12, 23), (rangeOut.candidates[1].draft as LedgerDraft.TradeDraft).date)

        val twoDates = """
            成交日 交割日 商品
            2027/01/04 2027/01/06 2330 台積電 現買 1,000 1,050.00
            2027/01/04 2317 鴻海 現買 2,000 205.00 01/06
        """.trimIndent()
        val twoOut = parser.parse(twoDates, catalog = fullCatalog, referenceToday = janToday)
        assertEquals(2, twoOut.candidates.size)
        assertEquals("2330", (twoOut.candidates[0].draft as LedgerDraft.TradeDraft).stockSymbol)
        assertEquals(LocalDate.of(2027, 1, 4), (twoOut.candidates[0].draft as LedgerDraft.TradeDraft).date)
        assertEquals(LocalDate.of(2027, 1, 4), (twoOut.candidates[1].draft as LedgerDraft.TradeDraft).date)

        val grouped = """
            2026/12/24
            2330 台積電 現買 1,000 1,050.00
            2026/12/23
            2317 鴻海 現買 2,000 205.00
        """.trimIndent()
        val groupOut = parser.parse(grouped, catalog = fullCatalog, referenceToday = today)
        assertEquals(2, groupOut.candidates.size)
        assertEquals(LocalDate.of(2026, 12, 24), (groupOut.candidates[0].draft as LedgerDraft.TradeDraft).date)
        assertEquals(LocalDate.of(2026, 12, 23), (groupOut.candidates[1].draft as LedgerDraft.TradeDraft).date)
    }

    @Test
    fun r12_cashTradeWithZeroCreditLabelsAndReportTitleStaysCash() = runTest {
        val zeroMargin = """
            2026/12/24
            2330 台積電
            買賣別 買進
            融資金額 0
            融券 0
            成交股數 1,000 成交價 1,050.00
        """.trimIndent()
        assertEquals(TradeType.BUY_CASH, (parser.parse(zeroMargin, catalog = fullCatalog, referenceToday = today).candidates.single().draft as LedgerDraft.TradeDraft).tradeType)

        val zeroInterest = """
            2026/12/24
            2330 台積電 買進
            交易類別 現股
            成交股數 1,000 成交價 1,050.00
            融資利息 0
        """.trimIndent()
        assertEquals(TradeType.BUY_CASH, (parser.parse(zeroInterest, catalog = fullCatalog, referenceToday = today).candidates.single().draft as LedgerDraft.TradeDraft).tradeType)

        val canDayTrade = """
            2026/12/24
            2603 長榮 現股買進
            成交股數 1,000 成交價 205.00
            可當沖 是
        """.trimIndent()
        assertEquals(TradeType.BUY_CASH, (parser.parse(canDayTrade, catalog = fullCatalog, referenceToday = today).candidates.single().draft as LedgerDraft.TradeDraft).tradeType)

        val reportTitle = """
            證券買賣報告書
            2026/12/24
            2330 台積電
            交易類別 現股
            買賣 賣出
            成交股數 1,000 成交價 1,050.00
        """.trimIndent()
        assertEquals(TradeType.SELL_CASH, (parser.parse(reportTitle, catalog = fullCatalog, referenceToday = today).candidates.single().draft as LedgerDraft.TradeDraft).tradeType)
    }

    @Test
    fun s1_cathayCollapsedAndExpandedDoNotMix_andNoFalseUnrecognized() = runTest {
        val collapsedThenExpanded = """
            日期|股名|成交股數|淨收付
            2026/12/03 台積電 1,000 -1,050,448
            現買
            2026/11/30 鴻海 2,000 408,680
            現賣
            成交單價205 成交價金410,000
            手續費100 交易稅 1,230
        """.trimIndent()
        val out = parser.parse(collapsedThenExpanded, catalog = fullCatalog, referenceToday = today)
        assertEquals(1, out.candidates.size)
        val draft = out.candidates.single().draft as LedgerDraft.TradeDraft
        assertEquals("2317", draft.stockSymbol)
        assertEquals(TradeType.SELL_CASH, draft.tradeType)
        assertDecimal("205", draft.price, "price")
        assertTrue("摺疊列應進未能辨識: ${out.unrecognizedLines}", out.unrecognizedLines.any { it.contains("台積電") })

        val twoExpanded = """
            日期|股名|成交股數|淨收付
            2026/12/03 台積電 1,000 -1,050,448
            現買
            成交單價1,050 成交價金1,050,000
            手續費448 交易稅 0
            2026/11/30 鴻海 2,000 408,680
            現賣
            成交單價205 成交價金410,000
            手續費100 交易稅 1,230
        """.trimIndent()
        val twoOut = parser.parse(twoExpanded, catalog = fullCatalog, referenceToday = today)
        assertEquals(2, twoOut.candidates.size)
        assertTrue("全部辨識成功時不應有未能辨識列: ${twoOut.unrecognizedLines}", twoOut.unrecognizedLines.isEmpty())
    }

    @Test
    fun s2_swappedColumnsLotsAmountFirstImplausibleCorruptedAndLastPriceCheck() = runTest {
        // 小數點消歧
        val swapped = "2026/12/24\n2303 聯電 現買 52.30 1,000"
        val swappedDraft = parser.parse(swapped, catalog = fullCatalog, referenceToday = today).candidates.single().draft as LedgerDraft.TradeDraft
        assertDecimal("1000", swappedDraft.shares, "swapped.shares")
        assertDecimal("52.3", swappedDraft.price, "swapped.price")

        // 張數欄表頭
        val lots = "2026/12/24\n商品 買賣 張數 成交價\n2330 台積電 現買 1 1,050.00"
        val lotsOut = parser.parse(lots, catalog = fullCatalog, referenceToday = today)
        val lotsCandidate = lotsOut.candidates.single()
        assertTrue(lotsCandidate.selected)
        assertDecimal("1000", (lotsCandidate.draft as LedgerDraft.TradeDraft).shares, "lots.shares")

        // 成交金額在前
        val amtFirst = "2026/12/24\n2330 台積電 現買 1,050,000 1,000 1,050.00"
        val amtDraft = parser.parse(amtFirst, catalog = fullCatalog, referenceToday = today).candidates.single().draft as LedgerDraft.TradeDraft
        assertDecimal("1000", amtDraft.shares, "amtFirst.shares")
        assertDecimal("1050", amtDraft.price, "amtFirst.price")

        // 缺單價（只有股數與金額 409,000）不可對調，應進未能辨識
        val missingPrice = "2026/12/01 2317 鴻海 現賣 2,000 409,000"
        val missingOut = parser.parse(missingPrice, catalog = fullCatalog, referenceToday = today)
        assertTrue(missingOut.candidates.isEmpty())
        assertTrue(missingOut.unrecognizedLines.isNotEmpty())

        // 毀損數字 22S.50 不可讀成 22，應進未能辨識
        val broken = "2026/12/24\n2317 鴻海 現買 2,0O0 22S.50"
        val brokenOut = parser.parse(broken, catalog = fullCatalog, referenceToday = today)
        assertTrue(brokenOut.candidates.isEmpty())
        assertTrue(brokenOut.unrecognizedLines.isNotEmpty())

        // 無單位且小於 1000 股 → 取消預勾並警告
        val unitlessSmall = "2026/12/24\n2330 台積電 現買 5 1,050"
        val unitlessCand = parser.parse(unitlessSmall, catalog = fullCatalog, referenceToday = today).candidates.single()
        assertFalse(unitlessCand.selected)
        assertTrue(unitlessCand.numericWarnings.any { it.contains("單位") })

        // lastPrice 差距過大（2303 最近價 52.3，遺失小數點變成 5230）→ 取消預勾並警告
        val farPrice = "2026/12/24\n2303 聯電 現買 1,000 5230"
        val farCand = parser.parse(farPrice, catalog = fullCatalog, referenceToday = today).candidates.single()
        assertFalse(farCand.selected)
        assertTrue(farCand.numericWarnings.any { it.contains("差距過大") })
    }

    @Test
    fun s4_orderIdsAndMultipleDatesBeforeCodeAreStripped() = runTest {
        val sample = """
            2027/01/04
            12345 2330 台積電 現買 1,000 1,050.00
            00123 2330 台積電 現買 1,000 1,050.00
            01/04 01/06 2330 台積電 現買 1,000 1,050.00
        """.trimIndent()
        val out = parser.parse(sample, catalog = fullCatalog, referenceToday = janToday)
        assertEquals(3, out.candidates.size)
        for (c in out.candidates) {
            val d = c.draft as LedgerDraft.TradeDraft
            assertEquals("2330", d.stockSymbol)
            assertDecimal("1000", d.shares, "shares")
            assertDecimal("1050", d.price, "price")
            assertEquals(LocalDate.of(2027, 1, 4), d.date)
        }
    }

    @Test
    fun s5_dividendNotificationDateIsNotStock2027_andCodeAfterAmountSplitsCorrectly() = runTest {
        val slip = """
            股利發放通知書
            通知日期 2027/01/05
            證券代號 2330 台積電
            除息日 2026/12/11
            每股現金股利 5.00
            持有股數 1,000股
            發放日 2027/01/08
        """.trimIndent()
        val slipOut = parser.parse(slip, catalog = fullCatalog, referenceToday = janToday)
        assertEquals(1, slipOut.candidates.size)
        assertEquals("2330", (slipOut.candidates.single().draft as LedgerDraft.DividendDraft).stockSymbol)

        val codeAfterAmount = """
            股利發放通知書
            除息日 2026/12/11
            每股現金股利 5.00
            持有股數 1,000股
            股票代號 2330 台積電
            除息日 2026/07/03
            每股現金股利 5.80
            持有股數 2,000股
            股票代號 2317 鴻海
        """.trimIndent()
        val multiOut = parser.parse(codeAfterAmount, catalog = fullCatalog, referenceToday = today)
        assertEquals(2, multiOut.candidates.size)
        assertEquals("2330", (multiOut.candidates[0].draft as LedgerDraft.DividendDraft).stockSymbol)
        assertEquals("2317", (multiOut.candidates[1].draft as LedgerDraft.DividendDraft).stockSymbol)
    }

    @Test
    fun s6_shortExDateUndatedScreenshotAndLlmWithoutDateNeverDefaultToToday() = runTest {
        val shortEx = """
            股利發放通知書
            2330 台積電 除息日 12/11 每股現金股利 5.00 持有股數 1,000股
        """.trimIndent()
        val shortExOut = parser.parse(shortEx, catalog = fullCatalog, referenceToday = today)
        assertEquals(LocalDate.of(2026, 12, 11), (shortExOut.candidates.single().draft as LedgerDraft.DividendDraft).exDate)

        val undated = "成交回報\n2330 台積電 現買 1,000 1,050.00"
        val undatedCand = parser.parse(undated, catalog = fullCatalog, referenceToday = today).candidates.single()
        assertNull((undatedCand.draft as LedgerDraft.TradeDraft).date)
        assertFalse(undatedCand.selected)
        assertTrue(undatedCand.numericWarnings.any { it.contains("成交日") })

        val llmNoDateEngine = object : OnDeviceLlmEngine {
            private val _state = MutableStateFlow<LlmEngineState>(LlmEngineState.Ready("m", "/m", "CPU"))
            override val state: StateFlow<LlmEngineState> = _state
            override suspend fun load(modelPath: String, modelName: String, backend: LlmBackendPreference) = Result.success(Unit)
            override suspend fun generate(request: LlmGenerationRequest) = Result.success(
                LlmGenerationResult(
                    text = """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2330","tradeType":"BUY_CASH","shares":"1000","price":"1050"}]}""",
                    ttftMillis = 1L,
                    totalLatencyMillis = 1L,
                    estimatedOutputTokens = 10,
                    tokensPerSecond = BigDecimal.TEN,
                    activeBackend = "CPU",
                ),
            )
            override suspend fun unload() = Unit
            override fun isLoaded() = true
        }
        val model = OnDeviceModelInfo("m.litertlm", "/m", 1L, 1L)
        val llmOut = StatementImportParserUseCase(llmNoDateEngine).parse(
            rawOcrText = "2330 台積電 現買 1,000 1,050.00",
            catalog = fullCatalog,
            referenceToday = today,
            useOnDeviceLlm = true,
            preferredModel = model,
            preferLlmOverRules = true,
        )
        assertEquals(StatementParseSource.ON_DEVICE_LLM, llmOut.source)
        val llmCand = llmOut.candidates.single()
        assertNull((llmCand.draft as LedgerDraft.TradeDraft).date)
        assertFalse(llmCand.selected)
    }

    @Test
    fun s7_unrecognizedLinesReportedEvenWithoutActionKeywordOrZeroCandidates() = runTest {
        val mixed = """
            2026/12/24
            2330 台積電 現買 1,000 1,050.00
            2603 長榮 1,000 205.50
        """.trimIndent()
        val mixedOut = parser.parse(mixed, catalog = fullCatalog, referenceToday = today)
        assertEquals(1, mixedOut.candidates.size)
        assertTrue(mixedOut.unrecognizedLines.any { it.contains("2603") })

        val zeroCandidates = "2026/12/24\n2603 長榮 1,000 205.50"
        val zeroOut = parser.parse(zeroCandidates, catalog = fullCatalog, referenceToday = today)
        assertTrue(zeroOut.candidates.isEmpty())
        assertTrue(zeroOut.unrecognizedLines.any { it.contains("2603") })
    }

    @Test
    fun s10_andChineseWarnings_shortDateFewDaysAheadIsWarnedAndNotPreselected() = runTest {
        val sample = """
            2317 鴻海
            12/28 現股買進
            成交股數 1,000 成交價 205.00
        """.trimIndent()
        val out = parser.parse(sample, catalog = fullCatalog, referenceToday = today)
        val cand = out.candidates.single()
        assertEquals(LocalDate.of(2025, 12, 28), (cand.draft as LedgerDraft.TradeDraft).date)
        assertFalse(cand.selected)
        assertTrue(cand.numericWarnings.any { it.contains("2025-12-28") })
        assertNoRawEnglishFieldNames(cand.numericWarnings + out.warnings)

        val ocrZero = """
            日期: 115/11/27
            O0631L 元大台灣5O正2
            買進 現股 1,OOO股 成交價 235.5O
        """.trimIndent()
        val zeroOut = parser.parse(ocrZero, catalog = fullCatalog, referenceToday = today)
        assertNoRawEnglishFieldNames(zeroOut.candidates.flatMap { it.numericWarnings } + zeroOut.warnings)
    }

    @Test
    fun s9_andOddLotExtras_fullCatalog() {
        val deposit5w = LedgerIntentParser.parse("入金 5w", catalog = fullCatalog, today = today)
        assertDecimal("50000", (deposit5w.draft as LedgerDraft.CashFlowDraft).amount, "5w")

        val larganDiv = LedgerIntentParser.parse("大立光 現金股利 120元", catalog = fullCatalog, today = today)
        assertEquals("3008", (larganDiv.draft as LedgerDraft.DividendDraft).stockSymbol)
        assertDecimal("120", (larganDiv.draft as LedgerDraft.DividendDraft).cashPerShare, "3008 cashPerShare")

        val oddBefore = LedgerIntentParser.parse("買台積電 50零股 1050", catalog = fullCatalog, today = today)
        val oddBeforeDraft = oddBefore.draft as LedgerDraft.TradeDraft
        assertEquals("2330", oddBeforeDraft.stockSymbol)
        assertDecimal("50", oddBeforeDraft.shares, "50零股 shares")
        assertDecimal("1050", oddBeforeDraft.price, "50零股 price")

        val codeBeforeOdd = LedgerIntentParser.parse("買 2330零股 50 1050", catalog = fullCatalog, today = today)
        val codeBeforeDraft = codeBeforeOdd.draft as LedgerDraft.TradeDraft
        assertEquals("2330", codeBeforeDraft.stockSymbol)
        assertDecimal("50", codeBeforeDraft.shares, "2330零股 shares")
        assertDecimal("1050", codeBeforeDraft.price, "2330零股 price")
    }
}
