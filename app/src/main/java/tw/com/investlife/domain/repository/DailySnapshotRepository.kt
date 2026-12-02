package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.DailySnapshot
import java.time.LocalDate

interface DailySnapshotRepository {
    fun observeAll(): Flow<List<DailySnapshot>>
    fun observeByAccount(accountId: Long): Flow<List<DailySnapshot>>
    suspend fun upsert(snapshot: DailySnapshot)
    suspend fun upsertAll(snapshots: List<DailySnapshot>)
    suspend fun getAll(): List<DailySnapshot>
    suspend fun getLatestDate(): LocalDate?
    suspend fun getDatesInRange(from: LocalDate, to: LocalDate): List<LocalDate>
    suspend fun deleteByAccountBefore(accountId: Long, beforeDate: LocalDate)

    /** 刪除所有推估快照後寫入新的推估快照（呼叫端負責包在資料庫交易內） */
    suspend fun replaceEstimated(snapshots: List<DailySnapshot>)
}
