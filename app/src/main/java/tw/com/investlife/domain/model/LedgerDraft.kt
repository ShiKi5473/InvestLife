package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 供定期定額與自然語言記帳使用的表單預填草稿模型。
 */
sealed class LedgerDraft {

    @Immutable
    data class TradeDraft(
        val stockSymbol: String? = null,
        val stockName: String? = null,
        val tradeType: TradeType? = null,
        val shares: BigDecimal? = null,
        val price: BigDecimal? = null,
        val date: LocalDate? = null,
        val note: String? = null,
    ) : LedgerDraft() {
        init {
            require(tradeType != TradeType.DAY_TRADE_SHORT_SELL) {
                "不支援開立或預填 DAY_TRADE_SHORT_SELL 交易"
            }
        }
    }

    @Immutable
    data class DividendDraft(
        val stockSymbol: String? = null,
        val stockName: String? = null,
        val exDate: LocalDate? = null,
        val payDate: LocalDate? = null,
        val cashPerShare: BigDecimal? = null,
        val stockPerShare: BigDecimal? = null,
        val heldShares: BigDecimal? = null,
        val nhiFee: BigDecimal? = null,
        val remittanceFee: BigDecimal? = null,
    ) : LedgerDraft()

    @Immutable
    data class CashFlowDraft(
        val type: CashFlowType? = null,
        val amount: BigDecimal? = null,
        val date: LocalDate? = null,
        val note: String? = null,
        /** 只說「提領」而沒說本金或盈餘時 [type] 為 null，但方向仍然確定 */
        val isWithdrawal: Boolean = type == CashFlowType.WITHDRAW_PROFIT || type == CashFlowType.WITHDRAW_CAPITAL,
    ) : LedgerDraft()
}
