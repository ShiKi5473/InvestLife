package tw.com.investlife.data.ai

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
) {

    val unloadDelayMillis: Long = unloadDelayMillis.coerceIn(MIN_UNLOAD_DELAY_MS, MAX_UNLOAD_DELAY_MS)

    private val lock = Any()
    private var pendingUnloadJob: Job? = null
    private val startedActivities = AtomicInteger(0)

    fun onAppForegrounded() {
        synchronized(lock) {
            pendingUnloadJob?.cancel()
            pendingUnloadJob = null
        }
    }

    fun onAppBackgrounded() {
        synchronized(lock) {
            pendingUnloadJob?.cancel()
            pendingUnloadJob = null
            if (!engine.isLoaded()) return
            pendingUnloadJob = scope.launch {
                delay(unloadDelayMillis)
                engine.unload()
            }
        }
    }

    fun hasPendingUnload(): Boolean = synchronized(lock) {
        pendingUnloadJob?.isActive == true
    }

    fun registerWith(application: Application) {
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
