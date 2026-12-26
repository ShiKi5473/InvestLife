package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.model.Account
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
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.TradeNotDeletableException
import java.math.BigDecimal
import java.time.LocalDate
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
        private val accountRepo = FakeAccountRepository(store)
        private val applySplit = ApplyStockSplitUseCase()
        private val execute = ExecuteTradeUseCase(
            transactionRunner = runner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = FakeUserPreferencesRepository(),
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
        )
        var accountId = 0L

        suspend fun open() = apply {
            accountId = accountRepo.upsertAccount(
                Account(name = "測試", initialCapital = BigDecimal("10000000"), initialDate = start),
            )
        }

        suspend fun trade(type: TradeType, shares: Long, day: Long, price: String = "100"): Transaction = execute(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = type,
                shares = BigDecimal(shares),
                price = BigDecimal(price),
                date = start.plusDays(day),
            ),
        ).transaction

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

        fun remainingShares(): List<BigDecimal> = store.lots.values.map { it.remainingShares.stripTrailingZeros() }

        fun state() = LedgerState(
            transactions = store.transactions.values.toSet(),
            remainingByLot = store.lots.mapValues { it.value.remainingShares },
            matches = store.matches.values.toSet(),
        )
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
    fun soldBuyAndEarlierSale_areRejectedAndNameTheRecordToDeleteFirst() = runTest {
        val ledger = Ledger().open()
        val buy = ledger.trade(TradeType.BUY_CASH, 1000, day = 0)
        val firstSale = ledger.trade(TradeType.SELL_CASH, 100, day = 1)
        val lastSale = ledger.trade(TradeType.SELL_CASH, 100, day = 2)
        val before = ledger.state()

        assertTrue(ledger.delete.findBlocker(buy.id).orEmpty().contains("2025/01/08 賣出"))
        assertTrue(ledger.delete.findBlocker(firstSale.id).orEmpty().contains("2025/01/08 的賣出"))
        assertRejected(ledger, buy.id)
        assertRejected(ledger, firstSale.id)
        ledger.state().assertSameAs(before, "被拒絕時不可改動資料")

        listOf(lastSale, firstSale, buy).forEach { ledger.delete(it.id) }
        assertTrue(ledger.store.transactions.isEmpty() && ledger.store.lots.isEmpty() && ledger.store.matches.isEmpty())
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
    fun buyBeforeSplitWithLaterSale_isRejected() = runTest {
        val ledger = Ledger().open()
        ledger.trade(TradeType.BUY_CASH, 1001, day = 0)
        val untouched = ledger.trade(TradeType.BUY_CASH, 1, day = 1)
        ledger.split("1", "2", day = 3)
        ledger.trade(TradeType.SELL_CASH, 100, day = 4)

        assertRejected(ledger, untouched.id)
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
        val scheduleId = ledger.recurringRepo.upsertSchedule(
            RecurringSchedule(
                scheduleType = RecurringScheduleType.STOCK_DCA,
                targetId = ledger.accountId,
                stockSymbol = "2330",
                amount = BigDecimal("5000"),
                frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                daysSpec = "6",
                startDate = start,
            ),
        )
        val buy = ledger.trade(TradeType.BUY_CASH, 50, day = 0)
        ledger.recurringRepo.insertOccurrenceIgnore(
            RecurringOccurrence(
                scheduleId = scheduleId,
                dueDate = start,
                scheduledFor = start,
                status = RecurringOccurrenceStatus.DONE,
                resultRefId = buy.id,
            ),
        )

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
                val deletedLaterBuy = laterBuy != null && runCatching { ledger.delete(laterBuy.id) }.isSuccess
                if (laterBuy == null || deletedLaterBuy) {
                    ledger.state().assertSameAs(before, "seed=$seed step=$step 賣出 $shares 股", sharesTolerance = "0.1")
                } else {
                    // 補登的買進在分割前且分割後已有其他平倉時不允許刪除，但刪除該筆賣出仍須還原原本各批與配對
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
