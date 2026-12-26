package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.datastore.UserPreferencesDataSource
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.domain.repository.UserPreferencesRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserPreferencesRepositoryImpl @Inject constructor(
    private val dataSource: UserPreferencesDataSource,
) : UserPreferencesRepository {
    override val preferencesFlow: Flow<AppPreferences> = dataSource.preferencesFlow

    override suspend fun getSnapshot(): AppPreferences = dataSource.getSnapshot()

    override suspend fun setAdjustCostWithDividendInventory(enabled: Boolean) =
        dataSource.setAdjustCostWithDividendInventory(enabled)

    override suspend fun setAdjustCostWithDividendRealized(enabled: Boolean) =
        dataSource.setAdjustCostWithDividendRealized(enabled)

    override suspend fun setIncludeFeeDiscountInUnrealized(enabled: Boolean) =
        dataSource.setIncludeFeeDiscountInUnrealized(enabled)

    override suspend fun setFeeRoundingMode(mode: FeeRoundingMode) =
        dataSource.setFeeRoundingMode(mode)

    override suspend fun setManualLotSelectionEnabled(enabled: Boolean) =
        dataSource.setManualLotSelectionEnabled(enabled)

    override suspend fun setShowHomeAnnualizedReturn(enabled: Boolean) =
        dataSource.setShowHomeAnnualizedReturn(enabled)

    override suspend fun setPinInventorySummaryBar(enabled: Boolean) =
        dataSource.setPinInventorySummaryBar(enabled)

    override suspend fun setPrivacyMaskEnabled(enabled: Boolean) =
        dataSource.setPrivacyMaskEnabled(enabled)

    override suspend fun togglePrivacyMask() = dataSource.togglePrivacyMask()

    override suspend fun setPreventRecentsScreenshot(enabled: Boolean) =
        dataSource.setPreventRecentsScreenshot(enabled)

    override suspend fun setKeepScreenOn(enabled: Boolean) =
        dataSource.setKeepScreenOn(enabled)

    override suspend fun setThemeMode(themeMode: ThemeMode) =
        dataSource.setThemeMode(themeMode)

    override suspend fun toggleThemeMode() = dataSource.toggleThemeMode()

    override suspend fun setBiometricLockEnabled(enabled: Boolean) =
        dataSource.setBiometricLockEnabled(enabled)

    override suspend fun setAutoRefreshQuotesEnabled(enabled: Boolean) =
        dataSource.setAutoRefreshQuotesEnabled(enabled)

    override suspend fun setStaticBundleEnabled(enabled: Boolean) =
        dataSource.setStaticBundleEnabled(enabled)

    override suspend fun setYahooFallbackEnabled(enabled: Boolean) =
        dataSource.setYahooFallbackEnabled(enabled)

    override suspend fun setBundleSyncStatus(syncEpochMillis: Long, latestEodDate: LocalDate?) =
        dataSource.setBundleSyncStatus(syncEpochMillis, latestEodDate)

    override suspend fun getOrInitBothExchangesSince(nowMillis: Long): Long =
        dataSource.getOrInitBothExchangesSince(nowMillis)

    override suspend fun setDiagnosticThresholds(thresholds: DiagnosticThresholds) =
        dataSource.setDiagnosticThresholds(thresholds)

    override suspend fun setIncomeCoverageBasis(basis: IncomeCoverageBasis) =
        dataSource.setIncomeCoverageBasis(basis)

    override suspend fun setFailedParseLogEnabled(enabled: Boolean) =
        dataSource.setFailedParseLogEnabled(enabled)

    override suspend fun setAutoUpdateCheckEnabled(enabled: Boolean) =
        dataSource.setAutoUpdateCheckEnabled(enabled)

    override suspend fun setLastUpdateCheck(epochMillis: Long) =
        dataSource.setLastUpdateCheck(epochMillis)

    override suspend fun setSkippedUpdateVersion(version: String) =
        dataSource.setSkippedUpdateVersion(version)

    override suspend fun getLastAutoImportedModifiedMillis(): Long =
        dataSource.getLastAutoImportedModifiedMillis()

    override suspend fun setLastAutoImportedModifiedMillis(millis: Long) =
        dataSource.setLastAutoImportedModifiedMillis(millis)
}
