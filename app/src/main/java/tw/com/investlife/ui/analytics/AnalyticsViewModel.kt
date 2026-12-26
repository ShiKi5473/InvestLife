package tw.com.investlife.ui.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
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
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tw.com.investlife.data.history.HistoricalMarketValueBackfillService
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.AssetProfileResolver
import tw.com.investlife.domain.analytics.ConcentrationSnapshot
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.HoldingHistory
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.PortfolioAnalyticsCalculator
import tw.com.investlife.domain.analytics.PortfolioDiagnosticsUseCase
import tw.com.investlife.domain.analytics.PortfolioPosition
import tw.com.investlife.domain.analytics.StressTestAccountInput
import tw.com.investlife.domain.analytics.StressTestPledgeInput
import tw.com.investlife.domain.analytics.UnifiedStressTestUseCase
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AdjustedHoldingSummary
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.IncomeCoverageBasis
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
import tw.com.investlife.domain.repository.CreditLoanRepository
import tw.com.investlife.domain.repository.DailySnapshotRepository
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.NoOpCreditLoanRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.StockPriceHistoryRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TradeLotMatchRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.AccountLedgerData
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.HistoricalBackfillScheduler
import tw.com.investlife.worker.HistoricalBackfillWorker
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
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
    private val unifiedStressTestUseCase: UnifiedStressTestUseCase,
    private val historicalBackfillScheduler: HistoricalBackfillScheduler,
    private val historicalMarketValueBackfillService: HistoricalMarketValueBackfillService,
    private val stockPriceHistoryRepository: StockPriceHistoryRepository,
    private val marketBundleRepository: MarketBundleRepository,
    creditLoanRepository: CreditLoanRepository = NoOpCreditLoanRepository,
) : ViewModel() {

    /** 歷史市值回補進度獨立成 StateFlow，避免每次進度更新都重算整份分析報表 */
    val backfillState: StateFlow<HistoryBackfillUiState> = historicalBackfillScheduler.observe()
        .scan(HistoryBackfillUiState()) { previous, info ->
            val estimated = if (
                info != null &&
                (info.state == WorkInfo.State.ENQUEUED || info.state == WorkInfo.State.BLOCKED) &&
                previous.overallFraction == null
            ) {
                runSuspendCatching { historicalMarketValueBackfillService.estimateProgress() }.getOrNull()
            } else {
                null
            }
            toBackfillUiState(info, previous, estimated)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = HistoryBackfillUiState(),
        )

    /** 資料包只含當月收盤價且會自動同步，補不到更早的缺漏；手動回補一律逐檔下載。 */
    fun startHistoryBackfill() {
        historicalBackfillScheduler.enqueue()
    }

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
        creditLoanRepository.observeAllLoans(),
        creditLoanRepository.observeAllRateTiers(),
        creditLoanRepository.observeAllPayments(),
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        AnalyticsPledgeBundle(
            loans = values[0] as List<PledgeLoan>,
            collaterals = values[1] as List<PledgeCollateral>,
            events = values[2] as List<PledgeLoanEvent>,
            creditLoans = values[3] as List<CreditLoan>,
            creditRateTiers = values[4] as List<CreditLoanRateTier>,
            creditPayments = values[5] as List<CreditLoanPayment>,
        )
    }

    private val retryTrigger = MutableStateFlow(0)

    fun retry() {
        retryTrigger.update { it + 1 }
    }

    private val marketRevisionFlow: Flow<Pair<Int, Long>> = combine(
        stockPriceHistoryRepository.observeCloseCount(),
        marketBundleRepository.observeBundleRevision(),
    ) { closeCount, bundleRev -> closeCount to bundleRev }

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<AnalyticsUiState> = retryTrigger.flatMapLatest {
        combine(
            ledgerBundleFlow,
            marketBundleFlow,
            pledgeBundleFlow,
            controls,
            marketRevisionFlow,
        ) { ledger, market, pledge, ctrl, _ ->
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

                val cashFlowsByAccount = ledger.cashFlows.groupBy { it.accountId }
                val txsByAccount = ledger.transactions.groupBy { it.accountId }
                val lotsByAccount = ledger.openLots.groupBy { it.accountId }
                val dividendsByAccount = market.dividends.groupBy { it.accountId }
                val loansByAccount = pledge.loans.groupBy { it.accountId }
                val eventsByLoan = pledge.events.groupBy { it.loanId }
                val creditLoansByAccount = pledge.creditLoans
                    .filter { it.depositAccountId != null }
                    .groupBy { it.depositAccountId!! }
                val creditPaymentsByLoan = pledge.creditPayments.groupBy { it.loanId }

                val ledgerDataByAccount = targetAccounts.associate { account ->
                    val accountLoans = loansByAccount[account.id].orEmpty()
                    val accountEvents = accountLoans.flatMap { eventsByLoan[it.id].orEmpty() }
                    val accountCreditLoans = creditLoansByAccount[account.id].orEmpty()
                    val accountCreditPayments = accountCreditLoans.flatMap { creditPaymentsByLoan[it.id].orEmpty() }
                    account.id to AccountLedgerData(
                        cashFlows = cashFlowsByAccount[account.id].orEmpty(),
                        transactions = txsByAccount[account.id].orEmpty(),
                        openLots = lotsByAccount[account.id].orEmpty(),
                        dividends = dividendsByAccount[account.id].orEmpty(),
                        splits = market.splits,
                        pledgeLoans = accountLoans,
                        pledgeEvents = accountEvents,
                        creditLoans = accountCreditLoans,
                        creditPayments = accountCreditPayments,
                    )
                }

                val metricsList = targetAccounts.map { account ->
                    calculateAccountMetricsUseCase.calculate(
                        account = account,
                        data = ledgerDataByAccount.getValue(account.id),
                        currentPrices = priceMap,
                        valuationDate = today,
                        prefs = market.prefs,
                    )
                }

                val filteredCashFlows = ledger.cashFlows.filter { it.accountId in targetIds }
                val filteredTxs = ledger.transactions.filter { it.accountId in targetIds }
                val filteredLots = ledger.openLots.filter { it.accountId in targetIds }
                val filteredMatches = ledger.matches.filter { it.accountId in targetIds }
                val filteredDividends = market.dividends.filter { it.accountId in targetIds && !it.payDate.isAfter(today) }
                val filteredSnapshots = market.snapshots.filter { it.accountId in targetIds }

                // 沒有撥入帳戶的信貸只在檢視全部帳戶時計入
                val unassignedLoans = if (ctrl.selectedAccountId == null) {
                    pledge.creditLoans.filter { it.depositAccountId == null }
                } else {
                    emptyList()
                }
                val unassignedPayments = unassignedLoans.flatMap { creditPaymentsByLoan[it.id].orEmpty() }
                fun unassignedCreditOutstandingOn(date: LocalDate): BigDecimal =
                    LiabilityMath.creditLoanOutstanding(unassignedLoans, unassignedPayments, date)
                val unassignedCreditOutstanding = unassignedCreditOutstandingOn(today)

                val fundsReport = analyticsCalculator.computeFundsAnalytics(
                    accounts = targetAccounts,
                    cashFlows = filteredCashFlows,
                    accountMetricsList = metricsList,
                    period = ctrl.fundsPeriod,
                    today = today,
                    transactions = filteredTxs,
                    unassignedCreditLoanOutstanding = unassignedCreditOutstanding,
                )

                val filteredTxById = filteredTxs.associateBy { it.id }
                val (longFilteredLots, shortFilteredLots) = ApplyStockSplitUseCase.partitionLongShort(filteredLots, filteredTxById)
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
                val adjustedShortHoldings = applyStockSplitUseCase.adjustHoldings(
                    lots = shortFilteredLots,
                    allSplits = market.splits,
                    asOfDate = today,
                    adjustCostWithDividendInventory = false,
                )

                val profileResolver = if (ctrl.mode == AnalyticsMode.HOLDINGS || ctrl.mode == AnalyticsMode.HEALTH) {
                    AssetProfileResolver(
                        metadata = marketBundleRepository.getAllMetadata(),
                        overrides = marketBundleRepository.getAllUserOverrides(),
                        sectorWeights = marketBundleRepository.getAllSectorWeights(),
                        topHoldings = marketBundleRepository.getAllTopHoldings(),
                    )
                } else {
                    AssetProfileResolver()
                }

                // 持股走勢需要逐日收盤價（單一股票／目前持有的歷史市值、「日」週期的交易日）
                val historicalCloses = if (ctrl.mode == AnalyticsMode.HOLDINGS && filteredTxs.isNotEmpty()) {
                    stockPriceHistoryRepository.getCloses(
                        symbols = filteredTxs.map { it.stockSymbol.trim().uppercase() }.toSet(),
                        from = filteredTxs.minOf { it.date }.minusDays(HoldingHistory.MAX_CARRY_FORWARD_DAYS),
                        to = today,
                    )
                } else {
                    emptyList()
                }

                val dailyValues = if (ctrl.mode == AnalyticsMode.HOLDINGS) {
                    analyticsCalculator.computeDailyValueHistory(filteredSnapshots, ::unassignedCreditOutstandingOn)
                } else {
                    emptyList()
                }

                val holdingsReport = analyticsCalculator.computeHoldingsAnalytics(
                    holdings = adjustedHoldings,
                    transactions = filteredTxs,
                    matches = filteredMatches,
                    dailyValues = dailyValues,
                    quotes = quoteMap,
                    trendScope = ctrl.trendScope,
                    selectedTrendSymbol = ctrl.selectedTrendSymbol,
                    trendPeriod = ctrl.trendPeriod,
                    donutDimension = ctrl.donutDimension,
                    today = today,
                    allLots = filteredLots,
                    splits = market.splits,
                    historicalCloses = historicalCloses,
                    profileResolver = profileResolver,
                )

                // 投資健檢僅在健檢分頁計算，避免其他分頁多做質押與規則運算
                val accountNameById = targetAccounts.associate { it.id to it.name }
                val (portfolioFacts, unifiedStressTest) = if (ctrl.mode == AnalyticsMode.HEALTH) {
                    val collateralsByLoan = pledge.collaterals.groupBy { it.loanId }
                    val targetPledgeLoans = pledge.loans.filter { it.accountId in targetIds }
                    val pledgeSummaries = targetPledgeLoans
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
                    val nameBySymbol = buildMap<String, String> {
                        filteredTxs.forEach { put(it.stockSymbol.trim().uppercase(), it.stockName) }
                        quoteMap.values.forEach { if (it.name.isNotBlank()) putIfAbsent(it.symbol.trim().uppercase(), it.name) }
                    }
                    fun toPortfolioPosition(summary: AdjustedHoldingSummary, isShort: Boolean): PortfolioPosition? {
                        if (summary.totalShares.signum() <= 0) return null
                        val norm = summary.stockSymbol.trim().uppercase()
                        val price = quoteMap[norm]?.lastPrice ?: summary.averageUnitCost.max(BigDecimal.ZERO)
                        val mv = summary.totalShares.multiply(price).setScale(0, RoundingMode.HALF_UP)
                        if (mv.signum() <= 0) return null
                        return PortfolioPosition(
                            symbol = norm,
                            name = nameBySymbol[norm].orEmpty(),
                            marketValue = mv,
                            isShort = isShort,
                        )
                    }
                    val positions = adjustedHoldings.mapNotNull { toPortfolioPosition(it, isShort = false) } +
                        adjustedShortHoldings.mapNotNull { toPortfolioPosition(it, isShort = true) }
                    val top1 = holdingsReport.topMarketValue.firstOrNull()
                    val facts = portfolioDiagnosticsUseCase(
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
                        positions = positions,
                        profileResolver = profileResolver,
                        creditLoans = pledge.creditLoans,
                        creditRateTiers = pledge.creditRateTiers,
                        creditPayments = pledge.creditPayments,
                        incomeCoverageBasis = market.prefs.incomeCoverageBasis,
                        includeUnassignedCreditLoans = ctrl.selectedAccountId == null,
                    )
                    val stressReport = unifiedStressTestUseCase(
                        asOfDate = today,
                        accounts = targetAccounts.zip(metricsList).map { (acc, m) ->
                            StressTestAccountInput(
                                account = acc,
                                ledgerData = ledgerDataByAccount.getValue(acc.id),
                                baseMetrics = m,
                            )
                        },
                        pledgeInputs = targetPledgeLoans.map { loan ->
                            StressTestPledgeInput(
                                accountName = accountNameById[loan.accountId].orEmpty(),
                                loan = loan,
                                collaterals = collateralsByLoan[loan.id].orEmpty(),
                                events = eventsByLoan[loan.id].orEmpty(),
                            )
                        },
                        quotesBySymbol = quoteMap,
                        allSplits = market.splits,
                        prefs = market.prefs,
                        profileResolver = profileResolver,
                        unassignedCreditLoanOutstanding = unassignedCreditOutstanding,
                        targetMaintenanceRatioPercent = ctrl.stressTargetMaintenanceRatioPercent,
                        // 0% 即目前狀況，與各跌幅並列比較
                        marketDropPercents = listOf(BigDecimal.ZERO) + UnifiedStressTestUseCase.DEFAULT_MARKET_DROP_PERCENTS,
                    )
                    facts to stressReport
                } else {
                    null to null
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
                    unifiedStressTest = unifiedStressTest,
                    stressTargetMaintenanceRatioPercent = ctrl.stressTargetMaintenanceRatioPercent,
                    diagnosticThresholds = market.prefs.diagnosticThresholds,
                    incomeCoverageBasis = market.prefs.incomeCoverageBasis,
                    dailyValues = dailyValues,
                    firstTransactionDate = filteredTxs.minOfOrNull { it.date },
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

    fun setStressTargetMaintenanceRatio(ratioPercent: BigDecimal) {
        if (ratioPercent < MIN_STRESS_TARGET_RATIO || ratioPercent > MAX_STRESS_TARGET_RATIO) return
        controls.value = controls.value.copy(stressTargetMaintenanceRatioPercent = ratioPercent)
    }

    fun saveDiagnosticThresholds(thresholds: DiagnosticThresholds) {
        if (!thresholds.isValid()) return
        viewModelScope.launch {
            runSuspendCatching { userPreferencesRepository.setDiagnosticThresholds(thresholds) }
        }
    }

    fun saveIncomeCoverageBasis(basis: IncomeCoverageBasis) {
        viewModelScope.launch {
            runSuspendCatching { userPreferencesRepository.setIncomeCoverageBasis(basis) }
        }
    }

    fun resetDiagnosticThresholds() {
        viewModelScope.launch {
            runSuspendCatching {
                userPreferencesRepository.setDiagnosticThresholds(DiagnosticThresholds())
                userPreferencesRepository.setIncomeCoverageBasis(IncomeCoverageBasis.INTEREST_ONLY)
            }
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
        val stressTargetMaintenanceRatioPercent: BigDecimal = UnifiedStressTestUseCase.DEFAULT_TARGET_MAINTENANCE_RATIO_PERCENT,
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
        val creditLoans: List<CreditLoan>,
        val creditRateTiers: List<CreditLoanRateTier>,
        val creditPayments: List<CreditLoanPayment>,
    )

    private data class AnalyticsMarketBundle(
        val dividends: List<Dividend>,
        val splits: List<StockSplit>,
        val snapshots: List<DailySnapshot>,
        val quotes: List<StockQuote>,
        val prefs: AppPreferences,
    )

    companion object {
        private val MIN_STRESS_TARGET_RATIO = BigDecimal("100")
        private val MAX_STRESS_TARGET_RATIO = BigDecimal("500")

        /**
         * 將 WorkInfo 轉成畫面狀態。等待重試或排隊時 WorkManager 不保留進度，
         * 優先沿用記憶體內既有進度，否則以本機資料庫估算的進度補上百分比與各股明細。
         */
        internal fun toBackfillUiState(
            workInfo: WorkInfo?,
            previous: HistoryBackfillUiState,
            estimated: HistoricalMarketValueBackfillService.EstimatedProgress? = null,
        ): HistoryBackfillUiState {
            if (workInfo == null) return HistoryBackfillUiState()
            return when (workInfo.state) {
                WorkInfo.State.RUNNING -> {
                    val progress = workInfo.progress
                    val fetched = progress.getInt(HistoricalBackfillWorker.KEY_FETCHED_MONTHS, 0)
                    val total = progress.getInt(HistoricalBackfillWorker.KEY_TOTAL_MONTHS, 0)
                    val phase = if (progress.getString(HistoricalBackfillWorker.KEY_PHASE) == "REBUILDING") {
                        HistoryBackfillPhase.REBUILDING
                    } else {
                        HistoryBackfillPhase.DOWNLOADING
                    }
                    val symbols = HistoricalBackfillWorker
                        .decodeSymbolProgress(progress.getString(HistoricalBackfillWorker.KEY_SYMBOL_PROGRESS))
                        .map { (symbol, done, totalMonths) -> SymbolBackfillProgress(symbol, done, totalMonths) }
                    HistoryBackfillUiState(
                        phase = phase,
                        fetchedMonths = fetched,
                        totalMonths = total,
                        currentSymbol = progress.getString(HistoricalBackfillWorker.KEY_CURRENT_SYMBOL),
                        currentMonth = progress.getString(HistoricalBackfillWorker.KEY_CURRENT_MONTH)
                            ?.let { runCatching { YearMonth.parse(it) }.getOrNull() },
                        symbolProgress = symbols.ifEmpty { previous.symbolProgress },
                        attempt = (HistoricalBackfillWorker.parseContinuationTag(workInfo.tags)?.first ?: 0) + 1,
                        etaSeconds = if (phase == HistoryBackfillPhase.DOWNLOADING) {
                            val averageIntervalMs = HistoricalMarketValueBackfillService.REQUEST_INTERVAL_MS +
                                HistoricalMarketValueBackfillService.REQUEST_JITTER_MS / 2
                            (total - fetched).coerceAtLeast(0) * averageIntervalMs / 1000
                        } else {
                            null
                        },
                    )
                }
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                    val continuation = HistoricalBackfillWorker.parseContinuationTag(workInfo.tags)
                    val hasPrevious = previous.overallFraction != null
                    val validEstimate = estimated?.takeIf { it.totalMonths > 0 }
                    val resolvedSymbols = when {
                        previous.symbolProgress.isNotEmpty() -> previous.symbolProgress
                        validEstimate != null -> validEstimate.symbolProgress.entries
                            .sortedBy { it.key }
                            .map { (symbol, counts) -> SymbolBackfillProgress(symbol, counts.first, counts.second) }
                        else -> emptyList()
                    }
                    val resolvedFetched = when {
                        hasPrevious -> previous.fetchedMonths
                        validEstimate != null -> validEstimate.completedMonths
                        else -> 0
                    }
                    val resolvedTotal = when {
                        hasPrevious -> previous.totalMonths
                        validEstimate != null -> validEstimate.totalMonths
                        else -> 0
                    }
                    if (continuation == null && workInfo.runAttemptCount == 0) {
                        HistoryBackfillUiState(
                            phase = HistoryBackfillPhase.QUEUED,
                            fetchedMonths = resolvedFetched,
                            totalMonths = resolvedTotal,
                            symbolProgress = resolvedSymbols,
                        )
                    } else {
                        previous.copy(
                            phase = HistoryBackfillPhase.WAITING_RETRY,
                            fetchedMonths = resolvedFetched,
                            totalMonths = resolvedTotal,
                            symbolProgress = resolvedSymbols,
                            currentSymbol = null,
                            currentMonth = null,
                            etaSeconds = null,
                            attempt = continuation?.first ?: workInfo.runAttemptCount,
                            waitingBecauseBlocked = continuation?.second != HistoricalBackfillWorker.REASON_BUDGET,
                            nextRunAtMillis = workInfo.nextScheduleTimeMillis.takeIf { it in 1 until Long.MAX_VALUE },
                        )
                    }
                }
                WorkInfo.State.FAILED -> previous.copy(phase = HistoryBackfillPhase.FAILED, etaSeconds = null)
                WorkInfo.State.SUCCEEDED, WorkInfo.State.CANCELLED -> HistoryBackfillUiState()
            }
        }
    }
}
