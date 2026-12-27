package tw.com.investlife.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import tw.com.investlife.data.remote.StaticBundleSyncService
import tw.com.investlife.data.remote.TwseClosingSyncService
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.TradingCalendar
import tw.com.investlife.domain.model.resolveValuationTradingDate
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.RecurringScheduleProcessor
import tw.com.investlife.util.runSuspendCatching
import java.time.LocalDate

/**
 * 每日台北時間 19:30 執行外部靜態資料包同步（僅在使用者啟用外部資料包時執行），
 * 並在當天的收盤同步始終等不到資料時再補一次。
 */
@HiltWorker
class StaticBundleSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val staticBundleSyncService: StaticBundleSyncService,
    private val closingSyncService: TwseClosingSyncService,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val marketBundleRepository: MarketBundleRepository,
    private val workScheduler: WorkScheduler,
    private val recurringScheduleProcessor: RecurringScheduleProcessor,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val isImmediate = inputData.getBoolean(WorkScheduler.KEY_IS_IMMEDIATE_SYNC, false)
        val prefs = userPreferencesRepository.getSnapshot()
        val calendar = marketBundleRepository.loadTradingCalendar()

        if (!isImmediate) runSuspendCatching { catchUpClosingSync(calendar) }

        val result = if (!shouldRunSync(prefs.staticBundleEnabled)) {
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

    private suspend fun catchUpClosingSync(calendar: TradingCalendar) {
        val today = LocalDate.now(TAIPEI_ZONE)
        if (resolveValuationTradingDate(calendar = calendar) != today) return
        val dcaSymbols = recurringScheduleProcessor.getDueAutoDcaSymbols(today)
        if (closingSyncService.writeMissingSnapshots(today, dcaSymbols)) {
            recurringScheduleProcessor.processDue(today = today, isPostClose = true)
        }
    }

    companion object {
        const val MAX_RETRY_ATTEMPTS = 3

        /** 即時與排程同步都須尊重使用者開關，關閉同步後不得再執行已排隊的任務。 */
        internal fun shouldRunSync(staticBundleEnabled: Boolean): Boolean = staticBundleEnabled
    }
}
