package tw.com.investlife.domain.model

/**
 * 部位類別。同一類的批次由同一種交易平倉，股票分割時的畸零股也合併計算。
 */
enum class PositionKind {
    SPOT,
    MARGIN,
    SHORT,
    DAY_TRADE_SHORT,
}

/** 同一帳戶、同一檔股票、同一類別的部位 */
data class PositionKey(
    val accountId: Long,
    val stockSymbol: String,
    val kind: PositionKind,
)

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

    /** 開倉建立的部位類別；只能平倉的類型則是被沖銷的部位類別 */
    val positionKind: PositionKind
        get() = when (this) {
            BUY_CASH, SELL_CASH, DAY_TRADE_BUY_FIRST, STOCK_DIVIDEND -> PositionKind.SPOT
            BUY_MARGIN, SELL_MARGIN, DAY_TRADE_MARGIN_BUY -> PositionKind.MARGIN
            SELL_SHORT, BUY_SHORT, DAY_TRADE_SHORT_SELL -> PositionKind.SHORT
            DAY_TRADE_SELL_FIRST -> PositionKind.DAY_TRADE_SHORT
        }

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
