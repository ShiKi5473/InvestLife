package tw.com.investlife

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tw.com.investlife.data.remote.QuoteRefreshState
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.CalculateTodayPnlUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.CashFlowInputMode
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.ManagePledgeLoanUseCase
import tw.com.investlife.domain.usecase.PendingDcaItem
import tw.com.investlife.domain.usecase.RecordCashFlowUseCase
import tw.com.investlife.domain.usecase.RecordStockDividendUseCase
import tw.com.investlife.domain.usecase.RecurringScheduleCalculator
import tw.com.investlife.ui.account.detail.AccountDetailStateCalculator
import tw.com.investlife.ui.account.detail.AccountDetailTab
import tw.com.investlife.ui.account.detail.AccountDetailUiState
import tw.com.investlife.ui.account.detail.AccountDetailViewModel
import tw.com.investlife.ui.account.detail.CashFlowSortOption
import tw.com.investlife.ui.account.detail.DateRangeFilter
import tw.com.investlife.ui.account.detail.DetailControlState
import tw.com.investlife.ui.account.detail.DividendSortOption
import tw.com.investlife.ui.account.detail.HoldingSortField
import tw.com.investlife.ui.account.detail.RealizedSortOption
import tw.com.investlife.ui.account.detail.SortDirection
import java.math.BigDecimal
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class AccountDetailStateCalculatorTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class TestEnv {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val cashFlowRepo = FakeCashFlowRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val dividendRepo = FakeDividendRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val quoteRepo = FakeStockQuoteRepository()
        val pledgeRepo = FakePledgeRepository(store)
        val prefsRepo = FakeUserPreferencesRepository()
        val txRunner = FakeDatabaseTransactionRunner(store)
        val splitUseCase = ApplyStockSplitUseCase()
        val costUseCase = CalculateTradeCostUseCase()
        val todayPnlUseCase = CalculateTodayPnlUseCase(splitUseCase)
        val allocateDividend = AllocateDividendUseCase(splitUseCase)
        val nhiUseCase = CalculateDividendNhiUseCase()
        val pledgeStatus = CalculatePledgeStatusUseCase()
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
            txRunner, accountRepo, txRepo, lotRepo, matchRepo, splitRepo, prefsRepo, costUseCase, splitUseCase, pledgeRepo,
        )
        val recordCashFlow = RecordCashFlowUseCase(txRunner, cashFlowRepo)
        val recordDividend = RecordStockDividendUseCase(
            dividendRepo, txRepo, lotRepo, nhiUseCase, txRunner,
        )
        val managePledge = ManagePledgeLoanUseCase(
            txRunner, pledgeRepo, lotRepo, txRepo, splitRepo, splitUseCase,
        )
        val calculator = AccountDetailStateCalculator(
            calculateAccountMetricsUseCase = metricsUseCase,
            calculateTodayPnlUseCase = todayPnlUseCase,
            calculateTradeCostUseCase = costUseCase,
            applyStockSplitUseCase = splitUseCase,
            allocateDividendUseCase = allocateDividend,
            calculateDividendNhiUseCase = nhiUseCase,
            calculatePledgeStatusUseCase = pledgeStatus,
            recurringScheduleCalculator = RecurringScheduleCalculator(),
        )

        suspend fun seedRichAccount(today: LocalDate): Long {
            val accountId = accountRepo.upsertAccount(
                Account(
                    name = "全功能測試帳戶",
                    initialCapital = BigDecimal("2000000"),
                    initialDate = today.minusMonths(6),
                    feeDiscount = BigDecimal("0.28"),
                ),
            )
            recordCashFlow(
                accountId = accountId,
                mode = CashFlowInputMode.ADD_CAPITAL,
                amount = BigDecimal("500000"),
                date = today.minusMonths(2),
                note = "加碼本金",
                currentWithdrawableProfit = BigDecimal.ZERO,
            )
            recordCashFlow(
                accountId = accountId,
                mode = CashFlowInputMode.WITHDRAW_CAPITAL,
                amount = BigDecimal("100000"),
                date = today.minusDays(10),
                note = "提領本金",
                currentWithdrawableProfit = BigDecimal.ZERO,
            )
            executeTrade(
                ExecuteTradeRequest(
                    accountId = accountId,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal("2000"),
                    price = BigDecimal("500"),
                    date = today.minusMonths(3),
                ),
            )
            executeTrade(
                ExecuteTradeRequest(
                    accountId = accountId,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.SELL_CASH,
                    shares = BigDecimal("500"),
                    price = BigDecimal("600"),
                    date = today.minusDays(15),
                ),
            )
            executeTrade(
                ExecuteTradeRequest(
                    accountId = accountId,
                    stockSymbol = "0050",
                    stockName = "元大台灣50",
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal("1000"),
                    price = BigDecimal("100"),
                    date = today.minusMonths(4),
                ),
            )
            splitRepo.upsert(
                StockSplit(
                    stockSymbol = "0050",
                    effectiveDate = today.minusMonths(2),
                    numerator = BigDecimal("2"),
                    denominator = BigDecimal("1"),
                ),
            )
            executeTrade(
                ExecuteTradeRequest(
                    accountId = accountId,
                    stockSymbol = "2317",
                    stockName = "鴻海",
                    tradeType = TradeType.SELL_SHORT,
                    shares = BigDecimal("1000"),
                    price = BigDecimal("150"),
                    date = today.minusDays(20),
                ),
            )
            recordDividend.save(
                Dividend(
                    accountId = accountId,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    exDate = today.minusDays(45),
                    payDate = today.minusDays(25),
                    cashPerShare = BigDecimal("4"),
                    stockPerShare = BigDecimal.ZERO,
                    heldShares = BigDecimal("2000"),
                    nhiFee = BigDecimal.ZERO,
                    remittanceFee = BigDecimal("10"),
                    netCash = BigDecimal("7990"),
                ),
            )
            managePledge.saveLoan(
                accountId = accountId,
                existingLoanId = null,
                lender = "元大",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                annualRatePercent = BigDecimal("2.5"),
                warningRatio = BigDecimal("140"),
                callRatio = BigDecimal("130"),
                startDate = today.minusDays(10),
                maturityDate = today.plusMonths(6),
                note = "測試質押",
                initialCollateral = PledgeCollateral(
                    loanId = 0L,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    shares = BigDecimal("500"),
                    source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                    pledgedDate = today.minusDays(10),
                ),
                initialDrawAmount = BigDecimal("100000"),
                initialDrawAffectsCash = true,
            )
            quoteRepo.upsertQuotes(
                listOf(
                    StockQuote("2330", "台積電", "TSE", BigDecimal("620"), BigDecimal("610"), BigDecimal("10"), BigDecimal("1.64"), quoteDate = today),
                    StockQuote("0050", "元大台灣50", "TSE", BigDecimal("55"), BigDecimal("54"), BigDecimal("1"), BigDecimal("1.85"), quoteDate = today),
                    StockQuote("2317", "鴻海", "TSE", BigDecimal("140"), BigDecimal("145"), BigDecimal("-5"), BigDecimal("-3.45"), quoteDate = today),
                    StockQuote("9999", "未交易股", "TSE", BigDecimal("20"), BigDecimal("20"), BigDecimal.ZERO, BigDecimal.ZERO, quoteDate = today),
                ),
            )
            return accountId
        }

        fun viewModel(accountId: Long, savedState: SavedStateHandle? = null) = AccountDetailViewModel(
            ledgerRepository = FakeLedgerRepository(store),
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
            savedStateHandleForTest = savedState,
        )
    }

    @Test
    fun calculator_characterizesAllFiveTabsSortingAndFiltering() = runTest {
        val env = TestEnv()
        val today = LocalDate.of(2026, 12, 20)
        val accountId = env.seedRichAccount(today)
        val snapshot = env.calculator.buildSnapshot(
            ledger = FakeLedgerRepository(env.store).observe().first().ofAccount(accountId),
            quotes = env.quoteRepo.observeAllQuotes().first(),
            prefs = AppPreferences(adjustCostWithDividendRealized = true, adjustCostWithDividendInventory = true),
            today = today,
        )

        val baseState = env.calculator.projectUiState(
            snapshot = snapshot,
            ctrl = DetailControlState(),
            err = null,
            isUserRefreshing = false,
        )
        // V7：篩選清單不含未交易快取股 9999
        assertEquals(listOf("0050", "2317", "2330"), baseState.availableStocks.map { it.symbol })
        // Funds：總存入 = 2,000,000 + 500,000 = 2,500,000；總提領 = 100,000；自有本金 = 2,400,000
        assertEquals(0, BigDecimal("2500000").compareTo(baseState.fundsTab.totalDeposited))
        assertEquals(0, BigDecimal("100000").compareTo(baseState.fundsTab.totalWithdrawn))
        assertEquals(0, BigDecimal("2400000").compareTo(baseState.fundsTab.investedCapital))
        assertEquals(2, baseState.fundsTab.items.size)
        // Inventory：多單 0050 (分割後 2000 股) + 2330 (1500 股)；空單 2317 (1000 股)
        val longBySym = baseState.inventoryTab.holdings.associateBy { it.stockSymbol }
        assertEquals(0, BigDecimal("2000").compareTo(longBySym.getValue("0050").shares))
        assertEquals(0, BigDecimal("1500").compareTo(longBySym.getValue("2330").shares))
        assertEquals(0, BigDecimal("500").compareTo(longBySym.getValue("2330").pledgedShares))
        assertEquals(listOf("2317"), baseState.inventoryTab.shortHoldings.map { it.stockSymbol })
        // Realized：2330 賣 500 股，並帶入部分現金股利調整
        assertEquals(1, baseState.realizedTab.groups.size)
        assertEquals("2330", baseState.realizedTab.groups.single().stockSymbol)
        assertTrue(baseState.realizedTab.totalRealizedPnl > BigDecimal.ZERO)
        // Dividend
        assertEquals(0, BigDecimal("7990").compareTo(baseState.dividendTab.totalNetCash))
        assertEquals(1, baseState.dividendTab.items.size)
        // Pledge
        assertEquals(1, baseState.pledgeTab.loans.size)
        assertEquals(0, BigDecimal("100000").compareTo(baseState.pledgeTab.totalOutstandingPrincipal))
        assertEquals(0, BigDecimal("310000").compareTo(baseState.pledgeTab.totalCollateralMarketValue))
        assertNotNull(baseState.pledgeTab.overallMaintenanceRatioPercent)

        // 驗證輕投影排序與篩選
        val filtered = env.calculator.projectUiState(
            snapshot = snapshot,
            ctrl = DetailControlState(
                selectedStockSymbols = setOf("2330"),
                dateRangeFilter = DateRangeFilter.THIS_MONTH,
                cashFlowSort = CashFlowSortOption.AMOUNT_ASC,
                holdingSortField = HoldingSortField.MARKET_VALUE,
                holdingSortDirection = SortDirection.DESC,
                realizedSort = RealizedSortOption.PNL_DESC,
                dividendSort = DividendSortOption.NET_CASH_DESC,
            ),
            err = "測試錯誤",
            isUserRefreshing = true,
        )
        // 2330 買進日為 3 個月前，不在本月內，因此 THIS_MONTH 應排除；改用 THREE_MONTHS 應保留 2330
        assertTrue(filtered.inventoryTab.holdings.isEmpty())
        assertTrue(filtered.inventoryTab.shortHoldings.isEmpty())
        assertEquals("測試錯誤", filtered.errorMessage)
        assertTrue(filtered.inventoryTab.isUserRefreshing)
        assertEquals(1, filtered.fundsTab.items.size) // 只剩 10 天前（本月）提領

        val threeMonths = env.calculator.projectUiState(
            snapshot = snapshot,
            ctrl = DetailControlState(
                selectedStockSymbols = setOf("2330"),
                dateRangeFilter = DateRangeFilter.THREE_MONTHS,
            ),
            err = null,
            isUserRefreshing = false,
        )
        assertEquals(listOf("2330"), threeMonths.inventoryTab.holdings.map { it.stockSymbol })
    }

    /** 撥入本帳戶的信貸會增加現金、從交割戶還款會減少現金；其他帳戶的信貸與排程不可算進來 */
    @Test
    fun calculator_countsOnlyThisAccountsCreditLoansAndPendingPurchases() = runTest {
        val env = TestEnv()
        val today = LocalDate.of(2026, 12, 20)
        val accountId = env.seedRichAccount(today)
        val otherAccountId = env.accountRepo.upsertAccount(
            Account(name = "另一個帳戶", initialCapital = BigDecimal("1000"), initialDate = today.minusMonths(6)),
        )
        val creditLoans = FakeCreditLoanRepository()
        val schedules = FakeRecurringScheduleRepository()
        val ledgerRepository = FakeLedgerRepository(env.store, creditLoans, schedules)
        suspend fun snapshot() = env.calculator.buildSnapshot(
            ledger = ledgerRepository.observe().first().ofAccount(accountId),
            quotes = env.quoteRepo.observeAllQuotes().first(),
            prefs = AppPreferences(),
            today = today,
        )
        val before = snapshot()

        listOf(accountId to "300000", otherAccountId to "70000").forEach { (depositAccountId, principal) ->
            val loanId = creditLoans.saveLoanWithTiers(
                CreditLoan(
                    name = "信貸",
                    bank = "銀行",
                    principal = BigDecimal(principal),
                    startDate = today.minusDays(40),
                    termMonths = 12,
                    paymentDay = 15,
                    depositAccountId = depositAccountId,
                ),
                emptyList(),
            )
            creditLoans.upsertPayment(
                CreditLoanPayment(
                    loanId = loanId,
                    paidDate = today.minusDays(5),
                    principal = BigDecimal("10000"),
                    interest = BigDecimal("500"),
                    fundSource = CreditLoanFundSource.ACCOUNT_CASH,
                ),
            )
            val scheduleId = schedules.upsertSchedule(
                RecurringSchedule(
                    scheduleType = RecurringScheduleType.STOCK_DCA,
                    targetId = depositAccountId,
                    stockSymbol = "0050",
                    shares = BigDecimal("10"),
                    frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                    daysSpec = "18",
                    startDate = today.minusMonths(1),
                ),
            )
            schedules.insertOccurrenceIgnore(
                RecurringOccurrence(scheduleId = scheduleId, dueDate = today.minusDays(2), scheduledFor = today.minusDays(2)),
            )
        }
        val after = snapshot()

        assertEquals(0, BigDecimal("289500").compareTo(after.cashBalance - before.cashBalance))
        assertEquals(emptyList<PendingDcaItem>(), before.pendingDcaItems)
        assertEquals(listOf(accountId), after.pendingDcaItems.map { it.accountId })
    }

    @Test
    fun accountDetailViewModel_tabSortFilterPrivacyAndError_doNotTriggerHeavyRecompute() = runTest {
        val env = TestEnv()
        val accountId = env.seedRichAccount(LocalDate.now(TAIPEI_ZONE))
        val vm = env.viewModel(accountId).also(mainDispatcherRule::track)
        val collector = launch { vm.uiState.collect {} }
        try {
            advanceUntilIdle()
            vm.uiState.first { !it.isLoading }
            val baselineCount = vm.heavyRecomputeCountForTest.get()
            assertTrue("初次載入應至少執行一次重計算", baselineCount >= 1)

            vm.selectTab(AccountDetailTab.FUNDS)
            vm.updateCashFlowSort(CashFlowSortOption.AMOUNT_DESC)
            vm.selectTab(AccountDetailTab.INVENTORY)
            vm.updateHoldingSort(HoldingSortField.MARKET_VALUE, SortDirection.DESC)
            vm.selectTab(AccountDetailTab.REALIZED)
            vm.updateRealizedSort(RealizedSortOption.PNL_DESC)
            vm.selectTab(AccountDetailTab.DIVIDEND)
            vm.updateDividendSort(DividendSortOption.NET_CASH_DESC)
            vm.updateSelectedStocks(setOf("2330"))
            vm.selectDateRange(DateRangeFilter.THREE_MONTHS)
            vm.togglePrivacyMode()
            vm.clearError()
            advanceUntilIdle()

            val updated = vm.uiState.first {
                it.selectedTab == AccountDetailTab.DIVIDEND &&
                    it.selectedStockSymbols == setOf("2330") &&
                    it.dateRangeFilter == DateRangeFilter.THREE_MONTHS &&
                    it.holdingSortField == HoldingSortField.MARKET_VALUE &&
                    it.dividendSort == DividendSortOption.NET_CASH_DESC
            }
            assertEquals(AccountDetailTab.DIVIDEND, updated.selectedTab)
            assertEquals(
                "切換分頁、排序、篩選、隱藏金額與清除錯誤不可觸發重計算",
                baselineCount,
                vm.heavyRecomputeCountForTest.get(),
            )
        } finally {
            collector.cancel()
        }
    }

    /** 賣出會同時改交易、批次與損益配對；畫面不可以先顯示現金已增加、持股卻還沒減少 */
    @Test
    fun sellingStock_updatesTheScreenOnceWithMatchingCashAndShares() = runTest {
        val env = TestEnv()
        val today = LocalDate.now(TAIPEI_ZONE)
        val accountId = env.seedRichAccount(today)
        val vm = env.viewModel(accountId).also(mainDispatcherRule::track)
        val states = mutableListOf<AccountDetailUiState>()
        val collector = launch { vm.uiState.collect { states += it } }
        try {
            val before = vm.uiState.first { !it.isLoading }
            val recomputes = vm.heavyRecomputeCountForTest.get()
            env.executeTrade(
                ExecuteTradeRequest(
                    accountId = accountId,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.SELL_CASH,
                    shares = BigDecimal("100"),
                    price = BigDecimal("600"),
                    date = today,
                ),
            )
            vm.uiState.first { it.fundsTab.cashBalance > before.fundsTab.cashBalance }
            advanceUntilIdle()

            assertEquals(1, vm.heavyRecomputeCountForTest.get() - recomputes)
            val mixed = states.filter { !it.isLoading }.filter { state ->
                val cashChanged = state.fundsTab.cashBalance.compareTo(before.fundsTab.cashBalance) != 0
                val sharesChanged = state.sharesOf("2330").compareTo(before.sharesOf("2330")) != 0
                cashChanged != sharesChanged
            }
            assertEquals(emptyList<AccountDetailUiState>(), mixed)
        } finally {
            collector.cancel()
        }
    }

    private fun AccountDetailUiState.sharesOf(symbol: String): BigDecimal =
        inventoryTab.holdings.single { it.stockSymbol == symbol }.shares
}
