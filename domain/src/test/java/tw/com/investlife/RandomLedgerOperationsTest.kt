package tw.com.investlife

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.DeleteTradeUseCase
import tw.com.investlife.domain.usecase.EditTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.ReplayPositionTradesUseCase
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.random.Random

/**
 * 隨機新增、補登、修改、刪除交易，每一步都核對帳本沒有自相矛盾。
 *
 * 種子固定，失敗訊息會列出完整操作，照著做就能重現。
 */
class RandomLedgerOperationsTest {

    private val baseDate = LocalDate.of(2026, 1, 5)
    private val splitDay = 60L

    @Test
    fun cash() = check(listOf(TradeType.BUY_CASH, TradeType.BUY_CASH, TradeType.SELL_CASH))

    @Test
    fun margin() = check(listOf(TradeType.BUY_CASH, TradeType.SELL_CASH, TradeType.BUY_MARGIN, TradeType.SELL_MARGIN))

    @Test
    fun shortSale() = check(listOf(TradeType.SELL_SHORT, TradeType.BUY_SHORT, TradeType.BUY_CASH, TradeType.SELL_CASH))

    /** 當沖單筆可以是開倉也可以是平倉，依輸入順序而定，所以不和依序輸入的帳本比較 */
    @Test
    fun dayTrade() = check(
        types = listOf(
            TradeType.BUY_CASH,
            TradeType.SELL_CASH,
            TradeType.DAY_TRADE_BUY_FIRST,
            TradeType.DAY_TRADE_SELL_FIRST,
        ),
        compareWithOrderedEntry = false,
    )

    private fun check(types: List<TradeType>, compareWithOrderedEntry: Boolean = true) = runBlocking {
        for (withSplit in listOf(false, true)) {
            for (sameDayAllowed in listOf(false, true)) {
                for (seed in 1..SEEDS) {
                    runSeed(types, seed, withSplit, sameDayAllowed, compareWithOrderedEntry)
                }
            }
        }
    }

    private suspend fun runSeed(
        types: List<TradeType>,
        seed: Int,
        withSplit: Boolean,
        sameDayAllowed: Boolean,
        compareWithOrderedEntry: Boolean,
    ) {
        val random = Random(seed)
        val ledger = Ledger().open(withSplit)
        val log = mutableListOf("分割=$withSplit 同日=$sameDayAllowed seed=$seed")
        repeat(STEPS) {
            val before = ledger.describe()
            val result = runCatching { randomOperation(ledger, types, random, withSplit, sameDayAllowed, log) }
            result.exceptionOrNull()?.let { error ->
                log[log.lastIndex] += "（拒絕：${error.message}）"
                if (error !is IllegalStateException && error !is IllegalArgumentException) {
                    throw AssertionError(log.joinToString("\n"), error)
                }
                assertEquals("被拒絕的操作不可改動帳本\n" + log.joinToString("\n"), before, ledger.describe())
                return@repeat
            }
            assertEquals(log.joinToString("\n"), emptyList<String>(), ledger.problems(withSplit))
            if (compareWithOrderedEntry) {
                val ordered = Ledger().open(withSplit)
                // 同一天先記賣、後記買時無法依序輸入，只有修改與補登會自動調整當天順序
                val rebuilt = runCatching { ledger.transactionsInOrder().forEach { ordered.enter(it) } }
                if (rebuilt.isSuccess || !sameDayAllowed) {
                    rebuilt.getOrThrow()
                    assertEquals("應和依日期輸入的結果相同\n" + log.joinToString("\n"), ordered.describe(), ledger.describe())
                }
            }
        }
    }

    private suspend fun randomOperation(
        ledger: Ledger,
        types: List<TradeType>,
        random: Random,
        withSplit: Boolean,
        sameDayAllowed: Boolean,
        log: MutableList<String>,
    ) {
        val existing = ledger.transactionsInOrder()
        val usedDates = existing.map { it.date }.toSet()
        val day = if (sameDayAllowed) {
            random.nextLong(0, 40)
        } else {
            (0L until 120L).filter { baseDate.plusDays(it) !in usedDates }.random(random)
        }
        val shares = BigDecimal(random.nextInt(1, 6) * 100)
        fun price(symbol: String, date: LocalDate): BigDecimal {
            val base = if (symbol == "A") 100 + random.nextInt(-10, 11) else 50 + random.nextInt(-5, 6)
            val beforeSplit = withSplit && symbol == "A" && ChronoUnit.DAYS.between(baseDate, date) < splitDay
            return BigDecimal(if (beforeSplit) base * 4 else base)
        }

        val action = random.nextInt(10)
        when {
            action < 6 || existing.isEmpty() -> {
                val symbol = if (random.nextInt(4) == 0) "B" else "A"
                val date = baseDate.plusDays(day)
                val request = ExecuteTradeRequest(
                    accountId = ledger.accountId,
                    stockSymbol = symbol,
                    stockName = symbol,
                    tradeType = types.random(random),
                    shares = shares,
                    price = price(symbol, date),
                    date = date,
                )
                log += "新增 $date $symbol ${request.tradeType} $shares@${request.price}"
                ledger.enter(request)
            }
            action < 8 -> {
                val target = existing.random(random)
                val date = if (random.nextBoolean()) target.date else baseDate.plusDays(day)
                val request = EditTradeRequest(
                    transactionId = target.id,
                    tradeType = if (random.nextInt(3) == 0) types.random(random) else target.tradeType,
                    shares = shares,
                    price = price(target.stockSymbol, date),
                    date = date,
                    note = "",
                )
                log += "修改 #${target.id} 為 $date ${request.tradeType} $shares@${request.price}"
                ledger.replay.commitEditTrade(request)
            }
            else -> {
                val target = existing.random(random)
                log += "刪除 #${target.id}（${target.date} ${target.tradeType}）"
                ledger.delete(target.id)
            }
        }
    }

    private class Ledger {
        private val store = InMemoryLedgerStore()
        private val runner = FakeDatabaseTransactionRunner(store)
        private val accounts = FakeAccountRepository(store)
        private val transactions = FakeTransactionRepository(store)
        private val lots = FakeInventoryLotRepository(store)
        private val matches = FakeTradeLotMatchRepository(store)
        private val splits = FakeStockSplitRepository(store)
        private val pledges = FakePledgeRepository(store)
        private val preferences = FakeUserPreferencesRepository()
        private val cost = CalculateTradeCostUseCase()
        private val applySplit = ApplyStockSplitUseCase()
        private val execute = ExecuteTradeUseCase(
            transactionRunner = runner,
            accountRepository = accounts,
            transactionRepository = transactions,
            inventoryLotRepository = lots,
            tradeLotMatchRepository = matches,
            stockSplitRepository = splits,
            userPreferencesRepository = preferences,
            calculateTradeCostUseCase = cost,
            applyStockSplitUseCase = applySplit,
            pledgeRepository = pledges,
        )
        val replay = ReplayPositionTradesUseCase(
            transactionRunner = runner,
            accountRepository = accounts,
            transactionRepository = transactions,
            inventoryLotRepository = lots,
            tradeLotMatchRepository = matches,
            stockSplitRepository = splits,
            userPreferencesRepository = preferences,
            calculateTradeCostUseCase = cost,
            applyStockSplitUseCase = applySplit,
            pledgeRepository = pledges,
        )
        val delete = DeleteTradeUseCase(
            transactionRunner = runner,
            transactionRepository = transactions,
            inventoryLotRepository = lots,
            tradeLotMatchRepository = matches,
            stockSplitRepository = splits,
            pledgeRepository = pledges,
            applyStockSplitUseCase = applySplit,
            replayPositionTradesUseCase = replay,
            recurringScheduleRepository = FakeRecurringScheduleRepository(),
            snapshotInvalidator = NoOpSnapshotInvalidator,
        )
        private val metrics = CalculateAccountMetricsUseCase(
            accountRepository = accounts,
            cashFlowRepository = FakeCashFlowRepository(store),
            transactionRepository = transactions,
            inventoryLotRepository = lots,
            dividendRepository = FakeDividendRepository(store),
            stockSplitRepository = splits,
            userPreferencesRepository = preferences,
            applyStockSplitUseCase = applySplit,
            calculateTradeCostUseCase = cost,
            pledgeRepository = pledges,
        )
        var accountId = 0L

        suspend fun open(withSplit: Boolean) = apply {
            accountId = accounts.upsertAccount(
                Account(
                    name = "測試帳戶",
                    initialCapital = BigDecimal("1000000000"),
                    initialDate = LocalDate.of(2025, 1, 1),
                ),
            )
            if (withSplit) {
                splits.upsert(
                    StockSplit(
                        stockSymbol = "A",
                        effectiveDate = LocalDate.of(2026, 3, 6),
                        numerator = BigDecimal(4),
                        denominator = BigDecimal.ONE,
                    ),
                )
            }
        }

        fun transactionsInOrder(): List<Transaction> =
            store.transactions.values.sortedWith(compareBy({ it.date }, { it.id }))

        /** 和新增交易畫面相同：之後已有平倉時整段重算，否則直接寫入 */
        suspend fun enter(request: ExecuteTradeRequest) {
            if (replay.needsReplayForNewTrade(request)) replay.commitBackdatedTrade(request) else execute(request)
        }

        /** 沿用原本記錄的手續費與稅；修改其他交易時，已記錄的費用不會重算 */
        suspend fun enter(recorded: Transaction) = enter(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = recorded.stockSymbol,
                stockName = recorded.stockName,
                tradeType = recorded.tradeType,
                shares = recorded.shares,
                price = recorded.price,
                date = recorded.date,
                overrideFee = recorded.fee,
                overrideTax = recorded.tax,
            ),
        )

        fun describe(): List<String> {
            val lotByTxId = store.lots.values.associateBy { it.buyTxId }
            return transactionsInOrder().map { tx ->
                "${tx.date} ${tx.stockSymbol} ${tx.tradeType} ${tx.shares.toPlainString()}@${tx.price} " +
                    "淨額=${money(tx.netAmount)} 利息=${money(tx.interest)} 損益=${money(tx.realizedPnl)} " +
                    "剩餘=${money(lotByTxId[tx.id]?.remainingShares)}"
            }
        }

        suspend fun problems(withSplit: Boolean): List<String> = buildList {
            val lots = store.lots.values
            lots.filter { it.remainingShares.signum() < 0 || it.remainingShares > it.originalShares }
                .forEach { add("批次剩餘股數不合理：$it") }
            lots.filter { it.buyTxId !in store.transactions }.forEach { add("批次沒有對應的交易：$it") }
            store.matches.values
                .filter { it.closeTxId !in store.transactions || it.openTxId !in store.transactions || it.lotId !in store.lots }
                .forEach { add("配對沒有對應的交易或批次：$it") }
            for (tx in store.transactions.values) {
                val matched = store.matches.values.filter { it.closeTxId == tx.id }
                if (!tx.isClosing) {
                    if (matched.isNotEmpty() || lots.count { it.buyTxId == tx.id } != 1) add("開倉的批次或配對不正確：$tx")
                    continue
                }
                if (differs(matched.sumOf { it.matchedShares }, tx.shares, "0.001")) add("配對股數和交易不同：$tx")
                if (differs(matched.sumOf { it.realizedPnl }, tx.realizedPnl, "0.05")) add("配對損益和交易不同：$tx")
            }
            if (!withSplit) addAll(inventoryProblems())
            addAll(netAssetProblems())
        }

        private fun inventoryProblems(): List<String> =
            store.transactions.values.groupBy { it.stockSymbol }.mapNotNull { (symbol, txs) ->
                val expected = txs.sumOf { if (it.isClosing) it.shares.negate() else it.shares }
                val actual = store.lots.values.filter { it.stockSymbol == symbol }.sumOf { it.remainingShares }
                "$symbol 庫存 $actual，應為 $expected".takeIf { actual.compareTo(expected) != 0 }
            }

        /** 淨資產的增減要等於已實現損益加上庫存漲跌，扣掉尚未回補的借券費 */
        private suspend fun netAssetProblems(): List<String> {
            val summary = metrics(
                accountId = accountId,
                currentPrices = mapOf("A" to BigDecimal(100), "B" to BigDecimal(50)),
                valuationDate = LocalDate.of(2026, 12, 20),
            )
            val openBorrowFee = store.lots.values.sumOf { lot ->
                store.transactions.getValue(lot.buyTxId).borrowFee.multiply(lot.remainingShares)
                    .divide(lot.originalShares, 8, RoundingMode.HALF_UP)
            }
            val expected = summary.realizedPnl + summary.stockMarketValue - summary.rawStockCostBasis - openBorrowFee
            val actual = summary.netAssetValue - summary.investedCapital
            return if (differs(actual, expected, "5")) listOf("淨資產增減 $actual，應為 $expected") else emptyList()
        }

        private fun differs(actual: BigDecimal, expected: BigDecimal?, tolerance: String): Boolean =
            actual.subtract(expected ?: BigDecimal.ZERO).abs() > BigDecimal(tolerance)

        private fun money(value: BigDecimal?): String? = value?.setScale(2, RoundingMode.HALF_UP)?.toPlainString()
    }

    private companion object {
        const val SEEDS = 40
        const val STEPS = 18
    }
}
