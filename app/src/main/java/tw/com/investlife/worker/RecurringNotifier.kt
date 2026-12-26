package tw.com.investlife.worker

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import tw.com.investlife.R
import tw.com.investlife.domain.repository.RecurringNotificationDispatcher
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 定期排程執行結果通知：
 * - 信貸自動還款登錄通知
 * - 定期定額自動扣款成交／現金不足提醒
 */
@Singleton
class RecurringNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val notificationPoster: NotificationPoster,
) : RecurringNotificationDispatcher {

    override fun notifyCreditPaymentCreated(
        scheduleId: Long,
        dueDate: LocalDate,
        loanName: String,
        principal: BigDecimal,
        interest: BigDecimal,
    ) {
        post(
            scheduleId = scheduleId,
            dueDate = dueDate,
            title = context.getString(R.string.recurring_notify_credit_title, loanName),
            body = context.getString(
                R.string.recurring_notify_credit_body,
                dueDate.toString(),
                principal.toNotificationAmount(),
                interest.toNotificationAmount(),
            ),
        )
    }

    override fun notifyDcaInsufficientCash(
        scheduleId: Long,
        dueDate: LocalDate,
        accountName: String,
        stockSymbol: String,
        requiredAmount: BigDecimal,
        availableCash: BigDecimal,
    ) {
        post(
            scheduleId = scheduleId,
            dueDate = dueDate,
            title = context.getString(R.string.recurring_notify_dca_insufficient_title, accountName, stockSymbol),
            body = context.getString(
                R.string.recurring_notify_dca_insufficient_body,
                requiredAmount.toNotificationAmount(),
                availableCash.toNotificationAmount(),
            ),
        )
    }

    override fun notifyDcaBudgetTooSmall(
        scheduleId: Long,
        dueDate: LocalDate,
        accountName: String,
        stockSymbol: String,
        budget: BigDecimal,
        price: BigDecimal,
    ) {
        post(
            scheduleId = scheduleId,
            dueDate = dueDate,
            title = context.getString(R.string.recurring_notify_dca_budget_title, accountName, stockSymbol),
            body = context.getString(
                R.string.recurring_notify_dca_budget_body,
                budget.toNotificationAmount(),
                price.stripTrailingZeros().toPlainString(),
            ),
        )
    }

    override fun notifyDcaExecuted(
        scheduleId: Long,
        dueDate: LocalDate,
        accountName: String,
        stockSymbol: String,
        shares: BigDecimal,
        price: BigDecimal,
    ) {
        post(
            scheduleId = scheduleId,
            dueDate = dueDate,
            title = context.getString(R.string.recurring_notify_dca_done_title, accountName, stockSymbol),
            body = context.getString(
                R.string.recurring_notify_dca_done_body,
                shares.stripTrailingZeros().toPlainString(),
                price.stripTrailingZeros().toPlainString(),
            ),
        )
    }

    private fun post(scheduleId: Long, dueDate: LocalDate, title: String, body: String) {
        notificationPoster.post(
            channel = AppNotificationChannel.RECURRING,
            notificationId = NotificationIds.recurring(scheduleId, dueDate.toEpochDay()),
            title = title,
            body = body,
        )
    }
}
