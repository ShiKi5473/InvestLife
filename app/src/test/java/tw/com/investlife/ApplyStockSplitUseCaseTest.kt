package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import java.math.BigDecimal
import java.time.LocalDate

class ApplyStockSplitUseCaseTest {

    private val useCase = ApplyStockSplitUseCase()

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

        val adjEven = useCase.adjustLot(evenLot, listOf(splits[0]), LocalDate.of(2026, 5, 1))
        val adjOddHalf = useCase.adjustLot(oddLotHalf, listOf(splits[0]), LocalDate.of(2026, 5, 1))
        val adjOddThird = useCase.adjustLot(oddLotThird, listOf(splits[1]), LocalDate.of(2026, 5, 1))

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

        val adj = useCase.adjustLot(tinyLot, listOf(reverseSplit), LocalDate.of(2026, 5, 1))
        assertEquals(0, adj.adjustedRemainingShares.compareTo(BigDecimal.ZERO))
        assertEquals(0, adj.adjustedUnitCost.compareTo(BigDecimal.ZERO))

        val summaries = useCase.adjustHoldings(
            lots = listOf(tinyLot),
            allSplits = listOf(reverseSplit),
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

        val adj = useCase.adjustLot(lot, splitsUnsorted, LocalDate.of(2026, 7, 1))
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

        val adj = useCase.adjustLot(partiallyClosedPreSplitLot, listOf(split24x), LocalDate.of(2026, 8, 1))
        assertEquals(0, adj.adjustedOriginalShares.compareTo(BigDecimal("6240")))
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
            useCase.adjustLot(boughtOnEffectiveDate, listOf(split), effectiveDate)
                .adjustedRemainingShares.compareTo(BigDecimal("1000")),
        )
        // 買進日 < 生效日，但基準日在生效日前一天：尚未分割
        assertEquals(
            0,
            useCase.adjustLot(boughtBefore, listOf(split), LocalDate.of(2026, 5, 31))
                .adjustedRemainingShares.compareTo(BigDecimal("1000")),
        )
        // 買進日 < 生效日，基準日 == 生效日：已生效，乘 4
        assertEquals(
            0,
            useCase.adjustLot(boughtBefore, listOf(split), effectiveDate)
                .adjustedRemainingShares.compareTo(BigDecimal("4000")),
        )
    }
}
