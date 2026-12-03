package tw.com.investlife.data.ai

import android.os.Debug
import tw.com.investlife.domain.ai.LlmBackendPreference
import tw.com.investlife.domain.ai.LlmBenchmarkCaseOutcome
import tw.com.investlife.domain.ai.LlmBenchmarkProgress
import tw.com.investlife.domain.ai.LlmBenchmarkReport
import tw.com.investlife.domain.ai.LlmEngineState
import tw.com.investlife.domain.ai.LlmGenerationRequest
import tw.com.investlife.domain.ai.LlmLedgerDraftMapper
import tw.com.investlife.domain.ai.LlmLedgerMapResult
import tw.com.investlife.domain.ai.LlmLedgerPromptBuilder
import tw.com.investlife.domain.ai.LlmResponseFormat
import tw.com.investlife.domain.ai.OnDeviceLlmEngine
import tw.com.investlife.domain.ai.OnDeviceModelInfo
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.util.runSuspendCatching
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 端側模型離線基準測試服務（對應 P8-0 POCO F7 Ultra 四項決策門檻）：
 * 1. JSON 全欄位正確率 ≥ 90%
 * 2. 首字延遲（TTFT）≤ 2000 ms
 * 3. 連續推論 10 次後 TPS 下降 ≤ 30%
 * 4. 記憶體峰值 ≤ 4096 MB
 */
@Singleton
class OnDeviceLlmBenchmarkService internal constructor(
    private val engine: OnDeviceLlmEngine,
    private val memorySamplerMb: () -> BigDecimal,
) {

    @Inject
    constructor(
        engine: OnDeviceLlmEngine,
    ) : this(
        engine = engine,
        memorySamplerMb = {
            val memInfo = Debug.MemoryInfo()
            Debug.getMemoryInfo(memInfo)
            val totalPssKb = memInfo.totalPss.toLong().coerceAtLeast(0L)
            BigDecimal(totalPssKb).divide(KB_PER_MB, 1, RoundingMode.HALF_UP)
        },
    )

    internal data class BenchmarkCaseSpec(
        val id: String,
        val input: String,
        val allowOcrZeroCorrection: Boolean = false,
        val expectedKind: String,
        val expectedSymbol: String? = null,
        val expectedTradeType: TradeType? = null,
        val expectedCashFlowType: CashFlowType? = null,
        val expectedQuantityOrAmount: BigDecimal,
        val expectedPrice: BigDecimal? = null,
        val expectedDate: LocalDate,
    )

    suspend fun runBenchmark(
        model: OnDeviceModelInfo,
        backend: LlmBackendPreference = LlmBackendPreference.AUTO_GPU_FALLBACK_CPU,
        onProgress: (LlmBenchmarkProgress) -> Unit = {},
    ): Result<LlmBenchmarkReport> = runSuspendCatching {
        val totalSteps = BENCHMARK_CASES.size + 1
        var peakMemoryMb = memorySamplerMb()

        val currentState = engine.state.value
        val needsLoad = currentState !is LlmEngineState.Ready || currentState.modelPath != model.absolutePath
        if (needsLoad) {
            onProgress(LlmBenchmarkProgress(0, totalSteps, "載入模型：${model.fileName}"))
            engine.load(
                modelPath = model.absolutePath,
                modelName = model.fileName,
                backend = backend,
            ).getOrThrow()
            peakMemoryMb = maxOfBd(peakMemoryMb, memorySamplerMb())
        }

        val systemPrompt = LlmLedgerPromptBuilder.buildLedgerSystemPrompt(REFERENCE_TODAY)

        // 1 次暖機推論（不計入指標）
        onProgress(LlmBenchmarkProgress(1, totalSteps, "暖機推論中…"))
        engine.generate(
            LlmGenerationRequest(
                systemPrompt = systemPrompt,
                userPrompt = LlmLedgerPromptBuilder.buildLedgerUserPrompt(
                    rawInput = "今天 2330 現買 1000 股 1050",
                    candidateCatalogHint = CANDIDATE_CATALOG_HINT,
                ),
                responseFormat = LlmResponseFormat.JSON,
                jsonSchema = LlmLedgerPromptBuilder.LEDGER_RESPONSE_JSON_SCHEMA,
                enableThinking = false,
                temperature = 0.0,
                topK = 1,
                topP = 1.0,
            ),
        ).getOrThrow()
        peakMemoryMb = maxOfBd(peakMemoryMb, memorySamplerMb())

        // 連續 10 次壓力推論
        val outcomes = mutableListOf<LlmBenchmarkCaseOutcome>()
        var lastActiveBackend = (engine.state.value as? LlmEngineState.Ready)?.activeBackend ?: "CPU"

        for ((index, spec) in BENCHMARK_CASES.withIndex()) {
            onProgress(
                LlmBenchmarkProgress(
                    currentStep = index + 2,
                    totalSteps = totalSteps,
                    phaseLabel = "推論 ${spec.id}（${index + 1}/${BENCHMARK_CASES.size}）",
                ),
            )
            val genResult = engine.generate(
                LlmGenerationRequest(
                    systemPrompt = systemPrompt,
                    userPrompt = LlmLedgerPromptBuilder.buildLedgerUserPrompt(
                        rawInput = spec.input,
                        candidateCatalogHint = CANDIDATE_CATALOG_HINT,
                    ),
                    responseFormat = LlmResponseFormat.JSON,
                    jsonSchema = LlmLedgerPromptBuilder.LEDGER_RESPONSE_JSON_SCHEMA,
                    enableThinking = false,
                    temperature = 0.0,
                    topK = 1,
                    topP = 1.0,
                ),
            ).getOrThrow()

            lastActiveBackend = genResult.activeBackend
            peakMemoryMb = maxOfBd(peakMemoryMb, memorySamplerMb())

            val mapped = LlmLedgerDraftMapper.mapAndVerify(
                rawInput = spec.input,
                rawLlmOutput = genResult.text,
                allowOcrZeroCorrection = spec.allowOcrZeroCorrection,
                defaultDate = REFERENCE_TODAY,
            )
            val mismatchReason = evaluateOutcome(spec, mapped)
            outcomes += LlmBenchmarkCaseOutcome(
                caseId = spec.id,
                passed = mismatchReason == null,
                ttftMillis = genResult.ttftMillis,
                tokensPerSecond = genResult.tokensPerSecond,
                errorReason = mismatchReason,
                rawOutputPreview = genResult.text.replace('\n', ' ').take(160),
            )
        }

        val passedCount = outcomes.count { it.passed }
        val totalCount = outcomes.size
        val accuracyPercent = BigDecimal(passedCount * 100)
            .divide(BigDecimal(totalCount), 1, RoundingMode.HALF_UP)

        val sortedTtfts = outcomes.map { it.ttftMillis }.sorted()
        val medianTtft = sortedTtfts[sortedTtfts.size / 2]
        val p90Index = ((sortedTtfts.size - 1) * 9) / 10
        val p90Ttft = sortedTtfts[p90Index]

        val baselineTps = outcomes.take(2).map { it.tokensPerSecond }
            .fold(BigDecimal.ZERO, BigDecimal::add)
            .divide(BigDecimal(2), 2, RoundingMode.HALF_UP)
        val tailTps = outcomes.takeLast(2).map { it.tokensPerSecond }
            .fold(BigDecimal.ZERO, BigDecimal::add)
            .divide(BigDecimal(2), 2, RoundingMode.HALF_UP)

        val degradationPercent = if (baselineTps.signum() > 0) {
            val drop = baselineTps.subtract(tailTps).max(BigDecimal.ZERO)
            drop.multiply(HUNDRED).divide(baselineTps, 1, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }

        val passedAccuracyGate = accuracyPercent.compareTo(GATE_MIN_ACCURACY_PERCENT) >= 0
        val passedTtftGate = medianTtft <= GATE_MAX_TTFT_MILLIS
        val passedTpsDegradationGate = degradationPercent.compareTo(GATE_MAX_TPS_DEGRADATION_PERCENT) <= 0
        val passedMemoryGate = peakMemoryMb.compareTo(GATE_MAX_MEMORY_MB) <= 0

        LlmBenchmarkReport(
            modelName = model.fileName,
            activeBackend = lastActiveBackend,
            totalCases = totalCount,
            passedCases = passedCount,
            jsonAccuracyPercent = accuracyPercent,
            medianTtftMillis = medianTtft,
            p90TtftMillis = p90Ttft,
            baselineTps = baselineTps,
            tailTps = tailTps,
            tpsDegradationPercent = degradationPercent,
            peakMemoryMb = peakMemoryMb,
            passedAccuracyGate = passedAccuracyGate,
            passedTtftGate = passedTtftGate,
            passedTpsDegradationGate = passedTpsDegradationGate,
            passedMemoryGate = passedMemoryGate,
            allGatesPassed = passedAccuracyGate && passedTtftGate && passedTpsDegradationGate && passedMemoryGate,
            outcomes = outcomes,
        )
    }

    private fun evaluateOutcome(spec: BenchmarkCaseSpec, mapped: LlmLedgerMapResult): String? {
        if (mapped !is LlmLedgerMapResult.Success) {
            return when (mapped) {
                is LlmLedgerMapResult.NumericVerificationFailed ->
                    "數字核對失敗(${mapped.ungrounded.joinToString { it.fieldName }})"
                is LlmLedgerMapResult.NeedsClarification ->
                    "未完成釐清(${mapped.missingFields.joinToString()})"
                is LlmLedgerMapResult.Rejected -> "被拒(${mapped.reason})"
                is LlmLedgerMapResult.ParseError -> mapped.message
                is LlmLedgerMapResult.Success -> null
            }
        }
        val item = mapped.items.firstOrNull()?.draft ?: return "items 為空"
        return when (spec.expectedKind) {
            "TRADE" -> {
                val d = item as? LedgerDraft.TradeDraft ?: return "非 TRADE 草稿"
                when {
                    d.stockSymbol != spec.expectedSymbol -> "代號 ${d.stockSymbol} != ${spec.expectedSymbol}"
                    d.tradeType != spec.expectedTradeType -> "類型 ${d.tradeType} != ${spec.expectedTradeType}"
                    d.shares == null || d.shares.compareTo(spec.expectedQuantityOrAmount) != 0 ->
                        "股數 ${d.shares?.toPlainString()} != ${spec.expectedQuantityOrAmount.toPlainString()}"
                    spec.expectedPrice != null && (d.price == null || d.price.compareTo(spec.expectedPrice) != 0) ->
                        "價格 ${d.price?.toPlainString()} != ${spec.expectedPrice.toPlainString()}"
                    d.date != spec.expectedDate -> "日期 ${d.date} != ${spec.expectedDate}"
                    else -> null
                }
            }

            "CASH_FLOW" -> {
                val d = item as? LedgerDraft.CashFlowDraft ?: return "非 CASH_FLOW 草稿"
                when {
                    d.type != spec.expectedCashFlowType -> "類型 ${d.type} != ${spec.expectedCashFlowType}"
                    d.amount == null || d.amount.compareTo(spec.expectedQuantityOrAmount) != 0 ->
                        "金額 ${d.amount?.toPlainString()} != ${spec.expectedQuantityOrAmount.toPlainString()}"
                    d.date != spec.expectedDate -> "日期 ${d.date} != ${spec.expectedDate}"
                    else -> null
                }
            }

            else -> "未知預期類別"
        }
    }

    private fun maxOfBd(a: BigDecimal, b: BigDecimal): BigDecimal =
        if (a.compareTo(b) >= 0) a else b

    companion object {
        val REFERENCE_TODAY: LocalDate = LocalDate.of(2026, 12, 2)
        private val KB_PER_MB = BigDecimal(1024)
        private val HUNDRED = BigDecimal(100)

        private val GATE_MIN_ACCURACY_PERCENT = BigDecimal("90")
        private const val GATE_MAX_TTFT_MILLIS = 2000L
        private val GATE_MAX_TPS_DEGRADATION_PERCENT = BigDecimal("30")
        private val GATE_MAX_MEMORY_MB = BigDecimal("4096")

        private const val CANDIDATE_CATALOG_HINT =
            "2330 台積電, 2317 鴻海, 2454 聯發科, 2603 長榮, 00631L 元大台灣50正2, 0050 元大台灣50"

        internal val BENCHMARK_CASES: List<BenchmarkCaseSpec> = listOf(
            BenchmarkCaseSpec(
                id = "NL01",
                input = "今天早盤逢低撿了半張台積電，價格1045",
                expectedKind = "TRADE",
                expectedSymbol = "2330",
                expectedTradeType = TradeType.BUY_CASH,
                expectedQuantityOrAmount = BigDecimal("500"),
                expectedPrice = BigDecimal("1045"),
                expectedDate = LocalDate.of(2026, 12, 2),
            ),
            BenchmarkCaseSpec(
                id = "NL02",
                input = "把手上兩張鴻海趁反彈在212出清了，這禮拜一的事",
                expectedKind = "TRADE",
                expectedSymbol = "2317",
                expectedTradeType = TradeType.SELL_CASH,
                expectedQuantityOrAmount = BigDecimal("2000"),
                expectedPrice = BigDecimal("212"),
                expectedDate = LocalDate.of(2026, 11, 30),
            ),
            BenchmarkCaseSpec(
                id = "NL04",
                input = "昨天在1315幫自己加碼300股聯發科",
                expectedKind = "TRADE",
                expectedSymbol = "2454",
                expectedTradeType = TradeType.BUY_CASH,
                expectedQuantityOrAmount = BigDecimal("300"),
                expectedPrice = BigDecimal("1315"),
                expectedDate = LocalDate.of(2026, 12, 1),
            ),
            BenchmarkCaseSpec(
                id = "NL06",
                input = "剛剛從薪轉戶匯了8萬塊到證券交割戶準備買股",
                expectedKind = "CASH_FLOW",
                expectedCashFlowType = CashFlowType.ADD_CAPITAL,
                expectedQuantityOrAmount = BigDecimal("80000"),
                expectedDate = LocalDate.of(2026, 12, 2),
            ),
            BenchmarkCaseSpec(
                id = "NL09",
                input = "今天花了525000元承接500股台積電",
                expectedKind = "TRADE",
                expectedSymbol = "2330",
                expectedTradeType = TradeType.BUY_CASH,
                expectedQuantityOrAmount = BigDecimal("500"),
                expectedPrice = BigDecimal("1050"),
                expectedDate = LocalDate.of(2026, 12, 2),
            ),
            BenchmarkCaseSpec(
                id = "NL15",
                input = "昨天溶資買進台雞電一張一千零五十塊",
                expectedKind = "TRADE",
                expectedSymbol = "2330",
                expectedTradeType = TradeType.BUY_MARGIN,
                expectedQuantityOrAmount = BigDecimal("1000"),
                expectedPrice = BigDecimal("1050"),
                expectedDate = LocalDate.of(2026, 12, 1),
            ),
            BenchmarkCaseSpec(
                id = "NL16",
                input = "前天溶券放空常榮兩章成交價二一零",
                expectedKind = "TRADE",
                expectedSymbol = "2603",
                expectedTradeType = TradeType.SELL_SHORT,
                expectedQuantityOrAmount = BigDecimal("2000"),
                expectedPrice = BigDecimal("210"),
                expectedDate = LocalDate.of(2026, 11, 30),
            ),
            BenchmarkCaseSpec(
                id = "OCR01",
                input = "14:32 5G 84%\n2026/12/02 成交明細\n台積電 2330 現股買進\n成交股數: 1,000股 成交價: 1,050.00\n手續費: 448 應付金額: 1,050,448",
                expectedKind = "TRADE",
                expectedSymbol = "2330",
                expectedTradeType = TradeType.BUY_CASH,
                expectedQuantityOrAmount = BigDecimal("1000"),
                expectedPrice = BigDecimal("1050"),
                expectedDate = LocalDate.of(2026, 12, 2),
            ),
            BenchmarkCaseSpec(
                id = "OCR02",
                input = "國泰證券 交易對帳單\n日期 115/12/01\n標的: 鴻海(2317) 類別: 現賣\n數量 1,000 單價 215.00\n證交稅 645 手續費 86 淨收付 +214,269",
                expectedKind = "TRADE",
                expectedSymbol = "2317",
                expectedTradeType = TradeType.SELL_CASH,
                expectedQuantityOrAmount = BigDecimal("1000"),
                expectedPrice = BigDecimal("215"),
                expectedDate = LocalDate.of(2026, 12, 1),
            ),
            BenchmarkCaseSpec(
                id = "OCR08",
                input = "截圖辨識文字\n日期: 115/11/27\nO0631L 元大台灣5O正2\n買進 現股 1,OOO股 成交價 235.5O\n淨收付 -235,698",
                allowOcrZeroCorrection = true,
                expectedKind = "TRADE",
                expectedSymbol = "00631L",
                expectedTradeType = TradeType.BUY_CASH,
                expectedQuantityOrAmount = BigDecimal("1000"),
                expectedPrice = BigDecimal("235.5"),
                expectedDate = LocalDate.of(2026, 11, 27),
            ),
        )
    }
}
