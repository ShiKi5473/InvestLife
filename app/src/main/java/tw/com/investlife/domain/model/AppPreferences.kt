package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import java.time.LocalDate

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
)
