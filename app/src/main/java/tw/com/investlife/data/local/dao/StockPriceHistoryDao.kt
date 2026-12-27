package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.PriceHistoryFetchLogEntity
import tw.com.investlife.data.local.entity.StockPriceHistoryEntity

@Dao
interface StockPriceHistoryDao {
    @Query(
        "SELECT * FROM stock_price_history WHERE symbol IN (:symbols) AND date BETWEEN :from AND :to " +
            "ORDER BY symbol ASC, date ASC",
    )
    suspend fun getCloses(symbols: List<String>, from: LocalDate, to: LocalDate): List<StockPriceHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCloses(closes: List<StockPriceHistoryEntity>)

    @Query("SELECT * FROM stock_price_history ORDER BY symbol ASC, date ASC")
    suspend fun getAllCloses(): List<StockPriceHistoryEntity>

    @Query("SELECT DISTINCT date FROM stock_price_history WHERE date BETWEEN :from AND :to ORDER BY date ASC")
    suspend fun getDistinctDatesInRange(from: LocalDate, to: LocalDate): List<LocalDate>

    /** 收盤價筆數變動時通知（供趨勢圖重新計算） */
    @Query("SELECT COUNT(*) FROM stock_price_history")
    fun observeCloseCount(): Flow<Int>

    @Query("DELETE FROM stock_price_history")
    suspend fun deleteAllCloses()

    @Query("SELECT * FROM price_history_fetch_log")
    suspend fun getFetchLog(): List<PriceHistoryFetchLogEntity>

    @Upsert
    suspend fun upsertFetchLog(log: PriceHistoryFetchLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFetchLogs(logs: List<PriceHistoryFetchLogEntity>)

    @Query("DELETE FROM price_history_fetch_log")
    suspend fun deleteAllFetchLog()
}
