package tw.com.investlife.ui.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tw.com.investlife.data.history.HistoricalMarketValueBackfillService
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.UnifiedStressTestUseCase
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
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
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.HistoricalBackfillScheduler
import tw.com.investlife.worker.HistoricalBackfillWorker
import java.math.BigDecimal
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
    reportBuilder: AnalyticsReportBuilder,
    private val historicalBackfillScheduler: HistoricalBackfillScheduler,
    private val historicalMarketValueBackfillService: HistoricalMarketValueBackfillService,
    stockPriceHistoryRepository: StockPriceHistoryRepository,
    marketBundleRepository: MarketBundleRepository,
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
    private val retryTrigger = MutableStateFlow(0)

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

    private val loanBundleFlow: Flow<AnalyticsLoanBundle> = combine(
        pledgeRepository.observeAllLoans(),
        pledgeRepository.observeAllCollaterals(),
        pledgeRepository.observeAllEvents(),
        creditLoanRepository.observeAllLoans(),
        creditLoanRepository.observeAllRateTiers(),
        creditLoanRepository.observeAllPayments(),
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        AnalyticsLoanBundle(
            pledgeLoans = values[0] as List<PledgeLoan>,
            pledgeCollaterals = values[1] as List<PledgeCollateral>,
            pledgeEvents = values[2] as List<PledgeLoanEvent>,
            creditLoans = values[3] as List<CreditLoan>,
            creditRateTiers = values[4] as List<CreditLoanRateTier>,
            creditPayments = values[5] as List<CreditLoanPayment>,
        )
    }

    private val marketRevisionFlow: Flow<Pair<Int, Long>> = combine(
        stockPriceHistoryRepository.observeCloseCount(),
        marketBundleRepository.observeBundleRevision(),
    ) { closeCount, bundleRev -> closeCount to bundleRev }

    private val inputsFlow: Flow<AnalyticsInputs> = combine(
        ledgerBundleFlow,
        marketBundleFlow,
        loanBundleFlow,
        marketRevisionFlow,
        retryTrigger,
    ) { ledger, market, loans, _, _ ->
        AnalyticsInputs(ledger, market, loans)
    }

    // 不加 onStart 重置，避免離開超過 5 秒回來時閃回資金分頁並重設門檻表單
    val uiState: StateFlow<AnalyticsUiState> = reportBuilder.states(inputsFlow, controls)
        .flowOn(Dispatchers.Default)
        .catch { e ->
            if (e is CancellationException) throw e
            val current = controls.value
            emit(
                AnalyticsUiState(
                    isLoading = false,
                    mode = current.mode,
                    selectedAccountId = current.selectedAccountId,
                    fundsPeriod = current.fundsPeriod,
                    trendPeriod = current.trendPeriod,
                    trendScope = current.trendScope,
                    selectedTrendSymbol = current.selectedTrendSymbol,
                    donutDimension = current.donutDimension,
                    stressTargetMaintenanceRatioPercent = current.stressTargetMaintenanceRatioPercent,
                    hasLoadError = true,
                    errorMessage = "無法載入投資分析資料，請稍後再試。",
                ),
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = AnalyticsUiState(),
        )

    fun retry() {
        retryTrigger.update { it + 1 }
    }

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
