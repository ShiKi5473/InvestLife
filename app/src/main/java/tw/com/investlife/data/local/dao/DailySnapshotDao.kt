package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.DailySnapshotEntity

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
    suspend fun insertAll(snapshots: List<DailySnapshotEntity>)

    @Query("DELETE FROM daily_snapshots")
    suspend fun deleteAll()

    @Query("DELETE FROM daily_snapshots WHERE isEstimated = 1")
    suspend fun deleteEstimated()
}
