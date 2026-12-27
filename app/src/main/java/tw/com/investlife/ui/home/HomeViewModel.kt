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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import tw.com.investlife.data.remote.QuoteRefreshState
import tw.com.investlife.data.remote.TwseClosingSyncService
import tw.com.investlife.domain.math.DatedCashFlow
import tw.com.investlife.domain.math.XirrCalculator
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.model.toReferencePrices
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.LedgerRepository
import tw.com.investlife.domain.repository.NoOpRecurringScheduleRepository
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.AccountLedgerData
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.CalculateTodayPnlUseCase
import tw.com.investlife.domain.usecase.DeleteAccountUseCase
import tw.com.investlife.domain.usecase.ExternalCashFlowBuilder
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.domain.usecase.PendingDcaItem
import tw.com.investlife.domain.usecase.RecurringScheduleCalculator
import tw.com.investlife.util.launchCatching
import tw.com.investlife.util.toUserMessage
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import javax.inject.Inject

@HiltViewModel
class HomeViewModel private constructor(
    private val accountRepository: AccountRepository,
    ledgerRepository: LedgerRepository,
    stockQuoteRepository: StockQuoteRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
    private val twseClosingSyncService: TwseClosingSyncService?,
    refreshStateFlow: Flow<QuoteRefreshState>,
    private val recurringScheduleRepository: RecurringScheduleRepository = NoOpRecurringScheduleRepository,
    private val recurringScheduleCalculator: RecurringScheduleCalculator = RecurringScheduleCalculator(),
    private val deleteAccountUseCase: DeleteAccountUseCase,
) : ViewModel() {

    @Inject
    constructor(
        accountRepository: AccountRepository,
        ledgerRepository: LedgerRepository,
        stockQuoteRepository: StockQuoteRepository,
        recurringScheduleRepository: RecurringScheduleRepository,
        userPreferencesRepository: UserPreferencesRepository,
        calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
        applyStockSplitUseCase: ApplyStockSplitUseCase,
        calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
        recurringScheduleCalculator: RecurringScheduleCalculator,
        twseClosingSyncService: TwseClosingSyncService,
        deleteAccountUseCase: DeleteAccountUseCase,
    ) : this(
        accountRepository = accountRepository,
        ledgerRepository = ledgerRepository,
        stockQuoteRepository = stockQuoteRepository,
        userPreferencesRepository = userPreferencesRepository,
        calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
        applyStockSplitUseCase = applyStockSplitUseCase,
        calculateDividendNhiUseCase = calculateDividendNhiUseCase,
        twseClosingSyncService = twseClosingSyncService,
        refreshStateFlow = twseClosingSyncService.refreshState,
        recurringScheduleRepository = recurringScheduleRepository,
        recurringScheduleCalculator = recurringScheduleCalculator,
        deleteAccountUseCase = deleteAccountUseCase,
    )

    internal constructor(
        accountRepository: AccountRepository,
        ledgerRepository: LedgerRepository,
        stockQuoteRepository: StockQuoteRepository,
        userPreferencesRepository: UserPreferencesRepository,
        calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
        applyStockSplitUseCase: ApplyStockSplitUseCase,
        calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
        refreshStateFlow: Flow<QuoteRefreshState> = MutableStateFlow(QuoteRefreshState()),
        recurringScheduleRepository: RecurringScheduleRepository = NoOpRecurringScheduleRepository,
        recurringScheduleCalculator: RecurringScheduleCalculator = RecurringScheduleCalculator(),
        deleteAccountUseCase: DeleteAccountUseCase,
    ) : this(
        accountRepository = accountRepository,
        ledgerRepository = ledgerRepository,
        stockQuoteRepository = stockQuoteRepository,
        userPreferencesRepository = userPreferencesRepository,
        calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
        applyStockSplitUseCase = applyStockSplitUseCase,
        calculateDividendNhiUseCase = calculateDividendNhiUseCase,
        twseClosingSyncService = null,
        refreshStateFlow = refreshStateFlow,
        recurringScheduleRepository = recurringScheduleRepository,
        recurringScheduleCalculator = recurringScheduleCalculator,
        deleteAccountUseCase = deleteAccountUseCase,
    )

    private val calculateTodayPnlUseCase = CalculateTodayPnlUseCase(applyStockSplitUseCase)
    private val actionErrorState = MutableStateFlow<String?>(null)
    private val isUserRefreshingState = MutableStateFlow(false)

    // 第一階段：只依賴帳本、報價與偏好設定（不含 privacyMaskEnabled，避免隱藏金額時重算整個首頁）
    private val portfolioStateFlow: Flow<HomePortfolioSnapshot> = combine(
        ledgerRepository.observe(),
        stockQuoteRepository.observeAllQuotes(),
        userPreferencesRepository.preferencesFlow
            .map { it.copy(privacyMaskEnabled = false) }
            .distinctUntilChanged(),
    ) { ledger, quotes, prefs ->
        val today = LocalDate.now(TAIPEI_ZONE)
        val quoteMap = quotes.associateBy { it.symbol.trim().uppercase() }
        val currentPriceMap = quotes.associate { it.symbol.trim().uppercase() to it.lastPrice }
        val referencePrices = quotes.toReferencePrices()

        val cashFlowsByAccount = ledger.cashFlows.groupBy { it.accountId }
        val txsByAccount = ledger.transactions.groupBy { it.accountId }
        val lotsByAccount = ledger.openLots.groupBy { it.accountId }
        val dividendsByAccount = ledger.dividends.groupBy { it.accountId }
        val loansByAccount = ledger.pledgeLoans.groupBy { it.accountId }
        val eventsByLoan = ledger.pledgeEvents.groupBy { it.loanId }
        val creditLoansByAccount = ledger.creditLoans.filter { it.depositAccountId != null }.groupBy { it.depositAccountId!! }
        val creditPaymentsByLoan = ledger.creditPayments.groupBy { it.loanId }

        val todayPnlByAccount = ledger.accounts.associate { account ->
            account.id to calculateTodayPnlUseCase(
                openLots = lotsByAccount[account.id].orEmpty(),
                transactions = txsByAccount[account.id].orEmpty(),
                splits = ledger.splits,
                quotes = quoteMap,
                asOfDate = today,
            ).values
        }
        val accountCards = ledger.accounts.map { account ->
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
                    splits = ledger.splits,
                    pledgeLoans = accountLoans,
                    pledgeEvents = accountEvents,
                    creditLoans = accountCreditLoans,
                    creditPayments = accountCreditPayments,
                ),
                currentPrices = currentPriceMap,
                valuationDate = today,
                prefs = prefs,
                computeXirr = true,
                referencePrices = referencePrices,
            )
            AccountCardUiModel(
                account = account,
                metrics = metrics,
                todayPnl = todayPnlByAccount[account.id].orEmpty()
                    .fold(BigDecimal.ZERO) { acc, item -> acc.add(item.total) },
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
        val unassignedCreditLoans = ledger.creditLoans.filter { it.depositAccountId == null }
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
        val todayPnlBase = includedCards
            .flatMap { todayPnlByAccount[it.account.id].orEmpty() }
            .fold(BigDecimal.ZERO) { acc, item -> acc.add(item.base) }
        val todayPnlPercent = if (todayPnlBase > BigDecimal.ZERO) {
            totalTodayPnl.multiply(FinancialConstants.HUNDRED)
                .divide(todayPnlBase, 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }

        // 彙總所有計入帳戶的外部現金流求解全體 XIRR（沿用同一份已載入資料，不查詢 DB）
        val aggregatedXirrFlows = if (includedCards.isNotEmpty()) {
            buildList {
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
        } else {
            emptyList()
        }

        // 本月預估股利（依除權息日或發放日落於當月）
        val currentMonth = YearMonth.from(today)
        val monthlyDividends = ledger.dividends.filter { div ->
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

        val accountsById = ledger.accounts.associateBy { it.id }
        val pendingDcaItems = recurringScheduleCalculator.buildPendingDcaItems(
            schedules = ledger.recurringSchedules,
            occurrences = ledger.pendingOccurrences,
            accountsById = accountsById,
            quotesBySymbol = quoteMap,
            feeRoundingMode = prefs.feeRoundingMode,
            today = today,
        )

        val accountNameMap = ledger.accounts.associate { it.id to it.name }
        val recentUi = ledger.transactions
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
                annualizedXirrPercent = XirrCalculator.calculateXirrPercent(aggregatedXirrFlows),
                isXirrPeriodTooShort = XirrCalculator.isPeriodTooShort(aggregatedXirrFlows),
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
            quoteDate = quoteRefresh.quoteDate,
            errorMessage = errorMsg,
        )
    }.catch { e ->
        if (e is CancellationException) throw e
        emit(
            HomeUiState(
                isLoading = false,
                errorMessage = e.toUserMessage("載入首頁資料時發生錯誤"),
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
            deleteAccountUseCase(accountId)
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
            recurringScheduleRepository.skipPendingOccurrence(scheduleId, dueDate)
        }
    }

    private fun launchCatching(block: suspend () -> Unit) {
        viewModelScope.launchCatching(
            onError = { e -> actionErrorState.value = e.toUserMessage("操作失敗，請稍後再試") },
        ) {
            block()
        }
    }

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
}
