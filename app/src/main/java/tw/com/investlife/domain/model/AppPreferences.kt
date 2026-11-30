package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable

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
)
