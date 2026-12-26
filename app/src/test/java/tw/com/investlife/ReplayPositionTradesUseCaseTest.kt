package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.DirtyMark
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.EditTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.InsufficientInventoryException
import tw.com.investlife.domain.usecase.LotAllocation
import tw.com.investlife.domain.usecase.ReplayPositionTradesUseCase
import tw.com.investlife.domain.usecase.TradeNotDeletableException
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.random.Random

class ReplayPositionTradesUseCaseTest {

    private val baseDate = LocalDate.of(2026, 1, 5)
    private val symbol = "2330"

    private class Harness {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val pledgeRepo = FakePledgeRepository(store)
        val prefsRepo = FakeUserPreferencesRepository()
        val runner = FakeDatabaseTransactionRunner(store)
        val costUseCase = CalculateTradeCostUseCase()
        val splitUseCase = ApplyStockSplitUseCase()
        val dirtyDates = mutableListOf<LocalDate>()
        val invalidator = object : SnapshotInvalidator {
            override suspend fun markDirty(fromDate: LocalDate) {
                dirtyDates += fromDate
            }
            override suspend fun markMissing(fromDate: LocalDate) = Unit
            override suspend fun peek(): DirtyMark? = null
            override suspend fun clearIfUnchanged(mark: DirtyMark) = Unit
        }
        val execute = ExecuteTradeUseCase(
            transactionRunner = runner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = costUseCase,
            applyStockSplitUseCase = splitUseCase,
            pledgeRepository = pledgeRepo,
            snapshotInvalidator = invalidator,
        )
        val replay = ReplayPositionTradesUseCase(
            transactionRunner = runner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = costUseCase,
            applyStockSplitUseCase = splitUseCase,
            pledgeRepository = pledgeRepo,
            snapshotInvalidator = invalidator,
        )
        var accountId = 0L

        suspend fun open(marginRate: String = "0.06", shortRate: String = "0.002") = apply {
            accountId = accountRepo.upsertAccount(
                Account(
                    name = "測試帳戶",
                    initialCapital = BigDecimal("50000000"),
                    initialDate = LocalDate.of(2025, 1, 1),
                    marginRate = BigDecimal(marginRate),
                    shortRate = BigDecimal(shortRate),
                ),
            )
        }

        fun req(
            type: TradeType,
            shares: Long,
            price: String,
            day: Long,
            symbol: String = "2330",
            lots: List<LotAllocation>? = null,
            note: String = "",
        ) = ExecuteTradeRequest(
            accountId = accountId,
            stockSymbol = symbol,
            stockName = symbol,
            tradeType = type,
            shares = BigDecimal.valueOf(shares),
            price = BigDecimal(price),
            date = LocalDate.of(2026, 1, 5).plusDays(day),
            note = note,
            selectedLotAllocations = lots,
        )

        suspend fun trade(
            type: TradeType,
            shares: Long,
            price: String,
            day: Long,
            lots: List<LotAllocation>? = null,
        ): Transaction {
            if (!lots.isNullOrEmpty()) prefsRepo.setManualLotSelectionEnabled(true)
            return execute(req(type, shares, price, day, lots = lots)).transaction
        }

        suspend fun split(numerator: String, denominator: String, day: Long) {
            splitRepo.upsert(
                StockSplit(
                    stockSymbol = "2330",
                    effectiveDate = LocalDate.of(2026, 1, 5).plusDays(day),
                    numerator = BigDecimal(numerator),
                    denominator = BigDecimal(denominator),
                ),
            )
        }

        suspend fun stockDividend(shares: Long, day: Long): Transaction {
            val date = LocalDate.of(2026, 1, 5).plusDays(day)
            val tx = Transaction(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "2330",
                tradeType = TradeType.STOCK_DIVIDEND,
                shares = BigDecimal.valueOf(shares),
                price = BigDecimal.ZERO,
                fee = BigDecimal.ZERO,
                tax = BigDecimal.ZERO,
                netAmount = BigDecimal.ZERO,
                date = date,
                note = "股票股利",
            )
            val txId = txRepo.insert(tx)
            lotRepo.insert(
                InventoryLot(
                    accountId = accountId,
                    stockSymbol = "2330",
                    buyTxId = txId,
                    originalShares = BigDecimal.valueOf(shares),
                    remainingShares = BigDecimal.valueOf(shares),
                    unitCost = BigDecimal.ZERO,
                    buyDate = date,
                ),
            )
            return tx.copy(id = txId)
        }

        fun totalRealizedPnl(): BigDecimal =
            store.transactions.values.filter { it.isClosing }.sumOf { it.realizedPnl ?: BigDecimal.ZERO }

        fun totalInterest(): BigDecimal =
            store.transactions.values.filter { it.isClosing }.sumOf { it.interest }

        fun lotIdsByBuyTx(): Map<Long, Long> =
            store.lots.values.associate { it.buyTxId to it.id }

        fun openRemainingShares(): BigDecimal =
            store.lots.values.sumOf { it.remainingShares }
    }

    @Test
    fun backdatedSell_previewsAffectedClosingPnlAndPreservesLotIdsAndFees() = runTest {
        val h = Harness().open()
        val buy1 = h.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        val buy2 = h.trade(TradeType.BUY_CASH, 1000, "150", day = 5)
        val originalSell = h.trade(TradeType.SELL_CASH, 1000, "200", day = 20)
        val lotIdsBefore = h.lotIdsByBuyTx()
        val origFee = originalSell.fee
        val origTax = originalSell.tax
        h.dirtyDates.clear()

        // 補登第 10 天的賣出 1000 股 @ 120：會吃掉 buy1，讓第 20 天的賣出改配到 buy2（損益變小）
        val backdatedReq = h.req(TradeType.SELL_CASH, 1000, "120", day = 10)
        assertTrue(h.replay.needsReplayForNewTrade(backdatedReq))
        val preview = h.replay.previewBackdatedTrade(backdatedReq)
        assertTrue("preview 不應標記快照失效", h.dirtyDates.isEmpty())
        assertTrue("preview 不應寫入資料庫", h.store.transactions.size == 3)
        assertTrue(preview.baselineDiscrepancies.isEmpty())
        assertEquals(1, preview.affectedClosings.size)
        val impact = preview.affectedClosings.single()
        assertEquals(originalSell.id, impact.transactionId)
        assertTrue("補登賣出後，第 20 天賣出應減少約 50,000 損益：${impact.pnlDelta}", impact.pnlDelta < BigDecimal("-49000"))

        val saved = h.replay.commitBackdatedTrade(backdatedReq)
        assertTrue(saved.id > 0L)
        assertEquals(listOf(backdatedReq.date), h.dirtyDates)
        assertEquals("原本批次 id 必須保留", lotIdsBefore, h.lotIdsByBuyTx())

        val updatedSell = h.store.transactions.getValue(originalSell.id)
        assertEquals("既有手續費不可重算", 0, origFee.compareTo(updatedSell.fee))
        assertEquals("既有證交稅不可重算", 0, origTax.compareTo(updatedSell.tax))
        assertEquals(0, impact.afterRealizedPnl.compareTo(updatedSell.realizedPnl ?: BigDecimal.ZERO))

        // 核對與依日期順序輸入的結果完全相同
        val chrono = Harness().open()
        chrono.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        chrono.trade(TradeType.BUY_CASH, 1000, "150", day = 5)
        chrono.trade(TradeType.SELL_CASH, 1000, "120", day = 10)
        chrono.trade(TradeType.SELL_CASH, 1000, "200", day = 20)
        assertEquals(0, chrono.totalRealizedPnl().compareTo(h.totalRealizedPnl()))
        assertEquals(0, chrono.openRemainingShares().compareTo(h.openRemainingShares()))
    }

    @Test
    fun backdatedSell_reportsBaselineDiscrepancy_whenStoredPnlDiffersFromRule() = runTest {
        val h = Harness().open()
        h.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        val sell = h.trade(TradeType.SELL_CASH, 500, "150", day = 10)
        // 模擬舊版規則產生的不同已實現損益
        h.store.transactions[sell.id] = sell.copy(realizedPnl = (sell.realizedPnl ?: BigDecimal.ZERO).add(BigDecimal("777")))

        val preview = h.replay.previewBackdatedTrade(h.req(TradeType.SELL_CASH, 200, "130", day = 5))
        assertEquals(1, preview.baselineDiscrepancies.size)
        assertEquals(sell.id, preview.baselineDiscrepancies.single().transactionId)
        assertEquals(0, BigDecimal("-777").compareTo(preview.baselineDiscrepancies.single().pnlDelta))
    }

    @Test
    fun backdatedSell_rejectsWhenManualLotSelectionRunsOut_andDoesNotMarkDirty() = runTest {
        val h = Harness().open()
        val buy1 = h.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        val buy2 = h.trade(TradeType.BUY_CASH, 1000, "120", day = 2)
        val lot2 = h.store.lots.values.single { it.buyTxId == buy2.id }
        // 第 10 天手動指定賣出 lot2（非 FIFO）
        h.trade(TradeType.SELL_CASH, 1000, "150", day = 10, lots = listOf(LotAllocation(lot2.id, BigDecimal("1000"))))
        h.dirtyDates.clear()

        // 在第 5 天補登賣出 1500 股，FIFO 會吃掉 lot1(1000) + lot2(500)，讓第 10 天手動指定的 lot2 不足
        try {
            h.replay.commitBackdatedTrade(h.req(TradeType.SELL_CASH, 1500, "140", day = 5))
            fail("應拒絕補登以免默默改配手動指定批次")
        } catch (e: InsufficientInventoryException) {
            assertTrue(e.message.orEmpty().contains("手動指定"))
        }
        assertTrue(h.dirtyDates.isEmpty())
    }

    @Test
    fun backdatedSell_rejectsWhenPledgeCollateralInsufficientOnHistoricalDate() = runTest {
        val h = Harness().open()
        h.trade(TradeType.BUY_CASH, 2000, "100", day = 0)
        val loanId = h.pledgeRepo.upsertLoan(
            PledgeLoan(
                accountId = h.accountId,
                lender = "券商",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                annualRate = BigDecimal("0.025"),
                startDate = baseDate.plusDays(1),
            ),
        )
        h.pledgeRepo.upsertCollateral(
            PledgeCollateral(
                loanId = loanId,
                stockSymbol = symbol,
                stockName = symbol,
                shares = BigDecimal("1500"),
                source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                sourceAccountId = h.accountId,
                pledgedDate = baseDate.plusDays(2),
            ),
        )
        h.trade(TradeType.SELL_CASH, 500, "120", day = 10)
        h.dirtyDates.clear()

        try {
            h.replay.commitBackdatedTrade(h.req(TradeType.SELL_CASH, 100, "115", day = 5))
            fail("質押 1500 股時不可補登賣出導致剩餘不足")
        } catch (e: InsufficientInventoryException) {
            assertTrue(e.message.orEmpty().contains("質押"))
        }
        assertTrue(h.dirtyDates.isEmpty())
    }

    @Test
    fun backdatedSell_rejectsPledgeCollateralOnIntermediateNoTradeDate() = runTest {
        val h = Harness().open()
        h.trade(TradeType.BUY_CASH, 2000, "100", day = 0)
        val loanId = h.pledgeRepo.upsertLoan(
            PledgeLoan(
                accountId = h.accountId,
                lender = "券商",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                annualRate = BigDecimal("0.025"),
                startDate = baseDate.plusDays(7),
            ),
        )
        h.pledgeRepo.upsertCollateral(
            PledgeCollateral(
                loanId = loanId,
                stockSymbol = symbol,
                stockName = symbol,
                shares = BigDecimal("1500"),
                source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                sourceAccountId = h.accountId,
                pledgedDate = baseDate.plusDays(7), // 第 7 天沒有任何交易
            ),
        )
        h.trade(TradeType.BUY_CASH, 500, "105", day = 8)
        h.trade(TradeType.SELL_CASH, 500, "120", day = 10)
        h.dirtyDates.clear()

        try {
            h.replay.commitBackdatedTrade(h.req(TradeType.SELL_CASH, 600, "115", day = 5))
            fail("第 7 天無交易日仍應檢查質押股數不足")
        } catch (e: InsufficientInventoryException) {
            assertTrue(e.message.orEmpty().contains("質押"))
        }
        assertTrue(h.dirtyDates.isEmpty())
    }

    @Test
    fun randomizedLedger_chronologicalVsShuffledBackdatedEntry_matchIdentically() = runTest {
        val closingTypes = setOf(
            TradeType.SELL_CASH,
            TradeType.SELL_MARGIN,
            TradeType.BUY_SHORT,
            TradeType.DAY_TRADE_BUY_FIRST,
            TradeType.DAY_TRADE_SELL_FIRST,
        )
        val splitRatios = listOf("2" to "1", "1" to "2")
        var checked = 0
        repeat(60) { seed ->
            val random = Random(seed)
            data class Event(val type: TradeType, val shares: Long, val price: String, val day: Long)
            val events = mutableListOf<Event>()
            val splits = mutableListOf<Triple<String, String, Long>>()

            var day = 0L
            var cashShares = 0L
            var marginShares = 0L
            var shortShares = 0L
            var hasSplit = false

            repeat(12) { step ->
                day += random.nextLong(1, 5)
                if (!hasSplit && step == 5 && random.nextInt(3) == 0 && cashShares >= 200) {
                    val (n, d) = splitRatios.random(random)
                    splits += Triple(n, d, day)
                    if (n == "2") {
                        cashShares *= 2; marginShares *= 2; shortShares *= 2
                    } else {
                        cashShares /= 2; marginShares /= 2; shortShares /= 2
                    }
                    hasSplit = true
                    day += 2
                }
                val choice = random.nextInt(9)
                val price = random.nextInt(80, 220).toString()
                when (choice) {
                    0 -> { val s = random.nextLong(1, 4) * 200; events += Event(TradeType.BUY_CASH, s, price, day); cashShares += s }
                    1 -> if (cashShares >= 200) { val s = 200L; events += Event(TradeType.SELL_CASH, s, price, day); cashShares -= s }
                    2 -> { val s = random.nextLong(1, 3) * 200; events += Event(TradeType.BUY_MARGIN, s, price, day); marginShares += s }
                    3 -> if (marginShares >= 200) { val s = 200L; events += Event(TradeType.SELL_MARGIN, s, price, day); marginShares -= s }
                    4 -> { val s = random.nextLong(1, 3) * 200; events += Event(TradeType.SELL_SHORT, s, price, day); shortShares += s }
                    5 -> if (shortShares >= 200) { val s = 200L; events += Event(TradeType.BUY_SHORT, s, price, day); shortShares -= s }
                    6 -> { val s = 100L; events += Event(TradeType.STOCK_DIVIDEND, s, "0", day); cashShares += s }
                    7 -> { val s = 1000L; events += Event(TradeType.DAY_TRADE_BUY_FIRST, s, price, day) }
                    8 -> { val s = 1000L; events += Event(TradeType.DAY_TRADE_SELL_FIRST, s, price, day) }
                }
            }
            if (events.none { it.type in closingTypes }) return@repeat

            val chrono = Harness().open()
            splits.forEach { (n, d, sd) -> chrono.split(n, d, sd) }
            events.forEach { e ->
                if (e.type == TradeType.STOCK_DIVIDEND) {
                    chrono.stockDividend(e.shares, e.day)
                } else {
                    chrono.trade(e.type, e.shares, e.price, e.day)
                }
            }

            val shuffled = Harness().open()
            splits.forEach { (n, d, sd) -> shuffled.split(n, d, sd) }
            // 股票股利不由 ExecuteTradeUseCase 建立，先寫入後再將其餘交易打亂並走補登重算流程
            events.filter { it.type == TradeType.STOCK_DIVIDEND }.forEach { e ->
                shuffled.stockDividend(e.shares, e.day)
            }
            val permuted = events.filter { it.type != TradeType.STOCK_DIVIDEND }.shuffled(random)
            var ok = true
            for (e in permuted) {
                val r = shuffled.req(e.type, e.shares, e.price, e.day)
                val inserted = runCatching {
                    if (shuffled.replay.needsReplayForNewTrade(r)) {
                        shuffled.replay.commitBackdatedTrade(r)
                    } else {
                        shuffled.execute(r).transaction
                    }
                }.isSuccess
                if (!inserted) {
                    ok = false
                    break
                }
            }
            if (!ok) return@repeat
            checked++
            if (chrono.totalRealizedPnl().compareTo(shuffled.totalRealizedPnl()) != 0 ||
                chrono.totalInterest().compareTo(shuffled.totalInterest()) != 0 ||
                chrono.openRemainingShares().compareTo(shuffled.openRemainingShares()) != 0
            ) {
                val cList = chrono.store.transactions.values.sortedWith(compareBy({ it.date }, { it.id }))
                    .joinToString("\n") { "C ${it.date} id=${it.id} ${it.tradeType} s=${it.shares} p=${it.price} fee=${it.fee} tax=${it.tax} pnl=${it.realizedPnl} int=${it.interest}" }
                val sList = shuffled.store.transactions.values.sortedWith(compareBy({ it.date }, { it.id }))
                    .joinToString("\n") { "S ${it.date} id=${it.id} ${it.tradeType} s=${it.shares} p=${it.price} fee=${it.fee} tax=${it.tax} pnl=${it.realizedPnl} int=${it.interest}" }
                fail("seed=$seed mismatch splits=$splits\n$cList\n---\n$sList")
            }
        }
        assertTrue("隨機測試成功比對筆數不足：$checked", checked >= 15)
    }
}
