package tw.com.investlife.ui.account.detail

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import tw.com.investlife.R
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AdjustedInventoryLot
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.PendingDcaItem
import tw.com.investlife.domain.usecase.PledgeLoanStatusSummary
import java.math.BigDecimal
import java.time.LocalDate

enum class AccountDetailTab(@param:StringRes val labelRes: Int) {
    FUNDS(R.string.tab_funds),
    INVENTORY(R.string.tab_inventory),
    REALIZED(R.string.tab_realized),
    DIVIDEND(R.string.tab_dividend),
    PLEDGE(R.string.tab_pledge),
}

enum class DateRangeFilter(@param:StringRes val labelRes: Int) {
    ALL(R.string.filter_all),
    THIS_MONTH(R.string.filter_this_month),
    THREE_MONTHS(R.string.filter_three_months),
    SIX_MONTHS(R.string.filter_six_months),
    YTD(R.string.filter_ytd),
    ONE_YEAR(R.string.filter_one_year),
}

enum class SortDirection(@param:StringRes val labelRes: Int) {
    DESC(R.string.sort_dir_desc),
    ASC(R.string.sort_dir_asc),
}

/**
 * 庫存損益頁 14 種排序條件
 */
enum class HoldingSortField(@param:StringRes val labelRes: Int) {
    MANUAL(R.string.sort_holding_manual),
    STOCK_SYMBOL(R.string.sort_holding_symbol),
    STOCK_NAME(R.string.sort_holding_name),
    CURRENT_PRICE(R.string.sort_holding_price),
    DAILY_CHANGE_AMOUNT(R.string.sort_holding_daily_amount),
    DAILY_CHANGE_PERCENT(R.string.sort_holding_daily_percent),
    TODAY_PNL(R.string.sort_holding_today_pnl),
    MARKET_VALUE(R.string.sort_holding_market_value),
    TOTAL_COST(R.string.sort_holding_total_cost),
    SHARES(R.string.sort_holding_shares),
    AVERAGE_COST(R.string.sort_holding_avg_cost),
    UNREALIZED_PNL(R.string.sort_holding_unrealized),
    RETURN_RATE(R.string.sort_holding_return_rate),
    DIVIDEND_YIELD(R.string.sort_holding_yield),
}

enum class CashFlowSortOption(@param:StringRes val labelRes: Int) {
    DATE_DESC(R.string.sort_cashflow_date_desc),
    DATE_ASC(R.string.sort_cashflow_date_asc),
    AMOUNT_DESC(R.string.sort_cashflow_amount_desc),
    AMOUNT_ASC(R.string.sort_cashflow_amount_asc),
}

enum class RealizedSortOption(@param:StringRes val labelRes: Int) {
    PNL_DESC(R.string.sort_realized_pnl_desc),
    PNL_ASC(R.string.sort_realized_pnl_asc),
    RETURN_DESC(R.string.sort_realized_return_desc),
    COST_DESC(R.string.sort_realized_cost_desc),
    LATEST_DESC(R.string.sort_realized_latest_desc),
}

enum class DividendSortOption(@param:StringRes val labelRes: Int) {
    PAY_DATE_DESC(R.string.sort_dividend_pay_desc),
    PAY_DATE_ASC(R.string.sort_dividend_pay_asc),
    NET_CASH_DESC(R.string.sort_dividend_cash_desc),
    STOCK_SYMBOL_ASC(R.string.sort_dividend_symbol_asc),
}

@Immutable
data class StockFilterOption(
    val symbol: String,
    val name: String,
)

@Immutable
data class StockSuggestionUiModel(
    val symbol: String,
    val name: String,
    val marketLabel: String,
    val isEtf: Boolean,
    val lastPrice: BigDecimal? = null,
    val changeAmount: BigDecimal = BigDecimal.ZERO,
    val changePercent: BigDecimal = BigDecimal.ZERO,
    val heldShares: BigDecimal = BigDecimal.ZERO,
    val averageCost: BigDecimal = BigDecimal.ZERO,
    val isRecent: Boolean = false,
)

@Immutable
data class MarginMaintenanceUiModel(
    val maintenanceRatioPercent: BigDecimal?,
    val riskLevel: PledgeRiskLevel,
    val warningRatioPercent: BigDecimal,
    val callRatioPercent: BigDecimal,
    val marginCollateralMarketValue: BigDecimal,
    val marginLoanOutstanding: BigDecimal,
    val shortCollateralReceivable: BigDecimal,
    val shortMarketValueForMaintenance: BigDecimal,
    val missingQuoteSymbols: List<String> = emptyList(),
)

@Immutable
data class FundsTabState(
    val totalDeposited: BigDecimal = BigDecimal.ZERO,
    val totalWithdrawn: BigDecimal = BigDecimal.ZERO,
    val cashBalance: BigDecimal = BigDecimal.ZERO,
    val investedCapital: BigDecimal = BigDecimal.ZERO,
    val withdrawableProfit: BigDecimal = BigDecimal.ZERO,
    val rawWithdrawableProfit: BigDecimal = withdrawableProfit,
    val pledgeLoanOutstanding: BigDecimal = BigDecimal.ZERO,
    val marginLoanOutstanding: BigDecimal = BigDecimal.ZERO,
    val marginMaintenance: MarginMaintenanceUiModel? = null,
    val items: List<CashFlow> = emptyList(),
)

@Immutable
data class InventoryHoldingUiModel(
    val stockSymbol: String,
    val stockName: String,
    val currentPrice: BigDecimal,
    val dailyChangeAmount: BigDecimal,
    val dailyChangePercent: BigDecimal,
    val dividendYieldPercent: BigDecimal,
    val shares: BigDecimal,
    val averageCost: BigDecimal,
    val totalCost: BigDecimal,
    val marketValue: BigDecimal,
    val todayPnl: BigDecimal,
    val unrealizedPnl: BigDecimal,
    val returnRatePercent: BigDecimal,
    val customSortOrder: Int,
    val lots: List<AdjustedInventoryLot>,
    val isShortPosition: Boolean = false,
    val pledgedShares: BigDecimal = BigDecimal.ZERO,
)

@Immutable
data class InventoryTabState(
    val pinSummaryBar: Boolean = true,
    val todayPnl: BigDecimal = BigDecimal.ZERO,
    val todayPnlPercent: BigDecimal = BigDecimal.ZERO,
    val cumulativeUnrealizedPnl: BigDecimal = BigDecimal.ZERO,
    val cumulativeReturnRatePercent: BigDecimal = BigDecimal.ZERO,
    val totalMarketValue: BigDecimal = BigDecimal.ZERO,
    val totalCost: BigDecimal = BigDecimal.ZERO,
    val holdings: List<InventoryHoldingUiModel> = emptyList(),
    val shortHoldings: List<InventoryHoldingUiModel> = emptyList(),
    val isRefreshingQuotes: Boolean = false,
    val isUserRefreshing: Boolean = false,
    val lastQuoteUpdatedMillis: Long? = null,
    val isIntradayQuote: Boolean = false,
    val quoteDate: LocalDate? = null,
    val pendingDcaItems: List<PendingDcaItem> = emptyList(),
)

@Immutable
data class PledgeableHoldingOption(
    val stockSymbol: String,
    val stockName: String,
    val spotShares: BigDecimal,
    val pledgedShares: BigDecimal,
    val pledgeableShares: BigDecimal,
)

@Immutable
data class RealizedStockGroupUiModel(
    val stockSymbol: String,
    val stockName: String,
    val totalMatchedShares: BigDecimal,
    val avgBuyCost: BigDecimal,
    val avgSellPrice: BigDecimal,
    val totalFee: BigDecimal,
    val totalTax: BigDecimal,
    val totalMatchedCost: BigDecimal,
    val totalNetProceeds: BigDecimal,
    val totalRealizedPnl: BigDecimal,
    val returnRatePercent: BigDecimal,
    val latestCloseDate: LocalDate,
    val matches: List<TradeLotMatch>,
)

/** @property deleteBlocker 不能刪除的原因；null 表示可以刪除 */
@Immutable
data class TradeDetailUiModel(
    val transaction: Transaction,
    val deleteBlocker: String?,
)

/** 補登較早交易、修改或刪除交易，等待使用者確認重算影響 */
@Immutable
data class PendingTradeReplayUiModel(
    val preview: tw.com.investlife.domain.usecase.TradeReplayPreview,
    val isSubmitting: Boolean = false,
)

@Immutable
data class SellableHoldingOption(
    val stockSymbol: String,
    val stockName: String,
    val totalAvailableShares: BigDecimal,
    val latestPrice: BigDecimal,
    val latestTradeDate: LocalDate,
    val lots: List<AdjustedInventoryLot>,
    val rawLots: List<InventoryLot> = emptyList(),
    val transactions: List<Transaction> = emptyList(),
    val splits: List<StockSplit> = emptyList(),
    val lotOriginTypeById: Map<Long, tw.com.investlife.domain.model.TradeType> = emptyMap(),
    val pledgedShares: BigDecimal = BigDecimal.ZERO,
    val latestQuoteDate: LocalDate? = null,
    val latestQuotePrice: BigDecimal? = null,
) {
    /**
     * 判斷這檔的交易使用分割前或分割後單位，條件和存檔時相同：還沒有分割後的交易時，以正要記錄的 [price] 比較。
     * 尚未輸入成交價時才用報價。
     */
    fun unitDatesForTrade(date: LocalDate, price: BigDecimal?): Map<Long, LocalDate> =
        ApplyStockSplitUseCase.findUnitDates(
            splitsForSymbol = splits,
            transactions = transactions,
            pendingTrade = price?.takeIf { it.signum() > 0 }?.let {
                ExecuteTradeRequest(
                    accountId = transactions.firstOrNull()?.accountId ?: 0L,
                    stockSymbol = stockSymbol,
                    stockName = stockName,
                    tradeType = TradeType.SELL_CASH,
                    shares = BigDecimal.ONE,
                    price = it,
                    date = date,
                )
            },
            referencePrice = latestQuoteDate?.let { quoteDate ->
                latestQuotePrice?.takeIf { it.signum() > 0 }?.let { quoteDate to it }
            },
        )
}

@Immutable
data class RealizedTabState(
    val totalHoldingCost: BigDecimal = BigDecimal.ZERO,
    val totalRealizedPnl: BigDecimal = BigDecimal.ZERO,
    /** 有平倉的股票合計報酬率；只有股利、沒有平倉時為 null */
    val totalReturnRatePercent: BigDecimal? = null,
    val groups: List<RealizedStockGroupUiModel> = emptyList(),
    val sellableHoldings: List<SellableHoldingOption> = emptyList(),
)

@Immutable
data class DividendItemUiModel(
    val dividend: Dividend,
    val stockSharesReceived: BigDecimal,
)

@Immutable
data class DividendTabState(
    val totalNetCash: BigDecimal = BigDecimal.ZERO,
    val totalStockShares: BigDecimal = BigDecimal.ZERO,
    val items: List<DividendItemUiModel> = emptyList(),
)

@Immutable
data class PledgeLoanUiModel(
    val summary: PledgeLoanStatusSummary,
    val events: List<PledgeLoanEvent> = emptyList(),
)

@Immutable
data class PledgeTabState(
    val totalOutstandingPrincipal: BigDecimal = BigDecimal.ZERO,
    val totalCollateralMarketValue: BigDecimal = BigDecimal.ZERO,
    val overallMaintenanceRatioPercent: BigDecimal? = null,
    val overallRiskLevel: PledgeRiskLevel = PledgeRiskLevel.SAFE,
    val cumulativeInterestAndFees: BigDecimal = BigDecimal.ZERO,
    val investedCapital: BigDecimal = BigDecimal.ZERO,
    val marginLoanOutstanding: BigDecimal = BigDecimal.ZERO,
    val loans: List<PledgeLoanUiModel> = emptyList(),
)

@Immutable
data class AccountDetailUiState(
    val isLoading: Boolean = true,
    val account: Account? = null,
    val selectedTab: AccountDetailTab = AccountDetailTab.INVENTORY,
    val dateRangeFilter: DateRangeFilter = DateRangeFilter.ALL,
    val selectedStockSymbols: Set<String> = emptySet(),
    val availableStocks: List<StockFilterOption> = emptyList(),
    val recentTenStocks: List<StockFilterOption> = emptyList(),
    val stockDirectory: List<StockSuggestionUiModel> = emptyList(),
    val isPrivacyMode: Boolean = false,
    val manualLotSelectionEnabled: Boolean = false,
    val feeRoundingMode: tw.com.investlife.domain.model.FeeRoundingMode =
        tw.com.investlife.domain.model.FeeRoundingMode.FLOOR,
    val cashFlowSort: CashFlowSortOption = CashFlowSortOption.DATE_DESC,
    val holdingSortField: HoldingSortField = HoldingSortField.MANUAL,
    val holdingSortDirection: SortDirection = SortDirection.ASC,
    val realizedSort: RealizedSortOption = RealizedSortOption.LATEST_DESC,
    val dividendSort: DividendSortOption = DividendSortOption.PAY_DATE_DESC,
    val fundsTab: FundsTabState = FundsTabState(),
    val inventoryTab: InventoryTabState = InventoryTabState(),
    val realizedTab: RealizedTabState = RealizedTabState(),
    val dividendTab: DividendTabState = DividendTabState(),
    val pledgeTab: PledgeTabState = PledgeTabState(),
    val marginMaintenance: MarginMaintenanceUiModel? = null,
    val unfilteredLongHoldings: List<InventoryHoldingUiModel> = emptyList(),
    val pledgeableHoldings: List<PledgeableHoldingOption> = emptyList(),
    val autoOpenPendingDca: PendingDcaItem? = null,
    val isRefreshingQuotes: Boolean = false,
    val errorMessage: String? = null,
)

fun resolveInitialCloseTradeType(
    holding: SellableHoldingOption?,
    isShortPosition: Boolean,
): tw.com.investlife.domain.model.TradeType {
    val origins = holding?.lotOriginTypeById?.values.orEmpty()
    return if (isShortPosition) {
        when {
            origins.any {
                it == tw.com.investlife.domain.model.TradeType.SELL_SHORT ||
                    it == tw.com.investlife.domain.model.TradeType.DAY_TRADE_SHORT_SELL
            } -> tw.com.investlife.domain.model.TradeType.BUY_SHORT
            origins.any { it == tw.com.investlife.domain.model.TradeType.DAY_TRADE_SELL_FIRST } ->
                tw.com.investlife.domain.model.TradeType.DAY_TRADE_BUY_FIRST
            else -> tw.com.investlife.domain.model.TradeType.BUY_SHORT
        }
    } else {
        when {
            origins.any { it in tw.com.investlife.domain.model.TradeType.SPOT_CASH_ORIGIN_TYPES } ->
                tw.com.investlife.domain.model.TradeType.SELL_CASH
            origins.any {
                it == tw.com.investlife.domain.model.TradeType.BUY_MARGIN ||
                    it == tw.com.investlife.domain.model.TradeType.DAY_TRADE_MARGIN_BUY
            } -> tw.com.investlife.domain.model.TradeType.SELL_MARGIN
            else -> tw.com.investlife.domain.model.TradeType.SELL_CASH
        }
    }
}

fun resolveInitialAddTradeType(
    holding: SellableHoldingOption?,
    isShortPosition: Boolean,
): tw.com.investlife.domain.model.TradeType {
    val origins = holding?.lotOriginTypeById?.values.orEmpty()
    return if (isShortPosition) {
        if (origins.isNotEmpty() && origins.all { it == tw.com.investlife.domain.model.TradeType.DAY_TRADE_SELL_FIRST }) {
            tw.com.investlife.domain.model.TradeType.DAY_TRADE_SELL_FIRST
        } else {
            tw.com.investlife.domain.model.TradeType.SELL_SHORT
        }
    } else {
        val hasSpot = origins.any { it in tw.com.investlife.domain.model.TradeType.SPOT_CASH_ORIGIN_TYPES }
        val hasMargin = origins.any {
            it == tw.com.investlife.domain.model.TradeType.BUY_MARGIN ||
                it == tw.com.investlife.domain.model.TradeType.DAY_TRADE_MARGIN_BUY
        }
        if (!hasSpot && hasMargin) {
            tw.com.investlife.domain.model.TradeType.BUY_MARGIN
        } else {
            tw.com.investlife.domain.model.TradeType.BUY_CASH
        }
    }
}
