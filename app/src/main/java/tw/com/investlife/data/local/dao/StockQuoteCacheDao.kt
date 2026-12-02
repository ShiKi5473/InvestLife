package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.StockQuoteCacheEntity

data class SymbolMarketRow(
    val symbol: String,
    val market: String,
)

@Dao
interface StockQuoteCacheDao {
    @Query("SELECT * FROM stock_quote_cache ORDER BY symbol ASC")
    fun observeAllQuotes(): Flow<List<StockQuoteCacheEntity>>

    @Query("SELECT COUNT(*) FROM stock_quote_cache")
    suspend fun count(): Int

    @Query("SELECT MAX(updatedAtEpochMillis) FROM stock_quote_cache")
    suspend fun maxUpdatedAt(): Long?

    @Query("SELECT * FROM stock_quote_cache WHERE symbol IN (:symbols)")
    suspend fun getBySymbols(symbols: List<String>): List<StockQuoteCacheEntity>

    @Query("SELECT symbol, market FROM stock_quote_cache")
    suspend fun getSymbolMarkets(): List<SymbolMarketRow>

    @Query("SELECT * FROM stock_quote_cache WHERE symbol = :symbol LIMIT 1")
    suspend fun getQuoteBySymbol(symbol: String): StockQuoteCacheEntity?

    @Upsert
    suspend fun upsertQuotes(quotes: List<StockQuoteCacheEntity>)

    @Query("DELETE FROM stock_quote_cache")
    suspend fun clearAll()
}
