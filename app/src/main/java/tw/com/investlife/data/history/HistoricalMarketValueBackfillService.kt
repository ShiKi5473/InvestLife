package tw.com.investlife.data.history

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tw.com.investlife.domain.analytics.HistoricalSnapshotBuilder
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.DailySnapshotRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.StockPriceHistoryRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TradeLotMatchRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.WorkScheduler
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/**
 * 歷史市值回補：逐月下載持有期間的歷史收盤價（本機快取），再以交易紀錄重建每日推估快照。
 *
 * - 只補「沒有實際快照」的日子，實際收盤同步寫入的快照一律不覆蓋。
 * - 每次執行都會先刪除舊的推估快照再重建，因此修改過去的交易後重新執行即可更新。
 * - 下載間隔 [REQUEST_INTERVAL_MS]，避免觸發證交所的頻率限制；超過時間預算即停止下載，
 *   以目前已有的股價先重建，未完成的月份留待下次執行。
 */
@Singleton
class HistoricalMarketValueBackfillService @Inject constructor(
    private val httpClient: HttpClient,
    private val accountRepository: AccountRepository,
    private val transactionRepository: TransactionRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val tradeLotMatchRepository: TradeLotMatchRepository,
    private val cashFlowRepository: CashFlowRepository,
    private val dividendRepository: DividendRepository,
    private val pledgeRepository: PledgeRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val stockQuoteRepository: StockQuoteRepository,
    private val dailySnapshotRepository: DailySnapshotRepository,
    private val stockPriceHistoryRepository: StockPriceHistoryRepository,
    private val transactionRunner: DatabaseTransactionRunner,
    private val snapshotBuilder: HistoricalSnapshotBuilder,
) {
    private val mutex = Mutex()

    enum class Phase { DOWNLOADING, REBUILDING }

    /**
     * @param fetchedMonths 本次已下載的月份數
     * @param totalMonths 本次需要下載的月份數
     * @param currentSymbol／currentMonth 正在下載的股票與月份（重建階段為 null）
     * @param symbolProgress 各股票「已有資料的月份數／需要的月份數」（含先前已下載完成的月份）
     */
    data class Progress(
        val fetchedMonths: Int,
        val totalMonths: Int,
        val phase: Phase = Phase.DOWNLOADING,
        val currentSymbol: String? = null,
        val currentMonth: YearMonth? = null,
        val symbolProgress: Map<String, Pair<Int, Int>> = emptyMap(),
    )

    data class Outcome(
        val estimatedSnapshotDays: Int,
        val pendingMonths: Int,
        val earliestDate: LocalDate?,
        /** 下載因請求失敗或被交易所限流而中斷（相對於時間預算用完的正常分段） */
        val wasBlocked: Boolean = false,
    ) {
        val isComplete: Boolean get() = pendingMonths == 0
    }

    suspend fun run(
        now: ZonedDateTime = ZonedDateTime.now(WorkScheduler.TAIPEI_ZONE),
        timeBudgetMillis: Long = DEFAULT_TIME_BUDGET_MS,
        onProgress: suspend (Progress) -> Unit = {},
    ): Outcome = mutex.withLock {
        val startedAt = System.currentTimeMillis()
        val endDate = now.toLocalDate().minusDays(1)

        val accounts = accountRepository.getAllAccounts()
        val transactions = transactionRepository.observeAll().first()
        if (accounts.isEmpty() || transactions.isEmpty()) return@withLock Outcome(0, 0, null)
        val startDate = transactions.minOf { it.date }
        if (startDate.isAfter(endDate)) return@withLock Outcome(0, 0, null)

        val lots = inventoryLotRepository.observeAllOpenLots().first()
        val marketBySymbol = stockQuoteRepository.observeAllQuotes().first()
            .associate { HistoricalSnapshotBuilder.normalize(it.symbol) to it.market }

        // 1. 決定每檔股票需要的月份：第一筆交易月份 → 仍持有則到 endDate，否則到最後一筆交易月份
        val heldNow = lots.filter { it.remainingShares.signum() > 0 }
            .map { HistoricalSnapshotBuilder.normalize(it.stockSymbol) }
            .toSet()
        val neededMonths: List<Pair<String, YearMonth>> = transactions
            .groupBy { HistoricalSnapshotBuilder.normalize(it.stockSymbol) }
            .flatMap { (symbol, txs) ->
                val first = YearMonth.from(txs.minOf { it.date })
                val last = if (symbol in heldNow) YearMonth.from(endDate) else YearMonth.from(txs.maxOf { it.date })
                monthsBetween(first, minOf(last, YearMonth.from(endDate))).map { symbol to it }
            }

        // 2. 下載尚未完整的月份
        val fetchLog = stockPriceHistoryRepository.getFetchLog()
        val nowMillis = now.toInstant().toEpochMilli()
        // 由舊到新下載：每補完一段期間，該期間的推估市值就能先重建出來
        val toFetch = neededMonths
            .filter { key -> needsFetch(fetchLog[key], key.second, nowMillis) }
            .sortedWith(compareBy<Pair<String, YearMonth>>({ it.second }, { it.first }))
        val neededBySymbol = neededMonths.groupingBy { it.first }.eachCount()
        val remainingBySymbol = toFetch.groupingBy { it.first }.eachCount().toMutableMap()
        fun symbolProgress(): Map<String, Pair<Int, Int>> = neededBySymbol.mapValues { (symbol, total) ->
            (total - (remainingBySymbol[symbol] ?: 0)) to total
        }

        val symbols = neededMonths.map { it.first }.toSet()
        suspend fun rebuild(): List<tw.com.investlife.domain.model.DailySnapshot> =
            rebuildEstimatedSnapshots(accounts, transactions, lots, symbols, startDate, endDate)

        // 先用已快取的收盤價重建一次：即使這次執行被系統中途停止，先前下載的成果也會反映在畫面上
        rebuild()

        var fetched = 0
        var stoppedEarly = false
        var blocked = false
        onProgress(
            Progress(
                fetchedMonths = 0,
                totalMonths = toFetch.size,
                currentSymbol = toFetch.firstOrNull()?.first,
                currentMonth = toFetch.firstOrNull()?.second,
                symbolProgress = symbolProgress(),
            ),
        )
        for ((index, key) in toFetch.withIndex()) {
            if (System.currentTimeMillis() - startedAt > timeBudgetMillis) {
                stoppedEarly = true
                break
            }
            if (index > 0) delay(requestIntervalWithJitter())
            val (symbol, month) = key
            val closes = fetchMonth(symbol, month, marketBySymbol[symbol])
            if (closes == null) {
                // 逾時、被限流或回應異常：停止下載，保留已完成的部分，交由排程拉長間隔後續傳
                stoppedEarly = true
                blocked = true
                break
            }
            stockPriceHistoryRepository.upsertCloses(closes)
            stockPriceHistoryRepository.markFetched(symbol, month, System.currentTimeMillis())
            fetched++
            remainingBySymbol[symbol] = (remainingBySymbol[symbol] ?: 1) - 1
            // 背景工作可能被系統（電量／配額）中途停止，因此每下載幾個月份就先重建一次
            if (fetched % REBUILD_EVERY_MONTHS == 0) rebuild()
            val next = toFetch.getOrNull(index + 1)
            onProgress(
                Progress(
                    fetchedMonths = fetched,
                    totalMonths = toFetch.size,
                    currentSymbol = next?.first,
                    currentMonth = next?.second,
                    symbolProgress = symbolProgress(),
                ),
            )
        }
        val pendingMonths = if (stoppedEarly) toFetch.size - fetched else 0
        onProgress(
            Progress(
                fetchedMonths = fetched,
                totalMonths = toFetch.size,
                phase = Phase.REBUILDING,
                symbolProgress = symbolProgress(),
            ),
        )

        // 3. 以目前已有的股價重建推估快照
        val estimated = rebuild()

        Outcome(
            estimatedSnapshotDays = estimated.map { it.date }.distinct().size,
            pendingMonths = pendingMonths,
            earliestDate = estimated.minOfOrNull { it.date },
            wasBlocked = blocked,
        )
    }

    /**
     * 以本機已有的收盤價重建所有推估快照（刪除舊推估、寫入新推估；實際快照的日期一律略過）。
     */
    private suspend fun rebuildEstimatedSnapshots(
        accounts: List<tw.com.investlife.domain.model.Account>,
        transactions: List<tw.com.investlife.domain.model.Transaction>,
        lots: List<tw.com.investlife.domain.model.InventoryLot>,
        symbols: Set<String>,
        startDate: LocalDate,
        endDate: LocalDate,
    ): List<tw.com.investlife.domain.model.DailySnapshot> {
        val closes = stockPriceHistoryRepository.getCloses(
            symbols,
            startDate.minusDays(HistoricalSnapshotBuilder.MAX_CARRY_FORWARD_DAYS),
            endDate,
        )
        val tradingDates = closes.map { it.date }.filter { !it.isBefore(startDate) }.distinct().sorted()

        val matches = tradeLotMatchRepository.observeAll().first()
        val cashFlows = cashFlowRepository.observeAll().first()
        val dividends = dividendRepository.observeAll().first()
        val pledgeLoans = pledgeRepository.observeAllLoans().first()
        val pledgeEvents = pledgeRepository.observeAllEvents().first()
        val splits = stockSplitRepository.observeAllSplits().first()
        val realSnapshotDates = dailySnapshotRepository.getAll()
            .filter { !it.isEstimated }
            .groupBy { it.accountId }
            .mapValues { (_, list) -> list.map { it.date }.toSet() }

        val estimated = accounts.flatMap { account ->
            snapshotBuilder.build(
                ledger = HistoricalSnapshotBuilder.AccountLedger(
                    account = account,
                    transactions = transactions.filter { it.accountId == account.id },
                    lots = lots.filter { it.accountId == account.id },
                    matches = matches.filter { it.accountId == account.id },
                    cashFlows = cashFlows.filter { it.accountId == account.id },
                    dividends = dividends.filter { it.accountId == account.id },
                    pledgeLoans = pledgeLoans.filter { it.accountId == account.id },
                    pledgeEvents = pledgeEvents,
                ),
                splits = splits,
                closes = closes,
                dates = tradingDates,
                skipDates = realSnapshotDates[account.id].orEmpty(),
            )
        }

        transactionRunner {
            dailySnapshotRepository.replaceEstimated(estimated)
        }
        return estimated
    }

    /**
     * 下載單一股票單月的每日收盤價；上市優先查證交所，上櫃或查無資料時改查櫃買中心。
     * 回傳 null 代表請求失敗或被擋。
     */
    private suspend fun fetchMonth(symbol: String, month: YearMonth, market: String?): List<HistoricalClose>? {
        val preferTpex = market == "OTC"
        val primary = if (preferTpex) fetchTpex(symbol, month) else fetchTwse(symbol, month)
        val result = if (primary != null && primary.isEmpty() && market == null) {
            delay(requestIntervalWithJitter())
            fetchTpex(symbol, month)
        } else {
            primary
        }
        return result?.map { (date, close) -> HistoricalClose(symbol = symbol, date = date, close = close) }
    }

    private suspend fun fetchTwse(symbol: String, month: YearMonth) = runSuspendCatching {
        val date = "%04d%02d01".format(month.year, month.monthValue)
        val body = httpClient.get(
            "https://www.twse.com.tw/rwd/zh/afterTrading/STOCK_DAY?date=$date&stockNo=$symbol&response=json",
        ) {
            header("User-Agent", USER_AGENT)
        }.bodyAsText()
        HistoricalPriceParser.parseTwse(body)
    }.getOrNull()

    private suspend fun fetchTpex(symbol: String, month: YearMonth) = runSuspendCatching {
        val date = "%04d/%02d/01".format(month.year, month.monthValue)
        val body = httpClient.get(
            "https://www.tpex.org.tw/www/zh-tw/afterTrading/tradingStock?code=$symbol&date=$date&response=json",
        ) {
            header("User-Agent", USER_AGENT)
        }.bodyAsText()
        HistoricalPriceParser.parseTpex(body)
    }.getOrNull()

    private fun requestIntervalWithJitter(): Long =
        REQUEST_INTERVAL_MS + Random.nextLong(0L, REQUEST_JITTER_MS + 1)

    companion object {
        /**
         * 每個月份請求的基本間隔。2026-12-01 實測 3.5 秒間隔在約 25 次後即被證交所封鎖查詢 API，
         * 因此放寬為 8 秒並加上最多 2 秒的隨機抖動。
         */
        const val REQUEST_INTERVAL_MS = 8_000L
        const val REQUEST_JITTER_MS = 2_000L
        const val DEFAULT_TIME_BUDGET_MS = 8 * 60 * 1000L

        /** 每下載幾個月份就先重建一次推估快照 */
        private const val REBUILD_EVERY_MONTHS = 6

        /** 當月或剛結束的月份資料可能不完整，下載後超過此時間才重抓 */
        private const val REFETCH_INCOMPLETE_AFTER_MS = 6 * 60 * 60 * 1000L

        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"

        internal fun monthsBetween(first: YearMonth, last: YearMonth): List<YearMonth> {
            if (first.isAfter(last)) return emptyList()
            return generateSequence(first) { it.plusMonths(1) }.takeWhile { !it.isAfter(last) }.toList()
        }

        /**
         * 沒下載過 → 需要；下載時間早於該月結束（次月 1 日 00:00 台北時間）→ 該月當時不完整，
         * 距上次下載超過 [REFETCH_INCOMPLETE_AFTER_MS] 才重抓；否則視為完整月份。
         */
        internal fun needsFetch(lastFetchedMillis: Long?, month: YearMonth, nowMillis: Long): Boolean {
            if (lastFetchedMillis == null) return true
            val monthCompleteMillis = month.plusMonths(1).atDay(1)
                .atStartOfDay(WorkScheduler.TAIPEI_ZONE).toInstant().toEpochMilli()
            if (lastFetchedMillis >= monthCompleteMillis) return false
            return nowMillis - lastFetchedMillis > REFETCH_INCOMPLETE_AFTER_MS
        }
    }
}
