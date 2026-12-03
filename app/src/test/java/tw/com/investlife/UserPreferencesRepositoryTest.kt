package tw.com.investlife

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tw.com.investlife.data.local.datastore.UserPreferencesDataSource
import tw.com.investlife.data.repository.UserPreferencesRepositoryImpl
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.ThemeMode
import java.io.File

class UserPreferencesRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun dataStorePreferences_persistsAllTwelveSettings() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(tempFolder.root, "test_prefs.preferences_pb") },
            )
            val repository = UserPreferencesRepositoryImpl(UserPreferencesDataSource(dataStore))

            val initial = repository.getSnapshot()
            assertFalse(initial.adjustCostWithDividendInventory)
            assertFalse(initial.adjustCostWithDividendRealized)
            assertFalse(initial.includeFeeDiscountInUnrealized)
            assertEquals(FeeRoundingMode.FLOOR, initial.feeRoundingMode)
            assertFalse(initial.manualLotSelectionEnabled)
            assertTrue(initial.showHomeAnnualizedReturn)
            assertTrue(initial.pinInventorySummaryBar)
            assertFalse(initial.privacyMaskEnabled)
            assertTrue(initial.preventRecentsScreenshot)
            assertFalse(initial.keepScreenOn)
            assertEquals(ThemeMode.DARK, initial.themeMode)
            assertFalse(initial.biometricLockEnabled)
            assertFalse(initial.failedParseLogEnabled)

            repository.setAdjustCostWithDividendInventory(true)
            repository.setAdjustCostWithDividendRealized(true)
            repository.setIncludeFeeDiscountInUnrealized(true)
            repository.setFeeRoundingMode(FeeRoundingMode.CEILING)
            repository.setManualLotSelectionEnabled(true)
            repository.setShowHomeAnnualizedReturn(false)
            repository.setPinInventorySummaryBar(false)
            repository.setPrivacyMaskEnabled(true)
            repository.setPreventRecentsScreenshot(false)
            repository.setKeepScreenOn(true)
            repository.setThemeMode(ThemeMode.LIGHT)
            repository.setBiometricLockEnabled(true)
            repository.setFailedParseLogEnabled(true)

            val updated = repository.getSnapshot()
            assertTrue(updated.adjustCostWithDividendInventory)
            assertTrue(updated.adjustCostWithDividendRealized)
            assertTrue(updated.includeFeeDiscountInUnrealized)
            assertEquals(FeeRoundingMode.CEILING, updated.feeRoundingMode)
            assertTrue(updated.manualLotSelectionEnabled)
            assertFalse(updated.showHomeAnnualizedReturn)
            assertFalse(updated.pinInventorySummaryBar)
            assertTrue(updated.privacyMaskEnabled)
            assertFalse(updated.preventRecentsScreenshot)
            assertTrue(updated.keepScreenOn)
            assertEquals(ThemeMode.LIGHT, updated.themeMode)
            assertTrue(updated.biometricLockEnabled)
            assertTrue(updated.failedParseLogEnabled)

            repository.setFailedParseLogEnabled(false)
            assertFalse(repository.getSnapshot().failedParseLogEnabled)

            repository.setThemeMode(ThemeMode.SYSTEM)
            assertEquals(ThemeMode.SYSTEM, repository.getSnapshot().themeMode)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun dataStorePreferences_recoversWithEmptyPreferencesWhenFileCorrupted() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val prefsFile = File(tempFolder.root, "corrupted_prefs.preferences_pb")
            prefsFile.writeBytes(byteArrayOf(0x00, 0xFF.toByte(), 0x13, 0x37, 0x42))

            val dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { prefsFile },
            )
            val repository = UserPreferencesRepositoryImpl(UserPreferencesDataSource(dataStore))
            val recovered = repository.getSnapshot()
            assertEquals(ThemeMode.DARK, recovered.themeMode)
        } finally {
            scope.cancel()
        }
    }
}
