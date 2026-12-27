package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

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
    /** 價格所屬的交易日；手動輸入或以成交價補上的報價沒有行情日期，為 null */
    val quoteDate: LocalDate? = null,
)

/**
 * 判斷交易使用分割前或分割後單位時的參考價（見 ApplyStockSplitUseCase.findUnitDates）。
 * 手動輸入或以成交價補上的報價沒有行情日期，可能是分割前的價格，不採用。
 */
fun Collection<StockQuote>.toReferencePrices(): Map<String, Pair<LocalDate, BigDecimal>> =
    filter { it.lastPrice.signum() > 0 }
        .mapNotNull { quote -> quote.quoteDate?.let { quote.symbol.trim().uppercase() to (it to quote.lastPrice) } }
        .toMap()
