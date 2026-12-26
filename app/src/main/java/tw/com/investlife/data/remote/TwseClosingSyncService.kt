package tw.com.investlife.data.remote

import androidx.compose.runtime.Immutable
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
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
    @SerialName("trade") val lastTrade: JsonElement? = null,
    @SerialName("y") val previousClose: String = "",
    @SerialName("d") val tradeDate: String = "",
) {
    /** 最近一次揭示沒有成交時 [lastTradePrice] 為「-」，實際的最近成交價仍在 `trade.z` */
    val lastTradeDetailPrice: String
        get() = ((lastTrade as? JsonObject)?.get("z") as? JsonPrimitive)?.contentOrNull.orEmpty()
}

/**
 * @property lastUpdatedEpochMillis 寫入報價的時間，不代表價格是當天的
 * @property quoteDate 報價中最新的行情日期
 */
@Immutable
data class QuoteRefreshState(
    val isRefreshing: Boolean = false,
    val lastUpdatedEpochMillis: Long? = null,
    val isIntradaySource: Boolean = false,
    val quoteDate: LocalDate? = null,
)

/**
 * @property apiDataDate 上市與上櫃資料日期中較新者
 * @property laggingMarkets 尚未取得 [apiDataDate] 收盤價的市場代碼：資料日期較舊，或下載失敗
 * @property officialCloses 以股票代號為鍵的官方收盤價，日期為該市場自己的資料日期
 * @property symbolsWithoutClose 官方清單中當日沒有收盤價的標的（暫停交易或沒有成交）
 */
data class QuoteSyncOutcome(
    val twseOk: Boolean,
    val tpexOk: Boolean,
    val upsertedCount: Int,
    val apiDataDate: LocalDate? = null,
    val laggingMarkets: Set<String> = emptySet(),
    val officialCloses: Map<String, HistoricalClose> = emptyMap(),
    val symbolsWithoutClose: Set<String> = emptySet(),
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

    @Volatile
    private var closingRetryIntervalMillis: Long = CLOSING_THROTTLE_MS

    /**
     * 依台灣交易時間與快取新鮮度智慧刷新報價：
     * - 快取不足 [MIN_DIRECTORY_SIZE] 檔時先同步全市場目錄；
     * - 使用者關閉自動更新股價時，非 [force] 的呼叫到此為止；
     * - 平日 09:00–14:15：抓追蹤標的即時價（TWSE MIS 主源 + Yahoo 備援）；
     * - 其餘時段：快取早於最近交易日 14:15 或手動強制刷新時，抓取官方全市場收盤價。
     */
    suspend fun refreshQuotesSmartly(
        force: Boolean = false,
        now: ZonedDateTime = ZonedDateTime.now(WorkScheduler.TAIPEI_ZONE),
    ): Int = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            try {
                refreshQuotesLocked(force, now)
            } finally {
                _refreshState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    private suspend fun refreshQuotesLocked(force: Boolean, now: ZonedDateTime): Int {
        val nowMillis = now.toInstant().toEpochMilli()
        val cachedMaxMillis = stockQuoteRepository.maxUpdatedAt()?.takeIf { it > 0L }
        if (_refreshState.value.lastUpdatedEpochMillis == null && cachedMaxMillis != null) {
            // 程序重啟後，由寫入時間判斷快取的是盤中價還是收盤價
            val releasedAt = stockQuoteRepository.maxQuoteDate()?.let(::closingReleaseEpochMillis)
            publishUpdated(cachedMaxMillis, isIntraday = releasedAt != null && cachedMaxMillis < releasedAt)
        }

        if (stockQuoteRepository.count() < MIN_DIRECTORY_SIZE) {
            val initOutcome = attemptClosingSync(nowMillis)
            if (initOutcome.upsertedCount > 0) {
                publishUpdated(System.currentTimeMillis(), isIntraday = false)
            }
        }
        if (!force && !userPreferencesRepository.getSnapshot().autoRefreshQuotesEnabled) return 0

        val trackedSymbols = collectIntradaySymbols()
        val inIntradayWindow = isTaiwanMarketIntraday(now) || isPostClosePreOfficialWindow(now)

        if (inIntradayWindow && trackedSymbols.isNotEmpty()) {
            if (!force && nowMillis - lastIntradayAttemptMillis < INTRADAY_THROTTLE_MS) return 0
            lastIntradayAttemptMillis = nowMillis
            _refreshState.update { it.copy(isRefreshing = true) }
            val count = syncIntradayTrackedQuotesInternal(trackedSymbols, now)
            if (count > 0) {
                publishUpdated(System.currentTimeMillis(), isIntraday = true)
            } else if (force) {
                throw QuoteSyncFailedException("盤中即時報價同步失敗，請稍後再試")
            }
            return count
        }

        val isStale = !isOfficialCloseCached(now)
        // 程序重啟後記憶體中沒有上次嘗試時間，改以公布時間後最近一次寫入快取的時間判斷
        val throttleElapsed = if (lastClosingAttemptMillis == 0L) {
            val syncedRecently = cachedMaxMillis != null &&
                cachedMaxMillis >= latestExpectedClosingReleaseEpochMillis(now) &&
                nowMillis - cachedMaxMillis in 0 until CLOSING_PENDING_RETRY_MS
            !syncedRecently
        } else {
            nowMillis - lastClosingAttemptMillis >= closingRetryIntervalMillis
        }
        if (!force && (!isStale || !throttleElapsed)) return 0

        val outcome = attemptClosingSync(nowMillis)
        if (outcome.upsertedCount > 0) {
            // 官方尚未公布當日收盤時，持股仍保留盤中價，來源標示不變
            val keepsIntradayPrices = _refreshState.value.isIntradaySource && !isOfficialCloseCached(now)
            publishUpdated(System.currentTimeMillis(), isIntraday = keepsIntradayPrices)
        }
        if (force) {
            closingFailureMessage(outcome, trackedSymbols)?.let { throw QuoteSyncFailedException(it) }
        }
        return outcome.upsertedCount
    }

    private suspend fun publishUpdated(updatedAtEpochMillis: Long, isIntraday: Boolean) {
        val quoteDate = stockQuoteRepository.maxQuoteDate()
        _refreshState.update {
            it.copy(
                lastUpdatedEpochMillis = updatedAtEpochMillis,
                isIntradaySource = isIntraday,
                quoteDate = quoteDate,
            )
        }
    }

    /** 只有一個市場下載失敗時，用得到那個市場的標的仍是舊價格，須讓使用者知道；沒有失敗或不受影響則為 null */
    private suspend fun closingFailureMessage(outcome: QuoteSyncOutcome, trackedSymbols: List<String>): String? {
        if (!outcome.twseOk && !outcome.tpexOk) return "收盤報價同步失敗，請檢查網路連線"
        val failedMarket = when {
            !outcome.twseOk -> MARKET_TSE
            !outcome.tpexOk -> MARKET_OTC
            else -> return null
        }
        if (stockQuoteRepository.getBySymbols(trackedSymbols).none { it.market == failedMarket }) return null
        return if (failedMarket == MARKET_TSE) {
            "上市股票的收盤價沒有更新成功，請稍後再試"
        } else {
            "上櫃股票的收盤價沒有更新成功，請稍後再試"
        }
    }

    private suspend fun attemptClosingSync(nowMillis: Long): QuoteSyncOutcome {
        lastClosingAttemptMillis = nowMillis
        _refreshState.update { it.copy(isRefreshing = true) }
        val outcome = syncMarketQuotesDirectoryInternal(nowMillis)
        // 兩個來源都正常但當日收盤尚未公布（或休市）時拉長間隔，避免反覆下載全市場資料
        closingRetryIntervalMillis = if (outcome.twseOk && outcome.tpexOk) {
            CLOSING_PENDING_RETRY_MS
        } else {
            CLOSING_THROTTLE_MS
        }
        // 每日工作的重試次數有限；較晚才公布的收盤價要在這裡存下，隔天來源就只剩新的資料
        persistOfficialCloses(
            outcome = outcome,
            today = Instant.ofEpochMilli(nowMillis).atZone(WorkScheduler.TAIPEI_ZONE).toLocalDate(),
            heldSymbols = collectTrackedSymbols(),
            otherSymbols = emptyList(),
            accountRepository = accountRepository,
            dailySnapshotRepository = dailySnapshotRepository,
            stockPriceHistoryRepository = stockPriceHistoryRepository,
            snapshotInvalidator = snapshotInvalidator,
            onDirty = { snapshotRebuildScheduler.scheduleImmediate(keepExisting = true) },
        )
        return outcome
    }

    /** 上市與上櫃是否都已寫入最近一個交易日的官方收盤價 */
    private suspend fun isOfficialCloseCached(now: ZonedDateTime): Boolean =
        stockQuoteRepository.getMarketsUpdatedForClose(
            tradingDate = latestExpectedClosingDate(now),
            releasedAtEpochMillis = latestExpectedClosingReleaseEpochMillis(now),
            minQuoteCount = OFFICIAL_CLOSE_MIN_QUOTES,
        ).containsAll(OFFICIAL_MARKETS)

    /** [additionalSymbols]：未持有但仍需要當日收盤價的標的，例如自動定期定額首次買進的股票 */
    suspend fun syncClosingPricesAndWriteSnapshots(
        valuationDate: LocalDate = WorkScheduler.resolveValuationTradingDate(),
        isFinalAttempt: Boolean = false,
        today: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
        additionalSymbols: Collection<String> = emptyList(),
    ): Int = withContext(Dispatchers.IO) {
        val outcome = syncMutex.withLock {
            syncMarketQuotesDirectoryInternal()
        }
        processOutcomeAndWriteSnapshots(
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
            additionalSymbols = additionalSymbols.map { it.trim().uppercase() },
            symbolsTradedAfter = { afterDate -> transactionRepository.getSymbolsTradedAfter(afterDate) },
            snapshotInvalidator = snapshotInvalidator,
            snapshotWriteLock = snapshotWriteLock,
            transactionRunner = transactionRunner,
            onQuotesUpdated = { publishUpdated(System.currentTimeMillis(), isIntraday = false) },
            onSnapshotsWritten = { date ->
                onRiskNotify?.invoke(date)
            },
            onDirtyAfterTodayWrite = {
                snapshotRebuildScheduler.scheduleImmediate(keepExisting = true)
            },
        )
    }

    /**
     * 官方收盤資料有時晚於每日工作最後一次重試（約 16:15）才公布，當天就沒有市值快照與維持率檢查；
     * 供傍晚的工作再補一次。已有當日快照時不重複下載與通知。
     *
     * @return 是否補上了當日快照
     */
    suspend fun writeMissingSnapshots(
        valuationDate: LocalDate,
        additionalSymbols: Collection<String> = emptyList(),
    ): Boolean {
        suspend fun hasSnapshot() = dailySnapshotRepository.getDatesInRange(valuationDate, valuationDate).isNotEmpty()
        if (hasSnapshot() || accountRepository.getAllAccounts().isEmpty()) return false
        syncClosingPricesAndWriteSnapshots(
            valuationDate = valuationDate,
            isFinalAttempt = true,
            today = valuationDate,
            additionalSymbols = additionalSymbols,
        )
        return hasSnapshot()
    }

    /**
     * 盤中需更新報價的標的：持股與擔保品，加上快取最新行情日起有成交的標的。
     * 後者可能已賣光，但今日損益仍需要它的報價，才能算出當日平倉損益並在隔天不再計入。
     */
    private suspend fun collectIntradaySymbols(): List<String> {
        val recentlyTraded = stockQuoteRepository.maxQuoteDate()
            ?.let { transactionRepository.getSymbolsTradedAfter(it.minusDays(1)) }
            .orEmpty()
            .map { it.trim().uppercase() }
        return (collectTrackedSymbols() + recentlyTraded).distinct().sorted()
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

    private suspend fun syncIntradayTrackedQuotesInternal(
        symbols: List<String>,
        now: ZonedDateTime,
    ): Int {
        if (symbols.isEmpty()) return 0
        val existingBySymbol = stockQuoteRepository.getBySymbols(symbols).associateBy { it.symbol.trim().uppercase() }

        val updatedMap = linkedMapOf<String, StockQuote>()
        val nowMillis = now.toInstant().toEpochMilli()
        val today = now.withZoneSameInstant(WorkScheduler.TAIPEI_ZONE).toLocalDate()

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
            val parsedBatch = fetchIntradayFromTwseMis(channels, existingBySymbol, nowMillis, today)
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
                fetchIntradayFromTwseMis(altChannels, existingBySymbol, nowMillis, today)
                    .forEach { quote -> updatedMap[quote.symbol] = quote }
            }
        }

        // 2. 備援：僅在使用者顯式開啟設定開關時，才對 MIS 漏失標的查詢 Yahoo Finance（會送出持股代號）
        val yahooEnabled = userPreferencesRepository.getSnapshot().yahooFallbackEnabled
        if (yahooEnabled) {
            val unresolved = symbols.filter { it !in updatedMap }
            for (sym in unresolved) {
                val fallback = fetchSingleFromYahooFallback(sym, existingBySymbol[sym], nowMillis, today)
                if (fallback != null) {
                    updatedMap[sym] = fallback
                }
            }
        }

        if (updatedMap.isEmpty()) return 0
        stockQuoteRepository.upsertQuotes(updatedMap.values.filterNot { isOlderThanCached(it, existingBySymbol[it.symbol]) })
        return updatedMap.size
    }

    private suspend fun fetchIntradayFromTwseMis(
        channels: List<String>,
        existingBySymbol: Map<String, StockQuote>,
        updatedAt: Long,
        today: LocalDate,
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
                lastTradeDetail = item.lastTradeDetailPrice,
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
                quoteDate = parseApiDate(item.tradeDate) ?: today,
            )
        }
    }

    private suspend fun fetchSingleFromYahooFallback(
        symbol: String,
        existing: StockQuote?,
        updatedAt: Long,
        today: LocalDate,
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
                    quoteDate = meta["regularMarketTime"]?.jsonPrimitive?.longOrNull
                        ?.let { Instant.ofEpochSecond(it).atZone(WorkScheduler.TAIPEI_ZONE).toLocalDate() }
                        ?: today,
                )
            }.getOrNull()

            if (parsed != null) return parsed
        }
        return null
    }

    private suspend fun syncMarketQuotesDirectoryInternal(
        nowMillis: Long = System.currentTimeMillis(),
    ): QuoteSyncOutcome {
        val twseRows = runSuspendCatching {
            httpClient.get("https://openapi.twse.com.tw/v1/exchangeReport/STOCK_DAY_ALL") {
                timeout { requestTimeoutMillis = DIRECTORY_REQUEST_TIMEOUT_MS }
            }.body<List<TwseStockDayDto>>()
        }.getOrDefault(emptyList())
        val tpexRows = runSuspendCatching {
            httpClient.get("https://www.tpex.org.tw/openapi/v1/tpex_mainboard_daily_close_quotes") {
                timeout { requestTimeoutMillis = DIRECTORY_REQUEST_TIMEOUT_MS }
            }.body<List<TpexStockDayDto>>()
        }.getOrDefault(emptyList())

        // 上市與上櫃各自公布，資料日期必須分開判斷
        val twseDate = twseRows.firstNotNullOfOrNull { parseApiDate(it.date) }
        val tpexDate = tpexRows.firstNotNullOfOrNull { parseApiDate(it.date) }
        val latestDate = listOfNotNull(twseDate, tpexDate).maxOrNull()
        // 空清單代表來源尚未備妥或下載失敗，不能視為成功，否則會拿快取舊價當成今日收盤
        val twseOk = twseRows.isNotEmpty()
        val tpexOk = tpexRows.isNotEmpty()
        val laggingMarkets = buildSet {
            if (!twseOk || twseDate?.isBefore(latestDate) == true) add(MARKET_TSE)
            if (!tpexOk || tpexDate?.isBefore(latestDate) == true) add(MARKET_OTC)
        }

        val incomingQuotes = twseRows.mapNotNull { dto ->
            parseQuote(
                symbol = dto.code,
                name = dto.name,
                market = MARKET_TSE,
                rawPrice = dto.closingPrice,
                rawChange = dto.change,
                updatedAt = nowMillis,
                quoteDate = twseDate,
            )
        } + tpexRows.mapNotNull { dto ->
            parseQuote(
                symbol = dto.code,
                name = dto.name,
                market = MARKET_OTC,
                rawPrice = dto.close,
                rawChange = dto.change,
                updatedAt = nowMillis,
                quoteDate = tpexDate,
            )
        }

        val existingBySymbol = if (incomingQuotes.isEmpty()) {
            emptyMap()
        } else {
            stockQuoteRepository.observeAllQuotes().first().associateBy { it.symbol }
        }
        // 上櫃行情有三千多檔權證，且到期後不會消失；只保留帳本中出現過的
        val ledgerSymbols = collectTrackedSymbols().toSet() +
            transactionRepository.getSymbolsTradedAfter(LocalDate.MIN).map { it.trim().uppercase() }
        val exRightsReferences = fetchExRightsReferences(twseDate, tpexDate)
        val lastCloses = loadLastClosesForUnchanged(incomingQuotes, existingBySymbol)
        val quotesToWrite = incomingQuotes.mapNotNull { incoming ->
            val existing = existingBySymbol[incoming.symbol]
            val symbol = incoming.symbol.uppercase()
            if (isOlderThanCached(incoming, existing)) return@mapNotNull null
            if (isOtcWarrant(incoming) && symbol !in ledgerSymbols) return@mapNotNull null
            val resolved = resolveReferencePrice(
                incoming = incoming,
                cached = existing,
                exRightsReference = exRightsReferences[symbol],
                lastClose = lastCloses[symbol],
            )
            if (existing != null && existing.dividendYieldPercent > BigDecimal.ZERO) {
                resolved.copy(dividendYieldPercent = existing.dividendYieldPercent)
            } else {
                resolved
            }
        }
        if (quotesToWrite.isNotEmpty()) {
            stockQuoteRepository.upsertQuotes(quotesToWrite)
        }
        if (tpexOk) {
            stockQuoteRepository.deleteOtcWarrantsExcept(ledgerSymbols)
        }

        val officialCloses = incomingQuotes.mapNotNull { quote ->
            val symbol = quote.symbol.uppercase()
            quote.quoteDate?.let { date -> symbol to HistoricalClose(symbol = symbol, date = date, close = quote.lastPrice) }
        }.toMap()
        val listedSymbols = twseRows.map { it.code } + tpexRows.map { it.code }
        return QuoteSyncOutcome(
            twseOk = twseOk,
            tpexOk = tpexOk,
            upsertedCount = quotesToWrite.size,
            apiDataDate = latestDate,
            laggingMarkets = laggingMarkets,
            officialCloses = officialCloses,
            symbolsWithoutClose = listedSymbols.map { it.trim().uppercase() }.toSet() - officialCloses.keys,
        )
    }

    /** 除權息當日的漲跌基準價；下載失敗時不影響報價同步，退回沿用盤中取得的昨收 */
    private suspend fun fetchExRightsReferences(twseDate: LocalDate?, tpexDate: LocalDate?): Map<String, BigDecimal> {
        suspend fun fetch(url: String, parse: (String) -> Map<String, BigDecimal>?): Map<String, BigDecimal> =
            runSuspendCatching {
                parse(httpClient.get(url) { header("User-Agent", BROWSER_USER_AGENT) }.bodyAsText())
            }.getOrNull().orEmpty()

        val twse = twseDate?.format(DateTimeFormatter.BASIC_ISO_DATE)?.let { date ->
            fetch(
                "https://www.twse.com.tw/rwd/zh/exRight/TWT49U?startDate=$date&endDate=$date&response=json",
                ExRightsReferenceParser::parseTwse,
            )
        }.orEmpty()
        val tpex = tpexDate?.format(TPEX_QUERY_DATE)?.let { date ->
            fetch(
                "https://www.tpex.org.tw/www/zh-tw/bulletin/exDailyQ?startDate=$date&endDate=$date&response=json",
                ExRightsReferenceParser::parseTpex,
            )
        }.orEmpty()
        return twse + tpex
    }

    /** 官方漲跌為 0、快取昨收卻不同的標的，取其前一個已知收盤價，用來分辨是真的平盤還是不比價 */
    private suspend fun loadLastClosesForUnchanged(
        incomingQuotes: List<StockQuote>,
        existingBySymbol: Map<String, StockQuote>,
    ): Map<String, BigDecimal> {
        val candidates = incomingQuotes.filter { incoming ->
            val cached = existingBySymbol[incoming.symbol]
            incoming.quoteDate != null && incoming.changeAmount.signum() == 0 &&
                cached?.quoteDate == incoming.quoteDate &&
                cached?.previousClose?.compareTo(incoming.lastPrice) != 0
        }.associate { it.symbol.uppercase() to it.quoteDate!! }
        if (candidates.isEmpty()) return emptyMap()
        return runSuspendCatching {
            stockPriceHistoryRepository.getCloses(
                symbols = candidates.keys,
                from = candidates.values.min().minusDays(LAST_CLOSE_LOOKBACK_DAYS),
                to = candidates.values.max(),
            )
                .filter { it.date.isBefore(candidates.getValue(it.symbol)) }
                .groupBy { it.symbol }
                .mapValues { (_, closes) -> closes.maxBy { it.date }.close }
        }.getOrDefault(emptyMap())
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
        quoteDate: LocalDate?,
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
            quoteDate = quoteDate,
        )
    }

    companion object {
        /** 報價少於此檔數代表還沒完成首次全市場同步 */
        private const val MIN_DIRECTORY_SIZE = 200
        private const val MIS_BATCH_SIZE = 25
        private const val INTRADAY_THROTTLE_MS = 45_000L
        private const val CLOSING_THROTTLE_MS = 180_000L
        private const val CLOSING_PENDING_RETRY_MS = 60 * 60_000L

        /** 全市場收盤檔約 6 MB，一般請求的逾時不足以在較慢的網路下載完 */
        private const val DIRECTORY_REQUEST_TIMEOUT_MS = 60_000L

        /** 往回檢查並補算缺少快照的天數，涵蓋一般連假 */
        private const val SNAPSHOT_REPAIR_DAYS = 14L

        /** 往回尋找前一個收盤價的天數，涵蓋連假；更早的價格可能是停止交易前的，不能用來判斷平盤 */
        private const val LAST_CLOSE_LOOKBACK_DAYS = 14L

        private val TPEX_QUERY_DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd")
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"

        /** 同一市場至少有這麼多檔更新才算已寫入官方收盤，避免把手動修改的報價當成官方資料 */
        internal const val OFFICIAL_CLOSE_MIN_QUOTES = 20

        internal const val MARKET_TSE = "TSE"
        internal const val MARKET_OTC = "OTC"
        private val OFFICIAL_MARKETS = setOf(MARKET_TSE, MARKET_OTC)

        private val MARKET_OPEN = LocalTime.of(9, 0)
        private val INTRADAY_END = LocalTime.of(13, 35)
        private val OFFICIAL_CLOSING_RELEASE = LocalTime.of(14, 15)

        /**
         * 除權息或恢復交易當日，官方漲跌欄為「不比價」而解析為 0，昨收會被誤算成今日收盤價。
         * 優先採用官方公布的除權息基準價 [exRightsReference]，其次沿用盤中取得的同一天昨收。
         * 今日收盤價與前一個收盤價 [lastClose] 相同代表真的平盤，不沿用快取，以免留下手動修改過的昨收。
         */
        internal fun resolveReferencePrice(
            incoming: StockQuote,
            cached: StockQuote?,
            exRightsReference: BigDecimal? = null,
            lastClose: BigDecimal? = null,
        ): StockQuote {
            if (incoming.changeAmount.signum() != 0) return incoming
            val reference = exRightsReference
                ?: cached
                    ?.takeIf { it.quoteDate != null && it.quoteDate == incoming.quoteDate }
                    ?.takeUnless { lastClose != null && lastClose.compareTo(incoming.lastPrice) == 0 }
                    ?.previousClose
            if (reference == null || reference.signum() <= 0) return incoming
            val change = incoming.lastPrice.subtract(reference)
            return incoming.copy(
                previousClose = reference,
                changeAmount = change,
                changePercent = change.multiply(FinancialConstants.HUNDRED).divide(reference, 2, RoundingMode.HALF_UP),
            )
        }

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

        fun latestExpectedClosingReleaseEpochMillis(now: ZonedDateTime): Long =
            closingReleaseEpochMillis(latestExpectedClosingDate(now))

        private fun closingReleaseEpochMillis(tradingDate: LocalDate): Long =
            tradingDate
                .atTime(OFFICIAL_CLOSING_RELEASE)
                .atZone(WorkScheduler.TAIPEI_ZONE)
                .toInstant()
                .toEpochMilli()

        /** 依時間推算應已公布收盤價的最近平日；國定假日不在此判斷 */
        internal fun latestExpectedClosingDate(now: ZonedDateTime): LocalDate {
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
            return candidateDate
        }

        /** 不採用委買／委賣價：它們不是成交價，當天沒有成交的股票也不會有後續資料可以更正 */
        fun selectIntradayPrice(
            lastTrade: String,
            lastTradeDetail: String,
            prevClose: String,
        ): BigDecimal? = sequenceOf(lastTrade, lastTradeDetail, prevClose)
            .mapNotNull(::parseDecimalOrNull)
            .firstOrNull { it.signum() > 0 }

        internal fun parseDecimalOrNull(raw: String): BigDecimal? {
            val cleaned = raw.trim().replace(",", "").replace("+", "")
            if (cleaned.isEmpty() || cleaned == "-" || cleaned == "--" || cleaned == "---") {
                return null
            }
            return runCatching { BigDecimal(cleaned) }.getOrNull()
        }

        /** 上櫃權證為 6 碼且不以 0 開頭；ETF、ETN 與債券 ETF 的 6 碼代號都以 0 開頭 */
        private fun isOtcWarrant(quote: StockQuote): Boolean =
            quote.market == MARKET_OTC && quote.symbol.length == 6 && !quote.symbol.startsWith("0")

        /** 官方收盤價的行情日期早於快取時不可覆寫，否則前一日收盤會蓋掉當日盤中價 */
        internal fun isOlderThanCached(incoming: StockQuote, cached: StockQuote?): Boolean {
            val incomingDate = incoming.quoteDate ?: return false
            val cachedDate = cached?.quoteDate ?: return false
            return incomingDate.isBefore(cachedDate)
        }

        /**
         * 官方收盤價依各市場自己的資料日期寫入，較晚公布的資料也能補上先前缺少的日期。
         * 最近幾天若持股的收盤價已齊全卻沒有快照，標記該日重算；仍缺某檔收盤價時不標記，以免產生混用兩天價格的快照。
         */
        private suspend fun persistOfficialCloses(
            outcome: QuoteSyncOutcome,
            today: LocalDate,
            heldSymbols: Collection<String>,
            otherSymbols: Collection<String>,
            accountRepository: AccountRepository,
            dailySnapshotRepository: DailySnapshotRepository,
            stockPriceHistoryRepository: StockPriceHistoryRepository,
            snapshotInvalidator: SnapshotInvalidator,
            onDirty: () -> Unit,
        ) {
            if (outcome.officialCloses.isEmpty()) return
            // 寫入失敗不影響報價與快照
            runSuspendCatching {
                val held = heldSymbols.map { it.trim().uppercase() }.toSet()
                val symbols = held + otherSymbols.map { it.trim().uppercase() }
                val closes = symbols.mapNotNull { outcome.officialCloses[it] }
                if (closes.isEmpty()) return

                val from = minOf(closes.minOf { it.date }, today.minusDays(SNAPSHOT_REPAIR_DAYS))
                val stored = stockPriceHistoryRepository.getCloses(symbols = symbols, from = from, to = today)
                val storedPrices = stored.associate { (it.symbol to it.date) to it.close }
                val changed = closes.filter { storedPrices[it.symbol to it.date]?.compareTo(it.close) != 0 }
                stockPriceHistoryRepository.upsertCloses(changed)

                val firstAccountDate = accountRepository.getAllAccounts().minOfOrNull { it.initialDate } ?: return
                val snapshots = dailySnapshotRepository.getAll()
                val snapshotDates = snapshots.map { it.date }.toSet()
                val actualSnapshotDates = snapshots.filterNot { it.isEstimated }.map { it.date }.toSet()
                val changedDates = changed.map { it.date }.toSet()
                (stored + changed)
                    .filter { it.symbol in held && it.date.isBefore(today) && !it.date.isBefore(firstAccountDate) }
                    .groupBy({ it.date }, { it.symbol })
                    .filter { (date, symbolsWithClose) ->
                        symbolsWithClose.containsAll(held) &&
                            (date !in snapshotDates || (date in changedDates && date !in actualSnapshotDates))
                    }
                    .keys
                    .minOrNull()
                    ?.let { date ->
                        snapshotInvalidator.markDirty(date)
                        onDirty()
                    }
            }
        }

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
            additionalSymbols: Collection<String> = emptyList(),
            symbolsTradedAfter: suspend (LocalDate) -> Collection<String> = { emptyList() },
            snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
            snapshotWriteLock: SnapshotWriteLock? = null,
            transactionRunner: DatabaseTransactionRunner? = null,
            onQuotesUpdated: suspend () -> Unit = {},
            onSnapshotsWritten: suspend (LocalDate) -> Unit = {},
            onDirtyAfterTodayWrite: () -> Unit = {},
        ): Int {
            if (!outcome.twseOk && !outcome.tpexOk) {
                throw QuoteSyncFailedException("上市與上櫃收盤報價皆下載失敗，已略過快照寫入")
            }

            val heldSymbols = trackedSymbols()
            if (stockPriceHistoryRepository != null) {
                persistOfficialCloses(
                    outcome = outcome,
                    today = today,
                    heldSymbols = heldSymbols,
                    otherSymbols = additionalSymbols +
                        symbolsTradedAfter(outcome.officialCloses.values.minOfOrNull { it.date } ?: valuationDate),
                    accountRepository = accountRepository,
                    dailySnapshotRepository = dailySnapshotRepository,
                    stockPriceHistoryRepository = stockPriceHistoryRepository,
                    snapshotInvalidator = snapshotInvalidator,
                    onDirty = onDirtyAfterTodayWrite,
                )
            }

            val isStale = outcome.apiDataDate != null && outcome.apiDataDate.isBefore(valuationDate)
            if (outcome.upsertedCount > 0 && !isStale) {
                onQuotesUpdated()
            }

            if (isStale) {
                if (!isFinalAttempt) {
                    throw QuoteSyncFailedException(
                        "收盤報價尚未更新至 $valuationDate（API 日期仍為 ${outcome.apiDataDate}），等待重試",
                    )
                }
                // 最後一次重試資料仍未更新，判定為休市日並結束本次工作
                return outcome.upsertedCount
            }

            // 其中一個市場尚未更新：只有用到該市場的標的才需要等待；還沒有報價的標的不知道屬於哪個市場，也須等待
            suspend fun isAwaitingClose(symbols: Collection<String>): Boolean {
                if (outcome.laggingMarkets.isEmpty() || symbols.isEmpty()) return false
                val marketBySymbol = stockQuoteRepository.getBySymbols(symbols)
                    .associate { it.symbol.trim().uppercase() to it.market }
                return symbols.any { symbol ->
                    val market = marketBySymbol[symbol.trim().uppercase()]
                    market == null || market in outcome.laggingMarkets
                }
            }
            val hasLaggingHoldings = isAwaitingClose(heldSymbols)
            if (!isFinalAttempt && (hasLaggingHoldings || isAwaitingClose(additionalSymbols))) {
                throw QuoteSyncFailedException(
                    "部分市場（${outcome.laggingMarkets.joinToString()}）收盤報價尚未更新至 $valuationDate，等待重試",
                )
            }

            /** 官方清單沒有列出的標的（例如興櫃、手動輸入）只能以快取價格作為當日收盤價 */
            suspend fun persistUnlistedCloses(closeDate: LocalDate, rawSymbols: Collection<String>) {
                if (stockPriceHistoryRepository == null) return
                runSuspendCatching {
                    val symbols = rawSymbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet() -
                        outcome.officialCloses.keys - outcome.symbolsWithoutClose
                    if (symbols.isNotEmpty()) {
                        val quotesBySymbol = stockQuoteRepository.observeAllQuotes()
                            .first()
                            .associateBy { it.symbol.trim().uppercase() }
                        val closes = symbols.mapNotNull { symbol ->
                            quotesBySymbol[symbol]
                                ?.takeIf { it.lastPrice.signum() > 0 && it.market !in outcome.laggingMarkets }
                                // 有行情日期卻不在官方清單，代表當日沒有交易
                                ?.takeIf { it.quoteDate == null }
                                ?.let { HistoricalClose(symbol = symbol, date = closeDate, close = it.lastPrice) }
                        }
                        stockPriceHistoryRepository.upsertCloses(closes)
                    }
                }
            }

            // 估值日不是今天：一律不用現有庫存寫快照，改存逐日收盤價並標記失效交給重算服務處理
            if (valuationDate != today) {
                val closeDate = outcome.apiDataDate
                if (closeDate == valuationDate) {
                    val symbols = heldSymbols + symbolsTradedAfter(valuationDate)
                    persistUnlistedCloses(closeDate, symbols)
                }
                // 仍缺某市場收盤價時先不重算，待該市場資料補上時再標記
                if (!hasLaggingHoldings) {
                    snapshotInvalidator.markDirty(valuationDate)
                }
                return outcome.upsertedCount
            }

            // 收盤資料已更新：把持股（含質押擔保）當日收盤價寫入逐日收盤價表，供趨勢圖與回補長期使用。
            // 以 API 資料日期為準；寫入失敗不影響快照。
            val closeDate = outcome.apiDataDate
            if (closeDate != null) {
                persistUnlistedCloses(closeDate, heldSymbols)
            }
            // 重試用盡仍缺某市場收盤價：不寫入混用兩天價格的快照，待之後的同步取得資料時重算補上
            if (hasLaggingHoldings) {
                return outcome.upsertedCount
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
