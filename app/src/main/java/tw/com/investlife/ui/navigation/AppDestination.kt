package tw.com.investlife.ui.navigation

import kotlinx.serialization.Serializable

/**
 * Type-safe Navigation Compose 路由定義
 */
@Serializable
sealed interface AppDestination {
    @Serializable
    data object Home : AppDestination

    @Serializable
    data class AccountEditor(val accountId: Long = -1L) : AppDestination

    @Serializable
    data class AccountDetail(
        val accountId: Long,
        val initialTab: String? = null,
        val pendingDcaScheduleId: Long = -1L,
        val pendingDcaDueEpochDay: Long = -1L,
    ) : AppDestination

    @Serializable
    data object PledgeOverview : AppDestination

    @Serializable
    data object CreditLoanManage : AppDestination

    @Serializable
    data class RecurringSchedules(
        val initialType: String? = null,
        val initialTargetId: Long = -1L,
    ) : AppDestination

    @Serializable
    data object InvestmentAnalysis : AppDestination

    @Serializable
    data object ProfitCalculator : AppDestination

    @Serializable
    data object StockSplitManage : AppDestination

    @Serializable
    data object Settings : AppDestination
}
