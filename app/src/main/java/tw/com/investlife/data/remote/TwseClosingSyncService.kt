package tw.com.investlife.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.DailySnapshotRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.PledgeRiskNotifier
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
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
 * 盤後收盤價同步與 DailySnapshot 產生服務（使用 Ktor Client 串接 TWSE & TPEx OpenAPI）。
 */
@Singleton
class TwseClosingSyncService @Inject constructor(
    private val httpClient: HttpClient,
    private val accountRepository: AccountRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val stockQuoteRepository: StockQuoteRepository,
    private val dailySnapshotRepository: DailySnapshotRepository,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    private val pledgeRiskNotifier: PledgeRiskNotifier,
) {
    private val syncMutex = Mutex()

    /**
     * 若本地報價目錄尚不足 [minCount] 檔（代表尚未完成首次全市場同步），則抓取上市／上櫃收盤行情寫入快取。
     */
    suspend fun ensureMarketDirectoryPopulated(minCount: Int = 200): Int = syncMutex.withLock {
        val cachedCount = stockQuoteRepository.observeAllQuotes().first().size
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
        syncMarketQuotesDirectoryInternal().upsertedCount
    }

    suspend fun syncClosingPricesAndWriteSnapshots(
        valuationDate: LocalDate = WorkScheduler.resolveValuationTradingDate(),
    ): Int {
        val outcome = syncMutex.withLock {
            syncMarketQuotesDirectoryInternal()
        }
        if (!outcome.twseOk || !outcome.tpexOk) {
            throw QuoteSyncFailedException(
                "收盤報價同步未完整成功 (TWSE=${outcome.twseOk}, TPEx=${outcome.tpexOk})，已略過快照寫入",
            )
        }

        val latestSnapshotDate = dailySnapshotRepository.observeAll()
            .first()
            .maxOfOrNull { it.date }
        if (outcome.apiDataDate != null &&
            latestSnapshotDate != null &&
            outcome.apiDataDate == latestSnapshotDate &&
            valuationDate.isAfter(outcome.apiDataDate)
        ) {
            // 國定假日休市時 API 仍回傳前交易日日期，避免重複寫入休市快照
            return outcome.upsertedCount
        }

        val accounts = accountRepository.getAllAccounts()
        if (accounts.isEmpty()) return outcome.upsertedCount

        // 彙整最新價格並為每個帳戶寫入當日 DailySnapshotEntity
        val latestPrices = stockQuoteRepository.observeAllQuotes()
            .first()
            .associate { it.symbol to it.lastPrice }

        for (account in accounts) {
            val metrics = calculateAccountMetricsUseCase(
                accountId = account.id,
                currentPrices = latestPrices,
                valuationDate = valuationDate,
            )

            dailySnapshotRepository.upsert(
                DailySnapshot(
                    date = valuationDate,
                    accountId = account.id,
                    totalMarketValue = metrics.stockMarketValue,
                    totalCost = metrics.stockCostBasis,
                    cashBalance = metrics.cashBalance,
                ),
            )
        }

        pledgeRiskNotifier.checkAndNotify(valuationDate)
        return outcome.upsertedCount
    }

    private suspend fun syncMarketQuotesDirectoryInternal(): QuoteSyncOutcome {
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

        val existingBySymbol = stockQuoteRepository.observeAllQuotes()
            .first()
            .associateBy { it.symbol }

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

    private fun parseDecimalOrNull(raw: String): BigDecimal? {
        val cleaned = raw.trim().replace(",", "").replace("+", "")
        if (cleaned.isEmpty() || cleaned == "-" || cleaned == "--" || cleaned == "---") {
            return null
        }
        return runCatching { BigDecimal(cleaned) }.getOrNull()
    }
}
