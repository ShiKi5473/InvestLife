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
}
