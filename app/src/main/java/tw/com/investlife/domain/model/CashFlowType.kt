package tw.com.investlife.domain.model

/**
 * 帳戶資金進出類型
 */
enum class CashFlowType {
    /** 新增本金 */
    ADD_CAPITAL,

    /** 回補提領（歸還先前已提領盈餘） */
    REPLENISH,

    /** 提領盈餘 */
    WITHDRAW_PROFIT,

    /** 提領本金 */
    WITHDRAW_CAPITAL,
}
