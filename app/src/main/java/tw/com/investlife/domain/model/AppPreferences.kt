package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import java.time.LocalDate

/**
 * 健檢「股息覆蓋倍數」與借款支出計算口徑
 */
enum class IncomeCoverageBasis {
    /** 僅含利息（融資估算利息 + 質押估算利息 + 信貸本期表定利息） */
    INTEREST_ONLY,

    /** 含本金（再加上信貸本期表定應還本金） */
    PRINCIPAL_AND_INTEREST,
}

/**
 * 使用者全域設定與帳務計算偏好
 */
@Immutable
data class AppPreferences(
    val adjustCostWithDividendInventory: Boolean = false,
    val adjustCostWithDividendRealized: Boolean = false,
    val includeFeeDiscountInUnrealized: Boolean = false,
    val feeRoundingMode: FeeRoundingMode = FeeRoundingMode.FLOOR,
    val manualLotSelectionEnabled: Boolean = false,
    val showHomeAnnualizedReturn: Boolean = true,
    val pinInventorySummaryBar: Boolean = true,
    val privacyMaskEnabled: Boolean = false,
    val preventRecentsScreenshot: Boolean = true,
    val keepScreenOn: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val biometricLockEnabled: Boolean = false,
    val autoRefreshQuotesEnabled: Boolean = true,
    /** 是否啟用外部靜態資料包同步（預設關閉） */
    val staticBundleEnabled: Boolean = false,
    /** 是否啟用盤中 Yahoo 備援報價（預設關閉；啟用會送出持股代號） */
    val yahooFallbackEnabled: Boolean = false,
    /** 上次外部資料包同步成功時間（epoch millis） */
    val lastBundleSyncEpochMillis: Long? = null,
    /** 上次外部資料包記錄之最新收盤日 */
    val latestBundleEodDate: LocalDate? = null,
    /** 投資健檢門檻（未設定時使用預設值） */
    val diagnosticThresholds: DiagnosticThresholds = DiagnosticThresholds(),
    /** 健檢股息覆蓋倍數口徑（僅利息／含本金） */
    val incomeCoverageBasis: IncomeCoverageBasis = IncomeCoverageBasis.INTEREST_ONLY,
    /** 是否記錄自然語言快速記帳的解析失敗句（僅存本機，預設關閉，供後續 P8-0 評估用） */
    val failedParseLogEnabled: Boolean = false,
    /** 是否在開啟 App 時自動檢查 GitHub 上的新版本 */
    val autoUpdateCheckEnabled: Boolean = true,
    /** 上次成功檢查更新的時間（epoch millis） */
    val lastUpdateCheckEpochMillis: Long? = null,
    /** 使用者選擇略過的版本，不再自動提示 */
    val skippedUpdateVersion: String? = null,
)
