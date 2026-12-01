package tw.com.investlife.ui.analytics

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.FundsAnalyticsReport
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.DailyValuePoint
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.analytics.HoldingsAnalyticsReport
import tw.com.investlife.domain.analytics.PortfolioFacts
import tw.com.investlife.domain.model.Account

enum class AnalyticsMode(@param:StringRes val labelRes: Int) {
    FUNDS(R.string.analytics_mode_funds),
    HOLDINGS(R.string.analytics_mode_holdings),
    HEALTH(R.string.analytics_mode_health),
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
    val portfolioFacts: PortfolioFacts? = null,
    val diagnosticThresholds: DiagnosticThresholds = DiagnosticThresholds(),
    val dailyValues: List<DailyValuePoint> = emptyList(),
    val hasLoadError: Boolean = false,
    val errorMessage: String? = null,
)
