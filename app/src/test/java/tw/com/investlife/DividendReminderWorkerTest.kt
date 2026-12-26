package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.HolidayTradingCalendar
import tw.com.investlife.worker.DividendReminderWorker
import java.math.BigDecimal
import java.time.LocalDate

class DividendReminderWorkerTest {

    private val today = LocalDate.of(2026, 12, 28)

    @Test
    fun exDividendReminders_listStockHeldInSeveralAccountsOnce() {
        for ((exDate, title) in listOf(today to "今日除權息提醒 (2 檔)", today.plusDays(1) to "明日除權息預告 (2 檔)")) {
            val reminder = DividendReminderWorker.buildReminders(
                listOf(
                    dividend(accountId = 1L, symbol = "0056", name = "", exDate = exDate),
                    dividend(accountId = 2L, symbol = "0056 ", name = "元大高股息", exDate = exDate),
                    dividend(accountId = 2L, symbol = "2330", name = "台積電", exDate = exDate),
                ),
                today,
            ).single()

            assertEquals(title, reminder.title)
            // 優先使用有填名稱的紀錄
            assertEquals(1, reminder.body.split("0056").size - 1)
            assertTrue(reminder.body, "元大高股息、2330 台積電" in reminder.body)
        }
    }

    @Test
    fun paymentReminder_sumsAllAccountsButListsStockOnce() {
        val reminder = DividendReminderWorker.buildReminders(
            listOf(
                dividend(accountId = 1L, symbol = "0056", payDate = today, netCash = "1000"),
                dividend(accountId = 2L, symbol = "0056", payDate = today, netCash = "2500"),
            ),
            today,
        ).single()

        assertEquals("今日股利發放通知 (2 筆)", reminder.title)
        assertEquals("0056 今日入帳，實收現金股利合計 NT$ 3,500。", reminder.body)
    }

    @Test
    fun noRemindersWithoutEventsTodayOrTomorrow() {
        assertTrue(DividendReminderWorker.buildReminders(listOf(dividend(accountId = 1L, symbol = "0056")), today).isEmpty())
    }

    @Test
    fun exDividendAfterHoliday_isAnnouncedOnLastTradingDayBefore() {
        val newYear = LocalDate.of(2027, 1, 1)
        val calendar = HolidayTradingCalendar(setOf(newYear))
        val dividends = listOf(dividend(accountId = 1L, symbol = "0056", exDate = LocalDate.of(2027, 1, 4)))
        val reminder = DividendReminderWorker.buildReminders(dividends, LocalDate.of(2026, 12, 31), calendar).single()

        assertEquals("下一個交易日（1/4）除權息預告 (1 檔)", reminder.title)
        for (closedDay in listOf(newYear, LocalDate.of(2027, 1, 3))) {
            assertTrue(DividendReminderWorker.buildReminders(dividends, closedDay, calendar).isEmpty())
        }
    }

    @Test
    fun stockOnlyDividend_doesNotClaimCashIncome() {
        val reminder = DividendReminderWorker.buildReminders(
            listOf(dividend(accountId = 1L, symbol = "2330", name = "2330", payDate = today, netCash = "0")),
            today,
        ).single()

        assertEquals("2330 的股票股利今日發放。", reminder.body)
    }

    @Test
    fun stockNameSameAsSymbol_isNotRepeated() {
        val reminder = DividendReminderWorker.buildReminders(
            listOf(dividend(accountId = 1L, symbol = "2330", name = "2330", exDate = today)),
            today,
        ).single()

        assertEquals("今日為 2330 之除權息交易日。", reminder.body)
    }

    private fun dividend(
        accountId: Long,
        symbol: String,
        name: String = "",
        exDate: LocalDate = LocalDate.of(2026, 10, 1),
        payDate: LocalDate = LocalDate.of(2027, 1, 20),
        netCash: String = "1000",
    ) = Dividend(
        accountId = accountId,
        stockSymbol = symbol,
        stockName = name,
        exDate = exDate,
        payDate = payDate,
        cashPerShare = BigDecimal.ONE,
        stockPerShare = BigDecimal.ZERO,
        heldShares = BigDecimal("1000"),
        nhiFee = BigDecimal.ZERO,
        remittanceFee = BigDecimal.ZERO,
        netCash = BigDecimal(netCash),
    )
}
