package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.StockSplitEntity
import java.time.LocalDate

@Dao
interface StockSplitDao {
    @Query("SELECT * FROM stock_splits ORDER BY effectiveDate ASC, id ASC")
    fun observeAll(): Flow<List<StockSplitEntity>>

    @Query("SELECT * FROM stock_splits ORDER BY effectiveDate ASC, id ASC")
    suspend fun getAll(): List<StockSplitEntity>

    @Query("SELECT * FROM stock_splits WHERE stockSymbol = :stockSymbol AND effectiveDate <= :upToDate ORDER BY effectiveDate ASC, id ASC")
    suspend fun getForSymbolUpTo(stockSymbol: String, upToDate: LocalDate): List<StockSplitEntity>

    @Query("SELECT * FROM stock_splits WHERE effectiveDate <= :upToDate ORDER BY effectiveDate ASC, id ASC")
    suspend fun getAllUpTo(upToDate: LocalDate): List<StockSplitEntity>

    @Query("SELECT * FROM stock_splits WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): StockSplitEntity?

    @Upsert
    suspend fun upsert(split: StockSplitEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(splits: List<StockSplitEntity>)

    @Query("DELETE FROM stock_splits WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM stock_splits")
    suspend fun deleteAll()
}
