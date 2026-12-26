package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 股票分割／反分割事件（比例 = numerator / denominator）
 */
@Immutable
data class StockSplit(
    val id: Long = 0L,
    val stockSymbol: String,
    val effectiveDate: LocalDate,
    val numerator: BigDecimal,
    val denominator: BigDecimal,
) {
    init {
        require(numerator > BigDecimal.ZERO) { "分割比例分子必須大於 0" }
        require(denominator > BigDecimal.ZERO) { "分割比例分母必須大於 0" }
    }

    val ratio: BigDecimal
        get() = numerator.divide(denominator, FinancialConstants.DIVISION_CONTEXT)
}
