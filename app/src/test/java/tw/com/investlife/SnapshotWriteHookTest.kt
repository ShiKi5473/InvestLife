package tw.com.investlife

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.DirtyMark
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.CashFlowInputMode
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.RecordCashFlowUseCase
import tw.com.investlife.domain.usecase.RecordStockDividendUseCase
import tw.com.investlife.ui.account.detail.AccountDetailViewModel
import tw.com.investlife.ui.account.editor.AccountEditorViewModel
import tw.com.investlife.ui.tools.splits.StockSplitManageViewModel
import java.math.BigDecimal
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class SnapshotWriteHookTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setupDispatcher() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDownDispatcher() {
        Dispatchers.resetMain()
    }

    private class RecordingInvalidator : SnapshotInvalidator {
        val calls = mutableListOf<LocalDate>()
        override suspend fun markDirty(fromDate: LocalDate) {
            calls.add(fromDate)
        }
        override suspend fun peek(): DirtyMark? = null
        override suspend fun clearIfUnchanged(mark: DirtyMark) = Unit
    }

    private class CountingTransactionRunner(
        private val delegate: DatabaseTransactionRunner,
    ) : DatabaseTransactionRunner {
        var count = 0
        override suspend fun <T> invoke(block: suspend () -> T): T {
            count++
            return delegate(block)
        }
    }

    @Test
    fun allWritePoints_markDirtyWithExpectedEarliestDate_andPledgeWritesAreAtomic() = runTest {
        val store = InMemoryLedgerStore()
        val countingRunner = CountingTransactionRunner(FakeDatabaseTransactionRunner(store))
        val accountRepo = FakeAccountRepository(store)
        val cashFlowRepo = FakeCashFlowRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val dividendRepo = FakeDividendRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val quoteRepo = FakeStockQuoteRepository()
        val prefsRepo = FakeUserPreferencesRepository()
        val pledgeRepo = FakePledgeRepository(store)
        val invalidator = RecordingInvalidator()

        val applySplit = ApplyStockSplitUseCase()
        val calcCost = CalculateTradeCostUseCase()
        val allocateDividend = AllocateDividendUseCase(applySplit)
        val calcNhi = CalculateDividendNhiUseCase()
        val calcPledge = CalculatePledgeStatusUseCase()
        val calcMetrics = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            dividendRepository = dividendRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            applyStockSplitUseCase = applySplit,
            calculateTradeCostUseCase = calcCost,
            allocateDividendUseCase = allocateDividend,
            pledgeRepository = pledgeRepo,
        )
        val executeTrade = ExecuteTradeUseCase(
            transactionRunner = countingRunner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = calcCost,
            applyStockSplitUseCase = applySplit,
            pledgeRepository = pledgeRepo,
            snapshotInvalidator = invalidator,
        )
        val recordCashFlow = RecordCashFlowUseCase(
            transactionRunner = countingRunner,
            cashFlowRepository = cashFlowRepo,
            calculateAccountMetricsUseCase = calcMetrics,
            snapshotInvalidator = invalidator,
        )
        val recordDividend = RecordStockDividendUseCase(
            dividendRepository = dividendRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            calculateDividendNhiUseCase = calcNhi,
            transactionRunner = countingRunner,
            snapshotInvalidator = invalidator,
        )

        val accountId = accountRepo.upsertAccount(
            Account(name = "掛鉤測試戶", initialCapital = BigDecimal("1000000"), initialDate = LocalDate.of(2026, 1, 1)),
        )

        // 1. ExecuteTradeUseCase -> request.date
        val tradeDate = LocalDate.of(2026, 2, 10)
        executeTrade(ExecuteTradeRequest(accountId, "2330", "台積電", TradeType.BUY_CASH, BigDecimal("1000"), BigDecimal("900"), tradeDate))
        assertEquals(listOf(tradeDate), invalidator.calls)
        invalidator.calls.clear()

        // 2. RecordStockDividendUseCase.save (新增 -> payDate; 編輯 -> min(old, new)) & delete -> oldPayDate
        val divPayOld = LocalDate.of(2026, 3, 20)
        val divPayNew = LocalDate.of(2026, 3, 15)
        val divId = recordDividend.save(
            Dividend(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                exDate = LocalDate.of(2026, 3, 1),
                payDate = divPayOld,
                cashPerShare = BigDecimal("4"),
                stockPerShare = BigDecimal.ZERO,
                heldShares = BigDecimal("1000"),
                nhiFee = BigDecimal.ZERO,
                remittanceFee = BigDecimal.ZERO,
                netCash = BigDecimal("4000"),
            ),
        )
        assertEquals(listOf(divPayOld), invalidator.calls)
        invalidator.calls.clear()

        recordDividend.save(
            Dividend(
                id = divId,
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                exDate = LocalDate.of(2026, 3, 1),
                payDate = divPayOld.plusDays(5),
                cashPerShare = BigDecimal("4"),
                stockPerShare = BigDecimal.ZERO,
                heldShares = BigDecimal("1000"),
                nhiFee = BigDecimal.ZERO,
                remittanceFee = BigDecimal.ZERO,
                netCash = BigDecimal("4000"),
            ),
        )
        assertEquals(listOf(divPayOld), invalidator.calls)
        invalidator.calls.clear()

        recordDividend.save(
            Dividend(
                id = divId,
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                exDate = LocalDate.of(2026, 3, 1),
                payDate = divPayNew,
                cashPerShare = BigDecimal("4"),
                stockPerShare = BigDecimal.ZERO,
                heldShares = BigDecimal("1000"),
                nhiFee = BigDecimal.ZERO,
                remittanceFee = BigDecimal.ZERO,
                netCash = BigDecimal("4000"),
            ),
        )
        assertEquals(listOf(divPayNew), invalidator.calls)
        invalidator.calls.clear()

        recordDividend.delete(divId)
        assertEquals(listOf(divPayNew), invalidator.calls)
        invalidator.calls.clear()

        // 3. RecordCashFlowUseCase.invoke -> date
        val cfDate = LocalDate.of(2026, 4, 2)
        recordCashFlow(accountId, CashFlowInputMode.ADD_CAPITAL, BigDecimal("50000"), cfDate, "")
        assertEquals(listOf(cfDate), invalidator.calls)
        invalidator.calls.clear()

        // 準備一組同 groupId 但不同 date 的資金異動供 deleteCashFlow 測試
        val cfGroupEarliest = LocalDate.of(2026, 4, 5)
        val cf1Id = cashFlowRepo.insert(CashFlow(accountId = accountId, type = CashFlowType.WITHDRAW_PROFIT, amount = BigDecimal("1000"), date = cfGroupEarliest, groupId = 100L))
        val cf2Id = cashFlowRepo.insert(CashFlow(accountId = accountId, type = CashFlowType.WITHDRAW_CAPITAL, amount = BigDecimal("2000"), date = LocalDate.of(2026, 4, 8), groupId = 100L))

        val detailVm = AccountDetailViewModel(
            accountIdForTest = accountId,
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            dividendRepository = dividendRepo,
            stockSplitRepository = splitRepo,
            stockQuoteRepository = quoteRepo,
            userPreferencesRepository = prefsRepo,
            pledgeRepository = pledgeRepo,
            transactionRunner = countingRunner,
            calculateAccountMetricsUseCase = calcMetrics,
            calculateTradeCostUseCase = calcCost,
            applyStockSplitUseCase = applySplit,
            allocateDividendUseCase = allocateDividend,
            executeTradeUseCase = executeTrade,
            recordCashFlowUseCase = recordCashFlow,
            recordStockDividendUseCase = recordDividend,
            calculateDividendNhiUseCase = calcNhi,
            calculatePledgeStatusUseCase = calcPledge,
            snapshotInvalidator = invalidator,
        )

        // 4. AccountDetailViewModel.deleteCashFlow -> 同 groupId 最早 date
        detailVm.deleteCashFlow(cf2Id)
        advanceUntilIdle()
        assertEquals(listOf(cfGroupEarliest), invalidator.calls)
        assertTrue(store.cashFlows[cf1Id] == null && store.cashFlows[cf2Id] == null)
        invalidator.calls.clear()

        // 5. savePledgeLoan：新增含初始撥款 -> startDate；編輯 -> 不標記
        val loanStart = LocalDate.of(2026, 5, 1)
        detailVm.savePledgeLoan(
            existingLoanId = null,
            lender = "元大證金",
            loanType = PledgeLoanType.BROKER_UNRESTRICTED,
            annualRatePercent = BigDecimal("2.5"),
            warningRatio = BigDecimal("150"),
            callRatio = BigDecimal("130"),
            startDate = loanStart,
            maturityDate = null,
            note = "",
            initialCollateral = null,
            initialDrawAmount = BigDecimal("200000"),
            initialDrawAffectsCash = true,
        )
        advanceUntilIdle()
        assertEquals(listOf(loanStart), invalidator.calls)
        invalidator.calls.clear()
        val loan = pledgeRepo.getLoansByAccount(accountId).single()

        detailVm.savePledgeLoan(
            existingLoanId = loan.id,
            lender = "元大證金改名",
            loanType = PledgeLoanType.BROKER_UNRESTRICTED,
            annualRatePercent = BigDecimal("2.6"),
            warningRatio = BigDecimal("150"),
            callRatio = BigDecimal("130"),
            startDate = loanStart,
            maturityDate = null,
            note = "",
            initialCollateral = null,
            initialDrawAmount = null,
            initialDrawAffectsCash = true,
        )
        advanceUntilIdle()
        assertTrue(invalidator.calls.isEmpty())

        // 6. addPledgeLoanEvent -> event.date；且包在 transactionRunner
        val eventDate = LocalDate.of(2026, 5, 10)
        val runnerBeforePledge = countingRunner.count
        detailVm.addPledgeLoanEvent(loan.id, PledgeLoanEventType.REPAY, BigDecimal("50000"), eventDate, true, "")
        advanceUntilIdle()
        assertEquals(listOf(eventDate), invalidator.calls)
        assertEquals(runnerBeforePledge + 1, countingRunner.count)
        invalidator.calls.clear()

        // 7. deletePledgeLoanEvent -> 該事件日期；且包在 transactionRunner
        val repayEvent = pledgeRepo.getAllEvents().first { it.date == eventDate }
        detailVm.deletePledgeLoanEvent(repayEvent.id)
        advanceUntilIdle()
        assertEquals(listOf(eventDate), invalidator.calls)
        assertEquals(runnerBeforePledge + 2, countingRunner.count)
        invalidator.calls.clear()

        // 8. 擔保品與狀態變更：不標記 dirty，但須包在 transactionRunner
        detailVm.addPledgeCollateral(loan.id, "2330", "台積電", BigDecimal("500"), PledgeCollateralSource.ACCOUNT_INVENTORY, LocalDate.of(2026, 5, 11))
        advanceUntilIdle()
        val collateral = pledgeRepo.getAllCollaterals().single()
        detailVm.releasePledgeCollateral(collateral, LocalDate.of(2026, 5, 12))
        advanceUntilIdle()
        detailVm.setPledgeLoanStatus(loan, PledgeLoanStatus.CLOSED)
        advanceUntilIdle()
        assertTrue(invalidator.calls.isEmpty())
        assertEquals(runnerBeforePledge + 5, countingRunner.count)

        // 9. deletePledgeLoan -> 該借款所有事件中最早日期；且包在 transactionRunner
        val earlierDrawDate = LocalDate.of(2026, 4, 28)
        pledgeRepo.insertEvent(PledgeLoanEvent(loanId = loan.id, type = PledgeLoanEventType.DRAW, amount = BigDecimal("10000"), date = earlierDrawDate))
        detailVm.deletePledgeLoan(loan.id)
        advanceUntilIdle()
        assertEquals(listOf(earlierDrawDate), invalidator.calls)
        assertEquals(runnerBeforePledge + 6, countingRunner.count)
        invalidator.calls.clear()

        // 10. AccountEditorViewModel.saveAccount：只改名稱不標記；改 initialDate/initialCapital 取 min(old, new)
        val editorVm = AccountEditorViewModel(
            accountIdForTest = accountId,
            accountRepository = accountRepo,
            snapshotInvalidator = invalidator,
        )
        advanceUntilIdle()
        editorVm.onNameChange("只改名稱")
        editorVm.saveAccount()
        advanceUntilIdle()
        assertTrue(invalidator.calls.isEmpty())

        val movedEarlierInit = LocalDate.of(2025, 12, 15)
        editorVm.onInitialDateChange(movedEarlierInit)
        editorVm.onInitialCapitalChange("1200000")
        editorVm.saveAccount()
        advanceUntilIdle()
        assertEquals(listOf(movedEarlierInit), invalidator.calls)
        invalidator.calls.clear()

        // 11. StockSplitManageViewModel.addSplit / deleteSplit -> 該股最早一筆交易日（非生效日）
        val splitVm = StockSplitManageViewModel(
            splitRepository = splitRepo,
            transactionRepository = txRepo,
            snapshotInvalidator = invalidator,
        )
        advanceUntilIdle()
        splitVm.addSplit("2330", BigDecimal("2"), BigDecimal("1"), LocalDate.of(2026, 6, 1))
        advanceUntilIdle()
        assertEquals(listOf(tradeDate), invalidator.calls)
        invalidator.calls.clear()

        val savedSplit = store.splits.values.single()
        splitVm.deleteSplit(savedSplit.id)
        advanceUntilIdle()
        assertEquals(listOf(tradeDate), invalidator.calls)
        assertTrue(store.splits.isEmpty())
    }
}
