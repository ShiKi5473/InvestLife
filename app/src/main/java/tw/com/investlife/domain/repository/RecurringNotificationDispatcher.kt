package tw.com.investlife.domain.repository

import java.math.BigDecimal
import java.time.LocalDate

interface RecurringNotificationDispatcher {
    fun notifyCreditPaymentCreated(
        scheduleId: Long,
        dueDate: LocalDate,
        loanName: String,
        principal: BigDecimal,
        interest: BigDecimal,
    )

    fun notifyDcaInsufficientCash(
        scheduleId: Long,
        dueDate: LocalDate,
        accountName: String,
        stockSymbol: String,
        requiredAmount: BigDecimal,
        availableCash: BigDecimal,
    )

    fun notifyDcaBudgetTooSmall(
        scheduleId: Long,
        dueDate: LocalDate,
        accountName: String,
        stockSymbol: String,
        budget: BigDecimal,
        price: BigDecimal,
    )

    fun notifyDcaExecuted(
        scheduleId: Long,
        dueDate: LocalDate,
        accountName: String,
        stockSymbol: String,
        shares: BigDecimal,
        price: BigDecimal,
    )
}

object NoOpRecurringNotificationDispatcher : RecurringNotificationDispatcher {
    override fun notifyCreditPaymentCreated(
        scheduleId: Long,
        dueDate: LocalDate,
        loanName: String,
        principal: BigDecimal,
        interest: BigDecimal,
    ) = Unit

    override fun notifyDcaInsufficientCash(
        scheduleId: Long,
        dueDate: LocalDate,
        accountName: String,
        stockSymbol: String,
        requiredAmount: BigDecimal,
        availableCash: BigDecimal,
    ) = Unit

    override fun notifyDcaBudgetTooSmall(
        scheduleId: Long,
        dueDate: LocalDate,
        accountName: String,
        stockSymbol: String,
        budget: BigDecimal,
        price: BigDecimal,
    ) = Unit

    override fun notifyDcaExecuted(
        scheduleId: Long,
        dueDate: LocalDate,
        accountName: String,
        stockSymbol: String,
        shares: BigDecimal,
        price: BigDecimal,
    ) = Unit
}
