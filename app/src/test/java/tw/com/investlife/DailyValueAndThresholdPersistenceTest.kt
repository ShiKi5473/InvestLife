package tw.com.investlife

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tw.com.investlife.data.backup.DailySnapshotBackupDto
import tw.com.investlife.data.backup.PreferencesBackupDto
import tw.com.investlife.data.backup.toBackupDto
import tw.com.investlife.data.backup.toDomain
import tw.com.investlife.data.local.datastore.UserPreferencesDataSource
import tw.com.investlife.data.repository.UserPreferencesRepositoryImpl
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.analytics.PortfolioAnalyticsCalculator
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.DailySnapshot
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

class DailyValueAndThresholdPersistenceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val day1 = LocalDate.of(2026, 11, 27)
    private val day2 = LocalDate.of(2026, 11, 28)
    private val day3 = LocalDate.of(2026, 11, 29)

    // ---------- 每日市值彙總 ----------

    @Test
    fun dailyValueHistory_sumsAcrossAccounts_sortedOldestFirst() {
        val snaps = listOf(
            snap(day2, 1L, mv = "300", cost = "250", cash = "50", nav = "350"),
            snap(day1, 1L, mv = "100", cost = "80", cash = "10", nav = "110"),
            snap(day1, 2L, mv = "200", cost = "150", cash = "20", nav = "220"),
            snap(day2, 2L, mv = "400", cost = "300", cash = "40", nav = "440"),
        )

        val history = PortfolioAnalyticsCalculator().computeDailyValueHistory(snaps)

        assertEquals(listOf(day1, day2), history.map { it.date })
        assertEquals(0, BigDecimal("300").compareTo(history[0].stockMarketValue))
        assertEquals(0, BigDecimal("230").compareTo(history[0].totalCost))
        assertEquals(0, BigDecimal("70").compareTo(history[0].unrealizedPnl))
        assertEquals(0, BigDecimal("30").compareTo(history[0].cashBalance))
        assertEquals(0, BigDecimal("330").compareTo(history[0].netAssetValue))
        assertFalse(history.any { it.isPartial })
    }

    @Test
    fun dailyValueHistory_legacySnapshotWithoutNav_keepsMarketValueButNullNav() {
        val snaps = listOf(
            snap(day1, 1L, mv = "100", cost = "80", cash = "10", nav = null),
            snap(day1, 2L, mv = "200", cost = "150", cash = "20", nav = "220"),
        )

        val point = PortfolioAnalyticsCalculator().computeDailyValueHistory(snaps).single()

        // 舊快照的股票市值仍完整呈現，只有淨資產無法彙總
        assertEquals(0, BigDecimal("300").compareTo(point.stockMarketValue))
        assertNull(point.netAssetValue)
    }

    @Test
    fun dailyValueHistory_marksDaysMissingAnAlreadyTrackedAccountAsPartial() {
        val snaps = listOf(
            snap(day1, 1L, mv = "100", cost = "80", cash = "0", nav = "100"),
            snap(day2, 1L, mv = "100", cost = "80", cash = "0", nav = "100"),
            snap(day2, 2L, mv = "50", cost = "40", cash = "0", nav = "50"),
            // day3：帳戶 2 已開始記錄卻缺快照 → 部分合計
            snap(day3, 1L, mv = "100", cost = "80", cash = "0", nav = "100"),
        )

        val history = PortfolioAnalyticsCalculator().computeDailyValueHistory(snaps)

        // day1 帳戶 2 尚未開始記錄，不算缺漏
        assertEquals(listOf(false, false, true), history.map { it.isPartial })
    }

    // ---------- 門檻持久化 ----------

    @Test
    fun diagnosticThresholds_defaultWhenUnset_andPersistAfterSave() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(tempFolder.root, "thresholds.preferences_pb") },
            )
            val repository = UserPreferencesRepositoryImpl(UserPreferencesDataSource(dataStore))

            assertEquals(DiagnosticThresholds(), repository.getSnapshot().diagnosticThresholds)

            val custom = DiagnosticThresholds(
                singleStockWarningPercent = BigDecimal("25.5"),
                singleStockDangerPercent = BigDecimal("45"),
                drawdownWarningPercent = BigDecimal("12"),
                drawdownDangerPercent = BigDecimal("25"),
            )
            repository.setDiagnosticThresholds(custom)
            val stored = repository.getSnapshot().diagnosticThresholds
            assertEquals(0, BigDecimal("25.5").compareTo(stored.singleStockWarningPercent))
            assertEquals(0, BigDecimal("25").compareTo(stored.drawdownDangerPercent))

            try {
                repository.setDiagnosticThresholds(
                    custom.copy(leverageWarningPercent = BigDecimal("90"), leverageDangerPercent = BigDecimal("50")),
                )
                fail("不合理的門檻組合應被拒絕")
            } catch (expected: IllegalArgumentException) {
                // 拒絕寫入後仍維持先前的設定
                assertEquals(0, BigDecimal("25.5").compareTo(repository.getSnapshot().diagnosticThresholds.singleStockWarningPercent))
            }
        } finally {
            scope.cancel()
        }
    }

    // ---------- 備份相容性 ----------

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun snapshotBackup_oldFormatWithoutNav_decodesWithNullFields() {
        val legacy = """
            {"date":"2026-11-27","accountId":1,"totalMarketValue":"100","totalCost":"80","cashBalance":"10"}
        """.trimIndent()

        val dto = json.decodeFromString(DailySnapshotBackupDto.serializer(), legacy)

        assertEquals(0, BigDecimal("100").compareTo(dto.totalMarketValue))
        assertNull(dto.netAssetValue)
        assertNull(dto.totalLiabilities)
    }

    @Test
    fun snapshotBackup_newFields_roundTripExactly() {
        val original = DailySnapshotBackupDto(
            date = day1,
            accountId = 1L,
            totalMarketValue = BigDecimal("100.50"),
            totalCost = BigDecimal("80"),
            cashBalance = BigDecimal("10"),
            netAssetValue = BigDecimal("90.50"),
            totalLiabilities = BigDecimal("20"),
        )

        val decoded = json.decodeFromString(
            DailySnapshotBackupDto.serializer(),
            json.encodeToString(DailySnapshotBackupDto.serializer(), original),
        )

        assertEquals(0, BigDecimal("90.50").compareTo(decoded.netAssetValue))
        assertEquals(0, BigDecimal("20").compareTo(decoded.totalLiabilities))
    }

    @Test
    fun preferencesBackup_thresholdsRoundTrip_andOldFormatHasNone() {
        val custom = DiagnosticThresholds(top3WarningPercent = BigDecimal("65"))
        val dto = AppPreferences(diagnosticThresholds = custom).toBackupDto()
        val decoded = json.decodeFromString(
            PreferencesBackupDto.serializer(),
            json.encodeToString(PreferencesBackupDto.serializer(), dto),
        )
        assertEquals(0, BigDecimal("65").compareTo(decoded.diagnosticThresholds!!.toDomain().top3WarningPercent))
        assertTrue(decoded.diagnosticThresholds!!.toDomain().isValid())

        val legacy = json.decodeFromString(PreferencesBackupDto.serializer(), """{"manualLotSelectionEnabled":true}""")
        assertNull(legacy.diagnosticThresholds)
    }

    private fun snap(
        date: LocalDate,
        accountId: Long,
        mv: String,
        cost: String,
        cash: String,
        nav: String?,
    ) = DailySnapshot(
        date = date,
        accountId = accountId,
        totalMarketValue = BigDecimal(mv),
        totalCost = BigDecimal(cost),
        cashBalance = BigDecimal(cash),
        netAssetValue = nav?.let(::BigDecimal),
        totalLiabilities = nav?.let { BigDecimal.ZERO },
    )
}
