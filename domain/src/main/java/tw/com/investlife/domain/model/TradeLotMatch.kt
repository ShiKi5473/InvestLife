package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 賣出／回補沖銷時產生之逐筆配對明細（供實現損益頁展開查核）
 */
@Immutable
data class TradeLotMatch(
    val id: Long = 0L,
    val closeTxId: Long,
    val openTxId: Long,
    val lotId: Long,
    val accountId: Long,
    val stockSymbol: String,
    val stockName: String,
    val matchedShares: BigDecimal,
    val openDate: LocalDate,
    val openUnitCost: BigDecimal,
    val closeDate: LocalDate,
    val closePrice: BigDecimal,
    val allocatedCostBasis: BigDecimal,
    val allocatedNetProceeds: BigDecimal,
    val allocatedFee: BigDecimal,
    val allocatedTax: BigDecimal,
    val realizedPnl: BigDecimal,
)
