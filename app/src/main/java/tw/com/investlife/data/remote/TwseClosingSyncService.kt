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
)

@Serializable
data class TpexStockDayDto(
    @SerialName("SecuritiesCompanyCode") val code: String = "",
    @SerialName("CompanyName") val name: String = "",
    @SerialName("Close") val close: String = "",
    @SerialName("Change") val change: String = "",
)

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
) {
    private val syncMutex = Mutex()

    /**
     * 若本地報價目錄尚不足 [minCount] 檔（代表尚未完成首次全市場同步），則抓取上市／上櫃收盤行情寫入快取。
     */
    suspend fun ensureMarketDirectoryPopulated(minCount: Int = 200): Int = syncMutex.withLock {
        val cachedCount = stockQuoteRepository.observeAllQuotes().first().size
        if (cachedCount < minCount) {
            syncMarketQuotesDirectoryInternal()
        } else {
            0
        }
    }

    /**
     * 抓取上市 (TWSE) 與上櫃 (TPEx) 全市場最新收盤報價寫入本地快取，保留既有手動設定之現金殖利率。
     */
    suspend fun syncMarketQuotesDirectory(): Int = syncMutex.withLock {
        syncMarketQuotesDirectoryInternal()
    }

    suspend fun syncClosingPricesAndWriteSnapshots(valuationDate: LocalDate = LocalDate.now()): Int {
        val syncedQuotesCount = syncMarketQuotesDirectory()

        val accounts = accountRepository.getAllAccounts()
        if (accounts.isEmpty()) return syncedQuotesCount

        // 彙整最新價格並為每個帳戶寫入當日 DailySnapshotEntity
        val latestPrices = stockQuoteRepository.observeAllQuotes()
            .first()
            .associate { it.symbol to it.lastPrice }
        val allSplits = stockSplitRepository.getAllSplitsUpTo(valuationDate)

        for (account in accounts) {
            val metrics = calculateAccountMetricsUseCase(
                accountId = account.id,
                currentPrices = latestPrices,
                valuationDate = valuationDate,
            )
            val openLots = inventoryLotRepository.getOpenLotsByAccount(account.id, valuationDate)
            val totalCost = applyStockSplitUseCase
                .adjustHoldings(openLots, allSplits, valuationDate)
                .fold(BigDecimal.ZERO) { acc, h -> acc.add(h.totalCostBasis) }

            dailySnapshotRepository.upsert(
                DailySnapshot(
                    date = valuationDate,
                    accountId = account.id,
                    totalMarketValue = metrics.stockMarketValue,
                    totalCost = totalCost,
                    cashBalance = metrics.cashBalance,
                ),
            )
        }

        return syncedQuotesCount
    }

    private suspend fun syncMarketQuotesDirectoryInternal(): Int {
        val nowMillis = System.currentTimeMillis()
        val quotesToUpsert = mutableListOf<StockQuote>()

        // 1. 抓取上市 (TWSE) 收盤行情
        runCatching {
            httpClient.get("https://openapi.twse.com.tw/v1/exchangeReport/STOCK_DAY_ALL")
                .body<List<TwseStockDayDto>>()
        }.getOrNull()?.forEach { dto ->
            parseQuote(
                symbol = dto.code,
                name = dto.name,
                market = "TSE",
                rawPrice = dto.closingPrice,
                rawChange = dto.change,
                updatedAt = nowMillis,
            )?.let(quotesToUpsert::add)
        }

        // 2. 抓取上櫃 (TPEx) 收盤行情
        runCatching {
            httpClient.get("https://www.tpex.org.tw/openapi/v1/tpex_mainboard_daily_close_quotes")
                .body<List<TpexStockDayDto>>()
        }.getOrNull()?.forEach { dto ->
            parseQuote(
                symbol = dto.code,
                name = dto.name,
                market = "OTC",
                rawPrice = dto.close,
                rawChange = dto.change,
                updatedAt = nowMillis,
            )?.let(quotesToUpsert::add)
        }

        if (quotesToUpsert.isEmpty()) return 0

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
        return mergedQuotes.size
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
