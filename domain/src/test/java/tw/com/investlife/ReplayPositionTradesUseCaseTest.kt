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
    fun manualSelectionFlag_isRecordedByBackdatedEntryAndClearedByEdit() = runTest {
        val h = Harness().open()
        h.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        val buy2 = h.trade(TradeType.BUY_CASH, 1000, "120", day = 2)
        val fifoSale = h.trade(TradeType.SELL_CASH, 500, "150", day = 20)
        val lot2 = h.store.lots.values.single { it.buyTxId == buy2.id }

        val manualSale = h.replay.commitBackdatedTrade(
            h.req(TradeType.SELL_CASH, 500, "140", day = 10, lots = listOf(LotAllocation(lot2.id, BigDecimal("500")))),
        )
        assertEquals(true, h.store.transactions.getValue(manualSale.id).isManualLotSelection)
        assertEquals(false, h.store.transactions.getValue(fifoSale.id).isManualLotSelection)
        assertEquals("開倉不記錄", null, h.store.transactions.getValue(buy2.id).isManualLotSelection)

        fun edit(note: String, price: String) = EditTradeRequest(
            transactionId = manualSale.id,
            tradeType = TradeType.SELL_CASH,
            shares = BigDecimal("500"),
            price = BigDecimal(price),
            date = manualSale.date,
            note = note,
        )
        h.replay.commitEditTrade(edit(note = "只改備註", price = "140"))
        assertEquals("只改備註要保留", true, h.store.transactions.getValue(manualSale.id).isManualLotSelection)

        assertTrue(h.replay.previewEditTrade(edit(note = "", price = "145")).resetManualAllocationOnTarget)
        h.replay.commitEditTrade(edit(note = "", price = "145"))
        assertEquals(false, h.store.transactions.getValue(manualSale.id).isManualLotSelection)
    }

    @Test
    fun backdatedBuy_onSameDayAsExistingBuy_isClosedAfterIt() = runTest {
        val h = Harness().open()
        val first = h.trade(TradeType.BUY_CASH, 100, "100", day = 0)
        val sell = h.trade(TradeType.SELL_CASH, 100, "120", day = 10)
        // 同一天後來又補登兩筆，賣出仍應沖銷最早記錄的那一筆
        h.replay.commitBackdatedTrade(h.req(TradeType.BUY_CASH, 100, "110", day = 0))
        h.replay.commitBackdatedTrade(h.req(TradeType.BUY_CASH, 100, "115", day = 0))

        fun closedBy(closing: Transaction) = h.store.matches.values.filter { it.closeTxId == closing.id }
            .map { h.store.transactions.getValue(it.openTxId).price.toPlainString() }
        assertEquals(listOf("100"), closedBy(sell))
        assertEquals(first.id, h.store.matches.values.single().openTxId)
        assertEquals(sell.realizedPnl, h.store.transactions.getValue(sell.id).realizedPnl)
        // 之後再賣，依記錄順序沖銷下一筆
        assertEquals(listOf("110"), closedBy(h.trade(TradeType.SELL_CASH, 100, "120", day = 11)))
    }

    @Test
    fun previewBackdatedClose_matchesWhatIsSaved() = runTest {
        val h = Harness().open()
        h.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        h.trade(TradeType.BUY_CASH, 1000, "150", day = 5)
        // 較晚的賣出已用掉第一批，補登的賣出仍應配到第一批
        h.trade(TradeType.SELL_CASH, 1000, "200", day = 20)
        val request = h.req(TradeType.SELL_CASH, 1000, "120", day = 10)

        val preview = checkNotNull(h.replay.previewBackdatedClose(request))
        val saved = h.replay.commitBackdatedTrade(request)

        assertEquals(0, saved.realizedPnl?.compareTo(preview.realizedPnl))
        assertEquals(0, saved.netAmount.compareTo(preview.netAmount))
        assertTrue("第一批成本 100、賣 120 應獲利：${preview.realizedPnl}", checkNotNull(preview.realizedPnl) > BigDecimal("19000"))
    }

    @Test
    fun previewBackdatedClose_returnsNullWhenSharesWereNotEnoughThen() = runTest {
        val h = Harness().open()
        h.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        h.trade(TradeType.BUY_CASH, 1000, "150", day = 15)
        h.trade(TradeType.SELL_CASH, 500, "200", day = 20)

        assertEquals(null, h.replay.previewBackdatedClose(h.req(TradeType.SELL_CASH, 1200, "120", day = 10)))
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
        val splitRatios = listOf("2" to "1", "1" to "2", "3" to "2")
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

    @Test
    fun editTrade_thenEditBack_restoresExactTransactionsLotsAndMatches() = runTest {
        val h = Harness().open()
        val buy1 = h.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        h.trade(TradeType.BUY_CASH, 1000, "150", day = 5)
        val sell = h.trade(TradeType.SELL_CASH, 1000, "200", day = 20)

        val origTxs = h.store.transactions.toMap()
        val origLots = h.store.lots.toMap()
        val origMatches = h.store.matches.values.sortedWith(compareBy({ it.closeTxId }, { it.lotId }, { it.matchedShares }))
        h.dirtyDates.clear()

        // 改寫較早買進的價格與日期，應改變後續賣出的已實現損益
        val editReq = EditTradeRequest(
            transactionId = buy1.id,
            tradeType = buy1.tradeType,
            shares = BigDecimal("1000"),
            price = BigDecimal("120"),
            date = buy1.date.plusDays(1),
            note = "暫時修改",
        )
        val preview = h.replay.previewEditTrade(editReq)
        assertTrue("preview 不應標記髒資料", h.dirtyDates.isEmpty())
        assertEquals(1, preview.affectedClosings.size)
        assertEquals(sell.id, preview.affectedClosings.single().transactionId)
        assertTrue(preview.affectedClosings.single().pnlDelta < BigDecimal.ZERO)

        h.replay.commitEditTrade(editReq)
        assertTrue(h.store.transactions.getValue(sell.id).realizedPnl!!.compareTo(origTxs.getValue(sell.id).realizedPnl!!) < 0)

        // 改回原本的值，資料庫所有交易、批次（含 id）、配對明細必須完全還原
        h.replay.commitEditTrade(
            EditTradeRequest(
                transactionId = buy1.id,
                tradeType = buy1.tradeType,
                shares = buy1.shares,
                price = buy1.price,
                date = buy1.date,
                note = buy1.note,
            ),
        )

        assertEquals(origTxs.keys, h.store.transactions.keys)
        for ((id, orig) in origTxs) {
            val now = h.store.transactions.getValue(id)
            assertEquals("tx=$id date", orig.date, now.date)
            assertEquals("tx=$id fee", 0, orig.fee.compareTo(now.fee))
            assertEquals("tx=$id tax", 0, orig.tax.compareTo(now.tax))
            assertEquals("tx=$id netAmount", 0, orig.netAmount.compareTo(now.netAmount))
            assertEquals("tx=$id interest", 0, orig.interest.compareTo(now.interest))
            assertEquals("tx=$id realizedPnl", orig.realizedPnl?.compareTo(now.realizedPnl ?: BigDecimal.ZERO) ?: 0, 0)
            assertEquals("tx=$id note", orig.note, now.note)
        }
        assertEquals(origLots.keys, h.store.lots.keys)
        for ((id, orig) in origLots) {
            val now = h.store.lots.getValue(id)
            assertEquals("lot=$id buyTxId", orig.buyTxId, now.buyTxId)
            assertEquals("lot=$id buyDate", orig.buyDate, now.buyDate)
            assertEquals("lot=$id remainingShares", 0, orig.remainingShares.compareTo(now.remainingShares))
            assertEquals("lot=$id unitCost", 0, orig.unitCost.compareTo(now.unitCost))
        }
        val restoredMatches = h.store.matches.values.sortedWith(compareBy({ it.closeTxId }, { it.lotId }, { it.matchedShares }))
        assertEquals(origMatches.size, restoredMatches.size)
        origMatches.zip(restoredMatches).forEach { (orig, now) ->
            assertEquals(orig.closeTxId, now.closeTxId)
            assertEquals(orig.openTxId, now.openTxId)
            assertEquals(orig.lotId, now.lotId)
            assertEquals(0, orig.matchedShares.compareTo(now.matchedShares))
            assertEquals(0, orig.allocatedCostBasis.compareTo(now.allocatedCostBasis))
            assertEquals(0, orig.allocatedNetProceeds.compareTo(now.allocatedNetProceeds))
            assertEquals(0, orig.allocatedFee.compareTo(now.allocatedFee))
            assertEquals(0, orig.allocatedTax.compareTo(now.allocatedTax))
            assertEquals(0, orig.realizedPnl.compareTo(now.realizedPnl))
        }
    }

    @Test
    fun editTrade_buyPriceAndDateChange_cascadesPnlAndMarginInterest() = runTest {
        val h = Harness().open(marginRate = "0.06")
        val marginBuy = h.trade(TradeType.BUY_MARGIN, 1000, "100", day = 0)
        val marginSell = h.trade(TradeType.SELL_MARGIN, 1000, "150", day = 30)
        h.dirtyDates.clear()

        val editReq = EditTradeRequest(
            transactionId = marginBuy.id,
            tradeType = TradeType.BUY_MARGIN,
            shares = BigDecimal("1000"),
            price = BigDecimal("110"),
            date = baseDate.plusDays(10),
            note = "修正買進日與價格",
        )
        val preview = h.replay.previewEditTrade(editReq)
        assertEquals(1, preview.affectedClosings.size)
        val impact = preview.affectedClosings.single()
        assertEquals(marginSell.id, impact.transactionId)
        assertTrue("融資損益應改變", impact.pnlDelta.signum() != 0)
        assertTrue("持有天數減少，融資利息應變小：${impact.interestDelta}", impact.interestDelta < BigDecimal.ZERO)

        h.replay.commitEditTrade(editReq)
        assertEquals(listOf(marginBuy.date), h.dirtyDates)
        val updatedSell = h.store.transactions.getValue(marginSell.id)
        assertEquals(0, impact.afterRealizedPnl.compareTo(updatedSell.realizedPnl ?: BigDecimal.ZERO))
        assertEquals(0, impact.afterInterest.compareTo(updatedSell.interest))
    }

    @Test
    fun editTrade_rejectedWhenReducingBuyBreaksLaterSellOrPledge() = runTest {
        val h = Harness().open()
        val buy = h.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        h.trade(TradeType.SELL_CASH, 800, "120", day = 10)
        val snapshotTxs = h.store.transactions.toMap()
        val snapshotLots = h.store.lots.toMap()
        h.dirtyDates.clear()

        try {
            h.replay.commitEditTrade(
                EditTradeRequest(
                    transactionId = buy.id,
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal("500"),
                    price = BigDecimal("100"),
                    date = buy.date,
                    note = "",
                ),
            )
            fail("縮減買進股數導致後續賣出不足應被拒絕")
        } catch (_: InsufficientInventoryException) {
            // expected
        }
        assertEquals(snapshotTxs, h.store.transactions.toMap())
        assertEquals(snapshotLots, h.store.lots.toMap())
        assertTrue(h.dirtyDates.isEmpty())

        // 質押情境
        val hp = Harness().open()
        val buyP = hp.trade(TradeType.BUY_CASH, 2000, "100", day = 0)
        val loanId = hp.pledgeRepo.upsertLoan(
            PledgeLoan(
                accountId = hp.accountId,
                lender = "券商",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                annualRate = BigDecimal("0.025"),
                startDate = baseDate.plusDays(1),
            ),
        )
        hp.pledgeRepo.upsertCollateral(
            PledgeCollateral(
                loanId = loanId,
                stockSymbol = symbol,
                stockName = symbol,
                shares = BigDecimal("1500"),
                source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                sourceAccountId = hp.accountId,
                pledgedDate = baseDate.plusDays(2),
            ),
        )
        hp.dirtyDates.clear()
        try {
            hp.replay.commitEditTrade(
                EditTradeRequest(
                    transactionId = buyP.id,
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal("1000"),
                    price = BigDecimal("100"),
                    date = buyP.date,
                    note = "",
                ),
            )
            fail("縮減買進股數低於質押股數應被拒絕")
        } catch (e: InsufficientInventoryException) {
            assertTrue(e.message.orEmpty().contains("質押"))
        }
        assertTrue(hp.dirtyDates.isEmpty())
    }

    @Test
    fun editTrade_stockDividendRejected() = runTest {
        val h = Harness().open()
        val divTx = h.stockDividend(shares = 100, day = 0)
        h.dirtyDates.clear()

        try {
            h.replay.previewEditTrade(
                EditTradeRequest(
                    transactionId = divTx.id,
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal("100"),
                    price = BigDecimal("10"),
                    date = divTx.date,
                    note = "",
                ),
            )
            fail("股票股利不可透過修改交易修改")
        } catch (_: TradeNotDeletableException) {
            // expected
        }
        assertTrue(h.dirtyDates.isEmpty())
    }

    @Test
    fun editTrade_noteOnlyPreservesExactFeeTaxAndLots() = runTest {
        val h = Harness().open()
        val buy = h.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        // 模擬券商對帳單自訂手續費與證交稅
        h.store.transactions[buy.id] = buy.copy(fee = BigDecimal("77"), tax = BigDecimal("11"))
        val origLots = h.store.lots.toMap()
        val origMatches = h.store.matches.toMap()
        h.dirtyDates.clear()

        val preview = h.replay.previewEditTrade(
            EditTradeRequest(
                transactionId = buy.id,
                tradeType = buy.tradeType,
                shares = buy.shares,
                price = buy.price,
                date = buy.date,
                note = "更新備註",
            ),
        )
        assertTrue(preview.affectedClosings.isEmpty())
        assertTrue(preview.baselineDiscrepancies.isEmpty())

        val updated = h.replay.commitEditTrade(
            EditTradeRequest(
                transactionId = buy.id,
                tradeType = buy.tradeType,
                shares = buy.shares,
                price = buy.price,
                date = buy.date,
                note = "更新備註",
            ),
        )
        assertEquals("更新備註", updated.note)
        assertEquals(0, BigDecimal("77").compareTo(updated.fee))
        assertEquals(0, BigDecimal("11").compareTo(updated.tax))
        assertEquals(origLots, h.store.lots.toMap())
        assertEquals(origMatches, h.store.matches.toMap())
        assertTrue("僅改備註不應標記快照失效", h.dirtyDates.isEmpty())
    }

    @Test
    fun editTrade_whenBaselineFifoFails_preservesOtherManualAllocations() = runTest {
        val h = Harness().open()
        val buy1 = h.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        val lot1 = h.store.lots.values.single { it.buyTxId == buy1.id }
        // day 10 賣出 lot1（1000 股）
        val sell1 = h.trade(TradeType.SELL_CASH, 1000, "150", day = 10, lots = listOf(LotAllocation(lot1.id, BigDecimal("1000"))))
        val buy2 = h.trade(TradeType.BUY_CASH, 1000, "120", day = 12)
        val buy3 = h.trade(TradeType.BUY_CASH, 1000, "130", day = 14)
        val lot3 = h.store.lots.values.single { it.buyTxId == buy3.id }
        // day 15 手動指定賣出 lot3（1000 股，非 FIFO；FIFO 會選 buy2）
        val sell2 = h.trade(TradeType.SELL_CASH, 1000, "160", day = 15, lots = listOf(LotAllocation(lot3.id, BigDecimal("1000"))))

        // 模擬舊資料異常：暫將 buy1 改為 100 股
        // → day 10 前僅 buy1(100) < sell1(1000)，純 FIFO 基線一定失敗
        // → 若未以 extractStoredAllocations 保護既有配對，sell2 會被靜默改配成 buy2
        h.store.transactions[buy1.id] = buy1.copy(shares = BigDecimal("100"))
        val preview = h.replay.previewEditTrade(
            EditTradeRequest(
                transactionId = buy1.id,
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = buy1.price,
                date = buy1.date,
                note = "修正買進股數",
            ),
        )
        assertTrue(preview.affectedClosings.isEmpty())
        h.replay.commitEditTrade(
            EditTradeRequest(
                transactionId = buy1.id,
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = buy1.price,
                date = buy1.date,
                note = "修正買進股數",
            ),
        )
        assertEquals(setOf(lot1.id), h.store.matches.values.filter { it.closeTxId == sell1.id }.map { it.lotId }.toSet())
        assertEquals(setOf(lot3.id), h.store.matches.values.filter { it.closeTxId == sell2.id }.map { it.lotId }.toSet())
        // 確認 buy2 仍完整保留（未被 FIFO 誤賣）
        assertEquals(0, BigDecimal("1000").compareTo(h.store.lots.values.single { it.buyTxId == buy2.id }.remainingShares))
    }

    @Test
    fun editTrade_manualLotClose_flagsResetManualAllocationOnTarget() = runTest {
        val h = Harness().open()
        h.trade(TradeType.BUY_CASH, 1000, "100", day = 0)
        val buy2 = h.trade(TradeType.BUY_CASH, 1000, "120", day = 2)
        val lot2 = h.store.lots.values.single { it.buyTxId == buy2.id }
        val manualSell = h.trade(
            TradeType.SELL_CASH,
            1000,
            "150",
            day = 10,
            lots = listOf(LotAllocation(lot2.id, BigDecimal("1000"))),
        )

        val preview = h.replay.previewEditTrade(
            EditTradeRequest(
                transactionId = manualSell.id,
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("155"),
                date = manualSell.date,
                note = "調價",
            ),
        )
        assertTrue("修改手動指定批次的平倉應提示將重設為 FIFO", preview.resetManualAllocationOnTarget)
    }

    @Test
    fun editTrade_dayTradeFlip_removesOrphanedLotAndRemapsMatches() = runTest {
        val h = Harness().open()
        // buyFirst 先建立（id=1, day 10），再補登 sellFirst（id=2, day 5）→ sellFirst 開倉、buyFirst 平倉
        val buyFirst = h.trade(TradeType.DAY_TRADE_BUY_FIRST, 1000, "95", day = 10)
        val sellFirst = h.replay.commitBackdatedTrade(h.req(TradeType.DAY_TRADE_SELL_FIRST, 1000, "100", day = 5))
        assertTrue("初始狀態 sellFirst 應有開倉批次", h.store.lots.values.any { it.buyTxId == sellFirst.id })
        assertTrue("初始狀態 buyFirst 為平倉不應有批次", h.store.lots.values.none { it.buyTxId == buyFirst.id })

        // 把 sellFirst 的日期移到 day 10（同日 id=1 buyFirst 先執行 → 轉為開倉、id=2 sellFirst 後執行 → 轉為平倉）
        h.replay.commitEditTrade(
            EditTradeRequest(
                transactionId = sellFirst.id,
                tradeType = TradeType.DAY_TRADE_SELL_FIRST,
                shares = sellFirst.shares,
                price = sellFirst.price,
                date = baseDate.plusDays(10),
                note = "翻轉角色",
            ),
        )

        assertTrue("sellFirst 轉平倉後孤兒批次必須被刪除", h.store.lots.values.none { it.buyTxId == sellFirst.id })
        val newBuyLot = h.store.lots.values.single { it.buyTxId == buyFirst.id }
        assertEquals(0, BigDecimal.ZERO.compareTo(newBuyLot.remainingShares))
        val match = h.store.matches.values.single()
        assertEquals(sellFirst.id, match.closeTxId)
        assertEquals(buyFirst.id, match.openTxId)
        assertEquals(newBuyLot.id, match.lotId)
    }

    @Test
    fun editTrade_shortSaleAndCover_cascadesBorrowFeeAndInterest() = runTest {
        val h = Harness().open(shortRate = "0.002")
        val shortOpen = h.trade(TradeType.SELL_SHORT, 1000, "100", day = 0)
        val shortCover = h.trade(TradeType.BUY_SHORT, 1000, "90", day = 20)
        val origBorrowFee = shortOpen.borrowFee
        val origLeverage = shortOpen.leverageAmount
        h.dirtyDates.clear()

        val editReq = EditTradeRequest(
            transactionId = shortOpen.id,
            tradeType = TradeType.SELL_SHORT,
            shares = BigDecimal("1000"),
            price = BigDecimal("120"),
            date = baseDate.plusDays(5),
            note = "修正融券價與日期",
        )
        val preview = h.replay.previewEditTrade(editReq)
        assertEquals(1, preview.affectedClosings.size)
        assertEquals(shortCover.id, preview.affectedClosings.single().transactionId)
        assertTrue(preview.affectedClosings.single().pnlDelta > BigDecimal.ZERO)

        val updatedOpen = h.replay.commitEditTrade(editReq)
        assertTrue("融券價格提高，借券費應重算變大", updatedOpen.borrowFee > origBorrowFee)
        assertTrue("融券價格提高，保證金／槓桿金額應重算變大", updatedOpen.leverageAmount > origLeverage)
        assertEquals(listOf(shortOpen.date), h.dirtyDates)
        val updatedCover = h.store.transactions.getValue(shortCover.id)
        assertEquals(0, preview.affectedClosings.single().afterRealizedPnl.compareTo(updatedCover.realizedPnl ?: BigDecimal.ZERO))
    }

    @Test
    fun backdatedSell_pledgeReleasedDateAndSplitScaling() = runTest {
        val h = Harness().open()
        h.trade(TradeType.BUY_CASH, 1200, "200", day = 0)
        h.split("2", "1", day = 5) // 分割後 2400 股
        val loanId = h.pledgeRepo.upsertLoan(
            PledgeLoan(
                accountId = h.accountId,
                lender = "券商",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                annualRate = BigDecimal("0.025"),
                startDate = baseDate.plusDays(2),
            ),
        )
        h.pledgeRepo.upsertCollateral(
            PledgeCollateral(
                loanId = loanId,
                stockSymbol = symbol,
                stockName = symbol,
                shares = BigDecimal("1000"),
                source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                sourceAccountId = h.accountId,
                pledgedDate = baseDate.plusDays(2),
                releasedDate = baseDate.plusDays(12),
            ),
        )
        h.trade(TradeType.SELL_CASH, 100, "110", day = 20)
        h.dirtyDates.clear()

        // 第 8 天（分割後 2400 股、質押 1000 股已放大為 2000 股、且尚未解質）：補登賣出 500 股會只剩 1900 股 → 必須拒絕
        try {
            h.replay.commitBackdatedTrade(h.req(TradeType.SELL_CASH, 500, "105", day = 8))
            fail("分割後質押應放大為 2000 股，補登賣出 500 股應被拒絕")
        } catch (e: InsufficientInventoryException) {
            assertTrue(e.message.orEmpty().contains("質押"))
        }
        assertTrue(h.dirtyDates.isEmpty())

        // 第 14 天（解質日 day 12 之後）：補登賣出 500 股應放行
        val saved = h.replay.commitBackdatedTrade(h.req(TradeType.SELL_CASH, 500, "105", day = 14))
        assertTrue(saved.id > 0L)
        assertEquals(listOf(baseDate.plusDays(14)), h.dirtyDates)
    }

    @Test
    fun sameDayRetry_preservesPairedDayTradeRoles() = runTest {
        val h = Harness().open()
        val sellFirst = h.trade(TradeType.DAY_TRADE_SELL_FIRST, 1000, "100", day = 5)
        val buyFirst = h.trade(TradeType.DAY_TRADE_BUY_FIRST, 1000, "95", day = 5)
        // 模擬同日存在先賣後買的現股交易（id=3 SELL_CASH, id=4 BUY_CASH）→ 強制觸發同日重試排序
        val tempBuy = h.trade(TradeType.BUY_CASH, 1000, "90", day = 0)
        val sellCash = h.trade(TradeType.SELL_CASH, 1000, "110", day = 5)
        val buyCash = h.trade(TradeType.BUY_CASH, 1000, "105", day = 5)
        // 把 tempBuy 移除，使第 5 天出現 [SELL_FIRST(id=1), BUY_FIRST(id=2), SELL_CASH(id=4), BUY_CASH(id=5)] 必須重試
        h.store.transactions.remove(tempBuy.id)
        h.store.lots.entries.removeAll { it.value.buyTxId == tempBuy.id }
        h.store.matches.entries.removeAll { it.value.openTxId == tempBuy.id }

        // 修改 buyCash 價格觸發整段重算，第一順位重試會把純開倉 BUY_CASH 提前並保留當沖配對順序
        h.replay.commitEditTrade(
            EditTradeRequest(
                transactionId = buyCash.id,
                tradeType = TradeType.BUY_CASH,
                shares = buyCash.shares,
                price = BigDecimal("106"),
                date = buyCash.date,
                note = "觸發同日重試",
            ),
        )
        assertTrue("DAY_TRADE_SELL_FIRST 應維持開倉角色", !h.store.transactions.getValue(sellFirst.id).isClosing)
        assertTrue("DAY_TRADE_BUY_FIRST 應維持平倉角色", h.store.transactions.getValue(buyFirst.id).isClosing)
        assertTrue("SELL_CASH 應為平倉", h.store.transactions.getValue(sellCash.id).isClosing)
    }
}
