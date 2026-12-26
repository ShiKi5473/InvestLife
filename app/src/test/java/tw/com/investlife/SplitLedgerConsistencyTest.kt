package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import tw.com.investlife.domain.analytics.HoldingHistory
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AdjustedInventoryLot
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.InsufficientInventoryException
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.domain.usecase.toWholeShareAllocations
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.random.Random

/**
 * 隨機產生多批買進、部分賣出與多次分割（含反分割、減資），確認持股、可賣股數、成本與歷史持股都一致。
 */
class SplitLedgerConsistencyTest {

    private val splitRatios = listOf("4" to "1", "2" to "1", "22" to "1", "1" to "2", "1" to "3", "7" to "10", "95" to "100")

    @Test
    fun randomTradesAcrossSplits_keepSharesCostAndHistoryConsistent() = runTest {
        repeat(120) { seed -> Scenario(Random(seed), "seed=$seed").run() }
    }

    @Test
    fun randomTradesWithBackdatedBuys_keepSharesAndHistoryConsistent() = runTest {
        repeat(120) { seed -> Scenario(Random(1_000 + seed), "backdated seed=$seed").runWithBackdatedBuys() }
    }

    @Test
    fun splitRecordedAfterALaterSale_showsTheSharesActuallyHeld() = runTest {
        // 買 1000 股，1 拆 4 之後賣出 300 股，事後才補登分割 → 4000 − 300 = 3700
        Scenario(Random(0), "late split").runWithLateSplit()
    }

    private inner class Scenario(private val random: Random, private val label: String) {
        private val store = InMemoryLedgerStore()
        private val txRepo = FakeTransactionRepository(store)
        private val lotRepo = FakeInventoryLotRepository(store)
        private val splitRepo = FakeStockSplitRepository(store)
        private val prefsRepo = FakeUserPreferencesRepository()
        private val accountRepo = FakeAccountRepository(store)
        private val applySplit = ApplyStockSplitUseCase()
        private val executeTrade = ExecuteTradeUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = FakeTradeLotMatchRepository(store),
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = applySplit,
        )
        private var accountId = 0L
        private var date = LocalDate.of(2024, 1, 2)

        /** 以「整個部位每次分割捨去一次」推算的正確持股，鍵為平倉類型 */
        private val expected = mutableMapOf(TradeType.SELL_CASH to 0L, TradeType.SELL_MARGIN to 0L)
        private val expectedByDate = sortedMapOf<LocalDate, Long>()

        suspend fun run() {
            accountId = accountRepo.upsertAccount(
                Account(name = "測試", initialCapital = BigDecimal("10000000"), initialDate = date),
            )
            repeat(30) { step ->
                if (random.nextInt(3) > 0) date = date.plusDays(random.nextLong(1, 6))
                when {
                    step > 2 && random.nextInt(6) == 0 -> split()
                    step > 0 && random.nextInt(3) == 0 -> sellSome()
                    else -> buy()
                }
                verifyHoldings()
            }
            date = date.plusDays(1)
            expected.keys.toList().forEach { closeType ->
                assertCannotSell(closeType, expected.getValue(closeType) + 1)
                sell(closeType, expected.getValue(closeType))
            }
            verifyHoldings()
            assertTrue(label, adjustedLots().all { it.adjustedRemainingShares.signum() == 0 })
            verifyCostIsConserved()
            verifyLotReconstruction()
            verifyHistory()
        }

        /** 補登的買進會改變之前每次分割捨去的畸零股，正確持股改由全部交易依日期重算 */
        suspend fun runWithBackdatedBuys() {
            accountId = accountRepo.upsertAccount(
                Account(name = "測試", initialCapital = BigDecimal("10000000"), initialDate = date),
            )
            val firstDate = date
            repeat(30) { step ->
                if (random.nextInt(3) > 0) date = date.plusDays(random.nextLong(1, 6))
                when {
                    step > 2 && random.nextInt(6) == 0 -> split()
                    step > 0 && random.nextInt(3) == 0 -> sellSome()
                    step > 0 && random.nextInt(3) == 0 -> {
                        val today = date
                        date = firstDate.plusDays(random.nextLong(0, ChronoUnit.DAYS.between(firstDate, today) + 1))
                        buy()
                        date = today
                    }
                    else -> buy()
                }
                replaySharesHeld()
                verifyHoldings()
            }
            date = date.plusDays(1)
            expected.keys.toList().forEach { closeType ->
                assertCannotSell(closeType, expected.getValue(closeType) + 1)
                sell(closeType, expected.getValue(closeType))
            }
            verifyHoldings()
        }

        suspend fun runWithLateSplit() {
            accountId = accountRepo.upsertAccount(
                Account(name = "測試", initialCapital = BigDecimal("10000000"), initialDate = date),
            )
            trade(TradeType.BUY_CASH, 1_000)
            date = date.plusDays(10)
            val lateSplit = StockSplit(stockSymbol = SYMBOL, effectiveDate = date.minusDays(5), numerator = BigDecimal("4"), denominator = BigDecimal.ONE)
            executeTrade(request(TradeType.SELL_CASH, 300).copy(price = marketPrice(listOf(lateSplit))))
            splitRepo.upsert(lateSplit)
            replaySharesHeld()
            assertEquals(3_700L, expected.getValue(TradeType.SELL_CASH))
            verifyHoldings()
            assertCannotSell(TradeType.SELL_CASH, 3_701)
            trade(TradeType.SELL_CASH, 3_700)
            expected[TradeType.SELL_CASH] = 0
            verifyHoldings()
        }

        private fun replaySharesHeld() {
            val splits = store.splits.values.sortedBy { it.effectiveDate }
            expected.keys.toList().forEach { closeType ->
                val types = closeType.closableOriginTypes() + closeType
                val trades = store.transactions.values.filter { it.tradeType in types }
                var from = LocalDate.MIN
                var held = 0L
                fun addTradesBefore(until: LocalDate) {
                    held += trades.filter { !it.date.isBefore(from) && it.date.isBefore(until) }
                        .sumOf { if (it.tradeType == closeType) -it.shares.longValueExact() else it.shares.longValueExact() }
                    from = until
                }
                splits.forEach { split ->
                    addTradesBefore(split.effectiveDate)
                    held = held * split.numerator.longValueExact() / split.denominator.longValueExact()
                }
                addTradesBefore(LocalDate.MAX)
                expected[closeType] = held
            }
        }

        private suspend fun buy() {
            val closeType = if (random.nextInt(4) == 0) TradeType.SELL_MARGIN else TradeType.SELL_CASH
            val shares = if (random.nextBoolean()) random.nextLong(1, 20) else random.nextLong(20, 3000)
            trade(if (closeType == TradeType.SELL_MARGIN) TradeType.BUY_MARGIN else TradeType.BUY_CASH, shares)
            expected[closeType] = expected.getValue(closeType) + shares
        }

        private suspend fun sellSome() {
            val closeType = expected.keys.random(random)
            val held = expected.getValue(closeType)
            if (held > 0) sell(closeType, random.nextLong(1, held + 1))
        }

        private suspend fun sell(closeType: TradeType, shares: Long) {
            if (shares <= 0) return
            val selectedLots = if (random.nextInt(3) == 0) {
                adjustedLots()
                    .filter { it.adjustedRemainingShares.signum() > 0 && store.transactions.getValue(it.lot.buyTxId).tradeType in closeType.closableOriginTypes() }
                    .shuffled(random)
                    .let { lots -> lots.take(random.nextInt(1, lots.size + 1)) }
                    .toWholeShareAllocations()
            } else {
                emptyList()
            }
            prefsRepo.setManualLotSelectionEnabled(selectedLots.isNotEmpty())
            val sharesToSell = if (selectedLots.isEmpty()) shares else selectedLots.sumOf { it.sharesToClose }.longValueExact()
            val result = executeTrade(request(closeType, sharesToSell).copy(selectedLotAllocations = selectedLots))
            assertEquals(
                "$label $date 配對股數",
                0,
                result.lotMatches.sumOf { it.matchedShares }.compareTo(BigDecimal(sharesToSell)),
            )
            expected[closeType] = expected.getValue(closeType) - sharesToSell
            // 手動指定時只賣出選取的批次，剩下的再依先進先出賣掉
            if (sharesToSell < shares) {
                prefsRepo.setManualLotSelectionEnabled(false)
                executeTrade(request(closeType, shares - sharesToSell))
                expected[closeType] = expected.getValue(closeType) - (shares - sharesToSell)
            }
        }

        private suspend fun split() {
            date = date.plusDays(1)
            val (numerator, denominator) = splitRatios.random(random)
            splitRepo.upsert(
                StockSplit(
                    stockSymbol = SYMBOL,
                    effectiveDate = date,
                    numerator = BigDecimal(numerator),
                    denominator = BigDecimal(denominator),
                ),
            )
            expected.replaceAll { _, shares -> shares * numerator.toLong() / denominator.toLong() }
        }

        private suspend fun assertCannotSell(closeType: TradeType, shares: Long) {
            prefsRepo.setManualLotSelectionEnabled(false)
            try {
                executeTrade(request(closeType, shares))
                fail("$label 應該只能賣出 ${shares - 1} 股")
            } catch (_: InsufficientInventoryException) {
                // 預期結果
            }
        }

        private suspend fun trade(type: TradeType, shares: Long) = executeTrade(request(type, shares))

        private fun request(type: TradeType, shares: Long) = ExecuteTradeRequest(
            accountId = accountId,
            stockSymbol = SYMBOL,
            stockName = SYMBOL,
            tradeType = type,
            shares = BigDecimal(shares),
            price = marketPrice(store.splits.values),
            date = date,
        )

        /** 沒有漲跌、只隨分割換算的股價 */
        private fun marketPrice(splits: Collection<StockSplit>): BigDecimal = splits
            .filter { !it.effectiveDate.isAfter(date) }
            .fold(PRICE) { price, split -> price.multiply(split.denominator).divide(split.numerator, 8, RoundingMode.HALF_UP) }

        private fun adjustedLots(): List<AdjustedInventoryLot> = applySplit.adjustLots(
            lots = store.lots.values.filter { it.remainingShares.signum() > 0 },
            splitsForSymbol = store.splits.values.toList(),
            transactions = store.transactions.values.toList(),
            asOfDate = date,
        )

        private fun verifyHoldings() {
            val lots = adjustedLots()
            expected.forEach { (closeType, shares) ->
                val held = lots
                    .filter { store.transactions.getValue(it.lot.buyTxId).tradeType in closeType.closableOriginTypes() }
                    .sumOf { it.adjustedRemainingShares }
                assertEquals("$label $date $closeType 持股 $held，應為 $shares", 0, held.compareTo(BigDecimal(shares)))
            }
            val total = applySplit.adjustHoldings(
                lots = store.lots.values.toList(),
                allSplits = store.splits.values.toList(),
                transactions = store.transactions.values.toList(),
                asOfDate = date,
            ).sumOf { it.totalShares }
            assertEquals("$label $date 合計 $total", 0, total.compareTo(BigDecimal(expected.values.sum())))
            expectedByDate[date] = expected.values.sum()
        }

        private fun verifyCostIsConserved() {
            store.lots.values.forEach { lot ->
                val opening = store.transactions.getValue(lot.buyTxId)
                val matchedCost = store.matches.values.filter { it.lotId == lot.id }.sumOf { it.allocatedCostBasis }
                assertEquals("$label 批次 ${lot.id} 成本", 0, matchedCost.add(lot.remainingCost).compareTo(opening.netAmount))
            }
            val repaid = store.transactions.values.filter { it.tradeType == TradeType.SELL_MARGIN }.sumOf { it.leverageAmount }
            val borrowed = store.transactions.values.filter { it.tradeType == TradeType.BUY_MARGIN }.sumOf { it.leverageAmount }
            val outstanding = store.lots.values.sumOf {
                LiabilityMath.marginLoanLeft(store.transactions.getValue(it.buyTxId), it.remainingShares, it.originalShares)
            }
            assertEquals("$label 融資金額", 0, repaid.add(outstanding).compareTo(borrowed))
        }

        private fun verifyLotReconstruction() {
            store.lots.values.forEach { lot ->
                val preSplit = LiabilityMath.matchSharesToPreSplit(
                    lot = lot,
                    matchesForLot = store.matches.values.filter { it.lotId == lot.id },
                    splitsForSymbol = store.splits.values.toList(),
                    transactions = store.transactions.values.toList(),
                )
                val rebuilt = preSplit.sumOf { it.second }.add(lot.remainingShares).setScale(6, RoundingMode.HALF_UP)
                assertEquals("$label 批次 ${lot.id} 還原股數 $rebuilt", 0, rebuilt.compareTo(lot.originalShares))
            }
        }

        private fun verifyHistory() {
            val dates = expectedByDate.keys.toList()
            val valuations = HoldingHistory(
                transactions = store.transactions.values.toList(),
                splits = store.splits.values.toList(),
                lots = store.lots.values.toList(),
                matches = store.matches.values.toList(),
                closes = emptyList(),
            ).valuations(dates)
            dates.zip(valuations) { day, bySymbol ->
                val shares = bySymbol[SYMBOL]?.shares ?: BigDecimal.ZERO
                assertEquals("$label $day 歷史持股 $shares", 0, shares.compareTo(BigDecimal(expectedByDate.getValue(day))))
            }
        }
    }

    private companion object {
        const val SYMBOL = "2002"
        val PRICE: BigDecimal = BigDecimal("37.5")
    }
}
