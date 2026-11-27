package tw.com.investlife.ui.account.detail

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AdjustedInventoryLot
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.usecase.PledgeLoanStatusSummary
import java.math.BigDecimal
import java.time.LocalDate

enum class AccountDetailTab(val label: String) {
    FUNDS("帳戶資金"),
    INVENTORY("庫存損益"),
    REALIZED("實現損益"),
    DIVIDEND("股利發放"),
    PLEDGE("質押借款"),
}

enum class DateRangeFilter(val label: String) {
    ALL("全部"),
    THIS_MONTH("本月"),
    THREE_MONTHS("近三月"),
    SIX_MONTHS("近半年"),
    YTD("今年以來"),
    ONE_YEAR("近一年"),
}

enum class SortDirection(val label: String) {
    DESC("由大到小"),
    ASC("由小到大"),
}

/**
 * 庫存損益頁 14 種排序條件
 */
enum class HoldingSortField(val label: String) {
    MANUAL("手動排序（長按拖曳）"),
    STOCK_SYMBOL("股票代號"),
    STOCK_NAME("股票名稱"),
    CURRENT_PRICE("即時股價"),
    DAILY_CHANGE_AMOUNT("當日漲跌金額"),
    DAILY_CHANGE_PERCENT("當日漲跌幅 (%)"),
    TODAY_PNL("今日損益"),
    MARKET_VALUE("持有市值"),
    TOTAL_COST("持有總成本"),
    SHARES("庫存股數"),
    AVERAGE_COST("平均成本"),
    UNREALIZED_PNL("未實現損益"),
    RETURN_RATE("報酬率 (%)"),
    DIVIDEND_YIELD("現金殖利率 (%)"),
}

enum class CashFlowSortOption(val label: String) {
    DATE_DESC("日期新到舊"),
    DATE_ASC("日期舊到新"),
    AMOUNT_DESC("金額大到小"),
    AMOUNT_ASC("金額小到大"),
}

enum class RealizedSortOption(val label: String) {
    PNL_DESC("實現損益高到低"),
    PNL_ASC("實現損益低到高"),
    RETURN_DESC("報酬率高到低"),
    COST_DESC("持有成本高到低"),
    LATEST_DESC("最近沖銷日"),
}

enum class DividendSortOption(val label: String) {
    PAY_DATE_DESC("發放日新到舊"),
    PAY_DATE_ASC("發放日舊到新"),
    NET_CASH_DESC("實領金額高到低"),
    STOCK_SYMBOL_ASC("股票代號"),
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
data class FundsTabState(
    val totalDeposited: BigDecimal = BigDecimal.ZERO,
    val totalWithdrawn: BigDecimal = BigDecimal.ZERO,
    val cashBalance: BigDecimal = BigDecimal.ZERO,
    val investedCapital: BigDecimal = BigDecimal.ZERO,
    val withdrawableProfit: BigDecimal = BigDecimal.ZERO,
    val pledgeLoanOutstanding: BigDecimal = BigDecimal.ZERO,
    val marginLoanOutstanding: BigDecimal = BigDecimal.ZERO,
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

@Immutable
data class SellableHoldingOption(
    val stockSymbol: String,
    val stockName: String,
    val totalAvailableShares: BigDecimal,
    val latestPrice: BigDecimal,
    val latestTradeDate: LocalDate,
    val lots: List<AdjustedInventoryLot>,
    val rawLots: List<InventoryLot> = emptyList(),
    val splits: List<StockSplit> = emptyList(),
    val lotOriginTypeById: Map<Long, tw.com.investlife.domain.model.TradeType> = emptyMap(),
    val pledgedShares: BigDecimal = BigDecimal.ZERO,
)

@Immutable
data class RealizedTabState(
    val totalHoldingCost: BigDecimal = BigDecimal.ZERO,
    val totalRealizedPnl: BigDecimal = BigDecimal.ZERO,
    val totalReturnRatePercent: BigDecimal = BigDecimal.ZERO,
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
    val errorMessage: String? = null,
)
