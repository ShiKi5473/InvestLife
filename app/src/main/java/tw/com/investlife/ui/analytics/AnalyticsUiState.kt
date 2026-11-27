package tw.com.investlife.ui.analytics

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.FundsAnalyticsReport
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.HoldingsAnalyticsReport
import tw.com.investlife.domain.model.Account

enum class AnalyticsMode(val label: String) {
    FUNDS("帳戶資金分析"),
    HOLDINGS("庫存損益分析"),
}

@Immutable
data class AnalyticsUiState(
    val isLoading: Boolean = true,
    val mode: AnalyticsMode = AnalyticsMode.FUNDS,
    val selectedAccountId: Long? = null, // null = 全部計入彙總帳戶
    val accounts: List<Account> = emptyList(),
    val fundsPeriod: AnalyticsPeriod = AnalyticsPeriod.MONTH,
    val trendPeriod: AnalyticsPeriod = AnalyticsPeriod.MONTH,
    val trendScope: HoldingTrendScope = HoldingTrendScope.ALL_HISTORICAL,
    val selectedTrendSymbol: String? = null,
    val donutDimension: DonutDimension = DonutDimension.MARKET_VALUE,
    val isPrivacyMode: Boolean = false,
    val fundsReport: FundsAnalyticsReport? = null,
    val holdingsReport: HoldingsAnalyticsReport? = null,
)
