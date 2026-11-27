package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.StockQuoteCacheEntity

@Dao
interface StockQuoteCacheDao {
    @Query("SELECT * FROM stock_quote_cache ORDER BY symbol ASC")
    fun observeAllQuotes(): Flow<List<StockQuoteCacheEntity>>

    @Query("SELECT * FROM stock_quote_cache WHERE symbol = :symbol LIMIT 1")
    suspend fun getQuoteBySymbol(symbol: String): StockQuoteCacheEntity?

    @Upsert
    suspend fun upsertQuotes(quotes: List<StockQuoteCacheEntity>)

    @Query("DELETE FROM stock_quote_cache")
    suspend fun clearAll()
}
