package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.Ledger
import java.math.BigDecimal
import java.time.LocalDate

class LedgerTest {
    private val date = LocalDate.of(2026, 1, 1)

    private fun cashFlow(id: Long, accountId: Long, day: Long) =
        CashFlow(id = id, accountId = accountId, type = CashFlowType.ADD_CAPITAL, amount = BigDecimal.ONE, date = date.plusDays(day))

    private fun lot(id: Long, accountId: Long, day: Long, order: Int) = InventoryLot(
        id = id,
        accountId = accountId,
        stockSymbol = "2330",
        buyTxId = id,
        originalShares = BigDecimal.TEN,
        remainingShares = BigDecimal.TEN,
        unitCost = BigDecimal.ONE,
        buyDate = date.plusDays(day),
        customSortOrder = order,
    )

    /** 帳戶頁依使用者排的順序顯示批次，資金異動由新到舊 */
    @Test
    fun ofAccount_keepsOnlyThatAccountInTheOrderTheAccountScreenShows() {
        val ledger = Ledger(
            accounts = listOf(1L, 2L).map { Account(id = it, name = "帳戶$it", initialCapital = BigDecimal.ONE, initialDate = date) },
            cashFlows = listOf(cashFlow(1, 1, 0), cashFlow(2, 2, 1), cashFlow(3, 1, 2), cashFlow(4, 1, 2)),
            openLots = listOf(
                lot(1, 1, day = 0, order = 2),
                lot(2, 2, day = 1, order = 0),
                lot(3, 1, day = 2, order = 1),
                lot(4, 1, day = 3, order = 1),
            ),
        ).ofAccount(1)

        assertEquals(listOf(1L), ledger.accounts.map { it.id })
        assertEquals(listOf(4L, 3L, 1L), ledger.cashFlows.map { it.id })
        assertEquals(listOf(3L, 4L, 1L), ledger.openLots.map { it.id })
    }
}
