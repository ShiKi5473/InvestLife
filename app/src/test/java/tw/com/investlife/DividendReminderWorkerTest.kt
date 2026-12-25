package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.worker.DividendReminderWorker
import java.math.BigDecimal
import java.time.LocalDate

class DividendReminderWorkerTest {

    @Test
    fun distinctStocks_listsStockHeldInSeveralAccountsOnce() {
        val dividends = listOf(
            dividend(accountId = 1L, symbol = "0056"),
            dividend(accountId = 2L, symbol = "0056"),
            dividend(accountId = 2L, symbol = "00679b"),
            dividend(accountId = 3L, symbol = "00679B "),
        )

        val stocks = DividendReminderWorker.distinctStocks(dividends)

        assertEquals(listOf("0056", "00679b"), stocks.map { it.stockSymbol })
    }

    private fun dividend(accountId: Long, symbol: String) = Dividend(
        accountId = accountId,
        stockSymbol = symbol,
        exDate = LocalDate.of(2026, 12, 28),
        payDate = LocalDate.of(2027, 1, 20),
        cashPerShare = BigDecimal.ONE,
        stockPerShare = BigDecimal.ZERO,
        heldShares = BigDecimal("1000"),
        nhiFee = BigDecimal.ZERO,
        remittanceFee = BigDecimal.ZERO,
        netCash = BigDecimal("1000"),
    )
}
