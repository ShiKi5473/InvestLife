package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.DividendEntity
import java.time.LocalDate

@Dao
interface DividendDao {
    @Query("SELECT * FROM dividends ORDER BY payDate DESC, id DESC")
    fun observeAll(): Flow<List<DividendEntity>>

    @Query("SELECT * FROM dividends ORDER BY payDate ASC, id ASC")
    suspend fun getAll(): List<DividendEntity>

    @Query("SELECT * FROM dividends WHERE accountId = :accountId ORDER BY payDate DESC, id DESC")
    fun observeByAccount(accountId: Long): Flow<List<DividendEntity>>

    @Query("SELECT * FROM dividends WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DividendEntity?

    @Query("SELECT * FROM dividends WHERE accountId = :accountId AND payDate <= :upToDate ORDER BY payDate ASC, id ASC")
    suspend fun getByAccountUpToPayDate(accountId: Long, upToDate: LocalDate): List<DividendEntity>

    @Upsert
    suspend fun upsert(dividend: DividendEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(dividends: List<DividendEntity>)

    @Query("DELETE FROM dividends WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM dividends")
    suspend fun deleteAll()
}
