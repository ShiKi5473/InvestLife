package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal

/**
 * 個股即時／快取報價領域模型（含現金殖利率估算用欄位）
 */
@Immutable
data class StockQuote(
    val symbol: String,
    val name: String,
    val market: String,
    val lastPrice: BigDecimal,
    val previousClose: BigDecimal,
    val changeAmount: BigDecimal,
    val changePercent: BigDecimal,
    val dividendYieldPercent: BigDecimal = BigDecimal.ZERO,
    val updatedAtEpochMillis: Long = 0L,
)
