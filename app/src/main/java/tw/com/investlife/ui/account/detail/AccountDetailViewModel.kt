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
import kotlinx.coroutines.flow.map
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
import tw.com.investlife.domain.usecase.ManagePledgeLoanUseCase
import tw.com.investlife.domain.usecase.RecordCashFlowUseCase
import tw.com.investlife.domain.usecase.RecordStockDividendUseCase
import tw.com.investlife.domain.usecase.RecurringScheduleCalculator
import tw.com.investlife.domain.usecase.StockSymbolClassifier
import tw.com.investlife.domain.usecase.TradeCostBreakdown
import tw.com.investlife.ui.navigation.AppDestination
import tw.com.investlife.util.launchCatching
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

@HiltViewModel
class AccountDetailViewModel private constructor(
    private val savedStateHandle: SavedStateHandle?,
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
        savedStateHandle = savedStateHandle,
        accountId = savedStateHandle.toRoute<AppDestination.AccountDetail>().accountId,
        initialTabName = savedStateHandle.get<String>(KEY_SELECTED_TAB)
            ?: savedStateHandle.toRoute<AppDestination.AccountDetail>().initialTab,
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
        savedStateHandleForTest: SavedStateHandle? = null,
    ) : this(
        savedStateHandle = savedStateHandleForTest,
        accountId = accountIdForTest,
        initialTabName = savedStateHandleForTest?.get<String>(KEY_SELECTED_TAB),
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
    private val stateCalculator = AccountDetailStateCalculator(
        calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
        calculateTodayPnlUseCase = calculateTodayPnlUseCase,
        calculateTradeCostUseCase = calculateTradeCostUseCase,
        applyStockSplitUseCase = applyStockSplitUseCase,
        allocateDividendUseCase = allocateDividendUseCase,
        calculateDividendNhiUseCase = calculateDividendNhiUseCase,
        calculatePledgeStatusUseCase = calculatePledgeStatusUseCase,
        recurringScheduleCalculator = recurringScheduleCalculator,
    )
    internal val heavyRecomputeCountForTest = AtomicInteger(0)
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
        recurringScheduleRepository = recurringScheduleRepository,
    )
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
        replayPositionTradesUseCase = replayPositionTradesUseCase,
    )
    private val managePledgeLoanUseCase = ManagePledgeLoanUseCase(
        transactionRunner = transactionRunner,
        pledgeRepository = pledgeRepository,
        inventoryLotRepository = inventoryLotRepository,
        transactionRepository = transactionRepository,
        stockSplitRepository = stockSplitRepository,
        applyStockSplitUseCase = applyStockSplitUseCase,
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
        userPreferencesRepository.preferencesFlow
            .map { it.copy(privacyMaskEnabled = false) }
            .distinctUntilChanged(),
    ) { dividends, splits, quotes, prefs ->
        MarketAndConfigBundle(
            dividends = dividends,
            splits = splits,
            quotes = quotes,
            prefs = prefs,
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
        AccountDetailStateCalculator.buildStockDirectory(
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

    private val lightStateFlow: Flow<DetailLightState> = combine(
        controlState,
        errorState,
        isUserRefreshingState,
        twseClosingSyncService?.refreshState ?: MutableStateFlow(QuoteRefreshState()),
        autoOpenPendingDcaTarget,
    ) { ctrl, err, userRefreshing, quoteRefresh, autoOpenTarget ->
        DetailLightState(
            ctrl = ctrl,
            err = err,
            isUserRefreshing = userRefreshing,
            quoteRefresh = quoteRefresh,
            autoOpenTarget = autoOpenTarget,
        )
    }

    private val recurringBundleFlow: Flow<AccountRecurringBundle> =
        combine(
            recurringScheduleRepository.observeAllSchedules(),
            recurringScheduleRepository.observePendingOccurrences(),
        ) { schedules, pendingOccurrences ->
            AccountRecurringBundle(schedules, pendingOccurrences)
        }

    // 第一階段（重運算）：只在帳本、報價、配息、分割、質押、排程或非隱私偏好改變時重算
    private val heavySnapshotFlow: Flow<AccountDetailSnapshot> = combine(
        ledgerBundleFlow,
        marketBundleFlow,
        combine(pledgeBundleFlow, recurringBundleFlow) { pledge, recurring -> pledge to recurring },
        baseStockDirectoryFlow,
    ) { ledger, market, (pledgeBundle, recurringBundle), baseDirectory ->
        heavyRecomputeCountForTest.incrementAndGet()
        stateCalculator.buildSnapshot(
            ledger = ledger,
            market = market,
            pledgeBundle = pledgeBundle,
            recurringBundle = recurringBundle,
            baseDirectory = baseDirectory,
        )
    }.flowOn(Dispatchers.Default)

    // 第二階段（輕投影）：切換分頁、排序、篩選、錯誤狀態、刷新狀態或消費自動開啟定期定額時僅重組 UI
    val uiState: StateFlow<AccountDetailUiState> = combine(
        heavySnapshotFlow,
        lightStateFlow,
    ) { snapshot, light ->
        stateCalculator.projectUiState(
            snapshot = snapshot,
            ctrl = light.ctrl,
            err = light.err,
            isUserRefreshing = light.isUserRefreshing,
            quoteRefresh = light.quoteRefresh,
            autoOpenTarget = light.autoOpenTarget,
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

    fun selectTab(tab: AccountDetailTab) {
        savedStateHandle?.set(KEY_SELECTED_TAB, tab.name)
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
        onComplete: () -> Unit = {},
    ) {
        launchCatching("資金紀錄寫入失敗") {
            try {
                recordCashFlowUseCase(
                    accountId = accountId,
                    mode = mode,
                    amount = amount,
                    date = date,
                    note = note,
                    currentWithdrawableProfit = uiState.value.fundsTab.withdrawableProfit,
                )
                onSuccess()
            } finally {
                onComplete()
            }
        }
    }

    fun deleteCashFlow(id: Long) {
        launchCatching("刪除資金紀錄失敗") {
            val earliest = cashFlowRepository.getEarliestDateInGroupOf(id)
            cashFlowRepository.deleteGroupOf(id)
            earliest?.let { snapshotInvalidator.markDirty(it) }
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
        launchCatching("刪除交易失敗") {
            val preview = deleteTradeUseCase.previewImpact(transactionId)
            if (preview == null) {
                deleteTradeUseCase(transactionId)
            } else {
                pendingReplayCommitAction = { deleteTradeUseCase(transactionId) }
                _pendingTradeReplay.value = PendingTradeReplayUiModel(preview = preview)
            }
        }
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
        tradeDate: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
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

    /** 補登較早的平倉時，依日期順序整段重算後的試算結果；無法完成時回傳 null，原因在儲存時說明 */
    suspend fun previewBackdatedCloseTrade(
        holding: SellableHoldingOption,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        selectedLotAllocations: List<LotAllocation>?,
    ): Transaction? = runSuspendCatching {
        replayPositionTradesUseCase.previewBackdatedClose(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = holding.stockSymbol,
                stockName = holding.stockName,
                tradeType = tradeType,
                shares = shares,
                price = price,
                date = date,
                selectedLotAllocations = selectedLotAllocations,
            ),
        )
    }.getOrNull()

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

    fun saveDividend(
        dividend: Dividend,
        onSuccess: () -> Unit = {},
        onComplete: () -> Unit = {},
    ) {
        launchCatching("儲存股利紀錄失敗") {
            try {
                recordStockDividendUseCase.save(dividend.copy(accountId = accountId))
                onSuccess()
            } finally {
                onComplete()
            }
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
                managePledgeLoanUseCase.saveLoan(
                    accountId = accountId,
                    existingLoanId = existingLoanId,
                    lender = lender,
                    loanType = loanType,
                    annualRatePercent = annualRatePercent,
                    warningRatio = warningRatio,
                    callRatio = callRatio,
                    startDate = startDate,
                    maturityDate = maturityDate,
                    note = note,
                    initialCollateral = initialCollateral,
                    initialDrawAmount = initialDrawAmount,
                    initialDrawAffectsCash = initialDrawAffectsCash,
                )
                onSuccess()
            } finally {
                onComplete()
            }
        }
    }

    fun deletePledgeLoan(loanId: Long) {
        launchCatching("刪除質押借款失敗") {
            managePledgeLoanUseCase.deleteLoan(loanId)
        }
    }

    fun setPledgeLoanStatus(loan: PledgeLoan, status: PledgeLoanStatus) {
        launchCatching("更新借款狀態失敗") {
            managePledgeLoanUseCase.setLoanStatus(loan, status)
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
                managePledgeLoanUseCase.addEvent(
                    loanId = loanId,
                    type = type,
                    amount = amount,
                    date = date,
                    affectsAccountCash = affectsAccountCash,
                    note = note,
                )
                onSuccess()
            } finally {
                onComplete()
            }
        }
    }

    fun deletePledgeLoanEvent(eventId: Long) {
        launchCatching("刪除質押事件失敗") {
            managePledgeLoanUseCase.deleteEvent(eventId)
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
                managePledgeLoanUseCase.addCollateral(
                    accountId = accountId,
                    loanId = loanId,
                    stockSymbol = stockSymbol,
                    stockName = stockName,
                    shares = shares,
                    source = source,
                    pledgedDate = pledgedDate,
                )
                onSuccess()
            } finally {
                onComplete()
            }
        }
    }

    fun releasePledgeCollateral(
        collateral: PledgeCollateral,
        releasedDate: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
    ) {
        launchCatching("解除質押失敗") {
            managePledgeLoanUseCase.releaseCollateral(collateral, releasedDate)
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

    internal companion object {
        const val KEY_SELECTED_TAB = "account_detail_selected_tab"
    }
}
