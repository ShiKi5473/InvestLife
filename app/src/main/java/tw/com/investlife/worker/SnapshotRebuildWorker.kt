package tw.com.investlife.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.history.SnapshotRebuildService
import tw.com.investlife.domain.repository.SnapshotRebuildScheduler
import tw.com.investlife.util.runSuspendCatching
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 離線背景重建失效之每日快照（不設網路條件）。
 */
@HiltWorker
class SnapshotRebuildWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val rebuildService: SnapshotRebuildService,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val outcome = runSuspendCatching { rebuildService.rebuildIfDirty() }
        return outcome.fold(
            onSuccess = {
                Result.success(
                    workDataOf(
                        KEY_REBUILT_DAYS to it.rebuiltDays,
                        KEY_SKIPPED_DAYS to it.skippedMissingCloseDays,
                        KEY_TODAY_REWRITTEN to it.todayRewritten,
                    ),
                )
            },
            onFailure = {
                if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
            },
        )
    }

    companion object {
        const val UNIQUE_WORK_NAME = "snapshot_rebuild"
        const val KEY_REBUILT_DAYS = "rebuilt_days"
        const val KEY_SKIPPED_DAYS = "skipped_missing_close_days"
        const val KEY_TODAY_REWRITTEN = "today_rewritten"
        const val DEBOUNCE_DELAY_SECONDS = 5L
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}

@Singleton
class WorkManagerSnapshotRebuildScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : SnapshotRebuildScheduler {
    private val workManager get() = WorkManager.getInstance(context)

    override fun scheduleDebounced() {
        val request = OneTimeWorkRequestBuilder<SnapshotRebuildWorker>()
            .setInitialDelay(SnapshotRebuildWorker.DEBOUNCE_DELAY_SECONDS, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork(
            SnapshotRebuildWorker.UNIQUE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    override fun scheduleImmediate(keepExisting: Boolean): UUID {
        val request = OneTimeWorkRequestBuilder<SnapshotRebuildWorker>().build()
        val policy = if (keepExisting) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE
        workManager.enqueueUniqueWork(
            SnapshotRebuildWorker.UNIQUE_WORK_NAME,
            policy,
            request,
        )
        return request.id
    }

    fun observeWork(workId: UUID): Flow<WorkInfo?> =
        workManager.getWorkInfoByIdFlow(workId)
}
