package tw.com.investlife

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
import tw.com.investlife.domain.ai.LlmLedgerDraftMapper
import tw.com.investlife.domain.ai.OnDeviceLlmEngine
import tw.com.investlife.domain.ai.OnDeviceModelInfo
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.input.StockLookupEntry
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.ocr.StatementImportParserUseCase
import tw.com.investlife.domain.ocr.StatementParseSource
import java.math.BigDecimal
import java.time.LocalDate

class StatementImportParserUseCaseTest {

    @Serializable
    private data class StressDataset(
        val referenceToday: String,
        val cases: List<StressCase>,
    )

    @Serializable
    private data class StressCase(
        val id: String,
        val category: String,
        val input: String,
        val expectedLedgerOutput: ExpectedLedgerOutput? = null,
    )

    @Serializable
    private data class ExpectedLedgerOutput(
        val status: String,
        val items: List<ExpectedItem> = emptyList(),
    )

    @Serializable
    private data class ExpectedItem(
        val kind: String,
        val stockSymbol: String? = null,
        val tradeType: String? = null,
        val shares: String? = null,
        val price: String? = null,
        val date: String? = null,
        val needsLotCheck: Boolean = false,
        val exDate: String? = null,
        val payDate: String? = null,
        val cashPerShare: String? = null,
        val stockPerShare: String? = null,
        val heldShares: String? = null,
        val nhiFee: String? = null,
        val remittanceFee: String? = null,
    )

    private class FakeOnDeviceLlmEngine(
        private val responseJson: String,
    ) : OnDeviceLlmEngine {
        private val _state = MutableStateFlow<LlmEngineState>(LlmEngineState.Unloaded)
        override val state: StateFlow<LlmEngineState> = _state

        var loadCalled = false
        var generateCalled = false
        var lastRequest: LlmGenerationRequest? = null
        private var loaded = false

        override suspend fun load(
            modelPath: String,
            modelName: String,
            backend: LlmBackendPreference,
        ): Result<Unit> {
            loadCalled = true
            loaded = true
            _state.value = LlmEngineState.Ready(modelName, modelPath, "GPU")
            return Result.success(Unit)
        }

        override suspend fun generate(request: LlmGenerationRequest): Result<LlmGenerationResult> {
            generateCalled = true
            lastRequest = request
            return Result.success(
                LlmGenerationResult(
                    text = responseJson,
                    ttftMillis = 250L,
                    totalLatencyMillis = 450L,
                    estimatedOutputTokens = 48,
                    tokensPerSecond = BigDecimal("40.00"),
                    activeBackend = "GPU",
                ),
            )
        }

        override suspend fun unload() {
            loaded = false
            _state.value = LlmEngineState.Unloaded
        }

        override fun isLoaded(): Boolean = loaded
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val dummyModel = OnDeviceModelInfo(
        fileName = "gemma-4-E4B-it.litertlm",
        absolutePath = "/data/local/tmp/gemma-4-E4B-it.litertlm",
        sizeBytes = 3_490_000_000L,
        importedAtEpochMillis = 1_700_000_000_000L,
    )

    private fun loadOcrCases(): Pair<LocalDate, List<StressCase>> {
        val raw = checkNotNull(
            javaClass.getResourceAsStream("/p8_0_llm_stress_eval_zh_tw.json"),
        ) { "Missing stress eval JSON resource" }
            .bufferedReader()
            .use { it.readText() }
        val dataset = json.decodeFromString(StressDataset.serializer(), raw)
        val ocrCases = dataset.cases.filter { it.category == "OCR_STATEMENT_NOISE" }
        assertEquals(10, ocrCases.size)
        return LocalDate.parse(dataset.referenceToday) to ocrCases
    }

    private fun assertBigDecimalEquals(expected: String?, actual: BigDecimal?, label: String) {
        assertNotNull("$label expected non-null", actual)
        assertEquals(
            "$label mismatch: expected=$expected actual=$actual",
            0,
            BigDecimal(expected!!).compareTo(actual!!),
        )
    }

    @Test
    fun parse_allOcrStressCasesOcr01ToOcr10_matchExpectedViaRules() = runTest {
        val (referenceToday, ocrCases) = loadOcrCases()
        val parser = StatementImportParserUseCase()

        for (testCase in ocrCases) {
            val outcome = parser.parse(
                rawOcrText = testCase.input,
                referenceToday = referenceToday,
                useOnDeviceLlm = false,
            )
            assertNull("${testCase.id} should not be rejected: ${outcome.rejectedReason}", outcome.rejectedReason)
            assertEquals("${testCase.id} should use RULE_BASED", StatementParseSource.RULE_BASED, outcome.source)

            val expectedItems = testCase.expectedLedgerOutput!!.items
            assertEquals("${testCase.id} item count mismatch", expectedItems.size, outcome.candidates.size)

            expectedItems.forEachIndexed { idx, expected ->
                val candidate = outcome.candidates[idx]
                assertTrue("${testCase.id}[$idx] should be selected by default", candidate.selected)
                when (expected.kind) {
                    "TRADE" -> {
                        val draft = candidate.draft as LedgerDraft.TradeDraft
                        assertEquals("${testCase.id}[$idx] symbol", expected.stockSymbol, draft.stockSymbol)
                        assertEquals("${testCase.id}[$idx] tradeType", expected.tradeType, draft.tradeType?.name)
                        assertBigDecimalEquals(expected.shares, draft.shares, "${testCase.id}[$idx] shares")
                        assertBigDecimalEquals(expected.price, draft.price, "${testCase.id}[$idx] price")
                        assertEquals("${testCase.id}[$idx] date", expected.date, draft.date?.toString())
                        assertEquals("${testCase.id}[$idx] needsLotCheck", expected.needsLotCheck, candidate.needsLotCheck)
                    }

                    "DIVIDEND" -> {
                        val draft = candidate.draft as LedgerDraft.DividendDraft
                        assertEquals("${testCase.id}[$idx] symbol", expected.stockSymbol, draft.stockSymbol)
                        assertEquals("${testCase.id}[$idx] exDate", expected.exDate, draft.exDate?.toString())
                        assertEquals("${testCase.id}[$idx] payDate", expected.payDate, draft.payDate?.toString())
                        assertBigDecimalEquals(expected.cashPerShare, draft.cashPerShare, "${testCase.id}[$idx] cashPerShare")
                        assertBigDecimalEquals(expected.heldShares, draft.heldShares, "${testCase.id}[$idx] heldShares")
                        assertBigDecimalEquals(expected.nhiFee ?: "0", draft.nhiFee ?: BigDecimal.ZERO, "${testCase.id}[$idx] nhiFee")
                        assertBigDecimalEquals(expected.remittanceFee ?: "0", draft.remittanceFee ?: BigDecimal.ZERO, "${testCase.id}[$idx] remittanceFee")
                    }

                    else -> error("Unexpected kind ${expected.kind} in ${testCase.id}")
                }
            }
        }
    }

    @Test
    fun parse_withOnDeviceLlmPreferred_usesLlmWhenNumericCheckPasses() = runTest {
        val fakeEngine = FakeOnDeviceLlmEngine(
            responseJson = """
                {
                  "status": "OK",
                  "items": [
                    {
                      "kind": "TRADE",
                      "stockSymbol": "2330",
                      "tradeType": "BUY_CASH",
                      "shares": "1000",
                      "price": "1050",
                      "date": "2026-12-02",
                      "needsLotCheck": false
                    }
                  ]
                }
            """.trimIndent(),
        )
        val parser = StatementImportParserUseCase(fakeEngine)
        val ocrInput = "2026/12/02 台積電 2330 現股買進 1,000股 成交價 1,050.00"

        val outcome = parser.parse(
            rawOcrText = ocrInput,
            referenceToday = LocalDate.of(2026, 12, 2),
            useOnDeviceLlm = true,
            preferredModel = dummyModel,
            preferLlmOverRules = true,
        )

        assertTrue(fakeEngine.loadCalled)
        assertTrue(fakeEngine.generateCalled)
        assertEquals(StatementParseSource.ON_DEVICE_LLM, outcome.source)
        assertEquals(1, outcome.candidates.size)
        val trade = outcome.candidates.single().draft as LedgerDraft.TradeDraft
        assertEquals("2330", trade.stockSymbol)
        assertEquals(0, BigDecimal("1050").compareTo(trade.price))
    }

    @Test
    fun parse_whenLlmHallucinatesPrice_failClosesToRules() = runTest {
        val fakeEngine = FakeOnDeviceLlmEngine(
            responseJson = """
                {
                  "status": "OK",
                  "items": [
                    {
                      "kind": "TRADE",
                      "stockSymbol": "2330",
                      "tradeType": "BUY_CASH",
                      "shares": "1000",
                      "price": "9999",
                      "date": "2026-12-02",
                      "needsLotCheck": false
                    }
                  ]
                }
            """.trimIndent(),
        )
        val parser = StatementImportParserUseCase(fakeEngine)
        val ocrInput = "2026/12/02 台積電 2330 現股買進 1,000股 成交價 1,050.00"

        val outcome = parser.parse(
            rawOcrText = ocrInput,
            referenceToday = LocalDate.of(2026, 12, 2),
            useOnDeviceLlm = true,
            preferredModel = dummyModel,
            preferLlmOverRules = true,
        )

        assertTrue(fakeEngine.generateCalled)
        assertEquals(StatementParseSource.RULE_BASED, outcome.source)
        assertTrue(outcome.warnings.any { it.contains("數字一致核對") })
        val trade = outcome.candidates.single().draft as LedgerDraft.TradeDraft
        assertEquals(0, BigDecimal("1050").compareTo(trade.price))
    }

    @Test
    fun parse_dayTradeShortSellTextAndLlmResponse_bothRejected() = runTest {
        val parserWithoutLlm = StatementImportParserUseCase()
        val keywordOutcome = parserWithoutLlm.parse(
            rawOcrText = "2026/12/02 2603 長榮 資券當沖 1,000股 210",
            useOnDeviceLlm = false,
        )
        assertEquals(LlmLedgerDraftMapper.REJECTION_DAY_TRADE_SHORT_SELL, keywordOutcome.rejectedReason)
        assertTrue(keywordOutcome.candidates.isEmpty())

        val fakeRejectEngine = FakeOnDeviceLlmEngine(
            responseJson = """
                {
                  "status": "OK",
                  "items": [
                    {
                      "kind": "TRADE",
                      "stockSymbol": "2603",
                      "tradeType": "DAY_TRADE_SHORT_SELL",
                      "shares": "1000",
                      "price": "210",
                      "date": "2026-12-02"
                    }
                  ]
                }
            """.trimIndent(),
        )
        val parserWithLlm = StatementImportParserUseCase(fakeRejectEngine)
        val llmRejectOutcome = parserWithLlm.parse(
            rawOcrText = "無法直接以規則判別的模糊成交片段 2603 1000 210",
            useOnDeviceLlm = true,
            preferredModel = dummyModel,
            preferLlmOverRules = true,
        )
        assertEquals(LlmLedgerDraftMapper.REJECTION_DAY_TRADE_SHORT_SELL, llmRejectOutcome.rejectedReason)
        assertTrue(llmRejectOutcome.candidates.isEmpty())
    }

    @Test
    fun parse_duplicateTradeAndDividend_markedUncheckedByDefault() = runTest {
        val parser = StatementImportParserUseCase()

        val existingTx = Transaction(
            id = 10L,
            accountId = 1L,
            stockSymbol = "2330",
            stockName = "台積電",
            tradeType = TradeType.BUY_CASH,
            shares = BigDecimal("1000.00"),
            price = BigDecimal("1050.00"),
            fee = BigDecimal("448"),
            tax = BigDecimal.ZERO,
            netAmount = BigDecimal("1050448"),
            date = LocalDate.of(2026, 12, 2),
        )
        val txOutcome = parser.parse(
            rawOcrText = "2026/12/02 台積電 2330 現股買進 1,000股 成交價 1,050.00",
            existingTransactions = listOf(existingTx),
        )
        val txCandidate = txOutcome.candidates.single()
        assertTrue(txCandidate.isSuspectedDuplicate)
        assertFalse(txCandidate.selected)
        assertNotNull(txCandidate.duplicateHint)

        val existingDiv = Dividend(
            id = 20L,
            accountId = 1L,
            stockSymbol = "00878",
            stockName = "國泰永續高股息",
            exDate = LocalDate.of(2026, 11, 18),
            payDate = LocalDate.of(2026, 12, 12),
            cashPerShare = BigDecimal("0.550"),
            stockPerShare = BigDecimal.ZERO,
            heldShares = BigDecimal("10000"),
            nhiFee = BigDecimal.ZERO,
            remittanceFee = BigDecimal("10"),
            netCash = BigDecimal("5490"),
        )
        val divOutcome = parser.parse(
            rawOcrText = "收益分配發放通知書\n國泰永續高股息 (00878)\n除息交易日: 115/11/18 發放日期: 115/12/12\n持有股數: 10,000股\n每單位配發金額: 0.55元",
            existingDividends = listOf(existingDiv),
        )
        val divCandidate = divOutcome.candidates.single()
        assertTrue(divCandidate.isSuspectedDuplicate)
        assertFalse(divCandidate.selected)
    }

    @Test
    fun parse_cathayMbrokerRealOcrWithTyposAndWrappedName_extracts00685LSellCash() = runTest {
        val parser = StatementImportParserUseCase()
        val realCathayOcr = """
            13:49 • .. VPN .I78
            个帳務 8888 5860647 V
            證券 期權 複委託
            |對帳單 交割款 已實現 維:
            Q篩選關出一
            日期|股名|成交服數 |淨收付
            群益臺灣
            2026/11/30 加樓正2 1,000 8,739
            現責
            成交單價8.75 成交慎金8,750
            手鎮費3 交易稅 8
            稅款 委託書號A5448
            幣別 台幣 備註
            元大台
            淨收付金額 64,276 台計
            自選 報價 下單 帳務 更多
        """.trimIndent()

        val outcome = parser.parse(
            rawOcrText = realCathayOcr,
            useOnDeviceLlm = false,
        )

        assertNull("Should not reject normal statement: ${outcome.rejectedReason}", outcome.rejectedReason)
        assertEquals(StatementParseSource.RULE_BASED, outcome.source)
        assertEquals(1, outcome.candidates.size)

        val candidate = outcome.candidates.single()
        val trade = candidate.draft as LedgerDraft.TradeDraft
        assertEquals("00685L", trade.stockSymbol)
        assertEquals(TradeType.SELL_CASH, trade.tradeType)
        assertBigDecimalEquals("1000", trade.shares, "shares")
        assertBigDecimalEquals("8.75", trade.price, "price")
        assertEquals(LocalDate.of(2026, 11, 30), trade.date)
        assertTrue(candidate.needsLotCheck)
    }

    @Test
    fun parse_llmBareRejectedOnNormalStatement_doesNotShowFalseDayTradeRejection() = runTest {
        val bareRejectedEngine = FakeOnDeviceLlmEngine(
            responseJson = """{"status":"REJECTED","items":[]}""",
        )
        val parser = StatementImportParserUseCase(bareRejectedEngine)
        val realCathayOcr = """
            群益臺灣
            2026/11/30 加樓正2 1,000 8,739
            現責
            成交單價8.75 成交慎金8,750
        """.trimIndent()

        val outcome = parser.parse(
            rawOcrText = realCathayOcr,
            useOnDeviceLlm = true,
            preferredModel = dummyModel,
            preferLlmOverRules = true,
        )

        assertNull("Bare REJECTED without day-trade short cue must not reject", outcome.rejectedReason)
        assertEquals(StatementParseSource.RULE_BASED, outcome.source)
        assertEquals(1, outcome.candidates.size)
        val trade = outcome.candidates.single().draft as LedgerDraft.TradeDraft
        assertEquals("00685L", trade.stockSymbol)
    }

    @Test
    fun parse_cathayMbrokerRealOcrWithSimplifiedZe_extracts00685LSellCash() = runTest {
        val parser = StatementImportParserUseCase()
        // 完整重現實機 ML Kit 辨識輸出：含簡體「現责」(U+8D23) 與帳號列「个帳 8888 5860647 V」
        val realCathayWithSimplifiedZe = """
            13:47 VPN B.l9
            个帳 8888 5860647 V
            證券 期權 複委託
            |對帳單 交割款 已實現 維:
            Q篩選關出一
            日期|股名|成交服數 |淨收付
            群益臺灣
            2026/11/30 加樓正2 1,000 8,739
            現责
            成交單價8.75 成交慎金8,750
            手鎮費3 交易稅 8
            稅款 委託書號A5448
            幣別 台幣 備註
            元大台
            淨收付金額 64,27 台計
            自選 報價 下單 帳務 更多
        """.trimIndent()

        // 模擬完整股票目錄中可能出現的短字誤撞候選，仍應優先命中 00685L 群益臺灣加權正2
        val catalogWithDecoy = LedgerIntentParser.defaultCatalog() + StockLookupEntry("9999", "台幣")
        val outcome = parser.parse(
            rawOcrText = realCathayWithSimplifiedZe,
            catalog = catalogWithDecoy,
            useOnDeviceLlm = false,
        )

        assertNull("Should not reject normal statement: ${outcome.rejectedReason}", outcome.rejectedReason)
        assertEquals(StatementParseSource.RULE_BASED, outcome.source)
        assertEquals(1, outcome.candidates.size)

        val candidate = outcome.candidates.single()
        val trade = candidate.draft as LedgerDraft.TradeDraft
        assertEquals("00685L", trade.stockSymbol)
        assertEquals(TradeType.SELL_CASH, trade.tradeType)
        assertBigDecimalEquals("1000", trade.shares, "shares")
        assertBigDecimalEquals("8.75", trade.price, "price")
        assertEquals(LocalDate.of(2026, 11, 30), trade.date)
        assertTrue(candidate.needsLotCheck)
    }

    @Test
    fun parse_missingDecimalPointInPrice_healsUsingGrossAmountAndFlagsDuplicate() = runTest {
        val parser = StatementImportParserUseCase()
        val ocrDroppedDecimal = """
            14:29 个 目*必,三35
            个帳務 8888 5860647 v
            證券 期權 複委託
            |對帳單 交割款 已實現 維:
            Q篩選關出一
            日期|股名|成交股數 |淨收付
            群益臺灣
            2026/11/23 加權正2 1,000 7171
            現责
            成交單價 718 成交價金7180
            手續費 2 交易稅 7
            稅款 委託書號bp518
            幣別 台幣 備註
            淨收付全顏 64,276 合計
            自選 報價 下單 帳務 更多
        """.trimIndent()

        val existingTx = Transaction(
            id = 30L,
            accountId = 1L,
            stockSymbol = "00685L",
            stockName = "群益臺灣加權正2",
            tradeType = TradeType.SELL_CASH,
            shares = BigDecimal("4000"),
            price = BigDecimal("7.18"),
            fee = BigDecimal("8"),
            tax = BigDecimal("28"),
            netAmount = BigDecimal("28684"),
            date = LocalDate.of(2026, 11, 23),
        )

        val outcome = parser.parse(
            rawOcrText = ocrDroppedDecimal,
            existingTransactions = listOf(existingTx),
            useOnDeviceLlm = false,
        )

        assertNull(outcome.rejectedReason)
        assertEquals(1, outcome.candidates.size)
        val candidate = outcome.candidates.single()
        val trade = candidate.draft as LedgerDraft.TradeDraft
        assertEquals("00685L", trade.stockSymbol)
        assertBigDecimalEquals("1000", trade.shares, "shares")
        assertBigDecimalEquals("7.18", trade.price, "price")
        assertTrue(candidate.isSuspectedDuplicate)
        assertFalse(candidate.selected)
        assertTrue(candidate.duplicateHint?.contains("7.18") == true)
    }

    @Test
    fun parse_mergedFillSameDaySamePrice_flagsSuspectedDuplicateAndUnchecks() = runTest {
        val parser = StatementImportParserUseCase()
        val ocrMergedFill = """
            14:25 *以,川36
            个帳 8888 5860647 V
            證券 期權 複委託
            |對帳單 交割款 已實現 維:
            篩選 雨出 匯出
            日期|股名|成交股數 |淨收付
            群益臺灣
            2026/11/24 加桂正2 2,000 17197
            現责
            成交單價 8.61 成交償金17220
            手續費 6 交易稅 17
            稅款 |委託書號AB816
            幣別 台幣 |備註
            H¥上册
            淨收付金額 64,276 合計
            自選 報價 下單 帳務 更多
        """.trimIndent()

        val existingMergedTx = Transaction(
            id = 31L,
            accountId = 1L,
            stockSymbol = "00685L",
            stockName = "群益臺灣加權正2",
            tradeType = TradeType.SELL_CASH,
            shares = BigDecimal("3000"),
            price = BigDecimal("8.61"),
            fee = BigDecimal("10"),
            tax = BigDecimal("25"),
            netAmount = BigDecimal("25795"),
            date = LocalDate.of(2026, 11, 24),
        )

        val outcome = parser.parse(
            rawOcrText = ocrMergedFill,
            existingTransactions = listOf(existingMergedTx),
            useOnDeviceLlm = false,
        )

        assertNull(outcome.rejectedReason)
        assertEquals(1, outcome.candidates.size)
        val candidate = outcome.candidates.single()
        val trade = candidate.draft as LedgerDraft.TradeDraft
        assertEquals("00685L", trade.stockSymbol)
        assertBigDecimalEquals("2000", trade.shares, "shares")
        assertBigDecimalEquals("8.61", trade.price, "price")
        assertTrue(candidate.isSuspectedDuplicate)
        assertFalse(candidate.selected)
        assertTrue(candidate.duplicateHint?.contains("3000") == true)
    }

    @Test
    fun parse_cathayStatementScreenshot1WithPartialCollapsedCardAndXianJiaTypo_extractsBuyCash() = runTest {
        val parser = StatementImportParserUseCase()
        val screenshot1Ocr = """
            20:38 A l 4G 75
            帳務
            總覽 台股 海外股票 海外債券 境外 SN
            成交 |庫存 對帳單 交割款 已實
            Y全部買賣別 |本月
            2026年
            T三至/EEFr
            成交服數 1,000 v
            淨收付金額 -9,303
            賈賣別 現賈
            00685L 12/02
            群益臺灣加檯正 2
            成交服數 1,000
            淨收付金額 -8,983
            買賣別 現賈
            成交價 8.98
            成本 8,980
            手鎮費 3
            交易稅
            稅款
            委託畫號 bE466
            行情 選股 定期投資 下單 帳務 我的
        """.trimIndent()

        val outcome = parser.parse(
            rawOcrText = screenshot1Ocr,
            referenceToday = LocalDate.of(2026, 12, 4),
            useOnDeviceLlm = false,
        )

        assertNull("Should not reject normal statement: ${outcome.rejectedReason}", outcome.rejectedReason)
        assertEquals(StatementParseSource.RULE_BASED, outcome.source)
        assertEquals(1, outcome.candidates.size)

        val candidate = outcome.candidates.single()
        val trade = candidate.draft as LedgerDraft.TradeDraft
        assertEquals("00685L", trade.stockSymbol)
        assertEquals(TradeType.BUY_CASH, trade.tradeType)
        assertBigDecimalEquals("1000", trade.shares, "shares")
        assertBigDecimalEquals("8.98", trade.price, "price")
        assertEquals(LocalDate.of(2026, 12, 2), trade.date)
        assertFalse(candidate.needsLotCheck)
    }

    @Test
    fun parse_cathayStatementScreenshot2WithChengJiaoChangTypo_extractsBuyCash() = runTest {
        val parser = StatementImportParserUseCase()
        val screenshot2Ocr = """
            20:34 A l 4G 76
            帳務
            總覽 台股 海外股票 海外債券 境外 SN
            證券-敦南二分公司3290454
            成交 庫存 對帳單 交割款 已實
            了 全部買賣別 本月
            對帳單明細 D匯出
            2026年
            00685L 12/02
            群益臺灣加樓正2
            成交服數 1,000
            淨收付金額 -9,303
            買賣別 現買
            成交償 9.3
            成本 9,300
            手鎖費 3
            交易稅
            稅款
            委記書號 aJ531
            行情 選股 定期投資 下單 帳務 我的
        """.trimIndent()

        val outcome = parser.parse(
            rawOcrText = screenshot2Ocr,
            referenceToday = LocalDate.of(2026, 12, 4),
            useOnDeviceLlm = false,
        )

        assertNull("Should not reject normal statement: ${outcome.rejectedReason}", outcome.rejectedReason)
        assertEquals(StatementParseSource.RULE_BASED, outcome.source)
        assertEquals(1, outcome.candidates.size)

        val candidate = outcome.candidates.single()
        val trade = candidate.draft as LedgerDraft.TradeDraft
        assertEquals("00685L", trade.stockSymbol)
        assertEquals(TradeType.BUY_CASH, trade.tradeType)
        assertBigDecimalEquals("1000", trade.shares, "shares")
        assertBigDecimalEquals("9.3", trade.price, "price")
        assertEquals(LocalDate.of(2026, 12, 2), trade.date)
        assertFalse(candidate.needsLotCheck)
    }

    @Test
    fun parse_twoExpandedCathayCardsInOneScreenshot_extractsBothCleanly() = runTest {
        val parser = StatementImportParserUseCase()
        val twoExpandedCards = """
            2026年
            00685L 12/02
            群益臺灣加權正2
            成交股數 1,000
            淨收付金額 -9,303
            買賣別 現買
            成交價 9.3
            成本 9,300
            手續費 3
            00685L 12/02
            群益臺灣加權正2
            成交股數 1,000
            淨收付金額 -8,983
            買賣別 現買
            成交價 8.98
            成本 8,980
            手續費 3
        """.trimIndent()

        val outcome = parser.parse(
            rawOcrText = twoExpandedCards,
            referenceToday = LocalDate.of(2026, 12, 4),
            useOnDeviceLlm = false,
        )

        assertNull(outcome.rejectedReason)
        assertEquals(2, outcome.candidates.size)
        val first = outcome.candidates[0].draft as LedgerDraft.TradeDraft
        val second = outcome.candidates[1].draft as LedgerDraft.TradeDraft
        assertBigDecimalEquals("9.3", first.price, "first price")
        assertBigDecimalEquals("8.98", second.price, "second price")
        assertEquals(LocalDate.of(2026, 12, 2), first.date)
        assertEquals(LocalDate.of(2026, 12, 2), second.date)
    }

    @Test
    fun parse_expandedCardAboveCollapsedCardWithDifferentShares_doesNotOverwriteShares() = runTest {
        val parser = StatementImportParserUseCase()
        val expandedThenCollapsed = """
            2026年
            00685L 12/02
            群益臺灣加權正2
            成交股數 1,000
            淨收付金額 -8,983
            買賣別 現買
            成交價 8.98
            成本 8,980
            手續費 3
            00685L 12/01
            群益臺灣加權正2
            成交股數 2,000
            淨收付金額 -17,500
            買賣別 現買
        """.trimIndent()

        val outcome = parser.parse(
            rawOcrText = expandedThenCollapsed,
            referenceToday = LocalDate.of(2026, 12, 4),
            useOnDeviceLlm = false,
        )

        assertNull(outcome.rejectedReason)
        assertEquals(1, outcome.candidates.size)
        val trade = outcome.candidates.single().draft as LedgerDraft.TradeDraft
        assertBigDecimalEquals("1000", trade.shares, "shares")
        assertBigDecimalEquals("8.98", trade.price, "price")
        assertEquals(LocalDate.of(2026, 12, 2), trade.date)
    }

    @Test
    fun parse_garbledPriceLabelWithCostAndShares_derivesPriceFromCost() = runTest {
        val parser = StatementImportParserUseCase()
        val garbledPriceOcr = """
            2026年
            00685L 12/02
            群益臺灣加權正2
            成交股數 1,000
            淨收付金額 -9,303
            買賣別 現買
            成文X 9.3
            成本 9,300
            手續費 3
        """.trimIndent()

        val outcome = parser.parse(
            rawOcrText = garbledPriceOcr,
            referenceToday = LocalDate.of(2026, 12, 4),
            useOnDeviceLlm = false,
        )

        assertNull(outcome.rejectedReason)
        assertEquals(1, outcome.candidates.size)
        val trade = outcome.candidates.single().draft as LedgerDraft.TradeDraft
        assertEquals(TradeType.BUY_CASH, trade.tradeType)
        assertBigDecimalEquals("1000", trade.shares, "shares")
        assertBigDecimalEquals("9.3", trade.price, "price")
    }

    @Test
    fun parse_buyMisreadAsSellWithNegativeNetAmountAndCost_correctsToBuyCash() = runTest {
        val parser = StatementImportParserUseCase()
        val misreadSideOcr = """
            2026年
            00685L 12/02
            群益臺灣加權正2
            成交股數 1,000
            淨收付金額 -8,983
            買賣別 現賣
            成交價 8.98
            成本 8,980
            手續費 3
        """.trimIndent()

        val outcome = parser.parse(
            rawOcrText = misreadSideOcr,
            referenceToday = LocalDate.of(2026, 12, 4),
            useOnDeviceLlm = false,
        )

        assertNull(outcome.rejectedReason)
        assertEquals(1, outcome.candidates.size)
        val candidate = outcome.candidates.single()
        val trade = candidate.draft as LedgerDraft.TradeDraft
        assertEquals(TradeType.BUY_CASH, trade.tradeType)
        assertFalse(candidate.needsLotCheck)
    }

    @Test
    fun parse_onDeviceLlmReceivesNormalizedChromeFilteredPromptAndOcrSystemPrompt() = runTest {
        val fakeEngine = FakeOnDeviceLlmEngine(
            responseJson = """
                {
                  "status": "OK",
                  "items": [
                    {
                      "kind": "TRADE",
                      "stockSymbol": "00685L",
                      "tradeType": "BUY_CASH",
                      "shares": "1000",
                      "price": "9.3",
                      "date": "2026-12-02"
                    }
                  ]
                }
            """.trimIndent(),
        )
        val parser = StatementImportParserUseCase(fakeEngine)
        val rawCathayOcr = """
            20:34 A l 4G 76
            帳務
            總覽 台股 海外股票 海外債券 境外 SN
            證券-敦南二分公司3290454
            2026年
            00685L 12/02
            群益臺灣加樓正2
            成交服數 1,000
            淨收付金額 -9,303
            買賣別 現賈
            成交償 9.3
            成本 9,300
            手鎖費 3
            行情 選股 定期投資 下單 帳務 我的
        """.trimIndent()

        val outcome = parser.parse(
            rawOcrText = rawCathayOcr,
            referenceToday = LocalDate.of(2026, 12, 4),
            useOnDeviceLlm = true,
            preferredModel = dummyModel,
            preferLlmOverRules = true,
        )

        assertEquals(StatementParseSource.ON_DEVICE_LLM, outcome.source)
        val req = fakeEngine.lastRequest
        assertNotNull(req)
        assertTrue(req!!.systemPrompt.contains("台灣券商成交單/股利通知書OCR解析器"))
        assertTrue(req.systemPrompt.contains("絕不可回傳REJECTED"))
        assertFalse(req.userPrompt.contains("總覽 台股 海外股票"))
        assertFalse(req.userPrompt.contains("行情 選股 定期投資"))
        assertTrue(req.userPrompt.contains("現買"))
        assertTrue(req.userPrompt.contains("成交價"))
    }
}
