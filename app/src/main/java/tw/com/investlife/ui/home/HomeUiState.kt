package tw.com.investlife.ui.home

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AccountMetrics
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.PendingDcaItem
import java.math.BigDecimal
import java.time.LocalDate

@Immutable
sealed interface HomeLiabilityRoute {
    data object None : HomeLiabilityRoute
    data object PledgeOverview : HomeLiabilityRoute
    data object CreditLoanManage : HomeLiabilityRoute
    data class AccountMargin(val accountId: Long) : HomeLiabilityRoute
    data class Mixed(
        val hasPledge: Boolean,
        val hasCredit: Boolean,
        val marginAccountId: Long?,
    ) : HomeLiabilityRoute
}

@Immutable
data class HomeSummaryUiModel(
    val includedAccountCount: Int = 0,
    val totalPresentValue: BigDecimal = BigDecimal.ZERO,
    val totalInvestedCapital: BigDecimal = BigDecimal.ZERO,
    val totalLiabilities: BigDecimal = BigDecimal.ZERO,
    val liabilityRoute: HomeLiabilityRoute = HomeLiabilityRoute.None,
    val todayPnl: BigDecimal = BigDecimal.ZERO,
    val todayPnlPercent: BigDecimal = BigDecimal.ZERO,
    val totalPnl: BigDecimal = BigDecimal.ZERO,
    val totalReturnRatePercent: BigDecimal = BigDecimal.ZERO,
    val annualizedXirrPercent: BigDecimal? = null,
    val isXirrPeriodTooShort: Boolean = false,
    val showAnnualizedReturn: Boolean = true,
)

@Immutable
data class AccountCardUiModel(
    val account: Account,
    val metrics: AccountMetrics,
    val todayPnl: BigDecimal,
)

@Immutable
data class MonthlyDividendEstimateUiModel(
    val yearMonthLabel: String = "",
    val recordCount: Int = 0,
    val estimatedCashTotal: BigDecimal = BigDecimal.ZERO,
    val estimatedStockSharesTotal: BigDecimal = BigDecimal.ZERO,
    val primaryAccountId: Long? = null,
)

@Immutable
data class RecentTransactionUiModel(
    val id: Long,
    val accountId: Long,
    val accountName: String,
    val stockSymbol: String,
    val stockName: String,
    val tradeType: TradeType,
    val shares: BigDecimal,
    val price: BigDecimal,
    val netAmount: BigDecimal,
    val date: LocalDate,
)

@Immutable
data class MarginAlertAccountUiModel(
    val accountId: Long,
    val accountName: String,
    val maintenanceRatioPercent: BigDecimal?,
    val riskLevel: PledgeRiskLevel,
    val warningRatioPercent: BigDecimal,
    val callRatioPercent: BigDecimal,
    val missingQuoteSymbols: List<String> = emptyList(),
)

@Immutable
data class HomeUiState(
    val isLoading: Boolean = true,
    val summary: HomeSummaryUiModel = HomeSummaryUiModel(),
    val accounts: List<AccountCardUiModel> = emptyList(),
    val marginAlertAccounts: List<MarginAlertAccountUiModel> = emptyList(),
    val monthlyDividend: MonthlyDividendEstimateUiModel = MonthlyDividendEstimateUiModel(),
    val recentTransactions: List<RecentTransactionUiModel> = emptyList(),
    val pendingDcaItems: List<PendingDcaItem> = emptyList(),
    val isPrivacyMode: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val isRefreshingQuotes: Boolean = false,
    val isUserRefreshing: Boolean = false,
    val lastQuoteUpdatedMillis: Long? = null,
    val isIntradayQuote: Boolean = false,
    val quoteDate: LocalDate? = null,
    val errorMessage: String? = null,
)
