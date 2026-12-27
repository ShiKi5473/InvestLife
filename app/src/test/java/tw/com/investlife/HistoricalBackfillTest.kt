package tw.com.investlife

import androidx.work.WorkInfo
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.Url
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.data.history.HistoricalMarketValueBackfillService
import tw.com.investlife.data.history.HistoricalPriceParser
import tw.com.investlife.data.history.SnapshotRebuildService
import tw.com.investlife.data.history.SnapshotWriteLock
import tw.com.investlife.domain.analytics.HistoricalSnapshotBuilder
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.DirtyMark
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.ui.analytics.AnalyticsViewModel
import tw.com.investlife.ui.analytics.HistoryBackfillPhase
import tw.com.investlife.ui.analytics.HistoryBackfillUiState
import tw.com.investlife.ui.analytics.SymbolBackfillProgress
import tw.com.investlife.worker.HistoricalBackfillWorker
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.util.UUID

class HistoricalBackfillTest {

    private val account = Account(
        id = 1L,
        name = "主帳戶",
        initialCapital = BigDecimal("100000"),
        initialDate = LocalDate.of(2024, 1, 1),
    )

    // ---------- 交易所回應解析 ----------

    @Test
    fun parseTwse_readsCloseColumnByFieldName_andSkipsNoTradeDays() {
        val body = """
            {"stat":"OK","fields":["日期","成交股數","成交金額","開盤價","最高價","最低價","收盤價","漲跌價差","成交筆數"],
             "data":[["114/06/02","1","1","178.00","178.05","175.25","175.90","-3.85","1"],
                     ["114/06/03","0","0","--","--","--","--"," 0.00","0"],
                     ["114/06/04","1","1","179.30","181.30","179.15","1,181.30","+4.15","1"]]}
        """.trimIndent()
        val parsed = HistoricalPriceParser.parseTwse(body)!!
        assertEquals(listOf(LocalDate.of(2025, 6, 2), LocalDate.of(2025, 6, 4)), parsed.map { it.first })
        assertDecimal("175.90", parsed[0].second)
        assertDecimal("1181.30", parsed[1].second)
    }

    @Test
    fun parseTwse_noDataIsEmpty_andHtmlBlockPageIsNull() {
        assertTrue(HistoricalPriceParser.parseTwse("""{"stat":"很抱歉，沒有符合條件的資料!","total":0}""")!!.isEmpty())
        assertNull(HistoricalPriceParser.parseTwse("<html><body>Access denied</body></html>"))
        // 早於交易所提供範圍的月份不是被擋，否則回補會永遠停在這個月
        assertTrue(HistoricalPriceParser.parseTwse("""{"stat":"查詢日期小於99年1月4日，請重新查詢!","total":0}""")!!.isEmpty())
    }

    @Test
    fun parseTpex_readsFirstTableRows() {
        val body = """
            {"tables":[{"title":"個股日成交資訊","data":[["114/06/02","3,367","999,842","313.00","313.00","291.50","293.00","-22.00","5,498"]]}]}
        """.trimIndent()
        val parsed = HistoricalPriceParser.parseTpex(body)!!
        assertEquals(LocalDate.of(2025, 6, 2), parsed.single().first)
        assertDecimal("293.00", parsed.single().second)
        assertTrue(HistoricalPriceParser.parseTpex("""{"tables":[]}""")!!.isEmpty())
    }

    // ---------- 下載月份與重抓規則 ----------

    @Test
    fun monthsBetween_isInclusive() {
        assertEquals(
            listOf(YearMonth.of(2024, 11), YearMonth.of(2024, 12), YearMonth.of(2025, 1)),
            HistoricalMarketValueBackfillService.monthsBetween(YearMonth.of(2024, 11), YearMonth.of(2025, 1)),
        )
        assertTrue(HistoricalMarketValueBackfillService.monthsBetween(YearMonth.of(2025, 2), YearMonth.of(2025, 1)).isEmpty())
    }

    @Test
    fun needsFetch_refetchesOnlyIncompleteMonthsAfterCooldown() {
        val month = YearMonth.of(2026, 11)
        val monthEnd = month.plusMonths(1).atDay(1).atStartOfDay(TAIPEI_ZONE).toInstant().toEpochMilli()
        val hour = 60 * 60 * 1000L

        assertTrue(HistoricalMarketValueBackfillService.needsFetch(null, month, monthEnd))
        // 月底之後下載 → 完整月份，不再重抓
        assertFalse(HistoricalMarketValueBackfillService.needsFetch(monthEnd + hour, month, monthEnd + 100 * hour))
        // 月中下載：1 小時內不重抓，超過 6 小時才重抓
        assertFalse(HistoricalMarketValueBackfillService.needsFetch(monthEnd - 48 * hour, month, monthEnd - 47 * hour))
        assertTrue(HistoricalMarketValueBackfillService.needsFetch(monthEnd - 48 * hour, month, monthEnd - 40 * hour))
    }

    // ---------- 續傳排程 ----------

    @Test
    fun continuationDelay_budgetIsShort_blockedDoublesUpToTwoHours() {
        val minute = 60_000L
        assertEquals(1 * minute, HistoricalBackfillWorker.continuationDelayMillis(continuation = 3, blocked = false))
        assertEquals(15 * minute, HistoricalBackfillWorker.continuationDelayMillis(continuation = 0, blocked = true))
        assertEquals(30 * minute, HistoricalBackfillWorker.continuationDelayMillis(continuation = 1, blocked = true))
        assertEquals(60 * minute, HistoricalBackfillWorker.continuationDelayMillis(continuation = 2, blocked = true))
        assertEquals(120 * minute, HistoricalBackfillWorker.continuationDelayMillis(continuation = 3, blocked = true))
        assertEquals(120 * minute, HistoricalBackfillWorker.continuationDelayMillis(continuation = 7, blocked = true))
    }

    @Test
    fun continuationTag_andSymbolProgress_roundTrip() {
        assertEquals(
            2 to HistoricalBackfillWorker.REASON_BLOCKED,
            HistoricalBackfillWorker.parseContinuationTag(setOf("tw.com.investlife.worker.X", "backfill_continuation:2:blocked")),
        )
        assertNull(HistoricalBackfillWorker.parseContinuationTag(setOf("other")))

        val encoded = HistoricalBackfillWorker.encodeSymbolProgress(mapOf("00631L" to (5 to 30), "0050" to (18 to 18)))
        assertEquals(
            listOf(Triple("0050", 18, 18), Triple("00631L", 5, 30)),
            HistoricalBackfillWorker.decodeSymbolProgress(encoded),
        )
        assertTrue(HistoricalBackfillWorker.decodeSymbolProgress(null).isEmpty())
    }

    // ---------- 排隊／等待續傳時的進度估算 ----------

    @Test
    fun estimateProgress_emptyOrFutureOnlyTransactions_returnsZero() {
        val now = ZonedDateTime.of(2025, 1, 15, 12, 0, 0, 0, TAIPEI_ZONE)
        assertEquals(
            HistoricalMarketValueBackfillService.EstimatedProgress(0, 0),
            HistoricalMarketValueBackfillService.estimateProgress(emptyList(), emptyList(), emptyMap(), now),
        )
        val todayTx = tx(id = 1L, type = TradeType.BUY_CASH, date = LocalDate.of(2025, 1, 15), shares = "100", price = "500", net = "50000")
        assertEquals(
            HistoricalMarketValueBackfillService.EstimatedProgress(0, 0),
            HistoricalMarketValueBackfillService.estimateProgress(listOf(todayTx), emptyList(), emptyMap(), now),
        )
    }

    @Test
    fun estimateProgress_countsCompletedAndPendingMonthsAcrossHeldAndSoldSymbols() {
        val now = ZonedDateTime.of(2025, 1, 15, 12, 0, 0, 0, TAIPEI_ZONE)
        val nowMillis = now.toInstant().toEpochMilli()
        val hourMs = 60 * 60 * 1000L

        val txHeld = Transaction(
            id = 1L,
            accountId = 1L,
            stockSymbol = "2330",
            stockName = "台積電",
            tradeType = TradeType.BUY_CASH,
            shares = BigDecimal("1000"),
            price = BigDecimal("900"),
            fee = BigDecimal.ZERO,
            tax = BigDecimal.ZERO,
            netAmount = BigDecimal("900000"),
            date = LocalDate.of(2024, 10, 2),
        )
        val txSoldBuy = Transaction(
            id = 2L,
            accountId = 1L,
            stockSymbol = "0050",
            stockName = "元大台灣50",
            tradeType = TradeType.BUY_CASH,
            shares = BigDecimal("500"),
            price = BigDecimal("180"),
            fee = BigDecimal.ZERO,
            tax = BigDecimal.ZERO,
            netAmount = BigDecimal("90000"),
            date = LocalDate.of(2024, 10, 5),
        )
        val txSoldClose = Transaction(
            id = 3L,
            accountId = 1L,
            stockSymbol = "0050",
            stockName = "元大台灣50",
            tradeType = TradeType.SELL_CASH,
            shares = BigDecimal("500"),
            price = BigDecimal("190"),
            fee = BigDecimal.ZERO,
            tax = BigDecimal.ZERO,
            netAmount = BigDecimal("95000"),
            date = LocalDate.of(2024, 11, 20),
        )
        val lots = listOf(
            InventoryLot(
                id = 1L,
                accountId = 1L,
                stockSymbol = "2330",
                buyTxId = 1L,
                originalShares = BigDecimal("1000"),
                remainingShares = BigDecimal("1000"),
                unitCost = BigDecimal("900"),
                buyDate = LocalDate.of(2024, 10, 2),
            ),
            InventoryLot(
                id = 2L,
                accountId = 1L,
                stockSymbol = "0050",
                buyTxId = 2L,
                originalShares = BigDecimal("500"),
                remainingShares = BigDecimal.ZERO,
                unitCost = BigDecimal("180"),
                buyDate = LocalDate.of(2024, 10, 5),
            ),
        )

        val dec20 = ZonedDateTime.of(2024, 12, 20, 15, 0, 0, 0, TAIPEI_ZONE).toInstant().toEpochMilli()
        val fetchLog = mapOf(
            // 2330 持有至今（到 endDate 2025-01-14）共需 4 個月：10、11、12、1
            ("2330" to YearMonth.of(2024, 10)) to nowMillis, // 月底後下載 -> 完成
            ("2330" to YearMonth.of(2024, 11)) to nowMillis, // 月底後下載 -> 完成
            ("2330" to YearMonth.of(2024, 12)) to dec20,     // 月中下載且已超過 6 小時 -> 待補
            ("2330" to YearMonth.of(2025, 1)) to (nowMillis - hourMs), // 當月 1 小時前剛抓 -> 暫視為完成
            // 0050 已清倉，只需要 10、11 共 2 個月（僅 10 月已抓取）
            ("0050" to YearMonth.of(2024, 10)) to nowMillis,
        )

        val estimated = HistoricalMarketValueBackfillService.estimateProgress(
            transactions = listOf(txHeld, txSoldBuy, txSoldClose),
            lots = lots,
            fetchLog = fetchLog,
            now = now,
        )

        assertEquals(4, estimated.completedMonths)
        assertEquals(6, estimated.totalMonths)
        assertEquals(
            mapOf("0050" to (1 to 2), "2330" to (3 to 4)),
            estimated.symbolProgress,
        )
    }

    @Test
    fun estimateProgress_serviceReadsFromRepositories() = runTest {
        val store = InMemoryLedgerStore()
        val txRunner = FakeDatabaseTransactionRunner(store)
        val accountRepo = FakeAccountRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val cashFlowRepo = FakeCashFlowRepository(store)
        val dividendRepo = FakeDividendRepository(store)
        val pledgeRepo = FakePledgeRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val quoteRepo = FakeStockQuoteRepository()
        val snapshotRepo = FakeDailySnapshotRepository(store)
        val priceHistoryRepo = FakeStockPriceHistoryRepository()
        val prefsRepo = FakeUserPreferencesRepository(AppPreferences())
        val applySplit = ApplyStockSplitUseCase()
        val calcCost = CalculateTradeCostUseCase()
        val invalidator = object : SnapshotInvalidator {
            override suspend fun markDirty(fromDate: LocalDate) = Unit
            override suspend fun markMissing(fromDate: LocalDate) = Unit
            override suspend fun peek(): DirtyMark? = null
            override suspend fun clearIfUnchanged(mark: DirtyMark) = Unit
        }
        val rebuildService = SnapshotRebuildService(
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            cashFlowRepository = cashFlowRepo,
            dividendRepository = dividendRepo,
            pledgeRepository = pledgeRepo,
            stockSplitRepository = splitRepo,
            stockQuoteRepository = quoteRepo,
            dailySnapshotRepository = snapshotRepo,
            stockPriceHistoryRepository = priceHistoryRepo,
            calculateAccountMetricsUseCase = CalculateAccountMetricsUseCase(
                accountRepository = accountRepo,
                cashFlowRepository = cashFlowRepo,
                transactionRepository = txRepo,
                inventoryLotRepository = lotRepo,
                dividendRepository = dividendRepo,
                stockSplitRepository = splitRepo,
                userPreferencesRepository = prefsRepo,
                applyStockSplitUseCase = applySplit,
                calculateTradeCostUseCase = calcCost,
                allocateDividendUseCase = AllocateDividendUseCase(applySplit),
                pledgeRepository = pledgeRepo,
            ),
            transactionRunner = txRunner,
            snapshotBuilder = HistoricalSnapshotBuilder(),
            snapshotInvalidator = invalidator,
            snapshotWriteLock = SnapshotWriteLock(),
        )
        val httpClient = HttpClient(OkHttp)
        try {
            val service = HistoricalMarketValueBackfillService(
                httpClient = httpClient,
                accountRepository = accountRepo,
                transactionRepository = txRepo,
                inventoryLotRepository = lotRepo,
                stockQuoteRepository = quoteRepo,
                dailySnapshotRepository = snapshotRepo,
                stockPriceHistoryRepository = priceHistoryRepo,
                snapshotRebuildService = rebuildService,
                userPreferencesRepository = prefsRepo,
            )

            accountRepo.upsertAccount(account)
            txRepo.insert(
                Transaction(
                    accountId = 1L,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal("100"),
                    price = BigDecimal("900"),
                    fee = BigDecimal.ZERO,
                    tax = BigDecimal.ZERO,
                    netAmount = BigDecimal("90000"),
                    date = LocalDate.of(2024, 11, 1),
                ),
            )
            lotRepo.insert(
                InventoryLot(
                    accountId = 1L,
                    stockSymbol = "2330",
                    buyTxId = 1L,
                    originalShares = BigDecimal("100"),
                    remainingShares = BigDecimal("100"),
                    unitCost = BigDecimal("900"),
                    buyDate = LocalDate.of(2024, 11, 1),
                ),
            )
            val now = ZonedDateTime.of(2025, 1, 10, 12, 0, 0, 0, TAIPEI_ZONE)
            priceHistoryRepo.markFetched("2330", YearMonth.of(2024, 11), now.toInstant().toEpochMilli())
            priceHistoryRepo.upsertCloses(listOf(HistoricalClose("2330", LocalDate.of(2024, 11, 4), BigDecimal("1000"))))

            val estimated = service.estimateProgress(now)
            assertEquals(1, estimated.completedMonths)
            assertEquals(3, estimated.totalMonths)
            assertEquals(mapOf("2330" to (1 to 3)), estimated.symbolProgress)
        } finally {
            httpClient.close()
        }
    }

    @Test
    fun toBackfillUiState_enqueuedWaitingRetryWithoutPrevious_usesEstimatedProgress() {
        val nextRunAt = 1_800_000_000_000L
        val workInfo = WorkInfo(
            id = UUID.randomUUID(),
            state = WorkInfo.State.ENQUEUED,
            tags = setOf("${HistoricalBackfillWorker.TAG_CONTINUATION_PREFIX}2:${HistoricalBackfillWorker.REASON_BLOCKED}"),
            nextScheduleTimeMillis = nextRunAt,
        )
        val estimated = HistoricalMarketValueBackfillService.EstimatedProgress(
            completedMonths = 4,
            totalMonths = 10,
            symbolProgress = mapOf("2330" to (4 to 10)),
        )

        val state = AnalyticsViewModel.toBackfillUiState(workInfo, HistoryBackfillUiState(), estimated)

        assertEquals(HistoryBackfillPhase.WAITING_RETRY, state.phase)
        assertEquals(2, state.attempt)
        assertTrue(state.waitingBecauseBlocked)
        assertEquals(nextRunAt, state.nextRunAtMillis)
        assertEquals(4, state.fetchedMonths)
        assertEquals(10, state.totalMonths)
        assertEquals(0.4f, state.overallFraction!!, 0.0001f)
        assertEquals(listOf(SymbolBackfillProgress("2330", 4, 10)), state.symbolProgress)
    }

    @Test
    fun toBackfillUiState_enqueuedQueuedWithoutPrevious_usesEstimatedProgress() {
        val workInfo = WorkInfo(
            id = UUID.randomUUID(),
            state = WorkInfo.State.ENQUEUED,
            tags = emptySet(),
            runAttemptCount = 0,
        )
        val estimated = HistoricalMarketValueBackfillService.EstimatedProgress(
            completedMonths = 3,
            totalMonths = 6,
            symbolProgress = mapOf("0050" to (2 to 2), "2330" to (1 to 4)),
        )

        val withEstimate = AnalyticsViewModel.toBackfillUiState(workInfo, HistoryBackfillUiState(), estimated)
        assertEquals(HistoryBackfillPhase.QUEUED, withEstimate.phase)
        assertEquals(0.5f, withEstimate.overallFraction!!, 0.0001f)
        assertEquals(
            listOf(SymbolBackfillProgress("0050", 2, 2), SymbolBackfillProgress("2330", 1, 4)),
            withEstimate.symbolProgress,
        )

        val withoutEstimate = AnalyticsViewModel.toBackfillUiState(
            workInfo,
            HistoryBackfillUiState(),
            HistoricalMarketValueBackfillService.EstimatedProgress(0, 0),
        )
        assertEquals(HistoryBackfillPhase.QUEUED, withoutEstimate.phase)
        assertNull(withoutEstimate.overallFraction)
    }

    @Test
    fun toBackfillUiState_enqueuedWithPreviousProgress_preservesPrevious() {
        val workInfo = WorkInfo(
            id = UUID.randomUUID(),
            state = WorkInfo.State.ENQUEUED,
            tags = setOf("${HistoricalBackfillWorker.TAG_CONTINUATION_PREFIX}1:${HistoricalBackfillWorker.REASON_BUDGET}"),
        )
        val previous = HistoryBackfillUiState(
            phase = HistoryBackfillPhase.DOWNLOADING,
            fetchedMonths = 7,
            totalMonths = 10,
            symbolProgress = listOf(SymbolBackfillProgress("2330", 7, 10)),
        )

        val state = AnalyticsViewModel.toBackfillUiState(workInfo, previous, estimated = null)
        assertEquals(HistoryBackfillPhase.WAITING_RETRY, state.phase)
        assertFalse(state.waitingBecauseBlocked)
        assertEquals(0.7f, state.overallFraction!!, 0.0001f)
        assertEquals(listOf(SymbolBackfillProgress("2330", 7, 10)), state.symbolProgress)
    }

    @Test
    fun nextContinuation_countsOnlyConsecutiveFailures() {
        assertEquals(1, HistoricalBackfillWorker.nextContinuation(0, blocked = true))
        assertEquals(8, HistoricalBackfillWorker.nextContinuation(7, blocked = true))
        assertEquals(0, HistoricalBackfillWorker.nextContinuation(7, blocked = false))
    }

    @Test
    fun run_queriesOtherExchangeWhenFirstHasNoData_andRechecksMonthsFetchedByOlderVersions() = runTest {
        val requests = mutableListOf<String>()
        val env = BackfillEnv { url ->
            val exchange = if ("tpex" in url.host) "tpex" else "twse"
            requests += exchange
            if (exchange == "twse") {
                """{"stat":"很抱歉，沒有符合條件的資料!","total":0}"""
            } else {
                """{"tables":[{"data":[["110/06/02","1","1","1","1","1","88.00","0","1"]]}]}"""
            }
        }
        // 6472 現在是上市股票，2021 年 6 月仍在上櫃；買進後同月賣出，只需要一個月份
        env.quoteRepo.upsertQuotes(listOf(stockQuote("6472", "TSE")))
        env.trade("6472", TradeType.BUY_CASH, LocalDate.of(2021, 6, 1))
        env.trade("6472", TradeType.SELL_CASH, LocalDate.of(2021, 6, 30))
        val month = YearMonth.of(2021, 6)
        env.priceHistoryRepo.markFetched("6472", month, millisOf(LocalDate.of(2026, 12, 1)))
        val now = ZonedDateTime.of(2026, 12, 28, 12, 0, 0, 0, TAIPEI_ZONE)

        assertEquals(0, env.service.estimateProgress(now).completedMonths)
        assertTrue(env.service.run(now).isComplete)
        assertEquals(listOf("twse", "tpex"), requests)
        assertDecimal("88", env.priceHistoryRepo.closes.getValue("6472" to LocalDate.of(2021, 6, 2)).close)

        assertTrue(env.service.run(now).isComplete)
        assertEquals(2, requests.size)
    }

    @Test
    fun run_alwaysDownloadsAtLeastOneMonthPerSegment() = runTest {
        val env = BackfillEnv { """{"tables":[{"data":[["110/06/02","1","1","1","1","1","88.00","0","1"]]}]}""" }
        env.quoteRepo.upsertQuotes(listOf(stockQuote("6472", "OTC")))
        env.trade("6472", TradeType.BUY_CASH, LocalDate.of(2021, 5, 1))
        env.trade("6472", TradeType.SELL_CASH, LocalDate.of(2021, 6, 30))

        val outcome = env.service.run(timeBudgetMillis = -1L)
        assertEquals(1, outcome.pendingMonths)
        assertFalse(outcome.wasBlocked)
    }

    // ---------- helpers ----------

    private inner class BackfillEnv(private val respondWith: (Url) -> String) {
        private val store = InMemoryLedgerStore()
        private val accountRepo = FakeAccountRepository(store)
        private val lotRepo = FakeInventoryLotRepository(store)
        private val cashFlowRepo = FakeCashFlowRepository(store)
        private val dividendRepo = FakeDividendRepository(store)
        private val pledgeRepo = FakePledgeRepository(store)
        private val splitRepo = FakeStockSplitRepository(store)
        private val snapshotRepo = FakeDailySnapshotRepository(store)
        private val txRepo = FakeTransactionRepository(store)
        val quoteRepo = FakeStockQuoteRepository()
        val priceHistoryRepo = FakeStockPriceHistoryRepository()

        val service = HistoricalMarketValueBackfillService(
            httpClient = HttpClient(MockEngine { request -> respond(respondWith(request.url)) }),
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            stockQuoteRepository = quoteRepo,
            dailySnapshotRepository = snapshotRepo,
            stockPriceHistoryRepository = priceHistoryRepo,
            snapshotRebuildService = SnapshotRebuildService(
                accountRepository = accountRepo,
                transactionRepository = txRepo,
                inventoryLotRepository = lotRepo,
                tradeLotMatchRepository = FakeTradeLotMatchRepository(store),
                cashFlowRepository = cashFlowRepo,
                dividendRepository = dividendRepo,
                pledgeRepository = pledgeRepo,
                stockSplitRepository = splitRepo,
                stockQuoteRepository = quoteRepo,
                dailySnapshotRepository = snapshotRepo,
                stockPriceHistoryRepository = priceHistoryRepo,
                calculateAccountMetricsUseCase = CalculateAccountMetricsUseCase(
                    accountRepository = accountRepo,
                    cashFlowRepository = cashFlowRepo,
                    transactionRepository = txRepo,
                    inventoryLotRepository = lotRepo,
                    dividendRepository = dividendRepo,
                    stockSplitRepository = splitRepo,
                    userPreferencesRepository = FakeUserPreferencesRepository(),
                    applyStockSplitUseCase = ApplyStockSplitUseCase(),
                    calculateTradeCostUseCase = CalculateTradeCostUseCase(),
                    pledgeRepository = pledgeRepo,
                ),
                transactionRunner = FakeDatabaseTransactionRunner(store),
                snapshotBuilder = HistoricalSnapshotBuilder(),
                snapshotInvalidator = NoOpSnapshotInvalidator,
                snapshotWriteLock = SnapshotWriteLock(),
            ),
            userPreferencesRepository = FakeUserPreferencesRepository(),
        )

        suspend fun trade(symbol: String, type: TradeType, date: LocalDate) {
            if (accountRepo.getAllAccounts().isEmpty()) accountRepo.upsertAccount(account.copy(initialDate = date))
            txRepo.insert(
                Transaction(
                    accountId = 1L,
                    stockSymbol = symbol,
                    stockName = symbol,
                    tradeType = type,
                    shares = BigDecimal("100"),
                    price = BigDecimal("80"),
                    fee = BigDecimal.ZERO,
                    tax = BigDecimal.ZERO,
                    netAmount = BigDecimal("8000"),
                    date = date,
                ),
            )
        }
    }

    private fun stockQuote(symbol: String, market: String) = StockQuote(
        symbol = symbol,
        name = symbol,
        market = market,
        lastPrice = BigDecimal("100"),
        previousClose = BigDecimal("100"),
        changeAmount = BigDecimal.ZERO,
        changePercent = BigDecimal.ZERO,
    )

    private fun millisOf(date: LocalDate): Long =
        date.atStartOfDay(TAIPEI_ZONE).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        type: TradeType,
        date: LocalDate,
        shares: String,
        price: String,
        net: String,
    ) = Transaction(
        id = id,
        accountId = 1L,
        stockSymbol = "00631L",
        stockName = "",
        tradeType = type,
        shares = BigDecimal(shares),
        price = BigDecimal(price),
        fee = BigDecimal.ZERO,
        tax = BigDecimal.ZERO,
        netAmount = BigDecimal(net),
        date = date,
        note = "",
    )

    private fun assertDecimal(expected: String, actual: BigDecimal) {
        assertEquals("expected $expected but was $actual", 0, BigDecimal(expected).compareTo(actual))
    }
}
