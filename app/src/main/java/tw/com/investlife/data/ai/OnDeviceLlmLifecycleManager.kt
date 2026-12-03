package tw.com.investlife.data.ai

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tw.com.investlife.domain.ai.LlmEngineState
import tw.com.investlife.domain.ai.OnDeviceLlmEngine
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Singleton

/**
 * 端側 LLM 記憶體生命週期管理器：
 * - App 進入背景後延遲 60–120 秒（預設 90 秒）自動呼叫 [OnDeviceLlmEngine.unload] 釋放記憶體。
 * - 若使用者在延遲期間返回前景，立即取消釋放排程。
 * - 任何 WorkManager Worker 一律不載入或觸發本管理器。
 */
@Singleton
class OnDeviceLlmLifecycleManager(
    private val engine: OnDeviceLlmEngine,
    private val scope: CoroutineScope,
    unloadDelayMillis: Long = DEFAULT_UNLOAD_DELAY_MS,
    private val clockElapsedMillis: () -> Long = {
        runCatching { SystemClock.elapsedRealtime() }.getOrElse { System.nanoTime() / 1_000_000L }
    },
) {

    val unloadDelayMillis: Long = unloadDelayMillis.coerceIn(MIN_UNLOAD_DELAY_MS, MAX_UNLOAD_DELAY_MS)

    private val lock = Any()
    private var pendingUnloadJob: Job? = null
    private var backgroundedAtElapsedMs: Long? = null
    private val startedActivities = AtomicInteger(0)

    private fun hasActiveOrPendingModel(): Boolean =
        engine.isLoaded() ||
            engine.state.value is LlmEngineState.Ready ||
            engine.state.value is LlmEngineState.Loading ||
            engine.state.value is LlmEngineState.Running

    private fun triggerUnloadAsync() {
        scope.launch {
            withContext(NonCancellable) {
                engine.unload()
            }
        }
    }

    fun onAppForegrounded() {
        var shouldUnloadNow = false
        synchronized(lock) {
            pendingUnloadJob?.cancel()
            pendingUnloadJob = null
            val bgAt = backgroundedAtElapsedMs
            backgroundedAtElapsedMs = null
            if (bgAt != null) {
                val elapsed = (clockElapsedMillis() - bgAt).coerceAtLeast(0L)
                if (elapsed >= unloadDelayMillis && hasActiveOrPendingModel()) {
                    shouldUnloadNow = true
                }
            }
        }
        if (shouldUnloadNow) {
            triggerUnloadAsync()
        }
    }

    fun onAppBackgrounded() {
        synchronized(lock) {
            pendingUnloadJob?.cancel()
            pendingUnloadJob = null
            if (!hasActiveOrPendingModel()) {
                backgroundedAtElapsedMs = null
                return
            }
            backgroundedAtElapsedMs = clockElapsedMillis()
            var scheduledJob: Job? = null
            scheduledJob = scope.launch {
                delay(unloadDelayMillis)
                val shouldTrigger = synchronized(lock) {
                    if (pendingUnloadJob === scheduledJob) {
                        pendingUnloadJob = null
                        backgroundedAtElapsedMs = null
                        true
                    } else {
                        false
                    }
                }
                if (shouldTrigger) {
                    triggerUnloadAsync()
                }
            }
            pendingUnloadJob = scheduledJob
        }
    }

    fun onTrimMemory(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) return
        var shouldUnloadNow = false
        synchronized(lock) {
            pendingUnloadJob?.cancel()
            pendingUnloadJob = null
            backgroundedAtElapsedMs = null
            if (hasActiveOrPendingModel()) {
                shouldUnloadNow = true
            }
        }
        if (shouldUnloadNow) {
            triggerUnloadAsync()
        }
    }

    fun hasPendingUnload(): Boolean = synchronized(lock) {
        pendingUnloadJob?.isActive == true
    }

    fun registerWith(application: Application) {
        application.registerComponentCallbacks(
            object : ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) {
                    this@OnDeviceLlmLifecycleManager.onTrimMemory(level)
                }

                override fun onConfigurationChanged(newConfig: Configuration) = Unit

                @Deprecated("Deprecated in Java")
                override fun onLowMemory() {
                    this@OnDeviceLlmLifecycleManager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
                }
            },
        )
        application.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

                override fun onActivityStarted(activity: Activity) {
                    if (startedActivities.incrementAndGet() == 1) {
                        onAppForegrounded()
                    }
                }

                override fun onActivityResumed(activity: Activity) = Unit

                override fun onActivityPaused(activity: Activity) = Unit

                override fun onActivityStopped(activity: Activity) {
                    val remaining = startedActivities.decrementAndGet().coerceAtLeast(0)
                    startedActivities.set(remaining)
                    if (remaining == 0 && !activity.isChangingConfigurations) {
                        onAppBackgrounded()
                    }
                }

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }

    companion object {
        const val MIN_UNLOAD_DELAY_MS = 60_000L
        const val DEFAULT_UNLOAD_DELAY_MS = 90_000L
        const val MAX_UNLOAD_DELAY_MS = 120_000L
    }
}
