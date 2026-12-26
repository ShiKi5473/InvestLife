package tw.com.investlife

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tw.com.investlife.data.remote.QuoteRefreshState
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.CashFlowInputMode
import tw.com.investlife.domain.usecase.DeleteAccountUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.RecordCashFlowUseCase
import tw.com.investlife.ui.home.HomeViewModel
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelPerformanceTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class CountingCashFlowRepository(
        private val delegate: CashFlowRepository,
    ) : CashFlowRepository by delegate {
        var getByAccountCalls = 0
        override suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<CashFlow> {
            getByAccountCalls++
            return delegate.getByAccountUpTo(accountId, upToDate)
        }
    }

    @Test
    fun homeViewModel_twoAccountsMetricsMatchUseCase_andRefreshStateToggleTriggersZeroDbQueries() = runTest {
        val store = InMemoryLedgerStore()
        val txRunner = FakeDatabaseTransactionRunner(store)
        val accountRepo = FakeAccountRepository(store)
        val baseCashFlowRepo = FakeCashFlowRepository(store)
        val cashFlowRepo = CountingCashFlowRepository(baseCashFlowRepo)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val dividendRepo = FakeDividendRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val pledgeRepo = FakePledgeRepository(store)
        val prefsRepo = FakeUserPreferencesRepository()
        val quoteRepo = FakeStockQuoteRepository(
            listOf(
                StockQuote("2330", "台積電", "TSE", BigDecimal("1050"), BigDecimal("1000"), BigDecimal("50"), BigDecimal("5.00"), updatedAtEpochMillis = 1_700_000_000_000L),
                StockQuote("0050", "元大台灣50", "TSE", BigDecimal("195"), BigDecimal("190"), BigDecimal("5"), BigDecimal("2.63"), updatedAtEpochMillis = 1_700_000_100_000L),
                StockQuote("00679B", "元大美債20年", "OTC", BigDecimal("30"), BigDecimal("30.2"), BigDecimal("-0.2"), BigDecimal("-0.66"), updatedAtEpochMillis = 1_700_000_050_000L),
            ),
        )

        val applySplit = ApplyStockSplitUseCase()
        val calcCost = CalculateTradeCostUseCase()
        val allocateDividend = AllocateDividendUseCase(applySplit)
        val calcNhi = CalculateDividendNhiUseCase()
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
            transactionRunner = txRunner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = calcCost,
            applyStockSplitUseCase = applySplit,
            pledgeRepository = pledgeRepo,
        )
        val recordCashFlow = RecordCashFlowUseCase(
            transactionRunner = txRunner,
            cashFlowRepository = cashFlowRepo,
            calculateAccountMetricsUseCase = calcMetrics,
            snapshotInvalidator = NoOpSnapshotInvalidator,
        )

        val today = LocalDate.now(WorkScheduler.TAIPEI_ZONE)
        val dInit = today.minusDays(180)
        val acc1 = accountRepo.upsertAccount(
            Account(name = "現股主力戶", initialCapital = BigDecimal("1000000"), initialDate = dInit),
        )
        val acc2 = accountRepo.upsertAccount(
            Account(name = "融資質押戶", initialCapital = BigDecimal("800000"), initialDate = dInit, marginLoanRatio = BigDecimal("0.6")),
        )

        recordCashFlow(acc1, CashFlowInputMode.ADD_CAPITAL, BigDecimal("200000"), today.minusDays(120), "加碼")
        executeTrade(ExecuteTradeRequest(acc1, "2330", "台積電", TradeType.BUY_CASH, BigDecimal("500"), BigDecimal("900"), today.minusDays(100)))
        executeTrade(ExecuteTradeRequest(acc1, "0050", "元大台灣50", TradeType.BUY_CASH, BigDecimal("1000"), BigDecimal("180"), today.minusDays(80), isEtf = true))
        splitRepo.upsert(StockSplit(stockSymbol = "0050", effectiveDate = today.minusDays(40), numerator = BigDecimal("2"), denominator = BigDecimal("1")))
        dividendRepo.upsert(
            Dividend(
                accountId = acc1,
                stockSymbol = "2330",
                stockName = "台積電",
                exDate = today.minusDays(30),
                payDate = today.minusDays(10),
                cashPerShare = BigDecimal("4"),
                stockPerShare = BigDecimal.ZERO,
                heldShares = BigDecimal("500"),
                nhiFee = BigDecimal.ZERO,
                remittanceFee = BigDecimal.ZERO,
                netCash = BigDecimal("2000"),
            ),
        )

        executeTrade(ExecuteTradeRequest(acc2, "00679B", "元大美債20年", TradeType.BUY_MARGIN, BigDecimal("10000"), BigDecimal("31"), today.minusDays(90), isEtf = true))
        val loanId = pledgeRepo.upsertLoan(
            PledgeLoan(accountId = acc2, lender = "元大證金", loanType = PledgeLoanType.BROKER_UNRESTRICTED, annualRate = BigDecimal("0.025"), startDate = today.minusDays(60), status = PledgeLoanStatus.ACTIVE),
        )
        pledgeRepo.insertEvent(PledgeLoanEvent(loanId = loanId, type = PledgeLoanEventType.DRAW, amount = BigDecimal("100000"), date = today.minusDays(60), affectsAccountCash = true))
        pledgeRepo.insertEvent(PledgeLoanEvent(loanId = loanId, type = PledgeLoanEventType.DRAW, amount = BigDecimal("50000"), date = today.minusDays(30), affectsAccountCash = false))

        // 重設查詢計數器（上面 RecordCashFlowUseCase 會查詢一次）
        cashFlowRepo.getByAccountCalls = 0

        val refreshFlow = MutableStateFlow(QuoteRefreshState())
        val vm = HomeViewModel(
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            dividendRepository = dividendRepo,
            stockSplitRepository = splitRepo,
            stockQuoteRepository = quoteRepo,
            pledgeRepository = pledgeRepo,
            userPreferencesRepository = prefsRepo,
            calculateAccountMetricsUseCase = calcMetrics,
            applyStockSplitUseCase = applySplit,
            calculateDividendNhiUseCase = calcNhi,
            refreshStateFlow = refreshFlow,
            deleteAccountUseCase = DeleteAccountUseCase(
                accountRepository = accountRepo,
                creditLoanRepository = FakeCreditLoanRepository(),
                recurringScheduleRepository = FakeRecurringScheduleRepository(),
                transactionRunner = FakeDatabaseTransactionRunner(store),
            ),
        ).also(mainDispatcherRule::track)

        val collectorJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }
        try {
            val loadedState = vm.uiState.first { !it.isLoading }
            assertEquals(2, loadedState.accounts.size)

            // HomeViewModel 全體計算過程中不得呼叫 DB 查詢
            assertEquals(0, cashFlowRepo.getByAccountCalls)

            val priceMap = mapOf(
                "2330" to BigDecimal("1050"),
                "0050" to BigDecimal("195"),
                "00679B" to BigDecimal("30"),
            )
            for (card in loadedState.accounts) {
                val expected = calcMetrics.calculate(
                    account = card.account,
                    data = store.ledgerData(card.account.id),
                    currentPrices = priceMap,
                    valuationDate = today,
                    computeXirr = true,
                )
                val actual = card.metrics
                assertEquals(0, expected.accountPresentValue.compareTo(actual.accountPresentValue))
                assertEquals(0, expected.investedCapital.compareTo(actual.investedCapital))
                assertEquals(0, expected.totalReturnRatePercent.compareTo(actual.totalReturnRatePercent))
                assertEquals(0, expected.cashBalance.compareTo(actual.cashBalance))
                assertEquals(0, expected.stockMarketValue.compareTo(actual.stockMarketValue))
                assertNotNull(actual.annualizedReturnXirrPercent)
                assertEquals(expected.annualizedReturnXirrPercent, actual.annualizedReturnXirrPercent)
                assertEquals(0, expected.unrealizedPnl.compareTo(actual.unrealizedPnl))
                assertEquals(0, expected.realizedPnl.compareTo(actual.realizedPnl))
                assertEquals(0, expected.receivedCashDividend.compareTo(actual.receivedCashDividend))
                assertEquals(0, expected.withdrawableProfit.compareTo(actual.withdrawableProfit))
                assertEquals(0, expected.withdrawnProfit.compareTo(actual.withdrawnProfit))
                assertEquals(0, expected.marginLoanOutstanding.compareTo(actual.marginLoanOutstanding))
                assertEquals(0, expected.shortCollateralReceivable.compareTo(actual.shortCollateralReceivable))
                assertEquals(0, expected.pledgeLoanOutstanding.compareTo(actual.pledgeLoanOutstanding))
                assertEquals(0, expected.totalLiabilities.compareTo(actual.totalLiabilities))
                assertEquals(0, expected.netAssetValue.compareTo(actual.netAssetValue))
            }

            assertNotNull(loadedState.summary.annualizedXirrPercent)

            // refreshState 在 true <-> false 之間切換時，只更新 UI flag、不查詢 DB 也不改變金額
            cashFlowRepo.getByAccountCalls = 0
            refreshFlow.value = QuoteRefreshState(isRefreshing = true)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isRefreshingQuotes)
            assertEquals(0, cashFlowRepo.getByAccountCalls)

            refreshFlow.value = QuoteRefreshState(isRefreshing = false, lastUpdatedEpochMillis = 1_700_000_200_000L)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isRefreshingQuotes)
            assertEquals(1_700_000_200_000L, vm.uiState.value.lastQuoteUpdatedMillis)
            assertEquals(0, cashFlowRepo.getByAccountCalls)
        } finally {
            collectorJob.cancel()
        }
    }

    @Test
    fun fakeStockQuoteRepository_newCountMaxAndFilterQueries_matchDaoSemantics() = runTest {
        val emptyRepo = FakeStockQuoteRepository()
        assertEquals(0, emptyRepo.count())
        assertNull(emptyRepo.maxUpdatedAt())
        assertTrue(emptyRepo.getBySymbols(listOf("2330")).isEmpty())
        assertTrue(emptyRepo.getSymbolMarkets().isEmpty())

        val repo = FakeStockQuoteRepository(
            listOf(
                StockQuote("2330", "台積電", "TSE", BigDecimal("1000"), BigDecimal("990"), BigDecimal("10"), BigDecimal("1.01"), updatedAtEpochMillis = 100L),
                StockQuote("00679B", "元大美債20年", "OTC", BigDecimal("30"), BigDecimal("30"), BigDecimal.ZERO, BigDecimal.ZERO, updatedAtEpochMillis = 300L),
            ),
        )
        assertEquals(2, repo.count())
        assertEquals(300L, repo.maxUpdatedAt())
        assertEquals(listOf("2330"), repo.getBySymbols(listOf(" 2330 ", "9999")).map { it.symbol })
        assertEquals(mapOf("2330" to "TSE", "00679B" to "OTC"), repo.getSymbolMarkets())
    }
}
