package tw.com.investlife.data.local.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.model.AppPreferences
import java.math.BigDecimal
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.ThemeMode
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserPreferencesDataSource @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private object Keys {
        val ADJUST_COST_WITH_DIVIDEND_INVENTORY =
            booleanPreferencesKey("adjust_cost_with_dividend_inventory")
        val ADJUST_COST_WITH_DIVIDEND_REALIZED =
            booleanPreferencesKey("adjust_cost_with_dividend_realized")
        val INCLUDE_FEE_DISCOUNT_IN_UNREALIZED =
            booleanPreferencesKey("include_fee_discount_in_unrealized")
        val FEE_ROUNDING_MODE = stringPreferencesKey("fee_rounding_mode")
        val MANUAL_LOT_SELECTION_ENABLED =
            booleanPreferencesKey("manual_lot_selection_enabled")
        val SHOW_HOME_ANNUALIZED_RETURN =
            booleanPreferencesKey("show_home_annualized_return")
        val PIN_INVENTORY_SUMMARY_BAR =
            booleanPreferencesKey("pin_inventory_summary_bar")
        val PRIVACY_MASK_ENABLED = booleanPreferencesKey("privacy_mask_enabled")
        val PREVENT_RECENTS_SCREENSHOT =
            booleanPreferencesKey("prevent_recents_screenshot")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val BIOMETRIC_LOCK_ENABLED = booleanPreferencesKey("biometric_lock_enabled")
        val AUTO_REFRESH_QUOTES_ENABLED = booleanPreferencesKey("auto_refresh_quotes_enabled")
        val STATIC_BUNDLE_ENABLED = booleanPreferencesKey("static_bundle_enabled")
        val YAHOO_FALLBACK_ENABLED = booleanPreferencesKey("yahoo_fallback_enabled")
        val LAST_BUNDLE_SYNC_EPOCH_MILLIS = longPreferencesKey("last_bundle_sync_epoch_millis")
        val LATEST_BUNDLE_EOD_EPOCH_DAY = longPreferencesKey("latest_bundle_eod_epoch_day")
        val LAST_AUTO_IMPORTED_MODIFIED_MILLIS =
            longPreferencesKey("last_auto_imported_modified_millis")

        // 投資健檢門檻（BigDecimal 以 toPlainString 字串儲存）
        val DIAG_SINGLE_STOCK_WARNING = stringPreferencesKey("diag_single_stock_warning")
        val DIAG_SINGLE_STOCK_DANGER = stringPreferencesKey("diag_single_stock_danger")
        val DIAG_TOP3_WARNING = stringPreferencesKey("diag_top3_warning")
        val DIAG_LEVERAGE_WARNING = stringPreferencesKey("diag_leverage_warning")
        val DIAG_LEVERAGE_DANGER = stringPreferencesKey("diag_leverage_danger")
        val DIAG_PLEDGE_STRESS_WARNING_DROP = stringPreferencesKey("diag_pledge_stress_warning_drop")
        val DIAG_PLEDGE_STRESS_DANGER_DROP = stringPreferencesKey("diag_pledge_stress_danger_drop")
        val DIAG_INCOME_COVERAGE_WARNING = stringPreferencesKey("diag_income_coverage_warning")
        val DIAG_INCOME_COVERAGE_DANGER = stringPreferencesKey("diag_income_coverage_danger")
        val DIAG_DRAWDOWN_WARNING = stringPreferencesKey("diag_drawdown_warning")
        val DIAG_DRAWDOWN_DANGER = stringPreferencesKey("diag_drawdown_danger")
    }

    private fun readThresholds(prefs: Preferences): DiagnosticThresholds {
        val defaults = DiagnosticThresholds()
        fun read(key: Preferences.Key<String>, fallback: BigDecimal): BigDecimal =
            prefs[key]?.toBigDecimalOrNull() ?: fallback

        val stored = DiagnosticThresholds(
            singleStockWarningPercent = read(Keys.DIAG_SINGLE_STOCK_WARNING, defaults.singleStockWarningPercent),
            singleStockDangerPercent = read(Keys.DIAG_SINGLE_STOCK_DANGER, defaults.singleStockDangerPercent),
            top3WarningPercent = read(Keys.DIAG_TOP3_WARNING, defaults.top3WarningPercent),
            leverageWarningPercent = read(Keys.DIAG_LEVERAGE_WARNING, defaults.leverageWarningPercent),
            leverageDangerPercent = read(Keys.DIAG_LEVERAGE_DANGER, defaults.leverageDangerPercent),
            pledgeStressWarningDropPercent =
                read(Keys.DIAG_PLEDGE_STRESS_WARNING_DROP, defaults.pledgeStressWarningDropPercent),
            pledgeStressDangerDropPercent =
                read(Keys.DIAG_PLEDGE_STRESS_DANGER_DROP, defaults.pledgeStressDangerDropPercent),
            incomeCoverageWarningRatio =
                read(Keys.DIAG_INCOME_COVERAGE_WARNING, defaults.incomeCoverageWarningRatio),
            incomeCoverageDangerRatio =
                read(Keys.DIAG_INCOME_COVERAGE_DANGER, defaults.incomeCoverageDangerRatio),
            drawdownWarningPercent = read(Keys.DIAG_DRAWDOWN_WARNING, defaults.drawdownWarningPercent),
            drawdownDangerPercent = read(Keys.DIAG_DRAWDOWN_DANGER, defaults.drawdownDangerPercent),
        )
        // 儲存值組合不合理時（例如檔案被手動修改）整組退回預設值
        return if (stored.isValid()) stored else defaults
    }

    val preferencesFlow: Flow<AppPreferences> = dataStore.data.map { prefs ->
        val rawRounding = prefs[Keys.FEE_ROUNDING_MODE]
        val roundingMode = FeeRoundingMode.entries.firstOrNull { it.name == rawRounding }
            ?: FeeRoundingMode.FLOOR

        val rawTheme = prefs[Keys.THEME_MODE]
        val themeMode = ThemeMode.entries.firstOrNull { it.name == rawTheme }
            ?: ThemeMode.DARK

        AppPreferences(
            adjustCostWithDividendInventory =
                prefs[Keys.ADJUST_COST_WITH_DIVIDEND_INVENTORY] ?: false,
            adjustCostWithDividendRealized =
                prefs[Keys.ADJUST_COST_WITH_DIVIDEND_REALIZED] ?: false,
            includeFeeDiscountInUnrealized =
                prefs[Keys.INCLUDE_FEE_DISCOUNT_IN_UNREALIZED] ?: false,
            feeRoundingMode = roundingMode,
            manualLotSelectionEnabled = prefs[Keys.MANUAL_LOT_SELECTION_ENABLED] ?: false,
            showHomeAnnualizedReturn = prefs[Keys.SHOW_HOME_ANNUALIZED_RETURN] ?: true,
            pinInventorySummaryBar = prefs[Keys.PIN_INVENTORY_SUMMARY_BAR] ?: true,
            privacyMaskEnabled = prefs[Keys.PRIVACY_MASK_ENABLED] ?: false,
            preventRecentsScreenshot = prefs[Keys.PREVENT_RECENTS_SCREENSHOT] ?: true,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: false,
            themeMode = themeMode,
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK_ENABLED] ?: false,
            autoRefreshQuotesEnabled = prefs[Keys.AUTO_REFRESH_QUOTES_ENABLED] ?: true,
            staticBundleEnabled = prefs[Keys.STATIC_BUNDLE_ENABLED] ?: false,
            yahooFallbackEnabled = prefs[Keys.YAHOO_FALLBACK_ENABLED] ?: false,
            lastBundleSyncEpochMillis = prefs[Keys.LAST_BUNDLE_SYNC_EPOCH_MILLIS]?.takeIf { it > 0L },
            latestBundleEodDate = prefs[Keys.LATEST_BUNDLE_EOD_EPOCH_DAY]?.let { LocalDate.ofEpochDay(it) },
            diagnosticThresholds = readThresholds(prefs),
        )
    }

    suspend fun getSnapshot(): AppPreferences = preferencesFlow.first()

    suspend fun setAdjustCostWithDividendInventory(enabled: Boolean) {
        dataStore.edit { it[Keys.ADJUST_COST_WITH_DIVIDEND_INVENTORY] = enabled }
    }

    suspend fun setAdjustCostWithDividendRealized(enabled: Boolean) {
        dataStore.edit { it[Keys.ADJUST_COST_WITH_DIVIDEND_REALIZED] = enabled }
    }

    suspend fun setIncludeFeeDiscountInUnrealized(enabled: Boolean) {
        dataStore.edit { it[Keys.INCLUDE_FEE_DISCOUNT_IN_UNREALIZED] = enabled }
    }

    suspend fun setFeeRoundingMode(mode: FeeRoundingMode) {
        dataStore.edit { it[Keys.FEE_ROUNDING_MODE] = mode.name }
    }

    suspend fun setManualLotSelectionEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.MANUAL_LOT_SELECTION_ENABLED] = enabled }
    }

    suspend fun setShowHomeAnnualizedReturn(enabled: Boolean) {
        dataStore.edit { it[Keys.SHOW_HOME_ANNUALIZED_RETURN] = enabled }
    }

    suspend fun setPinInventorySummaryBar(enabled: Boolean) {
        dataStore.edit { it[Keys.PIN_INVENTORY_SUMMARY_BAR] = enabled }
    }

    suspend fun setPrivacyMaskEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.PRIVACY_MASK_ENABLED] = enabled }
    }

    suspend fun togglePrivacyMask() {
        dataStore.edit { prefs ->
            val current = prefs[Keys.PRIVACY_MASK_ENABLED] ?: false
            prefs[Keys.PRIVACY_MASK_ENABLED] = !current
        }
    }

    suspend fun setPreventRecentsScreenshot(enabled: Boolean) {
        dataStore.edit { it[Keys.PREVENT_RECENTS_SCREENSHOT] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        dataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setThemeMode(themeMode: ThemeMode) {
        dataStore.edit { it[Keys.THEME_MODE] = themeMode.name }
    }

    suspend fun toggleThemeMode() {
        dataStore.edit { prefs ->
            val current = ThemeMode.entries.firstOrNull { it.name == prefs[Keys.THEME_MODE] }
                ?: ThemeMode.DARK
            prefs[Keys.THEME_MODE] = if (current == ThemeMode.DARK) {
                ThemeMode.LIGHT.name
            } else {
                ThemeMode.DARK.name
            }
        }
    }

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.BIOMETRIC_LOCK_ENABLED] = enabled }
    }

    suspend fun setAutoRefreshQuotesEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_REFRESH_QUOTES_ENABLED] = enabled }
    }

    suspend fun setStaticBundleEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.STATIC_BUNDLE_ENABLED] = enabled }
    }

    suspend fun setYahooFallbackEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.YAHOO_FALLBACK_ENABLED] = enabled }
    }

    suspend fun setBundleSyncStatus(syncEpochMillis: Long, latestEodDate: LocalDate?) {
        dataStore.edit { prefs ->
            prefs[Keys.LAST_BUNDLE_SYNC_EPOCH_MILLIS] = syncEpochMillis
            if (latestEodDate != null) {
                prefs[Keys.LATEST_BUNDLE_EOD_EPOCH_DAY] = latestEodDate.toEpochDay()
            } else {
                prefs.remove(Keys.LATEST_BUNDLE_EOD_EPOCH_DAY)
            }
        }
    }

    suspend fun setDiagnosticThresholds(thresholds: DiagnosticThresholds) {
        require(thresholds.isValid()) { "健檢門檻設定不合理" }
        dataStore.edit { prefs ->
            prefs[Keys.DIAG_SINGLE_STOCK_WARNING] = thresholds.singleStockWarningPercent.toPlainString()
            prefs[Keys.DIAG_SINGLE_STOCK_DANGER] = thresholds.singleStockDangerPercent.toPlainString()
            prefs[Keys.DIAG_TOP3_WARNING] = thresholds.top3WarningPercent.toPlainString()
            prefs[Keys.DIAG_LEVERAGE_WARNING] = thresholds.leverageWarningPercent.toPlainString()
            prefs[Keys.DIAG_LEVERAGE_DANGER] = thresholds.leverageDangerPercent.toPlainString()
            prefs[Keys.DIAG_PLEDGE_STRESS_WARNING_DROP] = thresholds.pledgeStressWarningDropPercent.toPlainString()
            prefs[Keys.DIAG_PLEDGE_STRESS_DANGER_DROP] = thresholds.pledgeStressDangerDropPercent.toPlainString()
            prefs[Keys.DIAG_INCOME_COVERAGE_WARNING] = thresholds.incomeCoverageWarningRatio.toPlainString()
            prefs[Keys.DIAG_INCOME_COVERAGE_DANGER] = thresholds.incomeCoverageDangerRatio.toPlainString()
            prefs[Keys.DIAG_DRAWDOWN_WARNING] = thresholds.drawdownWarningPercent.toPlainString()
            prefs[Keys.DIAG_DRAWDOWN_DANGER] = thresholds.drawdownDangerPercent.toPlainString()
        }
    }

    suspend fun getLastAutoImportedModifiedMillis(): Long =
        dataStore.data.first()[Keys.LAST_AUTO_IMPORTED_MODIFIED_MILLIS] ?: 0L

    suspend fun setLastAutoImportedModifiedMillis(millis: Long) {
        dataStore.edit { it[Keys.LAST_AUTO_IMPORTED_MODIFIED_MILLIS] = millis }
    }
}
