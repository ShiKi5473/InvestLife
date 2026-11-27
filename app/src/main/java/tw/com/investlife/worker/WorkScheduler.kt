package tw.com.investlife.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 背景排程協調器：
 * - 每日 14:30 執行收盤價同步並寫入 DailySnapshotEntity
 * - 每日 08:30 檢查除權息日與發放日並發送本地通知
 */
@Singleton
class WorkScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val workManager: WorkManager
        get() = WorkManager.getInstance(context)

    fun scheduleDailyTasks() {
        scheduleClosingSyncAt1430()
        scheduleDividendCheckAt0830()
    }

    fun triggerImmediateClosingSync() {
        val request = OneTimeWorkRequestBuilder<DailyClosingSyncWorker>()
            .build()
        workManager.enqueueUniqueWork(
            IMMEDIATE_CLOSING_SYNC_WORK,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    private fun scheduleClosingSyncAt1430() {
        val initialDelay = computeDelayUntil(LocalTime.of(14, 30))
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<DailyClosingSyncWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(initialDelay.toMillis(), TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.MINUTES)
            .build()

        workManager.enqueueUniquePeriodicWork(
            DAILY_CLOSING_SYNC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    private fun scheduleDividendCheckAt0830() {
        val initialDelay = computeDelayUntil(LocalTime.of(8, 30))
        val request = PeriodicWorkRequestBuilder<DividendReminderWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(initialDelay.toMillis(), TimeUnit.MILLISECONDS)
            .build()

        workManager.enqueueUniquePeriodicWork(
            DAILY_DIVIDEND_CHECK_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    internal fun computeDelayUntil(
        targetTime: LocalTime,
        now: LocalDateTime = LocalDateTime.now(),
    ): Duration {
        var nextRun = now.toLocalDate().atTime(targetTime)
        if (!nextRun.isAfter(now)) {
            nextRun = nextRun.plusDays(1)
        }
        return Duration.between(now, nextRun)
    }

    companion object {
        const val DAILY_CLOSING_SYNC_WORK = "daily_closing_sync_1430"
        const val DAILY_DIVIDEND_CHECK_WORK = "daily_dividend_check_0830"
        const val IMMEDIATE_CLOSING_SYNC_WORK = "immediate_closing_sync"
    }
}
