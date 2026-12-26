package tw.com.investlife.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tw.com.investlife.BuildConfig
import tw.com.investlife.domain.analytics.HistoricalSnapshotBuilder
import tw.com.investlife.domain.model.BundleFileState
import tw.com.investlife.domain.model.EtfSectorWeight
import tw.com.investlife.domain.model.EtfTopHolding
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.MarketHoliday
import tw.com.investlife.domain.model.MarketMetadata
import tw.com.investlife.domain.model.RecurringExecutionMode
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.TradingCalendar
import tw.com.investlife.domain.model.WeekendOnlyTradingCalendar
import tw.com.investlife.domain.repository.DailySnapshotRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotRebuildScheduler
import tw.com.investlife.domain.repository.StockPriceHistoryRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.WorkScheduler
import java.io.ByteArrayInputStream
import java.io.IOException
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class BundleManifestDto(
    val schemaVersion: Int = 0,
    val generatedAt: String = "",
    val latestEodDate: String? = null,
    val files: List<BundleFileEntryDto> = emptyList(),
)

@Serializable
data class BundleFileEntryDto(
    val path: String,
    val sha256: String,
    val bytes: Long = 0L,
    val kind: String,
    val coversFrom: String? = null,
    val coversTo: String? = null,
)

@Serializable
data class BundleMetadataPayloadDto(
    val stocks: List<BundleMetadataStockDto> = emptyList(),
)

@Serializable
data class BundleMetadataStockDto(
    val symbol: String,
    val name: String = "",
    val exchange: String = "TSE",
    val market: String = "TW",
    val currency: String = "TWD",
    val isin: String? = null,
    val assetType: String = "STOCK",
    val industryCode: String? = null,
    val industryName: String? = null,
    val gicsSector: String? = null,
    val etfScope: String? = null,
    val exposureMultiplier: String = "1",
    val proxySymbol: String? = null,
    val sectorWeights: Map<String, String> = emptyMap(),
    val topHoldings: List<BundleTopHoldingDto> = emptyList(),
)

@Serializable
data class BundleTopHoldingDto(
    val symbol: String,
    val weight: String,
)

@Serializable
data class BundleCalendarPayloadDto(
    val year: Int,
    val holidays: List<String> = emptyList(),
    val holidayDetails: List<BundleHolidayDetailDto> = emptyList(),
)

@Serializable
data class BundleHolidayDetailDto(
    val date: String,
    val name: String = "",
)

data class BundleSyncResult(
    val success: Boolean,
    val updatedFiles: Int = 0,
    val upsertedClosesCount: Int = 0,
    val latestEodDate: LocalDate? = null,
    val earliestDirtyDate: LocalDate? = null,
    val failure: BundleSyncFailure? = null,
)

enum class BundleSyncFailure {
    NOT_CONFIGURED,
    NETWORK,

    /** 檔案不存在、不完整或與 manifest 不符；多半是發佈端正在更新 */
    SOURCE_NOT_READY,
    APP_OUTDATED,
}

/**
 * 外部靜態市場資料包同步服務（P8-5f-1）：
 * - 下載 `manifest.json` 並比對 `bundle_file_state` 的 sha256，只抓取有變動的檔案
 * - 每個檔案先完成 byte 長度與 SHA-256 驗證再解壓／解析，失敗即整檔放棄不寫入
 * - `eod` CSV 在手機端過濾，僅寫入帳本用得到的代號（交易、質押擔保品、自動定期定額）、其 `proxySymbol` 及 `IR0001`
 * - 持有期間的既有收盤價被更正時標記 `markDirty`；只是補到缺少的收盤價時標記 `markMissing`，實際快照不會改成推估
 */
@Singleton
class StaticBundleSyncService private constructor(
    private val httpClient: HttpClient,
    private val marketBundleRepository: MarketBundleRepository,
    private val stockPriceHistoryRepository: StockPriceHistoryRepository,
    private val transactionRepository: TransactionRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val dailySnapshotRepository: DailySnapshotRepository,
    private val recurringScheduleRepository: RecurringScheduleRepository,
    private val pledgeRepository: PledgeRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val transactionRunner: DatabaseTransactionRunner,
    private val snapshotInvalidator: SnapshotInvalidator,
    private val snapshotRebuildScheduler: SnapshotRebuildScheduler,
    private val baseUrlProvider: () -> String,
) {
    @Inject
    constructor(
        httpClient: HttpClient,
        marketBundleRepository: MarketBundleRepository,
        stockPriceHistoryRepository: StockPriceHistoryRepository,
        transactionRepository: TransactionRepository,
        inventoryLotRepository: InventoryLotRepository,
        dailySnapshotRepository: DailySnapshotRepository,
        recurringScheduleRepository: RecurringScheduleRepository,
        pledgeRepository: PledgeRepository,
        userPreferencesRepository: UserPreferencesRepository,
        transactionRunner: DatabaseTransactionRunner,
        snapshotInvalidator: SnapshotInvalidator,
        snapshotRebuildScheduler: SnapshotRebuildScheduler,
    ) : this(
        httpClient = httpClient,
        marketBundleRepository = marketBundleRepository,
        stockPriceHistoryRepository = stockPriceHistoryRepository,
        transactionRepository = transactionRepository,
        inventoryLotRepository = inventoryLotRepository,
        dailySnapshotRepository = dailySnapshotRepository,
        recurringScheduleRepository = recurringScheduleRepository,
        pledgeRepository = pledgeRepository,
        userPreferencesRepository = userPreferencesRepository,
        transactionRunner = transactionRunner,
        snapshotInvalidator = snapshotInvalidator,
        snapshotRebuildScheduler = snapshotRebuildScheduler,
        baseUrlProvider = { BuildConfig.DATA_BUNDLE_BASE_URL },
    )

    internal constructor(
        httpClient: HttpClient,
        marketBundleRepository: MarketBundleRepository,
        stockPriceHistoryRepository: StockPriceHistoryRepository,
        transactionRepository: TransactionRepository,
        inventoryLotRepository: InventoryLotRepository,
        dailySnapshotRepository: DailySnapshotRepository,
        recurringScheduleRepository: RecurringScheduleRepository,
        pledgeRepository: PledgeRepository,
        userPreferencesRepository: UserPreferencesRepository,
        transactionRunner: DatabaseTransactionRunner,
        snapshotInvalidator: SnapshotInvalidator,
        snapshotRebuildScheduler: SnapshotRebuildScheduler,
        testBaseUrl: String,
    ) : this(
        httpClient = httpClient,
        marketBundleRepository = marketBundleRepository,
        stockPriceHistoryRepository = stockPriceHistoryRepository,
        transactionRepository = transactionRepository,
        inventoryLotRepository = inventoryLotRepository,
        dailySnapshotRepository = dailySnapshotRepository,
        recurringScheduleRepository = recurringScheduleRepository,
        pledgeRepository = pledgeRepository,
        userPreferencesRepository = userPreferencesRepository,
        transactionRunner = transactionRunner,
        snapshotInvalidator = snapshotInvalidator,
        snapshotRebuildScheduler = snapshotRebuildScheduler,
        baseUrlProvider = { testBaseUrl },
    )

    private val syncMutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    suspend fun sync(
        now: ZonedDateTime = ZonedDateTime.now(WorkScheduler.TAIPEI_ZONE),
    ): BundleSyncResult = syncMutex.withLock {
        val baseUrl = baseUrlProvider().trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return@withLock BundleSyncResult(
                success = false,
                failure = BundleSyncFailure.NOT_CONFIGURED,
            )
        }

        val manifestResult = runSuspendCatching {
            val rawManifest = httpClient.get("$baseUrl/manifest.json").also { resp ->
                check(resp.status.isSuccess()) { "HTTP ${resp.status.value}" }
            }.bodyAsText()
            json.decodeFromString<BundleManifestDto>(rawManifest)
        }
        val manifest = manifestResult.getOrElse { exc ->
            return@withLock BundleSyncResult(
                success = false,
                failure = failureOf(exc),
            )
        }
        if (manifest.schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            return@withLock BundleSyncResult(
                success = false,
                failure = if (manifest.schemaVersion > SUPPORTED_SCHEMA_VERSION) {
                    BundleSyncFailure.APP_OUTDATED
                } else {
                    BundleSyncFailure.SOURCE_NOT_READY
                },
            )
        }

        val manifestLatestEod = manifest.latestEodDate
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

        val existingStates = marketBundleRepository.getAllFileStates()
        val nowMillis = now.toInstant().toEpochMilli()
        var updatedCount = 0
        var totalCloses = 0
        var earliestCorrectedDate: LocalDate? = null
        var earliestMissingDate: LocalDate? = null
        val failures = mutableListOf<BundleSyncFailure>()

        for (entry in manifest.files.sortedBy { kindOrder(it.kind) }) {
            if (isAlreadyApplied(entry, existingStates[entry.path])) continue
            val fileOutcome = processEntry(
                baseUrl = baseUrl,
                entry = entry,
                nowMillis = nowMillis,
            )
            fileOutcome.onSuccess { stats ->
                updatedCount++
                totalCloses += stats.closesWritten
                earliestCorrectedDate = listOfNotNull(earliestCorrectedDate, stats.earliestCorrectedDate).minOrNull()
                earliestMissingDate = listOfNotNull(earliestMissingDate, stats.earliestMissingDate).minOrNull()
            }.onFailure { exc ->
                failures.add(failureOf(exc))
            }
        }

        earliestCorrectedDate?.let { snapshotInvalidator.markDirty(it) }
        earliestMissingDate?.let { snapshotInvalidator.markMissing(it) }
        val earliestDirtyDate = listOfNotNull(earliestCorrectedDate, earliestMissingDate).minOrNull()
        if (earliestDirtyDate != null) {
            snapshotRebuildScheduler.scheduleImmediate(keepExisting = false)
        }

        return@withLock if (failures.isEmpty()) {
            userPreferencesRepository.setBundleSyncStatus(nowMillis, manifestLatestEod)
            BundleSyncResult(
                success = true,
                updatedFiles = updatedCount,
                upsertedClosesCount = totalCloses,
                latestEodDate = manifestLatestEod,
                earliestDirtyDate = earliestDirtyDate,
            )
        } else {
            BundleSyncResult(
                success = false,
                updatedFiles = updatedCount,
                upsertedClosesCount = totalCloses,
                latestEodDate = manifestLatestEod,
                earliestDirtyDate = earliestDirtyDate,
                failure = failures.first(),
            )
        }
    }

    private data class EntryStats(
        val closesWritten: Int = 0,
        val earliestCorrectedDate: LocalDate? = null,
        val earliestMissingDate: LocalDate? = null,
    )

    /** `eod` 檔要在 metadata 套用後才判斷，代理標的可能剛更新 */
    private suspend fun isAlreadyApplied(entry: BundleFileEntryDto, state: BundleFileState?): Boolean {
        if (state == null) return false
        if (!state.sha256.substringBefore(APPLIED_SYMBOLS_SEPARATOR).equals(entry.sha256, ignoreCase = true)) return false
        if (!entry.kind.equals(KIND_EOD, ignoreCase = true)) return true
        val appliedSymbols = state.sha256.substringAfter(APPLIED_SYMBOLS_SEPARATOR, "").split(',').toSet()
        return appliedSymbols.containsAll(collectAllowedEodSymbols())
    }

    private suspend fun processEntry(
        baseUrl: String,
        entry: BundleFileEntryDto,
        nowMillis: Long,
    ): Result<EntryStats> = runSuspendCatching {
        val rawBytes = downloadFileBytes(baseUrl, entry.path)
        if (entry.bytes > 0L && rawBytes.size.toLong() != entry.bytes) {
            error("檔案大小不符 (預期 ${entry.bytes} bytes，實際 ${rawBytes.size})")
        }
        val actualSha = sha256Hex(rawBytes)
        if (!actualSha.equals(entry.sha256.trim(), ignoreCase = true)) {
            error("SHA-256 驗證失敗")
        }

        when (entry.kind.lowercase()) {
            KIND_METADATA -> {
                val jsonText = gunzipToUtf8(rawBytes)
                val payload = json.decodeFromString<BundleMetadataPayloadDto>(jsonText)
                val (metaList, sectorWeights, topHoldings) = mapMetadata(payload, nowMillis)
                transactionRunner {
                    marketBundleRepository.replaceAllMetadata(metaList, sectorWeights, topHoldings)
                    marketBundleRepository.upsertFileState(BundleFileState(entry.path, entry.sha256, nowMillis))
                }
                EntryStats()
            }
            KIND_CALENDAR -> {
                val payload = json.decodeFromString<BundleCalendarPayloadDto>(rawBytes.decodeToString())
                val holidays = mapHolidays(payload)
                transactionRunner {
                    marketBundleRepository.replaceHolidays(payload.year, holidays)
                    marketBundleRepository.upsertFileState(BundleFileState(entry.path, entry.sha256, nowMillis))
                }
                EntryStats()
            }
            KIND_EOD -> {
                val allowedSymbols = collectAllowedEodSymbols()
                val csvText = gunzipToUtf8(rawBytes)
                val closes = parseEodCsv(csvText, allowedSymbols)
                val stats = findDatesToRebuild(closes)
                val appliedState = entry.sha256 + APPLIED_SYMBOLS_SEPARATOR + allowedSymbols.sorted().joinToString(",")
                transactionRunner {
                    if (closes.isNotEmpty()) {
                        stockPriceHistoryRepository.upsertCloses(closes)
                    }
                    marketBundleRepository.upsertFileState(BundleFileState(entry.path, appliedState, nowMillis))
                }
                stats
            }
            else -> error("未知檔案類型 ${entry.kind}")
        }
    }

    private suspend fun downloadFileBytes(baseUrl: String, entryPath: String): ByteArray {
        val cleanPath = entryPath.trimStart('/')
        val basename = cleanPath.substringAfterLast('/')
        val primaryUrl = if (baseUrl.contains("/releases/download/")) {
            "$baseUrl/$basename"
        } else {
            "$baseUrl/$cleanPath"
        }
        val primaryResp = httpClient.get(primaryUrl)
        if (primaryResp.status.isSuccess()) {
            return primaryResp.body<ByteArray>()
        }
        if (primaryResp.status.value == 404 && primaryUrl != "$baseUrl/$basename") {
            val fallbackResp = httpClient.get("$baseUrl/$basename")
            if (fallbackResp.status.isSuccess()) {
                return fallbackResp.body<ByteArray>()
            }
        }
        error("HTTP ${primaryResp.status.value} ($primaryUrl)")
    }

    private suspend fun collectAllowedEodSymbols(): Set<String> {
        val txSymbols = transactionRepository.observeAll().first()
            .map { HistoricalSnapshotBuilder.normalize(it.stockSymbol) }
        val collateralSymbols = pledgeRepository.observeAllCollaterals().first()
            .map { HistoricalSnapshotBuilder.normalize(it.stockSymbol) }
        // 不只取今天到期的：清單若逐日變動，內容沒變的舊檔會一再重新下載
        val autoDcaSymbols = recurringScheduleRepository.getEnabledSchedules()
            .filter {
                it.scheduleType == RecurringScheduleType.STOCK_DCA &&
                    it.executionMode == RecurringExecutionMode.AUTO_EXECUTE
            }
            .mapNotNull { it.stockSymbol?.let(HistoricalSnapshotBuilder::normalize) }
        val ledgerSymbols = (txSymbols + collateralSymbols + autoDcaSymbols).filter { it.isNotEmpty() }.toSet()

        val metaBySymbol = marketBundleRepository.getAllMetadata()
            .associateBy { HistoricalSnapshotBuilder.normalize(it.symbol) }
        val overrideBySymbol = marketBundleRepository.getAllUserOverrides()
            .associateBy { HistoricalSnapshotBuilder.normalize(it.symbol) }

        val proxySymbols = ledgerSymbols.mapNotNull { sym ->
            overrideBySymbol[sym]?.proxySymbol?.takeIf { it.isNotBlank() }
                ?: metaBySymbol[sym]?.proxySymbol?.takeIf { it.isNotBlank() }
        }.map { HistoricalSnapshotBuilder.normalize(it) }.filter { it.isNotEmpty() }

        return ledgerSymbols + proxySymbols + INDEX_RETURN_SYMBOL
    }

    /**
     * 只有持有期間的收盤價會影響市值快照；指數、代理標的與已出清的股票不必重建。
     * 缺收盤價的日子若已有收盤同步寫入的實際快照，市值本來就正確，也不重建（重建會把它改成推估值）。
     */
    private suspend fun findDatesToRebuild(incoming: List<HistoricalClose>): EntryStats {
        val heldPeriods = loadHeldPeriods()
        val held = incoming.filter { close -> heldPeriods[close.symbol]?.contains(close.date) == true }
        if (held.isEmpty()) return EntryStats(closesWritten = incoming.size)
        val existingByKey = stockPriceHistoryRepository
            .getCloses(heldPeriods.keys, held.minOf { it.date }, held.maxOf { it.date })
            .associate { (HistoricalSnapshotBuilder.normalize(it.symbol) to it.date) to it.close }
        val datesWithActualSnapshot = dailySnapshotRepository.getAll()
            .groupBy { it.date }
            .filterValues { snapshots -> snapshots.none { it.isEstimated } }
            .keys

        val (missing, known) = held.partition { (it.symbol to it.date) !in existingByKey }
        return EntryStats(
            closesWritten = incoming.size,
            earliestCorrectedDate = known
                .filter { existingByKey.getValue(it.symbol to it.date).compareTo(it.close) != 0 }
                .minOfOrNull { it.date },
            earliestMissingDate = missing.map { it.date }.filter { it !in datesWithActualSnapshot }.minOrNull(),
        )
    }

    /** 各代號從第一筆交易到最後一筆交易的期間；仍有庫存者不設結束日 */
    private suspend fun loadHeldPeriods(): Map<String, ClosedRange<LocalDate>> {
        val heldNow = inventoryLotRepository.getAllLots()
            .filter { it.remainingShares.signum() > 0 }
            .map { HistoricalSnapshotBuilder.normalize(it.stockSymbol) }
            .toSet()
        return transactionRepository.observeAll().first()
            .groupBy { HistoricalSnapshotBuilder.normalize(it.stockSymbol) }
            .mapValues { (symbol, txs) ->
                txs.minOf { it.date }..(if (symbol in heldNow) LocalDate.MAX else txs.maxOf { it.date })
            }
    }

    private fun mapMetadata(
        payload: BundleMetadataPayloadDto,
        nowMillis: Long,
    ): Triple<List<MarketMetadata>, List<EtfSectorWeight>, List<EtfTopHolding>> {
        val metadata = mutableListOf<MarketMetadata>()
        val weights = mutableListOf<EtfSectorWeight>()
        val holdings = mutableListOf<EtfTopHolding>()

        for (stock in payload.stocks) {
            val sym = HistoricalSnapshotBuilder.normalize(stock.symbol)
            if (sym.isEmpty()) continue
            val multiplier = stock.exposureMultiplier.trim().toBigDecimalOrNull() ?: BigDecimal.ONE
            metadata.add(
                MarketMetadata(
                    symbol = sym,
                    name = stock.name.trim(),
                    exchange = stock.exchange.trim().ifEmpty { "TSE" },
                    market = stock.market.trim().ifEmpty { "TW" },
                    currency = stock.currency.trim().ifEmpty { "TWD" },
                    isin = stock.isin?.trim()?.takeIf { it.isNotEmpty() },
                    assetType = stock.assetType.trim().ifEmpty { "STOCK" },
                    industryCode = stock.industryCode?.trim()?.takeIf { it.isNotEmpty() },
                    industryName = stock.industryName?.trim()?.takeIf { it.isNotEmpty() },
                    gicsSector = stock.gicsSector?.trim()?.takeIf { it.isNotEmpty() },
                    etfScope = stock.etfScope?.trim()?.takeIf { it.isNotEmpty() },
                    exposureMultiplier = multiplier,
                    proxySymbol = stock.proxySymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
                    updatedAtEpochMillis = nowMillis,
                ),
            )
            stock.sectorWeights.forEach { (sector, rawWeight) ->
                val w = rawWeight.trim().toBigDecimalOrNull()
                if (sector.isNotBlank() && w != null) {
                    weights.add(EtfSectorWeight(etfSymbol = sym, sector = sector.trim(), weight = w))
                }
            }
            stock.topHoldings.forEach { holding ->
                val holdingSym = HistoricalSnapshotBuilder.normalize(holding.symbol)
                val w = holding.weight.trim().toBigDecimalOrNull()
                if (holdingSym.isNotEmpty() && w != null) {
                    holdings.add(EtfTopHolding(etfSymbol = sym, holdingSymbol = holdingSym, weight = w))
                }
            }
        }
        return Triple(metadata, weights, holdings)
    }

    private fun mapHolidays(payload: BundleCalendarPayloadDto): List<MarketHoliday> {
        val detailsByDate = payload.holidayDetails.mapNotNull { detail ->
            val date = runCatching { LocalDate.parse(detail.date.trim()) }.getOrNull() ?: return@mapNotNull null
            date to detail.name.trim().ifEmpty { "市場休市" }
        }.toMap()

        val allDates = (detailsByDate.keys + payload.holidays.mapNotNull {
            runCatching { LocalDate.parse(it.trim()) }.getOrNull()
        }).toSortedSet()

        return allDates.map { date -> MarketHoliday(date = date, name = detailsByDate[date] ?: "市場休市") }
    }

    companion object {
        const val SUPPORTED_SCHEMA_VERSION = 1
        const val INDEX_RETURN_SYMBOL = "IR0001"
        private const val MAX_STALE_TRADING_DAYS = 2
        private val EOD_EXPECTED_READY_TIME = LocalTime.of(15, 0)

        /** `eod` 檔的套用狀態記為「sha256|代號,代號…」，用來判斷是否有當時還沒收錄的代號 */
        private const val APPLIED_SYMBOLS_SEPARATOR = '|'

        private const val KIND_METADATA = "metadata"
        private const val KIND_CALENDAR = "calendar"
        private const val KIND_EOD = "eod"

        private fun kindOrder(kind: String): Int = when (kind.lowercase()) {
            KIND_METADATA -> 0
            KIND_CALENDAR -> 1
            KIND_EOD -> 2
            else -> 3
        }

        private fun failureOf(exc: Throwable): BundleSyncFailure =
            if (exc is IOException) BundleSyncFailure.NETWORK else BundleSyncFailure.SOURCE_NOT_READY

        internal fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }

        internal fun gunzipToUtf8(bytes: ByteArray): String =
            GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }

        internal fun parseEodCsv(csvText: String, allowedSymbols: Set<String>): List<HistoricalClose> {
            val normalizedAllowed = allowedSymbols.map { HistoricalSnapshotBuilder.normalize(it) }.toSet()
            if (normalizedAllowed.isEmpty()) return emptyList()
            val out = mutableListOf<HistoricalClose>()
            for (rawLine in csvText.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("date,", ignoreCase = true)) continue
                val parts = line.split(',')
                if (parts.size < 3) continue
                val symbol = HistoricalSnapshotBuilder.normalize(parts[1])
                if (symbol !in normalizedAllowed) continue
                val date = runCatching { LocalDate.parse(parts[0].trim()) }.getOrNull() ?: continue
                val close = parts[2].trim().toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: continue
                out.add(HistoricalClose(symbol = symbol, date = date, close = close))
            }
            return out
        }

        /**
         * 資料包過期偵測：若 `latestEodDate` 比「最近一個應有收盤價的交易日」落後超過 2 個交易日，判定為過期。
         */
        fun isBundleStale(
            latestEodDate: LocalDate?,
            now: ZonedDateTime = ZonedDateTime.now(WorkScheduler.TAIPEI_ZONE),
            calendar: TradingCalendar = WeekendOnlyTradingCalendar,
        ): Boolean {
            if (latestEodDate == null) return false
            val taipeiNow = now.withZoneSameInstant(WorkScheduler.TAIPEI_ZONE)
            var expectedLatest = if (taipeiNow.toLocalTime().isBefore(EOD_EXPECTED_READY_TIME)) {
                taipeiNow.toLocalDate().minusDays(1)
            } else {
                taipeiNow.toLocalDate()
            }
            while (!calendar.isTradingDay(expectedLatest)) {
                expectedLatest = expectedLatest.minusDays(1)
            }
            if (!latestEodDate.isBefore(expectedLatest)) return false

            var missedTradingDays = 0
            var cursor = latestEodDate.plusDays(1)
            while (!cursor.isAfter(expectedLatest)) {
                if (calendar.isTradingDay(cursor)) {
                    missedTradingDays++
                    if (missedTradingDays > MAX_STALE_TRADING_DAYS) return true
                }
                cursor = cursor.plusDays(1)
            }
            return false
        }
    }
}
