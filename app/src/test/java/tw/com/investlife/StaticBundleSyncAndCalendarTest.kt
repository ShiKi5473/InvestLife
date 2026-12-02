package tw.com.investlife

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.data.history.SnapshotWriteLock
import tw.com.investlife.data.remote.StaticBundleSyncService
import tw.com.investlife.data.remote.TwseClosingSyncService
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.BundleFileState
import tw.com.investlife.domain.model.EtfSectorWeight
import tw.com.investlife.domain.model.EtfTopHolding
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.HolidayTradingCalendar
import tw.com.investlife.domain.model.MarketHoliday
import tw.com.investlife.domain.model.MarketMetadata
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.model.UserMetadataOverride
import tw.com.investlife.domain.repository.DirtyMark
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotRebuildScheduler
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.worker.WorkScheduler
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.UUID
import java.util.zip.GZIPOutputStream

class StaticBundleSyncAndCalendarTest {

    private class FakeMarketBundleRepository : MarketBundleRepository {
        var metadata = listOf<MarketMetadata>()
        var sectorWeights = listOf<EtfSectorWeight>()
        var topHoldings = listOf<EtfTopHolding>()
        val overrides = linkedMapOf<String, UserMetadataOverride>()
        val holidays = linkedMapOf<LocalDate, MarketHoliday>()
        private val holidayFlow = MutableStateFlow<List<MarketHoliday>>(emptyList())
        val fileStates = linkedMapOf<String, BundleFileState>()

        override suspend fun getAllMetadata(): List<MarketMetadata> = metadata
        override suspend fun getMetadataBySymbols(symbols: Collection<String>): List<MarketMetadata> =
            metadata.filter { it.symbol in symbols }

        override suspend fun replaceAllMetadata(
            metadata: List<MarketMetadata>,
            sectorWeights: List<EtfSectorWeight>,
            topHoldings: List<EtfTopHolding>,
        ) {
            this.metadata = metadata
            this.sectorWeights = sectorWeights
            this.topHoldings = topHoldings
        }

        override suspend fun getAllSectorWeights(): List<EtfSectorWeight> = sectorWeights
        override suspend fun getAllTopHoldings(): List<EtfTopHolding> = topHoldings
        override suspend fun getAllUserOverrides(): List<UserMetadataOverride> = overrides.values.toList()
        override suspend fun upsertUserOverride(override: UserMetadataOverride) {
            overrides[override.symbol] = override
        }

        override suspend fun deleteUserOverride(symbol: String) {
            overrides.remove(symbol)
        }

        override suspend fun getAllHolidays(): List<MarketHoliday> = holidays.values.sortedBy { it.date }
        override fun observeAllHolidays(): Flow<List<MarketHoliday>> = holidayFlow
        override suspend fun upsertHolidays(holidays: List<MarketHoliday>) {
            holidays.forEach { this.holidays[it.date] = it }
            holidayFlow.value = this.holidays.values.sortedBy { it.date }
        }

        override suspend fun getAllFileStates(): Map<String, BundleFileState> = fileStates.toMap()
        override suspend fun upsertFileState(state: BundleFileState) {
            fileStates[state.path] = state
        }
    }

    private class RecordingInvalidator : SnapshotInvalidator {
        var dirtyFrom: LocalDate? = null
        override suspend fun markDirty(fromDate: LocalDate) {
            val prev = dirtyFrom
            dirtyFrom = if (prev != null) minOf(prev, fromDate) else fromDate
        }

        override suspend fun peek(): DirtyMark? = dirtyFrom?.let { DirtyMark(it, 1L) }
        override suspend fun clearIfUnchanged(mark: DirtyMark) = Unit
    }

    private class RecordingRebuildScheduler : SnapshotRebuildScheduler {
        var scheduledCount = 0
        override fun scheduleDebounced() = Unit
        override fun scheduleImmediate(keepExisting: Boolean): UUID {
            scheduledCount++
            return UUID.randomUUID()
        }
    }

    @Test
    fun sync_filtersEodToLedgerProxyAndIr0001_skipsUnchanged_andMarksDirty() = runTest {
        val store = InMemoryLedgerStore()
        val txRunner = FakeDatabaseTransactionRunner(store)
        val accountRepo = FakeAccountRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val pledgeRepo = FakePledgeRepository(store)
        val priceHistoryRepo = FakeStockPriceHistoryRepository()
        val prefsRepo = FakeUserPreferencesRepository()
        val bundleRepo = FakeMarketBundleRepository()
        val invalidator = RecordingInvalidator()
        val rebuildScheduler = RecordingRebuildScheduler()

        accountRepo.upsertAccount(Account(id = 1L, name = "主戶", initialCapital = BigDecimal("100000"), initialDate = LocalDate.of(2026, 1, 1)))
        txRepo.insert(
            Transaction(
                accountId = 1L,
                stockSymbol = "00631L",
                stockName = "元大台灣50正2",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("100"),
                price = BigDecimal("200"),
                fee = BigDecimal.ZERO,
                tax = BigDecimal.ZERO,
                netAmount = BigDecimal("20000"),
                date = LocalDate.of(2026, 11, 20),
            ),
        )
        pledgeRepo.upsertCollateral(
            PledgeCollateral(
                loanId = 1L,
                stockSymbol = "2330",
                stockName = "台積電",
                shares = BigDecimal("500"),
                source = PledgeCollateralSource.EXTERNAL,
                pledgedDate = LocalDate.of(2026, 11, 20),
            ),
        )
        // 既有 2026-11-30 的 2330 價格相同，但 2026-12-01 為新日期 -> dirtyFromDate 應為 2026-12-01
        priceHistoryRepo.upsertCloses(listOf(HistoricalClose("2330", LocalDate.of(2026, 11, 30), BigDecimal("950"))))

        val metadataBytes = gzip("""
            {
              "stocks": [
                {"symbol": "00631L", "name": "元大台灣50正2", "exchange": "TSE", "assetType": "ETF", "etfScope": "BROAD_EQUITY", "exposureMultiplier": "2", "proxySymbol": "0050"},
                {"symbol": "0050", "name": "元大台灣50", "exchange": "TSE", "assetType": "ETF", "etfScope": "BROAD_EQUITY", "exposureMultiplier": "1", "sectorWeights": {"半導體業": "0.7", "金融保險業": "0.3"}, "topHoldings": [{"symbol": "2330", "weight": "0.55"}]},
                {"symbol": "2330", "name": "台積電", "exchange": "TSE", "assetType": "STOCK", "industryCode": "24", "industryName": "半導體業"}
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8))

        val calendarBytes = """
            {
              "year": 2026,
              "holidays": ["2026-01-01"],
              "holidayDetails": [{"date": "2026-01-01", "name": "元旦"}]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val eodBytes = gzip("""
            date,symbol,close
            2026-11-30,2330,950
            2026-12-01,00631L,245.5
            2026-12-01,0050,192.0
            2026-12-01,2330,960
            2026-12-01,2317,210
            2026-12-01,IR0001,96064.46
        """.trimIndent().toByteArray(Charsets.UTF_8))

        val manifestJson = """
            {
              "schemaVersion": 1,
              "generatedAt": "2026-12-01T15:00:00+08:00",
              "latestEodDate": "2026-12-01",
              "files": [
                {"path": "metadata.json.gz", "sha256": "${sha256(metadataBytes)}", "bytes": ${metadataBytes.size}, "kind": "metadata"},
                {"path": "calendar/2026.json", "sha256": "${sha256(calendarBytes)}", "bytes": ${calendarBytes.size}, "kind": "calendar"},
                {"path": "eod/2026-12.csv.gz", "sha256": "${sha256(eodBytes)}", "bytes": ${eodBytes.size}, "kind": "eod"}
              ]
            }
        """.trimIndent()

        var requestCount = 0
        val engine = MockEngine { req ->
            requestCount++
            when (req.url.encodedPath) {
                "/bundle/manifest.json" -> respond(manifestJson, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                "/bundle/metadata.json.gz" -> respond(metadataBytes, HttpStatusCode.OK)
                "/bundle/calendar/2026.json" -> respond(calendarBytes, HttpStatusCode.OK)
                "/bundle/eod/2026-12.csv.gz" -> respond(eodBytes, HttpStatusCode.OK)
                else -> respond("Not Found", HttpStatusCode.NotFound)
            }
        }
        val service = StaticBundleSyncService(
            httpClient = HttpClient(engine),
            marketBundleRepository = bundleRepo,
            stockPriceHistoryRepository = priceHistoryRepo,
            transactionRepository = txRepo,
            pledgeRepository = pledgeRepo,
            userPreferencesRepository = prefsRepo,
            transactionRunner = txRunner,
            snapshotInvalidator = invalidator,
            snapshotRebuildScheduler = rebuildScheduler,
            testBaseUrl = "https://example.test/bundle",
        )

        val now = ZonedDateTime.of(2026, 12, 1, 19, 30, 0, 0, WorkScheduler.TAIPEI_ZONE)
        val first = service.sync(now)
        assertTrue(first.success)
        assertEquals(3, first.updatedFiles)
        assertEquals(LocalDate.of(2026, 12, 1), first.latestEodDate)
        assertEquals(LocalDate.of(2026, 12, 1), invalidator.dirtyFrom)
        assertEquals(1, rebuildScheduler.scheduledCount)

        // 2317 不在帳本與 proxy 中，不可寫入；00631L、0050（proxy）、2330（質押）、IR0001 須保留
        val storedSymbols = priceHistoryRepo.closes.keys.map { it.first }.toSet()
        assertEquals(setOf("00631L", "0050", "2330", "IR0001"), storedSymbols)
        assertFalse("2317" in storedSymbols)
        assertEquals(3, bundleRepo.metadata.size)
        assertEquals(2, bundleRepo.sectorWeights.size)
        assertEquals(1, bundleRepo.topHoldings.size)
        assertEquals(listOf(LocalDate.of(2026, 1, 1)), bundleRepo.holidays.keys.toList())
        assertEquals(LocalDate.of(2026, 12, 1), prefsRepo.getSnapshot().latestBundleEodDate)

        // 第二次同步 sha256 相同 -> 只拉 manifest.json，其餘檔案略過
        requestCount = 0
        val second = service.sync(now)
        assertTrue(second.success)
        assertEquals(0, second.updatedFiles)
        assertEquals(1, requestCount)
    }

    @Test
    fun sync_sha256Mismatch_discardsFileWithoutWritingDbOrState() = runTest {
        val store = InMemoryLedgerStore()
        val bundleRepo = FakeMarketBundleRepository()
        val priceHistoryRepo = FakeStockPriceHistoryRepository()
        val prefsRepo = FakeUserPreferencesRepository()
        val invalidator = RecordingInvalidator()
        val rebuildScheduler = RecordingRebuildScheduler()

        val eodBytes = gzip("date,symbol,close\n2026-12-01,IR0001,96064.46\n".toByteArray(Charsets.UTF_8))
        val manifestJson = """
            {
              "schemaVersion": 1,
              "latestEodDate": "2026-12-01",
              "files": [
                {"path": "eod/2026-12.csv.gz", "sha256": "0000000000000000000000000000000000000000000000000000000000000000", "bytes": ${eodBytes.size}, "kind": "eod"}
              ]
            }
        """.trimIndent()
        val engine = MockEngine { req ->
            when (req.url.encodedPath) {
                "/bundle/manifest.json" -> respond(manifestJson, HttpStatusCode.OK)
                "/bundle/eod/2026-12.csv.gz" -> respond(eodBytes, HttpStatusCode.OK)
                else -> respond("Not Found", HttpStatusCode.NotFound)
            }
        }
        val service = StaticBundleSyncService(
            httpClient = HttpClient(engine),
            marketBundleRepository = bundleRepo,
            stockPriceHistoryRepository = priceHistoryRepo,
            transactionRepository = FakeTransactionRepository(store),
            pledgeRepository = FakePledgeRepository(store),
            userPreferencesRepository = prefsRepo,
            transactionRunner = FakeDatabaseTransactionRunner(store),
            snapshotInvalidator = invalidator,
            snapshotRebuildScheduler = rebuildScheduler,
            testBaseUrl = "https://example.test/bundle",
        )

        val result = service.sync(ZonedDateTime.of(2026, 12, 1, 19, 30, 0, 0, WorkScheduler.TAIPEI_ZONE))
        assertFalse(result.success)
        assertNotNull(result.errorMessage)
        assertTrue(priceHistoryRepo.closes.isEmpty())
        assertTrue(bundleRepo.fileStates.isEmpty())
        assertNull(prefsRepo.getSnapshot().latestBundleEodDate)
        assertNull(invalidator.dirtyFrom)
        assertEquals(0, rebuildScheduler.scheduledCount)
    }

    @Test
    fun bundleStaleness_andTradingCalendarFallbackBehaviour() {
        val holidays = setOf(
            LocalDate.of(2026, 12, 25), // 週五行憲紀念日休市
        )
        val calendar = HolidayTradingCalendar(holidays = holidays, confirmedYears = setOf(2026))

        // 2026-12-25 已確認休市；2027 沒有日曆資料 -> 退回只判斷週末且 isConfirmed(2027) == false
        assertTrue(calendar.isConfirmed(2026))
        assertFalse(calendar.isConfirmed(2027))
        assertFalse(calendar.isTradingDay(LocalDate.of(2026, 12, 25)))
        assertEquals(LocalDate.of(2026, 12, 24), calendar.previousTradingDay(LocalDate.of(2026, 12, 28)))
        assertEquals(LocalDate.of(2026, 12, 28), calendar.nextTradingDay(LocalDate.of(2026, 12, 24)))
        assertTrue(calendar.isTradingDay(LocalDate.of(2027, 1, 1))) // 2027 無日曆 -> 平日視為可交易日

        // WorkScheduler 應跳過休市日
        val dec24Afternoon = ZonedDateTime.of(2026, 12, 24, 15, 0, 0, 0, WorkScheduler.TAIPEI_ZONE)
        val dec28At1430 = ZonedDateTime.of(2026, 12, 28, 14, 30, 0, 0, WorkScheduler.TAIPEI_ZONE)
        assertEquals(
            Duration.between(dec24Afternoon, dec28At1430),
            WorkScheduler.computeDelayUntil(LocalTime.of(14, 30), dec24Afternoon, skipWeekends = true, calendar = calendar),
        )
        assertEquals(
            LocalDate.of(2026, 12, 24),
            WorkScheduler.resolveValuationTradingDate(
                now = ZonedDateTime.of(2026, 12, 28, 10, 0, 0, 0, WorkScheduler.TAIPEI_ZONE),
                calendar = calendar,
            ),
        )

        // 資料包過期：12/24 為最後收盤日，到了 12/28 19:30 只差 1 個交易日 (12/28) -> 未過期；12/30 19:30 差 3 個交易日 (12/28,29,30) -> 過期
        assertFalse(
            StaticBundleSyncService.isBundleStale(
                latestEodDate = LocalDate.of(2026, 12, 24),
                now = ZonedDateTime.of(2026, 12, 28, 19, 30, 0, 0, WorkScheduler.TAIPEI_ZONE),
                calendar = calendar,
            ),
        )
        assertTrue(
            StaticBundleSyncService.isBundleStale(
                latestEodDate = LocalDate.of(2026, 12, 24),
                now = ZonedDateTime.of(2026, 12, 30, 19, 30, 0, 0, WorkScheduler.TAIPEI_ZONE),
                calendar = calendar,
            ),
        )
    }

    @Test
    fun intradaySync_doesNotSendSymbolsToYahooWhenFallbackDisabled() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val prefsRepo = FakeUserPreferencesRepository(AppPreferences(yahooFallbackEnabled = false))
        val requestedHosts = mutableListOf<String>()

        accountRepo.upsertAccount(Account(id = 1L, name = "主戶", initialCapital = BigDecimal("100000"), initialDate = LocalDate.of(2026, 1, 1)))
        val txRepo = FakeTransactionRepository(store)
        val applySplit = ApplyStockSplitUseCase()
        val calcCost = CalculateTradeCostUseCase()
        val metrics = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = FakeCashFlowRepository(store),
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            dividendRepository = FakeDividendRepository(store),
            stockSplitRepository = FakeStockSplitRepository(store),
            userPreferencesRepository = prefsRepo,
            applyStockSplitUseCase = applySplit,
            calculateTradeCostUseCase = calcCost,
        )

        val initialQuotes = listOf(
            StockQuote(
                symbol = "2330",
                name = "台積電",
                market = "TSE",
                lastPrice = BigDecimal("950"),
                previousClose = BigDecimal("950"),
                changeAmount = BigDecimal.ZERO,
                changePercent = BigDecimal.ZERO,
            ),
        ) + (1000..1205).map { idx ->
            StockQuote(
                symbol = idx.toString(),
                name = "Stock$idx",
                market = "TSE",
                lastPrice = BigDecimal("10"),
                previousClose = BigDecimal("10"),
                changeAmount = BigDecimal.ZERO,
                changePercent = BigDecimal.ZERO,
            )
        }
        val quoteRepo = FakeStockQuoteRepository(initialQuotes)
        lotRepo.insert(
            tw.com.investlife.domain.model.InventoryLot(
                accountId = 1L,
                stockSymbol = "2330",
                buyTxId = 1L,
                originalShares = BigDecimal("1000"),
                remainingShares = BigDecimal("1000"),
                unitCost = BigDecimal("900"),
                buyDate = LocalDate.of(2026, 11, 1),
            ),
        )

        val engine = MockEngine { req ->
            requestedHosts.add(req.url.host)
            // MIS 回傳空結果，驗證預設關閉時不會落入 Yahoo Finance 請求
            respond("""{"rtcode":"0000","msgArray":[]}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val service = TwseClosingSyncService(
            httpClient = HttpClient(engine),
            accountRepository = accountRepo,
            inventoryLotRepository = lotRepo,
            stockSplitRepository = FakeStockSplitRepository(store),
            stockQuoteRepository = quoteRepo,
            dailySnapshotRepository = FakeDailySnapshotRepository(store),
            pledgeRepository = FakePledgeRepository(store),
            applyStockSplitUseCase = applySplit,
            calculateAccountMetricsUseCase = metrics,
            stockPriceHistoryRepository = FakeStockPriceHistoryRepository(),
            transactionRepository = txRepo,
            snapshotInvalidator = RecordingInvalidator(),
            snapshotRebuildScheduler = RecordingRebuildScheduler(),
            snapshotWriteLock = SnapshotWriteLock(),
            transactionRunner = FakeDatabaseTransactionRunner(store),
            userPreferencesRepository = prefsRepo,
        )

        val intradayNow = ZonedDateTime.of(2026, 12, 1, 10, 0, 0, 0, WorkScheduler.TAIPEI_ZONE)
        val updated = service.refreshQuotesSmartly(force = false, now = intradayNow)
        assertEquals(0, updated)
        assertTrue(requestedHosts.isNotEmpty())
        assertTrue(requestedHosts.all { it == "mis.twse.com.tw" })
        assertFalse(requestedHosts.any { it.contains("yahoo", ignoreCase = true) })

        // 開啟 yahooFallbackEnabled 時才會查詢 Yahoo
        requestedHosts.clear()
        prefsRepo.setYahooFallbackEnabled(true)
        service.refreshQuotesSmartly(force = false, now = intradayNow.plusMinutes(5))
        assertTrue(requestedHosts.any { it == "query1.finance.yahoo.com" })
    }

    private fun gzip(bytes: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(bytes) }
        return baos.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
