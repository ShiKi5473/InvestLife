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
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.ThemeMode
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
        val LAST_AUTO_IMPORTED_MODIFIED_MILLIS =
            longPreferencesKey("last_auto_imported_modified_millis")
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

    suspend fun getLastAutoImportedModifiedMillis(): Long =
        dataStore.data.first()[Keys.LAST_AUTO_IMPORTED_MODIFIED_MILLIS] ?: 0L

    suspend fun setLastAutoImportedModifiedMillis(millis: Long) {
        dataStore.edit { it[Keys.LAST_AUTO_IMPORTED_MODIFIED_MILLIS] = millis }
    }
}
