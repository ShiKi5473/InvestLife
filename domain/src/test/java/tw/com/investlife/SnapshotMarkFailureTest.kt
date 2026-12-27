package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.DeleteTradeUseCase
import tw.com.investlife.domain.usecase.EditTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.ManagePledgeLoanUseCase
import tw.com.investlife.domain.usecase.ReplayPositionTradesUseCase
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate

/** 無法記下「過去的市值要重算」時，帳務也不可寫入；否則畫面顯示失敗、帳卻已經記好，使用者會重複記帳 */
class SnapshotMarkFailureTest {

    private val store = InMemoryLedgerStore()
    private val runner = FakeDatabaseTransactionRunner(store)
    private val accounts = FakeAccountRepository(store)
    private val transactions = FakeTransactionRepository(store)
    private val lots = FakeInventoryLotRepository(store)
    private val matches = FakeTradeLotMatchRepository(store)
    private val splits = FakeStockSplitRepository(store)
    private val pledges = FakePledgeRepository(store)
    private val preferences = FakeUserPreferencesRepository()
    private val cost = CalculateTradeCostUseCase()
    private val applySplit = ApplyStockSplitUseCase()
    private var isBroken = false
    private val invalidator = object : SnapshotInvalidator by NoOpSnapshotInvalidator {
        override suspend fun markDirty(fromDate: LocalDate) {
            if (isBroken) throw IOException("No space left on device")
        }
    }
    private val execute = ExecuteTradeUseCase(
        transactionRunner = runner,
        accountRepository = accounts,
        transactionRepository = transactions,
        inventoryLotRepository = lots,
        tradeLotMatchRepository = matches,
        stockSplitRepository = splits,
        userPreferencesRepository = preferences,
        calculateTradeCostUseCase = cost,
        applyStockSplitUseCase = applySplit,
        pledgeRepository = pledges,
        snapshotInvalidator = invalidator,
    )
    private val replay = ReplayPositionTradesUseCase(
        transactionRunner = runner,
        accountRepository = accounts,
        transactionRepository = transactions,
        inventoryLotRepository = lots,
        tradeLotMatchRepository = matches,
        stockSplitRepository = splits,
        userPreferencesRepository = preferences,
        calculateTradeCostUseCase = cost,
        applyStockSplitUseCase = applySplit,
        pledgeRepository = pledges,
        snapshotInvalidator = invalidator,
    )
    private val delete = DeleteTradeUseCase(
        transactionRunner = runner,
        transactionRepository = transactions,
        inventoryLotRepository = lots,
        tradeLotMatchRepository = matches,
        stockSplitRepository = splits,
        pledgeRepository = pledges,
        applyStockSplitUseCase = applySplit,
        replayPositionTradesUseCase = replay,
        recurringScheduleRepository = FakeRecurringScheduleRepository(),
        snapshotInvalidator = invalidator,
    )
    private val managePledge = ManagePledgeLoanUseCase(
        transactionRunner = runner,
        pledgeRepository = pledges,
        inventoryLotRepository = lots,
        transactionRepository = transactions,
        stockSplitRepository = splits,
        applyStockSplitUseCase = applySplit,
        snapshotInvalidator = invalidator,
    )

    @Test
    fun trades_areNotSavedWithoutTheMark() = runTest {
        val accountId = openAccount()
        execute(trade(accountId, TradeType.BUY_CASH, day = 1))
        val firstSell = execute(trade(accountId, TradeType.SELL_CASH, day = 5)).transaction
        val lastSell = execute(trade(accountId, TradeType.SELL_CASH, day = 9)).transaction

        assertSavedOnlyWithMark { execute(trade(accountId, TradeType.BUY_CASH, day = 10)) }
        assertSavedOnlyWithMark { replay.commitBackdatedTrade(trade(accountId, TradeType.BUY_CASH, day = 2)) }
        assertSavedOnlyWithMark {
            replay.commitEditTrade(
                EditTradeRequest(
                    transactionId = lastSell.id,
                    tradeType = lastSell.tradeType,
                    shares = lastSell.shares,
                    price = BigDecimal("130"),
                    date = lastSell.date,
                    note = "",
                ),
            )
        }
        // 第一筆賣出之後還有賣出，要整段重算；最後一筆可以直接刪除
        assertSavedOnlyWithMark { delete(firstSell.id) }
        assertSavedOnlyWithMark { delete(lastSell.id) }
    }

    @Test
    fun pledgeRecords_areNotSavedWithoutTheMark() = runTest {
        val accountId = openAccount()
        assertSavedOnlyWithMark {
            managePledge.saveLoan(
                accountId = accountId,
                existingLoanId = null,
                lender = "銀行",
                loanType = PledgeLoanType.BANK_PLEDGE,
                annualRatePercent = BigDecimal("2.5"),
                warningRatio = BigDecimal("150"),
                callRatio = BigDecimal("130"),
                startDate = date(1),
                maturityDate = null,
                note = "",
                initialCollateral = null,
                initialDrawAmount = BigDecimal("10000"),
                initialDrawAffectsCash = true,
            )
        }
        val loanId = store.pledgeLoans.keys.single()
        assertSavedOnlyWithMark {
            managePledge.addEvent(loanId, PledgeLoanEventType.REPAY, BigDecimal("3000"), date(2), true, "")
        }
        assertSavedOnlyWithMark { managePledge.deleteEvent(store.pledgeEvents.keys.last()) }
        assertSavedOnlyWithMark { managePledge.deleteLoan(loanId) }
    }

    /** 標記失敗時帳務不變；恢復正常後同一個操作可以存檔 */
    private suspend fun assertSavedOnlyWithMark(operation: suspend () -> Unit) {
        val before = store.snapshot()
        isBroken = true
        val error = runCatching { operation() }.exceptionOrNull()
        assertEquals("No space left on device", error?.message)
        assertEquals(before, store.snapshot())

        isBroken = false
        operation()
        assertNotEquals(before, store.snapshot())
    }

    private suspend fun openAccount(): Long = accounts.upsertAccount(
        Account(name = "測試帳戶", initialCapital = BigDecimal("1000000"), initialDate = date(0)),
    )

    private fun trade(accountId: Long, type: TradeType, day: Long) = ExecuteTradeRequest(
        accountId = accountId,
        stockSymbol = "2330",
        stockName = "台積電",
        tradeType = type,
        shares = BigDecimal(if (type == TradeType.BUY_CASH) 1000 else 200),
        price = BigDecimal("120"),
        date = date(day),
    )

    private fun date(day: Long): LocalDate = LocalDate.of(2026, 3, 2).plusDays(day)
}
