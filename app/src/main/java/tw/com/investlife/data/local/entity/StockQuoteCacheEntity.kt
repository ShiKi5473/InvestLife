package tw.com.investlife.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 台股報價快取資料表（作為 Room 架構核心實體起點）
 */
@Entity(tableName = "stock_quote_cache")
data class StockQuoteCacheEntity(
    @PrimaryKey
    val symbol: String,
    val name: String,
    val market: String,
    val lastPrice: BigDecimal,
    val previousClose: BigDecimal,
    val changeAmount: BigDecimal,
    val changePercent: BigDecimal,
    val dividendYieldPercent: BigDecimal = BigDecimal.ZERO,
    val updatedAtEpochMillis: Long,
    val quoteDate: LocalDate? = null,
)
