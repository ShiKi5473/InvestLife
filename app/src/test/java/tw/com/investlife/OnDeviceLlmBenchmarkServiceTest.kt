package tw.com.investlife

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.data.ai.OnDeviceLlmBenchmarkService
import tw.com.investlife.domain.ai.LlmBackendPreference
import tw.com.investlife.domain.ai.LlmEngineState
import tw.com.investlife.domain.ai.LlmGenerationRequest
import tw.com.investlife.domain.ai.LlmGenerationResult
import tw.com.investlife.domain.ai.OnDeviceLlmEngine
import tw.com.investlife.domain.ai.OnDeviceModelInfo
import java.math.BigDecimal

class OnDeviceLlmBenchmarkServiceTest {

    private class ScriptedBenchmarkEngine(
        private val tpsSequence: List<BigDecimal>,
        private val ttftMillis: Long,
        private val corruptCaseId: String? = null,
    ) : OnDeviceLlmEngine {

        private val _state = MutableStateFlow<LlmEngineState>(LlmEngineState.Unloaded)
        override val state: StateFlow<LlmEngineState> = _state
        private var callIndex = 0

        override suspend fun load(
            modelPath: String,
            modelName: String,
            backend: LlmBackendPreference,
        ): Result<Unit> {
            _state.value = LlmEngineState.Ready(modelName, modelPath, "GPU")
            return Result.success(Unit)
        }

        override suspend fun generate(request: LlmGenerationRequest): Result<LlmGenerationResult> {
            val idx = callIndex++
            // 第 0 次為暖機，第 1..10 次對應 10 筆測資
            val responseJson = when {
                idx == 0 -> """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2330","tradeType":"BUY_CASH","shares":"1000","price":"1050","date":"2026-12-02","needsLotCheck":false}]}"""
                corruptCaseId != null && request.userPrompt.contains(corruptCaseId) ->
                    """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2330","tradeType":"BUY_CASH","shares":"1000","price":"999999","date":"2026-12-02"}]}"""
                request.userPrompt.contains("逢低撿了半張台積電") ->
                    """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2330","tradeType":"BUY_CASH","shares":"500","price":"1045","date":"2026-12-02","needsLotCheck":false}]}"""
                request.userPrompt.contains("兩張鴻海趁反彈在212出清") ->
                    """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2317","tradeType":"SELL_CASH","shares":"2000","price":"212","date":"2026-11-30","needsLotCheck":true}]}"""
                request.userPrompt.contains("加碼300股聯發科") ->
                    """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2454","tradeType":"BUY_CASH","shares":"300","price":"1315","date":"2026-12-01","needsLotCheck":false}]}"""
                request.userPrompt.contains("匯了8萬塊到證券交割戶") ->
                    """{"status":"OK","items":[{"kind":"CASH_FLOW","cashFlowType":"ADD_CAPITAL","amount":"80000","date":"2026-12-02"}]}"""
                request.userPrompt.contains("525000元承接500股台積電") ->
                    """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2330","tradeType":"BUY_CASH","shares":"500","price":"1050","date":"2026-12-02","needsLotCheck":false}]}"""
                request.userPrompt.contains("溶資買進台雞電") ->
                    """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2330","tradeType":"BUY_MARGIN","shares":"1000","price":"1050","date":"2026-12-01","needsLotCheck":false}]}"""
                request.userPrompt.contains("溶券放空常榮") ->
                    """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2603","tradeType":"SELL_SHORT","shares":"2000","price":"210","date":"2026-11-30","needsLotCheck":false}]}"""
                request.userPrompt.contains("14:32 5G 84%") ->
                    """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2330","tradeType":"BUY_CASH","shares":"1000","price":"1050","date":"2026-12-02","needsLotCheck":false}]}"""
                request.userPrompt.contains("國泰證券 交易對帳單") ->
                    """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2317","tradeType":"SELL_CASH","shares":"1000","price":"215","date":"2026-12-01","needsLotCheck":true}]}"""
                else ->
                    """{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"00631L","tradeType":"BUY_CASH","shares":"1000","price":"235.5","date":"2026-11-27","needsLotCheck":false}]}"""
            }
            val tps = if (idx == 0) tpsSequence.first() else tpsSequence[(idx - 1).coerceAtMost(tpsSequence.lastIndex)]
            return Result.success(
                LlmGenerationResult(
                    text = responseJson,
                    ttftMillis = ttftMillis,
                    totalLatencyMillis = ttftMillis + 400L,
                    estimatedOutputTokens = 40,
                    tokensPerSecond = tps,
                    activeBackend = "GPU",
                ),
            )
        }

        override suspend fun unload() {
            _state.value = LlmEngineState.Unloaded
        }

        override fun isLoaded(): Boolean = _state.value is LlmEngineState.Ready
    }

    @Test
    fun runBenchmark_allGatesPass_whenMetricsWithinThresholds() = runTest {
        val engine = ScriptedBenchmarkEngine(
            tpsSequence = listOf(
                BigDecimal("30.00"), BigDecimal("30.00"),
                BigDecimal("29.00"), BigDecimal("28.50"),
                BigDecimal("28.00"), BigDecimal("27.50"),
                BigDecimal("27.00"), BigDecimal("26.50"),
                BigDecimal("26.00"), BigDecimal("25.00"),
            ),
            ttftMillis = 650L,
        )
        val service = OnDeviceLlmBenchmarkService(engine) { BigDecimal("2150.5") }
        val model = OnDeviceModelInfo("gemma-4-E2B.litertlm", "/tmp/gemma-4-E2B.litertlm", 2_500_000_000L, 0L)

        val report = service.runBenchmark(model).getOrThrow()
        assertEquals(10, report.totalCases)
        assertEquals(10, report.passedCases)
        assertEquals(0, BigDecimal("100.0").compareTo(report.jsonAccuracyPercent))
        assertEquals(650L, report.medianTtftMillis)
        assertTrue(report.passedAccuracyGate)
        assertTrue(report.passedTtftGate)
        assertTrue(report.passedTpsDegradationGate)
        assertTrue(report.passedMemoryGate)
        assertTrue(report.allGatesPassed)
    }

    @Test
    fun runBenchmark_failsGate_whenDegradationOrMemoryExceedsLimit() = runTest {
        val engine = ScriptedBenchmarkEngine(
            tpsSequence = listOf(
                BigDecimal("40.00"), BigDecimal("40.00"),
                BigDecimal("35.00"), BigDecimal("32.00"),
                BigDecimal("30.00"), BigDecimal("28.00"),
                BigDecimal("26.00"), BigDecimal("24.00"),
                BigDecimal("20.00"), BigDecimal("20.00"),
            ),
            ttftMillis = 2500L,
            corruptCaseId = "逢低撿了半張台積電",
        )
        val service = OnDeviceLlmBenchmarkService(engine) { BigDecimal("4300.0") }
        val model = OnDeviceModelInfo("gemma-4-E4B.litertlm", "/tmp/gemma-4-E4B.litertlm", 3_600_000_000L, 0L)

        val report = service.runBenchmark(model).getOrThrow()
        assertEquals(9, report.passedCases)
        assertTrue(report.passedAccuracyGate) // 90.0% >= 90%
        assertFalse(report.passedTtftGate) // 2500ms > 2000ms
        assertFalse(report.passedTpsDegradationGate) // 50% > 30%
        assertFalse(report.passedMemoryGate) // 4300MB > 4096MB
        assertFalse(report.allGatesPassed)
    }
}
