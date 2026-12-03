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
import tw.com.investlife.domain.analytics.UnifiedStressTestReport
import tw.com.investlife.domain.analytics.UnifiedStressTestUseCase
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.IncomeCoverageBasis
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

enum class AnalyticsMode(@param:StringRes val labelRes: Int) {
    FUNDS(R.string.analytics_mode_funds),
    HOLDINGS(R.string.analytics_mode_holdings),
    HEALTH(R.string.analytics_mode_health),
}

enum class HistoryBackfillPhase {
    /** 沒有回補工作 */
    IDLE,

    /** 已排入，等待網路等條件 */
    QUEUED,

    /** 正在下載歷史收盤價 */
    DOWNLOADING,

    /** 下載完成，正在重建每日推估快照 */
    REBUILDING,

    /** 上次執行未完成，等待退避時間後自動續傳 */
    WAITING_RETRY,

    /** 重試次數用盡 */
    FAILED,
}

@Immutable
data class SymbolBackfillProgress(
    val symbol: String,
    val doneMonths: Int,
    val totalMonths: Int,
)

/**
 * 歷史市值回補的背景工作狀態。
 */
@Immutable
data class HistoryBackfillUiState(
    val phase: HistoryBackfillPhase = HistoryBackfillPhase.IDLE,
    val fetchedMonths: Int = 0,
    val totalMonths: Int = 0,
    val currentSymbol: String? = null,
    val currentMonth: YearMonth? = null,
    val symbolProgress: List<SymbolBackfillProgress> = emptyList(),
    /** 等待重試時的預計開始時間（epoch millis） */
    val nextRunAtMillis: Long? = null,
    /** 已執行次數（等待重試時 ≥ 1） */
    val attempt: Int = 0,
    /** 等待續傳的原因：true = 交易所限流或連線失敗，false = 正常分段下載 */
    val waitingBecauseBlocked: Boolean = true,
    /** 依剩餘月份與請求間隔估算的剩餘秒數 */
    val etaSeconds: Long? = null,
) {
    val isRunning: Boolean
        get() = phase == HistoryBackfillPhase.QUEUED ||
            phase == HistoryBackfillPhase.DOWNLOADING ||
            phase == HistoryBackfillPhase.REBUILDING
    val hasPendingRetry: Boolean get() = phase == HistoryBackfillPhase.WAITING_RETRY
    val lastFailed: Boolean get() = phase == HistoryBackfillPhase.FAILED
    val isVisible: Boolean get() = phase != HistoryBackfillPhase.IDLE

    /** 整體進度（0–1）：以各股票「已有資料月份／需要月份」加總計算，含先前已下載的月份 */
    val overallFraction: Float?
        get() {
            val total = symbolProgress.sumOf { it.totalMonths }
            if (total > 0) return symbolProgress.sumOf { it.doneMonths }.toFloat() / total
            return if (totalMonths > 0) fetchedMonths.toFloat() / totalMonths else null
        }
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
    val unifiedStressTest: UnifiedStressTestReport? = null,
    val stressTargetMaintenanceRatioPercent: BigDecimal = UnifiedStressTestUseCase.DEFAULT_TARGET_MAINTENANCE_RATIO_PERCENT,
    val diagnosticThresholds: DiagnosticThresholds = DiagnosticThresholds(),
    val incomeCoverageBasis: IncomeCoverageBasis = IncomeCoverageBasis.INTEREST_ONLY,
    val dailyValues: List<DailyValuePoint> = emptyList(),
    /** 目前帳戶範圍內最早一筆交易日（判斷是否需要回補歷史市值） */
    val firstTransactionDate: LocalDate? = null,
    val staticBundleEnabled: Boolean = false,
    val hasLoadError: Boolean = false,
    val errorMessage: String? = null,
)
