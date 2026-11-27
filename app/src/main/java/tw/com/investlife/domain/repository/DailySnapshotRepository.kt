package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.DailySnapshot

interface DailySnapshotRepository {
    fun observeAll(): Flow<List<DailySnapshot>>
    fun observeByAccount(accountId: Long): Flow<List<DailySnapshot>>
    suspend fun upsert(snapshot: DailySnapshot)
}
