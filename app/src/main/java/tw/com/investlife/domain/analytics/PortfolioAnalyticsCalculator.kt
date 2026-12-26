package tw.com.investlife.domain.analytics

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AccountMetrics
import tw.com.investlife.domain.model.AdjustedHoldingSummary
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateTodayPnlUseCase
import tw.com.investlife.domain.usecase.StockSymbolClassifier
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.IsoFields
import java.util.TreeMap
import javax.inject.Inject

enum class AnalyticsPeriod(val label: String) {
    /** 逐交易日（僅持股走勢圖提供；資金分析長條圖不提供） */
    DAY("日"),
    MONTH("月"),
    QUARTER("季"),
    YEAR("年"),
}

enum class WithdrawalHealthStatus(val label: String) {
    HEALTHY("健康"),
    CAUTION("留意"),
    WARNING("警示"),
}

enum class CapitalActivityLevel(val label: String) {
    HIGH("高度活躍"),
    MODERATE("穩定配置"),
    LOW("長期持有"),
}

enum class AssetCategory(val label: String) {
    STOCK("個股"),
    ETF("ETF"),
    BOND("債券"),
}

enum class HoldingTrendScope(val label: String) {
    ALL_HISTORICAL("所有曾持有"),
    CURRENT_HELD("目前持有"),
    SINGLE_STOCK("單一股票"),
}

enum class DonutDimension(val label: String) {
    MARKET_VALUE("市值"),
    COST("成本"),
    PROFIT("獲利"),
    LOSS("虧損"),
    INDUSTRY("產業"),
}

@Immutable
data class AnalyticsSeriesPoint(
    val label: String,
    val fullDateLabel: String,
    val value: BigDecimal,
    val secondaryValue: BigDecimal = BigDecimal.ZERO,
)

@Immutable
data class FundsAnalyticsReport(
    val netInflow: BigDecimal,
    val totalDeposited: BigDecimal,
    val totalWithdrawn: BigDecimal,
    val addedCapitalTotal: BigDecimal,
    val withdrawnProfitNet: BigDecimal,
    val withdrawnCapitalTotal: BigDecimal,
    val pendingReplenishAmount: BigDecimal,
    val withdrawnProfitRatioPercent: BigDecimal,
    val newCapitalRatioPercent: BigDecimal,
    val healthStatus: WithdrawalHealthStatus,
    val activityLevel: CapitalActivityLevel,
    val activityDescription: String,
    val totalNetAssetValue: BigDecimal = BigDecimal.ZERO,
    val totalLiabilities: BigDecimal = BigDecimal.ZERO,
    val periodFlowSeries: List<AnalyticsSeriesPoint>,
    val cumulativeCapitalSeries: List<AnalyticsSeriesPoint>,
)

@Immutable
data class CategoryBreakdownItem(
    val label: String,
    val amount: BigDecimal,
    val ratioPercent: BigDecimal,
)

@Immutable
data class RankedHoldingItem(
    val stockSymbol: String,
    val stockName: String,
    val value: BigDecimal,
    val ratioPercent: BigDecimal,
)

@Immutable
data class DonutSliceData(
    val symbol: String,
    val name: String,
    val value: BigDecimal,
    val ratioPercent: BigDecimal,
    val colorIndex: Int,
)

@Immutable
data class HoldingsAnalyticsReport(
    val totalMarketValue: BigDecimal,
    val categoryBreakdown: List<CategoryBreakdownItem>,
    val top1RatioPercent: BigDecimal,
    val top3RatioPercent: BigDecimal,
    val top5RatioPercent: BigDecimal,
    val industryDistribution: List<CategoryBreakdownItem>,
    val topMarketValue: List<RankedHoldingItem>,
    val topUnrealizedPnl: List<RankedHoldingItem>,
    val topTodayPnl: List<RankedHoldingItem>,
    val trendSeries: List<AnalyticsSeriesPoint>,
    val donutSlices: List<DonutSliceData>,
    val donutTotal: BigDecimal,
    val availableTrendSymbols: List<Pair<String, String>>,
)

/**
 * 單日跨帳戶彙總的快照數值（每日市值紀錄用）。
 *
 * @param netAssetValue 當日所有快照都有淨資產時才彙總，否則為 null（Room v4 以前的舊快照）
 * @param isPartial 當日快照帳戶數少於「當時已開始記錄快照」的帳戶數，合計可能偏低
 */
@Immutable
data class DailyValuePoint(
    val date: LocalDate,
    val stockMarketValue: BigDecimal,
    val totalCost: BigDecimal,
    val cashBalance: BigDecimal,
    val netAssetValue: BigDecimal?,
    val isPartial: Boolean,
    /** 當日任一帳戶快照為歷史回補的推估值 */
    val isEstimated: Boolean = false,
) {
    val unrealizedPnl: BigDecimal get() = stockMarketValue.subtract(totalCost)
}

object TaiwanAssetClassifier {
    fun classifyCategory(stockSymbol: String): AssetCategory {
        return when {
            StockSymbolClassifier.isBondEtf(stockSymbol) -> AssetCategory.BOND
            StockSymbolClassifier.isEtf(stockSymbol) -> AssetCategory.ETF
            else -> AssetCategory.STOCK
        }
    }

    /**
     * 舊版寫死個股產業對照表（供未同步外部資料包時退回使用；未命中回傳 null）
     */
    internal fun legacyIndustryOrNull(stockSymbol: String): String? {
        if (classifyCategory(stockSymbol) != AssetCategory.STOCK) return null
        return when (stockSymbol.trim().uppercase()) {
            "2330", "2303", "2454", "3711", "3034", "2379", "5347", "6488", "3443" -> "半導體"
            "2317", "2382", "3231", "2356", "2376", "6669", "2308", "2357", "4938" -> "AI與電子代工"
            "3008", "2327", "2395", "2474", "3037", "3044", "2345" -> "電子零組件"
            "2881", "2882", "2884", "2885", "2886", "2891", "2892", "5880", "2880", "2883" -> "金融保險"
            "2603", "2609", "2615", "2618", "2610" -> "航運交通"
            "1301", "1303", "1326", "2002", "1101", "1216" -> "傳產權值"
            "2412", "3045", "4904" -> "電信網路"
            else -> null
        }
    }

    /**
     * 台股個股產業分類（自動排除 ETF 與債券）
     */
    fun classifyIndustry(stockSymbol: String): String? {
        if (classifyCategory(stockSymbol) != AssetCategory.STOCK) return null
        return legacyIndustryOrNull(stockSymbol) ?: "其他個股"
    }
}

/**
 * 純 BigDecimal 投資分析運算引擎（Domain 層嚴禁 Double / Float）
 */
class PortfolioAnalyticsCalculator @Inject constructor() {

    fun computeFundsAnalytics(
        accounts: List<Account>,
        cashFlows: List<CashFlow>,
        accountMetricsList: List<AccountMetrics>,
        period: AnalyticsPeriod,
        today: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
        transactions: List<Transaction> = emptyList(),
        /** 沒有撥入任何帳戶的信貸；只在檢視全部帳戶時計入，與首頁總資產一致 */
        unassignedCreditLoanOutstanding: BigDecimal = BigDecimal.ZERO,
    ): FundsAnalyticsReport {
        val initialCapitalSum = accounts.fold(BigDecimal.ZERO) { acc, a -> acc.add(a.initialCapital) }
        var addCap = BigDecimal.ZERO
        var replenish = BigDecimal.ZERO
        var withdrawProfit = BigDecimal.ZERO
        var withdrawCap = BigDecimal.ZERO

        for (cf in cashFlows) {
            when (cf.type) {
                CashFlowType.ADD_CAPITAL -> addCap = addCap.add(cf.amount)
                CashFlowType.REPLENISH -> replenish = replenish.add(cf.amount)
                CashFlowType.WITHDRAW_PROFIT -> withdrawProfit = withdrawProfit.add(cf.amount)
                CashFlowType.WITHDRAW_CAPITAL -> withdrawCap = withdrawCap.add(cf.amount)
            }
        }

        val addedCapitalTotal = initialCapitalSum.add(addCap)
        val totalDeposited = addedCapitalTotal.add(replenish)
        val totalWithdrawn = withdrawProfit.add(withdrawCap)
        val netInflow = totalDeposited.subtract(totalWithdrawn)

        val totalWithdrawable = accountMetricsList.fold(BigDecimal.ZERO) { acc, m ->
            acc.add(m.withdrawableProfit)
        }
        val totalNetAssetValue = accountMetricsList
            .fold(BigDecimal.ZERO) { acc, m -> acc.add(m.netAssetValue) }
            .subtract(unassignedCreditLoanOutstanding)
        val totalLiabilities = accountMetricsList
            .fold(unassignedCreditLoanOutstanding) { acc, m -> acc.add(m.totalLiabilities) }
        // loanInterestPaid 含融資利息，但融資賣出的已實現損益已扣過，加回來才不會重複扣
        val marginInterestInPnl = transactions
            .filter { it.tradeType == TradeType.SELL_MARGIN && !it.date.isAfter(today) }
            .fold(BigDecimal.ZERO) { acc, tx -> acc.add(tx.interest) }
        val realizedProfit = accountMetricsList
            .fold(marginInterestInPnl) { acc, m ->
                acc.add(m.tradeRealizedPnl).add(m.receivedCashDividend).subtract(m.loanInterestPaid)
            }
            .max(BigDecimal.ZERO)
        val withdrawals = settleWithdrawals(cashFlows, realizedProfit)
        val netWithdrawnProfit = withdrawals.profitOut
        val pendingReplenish = withdrawals.capitalDue
            .add(netWithdrawnProfit.subtract(realizedProfit).max(BigDecimal.ZERO))

        val barDenominator = addedCapitalTotal.add(netWithdrawnProfit)
        val withdrawnProfitRatio = if (barDenominator > BigDecimal.ZERO) {
            netWithdrawnProfit.multiply(FinancialConstants.HUNDRED)
                .divide(barDenominator, 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }
        val newCapitalRatio = if (barDenominator > BigDecimal.ZERO) {
            FinancialConstants.HUNDRED.subtract(withdrawnProfitRatio).max(BigDecimal.ZERO)
        } else {
            BigDecimal.ZERO
        }

        val healthStatus = when {
            pendingReplenish > BigDecimal.ZERO -> WithdrawalHealthStatus.WARNING
            netWithdrawnProfit > BigDecimal.ZERO && totalWithdrawable.signum() == 0 -> WithdrawalHealthStatus.CAUTION
            else -> WithdrawalHealthStatus.HEALTHY
        }

        val recent90DaysCount = cashFlows.count { !it.date.isBefore(today.minusDays(90)) }
        val (activityLevel, activityDesc) = when {
            recent90DaysCount >= 6 ->
                CapitalActivityLevel.HIGH to "近 90 天共有 $recent90DaysCount 筆資金異動，屬於積極調度與定期投入節奏。"
            recent90DaysCount >= 2 ->
                CapitalActivityLevel.MODERATE to "近 90 天有 $recent90DaysCount 筆資金異動，資金配置節奏穩定。"
            else ->
                CapitalActivityLevel.LOW to "近 90 天資金異動較少（$recent90DaysCount 筆），偏向靜態持有配置。"
        }

        // 建立期間長條圖與累積資金折線圖
        val rawEvents = buildList {
            for (acc in accounts) {
                if (acc.initialCapital > BigDecimal.ZERO) {
                    add(acc.initialDate to acc.initialCapital)
                }
            }
            for (cf in cashFlows) {
                val signed = when (cf.type) {
                    CashFlowType.ADD_CAPITAL, CashFlowType.REPLENISH -> cf.amount
                    CashFlowType.WITHDRAW_CAPITAL, CashFlowType.WITHDRAW_PROFIT -> cf.amount.negate()
                }
                add(cf.date to signed)
            }
        }.sortedBy { it.first }

        val buckets = buildPeriodBuckets(period, today)
        val groupedByBucket = rawEvents.groupBy { (date, _) -> periodKeyFor(date, period) }

        var runningCumulative = rawEvents
            .filter { (date, _) -> periodKeyFor(date, period) < buckets.first().first }
            .fold(BigDecimal.ZERO) { acc, item -> acc.add(item.second) }

        val periodFlowSeries = mutableListOf<AnalyticsSeriesPoint>()
        val cumulativeSeries = mutableListOf<AnalyticsSeriesPoint>()

        for ((key, shortLabel, fullLabel) in buckets) {
            val periodNet = groupedByBucket[key]
                ?.fold(BigDecimal.ZERO) { acc, item -> acc.add(item.second) }
                ?: BigDecimal.ZERO
            runningCumulative = runningCumulative.add(periodNet)
            periodFlowSeries.add(
                AnalyticsSeriesPoint(
                    label = shortLabel,
                    fullDateLabel = fullLabel,
                    value = periodNet,
                ),
            )
            cumulativeSeries.add(
                AnalyticsSeriesPoint(
                    label = shortLabel,
                    fullDateLabel = fullLabel,
                    value = runningCumulative,
                ),
            )
        }

        return FundsAnalyticsReport(
            netInflow = netInflow,
            totalDeposited = totalDeposited,
            totalWithdrawn = totalWithdrawn,
            addedCapitalTotal = addedCapitalTotal,
            withdrawnProfitNet = netWithdrawnProfit,
            withdrawnCapitalTotal = withdrawCap,
            pendingReplenishAmount = pendingReplenish,
            withdrawnProfitRatioPercent = withdrawnProfitRatio,
            newCapitalRatioPercent = newCapitalRatio,
            healthStatus = healthStatus,
            activityLevel = activityLevel,
            activityDescription = activityDesc,
            totalNetAssetValue = totalNetAssetValue,
            totalLiabilities = totalLiabilities,
            periodFlowSeries = periodFlowSeries,
            cumulativeCapitalSeries = cumulativeSeries,
        )
    }

    private class OutstandingWithdrawals(val capitalDue: BigDecimal, val profitOut: BigDecimal)

    /**
     * 依日期順序抵減提領：提領本金之後才存入的錢才算補回，先存入的不算。
     * 回補先填超過已實現獲利的盈餘提領，再填提領的本金，剩下的才減少已提領盈餘。
     * 新增本金先填提領的本金，再填超領的盈餘，剩下的是真正的新本金。
     */
    private fun settleWithdrawals(cashFlows: List<CashFlow>, realizedProfit: BigDecimal): OutstandingWithdrawals {
        var capitalDue = BigDecimal.ZERO
        var profitOut = BigDecimal.ZERO
        // 同一天有進有出時視為先提領、再補回
        val ordered = cashFlows.sortedWith(
            compareBy({ it.date }, { it.type == CashFlowType.ADD_CAPITAL || it.type == CashFlowType.REPLENISH }),
        )
        for (cf in ordered) {
            val overdrawnProfit = profitOut.subtract(realizedProfit).max(BigDecimal.ZERO).min(profitOut)
            when (cf.type) {
                CashFlowType.WITHDRAW_CAPITAL -> capitalDue = capitalDue.add(cf.amount)
                CashFlowType.WITHDRAW_PROFIT -> profitOut = profitOut.add(cf.amount)
                CashFlowType.ADD_CAPITAL -> {
                    val toCapital = cf.amount.min(capitalDue)
                    capitalDue = capitalDue.subtract(toCapital)
                    profitOut = profitOut.subtract(cf.amount.subtract(toCapital).min(overdrawnProfit))
                }
                CashFlowType.REPLENISH -> {
                    val toCapital = cf.amount.subtract(overdrawnProfit).max(BigDecimal.ZERO).min(capitalDue)
                    capitalDue = capitalDue.subtract(toCapital)
                    profitOut = profitOut.subtract(cf.amount.subtract(toCapital))
                }
            }
        }
        return OutstandingWithdrawals(capitalDue, profitOut.max(BigDecimal.ZERO))
    }

    fun computeHoldingsAnalytics(
        holdings: List<AdjustedHoldingSummary>,
        transactions: List<Transaction>,
        matches: List<TradeLotMatch>,
        dailyValues: List<DailyValuePoint>,
        quotes: Map<String, StockQuote>,
        trendScope: HoldingTrendScope,
        selectedTrendSymbol: String?,
        trendPeriod: AnalyticsPeriod,
        donutDimension: DonutDimension,
        today: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
        // 單一股票／目前持有的歷史市值以逐日收盤價重算；未提供時該期缺價改以成本估值
        allLots: List<InventoryLot> = emptyList(),
        splits: List<StockSplit> = emptyList(),
        historicalCloses: List<HistoricalClose> = emptyList(),
        profileResolver: AssetProfileResolver = AssetProfileResolver(),
    ): HoldingsAnalyticsReport {
        val nameBySymbol = buildMap<String, String> {
            transactions.forEach { put(it.stockSymbol, it.stockName) }
            quotes.values.forEach { if (it.name.isNotBlank()) putIfAbsent(it.symbol, it.name) }
        }

        data class HoldingEval(
            val symbol: String,
            val name: String,
            val profile: ResolvedAssetProfile,
            val category: AssetCategory,
            val industry: String?,
            val marketValue: BigDecimal,
            val costBasis: BigDecimal,
            val unrealizedPnl: BigDecimal,
            val todayPnl: BigDecimal,
        )

        val todayPnlBySymbol = CalculateTodayPnlUseCase(ApplyStockSplitUseCase())(
            openLots = holdings.flatMap { summary -> summary.lots.map { it.lot } },
            transactions = transactions,
            splits = splits,
            quotes = quotes.values.associateBy { CalculateTodayPnlUseCase.normalize(it.symbol) },
            asOfDate = today,
        )
        val evals = holdings.map { summary ->
            val quote = quotes[summary.stockSymbol]
            val price = quote?.lastPrice ?: summary.averageUnitCost.max(BigDecimal.ZERO)
            val marketValue = summary.totalShares.multiply(price).setScale(0, RoundingMode.HALF_UP)
            val pnl = marketValue.subtract(summary.totalCostBasis)
            val todayPnl = todayPnlBySymbol[CalculateTodayPnlUseCase.normalize(summary.stockSymbol)]?.heldLong
                ?: BigDecimal.ZERO
            val profile = profileResolver.resolve(summary.stockSymbol)
            HoldingEval(
                symbol = summary.stockSymbol,
                name = nameBySymbol[summary.stockSymbol].orEmpty(),
                profile = profile,
                category = profile.toAssetCategory(),
                industry = if (profile.assetType == ResolvedAssetType.STOCK) {
                    profile.industryName ?: "其他個股"
                } else {
                    null
                },
                marketValue = marketValue,
                costBasis = summary.totalCostBasis,
                unrealizedPnl = pnl,
                todayPnl = todayPnl,
            )
        }

        val totalMarketValue = evals.fold(BigDecimal.ZERO) { acc, e -> acc.add(e.marketValue) }

        // 1. 商品類別占比（個股 / ETF / 債券）
        val categoryBreakdown = AssetCategory.entries.map { cat ->
            val sum = evals.filter { it.category == cat }
                .fold(BigDecimal.ZERO) { acc, e -> acc.add(e.marketValue) }
            CategoryBreakdownItem(
                label = cat.label,
                amount = sum,
                ratioPercent = safeRatioPercent(sum, totalMarketValue),
            )
        }

        // 2. 持股集中度（Top 1 / Top 3 / Top 5）
        val sortedByMv = evals.sortedByDescending { it.marketValue }
        val top1Mv = sortedByMv.take(1).fold(BigDecimal.ZERO) { acc, e -> acc.add(e.marketValue) }
        val top3Mv = sortedByMv.take(3).fold(BigDecimal.ZERO) { acc, e -> acc.add(e.marketValue) }
        val top5Mv = sortedByMv.take(5).fold(BigDecimal.ZERO) { acc, e -> acc.add(e.marketValue) }

        val top1Pct = safeRatioPercent(top1Mv, totalMarketValue)
        val top3Pct = safeRatioPercent(top3Mv, totalMarketValue)
        val top5Pct = safeRatioPercent(top5Mv, totalMarketValue)

        // 3. 產業分布（自動排除 ETF 與債券）
        val stockOnlyEvals = evals.filter { it.industry != null }
        val stockOnlyTotalMv = stockOnlyEvals.fold(BigDecimal.ZERO) { acc, e -> acc.add(e.marketValue) }
        val industryDistribution = stockOnlyEvals
            .groupBy { it.industry!! }
            .entries
            .map { (industry, list) ->
                val sum = list.fold(BigDecimal.ZERO) { acc, e -> acc.add(e.marketValue) }
                CategoryBreakdownItem(
                    label = industry,
                    amount = sum,
                    ratioPercent = safeRatioPercent(sum, stockOnlyTotalMv),
                )
            }
            .sortedByDescending { it.amount }

        // 4. Top 3 排行榜
        val topMarketValue = sortedByMv.take(3).map {
            RankedHoldingItem(it.symbol, it.name, it.marketValue, safeRatioPercent(it.marketValue, totalMarketValue))
        }
        val topUnrealizedPnl = evals.sortedByDescending { it.unrealizedPnl }.take(3).map {
            RankedHoldingItem(it.symbol, it.name, it.unrealizedPnl, safeRatioPercent(it.unrealizedPnl, it.costBasis))
        }
        val topTodayPnl = evals.sortedByDescending { it.todayPnl }.take(3).map {
            RankedHoldingItem(it.symbol, it.name, it.todayPnl, safeRatioPercent(it.todayPnl, it.marketValue))
        }

        // 5. 期間績效與市值趨勢（支援三種範圍切換）
        val trendSymbols = transactions.map { it.stockSymbol to it.stockName }
            .distinctBy { it.first }
            .sortedBy { it.first }

        val trendSeries = buildTrendSeries(
            dailyValues = dailyValues,
            evals = evals.associate { it.symbol to (it.marketValue to it.unrealizedPnl) },
            transactions = transactions,
            matches = matches,
            scope = trendScope,
            selectedSymbol = selectedTrendSymbol ?: trendSymbols.firstOrNull()?.first,
            period = trendPeriod,
            today = today,
            allLots = allLots,
            splits = splits,
            historicalCloses = historicalCloses,
        )

        // 6. 圓餅圖四維度資料（市值 / 成本 / 獲利 / 虧損）
        val rawSlices = when (donutDimension) {
            DonutDimension.MARKET_VALUE -> evals.filter { it.marketValue > BigDecimal.ZERO }
                .map { Triple(it.symbol, it.name, it.marketValue) }
            DonutDimension.COST -> evals.filter { it.costBasis > BigDecimal.ZERO }
                .map { Triple(it.symbol, it.name, it.costBasis) }
            DonutDimension.PROFIT -> evals.filter { it.unrealizedPnl > BigDecimal.ZERO }
                .map { Triple(it.symbol, it.name, it.unrealizedPnl) }
            DonutDimension.LOSS -> evals.filter { it.unrealizedPnl < BigDecimal.ZERO }
                .map { Triple(it.symbol, it.name, it.unrealizedPnl.abs()) }
            DonutDimension.INDUSTRY -> {
                val sectorRaw = linkedMapOf<String, BigDecimal>()
                for (e in evals) {
                    if (e.marketValue.signum() <= 0) continue
                    if (e.profile.exposureMultiplier.signum() < 0) {
                        sectorRaw[AssetProfileResolver.INVERSE_HEDGE_SECTOR] =
                            (sectorRaw[AssetProfileResolver.INVERSE_HEDGE_SECTOR] ?: BigDecimal.ZERO)
                                .add(e.marketValue)
                    } else {
                        AssetProfileResolver.allocateToSectors(e.profile, e.marketValue, sectorRaw)
                    }
                }
                sectorRaw.entries
                    .mapNotNull { (sector, raw) ->
                        val rounded = raw.setScale(0, RoundingMode.HALF_UP)
                        if (rounded.signum() > 0) Triple(sector, "", rounded) else null
                    }
            }
        }.sortedByDescending { it.third }

        val donutTotal = rawSlices.fold(BigDecimal.ZERO) { acc, item -> acc.add(item.third) }
        val donutSlices = rawSlices.mapIndexed { index, (sym, name, value) ->
            DonutSliceData(
                symbol = sym,
                name = name,
                value = value,
                ratioPercent = safeRatioPercent(value, donutTotal),
                colorIndex = index,
            )
        }

        return HoldingsAnalyticsReport(
            totalMarketValue = totalMarketValue,
            categoryBreakdown = categoryBreakdown,
            top1RatioPercent = top1Pct,
            top3RatioPercent = top3Pct,
            top5RatioPercent = top5Pct,
            industryDistribution = industryDistribution,
            topMarketValue = topMarketValue,
            topUnrealizedPnl = topUnrealizedPnl,
            topTodayPnl = topTodayPnl,
            trendSeries = trendSeries,
            donutSlices = donutSlices,
            donutTotal = donutTotal,
            availableTrendSymbols = trendSymbols,
        )
    }

    /**
     * 將每日快照依日期彙總成跨帳戶的每日市值紀錄（日期由舊到新）。
     *
     * @param unassignedLiabilityOn 指定日期尚未撥入任何帳戶的負債，從淨資產扣除
     */
    fun computeDailyValueHistory(
        snapshots: List<DailySnapshot>,
        unassignedLiabilityOn: (LocalDate) -> BigDecimal = { BigDecimal.ZERO },
    ): List<DailyValuePoint> {
        if (snapshots.isEmpty()) return emptyList()
        val firstDateByAccount = snapshots.groupBy { it.accountId }
            .mapValues { (_, list) -> list.minOf { it.date } }
        return snapshots
            .groupBy { it.date }
            .toSortedMap()
            .map { (date, list) ->
                val expectedAccounts = firstDateByAccount.count { (_, first) -> !first.isAfter(date) }
                val allHaveNav = list.all { it.netAssetValue != null }
                DailyValuePoint(
                    date = date,
                    stockMarketValue = list.fold(BigDecimal.ZERO) { acc, s -> acc.add(s.totalMarketValue) },
                    totalCost = list.fold(BigDecimal.ZERO) { acc, s -> acc.add(s.totalCost) },
                    cashBalance = list.fold(BigDecimal.ZERO) { acc, s -> acc.add(s.cashBalance) },
                    netAssetValue = if (allHaveNav) {
                        list.fold(unassignedLiabilityOn(date).negate()) { acc, s -> acc.add(s.netAssetValue!!) }
                    } else {
                        null
                    },
                    isPartial = list.map { it.accountId }.distinct().size < expectedAccounts,
                    isEstimated = list.any { it.isEstimated },
                )
            }
    }

    /** 截至指定日期的累計已實現損益；逐期查詢時不必每期重掃全部配對紀錄。 */
    private class CumulativeRealizedPnl(matches: List<TradeLotMatch>) {
        private val totalByDate = TreeMap<LocalDate, BigDecimal>()

        init {
            var total = BigDecimal.ZERO
            for (match in matches.sortedBy { it.closeDate }) {
                total = total.add(match.realizedPnl)
                totalByDate[match.closeDate] = total
            }
        }

        fun upTo(date: LocalDate): BigDecimal = totalByDate.floorEntry(date)?.value ?: BigDecimal.ZERO
    }

    private fun buildTrendSeries(
        dailyValues: List<DailyValuePoint>,
        evals: Map<String, Pair<BigDecimal, BigDecimal>>,
        transactions: List<Transaction>,
        matches: List<TradeLotMatch>,
        scope: HoldingTrendScope,
        selectedSymbol: String?,
        period: AnalyticsPeriod,
        today: LocalDate,
        allLots: List<InventoryLot>,
        splits: List<StockSplit>,
        historicalCloses: List<HistoricalClose>,
    ): List<AnalyticsSeriesPoint> {
        // 期數從最早的快照或交易開始，讓去年以前的走勢也看得到
        val earliestDataDate = listOfNotNull(
            dailyValues.firstOrNull()?.date,
            transactions.minOfOrNull { it.date },
        ).minOrNull()
        // 「日」週期以實際有收盤價或快照的交易日為期，避免假日出現重複的平線
        val tradingDays = if (period == AnalyticsPeriod.DAY) {
            (historicalCloses.map { it.date } + dailyValues.map { it.date }).distinct().sorted()
        } else {
            emptyList()
        }
        val buckets = buildPeriodBuckets(period, today, earliestDataDate, tradingDays)

        return when (scope) {
            HoldingTrendScope.ALL_HISTORICAL -> {
                // 取各期期末的每日市值紀錄；某期沒有紀錄時沿用前一期，最後一期則改用即時估值
                val realizedPnl = CumulativeRealizedPnl(matches)
                var dayCount = 0
                buckets.mapIndexed { idx, (key, shortLabel, fullLabel) ->
                    val endDate = bucketEndDate(key, period, today)
                    while (dayCount < dailyValues.size && !dailyValues[dayCount].date.isAfter(endDate)) dayCount++
                    val closing = closingDay(dailyValues.subList(0, dayCount))
                    val isLiveBucket = idx == buckets.lastIndex &&
                        (dayCount == 0 || periodKeyFor(dailyValues[dayCount - 1].date, period) != key)
                    val (marketValue, unrealized) = when {
                        isLiveBucket -> evals.values.fold(BigDecimal.ZERO to BigDecimal.ZERO) { acc, (mv, pnl) ->
                            acc.first.add(mv) to acc.second.add(pnl)
                        }
                        closing != null -> closing.stockMarketValue to closing.unrealizedPnl
                        else -> BigDecimal.ZERO to BigDecimal.ZERO
                    }
                    val pnlDate = if (isLiveBucket) today else closing?.date ?: endDate
                    AnalyticsSeriesPoint(
                        label = shortLabel,
                        fullDateLabel = fullLabel,
                        value = marketValue,
                        secondaryValue = unrealized.add(realizedPnl.upTo(pnlDate)),
                    )
                }
            }

            // 目前持有：以逐日收盤價重算這些股票在各期期末的市值；副數列為當時的未實現損益
            HoldingTrendScope.CURRENT_HELD -> symbolScopeSeries(
                buckets = buckets,
                period = period,
                today = today,
                symbols = evals.keys,
                evals = evals,
                transactions = transactions,
                matches = matches,
                allLots = allLots,
                splits = splits,
                historicalCloses = historicalCloses,
                includeRealized = false,
            )

            // 單一股票：以逐日收盤價重算該股各期期末市值；副數列為未實現＋截至當期的已實現損益
            HoldingTrendScope.SINGLE_STOCK -> {
                val sym = selectedSymbol
                if (sym.isNullOrBlank()) {
                    buckets.map { (_, shortLabel, fullLabel) ->
                        AnalyticsSeriesPoint(shortLabel, fullLabel, BigDecimal.ZERO, BigDecimal.ZERO)
                    }
                } else {
                    symbolScopeSeries(
                        buckets = buckets,
                        period = period,
                        today = today,
                        symbols = setOf(sym),
                        evals = evals,
                        transactions = transactions,
                        matches = matches,
                        allLots = allLots,
                        splits = splits,
                        historicalCloses = historicalCloses,
                        includeRealized = true,
                    )
                }
            }
        }
    }

    /**
     * 期末那天有帳戶漏記時，合計會少算整個帳戶；改用往前一個月內最近的完整日期，都不完整才用當天。
     */
    private fun closingDay(days: List<DailyValuePoint>): DailyValuePoint? {
        val latest = days.lastOrNull() ?: return null
        val earliestAllowed = latest.date.minusDays(HoldingHistory.MAX_CARRY_FORWARD_DAYS)
        for (index in days.indices.reversed()) {
            val day = days[index]
            if (day.date.isBefore(earliestAllowed)) break
            if (!day.isPartial) return day
        }
        return latest
    }

    /**
     * 以 [HoldingHistory] 還原指定股票在各期期末（不超過今天）的持股與成本，乘上當日收盤價得到市值。
     * - 今天這一期沿用即時報價估值（evals），與頁面其他區塊一致。
     * - 某檔在該日找不到收盤價（含往前 31 天）時，以當時成本估值，不讓整條線斷掉。
     */
    private fun symbolScopeSeries(
        buckets: List<Triple<String, String, String>>,
        period: AnalyticsPeriod,
        today: LocalDate,
        symbols: Set<String>,
        evals: Map<String, Pair<BigDecimal, BigDecimal>>,
        transactions: List<Transaction>,
        matches: List<TradeLotMatch>,
        allLots: List<InventoryLot>,
        splits: List<StockSplit>,
        historicalCloses: List<HistoricalClose>,
        includeRealized: Boolean,
    ): List<AnalyticsSeriesPoint> {
        val scope = symbols.map(HoldingHistory::normalize).toSet()
        fun inScope(symbol: String) = HoldingHistory.normalize(symbol) in scope

        val endDates = buckets.map { (key, _, _) -> bucketEndDate(key, period, today) }
        val history = HoldingHistory(
            transactions = transactions.filter { inScope(it.stockSymbol) },
            splits = splits.filter { inScope(it.stockSymbol) },
            lots = allLots.filter { inScope(it.stockSymbol) },
            matches = matches.filter { inScope(it.stockSymbol) },
            closes = historicalCloses.filter { inScope(it.symbol) },
        )
        val valuations = history.valuations(endDates, scope)
        val realizedPnl = CumulativeRealizedPnl(
            if (includeRealized) matches.filter { inScope(it.stockSymbol) } else emptyList(),
        )
        val liveEvals = evals.filterKeys { inScope(it) }
        val liveMv = liveEvals.values.fold(BigDecimal.ZERO) { acc, p -> acc.add(p.first) }
        val liveUnrealized = liveEvals.values.fold(BigDecimal.ZERO) { acc, p -> acc.add(p.second) }

        return buckets.mapIndexed { idx, (_, shortLabel, fullLabel) ->
            val date = endDates[idx]
            val (marketValue, unrealized) = if (idx == buckets.lastIndex && date == today && liveEvals.isNotEmpty()) {
                liveMv to liveUnrealized
            } else {
                var mv = BigDecimal.ZERO
                var cost = BigDecimal.ZERO
                for (valuation in valuations[idx].values) {
                    val costBasis = valuation.costBasis.setScale(0, RoundingMode.HALF_UP)
                    val value = when {
                        valuation.shares.signum() == 0 -> BigDecimal.ZERO
                        else -> valuation.marketValue ?: costBasis
                    }
                    mv = mv.add(value)
                    cost = cost.add(costBasis)
                }
                mv to mv.subtract(cost)
            }

            AnalyticsSeriesPoint(
                label = shortLabel,
                fullDateLabel = fullLabel,
                value = marketValue,
                secondaryValue = unrealized.add(realizedPnl.upTo(date)),
            )
        }
    }

    /**
     * 期數至少 6 個月／6 季／5 年；有更早的資料時往前延伸涵蓋，上限 60 個月／24 季／10 年。
     */
    internal fun bucketCount(period: AnalyticsPeriod, today: LocalDate, earliest: LocalDate?): Int {
        val (minimum, maximum) = when (period) {
            AnalyticsPeriod.DAY -> DAY_BUCKET_FALLBACK to MAX_DAY_BUCKETS
            AnalyticsPeriod.MONTH -> 6 to 60
            AnalyticsPeriod.QUARTER -> 6 to 24
            AnalyticsPeriod.YEAR -> 5 to 10
        }
        if (earliest == null || earliest.isAfter(today)) return minimum
        val span = when (period) {
            AnalyticsPeriod.DAY -> ChronoUnit.DAYS.between(earliest, today).toInt() + 1
            AnalyticsPeriod.MONTH ->
                ChronoUnit.MONTHS.between(YearMonth.from(earliest), YearMonth.from(today)).toInt() + 1
            AnalyticsPeriod.QUARTER -> {
                val quarterIndex = { d: LocalDate -> d.year * 4 + d.get(IsoFields.QUARTER_OF_YEAR) }
                quarterIndex(today) - quarterIndex(earliest) + 1
            }
            AnalyticsPeriod.YEAR -> today.year - earliest.year + 1
        }
        return span.coerceIn(minimum, maximum)
    }

    /**
     * @param tradingDays 「日」週期使用的交易日（由舊到新，通常取自收盤價與快照日期）；
     *   未提供時退回最近 [DAY_BUCKET_FALLBACK] 個日曆日。今天一律為最後一期。
     */
    private fun buildPeriodBuckets(
        period: AnalyticsPeriod,
        today: LocalDate,
        earliest: LocalDate? = null,
        tradingDays: List<LocalDate> = emptyList(),
    ): List<Triple<String, String, String>> = when (period) {
        AnalyticsPeriod.DAY -> {
            val days = if (tradingDays.isNotEmpty()) {
                (tradingDays.filter { (earliest == null || !it.isBefore(earliest)) && it.isBefore(today) } + today)
                    .distinct()
                    .sorted()
                    .takeLast(MAX_DAY_BUCKETS)
            } else {
                (DAY_BUCKET_FALLBACK - 1 downTo 0).map { today.minusDays(it.toLong()) }
            }
            days.map { day ->
                Triple(day.toString(), "${day.monthValue}/${day.dayOfMonth}", "${day.year}年${day.monthValue}月${day.dayOfMonth}日")
            }
        }

        AnalyticsPeriod.MONTH -> (bucketCount(period, today, earliest) - 1 downTo 0).map { offset ->
            val ym = YearMonth.from(today).minusMonths(offset.toLong())
            val key = "%04d-%02d".format(ym.year, ym.monthValue)
            Triple(key, "${ym.monthValue}月", "${ym.year}年${ym.monthValue}月")
        }

        AnalyticsPeriod.QUARTER -> (bucketCount(period, today, earliest) - 1 downTo 0).map { offset ->
            val ref = today.minusMonths((offset * 3).toLong())
            val q = ref.get(IsoFields.QUARTER_OF_YEAR)
            val y = ref.year
            val key = "%04d-Q%d".format(y, q)
            Triple(key, "Q$q", "${y}年 Q$q")
        }

        AnalyticsPeriod.YEAR -> (bucketCount(period, today, earliest) - 1 downTo 0).map { offset ->
            val y = today.year - offset
            val key = "%04d".format(y)
            Triple(key, "$y", "${y}年")
        }
    }

    private fun periodKeyFor(date: LocalDate, period: AnalyticsPeriod): String = when (period) {
        AnalyticsPeriod.DAY -> date.toString()
        AnalyticsPeriod.MONTH -> "%04d-%02d".format(date.year, date.monthValue)
        AnalyticsPeriod.QUARTER -> "%04d-Q%d".format(date.year, date.get(IsoFields.QUARTER_OF_YEAR))
        AnalyticsPeriod.YEAR -> "%04d".format(date.year)
    }

    /** 期別的最後一天（不超過今天），作為該期市值的估值日 */
    private fun bucketEndDate(key: String, period: AnalyticsPeriod, today: LocalDate): LocalDate {
        val end = when (period) {
            AnalyticsPeriod.DAY -> LocalDate.parse(key)
            AnalyticsPeriod.MONTH -> YearMonth.parse(key).atEndOfMonth()
            AnalyticsPeriod.QUARTER -> {
                val year = key.substringBefore("-Q").toInt()
                val quarter = key.substringAfter("-Q").toInt()
                YearMonth.of(year, quarter * 3).atEndOfMonth()
            }
            AnalyticsPeriod.YEAR -> LocalDate.of(key.toInt(), 12, 31)
        }
        return if (end.isAfter(today)) today else end
    }

    private fun safeRatioPercent(part: BigDecimal, whole: BigDecimal): BigDecimal {
        if (whole <= BigDecimal.ZERO) return BigDecimal.ZERO
        return part.multiply(FinancialConstants.HUNDRED)
            .divide(whole, 2, RoundingMode.HALF_UP)
    }

    companion object {
        /** 「日」週期最多顯示的交易日數（約 3 年） */
        const val MAX_DAY_BUCKETS = 750

        /** 沒有任何交易日資料時，「日」週期退回顯示的日曆日數 */
        const val DAY_BUCKET_FALLBACK = 30
    }
}
