package tw.com.investlife

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringHolidayPolicy
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.TradingCalendar
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.CreditLoanScheduleCalculator
import tw.com.investlife.domain.usecase.EnsureStockQuoteCachedUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.RecurringScheduleCalculator
import tw.com.investlife.domain.usecase.RecurringScheduleProcessor
import tw.com.investlife.ui.recurring.RecurringScheduleViewModel
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class RecurringScheduleViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val schedules = FakeRecurringScheduleRepository()
    private val dca = RecurringSchedule(
        scheduleType = RecurringScheduleType.STOCK_DCA,
        targetId = 1L,
        stockSymbol = " 0050 ",
        amount = BigDecimal("5000"),
        frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
        daysSpec = "6",
        startDate = LocalDate.now(TAIPEI_ZONE),
    )

    @Test
    fun save_closesFormAndNormalizesSymbol() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        var closedCount = 0
        viewModel.saveSchedule(dca) { closedCount++ }
        advanceUntilIdle()

        assertEquals(1, closedCount)
        assertEquals("0050", schedules.getAllSchedules().single().stockSymbol)
        val state = viewModel.uiState.first { it.schedules.isNotEmpty() }
        assertNull(state.errorMessage)
        assertEquals("主帳戶", state.schedules.single().targetSubtitle)
    }

    @Test
    fun invalidInput_keepsFormOpenAndSavesNothing() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        var closedCount = 0
        viewModel.saveSchedule(dca.copy(amount = null)) { closedCount++ }
        advanceUntilIdle()

        assertEquals(0, closedCount)
        assertEquals(emptyList<RecurringSchedule>(), schedules.getAllSchedules())
        assertEquals("請填寫有效的每期金額或整數股數", viewModel.uiState.first { it.errorMessage != null }.errorMessage)
    }

    /** 留在表單會讓使用者再按一次儲存，多建一筆重複扣款的排程 */
    @Test
    fun processingFailureAfterSave_stillClosesForm() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel(
            object : MarketBundleRepository by FakeMarketBundleRepository() {
                override suspend fun loadTradingCalendar(): TradingCalendar = throw IOException("disk I/O error")
            },
        )
        var closedCount = 0
        viewModel.saveSchedule(dca) { closedCount++ }
        advanceUntilIdle()

        assertEquals(1, closedCount)
        assertEquals(1, schedules.getAllSchedules().size)
        assertEquals(
            "排程已儲存，但到期的項目沒有處理完成：請稍後再試（disk I/O error）",
            viewModel.uiState.first { it.errorMessage != null }.errorMessage,
        )
    }

    @Test
    fun leavingScreenRightAfterSave_stillProcessesDueItems() = runTest(mainDispatcherRule.dispatcher) {
        val today = LocalDate.now(TAIPEI_ZONE)
        val calendarReady = CompletableDeferred<Unit>()
        val bundles = FakeMarketBundleRepository()
        val viewModel = viewModel(
            object : MarketBundleRepository by bundles {
                override suspend fun loadTradingCalendar(): TradingCalendar {
                    calendarReady.await()
                    return bundles.loadTradingCalendar()
                }
            },
        )
        viewModel.saveSchedule(
            dca.copy(daysSpec = today.dayOfMonth.toString(), holidayPolicy = RecurringHolidayPolicy.CALENDAR_DAY),
        )
        runCurrent()
        viewModel.viewModelScope.cancel()
        calendarReady.complete(Unit)
        advanceUntilIdle()

        assertEquals(RecurringOccurrenceStatus.PENDING, schedules.getOccurrence(1L, today)?.status)
    }

    private suspend fun viewModel(
        marketBundles: MarketBundleRepository = FakeMarketBundleRepository(),
    ): RecurringScheduleViewModel {
        val store = InMemoryLedgerStore()
        val accounts = FakeAccountRepository(store)
        accounts.upsertAccount(
            Account(
                id = 1L,
                name = "主帳戶",
                initialCapital = BigDecimal("100000"),
                initialDate = LocalDate.of(2026, 1, 1),
            ),
        )
        val transactions = FakeTransactionRepository(store)
        val lots = FakeInventoryLotRepository(store)
        val splits = FakeStockSplitRepository(store)
        val quotes = FakeStockQuoteRepository()
        val preferences = FakeUserPreferencesRepository()
        val creditLoans = FakeCreditLoanRepository()
        val runner = FakeDatabaseTransactionRunner(store)
        val cost = CalculateTradeCostUseCase()
        val applySplit = ApplyStockSplitUseCase()
        val processor = RecurringScheduleProcessor(
            recurringScheduleRepository = schedules,
            creditLoanRepository = creditLoans,
            accountRepository = accounts,
            marketBundleRepository = marketBundles,
            stockPriceHistoryRepository = FakeStockPriceHistoryRepository(),
            stockQuoteRepository = quotes,
            userPreferencesRepository = preferences,
            scheduleCalculator = RecurringScheduleCalculator(),
            creditScheduleCalculator = CreditLoanScheduleCalculator(),
            calculateAccountMetricsUseCase = CalculateAccountMetricsUseCase(
                accountRepository = accounts,
                cashFlowRepository = FakeCashFlowRepository(store),
                transactionRepository = transactions,
                inventoryLotRepository = lots,
                dividendRepository = FakeDividendRepository(store),
                stockSplitRepository = splits,
                userPreferencesRepository = preferences,
                applyStockSplitUseCase = applySplit,
                calculateTradeCostUseCase = cost,
                pledgeRepository = FakePledgeRepository(store),
            ),
            calculateTradeCostUseCase = cost,
            executeTradeUseCase = ExecuteTradeUseCase(
                transactionRunner = runner,
                accountRepository = accounts,
                transactionRepository = transactions,
                inventoryLotRepository = lots,
                tradeLotMatchRepository = FakeTradeLotMatchRepository(store),
                stockSplitRepository = splits,
                userPreferencesRepository = preferences,
                calculateTradeCostUseCase = cost,
                applyStockSplitUseCase = applySplit,
            ),
            ensureStockQuoteCachedUseCase = EnsureStockQuoteCachedUseCase(quotes),
            transactionRunner = runner,
        )
        return RecurringScheduleViewModel(
            savedStateHandle = SavedStateHandle(mapOf("initialType" to null, "initialTargetId" to -1L)),
            recurringScheduleRepository = schedules,
            accountRepository = accounts,
            creditLoanRepository = creditLoans,
            stockQuoteRepository = quotes,
            marketBundleRepository = marketBundles,
            scheduleCalculator = RecurringScheduleCalculator(),
            recurringScheduleProcessor = processor,
        ).also(mainDispatcherRule::track)
    }
}
