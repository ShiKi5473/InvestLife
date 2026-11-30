package tw.com.investlife.domain.model

/**
 * 台股交易類型
 */
enum class TradeType {
    BUY_CASH,
    SELL_CASH,
    BUY_MARGIN,
    SELL_MARGIN,
    SELL_SHORT,
    BUY_SHORT,
    DAY_TRADE_SELL_FIRST,
    DAY_TRADE_BUY_FIRST,
    DAY_TRADE_MARGIN_BUY,
    DAY_TRADE_SHORT_SELL,
    STOCK_DIVIDEND;

    val isBuySide: Boolean
        get() = when (this) {
            BUY_CASH,
            BUY_MARGIN,
            BUY_SHORT,
            DAY_TRADE_BUY_FIRST,
            DAY_TRADE_MARGIN_BUY,
            STOCK_DIVIDEND -> true

            SELL_CASH,
            SELL_MARGIN,
            SELL_SHORT,
            DAY_TRADE_SELL_FIRST,
            DAY_TRADE_SHORT_SELL -> false
        }

    val isSellSide: Boolean
        get() = !isBuySide

    val isDayTrade: Boolean
        get() = when (this) {
            DAY_TRADE_SELL_FIRST,
            DAY_TRADE_BUY_FIRST,
            DAY_TRADE_MARGIN_BUY,
            DAY_TRADE_SHORT_SELL -> true

            BUY_CASH,
            SELL_CASH,
            BUY_MARGIN,
            SELL_MARGIN,
            SELL_SHORT,
            BUY_SHORT,
            STOCK_DIVIDEND -> false
        }

    val isShortRelated: Boolean
        get() = this == SELL_SHORT || this == BUY_SHORT

    val isMarginRelated: Boolean
        get() = this == BUY_MARGIN || this == SELL_MARGIN

    /**
     * 依平倉交易類型回傳可被沖銷的開倉交易類型集合。
     */
    fun closableOriginTypes(): Set<TradeType> = when (this) {
        SELL_CASH -> SPOT_CASH_ORIGIN_TYPES
        SELL_MARGIN -> setOf(BUY_MARGIN, DAY_TRADE_MARGIN_BUY)
        BUY_SHORT -> setOf(SELL_SHORT, DAY_TRADE_SHORT_SELL)
        DAY_TRADE_SELL_FIRST -> setOf(DAY_TRADE_BUY_FIRST, BUY_CASH)
        DAY_TRADE_BUY_FIRST -> setOf(DAY_TRADE_SELL_FIRST)
        DAY_TRADE_SHORT_SELL -> setOf(DAY_TRADE_MARGIN_BUY, BUY_MARGIN)
        DAY_TRADE_MARGIN_BUY -> setOf(DAY_TRADE_SHORT_SELL)
        BUY_CASH, BUY_MARGIN, SELL_SHORT, STOCK_DIVIDEND -> emptySet()
    }

    companion object {
        /**
         * 現股來源開倉類型（可用於現股賣出與帳戶庫存設質上限計算）。
         */
        val SPOT_CASH_ORIGIN_TYPES: Set<TradeType> = setOf(
            BUY_CASH,
            DAY_TRADE_BUY_FIRST,
            STOCK_DIVIDEND,
        )
    }
}
