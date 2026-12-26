package tw.com.investlife

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.analytics.PortfolioAnalyticsCalculator
import tw.com.investlife.domain.analytics.PortfolioDiagnosticsUseCase
import tw.com.investlife.domain.analytics.UnifiedStressTestUseCase
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.BundleFileState
import tw.com.investlife.domain.model.EtfSectorWeight
import tw.com.investlife.domain.model.EtfTopHolding
import tw.com.investlife.domain.model.MarketHoliday
import tw.com.investlife.domain.model.MarketMetadata
import tw.com.investlife.domain.model.UserMetadataOverride
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.ui.analytics.AnalyticsControls
import tw.com.investlife.ui.analytics.AnalyticsInputs
import tw.com.investlife.ui.analytics.AnalyticsLedgerBundle
import tw.com.investlife.ui.analytics.AnalyticsLoanBundle
import tw.com.investlife.ui.analytics.AnalyticsMarketBundle
import tw.com.investlife.ui.analytics.AnalyticsMode
import tw.com.investlife.ui.analytics.AnalyticsReportBuilder
import java.math.BigDecimal
import java.time.LocalDate

class AnalyticsReportBuilderTest {

    private val today = LocalDate.of(2026, 12, 26)
    private val accountA = Account(
        id = 1L,
        name = "A",
        initialCapital = BigDecimal("1000000"),
        initialDate = LocalDate.of(2026, 1, 2),
    )
    private val accountB = Account(
        id = 2L,
        name = "B",
        initialCapital = BigDecimal("500000"),
        initialDate = LocalDate.of(2026, 1, 2),
    )

    private fun newBuilder(): Pair<AnalyticsReportBuilder, CountingMarketBundleRepo> {
        val store = InMemoryLedgerStore()
        val splitUseCase = ApplyStockSplitUseCase()
        val calcMetrics = CalculateAccountMetricsUseCase(
            accountRepository = FakeAccountRepository(store),
            cashFlowRepository = FakeCashFlowRepository(store),
            transactionRepository = FakeTransactionRepository(store),
            inventoryLotRepository = FakeInventoryLotRepository(store),
            dividendRepository = FakeDividendRepository(store),
            stockSplitRepository = FakeStockSplitRepository(store),
            userPreferencesRepository = FakeUserPreferencesRepository(),
            applyStockSplitUseCase = splitUseCase,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            pledgeRepository = FakePledgeRepository(store),
        )
        val pledgeUseCase = CalculatePledgeStatusUseCase()
        val marketRepo = CountingMarketBundleRepo()
        val builder = AnalyticsReportBuilder(
            calculateAccountMetricsUseCase = calcMetrics,
            applyStockSplitUseCase = splitUseCase,
            allocateDividendUseCase = AllocateDividendUseCase(splitUseCase),
            analyticsCalculator = PortfolioAnalyticsCalculator(),
            calculatePledgeStatusUseCase = pledgeUseCase,
            portfolioDiagnosticsUseCase = PortfolioDiagnosticsUseCase(),
            unifiedStressTestUseCase = UnifiedStressTestUseCase(calcMetrics, pledgeUseCase),
            stockPriceHistoryRepository = FakeStockPriceHistoryRepository(),
            marketBundleRepository = marketRepo,
        )
        return builder to marketRepo
    }

    private fun sampleInputs(privacyMask: Boolean = false) = AnalyticsInputs(
        ledger = AnalyticsLedgerBundle(
            accounts = listOf(accountA, accountB),
            cashFlows = emptyList(),
            transactions = emptyList(),
            openLots = emptyList(),
            matches = emptyList(),
        ),
        market = AnalyticsMarketBundle(
            dividends = emptyList(),
            splits = emptyList(),
            snapshots = emptyList(),
            quotes = emptyList(),
            prefs = AppPreferences(privacyMaskEnabled = privacyMask),
        ),
        loans = AnalyticsLoanBundle(
            pledgeLoans = emptyList(),
            pledgeCollaterals = emptyList(),
            pledgeEvents = emptyList(),
            creditLoans = emptyList(),
            creditRateTiers = emptyList(),
            creditPayments = emptyList(),
        ),
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun states_computesOnlyActiveTabAndCachesRevisitedTabs() = runTest {
        val (builder, marketRepo) = newBuilder()
        val inputs = MutableStateFlow(sampleInputs(privacyMask = true))
        val controls = MutableStateFlow(AnalyticsControls(mode = AnalyticsMode.FUNDS))

        // Single active subscription verifying caching across tab switches.
        val collected = mutableListOf<tw.com.investlife.ui.analytics.AnalyticsUiState>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            builder.states(inputs, controls) { today }.collect { collected += it }
        }
        try {
            testScheduler.advanceUntilIdle()
            val fundsState = collected.lastOrNull { !it.isLoading }
                ?: error("Expected loaded FUNDS state, collected=${collected.map { it.mode to it.isLoading }}")
            assertEquals(AnalyticsMode.FUNDS, fundsState.mode)
            assertTrue(fundsState.isPrivacyMode)
            assertNotNull(fundsState.fundsReport)
            assertNull(fundsState.holdingsReport)
            assertNull(fundsState.portfolioFacts)
            assertNull(fundsState.unifiedStressTest)
            assertEquals(0, marketRepo.metadataReads)

            // Switching to HOLDINGS computes holdingsReport while keeping fundsReport; HEALTH stays untouched.
            controls.value = controls.value.copy(mode = AnalyticsMode.HOLDINGS)
            testScheduler.advanceUntilIdle()
            val holdingsState = collected.lastOrNull { !it.isLoading && it.mode == AnalyticsMode.HOLDINGS }
                ?: error("Expected loaded HOLDINGS state, collected=${collected.map { Triple(it.mode, it.isLoading, it.holdingsReport != null) }}")
            assertNotNull(holdingsState.fundsReport)
            assertNotNull(holdingsState.holdingsReport)
            assertNull(holdingsState.portfolioFacts)
            assertEquals(1, marketRepo.metadataReads)

            // Switching back to FUNDS reuses cached fundsReport without dropping holdingsReport.
            controls.value = controls.value.copy(mode = AnalyticsMode.FUNDS)
            testScheduler.advanceUntilIdle()
            val backToFunds = collected.lastOrNull { !it.isLoading && it.mode == AnalyticsMode.FUNDS }
                ?: error("Expected loaded back-to-FUNDS state")
            assertSame(fundsState.fundsReport, backToFunds.fundsReport)
            assertSame(holdingsState.holdingsReport, backToFunds.holdingsReport)

            // Switching to HEALTH computes facts & stress test.
            controls.value = controls.value.copy(mode = AnalyticsMode.HEALTH)
            testScheduler.advanceUntilIdle()
            val healthState = collected.lastOrNull { !it.isLoading && it.mode == AnalyticsMode.HEALTH }
                ?: error("Expected loaded HEALTH state")
            assertNotNull(healthState.portfolioFacts)
            assertNotNull(healthState.unifiedStressTest)
            assertEquals(1, marketRepo.metadataReads)

            // Switching account clears previous account's reports for other tabs.
            controls.value = controls.value.copy(selectedAccountId = accountA.id)
            testScheduler.advanceUntilIdle()
            val switchedAccount = collected.lastOrNull { !it.isLoading && it.selectedAccountId == accountA.id }
                ?: error("Expected loaded switched-account state")
            assertNull(switchedAccount.fundsReport)
            assertNull(switchedAccount.holdingsReport)
            assertNotNull(switchedAccount.portfolioFacts)
            assertSame(accountA, switchedAccount.accounts.first())
        } finally {
            job.cancel()
        }

        // Re-subscribing after timeout/cancellation keeps the selected tab (HEALTH) instead of resetting to FUNDS.
        val resubscribed = builder.states(inputs, controls) { today }.first()
        assertEquals(AnalyticsMode.HEALTH, resubscribed.mode)
        assertFalse(resubscribed.hasLoadError)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun statesWithRetry_rereadsAfterAFailedLoad() = runTest {
        val (builder, _) = newBuilder()
        var shouldFail = true
        val inputs = flow {
            if (shouldFail) error("資料庫讀取失敗")
            emit(sampleInputs())
        }
        val controls = MutableStateFlow(AnalyticsControls(mode = AnalyticsMode.HOLDINGS))
        val retries = MutableStateFlow(0)
        val collected = mutableListOf<tw.com.investlife.ui.analytics.AnalyticsUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            builder.statesWithRetry(inputs, controls, retries) { today }.collect { collected += it }
        }

        testScheduler.advanceUntilIdle()
        assertTrue(collected.last().hasLoadError)
        assertFalse(collected.last().isLoading)
        assertEquals(AnalyticsMode.HOLDINGS, collected.last().mode)

        // 再次失敗也要先顯示載入中，使用者才知道有反應
        collected.clear()
        retries.value++
        testScheduler.advanceUntilIdle()
        assertTrue(collected.first().isLoading)
        assertTrue(collected.last().hasLoadError)

        shouldFail = false
        retries.value++
        testScheduler.advanceUntilIdle()
        assertFalse(collected.last().hasLoadError)
        assertNotNull(collected.last().holdingsReport)

        // 恢復後切換分頁仍有反應
        controls.value = controls.value.copy(mode = AnalyticsMode.FUNDS)
        testScheduler.advanceUntilIdle()
        assertEquals(AnalyticsMode.FUNDS, collected.last().mode)
        assertNotNull(collected.last().fundsReport)
    }

    private class CountingMarketBundleRepo : MarketBundleRepository {
        var metadataReads = 0

        override suspend fun getAllMetadata(): List<MarketMetadata> {
            metadataReads++
            return emptyList()
        }

        override suspend fun getMetadataBySymbols(symbols: Collection<String>): List<MarketMetadata> = emptyList()
        override suspend fun replaceAllMetadata(
            metadata: List<MarketMetadata>,
            sectorWeights: List<EtfSectorWeight>,
            topHoldings: List<EtfTopHolding>,
        ) = Unit

        override suspend fun getAllSectorWeights(): List<EtfSectorWeight> = emptyList()
        override suspend fun getAllTopHoldings(): List<EtfTopHolding> = emptyList()
        override suspend fun getAllUserOverrides(): List<UserMetadataOverride> = emptyList()
        override suspend fun upsertUserOverride(override: UserMetadataOverride) = Unit
        override suspend fun deleteUserOverride(symbol: String) = Unit
        override suspend fun getAllHolidays(): List<MarketHoliday> = emptyList()
        override fun observeAllHolidays() = MutableStateFlow(emptyList<MarketHoliday>())
        override suspend fun replaceHolidays(year: Int, holidays: List<MarketHoliday>) = Unit
        override suspend fun getAllFileStates(): Map<String, BundleFileState> = emptyMap()
        override suspend fun upsertFileState(state: BundleFileState) = Unit
    }
}
