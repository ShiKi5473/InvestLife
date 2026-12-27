package tw.com.investlife

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.RecordCashFlowUseCase
import tw.com.investlife.domain.usecase.RecordStockDividendUseCase
import tw.com.investlife.ui.account.detail.AccountDetailViewModel
import java.math.BigDecimal
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class AccountDetailViewModelLedgerTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class TestEnv {
        val store = InMemoryLedgerStore()
        val txRunner = FakeDatabaseTransactionRunner(store)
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
        val splitUseCase = ApplyStockSplitUseCase()
        val costUseCase = CalculateTradeCostUseCase()
        val allocateDividend = AllocateDividendUseCase(splitUseCase)
        val metricsUseCase = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            dividendRepository = dividendRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            applyStockSplitUseCase = splitUseCase,
            calculateTradeCostUseCase = costUseCase,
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
            calculateTradeCostUseCase = costUseCase,
            applyStockSplitUseCase = splitUseCase,
            pledgeRepository = pledgeRepo,
        )
        val recordCashFlow = RecordCashFlowUseCase(txRunner, cashFlowRepo)
        val nhiUseCase = CalculateDividendNhiUseCase()
        val recordDividend = RecordStockDividendUseCase(
            dividendRepository = dividendRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            calculateDividendNhiUseCase = nhiUseCase,
            transactionRunner = txRunner,
        )
        val pledgeStatus = CalculatePledgeStatusUseCase()

        suspend fun createAccount(): Long = accountRepo.upsertAccount(
            Account(
                name = "測試帳戶",
                initialCapital = BigDecimal("1000000"),
                initialDate = LocalDate.of(2026, 1, 2),
                feeDiscount = BigDecimal("0.28"),
            ),
        )

        fun viewModel(accountId: Long, quotes: StockQuoteRepository = quoteRepo) = AccountDetailViewModel(
            ledgerRepository = FakeLedgerRepository(store),
            accountIdForTest = accountId,
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            dividendRepository = dividendRepo,
            stockSplitRepository = splitRepo,
            stockQuoteRepository = quotes,
            userPreferencesRepository = prefsRepo,
            pledgeRepository = pledgeRepo,
            transactionRunner = txRunner,
            calculateAccountMetricsUseCase = metricsUseCase,
            calculateTradeCostUseCase = costUseCase,
            applyStockSplitUseCase = splitUseCase,
            allocateDividendUseCase = allocateDividend,
            executeTradeUseCase = executeTrade,
            recordCashFlowUseCase = recordCashFlow,
            recordStockDividendUseCase = recordDividend,
            calculateDividendNhiUseCase = nhiUseCase,
            calculatePledgeStatusUseCase = pledgeStatus,
        )
    }

    @Test
    fun realizedTab_includesUnsoldSymbolDividends_toMatchAccountMetrics() = runTest {
        val env = TestEnv()
        val accountId = env.createAccount()
        env.prefsRepo.setAdjustCostWithDividendRealized(true)
        env.prefsRepo.setAdjustCostWithDividendInventory(false)

        // 2317: 買進並賣出產生已實現損益
        env.executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2317",
                stockName = "鴻海",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 2, 1),
            ),
        )
        env.executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2317",
                stockName = "鴻海",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("106"),
                date = LocalDate.of(2026, 3, 1),
            ),
        )
        // 2330: 未賣出但領取現金股利 10,000
        env.executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("500"),
                date = LocalDate.of(2026, 2, 1),
            ),
        )
        env.dividendRepo.upsert(
            Dividend(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                exDate = LocalDate.of(2026, 4, 1),
                payDate = LocalDate.of(2026, 4, 20),
                cashPerShare = BigDecimal("10"),
                stockPerShare = BigDecimal.ZERO,
                heldShares = BigDecimal("1000"),
                nhiFee = BigDecimal.ZERO,
                remittanceFee = BigDecimal.ZERO,
                netCash = BigDecimal("10000"),
            ),
        )

        val expected = env.metricsUseCase(
            accountId = accountId,
            currentPrices = emptyMap(),
            valuationDate = LocalDate.of(2026, 12, 26),
        ).realizedPnl

        val vm = env.viewModel(accountId).also(mainDispatcherRule::track)
        val collector = launch { vm.uiState.collect {} }
        try {
            advanceUntilIdle()
            val state = vm.uiState.first { !it.isLoading }
            assertEquals(0, expected.compareTo(state.realizedTab.totalRealizedPnl))
            // 報酬率只看有賣出的 2317：未賣出的 2330 沒有平倉成本，股利不能算進分子
            val soldGroup = state.realizedTab.groups.single { it.stockSymbol == "2317" }
            assertEquals(soldGroup.returnRatePercent, state.realizedTab.totalReturnRatePercent)
            val divOnly = state.realizedTab.groups.single { it.stockSymbol == "2330" }
            assertEquals(0, BigDecimal.ZERO.compareTo(divOnly.totalMatchedShares))
            assertEquals(0, BigDecimal("10000").compareTo(divOnly.totalRealizedPnl))
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun realizedTab_shortCover_doesNotSwapBuyAndSellAvgPrices() = runTest {
        val env = TestEnv()
        val accountId = env.createAccount()
        env.executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_SHORT,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 2, 1),
            ),
        )
        env.executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_SHORT,
                shares = BigDecimal("1000"),
                price = BigDecimal("80"),
                date = LocalDate.of(2026, 2, 10),
            ),
        )

        val vm = env.viewModel(accountId).also(mainDispatcherRule::track)
        val collector = launch { vm.uiState.collect {} }
        try {
            advanceUntilIdle()
            val state = vm.uiState.first { !it.isLoading }
            val group = state.realizedTab.groups.single { it.stockSymbol == "2330" }
            assertEquals(0, BigDecimal("80.00").compareTo(group.avgBuyCost))
            assertTrue("Expected sell avg near 99.66, got ${group.avgSellPrice}", group.avgSellPrice > BigDecimal("99"))
            assertTrue("Expected profit > 19000, got ${group.totalRealizedPnl}", group.totalRealizedPnl > BigDecimal("19000"))
        } finally {
            collector.cancel()
        }
    }

    /** 補登的預估要等於存檔後的損益：配到當時的第一批，而不是目前剩下的批次 */
    @Test
    fun backdatedClosePreview_equalsSavedTrade() = runTest {
        val env = TestEnv()
        val accountId = env.createAccount()
        listOf(
            Triple(TradeType.BUY_CASH, "100", LocalDate.of(2026, 2, 2)),
            Triple(TradeType.BUY_CASH, "150", LocalDate.of(2026, 2, 3)),
            Triple(TradeType.SELL_CASH, "200", LocalDate.of(2026, 4, 1)),
        ).forEach { (type, price, date) ->
            env.executeTrade(
                ExecuteTradeRequest(
                    accountId = accountId,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = type,
                    shares = BigDecimal("100"),
                    price = BigDecimal(price),
                    date = date,
                ),
            )
        }
        val viewModel = env.viewModel(accountId).also(mainDispatcherRule::track)
        val holding = viewModel.uiState.first { it.realizedTab.sellableHoldings.isNotEmpty() }.realizedTab.sellableHoldings.single()
        val date = LocalDate.of(2026, 3, 2)

        val preview = checkNotNull(
            viewModel.previewBackdatedCloseTrade(holding, TradeType.SELL_CASH, BigDecimal("100"), BigDecimal("120"), date, null),
        )
        viewModel.executeTrade("2330", "台積電", TradeType.SELL_CASH, BigDecimal("100"), BigDecimal("120"), date)
        advanceUntilIdle()
        viewModel.confirmPendingTradeReplay()
        advanceUntilIdle()

        val saved = env.store.transactions.values.single { it.date == date }
        assertEquals(0, saved.realizedPnl?.compareTo(preview.realizedPnl))
        assertEquals(0, saved.netAmount.compareTo(preview.netAmount))
        assertTrue("第一批成本 100、賣 120 應獲利", checkNotNull(saved.realizedPnl) > BigDecimal("1800"))
    }

    /** 交易已經記好，若因報價寫入失敗而留在表單，使用者會再記一次 */
    @Test
    fun savedTrade_closesFormEvenIfDefaultQuoteCannotBeStored() = runTest {
        val env = TestEnv()
        val quotes = object : StockQuoteRepository by env.quoteRepo {
            override suspend fun upsertQuotes(quotes: List<StockQuote>) = error("database or disk is full")
        }
        val viewModel = env.viewModel(env.createAccount(), quotes).also(mainDispatcherRule::track)
        var closedCount = 0
        fun buy(date: LocalDate) = viewModel.executeTrade(
            stockSymbol = "0050",
            stockName = "元大台灣50",
            tradeType = TradeType.DAY_TRADE_BUY_FIRST,
            shares = BigDecimal("100"),
            price = BigDecimal("180"),
            date = date,
            onSuccess = { closedCount++ },
        )
        buy(LocalDate.of(2026, 3, 3))
        advanceUntilIdle()
        // 補登在當沖交易之前，走整段重算
        buy(LocalDate.of(2026, 3, 2))
        advanceUntilIdle()

        assertEquals(2, closedCount)
        assertEquals(2, env.store.transactions.size)
    }

    @Test
    fun deletingEarlierSale_asksBeforeRecalculatingLaterSales() = runTest {
        val env = TestEnv()
        val accountId = env.createAccount()
        suspend fun record(type: TradeType, price: String, date: LocalDate) = env.executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = type,
                shares = BigDecimal("100"),
                price = BigDecimal(price),
                date = date,
            ),
        ).transaction
        record(TradeType.BUY_CASH, "100", LocalDate.of(2026, 2, 2))
        record(TradeType.BUY_CASH, "150", LocalDate.of(2026, 2, 3))
        val earlier = record(TradeType.SELL_CASH, "120", LocalDate.of(2026, 3, 2))
        val later = record(TradeType.SELL_CASH, "200", LocalDate.of(2026, 4, 1))
        val viewModel = env.viewModel(accountId).also(mainDispatcherRule::track)

        viewModel.deleteTrade(earlier.id)
        advanceUntilIdle()
        val pending = checkNotNull(viewModel.pendingTradeReplay.value)
        assertTrue(pending.preview.isDelete)
        assertEquals(listOf(later.id), pending.preview.affectedClosings.map { it.transactionId })
        assertTrue("確認前不可刪除", env.store.transactions.containsKey(earlier.id))

        viewModel.dismissPendingTradeReplay()
        advanceUntilIdle()
        assertTrue("取消後不可刪除", env.store.transactions.containsKey(earlier.id))

        viewModel.deleteTrade(earlier.id)
        advanceUntilIdle()
        viewModel.confirmPendingTradeReplay()
        advanceUntilIdle()
        assertTrue(!env.store.transactions.containsKey(earlier.id))
        assertEquals(null, viewModel.pendingTradeReplay.value)

        // 最後一筆沒有其他影響，不必再確認
        viewModel.deleteTrade(later.id)
        advanceUntilIdle()
        assertEquals(null, viewModel.pendingTradeReplay.value)
        assertTrue(!env.store.transactions.containsKey(later.id))
    }

    @Test
    fun inventory_preservesManualSortOrderAfterAddingNewLot() = runTest {
        val env = TestEnv()
        val accountId = env.createAccount()
        env.executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("500"),
                date = LocalDate.of(2026, 2, 1),
            ),
        )
        env.executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2317",
                stockName = "鴻海",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 2, 1),
            ),
        )
        // 手動排序：2330 在前 (0)，2317 在後 (1)
        env.lotRepo.updateSymbolSortOrders(accountId, mapOf("2330" to 0, "2317" to 1))
        // 加碼 2317（新批次的 customSortOrder 為 0）
        env.executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2317",
                stockName = "鴻海",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("500"),
                price = BigDecimal("105"),
                date = LocalDate.of(2026, 2, 5),
            ),
        )

        val vm = env.viewModel(accountId).also(mainDispatcherRule::track)
        val collector = launch { vm.uiState.collect {} }
        try {
            advanceUntilIdle()
            val state = vm.uiState.first { !it.isLoading }
            val bySymbol = state.inventoryTab.holdings.associateBy { it.stockSymbol }
            assertEquals(0, bySymbol.getValue("2330").customSortOrder)
            assertEquals(1, bySymbol.getValue("2317").customSortOrder)
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun availableStocks_excludesUntradedQuotes_andTotalDepositedIncludesInitialCapital_andTabPersistsInSavedState() = runTest {
        val env = TestEnv()
        val accountId = env.createAccount() // initialCapital = 1,000,000
        env.executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("500"),
                date = LocalDate.of(2026, 2, 1),
            ),
        )
        // 快取中有一檔本帳戶從未交易或領股利的股票 9999
        env.quoteRepo.upsertQuotes(
            listOf(
                StockQuote(
                    symbol = "9999",
                    name = "未持有股",
                    market = "TSE",
                    lastPrice = BigDecimal("50"),
                    previousClose = BigDecimal("50"),
                    changeAmount = BigDecimal.ZERO,
                    changePercent = BigDecimal.ZERO,
                ),
            ),
        )
        val savedState = androidx.lifecycle.SavedStateHandle()
        val vm1 = AccountDetailViewModel(
            ledgerRepository = FakeLedgerRepository(env.store),
            accountIdForTest = accountId,
            accountRepository = env.accountRepo,
            cashFlowRepository = env.cashFlowRepo,
            transactionRepository = env.txRepo,
            inventoryLotRepository = env.lotRepo,
            tradeLotMatchRepository = env.matchRepo,
            dividendRepository = env.dividendRepo,
            stockSplitRepository = env.splitRepo,
            stockQuoteRepository = env.quoteRepo,
            userPreferencesRepository = env.prefsRepo,
            pledgeRepository = env.pledgeRepo,
            transactionRunner = env.txRunner,
            calculateAccountMetricsUseCase = env.metricsUseCase,
            calculateTradeCostUseCase = env.costUseCase,
            applyStockSplitUseCase = env.splitUseCase,
            allocateDividendUseCase = env.allocateDividend,
            executeTradeUseCase = env.executeTrade,
            recordCashFlowUseCase = env.recordCashFlow,
            recordStockDividendUseCase = env.recordDividend,
            calculateDividendNhiUseCase = env.nhiUseCase,
            calculatePledgeStatusUseCase = env.pledgeStatus,
            savedStateHandleForTest = savedState,
        ).also(mainDispatcherRule::track)
        val collector1 = launch { vm1.uiState.collect {} }
        try {
            advanceUntilIdle()
            val state = vm1.uiState.first { !it.isLoading }
            assertEquals(listOf("2330"), state.availableStocks.map { it.symbol })
            assertEquals(0, BigDecimal("1000000").compareTo(state.fundsTab.totalDeposited))
            assertEquals(0, state.fundsTab.investedCapital.compareTo(state.fundsTab.totalDeposited))
            vm1.selectTab(tw.com.investlife.ui.account.detail.AccountDetailTab.PLEDGE)
            advanceUntilIdle()
        } finally {
            collector1.cancel()
        }

        // 重建 ViewModel（模擬行程被系統回收後回來），分頁應還原為 PLEDGE
        val vm2 = AccountDetailViewModel(
            ledgerRepository = FakeLedgerRepository(env.store),
            accountIdForTest = accountId,
            accountRepository = env.accountRepo,
            cashFlowRepository = env.cashFlowRepo,
            transactionRepository = env.txRepo,
            inventoryLotRepository = env.lotRepo,
            tradeLotMatchRepository = env.matchRepo,
            dividendRepository = env.dividendRepo,
            stockSplitRepository = env.splitRepo,
            stockQuoteRepository = env.quoteRepo,
            userPreferencesRepository = env.prefsRepo,
            pledgeRepository = env.pledgeRepo,
            transactionRunner = env.txRunner,
            calculateAccountMetricsUseCase = env.metricsUseCase,
            calculateTradeCostUseCase = env.costUseCase,
            applyStockSplitUseCase = env.splitUseCase,
            allocateDividendUseCase = env.allocateDividend,
            executeTradeUseCase = env.executeTrade,
            recordCashFlowUseCase = env.recordCashFlow,
            recordStockDividendUseCase = env.recordDividend,
            calculateDividendNhiUseCase = env.nhiUseCase,
            calculatePledgeStatusUseCase = env.pledgeStatus,
            savedStateHandleForTest = savedState,
        ).also(mainDispatcherRule::track)
        val collector2 = launch { vm2.uiState.collect {} }
        try {
            advanceUntilIdle()
            val state2 = vm2.uiState.first { !it.isLoading }
            assertEquals(tw.com.investlife.ui.account.detail.AccountDetailTab.PLEDGE, state2.selectedTab)
        } finally {
            collector2.cancel()
        }
    }
}
