package tw.com.investlife.domain.repository

import java.math.BigDecimal
import java.time.LocalDate

interface RecurringNotificationDispatcher {
    fun notifyCreditPaymentCreated(
        loanName: String,
        dueDate: LocalDate,
        principal: BigDecimal,
        interest: BigDecimal,
    )

    fun notifyDcaInsufficientCash(
        accountName: String,
        stockSymbol: String,
        requiredAmount: BigDecimal,
        availableCash: BigDecimal,
    )

    fun notifyDcaExecuted(
        accountName: String,
        stockSymbol: String,
        shares: BigDecimal,
        price: BigDecimal,
    )
}

object NoOpRecurringNotificationDispatcher : RecurringNotificationDispatcher {
    override fun notifyCreditPaymentCreated(
        loanName: String,
        dueDate: LocalDate,
        principal: BigDecimal,
        interest: BigDecimal,
    ) = Unit

    override fun notifyDcaInsufficientCash(
        accountName: String,
        stockSymbol: String,
        requiredAmount: BigDecimal,
        availableCash: BigDecimal,
    ) = Unit

    override fun notifyDcaExecuted(
        accountName: String,
        stockSymbol: String,
        shares: BigDecimal,
        price: BigDecimal,
    ) = Unit
}
