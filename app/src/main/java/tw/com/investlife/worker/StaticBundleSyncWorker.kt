package tw.com.investlife.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import tw.com.investlife.data.remote.StaticBundleSyncService
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.RecurringScheduleProcessor
import tw.com.investlife.util.runSuspendCatching
import javax.inject.Inject

/**
 * 每日台北時間 19:30 執行外部靜態資料包同步（僅在使用者啟用外部資料包時執行）。
 */
@HiltWorker
class StaticBundleSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val staticBundleSyncService: StaticBundleSyncService,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val marketBundleRepository: MarketBundleRepository,
    private val workScheduler: WorkScheduler,
    private val recurringScheduleProcessor: RecurringScheduleProcessor,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val isImmediate = inputData.getBoolean(WorkScheduler.KEY_IS_IMMEDIATE_SYNC, false)
        val prefs = userPreferencesRepository.getSnapshot()
        val calendar = marketBundleRepository.loadTradingCalendar()

        val result = if (!prefs.staticBundleEnabled && !isImmediate) {
            Result.success()
        } else {
            val outcome = staticBundleSyncService.sync()
            when {
                outcome.success -> {
                    runSuspendCatching { recurringScheduleProcessor.processDue(isPostClose = true) }
                    Result.success()
                }
                runAttemptCount < MAX_RETRY_ATTEMPTS -> Result.retry()
                else -> Result.failure()
            }
        }

        if (result != Result.retry() && !isImmediate) {
            workScheduler.scheduleStaticBundleSyncAt1930(
                policy = ExistingWorkPolicy.REPLACE,
                calendar = calendar,
            )
        }
        return result
    }

    companion object {
        const val MAX_RETRY_ATTEMPTS = 3
    }
}
