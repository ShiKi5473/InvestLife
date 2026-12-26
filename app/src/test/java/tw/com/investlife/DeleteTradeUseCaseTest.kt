package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.DirtyMark
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.DeleteTradeUseCase
import tw.com.investlife.domain.usecase.EditTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.InsufficientInventoryException
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.domain.usecase.LotAllocation
import tw.com.investlife.domain.usecase.ReplayPositionTradesUseCase
import tw.com.investlife.domain.usecase.TradeNotDeletableException
import tw.com.investlife.ui.account.detail.SellableHoldingOption
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.random.Random

class DeleteTradeUseCaseTest {

    private val start = LocalDate.of(2025, 1, 6)

    private inner class Ledger {
        val store = InMemoryLedgerStore()
        val pledgeRepo = FakePledgeRepository(store)
        val recurringRepo = FakeRecurringScheduleRepository()
        val splitRepo = FakeStockSplitRepository(store)
        private val txRepo = FakeTransactionRepository(store)
        private val lotRepo = FakeInventoryLotRepository(store)
        private val matchRepo = FakeTradeLotMatchRepository(store)
        private val runner = FakeDatabaseTransactionRunner(store)
        private val prefsRepo = FakeUserPreferencesRepository()
        private val accountRepo = FakeAccountRepository(store)
        val applySplit = ApplyStockSplitUseCase()
        private val execute = ExecuteTradeUseCase(
            transactionRunner = runner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = applySplit,
        )
        val dirtyDates = mutableListOf<LocalDate>()
        private val recordingInvalidator = object : SnapshotInvalidator {
            override suspend fun markDirty(fromDate: LocalDate) {
                dirtyDates += fromDate
            }
            override suspend fun markMissing(fromDate: LocalDate) = Unit
            override suspend fun peek(): DirtyMark? = null
            override suspend fun clearIfUnchanged(mark: DirtyMark) = Unit
        }
        val replay = ReplayPositionTradesUseCase(
            transactionRunner = runner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = applySplit,
            pledgeRepository = pledgeRepo,
            snapshotInvalidator = recordingInvalidator,
            recurringScheduleRepository = recurringRepo,
        )
        val delete = DeleteTradeUseCase(
            transactionRunner = runner,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            pledgeRepository = pledgeRepo,
            recurringScheduleRepository = recurringRepo,
            applyStockSplitUseCase = applySplit,
            snapshotInvalidator = recordingInvalidator,
            replayPositionTradesUseCase = replay,
        )
        var accountId = 0L

        suspend fun open(hasFees: Boolean = true) = apply {
            val account = Account(name = "測試", initialCapital = BigDecimal("10000000"), initialDate = start)
            accountId = accountRepo.upsertAccount(
                if (hasFees) {
                    account
                } else {
                    account.copy(feeDiscount = BigDecimal.ZERO, minFeeRegular = BigDecimal.ZERO, minFeeOddLot = BigDecimal.ZERO)
                },
            )
        }

        private fun request(
            type: TradeType,
            shares: Long,
            day: Long,
            price: String,
            lots: List<LotAllocation>? = null,
        ) = ExecuteTradeRequest(
            accountId = accountId,
            stockSymbol = "2330",
            stockName = "台積電",
            tradeType = type,
            shares = BigDecimal(shares),
            price = BigDecimal(price),
            date = start.plusDays(day),
            selectedLotAllocations = lots,
        )

        fun marketPriceOn(day: Long): String = BigDecimal(marketPrice(day)).multiply(BigDecimal("0.2")).toPlainString()

        /** 沒有漲跌、只隨分割換算的股價 */
        private fun marketPrice(day: Long): String = store.splits.values
            .filter { !it.effectiveDate.isAfter(start.plusDays(day)) }
            .fold(BigDecimal("100")) { price, split -> price.multiply(split.denominator).divide(split.numerator, 8, RoundingMode.HALF_UP) }
            .toPlainString()

        suspend fun trade(type: TradeType, shares: Long, day: Long, price: String = marketPrice(day)): Transaction =
            execute(request(type, shares, day, price)).transaction

        /** 手動指定賣出 [opening] 買進的那一批 */
        suspend fun sellFromLot(opening: Transaction, shares: Long, day: Long, price: String = "100"): Transaction {
            prefsRepo.setManualLotSelectionEnabled(true)
            val lot = store.lots.values.single { it.buyTxId == opening.id }
            return execute(
                request(TradeType.SELL_CASH, shares, day, price, listOf(LotAllocation(lot.id, BigDecimal(shares)))),
            ).transaction
        }

        /** 補登較早的交易，後面的平倉整段重算 */
        suspend fun backdatedTrade(type: TradeType, shares: Long, day: Long, price: String = "100"): Transaction =
            replay.commitBackdatedTrade(request(type, shares, day, price))

        suspend fun edit(trade: Transaction, shares: Long, price: String): Transaction = replay.commitEditTrade(
            EditTradeRequest(
                transactionId = trade.id,
                tradeType = trade.tradeType,
                shares = BigDecimal(shares),
                price = BigDecimal(price),
                date = trade.date,
                note = trade.note,
            ),
        )

        /** 與畫面相同：補登會影響後面的平倉時整段重算，否則直接記錄 */
        suspend fun enter(type: TradeType, shares: Long, day: Long, price: String): Transaction {
            val request = request(type, shares, day, price)
            return if (replay.needsReplayForNewTrade(request)) replay.commitBackdatedTrade(request) else execute(request).transaction
        }

        /** 股票股利直接新增批次，不重算後面的平倉 */
        suspend fun stockDividend(shares: Long, day: Long) {
            val transaction = Transaction(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.STOCK_DIVIDEND,
                shares = BigDecimal(shares),
                price = BigDecimal.ZERO,
                fee = BigDecimal.ZERO,
                tax = BigDecimal.ZERO,
                netAmount = BigDecimal.ZERO,
                date = start.plusDays(day),
            )
            lotRepo.insert(
                InventoryLot(
                    accountId = accountId,
                    stockSymbol = "2330",
                    buyTxId = txRepo.insert(transaction),
                    originalShares = transaction.shares,
                    remainingShares = transaction.shares,
                    unitCost = BigDecimal.ZERO,
                    buyDate = transaction.date,
                ),
            )
        }

        suspend fun setMarginRate(rate: String) {
            accountRepo.upsertAccount(store.accounts.getValue(accountId).copy(marginRate = BigDecimal(rate)))
        }

        suspend fun pledge(shares: String, fromDay: Long, releasedDay: Long) {
            val loanId = pledgeRepo.upsertLoan(
                PledgeLoan(
                    accountId = accountId,
                    lender = "證金",
                    loanType = PledgeLoanType.BANK_PLEDGE,
                    annualRate = BigDecimal("0.025"),
                    startDate = start.plusDays(fromDay),
                ),
            )
            pledgeRepo.upsertCollateral(
                PledgeCollateral(
                    loanId = loanId,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    shares = BigDecimal(shares),
                    source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                    sourceAccountId = accountId,
                    pledgedDate = start.plusDays(fromDay),
                    releasedDate = start.plusDays(releasedDay),
                ),
            )
        }

        suspend fun split(numerator: String, denominator: String, day: Long) {
            splitRepo.upsert(
                StockSplit(
                    stockSymbol = "2330",
                    effectiveDate = start.plusDays(day),
                    numerator = BigDecimal(numerator),
                    denominator = BigDecimal(denominator),
                ),
            )
        }

        suspend fun addMonthlyBuySchedule(): Long = recurringRepo.upsertSchedule(
            RecurringSchedule(
                scheduleType = RecurringScheduleType.STOCK_DCA,
                targetId = accountId,
                stockSymbol = "2330",
                amount = BigDecimal("5000"),
                frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                daysSpec = "6",
                startDate = start,
            ),
        )

        suspend fun recordOccurrence(scheduleId: Long, trade: Transaction) {
            recurringRepo.insertOccurrenceIgnore(
                RecurringOccurrence(
                    scheduleId = scheduleId,
                    dueDate = trade.date,
                    scheduledFor = trade.date,
                    status = RecurringOccurrenceStatus.DONE,
                    resultRefId = trade.id,
                ),
            )
        }

        fun remainingShares(): List<BigDecimal> = store.lots.values.map { it.remainingShares.stripTrailingZeros() }

        fun state() = LedgerState(
            transactions = store.transactions.values.toSet(),
            remainingByLot = store.lots.mapValues { it.value.remainingShares },
            // 整段重算會重建配對，配對本身的 id 與小數尾零沒有意義
            matches = store.matches.values.map {
                it.copy(id = 0L, matchedShares = it.matchedShares.stripTrailingZeros())
            }.toSet(),
        )

        /** 不看 id 的帳務內容，用來和從未記錄過某筆交易的帳本比較 */
        fun contents(): List<String> {
            val transactions = store.transactions.values.sortedWith(compareBy({ it.date }, { it.id }))
            val order = transactions.withIndex().associate { (index, it) -> it.id to index }
            fun BigDecimal?.rounded() = this?.setScale(2, RoundingMode.HALF_UP)?.toPlainString()
            return transactions.mapIndexed { index, it ->
                "$index ${it.date} ${it.tradeType} ${it.shares.rounded()} ${it.netAmount.rounded()} " +
                    "成本 ${it.matchedCostBasis.rounded()} 利息 ${it.interest.rounded()} 損益 ${it.realizedPnl.rounded()}"
            } + store.lots.values.sortedBy { order.getValue(it.buyTxId) }.map {
                "批次 ${order[it.buyTxId]} 剩 ${it.remainingShares.rounded()}"
            } + store.matches.values.sortedWith(compareBy({ order[it.closeTxId] }, { order[it.openTxId] })).map {
                "配對 ${order[it.closeTxId]}←${order[it.openTxId]} ${it.matchedShares.rounded()} 損益 ${it.realizedPnl.rounded()}"
            }
        }
    }

    private data class LedgerState(
        val transactions: Set<Transaction>,
        val remainingByLot: Map<Long, BigDecimal>,
        val matches: Set<TradeLotMatch>,
    ) {
        fun assertSameAs(other: LedgerState, label: String, sharesTolerance: String = "0.000001") {
            assertEquals(label, other.transactions, transactions)
            assertEquals(label, other.matches, matches)
            assertEquals(label, other.remainingByLot.keys, remainingByLot.keys)
            other.remainingByLot.forEach { (lotId, expected) ->
                val actual = remainingByLot.getValue(lotId)
                assertTrue("$label 批次 $lotId：$actual，應為 $expected", actual.subtract(expected).abs() < BigDecimal(sharesTolerance))
            }
        }
    }

    private fun decimals(vararg values: String) = values.map { BigDecimal(it).stripTrailingZeros() }

    @Test
    fun deletingUnusedBuy_removesTransactionAndLot() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 1000, day = 0)
        val mistake = ledger.trade(TradeType.BUY_CASH, 5000, day = 1)

        assertNull(ledger.delete.findBlocker(mistake.id))
        ledger.delete(mistake.id)

        assertEquals(decimals("1000"), ledger.remainingShares())
        assertEquals(1, ledger.store.transactions.size)
    }

    @Test
    fun deletingSale_returnsSharesToEveryLotItClosed() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 1000, day = 0)
        ledger.trade(TradeType.BUY_CASH, 1000, day = 1)
        ledger.trade(TradeType.SELL_CASH, 300, day = 2)
        val before = ledger.state()
        val sale = ledger.trade(TradeType.SELL_CASH, 1200, day = 3)
        assertEquals(decimals("0", "500"), ledger.remainingShares())

        ledger.delete(sale.id)

        assertEquals(decimals("700", "1000"), ledger.remainingShares())
        ledger.state().assertSameAs(before, "刪除賣出")
    }

    @Test
    fun soldBuy_isRejectedAndNamesTheRecordToDeleteFirst() = runTest {
        val ledger = Ledger().open()
        val buy = ledger.trade(TradeType.BUY_CASH, 1000, day = 0)
        val firstSale = ledger.trade(TradeType.SELL_CASH, 100, day = 1)
        val lastSale = ledger.trade(TradeType.SELL_CASH, 100, day = 2)
        val before = ledger.state()

        assertTrue(ledger.delete.findBlocker(buy.id).orEmpty().contains("2025/01/08 賣出"))
        assertRejected(ledger, buy.id)
        ledger.state().assertSameAs(before, "被拒絕時不可改動資料")

        listOf(lastSale, firstSale, buy).forEach { ledger.delete(it.id) }
        assertTrue(ledger.store.transactions.isEmpty() && ledger.store.lots.isEmpty() && ledger.store.matches.isEmpty())
    }

    @Test
    fun deletingEarlierSale_recalculatesLaterSaleAfterShowingImpact() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 100, day = 0, price = "100")
        ledger.trade(TradeType.BUY_CASH, 100, day = 1, price = "150")
        val laterSale = ledger.trade(TradeType.SELL_CASH, 100, day = 10, price = "200")
        val before = ledger.contents()
        val earlierSale = ledger.backdatedTrade(TradeType.SELL_CASH, 100, day = 5, price = "120")
        val recalculated = ledger.store.transactions.getValue(laterSale.id)
        assertTrue(checkNotNull(recalculated.realizedPnl) < checkNotNull(laterSale.realizedPnl))
        ledger.dirtyDates.clear()

        // 兩筆都可以刪，不必先刪除另一筆
        assertNull(ledger.delete.findBlocker(earlierSale.id))
        assertNull(ledger.delete.findBlocker(laterSale.id))

        val preview = checkNotNull(ledger.delete.previewImpact(earlierSale.id))
        assertTrue(preview.isDelete)
        val impact = preview.affectedClosings.single()
        assertEquals(laterSale.id, impact.transactionId)
        assertEquals(0, impact.beforeRealizedPnl.compareTo(recalculated.realizedPnl))
        assertEquals(0, impact.afterRealizedPnl.compareTo(laterSale.realizedPnl))
        assertTrue("預覽不可寫入", ledger.store.transactions.containsKey(earlierSale.id) && ledger.dirtyDates.isEmpty())

        ledger.delete(earlierSale.id)

        assertEquals(before, ledger.contents())
        assertEquals(listOf(earlierSale.date), ledger.dirtyDates)
    }

    @Test
    fun deletingLatestSaleRecordedBeforeEarlierOne_keepsEarlierSaleOnItsOwnLots() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 100, day = 0, price = "100")
        ledger.trade(TradeType.BUY_CASH, 100, day = 1, price = "150")
        val latest = ledger.trade(TradeType.SELL_CASH, 100, day = 10, price = "200")
        val earlier = ledger.backdatedTrade(TradeType.SELL_CASH, 100, day = 5, price = "120")

        assertNull(ledger.delete.previewImpact(latest.id))
        ledger.delete(latest.id)

        assertEquals(decimals("0", "100"), ledger.remainingShares())
        assertEquals(setOf(earlier.id), ledger.store.transactions.values.filter { it.isClosing }.map { it.id }.toSet())
    }

    /** 較早的賣出因後來才補記的股票股利而不照先進先出，後面照先進先出的賣出仍要重算 */
    @Test
    fun deletingSaleBeforeLateStockDividend_recalculatesFollowingFifoSale() = runTest {
        suspend fun ledgerWith(firstSale: Boolean): Triple<Ledger, Transaction?, Transaction> {
            val ledger = Ledger().open()
            ledger.trade(TradeType.BUY_CASH, 1000, day = 1, price = "100")
            ledger.trade(TradeType.BUY_CASH, 1000, day = 20, price = "150")
            val first = if (firstSale) ledger.trade(TradeType.SELL_CASH, 1500, day = 30, price = "155") else null
            ledger.stockDividend(100, day = 15)
            return Triple(ledger, first, ledger.trade(TradeType.SELL_CASH, 500, day = 40, price = "160"))
        }
        val (ledger, first, second) = ledgerWith(firstSale = true)

        val impact = ledger.delete.previewImpact(checkNotNull(first).id)?.affectedClosings?.single()
        assertEquals(second.id, impact?.transactionId)
        ledger.delete(first.id)

        assertEquals(ledgerWith(firstSale = false).first.contents(), ledger.contents())
    }

    @Test
    fun deletingSaleBeforeManualSelection_keepsManualLotAndRecalculatesFifoSale() = runTest {
        suspend fun ledgerWith(firstSale: Boolean): Pair<Ledger, Transaction?> {
            val ledger = Ledger().open()
            ledger.trade(TradeType.BUY_CASH, 100, day = 0, price = "10")
            ledger.trade(TradeType.BUY_CASH, 100, day = 1, price = "20")
            val third = ledger.trade(TradeType.BUY_CASH, 100, day = 2, price = "30")
            val first = if (firstSale) ledger.trade(TradeType.SELL_CASH, 100, day = 3, price = "40") else null
            ledger.sellFromLot(third, 100, day = 4, price = "45")
            ledger.trade(TradeType.SELL_CASH, 100, day = 5, price = "50")
            return ledger to first
        }
        val (ledger, first) = ledgerWith(firstSale = true)

        ledger.delete(checkNotNull(first).id)

        assertEquals(ledgerWith(firstSale = false).first.contents(), ledger.contents())
    }

    /** 匯入較早的對帳單不會重算既有賣出，刪除時要改回先進先出 */
    @Test
    fun deletingSaleRecordedBeforeImportedEarlierSale_restoresFifo() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 100, day = 1, price = "10")
        ledger.trade(TradeType.BUY_CASH, 100, day = 2, price = "20")
        val later = ledger.trade(TradeType.SELL_CASH, 100, day = 20, price = "40")
        val imported = ledger.trade(TradeType.SELL_CASH, 100, day = 10, price = "30")
        assertEquals(false, ledger.store.transactions.getValue(imported.id).isManualLotSelection)

        val impact = ledger.delete.previewImpact(later.id)?.affectedClosings?.single()
        assertEquals(imported.id, impact?.transactionId)
        ledger.delete(later.id)

        assertEquals(decimals("0", "100"), ledger.remainingShares())
        val pnl = checkNotNull(ledger.store.transactions.getValue(imported.id).realizedPnl)
        assertTrue("應以第一批成本計算，約 2,000：$pnl", pnl > BigDecimal("1900"))
    }

    /** 舊版沒有記錄是否手動指定，和先進先出不同的配對一律保留 */
    @Test
    fun deletingSale_keepsAllocationOfOlderRecordsWithUnknownSelection() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 100, day = 1, price = "10")
        ledger.trade(TradeType.BUY_CASH, 100, day = 2, price = "20")
        val later = ledger.trade(TradeType.SELL_CASH, 100, day = 20, price = "40")
        val imported = ledger.trade(TradeType.SELL_CASH, 100, day = 10, price = "30")
        ledger.store.transactions.replaceAll { _, transaction -> transaction.copy(isManualLotSelection = null) }
        val before = ledger.store.transactions.getValue(imported.id)

        assertNull(ledger.delete.previewImpact(later.id))
        ledger.delete(later.id)

        assertEquals(before, ledger.store.transactions.getValue(imported.id))
        assertEquals(decimals("100", "0"), ledger.remainingShares())
    }

    /** 手動指定的批次剛好等於先進先出時，刪除別筆後仍要保留使用者的選擇 */
    @Test
    fun deletingSale_keepsManualLotThatMatchedFifo() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 100, day = 1, price = "10")
        val second = ledger.trade(TradeType.BUY_CASH, 100, day = 2, price = "20")
        val first = ledger.trade(TradeType.SELL_CASH, 100, day = 3, price = "40")
        val manual = ledger.sellFromLot(second, 100, day = 4, price = "45")
        assertEquals(true, manual.isManualLotSelection)

        assertNull(ledger.delete.previewImpact(first.id))
        ledger.delete(first.id)

        assertEquals(decimals("100", "0"), ledger.remainingShares())
        assertEquals(manual, ledger.store.transactions.getValue(manual.id))
    }

    /** 匯入的賣出改配後會和舊紀錄或手動指定的批次衝突時，其他先進先出的賣出仍要能重算 */
    @Test
    fun importedSaleConflictingWithKeptLots_doesNotFreezeOtherSales() = runTest {
        // null 是舊紀錄，配對本來就是先進先出，重算時依日期改配；true 是手動指定，維持第 1 天的批次
        for (selection in listOf(null, true)) {
            suspend fun ledger(): Triple<Ledger, List<Transaction>, List<Transaction>> {
                val ledger = Ledger().open(hasFees = false)
                val buys = listOf("10", "20", "30", "40").mapIndexed { index, price ->
                    ledger.trade(TradeType.BUY_CASH, 100, day = index + 1L, price = price)
                }
                val kept = ledger.trade(TradeType.SELL_CASH, 100, day = 20, price = "50")
                ledger.store.transactions[kept.id] = kept.copy(isManualLotSelection = selection)
                val imported = ledger.trade(TradeType.SELL_CASH, 100, day = 10, price = "50")
                return Triple(ledger, buys, listOf(imported, kept, ledger.trade(TradeType.SELL_CASH, 100, day = 30, price = "50")))
            }
            fun Ledger.lotDayOf(sale: Transaction): Long {
                val lotId = store.matches.values.single { it.closeTxId == sale.id }.lotId
                return ChronoUnit.DAYS.between(start, store.lots.getValue(lotId).buyDate)
            }
            // 刪除匯入的賣出後，最後一筆改配第 2 天的批次
            ledger().let { (ledger, _, sales) ->
                ledger.delete(sales[0].id)
                assertEquals("$selection", listOf(1L, 2L), sales.drop(1).map { ledger.lotDayOf(it) })
            }
            // 減少第 3 天的買進，最後一筆改由第 3、4 天各沖銷 50 股
            ledger().let { (ledger, buys, sales) ->
                ledger.edit(buys[2], shares = 50, price = "30")
                assertEquals("$selection", if (selection == true) 1L else 2L, ledger.lotDayOf(sales[1]))
                assertEquals("$selection", BigDecimal("50"), ledger.remainingShares().sumOf { it })
            }
            // 補登一筆中間的賣出：會用掉手動指定的批次時拒絕，帳本不變
            ledger().let { (ledger, _, sales) ->
                val before = ledger.state()
                val result = runCatching { ledger.backdatedTrade(TradeType.SELL_CASH, 100, day = 15, price = "50") }
                if (selection == true) {
                    assertTrue("${result.exceptionOrNull()}", result.exceptionOrNull() is InsufficientInventoryException)
                    assertEquals(before, ledger.state())
                } else {
                    result.getOrThrow()
                    assertEquals(3L, ledger.lotDayOf(sales[1]))
                    assertEquals(0, ledger.remainingShares().sumOf { it }.signum())
                }
            }
        }
    }

    /** 減資後手動賣出整批，補登減資前的買進會讓零頭移到別批，不可因為差不到 1 股就無法補登 */
    @Test
    fun backdatedBuyBeforeReduction_keepsManualLotsDespiteFraction() = runTest {
        val ledger = Ledger().open(hasFees = false)
        val first = ledger.trade(TradeType.BUY_CASH, 1_000, day = 0, price = "20")
        val second = ledger.trade(TradeType.BUY_CASH, 1_000, day = 1, price = "21")
        ledger.split("6821", "10000", day = 10)
        val sales = listOf(
            ledger.sellFromLot(first, 682, day = 20, price = "30"),
            ledger.sellFromLot(second, 682, day = 21, price = "31"),
        )
        ledger.backdatedTrade(TradeType.BUY_CASH, 100, day = 5, price = "20")

        sales.zip(listOf(first, second)).forEach { (sale, buy) ->
            val matches = ledger.store.matches.values.filter { it.closeTxId == sale.id }
            assertEquals(0, matches.sumOf { it.matchedShares }.compareTo(BigDecimal("682")))
            val fromSelectedLot = matches.filter { ledger.store.lots.getValue(it.lotId).buyTxId == buy.id }.sumOf { it.matchedShares }
            assertTrue("$fromSelectedLot", fromSelectedLot > BigDecimal("681"))
            assertEquals(true, ledger.store.transactions.getValue(sale.id).isManualLotSelection)
        }
        // 2,100 股減資後為 1,432 股，賣出 1,364 股
        assertEquals(BigDecimal("68"), ledger.sharesByBuyDay().values.sumOf(::BigDecimal).setScale(0, RoundingMode.HALF_UP))
    }

    /** 零頭移到補登的批次後，刪除補登的買進仍要能完全復原 */
    @Test
    fun deletingBackdatedBuy_restoresManualLotsAfterFractionalSplit() = runTest {
        val ratios = listOf("6821" to "10000", "8537" to "10000", "7" to "10", "1" to "3", "1" to "7", "3" to "2", "105" to "100")
        var moved = 0
        for ((numerator, denominator) in ratios) for (added in listOf(1L, 37L, 100L, 1_000L)) {
            val ledger = Ledger().open(hasFees = false)
            val buys = listOf(1_000L, 777L, 1_500L).mapIndexed { index, shares ->
                ledger.trade(TradeType.BUY_CASH, shares, day = index.toLong(), price = "20")
            }
            ledger.split(numerator, denominator, day = 10)
            buys.take(2).forEachIndexed { index, buy ->
                val sellable = buy.shares.multiply(BigDecimal(numerator)).divide(BigDecimal(denominator), 0, RoundingMode.FLOOR)
                ledger.sellFromLot(buy, sellable.toLong(), day = 20L + index, price = ledger.marketPriceOn(20))
            }
            val before = ledger.contents()
            val backdated = ledger.backdatedTrade(TradeType.BUY_CASH, added, day = 5, price = "20")
            if (ledger.store.matches.values.groupBy { it.closeTxId }.values.any { it.size > 1 }) moved++
            ledger.delete(backdated.id)
            assertEquals("$numerator:$denominator 補登 $added 股", before, ledger.contents())
        }
        assertTrue("$moved", moved > 3)
    }

    /** 匯入不重算既有賣出；之後任一次重算都要回到依日期順序記錄的結果 */
    @Test
    fun randomImportedLedger_isRestoredToFifoByNextReplay() = runTest {
        val types = listOf(TradeType.BUY_CASH, TradeType.BUY_CASH, TradeType.SELL_CASH, TradeType.BUY_MARGIN, TradeType.SELL_MARGIN)
        var checked = 0
        var corrected = 0
        repeat(150) { seed ->
            val random = Random(seed)
            data class Entry(val type: TradeType, val shares: Long, val day: Long, val price: String)
            val expected = Ledger().open()
            val entries = mutableListOf<Entry>()
            var day = 0L
            repeat(12) {
                day += random.nextLong(1, 4)
                val entry = Entry(types.random(random), random.nextLong(1, 5) * 100, day, random.nextInt(80, 220).toString())
                runCatching { expected.trade(entry.type, entry.shares, entry.day, entry.price) }.onSuccess { entries += entry }
            }
            val last = Entry(TradeType.BUY_CASH, 100, 0, "100")
            val withLast = Ledger().open()
            (listOf(last) + entries).forEach { withLast.trade(it.type, it.shares, it.day, it.price) }

            // 打亂順序匯入（不重算），最後一筆才走補登重算
            val ledger = Ledger().open()
            var pending = entries.shuffled(random)
            while (pending.isNotEmpty()) {
                val left = pending.filter { runCatching { ledger.trade(it.type, it.shares, it.day, it.price) }.isFailure }
                if (left.size == pending.size) return@repeat
                pending = left
            }
            if (ledger.contents() != expected.contents()) corrected++
            ledger.backdatedTrade(last.type, last.shares, last.day, last.price)

            assertEquals("seed=$seed", withLast.contents().joinToString("\n"), ledger.contents().joinToString("\n"))
            checked++
        }
        assertTrue("比對 $checked 組，其中 $corrected 組匯入後不照先進先出", checked > 100 && corrected > 20)
    }

    /**
     * 分割前的日期、但以分割後股數記錄的買進（例如事後照對帳單補登），賣完後才登錄分割。
     * 依交易重算會把那筆再乘一次比例，不能拿來當持股。
     */
    private suspend fun ledgerWithBuyInPostSplitUnits() = Ledger().open().apply {
        trade(TradeType.BUY_CASH, 10_000, day = 0, price = "10")
        trade(TradeType.BUY_CASH, 30, day = 10, price = "264")
        trade(TradeType.BUY_CASH, 20, day = 12, price = "240")
        trade(TradeType.SELL_CASH, 10_000, day = 40, price = "11")
        split("24", "1", day = 30)
        trade(TradeType.BUY_CASH, 500, day = 45, price = "10")
    }

    private fun Ledger.sharesByBuyDay(referencePrice: Pair<LocalDate, BigDecimal>? = null): Map<Long, String> {
        val splits = store.splits.values.toList()
        val txs = store.transactions.values.toList()
        val unitDates = ApplyStockSplitUseCase.findUnitDates(splits, txs, referencePrice = referencePrice)
        return applySplit.adjustLots(
            lots = store.lots.values.filter { it.remainingShares.signum() > 0 },
            splitsForSymbol = splits,
            transactions = txs,
            asOfDate = start.plusDays(60),
            unitDates = unitDates,
        ).associate { ChronoUnit.DAYS.between(start, it.lot.buyDate) to it.adjustedRemainingShares.stripTrailingZeros().toPlainString() }
    }

    private fun Ledger.sharesByLot(): Map<Long, Double> = applySplit.adjustLots(
        lots = store.lots.values.filter { it.remainingShares.signum() > 0 },
        splitsForSymbol = store.splits.values.toList(),
        transactions = store.transactions.values.toList(),
        asOfDate = start.plusDays(365),
    ).associate { it.lot.buyTxId to it.adjustedRemainingShares.setScale(3, RoundingMode.HALF_UP).toDouble() }

    @Test
    fun buyInPostSplitUnits_doesNotInflateOtherLots() = runTest {
        val ledger = ledgerWithBuyInPostSplitUnits()
        assertEquals(mapOf(10L to "720", 12L to "480", 45L to "500"), ledger.sharesByBuyDay())

        val sale = ledger.trade(TradeType.SELL_CASH, 100, day = 50, price = "11")
        assertEquals("賣出 100 股的成本", 0, checkNotNull(sale.matchedCostBasis).compareTo(BigDecimal("1100")))
        assertEquals(mapOf(10L to "620", 12L to "480", 45L to "500"), ledger.sharesByBuyDay())
    }

    /** 補登、修改與刪除都會整段重算，不能多出股數或損益 */
    @Test
    fun buyInPostSplitUnits_replayDoesNotCreateShares() = runTest {
        val ledger = ledgerWithBuyInPostSplitUnits()
        val sale = ledger.store.transactions.values.single { it.isClosing }

        val added = ledger.backdatedTrade(TradeType.BUY_CASH, 10, day = 11, price = "250")
        assertEquals(mapOf(10L to "720", 11L to "240", 12L to "480", 45L to "500"), ledger.sharesByBuyDay())
        assertEquals(sale, ledger.store.transactions.getValue(sale.id))

        val smallBuy = ledger.store.transactions.values.single { it.price.compareTo(BigDecimal("264")) == 0 }
        ledger.edit(smallBuy, shares = 31, price = "264")
        ledger.delete(added.id)
        assertEquals(mapOf(10L to "744", 12L to "480", 45L to "500"), ledger.sharesByBuyDay())
        assertEquals(sale, ledger.store.transactions.getValue(sale.id))
    }

    /** 全部都以分割後股數記錄，而且最早的一批只賣出一部分 */
    @Test
    fun partlySoldBuysInPostSplitUnits_keepRecordedShares() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 9_600, day = 0, price = "10")
        ledger.trade(TradeType.BUY_CASH, 480, day = 10, price = "11")
        val sale = ledger.trade(TradeType.SELL_CASH, 9_000, day = 40, price = "11")
        ledger.split("24", "1", day = 30)
        assertEquals(mapOf(0L to "600", 10L to "480"), ledger.sharesByBuyDay())

        val secondSale = ledger.trade(TradeType.SELL_CASH, 700, day = 41, price = "12")
        assertEquals(mapOf(10L to "380"), ledger.sharesByBuyDay())
        ledger.delete(secondSale.id)
        ledger.delete(sale.id)
        assertEquals(decimals("9600", "480"), ledger.remainingShares())
    }

    /** 還沒有其他分割後的交易時，以正要賣出的價格比較 */
    @Test
    fun firstSaleAfterSplit_ofBuyInPostSplitUnits_usesItsWholeCost() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 12_000, day = 0, price = "10")
        ledger.split("24", "1", day = 30)
        val sale = ledger.trade(TradeType.SELL_CASH, 12_000, day = 40, price = "11")
        assertEquals(decimals("0"), ledger.remainingShares())
        assertTrue("${sale.realizedPnl}", checkNotNull(sale.realizedPnl) < BigDecimal("12000"))
    }

    @Test
    fun buyInPostReverseSplitUnits_isNotReducedAgain() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 100, day = 0, price = "500")
        ledger.trade(TradeType.BUY_CASH, 2_000, day = 10, price = "50")
        ledger.trade(TradeType.SELL_CASH, 100, day = 40, price = "510")
        ledger.split("1", "10", day = 30)
        assertEquals(mapOf(10L to "200"), ledger.sharesByBuyDay())
    }

    @Test
    fun correctingBuysInPostSplitUnits_oneByOne_neverShowsExtraShares() = runTest {
        val ledger = Ledger().open()
        val first = ledger.trade(TradeType.BUY_CASH, 7_200, day = 0, price = "10")
        val second = ledger.trade(TradeType.BUY_CASH, 4_800, day = 1, price = "11")
        ledger.trade(TradeType.BUY_CASH, 30, day = 10, price = "264")
        val sale = ledger.trade(TradeType.SELL_CASH, 12_000, day = 40, price = "11")
        ledger.split("24", "1", day = 30)

        ledger.edit(first, shares = 300, price = "240")
        assertEquals(mapOf(10L to "720"), ledger.sharesByBuyDay())
        ledger.edit(second, shares = 200, price = "264")
        assertEquals(mapOf(10L to "720"), ledger.sharesByBuyDay())
        assertEquals(decimals("0", "0", "30"), ledger.remainingShares())
        val pnlChange = checkNotNull(ledger.store.transactions.getValue(sale.id).realizedPnl).subtract(sale.realizedPnl)
        assertTrue("損益只差手續費：$pnlChange", pnlChange.abs() < BigDecimal("100"))
    }

    /** 分割前的買進不論用哪種單位記錄，持股、批次與損益都要相同 */
    @Test
    fun randomBuysInPostSplitUnits_matchLedgerInOriginalUnits() = runTest {
        var mixedLedgers = 0
        repeat(200) ledgers@{ seed ->
            val random = Random(seed)
            val ratio = listOf(4L, 10L, 22L, 24L).random(random)
            val isSplitLate = random.nextInt(3) == 0
            val splitDay = 40L
            // 最低手續費依整股、零股而不同，兩種單位本來就會差幾元；不計手續費才能比對損益
            val expected = Ledger().open(hasFees = false)
            val actual = Ledger().open(hasFees = false)
            suspend fun registerSplit() = listOf(expected, actual).forEach { it.split("$ratio", "1", splitDay) }
            var converted = 0
            var day = 0L
            var splitRegistered = false
            var hasTradeAfterSplit = false
            repeat(20) {
                day += random.nextLong(1, 6)
                if (!splitRegistered && !isSplitLate && day >= splitDay) registerSplit().also { splitRegistered = true }
                val isBeforeSplit = day < splitDay
                val basePrice = BigDecimal(random.nextInt(170, 230))
                val postSplitPrice = basePrice.divide(BigDecimal(ratio), 6, RoundingMode.HALF_UP)
                val price = (if (isBeforeSplit) basePrice else postSplitPrice).toPlainString()
                if (isBeforeSplit || random.nextBoolean()) {
                    val shares = random.nextLong(1, 500)
                    expected.trade(TradeType.BUY_CASH, shares, day, price)
                    if (isBeforeSplit && random.nextBoolean()) {
                        converted++
                        actual.trade(TradeType.BUY_CASH, shares * ratio, day, postSplitPrice.toPlainString())
                    } else {
                        actual.trade(TradeType.BUY_CASH, shares, day, price)
                    }
                } else {
                    val shares = random.nextLong(1, 2_000)
                    val (sold, soldInActual) = listOf(expected, actual)
                        .map { ledger -> runCatching { ledger.trade(TradeType.SELL_CASH, shares, day, price) }.isSuccess }
                    if (sold != soldInActual) {
                        // 還沒登錄分割時，兩種單位可以賣的股數本來就不同，之後的紀錄無法比較
                        assertTrue("seed=$seed day=$day", isSplitLate)
                        return@ledgers
                    }
                    if (!sold) return@repeat
                }
                if (!isBeforeSplit) hasTradeAfterSplit = true
                if (splitRegistered) assertEquals("seed=$seed day=$day", expected.sharesByLot(), actual.sharesByLot())
            }
            if (!splitRegistered) registerSplit()
            if (!hasTradeAfterSplit) return@ledgers
            assertEquals("seed=$seed", expected.sharesByLot().values.sum(), actual.sharesByLot().values.sum(), 0.01)
            if (!isSplitLate) {
                val profits = listOf(expected, actual).map { ledger -> ledger.store.transactions.values.map { it.realizedPnl?.toDouble() ?: 0.0 } }
                profits[0].zip(profits[1]).forEach { (e, a) -> assertEquals("seed=$seed", e, a, 2.0) }
            }
            if (converted > 0) mixedLedgers++
        }
        assertTrue("$mixedLedgers", mixedLedgers > 120)
    }

    /** 相隔一年多的 1 拆 4，無法確定舊的買進用了哪種單位時，不可把差額算到之後買進的股票上 */
    @Test
    fun soldOutBuyInUncertainUnits_doesNotInflateLaterBuy() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 1_000, day = 0, price = "45")
        ledger.trade(TradeType.SELL_CASH, 1_000, day = 420, price = "60")
        ledger.split("4", "1", day = 400)
        ledger.trade(TradeType.BUY_CASH, 1_000, day = 430, price = "61")
        val adjusted = ledger.applySplit.adjustLots(
            lots = ledger.store.lots.values.filter { it.remainingShares.signum() > 0 },
            splitsForSymbol = ledger.store.splits.values.toList(),
            transactions = ledger.store.transactions.values.toList(),
            asOfDate = start.plusDays(440),
        )
        assertEquals(BigDecimal("1000"), adjusted.single().adjustedRemainingShares)
    }

    /** 只有報價時，賣出畫面的可賣股數要和存檔時以成交價判斷的結果相同 */
    @Test
    fun sellSheetUnits_matchUnitsUsedWhenSaving() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 1_000, day = 0, price = "47")
        ledger.split("4", "1", day = 30)
        val transactions = ledger.store.transactions.values.toList()
        val splits = ledger.store.splits.values.toList()
        val option = SellableHoldingOption(
            stockSymbol = "2330",
            stockName = "台積電",
            totalAvailableShares = BigDecimal("4000"),
            latestPrice = BigDecimal("49"),
            latestTradeDate = start,
            lots = emptyList(),
            transactions = transactions,
            splits = splits,
            latestQuoteDate = start.plusDays(39),
            latestQuotePrice = BigDecimal("49"),
        )
        val saleDate = start.plusDays(40)
        fun sellable(price: BigDecimal?) = ledger.applySplit.adjustLots(
            lots = ledger.store.lots.values.toList(),
            splitsForSymbol = splits,
            transactions = transactions,
            asOfDate = saleDate,
            unitDates = option.unitDatesForTrade(saleDate, price),
        ).sumOf { it.adjustedRemainingShares }.stripTrailingZeros().toPlainString()
        assertEquals("1000", sellable(BigDecimal("49")))
        assertEquals("4000", sellable(null))

        ledger.trade(TradeType.SELL_CASH, 1_000, day = 40, price = "49")
        assertEquals(0, ledger.remainingShares().single().signum())
    }

    /** 1 拆 4 後十個月內漲到 7 倍的正確帳本：賣出、刪除不相關的買進、補登都不可改變股數單位 */
    @Test
    fun correctLedgerDuringRally_isNotReadAsPostSplitUnits() = runTest {
        val ledger = Ledger().open(hasFees = false)
        ledger.trade(TradeType.BUY_CASH, 1_000, day = 0, price = "546")
        ledger.split("4", "1", day = 12)
        val firstAfterSplit = ledger.trade(TradeType.BUY_CASH, 100, day = 19, price = "145")
        val sale = ledger.trade(TradeType.SELL_CASH, 1_000, day = 307, price = "970")
        // 970 × 1000 − 證交稅 2910 − 成本 136500
        assertEquals(0, checkNotNull(sale.realizedPnl).compareTo(BigDecimal("830590")))
        fun shares() = ledger.applySplit.adjustLots(
            lots = ledger.store.lots.values.filter { it.remainingShares.signum() > 0 },
            splitsForSymbol = ledger.store.splits.values.toList(),
            transactions = ledger.store.transactions.values.toList(),
            asOfDate = start.plusDays(320),
        ).map { it.adjustedRemainingShares.stripTrailingZeros().toPlainString() }
        assertEquals(listOf("3000", "100"), shares())

        ledger.delete(firstAfterSplit.id)
        assertEquals(listOf("3000"), shares())
        ledger.backdatedTrade(TradeType.BUY_CASH, 10, day = 5, price = "540")
        assertEquals(listOf("3000", "40"), shares())
        assertEquals(sale.realizedPnl, ledger.store.transactions.getValue(sale.id).realizedPnl)
    }

    /** 還原過去的融資餘額時，分割前以分割後股數記錄的賣出也要換算 */
    @Test
    fun matchSharesToPreSplit_convertsPreSplitSalesInPostSplitUnits() = runTest {
        val ledger = Ledger().open()
        ledger.split("24", "1", day = 30)
        ledger.trade(TradeType.BUY_CASH, 10, day = 40, price = "10")
        ledger.backdatedTrade(TradeType.BUY_MARGIN, 1_000, day = 0, price = "240")
        ledger.enter(TradeType.SELL_MARGIN, 4_800, day = 5, price = "10")
        ledger.enter(TradeType.SELL_MARGIN, 9_600, day = 10, price = "10")
        val lot = ledger.store.lots.values.single { it.buyDate == start }
        val restored = LiabilityMath.matchSharesToPreSplit(
            lot = lot,
            matchesForLot = ledger.store.matches.values.filter { it.lotId == lot.id }.sortedBy { it.closeDate },
            splitsForSymbol = ledger.store.splits.values.toList(),
            transactions = ledger.store.transactions.values.toList(),
        )
        assertEquals(listOf("200", "400"), restored.map { it.second.setScale(0, RoundingMode.HALF_UP).toPlainString() })
        assertEquals(decimals("10", "400"), ledger.remainingShares())
    }

    /**
     * 分割前的買賣各自隨機使用分割前或分割後單位，再補登與刪除：持股與損益都要和全部用分割前單位的帳本相同。
     */
    @Test
    fun randomMixedUnitTrades_matchLedgerInOriginalUnits() = runTest {
        var convertedSales = 0
        var compared = 0
        repeat(200) ledgers@{ seed ->
            val random = Random(seed)
            val ratio = listOf(4L, 10L, 24L).random(random)
            val splitDay = 40L
            val expected = Ledger().open(hasFees = false)
            val actual = Ledger().open(hasFees = false)
            listOf(expected, actual).forEach { ledger ->
                ledger.split("$ratio", "1", splitDay)
                // 先有一筆分割後的交易，才能比較價格
                ledger.trade(TradeType.BUY_CASH, 10, splitDay + 1, BigDecimal(240).divide(BigDecimal(ratio)).toPlainString())
            }
            val types = listOf(
                TradeType.BUY_CASH, TradeType.BUY_CASH, TradeType.SELL_CASH,
                TradeType.BUY_MARGIN, TradeType.SELL_MARGIN, TradeType.SELL_SHORT, TradeType.BUY_SHORT,
            )
            val ids = mutableListOf<Pair<Long, Long>>()
            repeat(16) { step ->
                val label = "seed=$seed 1拆$ratio step=$step"
                val day = random.nextLong(0, 70).let { if (it == splitDay + 1) it + 1 else it }
                val isBeforeSplit = day < splitDay
                val type = types.random(random)
                val shares = random.nextLong(1, 40) * 10
                // 價格能被每種比例整除，兩種單位的金額才會完全相同
                val price = BigDecimal(random.nextInt(15, 20) * 12)
                val postSplitPrice = price.divide(BigDecimal(ratio))
                val isConverted = isBeforeSplit && random.nextBoolean()
                val outcomes = listOf(
                    runCatching { expected.enter(type, shares, day, (if (isBeforeSplit) price else postSplitPrice).toPlainString()) },
                    runCatching {
                        actual.enter(
                            type,
                            if (isConverted) shares * ratio else shares,
                            day,
                            (if (isBeforeSplit && !isConverted) price else postSplitPrice).toPlainString(),
                        )
                    },
                )
                assertEquals("$label $type ${outcomes.map { it.exceptionOrNull()?.message }}", outcomes[0].isSuccess, outcomes[1].isSuccess)
                if (outcomes[0].isSuccess) {
                    ids += outcomes[0].getOrThrow().id to outcomes[1].getOrThrow().id
                    if (isConverted && outcomes[1].getOrThrow().isClosing) convertedSales++
                }
                if (ids.isNotEmpty() && random.nextInt(5) == 0) {
                    val target = ids.random(random)
                    val deletions = listOf(
                        runCatching { expected.delete(target.first) },
                        runCatching { actual.delete(target.second) },
                    )
                    assertEquals("$label 刪除 ${deletions.map { it.exceptionOrNull()?.message }}", deletions[0].isSuccess, deletions[1].isSuccess)
                    if (deletions[0].isSuccess) ids -= target
                }
                assertEquals(label, expected.sharesByLot().toSortedMap(), actual.sharesByLot().toSortedMap())
                ids.forEach { (expectedId, actualId) ->
                    assertEquals(
                        "$label 損益",
                        expected.store.transactions.getValue(expectedId).realizedPnl?.toDouble() ?: 0.0,
                        actual.store.transactions.getValue(actualId).realizedPnl?.toDouble() ?: 0.0,
                        2.0,
                    )
                }
                compared++
            }
        }
        assertTrue("$convertedSales $compared", convertedSales > 40 && compared > 3_000)
    }

    /** 股數單位正確、只是賣完第一批後才補登分割：以交易重算的持股為準，重算後批次也要修正（改依先進先出配對） */
    @Test
    fun splitRecordedAfterSellingWholeLot_keepsSharesFromTrades() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 100, day = 0, price = "400")
        ledger.trade(TradeType.BUY_CASH, 100, day = 1, price = "410")
        ledger.trade(TradeType.SELL_CASH, 150, day = 40, price = "101")
        ledger.split("4", "1", day = 30)
        assertEquals(BigDecimal("650"), ledger.sharesByBuyDay().values.sumOf(::BigDecimal))

        ledger.backdatedTrade(TradeType.BUY_CASH, 10, day = 11, price = "405")
        assertEquals(mapOf(0L to "250", 1L to "400", 11L to "40"), ledger.sharesByBuyDay())
    }

    @Test
    fun lateSplit_whenOnlyPostSplitUnitLotRemains_preservesSettledShares() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 1, day = 0, price = "400")
        ledger.trade(TradeType.BUY_CASH, 1_000, day = 10, price = "100")
        ledger.trade(TradeType.SELL_CASH, 1, day = 40, price = "101")
        ledger.split("4", "1", day = 30)
        // (1 + 1000/4) * 4 - 1 = 1003
        assertEquals(BigDecimal("1003"), ledger.sharesByBuyDay().values.sumOf(::BigDecimal))
    }

    @Test
    fun preSplitSellInPreSplitUnits_againstPostSplitUnitBuy_keepsExactSharesAndPnl() = runTest {
        val ledger = Ledger().open()
        val buy = ledger.trade(TradeType.BUY_CASH, 12_000, day = 0, price = "10")
        ledger.trade(TradeType.SELL_CASH, 200, day = 10, price = "240")
        ledger.split("24", "1", day = 30)
        val afterSplitBuy = ledger.trade(TradeType.BUY_CASH, 10, day = 40, price = "10.5")

        val added = ledger.backdatedTrade(TradeType.BUY_CASH, 100, day = 5, price = "240")
        // 原始買進 500 股（分割前單位 = 12,000 分割後）+ 補登 100 股 - 賣出 200 股 = 400 股 * 24 = 9,600 股 + 10 股 = 9,610 股
        assertEquals(BigDecimal("9610"), ledger.sharesByBuyDay().values.sumOf(::BigDecimal))
        val sale = ledger.store.transactions.values.single { it.isClosing }
        val expectedCostBasis = buy.netAmount.multiply(BigDecimal("200")).divide(BigDecimal("500"), 0, RoundingMode.HALF_UP)
        assertTrue(
            "expected ~$expectedCostBasis, was ${sale.matchedCostBasis}",
            checkNotNull(sale.matchedCostBasis).subtract(expectedCostBasis).abs() <= BigDecimal("2"),
        )

        ledger.delete(added.id)
        assertEquals(BigDecimal("7210"), ledger.sharesByBuyDay().values.sumOf(::BigDecimal))
        ledger.delete(afterSplitBuy.id)
        // 已刪除唯一一筆分割後交易，改以分割後現價作為參考價仍應維持 7,200 股
        val postSplitQuote = start.plusDays(41) to BigDecimal("10.5")
        assertEquals(BigDecimal("7200"), ledger.sharesByBuyDay(referencePrice = postSplitQuote).values.sumOf(::BigDecimal))
    }

    @Test
    fun preSplitSellInPostSplitUnits_againstPreSplitUnitBuy_replaysAndDeletesCleanly() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 500, day = 0, price = "240")
        ledger.split("24", "1", day = 30)
        ledger.trade(TradeType.BUY_CASH, 10, day = 40, price = "10.5")
        ledger.backdatedTrade(TradeType.SELL_CASH, 2_400, day = 10, price = "10")

        // 觸發整段重算：補登分割前買進不應拋出庫存不足
        val added = ledger.backdatedTrade(TradeType.BUY_CASH, 50, day = 5, price = "240")
        assertEquals(BigDecimal("10810"), ledger.sharesByBuyDay().values.sumOf(::BigDecimal))
        ledger.delete(added.id)
        assertEquals(BigDecimal("9610"), ledger.sharesByBuyDay().values.sumOf(::BigDecimal))
    }

    @Test
    fun deletingClosingOnMixedUnitLotsWithRescale_restoresExactShares() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 1, day = 0, price = "400")
        ledger.trade(TradeType.BUY_CASH, 1_000, day = 10, price = "100")
        val firstSale = ledger.trade(TradeType.SELL_CASH, 1, day = 40, price = "101")
        ledger.split("4", "1", day = 30)
        val secondSale = ledger.trade(TradeType.SELL_CASH, 103, day = 41, price = "102")
        assertEquals(BigDecimal("900"), ledger.sharesByBuyDay().values.sumOf(::BigDecimal))

        ledger.delete(secondSale.id)
        assertEquals(BigDecimal("1003"), ledger.sharesByBuyDay().values.sumOf(::BigDecimal))
        ledger.delete(firstSale.id)
        assertEquals(decimals("1", "1000"), ledger.remainingShares())
    }

    @Test
    fun deletingEarlierSale_keepsInterestOfUnrelatedMarginSaleAfterRateChange() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_MARGIN, 1000, day = 0, price = "100")
        ledger.trade(TradeType.BUY_CASH, 10000, day = 0, price = "100")
        val marginSale = ledger.trade(TradeType.SELL_MARGIN, 1000, day = 100, price = "120")
        val earlier = ledger.trade(TradeType.SELL_CASH, 100, day = 101, price = "110")
        ledger.trade(TradeType.SELL_CASH, 100, day = 102, price = "110")
        assertTrue(marginSale.interest.signum() > 0)
        ledger.setMarginRate("0.01")

        assertNull(ledger.delete.previewImpact(earlier.id))
        ledger.delete(earlier.id)

        assertEquals(marginSale, ledger.store.transactions.getValue(marginSale.id))
    }

    @Test
    fun deletingBuyNeededByReleasedPledge_isRejectedWithTheDate() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 1000, day = 0)
        val second = ledger.trade(TradeType.BUY_CASH, 1000, day = 1)
        val spare = ledger.trade(TradeType.BUY_CASH, 1000, day = 2)
        ledger.pledge("2500", fromDay = 5, releasedDay = 10)
        ledger.trade(TradeType.SELL_CASH, 500, day = 30)

        assertTrue(ledger.delete.findBlocker(second.id).orEmpty().contains("2025/01/11 質押擔保品不足"))
        assertRejected(ledger, spare.id)

        // 紀錄原本就對不起來時，不因此擋下刪除
        ledger.pledge("9000", fromDay = 6, releasedDay = 7)
        assertNull(ledger.delete.findBlocker(spare.id))
    }

    @Test
    fun deletingSoldRecurringBuyByReplay_marksPeriodAsSkipped() = runTest {
        val ledger = Ledger().open()
        val scheduleId = ledger.addMonthlyBuySchedule()
        val recurringBuy = ledger.trade(TradeType.BUY_CASH, 100, day = 0, price = "100")
        ledger.recordOccurrence(scheduleId, recurringBuy)
        ledger.trade(TradeType.BUY_CASH, 100, day = 1, price = "150")
        val sale = ledger.trade(TradeType.SELL_CASH, 100, day = 5, price = "200")

        assertEquals(sale.id, ledger.delete.previewImpact(recurringBuy.id)?.affectedClosings?.single()?.transactionId)
        ledger.delete(recurringBuy.id)

        assertEquals(decimals("0"), ledger.remainingShares())
        assertEquals(RecurringOccurrenceStatus.SKIPPED, ledger.recurringRepo.getOccurrence(scheduleId, start)?.status)
    }

    /** 同一天先記賣出、後記買進：刪除更早的買進後改配當天買進的股票，已記錄的手續費與稅不變 */
    @Test
    fun deletingOlderBuy_letsSaleUseSameDayBuyWithoutChangingItsTax() = runTest {
        val ledger = Ledger().open()
        val olderBuy = ledger.trade(TradeType.BUY_CASH, 200, day = 0, price = "100")
        val sale = ledger.trade(TradeType.SELL_CASH, 200, day = 5, price = "160")
        ledger.trade(TradeType.BUY_CASH, 200, day = 5, price = "150")

        ledger.delete(olderBuy.id)

        val recalculated = ledger.store.transactions.getValue(sale.id)
        assertEquals(decimals("0"), ledger.remainingShares())
        assertEquals(0, sale.tax.compareTo(recalculated.tax))
        assertEquals(0, sale.fee.compareTo(recalculated.fee))
        assertTrue(checkNotNull(recalculated.realizedPnl) < checkNotNull(sale.realizedPnl))
    }

    @Test
    fun deletingOneLegOfDayTrade_isRejectedWhenTheOtherWouldBecomeOpen() = runTest {
        val ledger = Ledger().open()
        val buy = ledger.trade(TradeType.DAY_TRADE_BUY_FIRST, 1000, day = 0, price = "100")
        ledger.trade(TradeType.DAY_TRADE_SELL_FIRST, 1000, day = 0, price = "105")
        val before = ledger.state()

        assertRejected(ledger, buy.id)
        ledger.state().assertSameAs(before, "被拒絕時不可改動資料")
    }

    @Test
    fun deletingShortCover_restoresShortPosition() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.SELL_SHORT, 2000, day = 0)
        val before = ledger.state()
        val cover = ledger.trade(TradeType.BUY_SHORT, 500, day = 3, price = "90")

        ledger.delete(cover.id)

        ledger.state().assertSameAs(before, "刪除回補")
    }

    @Test
    fun closingOfAnotherPositionKind_doesNotBlock() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 1000, day = 0)
        ledger.trade(TradeType.BUY_MARGIN, 1000, day = 0)
        val cashSale = ledger.trade(TradeType.SELL_CASH, 1000, day = 1)
        ledger.trade(TradeType.SELL_MARGIN, 1000, day = 2)

        assertNull(ledger.delete.findBlocker(cashSale.id))
    }

    @Test
    fun splitRecordedAfterSale_restoresSharesConvertedAtThatTime() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 1000, day = 0)
        ledger.trade(TradeType.SELL_CASH, 100, day = 5)
        val sale = ledger.trade(TradeType.SELL_CASH, 100, day = 6)
        ledger.split("4", "1", day = 3)

        ledger.delete(sale.id)

        assertEquals(decimals("900"), ledger.remainingShares())
    }

    @Test
    fun deletingBuyBeforeSplitWithLaterSale_matchesLedgerWithoutIt() = runTest {
        suspend fun ledgerWith(extraBuy: Boolean): Pair<Ledger, Transaction?> {
            val ledger = Ledger().open()
            ledger.trade(TradeType.BUY_CASH, 1001, day = 0)
            val untouched = if (extraBuy) ledger.trade(TradeType.BUY_CASH, 1, day = 1) else null
            ledger.split("1", "2", day = 3)
            ledger.trade(TradeType.SELL_CASH, 100, day = 4)
            return ledger to untouched
        }
        val (ledger, untouched) = ledgerWith(extraBuy = true)

        ledger.delete(checkNotNull(untouched).id)

        assertEquals(ledgerWith(extraBuy = false).first.contents(), ledger.contents())
    }

    @Test
    fun buyNeededByPledge_isRejected() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 1000, day = 0)
        val second = ledger.trade(TradeType.BUY_CASH, 1000, day = 1)
        val loanId = ledger.pledgeRepo.upsertLoan(
            PledgeLoan(
                accountId = ledger.accountId,
                lender = "證金",
                loanType = PledgeLoanType.BANK_PLEDGE,
                annualRate = BigDecimal("0.025"),
                startDate = start.plusDays(2),
            ),
        )
        val collateral = PledgeCollateral(
            loanId = loanId,
            stockSymbol = "2330",
            stockName = "台積電",
            shares = BigDecimal("1500"),
            source = PledgeCollateralSource.ACCOUNT_INVENTORY,
            sourceAccountId = ledger.accountId,
            pledgedDate = start.plusDays(2),
        )
        val collateralId = ledger.pledgeRepo.upsertCollateral(collateral)
        assertTrue(ledger.delete.findBlocker(second.id).orEmpty().contains("已質押 1500 股"))

        ledger.pledgeRepo.upsertCollateral(collateral.copy(id = collateralId, shares = BigDecimal("1000")))
        assertNull(ledger.delete.findBlocker(second.id))
    }

    @Test
    fun deletingRecurringBuy_marksPeriodAsSkipped() = runTest {
        val ledger = Ledger().open()
        val scheduleId = ledger.addMonthlyBuySchedule()
        val buy = ledger.trade(TradeType.BUY_CASH, 50, day = 0)
        ledger.recordOccurrence(scheduleId, buy)

        ledger.delete(buy.id)

        val occurrence = checkNotNull(ledger.recurringRepo.getOccurrence(scheduleId, start))
        assertEquals(RecurringOccurrenceStatus.SKIPPED, occurrence.status)
        assertNull(occurrence.resultRefId)
    }

    /** 記錄一筆後馬上刪除，帳務必須完全回到原狀 */
    @Test
    fun randomLedger_deletingTheLastTradeRestoresPreviousState() = runTest {
        val ratios = listOf("4" to "1", "2" to "1", "1" to "2", "7" to "10", "95" to "100", "22" to "1")
        repeat(80) { seed ->
            val random = Random(seed)
            val ledger = Ledger().open()
            var day = 0L
            repeat(25) { step ->
                val label = "seed=$seed step=$step"
                day += random.nextLong(0, 4)
                if (step > 2 && random.nextInt(6) == 0) {
                    val (numerator, denominator) = ratios.random(random)
                    ledger.split(numerator, denominator, day = ++day)
                }
                val before = ledger.state()
                val type = listOf(
                    TradeType.BUY_CASH, TradeType.BUY_CASH, TradeType.SELL_CASH, TradeType.SELL_CASH,
                    TradeType.BUY_MARGIN, TradeType.SELL_MARGIN,
                ).random(random)
                val shares = random.nextLong(1, 1500)
                val trade = runCatching { ledger.trade(type, shares, day) }.getOrNull() ?: return@repeat
                val after = ledger.state()
                ledger.delete(trade.id)
                ledger.state().assertSameAs(before, "$label $type $shares 股")

                // 重新記錄一次，結果要與第一次相同
                ledger.trade(type, shares, day)
                assertEquals(label, after.remainingByLot.values.sumOf { it }.toDouble(), ledger.state().remainingByLot.values.sumOf { it }.toDouble(), 1e-6)
            }
        }
    }

    /** 分割後才補登更早的買進，換算倍率會改變；刪除最後一筆賣出仍要回到記錄前 */
    @Test
    fun randomLedgerWithBackdatedBuys_deletingTheLastSaleRestoresPreviousState() = runTest {
        val ratios = listOf("4" to "1", "1" to "2", "7" to "10", "95" to "100")
        var deletedSales = 0
        repeat(80) { seed ->
            val random = Random(seed)
            val ledger = Ledger().open()
            var day = 0L
            repeat(25) { step ->
                day += random.nextLong(0, 4)
                if (step > 2 && random.nextInt(6) == 0) {
                    val (numerator, denominator) = ratios.random(random)
                    ledger.split(numerator, denominator, day = ++day)
                }
                val shares = random.nextLong(1, 1500)
                if (random.nextBoolean()) {
                    val isBackdated = random.nextInt(3) == 0
                    ledger.trade(TradeType.BUY_CASH, shares, if (isBackdated) random.nextLong(0, day + 1) else day)
                    return@repeat
                }
                val before = ledger.state()
                val sale = runCatching { ledger.trade(TradeType.SELL_CASH, shares, day) }.getOrNull() ?: return@repeat
                // 刪除前又補登更早的買進，也不影響這筆賣出當時的換算
                val laterBuy = if (random.nextInt(3) == 0) {
                    ledger.trade(TradeType.BUY_CASH, shares, random.nextLong(0, day + 1))
                } else {
                    null
                }
                ledger.delete(sale.id)
                val matchesBeforeDeletingBuy = ledger.state().matches
                val deletedLaterBuy = laterBuy != null &&
                    runCatching { ledger.delete.previewImpact(laterBuy.id) == null }.getOrDefault(false)
                if (deletedLaterBuy) ledger.delete(checkNotNull(laterBuy).id)
                if (deletedLaterBuy && ledger.state().matches != matchesBeforeDeletingBuy) {
                    // 這裡的補登沒有重算，刪除時才依日期重新配對；股數仍要回到記錄前
                    val expectedShares = before.remainingByLot.values.sumOf { it }
                    val actualShares = ledger.state().remainingByLot.values.sumOf { it }
                    assertTrue("seed=$seed step=$step", actualShares.subtract(expectedShares).abs() < BigDecimal("0.1"))
                    assertEquals(
                        "seed=$seed step=$step 沒有列出影響就不可改變損益",
                        before.transactions.associate { it.id to it.realizedPnl?.toDouble() },
                        ledger.store.transactions.mapValues { it.value.realizedPnl?.toDouble() },
                    )
                } else if (laterBuy == null || deletedLaterBuy) {
                    ledger.state().assertSameAs(before, "seed=$seed step=$step 賣出 $shares 股", sharesTolerance = "0.1")
                } else {
                    // 保留補登的買進時，刪除該筆賣出仍須還原原本各批與配對
                    val afterDelete = ledger.state()
                    assertEquals("seed=$seed step=$step", before.transactions + laterBuy, afterDelete.transactions)
                    assertEquals("seed=$seed step=$step", before.matches, afterDelete.matches)
                    before.remainingByLot.forEach { (lotId, expected) ->
                        val actual = afterDelete.remainingByLot.getValue(lotId)
                        assertTrue("seed=$seed step=$step 批次 $lotId：$actual，應為 $expected", actual.subtract(expected).abs() < BigDecimal("0.1"))
                    }
                }
                deletedSales++
                ledger.trade(TradeType.SELL_CASH, shares, day)
            }
        }
        assertTrue("只測到 $deletedSales 筆", deletedSales > 300)
    }

    /**
     * 刪除任何一筆，結果都要和從未記錄過那筆的帳本相同；沒有那筆就記不成的帳本不可刪除。
     * [shuffled] 為 true 時打亂輸入順序並經由補登重算；否則混入手動指定批次的賣出。
     */
    private suspend fun checkDeletingAnyTradeMatchesLedgerWithoutIt(shuffled: Boolean): DeletionCounts {
        class Entry(val type: TradeType, val shares: Long, val day: Long, val price: String, val fromLot: Entry? = null) {
            override fun toString() = "$type $shares 股 第 $day 天${if (fromLot != null) "（手動指定）" else ""}"
        }
        val ratios = listOf("2" to "1", "4" to "1", "1" to "2")
        val types = listOf(
            TradeType.BUY_CASH, TradeType.BUY_CASH, TradeType.SELL_CASH, TradeType.SELL_CASH,
            TradeType.BUY_MARGIN, TradeType.SELL_MARGIN, TradeType.SELL_SHORT, TradeType.BUY_SHORT,
        )
        val counts = DeletionCounts()
        repeat(200) { seed ->
            val random = Random(seed)
            val ratio = ratios.random(random)
            val splitDay = if (random.nextInt(3) == 0) 12L else null

            suspend fun newLedger() = Ledger().open().also { ledger ->
                splitDay?.let { ledger.split(ratio.first, ratio.second, it) }
            }

            suspend fun Ledger.record(entry: Entry, recorded: Map<Entry, Transaction>): Transaction =
                if (entry.fromLot != null) {
                    sellFromLot(recorded[entry.fromLot] ?: error("沒有指定的批次"), entry.shares, entry.day, entry.price)
                } else {
                    trade(entry.type, entry.shares, entry.day, entry.price)
                }

            // 先依日期產生一組可以成立的交易；每筆不同天，同一天的順序與稅率另外測
            val chronological = newLedger()
            val recorded = linkedMapOf<Entry, Transaction>()
            var day = 0L
            repeat(14) {
                day += random.nextLong(1, 5)
                val shares = random.nextLong(1, 6) * 200
                val basePrice = BigDecimal(random.nextInt(80, 220))
                val price = if (splitDay != null && day >= splitDay) {
                    basePrice.multiply(BigDecimal(ratio.second))
                        .divide(BigDecimal(ratio.first), 4, RoundingMode.HALF_UP)
                        .stripTrailingZeros()
                        .toPlainString()
                } else {
                    basePrice.toPlainString()
                }
                val cashLots = recorded.filter { (entry, tx) ->
                    entry.type == TradeType.BUY_CASH && chronological.store.lots.values.any { it.buyTxId == tx.id && it.remainingShares.signum() > 0 }
                }.keys.toList()
                val entry = if (!shuffled && splitDay == null && cashLots.size > 1 && random.nextInt(4) == 0) {
                    Entry(TradeType.SELL_CASH, 200, day, price, fromLot = cashLots.random(random))
                } else {
                    Entry(types.random(random), shares, day, price)
                }
                runCatching { chronological.record(entry, recorded) }.onSuccess { recorded[entry] = it }
            }

            val ledger: Ledger
            val ids: Map<Entry, Long>
            if (shuffled) {
                ledger = newLedger()
                ids = mutableMapOf<Entry, Long>().also { entered ->
                    // 股數還不夠的先跳過，等其他交易補登後再試
                    var pending = recorded.keys.shuffled(random)
                    while (pending.isNotEmpty()) {
                        pending.forEach { entry ->
                            runCatching { ledger.enter(entry.type, entry.shares, entry.day, entry.price).id }
                                .onSuccess { entered[entry] = it }
                        }
                        val left = pending.filter { it !in entered }
                        if (left.size == pending.size) return@repeat
                        pending = left
                    }
                }
                assertEquals("seed=$seed 補登後", chronological.contents(), ledger.contents())
            } else {
                ledger = chronological
                ids = recorded.mapValues { it.value.id }
            }
            val removed = recorded.keys.random(random)
            val targetId = ids.getValue(removed)
            val label = "seed=$seed 分割=${splitDay?.let { ratio }} 刪除 $removed"

            val expected = runCatching {
                newLedger().also { other ->
                    val others = linkedMapOf<Entry, Transaction>()
                    recorded.keys.filter { it !== removed }.forEach { others[it] = other.record(it, others) }
                }
            }.getOrNull()
            val blocker = ledger.delete.findBlocker(targetId)
            if (expected == null) {
                assertTrue("$label 應該拒絕", blocker != null)
                assertRejected(ledger, targetId)
                counts.rejected++
                return@repeat
            }
            assertNull(label, blocker)
            val impactIds = ledger.delete.previewImpact(targetId)?.affectedClosings.orEmpty().map { it.transactionId }.toSet()
            val pnlBefore = ledger.store.transactions.mapValues { it.value.realizedPnl }
            ledger.delete(targetId)

            assertEquals(label, expected.contents().joinToString("\n"), ledger.contents().joinToString("\n"))
            val changedIds = ledger.store.transactions.values
                .filter { it.isClosing && it.realizedPnl?.compareTo(pnlBefore[it.id]) != 0 }.map { it.id }.toSet()
            assertEquals("$label 確認視窗要列出每一筆變動", changedIds, impactIds)
            counts.deleted++
            if (impactIds.isNotEmpty()) counts.withImpact++
            if (recorded.keys.any { it.fromLot != null }) counts.withManualLot++
        }
        return counts
    }

    private data class DeletionCounts(
        var deleted: Int = 0,
        var rejected: Int = 0,
        var withImpact: Int = 0,
        var withManualLot: Int = 0,
    )

    @Test
    fun randomLedger_deletingAnyTradeMatchesLedgerWithoutIt() = runTest {
        val counts = checkDeletingAnyTradeMatchesLedgerWithoutIt(shuffled = false)
        assertTrue("$counts", counts.deleted > 60 && counts.rejected > 10 && counts.withImpact > 15 && counts.withManualLot > 15)
    }

    @Test
    fun randomBackdatedLedger_deletingAnyTradeMatchesLedgerWithoutIt() = runTest {
        val counts = checkDeletingAnyTradeMatchesLedgerWithoutIt(shuffled = true)
        assertTrue("$counts", counts.deleted > 20 && counts.withImpact > 5)
    }

    @Test
    fun deleteTrade_marksSnapshotDirtyOnlyWhenDeletionSucceeds() = runTest {
        val ledger = Ledger().open()
        val buy = ledger.trade(TradeType.BUY_CASH, 1000, day = 0)
        val sell = ledger.trade(TradeType.SELL_CASH, 400, day = 5)

        // 不可刪的開倉交易被拒時，不可標記快照失效
        assertRejected(ledger, buy.id)
        assertTrue("刪除失敗不應標記重算：${ledger.dirtyDates}", ledger.dirtyDates.isEmpty())

        // 成功刪除平倉交易後才標記該交易日期失效
        ledger.delete(sell.id)
        assertEquals(listOf(sell.date), ledger.dirtyDates)
    }

    private suspend fun assertRejected(ledger: Ledger, transactionId: Long) {
        try {
            ledger.delete(transactionId)
        } catch (_: TradeNotDeletableException) {
            return
        }
        throw AssertionError("應該拒絕刪除交易 $transactionId")
    }
}
