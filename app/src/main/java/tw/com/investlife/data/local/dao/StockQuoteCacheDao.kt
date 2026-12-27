package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import java.time.LocalDate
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

    @Query("SELECT MAX(quoteDate) FROM stock_quote_cache")
    suspend fun maxQuoteDate(): LocalDate?

    @Query(
        "SELECT market FROM stock_quote_cache WHERE quoteDate >= :tradingDate AND updatedAtEpochMillis >= :releasedAtEpochMillis GROUP BY market HAVING COUNT(*) >= :minQuoteCount",
    )
    suspend fun getMarketsUpdatedForClose(
        tradingDate: LocalDate,
        releasedAtEpochMillis: Long,
        minQuoteCount: Int,
    ): List<String>

    @Query("SELECT * FROM stock_quote_cache WHERE symbol IN (:symbols)")
    suspend fun getBySymbols(symbols: List<String>): List<StockQuoteCacheEntity>

    @Query("SELECT symbol, market FROM stock_quote_cache")
    suspend fun getSymbolMarkets(): List<SymbolMarketRow>

    @Query("SELECT * FROM stock_quote_cache WHERE symbol = :symbol LIMIT 1")
    suspend fun getQuoteBySymbol(symbol: String): StockQuoteCacheEntity?

    @Query("SELECT * FROM stock_quote_cache WHERE quoteDate IS NULL OR CAST(dividendYieldPercent AS REAL) > 0 ORDER BY symbol ASC")
    suspend fun getManualQuotes(): List<StockQuoteCacheEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQuotes(quotes: List<StockQuoteCacheEntity>)

    @Query(
        "DELETE FROM stock_quote_cache WHERE market = 'OTC' AND LENGTH(symbol) = 6 AND symbol NOT LIKE '0%' AND symbol NOT IN (:keepSymbols)",
    )
    suspend fun deleteOtcWarrantsExcept(keepSymbols: Set<String>)
}
