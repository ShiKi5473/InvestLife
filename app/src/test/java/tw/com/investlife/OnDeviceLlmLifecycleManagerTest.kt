package tw.com.investlife

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.data.ai.OnDeviceLlmLifecycleManager
import tw.com.investlife.domain.ai.LlmBackendPreference
import tw.com.investlife.domain.ai.LlmEngineState
import tw.com.investlife.domain.ai.LlmGenerationRequest
import tw.com.investlife.domain.ai.LlmGenerationResult
import tw.com.investlife.domain.ai.OnDeviceLlmEngine
import java.math.BigDecimal

@OptIn(ExperimentalCoroutinesApi::class)
class OnDeviceLlmLifecycleManagerTest {

    private class FakeLlmEngine : OnDeviceLlmEngine {
        private val _state = MutableStateFlow<LlmEngineState>(LlmEngineState.Unloaded)
        override val state: StateFlow<LlmEngineState> = _state

        var loaded = false
        var unloadCount = 0

        override suspend fun load(
            modelPath: String,
            modelName: String,
            backend: LlmBackendPreference,
        ): Result<Unit> {
            loaded = true
            _state.value = LlmEngineState.Ready(modelName, modelPath, "CPU")
            return Result.success(Unit)
        }

        override suspend fun generate(request: LlmGenerationRequest): Result<LlmGenerationResult> =
            Result.success(
                LlmGenerationResult("{}", 100L, 200L, 10, BigDecimal("50.00"), "CPU"),
            )

        override suspend fun unload() {
            loaded = false
            unloadCount++
            _state.value = LlmEngineState.Unloaded
        }

        override fun isLoaded(): Boolean = loaded
    }

    @Test
    fun delayBounds_coercedBetween60And120Seconds() = runTest {
        val engine = FakeLlmEngine()
        val tooShort = OnDeviceLlmLifecycleManager(engine, this, unloadDelayMillis = 10_000L)
        val tooLong = OnDeviceLlmLifecycleManager(engine, this, unloadDelayMillis = 300_000L)
        assertEquals(60_000L, tooShort.unloadDelayMillis)
        assertEquals(120_000L, tooLong.unloadDelayMillis)
    }

    @Test
    fun backgrounded_unloadsAfterConfiguredDelay_unlessForegrounded() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val mgrScope = TestScope(dispatcher)
        val engine = FakeLlmEngine()
        engine.load("/tmp/m.litertlm", "m.litertlm")

        val manager = OnDeviceLlmLifecycleManager(
            engine = engine,
            scope = mgrScope,
            unloadDelayMillis = 90_000L,
        )

        // 進入背景 45 秒後回到前景 -> 不應 unload
        manager.onAppBackgrounded()
        runCurrent()
        assertTrue(manager.hasPendingUnload())
        advanceTimeBy(45_000L)
        runCurrent()
        assertTrue(engine.isLoaded())

        manager.onAppForegrounded()
        runCurrent()
        assertFalse(manager.hasPendingUnload())
        advanceTimeBy(60_000L)
        runCurrent()
        assertTrue(engine.isLoaded())
        assertEquals(0, engine.unloadCount)

        // 再次進入背景滿 90 秒 -> 自動釋放
        manager.onAppBackgrounded()
        runCurrent()
        advanceTimeBy(89_999L)
        runCurrent()
        assertTrue(engine.isLoaded())

        advanceTimeBy(1L)
        runCurrent()
        assertFalse(engine.isLoaded())
        assertEquals(1, engine.unloadCount)
    }
}
