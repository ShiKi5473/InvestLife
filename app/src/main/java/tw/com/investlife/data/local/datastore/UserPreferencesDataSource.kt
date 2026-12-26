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
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.domain.model.ThemeMode
import java.math.BigDecimal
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
        val AUTO_UPDATE_CHECK_ENABLED = booleanPreferencesKey("auto_update_check_enabled")
        val LAST_UPDATE_CHECK_EPOCH_MILLIS = longPreferencesKey("last_update_check_epoch_millis")
        val SKIPPED_UPDATE_VERSION = stringPreferencesKey("skipped_update_version")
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
        val DIAG_EXPOSURE_MULTIPLIER_WARNING = stringPreferencesKey("diag_exposure_multiplier_warning")
        val DIAG_EXPOSURE_MULTIPLIER_DANGER = stringPreferencesKey("diag_exposure_multiplier_danger")
        val DIAG_SECTOR_CONCENTRATION_WARNING = stringPreferencesKey("diag_sector_concentration_warning")
        val DIAG_SECTOR_CONCENTRATION_DANGER = stringPreferencesKey("diag_sector_concentration_danger")
        val DIAG_OVERLAP_EXPOSURE_WARNING = stringPreferencesKey("diag_overlap_exposure_warning")
        val DIAG_OVERLAP_EXPOSURE_DANGER = stringPreferencesKey("diag_overlap_exposure_danger")
        val DIAG_RUNWAY_WARNING = stringPreferencesKey("diag_runway_warning")
        val DIAG_RUNWAY_DANGER = stringPreferencesKey("diag_runway_danger")
        val DIAG_NEGATIVE_CARRY_ENABLED = booleanPreferencesKey("diag_negative_carry_enabled")
        val DIAG_NEGATIVE_CARRY_TOLERANCE = stringPreferencesKey("diag_negative_carry_tolerance")
        val DIAG_MARGIN_MAINTENANCE_WARNING = stringPreferencesKey("diag_margin_maintenance_warning")
        val DIAG_MARGIN_MAINTENANCE_CALL = stringPreferencesKey("diag_margin_maintenance_call")
        val DIAG_INCOME_COVERAGE_BASIS = stringPreferencesKey("diag_income_coverage_basis")
        val FAILED_PARSE_LOG_ENABLED = booleanPreferencesKey("failed_parse_log_enabled")
        val BOTH_EXCHANGES_SINCE_EPOCH_MILLIS = longPreferencesKey("both_exchanges_since_epoch_millis")
    }

    private fun readPair(
        prefs: Preferences,
        warnKey: Preferences.Key<String>,
        dangerKey: Preferences.Key<String>,
        defaultWarn: BigDecimal,
        defaultDanger: BigDecimal,
        higherIsRiskier: Boolean,
        maxValue: BigDecimal? = null,
    ): Pair<BigDecimal, BigDecimal> {
        val warn = prefs[warnKey]?.toBigDecimalOrNull() ?: defaultWarn
        val danger = prefs[dangerKey]?.toBigDecimalOrNull() ?: defaultDanger
        val positiveOk = warn.signum() > 0 && danger.signum() > 0
        val capOk = maxValue == null || (warn <= maxValue && danger <= maxValue)
        val orderOk = if (higherIsRiskier) warn < danger else danger < warn
        return if (positiveOk && capOk && orderOk) warn to danger else defaultWarn to defaultDanger
    }

    private fun readSingle(
        prefs: Preferences,
        key: Preferences.Key<String>,
        defaultVal: BigDecimal,
        maxValue: BigDecimal? = null,
    ): BigDecimal {
        val value = prefs[key]?.toBigDecimalOrNull() ?: defaultVal
        val ok = value.signum() > 0 && (maxValue == null || value <= maxValue)
        return if (ok) value else defaultVal
    }

    private fun readThresholds(prefs: Preferences): DiagnosticThresholds {
        val d = DiagnosticThresholds()
        val (singleWarn, singleDanger) = readPair(
            prefs, Keys.DIAG_SINGLE_STOCK_WARNING, Keys.DIAG_SINGLE_STOCK_DANGER,
            d.singleStockWarningPercent, d.singleStockDangerPercent,
            higherIsRiskier = true, maxValue = FinancialConstants.HUNDRED,
        )
        val top3Warn = readSingle(prefs, Keys.DIAG_TOP3_WARNING, d.top3WarningPercent, maxValue = FinancialConstants.HUNDRED)
        val (leverageWarn, leverageDanger) = readPair(
            prefs, Keys.DIAG_LEVERAGE_WARNING, Keys.DIAG_LEVERAGE_DANGER,
            d.leverageWarningPercent, d.leverageDangerPercent,
            higherIsRiskier = true,
        )
        val (pledgeWarn, pledgeDanger) = readPair(
            prefs, Keys.DIAG_PLEDGE_STRESS_WARNING_DROP, Keys.DIAG_PLEDGE_STRESS_DANGER_DROP,
            d.pledgeStressWarningDropPercent, d.pledgeStressDangerDropPercent,
            higherIsRiskier = false, maxValue = FinancialConstants.HUNDRED,
        )
        val (incomeWarn, incomeDanger) = readPair(
            prefs, Keys.DIAG_INCOME_COVERAGE_WARNING, Keys.DIAG_INCOME_COVERAGE_DANGER,
            d.incomeCoverageWarningRatio, d.incomeCoverageDangerRatio,
            higherIsRiskier = false,
        )
        val (drawdownWarn, drawdownDanger) = readPair(
            prefs, Keys.DIAG_DRAWDOWN_WARNING, Keys.DIAG_DRAWDOWN_DANGER,
            d.drawdownWarningPercent, d.drawdownDangerPercent,
            higherIsRiskier = true, maxValue = FinancialConstants.HUNDRED,
        )
        val (exposureWarn, exposureDanger) = readPair(
            prefs, Keys.DIAG_EXPOSURE_MULTIPLIER_WARNING, Keys.DIAG_EXPOSURE_MULTIPLIER_DANGER,
            d.exposureMultiplierWarning, d.exposureMultiplierDanger,
            higherIsRiskier = true,
        )
        val (sectorWarn, sectorDanger) = readPair(
            prefs, Keys.DIAG_SECTOR_CONCENTRATION_WARNING, Keys.DIAG_SECTOR_CONCENTRATION_DANGER,
            d.sectorConcentrationWarningPercent, d.sectorConcentrationDangerPercent,
            higherIsRiskier = true, maxValue = FinancialConstants.HUNDRED,
        )
        val (overlapWarn, overlapDanger) = readPair(
            prefs, Keys.DIAG_OVERLAP_EXPOSURE_WARNING, Keys.DIAG_OVERLAP_EXPOSURE_DANGER,
            d.overlapExposureWarningPercent, d.overlapExposureDangerPercent,
            higherIsRiskier = true, maxValue = FinancialConstants.HUNDRED,
        )
        val (runwayWarn, runwayDanger) = readPair(
            prefs, Keys.DIAG_RUNWAY_WARNING, Keys.DIAG_RUNWAY_DANGER,
            d.runwayWarningMonths, d.runwayDangerMonths,
            higherIsRiskier = false,
        )
        val negativeCarryEnabled = prefs[Keys.DIAG_NEGATIVE_CARRY_ENABLED] ?: d.negativeCarryEnabled
        val negativeCarryTolerance = prefs[Keys.DIAG_NEGATIVE_CARRY_TOLERANCE]?.toBigDecimalOrNull()
            ?.takeIf { it >= BigDecimal("-100") && it <= FinancialConstants.HUNDRED }
            ?: d.negativeCarryTolerancePercent
        val (marginWarn, marginCall) = readPair(
            prefs, Keys.DIAG_MARGIN_MAINTENANCE_WARNING, Keys.DIAG_MARGIN_MAINTENANCE_CALL,
            d.marginMaintenanceWarningPercent, d.marginMaintenanceCallPercent,
            higherIsRiskier = false,
        )
        return DiagnosticThresholds(
            singleStockWarningPercent = singleWarn,
            singleStockDangerPercent = singleDanger,
            top3WarningPercent = top3Warn,
            leverageWarningPercent = leverageWarn,
            leverageDangerPercent = leverageDanger,
            pledgeStressWarningDropPercent = pledgeWarn,
            pledgeStressDangerDropPercent = pledgeDanger,
            incomeCoverageWarningRatio = incomeWarn,
            incomeCoverageDangerRatio = incomeDanger,
            drawdownWarningPercent = drawdownWarn,
            drawdownDangerPercent = drawdownDanger,
            exposureMultiplierWarning = exposureWarn,
            exposureMultiplierDanger = exposureDanger,
            sectorConcentrationWarningPercent = sectorWarn,
            sectorConcentrationDangerPercent = sectorDanger,
            overlapExposureWarningPercent = overlapWarn,
            overlapExposureDangerPercent = overlapDanger,
            runwayWarningMonths = runwayWarn,
            runwayDangerMonths = runwayDanger,
            negativeCarryEnabled = negativeCarryEnabled,
            negativeCarryTolerancePercent = negativeCarryTolerance,
            marginMaintenanceWarningPercent = marginWarn,
            marginMaintenanceCallPercent = marginCall,
        )
    }

    val preferencesFlow: Flow<AppPreferences> = dataStore.data.map { prefs ->
        val rawRounding = prefs[Keys.FEE_ROUNDING_MODE]
        val roundingMode = FeeRoundingMode.entries.firstOrNull { it.name == rawRounding }
            ?: FeeRoundingMode.FLOOR

        val rawTheme = prefs[Keys.THEME_MODE]
        val themeMode = ThemeMode.entries.firstOrNull { it.name == rawTheme }
            ?: ThemeMode.DARK

        val rawCoverageBasis = prefs[Keys.DIAG_INCOME_COVERAGE_BASIS]
        val coverageBasis = IncomeCoverageBasis.entries.firstOrNull { it.name == rawCoverageBasis }
            ?: IncomeCoverageBasis.INTEREST_ONLY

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
            incomeCoverageBasis = coverageBasis,
            failedParseLogEnabled = prefs[Keys.FAILED_PARSE_LOG_ENABLED] ?: false,
            autoUpdateCheckEnabled = prefs[Keys.AUTO_UPDATE_CHECK_ENABLED] ?: true,
            lastUpdateCheckEpochMillis = prefs[Keys.LAST_UPDATE_CHECK_EPOCH_MILLIS],
            skippedUpdateVersion = prefs[Keys.SKIPPED_UPDATE_VERSION],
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

    suspend fun setAutoUpdateCheckEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_UPDATE_CHECK_ENABLED] = enabled }
    }

    suspend fun setLastUpdateCheck(epochMillis: Long) {
        dataStore.edit { it[Keys.LAST_UPDATE_CHECK_EPOCH_MILLIS] = epochMillis }
    }

    suspend fun setSkippedUpdateVersion(version: String) {
        dataStore.edit { it[Keys.SKIPPED_UPDATE_VERSION] = version }
    }

    suspend fun getOrInitBothExchangesSince(nowMillis: Long): Long {
        dataStore.data.first()[Keys.BOTH_EXCHANGES_SINCE_EPOCH_MILLIS]?.let { return it }
        val updated = dataStore.edit { prefs ->
            if (Keys.BOTH_EXCHANGES_SINCE_EPOCH_MILLIS !in prefs) prefs[Keys.BOTH_EXCHANGES_SINCE_EPOCH_MILLIS] = nowMillis
        }
        return updated[Keys.BOTH_EXCHANGES_SINCE_EPOCH_MILLIS] ?: nowMillis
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
            prefs[Keys.DIAG_EXPOSURE_MULTIPLIER_WARNING] = thresholds.exposureMultiplierWarning.toPlainString()
            prefs[Keys.DIAG_EXPOSURE_MULTIPLIER_DANGER] = thresholds.exposureMultiplierDanger.toPlainString()
            prefs[Keys.DIAG_SECTOR_CONCENTRATION_WARNING] = thresholds.sectorConcentrationWarningPercent.toPlainString()
            prefs[Keys.DIAG_SECTOR_CONCENTRATION_DANGER] = thresholds.sectorConcentrationDangerPercent.toPlainString()
            prefs[Keys.DIAG_OVERLAP_EXPOSURE_WARNING] = thresholds.overlapExposureWarningPercent.toPlainString()
            prefs[Keys.DIAG_OVERLAP_EXPOSURE_DANGER] = thresholds.overlapExposureDangerPercent.toPlainString()
            prefs[Keys.DIAG_RUNWAY_WARNING] = thresholds.runwayWarningMonths.toPlainString()
            prefs[Keys.DIAG_RUNWAY_DANGER] = thresholds.runwayDangerMonths.toPlainString()
            prefs[Keys.DIAG_NEGATIVE_CARRY_ENABLED] = thresholds.negativeCarryEnabled
            prefs[Keys.DIAG_NEGATIVE_CARRY_TOLERANCE] = thresholds.negativeCarryTolerancePercent.toPlainString()
            prefs[Keys.DIAG_MARGIN_MAINTENANCE_WARNING] = thresholds.marginMaintenanceWarningPercent.toPlainString()
            prefs[Keys.DIAG_MARGIN_MAINTENANCE_CALL] = thresholds.marginMaintenanceCallPercent.toPlainString()
        }
    }

    suspend fun setIncomeCoverageBasis(basis: IncomeCoverageBasis) {
        dataStore.edit { it[Keys.DIAG_INCOME_COVERAGE_BASIS] = basis.name }
    }

    suspend fun setFailedParseLogEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.FAILED_PARSE_LOG_ENABLED] = enabled }
    }

    suspend fun getLastAutoImportedModifiedMillis(): Long =
        dataStore.data.first()[Keys.LAST_AUTO_IMPORTED_MODIFIED_MILLIS] ?: 0L

    suspend fun setLastAutoImportedModifiedMillis(millis: Long) {
        dataStore.edit { it[Keys.LAST_AUTO_IMPORTED_MODIFIED_MILLIS] = millis }
    }
}
