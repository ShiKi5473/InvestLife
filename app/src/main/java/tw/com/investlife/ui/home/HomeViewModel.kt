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
import tw.com.investlife.data.remote.TwseClosingSyncService
import tw.com.investlife.domain.math.DatedCashFlow
import tw.com.investlife.domain.math.XirrCalculator
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.util.launchCatching
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val accountRepository: AccountRepository,
    private val cashFlowRepository: CashFlowRepository,
    private val transactionRepository: TransactionRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val dividendRepository: DividendRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val stockQuoteRepository: StockQuoteRepository,
    private val pledgeRepository: PledgeRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
    private val twseClosingSyncService: TwseClosingSyncService,
) : ViewModel() {

    private val actionErrorState = MutableStateFlow<String?>(null)
    private val isUserRefreshingState = MutableStateFlow(false)

    private val baseDataFlow: Flow<HomeDataBundle> = combine(
        combine(
            accountRepository.observeAccounts(),
            cashFlowRepository.observeAll(),
            transactionRepository.observeRecent(5),
        ) { accounts, cashFlows, recentTxs ->
            Triple(accounts, cashFlows, recentTxs)
        },
        combine(
            inventoryLotRepository.observeAllOpenLots(),
            dividendRepository.observeAll(),
            stockSplitRepository.observeAllSplits(),
            pledgeRepository.observeAllLoans(),
            pledgeRepository.observeAllEvents(),
        ) { openLots, allDividends, allSplits, _, _ ->
            Triple(openLots, allDividends, allSplits)
        },
    ) { left, right ->
        HomeDataBundle(
            accounts = left.first,
            recentTxs = left.third,
            openLots = right.first,
            allDividends = right.second,
            allSplits = right.third,
        )
    }

    val uiState: StateFlow<HomeUiState> = combine(
        baseDataFlow,
        stockQuoteRepository.observeAllQuotes(),
        userPreferencesRepository.preferencesFlow,
        twseClosingSyncService.refreshState,
        combine(actionErrorState, isUserRefreshingState) { err, userRefreshing -> err to userRefreshing },
    ) { bundle, quotes, prefs, quoteRefresh, (errorMsg, isUserRefreshing) ->
        val today = LocalDate.now()
        val quoteMap = quotes.associateBy { it.symbol.trim().uppercase() }
        val currentPriceMap = quotes.associate { it.symbol.trim().uppercase() to it.lastPrice }
        val openLotTxIds = bundle.openLots.map { it.buyTxId }.distinct()
        val openLotTxsById = if (openLotTxIds.isEmpty()) {
            emptyMap()
        } else {
            transactionRepository.getByIds(openLotTxIds).associateBy { it.id }
        }

        val accountCards = bundle.accounts.mapNotNull { account ->
            val metrics = calculateAccountMetricsUseCase.invokeOrNull(
                accountId = account.id,
                currentPrices = currentPriceMap,
                valuationDate = today,
            ) ?: return@mapNotNull null
            val accountLots = bundle.openLots.filter { it.accountId == account.id }
            val todayPnl = calculateAccountTodayPnl(
                accountLots = accountLots,
                openLotTxsById = openLotTxsById,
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
        val totalPresentValue = includedCards.fold(BigDecimal.ZERO) { acc, item ->
            acc.add(item.metrics.netAssetValue)
        }
        val totalLiabilities = includedCards.fold(BigDecimal.ZERO) { acc, item ->
            acc.add(item.metrics.totalLiabilities)
        }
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
        val totalPnl = totalPresentValue.add(totalWithdrawnProfit).subtract(totalInvestedCapital)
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

        // 彙總所有計入帳戶的現金流求解全體 XIRR
        val aggregatedXirr = if (includedCards.isNotEmpty() && totalPresentValue > BigDecimal.ZERO) {
            val allFlows = buildList {
                for (card in includedCards) {
                    val acc = card.account
                    if (acc.initialCapital.signum() != 0) {
                        add(DatedCashFlow(acc.initialDate, acc.initialCapital.negate()))
                    }
                    val flows = cashFlowRepository.getByAccountUpTo(acc.id, today)
                    for (cf in flows) {
                        val signed = when (cf.type) {
                            CashFlowType.ADD_CAPITAL, CashFlowType.REPLENISH -> cf.amount.negate()
                            CashFlowType.WITHDRAW_CAPITAL, CashFlowType.WITHDRAW_PROFIT -> cf.amount
                        }
                        add(DatedCashFlow(cf.date, signed))
                    }
                }
                add(DatedCashFlow(today, totalPresentValue))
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

        val accountNameMap = bundle.accounts.associate { it.id to it.name }
        val recentUi = bundle.recentTxs.map { tx ->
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

        HomeUiState(
            isLoading = false,
            summary = HomeSummaryUiModel(
                includedAccountCount = includedCards.size,
                totalPresentValue = totalPresentValue,
                totalInvestedCapital = totalInvestedCapital,
                totalLiabilities = totalLiabilities,
                todayPnl = totalTodayPnl,
                todayPnlPercent = todayPnlPercent,
                totalPnl = totalPnl,
                totalReturnRatePercent = totalReturnRatePercent,
                annualizedXirrPercent = aggregatedXirr,
                showAnnualizedReturn = prefs.showHomeAnnualizedReturn,
            ),
            accounts = accountCards,
            monthlyDividend = MonthlyDividendEstimateUiModel(
                yearMonthLabel = currentMonth.format(DateTimeFormatter.ofPattern("yyyy/MM")),
                recordCount = monthlyDividends.size,
                estimatedCashTotal = estCashTotal,
                estimatedStockSharesTotal = estStockTotal,
            ),
            recentTransactions = recentUi,
            isPrivacyMode = prefs.privacyMaskEnabled,
            themeMode = prefs.themeMode,
            isRefreshingQuotes = quoteRefresh.isRefreshing,
            isUserRefreshing = isUserRefreshing,
            lastQuoteUpdatedMillis = quoteRefresh.lastUpdatedEpochMillis
                ?: quotes.maxOfOrNull { it.updatedAtEpochMillis }?.takeIf { it > 0L },
            isIntradayQuote = quoteRefresh.isIntradaySource,
            errorMessage = errorMsg,
        )
    }.flowOn(Dispatchers.Default)
        .catch { e ->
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
            twseClosingSyncService.refreshQuotesSmartly(force = true)
        }
    }

    fun refreshQuotesFromPull() {
        launchCatching {
            isUserRefreshingState.value = true
            try {
                twseClosingSyncService.refreshQuotesSmartly(force = true)
            } finally {
                isUserRefreshingState.value = false
            }
        }
    }

    private fun launchCatching(block: suspend () -> Unit) {
        viewModelScope.launchCatching(
            onError = { e -> actionErrorState.value = e.message ?: "操作失敗，請稍後再試" },
        ) {
            block()
        }
    }

    private data class HomeDataBundle(
        val accounts: List<Account>,
        val recentTxs: List<Transaction>,
        val openLots: List<InventoryLot>,
        val allDividends: List<tw.com.investlife.domain.model.Dividend>,
        val allSplits: List<StockSplit>,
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
