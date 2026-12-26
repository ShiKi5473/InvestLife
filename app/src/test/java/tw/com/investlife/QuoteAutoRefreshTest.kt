package tw.com.investlife

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.data.remote.QuoteSyncFailedException
import tw.com.investlife.data.remote.QuoteSyncOutcome
import tw.com.investlife.data.remote.TwseClosingSyncService
import tw.com.investlife.data.remote.TwseMisResponseDto
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.repository.DirtyMark
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime

class QuoteAutoRefreshTest {

    @Test
    fun intradayAndPostCloseWindows_resolveTaipeiHoursAndWeekendsCorrectly() {
        val monday0900 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 9, 0), WorkScheduler.TAIPEI_ZONE)
        val monday1335 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 13, 35), WorkScheduler.TAIPEI_ZONE)
        val monday1400 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 14, 0), WorkScheduler.TAIPEI_ZONE)
        val monday1415 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 14, 15), WorkScheduler.TAIPEI_ZONE)
        val saturday1000 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 28, 10, 0), WorkScheduler.TAIPEI_ZONE)

        assertTrue(TwseClosingSyncService.isTaiwanMarketIntraday(monday0900))
        assertTrue(TwseClosingSyncService.isTaiwanMarketIntraday(monday1335))
        assertFalse(TwseClosingSyncService.isTaiwanMarketIntraday(monday1400))
        assertTrue(TwseClosingSyncService.isPostClosePreOfficialWindow(monday1400))
        assertFalse(TwseClosingSyncService.isPostClosePreOfficialWindow(monday1415))
        assertFalse(TwseClosingSyncService.isTaiwanMarketIntraday(saturday1000))
        assertFalse(TwseClosingSyncService.isPostClosePreOfficialWindow(saturday1000))
    }

    @Test
    fun latestExpectedClosingReleaseEpochMillis_picksPreviousTradingDayBefore1415() {
        val monday1000 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 10, 0), WorkScheduler.TAIPEI_ZONE)
        val friday1415 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 27, 14, 15), WorkScheduler.TAIPEI_ZONE)
        assertEquals(
            friday1415.toInstant().toEpochMilli(),
            TwseClosingSyncService.latestExpectedClosingReleaseEpochMillis(monday1000),
        )

        val monday1500 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 15, 0), WorkScheduler.TAIPEI_ZONE)
        val monday1415 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 14, 15), WorkScheduler.TAIPEI_ZONE)
        assertEquals(
            monday1415.toInstant().toEpochMilli(),
            TwseClosingSyncService.latestExpectedClosingReleaseEpochMillis(monday1500),
        )
    }

    @Test
    fun selectIntradayPrice_usesLastTradeThenPreviousClose() {
        assertEquals(BigDecimal("1045.00"), TwseClosingSyncService.selectIntradayPrice("1045.00", "1040.00", "1030.00"))
        assertEquals(BigDecimal("1040.00"), TwseClosingSyncService.selectIntradayPrice("-", "1040.00", "1030.00"))
        assertEquals(BigDecimal("1030.00"), TwseClosingSyncService.selectIntradayPrice("-", "", "1030.00"))
        assertNull(TwseClosingSyncService.selectIntradayPrice("-", "0", "-"))
    }

    @Test
    fun twseMisResponseDto_decodesValidAndPlaceholderPayloads() {
        val raw = """
            {
              "rtcode": "0000",
              "msgArray": [
                {"c": "2330", "n": "台積電", "ex": "tse", "z": "1040.0000", "b": "1035.0000_", "a": "1045.0000_", "y": "1020.0000"},
                {"c": "00679B", "n": "元大美債20年", "ex": "otc", "z": "-", "b": "28.50_", "a": "28.55_", "y": "28.40", "trade": {"t": "13:30:00", "z": "28.53"}},
                {"c": "1101", "n": "台泥", "ex": "tse", "z": "-", "y": "30.00", "trade": "-"}
              ]
            }
        """.trimIndent()
        val parsed = Json { ignoreUnknownKeys = true }.decodeFromString<TwseMisResponseDto>(raw)
        assertEquals(3, parsed.msgArray.size)
        assertEquals("2330", parsed.msgArray[0].symbol)
        assertEquals("otc", parsed.msgArray[1].exchange)
        assertEquals(listOf("", "28.53", ""), parsed.msgArray.map { it.lastTradeDetailPrice })
    }

    @Test
    fun processOutcomeAndWriteSnapshots_retriesStaleApiThenTreatsFinalAttemptAsHoliday() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val snapshotRepo = FakeDailySnapshotRepository(store)
        val quoteRepo = FakeStockQuoteRepository()
        val applySplit = ApplyStockSplitUseCase()
        val metricsUseCase = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = FakeCashFlowRepository(store),
            transactionRepository = FakeTransactionRepository(store),
            inventoryLotRepository = FakeInventoryLotRepository(store),
            dividendRepository = FakeDividendRepository(store),
            stockSplitRepository = FakeStockSplitRepository(store),
            userPreferencesRepository = FakeUserPreferencesRepository(),
            applyStockSplitUseCase = applySplit,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
        )
        val accountId = accountRepo.upsertAccount(
            Account(
                name = "測試帳戶",
                initialCapital = BigDecimal("500000"),
                initialDate = LocalDate.of(2026, 11, 1),
            ),
        )
        val yesterday = LocalDate.of(2026, 11, 27)
        val valuationDate = LocalDate.of(2026, 11, 30)
        snapshotRepo.upsert(
            DailySnapshot(
                date = yesterday,
                accountId = accountId,
                totalMarketValue = BigDecimal.ZERO,
                totalCost = BigDecimal.ZERO,
                cashBalance = BigDecimal("500000"),
            ),
        )

        val staleOutcome = QuoteSyncOutcome(
            twseOk = true,
            tpexOk = true,
            upsertedCount = 0,
            apiDataDate = yesterday,
        )

        // 1. 資料過舊且不是最後一次嘗試 -> 拋出 QuoteSyncFailedException
        val thrown = runCatching {
            TwseClosingSyncService.processOutcomeAndWriteSnapshots(
                outcome = staleOutcome,
                valuationDate = valuationDate,
                isFinalAttempt = false,
                today = valuationDate,
                accountRepository = accountRepo,
                stockQuoteRepository = quoteRepo,
                dailySnapshotRepository = snapshotRepo,
                calculateAccountMetricsUseCase = metricsUseCase,
            )
        }.exceptionOrNull()
        assertTrue(thrown is QuoteSyncFailedException)
        assertEquals(1, snapshotRepo.observeAll().first().size)

        // 2. 最後一次嘗試仍過舊 -> 判定休市正常結束，不寫入新快照
        TwseClosingSyncService.processOutcomeAndWriteSnapshots(
            outcome = staleOutcome,
            valuationDate = valuationDate,
            isFinalAttempt = true,
            today = valuationDate,
            accountRepository = accountRepo,
            stockQuoteRepository = quoteRepo,
            dailySnapshotRepository = snapshotRepo,
            calculateAccountMetricsUseCase = metricsUseCase,
        )
        assertEquals(1, snapshotRepo.observeAll().first().size)

        // 3. API 資料已更新為今日 -> 寫入快照
        val freshOutcome = QuoteSyncOutcome(
            twseOk = true,
            tpexOk = true,
            upsertedCount = 1200,
            apiDataDate = valuationDate,
        )
        TwseClosingSyncService.processOutcomeAndWriteSnapshots(
            outcome = freshOutcome,
            valuationDate = valuationDate,
            isFinalAttempt = false,
            today = valuationDate,
            accountRepository = accountRepo,
            stockQuoteRepository = quoteRepo,
            dailySnapshotRepository = snapshotRepo,
            calculateAccountMetricsUseCase = metricsUseCase,
        )
        val allSnapshots = snapshotRepo.observeAll().first()
        assertEquals(2, allSnapshots.size)
        assertTrue(allSnapshots.any { it.date == valuationDate })
    }

    @Test
    fun processOutcomeAndWriteSnapshots_doesNotOverwriteExistingPastDateSnapshot() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val snapshotRepo = FakeDailySnapshotRepository(store)
        val quoteRepo = FakeStockQuoteRepository()
        val metricsUseCase = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = FakeCashFlowRepository(store),
            transactionRepository = FakeTransactionRepository(store),
            inventoryLotRepository = FakeInventoryLotRepository(store),
            dividendRepository = FakeDividendRepository(store),
            stockSplitRepository = FakeStockSplitRepository(store),
            userPreferencesRepository = FakeUserPreferencesRepository(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
        )
        val accountId = accountRepo.upsertAccount(
            Account(
                name = "測試帳戶",
                initialCapital = BigDecimal("500000"),
                initialDate = LocalDate.of(2026, 11, 1),
            ),
        )
        val pastDate = LocalDate.of(2026, 11, 27)
        val today = LocalDate.of(2026, 11, 30)
        snapshotRepo.upsert(
            DailySnapshot(
                date = pastDate,
                accountId = accountId,
                totalMarketValue = BigDecimal("123456"),
                totalCost = BigDecimal("100000"),
                cashBalance = BigDecimal("400000"),
            ),
        )

        TwseClosingSyncService.processOutcomeAndWriteSnapshots(
            outcome = QuoteSyncOutcome(twseOk = true, tpexOk = true, upsertedCount = 1000, apiDataDate = pastDate),
            valuationDate = pastDate,
            isFinalAttempt = false,
            today = today,
            accountRepository = accountRepo,
            stockQuoteRepository = quoteRepo,
            dailySnapshotRepository = snapshotRepo,
            calculateAccountMetricsUseCase = metricsUseCase,
        )

        val preserved = snapshotRepo.observeAll().first().single { it.date == pastDate }
        assertEquals(0, preserved.totalMarketValue.compareTo(BigDecimal("123456")))
        assertEquals(0, preserved.cashBalance.compareTo(BigDecimal("400000")))
    }

    @Test
    fun isOlderThanCached_onlyProtectsCacheWithNewerQuoteDate() {
        val friday = LocalDate.of(2026, 11, 27)
        val monday = LocalDate.of(2026, 11, 30)
        fun quote(date: LocalDate?) = StockQuote(
            symbol = "2330",
            name = "台積電",
            market = "TSE",
            lastPrice = BigDecimal("1500"),
            previousClose = BigDecimal("1490"),
            changeAmount = BigDecimal("10"),
            changePercent = BigDecimal("0.67"),
            quoteDate = date,
        )
        assertTrue(TwseClosingSyncService.isOlderThanCached(incoming = quote(friday), cached = quote(monday)))
        assertFalse(TwseClosingSyncService.isOlderThanCached(incoming = quote(monday), cached = quote(monday)))
        assertFalse(TwseClosingSyncService.isOlderThanCached(incoming = quote(monday), cached = quote(friday)))
        // 手動輸入或舊版快取沒有行情日期：一律以官方資料更新
        assertFalse(TwseClosingSyncService.isOlderThanCached(incoming = quote(friday), cached = quote(null)))
        assertFalse(TwseClosingSyncService.isOlderThanCached(incoming = quote(friday), cached = null))
    }

    @Test
    fun processOutcomeAndWriteSnapshots_persistsHeldClosesOnlyWhenDataIsFresh() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val snapshotRepo = FakeDailySnapshotRepository(store)
        val priceHistory = FakeStockPriceHistoryRepository()
        val quoteRepo = FakeStockQuoteRepository(
            listOf(
                StockQuote(
                    symbol = "00631L",
                    name = "元大台灣50正2",
                    market = "TSE",
                    lastPrice = BigDecimal("312.45"),
                    previousClose = BigDecimal("310"),
                    changeAmount = BigDecimal("2.45"),
                    changePercent = BigDecimal("0.79"),
                ),
                StockQuote(
                    symbol = "2330",
                    name = "台積電",
                    market = "TSE",
                    lastPrice = BigDecimal("1500"),
                    previousClose = BigDecimal("1490"),
                    changeAmount = BigDecimal("10"),
                    changePercent = BigDecimal("0.67"),
                ),
            ),
        )
        val metricsUseCase = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = FakeCashFlowRepository(store),
            transactionRepository = FakeTransactionRepository(store),
            inventoryLotRepository = FakeInventoryLotRepository(store),
            dividendRepository = FakeDividendRepository(store),
            stockSplitRepository = FakeStockSplitRepository(store),
            userPreferencesRepository = FakeUserPreferencesRepository(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
        )
        val accountId = accountRepo.upsertAccount(
            Account(name = "測試帳戶", initialCapital = BigDecimal("500000"), initialDate = LocalDate.of(2026, 11, 1)),
        )
        val yesterday = LocalDate.of(2026, 11, 27)
        val valuationDate = LocalDate.of(2026, 11, 30)
        snapshotRepo.upsert(
            DailySnapshot(
                date = yesterday,
                accountId = accountId,
                totalMarketValue = BigDecimal.ZERO,
                totalCost = BigDecimal.ZERO,
                cashBalance = BigDecimal("500000"),
            ),
        )

        suspend fun run(apiDate: LocalDate, isFinalAttempt: Boolean) = runCatching {
            TwseClosingSyncService.processOutcomeAndWriteSnapshots(
                outcome = QuoteSyncOutcome(twseOk = true, tpexOk = true, upsertedCount = 1, apiDataDate = apiDate),
                valuationDate = valuationDate,
                isFinalAttempt = isFinalAttempt,
                today = valuationDate,
                accountRepository = accountRepo,
                stockQuoteRepository = quoteRepo,
                dailySnapshotRepository = snapshotRepo,
                calculateAccountMetricsUseCase = metricsUseCase,
                stockPriceHistoryRepository = priceHistory,
                trackedSymbols = { listOf("00631l ") },
            )
        }

        // API 仍是前一交易日（等待重試或判定休市）：不寫入收盤價
        run(apiDate = yesterday, isFinalAttempt = false)
        run(apiDate = yesterday, isFinalAttempt = true)
        assertTrue(priceHistory.closes.isEmpty())

        // 資料已更新：只寫入持股（含代號正規化），日期以 API 資料日為準；未持有的 2330 不寫入
        run(apiDate = valuationDate, isFinalAttempt = false).getOrThrow()
        val written = priceHistory.closes.values.single()
        assertEquals("00631L", written.symbol)
        assertEquals(valuationDate, written.date)
        assertEquals(0, BigDecimal("312.45").compareTo(written.close))
    }

    @Test
    fun processOutcomeAndWriteSnapshots_staleAcrossMultiDayGap_throwsOnNonFinalAttempt() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val snapshotRepo = FakeDailySnapshotRepository(store)
        val quoteRepo = FakeStockQuoteRepository()
        val metricsUseCase = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = FakeCashFlowRepository(store),
            transactionRepository = FakeTransactionRepository(store),
            inventoryLotRepository = FakeInventoryLotRepository(store),
            dividendRepository = FakeDividendRepository(store),
            stockSplitRepository = FakeStockSplitRepository(store),
            userPreferencesRepository = FakeUserPreferencesRepository(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
        )
        val accountId = accountRepo.upsertAccount(
            Account(name = "漏日測試", initialCapital = BigDecimal("500000"), initialDate = LocalDate.of(2026, 11, 1)),
        )
        // 最新快照在 11/25，API 資料日為 11/26（中間漏天，apiDataDate != latestSnapshotDate），估值日為 11/27
        snapshotRepo.upsert(
            DailySnapshot(
                date = LocalDate.of(2026, 11, 25),
                accountId = accountId,
                totalMarketValue = BigDecimal.ZERO,
                totalCost = BigDecimal.ZERO,
                cashBalance = BigDecimal("500000"),
            ),
        )

        val thrown = runCatching {
            TwseClosingSyncService.processOutcomeAndWriteSnapshots(
                outcome = QuoteSyncOutcome(
                    twseOk = true,
                    tpexOk = true,
                    upsertedCount = 1000,
                    apiDataDate = LocalDate.of(2026, 11, 26),
                ),
                valuationDate = LocalDate.of(2026, 11, 27),
                isFinalAttempt = false,
                today = LocalDate.of(2026, 11, 27),
                accountRepository = accountRepo,
                stockQuoteRepository = quoteRepo,
                dailySnapshotRepository = snapshotRepo,
                calculateAccountMetricsUseCase = metricsUseCase,
            )
        }.exceptionOrNull()
        assertTrue(thrown is QuoteSyncFailedException)
    }

    @Test
    fun processOutcomeAndWriteSnapshots_pastValuationDate_marksDirtyAndSkipsLiveUpsert() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val snapshotRepo = FakeDailySnapshotRepository(store)
        val priceHistory = FakeStockPriceHistoryRepository()
        val quoteRepo = FakeStockQuoteRepository(
            listOf(
                StockQuote("0050", "台灣50", "TSE", BigDecimal("190"), BigDecimal("188"), BigDecimal("2"), BigDecimal("1.06")),
                StockQuote("2330", "台積電", "TSE", BigDecimal("1020"), BigDecimal("1000"), BigDecimal("20"), BigDecimal("2.00")),
            ),
        )
        val metricsUseCase = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = FakeCashFlowRepository(store),
            transactionRepository = FakeTransactionRepository(store),
            inventoryLotRepository = FakeInventoryLotRepository(store),
            dividendRepository = FakeDividendRepository(store),
            stockSplitRepository = FakeStockSplitRepository(store),
            userPreferencesRepository = FakeUserPreferencesRepository(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
        )
        accountRepo.upsertAccount(
            Account(name = "補算測試", initialCapital = BigDecimal("500000"), initialDate = LocalDate.of(2026, 11, 1)),
        )

        val dirtyCalls = mutableListOf<LocalDate>()
        val invalidator = object : SnapshotInvalidator {
            override suspend fun markDirty(fromDate: LocalDate) { dirtyCalls.add(fromDate) }
            override suspend fun markMissing(fromDate: LocalDate) = Unit
            override suspend fun peek(): DirtyMark? = null
            override suspend fun clearIfUnchanged(mark: DirtyMark) = Unit
        }
        var onSnapshotsWrittenCalled = false
        val yesterday = LocalDate.of(2026, 11, 27)
        val today = LocalDate.of(2026, 11, 28)

        TwseClosingSyncService.processOutcomeAndWriteSnapshots(
            outcome = QuoteSyncOutcome(twseOk = true, tpexOk = true, upsertedCount = 1000, apiDataDate = yesterday),
            valuationDate = yesterday,
            isFinalAttempt = false,
            today = today,
            accountRepository = accountRepo,
            stockQuoteRepository = quoteRepo,
            dailySnapshotRepository = snapshotRepo,
            calculateAccountMetricsUseCase = metricsUseCase,
            stockPriceHistoryRepository = priceHistory,
            trackedSymbols = { listOf("0050") },
            symbolsTradedAfter = { listOf("2330") },
            snapshotInvalidator = invalidator,
            onSnapshotsWritten = { onSnapshotsWrittenCalled = true },
        )

        // 不呼叫 upsert，也不觸發今日質押通知
        assertTrue(snapshotRepo.getAll().isEmpty())
        assertFalse(onSnapshotsWrittenCalled)
        // 呼叫 markDirty(yesterday) 並將 tracked + 後續交易代號的昨日收盤價寫入 history
        assertEquals(listOf(yesterday), dirtyCalls)
        assertEquals(setOf("0050", "2330"), priceHistory.closes.keys.map { it.first }.toSet())
    }

    @Test
    fun processOutcomeAndWriteSnapshots_todayWritesLiveAndTriggersDirtyRebuildCallback() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val snapshotRepo = FakeDailySnapshotRepository(store)
        val quoteRepo = FakeStockQuoteRepository()
        val metricsUseCase = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = FakeCashFlowRepository(store),
            transactionRepository = FakeTransactionRepository(store),
            inventoryLotRepository = FakeInventoryLotRepository(store),
            dividendRepository = FakeDividendRepository(store),
            stockSplitRepository = FakeStockSplitRepository(store),
            userPreferencesRepository = FakeUserPreferencesRepository(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
        )
        accountRepo.upsertAccount(
            Account(name = "今日同步", initialCapital = BigDecimal("500000"), initialDate = LocalDate.of(2026, 11, 1)),
        )

        val today = LocalDate.of(2026, 11, 30)
        val invalidator = object : SnapshotInvalidator {
            override suspend fun markDirty(fromDate: LocalDate) = Unit
            override suspend fun markMissing(fromDate: LocalDate) = Unit
            override suspend fun peek(): DirtyMark = DirtyMark(LocalDate.of(2026, 11, 20), 1L)
            override suspend fun clearIfUnchanged(mark: DirtyMark) = Unit
        }
        var dirtyCallbackTriggered = false

        TwseClosingSyncService.processOutcomeAndWriteSnapshots(
            outcome = QuoteSyncOutcome(twseOk = true, tpexOk = true, upsertedCount = 1000, apiDataDate = today),
            valuationDate = today,
            isFinalAttempt = false,
            today = today,
            accountRepository = accountRepo,
            stockQuoteRepository = quoteRepo,
            dailySnapshotRepository = snapshotRepo,
            calculateAccountMetricsUseCase = metricsUseCase,
            snapshotInvalidator = invalidator,
            onDirtyAfterTodayWrite = { dirtyCallbackTriggered = true },
        )

        val written = snapshotRepo.getAll().single()
        assertEquals(today, written.date)
        assertFalse(written.isEstimated)
        assertTrue(dirtyCallbackTriggered)
    }
}
