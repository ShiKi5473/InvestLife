package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.TradeLotMatchEntity

@Dao
interface TradeLotMatchDao {
    @Query("SELECT * FROM trade_lot_matches ORDER BY closeDate DESC, id DESC")
    fun observeAll(): Flow<List<TradeLotMatchEntity>>

    @Query("SELECT * FROM trade_lot_matches ORDER BY closeDate ASC, id ASC")
    suspend fun getAll(): List<TradeLotMatchEntity>

    @Query("SELECT * FROM trade_lot_matches WHERE accountId = :accountId ORDER BY closeDate DESC, id DESC")
    fun observeByAccount(accountId: Long): Flow<List<TradeLotMatchEntity>>

    @Query("SELECT * FROM trade_lot_matches WHERE accountId = :accountId ORDER BY closeDate ASC, id ASC")
    suspend fun getByAccount(accountId: Long): List<TradeLotMatchEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(matches: List<TradeLotMatchEntity>)

    @Query("DELETE FROM trade_lot_matches WHERE accountId = :accountId AND UPPER(TRIM(stockSymbol)) = :normalizedSymbol")
    suspend fun deleteByAccountAndSymbol(accountId: Long, normalizedSymbol: String)

    @Query("DELETE FROM trade_lot_matches")
    suspend fun deleteAll()
}
