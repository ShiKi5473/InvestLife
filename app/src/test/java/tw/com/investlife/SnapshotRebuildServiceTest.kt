package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.data.history.SnapshotRebuildService
import tw.com.investlife.data.history.SnapshotWriteLock
import tw.com.investlife.domain.analytics.HistoricalSnapshotBuilder
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.DirtyMark
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import java.math.BigDecimal
import java.time.LocalDate

class SnapshotRebuildServiceTest {

    private class InMemorySnapshotInvalidator : SnapshotInvalidator {
        var mark: DirtyMark? = null
        private var nextGen = 1L

        override suspend fun markDirty(fromDate: LocalDate) {
            val overwriteFrom = listOfNotNull(mark?.overwriteFrom, fromDate).min()
            mark = DirtyMark(listOfNotNull(mark?.fromDate, fromDate).min(), nextGen++, overwriteFrom)
        }

        override suspend fun markMissing(fromDate: LocalDate) {
            mark = DirtyMark(listOfNotNull(mark?.fromDate, fromDate).min(), nextGen++, mark?.overwriteFrom)
        }

        override suspend fun peek(): DirtyMark? = mark

        override suspend fun clearIfUnchanged(mark: DirtyMark) {
            if (this.mark?.generation == mark.generation) {
                this.mark = null
            }
        }
    }

    private class TestHarness {
        val store = InMemoryLedgerStore()
        val txRunner = FakeDatabaseTransactionRunner(store)
        val accountRepo = FakeAccountRepository(store)
        val cashFlowRepo = FakeCashFlowRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val dividendRepo = FakeDividendRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val pledgeRepo = FakePledgeRepository(store)
        val quoteRepo = FakeStockQuoteRepository()
        val snapshotRepo = FakeDailySnapshotRepository(store)
        val priceHistoryRepo = FakeStockPriceHistoryRepository()
        val prefsRepo = FakeUserPreferencesRepository(AppPreferences(adjustCostWithDividendInventory = false))
        val invalidator = InMemorySnapshotInvalidator()

        private val applySplit = ApplyStockSplitUseCase()
        private val calcCost = CalculateTradeCostUseCase()
        private val allocateDividend = AllocateDividendUseCase(applySplit)

        val executeTrade = ExecuteTradeUseCase(
            transactionRunner = txRunner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = calcCost,
            applyStockSplitUseCase = applySplit,
            pledgeRepository = pledgeRepo,
            snapshotInvalidator = invalidator,
        )

        val metricsUseCase = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            dividendRepository = dividendRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            applyStockSplitUseCase = applySplit,
            calculateTradeCostUseCase = calcCost,
            allocateDividendUseCase = allocateDividend,
            pledgeRepository = pledgeRepo,
        )

        val rebuildService = SnapshotRebuildService(
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            cashFlowRepository = cashFlowRepo,
            dividendRepository = dividendRepo,
            pledgeRepository = pledgeRepo,
            stockSplitRepository = splitRepo,
            stockQuoteRepository = quoteRepo,
            dailySnapshotRepository = snapshotRepo,
            stockPriceHistoryRepository = priceHistoryRepo,
            calculateAccountMetricsUseCase = metricsUseCase,
            transactionRunner = txRunner,
            snapshotBuilder = HistoricalSnapshotBuilder(),
            snapshotInvalidator = invalidator,
            snapshotWriteLock = SnapshotWriteLock(),
        )
    }

    @Test
    fun rebuildIfDirty_overwritesActualSnapshotsInRange_skipsMissingClose_andRewritesTodayLive() = runTest {
        val h = TestHarness()
        val dInit = LocalDate.of(2026, 11, 1)
        val dBeforeRange = LocalDate.of(2026, 11, 5)
        val dBackdate = LocalDate.of(2026, 11, 10)
        val dInRangeMissingClose = LocalDate.of(2026, 10, 1) // 測試缺價案例改用先無價日
        val dNoCloseDay = LocalDate.of(2026, 11, 12)
        val dInRangeWithClose = LocalDate.of(2026, 11, 15)
        val dToday = LocalDate.of(2026, 11, 20)

        val accountId = h.accountRepo.upsertAccount(
            Account(
                name = "融資重算戶",
                initialCapital = BigDecimal("1000000"),
                initialDate = dInit,
                feeDiscount = BigDecimal("0.6"),
                marginLoanRatio = BigDecimal("0.6"),
            ),
        )

        // 先存在舊的實際快照（尚未包含補登的 11/10 交易）
        h.snapshotRepo.upsertAll(
            listOf(
                DailySnapshot(dBeforeRange, accountId, BigDecimal("0"), BigDecimal("0"), BigDecimal("1000000"), BigDecimal("1000000"), BigDecimal("0"), isEstimated = false),
                DailySnapshot(dBackdate, accountId, BigDecimal("0"), BigDecimal("0"), BigDecimal("1000000"), BigDecimal("1000000"), BigDecimal("0"), isEstimated = false),
                DailySnapshot(dNoCloseDay, accountId, BigDecimal("99999"), BigDecimal("0"), BigDecimal("900000"), BigDecimal("999999"), BigDecimal("0"), isEstimated = false),
                DailySnapshot(dInRangeWithClose, accountId, BigDecimal("0"), BigDecimal("0"), BigDecimal("1000000"), BigDecimal("1000000"), BigDecimal("0"), isEstimated = false),
                DailySnapshot(dToday, accountId, BigDecimal("0"), BigDecimal("0"), BigDecimal("1000000"), BigDecimal("1000000"), BigDecimal("0"), isEstimated = false),
            ),
        )

        // 只有 11/10 與 11/15 有 2330 收盤價，11/12 與前一天都沒收盤價（為了觸發缺價略過，改用另兩檔：0050 在 11/12 缺價、且在 11/10 才買入，11/12 前無任何收盤價）
        // 更直接：11/10 融資買 2330（11/10 無收盤價），11/15 才有 2330 收盤價 -> 11/10..11/14 缺價，11/15 有價
        h.priceHistoryRepo.upsertCloses(
            listOf(
                HistoricalClose("2330", dInRangeWithClose, BigDecimal("950")),
            ),
        )
        h.quoteRepo.upsertQuotes(
            listOf(
                StockQuote("2330", "台積電", "TSE", BigDecimal("980"), BigDecimal("950"), BigDecimal("30"), BigDecimal("3.16")),
            ),
        )

        // 補登 11/10 的融資買進 1000 股 @ 900（自備 36 萬＋手續費，融資 54 萬）
        h.executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_MARGIN,
                shares = BigDecimal("1000"),
                price = BigDecimal("900"),
                date = dBackdate,
            ),
        )
        assertEquals(dBackdate, h.invalidator.peek()?.fromDate)

        val outcome = h.rebuildService.rebuildIfDirty(today = dToday)
        assertNull(h.invalidator.peek())
        // 11/15 重算成功（1 天）；11/10 與 11/12 缺收盤價保留原快照（2 天）；今日快照走即時路徑重寫
        assertEquals(1, outcome.rebuiltDays)
        assertEquals(2, outcome.skippedMissingCloseDays)
        assertTrue(outcome.todayRewritten)

        val all = h.snapshotRepo.getAll().associateBy { it.date }
        // (c) 範圍之前（11/5）不動
        val snapBefore = all.getValue(dBeforeRange)
        assertFalse(snapBefore.isEstimated)
        assertEquals(0, BigDecimal("1000000").compareTo(snapBefore.cashBalance))

        // (b) 缺收盤價的日期（11/12）保留原數值但標記為推估，讓後續回補會重算
        val snapMissing = all.getValue(dNoCloseDay)
        assertTrue(snapMissing.isEstimated)
        assertEquals(0, BigDecimal("99999").compareTo(snapMissing.totalMarketValue))

        // (a) 範圍內有價日（11/15）已覆寫為推估快照且淨資產、融資負債正確
        val snapRebuilt = all.getValue(dInRangeWithClose)
        assertTrue(snapRebuilt.isEstimated)
        assertEquals(0, BigDecimal("950000").compareTo(snapRebuilt.totalMarketValue))
        assertEquals(0, BigDecimal("540000").compareTo(snapRebuilt.totalLiabilities!!))
        val expectedMetrics15 = h.metricsUseCase(accountId, mapOf("2330" to BigDecimal("950")), dInRangeWithClose)
        assertEquals(0, expectedMetrics15.netAssetValue.compareTo(snapRebuilt.netAssetValue!!))

        // (e) 今日（11/20）走即時路徑重寫，維持 isEstimated = false
        val snapToday = all.getValue(dToday)
        assertFalse(snapToday.isEstimated)
        assertEquals(0, BigDecimal("980000").compareTo(snapToday.totalMarketValue))
        val expectedMetricsToday = h.metricsUseCase(accountId, mapOf("2330" to BigDecimal("980")), dToday)
        assertEquals(0, expectedMetricsToday.netAssetValue.compareTo(snapToday.netAssetValue!!))
        assertEquals(dInRangeMissingClose.isBefore(dInit), true)
    }

    @Test
    fun rebuildIfDirty_missingClosesFilledIn_keepLaterActualSnapshots() = runTest {
        // 12/10 才安裝並補登 11/20 的買進：之前的日子要補推估，之後每天的實際快照不能變成推估
        val buyDate = LocalDate.of(2026, 11, 20)
        val gapDate = LocalDate.of(2026, 12, 1)
        val actualDates = listOf(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 11))
        val correctedDate = LocalDate.of(2026, 12, 14)
        val today = LocalDate.of(2026, 12, 16)

        suspend fun harness(): TestHarness {
            val h = TestHarness()
            val accountId = h.accountRepo.upsertAccount(
                Account(name = "補收盤價", initialCapital = BigDecimal("1000000"), initialDate = buyDate),
            )
            h.executeTrade(
                ExecuteTradeRequest(accountId, "2330", "台積電", TradeType.BUY_CASH, BigDecimal("100"), BigDecimal("900"), buyDate),
            )
            h.invalidator.mark = null
            h.priceHistoryRepo.upsertCloses(
                (listOf(gapDate, correctedDate) + actualDates).map { HistoricalClose("2330", it, BigDecimal("950")) },
            )
            h.snapshotRepo.upsertAll(
                (actualDates + correctedDate + today).map { date ->
                    DailySnapshot(date, accountId, BigDecimal("12345"), BigDecimal("90000"), BigDecimal("900000"), isEstimated = false)
                },
            )
            return h
        }

        val onlyMissing = harness()
        onlyMissing.invalidator.markMissing(gapDate)
        val outcome = onlyMissing.rebuildService.rebuildIfDirty(today = today)
        assertNull(onlyMissing.invalidator.peek())
        assertEquals(1, outcome.rebuiltDays)
        assertFalse(outcome.todayRewritten)
        val filled = onlyMissing.snapshotRepo.getAll().associateBy { it.date }
        assertTrue(filled.getValue(gapDate).isEstimated)
        assertEquals(0, BigDecimal("95000").compareTo(filled.getValue(gapDate).totalMarketValue))
        (actualDates + correctedDate + today).forEach { date ->
            assertFalse("$date", filled.getValue(date).isEstimated)
            assertEquals("$date", 0, BigDecimal("12345").compareTo(filled.getValue(date).totalMarketValue))
        }

        // 同時有收盤價被更正時，只從更正的那天起重算實際快照
        val withCorrection = harness()
        withCorrection.invalidator.markMissing(gapDate)
        withCorrection.invalidator.markDirty(correctedDate)
        assertEquals(2, withCorrection.rebuildService.rebuildIfDirty(today = today).rebuiltDays)
        val corrected = withCorrection.snapshotRepo.getAll().associateBy { it.date }
        assertTrue(corrected.getValue(gapDate).isEstimated)
        actualDates.forEach { assertFalse("$it", corrected.getValue(it).isEstimated) }
        assertEquals(0, BigDecimal("95000").compareTo(corrected.getValue(correctedDate).totalMarketValue))
    }

    @Test
    fun rebuildIfDirty_initialDateMovedForward_deletesSnapshotsBeforeNewInitialDate() = runTest {
        val h = TestHarness()
        val oldInit = LocalDate.of(2026, 11, 1)
        val newInit = LocalDate.of(2026, 11, 10)
        val today = LocalDate.of(2026, 11, 20)
        val accountId = h.accountRepo.upsertAccount(
            Account(name = "開戶日右移測試", initialCapital = BigDecimal("500000"), initialDate = oldInit),
        )
        h.snapshotRepo.upsertAll(
            listOf(
                DailySnapshot(LocalDate.of(2026, 11, 3), accountId, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal("500000"), isEstimated = false),
                DailySnapshot(LocalDate.of(2026, 11, 9), accountId, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal("500000"), isEstimated = true),
                DailySnapshot(LocalDate.of(2026, 11, 12), accountId, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal("500000"), isEstimated = false),
            ),
        )

        // 模擬 AccountEditor 把 initialDate 改為 11/10 並標記 min(oldInit, newInit)
        h.accountRepo.upsertAccount(
            Account(id = accountId, name = "開戶日右移測試", initialCapital = BigDecimal("500000"), initialDate = newInit),
        )
        h.invalidator.markDirty(oldInit)

        h.rebuildService.rebuildIfDirty(today = today)
        val remainingDates = h.snapshotRepo.getAll().map { it.date }
        assertEquals(listOf(LocalDate.of(2026, 11, 12)), remainingDates)
    }

    @Test
    fun rebuildIfDirty_fromDateAfterYesterdayWithoutTodaySnapshot_clearsMarkWithoutWork() = runTest {
        val h = TestHarness()
        val today = LocalDate.of(2026, 11, 20)
        h.accountRepo.upsertAccount(
            Account(name = "純當日", initialCapital = BigDecimal("100000"), initialDate = today),
        )
        h.invalidator.markDirty(today)
        assertNotNull(h.invalidator.peek())

        val outcome = h.rebuildService.rebuildIfDirty(today = today)
        assertEquals(0, outcome.rebuiltDays)
        assertEquals(0, outcome.skippedMissingCloseDays)
        assertFalse(outcome.todayRewritten)
        assertNull(h.invalidator.peek())
    }

    @Test
    fun rebuildRange_withOverwriteActualFalse_preservesActualSnapshotsEvenWithoutTransactions() = runTest {
        val h = TestHarness()
        val accountId = h.accountRepo.upsertAccount(
            Account(name = "無交易帳戶", initialCapital = BigDecimal("200000"), initialDate = LocalDate.of(2026, 11, 1)),
        )
        val dActual = LocalDate.of(2026, 11, 5)
        val dEstimated = LocalDate.of(2026, 11, 6)
        h.snapshotRepo.upsertAll(
            listOf(
                DailySnapshot(dActual, accountId, BigDecimal("111"), BigDecimal.ZERO, BigDecimal("200000"), isEstimated = false),
                DailySnapshot(dEstimated, accountId, BigDecimal("999"), BigDecimal.ZERO, BigDecimal("999"), isEstimated = true),
            ),
        )

        val result = h.rebuildService.rebuildRange(
            fromDate = LocalDate.of(2026, 11, 1),
            toDate = LocalDate.of(2026, 11, 10),
            overwriteActual = false,
        )
        assertEquals(1, result.rebuiltDays)
        val byDate = h.snapshotRepo.getAll().associateBy { it.date }
        // 實際快照保留原值 111
        assertFalse(byDate.getValue(dActual).isEstimated)
        assertEquals(0, BigDecimal("111").compareTo(byDate.getValue(dActual).totalMarketValue))
        // 舊推估快照依目前帳戶現金 200,000 重建，不再殘留 999
        assertTrue(byDate.getValue(dEstimated).isEstimated)
        assertEquals(0, BigDecimal.ZERO.compareTo(byDate.getValue(dEstimated).totalMarketValue))
        assertEquals(0, BigDecimal("200000").compareTo(byDate.getValue(dEstimated).cashBalance))
    }
}
