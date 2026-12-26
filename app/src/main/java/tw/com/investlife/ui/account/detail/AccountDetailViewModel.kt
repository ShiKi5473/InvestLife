package tw.com.investlife.ui.account.detail

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import tw.com.investlife.data.ai.LocalModelStorageManager
import tw.com.investlife.data.ocr.BrokerStatementOcrExtractor
import tw.com.investlife.data.remote.QuoteRefreshState
import tw.com.investlife.data.remote.TwseClosingSyncService
import tw.com.investlife.domain.input.ParseResult
import tw.com.investlife.domain.input.StockLookupEntry
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AdjustedHoldingSummary
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.domain.ocr.BatchImportStatementDraftsUseCase
import tw.com.investlife.domain.ocr.StatementImportParserUseCase
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.FailedParseLogEntry
import tw.com.investlife.domain.repository.FailedParseLogRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.NoOpFailedParseLogRepository
import tw.com.investlife.domain.repository.NoOpRecurringScheduleRepository
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TradeLotMatchRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.CalculateTodayPnlUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.CashFlowInputMode
import tw.com.investlife.domain.usecase.CashFlowPreview
import tw.com.investlife.domain.usecase.DividendCalculationResult
import tw.com.investlife.domain.usecase.DeleteTradeUseCase
import tw.com.investlife.domain.usecase.EditTradeRequest
import tw.com.investlife.domain.usecase.InsufficientInventoryException
import tw.com.investlife.domain.usecase.ReplayPositionTradesUseCase
import tw.com.investlife.domain.usecase.EnsureStockQuoteCachedUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.domain.usecase.LotAllocation
import tw.com.investlife.domain.usecase.RecordCashFlowUseCase
import tw.com.investlife.domain.usecase.RecordStockDividendUseCase
import tw.com.investlife.domain.usecase.RecurringScheduleCalculator
import tw.com.investlife.domain.usecase.StockSymbolClassifier
import tw.com.investlife.domain.usecase.TradeCostBreakdown
import tw.com.investlife.ui.navigation.AppDestination
import tw.com.investlife.util.launchCatching
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class AccountDetailViewModel private constructor(
    private val accountId: Long,
    initialTabName: String?,
    initialPendingDcaScheduleId: Long = -1L,
    initialPendingDcaDueEpochDay: Long = -1L,
    private val accountRepository: AccountRepository,
    private val cashFlowRepository: CashFlowRepository,
    private val transactionRepository: TransactionRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val tradeLotMatchRepository: TradeLotMatchRepository,
    private val dividendRepository: DividendRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val stockQuoteRepository: StockQuoteRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val pledgeRepository: PledgeRepository,
    private val transactionRunner: DatabaseTransactionRunner,
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    private val calculateTradeCostUseCase: CalculateTradeCostUseCase,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val allocateDividendUseCase: AllocateDividendUseCase,
    private val executeTradeUseCase: ExecuteTradeUseCase,
    private val recordCashFlowUseCase: RecordCashFlowUseCase,
    private val recordStockDividendUseCase: RecordStockDividendUseCase,
    private val calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
    private val calculatePledgeStatusUseCase: CalculatePledgeStatusUseCase,
    private val twseClosingSyncService: TwseClosingSyncService?,
    private val snapshotInvalidator: SnapshotInvalidator,
    private val ensureStockQuoteCachedUseCase: EnsureStockQuoteCachedUseCase = EnsureStockQuoteCachedUseCase(stockQuoteRepository),
    private val recurringScheduleRepository: RecurringScheduleRepository = NoOpRecurringScheduleRepository,
    private val recurringScheduleCalculator: RecurringScheduleCalculator = RecurringScheduleCalculator(),
    private val failedParseLogRepository: FailedParseLogRepository = NoOpFailedParseLogRepository,
    private val brokerStatementOcrExtractor: BrokerStatementOcrExtractor? = null,
    private val statementImportParserUseCase: StatementImportParserUseCase? = null,
    private val batchImportStatementDraftsUseCase: BatchImportStatementDraftsUseCase? = null,
    private val localModelStorageManager: LocalModelStorageManager? = null,
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        accountRepository: AccountRepository,
        cashFlowRepository: CashFlowRepository,
        transactionRepository: TransactionRepository,
        inventoryLotRepository: InventoryLotRepository,
        tradeLotMatchRepository: TradeLotMatchRepository,
        dividendRepository: DividendRepository,
        stockSplitRepository: StockSplitRepository,
        stockQuoteRepository: StockQuoteRepository,
        userPreferencesRepository: UserPreferencesRepository,
        pledgeRepository: PledgeRepository,
        recurringScheduleRepository: RecurringScheduleRepository,
        transactionRunner: DatabaseTransactionRunner,
        calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
        calculateTradeCostUseCase: CalculateTradeCostUseCase,
        applyStockSplitUseCase: ApplyStockSplitUseCase,
        allocateDividendUseCase: AllocateDividendUseCase,
        executeTradeUseCase: ExecuteTradeUseCase,
        recordCashFlowUseCase: RecordCashFlowUseCase,
        recordStockDividendUseCase: RecordStockDividendUseCase,
        calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
        calculatePledgeStatusUseCase: CalculatePledgeStatusUseCase,
        recurringScheduleCalculator: RecurringScheduleCalculator,
        twseClosingSyncService: TwseClosingSyncService,
        snapshotInvalidator: SnapshotInvalidator,
        ensureStockQuoteCachedUseCase: EnsureStockQuoteCachedUseCase,
        failedParseLogRepository: FailedParseLogRepository,
        brokerStatementOcrExtractor: BrokerStatementOcrExtractor,
        statementImportParserUseCase: StatementImportParserUseCase,
        batchImportStatementDraftsUseCase: BatchImportStatementDraftsUseCase,
        localModelStorageManager: LocalModelStorageManager,
    ) : this(
        accountId = savedStateHandle.toRoute<AppDestination.AccountDetail>().accountId,
        initialTabName = savedStateHandle.toRoute<AppDestination.AccountDetail>().initialTab,
        initialPendingDcaScheduleId = savedStateHandle.toRoute<AppDestination.AccountDetail>().pendingDcaScheduleId,
        initialPendingDcaDueEpochDay = savedStateHandle.toRoute<AppDestination.AccountDetail>().pendingDcaDueEpochDay,
        accountRepository = accountRepository,
        cashFlowRepository = cashFlowRepository,
        transactionRepository = transactionRepository,
        inventoryLotRepository = inventoryLotRepository,
        tradeLotMatchRepository = tradeLotMatchRepository,
        dividendRepository = dividendRepository,
        stockSplitRepository = stockSplitRepository,
        stockQuoteRepository = stockQuoteRepository,
        userPreferencesRepository = userPreferencesRepository,
        pledgeRepository = pledgeRepository,
        transactionRunner = transactionRunner,
        calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
        calculateTradeCostUseCase = calculateTradeCostUseCase,
        applyStockSplitUseCase = applyStockSplitUseCase,
        allocateDividendUseCase = allocateDividendUseCase,
        executeTradeUseCase = executeTradeUseCase,
        recordCashFlowUseCase = recordCashFlowUseCase,
        recordStockDividendUseCase = recordStockDividendUseCase,
        calculateDividendNhiUseCase = calculateDividendNhiUseCase,
        calculatePledgeStatusUseCase = calculatePledgeStatusUseCase,
        twseClosingSyncService = twseClosingSyncService,
        snapshotInvalidator = snapshotInvalidator,
        ensureStockQuoteCachedUseCase = ensureStockQuoteCachedUseCase,
        recurringScheduleRepository = recurringScheduleRepository,
        recurringScheduleCalculator = recurringScheduleCalculator,
        failedParseLogRepository = failedParseLogRepository,
        brokerStatementOcrExtractor = brokerStatementOcrExtractor,
        statementImportParserUseCase = statementImportParserUseCase,
        batchImportStatementDraftsUseCase = batchImportStatementDraftsUseCase,
        localModelStorageManager = localModelStorageManager,
    )

    internal constructor(
        accountIdForTest: Long,
        accountRepository: AccountRepository,
        cashFlowRepository: CashFlowRepository,
        transactionRepository: TransactionRepository,
        inventoryLotRepository: InventoryLotRepository,
        tradeLotMatchRepository: TradeLotMatchRepository,
        dividendRepository: DividendRepository,
        stockSplitRepository: StockSplitRepository,
        stockQuoteRepository: StockQuoteRepository,
        userPreferencesRepository: UserPreferencesRepository,
        pledgeRepository: PledgeRepository,
        transactionRunner: DatabaseTransactionRunner,
        calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
        calculateTradeCostUseCase: CalculateTradeCostUseCase,
        applyStockSplitUseCase: ApplyStockSplitUseCase,
        allocateDividendUseCase: AllocateDividendUseCase,
        executeTradeUseCase: ExecuteTradeUseCase,
        recordCashFlowUseCase: RecordCashFlowUseCase,
        recordStockDividendUseCase: RecordStockDividendUseCase,
        calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
        calculatePledgeStatusUseCase: CalculatePledgeStatusUseCase,
        snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
        recurringScheduleRepository: RecurringScheduleRepository = NoOpRecurringScheduleRepository,
        recurringScheduleCalculator: RecurringScheduleCalculator = RecurringScheduleCalculator(),
        failedParseLogRepository: FailedParseLogRepository = NoOpFailedParseLogRepository,
    ) : this(
        accountId = accountIdForTest,
        initialTabName = null,
        accountRepository = accountRepository,
        cashFlowRepository = cashFlowRepository,
        transactionRepository = transactionRepository,
        inventoryLotRepository = inventoryLotRepository,
        tradeLotMatchRepository = tradeLotMatchRepository,
        dividendRepository = dividendRepository,
        stockSplitRepository = stockSplitRepository,
        stockQuoteRepository = stockQuoteRepository,
        userPreferencesRepository = userPreferencesRepository,
        pledgeRepository = pledgeRepository,
        transactionRunner = transactionRunner,
        calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
        calculateTradeCostUseCase = calculateTradeCostUseCase,
        applyStockSplitUseCase = applyStockSplitUseCase,
        allocateDividendUseCase = allocateDividendUseCase,
        executeTradeUseCase = executeTradeUseCase,
        recordCashFlowUseCase = recordCashFlowUseCase,
        recordStockDividendUseCase = recordStockDividendUseCase,
        calculateDividendNhiUseCase = calculateDividendNhiUseCase,
        calculatePledgeStatusUseCase = calculatePledgeStatusUseCase,
        twseClosingSyncService = null,
        snapshotInvalidator = snapshotInvalidator,
        recurringScheduleRepository = recurringScheduleRepository,
        recurringScheduleCalculator = recurringScheduleCalculator,
        failedParseLogRepository = failedParseLogRepository,
        brokerStatementOcrExtractor = null,
        statementImportParserUseCase = null,
        batchImportStatementDraftsUseCase = null,
        localModelStorageManager = null,
    )

    private val controlState = MutableStateFlow(
        DetailControlState(
            selectedTab = initialTabName?.let { tabName ->
                AccountDetailTab.entries.firstOrNull { it.name.equals(tabName, ignoreCase = true) }
            } ?: AccountDetailTab.INVENTORY,
        ),
    )
    private val calculateTodayPnlUseCase = CalculateTodayPnlUseCase(applyStockSplitUseCase)
    private val deleteTradeUseCase = DeleteTradeUseCase(
        transactionRunner = transactionRunner,
        transactionRepository = transactionRepository,
        inventoryLotRepository = inventoryLotRepository,
        tradeLotMatchRepository = tradeLotMatchRepository,
        stockSplitRepository = stockSplitRepository,
        pledgeRepository = pledgeRepository,
        recurringScheduleRepository = recurringScheduleRepository,
        applyStockSplitUseCase = applyStockSplitUseCase,
        snapshotInvalidator = snapshotInvalidator,
    )
    private val replayPositionTradesUseCase = ReplayPositionTradesUseCase(
        transactionRunner = transactionRunner,
        accountRepository = accountRepository,
        transactionRepository = transactionRepository,
        inventoryLotRepository = inventoryLotRepository,
        tradeLotMatchRepository = tradeLotMatchRepository,
        stockSplitRepository = stockSplitRepository,
        userPreferencesRepository = userPreferencesRepository,
        calculateTradeCostUseCase = calculateTradeCostUseCase,
        applyStockSplitUseCase = applyStockSplitUseCase,
        pledgeRepository = pledgeRepository,
        snapshotInvalidator = snapshotInvalidator,
    )
    private val errorState = MutableStateFlow<String?>(null)
    private val _tradeDetail = MutableStateFlow<TradeDetailUiModel?>(null)
    val tradeDetail: StateFlow<TradeDetailUiModel?> = _tradeDetail.asStateFlow()
    private val _editingTrade = MutableStateFlow<Transaction?>(null)
    val editingTrade: StateFlow<Transaction?> = _editingTrade.asStateFlow()
    private val _pendingTradeReplay = MutableStateFlow<PendingTradeReplayUiModel?>(null)
    val pendingTradeReplay: StateFlow<PendingTradeReplayUiModel?> = _pendingTradeReplay.asStateFlow()
    private var pendingReplayCommitAction: (suspend () -> Unit)? = null
    private val isUserRefreshingState = MutableStateFlow(false)
    private val _statementImportState = MutableStateFlow(
        StatementImportUiState(
            hasOnDeviceModel = localModelStorageManager?.installedModels?.value?.isNotEmpty() == true,
        ),
    )
    val statementImportState: StateFlow<StatementImportUiState> = _statementImportState.asStateFlow()
    private val autoOpenPendingDcaTarget = MutableStateFlow(
        if (initialPendingDcaScheduleId > 0L && initialPendingDcaDueEpochDay > 0L) {
            initialPendingDcaScheduleId to LocalDate.ofEpochDay(initialPendingDcaDueEpochDay)
        } else {
            null
        },
    )

    init {
        if (twseClosingSyncService != null) {
            launchCatching {
                twseClosingSyncService.refreshQuotesSmartly(force = false)
            }
        }
    }

    private val accountFlow: Flow<Account?> = accountRepository.observeAccounts().combine(
        MutableStateFlow(accountId),
    ) { list, id -> list.firstOrNull { it.id == id } }

    private val ledgerBundleFlow: Flow<AccountLedgerBundle> = combine(
        accountFlow,
        cashFlowRepository.observeByAccount(accountId),
        transactionRepository.observeByAccount(accountId),
        inventoryLotRepository.observeOpenLotsByAccount(accountId),
        tradeLotMatchRepository.observeByAccount(accountId),
    ) { account, cashFlows, txs, openLots, matches ->
        AccountLedgerBundle(
            account = account,
            cashFlows = cashFlows,
            transactions = txs,
            openLots = openLots,
            matches = matches,
        )
    }

    private val marketBundleFlow: Flow<MarketAndConfigBundle> = combine(
        dividendRepository.observeByAccount(accountId),
        stockSplitRepository.observeAllSplits(),
        stockQuoteRepository.observeAllQuotes(),
        userPreferencesRepository.preferencesFlow,
        twseClosingSyncService?.refreshState ?: MutableStateFlow(QuoteRefreshState()),
    ) { dividends, splits, quotes, prefs, quoteRefresh ->
        MarketAndConfigBundle(
            dividends = dividends,
            splits = splits,
            quotes = quotes,
            prefs = prefs,
            quoteRefresh = quoteRefresh,
        )
    }

    private val baseStockDirectoryFlow: Flow<List<StockSuggestionUiModel>> = combine(
        stockQuoteRepository.observeAllQuotes(),
        transactionRepository.observeByAccount(accountId),
        dividendRepository.observeByAccount(accountId),
    ) { quotes, txs, dividends ->
        val nameBySymbol = buildMap<String, String> {
            txs.forEach { put(it.stockSymbol, it.stockName) }
            dividends.forEach { if (it.stockName.isNotBlank()) putIfAbsent(it.stockSymbol, it.stockName) }
            quotes.forEach { if (it.name.isNotBlank()) putIfAbsent(it.symbol, it.name) }
        }
        val recentSymbolSet = txs
            .sortedWith(compareByDescending<Transaction> { it.date }.thenByDescending { it.id })
            .distinctBy { it.stockSymbol }
            .take(10)
            .map { it.stockSymbol.uppercase() }
            .toSet()
        buildStockDirectory(
            quotes = quotes,
            ledgerNames = nameBySymbol,
            holdingBySymbol = emptyMap(),
            recentSymbolSet = recentSymbolSet,
        )
    }.distinctUntilChanged()

    private val pledgeBundleFlow: Flow<AccountPledgeBundle> = combine(
        pledgeRepository.observeLoansByAccount(accountId),
        pledgeRepository.observeAllCollaterals(),
        pledgeRepository.observeAllEvents(),
    ) { loans, collaterals, events ->
        AccountPledgeBundle(
            loans = loans,
            collaterals = collaterals,
            events = events,
        )
    }

    private val controlBundleFlow: Flow<Triple<DetailControlState, String?, Boolean>> = combine(
        controlState,
        errorState,
        isUserRefreshingState,
    ) { ctrl, err, userRefreshing -> Triple(ctrl, err, userRefreshing) }

    private val recurringBundleFlow: Flow<Triple<List<RecurringSchedule>, List<RecurringOccurrence>, Pair<Long, LocalDate>?>> =
        combine(
            recurringScheduleRepository.observeAllSchedules(),
            recurringScheduleRepository.observePendingOccurrences(),
            autoOpenPendingDcaTarget,
        ) { schedules, pendingOccurrences, autoOpenTarget ->
            Triple(schedules, pendingOccurrences, autoOpenTarget)
        }

    val uiState: StateFlow<AccountDetailUiState> = combine(
        ledgerBundleFlow,
        marketBundleFlow,
        combine(pledgeBundleFlow, recurringBundleFlow) { pledge, recurring -> pledge to recurring },
        baseStockDirectoryFlow,
        controlBundleFlow,
    ) { ledger, market, (pledgeBundle, recurringBundle), baseDirectory, (ctrl, err, isUserRefreshing) ->
        buildUiState(
            ledger = ledger,
            market = market,
            pledgeBundle = pledgeBundle,
            recurringBundle = recurringBundle,
            baseDirectory = baseDirectory,
            ctrl = ctrl,
            err = err,
            isUserRefreshing = isUserRefreshing,
        )
    }.flowOn(Dispatchers.Default)
        .catch { e ->
            if (e is CancellationException) throw e
            emit(
                AccountDetailUiState(
                    isLoading = false,
                    errorMessage = e.message ?: "載入帳戶資料失敗",
                ),
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = AccountDetailUiState(),
        )

    private suspend fun buildUiState(
        ledger: AccountLedgerBundle,
        market: MarketAndConfigBundle,
        pledgeBundle: AccountPledgeBundle,
        recurringBundle: Triple<List<RecurringSchedule>, List<RecurringOccurrence>, Pair<Long, LocalDate>?>,
        baseDirectory: List<StockSuggestionUiModel>,
        ctrl: DetailControlState,
        err: String?,
        isUserRefreshing: Boolean,
    ): AccountDetailUiState {
        val account = ledger.account ?: return AccountDetailUiState(
            isLoading = false,
            account = null,
            selectedTab = ctrl.selectedTab,
            errorMessage = err,
        )

        val today = LocalDate.now()
        val quoteMap = market.quotes.associateBy { it.symbol }
        val priceMap = market.quotes.associate { it.symbol to it.lastPrice }
        val prefs = market.prefs
        val quotesByNormalizedSymbol = market.quotes.associateBy { CalculateTodayPnlUseCase.normalize(it.symbol) }
        val todayPnlBySymbol = calculateTodayPnlUseCase(
            openLots = ledger.openLots,
            transactions = ledger.transactions,
            splits = market.splits,
            quotes = quotesByNormalizedSymbol,
            asOfDate = today,
        )

        val metrics = calculateAccountMetricsUseCase(
            accountId = account.id,
            currentPrices = priceMap,
            valuationDate = today,
        )

        // 股票代號與名稱索引
        val nameBySymbol = buildMap<String, String> {
            ledger.transactions.forEach { put(it.stockSymbol, it.stockName) }
            market.dividends.forEach { if (it.stockName.isNotBlank()) putIfAbsent(it.stockSymbol, it.stockName) }
            market.quotes.forEach { if (it.name.isNotBlank()) putIfAbsent(it.symbol, it.name) }
        }

        val availableStocks = nameBySymbol.entries
            .sortedBy { it.key }
            .map { StockFilterOption(it.key, it.value) }

        val recentTenStocks = ledger.transactions
            .sortedWith(compareByDescending<Transaction> { it.date }.thenByDescending { it.id })
            .distinctBy { it.stockSymbol }
            .take(10)
            .map { StockFilterOption(it.stockSymbol, it.stockName) }

        // 分頁 A：帳戶資金
        val totalDeposited = ledger.cashFlows
            .filter { it.type == CashFlowType.ADD_CAPITAL || it.type == CashFlowType.REPLENISH }
            .fold(BigDecimal.ZERO) { acc, cf -> acc.add(cf.amount) }
        val totalWithdrawn = ledger.cashFlows
            .filter { it.type == CashFlowType.WITHDRAW_PROFIT || it.type == CashFlowType.WITHDRAW_CAPITAL }
            .fold(BigDecimal.ZERO) { acc, cf -> acc.add(cf.amount) }

        val filteredCashFlows = ledger.cashFlows
            .filter { ctrl.dateRangeFilter.matches(it.date, today) }
            .let { list ->
                when (ctrl.cashFlowSort) {
                    CashFlowSortOption.DATE_DESC ->
                        list.sortedWith(compareByDescending<CashFlow> { it.date }.thenByDescending { it.id })
                    CashFlowSortOption.DATE_ASC ->
                        list.sortedWith(compareBy<CashFlow> { it.date }.thenBy { it.id })
                    CashFlowSortOption.AMOUNT_DESC -> list.sortedByDescending { it.amount }
                    CashFlowSortOption.AMOUNT_ASC -> list.sortedBy { it.amount }
                }
            }

        val marginThresholds = prefs.diagnosticThresholds
        val marginMaintenance = if (metrics.hasMarginOrShortPosition) {
            MarginMaintenanceUiModel(
                maintenanceRatioPercent = metrics.maintenanceRatioPercent,
                riskLevel = LiabilityMath.classifyMarginRiskLevel(
                    hasPosition = true,
                    maintenanceRatioPercent = metrics.maintenanceRatioPercent,
                    missingQuoteSymbols = metrics.missingQuoteSymbols,
                    warningRatioPercent = marginThresholds.marginMaintenanceWarningPercent,
                    callRatioPercent = marginThresholds.marginMaintenanceCallPercent,
                ),
                warningRatioPercent = marginThresholds.marginMaintenanceWarningPercent,
                callRatioPercent = marginThresholds.marginMaintenanceCallPercent,
                marginCollateralMarketValue = metrics.marginCollateralMarketValue,
                marginLoanOutstanding = metrics.marginLoanOutstanding,
                shortCollateralReceivable = metrics.shortCollateralReceivable,
                shortMarketValueForMaintenance = metrics.shortMarketValueForMaintenance,
                missingQuoteSymbols = metrics.missingQuoteSymbols,
            )
        } else {
            null
        }

        val marginInterestPaid = ledger.transactions
            .filter { it.tradeType == TradeType.SELL_MARGIN && !it.date.isAfter(today) }
            .fold(BigDecimal.ZERO) { acc, tx -> acc.add(tx.interest) }
        val rawWithdrawableProfit = metrics.tradeRealizedPnl
            .add(metrics.receivedCashDividend)
            .subtract(metrics.loanInterestPaid.subtract(marginInterestPaid))
            .subtract(metrics.withdrawnProfit)

        val fundsTab = FundsTabState(
            totalDeposited = totalDeposited,
            totalWithdrawn = totalWithdrawn,
            cashBalance = metrics.cashBalance,
            investedCapital = metrics.investedCapital,
            withdrawableProfit = metrics.withdrawableProfit,
            rawWithdrawableProfit = rawWithdrawableProfit,
            pledgeLoanOutstanding = metrics.pledgeLoanOutstanding,
            marginLoanOutstanding = metrics.marginLoanOutstanding,
            marginMaintenance = marginMaintenance,
            items = filteredCashFlows,
        )

        val activeLoanIds = pledgeBundle.loans
            .asSequence()
            .filter { it.status == PledgeLoanStatus.ACTIVE }
            .map { it.id }
            .toSet()
        val splitsBySymbolUpper = market.splits.groupBy { it.stockSymbol.trim().uppercase() }
        val pledgedSharesBySymbol = pledgeBundle.collaterals
            .asSequence()
            .filter { col ->
                col.loanId in activeLoanIds &&
                    col.source == PledgeCollateralSource.ACCOUNT_INVENTORY &&
                    (col.sourceAccountId == null || col.sourceAccountId == account.id) &&
                    !col.pledgedDate.isAfter(today) &&
                    (col.releasedDate == null || col.releasedDate.isAfter(today))
            }
            .groupBy { it.stockSymbol.trim().uppercase() }
            .mapValues { (sym, cols) ->
                val symSplits = splitsBySymbolUpper[sym].orEmpty()
                cols.fold(BigDecimal.ZERO) { acc, col ->
                    acc.add(
                        CalculatePledgeStatusUseCase.adjustSharesForSplits(
                            baseShares = col.shares,
                            startDate = col.pledgedDate,
                            asOfDate = today,
                            splits = symSplits,
                        ),
                    )
                }
            }

        // 分頁 B：庫存損益（M3 股利比例分配；M5a 多空批次共同拆分）
        val paidDividends = market.dividends.filter { !it.payDate.isAfter(today) }
        val txById = ledger.transactions.associateBy { it.id }
        val (openLongLots, openShortLots) = ApplyStockSplitUseCase.partitionLongShort(
            openLots = ledger.openLots,
            txById = txById,
        )
        val divAllocation = allocateDividendUseCase(
            dividends = paidDividends,
            longOpenLots = openLongLots,
            allSplits = market.splits,
            transactions = ledger.transactions,
        )

        val adjustedSummaries = applyStockSplitUseCase.adjustHoldings(
            lots = openLongLots,
            allSplits = market.splits,
            transactions = ledger.transactions,
            asOfDate = today,
            receivedDividendsBySymbol = divAllocation.inventoryPortionBySymbol,
            adjustCostWithDividendInventory = prefs.adjustCostWithDividendInventory,
        )
        val adjustedShortSummaries = applyStockSplitUseCase.adjustHoldings(
            lots = openShortLots,
            allSplits = market.splits,
            transactions = ledger.transactions,
            asOfDate = today,
            adjustCostWithDividendInventory = false,
        )

        val effectiveUnrealizedDiscount = if (prefs.includeFeeDiscountInUnrealized) {
            account.feeDiscount
        } else {
            BigDecimal.ONE
        }

        val rawHoldings = adjustedSummaries.map { summary ->
            val quote = quoteMap[summary.stockSymbol]
            val currentPrice = quote?.lastPrice ?: summary.averageUnitCost.max(BigDecimal.ZERO)
            val dailyChangeAmount = quote?.changeAmount ?: BigDecimal.ZERO
            val dailyChangePercent = quote?.changePercent ?: BigDecimal.ZERO
            val dividendYieldPercent = quote?.dividendYieldPercent ?: BigDecimal.ZERO
            val marketValue = summary.totalShares.multiply(currentPrice).setScale(0, RoundingMode.HALF_UP)

            val estClose = if (summary.totalShares > BigDecimal.ZERO && currentPrice > BigDecimal.ZERO) {
                calculateTradeCostUseCase(
                    shares = summary.totalShares,
                    price = currentPrice,
                    tradeType = TradeType.SELL_CASH,
                    feeDiscount = effectiveUnrealizedDiscount,
                    minFeeRegular = account.minFeeRegular,
                    minFeeOddLot = account.minFeeOddLot,
                    feeRoundingMode = prefs.feeRoundingMode,
                    stockSymbol = summary.stockSymbol,
                    tradeDate = today,
                )
            } else {
                null
            }
            val netCloseValue = estClose?.netAmount ?: marketValue
            val unrealizedPnl = netCloseValue.subtract(summary.totalCostBasis)
            val returnRate = if (summary.totalCostBasis > BigDecimal.ZERO) {
                unrealizedPnl.multiply(FinancialConstants.HUNDRED)
                    .divide(summary.totalCostBasis, 2, RoundingMode.HALF_UP)
            } else {
                BigDecimal.ZERO
            }
            val todayPnl = todayPnlBySymbol[CalculateTodayPnlUseCase.normalize(summary.stockSymbol)]?.heldLong
                ?: BigDecimal.ZERO

            InventoryHoldingUiModel(
                stockSymbol = summary.stockSymbol,
                stockName = nameBySymbol[summary.stockSymbol].orEmpty(),
                currentPrice = currentPrice,
                dailyChangeAmount = dailyChangeAmount,
                dailyChangePercent = dailyChangePercent,
                dividendYieldPercent = dividendYieldPercent,
                shares = summary.totalShares,
                averageCost = summary.averageUnitCost,
                totalCost = summary.totalCostBasis,
                marketValue = marketValue,
                todayPnl = todayPnl,
                unrealizedPnl = unrealizedPnl,
                returnRatePercent = returnRate,
                customSortOrder = summary.manualSortOrder(),
                lots = summary.lots,
                isShortPosition = false,
                pledgedShares = pledgedSharesBySymbol[summary.stockSymbol.trim().uppercase()] ?: BigDecimal.ZERO,
            )
        }

        val rawShortHoldings = adjustedShortSummaries.map { summary ->
            val quote = quoteMap[summary.stockSymbol]
            val currentPrice = quote?.lastPrice ?: summary.averageUnitCost.max(BigDecimal.ZERO)
            val dailyChangeAmount = quote?.changeAmount ?: BigDecimal.ZERO
            val dailyChangePercent = quote?.changePercent ?: BigDecimal.ZERO
            val dividendYieldPercent = quote?.dividendYieldPercent ?: BigDecimal.ZERO
            val marketValue = summary.totalShares.multiply(currentPrice).setScale(0, RoundingMode.HALF_UP)

            val estCover = if (summary.totalShares > BigDecimal.ZERO && currentPrice > BigDecimal.ZERO) {
                calculateTradeCostUseCase(
                    shares = summary.totalShares,
                    price = currentPrice,
                    tradeType = TradeType.BUY_SHORT,
                    feeDiscount = effectiveUnrealizedDiscount,
                    minFeeRegular = account.minFeeRegular,
                    minFeeOddLot = account.minFeeOddLot,
                    feeRoundingMode = prefs.feeRoundingMode,
                    stockSymbol = summary.stockSymbol,
                    tradeDate = today,
                )
            } else {
                null
            }
            val coverOutlay = estCover?.netAmount ?: marketValue
            val unrealizedPnl = summary.totalCostBasis.subtract(coverOutlay)
            val returnRate = if (summary.totalCostBasis > BigDecimal.ZERO) {
                unrealizedPnl.multiply(FinancialConstants.HUNDRED)
                    .divide(summary.totalCostBasis, 2, RoundingMode.HALF_UP)
            } else {
                BigDecimal.ZERO
            }
            val todayPnl = todayPnlBySymbol[CalculateTodayPnlUseCase.normalize(summary.stockSymbol)]?.heldShort
                ?: BigDecimal.ZERO

            InventoryHoldingUiModel(
                stockSymbol = summary.stockSymbol,
                stockName = nameBySymbol[summary.stockSymbol].orEmpty(),
                currentPrice = currentPrice,
                dailyChangeAmount = dailyChangeAmount,
                dailyChangePercent = dailyChangePercent,
                dividendYieldPercent = dividendYieldPercent,
                shares = summary.totalShares,
                averageCost = summary.averageUnitCost,
                totalCost = summary.totalCostBasis,
                marketValue = marketValue,
                todayPnl = todayPnl,
                unrealizedPnl = unrealizedPnl,
                returnRatePercent = returnRate,
                customSortOrder = summary.manualSortOrder(),
                lots = summary.lots,
                isShortPosition = true,
            )
        }

        val filteredHoldings = rawHoldings
            .filter { holding ->
                (ctrl.selectedStockSymbols.isEmpty() || holding.stockSymbol in ctrl.selectedStockSymbols) &&
                    (ctrl.dateRangeFilter == DateRangeFilter.ALL ||
                        holding.lots.any { ctrl.dateRangeFilter.matches(it.lot.buyDate, today) })
            }
            .sortHoldings(ctrl.holdingSortField, ctrl.holdingSortDirection)

        val filteredShortHoldings = rawShortHoldings
            .filter { holding ->
                (ctrl.selectedStockSymbols.isEmpty() || holding.stockSymbol in ctrl.selectedStockSymbols) &&
                    (ctrl.dateRangeFilter == DateRangeFilter.ALL ||
                        holding.lots.any { ctrl.dateRangeFilter.matches(it.lot.buyDate, today) })
            }
            .sortHoldings(ctrl.holdingSortField, ctrl.holdingSortDirection)

        val invMarketTotal = filteredHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.marketValue) }
            .subtract(filteredShortHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.marketValue) })
        val invCostTotal = filteredHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.totalCost) }
            .subtract(filteredShortHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.totalCost) })
        val invUnrealizedTotal = filteredHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.unrealizedPnl) }
            .add(filteredShortHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.unrealizedPnl) })
        // 當日已平倉的標的不會出現在持股清單，但仍屬今日損益；與持股相同，以開倉日套用日期篩選
        val marketDate = CalculateTodayPnlUseCase.marketDate(market.quotes, today)
        val closedTodaySymbols = ledger.matches
            .filter { match ->
                !match.closeDate.isBefore(marketDate) &&
                    (ctrl.selectedStockSymbols.isEmpty() || match.stockSymbol in ctrl.selectedStockSymbols) &&
                    ctrl.dateRangeFilter.matches(match.openDate, today)
            }
            .map { it.stockSymbol }
        val visibleSymbols = (filteredHoldings + filteredShortHoldings).map { it.stockSymbol } + closedTodaySymbols
        val visibleTodayPnl = visibleSymbols
            .map(CalculateTodayPnlUseCase::normalize)
            .distinct()
            .mapNotNull { todayPnlBySymbol[it] }
        val invTodayPnl = filteredHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.todayPnl) }
            .add(filteredShortHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.todayPnl) })
            .add(visibleTodayPnl.fold(BigDecimal.ZERO) { acc, item -> acc.add(item.closed) })
        val invTodayPnlBase = visibleTodayPnl.fold(BigDecimal.ZERO) { acc, item -> acc.add(item.base) }
        val invTodayPercent = if (invTodayPnlBase > BigDecimal.ZERO) {
            invTodayPnl.multiply(FinancialConstants.HUNDRED)
                .divide(invTodayPnlBase, 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }
        val invCumReturn = if (invCostTotal > BigDecimal.ZERO) {
            invUnrealizedTotal.multiply(FinancialConstants.HUNDRED)
                .divide(invCostTotal, 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }

        val accountPendingDcaItems = recurringScheduleCalculator.buildPendingDcaItems(
            schedules = recurringBundle.first.filter { it.targetId == account.id },
            occurrences = recurringBundle.second,
            accountsById = mapOf(account.id to account),
            quotesBySymbol = quotesByNormalizedSymbol,
            feeRoundingMode = market.prefs.feeRoundingMode,
            today = today,
        )
        val autoOpenPendingDca = recurringBundle.third?.let { (schedId, dueDate) ->
            accountPendingDcaItems.firstOrNull { it.scheduleId == schedId && it.dueDate == dueDate }
        }

        val inventoryTab = InventoryTabState(
            pinSummaryBar = prefs.pinInventorySummaryBar,
            todayPnl = invTodayPnl,
            todayPnlPercent = invTodayPercent,
            cumulativeUnrealizedPnl = invUnrealizedTotal,
            cumulativeReturnRatePercent = invCumReturn,
            totalMarketValue = invMarketTotal,
            totalCost = invCostTotal,
            holdings = filteredHoldings,
            shortHoldings = filteredShortHoldings,
            isRefreshingQuotes = market.quoteRefresh.isRefreshing,
            isUserRefreshing = isUserRefreshing,
            lastQuoteUpdatedMillis = market.quoteRefresh.lastUpdatedEpochMillis
                ?: market.quotes.maxOfOrNull { it.updatedAtEpochMillis }?.takeIf { it > 0L },
            isIntradayQuote = market.quoteRefresh.isIntradaySource,
            quoteDate = market.quoteRefresh.quoteDate,
            pendingDcaItems = accountPendingDcaItems,
        )

        // 分頁 C：實現損益（M3 股利依發放日篩選並避免與庫存重複扣減）
        val filteredPaidDividends = paidDividends.filter { div ->
            ctrl.dateRangeFilter.matches(div.payDate, today) &&
                (ctrl.selectedStockSymbols.isEmpty() || div.stockSymbol in ctrl.selectedStockSymbols)
        }
        val realizedDivAllocation = allocateDividendUseCase(
            dividends = filteredPaidDividends,
            longOpenLots = openLongLots,
            allSplits = market.splits,
            transactions = ledger.transactions,
        )
        val filteredDivTotalBySymbol = filteredPaidDividends
            .groupBy { it.stockSymbol }
            .mapValues { (_, items) -> items.fold(BigDecimal.ZERO) { acc, d -> acc.add(d.netCash) } }
        val realizedDivAddBySymbol = when {
            !prefs.adjustCostWithDividendRealized -> emptyMap()
            prefs.adjustCostWithDividendInventory -> realizedDivAllocation.soldPortionBySymbol
            else -> filteredDivTotalBySymbol
        }

        val filteredMatches = ledger.matches.filter { match ->
            ctrl.dateRangeFilter.matches(match.closeDate, today) &&
                (ctrl.selectedStockSymbols.isEmpty() || match.stockSymbol in ctrl.selectedStockSymbols)
        }
        val closeTxTypeById = ledger.transactions.associate { it.id to it.tradeType }
        val matchesBySymbol = filteredMatches.groupBy { it.stockSymbol }
        val dividendOnlySymbols = realizedDivAddBySymbol.filterValues { it.signum() != 0 }.keys
        val realizedGroups = (matchesBySymbol.keys + dividendOnlySymbols)
            .map { symbol ->
                val symbolMatches = matchesBySymbol[symbol].orEmpty()
                val totalShares = symbolMatches.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.matchedShares) }
                val totalCost = symbolMatches.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.allocatedCostBasis) }
                val totalProceeds = symbolMatches.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.allocatedNetProceeds) }
                val totalFee = symbolMatches.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.allocatedFee) }
                val totalTax = symbolMatches.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.allocatedTax) }
                val rawPnl = symbolMatches.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.realizedPnl) }
                val divAdd = realizedDivAddBySymbol[symbol] ?: BigDecimal.ZERO
                val totalPnl = rawPnl.add(divAdd)
                var weightedBuySum = BigDecimal.ZERO
                var weightedSellSum = BigDecimal.ZERO
                for (m in symbolMatches) {
                    // 融券回補方向與多單相反：平倉價是買進價，原部位成本基礎是賣出淨額
                    val isShortCover = closeTxTypeById[m.closeTxId]?.isBuySide == true
                    if (isShortCover) {
                        weightedBuySum = weightedBuySum.add(m.closePrice.multiply(m.matchedShares))
                        weightedSellSum = weightedSellSum.add(m.allocatedCostBasis)
                    } else {
                        weightedBuySum = weightedBuySum.add(m.allocatedCostBasis)
                        weightedSellSum = weightedSellSum.add(m.closePrice.multiply(m.matchedShares))
                    }
                }
                val avgBuy = if (totalShares > BigDecimal.ZERO) {
                    weightedBuySum.divide(totalShares, 2, RoundingMode.HALF_UP)
                } else {
                    BigDecimal.ZERO
                }
                val avgSell = if (totalShares > BigDecimal.ZERO) {
                    weightedSellSum.divide(totalShares, 2, RoundingMode.HALF_UP)
                } else {
                    BigDecimal.ZERO
                }
                val returnRate = if (totalCost > BigDecimal.ZERO) {
                    totalPnl.multiply(FinancialConstants.HUNDRED)
                        .divide(totalCost, 2, RoundingMode.HALF_UP)
                } else {
                    BigDecimal.ZERO
                }
                val latestDate = symbolMatches.maxOfOrNull { it.closeDate }
                    ?: filteredPaidDividends.filter { it.stockSymbol == symbol }.maxOfOrNull { it.payDate }
                    ?: today

                RealizedStockGroupUiModel(
                    stockSymbol = symbol,
                    stockName = symbolMatches.firstOrNull()?.stockName ?: nameBySymbol[symbol].orEmpty(),
                    totalMatchedShares = totalShares,
                    avgBuyCost = avgBuy,
                    avgSellPrice = avgSell,
                    totalFee = totalFee,
                    totalTax = totalTax,
                    totalMatchedCost = totalCost,
                    totalNetProceeds = totalProceeds,
                    totalRealizedPnl = totalPnl,
                    returnRatePercent = returnRate,
                    latestCloseDate = latestDate,
                    matches = symbolMatches.sortedByDescending { it.closeDate },
                )
            }
            .let { groups ->
                when (ctrl.realizedSort) {
                    RealizedSortOption.PNL_DESC -> groups.sortedByDescending { it.totalRealizedPnl }
                    RealizedSortOption.PNL_ASC -> groups.sortedBy { it.totalRealizedPnl }
                    RealizedSortOption.RETURN_DESC -> groups.sortedByDescending { it.returnRatePercent }
                    RealizedSortOption.COST_DESC -> groups.sortedByDescending { it.totalMatchedCost }
                    RealizedSortOption.LATEST_DESC -> groups.sortedByDescending { it.latestCloseDate }
                }
            }

        val realizedTotalCost = realizedGroups.fold(BigDecimal.ZERO) { acc, g -> acc.add(g.totalMatchedCost) }
        val realizedTotalPnl = realizedGroups.fold(BigDecimal.ZERO) { acc, g -> acc.add(g.totalRealizedPnl) }
        // 沒賣出的股票只有股利、沒有平倉成本，算進分子會讓報酬率失真
        val realizedTotalReturn = if (realizedTotalCost > BigDecimal.ZERO) {
            realizedGroups.filter { it.totalMatchedCost.signum() > 0 }
                .sumOf { it.totalRealizedPnl }
                .multiply(FinancialConstants.HUNDRED)
                .divide(realizedTotalCost, 2, RoundingMode.HALF_UP)
        } else {
            null
        }

        val transactionsBySymbol = ledger.transactions.groupBy { it.stockSymbol }
        val openLotsBySymbol = ledger.openLots.groupBy { it.stockSymbol }
        val splitsBySymbol = market.splits.groupBy { it.stockSymbol }
        val lotOriginTypeById = ledger.openLots.associate { lot ->
            lot.id to (txById[lot.buyTxId]?.tradeType ?: TradeType.BUY_CASH)
        }

        val sellableHoldings = (rawHoldings + rawShortHoldings)
            .groupBy { it.stockSymbol }
            .values
            .map { symbolHoldings ->
                val first = symbolHoldings.first()
                SellableHoldingOption(
                    stockSymbol = first.stockSymbol,
                    stockName = first.stockName,
                    totalAvailableShares = symbolHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.shares) },
                    latestPrice = first.currentPrice,
                    latestTradeDate = transactionsBySymbol[first.stockSymbol]?.maxOf { it.date } ?: today,
                    lots = symbolHoldings.flatMap { it.lots },
                    rawLots = openLotsBySymbol[first.stockSymbol].orEmpty(),
                    transactions = transactionsBySymbol[first.stockSymbol].orEmpty(),
                    splits = splitsBySymbol[first.stockSymbol].orEmpty(),
                    lotOriginTypeById = openLotsBySymbol[first.stockSymbol]
                        .orEmpty()
                        .associate { lot -> lot.id to lotOriginTypeById.getValue(lot.id) },
                    pledgedShares = pledgedSharesBySymbol[first.stockSymbol.trim().uppercase()] ?: BigDecimal.ZERO,
                )
            }
            .sortedByDescending { it.latestTradeDate }

        val realizedTab = RealizedTabState(
            totalHoldingCost = realizedTotalCost,
            totalRealizedPnl = realizedTotalPnl,
            totalReturnRatePercent = realizedTotalReturn,
            groups = realizedGroups,
            sellableHoldings = sellableHoldings,
        )

        // 分頁 D：股利發放
        val filteredDividends = market.dividends
            .filter { div ->
                ctrl.dateRangeFilter.matches(div.payDate, today) &&
                    (ctrl.selectedStockSymbols.isEmpty() || div.stockSymbol in ctrl.selectedStockSymbols)
            }
            .map { div ->
                val calc = calculateDividendNhiUseCase(
                    heldShares = div.heldShares,
                    cashPerShare = div.cashPerShare,
                    stockPerShare = div.stockPerShare,
                    remittanceFee = div.remittanceFee,
                    overrideNhiFee = div.nhiFee,
                )
                DividendItemUiModel(dividend = div, stockSharesReceived = calc.stockSharesReceived)
            }
            .let { list ->
                when (ctrl.dividendSort) {
                    DividendSortOption.PAY_DATE_DESC ->
                        list.sortedWith(compareByDescending<DividendItemUiModel> { it.dividend.payDate }
                            .thenByDescending { it.dividend.id })
                    DividendSortOption.PAY_DATE_ASC ->
                        list.sortedWith(compareBy<DividendItemUiModel> { it.dividend.payDate }
                            .thenBy { it.dividend.id })
                    DividendSortOption.NET_CASH_DESC ->
                        list.sortedByDescending { it.dividend.netCash }
                    DividendSortOption.STOCK_SYMBOL_ASC ->
                        list.sortedBy { it.dividend.stockSymbol }
                }
            }

        val dividendTab = DividendTabState(
            totalNetCash = filteredDividends.fold(BigDecimal.ZERO) { acc, d -> acc.add(d.dividend.netCash) },
            totalStockShares = filteredDividends.fold(BigDecimal.ZERO) { acc, d -> acc.add(d.stockSharesReceived) },
            items = filteredDividends,
        )

        val holdingBySymbol = rawHoldings.associateBy { it.stockSymbol.uppercase() }
        val stockDirectory = baseDirectory.map { item ->
            val holding = holdingBySymbol[item.symbol]
            if (holding == null) {
                item
            } else {
                item.copy(
                    heldShares = holding.shares,
                    averageCost = holding.averageCost,
                )
            }
        }

        val collateralsByLoanId = pledgeBundle.collaterals.groupBy { it.loanId }
        val eventsByLoanId = pledgeBundle.events.groupBy { it.loanId }
        val upperQuoteMap = market.quotes.associateBy { it.symbol.trim().uppercase() }
        val pledgeLoanUiModels = pledgeBundle.loans
            .sortedWith(
                compareBy<PledgeLoan> { it.status != PledgeLoanStatus.ACTIVE }
                    .thenByDescending { it.startDate }
                    .thenByDescending { it.id },
            )
            .map { loan ->
                val loanCols = collateralsByLoanId[loan.id].orEmpty()
                val loanEvents = eventsByLoanId[loan.id].orEmpty()
                    .sortedWith(compareByDescending<PledgeLoanEvent> { it.date }.thenByDescending { it.id })
                val summary = calculatePledgeStatusUseCase(
                    loan = loan,
                    collaterals = loanCols,
                    events = loanEvents,
                    quotesBySymbol = upperQuoteMap,
                    allSplits = market.splits,
                    asOfDate = today,
                )
                PledgeLoanUiModel(summary = summary, events = loanEvents)
            }
        val activeSummaries = pledgeLoanUiModels
            .asSequence()
            .map { it.summary }
            .filter { it.loan.status == PledgeLoanStatus.ACTIVE }
            .toList()
        val pledgeTotalOutstanding = activeSummaries.fold(BigDecimal.ZERO) { acc, s ->
            acc.add(s.outstandingPrincipal)
        }
        val pledgeTotalCollateralMv = activeSummaries.fold(BigDecimal.ZERO) { acc, s ->
            acc.add(s.collateralMarketValue)
        }
        val pledgeOverallRatio = when {
            pledgeTotalOutstanding.signum() <= 0 -> null
            pledgeTotalCollateralMv.signum() > 0 -> pledgeTotalCollateralMv
                .multiply(FinancialConstants.HUNDRED)
                .divide(pledgeTotalOutstanding, 2, RoundingMode.HALF_UP)
            activeSummaries.all { it.missingQuoteSymbols.isEmpty() } ->
                BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            else -> null
        }
        val pledgeWorstRisk = activeSummaries.fold(PledgeRiskLevel.SAFE) { acc, s ->
            when {
                acc == PledgeRiskLevel.CALL || s.riskLevel == PledgeRiskLevel.CALL -> PledgeRiskLevel.CALL
                acc == PledgeRiskLevel.WARNING || s.riskLevel == PledgeRiskLevel.WARNING -> PledgeRiskLevel.WARNING
                else -> PledgeRiskLevel.SAFE
            }
        }
        val pledgeCumulativeCosts = pledgeLoanUiModels.fold(BigDecimal.ZERO) { acc, item ->
            acc.add(item.summary.cumulativeInterestAndFees)
        }
        val pledgeTab = PledgeTabState(
            totalOutstandingPrincipal = pledgeTotalOutstanding,
            totalCollateralMarketValue = pledgeTotalCollateralMv,
            overallMaintenanceRatioPercent = pledgeOverallRatio,
            overallRiskLevel = pledgeWorstRisk,
            cumulativeInterestAndFees = pledgeCumulativeCosts,
            investedCapital = metrics.investedCapital,
            marginLoanOutstanding = metrics.marginLoanOutstanding,
            loans = pledgeLoanUiModels,
        )

        val spotCashLots = openLongLots.filter { lot ->
            txById[lot.buyTxId]?.tradeType in TradeType.SPOT_CASH_ORIGIN_TYPES
        }
        val spotCashSummaries = applyStockSplitUseCase.adjustHoldings(
            lots = spotCashLots,
            allSplits = market.splits,
            transactions = ledger.transactions,
            asOfDate = today,
            adjustCostWithDividendInventory = false,
        )
        val pledgeableHoldings = spotCashSummaries
            .map { summary ->
                val pledged = pledgedSharesBySymbol[summary.stockSymbol] ?: BigDecimal.ZERO
                val available = summary.totalShares.subtract(pledged).max(BigDecimal.ZERO)
                PledgeableHoldingOption(
                    stockSymbol = summary.stockSymbol,
                    stockName = nameBySymbol[summary.stockSymbol].orEmpty(),
                    spotShares = summary.totalShares,
                    pledgedShares = pledged,
                    pledgeableShares = available,
                )
            }
            .sortedBy { it.stockSymbol }

        return AccountDetailUiState(
            isLoading = false,
            account = account,
            selectedTab = ctrl.selectedTab,
            dateRangeFilter = ctrl.dateRangeFilter,
            selectedStockSymbols = ctrl.selectedStockSymbols,
            availableStocks = availableStocks,
            recentTenStocks = recentTenStocks,
            stockDirectory = stockDirectory,
            isPrivacyMode = prefs.privacyMaskEnabled,
            manualLotSelectionEnabled = prefs.manualLotSelectionEnabled,
            feeRoundingMode = prefs.feeRoundingMode,
            cashFlowSort = ctrl.cashFlowSort,
            holdingSortField = ctrl.holdingSortField,
            holdingSortDirection = ctrl.holdingSortDirection,
            realizedSort = ctrl.realizedSort,
            dividendSort = ctrl.dividendSort,
            fundsTab = fundsTab,
            inventoryTab = inventoryTab,
            realizedTab = realizedTab,
            dividendTab = dividendTab,
            pledgeTab = pledgeTab,
            marginMaintenance = marginMaintenance,
            unfilteredLongHoldings = rawHoldings,
            pledgeableHoldings = pledgeableHoldings,
            autoOpenPendingDca = autoOpenPendingDca,
            isRefreshingQuotes = market.quoteRefresh.isRefreshing,
            errorMessage = err,
        )
    }

    fun selectTab(tab: AccountDetailTab) {
        controlState.value = controlState.value.copy(selectedTab = tab)
    }

    fun selectDateRange(filter: DateRangeFilter) {
        controlState.value = controlState.value.copy(dateRangeFilter = filter)
    }

    fun updateSelectedStocks(symbols: Set<String>) {
        controlState.value = controlState.value.copy(selectedStockSymbols = symbols)
    }

    fun updateCashFlowSort(option: CashFlowSortOption) {
        controlState.value = controlState.value.copy(cashFlowSort = option)
    }

    fun updateHoldingSort(field: HoldingSortField, direction: SortDirection) {
        controlState.value = controlState.value.copy(
            holdingSortField = field,
            holdingSortDirection = direction,
        )
    }

    fun updateRealizedSort(option: RealizedSortOption) {
        controlState.value = controlState.value.copy(realizedSort = option)
    }

    fun updateDividendSort(option: DividendSortOption) {
        controlState.value = controlState.value.copy(dividendSort = option)
    }

    fun togglePrivacyMode() {
        launchCatching { userPreferencesRepository.togglePrivacyMask() }
    }

    fun persistManualHoldingOrder(orderedSymbols: List<String>) {
        controlState.value = controlState.value.copy(
            holdingSortField = HoldingSortField.MANUAL,
            holdingSortDirection = SortDirection.ASC,
        )
        launchCatching {
            val orderMap = orderedSymbols.mapIndexed { index, symbol -> symbol to index }.toMap()
            inventoryLotRepository.updateSymbolSortOrders(accountId, orderMap)
        }
    }

    fun previewCashFlow(mode: CashFlowInputMode, amount: BigDecimal): CashFlowPreview {
        val funds = uiState.value.fundsTab
        return recordCashFlowUseCase.previewImpact(
            mode = mode,
            amount = amount,
            currentInvestedCapital = funds.investedCapital,
            currentWithdrawableProfit = funds.withdrawableProfit,
            currentCashBalance = funds.cashBalance,
            unclampedWithdrawableProfit = funds.rawWithdrawableProfit,
        )
    }

    fun recordCashFlow(
        mode: CashFlowInputMode,
        amount: BigDecimal,
        date: LocalDate,
        note: String,
        onSuccess: () -> Unit = {},
    ) {
        launchCatching("資金紀錄寫入失敗") {
            recordCashFlowUseCase(
                accountId = accountId,
                mode = mode,
                amount = amount,
                date = date,
                note = note,
                currentWithdrawableProfit = uiState.value.fundsTab.withdrawableProfit,
            )
            onSuccess()
        }
    }

    fun deleteCashFlow(id: Long) {
        launchCatching("刪除資金紀錄失敗") {
            cashFlowRepository.getEarliestDateInGroupOf(id)?.let { snapshotInvalidator.markDirty(it) }
            cashFlowRepository.deleteGroupOf(id)
        }
    }

    fun openTradeDetail(transactionId: Long) {
        launchCatching("載入交易內容失敗") {
            val transaction = transactionRepository.getByIds(listOf(transactionId)).firstOrNull() ?: return@launchCatching
            _tradeDetail.value = TradeDetailUiModel(
                transaction = transaction,
                deleteBlocker = deleteTradeUseCase.findBlocker(transactionId),
            )
        }
    }

    fun closeTradeDetail() {
        _tradeDetail.value = null
    }

    fun openEditTrade(transaction: Transaction) {
        _editingTrade.value = transaction
    }

    fun closeEditTrade() {
        _editingTrade.value = null
    }

    fun deleteTrade(transactionId: Long) {
        closeTradeDetail()
        launchCatching("刪除交易失敗") { deleteTradeUseCase(transactionId) }
    }

    fun editTrade(
        request: EditTradeRequest,
        onSuccess: () -> Unit = {},
        onComplete: () -> Unit = {},
    ) {
        launchCatching("修改交易失敗") {
            try {
                val preview = replayPositionTradesUseCase.previewEditTrade(request)
                if (preview.affectedClosings.isEmpty() &&
                    preview.baselineDiscrepancies.isEmpty() &&
                    !preview.resetManualAllocationOnTarget
                ) {
                    replayPositionTradesUseCase.commitEditTrade(request)
                    onSuccess()
                } else {
                    pendingReplayCommitAction = {
                        replayPositionTradesUseCase.commitEditTrade(request)
                        onSuccess()
                    }
                    _pendingTradeReplay.value = PendingTradeReplayUiModel(preview = preview)
                }
            } finally {
                onComplete()
            }
        }
    }

    fun previewTradeCost(
        stockSymbol: String,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        tradeDate: LocalDate = LocalDate.now(),
    ): TradeCostBreakdown? {
        val account = uiState.value.account ?: return null
        if (shares <= BigDecimal.ZERO || price <= BigDecimal.ZERO) return null
        return calculateTradeCostUseCase(
            account = account,
            stockSymbol = stockSymbol,
            tradeType = tradeType,
            shares = shares,
            price = price,
            feeRoundingMode = uiState.value.feeRoundingMode,
            tradeDate = tradeDate,
        )
    }

    /** 以實際下單的規則試算平倉結果；可沖銷的股數不足時回傳 null */
    fun previewCloseTrade(
        holding: SellableHoldingOption,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        selectedLotAllocations: List<LotAllocation>?,
    ): Transaction? {
        val account = uiState.value.account ?: return null
        return executeTradeUseCase.previewClose(
            account = account,
            request = ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = holding.stockSymbol,
                stockName = holding.stockName,
                tradeType = tradeType,
                shares = shares,
                price = price,
                date = date,
                selectedLotAllocations = selectedLotAllocations,
            ),
            openLots = holding.rawLots,
            transactions = holding.transactions,
            splits = holding.splits,
            feeRoundingMode = uiState.value.feeRoundingMode,
        )
    }

    fun confirmPendingTradeReplay() {
        val current = _pendingTradeReplay.value ?: return
        val action = pendingReplayCommitAction ?: return
        if (current.isSubmitting) return
        _pendingTradeReplay.value = current.copy(isSubmitting = true)
        launchCatching("重算並儲存交易失敗") {
            try {
                action()
                _pendingTradeReplay.value = null
                pendingReplayCommitAction = null
            } finally {
                _pendingTradeReplay.value = _pendingTradeReplay.value?.copy(isSubmitting = false)
            }
        }
    }

    fun dismissPendingTradeReplay() {
        _pendingTradeReplay.value = null
        pendingReplayCommitAction = null
    }

    fun executeTrade(
        stockSymbol: String,
        stockName: String,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        note: String = "",
        selectedLotAllocations: List<LotAllocation>? = null,
        onSuccess: () -> Unit = {},
        onComplete: () -> Unit = {},
    ) {
        val request = ExecuteTradeRequest(
            accountId = accountId,
            stockSymbol = stockSymbol.trim().uppercase(),
            stockName = stockName.trim().ifBlank { stockSymbol.trim().uppercase() },
            tradeType = tradeType,
            shares = shares,
            price = price,
            date = date,
            note = note.trim(),
            selectedLotAllocations = selectedLotAllocations,
        )
        launchCatching("交易執行失敗") {
            try {
                if (replayPositionTradesUseCase.needsReplayForNewTrade(request)) {
                    val preview = replayPositionTradesUseCase.previewBackdatedTrade(request)
                    if (preview.affectedClosings.isEmpty() && preview.baselineDiscrepancies.isEmpty()) {
                        replayPositionTradesUseCase.commitBackdatedTrade(request)
                        ensureStockQuoteCachedUseCase(
                            stockSymbol = stockSymbol,
                            stockName = stockName,
                            price = price,
                        )
                        onSuccess()
                    } else {
                        pendingReplayCommitAction = {
                            replayPositionTradesUseCase.commitBackdatedTrade(request)
                            ensureStockQuoteCachedUseCase(
                                stockSymbol = stockSymbol,
                                stockName = stockName,
                                price = price,
                            )
                            onSuccess()
                        }
                        _pendingTradeReplay.value = PendingTradeReplayUiModel(preview = preview)
                    }
                    return@launchCatching
                }
                executeTradeUseCase(request)
                // 若尚無該股報價快取，寫入成交價作為預設即時價基準，並保留上市／上櫃市場別
                ensureStockQuoteCachedUseCase(
                    stockSymbol = stockSymbol,
                    stockName = stockName,
                    price = price,
                )
                onSuccess()
            } finally {
                onComplete()
            }
        }
    }

    fun executeTradeConfirmingPendingDca(
        scheduleId: Long,
        dueDate: LocalDate,
        stockSymbol: String,
        stockName: String,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        note: String = "",
        selectedLotAllocations: List<LotAllocation>? = null,
        onSuccess: () -> Unit = {},
        onComplete: () -> Unit = {},
    ) {
        launchCatching("定期定額記帳失敗") {
            try {
                transactionRunner {
                    val occurrence = recurringScheduleRepository.getOccurrence(scheduleId, dueDate)
                    require(occurrence?.status == RecurringOccurrenceStatus.PENDING) { "這一期已經記帳或略過，不會重複買進" }
                    val result = executeTradeUseCase(
                        ExecuteTradeRequest(
                            accountId = accountId,
                            stockSymbol = stockSymbol.trim().uppercase(),
                            stockName = stockName.trim().ifBlank { stockSymbol.trim().uppercase() },
                            tradeType = tradeType,
                            shares = shares,
                            price = price,
                            date = date,
                            note = note.trim(),
                            selectedLotAllocations = selectedLotAllocations,
                        ),
                    )
                    ensureStockQuoteCachedUseCase(
                        stockSymbol = stockSymbol,
                        stockName = stockName,
                        price = price,
                    )
                    recurringScheduleRepository.updateOccurrenceStatus(
                        scheduleId = scheduleId,
                        dueDate = dueDate,
                        status = RecurringOccurrenceStatus.DONE,
                        resultRefId = result.transaction.id,
                    )
                }
                onSuccess()
            } finally {
                onComplete()
            }
        }
    }

    fun skipPendingDca(scheduleId: Long, dueDate: LocalDate) {
        launchCatching("略過定期定額失敗") {
            recurringScheduleRepository.skipPendingOccurrence(scheduleId, dueDate)
        }
    }

    fun consumeAutoOpenPendingDca() {
        autoOpenPendingDcaTarget.value = null
    }

    fun updateStockQuotePrice(
        symbol: String,
        name: String,
        newPrice: BigDecimal,
        dailyChange: BigDecimal,
        dividendYieldPercent: BigDecimal,
    ) {
        launchCatching("更新報價失敗") {
            val normalizedSymbol = symbol.trim().uppercase()
            val prevClose = newPrice.subtract(dailyChange)
            val changePercent = if (prevClose > BigDecimal.ZERO) {
                dailyChange.multiply(FinancialConstants.HUNDRED)
                    .divide(prevClose, 2, RoundingMode.HALF_UP)
            } else {
                BigDecimal.ZERO
            }
            // 既有報價若是今天的，手動修正也屬於今天，並保留原寫入時間以免被當成官方收盤價；
            // 否則無從得知價格日期，不沿用舊日期
            val todayQuote = stockQuoteRepository.getQuoteBySymbol(normalizedSymbol)
                ?.takeIf { it.quoteDate == LocalDate.now(WorkScheduler.TAIPEI_ZONE) }
            stockQuoteRepository.upsertQuotes(
                listOf(
                    StockQuote(
                        symbol = normalizedSymbol,
                        name = name,
                        market = resolveMarketCode(normalizedSymbol),
                        lastPrice = newPrice,
                        previousClose = prevClose,
                        changeAmount = dailyChange,
                        changePercent = changePercent,
                        dividendYieldPercent = dividendYieldPercent,
                        updatedAtEpochMillis = todayQuote?.updatedAtEpochMillis ?: System.currentTimeMillis(),
                        quoteDate = todayQuote?.quoteDate,
                    ),
                ),
            )
        }
    }

    private suspend fun resolveMarketCode(symbol: String): String {
        val cachedMarket = stockQuoteRepository.getQuoteBySymbol(symbol)?.market?.takeIf { it.isNotBlank() }
        if (cachedMarket != null) return cachedMarket
        val seedMarket = TwStockCatalog.seeds.firstOrNull {
            it.symbol.equals(symbol, ignoreCase = true)
        }?.market?.takeIf { it.isNotBlank() }
        return seedMarket ?: "TSE"
    }

    fun calculateDividendPreview(
        heldShares: BigDecimal,
        cashPerShare: BigDecimal,
        stockPerShare: BigDecimal,
        remittanceFee: BigDecimal,
        overrideNhiFee: BigDecimal?,
    ): DividendCalculationResult = calculateDividendNhiUseCase(
        heldShares = heldShares,
        cashPerShare = cashPerShare,
        stockPerShare = stockPerShare,
        remittanceFee = remittanceFee,
        overrideNhiFee = overrideNhiFee,
    )

    fun saveDividend(dividend: Dividend, onSuccess: () -> Unit = {}) {
        launchCatching("儲存股利紀錄失敗") {
            recordStockDividendUseCase.save(dividend.copy(accountId = accountId))
            onSuccess()
        }
    }

    fun deleteDividend(id: Long) {
        launchCatching("刪除股利紀錄失敗") {
            recordStockDividendUseCase.delete(id)
        }
    }

    fun savePledgeLoan(
        existingLoanId: Long?,
        lender: String,
        loanType: PledgeLoanType,
        annualRatePercent: BigDecimal,
        warningRatio: BigDecimal,
        callRatio: BigDecimal,
        startDate: LocalDate,
        maturityDate: LocalDate?,
        note: String,
        initialCollateral: PledgeCollateral?,
        initialDrawAmount: BigDecimal?,
        initialDrawAffectsCash: Boolean,
        onSuccess: () -> Unit = {},
        onComplete: () -> Unit = {},
    ) {
        launchCatching("儲存質押借款失敗") {
            try {
                val trimmedLender = lender.trim()
                require(trimmedLender.isNotEmpty()) { "請輸入貸方機構名稱" }
                require(annualRatePercent >= BigDecimal.ZERO) { "年利率不可為負數" }
                require(warningRatio > BigDecimal.ZERO && callRatio > BigDecimal.ZERO && callRatio < warningRatio) {
                    "警戒維持率須大於追繳維持率，且皆須大於 0"
                }
                if (initialDrawAmount != null) {
                    require(initialDrawAmount > BigDecimal.ZERO) { "初始撥款金額須大於 0" }
                }

                val existing = existingLoanId?.let { pledgeRepository.getLoanById(it) }
                val annualRateDecimal = annualRatePercent.divide(FinancialConstants.HUNDRED, 6, RoundingMode.HALF_UP)

                if (existingLoanId == null && initialDrawAmount != null && initialDrawAmount.signum() > 0) {
                    snapshotInvalidator.markDirty(startDate)
                }

                transactionRunner {
                    if (initialCollateral != null && initialCollateral.source == PledgeCollateralSource.ACCOUNT_INVENTORY) {
                        verifyInventoryCollateralCap(
                            symbol = initialCollateral.stockSymbol,
                            requestedShares = initialCollateral.shares,
                            asOfDate = initialCollateral.pledgedDate,
                        )
                    }

                    val loanId = pledgeRepository.upsertLoan(
                        PledgeLoan(
                            id = existing?.id ?: 0L,
                            accountId = accountId,
                            lender = trimmedLender,
                            loanType = loanType,
                            annualRate = annualRateDecimal,
                            warningRatio = warningRatio,
                            callRatio = callRatio,
                            startDate = startDate,
                            maturityDate = maturityDate,
                            status = existing?.status ?: PledgeLoanStatus.ACTIVE,
                            note = note.trim(),
                        ),
                    )
                    if (existingLoanId == null && initialCollateral != null) {
                        val normSymbol = initialCollateral.stockSymbol.trim().uppercase()
                        pledgeRepository.upsertCollateral(
                            initialCollateral.copy(
                                loanId = loanId,
                                stockSymbol = normSymbol,
                                stockName = initialCollateral.stockName.trim().ifBlank { normSymbol },
                                sourceAccountId = if (initialCollateral.source == PledgeCollateralSource.ACCOUNT_INVENTORY) {
                                    accountId
                                } else {
                                    null
                                },
                            ),
                        )
                    }
                    if (existingLoanId == null && initialDrawAmount != null && initialDrawAmount.signum() > 0) {
                        pledgeRepository.insertEvent(
                            PledgeLoanEvent(
                                loanId = loanId,
                                type = PledgeLoanEventType.DRAW,
                                amount = initialDrawAmount,
                                date = startDate,
                                note = trimmedLender,
                                affectsAccountCash = initialDrawAffectsCash,
                            ),
                        )
                    }
                }
                onSuccess()
            } finally {
                onComplete()
            }
        }
    }

    fun deletePledgeLoan(loanId: Long) {
        launchCatching("刪除質押借款失敗") {
            pledgeRepository.getEarliestEventDateByLoan(loanId)?.let { snapshotInvalidator.markDirty(it) }
            transactionRunner {
                pledgeRepository.deleteLoanById(loanId)
            }
        }
    }

    fun setPledgeLoanStatus(loan: PledgeLoan, status: PledgeLoanStatus) {
        launchCatching("更新借款狀態失敗") {
            transactionRunner {
                pledgeRepository.upsertLoan(loan.copy(status = status))
            }
        }
    }

    fun addPledgeLoanEvent(
        loanId: Long,
        type: PledgeLoanEventType,
        amount: BigDecimal,
        date: LocalDate,
        affectsAccountCash: Boolean,
        note: String,
        onSuccess: () -> Unit = {},
        onComplete: () -> Unit = {},
    ) {
        launchCatching("新增質押事件失敗") {
            try {
                require(amount > BigDecimal.ZERO) { "事件金額必須大於 0" }
                snapshotInvalidator.markDirty(date)
                transactionRunner {
                    if (type == PledgeLoanEventType.REPAY) {
                        val loanEvents = pledgeRepository.getAllEvents().filter { it.loanId == loanId }
                        val outstanding = LiabilityMath.pledgeOutstanding(loanEvents)
                        require(amount <= outstanding) {
                            "還本金額不可超過未償本金 ${outstanding.toPlainString()}"
                        }
                    }
                    pledgeRepository.insertEvent(
                        PledgeLoanEvent(
                            loanId = loanId,
                            type = type,
                            amount = amount,
                            date = date,
                            note = note.trim(),
                            affectsAccountCash = affectsAccountCash,
                        ),
                    )
                }
                onSuccess()
            } finally {
                onComplete()
            }
        }
    }

    fun deletePledgeLoanEvent(eventId: Long) {
        launchCatching("刪除質押事件失敗") {
            pledgeRepository.getEventById(eventId)?.let { snapshotInvalidator.markDirty(it.date) }
            transactionRunner {
                pledgeRepository.deleteEventById(eventId)
            }
        }
    }

    fun addPledgeCollateral(
        loanId: Long,
        stockSymbol: String,
        stockName: String,
        shares: BigDecimal,
        source: PledgeCollateralSource,
        pledgedDate: LocalDate,
        onSuccess: () -> Unit = {},
        onComplete: () -> Unit = {},
    ) {
        launchCatching("新增擔保品失敗") {
            try {
                val normSymbol = stockSymbol.trim().uppercase()
                require(normSymbol.isNotEmpty()) { "請輸入股票代號" }
                require(shares > BigDecimal.ZERO) { "設質股數必須大於 0" }
                transactionRunner {
                    if (source == PledgeCollateralSource.ACCOUNT_INVENTORY) {
                        verifyInventoryCollateralCap(normSymbol, shares, pledgedDate)
                    }
                    pledgeRepository.upsertCollateral(
                        PledgeCollateral(
                            loanId = loanId,
                            stockSymbol = normSymbol,
                            stockName = stockName.trim().ifBlank { normSymbol },
                            shares = shares,
                            source = source,
                            sourceAccountId = if (source == PledgeCollateralSource.ACCOUNT_INVENTORY) accountId else null,
                            pledgedDate = pledgedDate,
                        ),
                    )
                }
                onSuccess()
            } finally {
                onComplete()
            }
        }
    }

    fun releasePledgeCollateral(collateral: PledgeCollateral, releasedDate: LocalDate = LocalDate.now()) {
        launchCatching("解除質押失敗") {
            val effectiveReleaseDate = if (releasedDate.isBefore(collateral.pledgedDate)) {
                collateral.pledgedDate
            } else {
                releasedDate
            }
            transactionRunner {
                pledgeRepository.upsertCollateral(collateral.copy(releasedDate = effectiveReleaseDate))
            }
        }
    }

    private suspend fun verifyInventoryCollateralCap(
        symbol: String,
        requestedShares: BigDecimal,
        asOfDate: LocalDate,
    ) {
        val normSymbol = symbol.trim().uppercase()
        val lots = inventoryLotRepository.getOpenLotsForSymbol(accountId, normSymbol)
        val txsById = transactionRepository.getByIds(lots.map { it.buyTxId }.distinct()).associateBy { it.id }
        val splits = stockSplitRepository.getSplitsForSymbolUpTo(normSymbol, asOfDate)
        val adjustedInventoryShares = applyStockSplitUseCase.adjustLots(
            lots = lots.filter { lot ->
                !lot.buyDate.isAfter(asOfDate) &&
                    lot.remainingShares > BigDecimal.ZERO &&
                    txsById[lot.buyTxId]?.tradeType in TradeType.SPOT_CASH_ORIGIN_TYPES
            },
            splitsForSymbol = splits,
            transactions = transactionRepository.getByAccountUpTo(accountId, LocalDate.MAX)
                .filter { it.stockSymbol == normSymbol },
            asOfDate = asOfDate,
        ).sumOf { it.adjustedRemainingShares }
        val activePledged = pledgeRepository.getActiveAccountCollateralsForSymbol(accountId, normSymbol)
            .filter { !it.pledgedDate.isAfter(asOfDate) && (it.releasedDate == null || it.releasedDate.isAfter(asOfDate)) }
            .fold(BigDecimal.ZERO) { acc, col ->
                acc.add(
                    CalculatePledgeStatusUseCase.adjustSharesForSplits(
                        baseShares = col.shares,
                        startDate = col.pledgedDate,
                        asOfDate = asOfDate,
                        splits = splits,
                    ),
                )
            }
        val available = adjustedInventoryShares.subtract(activePledged).max(BigDecimal.ZERO)
        require(requestedShares <= available) {
            "可用未質押庫存僅剩 ${available.stripTrailingZeros().toPlainString()} 股，無法設質 ${requestedShares.stripTrailingZeros().toPlainString()} 股"
        }
    }

    fun clearError() {
        errorState.value = null
    }

    fun startStatementOcrFromUri(uri: Uri, useOnDeviceLlm: Boolean) {
        val extractor = brokerStatementOcrExtractor ?: return
        val parser = statementImportParserUseCase ?: return
        if (_statementImportState.value.isScanning || _statementImportState.value.isImporting) return

        val installedModels = localModelStorageManager?.refreshModels().orEmpty()
        _statementImportState.value = StatementImportUiState(
            isScanning = true,
            hasOnDeviceModel = installedModels.isNotEmpty(),
        )
        viewModelScope.launchCatching(
            onError = { err ->
                _statementImportState.value = _statementImportState.value.copy(
                    isScanning = false,
                    errorMessage = err.message ?: "截圖 OCR 辨識失敗",
                )
            },
        ) {
            val ocrText = extractor.extractTextFromUri(uri).getOrThrow()
            val existingTxs = withContext(Dispatchers.IO) {
                transactionRepository.observeByAccount(accountId).first()
            }
            val existingDivs = withContext(Dispatchers.IO) {
                dividendRepository.observeByAccount(accountId).first()
            }
            val catalog = uiState.value.stockDirectory.map {
                StockLookupEntry(symbol = it.symbol, name = it.name, lastPrice = it.lastPrice)
            }
            val outcome = parser.parse(
                rawOcrText = ocrText,
                catalog = catalog.ifEmpty { tw.com.investlife.domain.input.LedgerIntentParser.defaultCatalog() },
                existingTransactions = existingTxs,
                existingDividends = existingDivs,
                useOnDeviceLlm = useOnDeviceLlm,
                preferredModel = installedModels.firstOrNull(),
            )
            _statementImportState.value = _statementImportState.value.copy(
                isScanning = false,
                outcome = outcome,
                errorMessage = null,
            )
        }
    }

    fun toggleStatementCandidate(candidateId: String) {
        _statementImportState.update { it.withCandidateToggled(candidateId) }
    }

    /** 清單中的一筆已改用單筆表單存檔：取消勾選並標示，避免批次匯入再記一次。 */
    fun markStatementCandidateRecorded(candidateId: String) {
        _statementImportState.update { it.withCandidateRecorded(candidateId) }
    }

    fun confirmBatchStatementImport(onSuccess: (Int) -> Unit) {
        val batchUseCase = batchImportStatementDraftsUseCase ?: return
        val outcome = _statementImportState.value.outcome ?: return
        if (_statementImportState.value.isImporting || _statementImportState.value.isScanning) return

        _statementImportState.value = _statementImportState.value.copy(
            isImporting = true,
            errorMessage = null,
        )
        viewModelScope.launchCatching(
            onError = { err ->
                _statementImportState.value = _statementImportState.value.copy(
                    isImporting = false,
                    errorMessage = err.message ?: "批次匯入失敗",
                )
            },
        ) {
            val existingTransactions = transactionRepository.observeByAccount(accountId).first()
            val existingDividends = dividendRepository.observeByAccount(accountId).first()
            val recheckNeeded = _statementImportState.value.withNewDuplicatesUnselected { draft ->
                statementImportParserUseCase?.findDuplicateHint(draft, existingTransactions, existingDividends)
            }
            if (recheckNeeded != null) {
                _statementImportState.value = recheckNeeded.copy(isImporting = false)
                return@launchCatching
            }
            val count = batchUseCase(
                accountId = accountId,
                candidates = outcome.candidates,
            ).getOrThrow()
            _statementImportState.value = StatementImportUiState(
                hasOnDeviceModel = localModelStorageManager?.installedModels?.value?.isNotEmpty() == true,
            )
            onSuccess(count)
        }
    }

    fun resetStatementImport() {
        val hasModel = localModelStorageManager?.refreshModels()?.isNotEmpty() == true
        _statementImportState.value = StatementImportUiState(hasOnDeviceModel = hasModel)
    }

    fun recordFailedParseIfEnabled(result: ParseResult) {
        if (!result.isFailureForLogging || result.rawInput.isBlank()) return
        viewModelScope.launchCatching(onError = {}) {
            val prefs = userPreferencesRepository.getSnapshot()
            if (!prefs.failedParseLogEnabled) return@launchCatching
            val detectedKind = when (result.draft) {
                is LedgerDraft.TradeDraft -> "TRADE:${result.draft.tradeType?.name ?: "UNKNOWN"}"
                is LedgerDraft.DividendDraft -> "DIVIDEND"
                is LedgerDraft.CashFlowDraft -> "CASH_FLOW:${result.draft.type?.name ?: "UNKNOWN"}"
                null -> null
            }
            val entry = FailedParseLogEntry(
                timestampEpochMillis = System.currentTimeMillis(),
                rawInput = result.rawInput.trim(),
                missingFields = result.missingFields.map { it.name },
                ambiguousQueries = result.ambiguities.map { it.rawText },
                rejectionMessage = result.rejectionMessage,
                detectedKind = detectedKind,
            )
            withContext(Dispatchers.IO) {
                failedParseLogRepository.record(entry)
            }
        }
    }

    fun refreshQuotesNow() {
        launchCatching("更新股價失敗") {
            twseClosingSyncService?.refreshQuotesSmartly(force = true)
        }
    }

    fun refreshQuotesFromPull() {
        launchCatching("更新股價失敗") {
            isUserRefreshingState.value = true
            try {
                twseClosingSyncService?.refreshQuotesSmartly(force = true)
            } finally {
                isUserRefreshingState.value = false
            }
        }
    }

    private fun launchCatching(
        fallbackMessage: String = "操作失敗",
        block: suspend () -> Unit,
    ) {
        viewModelScope.launchCatching(
            onError = { e -> errorState.value = e.message ?: fallbackMessage },
        ) {
            block()
        }
    }

    /** 加碼或配股的批次可能還是預設的 0，最大值才是使用者拖曳後的位置 */
    private fun AdjustedHoldingSummary.manualSortOrder(): Int = lots.maxOfOrNull { it.lot.customSortOrder } ?: 0

    private fun List<InventoryHoldingUiModel>.sortHoldings(
        field: HoldingSortField,
        direction: SortDirection,
    ): List<InventoryHoldingUiModel> {
        val comparator: Comparator<InventoryHoldingUiModel> = when (field) {
            HoldingSortField.MANUAL -> compareBy<InventoryHoldingUiModel> { it.customSortOrder }
                .thenBy { it.stockSymbol }
            HoldingSortField.STOCK_SYMBOL -> compareBy { it.stockSymbol }
            HoldingSortField.STOCK_NAME -> compareBy { it.stockName }
            HoldingSortField.CURRENT_PRICE -> compareBy { it.currentPrice }
            HoldingSortField.DAILY_CHANGE_AMOUNT -> compareBy { it.dailyChangeAmount }
            HoldingSortField.DAILY_CHANGE_PERCENT -> compareBy { it.dailyChangePercent }
            HoldingSortField.TODAY_PNL -> compareBy { it.todayPnl }
            HoldingSortField.MARKET_VALUE -> compareBy { it.marketValue }
            HoldingSortField.TOTAL_COST -> compareBy { it.totalCost }
            HoldingSortField.SHARES -> compareBy { it.shares }
            HoldingSortField.AVERAGE_COST -> compareBy { it.averageCost }
            HoldingSortField.UNREALIZED_PNL -> compareBy { it.unrealizedPnl }
            HoldingSortField.RETURN_RATE -> compareBy { it.returnRatePercent }
            HoldingSortField.DIVIDEND_YIELD -> compareBy { it.dividendYieldPercent }
        }
        return if (field == HoldingSortField.MANUAL || direction == SortDirection.ASC) {
            sortedWith(comparator)
        } else {
            sortedWith(comparator.reversed())
        }
    }

    private fun buildStockDirectory(
        quotes: List<StockQuote>,
        ledgerNames: Map<String, String>,
        holdingBySymbol: Map<String, InventoryHoldingUiModel>,
        recentSymbolSet: Set<String>,
    ): List<StockSuggestionUiModel> {
        val map = linkedMapOf<String, StockSuggestionUiModel>()

        fun marketToLabel(market: String): String = when (market.uppercase()) {
            "TSE" -> "上市"
            "OTC" -> "上櫃"
            else -> ""
        }

        // 1. 內建離線常見台股／ETF 種子目錄
        for (seed in TwStockCatalog.seeds) {
            val sym = seed.symbol.uppercase()
            map[sym] = StockSuggestionUiModel(
                symbol = sym,
                name = seed.name,
                marketLabel = marketToLabel(seed.market),
                isEtf = StockSymbolClassifier.isEtf(sym),
            )
        }

        // 2. 帳戶歷史交易／股利出現過之標的
        for ((rawSym, rawName) in ledgerNames) {
            val sym = rawSym.trim().uppercase()
            if (sym.isEmpty()) continue
            val existing = map[sym]
            map[sym] = (existing ?: StockSuggestionUiModel(
                symbol = sym,
                name = rawName.ifBlank { sym },
                marketLabel = "",
                isEtf = StockSymbolClassifier.isEtf(sym),
            )).copy(
                name = rawName.ifBlank { existing?.name ?: sym },
            )
        }

        // 3. 疊加全市場收盤／即時報價快取
        for (quote in quotes) {
            val sym = quote.symbol.trim().uppercase()
            if (sym.isEmpty()) continue
            val existing = map[sym]
            map[sym] = StockSuggestionUiModel(
                symbol = sym,
                name = quote.name.ifBlank { existing?.name ?: sym },
                marketLabel = marketToLabel(quote.market).ifEmpty { existing?.marketLabel.orEmpty() },
                isEtf = StockSymbolClassifier.isEtf(sym),
                lastPrice = quote.lastPrice.takeIf { it > BigDecimal.ZERO },
                changeAmount = quote.changeAmount,
                changePercent = quote.changePercent,
            )
        }

        // 4. 疊加庫存持有股數與近期常用標記
        return map.values.map { item ->
            val holding = holdingBySymbol[item.symbol]
            item.copy(
                heldShares = holding?.shares ?: BigDecimal.ZERO,
                averageCost = holding?.averageCost ?: BigDecimal.ZERO,
                isRecent = item.symbol in recentSymbolSet,
            )
        }.sortedBy { it.symbol }
    }

    private fun DateRangeFilter.matches(date: LocalDate, today: LocalDate): Boolean = when (this) {
        DateRangeFilter.ALL -> true
        DateRangeFilter.THIS_MONTH -> date.year == today.year && date.month == today.month
        DateRangeFilter.THREE_MONTHS -> !date.isBefore(today.minusMonths(3))
        DateRangeFilter.SIX_MONTHS -> !date.isBefore(today.minusMonths(6))
        DateRangeFilter.YTD -> date.year == today.year
        DateRangeFilter.ONE_YEAR -> !date.isBefore(today.minusYears(1))
    }

    private data class DetailControlState(
        val selectedTab: AccountDetailTab = AccountDetailTab.INVENTORY,
        val dateRangeFilter: DateRangeFilter = DateRangeFilter.ALL,
        val selectedStockSymbols: Set<String> = emptySet(),
        val cashFlowSort: CashFlowSortOption = CashFlowSortOption.DATE_DESC,
        val holdingSortField: HoldingSortField = HoldingSortField.MANUAL,
        val holdingSortDirection: SortDirection = SortDirection.ASC,
        val realizedSort: RealizedSortOption = RealizedSortOption.LATEST_DESC,
        val dividendSort: DividendSortOption = DividendSortOption.PAY_DATE_DESC,
    )

    private data class AccountLedgerBundle(
        val account: Account?,
        val cashFlows: List<CashFlow>,
        val transactions: List<Transaction>,
        val openLots: List<InventoryLot>,
        val matches: List<TradeLotMatch>,
    )

    private data class MarketAndConfigBundle(
        val dividends: List<Dividend>,
        val splits: List<StockSplit>,
        val quotes: List<StockQuote>,
        val prefs: AppPreferences,
        val quoteRefresh: QuoteRefreshState,
    )

    private data class AccountPledgeBundle(
        val loans: List<PledgeLoan>,
        val collaterals: List<PledgeCollateral>,
        val events: List<PledgeLoanEvent>,
    )
}
