package tw.com.investlife.data.remote

import androidx.compose.runtime.Immutable
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tw.com.investlife.data.history.SnapshotWriteLock
import tw.com.investlife.data.history.writeLiveDailySnapshots
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.DailySnapshotRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotRebuildScheduler
import tw.com.investlife.domain.repository.StockPriceHistoryRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.PledgeRiskNotifier
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class TwseStockDayDto(
    @SerialName("Code") val code: String = "",
    @SerialName("Name") val name: String = "",
    @SerialName("ClosingPrice") val closingPrice: String = "",
    @SerialName("Change") val change: String = "",
    @SerialName("Date") val date: String = "",
)

@Serializable
data class TpexStockDayDto(
    @SerialName("SecuritiesCompanyCode") val code: String = "",
    @SerialName("CompanyName") val name: String = "",
    @SerialName("Close") val close: String = "",
    @SerialName("Change") val change: String = "",
    @SerialName("Date") val date: String = "",
)

@Serializable
data class TwseMisResponseDto(
    val rtcode: String = "",
    val msgArray: List<TwseMisQuoteDto> = emptyList(),
)

@Serializable
data class TwseMisQuoteDto(
    @SerialName("c") val symbol: String = "",
    @SerialName("n") val name: String = "",
    @SerialName("ex") val exchange: String = "",
    @SerialName("z") val lastTradePrice: String = "",
    @SerialName("b") val bestBidPrices: String = "",
    @SerialName("a") val bestAskPrices: String = "",
    @SerialName("y") val previousClose: String = "",
)

@Immutable
data class QuoteRefreshState(
    val isRefreshing: Boolean = false,
    val lastUpdatedEpochMillis: Long? = null,
    val isIntradaySource: Boolean = false,
    val lastErrorMessage: String? = null,
)

data class QuoteSyncOutcome(
    val twseOk: Boolean,
    val tpexOk: Boolean,
    val upsertedCount: Int,
    val apiDataDate: LocalDate? = null,
)

class QuoteSyncFailedException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * 台股報價同步與 DailySnapshot 產生服務：
 * - 盤中（09:00–13:35）及盤後官方收盤公布前（13:35–14:15）抓取持股／質押標的即時價（TWSE MIS 為唯一允許帶入持股代號之端點；Yahoo 備援預設關閉）
 * - 盤後／例假日補抓 TWSE & TPEx OpenAPI 全市場收盤行情與快照
 */
@Singleton
class TwseClosingSyncService private constructor(
    private val httpClient: HttpClient,
    private val accountRepository: AccountRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val stockQuoteRepository: StockQuoteRepository,
    private val dailySnapshotRepository: DailySnapshotRepository,
    private val pledgeRepository: PledgeRepository,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    private val stockPriceHistoryRepository: StockPriceHistoryRepository,
    private val transactionRepository: TransactionRepository,
    private val snapshotInvalidator: SnapshotInvalidator,
    private val snapshotRebuildScheduler: SnapshotRebuildScheduler,
    private val snapshotWriteLock: SnapshotWriteLock,
    private val transactionRunner: DatabaseTransactionRunner,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val onRiskNotify: (suspend (LocalDate) -> Unit)?,
) {
    @Inject
    constructor(
        httpClient: HttpClient,
        accountRepository: AccountRepository,
        inventoryLotRepository: InventoryLotRepository,
        stockSplitRepository: StockSplitRepository,
        stockQuoteRepository: StockQuoteRepository,
        dailySnapshotRepository: DailySnapshotRepository,
        pledgeRepository: PledgeRepository,
        applyStockSplitUseCase: ApplyStockSplitUseCase,
        calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
        pledgeRiskNotifier: PledgeRiskNotifier,
        stockPriceHistoryRepository: StockPriceHistoryRepository,
        transactionRepository: TransactionRepository,
        snapshotInvalidator: SnapshotInvalidator,
        snapshotRebuildScheduler: SnapshotRebuildScheduler,
        snapshotWriteLock: SnapshotWriteLock,
        transactionRunner: DatabaseTransactionRunner,
        userPreferencesRepository: UserPreferencesRepository,
    ) : this(
        httpClient = httpClient,
        accountRepository = accountRepository,
        inventoryLotRepository = inventoryLotRepository,
        stockSplitRepository = stockSplitRepository,
        stockQuoteRepository = stockQuoteRepository,
        dailySnapshotRepository = dailySnapshotRepository,
        pledgeRepository = pledgeRepository,
        applyStockSplitUseCase = applyStockSplitUseCase,
        calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
        stockPriceHistoryRepository = stockPriceHistoryRepository,
        transactionRepository = transactionRepository,
        snapshotInvalidator = snapshotInvalidator,
        snapshotRebuildScheduler = snapshotRebuildScheduler,
        snapshotWriteLock = snapshotWriteLock,
        transactionRunner = transactionRunner,
        userPreferencesRepository = userPreferencesRepository,
        onRiskNotify = { date -> pledgeRiskNotifier.checkAndNotify(date) },
    )

    internal constructor(
        httpClient: HttpClient,
        accountRepository: AccountRepository,
        inventoryLotRepository: InventoryLotRepository,
        stockSplitRepository: StockSplitRepository,
        stockQuoteRepository: StockQuoteRepository,
        dailySnapshotRepository: DailySnapshotRepository,
        pledgeRepository: PledgeRepository,
        applyStockSplitUseCase: ApplyStockSplitUseCase,
        calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
        stockPriceHistoryRepository: StockPriceHistoryRepository,
        transactionRepository: TransactionRepository,
        snapshotInvalidator: SnapshotInvalidator,
        snapshotRebuildScheduler: SnapshotRebuildScheduler,
        snapshotWriteLock: SnapshotWriteLock,
        transactionRunner: DatabaseTransactionRunner,
        userPreferencesRepository: UserPreferencesRepository,
    ) : this(
        httpClient = httpClient,
        accountRepository = accountRepository,
        inventoryLotRepository = inventoryLotRepository,
        stockSplitRepository = stockSplitRepository,
        stockQuoteRepository = stockQuoteRepository,
        dailySnapshotRepository = dailySnapshotRepository,
        pledgeRepository = pledgeRepository,
        applyStockSplitUseCase = applyStockSplitUseCase,
        calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
        stockPriceHistoryRepository = stockPriceHistoryRepository,
        transactionRepository = transactionRepository,
        snapshotInvalidator = snapshotInvalidator,
        snapshotRebuildScheduler = snapshotRebuildScheduler,
        snapshotWriteLock = snapshotWriteLock,
        transactionRunner = transactionRunner,
        userPreferencesRepository = userPreferencesRepository,
        onRiskNotify = null,
    )
    private val syncMutex = Mutex()
    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val _refreshState = MutableStateFlow(QuoteRefreshState())
    val refreshState: StateFlow<QuoteRefreshState> = _refreshState.asStateFlow()

    @Volatile
    private var lastIntradayAttemptMillis: Long = 0L

    @Volatile
    private var lastClosingAttemptMillis: Long = 0L

    /**
     * 若本地報價目錄尚不足 [minCount] 檔（代表尚未完成首次全市場同步），則抓取上市／上櫃收盤行情寫入快取。
     */
    suspend fun ensureMarketDirectoryPopulated(minCount: Int = 200): Int = syncMutex.withLock {
        val cachedCount = stockQuoteRepository.count()
        if (cachedCount < minCount) {
            syncMarketQuotesDirectoryInternal().upsertedCount
        } else {
            0
        }
    }

    /**
     * 抓取上市 (TWSE) 與上櫃 (TPEx) 全市場最新收盤報價寫入本地快取，保留既有手動設定之現金殖利率。
     */
    suspend fun syncMarketQuotesDirectory(): Int = syncMutex.withLock {
        val outcome = syncMarketQuotesDirectoryInternal()
        if (outcome.upsertedCount > 0) {
            _refreshState.value = _refreshState.value.copy(
                lastUpdatedEpochMillis = System.currentTimeMillis(),
                isIntradaySource = false,
                lastErrorMessage = null,
            )
        }
        outcome.upsertedCount
    }

    /**
     * 依台灣交易時間與快取新鮮度智慧刷新報價：
     * - 快取不足 200 檔時先同步全市場目錄；
     * - 平日 09:00–14:15：抓追蹤標的即時價（TWSE MIS 主源 + Yahoo 備援）；
     * - 其餘時段：快取早於最近交易日 14:15 或手動強制刷新時，抓取官方全市場收盤價。
     */
    suspend fun refreshQuotesSmartly(
        force: Boolean = false,
        now: ZonedDateTime = ZonedDateTime.now(WorkScheduler.TAIPEI_ZONE),
    ): Int = syncMutex.withLock {
        val nowMillis = now.toInstant().toEpochMilli()
        val cachedCount = stockQuoteRepository.count()
        val cachedMaxMillis = stockQuoteRepository.maxUpdatedAt()?.takeIf { it > 0L }
        if (_refreshState.value.lastUpdatedEpochMillis == null && cachedMaxMillis != null) {
            _refreshState.value = _refreshState.value.copy(lastUpdatedEpochMillis = cachedMaxMillis)
        }

        _refreshState.value = _refreshState.value.copy(isRefreshing = true)
        var shouldResetRefreshing = true
        return@withLock try {
            if (cachedCount < 200) {
                val initOutcome = syncMarketQuotesDirectoryInternal()
                lastClosingAttemptMillis = nowMillis
                if (initOutcome.upsertedCount > 0) {
                    _refreshState.value = _refreshState.value.copy(
                        isRefreshing = false,
                        lastUpdatedEpochMillis = System.currentTimeMillis(),
                        isIntradaySource = false,
                        lastErrorMessage = null,
                    )
                    shouldResetRefreshing = false
                }
            }

            val trackedSymbols = collectTrackedSymbols()
            val inIntradayWindow = isTaiwanMarketIntraday(now) || isPostClosePreOfficialWindow(now)

            if (inIntradayWindow && trackedSymbols.isNotEmpty()) {
                if (!force && nowMillis - lastIntradayAttemptMillis < INTRADAY_THROTTLE_MS) {
                    return@withLock 0
                }
                lastIntradayAttemptMillis = nowMillis
                val count = syncIntradayTrackedQuotesInternal(trackedSymbols)
                if (count > 0) {
                    _refreshState.value = _refreshState.value.copy(
                        isRefreshing = false,
                        lastUpdatedEpochMillis = System.currentTimeMillis(),
                        isIntradaySource = true,
                        lastErrorMessage = null,
                    )
                    shouldResetRefreshing = false
                } else if (force) {
                    val err = "盤中即時報價同步失敗，請稍後再試"
                    _refreshState.value = _refreshState.value.copy(
                        isRefreshing = false,
                        lastErrorMessage = err,
                    )
                    shouldResetRefreshing = false
                    throw QuoteSyncFailedException(err)
                }
                count
            } else {
                val expectedClosingMillis = latestExpectedClosingReleaseEpochMillis(now)
                val latestCachedAfterInit = stockQuoteRepository.maxUpdatedAt() ?: 0L
                val isStale = latestCachedAfterInit < expectedClosingMillis
                val throttleElapsed = nowMillis - lastClosingAttemptMillis >= CLOSING_THROTTLE_MS

                if (!force && (!isStale || !throttleElapsed)) {
                    return@withLock 0
                }
                lastClosingAttemptMillis = nowMillis
                val outcome = syncMarketQuotesDirectoryInternal()
                if (outcome.upsertedCount > 0) {
                    _refreshState.value = _refreshState.value.copy(
                        isRefreshing = false,
                        lastUpdatedEpochMillis = System.currentTimeMillis(),
                        isIntradaySource = false,
                        lastErrorMessage = null,
                    )
                    shouldResetRefreshing = false
                } else if (force) {
                    val err = "收盤報價同步失敗，請檢查網路連線"
                    _refreshState.value = _refreshState.value.copy(
                        isRefreshing = false,
                        lastErrorMessage = err,
                    )
                    shouldResetRefreshing = false
                    throw QuoteSyncFailedException(err)
                }
                outcome.upsertedCount
            }
        } finally {
            if (shouldResetRefreshing) {
                _refreshState.value = _refreshState.value.copy(isRefreshing = false)
            }
        }
    }

    suspend fun syncClosingPricesAndWriteSnapshots(
        valuationDate: LocalDate = WorkScheduler.resolveValuationTradingDate(),
        isFinalAttempt: Boolean = false,
        today: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
    ): Int {
        val outcome = syncMutex.withLock {
            syncMarketQuotesDirectoryInternal(expectedTradingDate = valuationDate)
        }
        return processOutcomeAndWriteSnapshots(
            outcome = outcome,
            valuationDate = valuationDate,
            isFinalAttempt = isFinalAttempt,
            today = today,
            accountRepository = accountRepository,
            stockQuoteRepository = stockQuoteRepository,
            dailySnapshotRepository = dailySnapshotRepository,
            calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
            stockPriceHistoryRepository = stockPriceHistoryRepository,
            trackedSymbols = { collectTrackedSymbols() },
            symbolsTradedAfter = { afterDate -> transactionRepository.getSymbolsTradedAfter(afterDate) },
            snapshotInvalidator = snapshotInvalidator,
            snapshotWriteLock = snapshotWriteLock,
            transactionRunner = transactionRunner,
            onQuotesUpdated = {
                _refreshState.value = _refreshState.value.copy(
                    lastUpdatedEpochMillis = System.currentTimeMillis(),
                    isIntradaySource = false,
                    lastErrorMessage = null,
                )
            },
            onSnapshotsWritten = { date ->
                onRiskNotify?.invoke(date)
            },
            onDirtyAfterTodayWrite = {
                snapshotRebuildScheduler.scheduleImmediate(keepExisting = true)
            },
        )
    }

    private suspend fun collectTrackedSymbols(): List<String> {
        val lotSymbols = inventoryLotRepository.observeAllOpenLots()
            .first()
            .asSequence()
            .filter { it.remainingShares > BigDecimal.ZERO }
            .map { it.stockSymbol.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .toSet()

        val activeLoanIds = pledgeRepository.getAllLoans()
            .asSequence()
            .filter { it.status == PledgeLoanStatus.ACTIVE }
            .map { it.id }
            .toSet()
        val pledgeSymbols = if (activeLoanIds.isEmpty()) {
            emptySet()
        } else {
            pledgeRepository.getAllCollaterals()
                .asSequence()
                .filter { it.loanId in activeLoanIds && it.releasedDate == null }
                .map { it.stockSymbol.trim().uppercase() }
                .filter { it.isNotEmpty() }
                .toSet()
        }

        return (lotSymbols + pledgeSymbols).sorted()
    }

    private suspend fun syncIntradayTrackedQuotesInternal(symbols: List<String>): Int {
        if (symbols.isEmpty()) return 0
        val existingBySymbol = stockQuoteRepository.observeAllQuotes()
            .first()
            .associateBy { it.symbol.trim().uppercase() }

        val updatedMap = linkedMapOf<String, StockQuote>()
        val nowMillis = System.currentTimeMillis()

        // 1. 主源：TWSE MIS 批次查詢（每批最多 25 檔）
        symbols.chunked(MIS_BATCH_SIZE).forEach { batch ->
            val channels = batch.map { sym ->
                val marketPrefix = if (existingBySymbol[sym]?.market.equals("OTC", ignoreCase = true)) {
                    "otc"
                } else {
                    "tse"
                }
                "${marketPrefix}_${sym}.tw"
            }
            val parsedBatch = fetchIntradayFromTwseMis(channels, existingBySymbol, nowMillis)
            parsedBatch.forEach { quote -> updatedMap[quote.symbol] = quote }

            // 漏失標的自動嘗試另一市場前綴（例如誤判為 TSE 的上櫃股）
            val missingInBatch = batch.filter { it !in parsedBatch.map { q -> q.symbol }.toSet() }
            if (missingInBatch.isNotEmpty()) {
                val altChannels = missingInBatch.map { sym ->
                    val altPrefix = if (existingBySymbol[sym]?.market.equals("OTC", ignoreCase = true)) {
                        "tse"
                    } else {
                        "otc"
                    }
                    "${altPrefix}_${sym}.tw"
                }
                fetchIntradayFromTwseMis(altChannels, existingBySymbol, nowMillis)
                    .forEach { quote -> updatedMap[quote.symbol] = quote }
            }
        }

        // 2. 備援：僅在使用者顯式開啟設定開關時，才對 MIS 漏失標的查詢 Yahoo Finance（會送出持股代號）
        val yahooEnabled = userPreferencesRepository.getSnapshot().yahooFallbackEnabled
        if (yahooEnabled) {
            val unresolved = symbols.filter { it !in updatedMap }
            for (sym in unresolved) {
                val fallback = fetchSingleFromYahooFallback(sym, existingBySymbol[sym], nowMillis)
                if (fallback != null) {
                    updatedMap[sym] = fallback
                }
            }
        }

        if (updatedMap.isEmpty()) return 0
        stockQuoteRepository.upsertQuotes(updatedMap.values.toList())
        return updatedMap.size
    }

    private suspend fun fetchIntradayFromTwseMis(
        channels: List<String>,
        existingBySymbol: Map<String, StockQuote>,
        updatedAt: Long,
    ): List<StockQuote> {
        if (channels.isEmpty()) return emptyList()
        val exChParam = channels.joinToString("|")
        val rawBody = runSuspendCatching {
            httpClient.get("https://mis.twse.com.tw/stock/api/getStockInfo.jsp?ex_ch=$exChParam&json=1&delay=0") {
                header("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                header("Referer", "https://mis.twse.com.tw/stock/fibest.jsp")
            }.bodyAsText()
        }.getOrNull() ?: return emptyList()

        val dto = runCatching { lenientJson.decodeFromString<TwseMisResponseDto>(rawBody) }.getOrNull()
            ?: return emptyList()

        return dto.msgArray.mapNotNull { item ->
            val sym = item.symbol.trim().uppercase()
            if (sym.isEmpty()) return@mapNotNull null
            val existing = existingBySymbol[sym]
            val lastPrice = selectIntradayPrice(
                lastTrade = item.lastTradePrice,
                bestBids = item.bestBidPrices,
                bestAsks = item.bestAskPrices,
                prevClose = item.previousClose,
            ) ?: return@mapNotNull null

            val prevClose = parseDecimalOrNull(item.previousClose)?.takeIf { it > BigDecimal.ZERO }
                ?: existing?.previousClose?.takeIf { it > BigDecimal.ZERO }
                ?: lastPrice
            val changeAmount = lastPrice.subtract(prevClose)
            val changePercent = if (prevClose > BigDecimal.ZERO) {
                changeAmount.multiply(FinancialConstants.HUNDRED)
                    .divide(prevClose, 2, RoundingMode.HALF_UP)
            } else {
                BigDecimal.ZERO
            }
            val market = when {
                item.exchange.equals("otc", ignoreCase = true) -> "OTC"
                item.exchange.equals("tse", ignoreCase = true) -> "TSE"
                !existing?.market.isNullOrBlank() -> existing!!.market
                else -> "TSE"
            }

            StockQuote(
                symbol = sym,
                name = item.name.trim().ifBlank { existing?.name ?: sym },
                market = market,
                lastPrice = lastPrice,
                previousClose = prevClose,
                changeAmount = changeAmount,
                changePercent = changePercent,
                dividendYieldPercent = existing?.dividendYieldPercent ?: BigDecimal.ZERO,
                updatedAtEpochMillis = updatedAt,
            )
        }
    }

    private suspend fun fetchSingleFromYahooFallback(
        symbol: String,
        existing: StockQuote?,
        updatedAt: Long,
    ): StockQuote? {
        val suffixes = if (existing?.market.equals("OTC", ignoreCase = true)) {
            listOf("TWO", "TW")
        } else {
            listOf("TW", "TWO")
        }

        for (suffix in suffixes) {
            val rawBody = runSuspendCatching {
                httpClient.get("https://query1.finance.yahoo.com/v8/finance/chart/$symbol.$suffix?interval=1d&range=1d") {
                    header("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                }.bodyAsText()
            }.getOrNull() ?: continue

            val parsed = runCatching {
                val root = lenientJson.parseToJsonElement(rawBody).jsonObject
                val meta: JsonObject = root["chart"]?.jsonObject
                    ?.get("result")?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("meta")?.jsonObject
                    ?: return@runCatching null

                val rawLast = meta["regularMarketPrice"]?.jsonPrimitive?.content ?: return@runCatching null
                val rawPrev = meta["chartPreviousClose"]?.jsonPrimitive?.content
                    ?: meta["previousClose"]?.jsonPrimitive?.content
                val lastPrice = parseDecimalOrNull(rawLast)?.takeIf { it > BigDecimal.ZERO }
                    ?: return@runCatching null
                val prevClose = rawPrev?.let { parseDecimalOrNull(it) }?.takeIf { it > BigDecimal.ZERO }
                    ?: existing?.previousClose?.takeIf { it > BigDecimal.ZERO }
                    ?: lastPrice
                val changeAmount = lastPrice.subtract(prevClose)
                val changePercent = if (prevClose > BigDecimal.ZERO) {
                    changeAmount.multiply(FinancialConstants.HUNDRED)
                        .divide(prevClose, 2, RoundingMode.HALF_UP)
                } else {
                    BigDecimal.ZERO
                }
                StockQuote(
                    symbol = symbol,
                    name = existing?.name?.ifBlank { symbol } ?: symbol,
                    market = if (suffix == "TWO") "OTC" else (existing?.market?.ifBlank { "TSE" } ?: "TSE"),
                    lastPrice = lastPrice,
                    previousClose = prevClose,
                    changeAmount = changeAmount,
                    changePercent = changePercent,
                    dividendYieldPercent = existing?.dividendYieldPercent ?: BigDecimal.ZERO,
                    updatedAtEpochMillis = updatedAt,
                )
            }.getOrNull()

            if (parsed != null) return parsed
        }
        return null
    }

    private suspend fun syncMarketQuotesDirectoryInternal(
        expectedTradingDate: LocalDate? = null,
    ): QuoteSyncOutcome {
        val nowMillis = System.currentTimeMillis()
        val quotesToUpsert = mutableListOf<StockQuote>()
        var twseOk = false
        var tpexOk = false
        var apiDataDate: LocalDate? = null

        // 1. 抓取上市 (TWSE) 收盤行情
        runSuspendCatching {
            httpClient.get("https://openapi.twse.com.tw/v1/exchangeReport/STOCK_DAY_ALL")
                .body<List<TwseStockDayDto>>()
        }.onSuccess { list ->
            twseOk = true
            list.forEach { dto ->
                if (apiDataDate == null) apiDataDate = parseApiDate(dto.date)
                parseQuote(
                    symbol = dto.code,
                    name = dto.name,
                    market = "TSE",
                    rawPrice = dto.closingPrice,
                    rawChange = dto.change,
                    updatedAt = nowMillis,
                )?.let(quotesToUpsert::add)
            }
        }

        // 2. 抓取上櫃 (TPEx) 收盤行情
        runSuspendCatching {
            httpClient.get("https://www.tpex.org.tw/openapi/v1/tpex_mainboard_daily_close_quotes")
                .body<List<TpexStockDayDto>>()
        }.onSuccess { list ->
            tpexOk = true
            list.forEach { dto ->
                if (apiDataDate == null) apiDataDate = parseApiDate(dto.date)
                parseQuote(
                    symbol = dto.code,
                    name = dto.name,
                    market = "OTC",
                    rawPrice = dto.close,
                    rawChange = dto.change,
                    updatedAt = nowMillis,
                )?.let(quotesToUpsert::add)
            }
        }

        if (quotesToUpsert.isEmpty()) {
            return QuoteSyncOutcome(
                twseOk = twseOk,
                tpexOk = tpexOk,
                upsertedCount = 0,
                apiDataDate = apiDataDate,
            )
        }

        val existingQuotes = stockQuoteRepository.observeAllQuotes().first()
        if (shouldSkipQuoteCacheOverwrite(existingQuotes.size, apiDataDate, expectedTradingDate)) {
            return QuoteSyncOutcome(
                twseOk = twseOk,
                tpexOk = tpexOk,
                upsertedCount = 0,
                apiDataDate = apiDataDate,
            )
        }
        val existingBySymbol = existingQuotes.associateBy { it.symbol }

        val mergedQuotes = quotesToUpsert.map { incoming ->
            val existingYield = existingBySymbol[incoming.symbol]?.dividendYieldPercent
            if (existingYield != null && existingYield > BigDecimal.ZERO) {
                incoming.copy(dividendYieldPercent = existingYield)
            } else {
                incoming
            }
        }

        stockQuoteRepository.upsertQuotes(mergedQuotes)
        return QuoteSyncOutcome(
            twseOk = twseOk,
            tpexOk = tpexOk,
            upsertedCount = mergedQuotes.size,
            apiDataDate = apiDataDate,
        )
    }

    internal fun parseApiDate(rawDate: String): LocalDate? {
        val digits = rawDate.trim().filter { it.isDigit() }
        return when (digits.length) {
            8 -> runCatching {
                LocalDate.of(
                    digits.substring(0, 4).toInt(),
                    digits.substring(4, 6).toInt(),
                    digits.substring(6, 8).toInt(),
                )
            }.getOrNull()
            7 -> runCatching {
                val rocYear = digits.substring(0, 3).toInt()
                LocalDate.of(
                    rocYear + 1911,
                    digits.substring(3, 5).toInt(),
                    digits.substring(5, 7).toInt(),
                )
            }.getOrNull()
            else -> null
        }
    }

    private fun parseQuote(
        symbol: String,
        name: String,
        market: String,
        rawPrice: String,
        rawChange: String,
        updatedAt: Long,
    ): StockQuote? {
        val cleanSymbol = symbol.trim()
        val price = parseDecimalOrNull(rawPrice) ?: return null
        if (cleanSymbol.isEmpty() || price <= BigDecimal.ZERO) return null

        val change = parseDecimalOrNull(rawChange) ?: BigDecimal.ZERO
        val prevClose = price.subtract(change).max(BigDecimal.ZERO)
        val changePercent = if (prevClose > BigDecimal.ZERO) {
            change.multiply(FinancialConstants.HUNDRED)
                .divide(prevClose, 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }

        return StockQuote(
            symbol = cleanSymbol,
            name = name.trim(),
            market = market,
            lastPrice = price,
            previousClose = prevClose,
            changeAmount = change,
            changePercent = changePercent,
            updatedAtEpochMillis = updatedAt,
        )
    }

    companion object {
        private const val MIS_BATCH_SIZE = 25
        private const val INTRADAY_THROTTLE_MS = 45_000L
        private const val CLOSING_THROTTLE_MS = 180_000L

        private val MARKET_OPEN = LocalTime.of(9, 0)
        private val INTRADAY_END = LocalTime.of(13, 35)
        private val OFFICIAL_CLOSING_RELEASE = LocalTime.of(14, 15)

        fun isTaiwanMarketIntraday(now: ZonedDateTime): Boolean {
            val zoned = now.withZoneSameInstant(WorkScheduler.TAIPEI_ZONE)
            val dow = zoned.dayOfWeek
            if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) return false
            val t = zoned.toLocalTime()
            return !t.isBefore(MARKET_OPEN) && !t.isAfter(INTRADAY_END)
        }

        fun isPostClosePreOfficialWindow(now: ZonedDateTime): Boolean {
            val zoned = now.withZoneSameInstant(WorkScheduler.TAIPEI_ZONE)
            val dow = zoned.dayOfWeek
            if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) return false
            val t = zoned.toLocalTime()
            return t.isAfter(INTRADAY_END) && t.isBefore(OFFICIAL_CLOSING_RELEASE)
        }

        fun latestExpectedClosingReleaseEpochMillis(now: ZonedDateTime): Long {
            val zoned = now.withZoneSameInstant(WorkScheduler.TAIPEI_ZONE)
            var candidateDate = zoned.toLocalDate()
            if (candidateDate.dayOfWeek in setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY) &&
                zoned.toLocalTime().isBefore(OFFICIAL_CLOSING_RELEASE)
            ) {
                candidateDate = candidateDate.minusDays(1)
            }
            while (candidateDate.dayOfWeek == DayOfWeek.SATURDAY || candidateDate.dayOfWeek == DayOfWeek.SUNDAY) {
                candidateDate = candidateDate.minusDays(1)
            }
            return candidateDate.atTime(OFFICIAL_CLOSING_RELEASE)
                .atZone(WorkScheduler.TAIPEI_ZONE)
                .toInstant()
                .toEpochMilli()
        }

        fun selectIntradayPrice(
            lastTrade: String,
            bestBids: String,
            bestAsks: String,
            prevClose: String,
        ): BigDecimal? {
            parseDecimalOrNull(lastTrade)?.takeIf { it > BigDecimal.ZERO }?.let { return it }
            firstOrderBookLevel(bestBids)?.let { return it }
            firstOrderBookLevel(bestAsks)?.let { return it }
            parseDecimalOrNull(prevClose)?.takeIf { it > BigDecimal.ZERO }?.let { return it }
            return null
        }

        private fun firstOrderBookLevel(rawLevels: String): BigDecimal? {
            if (rawLevels.isBlank()) return null
            for (token in rawLevels.split('_')) {
                val parsed = parseDecimalOrNull(token)
                if (parsed != null && parsed > BigDecimal.ZERO) return parsed
            }
            return null
        }

        internal fun parseDecimalOrNull(raw: String): BigDecimal? {
            val cleaned = raw.trim().replace(",", "").replace("+", "")
            if (cleaned.isEmpty() || cleaned == "-" || cleaned == "--" || cleaned == "---") {
                return null
            }
            return runCatching { BigDecimal(cleaned) }.getOrNull()
        }

        internal fun shouldSkipQuoteCacheOverwrite(
            existingQuoteCount: Int,
            apiDataDate: LocalDate?,
            expectedTradingDate: LocalDate?,
        ): Boolean =
            existingQuoteCount >= 200 &&
                expectedTradingDate != null &&
                apiDataDate != null &&
                apiDataDate.isBefore(expectedTradingDate)

        internal suspend fun processOutcomeAndWriteSnapshots(
            outcome: QuoteSyncOutcome,
            valuationDate: LocalDate,
            isFinalAttempt: Boolean,
            today: LocalDate,
            accountRepository: AccountRepository,
            stockQuoteRepository: StockQuoteRepository,
            dailySnapshotRepository: DailySnapshotRepository,
            calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
            stockPriceHistoryRepository: StockPriceHistoryRepository? = null,
            trackedSymbols: suspend () -> Collection<String> = { emptyList() },
            symbolsTradedAfter: suspend (LocalDate) -> Collection<String> = { emptyList() },
            snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
            snapshotWriteLock: SnapshotWriteLock? = null,
            transactionRunner: DatabaseTransactionRunner? = null,
            onQuotesUpdated: () -> Unit = {},
            onSnapshotsWritten: suspend (LocalDate) -> Unit = {},
            onDirtyAfterTodayWrite: () -> Unit = {},
        ): Int {
            if (!outcome.twseOk || !outcome.tpexOk) {
                throw QuoteSyncFailedException(
                    "收盤報價同步未完整成功 (TWSE=${outcome.twseOk}, TPEx=${outcome.tpexOk})，已略過快照寫入",
                )
            }
            if (outcome.upsertedCount > 0) {
                onQuotesUpdated()
            }

            if (outcome.apiDataDate != null && outcome.apiDataDate.isBefore(valuationDate)) {
                if (!isFinalAttempt) {
                    throw QuoteSyncFailedException(
                        "收盤報價尚未更新至 $valuationDate（API 日期仍為 ${outcome.apiDataDate}），等待重試",
                    )
                }
                // 最後一次重試資料仍未更新，判定為休市日並結束本次工作
                return outcome.upsertedCount
            }

            suspend fun persistHistoryCloses(closeDate: LocalDate, rawSymbols: Collection<String>) {
                if (stockPriceHistoryRepository == null) return
                runSuspendCatching {
                    val symbols = rawSymbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
                    if (symbols.isNotEmpty()) {
                        val quotesBySymbol = stockQuoteRepository.observeAllQuotes()
                            .first()
                            .associateBy { it.symbol.trim().uppercase() }
                        val closes = symbols.mapNotNull { symbol ->
                            quotesBySymbol[symbol]?.lastPrice
                                ?.takeIf { it.signum() > 0 }
                                ?.let { HistoricalClose(symbol = symbol, date = closeDate, close = it) }
                        }
                        stockPriceHistoryRepository.upsertCloses(closes)
                    }
                }
            }

            // 估值日不是今天：一律不用現有庫存寫快照，改存逐日收盤價並標記失效交給重算服務處理
            if (valuationDate != today) {
                val closeDate = outcome.apiDataDate
                if (closeDate == valuationDate) {
                    val symbols = trackedSymbols() + symbolsTradedAfter(valuationDate)
                    persistHistoryCloses(closeDate, symbols)
                }
                snapshotInvalidator.markDirty(valuationDate)
                return outcome.upsertedCount
            }

            // 收盤資料已更新：把持股（含質押擔保）當日收盤價寫入逐日收盤價表，供趨勢圖與回補長期使用。
            // 以 API 資料日期為準；寫入失敗不影響快照。
            val closeDate = outcome.apiDataDate
            if (closeDate != null) {
                persistHistoryCloses(closeDate, trackedSymbols())
            }

            val writeAction: suspend () -> Boolean = {
                writeLiveDailySnapshots(
                    valuationDate = valuationDate,
                    accountRepository = accountRepository,
                    stockQuoteRepository = stockQuoteRepository,
                    dailySnapshotRepository = dailySnapshotRepository,
                    calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
                    transactionRunner = transactionRunner,
                )
            }
            val written = if (snapshotWriteLock != null) {
                snapshotWriteLock.withLock { writeAction() }
            } else {
                writeAction()
            }
            if (written) {
                onSnapshotsWritten(valuationDate)
            }
            if (snapshotInvalidator.peek() != null) {
                onDirtyAfterTodayWrite()
            }
            return outcome.upsertedCount
        }
    }
}
