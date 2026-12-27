package tw.com.investlife.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.TradingCalendar
import tw.com.investlife.domain.model.WeekendOnlyTradingCalendar
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.MarketBundleRepository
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
    private val marketBundleRepository: MarketBundleRepository,
    private val notificationPoster: NotificationPoster,
    private val workScheduler: WorkScheduler,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val result = runSuspendCatching {
            val today = LocalDate.now(TAIPEI_ZONE)
            buildReminders(
                dividends = dividendRepository.observeAll().first(),
                today = today,
                calendar = marketBundleRepository.loadTradingCalendar(),
            ).forEach { reminder ->
                notificationPoster.post(AppNotificationChannel.DIVIDEND, reminder.id, reminder.title, reminder.body)
            }
        }
        workScheduler.scheduleDividendCheckAt0830(ExistingWorkPolicy.REPLACE)
        return if (result.isSuccess) Result.success() else Result.failure()
    }

    companion object {
        /** 股利依帳戶各記一筆；通知中同一檔股票只列一次，入帳金額則合計所有帳戶 */
        internal fun buildReminders(
            dividends: List<Dividend>,
            today: LocalDate,
            calendar: TradingCalendar = WeekendOnlyTradingCalendar,
        ): List<DividendReminder> = buildList {
            val exToday = distinctStocks(dividends.filter { it.exDate == today })
            if (exToday.isNotEmpty()) {
                add(
                    DividendReminder(
                        id = NotificationIds.EX_DIVIDEND_TODAY,
                        title = "今日除權息提醒 (${exToday.size} 檔)",
                        body = "今日為 ${exToday.joinToString("、") { it.label() }} 之除權息交易日。",
                    ),
                )
            }

            // 連假前一個交易日就要預告，休市日收到通知已來不及調整持股
            val nextTradingDay = calendar.nextTradingDay(today)
            val exNext = if (calendar.isTradingDay(today)) {
                distinctStocks(dividends.filter { it.exDate > today && it.exDate <= nextTradingDay })
            } else {
                emptyList()
            }
            if (exNext.isNotEmpty()) {
                val dayLabel = if (nextTradingDay == today.plusDays(1)) {
                    "明日"
                } else {
                    "下一個交易日（${nextTradingDay.monthValue}/${nextTradingDay.dayOfMonth}）"
                }
                add(
                    DividendReminder(
                        id = NotificationIds.EX_DIVIDEND_NEXT_TRADING_DAY,
                        title = "${dayLabel}除權息預告 (${exNext.size} 檔)",
                        body = "${exNext.joinToString("、") { it.label() }} 將於${dayLabel}除權息，請留意持倉規劃。",
                    ),
                )
            }

            val payToday = dividends.filter { it.payDate == today }
            if (payToday.isNotEmpty()) {
                val totalCash = payToday.fold(BigDecimal.ZERO) { acc, d -> acc.add(d.netCash) }
                val symbols = distinctStocks(payToday).joinToString("、") { it.stockSymbol }
                add(
                    DividendReminder(
                        id = NotificationIds.DIVIDEND_PAY_TODAY,
                        title = "今日股利發放通知 (${payToday.size} 筆)",
                        body = if (totalCash.signum() > 0) {
                            "$symbols 今日入帳，實收現金股利合計 NT$ ${totalCash.toNotificationAmount()}。"
                        } else {
                            "$symbols 的股票股利今日發放。"
                        },
                    ),
                )
            }
        }

        /** 同一檔股票有多筆時，優先保留有填股票名稱的紀錄 */
        private fun distinctStocks(dividends: List<Dividend>): List<Dividend> =
            dividends.groupBy { it.stockSymbol.trim().uppercase() }.values.map { records ->
                records.firstOrNull { it.stockName.isNotBlank() && it.stockName != it.stockSymbol } ?: records.first()
            }

        private fun Dividend.label(): String {
            val symbol = stockSymbol.trim()
            val name = stockName.trim()
            return if (name.isEmpty() || name.equals(symbol, ignoreCase = true)) symbol else "$symbol $name"
        }
    }
}

internal data class DividendReminder(
    val id: Int,
    val title: String,
    val body: String,
)
