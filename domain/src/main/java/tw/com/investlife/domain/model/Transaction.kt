package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 台股交易紀錄領域模型
 * - `netAmount` 為交割淨額絕對值（買方：成交金額 + 手續費；賣方：成交金額 - 手續費 - 證交稅）
 * - `signedCashFlow` 為對帳戶現金餘額之影響（買方為負、賣方為正）
 */
@Immutable
data class Transaction(
    val id: Long = 0L,
    val accountId: Long,
    val stockSymbol: String,
    val stockName: String,
    val tradeType: TradeType,
    val shares: BigDecimal,
    val price: BigDecimal,
    val fee: BigDecimal,
    val tax: BigDecimal,
    val netAmount: BigDecimal,
    val date: LocalDate,
    val note: String = "",
    val realizedPnl: BigDecimal? = null,
    val matchedCostBasis: BigDecimal? = null,
    val borrowFee: BigDecimal = BigDecimal.ZERO,
    val interest: BigDecimal = BigDecimal.ZERO,
    val leverageAmount: BigDecimal = BigDecimal.ZERO,
    /**
     * 平倉時是否由使用者手動指定批次；false 為先進先出，重算時可以改配。
     * 開倉，以及 v11 之前記錄而無從得知的平倉為 null。
     */
    val isManualLotSelection: Boolean? = null,
) {
    /** 當沖類型可能是開倉或平倉，以是否有已實現損益區分 */
    val isClosing: Boolean
        get() = realizedPnl != null ||
            tradeType == TradeType.SELL_CASH ||
            tradeType == TradeType.SELL_MARGIN ||
            tradeType == TradeType.BUY_SHORT

    /** 這筆交易建立或沖銷的部位 */
    val positionKey: PositionKey
        get() = PositionKey(
            accountId = accountId,
            stockSymbol = stockSymbol.trim().uppercase(),
            kind = (if (isClosing) tradeType.closableOriginTypes().firstOrNull() ?: tradeType else tradeType).positionKind,
        )

    val signedCashFlow: BigDecimal
        get() = when (tradeType) {
            TradeType.STOCK_DIVIDEND -> BigDecimal.ZERO
            TradeType.BUY_MARGIN -> netAmount.subtract(leverageAmount).negate()
            TradeType.SELL_MARGIN -> netAmount.subtract(leverageAmount).subtract(interest)
            TradeType.SELL_SHORT -> if (leverageAmount.signum() > 0) {
                leverageAmount.add(borrowFee).negate()
            } else {
                netAmount
            }
            TradeType.BUY_SHORT -> if (leverageAmount.signum() > 0) {
                leverageAmount.add(interest).subtract(netAmount)
            } else {
                netAmount.negate()
            }
            else -> if (tradeType.isBuySide) netAmount.negate() else netAmount
        }
}
