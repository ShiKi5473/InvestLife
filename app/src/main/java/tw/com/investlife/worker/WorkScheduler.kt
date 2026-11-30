package tw.com.investlife.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 背景排程協調器（以 Asia/Taipei 時區為準並自我續排，避免 24 小時 PeriodicWork 逐日漂移）：
 * - 每日 14:30（跳過週六日）執行收盤價同步並寫入 DailySnapshotEntity
 * - 每日 08:30 檢查 DividendEntity 的除權息日與發放日並發送本地通知
 */
@Singleton
class WorkScheduler private constructor(
    private val enqueueWork: (String, ExistingWorkPolicy, OneTimeWorkRequest) -> Unit,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        enqueueWork = { name, policy, request ->
            WorkManager.getInstance(context).enqueueUniqueWork(name, policy, request)
        },
    )

    internal constructor(
        testEnqueueWork: (String, ExistingWorkPolicy, OneTimeWorkRequest) -> Unit,
        unusedMarker: Boolean = true,
    ) : this(enqueueWork = testEnqueueWork)

    fun scheduleDailyTasks(policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        scheduleClosingSyncAt1430(policy)
        scheduleDividendCheckAt0830(policy)
    }

    fun triggerImmediateClosingSync() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<DailyClosingSyncWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(KEY_IS_IMMEDIATE_SYNC to true))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.MINUTES)
            .build()
        enqueueWork(
            IMMEDIATE_CLOSING_SYNC_WORK,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun scheduleClosingSyncAt1430(policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        val initialDelay = computeDelayUntil(
            targetTime = LocalTime.of(14, 30),
            skipWeekends = true,
        )
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<DailyClosingSyncWorker>()
            .setInitialDelay(initialDelay.toMillis(), TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .setInputData(workDataOf(KEY_IS_IMMEDIATE_SYNC to false))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.MINUTES)
            .build()

        enqueueWork(
            DAILY_CLOSING_SYNC_WORK,
            policy,
            request,
        )
    }

    fun scheduleDividendCheckAt0830(policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        val initialDelay = computeDelayUntil(
            targetTime = LocalTime.of(8, 30),
            skipWeekends = false,
        )
        val request = OneTimeWorkRequestBuilder<DividendReminderWorker>()
            .setInitialDelay(initialDelay.toMillis(), TimeUnit.MILLISECONDS)
            .build()

        enqueueWork(
            DAILY_DIVIDEND_CHECK_WORK,
            policy,
            request,
        )
    }

    internal fun computeDelayUntil(
        targetTime: LocalTime,
        now: ZonedDateTime = ZonedDateTime.now(TAIPEI_ZONE),
        skipWeekends: Boolean = false,
    ): Duration = Companion.computeDelayUntil(
        targetTime = targetTime,
        now = now,
        skipWeekends = skipWeekends,
    )

    companion object {
        val TAIPEI_ZONE: ZoneId = ZoneId.of("Asia/Taipei")

        internal fun computeDelayUntil(
            targetTime: LocalTime,
            now: ZonedDateTime = ZonedDateTime.now(TAIPEI_ZONE),
            skipWeekends: Boolean = false,
        ): Duration {
            val taipeiNow = now.withZoneSameInstant(TAIPEI_ZONE)
            var nextRun = taipeiNow.toLocalDate().atTime(targetTime).atZone(TAIPEI_ZONE)
            if (!nextRun.isAfter(taipeiNow)) {
                nextRun = nextRun.plusDays(1)
            }
            if (skipWeekends) {
                while (nextRun.dayOfWeek == DayOfWeek.SATURDAY || nextRun.dayOfWeek == DayOfWeek.SUNDAY) {
                    nextRun = nextRun.plusDays(1)
                }
            }
            return Duration.between(taipeiNow, nextRun)
        }

        fun resolveValuationTradingDate(
            now: ZonedDateTime = ZonedDateTime.now(TAIPEI_ZONE),
        ): LocalDate {
            val taipeiNow = now.withZoneSameInstant(TAIPEI_ZONE)
            var targetDate = if (taipeiNow.toLocalTime().isBefore(LocalTime.of(13, 30))) {
                taipeiNow.toLocalDate().minusDays(1)
            } else {
                taipeiNow.toLocalDate()
            }
            while (targetDate.dayOfWeek == DayOfWeek.SATURDAY || targetDate.dayOfWeek == DayOfWeek.SUNDAY) {
                targetDate = targetDate.minusDays(1)
            }
            return targetDate
        }

        const val DAILY_CLOSING_SYNC_WORK = "daily_closing_sync_1430"
        const val DAILY_DIVIDEND_CHECK_WORK = "daily_dividend_check_0830"
        const val IMMEDIATE_CLOSING_SYNC_WORK = "immediate_closing_sync"
        const val KEY_IS_IMMEDIATE_SYNC = "is_immediate_sync"

        fun shouldSelfRescheduleClosingSync(inputData: Data): Boolean =
            !inputData.getBoolean(KEY_IS_IMMEDIATE_SYNC, false)
    }
}
