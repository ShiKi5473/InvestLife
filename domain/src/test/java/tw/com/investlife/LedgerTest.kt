package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.Ledger
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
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

    /** 混進別的帳戶會算錯現金與損益；擔保品、還款與排程要保留全部，由計算時再挑選 */
    @Test
    fun ofAccount_dropsEveryRowOfOtherAccounts() {
        fun <T> both(create: (Long) -> T): List<T> = listOf(create(1L), create(2L))
        val all = Ledger(
            transactions = both(::transaction),
            matches = both(::match),
            dividends = both(::dividend),
            pledgeLoans = both { id ->
                PledgeLoan(
                    id = id,
                    accountId = id,
                    lender = "券商",
                    loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                    annualRate = BigDecimal.ONE,
                    startDate = date,
                )
            },
            pledgeCollaterals = both { id ->
                PledgeCollateral(
                    id = id,
                    loanId = id,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    shares = BigDecimal.TEN,
                    source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                    pledgedDate = date,
                )
            },
            pledgeEvents = both { id ->
                PledgeLoanEvent(id = id, loanId = id, type = PledgeLoanEventType.DRAW, amount = BigDecimal.TEN, date = date)
            },
            creditLoans = both { id ->
                CreditLoan(
                    id = id,
                    name = "信貸",
                    bank = "銀行",
                    principal = BigDecimal.TEN,
                    startDate = date,
                    termMonths = 12,
                    paymentDay = 5,
                    depositAccountId = id,
                )
            },
        )

        val ledger = all.ofAccount(2)

        assertEquals(listOf(2L), ledger.transactions.map { it.id })
        assertEquals(listOf(2L), ledger.matches.map { it.id })
        assertEquals(listOf(2L), ledger.dividends.map { it.id })
        assertEquals(listOf(2L), ledger.pledgeLoans.map { it.id })
        assertEquals(all.pledgeCollaterals, ledger.pledgeCollaterals)
        assertEquals(all.pledgeEvents, ledger.pledgeEvents)
        assertEquals(all.creditLoans, ledger.creditLoans)
    }

    private fun transaction(accountId: Long) = Transaction(
        id = accountId,
        accountId = accountId,
        stockSymbol = "2330",
        stockName = "台積電",
        tradeType = TradeType.BUY_CASH,
        shares = BigDecimal.TEN,
        price = BigDecimal.ONE,
        fee = BigDecimal.ZERO,
        tax = BigDecimal.ZERO,
        netAmount = BigDecimal.TEN,
        date = date,
    )

    private fun match(accountId: Long) = TradeLotMatch(
        id = accountId,
        closeTxId = accountId,
        openTxId = accountId,
        lotId = accountId,
        accountId = accountId,
        stockSymbol = "2330",
        stockName = "台積電",
        matchedShares = BigDecimal.ONE,
        openDate = date,
        openUnitCost = BigDecimal.ONE,
        closeDate = date,
        closePrice = BigDecimal.ONE,
        allocatedCostBasis = BigDecimal.ONE,
        allocatedNetProceeds = BigDecimal.ONE,
        allocatedFee = BigDecimal.ZERO,
        allocatedTax = BigDecimal.ZERO,
        realizedPnl = BigDecimal.ZERO,
    )

    private fun dividend(accountId: Long) = Dividend(
        id = accountId,
        accountId = accountId,
        stockSymbol = "2330",
        exDate = date,
        payDate = date,
        cashPerShare = BigDecimal.ONE,
        stockPerShare = BigDecimal.ZERO,
        heldShares = BigDecimal.TEN,
        nhiFee = BigDecimal.ZERO,
        remittanceFee = BigDecimal.ZERO,
        netCash = BigDecimal.TEN,
    )
}
