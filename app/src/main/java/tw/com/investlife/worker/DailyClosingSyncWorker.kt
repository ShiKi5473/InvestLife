package tw.com.investlife.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import tw.com.investlife.data.remote.QuoteSyncFailedException
import tw.com.investlife.data.remote.TwseClosingSyncService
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
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val valuationDate = WorkScheduler.resolveValuationTradingDate()
        val result = runSuspendCatching {
            closingSyncService.syncClosingPricesAndWriteSnapshots(valuationDate)
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { error ->
                if (error is QuoteSyncFailedException && runAttemptCount < 3) {
                    Result.retry()
                } else if (runAttemptCount < 3) {
                    Result.retry()
                } else {
                    Result.failure()
                }
            },
        )
        if (result != Result.retry()) {
            workScheduler.scheduleClosingSyncAt1430()
        }
        return result
    }
}
