package tw.com.investlife.ui.analytics

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.AssetProfileResolver
import tw.com.investlife.domain.analytics.DailyValuePoint
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.FundsAnalyticsReport
import tw.com.investlife.domain.analytics.HoldingHistory
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.HoldingsAnalyticsReport
import tw.com.investlife.domain.analytics.PortfolioAnalyticsCalculator
import tw.com.investlife.domain.analytics.PortfolioDiagnosticsUseCase
import tw.com.investlife.domain.analytics.PortfolioFacts
import tw.com.investlife.domain.analytics.PortfolioPosition
import tw.com.investlife.domain.analytics.StressTestAccountInput
import tw.com.investlife.domain.analytics.StressTestPledgeInput
import tw.com.investlife.domain.analytics.UnifiedStressTestReport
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
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.StockPriceHistoryRepository
import tw.com.investlife.domain.usecase.AccountLedgerData
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

data class AnalyticsLedgerBundle(
    val accounts: List<Account>,
    val cashFlows: List<CashFlow>,
    val transactions: List<Transaction>,
    val openLots: List<InventoryLot>,
    val matches: List<TradeLotMatch>,
)

data class AnalyticsMarketBundle(
    val dividends: List<Dividend>,
    val splits: List<StockSplit>,
    val snapshots: List<DailySnapshot>,
    val quotes: List<StockQuote>,
    val prefs: AppPreferences,
)

data class AnalyticsLoanBundle(
    val pledgeLoans: List<PledgeLoan>,
    val pledgeCollaterals: List<PledgeCollateral>,
    val pledgeEvents: List<PledgeLoanEvent>,
    val creditLoans: List<CreditLoan>,
    val creditRateTiers: List<CreditLoanRateTier>,
    val creditPayments: List<CreditLoanPayment>,
)

/** 分析頁需要的全部資料；任一項變動時會換成新的物件，以物件是否相同判斷要不要重算。 */
class AnalyticsInputs(
    val ledger: AnalyticsLedgerBundle,
    val market: AnalyticsMarketBundle,
    val loans: AnalyticsLoanBundle,
)

data class AnalyticsControls(
    val mode: AnalyticsMode = AnalyticsMode.FUNDS,
    val selectedAccountId: Long? = null,
    val fundsPeriod: AnalyticsPeriod = AnalyticsPeriod.MONTH,
    val trendPeriod: AnalyticsPeriod = AnalyticsPeriod.MONTH,
    val trendScope: HoldingTrendScope = HoldingTrendScope.ALL_HISTORICAL,
    val selectedTrendSymbol: String? = null,
    val donutDimension: DonutDimension = DonutDimension.MARKET_VALUE,
    val stressTargetMaintenanceRatioPercent: BigDecimal = UnifiedStressTestUseCase.DEFAULT_TARGET_MAINTENANCE_RATIO_PERCENT,
)

/** 依目前分頁計算報表；只算看得到的分頁，切回算過的分頁時直接沿用。 */
class AnalyticsReportBuilder @Inject constructor(
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val allocateDividendUseCase: AllocateDividendUseCase,
    private val analyticsCalculator: PortfolioAnalyticsCalculator,
    private val calculatePledgeStatusUseCase: CalculatePledgeStatusUseCase,
    private val portfolioDiagnosticsUseCase: PortfolioDiagnosticsUseCase,
    private val unifiedStressTestUseCase: UnifiedStressTestUseCase,
    private val stockPriceHistoryRepository: StockPriceHistoryRepository,
    private val marketBundleRepository: MarketBundleRepository,
) {

    /**
     * [states] 加上錯誤處理：讀取失敗時顯示錯誤，[retries] 送出新的值時重新讀取。
     * 失敗後原本的資料流已經結束，必須重新訂閱才能恢復。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun statesWithRetry(
        inputs: Flow<AnalyticsInputs>,
        controls: StateFlow<AnalyticsControls>,
        retries: Flow<Int>,
        todayProvider: () -> LocalDate = { LocalDate.now(WorkScheduler.TAIPEI_ZONE) },
    ): Flow<AnalyticsUiState> = flow {
        var hasFailed = false
        emitAll(
            retries.flatMapLatest {
                states(inputs, controls, todayProvider)
                    .onStart { if (hasFailed) emit(emptyState(controls.value)) }
                    .catch { emit(emptyState(controls.value).copy(isLoading = false, hasLoadError = true)) }
                    .onEach { hasFailed = it.hasLoadError }
            },
        )
    }

    /** 尚未載入報表的狀態，保留使用者目前的選擇 */
    private fun emptyState(controls: AnalyticsControls) = AnalyticsUiState(
        isLoading = true,
        mode = controls.mode,
        selectedAccountId = controls.selectedAccountId,
        fundsPeriod = controls.fundsPeriod,
        trendPeriod = controls.trendPeriod,
        trendScope = controls.trendScope,
        selectedTrendSymbol = controls.selectedTrendSymbol,
        donutDimension = controls.donutDimension,
        stressTargetMaintenanceRatioPercent = controls.stressTargetMaintenanceRatioPercent,
    )

    /**
     * 分頁的選取狀態不等計算完成就更新；該分頁沒有報表時顯示載入中，已有報表時先顯示舊的再更新。
     */
    fun states(
        inputs: Flow<AnalyticsInputs>,
        controls: Flow<AnalyticsControls>,
        todayProvider: () -> LocalDate = { LocalDate.now(WorkScheduler.TAIPEI_ZONE) },
    ): Flow<AnalyticsUiState> {
        val computed = flow {
            var state = AnalyticsUiState()
            var scope: AnalyticsScope? = null
            combine(inputs, controls, ::Pair).conflate().collect { (input, control) ->
                val today = todayProvider()
                val current = scope?.takeIf { it.covers(input, control.selectedAccountId, today) }
                    ?: AnalyticsScope(input, control.selectedAccountId, today).also { scope = it }
                state = runSuspendCatching { refresh(state, current, control) }
                    .getOrElse {
                        state.copy(
                            isLoading = false,
                            mode = control.mode,
                            selectedAccountId = control.selectedAccountId,
                            hasLoadError = true,
                        )
                    }
                emit(state)
            }
        }
        return combine(
            computed,
            controls.map { it.mode }.distinctUntilChanged(),
        ) { state, mode ->
            val missingReport = when (mode) {
                AnalyticsMode.FUNDS -> state.fundsReport == null
                AnalyticsMode.HOLDINGS -> state.holdingsReport == null
                AnalyticsMode.HEALTH -> state.portfolioFacts == null
            }
            val pendingModeLoad = !state.hasLoadError && state.accounts.isNotEmpty() && missingReport
            state.copy(
                mode = mode,
                isLoading = state.isLoading || pendingModeLoad,
            )
        }
    }

    private suspend fun refresh(
        previous: AnalyticsUiState,
        scope: AnalyticsScope,
        controls: AnalyticsControls,
    ): AnalyticsUiState {
        val prefs = scope.inputs.market.prefs
        // 換帳戶後，其他分頁的舊報表不能再顯示
        val base = if (previous.selectedAccountId == controls.selectedAccountId) previous else AnalyticsUiState()
        val state = base.copy(
            isLoading = false,
            mode = controls.mode,
            selectedAccountId = controls.selectedAccountId,
            accounts = scope.inputs.ledger.accounts,
            fundsPeriod = controls.fundsPeriod,
            trendPeriod = controls.trendPeriod,
            trendScope = controls.trendScope,
            selectedTrendSymbol = controls.selectedTrendSymbol,
            donutDimension = controls.donutDimension,
            isPrivacyMode = prefs.privacyMaskEnabled,
            stressTargetMaintenanceRatioPercent = controls.stressTargetMaintenanceRatioPercent,
            diagnosticThresholds = prefs.diagnosticThresholds,
            incomeCoverageBasis = prefs.incomeCoverageBasis,
            hasLoadError = false,
        )
        return when (controls.mode) {
            AnalyticsMode.FUNDS -> state.copy(fundsReport = scope.fundsReport(controls.fundsPeriod))
            AnalyticsMode.HOLDINGS -> state.copy(
                holdingsReport = scope.holdingsReport(
                    HoldingsReportKey(
                        trendScope = controls.trendScope,
                        trendSymbol = controls.selectedTrendSymbol,
                        trendPeriod = controls.trendPeriod,
                        donutDimension = controls.donutDimension,
                    ),
                ),
                dailyValues = scope.dailyValues,
                firstTransactionDate = scope.firstTransactionDate,
            )
            AnalyticsMode.HEALTH -> state.copy(
                portfolioFacts = scope.portfolioFacts(),
                unifiedStressTest = scope.stressTest(controls.stressTargetMaintenanceRatioPercent),
            )
        }
    }

    private data class HoldingsReportKey(
        val trendScope: HoldingTrendScope,
        val trendSymbol: String?,
        val trendPeriod: AnalyticsPeriod,
        val donutDimension: DonutDimension,
    )

    /** 記住最近一次的結果，條件相同時不重算。 */
    private class LastResult<K, V : Any> {
        private var key: K? = null
        private var value: V? = null

        inline fun getOrCompute(newKey: K, compute: () -> V): V {
            value?.let { if (key == newKey) return it }
            return compute().also {
                key = newKey
                value = it
            }
        }
    }

    /** 同一份資料、同一個帳戶範圍內共用的中間結果；各分頁用到才算。 */
    private inner class AnalyticsScope(
        val inputs: AnalyticsInputs,
        private val accountId: Long?,
        private val today: LocalDate,
    ) {
        private val market = inputs.market
        private val loans = inputs.loans
        private val accounts = inputs.ledger.accounts.filter {
            if (accountId != null) it.id == accountId else it.includeInSummary
        }
        private val accountIds = accounts.map { it.id }.toSet()
        private val cashFlows = inputs.ledger.cashFlows.filter { it.accountId in accountIds }
        private val transactions = inputs.ledger.transactions.filter { it.accountId in accountIds }
        private val openLots = inputs.ledger.openLots.filter { it.accountId in accountIds }
        private val pledgeLoans = loans.pledgeLoans.filter { it.accountId in accountIds }
        private val pledgeEventsByLoan = loans.pledgeEvents.groupBy { it.loanId }
        private val pledgeCollateralsByLoan by lazy { loans.pledgeCollaterals.groupBy { it.loanId } }

        /** 沒有撥入任何帳戶的信貸，只在檢視全部帳戶時計入 */
        private val unassignedCreditLoans =
            if (accountId == null) loans.creditLoans.filter { it.depositAccountId == null } else emptyList()
        private val unassignedCreditOutstanding = unassignedCreditOutstandingOn(today)

        private val matches by lazy { inputs.ledger.matches.filter { it.accountId in accountIds } }
        private val snapshots by lazy { market.snapshots.filter { it.accountId in accountIds } }
        private val paidDividends by lazy {
            market.dividends.filter { it.accountId in accountIds && !it.payDate.isAfter(today) }
        }
        private val quoteBySymbol by lazy { market.quotes.associateBy { it.symbol.trim().uppercase() } }

        private val ledgerDataByAccount by lazy {
            val cashFlowsByAccount = cashFlows.groupBy { it.accountId }
            val transactionsByAccount = transactions.groupBy { it.accountId }
            val lotsByAccount = openLots.groupBy { it.accountId }
            val dividendsByAccount = market.dividends.groupBy { it.accountId }
            val creditPaymentsByLoan = loans.creditPayments.groupBy { it.loanId }
            accounts.associate { account ->
                val accountPledgeLoans = pledgeLoans.filter { it.accountId == account.id }
                val accountCreditLoans = loans.creditLoans.filter { it.depositAccountId == account.id }
                account.id to AccountLedgerData(
                    cashFlows = cashFlowsByAccount[account.id].orEmpty(),
                    transactions = transactionsByAccount[account.id].orEmpty(),
                    openLots = lotsByAccount[account.id].orEmpty(),
                    dividends = dividendsByAccount[account.id].orEmpty(),
                    splits = market.splits,
                    pledgeLoans = accountPledgeLoans,
                    pledgeEvents = accountPledgeLoans.flatMap { pledgeEventsByLoan[it.id].orEmpty() },
                    creditLoans = accountCreditLoans,
                    creditPayments = accountCreditLoans.flatMap { creditPaymentsByLoan[it.id].orEmpty() },
                )
            }
        }
        private val accountMetrics by lazy {
            val prices = quoteBySymbol.mapValues { it.value.lastPrice }
            accounts.map { account ->
                account to calculateAccountMetricsUseCase.calculate(
                    account = account,
                    data = ledgerDataByAccount.getValue(account.id),
                    currentPrices = prices,
                    valuationDate = today,
                    prefs = market.prefs,
                )
            }
        }

        private val longShortLots by lazy {
            ApplyStockSplitUseCase.partitionLongShort(openLots, transactions.associateBy { it.id })
        }
        private val referencePrices by lazy {
            quoteBySymbol.values
                .filter { it.lastPrice.signum() > 0 }
                .associate { it.symbol.trim().uppercase() to ((it.quoteDate ?: today) to it.lastPrice) }
        }
        private val longHoldings by lazy {
            applyStockSplitUseCase.adjustHoldings(
                lots = longShortLots.first,
                allSplits = market.splits,
                transactions = transactions,
                asOfDate = today,
                receivedDividendsBySymbol = allocateDividendUseCase(
                    dividends = paidDividends,
                    longOpenLots = longShortLots.first,
                    allSplits = market.splits,
                    transactions = transactions,
                ).inventoryPortionBySymbol,
                adjustCostWithDividendInventory = market.prefs.adjustCostWithDividendInventory,
                referencePrices = referencePrices,
            )
        }

        val firstTransactionDate: LocalDate? by lazy { transactions.minOfOrNull { it.date } }
        val dailyValues: List<DailyValuePoint> by lazy {
            analyticsCalculator.computeDailyValueHistory(snapshots, ::unassignedCreditOutstandingOn)
        }

        private var profileResolver: AssetProfileResolver? = null
        private var historicalCloses: List<HistoricalClose>? = null
        private val lastFundsReport = LastResult<AnalyticsPeriod, FundsAnalyticsReport>()
        private val lastHoldingsReport = LastResult<HoldingsReportKey, HoldingsAnalyticsReport>()
        private val lastStressTest = LastResult<BigDecimal, UnifiedStressTestReport>()
        private var facts: PortfolioFacts? = null

        fun covers(inputs: AnalyticsInputs, accountId: Long?, today: LocalDate): Boolean =
            this.inputs === inputs && this.accountId == accountId && this.today == today

        fun fundsReport(period: AnalyticsPeriod): FundsAnalyticsReport = lastFundsReport.getOrCompute(period) {
            analyticsCalculator.computeFundsAnalytics(
                accounts = accounts,
                cashFlows = cashFlows,
                accountMetricsList = accountMetrics.map { it.second },
                period = period,
                today = today,
                transactions = transactions,
                unassignedCreditLoanOutstanding = unassignedCreditOutstanding,
            )
        }

        suspend fun holdingsReport(key: HoldingsReportKey): HoldingsAnalyticsReport = lastHoldingsReport.getOrCompute(key) {
            // 「全部歷史」直接用每日市值紀錄；逐日收盤價只有單一股票、目前持有與「日」週期用得到
            val needsCloses = key.trendScope != HoldingTrendScope.ALL_HISTORICAL || key.trendPeriod == AnalyticsPeriod.DAY
            analyticsCalculator.computeHoldingsAnalytics(
                holdings = longHoldings,
                transactions = transactions,
                matches = matches,
                dailyValues = dailyValues,
                quotes = quoteBySymbol,
                trendScope = key.trendScope,
                selectedTrendSymbol = key.trendSymbol,
                trendPeriod = key.trendPeriod,
                donutDimension = key.donutDimension,
                today = today,
                allLots = openLots,
                splits = market.splits,
                historicalCloses = if (needsCloses) loadHistoricalCloses() else emptyList(),
                profileResolver = loadProfileResolver(),
            )
        }

        suspend fun portfolioFacts(): PortfolioFacts = facts ?: portfolioDiagnosticsUseCase(
            asOfDate = today,
            accountMetrics = accountMetrics,
            pledgeSummaries = pledgeLoans.map { loan ->
                calculatePledgeStatusUseCase(
                    loan = loan,
                    collaterals = pledgeCollateralsByLoan[loan.id].orEmpty(),
                    events = pledgeEventsByLoan[loan.id].orEmpty(),
                    quotesBySymbol = quoteBySymbol,
                    allSplits = market.splits,
                    asOfDate = today,
                )
            },
            dividends = paidDividends,
            matches = matches,
            snapshots = snapshots,
            cashFlows = cashFlows,
            thresholds = market.prefs.diagnosticThresholds,
            positions = positions(),
            profileResolver = loadProfileResolver(),
            creditLoans = loans.creditLoans,
            creditRateTiers = loans.creditRateTiers,
            creditPayments = loans.creditPayments,
            incomeCoverageBasis = market.prefs.incomeCoverageBasis,
            includeUnassignedCreditLoans = accountId == null,
        ).also { facts = it }

        suspend fun stressTest(targetRatioPercent: BigDecimal): UnifiedStressTestReport =
            lastStressTest.getOrCompute(targetRatioPercent) {
                val accountNameById = accounts.associate { it.id to it.name }
                unifiedStressTestUseCase(
                    asOfDate = today,
                    accounts = accountMetrics.map { (account, metrics) ->
                        StressTestAccountInput(
                            account = account,
                            ledgerData = ledgerDataByAccount.getValue(account.id),
                            baseMetrics = metrics,
                        )
                    },
                    pledgeInputs = pledgeLoans.map { loan ->
                        StressTestPledgeInput(
                            accountName = accountNameById[loan.accountId].orEmpty(),
                            loan = loan,
                            collaterals = pledgeCollateralsByLoan[loan.id].orEmpty(),
                            events = pledgeEventsByLoan[loan.id].orEmpty(),
                        )
                    },
                    quotesBySymbol = quoteBySymbol,
                    allSplits = market.splits,
                    prefs = market.prefs,
                    profileResolver = loadProfileResolver(),
                    unassignedCreditLoanOutstanding = unassignedCreditOutstanding,
                    targetMaintenanceRatioPercent = targetRatioPercent,
                    // 0% 即目前狀況，與各跌幅並列比較
                    marketDropPercents = listOf(BigDecimal.ZERO) + UnifiedStressTestUseCase.DEFAULT_MARKET_DROP_PERCENTS,
                )
            }

        private fun unassignedCreditOutstandingOn(date: LocalDate): BigDecimal =
            LiabilityMath.creditLoanOutstanding(unassignedCreditLoans, loans.creditPayments, date)

        private fun positions(): List<PortfolioPosition> {
            val nameBySymbol = buildMap<String, String> {
                transactions.forEach { put(it.stockSymbol.trim().uppercase(), it.stockName) }
                quoteBySymbol.forEach { (symbol, quote) -> if (quote.name.isNotBlank()) putIfAbsent(symbol, quote.name) }
            }
            fun toPosition(summary: AdjustedHoldingSummary, isShort: Boolean): PortfolioPosition? {
                val symbol = summary.stockSymbol.trim().uppercase()
                val price = quoteBySymbol[symbol]?.lastPrice ?: summary.averageUnitCost.max(BigDecimal.ZERO)
                val marketValue = summary.totalShares.multiply(price).setScale(0, RoundingMode.HALF_UP)
                if (marketValue.signum() <= 0) return null
                return PortfolioPosition(
                    symbol = symbol,
                    name = nameBySymbol[symbol].orEmpty(),
                    marketValue = marketValue,
                    isShort = isShort,
                )
            }
            val shortHoldings = applyStockSplitUseCase.adjustHoldings(
                lots = longShortLots.second,
                allSplits = market.splits,
                transactions = transactions,
                asOfDate = today,
                adjustCostWithDividendInventory = false,
                referencePrices = referencePrices,
            )
            return longHoldings.mapNotNull { toPosition(it, isShort = false) } +
                shortHoldings.mapNotNull { toPosition(it, isShort = true) }
        }

        private suspend fun loadProfileResolver(): AssetProfileResolver = profileResolver ?: AssetProfileResolver(
            metadata = marketBundleRepository.getAllMetadata(),
            overrides = marketBundleRepository.getAllUserOverrides(),
            sectorWeights = marketBundleRepository.getAllSectorWeights(),
            topHoldings = marketBundleRepository.getAllTopHoldings(),
        ).also { profileResolver = it }

        private suspend fun loadHistoricalCloses(): List<HistoricalClose> {
            val from = firstTransactionDate ?: return emptyList()
            return historicalCloses ?: stockPriceHistoryRepository.getCloses(
                symbols = transactions.map { it.stockSymbol.trim().uppercase() }.toSet(),
                from = from.minusDays(HoldingHistory.MAX_CARRY_FORWARD_DAYS),
                to = today,
            ).also { historicalCloses = it }
        }
    }
}
