package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.DailySnapshotEntity
import java.time.LocalDate

@Dao
interface DailySnapshotDao {
    @Query("SELECT * FROM daily_snapshots ORDER BY date ASC, accountId ASC")
    fun observeAll(): Flow<List<DailySnapshotEntity>>

    @Query("SELECT * FROM daily_snapshots ORDER BY date ASC, accountId ASC")
    suspend fun getAll(): List<DailySnapshotEntity>

    @Query("SELECT * FROM daily_snapshots WHERE accountId = :accountId ORDER BY date ASC")
    fun observeByAccount(accountId: Long): Flow<List<DailySnapshotEntity>>

    @Upsert
    suspend fun upsert(snapshot: DailySnapshotEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(snapshots: List<DailySnapshotEntity>)

    @Query("SELECT MAX(date) FROM daily_snapshots")
    suspend fun getLatestDate(): LocalDate?

    @Query("SELECT DISTINCT date FROM daily_snapshots WHERE date BETWEEN :from AND :to ORDER BY date ASC")
    suspend fun getDatesInRange(from: LocalDate, to: LocalDate): List<LocalDate>

    @Query("DELETE FROM daily_snapshots WHERE accountId = :accountId AND date < :beforeDate")
    suspend fun deleteByAccountBefore(accountId: Long, beforeDate: LocalDate)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(snapshots: List<DailySnapshotEntity>)

    @Query("DELETE FROM daily_snapshots")
    suspend fun deleteAll()

    @Query("DELETE FROM daily_snapshots WHERE isEstimated = 1")
    suspend fun deleteEstimated()
}
