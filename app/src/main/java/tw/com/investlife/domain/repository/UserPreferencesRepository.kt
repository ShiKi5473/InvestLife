package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.domain.model.ThemeMode
import java.time.LocalDate

/**
 * 使用者設定資料存取介面
 */
interface UserPreferencesRepository {
    val preferencesFlow: Flow<AppPreferences>
    suspend fun getSnapshot(): AppPreferences

    suspend fun setAdjustCostWithDividendInventory(enabled: Boolean)
    suspend fun setAdjustCostWithDividendRealized(enabled: Boolean)
    suspend fun setIncludeFeeDiscountInUnrealized(enabled: Boolean)
    suspend fun setFeeRoundingMode(mode: FeeRoundingMode)
    suspend fun setManualLotSelectionEnabled(enabled: Boolean)
    suspend fun setShowHomeAnnualizedReturn(enabled: Boolean)
    suspend fun setPinInventorySummaryBar(enabled: Boolean)
    suspend fun setPrivacyMaskEnabled(enabled: Boolean)
    suspend fun togglePrivacyMask()
    suspend fun setPreventRecentsScreenshot(enabled: Boolean)
    suspend fun setKeepScreenOn(enabled: Boolean)
    suspend fun setThemeMode(themeMode: ThemeMode)
    suspend fun toggleThemeMode()
    suspend fun setBiometricLockEnabled(enabled: Boolean)
    suspend fun setAutoRefreshQuotesEnabled(enabled: Boolean) {}
    suspend fun setStaticBundleEnabled(enabled: Boolean) {}
    suspend fun setYahooFallbackEnabled(enabled: Boolean) {}
    suspend fun setBundleSyncStatus(syncEpochMillis: Long, latestEodDate: LocalDate?) {}
    suspend fun setDiagnosticThresholds(thresholds: DiagnosticThresholds) {}
    suspend fun setIncomeCoverageBasis(basis: IncomeCoverageBasis) {}
    suspend fun setFailedParseLogEnabled(enabled: Boolean) {}
    suspend fun setAutoUpdateCheckEnabled(enabled: Boolean) {}
    suspend fun setLastUpdateCheck(epochMillis: Long) {}
    suspend fun setSkippedUpdateVersion(version: String) {}
    /** 歷史回補開始會查詢兩個交易所的時間；第一次呼叫時記下 [nowMillis] */
    suspend fun getOrInitBothExchangesSince(nowMillis: Long): Long

    suspend fun getLastAutoImportedModifiedMillis(): Long = 0L
    suspend fun setLastAutoImportedModifiedMillis(millis: Long) {}
}
