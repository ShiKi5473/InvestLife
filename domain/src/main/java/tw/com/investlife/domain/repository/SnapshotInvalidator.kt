package tw.com.investlife.domain.repository

import java.time.LocalDate
import java.util.UUID

/**
 * @param fromDate 最早需要計算的日期
 * @param overwriteFrom 從這天起連實際快照也要重算；null 代表只補缺少或推估的日子
 */
data class DirtyMark(
    val fromDate: LocalDate,
    val generation: Long,
    val overwriteFrom: LocalDate? = fromDate,
)

/**
 * 記錄快照需要重算的最早受影響日（供補登／修改／刪除過去帳務事件後觸發背景重算）。
 *
 * 請在寫入帳務的同一個資料庫交易內（或寫入之前）呼叫。若等寫入完成才呼叫，這裡失敗時帳已經記好，
 * 畫面卻顯示失敗，使用者會重複記帳，過去的市值也不會重算。
 */
interface SnapshotInvalidator {
    /** 帳務或既有收盤價有變動：[fromDate] 起的快照（含實際快照）都要重算 */
    suspend fun markDirty(fromDate: LocalDate)

    /** 只是補到原本缺少的收盤價：[fromDate] 起補上缺少或推估的日子，實際快照保持不變 */
    suspend fun markMissing(fromDate: LocalDate)
    suspend fun peek(): DirtyMark?
    suspend fun clearIfUnchanged(mark: DirtyMark)
}

object NoOpSnapshotInvalidator : SnapshotInvalidator {
    override suspend fun markDirty(fromDate: LocalDate) = Unit
    override suspend fun markMissing(fromDate: LocalDate) = Unit
    override suspend fun peek(): DirtyMark? = null
    override suspend fun clearIfUnchanged(mark: DirtyMark) = Unit
}

/**
 * 抽象化快照重算背景排程，避免 domain 層直接依賴 WorkManager。
 */
interface SnapshotRebuildScheduler {
    fun scheduleDebounced()
    fun scheduleImmediate(keepExisting: Boolean = false): UUID
}

object NoOpSnapshotRebuildScheduler : SnapshotRebuildScheduler {
    private val noOpId = UUID(0L, 0L)
    override fun scheduleDebounced() = Unit
    override fun scheduleImmediate(keepExisting: Boolean): UUID = noOpId
}
