package tw.com.investlife.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.flow.stateIn
import tw.com.investlife.data.remote.QuoteRefreshState
import tw.com.investlife.data.remote.TwseClosingSyncService
import tw.com.investlife.domain.math.DatedCashFlow
import tw.com.investlife.domain.math.XirrCalculator
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.CreditLoanRepository
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.NoOpCreditLoanRepository
import tw.com.investlife.domain.repository.NoOpRecurringScheduleRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.AccountLedgerData
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.ExternalCashFlowBuilder
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.domain.usecase.PendingDcaItem
import tw.com.investlife.domain.usecase.RecurringScheduleCalculator
import tw.com.investlife.util.launchCatching
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import javax.inject.Inject

@HiltViewModel
class HomeViewModel private constructor(
    private val accountRepository: AccountRepository,
    cashFlowRepository: CashFlowRepository,
    transactionRepository: TransactionRepository,
    inventoryLotRepository: InventoryLotRepository,
    dividendRepository: DividendRepository,
    stockSplitRepository: StockSplitRepository,
    stockQuoteRepository: StockQuoteRepository,
    pledgeRepository: PledgeRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
    private val twseClosingSyncService: TwseClosingSyncService?,
    refreshStateFlow: Flow<QuoteRefreshState>,
    creditLoanRepository: CreditLoanRepository = NoOpCreditLoanRepository,
    private val recurringScheduleRepository: RecurringScheduleRepository = NoOpRecurringScheduleRepository,
    private val recurringScheduleCalculator: RecurringScheduleCalculator = RecurringScheduleCalculator(),
) : ViewModel() {

    @Inject
    constructor(
        accountRepository: AccountRepository,
        cashFlowRepository: CashFlowRepository,
        transactionRepository: TransactionRepository,
        inventoryLotRepository: InventoryLotRepository,
        dividendRepository: DividendRepository,
        stockSplitRepository: StockSplitRepository,
        stockQuoteRepository: StockQuoteRepository,
        pledgeRepository: PledgeRepository,
        creditLoanRepository: CreditLoanRepository,
        recurringScheduleRepository: RecurringScheduleRepository,
        userPreferencesRepository: UserPreferencesRepository,
        calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
        applyStockSplitUseCase: ApplyStockSplitUseCase,
        calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
        recurringScheduleCalculator: RecurringScheduleCalculator,
        twseClosingSyncService: TwseClosingSyncService,
    ) : this(
        accountRepository = accountRepository,
        cashFlowRepository = cashFlowRepository,
        transactionRepository = transactionRepository,
        inventoryLotRepository = inventoryLotRepository,
        dividendRepository = dividendRepository,
        stockSplitRepository = stockSplitRepository,
        stockQuoteRepository = stockQuoteRepository,
        pledgeRepository = pledgeRepository,
        userPreferencesRepository = userPreferencesRepository,
        calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
        applyStockSplitUseCase = applyStockSplitUseCase,
        calculateDividendNhiUseCase = calculateDividendNhiUseCase,
        twseClosingSyncService = twseClosingSyncService,
        refreshStateFlow = twseClosingSyncService.refreshState,
        creditLoanRepository = creditLoanRepository,
        recurringScheduleRepository = recurringScheduleRepository,
        recurringScheduleCalculator = recurringScheduleCalculator,
    )

    internal constructor(
        accountRepository: AccountRepository,
        cashFlowRepository: CashFlowRepository,
        transactionRepository: TransactionRepository,
        inventoryLotRepository: InventoryLotRepository,
        dividendRepository: DividendRepository,
        stockSplitRepository: StockSplitRepository,
        stockQuoteRepository: StockQuoteRepository,
        pledgeRepository: PledgeRepository,
        userPreferencesRepository: UserPreferencesRepository,
        calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
        applyStockSplitUseCase: ApplyStockSplitUseCase,
        calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
        refreshStateFlow: Flow<QuoteRefreshState> = MutableStateFlow(QuoteRefreshState()),
        creditLoanRepository: CreditLoanRepository = NoOpCreditLoanRepository,
        recurringScheduleRepository: RecurringScheduleRepository = NoOpRecurringScheduleRepository,
        recurringScheduleCalculator: RecurringScheduleCalculator = RecurringScheduleCalculator(),
    ) : this(
        accountRepository = accountRepository,
        cashFlowRepository = cashFlowRepository,
        transactionRepository = transactionRepository,
        inventoryLotRepository = inventoryLotRepository,
        dividendRepository = dividendRepository,
        stockSplitRepository = stockSplitRepository,
        stockQuoteRepository = stockQuoteRepository,
        pledgeRepository = pledgeRepository,
        userPreferencesRepository = userPreferencesRepository,
        calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
        applyStockSplitUseCase = applyStockSplitUseCase,
        calculateDividendNhiUseCase = calculateDividendNhiUseCase,
        twseClosingSyncService = null,
        refreshStateFlow = refreshStateFlow,
        creditLoanRepository = creditLoanRepository,
        recurringScheduleRepository = recurringScheduleRepository,
        recurringScheduleCalculator = recurringScheduleCalculator,
    )

    private val actionErrorState = MutableStateFlow<String?>(null)
    private val isUserRefreshingState = MutableStateFlow(false)

    private val baseDataFlow: Flow<HomeDataBundle> = combine(
        combine(
            accountRepository.observeAccounts(),
            cashFlowRepository.observeAll(),
            transactionRepository.observeAll(),
        ) { accounts, cashFlows, transactions ->
            Triple(accounts, cashFlows, transactions)
        },
        combine(
            inventoryLotRepository.observeAllOpenLots(),
            dividendRepository.observeAll(),
            stockSplitRepository.observeAllSplits(),
            pledgeRepository.observeAllLoans(),
            pledgeRepository.observeAllEvents(),
        ) { openLots, allDividends, allSplits, pledgeLoans, pledgeEvents ->
            PledgeAndLotBundle(
                openLots = openLots,
                allDividends = allDividends,
                allSplits = allSplits,
                pledgeLoans = pledgeLoans,
                pledgeEvents = pledgeEvents,
            )
        },
        combine(
            creditLoanRepository.observeAllLoans(),
            creditLoanRepository.observeAllPayments(),
        ) { creditLoans, creditPayments ->
            creditLoans to creditPayments
        },
        combine(
            recurringScheduleRepository.observeAllSchedules(),
            recurringScheduleRepository.observePendingOccurrences(),
        ) { schedules, pendingOccurrences ->
            schedules to pendingOccurrences
        },
    ) { left, right, credit, recurring ->
        HomeDataBundle(
            accounts = left.first,
            allCashFlows = left.second,
            allTransactions = left.third,
            openLots = right.openLots,
            allDividends = right.allDividends,
            allSplits = right.allSplits,
            pledgeLoans = right.pledgeLoans,
            pledgeEvents = right.pledgeEvents,
            creditLoans = credit.first,
            creditPayments = credit.second,
            recurringSchedules = recurring.first,
            pendingOccurrences = recurring.second,
        )
    }

    // 第一階段：只依賴帳本、報價與偏好設定，不隨 refreshState.isRefreshing 切換重複計算
    private val portfolioStateFlow: Flow<HomePortfolioSnapshot> = combine(
        baseDataFlow,
        stockQuoteRepository.observeAllQuotes(),
        userPreferencesRepository.preferencesFlow,
    ) { bundle, quotes, prefs ->
        val today = LocalDate.now()
        val quoteMap = quotes.associateBy { it.symbol.trim().uppercase() }
        val currentPriceMap = quotes.associate { it.symbol.trim().uppercase() to it.lastPrice }

        val cashFlowsByAccount = bundle.allCashFlows.groupBy { it.accountId }
        val txsByAccount = bundle.allTransactions.groupBy { it.accountId }
        val txsById = bundle.allTransactions.associateBy { it.id }
        val lotsByAccount = bundle.openLots.groupBy { it.accountId }
        val dividendsByAccount = bundle.allDividends.groupBy { it.accountId }
        val loansByAccount = bundle.pledgeLoans.groupBy { it.accountId }
        val eventsByLoan = bundle.pledgeEvents.groupBy { it.loanId }
        val creditLoansByAccount = bundle.creditLoans.filter { it.depositAccountId != null }.groupBy { it.depositAccountId!! }
        val creditPaymentsByLoan = bundle.creditPayments.groupBy { it.loanId }

        val accountCards = bundle.accounts.map { account ->
            val accountLoans = loansByAccount[account.id].orEmpty()
            val accountEvents = accountLoans.flatMap { eventsByLoan[it.id].orEmpty() }
            val accountCreditLoans = creditLoansByAccount[account.id].orEmpty()
            val accountCreditPayments = accountCreditLoans.flatMap { creditPaymentsByLoan[it.id].orEmpty() }
            val accountLots = lotsByAccount[account.id].orEmpty()
            val metrics = calculateAccountMetricsUseCase.calculate(
                account = account,
                data = AccountLedgerData(
                    cashFlows = cashFlowsByAccount[account.id].orEmpty(),
                    transactions = txsByAccount[account.id].orEmpty(),
                    openLots = accountLots,
                    dividends = dividendsByAccount[account.id].orEmpty(),
                    splits = bundle.allSplits,
                    pledgeLoans = accountLoans,
                    pledgeEvents = accountEvents,
                    creditLoans = accountCreditLoans,
                    creditPayments = accountCreditPayments,
                ),
                currentPrices = currentPriceMap,
                valuationDate = today,
                prefs = prefs,
            )
            val todayPnl = calculateAccountTodayPnl(
                accountLots = accountLots,
                openLotTxsById = txsById,
                allSplits = bundle.allSplits,
                quoteMap = quoteMap,
                asOfDate = today,
                applyStockSplitUseCase = applyStockSplitUseCase,
            )
            AccountCardUiModel(
                account = account,
                metrics = metrics,
                todayPnl = todayPnl,
            )
        }

        val includedCards = accountCards.filter { it.account.includeInSummary }
        val accountsNetAssetValue = includedCards.fold(BigDecimal.ZERO) { acc, item ->
            acc.add(item.metrics.netAssetValue)
        }
        val accountsLiabilities = includedCards.fold(BigDecimal.ZERO) { acc, item ->
            acc.add(item.metrics.totalLiabilities)
        }
        // D4：未指定撥入帳戶之信貸僅於全資產層扣除淨資產並計入總負債，不影響投資組合報酬率
        val unassignedCreditLoans = bundle.creditLoans.filter { it.depositAccountId == null }
        val unassignedCreditPayments = unassignedCreditLoans.flatMap { creditPaymentsByLoan[it.id].orEmpty() }
        val unassignedCreditOutstanding = LiabilityMath.creditLoanOutstanding(
            loans = unassignedCreditLoans,
            payments = unassignedCreditPayments,
            asOfDate = today,
        )
        val totalPresentValue = accountsNetAssetValue.subtract(unassignedCreditOutstanding)
        val totalLiabilities = accountsLiabilities.add(unassignedCreditOutstanding)
        val totalInvestedCapital = includedCards.fold(BigDecimal.ZERO) { acc, item ->
            acc.add(item.metrics.investedCapital)
        }
        val totalWithdrawnProfit = includedCards.fold(BigDecimal.ZERO) { acc, item ->
            acc.add(item.metrics.withdrawnProfit)
        }
        val totalTodayPnl = includedCards.fold(BigDecimal.ZERO) { acc, item ->
            acc.add(item.todayPnl)
        }
        val totalStockValue = includedCards.fold(BigDecimal.ZERO) { acc, item ->
            acc.add(item.metrics.stockMarketValue)
        }
        val totalPnl = accountsNetAssetValue.add(totalWithdrawnProfit).subtract(totalInvestedCapital)
        val totalReturnRatePercent = if (totalInvestedCapital > BigDecimal.ZERO) {
            totalPnl.multiply(FinancialConstants.HUNDRED)
                .divide(totalInvestedCapital, 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }
        val prevDayStockValue = totalStockValue.subtract(totalTodayPnl)
        val todayPnlPercent = if (prevDayStockValue > BigDecimal.ZERO) {
            totalTodayPnl.multiply(FinancialConstants.HUNDRED)
                .divide(prevDayStockValue, 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }

        // 彙總所有計入帳戶的外部現金流求解全體 XIRR（沿用同一份已載入資料，不查詢 DB）
        val aggregatedXirr = if (includedCards.isNotEmpty() && accountsNetAssetValue > BigDecimal.ZERO) {
            val allFlows = buildList {
                for (card in includedCards) {
                    val acc = card.account
                    val accLoans = loansByAccount[acc.id].orEmpty()
                    val accLoanIds = accLoans.map { it.id }.toSet()
                    val accEvents = accLoans
                        .flatMap { eventsByLoan[it.id].orEmpty() }
                        .filter { !it.date.isAfter(today) }
                    val accCreditLoans = creditLoansByAccount[acc.id].orEmpty()
                    val accCreditPayments = accCreditLoans
                        .flatMap { creditPaymentsByLoan[it.id].orEmpty() }
                        .filter { !it.paidDate.isAfter(today) }
                    val accCashFlows = cashFlowsByAccount[acc.id].orEmpty()
                        .filter { !it.date.isAfter(today) }
                    ExternalCashFlowBuilder.buildForAccount(
                        account = acc,
                        cashFlows = accCashFlows,
                        pledgeEvents = accEvents,
                        accountLoanIds = accLoanIds,
                        creditLoans = accCreditLoans,
                        creditPayments = accCreditPayments,
                    ).forEach { add(it.toDatedCashFlow()) }
                }
                add(DatedCashFlow(today, accountsNetAssetValue))
            }
            XirrCalculator.calculateXirrPercent(allFlows)
        } else {
            BigDecimal.ZERO
        }

        // 本月預估股利（依除權息日或發放日落於當月）
        val currentMonth = YearMonth.from(today)
        val monthlyDividends = bundle.allDividends.filter { div ->
            YearMonth.from(div.payDate) == currentMonth || YearMonth.from(div.exDate) == currentMonth
        }
        val estCashTotal = monthlyDividends.fold(BigDecimal.ZERO) { acc, div ->
            acc.add(div.netCash)
        }
        val estStockTotal = monthlyDividends.fold(BigDecimal.ZERO) { acc, div ->
            val calc = calculateDividendNhiUseCase(
                heldShares = div.heldShares,
                cashPerShare = div.cashPerShare,
                stockPerShare = div.stockPerShare,
                remittanceFee = div.remittanceFee,
                overrideNhiFee = div.nhiFee,
            )
            acc.add(calc.stockSharesReceived)
        }

        val primaryDividendAccountId = monthlyDividends
            .groupBy { it.accountId }
            .mapValues { (_, list) -> list.fold(BigDecimal.ZERO) { acc, div -> acc.add(div.netCash) } }
            .entries
            .sortedWith(compareByDescending<Map.Entry<Long, BigDecimal>> { it.value }.thenBy { it.key })
            .firstOrNull()
            ?.key

        val hasPledgeLiabilities = includedCards.any { it.metrics.pledgeLoanOutstanding.signum() > 0 }
        val hasCreditLiabilities = includedCards.any { it.metrics.creditLoanOutstanding.signum() > 0 } ||
            unassignedCreditOutstanding.signum() > 0
        val marginLiabilityAccountId = includedCards
            .filter { it.metrics.marginLoanOutstanding.signum() > 0 }
            .maxByOrNull { it.metrics.marginLoanOutstanding }
            ?.account
            ?.id
        val liabilityTypeCount = listOf(
            hasPledgeLiabilities,
            hasCreditLiabilities,
            marginLiabilityAccountId != null,
        ).count { it }
        val liabilityRoute = when {
            totalLiabilities.signum() <= 0 || liabilityTypeCount == 0 -> HomeLiabilityRoute.None
            liabilityTypeCount > 1 -> HomeLiabilityRoute.Mixed(
                hasPledge = hasPledgeLiabilities,
                hasCredit = hasCreditLiabilities,
                marginAccountId = marginLiabilityAccountId,
            )
            hasPledgeLiabilities -> HomeLiabilityRoute.PledgeOverview
            hasCreditLiabilities -> HomeLiabilityRoute.CreditLoanManage
            marginLiabilityAccountId != null -> HomeLiabilityRoute.AccountMargin(marginLiabilityAccountId)
            else -> HomeLiabilityRoute.None
        }

        val accountsById = bundle.accounts.associateBy { it.id }
        val pendingDcaItems = recurringScheduleCalculator.buildPendingDcaItems(
            schedules = bundle.recurringSchedules,
            occurrences = bundle.pendingOccurrences,
            accountsById = accountsById,
            quotesBySymbol = quoteMap,
            feeRoundingMode = prefs.feeRoundingMode,
            today = today,
        )

        val accountNameMap = bundle.accounts.associate { it.id to it.name }
        val recentUi = bundle.allTransactions
            .sortedWith(compareByDescending<Transaction> { it.date }.thenByDescending { it.id })
            .take(5)
            .map { tx ->
                RecentTransactionUiModel(
                    id = tx.id,
                    accountId = tx.accountId,
                    accountName = accountNameMap[tx.accountId].orEmpty(),
                    stockSymbol = tx.stockSymbol,
                    stockName = tx.stockName,
                    tradeType = tx.tradeType,
                    shares = tx.shares,
                    price = tx.price,
                    netAmount = tx.netAmount,
                    date = tx.date,
                )
            }

        val marginThresholds = prefs.diagnosticThresholds
        val marginAlertAccounts = accountCards
            .mapNotNull { card ->
                val m = card.metrics
                if (!m.hasMarginOrShortPosition) return@mapNotNull null
                val riskLevel = LiabilityMath.classifyMarginRiskLevel(
                    hasPosition = true,
                    maintenanceRatioPercent = m.maintenanceRatioPercent,
                    missingQuoteSymbols = m.missingQuoteSymbols,
                    warningRatioPercent = marginThresholds.marginMaintenanceWarningPercent,
                    callRatioPercent = marginThresholds.marginMaintenanceCallPercent,
                )
                if (riskLevel == PledgeRiskLevel.SAFE) return@mapNotNull null
                MarginAlertAccountUiModel(
                    accountId = card.account.id,
                    accountName = card.account.name,
                    maintenanceRatioPercent = m.maintenanceRatioPercent,
                    riskLevel = riskLevel,
                    warningRatioPercent = marginThresholds.marginMaintenanceWarningPercent,
                    callRatioPercent = marginThresholds.marginMaintenanceCallPercent,
                    missingQuoteSymbols = m.missingQuoteSymbols,
                )
            }
            .sortedWith(
                compareByDescending<MarginAlertAccountUiModel> { it.riskLevel == PledgeRiskLevel.CALL }
                    .thenBy { it.maintenanceRatioPercent ?: BigDecimal.ZERO }
                    .thenBy { it.accountId },
            )

        HomePortfolioSnapshot(
            summary = HomeSummaryUiModel(
                includedAccountCount = includedCards.size,
                totalPresentValue = totalPresentValue,
                totalInvestedCapital = totalInvestedCapital,
                totalLiabilities = totalLiabilities,
                liabilityRoute = liabilityRoute,
                todayPnl = totalTodayPnl,
                todayPnlPercent = todayPnlPercent,
                totalPnl = totalPnl,
                totalReturnRatePercent = totalReturnRatePercent,
                annualizedXirrPercent = aggregatedXirr,
                showAnnualizedReturn = prefs.showHomeAnnualizedReturn,
            ),
            accounts = accountCards,
            marginAlertAccounts = marginAlertAccounts,
            monthlyDividend = MonthlyDividendEstimateUiModel(
                yearMonthLabel = currentMonth.format(DateTimeFormatter.ofPattern("yyyy/MM")),
                recordCount = monthlyDividends.size,
                estimatedCashTotal = estCashTotal,
                estimatedStockSharesTotal = estStockTotal,
                primaryAccountId = primaryDividendAccountId,
            ),
            recentTransactions = recentUi,
            pendingDcaItems = pendingDcaItems,
            isPrivacyMode = prefs.privacyMaskEnabled,
            themeMode = prefs.themeMode,
            quoteMaxUpdatedMillis = quotes.maxOfOrNull { it.updatedAtEpochMillis }?.takeIf { it > 0L },
        )
    }.flowOn(Dispatchers.Default)

    // 第二階段：僅將輕量的刷新與錯誤狀態合併到畫面狀態，不觸發帳務重算
    val uiState: StateFlow<HomeUiState> = combine(
        portfolioStateFlow,
        refreshStateFlow,
        actionErrorState,
        isUserRefreshingState,
    ) { snapshot, quoteRefresh, errorMsg, isUserRefreshing ->
        HomeUiState(
            isLoading = false,
            summary = snapshot.summary,
            accounts = snapshot.accounts,
            marginAlertAccounts = snapshot.marginAlertAccounts,
            monthlyDividend = snapshot.monthlyDividend,
            recentTransactions = snapshot.recentTransactions,
            pendingDcaItems = snapshot.pendingDcaItems,
            isPrivacyMode = snapshot.isPrivacyMode,
            themeMode = snapshot.themeMode,
            isRefreshingQuotes = quoteRefresh.isRefreshing,
            isUserRefreshing = isUserRefreshing,
            lastQuoteUpdatedMillis = quoteRefresh.lastUpdatedEpochMillis
                ?: snapshot.quoteMaxUpdatedMillis,
            isIntradayQuote = quoteRefresh.isIntradaySource,
            errorMessage = errorMsg,
        )
    }.catch { e ->
        if (e is CancellationException) throw e
        emit(
            HomeUiState(
                isLoading = false,
                errorMessage = e.message ?: "載入首頁資料時發生錯誤",
            ),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HomeUiState(),
    )

    fun togglePrivacyMode() {
        launchCatching {
            userPreferencesRepository.togglePrivacyMask()
        }
    }

    fun toggleThemeMode(currentlyDark: Boolean? = null) {
        launchCatching {
            if (currentlyDark != null) {
                userPreferencesRepository.setThemeMode(
                    if (currentlyDark) tw.com.investlife.domain.model.ThemeMode.LIGHT
                    else tw.com.investlife.domain.model.ThemeMode.DARK,
                )
            } else {
                userPreferencesRepository.toggleThemeMode()
            }
        }
    }

    fun toggleIncludeInSummary(account: Account) {
        launchCatching {
            accountRepository.upsertAccount(account.copy(includeInSummary = !account.includeInSummary))
        }
    }

    fun deleteAccount(accountId: Long) {
        launchCatching {
            accountRepository.deleteAccountById(accountId)
        }
    }

    fun clearErrorMessage() {
        actionErrorState.value = null
    }

    fun refreshQuotesNow() {
        launchCatching {
            twseClosingSyncService?.refreshQuotesSmartly(force = true)
        }
    }

    fun refreshQuotesFromPull() {
        launchCatching {
            isUserRefreshingState.value = true
            try {
                twseClosingSyncService?.refreshQuotesSmartly(force = true)
            } finally {
                isUserRefreshingState.value = false
            }
        }
    }

    fun skipPendingDca(scheduleId: Long, dueDate: LocalDate) {
        launchCatching {
            recurringScheduleRepository.updateOccurrenceStatus(
                scheduleId = scheduleId,
                dueDate = dueDate,
                status = RecurringOccurrenceStatus.SKIPPED,
                resultRefId = null,
            )
        }
    }

    private fun launchCatching(block: suspend () -> Unit) {
        viewModelScope.launchCatching(
            onError = { e -> actionErrorState.value = e.message ?: "操作失敗，請稍後再試" },
        ) {
            block()
        }
    }

    private data class PledgeAndLotBundle(
        val openLots: List<InventoryLot>,
        val allDividends: List<Dividend>,
        val allSplits: List<StockSplit>,
        val pledgeLoans: List<PledgeLoan>,
        val pledgeEvents: List<PledgeLoanEvent>,
    )

    private data class HomeDataBundle(
        val accounts: List<Account>,
        val allCashFlows: List<CashFlow>,
        val allTransactions: List<Transaction>,
        val openLots: List<InventoryLot>,
        val allDividends: List<Dividend>,
        val allSplits: List<StockSplit>,
        val pledgeLoans: List<PledgeLoan>,
        val pledgeEvents: List<PledgeLoanEvent>,
        val creditLoans: List<CreditLoan>,
        val creditPayments: List<CreditLoanPayment>,
        val recurringSchedules: List<RecurringSchedule> = emptyList(),
        val pendingOccurrences: List<RecurringOccurrence> = emptyList(),
    )

    private data class HomePortfolioSnapshot(
        val summary: HomeSummaryUiModel,
        val accounts: List<AccountCardUiModel>,
        val marginAlertAccounts: List<MarginAlertAccountUiModel> = emptyList(),
        val monthlyDividend: MonthlyDividendEstimateUiModel,
        val recentTransactions: List<RecentTransactionUiModel>,
        val pendingDcaItems: List<PendingDcaItem> = emptyList(),
        val isPrivacyMode: Boolean,
        val themeMode: tw.com.investlife.domain.model.ThemeMode,
        val quoteMaxUpdatedMillis: Long?,
    )

    companion object {
        internal fun calculateAccountTodayPnl(
            accountLots: List<InventoryLot>,
            openLotTxsById: Map<Long, Transaction>,
            allSplits: List<StockSplit>,
            quoteMap: Map<String, StockQuote>,
            asOfDate: LocalDate,
            applyStockSplitUseCase: ApplyStockSplitUseCase,
        ): BigDecimal {
            if (accountLots.isEmpty()) return BigDecimal.ZERO
            val (longLots, shortLots) = ApplyStockSplitUseCase.partitionLongShort(accountLots, openLotTxsById)
            val longHoldings = applyStockSplitUseCase.adjustHoldings(
                lots = longLots,
                allSplits = allSplits,
                asOfDate = asOfDate,
            )
            val shortHoldings = applyStockSplitUseCase.adjustHoldings(
                lots = shortLots,
                allSplits = allSplits,
                asOfDate = asOfDate,
            )
            val longTodayPnl = longHoldings.fold(BigDecimal.ZERO) { acc, holding ->
                val dailyChange = quoteMap[holding.stockSymbol.trim().uppercase()]?.changeAmount ?: BigDecimal.ZERO
                acc.add(holding.totalShares.multiply(dailyChange).setScale(0, RoundingMode.HALF_UP))
            }
            val shortTodayPnl = shortHoldings.fold(BigDecimal.ZERO) { acc, holding ->
                val dailyChange = quoteMap[holding.stockSymbol.trim().uppercase()]?.changeAmount ?: BigDecimal.ZERO
                acc.add(holding.totalShares.multiply(dailyChange).setScale(0, RoundingMode.HALF_UP).negate())
            }
            return longTodayPnl.add(shortTodayPnl)
        }
    }
}
