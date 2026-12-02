package tw.com.investlife.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import tw.com.investlife.R
import tw.com.investlife.domain.repository.RecurringNotificationDispatcher
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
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
) : RecurringNotificationDispatcher {

    private val sequence = AtomicInteger(0)

    override fun notifyCreditPaymentCreated(
        loanName: String,
        dueDate: LocalDate,
        principal: BigDecimal,
        interest: BigDecimal,
    ) {
        postNotification(
            notificationId = BASE_NOTIFICATION_ID + (sequence.incrementAndGet() and 0x0FFF),
            title = context.getString(R.string.recurring_notify_credit_title, loanName),
            body = context.getString(
                R.string.recurring_notify_credit_body,
                dueDate.toString(),
                principal.setScale(0, RoundingMode.HALF_UP).toPlainString(),
                interest.setScale(0, RoundingMode.HALF_UP).toPlainString(),
            ),
        )
    }

    override fun notifyDcaInsufficientCash(
        accountName: String,
        stockSymbol: String,
        requiredAmount: BigDecimal,
        availableCash: BigDecimal,
    ) {
        postNotification(
            notificationId = BASE_NOTIFICATION_ID + (sequence.incrementAndGet() and 0x0FFF),
            title = context.getString(R.string.recurring_notify_dca_insufficient_title, accountName, stockSymbol),
            body = context.getString(
                R.string.recurring_notify_dca_insufficient_body,
                requiredAmount.setScale(0, RoundingMode.HALF_UP).toPlainString(),
                availableCash.setScale(0, RoundingMode.HALF_UP).toPlainString(),
            ),
        )
    }

    override fun notifyDcaExecuted(
        accountName: String,
        stockSymbol: String,
        shares: BigDecimal,
        price: BigDecimal,
    ) {
        postNotification(
            notificationId = BASE_NOTIFICATION_ID + (sequence.incrementAndGet() and 0x0FFF),
            title = context.getString(R.string.recurring_notify_dca_done_title, accountName, stockSymbol),
            body = context.getString(
                R.string.recurring_notify_dca_done_body,
                shares.stripTrailingZeros().toPlainString(),
                price.stripTrailingZeros().toPlainString(),
            ),
        )
    }

    private fun ensureNotificationChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.recurring_notify_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.recurring_notify_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun postNotification(notificationId: Int, title: String, body: String) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) return
        val notificationManager = NotificationManagerCompat.from(context)
        if (!notificationManager.areNotificationsEnabled()) return
        ensureNotificationChannel()

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()

        notificationManager.notify(notificationId, notification)
    }

    companion object {
        const val CHANNEL_ID = "investlife_recurring_channel"
        private const val BASE_NOTIFICATION_ID = 40_000
    }
}
