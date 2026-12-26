package tw.com.investlife

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.data.history.SnapshotWriteLock
import tw.com.investlife.data.remote.ExRightsReferenceParser
import tw.com.investlife.data.remote.QuoteSyncFailedException
import tw.com.investlife.data.remote.TwseClosingSyncService
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.DirtyMark
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.NoOpSnapshotRebuildScheduler
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** 官方收盤資料尚未更新，或上市與上櫃更新時間不同時的報價與快照行為 */
class QuoteSyncFreshnessTest {
    private val store = InMemoryLedgerStore()
    private val accountRepo = FakeAccountRepository(store)
    private val lotRepo = FakeInventoryLotRepository(store)
    private val txRepo = FakeTransactionRepository(store)
    private val splitRepo = FakeStockSplitRepository(store)
    private val snapshotRepo = FakeDailySnapshotRepository(store)
    private val pledgeRepo = FakePledgeRepository(store)
    private val prefs = FakeUserPreferencesRepository()
    private val quoteRepo = FakeStockQuoteRepository()
    private val history = FakeStockPriceHistoryRepository()
    private val metrics = CalculateAccountMetricsUseCase(
        accountRepository = accountRepo,
        cashFlowRepository = FakeCashFlowRepository(store),
        transactionRepository = txRepo,
        inventoryLotRepository = lotRepo,
        dividendRepository = FakeDividendRepository(store),
        stockSplitRepository = splitRepo,
        userPreferencesRepository = prefs,
        applyStockSplitUseCase = ApplyStockSplitUseCase(),
        calculateTradeCostUseCase = CalculateTradeCostUseCase(),
    )

    private var requestCount = 0
    private val requestedMisChannels = mutableListOf<String>()
    private val requestedExRightsDates = mutableListOf<String>()
    private val dirtyDates = mutableListOf<LocalDate>()
    private val recordingInvalidator = object : SnapshotInvalidator {
        override suspend fun markDirty(fromDate: LocalDate) {
            dirtyDates += fromDate
        }
        override suspend fun markMissing(fromDate: LocalDate) = Unit
        override suspend fun peek(): DirtyMark? = null
        override suspend fun clearIfUnchanged(mark: DirtyMark) = Unit
    }

    private fun service(
        twse: String,
        tpex: String,
        mis: String = "{}",
        exRightsTwse: String = "{}",
        exRightsTpex: String = "{}",
    ): TwseClosingSyncService {
        val engine = MockEngine { req ->
            val exRights = when {
                req.url.encodedPath.endsWith("/TWT49U") -> exRightsTwse
                req.url.encodedPath.endsWith("/exDailyQ") -> exRightsTpex
                else -> null
            }
            if (exRights != null) {
                requestedExRightsDates += req.url.parameters["startDate"].orEmpty()
                return@MockEngine respond(exRights)
            }
            requestCount++
            val body = when {
                req.url.host.startsWith("mis.") -> {
                    requestedMisChannels += req.url.parameters["ex_ch"].orEmpty()
                    mis
                }
                req.url.host.contains("tpex") -> tpex
                else -> twse
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }
        val client = HttpClient(engine) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        return TwseClosingSyncService(
            httpClient = client,
            accountRepository = accountRepo,
            inventoryLotRepository = lotRepo,
            stockSplitRepository = splitRepo,
            stockQuoteRepository = quoteRepo,
            dailySnapshotRepository = snapshotRepo,
            pledgeRepository = pledgeRepo,
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
            calculateAccountMetricsUseCase = metrics,
            stockPriceHistoryRepository = history,
            transactionRepository = txRepo,
            snapshotInvalidator = recordingInvalidator,
            snapshotRebuildScheduler = NoOpSnapshotRebuildScheduler,
            snapshotWriteLock = SnapshotWriteLock(),
            transactionRunner = FakeDatabaseTransactionRunner(store),
            userPreferencesRepository = prefs,
        )
    }

    private suspend fun seedHolding(symbol: String) {
        val date = LocalDate.of(2026, 12, 1)
        accountRepo.upsertAccount(
            Account(id = 1L, name = "A", initialCapital = BigDecimal("1000000"), initialDate = date),
        )
        val txId = txRepo.insert(
            Transaction(
                accountId = 1L,
                stockSymbol = symbol,
                stockName = symbol,
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("50"),
                fee = BigDecimal.ZERO,
                tax = BigDecimal.ZERO,
                netAmount = BigDecimal("50000"),
                date = date,
            ),
        )
        lotRepo.insert(
            InventoryLot(
                accountId = 1L,
                stockSymbol = symbol,
                buyTxId = txId,
                originalShares = BigDecimal("1000"),
                remainingShares = BigDecimal("1000"),
                unitCost = BigDecimal("50"),
                buyDate = date,
            ),
        )
    }

    private fun quote(symbol: String, market: String, price: String, date: LocalDate, updatedAt: ZonedDateTime) =
        StockQuote(
            symbol = symbol,
            name = symbol,
            market = market,
            lastPrice = BigDecimal(price),
            previousClose = BigDecimal(price),
            changeAmount = BigDecimal.ZERO,
            changePercent = BigDecimal.ZERO,
            updatedAtEpochMillis = updatedAt.toInstant().toEpochMilli(),
            quoteDate = date,
        )

    private suspend fun seedDirectory(date: LocalDate, updatedAt: ZonedDateTime) =
        quoteRepo.upsertQuotes((1..250).map { quote("9${1000 + it}", if (it % 2 == 0) "TSE" else "OTC", "10", date, updatedAt) })

    /** 官方清單須有一定檔數才算完整，附上其他標的 */
    private fun twse(price: String, rocDate: String, change: String = "10") =
        (1..25).joinToString(",", prefix = "[", postfix = "]") { i ->
            """{"Code":"T$i","Name":"T$i","ClosingPrice":"10","Change":"0","Date":"$rocDate"}"""
        }.dropLast(1) + """,{"Code":"2330","Name":"台積電","ClosingPrice":"$price","Change":"$change","Date":"$rocDate"}]"""

    private fun tpex(price: String, rocDate: String, change: String = "1") =
        (1..25).joinToString(",", prefix = "[", postfix = "]") { i ->
            """{"SecuritiesCompanyCode":"O$i","CompanyName":"O$i","Close":"10","Change":"0","Date":"$rocDate"}"""
        }.dropLast(1) +
            """,{"SecuritiesCompanyCode":"6488","CompanyName":"環球晶","Close":"$price","Change":"$change","Date":"$rocDate"}]"""

    private val today = LocalDate.of(2026, 12, 23)
    private val yesterday = LocalDate.of(2026, 12, 22)
    private val at1420 = ZonedDateTime.of(2026, 12, 23, 14, 20, 0, 0, ZoneId.of("Asia/Taipei"))

    private suspend fun lastPrice(symbol: String) = quoteRepo.getQuoteBySymbol(symbol)?.lastPrice?.toPlainString()

    @Test
    fun laggingTpex_waitsForRetryThenSkipsSnapshotWithoutStoringYesterdayClose() = runTest {
        seedHolding("6488")
        val svc = service(twse("1500", "1151223"), tpex("400", "1151222"))

        val retry = runCatching { svc.syncClosingPricesAndWriteSnapshots(valuationDate = today, today = today) }
        assertTrue(retry.isFailure)

        svc.syncClosingPricesAndWriteSnapshots(valuationDate = today, isFinalAttempt = true, today = today)
        // 昨日收盤價只存在昨天的日期下，不會變成今天的收盤
        assertEquals(listOf(yesterday), history.getCloses(listOf("6488"), yesterday, today).map { it.date })
        assertTrue(snapshotRepo.getAll().isEmpty())
    }

    @Test
    fun laggingTpex_withoutOtcHoldings_writesSnapshotImmediately() = runTest {
        seedHolding("2330")
        service(twse("1500", "1151223"), tpex("400", "1151222"))
            .syncClosingPricesAndWriteSnapshots(valuationDate = today, today = today)

        assertEquals(listOf(today), history.getCloses(listOf("2330"), yesterday, today).map { it.date })
        assertEquals(1, snapshotRepo.getAll().size)
        assertEquals(yesterday, quoteRepo.getQuoteBySymbol("6488")?.quoteDate)
    }

    @Test
    fun emptyMarketList_isTreatedAsFailedSource() = runTest {
        seedHolding("6488")
        val result = runCatching {
            service(twse("1500", "1151223"), "[]").syncClosingPricesAndWriteSnapshots(valuationDate = today, today = today)
        }
        assertTrue(result.isFailure)
        assertTrue(snapshotRepo.getAll().isEmpty())
    }

    @Test
    fun refreshAfter1415_withYesterdayApi_keepsIntradayPriceAndStaysStale() = runTest {
        seedHolding("2330")
        seedDirectory(yesterday, at1420.minusDays(1).withHour(20))
        quoteRepo.upsertQuotes(listOf(quote("2330", "TSE", "1550", today, at1420.minusMinutes(10))))
        val svc = service(twse("1500", "1151222"), tpex("400", "1151222"))

        svc.refreshQuotesSmartly(force = false, now = at1420)
        assertEquals("1550", lastPrice("2330"))
        assertEquals("400", lastPrice("6488"))

        // 官方尚未公布：一小時內不重複下載（程序重啟亦然），之後才會再試
        val afterFirst = requestCount
        svc.refreshQuotesSmartly(force = false, now = at1420.plusMinutes(10))
        service(twse("1500", "1151222"), tpex("400", "1151222"))
            .refreshQuotesSmartly(force = false, now = at1420.plusMinutes(30))
        assertEquals(afterFirst, requestCount)
        svc.refreshQuotesSmartly(force = false, now = at1420.plusMinutes(61))
        assertEquals(afterFirst + 2, requestCount)
        // 手動更新時沒有新資料不算失敗，也不覆寫盤中價
        svc.refreshQuotesSmartly(force = true, now = at1420.plusMinutes(62))
        assertEquals("1550", lastPrice("2330"))
    }

    @Test
    fun refreshAfter1415_withTodayApi_replacesIntradayPriceOnce() = runTest {
        seedHolding("2330")
        seedDirectory(yesterday, at1420.minusDays(1).withHour(20))
        quoteRepo.upsertQuotes(listOf(quote("2330", "TSE", "1550", today, at1420.minusMinutes(10))))
        val svc = service(twse("1560", "1151223"), tpex("400", "1151223"))

        svc.refreshQuotesSmartly(force = false, now = at1420)
        assertEquals("1560", lastPrice("2330"))

        val afterFirst = requestCount
        svc.refreshQuotesSmartly(force = false, now = at1420.plusHours(5))
        assertEquals(afterFirst, requestCount)
    }

    @Test
    fun refresh_whenOnlyTwseUpdated_keepsRetryingForTpex() = runTest {
        seedDirectory(yesterday, at1420.minusDays(1).withHour(20))
        val svc = service(twse("1560", "1151223"), tpex("400", "1151222"))

        svc.refreshQuotesSmartly(force = false, now = at1420)
        val afterFirst = requestCount
        svc.refreshQuotesSmartly(force = false, now = at1420.plusMinutes(61))
        assertEquals(afterFirst + 2, requestCount)
    }

    @Test
    fun refreshOnHoliday_stillCatchesUpAnOlderCache() = runTest {
        // 12/23 臨時休市，官方最新資料為 12/22；快取停在 12/18 時仍須更新
        val friday = LocalDate.of(2026, 12, 18)
        seedDirectory(friday, at1420.minusDays(5))
        quoteRepo.upsertQuotes(listOf(quote("2330", "TSE", "1400", friday, at1420.minusDays(5))))
        service(twse("1500", "1151222"), tpex("400", "1151222")).refreshQuotesSmartly(force = false, now = at1420)
        assertEquals("1500", lastPrice("2330"))
    }

    @Test
    fun syncDuringTradingHours_storesOfficialCloseForPreviousDayInsteadOfIntradayPrice() = runTest {
        // 週三盤中按「立即同步」：估值日為週二，快取已是週三的盤中價
        seedHolding("2330")
        quoteRepo.upsertQuotes(listOf(quote("2330", "TSE", "1550", today, at1420.withHour(10))))
        service(twse("1500", "1151222"), tpex("400", "1151222"))
            .syncClosingPricesAndWriteSnapshots(valuationDate = yesterday, today = today)

        val stored = history.getCloses(listOf("2330"), yesterday, today).single()
        assertEquals(yesterday, stored.date)
        assertEquals("1500", stored.close.toPlainString())
        assertEquals("1550", lastPrice("2330"))
        assertTrue(dirtyDates.contains(yesterday))
    }

    @Test
    fun symbolWithoutOfficialClose_isNotStoredAsTodayClose() = runTest {
        // 暫停交易：官方清單有列出但沒有收盤價，快取仍是先前價格
        seedHolding("2330")
        quoteRepo.upsertQuotes(listOf(quote("2330", "TSE", "1400", yesterday, at1420.minusDays(1))))
        service(twse("", "1151223"), tpex("400", "1151223"))
            .syncClosingPricesAndWriteSnapshots(valuationDate = today, today = today)

        assertTrue(history.getCloses(listOf("2330"), yesterday, today).isEmpty())
        assertEquals(1, snapshotRepo.getAll().size)
    }

    @Test
    fun lateTpexClose_isStoredNextDayAndMissingSnapshotIsRebuilt() = runTest {
        seedHolding("6488")
        // 前一天最後一次重試時上櫃仍落後，沒有寫入快照；隔天來源才給出前一天的資料
        val stale = runCatching {
            service(twse("1500", "1151222"), tpex("400", "1151222"))
                .syncClosingPricesAndWriteSnapshots(valuationDate = today, today = today)
        }
        assertTrue(stale.isFailure)
        assertEquals(yesterday, history.getCloses(listOf("6488"), yesterday, today).single().date)
        assertEquals(listOf(yesterday), dirtyDates)
    }

    @Test
    fun lateCloseSeenByForegroundRefresh_isKeptAndRepairedNextDay() = runTest {
        seedHolding("6488")
        seedDirectory(yesterday, at1420.minusDays(1))
        // 前一天晚上開啟 App 時才取得當日收盤；隔天來源已換成新的資料
        service(twse("1500", "1151222"), tpex("400", "1151222"))
            .refreshQuotesSmartly(force = true, now = at1420.minusDays(1).withHour(22))
        assertEquals(yesterday, history.getCloses(listOf("6488"), yesterday, today).single().date)
        assertTrue(dirtyDates.isEmpty())

        service(twse("1510", "1151223"), tpex("410", "1151223"))
            .syncClosingPricesAndWriteSnapshots(valuationDate = today, today = today)
        assertEquals(listOf(yesterday), dirtyDates)
    }

    @Test
    fun missingSnapshot_isNotRepairedWhileAnotherHoldingLacksClose() = runTest {
        seedHolding("2330")
        seedHolding("6488")
        quoteRepo.upsertQuotes(listOf(quote("6488", "OTC", "390", yesterday, at1420.minusDays(1))))
        // 隔天補同步前一天：上市成功、上櫃下載失敗
        runCatching {
            service(twse("1500", "1151222"), "not json")
                .syncClosingPricesAndWriteSnapshots(valuationDate = yesterday, today = today)
        }
        assertEquals(yesterday, history.getCloses(listOf("2330"), yesterday, today).single().date)
        assertTrue(dirtyDates.isEmpty())
    }

    @Test
    fun oneFailedSource_isRetriedAfterShortInterval() = runTest {
        seedDirectory(yesterday, at1420.minusDays(1))
        val svc = service(twse("1500", "1151223"), "not json")
        svc.refreshQuotesSmartly(force = false, now = at1420)
        val afterFirst = requestCount
        svc.refreshQuotesSmartly(force = false, now = at1420.plusMinutes(4))
        assertEquals(afterFirst + 2, requestCount)
    }

    @Test
    fun laggingMarketOfUnheldDcaSymbol_waitsForRetry() = runTest {
        seedHolding("2330")
        val svc = service(twse("1500", "1151223"), tpex("400", "1151222"))
        val result = runCatching {
            svc.syncClosingPricesAndWriteSnapshots(valuationDate = today, today = today, additionalSymbols = listOf("6488"))
        }
        assertTrue(result.isFailure)

        // 重試用盡仍等不到：持股的收盤價已齊全，快照照常寫入
        svc.syncClosingPricesAndWriteSnapshots(
            valuationDate = today,
            isFinalAttempt = true,
            today = today,
            additionalSymbols = listOf("6488"),
        )
        assertEquals(1, snapshotRepo.getAll().size)
    }

    @Test
    fun failedMarket_withoutHoldingsThere_doesNotBlockSnapshot() = runTest {
        seedHolding("2330")
        service(twse("1500", "1151223"), "not json")
            .syncClosingPricesAndWriteSnapshots(valuationDate = today, today = today)
        assertEquals(1, snapshotRepo.getAll().size)
    }

    @Test
    fun manualEditAfterRelease_doesNotCountAsOfficialClose() = runTest {
        seedDirectory(today, at1420.withHour(10))
        // 上櫃已公布，上市只有一檔手動修改過
        quoteRepo.upsertQuotes((1..25).map { quote("O$it", "OTC", "10", today, at1420) })
        quoteRepo.upsertQuotes(listOf(quote("2330", "TSE", "1550", today, at1420)))
        service(twse("1560", "1151223"), tpex("400", "1151223"))
            .refreshQuotesSmartly(force = false, now = at1420.plusMinutes(61))
        assertEquals("1560", lastPrice("2330"))
    }

    @Test
    fun intradayRefresh_includesSoldOutSymbolTradedOnLatestQuoteDate() = runTest {
        seedDirectory(yesterday, at1420.minusDays(1))
        accountRepo.upsertAccount(
            Account(id = 1L, name = "A", initialCapital = BigDecimal("1000000"), initialDate = yesterday),
        )
        suspend fun sold(symbol: String, date: LocalDate) = txRepo.insert(
            Transaction(
                accountId = 1L,
                stockSymbol = symbol,
                stockName = symbol,
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("50"),
                fee = BigDecimal.ZERO,
                tax = BigDecimal.ZERO,
                netAmount = BigDecimal("50000"),
                date = date,
            ),
        )
        sold("2454", yesterday)
        sold("1101", yesterday.minusDays(1))
        val mis = """{"msgArray":[{"c":"2454","n":"聯發科","ex":"tse","z":"1300","y":"1290","d":"20261223"}]}"""
        service("[]", "[]", mis).refreshQuotesSmartly(force = false, now = at1420.withHour(10))

        assertTrue(requestedMisChannels.any { "tse_2454.tw" in it })
        assertTrue(requestedMisChannels.none { "1101" in it })
        assertEquals(today, quoteRepo.getQuoteBySymbol("2454")?.quoteDate)
    }

    @Test
    fun intradayQuote_withoutTradeInLatestTick_usesLastTradePriceInsteadOfBid() = runTest {
        seedHolding("2330")
        seedDirectory(yesterday, at1420.minusDays(1))
        val mis = """{"msgArray":[{"c":"2330","ex":"tse","z":"-","b":"1290_","a":"1310_","y":"1250","d":"20261223","trade":{"z":"1300"}}]}"""
        service("[]", "[]", mis).refreshQuotesSmartly(force = false, now = at1420.withHour(10))

        assertEquals("1300", lastPrice("2330"))
        assertEquals("50", quoteRepo.getQuoteBySymbol("2330")?.changeAmount?.toPlainString())
    }

    @Test
    fun autoRefreshDisabled_onlyUpdatesOnRequestOrWhenDirectoryIsEmpty() = runTest {
        prefs.setAutoRefreshQuotesEnabled(false)
        seedHolding("2330")
        val svc = service(twse("1500", "1151222"), tpex("400", "1151222"), """{"msgArray":[]}""")
        svc.refreshQuotesSmartly(force = false, now = at1420.withHour(10))
        assertEquals("1500", lastPrice("2330"))
        assertTrue(requestedMisChannels.isEmpty())

        seedDirectory(yesterday, at1420.minusDays(1))
        val afterDirectory = requestCount
        svc.refreshQuotesSmartly(force = false, now = at1420.plusHours(5))
        assertEquals(afterDirectory, requestCount)
        svc.refreshQuotesSmartly(force = true, now = at1420.plusHours(5))
        assertEquals(afterDirectory + 2, requestCount)
    }

    @Test
    fun forcedRefresh_reportsFailedMarketOnlyWhenHoldingsNeedIt() = runTest {
        seedDirectory(yesterday, at1420.minusDays(1))
        seedHolding("6488")
        val twseDown = service("not json", tpex("410", "1151223"))
        twseDown.refreshQuotesSmartly(force = true, now = at1420)
        assertEquals("410", lastPrice("6488"))

        val tpexDown = service(twse("1500", "1151223"), "not json")
        val error = runCatching { tpexDown.refreshQuotesSmartly(force = true, now = at1420) }.exceptionOrNull()
        assertTrue(error is QuoteSyncFailedException)
        assertTrue(error?.message.orEmpty().contains("上櫃"))
        // 成功的市場仍要更新
        assertEquals("1500", lastPrice("2330"))
        assertFalse(tpexDown.refreshState.value.isRefreshing)
    }

    @Test
    fun refreshState_reportsTradingDateOfPrices() = runTest {
        seedDirectory(yesterday.minusDays(1), at1420.minusDays(2))
        val svc = service(twse("1500", "1151222"), tpex("400", "1151222"))
        svc.refreshQuotesSmartly(force = true, now = at1420.plusHours(1))
        assertEquals(yesterday, svc.refreshState.value.quoteDate)
        assertFalse(svc.refreshState.value.isIntradaySource)
    }

    @Test
    fun refreshState_afterProcessRestart_distinguishesIntradayFromClosingPrices() = runTest {
        prefs.setAutoRefreshQuotesEnabled(false)
        suspend fun restoredState() = service("[]", "[]")
            .also { it.refreshQuotesSmartly(force = false, now = at1420) }
            .refreshState.value

        seedDirectory(yesterday, at1420.minusDays(1).withHour(20))
        assertEquals(yesterday, restoredState().quoteDate)
        assertFalse(restoredState().isIntradaySource)

        quoteRepo.upsertQuotes(listOf(quote("2330", "TSE", "1550", today, at1420.withHour(10))))
        assertEquals(today, restoredState().quoteDate)
        assertTrue(restoredState().isIntradaySource)
    }

    @Test
    fun otcWarrants_areNotCachedUnlessInLedger() = runTest {
        seedHolding("734567")
        quoteRepo.upsertQuotes(
            listOf("712345", "734567", "00679B", "6488").map { quote(it, "OTC", "5", yesterday, at1420.minusDays(1)) },
        )
        val rows = listOf("700001", "734567", "00679B", "6488").joinToString(",", prefix = "[", postfix = "]") {
            """{"SecuritiesCompanyCode":"$it","CompanyName":"$it","Close":"6","Change":"1","Date":"1151223"}"""
        }
        service(twse("1500", "1151223"), rows).refreshQuotesSmartly(force = true, now = at1420)

        val otcSymbols = quoteRepo.getSymbolMarkets().filterValues { it == "OTC" }.keys
        assertEquals(setOf("734567", "00679B", "6488"), otcSymbols)
        assertEquals("6", lastPrice("734567"))
    }

    @Test
    fun eveningCatchUp_writesMissingSnapshotOnce() = runTest {
        seedHolding("2330")
        val stale = service(twse("1490", "1151222"), tpex("400", "1151222"))
        assertFalse(stale.writeMissingSnapshots(today))
        assertTrue(snapshotRepo.getAll().isEmpty())

        val svc = service(twse("1500", "1151223"), tpex("400", "1151223"))
        assertTrue(svc.writeMissingSnapshots(today))
        assertEquals(today, snapshotRepo.getAll().single().date)

        val afterFirst = requestCount
        assertFalse(svc.writeMissingSnapshots(today))
        assertEquals(afterFirst, requestCount)
    }

    @Test
    fun exDividendClose_keepsReferencePriceKnownFromIntradayQuote() = runTest {
        seedDirectory(yesterday, at1420.minusDays(1))
        seedHolding("2330")
        val intraday = quote("2330", "TSE", "400", today, at1420.minusMinutes(30)).copy(previousClose = BigDecimal("416.75"))
        quoteRepo.upsertQuotes(listOf(intraday))
        service(twse("397", "1151223", change = "X0.00"), tpex("400", "1151223"))
            .refreshQuotesSmartly(force = false, now = at1420)

        val stored = quoteRepo.getQuoteBySymbol("2330")
        assertEquals("416.75", stored?.previousClose?.toPlainString())
        assertEquals("-19.75", stored?.changeAmount?.toPlainString())
    }

    @Test
    fun exDividendClose_usesOfficialReferenceWhenAppWasNotOpenedIntraday() = runTest {
        seedDirectory(yesterday, at1420.minusDays(1))
        seedHolding("2330")
        seedHolding("6488")
        val exRightsTwse = """{"stat":"OK","fields":["資料日期","股票代號","除權息前收盤價","開盤競價基準"],
            "data":[["115年12月23日","2330","1,510.00","1,500.00"]]}"""
        val exRightsTpex = """{"tables":[{"fields":["除權息日期","代號","開始交易基準價"],
            "data":[["115/12/23","6488","298.00"]]}]}"""
        service(
            twse = twse("1490", "1151223", change = "0.0000"),
            tpex = tpex("295", "1151223", change = "除息 "),
            exRightsTwse = exRightsTwse,
            exRightsTpex = exRightsTpex,
        ).refreshQuotesSmartly(force = false, now = at1420)

        assertEquals(listOf("20261223", "2026/12/23"), requestedExRightsDates)
        val listed = quoteRepo.getQuoteBySymbol("2330")!!
        assertEquals(0, listed.previousClose.compareTo(BigDecimal("1500")))
        assertEquals(0, listed.changeAmount.compareTo(BigDecimal("-10")))
        val otc = quoteRepo.getQuoteBySymbol("6488")!!
        assertEquals(0, otc.previousClose.compareTo(BigDecimal("298")))
        assertEquals(0, otc.changeAmount.compareTo(BigDecimal("-3")))
    }

    @Test
    fun flatClose_replacesManuallyEditedPreviousClose() = runTest {
        seedDirectory(yesterday, at1420.minusDays(1))
        seedHolding("2330")
        history.upsertCloses(listOf(HistoricalClose(symbol = "2330", date = yesterday, close = BigDecimal("100"))))
        val edited = quote("2330", "TSE", "101", today, at1420.minusHours(2)).copy(previousClose = BigDecimal("102"))
        quoteRepo.upsertQuotes(listOf(edited))
        service(twse("100", "1151223", change = "0"), tpex("400", "1151223"))
            .refreshQuotesSmartly(force = false, now = at1420)

        val stored = quoteRepo.getQuoteBySymbol("2330")!!
        assertEquals(0, stored.previousClose.compareTo(BigDecimal("100")))
        assertEquals(0, stored.changeAmount.signum())
    }

    @Test
    fun exRightsParser_rejectsUnexpectedResponses() {
        assertNull(ExRightsReferenceParser.parseTwse("<html>blocked</html>"))
        assertNull(ExRightsReferenceParser.parseTwse("""{"stat":"OK","fields":["代號"],"data":[["2330"]]}"""))
        assertNull(ExRightsReferenceParser.parseTpex("[]"))
        assertEquals(emptyMap<String, BigDecimal>(), ExRightsReferenceParser.parseTwse("""{"stat":"很抱歉，沒有符合條件的資料!"}"""))
        assertEquals(emptyMap<String, BigDecimal>(), ExRightsReferenceParser.parseTpex("""{"tables":[{"fields":[],"data":[]}]}"""))
    }

    @Test
    fun resolveReferencePrice_onlyUsesSameDayQuoteWhenOfficialChangeIsMissing() {
        val official = quote("2330", "TSE", "397", today, at1420)
        fun cached(date: LocalDate?, previousClose: String) =
            quote("2330", "TSE", "400", today, at1420).copy(quoteDate = date, previousClose = BigDecimal(previousClose))

        // 前一天或沒有行情日期的昨收不是今天的參考價
        assertEquals(official, TwseClosingSyncService.resolveReferencePrice(official, null))
        assertEquals(official, TwseClosingSyncService.resolveReferencePrice(official, cached(yesterday, "416.75")))
        assertEquals(official, TwseClosingSyncService.resolveReferencePrice(official, cached(null, "416.75")))
        assertEquals(official, TwseClosingSyncService.resolveReferencePrice(official, cached(today, "0")))

        // 官方有漲跌時以官方為準
        val changed = official.copy(previousClose = BigDecimal("399"), changeAmount = BigDecimal("-2"))
        assertEquals(changed, TwseClosingSyncService.resolveReferencePrice(changed, cached(today, "416.75")))

        // 平盤收盤：漲跌仍為 0
        val flat = TwseClosingSyncService.resolveReferencePrice(official, cached(today, "397"))
        assertEquals(0, flat.changeAmount.signum())
        assertEquals(0, flat.changePercent.signum())
    }
}
