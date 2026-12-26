package tw.com.investlife.ui.account.detail

import tw.com.investlife.data.remote.QuoteRefreshState
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AdjustedHoldingSummary
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.CalculateTodayPnlUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.domain.usecase.PendingDcaItem
import tw.com.investlife.domain.usecase.RecurringScheduleCalculator
import tw.com.investlife.domain.usecase.StockSymbolClassifier
import tw.com.investlife.domain.usecase.SymbolTodayPnl
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

internal data class DetailControlState(
    val selectedTab: AccountDetailTab = AccountDetailTab.INVENTORY,
    val dateRangeFilter: DateRangeFilter = DateRangeFilter.ALL,
    val selectedStockSymbols: Set<String> = emptySet(),
    val cashFlowSort: CashFlowSortOption = CashFlowSortOption.DATE_DESC,
    val holdingSortField: HoldingSortField = HoldingSortField.MANUAL,
    val holdingSortDirection: SortDirection = SortDirection.ASC,
    val realizedSort: RealizedSortOption = RealizedSortOption.LATEST_DESC,
    val dividendSort: DividendSortOption = DividendSortOption.PAY_DATE_DESC,
)

internal data class AccountLedgerBundle(
    val account: Account?,
    val cashFlows: List<CashFlow>,
    val transactions: List<Transaction>,
    val openLots: List<InventoryLot>,
    val matches: List<TradeLotMatch>,
)

internal data class MarketAndConfigBundle(
    val dividends: List<Dividend>,
    val splits: List<StockSplit>,
    val quotes: List<StockQuote>,
    val prefs: AppPreferences,
)

internal data class AccountPledgeBundle(
    val loans: List<PledgeLoan>,
    val collaterals: List<PledgeCollateral>,
    val events: List<PledgeLoanEvent>,
)

internal data class AccountRecurringBundle(
    val schedules: List<RecurringSchedule>,
    val pendingOccurrences: List<RecurringOccurrence>,
)

internal data class DetailLightState(
    val ctrl: DetailControlState,
    val err: String?,
    val isUserRefreshing: Boolean,
    val quoteRefresh: QuoteRefreshState,
    val autoOpenTarget: Pair<Long, LocalDate>?,
)

/** 第一階段（重運算）輸出：只在帳本、報價、配息、分割、質押、排程或非隱私偏好改變時重算。 */
internal data class AccountDetailSnapshot(
    val account: Account?,
    val today: LocalDate,
    val availableStocks: List<StockFilterOption> = emptyList(),
    val recentTenStocks: List<StockFilterOption> = emptyList(),
    val stockDirectory: List<StockSuggestionUiModel> = emptyList(),
    val nameBySymbol: Map<String, String> = emptyMap(),
    val totalDeposited: BigDecimal = BigDecimal.ZERO,
    val totalWithdrawn: BigDecimal = BigDecimal.ZERO,
    val cashBalance: BigDecimal = BigDecimal.ZERO,
    val investedCapital: BigDecimal = BigDecimal.ZERO,
    val withdrawableProfit: BigDecimal = BigDecimal.ZERO,
    val rawWithdrawableProfit: BigDecimal = BigDecimal.ZERO,
    val pledgeLoanOutstanding: BigDecimal = BigDecimal.ZERO,
    val marginLoanOutstanding: BigDecimal = BigDecimal.ZERO,
    val marginMaintenance: MarginMaintenanceUiModel? = null,
    val cashFlows: List<CashFlow> = emptyList(),
    val rawHoldings: List<InventoryHoldingUiModel> = emptyList(),
    val rawShortHoldings: List<InventoryHoldingUiModel> = emptyList(),
    val todayPnlBySymbol: Map<String, SymbolTodayPnl> = emptyMap(),
    val marketDate: LocalDate = today,
    val matches: List<TradeLotMatch> = emptyList(),
    val closeTxTypeById: Map<Long, TradeType> = emptyMap(),
    val paidDividends: List<Dividend> = emptyList(),
    val soldPortionByDividendId: Map<Long, BigDecimal> = emptyMap(),
    val openLongLots: List<InventoryLot> = emptyList(),
    val splits: List<StockSplit> = emptyList(),
    val transactions: List<Transaction> = emptyList(),
    val allDividendItems: List<DividendItemUiModel> = emptyList(),
    val sellableHoldings: List<SellableHoldingOption> = emptyList(),
    val pledgeTab: PledgeTabState = PledgeTabState(),
    val pledgeableHoldings: List<PledgeableHoldingOption> = emptyList(),
    val pendingDcaItems: List<PendingDcaItem> = emptyList(),
    val pinInventorySummaryBar: Boolean = true,
    val manualLotSelectionEnabled: Boolean = false,
    val feeRoundingMode: FeeRoundingMode = FeeRoundingMode.FLOOR,
    val adjustCostWithDividendInventory: Boolean = false,
    val adjustCostWithDividendRealized: Boolean = false,
    val fallbackQuoteUpdatedMillis: Long? = null,
)

/**
 * 帳戶明細的純計算核心（V6）：
 * - [buildSnapshot]：執行所有資料庫／財務重計算，只在帳本與市場資料變更時呼叫。
 * - [projectUiState]：純記憶體篩選與排序，切換分頁、排序、篩選、錯誤狀態時零重算、零 DB 讀取。
 */
internal class AccountDetailStateCalculator(
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    private val calculateTodayPnlUseCase: CalculateTodayPnlUseCase,
    private val calculateTradeCostUseCase: CalculateTradeCostUseCase,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val allocateDividendUseCase: AllocateDividendUseCase,
    private val calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
    private val calculatePledgeStatusUseCase: CalculatePledgeStatusUseCase,
    private val recurringScheduleCalculator: RecurringScheduleCalculator,
) {
    suspend fun buildSnapshot(
        ledger: AccountLedgerBundle,
        market: MarketAndConfigBundle,
        pledgeBundle: AccountPledgeBundle,
        recurringBundle: AccountRecurringBundle,
        baseDirectory: List<StockSuggestionUiModel>,
        today: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
    ): AccountDetailSnapshot {
        val account = ledger.account ?: return AccountDetailSnapshot(account = null, today = today)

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

        val nameBySymbol = buildMap<String, String> {
            ledger.transactions.forEach { put(it.stockSymbol, it.stockName) }
            market.dividends.forEach { if (it.stockName.isNotBlank()) putIfAbsent(it.stockSymbol, it.stockName) }
            market.quotes.forEach { if (it.name.isNotBlank()) putIfAbsent(it.symbol, it.name) }
        }
        val accountSymbolNames = buildMap<String, String> {
            ledger.transactions.forEach { tx ->
                val sym = tx.stockSymbol.trim().uppercase()
                if (sym.isEmpty()) return@forEach
                val candidate = tx.stockName.trim().ifBlank { quotesByNormalizedSymbol[sym]?.name.orEmpty() }
                if (sym !in this || candidate.isNotBlank()) {
                    put(sym, candidate)
                }
            }
            market.dividends.forEach { div ->
                val sym = div.stockSymbol.trim().uppercase()
                if (sym.isEmpty()) return@forEach
                val candidate = div.stockName.trim().ifBlank { quotesByNormalizedSymbol[sym]?.name.orEmpty() }
                if (sym !in this || (this[sym].isNullOrBlank() && candidate.isNotBlank())) {
                    put(sym, candidate)
                }
            }
        }

        val availableStocks = accountSymbolNames.entries
            .sortedBy { it.key }
            .map { StockFilterOption(it.key, it.value) }

        val recentTenStocks = ledger.transactions
            .sortedWith(compareByDescending<Transaction> { it.date }.thenByDescending { it.id })
            .distinctBy { it.stockSymbol }
            .take(10)
            .map { StockFilterOption(it.stockSymbol, it.stockName) }

        // 總存入含開戶本金，不會小於自有本金
        val totalDeposited = ledger.cashFlows
            .filter { it.type == CashFlowType.ADD_CAPITAL || it.type == CashFlowType.REPLENISH }
            .fold(account.initialCapital) { acc, cf -> acc.add(cf.amount) }
        val totalWithdrawn = ledger.cashFlows
            .filter { it.type == CashFlowType.WITHDRAW_PROFIT || it.type == CashFlowType.WITHDRAW_CAPITAL }
            .fold(BigDecimal.ZERO) { acc, cf -> acc.add(cf.amount) }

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

        val referencePrices = quoteMap.values
            .filter { it.lastPrice.signum() > 0 }
            .associate { it.symbol.trim().uppercase() to ((it.quoteDate ?: today) to it.lastPrice) }

        val adjustedSummaries = applyStockSplitUseCase.adjustHoldings(
            lots = openLongLots,
            allSplits = market.splits,
            transactions = ledger.transactions,
            asOfDate = today,
            receivedDividendsBySymbol = divAllocation.inventoryPortionBySymbol,
            adjustCostWithDividendInventory = prefs.adjustCostWithDividendInventory,
            referencePrices = referencePrices,
        )
        val adjustedShortSummaries = applyStockSplitUseCase.adjustHoldings(
            lots = openShortLots,
            allSplits = market.splits,
            transactions = ledger.transactions,
            asOfDate = today,
            adjustCostWithDividendInventory = false,
            referencePrices = referencePrices,
        )

        val effectiveUnrealizedDiscount = if (prefs.includeFeeDiscountInUnrealized) {
            account.feeDiscount
        } else {
            BigDecimal.ONE
        }

        val rawHoldings = adjustedSummaries.map { summary ->
            val quote = quoteMap[summary.stockSymbol]
            val currentPrice = quote?.lastPrice ?: summary.averageUnitCost.max(BigDecimal.ZERO)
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
                dailyChangeAmount = quote?.changeAmount ?: BigDecimal.ZERO,
                dailyChangePercent = quote?.changePercent ?: BigDecimal.ZERO,
                dividendYieldPercent = quote?.dividendYieldPercent ?: BigDecimal.ZERO,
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
                dailyChangeAmount = quote?.changeAmount ?: BigDecimal.ZERO,
                dailyChangePercent = quote?.changePercent ?: BigDecimal.ZERO,
                dividendYieldPercent = quote?.dividendYieldPercent ?: BigDecimal.ZERO,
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

        val marketDate = CalculateTodayPnlUseCase.marketDate(market.quotes, today)
        val accountPendingDcaItems = recurringScheduleCalculator.buildPendingDcaItems(
            schedules = recurringBundle.schedules.filter { it.targetId == account.id },
            occurrences = recurringBundle.pendingOccurrences,
            accountsById = mapOf(account.id to account),
            quotesBySymbol = quotesByNormalizedSymbol,
            feeRoundingMode = prefs.feeRoundingMode,
            today = today,
        )

        val closeTxTypeById = ledger.transactions.associate { it.id to it.tradeType }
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
                val quote = quoteMap[first.stockSymbol]?.takeIf { it.lastPrice.signum() > 0 }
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
                    latestQuoteDate = quote?.let { it.quoteDate ?: today },
                    latestQuotePrice = quote?.lastPrice,
                )
            }
            .sortedByDescending { it.latestTradeDate }

        val allDividendItems = market.dividends.map { div ->
            val calc = calculateDividendNhiUseCase(
                heldShares = div.heldShares,
                cashPerShare = div.cashPerShare,
                stockPerShare = div.stockPerShare,
                remittanceFee = div.remittanceFee,
                overrideNhiFee = div.nhiFee,
            )
            DividendItemUiModel(dividend = div, stockSharesReceived = calc.stockSharesReceived)
        }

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
            referencePrices = referencePrices,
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

        return AccountDetailSnapshot(
            account = account,
            today = today,
            availableStocks = availableStocks,
            recentTenStocks = recentTenStocks,
            stockDirectory = stockDirectory,
            nameBySymbol = nameBySymbol,
            totalDeposited = totalDeposited,
            totalWithdrawn = totalWithdrawn,
            cashBalance = metrics.cashBalance,
            investedCapital = metrics.investedCapital,
            withdrawableProfit = metrics.withdrawableProfit,
            rawWithdrawableProfit = rawWithdrawableProfit,
            pledgeLoanOutstanding = metrics.pledgeLoanOutstanding,
            marginLoanOutstanding = metrics.marginLoanOutstanding,
            marginMaintenance = marginMaintenance,
            cashFlows = ledger.cashFlows,
            rawHoldings = rawHoldings,
            rawShortHoldings = rawShortHoldings,
            todayPnlBySymbol = todayPnlBySymbol,
            marketDate = marketDate,
            matches = ledger.matches,
            closeTxTypeById = closeTxTypeById,
            paidDividends = paidDividends,
            soldPortionByDividendId = divAllocation.soldPortionByDividendId,
            openLongLots = openLongLots,
            splits = market.splits,
            transactions = ledger.transactions,
            allDividendItems = allDividendItems,
            sellableHoldings = sellableHoldings,
            pledgeTab = pledgeTab,
            pledgeableHoldings = pledgeableHoldings,
            pendingDcaItems = accountPendingDcaItems,
            pinInventorySummaryBar = prefs.pinInventorySummaryBar,
            manualLotSelectionEnabled = prefs.manualLotSelectionEnabled,
            feeRoundingMode = prefs.feeRoundingMode,
            adjustCostWithDividendInventory = prefs.adjustCostWithDividendInventory,
            adjustCostWithDividendRealized = prefs.adjustCostWithDividendRealized,
            fallbackQuoteUpdatedMillis = market.quotes.maxOfOrNull { it.updatedAtEpochMillis }?.takeIf { it > 0L },
        )
    }

    /**
     * 第二階段（輕投影）：只對 [snapshot] 做記憶體內篩選、排序與狀態組裝，
     * 切換分頁、排序、篩選、刷新狀態、自動開啟定期定額或顯示錯誤時不觸發重算與資料庫讀取。
     */
    fun projectUiState(
        snapshot: AccountDetailSnapshot,
        ctrl: DetailControlState,
        err: String?,
        isUserRefreshing: Boolean,
        quoteRefresh: QuoteRefreshState = QuoteRefreshState(),
        autoOpenTarget: Pair<Long, LocalDate>? = null,
    ): AccountDetailUiState {
        val account = snapshot.account ?: return AccountDetailUiState(
            isLoading = false,
            account = null,
            selectedTab = ctrl.selectedTab,
            errorMessage = err,
        )
        val today = snapshot.today

        val filteredCashFlows = snapshot.cashFlows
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
        val fundsTab = FundsTabState(
            totalDeposited = snapshot.totalDeposited,
            totalWithdrawn = snapshot.totalWithdrawn,
            cashBalance = snapshot.cashBalance,
            investedCapital = snapshot.investedCapital,
            withdrawableProfit = snapshot.withdrawableProfit,
            rawWithdrawableProfit = snapshot.rawWithdrawableProfit,
            pledgeLoanOutstanding = snapshot.pledgeLoanOutstanding,
            marginLoanOutstanding = snapshot.marginLoanOutstanding,
            marginMaintenance = snapshot.marginMaintenance,
            items = filteredCashFlows,
        )

        val filteredHoldings = snapshot.rawHoldings
            .filter { holding ->
                (ctrl.selectedStockSymbols.isEmpty() || holding.stockSymbol in ctrl.selectedStockSymbols) &&
                    (ctrl.dateRangeFilter == DateRangeFilter.ALL ||
                        holding.lots.any { ctrl.dateRangeFilter.matches(it.lot.buyDate, today) })
            }
            .sortHoldings(ctrl.holdingSortField, ctrl.holdingSortDirection)

        val filteredShortHoldings = snapshot.rawShortHoldings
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
        val closedTodaySymbols = snapshot.matches
            .filter { match ->
                !match.closeDate.isBefore(snapshot.marketDate) &&
                    (ctrl.selectedStockSymbols.isEmpty() || match.stockSymbol in ctrl.selectedStockSymbols) &&
                    ctrl.dateRangeFilter.matches(match.openDate, today)
            }
            .map { it.stockSymbol }
        val visibleSymbols = (filteredHoldings + filteredShortHoldings).map { it.stockSymbol } + closedTodaySymbols
        val visibleTodayPnl = visibleSymbols
            .map(CalculateTodayPnlUseCase::normalize)
            .distinct()
            .mapNotNull { snapshot.todayPnlBySymbol[it] }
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
        val inventoryTab = InventoryTabState(
            pinSummaryBar = snapshot.pinInventorySummaryBar,
            todayPnl = invTodayPnl,
            todayPnlPercent = invTodayPercent,
            cumulativeUnrealizedPnl = invUnrealizedTotal,
            cumulativeReturnRatePercent = invCumReturn,
            totalMarketValue = invMarketTotal,
            totalCost = invCostTotal,
            holdings = filteredHoldings,
            shortHoldings = filteredShortHoldings,
            isRefreshingQuotes = quoteRefresh.isRefreshing,
            isUserRefreshing = isUserRefreshing,
            lastQuoteUpdatedMillis = quoteRefresh.lastUpdatedEpochMillis ?: snapshot.fallbackQuoteUpdatedMillis,
            isIntradayQuote = quoteRefresh.isIntradaySource,
            quoteDate = quoteRefresh.quoteDate,
            pendingDcaItems = snapshot.pendingDcaItems,
        )

        val filteredPaidDividends = snapshot.paidDividends.filter { div ->
            ctrl.dateRangeFilter.matches(div.payDate, today) &&
                (ctrl.selectedStockSymbols.isEmpty() || div.stockSymbol in ctrl.selectedStockSymbols)
        }
        val realizedDivAddBySymbol = when {
            !snapshot.adjustCostWithDividendRealized -> emptyMap()
            snapshot.adjustCostWithDividendInventory -> filteredPaidDividends
                .groupBy { it.stockSymbol }
                .mapValues { (_, items) ->
                    items.fold(BigDecimal.ZERO) { acc, d ->
                        acc.add(snapshot.soldPortionByDividendId[d.id] ?: BigDecimal.ZERO)
                    }
                }
            else -> filteredPaidDividends
                .groupBy { it.stockSymbol }
                .mapValues { (_, items) -> items.fold(BigDecimal.ZERO) { acc, d -> acc.add(d.netCash) } }
        }

        val filteredMatches = snapshot.matches.filter { match ->
            ctrl.dateRangeFilter.matches(match.closeDate, today) &&
                (ctrl.selectedStockSymbols.isEmpty() || match.stockSymbol in ctrl.selectedStockSymbols)
        }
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
                    val isShortCover = snapshot.closeTxTypeById[m.closeTxId]?.isBuySide == true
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
                    stockName = symbolMatches.firstOrNull()?.stockName ?: snapshot.nameBySymbol[symbol].orEmpty(),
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
        val realizedTotalReturn = if (realizedTotalCost > BigDecimal.ZERO) {
            realizedGroups.filter { it.totalMatchedCost.signum() > 0 }
                .sumOf { it.totalRealizedPnl }
                .multiply(FinancialConstants.HUNDRED)
                .divide(realizedTotalCost, 2, RoundingMode.HALF_UP)
        } else {
            null
        }
        val realizedTab = RealizedTabState(
            totalHoldingCost = realizedTotalCost,
            totalRealizedPnl = realizedTotalPnl,
            totalReturnRatePercent = realizedTotalReturn,
            groups = realizedGroups,
            sellableHoldings = snapshot.sellableHoldings,
        )

        val filteredDividends = snapshot.allDividendItems
            .filter { item ->
                ctrl.dateRangeFilter.matches(item.dividend.payDate, today) &&
                    (ctrl.selectedStockSymbols.isEmpty() || item.dividend.stockSymbol in ctrl.selectedStockSymbols)
            }
            .let { list ->
                when (ctrl.dividendSort) {
                    DividendSortOption.PAY_DATE_DESC ->
                        list.sortedWith(
                            compareByDescending<DividendItemUiModel> { it.dividend.payDate }
                                .thenByDescending { it.dividend.id },
                        )
                    DividendSortOption.PAY_DATE_ASC ->
                        list.sortedWith(
                            compareBy<DividendItemUiModel> { it.dividend.payDate }
                                .thenBy { it.dividend.id },
                        )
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

        return AccountDetailUiState(
            isLoading = false,
            account = account,
            selectedTab = ctrl.selectedTab,
            dateRangeFilter = ctrl.dateRangeFilter,
            selectedStockSymbols = ctrl.selectedStockSymbols,
            availableStocks = snapshot.availableStocks,
            recentTenStocks = snapshot.recentTenStocks,
            stockDirectory = snapshot.stockDirectory,
            isPrivacyMode = false,
            manualLotSelectionEnabled = snapshot.manualLotSelectionEnabled,
            feeRoundingMode = snapshot.feeRoundingMode,
            cashFlowSort = ctrl.cashFlowSort,
            holdingSortField = ctrl.holdingSortField,
            holdingSortDirection = ctrl.holdingSortDirection,
            realizedSort = ctrl.realizedSort,
            dividendSort = ctrl.dividendSort,
            fundsTab = fundsTab,
            inventoryTab = inventoryTab,
            realizedTab = realizedTab,
            dividendTab = dividendTab,
            pledgeTab = snapshot.pledgeTab,
            marginMaintenance = snapshot.marginMaintenance,
            unfilteredLongHoldings = snapshot.rawHoldings,
            pledgeableHoldings = snapshot.pledgeableHoldings,
            autoOpenPendingDca = autoOpenTarget?.let { (schedId, dueDate) ->
                snapshot.pendingDcaItems.firstOrNull { it.scheduleId == schedId && it.dueDate == dueDate }
            },
            isRefreshingQuotes = quoteRefresh.isRefreshing,
            errorMessage = err,
        )
    }

    internal companion object {
        fun buildStockDirectory(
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

        private fun AdjustedHoldingSummary.manualSortOrder(): Int =
            lots.maxOfOrNull { it.lot.customSortOrder } ?: 0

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

        private fun DateRangeFilter.matches(date: LocalDate, today: LocalDate): Boolean = when (this) {
            DateRangeFilter.ALL -> true
            DateRangeFilter.THIS_MONTH -> date.year == today.year && date.month == today.month
            DateRangeFilter.THREE_MONTHS -> !date.isBefore(today.minusMonths(3))
            DateRangeFilter.SIX_MONTHS -> !date.isBefore(today.minusMonths(6))
            DateRangeFilter.YTD -> date.year == today.year
            DateRangeFilter.ONE_YEAR -> !date.isBefore(today.minusYears(1))
        }
    }
}
