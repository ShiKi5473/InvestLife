package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.TransactionEntity
import java.time.LocalDate

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY date DESC, id DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY date ASC, id ASC")
    suspend fun getAll(): List<TransactionEntity>

    @Query("SELECT * FROM transactions ORDER BY date DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE accountId = :accountId ORDER BY date DESC, id DESC")
    fun observeByAccount(accountId: Long): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE accountId = :accountId AND date <= :upToDate ORDER BY date ASC, id ASC")
    suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<TransactionEntity>

    @Query("SELECT MIN(date) FROM transactions WHERE UPPER(TRIM(stockSymbol)) = :normalizedSymbol")
    suspend fun getEarliestDateForSymbol(normalizedSymbol: String): LocalDate?

    @Query("SELECT MIN(date) FROM transactions")
    suspend fun getEarliestDate(): LocalDate?

    @Query("SELECT DISTINCT stockSymbol FROM transactions WHERE date > :afterDate")
    suspend fun getSymbolsTradedAfter(afterDate: LocalDate): List<String>

    // ABORT 而非 REPLACE：REPLACE 會先刪除同 id 舊列，透過外鍵 CASCADE 連帶刪掉庫存批次與沖銷明細。
    // 交易只新增不覆寫（修改一律走刪除後重建），同 id 衝突代表程式錯誤，應直接失敗而非靜默刪資料。
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(transaction: TransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(transactions: List<TransactionEntity>)

    @Update
    suspend fun updateAll(transactions: List<TransactionEntity>)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()
}
