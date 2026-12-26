package tw.com.investlife

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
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
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.PortfolioAnalyticsCalculator
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.TradeLotMatch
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
    fun dailyValueHistory_deductsUnassignedLiabilityAsOfEachDate() {
        val snaps = listOf(
            snap(day1, 1L, mv = "300", cost = "250", cash = "50", nav = "350"),
            snap(day2, 1L, mv = "300", cost = "250", cash = "50", nav = "350"),
        )

        val history = PortfolioAnalyticsCalculator().computeDailyValueHistory(snaps) { date ->
            if (date.isBefore(day2)) BigDecimal.ZERO else BigDecimal("100")
        }

        assertEquals(listOf(BigDecimal("350"), BigDecimal("250")), history.map { it.netAssetValue })
    }

    @Test
    fun trend_monthEndMissingAnAccount_usesLatestCompleteDay() {
        val today = LocalDate.of(2026, 12, 15)
        val matches = listOf(
            match(id = 1L, closeDate = LocalDate.of(2026, 10, 10), realizedPnl = "7"),
            match(id = 2L, closeDate = LocalDate.of(2026, 11, 30), realizedPnl = "100"),
        )
        val snaps = listOf(
            // 10 月底兩個帳戶都有紀錄
            snap(LocalDate.of(2026, 10, 30), 1L, mv = "2000", cost = "1500", cash = "0", nav = "2000"),
            snap(LocalDate.of(2026, 10, 30), 2L, mv = "500", cost = "400", cash = "0", nav = "500"),
            snap(LocalDate.of(2026, 11, 27), 1L, mv = "2200", cost = "1500", cash = "0", nav = "2200"),
            snap(LocalDate.of(2026, 11, 27), 2L, mv = "600", cost = "400", cash = "0", nav = "600"),
            // 11 月最後一天漏了帳戶 1
            snap(LocalDate.of(2026, 11, 30), 2L, mv = "610", cost = "400", cash = "0", nav = "610"),
        )
        val calculator = PortfolioAnalyticsCalculator()
        val series = calculator.computeHoldingsAnalytics(
            holdings = emptyList(),
            transactions = emptyList(),
            matches = matches,
            dailyValues = calculator.computeDailyValueHistory(snaps),
            quotes = emptyMap(),
            trendScope = HoldingTrendScope.ALL_HISTORICAL,
            selectedTrendSymbol = null,
            trendPeriod = AnalyticsPeriod.MONTH,
            donutDimension = DonutDimension.MARKET_VALUE,
            today = today,
        ).trendSeries

        assertEquals(listOf("7月", "8月", "9月", "10月", "11月", "12月"), series.map { it.label })
        assertEquals(listOf("0", "0", "0", "2500", "2800", "0"), series.map { it.value.toPlainString() })
        // 未實現 + 截至該日的已實現；最後一期沒有紀錄，改用即時估值（目前沒有持股）
        assertEquals(listOf("0", "0", "0", "607", "907", "107"), series.map { it.secondaryValue?.toPlainString() })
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
                marginMaintenanceWarningPercent = BigDecimal("150"),
                marginMaintenanceCallPercent = BigDecimal("135"),
            )
            repository.setDiagnosticThresholds(custom)
            val stored = repository.getSnapshot().diagnosticThresholds
            assertEquals(0, BigDecimal("25.5").compareTo(stored.singleStockWarningPercent))
            assertEquals(0, BigDecimal("25").compareTo(stored.drawdownDangerPercent))
            assertEquals(0, BigDecimal("150").compareTo(stored.marginMaintenanceWarningPercent))
            assertEquals(0, BigDecimal("135").compareTo(stored.marginMaintenanceCallPercent))

            try {
                repository.setDiagnosticThresholds(
                    custom.copy(leverageWarningPercent = BigDecimal("90"), leverageDangerPercent = BigDecimal("50")),
                )
                fail("不合理的門檻組合應被拒絕")
            } catch (expected: IllegalArgumentException) {
                // 拒絕寫入後仍維持先前的設定
                assertEquals(0, BigDecimal("25.5").compareTo(repository.getSnapshot().diagnosticThresholds.singleStockWarningPercent))
            }

            try {
                repository.setDiagnosticThresholds(
                    custom.copy(
                        marginMaintenanceWarningPercent = BigDecimal("130"),
                        marginMaintenanceCallPercent = BigDecimal("140"),
                    ),
                )
                fail("追繳線高於等於警戒線應被拒絕")
            } catch (expected: IllegalArgumentException) {
                assertEquals(0, BigDecimal("150").compareTo(repository.getSnapshot().diagnosticThresholds.marginMaintenanceWarningPercent))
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

        // 僅含舊版 11 個門檻欄位的備份也能正常解碼並補上新版 6 欄預設值
        val legacyElevenFieldsJson = """
            {
              "diagnosticThresholds": {
                "singleStockWarningPercent": "25",
                "singleStockDangerPercent": "45",
                "top3WarningPercent": "65",
                "leverageWarningPercent": "30",
                "leverageDangerPercent": "60",
                "pledgeStressWarningDropPercent": "30",
                "pledgeStressDangerDropPercent": "15",
                "incomeCoverageWarningRatio": "1.5",
                "incomeCoverageDangerRatio": "1",
                "drawdownWarningPercent": "15",
                "drawdownDangerPercent": "30"
              }
            }
        """.trimIndent()
        val decodedLegacyThresholds = json.decodeFromString(
            PreferencesBackupDto.serializer(),
            legacyElevenFieldsJson,
        ).diagnosticThresholds!!.toDomain()
        assertEquals(0, BigDecimal("25").compareTo(decodedLegacyThresholds.singleStockWarningPercent))
        assertEquals(0, BigDecimal("1.5").compareTo(decodedLegacyThresholds.exposureMultiplierWarning))
        assertEquals(0, BigDecimal("2.0").compareTo(decodedLegacyThresholds.exposureMultiplierDanger))
        assertEquals(0, BigDecimal("40").compareTo(decodedLegacyThresholds.sectorConcentrationWarningPercent))
        assertEquals(0, BigDecimal("60").compareTo(decodedLegacyThresholds.sectorConcentrationDangerPercent))
        assertEquals(0, BigDecimal("35").compareTo(decodedLegacyThresholds.overlapExposureWarningPercent))
        assertEquals(0, BigDecimal("50").compareTo(decodedLegacyThresholds.overlapExposureDangerPercent))
        assertEquals(0, BigDecimal("140").compareTo(decodedLegacyThresholds.marginMaintenanceWarningPercent))
        assertEquals(0, BigDecimal("130").compareTo(decodedLegacyThresholds.marginMaintenanceCallPercent))
        assertTrue(decodedLegacyThresholds.isValid())
    }

    @Test
    fun diagnosticThresholds_perGroupValidation_resetsOnlyInvalidGroup() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(tempFolder.root, "per_group_thresholds.preferences_pb") },
            )
            dataStore.edit { prefs ->
                // 合理自訂群組（應保留）
                prefs[stringPreferencesKey("diag_single_stock_warning")] = "25"
                prefs[stringPreferencesKey("diag_single_stock_danger")] = "45"
                prefs[stringPreferencesKey("diag_top3_warning")] = "65"
                prefs[stringPreferencesKey("diag_sector_concentration_warning")] = "30"
                prefs[stringPreferencesKey("diag_sector_concentration_danger")] = "55"
                // 不合理群組（留意 >= 高風險、超過 100）：僅這兩組應退回預設值
                prefs[stringPreferencesKey("diag_exposure_multiplier_warning")] = "3.0"
                prefs[stringPreferencesKey("diag_exposure_multiplier_danger")] = "1.5"
                prefs[stringPreferencesKey("diag_overlap_exposure_warning")] = "20"
                prefs[stringPreferencesKey("diag_overlap_exposure_danger")] = "120"
            }

            val repository = UserPreferencesRepositoryImpl(UserPreferencesDataSource(dataStore))
            val resolved = repository.getSnapshot().diagnosticThresholds

            assertEquals(0, BigDecimal("25").compareTo(resolved.singleStockWarningPercent))
            assertEquals(0, BigDecimal("45").compareTo(resolved.singleStockDangerPercent))
            assertEquals(0, BigDecimal("65").compareTo(resolved.top3WarningPercent))
            assertEquals(0, BigDecimal("30").compareTo(resolved.sectorConcentrationWarningPercent))
            assertEquals(0, BigDecimal("55").compareTo(resolved.sectorConcentrationDangerPercent))

            // 僅不合理的群組退回預設值
            val defaults = DiagnosticThresholds()
            assertEquals(0, defaults.exposureMultiplierWarning.compareTo(resolved.exposureMultiplierWarning))
            assertEquals(0, defaults.exposureMultiplierDanger.compareTo(resolved.exposureMultiplierDanger))
            assertEquals(0, defaults.overlapExposureWarningPercent.compareTo(resolved.overlapExposureWarningPercent))
            assertEquals(0, defaults.overlapExposureDangerPercent.compareTo(resolved.overlapExposureDangerPercent))
            assertTrue(resolved.isValid())
        } finally {
            scope.cancel()
        }
    }

    private fun match(id: Long, closeDate: LocalDate, realizedPnl: String) = TradeLotMatch(
        id = id,
        closeTxId = id,
        openTxId = id,
        lotId = id,
        accountId = 1L,
        stockSymbol = "2330",
        stockName = "台積電",
        matchedShares = BigDecimal.ONE,
        openDate = closeDate,
        openUnitCost = BigDecimal.ZERO,
        closeDate = closeDate,
        closePrice = BigDecimal.ZERO,
        allocatedCostBasis = BigDecimal.ZERO,
        allocatedNetProceeds = BigDecimal.ZERO,
        allocatedFee = BigDecimal.ZERO,
        allocatedTax = BigDecimal.ZERO,
        realizedPnl = BigDecimal(realizedPnl),
    )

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
