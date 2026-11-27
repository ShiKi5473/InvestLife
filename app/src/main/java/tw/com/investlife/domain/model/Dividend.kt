package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 除權息股利紀錄領域模型
 */
@Immutable
data class Dividend(
    val id: Long = 0L,
    val accountId: Long,
    val stockSymbol: String,
    val stockName: String = "",
    val exDate: LocalDate,
    val payDate: LocalDate,
    val cashPerShare: BigDecimal,
    val stockPerShare: BigDecimal,
    val heldShares: BigDecimal,
    val nhiFee: BigDecimal,
    val remittanceFee: BigDecimal,
    val netCash: BigDecimal,
    val stockDividendTxId: Long? = null,
)
