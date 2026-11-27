package tw.com.investlife.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import tw.com.investlife.data.remote.TwseClosingSyncService

/**
 * 每日 14:30 執行收盤價同步並寫入當日 DailySnapshotEntity
 */
@HiltWorker
class DailyClosingSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val closingSyncService: TwseClosingSyncService,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = runCatching {
        closingSyncService.syncClosingPricesAndWriteSnapshots()
    }.fold(
        onSuccess = { Result.success() },
        onFailure = { if (runAttemptCount < 3) Result.retry() else Result.failure() },
    )
}
