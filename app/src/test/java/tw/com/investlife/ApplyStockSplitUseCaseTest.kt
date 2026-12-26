package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.model.AdjustedInventoryLot
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import java.math.BigDecimal
import java.time.LocalDate

/** 建立批次的現股買進交易 */
internal fun openingTransaction(lot: InventoryLot): Transaction = Transaction(
    id = lot.buyTxId,
    accountId = lot.accountId,
    stockSymbol = lot.stockSymbol,
    stockName = lot.stockSymbol,
    tradeType = TradeType.BUY_CASH,
    shares = lot.originalShares,
    price = lot.unitCost,
    fee = BigDecimal.ZERO,
    tax = BigDecimal.ZERO,
    netAmount = lot.originalShares.multiply(lot.unitCost),
    date = lot.buyDate,
)

class ApplyStockSplitUseCaseTest {

    private val useCase = ApplyStockSplitUseCase()

    private fun adjustSingle(lot: InventoryLot, splits: List<StockSplit>, asOfDate: LocalDate): AdjustedInventoryLot =
        useCase.adjustLots(listOf(lot), splits, listOf(openingTransaction(lot)), asOfDate).single()

    @Test
    fun multipleSmallLots_roundDownOnceOnThePositionTotal() {
        // 定期定額 100 次、每次 1 股，減資 7:10 → 合計 70 股（逐批捨去會變成 0 股）
        val oneShareLots = (1..100).map { smallLot(id = it.toLong(), shares = "1") }
        val capitalReduction = split("7", "10")
        val adjusted = useCase.adjustLots(
            lots = oneShareLots,
            splitsForSymbol = listOf(capitalReduction),
            transactions = oneShareLots.map(::openingTransaction),
            asOfDate = capitalReduction.effectiveDate,
        )
        assertEquals(0, adjusted.sumOf { it.adjustedRemainingShares }.compareTo(BigDecimal("70")))
        assertEquals(0, adjusted.sumOf { it.costBasis }.compareTo(BigDecimal("1000")))

        // 24 批、每批 13 股，2 併 1 → 156 股
        val oddLots = (1..24).map { smallLot(id = it.toLong(), shares = "13") }
        val holding = useCase.adjustHoldings(
            lots = oddLots,
            allSplits = listOf(split("1", "2")),
            transactions = oddLots.map(::openingTransaction),
            asOfDate = capitalReduction.effectiveDate,
        ).single()
        assertEquals(0, holding.totalShares.compareTo(BigDecimal("156")))
    }

    @Test
    fun lotPartlySoldBeforeReverseSplit_doesNotLoseAShare() {
        // 買 1001 股、分割前賣 1 股，2 併 1 → 500 股
        val lot = smallLot(id = 1L, shares = "1001").copy(remainingShares = BigDecimal("1000"))
        val sell = openingTransaction(lot).copy(
            id = 2L,
            tradeType = TradeType.SELL_CASH,
            shares = BigDecimal.ONE,
            date = lot.buyDate.plusDays(1),
        )
        val reverseSplit = split("1", "2")
        val adjusted = useCase.adjustLots(
            lots = listOf(lot),
            splitsForSymbol = listOf(reverseSplit),
            transactions = listOf(openingTransaction(lot), sell),
            asOfDate = reverseSplit.effectiveDate,
        ).single()
        assertEquals(0, adjusted.adjustedRemainingShares.compareTo(BigDecimal("500")))
    }

    @Test
    fun lotSoldByOlderVersionAfterReverseSplit_keepsTheSharesActuallyHeld() {
        // 15＋10 股減資 7:10 → 17 股，再賣 5 股。1.2.0 依單批倍率扣成剩 7.5 股，逐批換算只有 11.9 股
        val partlySold = smallLot(id = 1L, shares = "15").copy(remainingShares = BigDecimal("7.5"))
        val untouched = smallLot(id = 2L, shares = "10")
        val capitalReduction = split("7", "10")
        val sell = openingTransaction(partlySold).copy(
            id = 3L,
            tradeType = TradeType.SELL_CASH,
            shares = BigDecimal("5"),
            date = capitalReduction.effectiveDate.plusDays(1),
        )
        // 分割後才買進的批次股數不受影響
        val boughtLater = smallLot(id = 4L, shares = "3").copy(buyDate = sell.date)
        val transactions = listOf(partlySold, untouched, boughtLater).map(::openingTransaction) + sell

        fun sharesOn(date: LocalDate) = useCase
            .adjustLots(listOf(partlySold, untouched, boughtLater), listOf(capitalReduction), transactions, date)
            .associate { it.lot.id to it.adjustedRemainingShares }

        val today = sharesOn(sell.date.plusDays(1))
        assertEquals(0, today.values.sumOf { it }.compareTo(BigDecimal("15")))
        assertEquals(0, today.getValue(4L).compareTo(BigDecimal("3")))

        // 基準日之後還有賣出時，剩餘股數已扣掉那筆賣出，不能用當天的持股
        val beforeSell = sharesOn(capitalReduction.effectiveDate)
        assertEquals(0, (beforeSell.getValue(1L) + beforeSell.getValue(2L)).compareTo(BigDecimal("11")))
    }

    @Test
    fun cashAndMarginPositions_areRoundedDownSeparately() {
        val cashLot = smallLot(id = 1L, shares = "101")
        val marginLot = smallLot(id = 2L, shares = "101")
        val reverseSplit = split("1", "2")
        val adjusted = useCase.adjustLots(
            lots = listOf(cashLot, marginLot),
            splitsForSymbol = listOf(reverseSplit),
            transactions = listOf(
                openingTransaction(cashLot),
                openingTransaction(marginLot).copy(tradeType = TradeType.BUY_MARGIN),
            ),
            asOfDate = reverseSplit.effectiveDate,
        )
        assertEquals(listOf("50", "50"), adjusted.map { it.adjustedRemainingShares.toPlainString() })
    }

    private fun smallLot(id: Long, shares: String) = InventoryLot(
        id = id,
        accountId = 1L,
        stockSymbol = "2002",
        buyTxId = id,
        originalShares = BigDecimal(shares),
        remainingShares = BigDecimal(shares),
        unitCost = BigDecimal("10"),
        buyDate = LocalDate.of(2026, 1, 5),
    )

    private fun split(numerator: String, denominator: String) = StockSplit(
        id = 1L,
        stockSymbol = "2002",
        effectiveDate = LocalDate.of(2026, 4, 1),
        numerator = BigDecimal(numerator),
        denominator = BigDecimal(denominator),
    )

    @Test
    fun sequentialSplits_multiplyRatiosOnlyForPriorLotsWithoutMutatingOriginal() {
        val preSplitLot = InventoryLot(
            id = 1L,
            accountId = 1L,
            stockSymbol = "0050",
            buyTxId = 1L,
            originalShares = BigDecimal("1000"),
            remainingShares = BigDecimal("1000"),
            unitCost = BigDecimal("200.0000"),
            buyDate = LocalDate.of(2025, 1, 10),
        )
        val midLot = InventoryLot(
            id = 2L,
            accountId = 1L,
            stockSymbol = "0050",
            buyTxId = 2L,
            originalShares = BigDecimal("1000"),
            remainingShares = BigDecimal("1000"),
            unitCost = BigDecimal("60.0000"),
            buyDate = LocalDate.of(2026, 3, 15),
        )

        val splits = listOf(
            // 1 拆 4 @ 2026-02-01
            StockSplit(
                id = 1L,
                stockSymbol = "0050",
                effectiveDate = LocalDate.of(2026, 2, 1),
                numerator = BigDecimal("4"),
                denominator = BigDecimal("1"),
            ),
            // 1 拆 2 @ 2026-06-01
            StockSplit(
                id = 2L,
                stockSymbol = "0050",
                effectiveDate = LocalDate.of(2026, 6, 1),
                numerator = BigDecimal("2"),
                denominator = BigDecimal("1"),
            ),
        )

        val summaries = useCase.adjustHoldings(
            lots = listOf(preSplitLot, midLot),
            allSplits = splits,
            transactions = listOf(preSplitLot, midLot).map(::openingTransaction),
            asOfDate = LocalDate.of(2026, 7, 1),
        )

        assertEquals(1, summaries.size)
        val summary = summaries.first()

        // preSplitLot 歷經 4x * 2x = 8x -> 8000 股 @ 25 元 (總成本 200,000)
        // midLot 歷經 2x -> 2000 股 @ 30 元 (總成本 60,000)
        // 合計：10,000 股，總成本 260,000，均價 26.0000 元
        assertEquals(0, summary.totalShares.compareTo(BigDecimal("10000")))
        assertEquals(0, summary.totalCostBasis.compareTo(BigDecimal("260000")))
        assertEquals(0, summary.averageUnitCost.compareTo(BigDecimal("26.0000")))

        // 確認原始 Lot 未被修改
        assertEquals(BigDecimal("1000"), preSplitLot.remainingShares)
        assertEquals(BigDecimal("200.0000"), preSplitLot.unitCost)
    }

    @Test
    fun adjustHoldings_reducesCostBasisWhenDividendAdjustmentEnabled() {
        val lot = InventoryLot(
            id = 1L,
            accountId = 1L,
            stockSymbol = "2330",
            buyTxId = 1L,
            originalShares = BigDecimal("1000"),
            remainingShares = BigDecimal("1000"),
            unitCost = BigDecimal("500"),
            buyDate = LocalDate.of(2025, 1, 1),
        )

        val summaries = useCase.adjustHoldings(
            lots = listOf(lot),
            allSplits = emptyList(),
            transactions = listOf(openingTransaction(lot)),
            asOfDate = LocalDate.of(2026, 1, 1),
            receivedDividendsBySymbol = mapOf("2330" to BigDecimal("15000")),
            adjustCostWithDividendInventory = true,
        )

        assertEquals(0, summaries.first().totalCostBasis.compareTo(BigDecimal("485000")))
        assertEquals(0, summaries.first().averageUnitCost.compareTo(BigDecimal("485")))
    }

    @Test
    fun reverseSplit_evenAndOddLots_floorsToWholeTaiwanSharesAndPreservesCostBasis() {
        val evenLot = InventoryLot(
            id = 1L,
            accountId = 1L,
            stockSymbol = "2002",
            buyTxId = 1L,
            originalShares = BigDecimal("1000"),
            remainingShares = BigDecimal("1000"),
            unitCost = BigDecimal("10.0000"),
            buyDate = LocalDate.of(2026, 1, 10),
        )
        val oddLotHalf = InventoryLot(
            id = 2L,
            accountId = 1L,
            stockSymbol = "2002",
            buyTxId = 2L,
            originalShares = BigDecimal("105"),
            remainingShares = BigDecimal("105"),
            unitCost = BigDecimal("10.0000"),
            buyDate = LocalDate.of(2026, 1, 15),
        )
        val oddLotThird = InventoryLot(
            id = 3L,
            accountId = 1L,
            stockSymbol = "3008",
            buyTxId = 3L,
            originalShares = BigDecimal("100"),
            remainingShares = BigDecimal("100"),
            unitCost = BigDecimal("15.0000"),
            buyDate = LocalDate.of(2026, 2, 1),
        )

        val splits = listOf(
            // 2 併 1（反分割 1:2）
            StockSplit(
                id = 1L,
                stockSymbol = "2002",
                effectiveDate = LocalDate.of(2026, 4, 1),
                numerator = BigDecimal("1"),
                denominator = BigDecimal("2"),
            ),
            // 3 併 1（反分割 1:3）
            StockSplit(
                id = 2L,
                stockSymbol = "3008",
                effectiveDate = LocalDate.of(2026, 4, 1),
                numerator = BigDecimal("1"),
                denominator = BigDecimal("3"),
            ),
        )

        val adjEven = adjustSingle(evenLot, listOf(splits[0]), LocalDate.of(2026, 5, 1))
        val adjOddHalf = adjustSingle(oddLotHalf, listOf(splits[0]), LocalDate.of(2026, 5, 1))
        val adjOddThird = adjustSingle(oddLotThird, listOf(splits[1]), LocalDate.of(2026, 5, 1))

        assertEquals(0, adjEven.adjustedRemainingShares.compareTo(BigDecimal("500")))
        assertEquals(0, adjEven.costBasis.compareTo(BigDecimal("10000")))
        assertEquals(0, adjEven.adjustedUnitCost.compareTo(BigDecimal("20")))

        // 105 股 2 併 1 -> 52.5 股，台股畸零股捨去為 52 股，總成本仍為 1,050，均價 1050 / 52
        assertEquals(0, adjOddHalf.adjustedRemainingShares.compareTo(BigDecimal("52")))
        assertEquals(0, adjOddHalf.costBasis.compareTo(BigDecimal("1050")))
        assertEquals(0, adjOddHalf.adjustedUnitCost.compareTo(BigDecimal("20.19230769")))

        // 100 股 3 併 1 -> 33.333... 股，捨去為 33 股，總成本 1,500
        assertEquals(0, adjOddThird.adjustedRemainingShares.compareTo(BigDecimal("33")))
        assertEquals(0, adjOddThird.costBasis.compareTo(BigDecimal("1500")))
    }

    @Test
    fun reverseSplit_oneShareOddLot_becomesZeroAndIsFilteredFromHoldings() {
        val tinyLot = InventoryLot(
            id = 1L,
            accountId = 1L,
            stockSymbol = "2002",
            buyTxId = 1L,
            originalShares = BigDecimal("1"),
            remainingShares = BigDecimal("1"),
            unitCost = BigDecimal("20.0000"),
            buyDate = LocalDate.of(2026, 1, 10),
        )
        val reverseSplit = StockSplit(
            id = 1L,
            stockSymbol = "2002",
            effectiveDate = LocalDate.of(2026, 4, 1),
            numerator = BigDecimal("1"),
            denominator = BigDecimal("2"),
        )

        val adj = adjustSingle(tinyLot, listOf(reverseSplit), LocalDate.of(2026, 5, 1))
        assertEquals(0, adj.adjustedRemainingShares.compareTo(BigDecimal.ZERO))
        assertEquals(0, adj.adjustedUnitCost.compareTo(BigDecimal.ZERO))

        val summaries = useCase.adjustHoldings(
            lots = listOf(tinyLot),
            allSplits = listOf(reverseSplit),
            transactions = listOf(openingTransaction(tinyLot)),
            asOfDate = LocalDate.of(2026, 5, 1),
        )
        assertEquals(0, summaries.size)
    }

    @Test
    fun sequentialReverseThenForwardSplit_appliesChronologicalSettlementEvenWhenUnsorted() {
        val lot = InventoryLot(
            id = 1L,
            accountId = 1L,
            stockSymbol = "00632R",
            buyTxId = 1L,
            originalShares = BigDecimal("105"),
            remainingShares = BigDecimal("105"),
            unitCost = BigDecimal("20.0000"),
            buyDate = LocalDate.of(2026, 1, 10),
        )
        // 刻意反序傳入：先 3 月 1:2 反分割（105 -> 52 股），再 6 月 4:1 正向分割（52 -> 208 股）
        val splitsUnsorted = listOf(
            StockSplit(
                id = 2L,
                stockSymbol = "00632R",
                effectiveDate = LocalDate.of(2026, 6, 1),
                numerator = BigDecimal("4"),
                denominator = BigDecimal("1"),
            ),
            StockSplit(
                id = 1L,
                stockSymbol = "00632R",
                effectiveDate = LocalDate.of(2026, 3, 1),
                numerator = BigDecimal("1"),
                denominator = BigDecimal("2"),
            ),
        )

        val adj = adjustSingle(lot, splitsUnsorted, LocalDate.of(2026, 7, 1))
        assertEquals(0, adj.adjustedRemainingShares.compareTo(BigDecimal("208")))
        assertEquals(0, adj.costBasis.compareTo(BigDecimal("2100")))
    }

    @Test
    fun partialClosePrecisionDrift_snapsToExactPostSplitInteger() {
        // 模擬 260 股歷經 24:1 分割（6,240 股），先賣出 1,000 股後以 scale 8 儲存為 218.33333333
        val partiallyClosedPreSplitLot = InventoryLot(
            id = 1L,
            accountId = 1L,
            stockSymbol = "00685L",
            buyTxId = 1L,
            originalShares = BigDecimal("260"),
            remainingShares = BigDecimal("218.33333333"),
            unitCost = BigDecimal("240.0000"),
            buyDate = LocalDate.of(2026, 5, 26),
        )
        val split24x = StockSplit(
            id = 1L,
            stockSymbol = "00685L",
            effectiveDate = LocalDate.of(2026, 7, 15),
            numerator = BigDecimal("24"),
            denominator = BigDecimal("1"),
        )

        val opening = openingTransaction(partiallyClosedPreSplitLot)
        val sale = opening.copy(
            id = 2L,
            tradeType = TradeType.SELL_CASH,
            shares = BigDecimal("1000"),
            date = LocalDate.of(2026, 7, 20),
        )
        val adj = useCase.adjustLots(
            lots = listOf(partiallyClosedPreSplitLot),
            splitsForSymbol = listOf(split24x),
            transactions = listOf(opening, sale),
            asOfDate = LocalDate.of(2026, 8, 1),
        ).single()
        assertEquals(0, adj.adjustedRemainingShares.compareTo(BigDecimal("5240")))
    }

    @Test
    fun effectiveDateBoundary_matchesStrictBeforeBuyDateAndInclusiveAsOfDate() {
        val effectiveDate = LocalDate.of(2026, 6, 1)
        val split = StockSplit(
            id = 1L,
            stockSymbol = "0050",
            effectiveDate = effectiveDate,
            numerator = BigDecimal("4"),
            denominator = BigDecimal("1"),
        )
        val boughtBefore = InventoryLot(
            id = 1L,
            accountId = 1L,
            stockSymbol = "0050",
            buyTxId = 1L,
            originalShares = BigDecimal("1000"),
            remainingShares = BigDecimal("1000"),
            unitCost = BigDecimal("200"),
            buyDate = LocalDate.of(2026, 5, 31),
        )
        val boughtOnEffectiveDate = boughtBefore.copy(id = 2L, buyDate = effectiveDate)

        // 買進日 == 生效日：已為分割後股數，不再乘 4
        assertEquals(
            0,
            adjustSingle(boughtOnEffectiveDate, listOf(split), effectiveDate)
                .adjustedRemainingShares.compareTo(BigDecimal("1000")),
        )
        // 買進日 < 生效日，但基準日在生效日前一天：尚未分割
        assertEquals(
            0,
            adjustSingle(boughtBefore, listOf(split), LocalDate.of(2026, 5, 31))
                .adjustedRemainingShares.compareTo(BigDecimal("1000")),
        )
        // 買進日 < 生效日，基準日 == 生效日：已生效，乘 4
        assertEquals(
            0,
            adjustSingle(boughtBefore, listOf(split), effectiveDate)
                .adjustedRemainingShares.compareTo(BigDecimal("4000")),
        )
    }
}
