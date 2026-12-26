package tw.com.investlife.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.history.HistoricalMarketValueBackfillService
import tw.com.investlife.util.runSuspendCatching
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 背景執行歷史市值回補：下載未完成月份的收盤價並重建推估快照。
 *
 * 續傳由 worker 自行排程（而非 WorkManager 內建退避），以便依原因決定等待時間：
 * - 時間預算用完（正常分段）：1 分鐘後續傳，不限次數
 * - 逾時／被交易所限流／例外：15 分鐘起倍增，上限 2 小時；連續續傳 [MAX_BLOCKED_CONTINUATIONS] 次仍失敗即停止
 * 已下載的月份記在本機，續傳不會重抓。
 */
@HiltWorker
class HistoricalBackfillWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val backfillService: HistoricalMarketValueBackfillService,
    private val scheduler: HistoricalBackfillScheduler,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val continuation = inputData.getInt(KEY_CONTINUATION, 0)
        val outcome = runSuspendCatching {
            backfillService.run { progress ->
                setProgress(
                    workDataOf(
                        KEY_FETCHED_MONTHS to progress.fetchedMonths,
                        KEY_TOTAL_MONTHS to progress.totalMonths,
                        KEY_PHASE to progress.phase.name,
                        KEY_CURRENT_SYMBOL to progress.currentSymbol,
                        KEY_CURRENT_MONTH to progress.currentMonth?.toString(),
                        KEY_SYMBOL_PROGRESS to encodeSymbolProgress(progress.symbolProgress),
                    ),
                )
            }
        }.getOrNull()

        if (outcome != null && outcome.isComplete) {
            return Result.success(
                workDataOf(
                    KEY_SNAPSHOT_DAYS to outcome.estimatedSnapshotDays,
                    KEY_PENDING_MONTHS to 0,
                ),
            )
        }
        val blocked = outcome == null || outcome.wasBlocked
        if (blocked && continuation >= MAX_BLOCKED_CONTINUATIONS) {
            return Result.failure(workDataOf(KEY_PENDING_MONTHS to (outcome?.pendingMonths ?: -1)))
        }
        // 以同名 REPLACE 排入續傳（會一併結束目前這次執行，結果以新排入的工作為準）
        scheduler.enqueue(
            delayMillis = continuationDelayMillis(continuation, blocked),
            continuation = nextContinuation(continuation, blocked),
            reason = if (blocked) REASON_BLOCKED else REASON_BUDGET,
        )
        return Result.success()
    }

    companion object {
        const val UNIQUE_WORK_NAME = "historical_market_value_backfill"
        const val KEY_FETCHED_MONTHS = "fetched_months"
        const val KEY_TOTAL_MONTHS = "total_months"
        const val KEY_SNAPSHOT_DAYS = "snapshot_days"
        const val KEY_PENDING_MONTHS = "pending_months"
        const val KEY_PHASE = "phase"
        const val KEY_CURRENT_SYMBOL = "current_symbol"
        const val KEY_CURRENT_MONTH = "current_month"
        const val KEY_SYMBOL_PROGRESS = "symbol_progress"
        const val KEY_CONTINUATION = "continuation"

        /** 續傳排程的 tag 前綴：「backfill_continuation:連續失敗次數:原因」，供畫面判斷等待原因 */
        const val TAG_CONTINUATION_PREFIX = "backfill_continuation:"
        const val REASON_BLOCKED = "blocked"
        const val REASON_BUDGET = "budget"

        const val MAX_BLOCKED_CONTINUATIONS = 8
        private const val BUDGET_CONTINUATION_DELAY_MS = 60_000L
        private const val BLOCKED_BASE_DELAY_MS = 15 * 60_000L
        private const val BLOCKED_MAX_DELAY_MS = 2 * 60 * 60_000L

        /** 正常分段代表下載有進展，連續失敗次數重新計算 */
        internal fun nextContinuation(continuation: Int, blocked: Boolean): Int = if (blocked) continuation + 1 else 0

        internal fun continuationDelayMillis(continuation: Int, blocked: Boolean): Long =
            if (!blocked) {
                BUDGET_CONTINUATION_DELAY_MS
            } else {
                val factor = 1L shl continuation.coerceIn(0, 4)
                (BLOCKED_BASE_DELAY_MS * factor).coerceAtMost(BLOCKED_MAX_DELAY_MS)
            }

        /** 以「代號:已完成/總數;…」編碼各股票進度（WorkManager Data 只支援基本型別） */
        fun encodeSymbolProgress(progress: Map<String, Pair<Int, Int>>): String =
            progress.entries.sortedBy { it.key }.joinToString(";") { (symbol, counts) ->
                "$symbol:${counts.first}/${counts.second}"
            }

        fun decodeSymbolProgress(raw: String?): List<Triple<String, Int, Int>> =
            raw.orEmpty().split(";").mapNotNull { entry ->
                val symbol = entry.substringBefore(":", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val counts = entry.substringAfter(":", "").split("/")
                val done = counts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
                val total = counts.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
                Triple(symbol, done, total)
            }

        /** 從 WorkInfo 的 tag 解析續傳次數與原因；不是續傳排程則回傳 null */
        fun parseContinuationTag(tags: Set<String>): Pair<Int, String>? =
            tags.firstOrNull { it.startsWith(TAG_CONTINUATION_PREFIX) }
                ?.removePrefix(TAG_CONTINUATION_PREFIX)
                ?.split(":")
                ?.let { parts ->
                    val count = parts.getOrNull(0)?.toIntOrNull() ?: return null
                    count to parts.getOrElse(1) { REASON_BLOCKED }
                }
    }
}

/**
 * 歷史市值回補的排程與狀態觀察。
 */
@Singleton
class HistoricalBackfillScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val workManager get() = WorkManager.getInstance(context)

    /**
     * 使用者按下回補：立即開始（REPLACE，若正在等待續傳則改為馬上執行）。
     * worker 續傳時帶入延遲、連續失敗次數與原因。
     */
    fun enqueue(
        delayMillis: Long = 0L,
        continuation: Int = 0,
        reason: String? = null,
    ) {
        val builder = OneTimeWorkRequestBuilder<HistoricalBackfillWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setInputData(workDataOf(HistoricalBackfillWorker.KEY_CONTINUATION to continuation))
        if (delayMillis > 0L) builder.setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
        if (reason != null) {
            builder.addTag("${HistoricalBackfillWorker.TAG_CONTINUATION_PREFIX}$continuation:$reason")
        }
        workManager.enqueueUniqueWork(
            HistoricalBackfillWorker.UNIQUE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            builder.build(),
        )
    }

    fun observe(): Flow<WorkInfo?> =
        workManager.getWorkInfosForUniqueWorkFlow(HistoricalBackfillWorker.UNIQUE_WORK_NAME)
            // REPLACE 之後清單可能同時有剛被取消的舊工作與新排入的工作，優先取尚未結束者
            .map { infos -> infos.firstOrNull { !it.state.isFinished } ?: infos.lastOrNull() }
}
