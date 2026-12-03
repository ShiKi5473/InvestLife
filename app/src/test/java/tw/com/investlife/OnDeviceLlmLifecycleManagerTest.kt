package tw.com.investlife

import android.content.ComponentCallbacks2
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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

    private class FakeLlmEngine(
        private val unloadDelayMs: Long = 0L,
    ) : OnDeviceLlmEngine {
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
            if (unloadDelayMs > 0L) {
                delay(unloadDelayMs)
            }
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
        var fakeElapsedMs = 1_000L

        val manager = OnDeviceLlmLifecycleManager(
            engine = engine,
            scope = mgrScope,
            unloadDelayMillis = 90_000L,
            clockElapsedMillis = { fakeElapsedMs },
        )

        // 進入背景 45 秒後回到前景 -> 不應 unload
        manager.onAppBackgrounded()
        runCurrent()
        assertTrue(manager.hasPendingUnload())
        fakeElapsedMs += 45_000L
        advanceTimeBy(45_000L)
        runCurrent()
        assertTrue(engine.isLoaded())

        manager.onAppForegrounded()
        runCurrent()
        assertFalse(manager.hasPendingUnload())
        fakeElapsedMs += 60_000L
        advanceTimeBy(60_000L)
        runCurrent()
        assertTrue(engine.isLoaded())
        assertEquals(0, engine.unloadCount)

        // 再次進入背景滿 90 秒 -> 自動釋放
        manager.onAppBackgrounded()
        runCurrent()
        fakeElapsedMs += 89_999L
        advanceTimeBy(89_999L)
        runCurrent()
        assertTrue(engine.isLoaded())

        fakeElapsedMs += 1L
        advanceTimeBy(1L)
        runCurrent()
        assertFalse(engine.isLoaded())
        assertEquals(1, engine.unloadCount)
    }

    @Test
    fun appFreezer_pausedCoroutineDelay_unloadsImmediatelyOnForegroundAfter95Seconds() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val mgrScope = TestScope(dispatcher)
        val engine = FakeLlmEngine()
        engine.load("/tmp/m.litertlm", "m.litertlm")
        var fakeElapsedMs = 10_000L

        val manager = OnDeviceLlmLifecycleManager(
            engine = engine,
            scope = mgrScope,
            unloadDelayMillis = 90_000L,
            clockElapsedMillis = { fakeElapsedMs },
        )

        manager.onAppBackgrounded()
        runCurrent()
        assertTrue(engine.isLoaded())

        // 模擬 Android 16 App Freezer 凍結背景行程：elapsedRealtime 前進 95 秒，但協程排程完全沒推進
        fakeElapsedMs += 95_000L
        manager.onAppForegrounded()
        runCurrent()

        assertFalse(engine.isLoaded())
        assertEquals(1, engine.unloadCount)
    }

    @Test
    fun trimMemoryBackground_unloadsImmediately() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val mgrScope = TestScope(dispatcher)
        val engine = FakeLlmEngine()
        engine.load("/tmp/m.litertlm", "m.litertlm")

        val manager = OnDeviceLlmLifecycleManager(
            engine = engine,
            scope = mgrScope,
            unloadDelayMillis = 90_000L,
            clockElapsedMillis = { 1_000L },
        )

        manager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        runCurrent()

        assertFalse(engine.isLoaded())
        assertEquals(1, engine.unloadCount)
    }

    @Test
    fun foregroundDuringInFlightUnload_doesNotCancelUnloadOrLeaveStateReady() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val mgrScope = TestScope(dispatcher)
        val engine = FakeLlmEngine(unloadDelayMs = 500L)
        engine.load("/tmp/m.litertlm", "m.litertlm")
        var fakeElapsedMs = 1_000L

        val manager = OnDeviceLlmLifecycleManager(
            engine = engine,
            scope = mgrScope,
            unloadDelayMillis = 90_000L,
            clockElapsedMillis = { fakeElapsedMs },
        )

        manager.onAppBackgrounded()
        runCurrent()

        // 90 秒倒數到期並進入 async unload()，但尚未完成 close()
        fakeElapsedMs += 90_000L
        advanceTimeBy(90_000L)
        runCurrent()

        // 在 unload() 尚未完成期間切回前景：不可取消進行中的 unload() 或讓 state 卡在 Ready
        advanceTimeBy(100L)
        manager.onAppForegrounded()
        runCurrent()

        advanceTimeBy(600L)
        runCurrent()

        assertEquals(1, engine.unloadCount)
        assertFalse(engine.isLoaded())
        assertEquals(LlmEngineState.Unloaded, engine.state.value)
    }
}
