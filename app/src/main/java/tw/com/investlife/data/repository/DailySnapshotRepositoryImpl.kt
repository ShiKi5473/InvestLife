package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.DailySnapshotDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.repository.DailySnapshotRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DailySnapshotRepositoryImpl @Inject constructor(
    private val dao: DailySnapshotDao,
) : DailySnapshotRepository {
    override fun observeAll(): Flow<List<DailySnapshot>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeByAccount(accountId: Long): Flow<List<DailySnapshot>> =
        dao.observeByAccount(accountId).map { list -> list.map { it.toDomain() } }

    override suspend fun upsert(snapshot: DailySnapshot) =
        dao.upsert(snapshot.toEntity())

    override suspend fun upsertAll(snapshots: List<DailySnapshot>) {
        if (snapshots.isNotEmpty()) {
            dao.upsertAll(snapshots.map { it.toEntity() })
        }
    }

    override suspend fun getAll(): List<DailySnapshot> = dao.getAll().map { it.toDomain() }

    override suspend fun getLatestDate(): LocalDate? = dao.getLatestDate()

    override suspend fun getDatesInRange(from: LocalDate, to: LocalDate): List<LocalDate> =
        dao.getDatesInRange(from, to)

    override suspend fun deleteByAccountBefore(accountId: Long, beforeDate: LocalDate) =
        dao.deleteByAccountBefore(accountId, beforeDate)

    override suspend fun replaceEstimated(snapshots: List<DailySnapshot>) {
        dao.deleteEstimated()
        if (snapshots.isNotEmpty()) {
            dao.insertAll(snapshots.map { it.copy(isEstimated = true).toEntity() })
        }
    }
}
