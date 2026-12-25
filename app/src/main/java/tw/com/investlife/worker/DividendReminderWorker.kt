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
            val tomorrow = today.plusDays(1)
            val allDividends = dividendRepository.observeAll().first()

            val exToday = distinctStocks(allDividends.filter { it.exDate == today })
            val exTomorrow = distinctStocks(allDividends.filter { it.exDate == tomorrow })
            val payToday = allDividends.filter { it.payDate == today }

            if (exToday.isEmpty() && exTomorrow.isEmpty() && payToday.isEmpty()) {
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

            if (exToday.isNotEmpty()) {
                val symbols = exToday.joinToString("、") { "${it.stockSymbol} ${it.stockName}".trim() }
                postNotification(
                    id = NOTIFICATION_ID_EX_TODAY,
                    title = "今日除權息提醒 (${exToday.size} 檔)",
                    body = "今日為 $symbols 之除權息交易日。",
                )
            }

            if (exTomorrow.isNotEmpty()) {
                val symbols = exTomorrow.joinToString("、") { "${it.stockSymbol} ${it.stockName}".trim() }
                postNotification(
                    id = NOTIFICATION_ID_EX_TOMORROW,
                    title = "明日除權息預告 (${exTomorrow.size} 檔)",
                    body = "$symbols 將於明日除權息，請留意持倉規劃。",
                )
            }

            if (payToday.isNotEmpty()) {
                val totalCash = payToday.fold(java.math.BigDecimal.ZERO) { acc, d -> acc.add(d.netCash) }
                val symbols = distinctStocks(payToday).joinToString("、") { it.stockSymbol }
                postNotification(
                    id = NOTIFICATION_ID_PAY_TODAY,
                    title = "今日股利發放通知 (${payToday.size} 筆)",
                    body = "$symbols 今日入帳，實收現金股利合計 NT$ ${totalCash.toPlainString()}。",
                )
            }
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

    private fun postNotification(id: Int, title: String, body: String) {
        if (ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(applicationContext).notify(id, notification)
    }

    companion object {
        /** 股利依帳戶各記一筆，同一檔股票在通知中只列一次 */
        internal fun distinctStocks(dividends: List<Dividend>): List<Dividend> =
            dividends.distinctBy { it.stockSymbol.trim().uppercase() }

        const val CHANNEL_ID = "investlife_dividend_channel"
        private const val NOTIFICATION_ID_EX_TODAY = 1001
        private const val NOTIFICATION_ID_EX_TOMORROW = 1002
        private const val NOTIFICATION_ID_PAY_TODAY = 1003
    }
}
