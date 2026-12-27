package tw.com.investlife.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import tw.com.investlife.data.remote.TwseClosingSyncService
import tw.com.investlife.domain.model.resolveValuationTradingDate
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.usecase.RecurringScheduleProcessor
import tw.com.investlife.util.runSuspendCatching

/**
 * 每日 14:30 執行收盤價同步並寫入當日 DailySnapshotEntity
 */
@HiltWorker
class DailyClosingSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val closingSyncService: TwseClosingSyncService,
    private val workScheduler: WorkScheduler,
    private val marketBundleRepository: MarketBundleRepository,
    private val recurringScheduleProcessor: RecurringScheduleProcessor,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val calendar = marketBundleRepository.loadTradingCalendar()
        val valuationDate = resolveValuationTradingDate(calendar = calendar)
        val isFinalAttempt = runAttemptCount >= MAX_RETRY_ATTEMPTS
        val shouldSelfReschedule = WorkScheduler.shouldSelfRescheduleClosingSync(inputData)
        val result = runSuspendCatching {
            closingSyncService.syncClosingPricesAndWriteSnapshots(
                valuationDate = valuationDate,
                isFinalAttempt = isFinalAttempt,
                additionalSymbols = recurringScheduleProcessor.getDueAutoDcaSymbols(valuationDate),
            )
            recurringScheduleProcessor.processDue(
                today = valuationDate,
                isPostClose = true,
            )
        }.fold(
            onSuccess = { Result.success() },
            onFailure = {
                if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                    Result.retry()
                } else {
                    Result.failure()
                }
            },
        )
        if (result != Result.retry() && shouldSelfReschedule) {
            workScheduler.scheduleClosingSyncAt1430(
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
