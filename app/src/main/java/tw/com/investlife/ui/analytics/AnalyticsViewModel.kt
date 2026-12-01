package tw.com.investlife.ui.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.ConcentrationSnapshot
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.PortfolioAnalyticsCalculator
import tw.com.investlife.domain.analytics.PortfolioDiagnosticsUseCase
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.DailySnapshotRepository
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TradeLotMatchRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.util.runSuspendCatching
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class AnalyticsViewModel @Inject constructor(
    accountRepository: AccountRepository,
    cashFlowRepository: CashFlowRepository,
    transactionRepository: TransactionRepository,
    inventoryLotRepository: InventoryLotRepository,
    tradeLotMatchRepository: TradeLotMatchRepository,
    dividendRepository: DividendRepository,
    stockSplitRepository: StockSplitRepository,
    dailySnapshotRepository: DailySnapshotRepository,
    stockQuoteRepository: StockQuoteRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    pledgeRepository: PledgeRepository,
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val allocateDividendUseCase: AllocateDividendUseCase,
    private val analyticsCalculator: PortfolioAnalyticsCalculator,
    private val calculatePledgeStatusUseCase: CalculatePledgeStatusUseCase,
    private val portfolioDiagnosticsUseCase: PortfolioDiagnosticsUseCase,
) : ViewModel() {

    private val controls = MutableStateFlow(AnalyticsControls())

    private val ledgerBundleFlow: Flow<AnalyticsLedgerBundle> = combine(
        accountRepository.observeAccounts(),
        cashFlowRepository.observeAll(),
        transactionRepository.observeAll(),
        inventoryLotRepository.observeAllOpenLots(),
        tradeLotMatchRepository.observeAll(),
    ) { accounts, cashFlows, txs, lots, matches ->
        AnalyticsLedgerBundle(accounts, cashFlows, txs, lots, matches)
    }

    private val marketBundleFlow: Flow<AnalyticsMarketBundle> = combine(
        dividendRepository.observeAll(),
        stockSplitRepository.observeAllSplits(),
        dailySnapshotRepository.observeAll(),
        stockQuoteRepository.observeAllQuotes(),
        userPreferencesRepository.preferencesFlow,
    ) { dividends, splits, snapshots, quotes, prefs ->
        AnalyticsMarketBundle(dividends, splits, snapshots, quotes, prefs)
    }

    private val pledgeBundleFlow: Flow<AnalyticsPledgeBundle> = combine(
        pledgeRepository.observeAllLoans(),
        pledgeRepository.observeAllCollaterals(),
        pledgeRepository.observeAllEvents(),
    ) { loans, collaterals, events -> AnalyticsPledgeBundle(loans, collaterals, events) }

    private val retryTrigger = MutableStateFlow(0)

    fun retry() {
        retryTrigger.update { it + 1 }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<AnalyticsUiState> = retryTrigger.flatMapLatest {
        combine(
            ledgerBundleFlow,
            marketBundleFlow,
            pledgeBundleFlow,
            controls,
        ) { ledger, market, pledge, ctrl ->
            runSuspendCatching {
                val today = LocalDate.now()
                val targetAccounts = if (ctrl.selectedAccountId != null) {
                    ledger.accounts.filter { it.id == ctrl.selectedAccountId }
                } else {
                    ledger.accounts.filter { it.includeInSummary }
                }
                val targetIds = targetAccounts.map { it.id }.toSet()

                val quoteMap = market.quotes.associateBy { it.symbol.trim().uppercase() }
                val priceMap = market.quotes.associate { it.symbol.trim().uppercase() to it.lastPrice }

                val metricsList = targetAccounts.map { account ->
                    calculateAccountMetricsUseCase(
                        accountId = account.id,
                        currentPrices = priceMap,
                        valuationDate = today,
                    )
                }

                val filteredCashFlows = ledger.cashFlows.filter { it.accountId in targetIds }
                val filteredTxs = ledger.transactions.filter { it.accountId in targetIds }
                val filteredLots = ledger.openLots.filter { it.accountId in targetIds }
                val filteredMatches = ledger.matches.filter { it.accountId in targetIds }
                val filteredDividends = market.dividends.filter { it.accountId in targetIds && !it.payDate.isAfter(today) }
                val filteredSnapshots = market.snapshots.filter { it.accountId in targetIds }

                val fundsReport = analyticsCalculator.computeFundsAnalytics(
                    accounts = targetAccounts,
                    cashFlows = filteredCashFlows,
                    accountMetricsList = metricsList,
                    period = ctrl.fundsPeriod,
                    today = today,
                )

                val filteredTxById = filteredTxs.associateBy { it.id }
                val (longFilteredLots, _) = ApplyStockSplitUseCase.partitionLongShort(filteredLots, filteredTxById)
                val divAllocation = allocateDividendUseCase(
                    dividends = filteredDividends,
                    longOpenLots = longFilteredLots,
                    allSplits = market.splits,
                )

                val adjustedHoldings = applyStockSplitUseCase.adjustHoldings(
                    lots = longFilteredLots,
                    allSplits = market.splits,
                    asOfDate = today,
                    receivedDividendsBySymbol = divAllocation.inventoryPortionBySymbol,
                    adjustCostWithDividendInventory = market.prefs.adjustCostWithDividendInventory,
                )

                val holdingsReport = analyticsCalculator.computeHoldingsAnalytics(
                    holdings = adjustedHoldings,
                    transactions = filteredTxs,
                    matches = filteredMatches,
                    snapshots = filteredSnapshots,
                    quotes = quoteMap,
                    trendScope = ctrl.trendScope,
                    selectedTrendSymbol = ctrl.selectedTrendSymbol,
                    trendPeriod = ctrl.trendPeriod,
                    donutDimension = ctrl.donutDimension,
                    today = today,
                )

                // 投資健檢僅在健檢分頁計算，避免其他分頁多做質押與規則運算
                val portfolioFacts = if (ctrl.mode == AnalyticsMode.HEALTH) {
                    val collateralsByLoan = pledge.collaterals.groupBy { it.loanId }
                    val eventsByLoan = pledge.events.groupBy { it.loanId }
                    val pledgeSummaries = pledge.loans
                        .filter { it.accountId in targetIds }
                        .map { loan ->
                            calculatePledgeStatusUseCase(
                                loan = loan,
                                collaterals = collateralsByLoan[loan.id].orEmpty(),
                                events = eventsByLoan[loan.id].orEmpty(),
                                quotesBySymbol = quoteMap,
                                allSplits = market.splits,
                                asOfDate = today,
                            )
                        }
                    val top1 = holdingsReport.topMarketValue.firstOrNull()
                    portfolioDiagnosticsUseCase(
                        asOfDate = today,
                        accountMetrics = targetAccounts.zip(metricsList),
                        concentration = ConcentrationSnapshot(
                            holdingCount = adjustedHoldings.size,
                            top1Symbol = top1?.stockSymbol,
                            top1Name = top1?.stockName,
                            top1RatioPercent = holdingsReport.top1RatioPercent,
                            top3RatioPercent = holdingsReport.top3RatioPercent,
                        ),
                        pledgeSummaries = pledgeSummaries,
                        dividends = filteredDividends,
                        matches = filteredMatches,
                        snapshots = filteredSnapshots,
                        cashFlows = filteredCashFlows,
                        thresholds = market.prefs.diagnosticThresholds,
                    )
                } else {
                    null
                }

                val dailyValues = if (ctrl.mode == AnalyticsMode.HOLDINGS) {
                    analyticsCalculator.computeDailyValueHistory(filteredSnapshots)
                } else {
                    emptyList()
                }

                AnalyticsUiState(
                    isLoading = false,
                    mode = ctrl.mode,
                    selectedAccountId = ctrl.selectedAccountId,
                    accounts = ledger.accounts,
                    fundsPeriod = ctrl.fundsPeriod,
                    trendPeriod = ctrl.trendPeriod,
                    trendScope = ctrl.trendScope,
                    selectedTrendSymbol = ctrl.selectedTrendSymbol,
                    donutDimension = ctrl.donutDimension,
                    isPrivacyMode = market.prefs.privacyMaskEnabled,
                    fundsReport = fundsReport,
                    holdingsReport = holdingsReport,
                    portfolioFacts = portfolioFacts,
                    diagnosticThresholds = market.prefs.diagnosticThresholds,
                    dailyValues = dailyValues,
                )
            }.getOrElse {
                AnalyticsUiState(
                    isLoading = false,
                    hasLoadError = true,
                    errorMessage = "無法載入投資分析資料，請稍後再試。",
                )
            }
        }
            .flowOn(Dispatchers.Default)
            .onStart { emit(AnalyticsUiState(isLoading = true)) }
            .catch { e ->
                if (e is CancellationException) throw e
                emit(
                    AnalyticsUiState(
                        isLoading = false,
                        hasLoadError = true,
                        errorMessage = "無法載入投資分析資料，請稍後再試。",
                    ),
                )
            }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AnalyticsUiState(),
    )

    fun setMode(mode: AnalyticsMode) {
        controls.value = controls.value.copy(mode = mode)
    }

    fun selectAccount(accountId: Long?) {
        controls.value = controls.value.copy(selectedAccountId = accountId)
    }

    fun setFundsPeriod(period: AnalyticsPeriod) {
        controls.value = controls.value.copy(fundsPeriod = period)
    }

    fun setTrendPeriod(period: AnalyticsPeriod) {
        controls.value = controls.value.copy(trendPeriod = period)
    }

    fun setTrendScope(scope: HoldingTrendScope) {
        controls.value = controls.value.copy(trendScope = scope)
    }

    fun setSelectedTrendSymbol(symbol: String) {
        controls.value = controls.value.copy(selectedTrendSymbol = symbol)
    }

    fun setDonutDimension(dimension: DonutDimension) {
        controls.value = controls.value.copy(donutDimension = dimension)
    }

    fun saveDiagnosticThresholds(thresholds: DiagnosticThresholds) {
        if (!thresholds.isValid()) return
        viewModelScope.launch {
            runSuspendCatching { userPreferencesRepository.setDiagnosticThresholds(thresholds) }
        }
    }

    fun resetDiagnosticThresholds() {
        viewModelScope.launch {
            runSuspendCatching { userPreferencesRepository.setDiagnosticThresholds(DiagnosticThresholds()) }
        }
    }

    private data class AnalyticsControls(
        val mode: AnalyticsMode = AnalyticsMode.FUNDS,
        val selectedAccountId: Long? = null,
        val fundsPeriod: AnalyticsPeriod = AnalyticsPeriod.MONTH,
        val trendPeriod: AnalyticsPeriod = AnalyticsPeriod.MONTH,
        val trendScope: HoldingTrendScope = HoldingTrendScope.ALL_HISTORICAL,
        val selectedTrendSymbol: String? = null,
        val donutDimension: DonutDimension = DonutDimension.MARKET_VALUE,
    )

    private data class AnalyticsLedgerBundle(
        val accounts: List<Account>,
        val cashFlows: List<CashFlow>,
        val transactions: List<Transaction>,
        val openLots: List<InventoryLot>,
        val matches: List<TradeLotMatch>,
    )

    private data class AnalyticsPledgeBundle(
        val loans: List<PledgeLoan>,
        val collaterals: List<PledgeCollateral>,
        val events: List<PledgeLoanEvent>,
    )

    private data class AnalyticsMarketBundle(
        val dividends: List<Dividend>,
        val splits: List<StockSplit>,
        val snapshots: List<DailySnapshot>,
        val quotes: List<StockQuote>,
        val prefs: AppPreferences,
    )
}
