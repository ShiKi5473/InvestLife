package tw.com.investlife.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import tw.com.investlife.R
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.util.runSuspendCatching
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 每日 08:30 檢查 DividendEntity 的除權息日與發放日並發送本地通知
 */
@HiltWorker
class DividendReminderWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val dividendRepository: DividendRepository,
    private val workScheduler: WorkScheduler,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val result = runSuspendCatching {
            val today = LocalDate.now(WorkScheduler.TAIPEI_ZONE)
            val reminders = buildReminders(dividendRepository.observeAll().first(), today)
            if (reminders.isEmpty()) {
                return@runSuspendCatching
            }

            ensureNotificationChannel()

            val hasPermission = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasPermission) {
                return@runSuspendCatching
            }

            val manager = NotificationManagerCompat.from(applicationContext)
            if (!manager.areNotificationsEnabled()) {
                return@runSuspendCatching
            }

            reminders.forEach(::postNotification)
        }
        workScheduler.scheduleDividendCheckAt0830(ExistingWorkPolicy.REPLACE)
        return if (result.isSuccess) Result.success() else Result.failure()
    }

    private fun ensureNotificationChannel() {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "除權息與股利發放提醒",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "每日上午提醒當日／隔日除權息與股利發放日"
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun postNotification(reminder: DividendReminder) {
        if (ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(reminder.title)
            .setContentText(reminder.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reminder.body))
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(applicationContext).notify(reminder.id, notification)
    }

    companion object {
        const val CHANNEL_ID = "investlife_dividend_channel"
        private const val NOTIFICATION_ID_EX_TODAY = 1001
        private const val NOTIFICATION_ID_EX_TOMORROW = 1002
        private const val NOTIFICATION_ID_PAY_TODAY = 1003

        /** 股利依帳戶各記一筆；通知中同一檔股票只列一次，入帳金額則合計所有帳戶 */
        internal fun buildReminders(dividends: List<Dividend>, today: LocalDate): List<DividendReminder> = buildList {
            val exToday = distinctStocks(dividends.filter { it.exDate == today })
            if (exToday.isNotEmpty()) {
                add(
                    DividendReminder(
                        id = NOTIFICATION_ID_EX_TODAY,
                        title = "今日除權息提醒 (${exToday.size} 檔)",
                        body = "今日為 ${exToday.joinToString("、") { it.label() }} 之除權息交易日。",
                    ),
                )
            }

            val exTomorrow = distinctStocks(dividends.filter { it.exDate == today.plusDays(1) })
            if (exTomorrow.isNotEmpty()) {
                add(
                    DividendReminder(
                        id = NOTIFICATION_ID_EX_TOMORROW,
                        title = "明日除權息預告 (${exTomorrow.size} 檔)",
                        body = "${exTomorrow.joinToString("、") { it.label() }} 將於明日除權息，請留意持倉規劃。",
                    ),
                )
            }

            val payToday = dividends.filter { it.payDate == today }
            if (payToday.isNotEmpty()) {
                val totalCash = payToday.fold(BigDecimal.ZERO) { acc, d -> acc.add(d.netCash) }
                val symbols = distinctStocks(payToday).joinToString("、") { it.stockSymbol }
                add(
                    DividendReminder(
                        id = NOTIFICATION_ID_PAY_TODAY,
                        title = "今日股利發放通知 (${payToday.size} 筆)",
                        body = "$symbols 今日入帳，實收現金股利合計 NT$ ${totalCash.toPlainString()}。",
                    ),
                )
            }
        }

        /** 同一檔股票有多筆時，優先保留有填股票名稱的紀錄 */
        private fun distinctStocks(dividends: List<Dividend>): List<Dividend> =
            dividends.groupBy { it.stockSymbol.trim().uppercase() }.values.map { records ->
                records.firstOrNull { it.stockName.isNotBlank() && it.stockName != it.stockSymbol } ?: records.first()
            }

        private fun Dividend.label(): String = "$stockSymbol $stockName".trim()
    }
}

internal data class DividendReminder(
    val id: Int,
    val title: String,
    val body: String,
)
