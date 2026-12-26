package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import java.math.BigDecimal
import java.time.LocalDate

class AllocateDividendUseCaseTest {

    private val useCase = AllocateDividendUseCase(ApplyStockSplitUseCase())

    @Test
    fun allocateDividend_splitsHeldAndSoldPortionsWithoutDoubleCounting() {
        // 買進 2,000 股並參與 10,000 元除息，事後賣出 1,000 股（剩 1,000 股未賣）
        val dividend = Dividend(
            id = 1L,
            accountId = 1L,
            stockSymbol = "2330",
            stockName = "台積電",
            exDate = LocalDate.of(2025, 6, 15),
            payDate = LocalDate.of(2025, 7, 10),
            cashPerShare = BigDecimal("5"),
            stockPerShare = BigDecimal.ZERO,
            heldShares = BigDecimal("2000"),
            nhiFee = BigDecimal.ZERO,
            remittanceFee = BigDecimal.ZERO,
            netCash = BigDecimal("10000"),
        )
        val remainingLot = InventoryLot(
            id = 1L,
            accountId = 1L,
            stockSymbol = "2330",
            buyTxId = 1L,
            originalShares = BigDecimal("2000"),
            remainingShares = BigDecimal("1000"),
            unitCost = BigDecimal("500"),
            buyDate = LocalDate.of(2025, 1, 10),
        )

        val result = useCase(
            dividends = listOf(dividend),
            longOpenLots = listOf(remainingLot),
            allSplits = emptyList(),
            transactions = listOf(openingTransaction(remainingLot)),
        )

        assertEquals(BigDecimal("5000"), result.inventoryPortionBySymbol["2330"])
        assertEquals(BigDecimal("5000"), result.soldPortionBySymbol["2330"])
        assertEquals(BigDecimal("5000"), result.inventoryPortionByDividendId[1L])
        assertEquals(BigDecimal("5000"), result.soldPortionByDividendId[1L])
    }

    @Test
    fun allocateDividend_adjustsSharesAtExDateAcrossStockSplit() {
        // 2025/01 買進 1,000 股 -> 2025/05 1拆2 -> 2025/06 除息持有 2,000 股領 20,000 元
        // 事後賣出 1,000 股（剩 500 原始股，換算至除息日為 1,000 股）-> 各分攤 10,000 元
        val dividend = Dividend(
            id = 2L,
            accountId = 1L,
            stockSymbol = "0050",
            stockName = "元大台灣50",
            exDate = LocalDate.of(2025, 6, 15),
            payDate = LocalDate.of(2025, 7, 15),
            cashPerShare = BigDecimal("10"),
            stockPerShare = BigDecimal.ZERO,
            heldShares = BigDecimal("2000"),
            nhiFee = BigDecimal.ZERO,
            remittanceFee = BigDecimal.ZERO,
            netCash = BigDecimal("20000"),
        )
        val lot = InventoryLot(
            id = 2L,
            accountId = 1L,
            stockSymbol = "0050",
            buyTxId = 2L,
            originalShares = BigDecimal("1000"),
            remainingShares = BigDecimal("500"),
            unitCost = BigDecimal("100"),
            buyDate = LocalDate.of(2025, 1, 10),
        )
        val splitBeforeEx = StockSplit(
            id = 1L,
            stockSymbol = "0050",
            effectiveDate = LocalDate.of(2025, 5, 1),
            numerator = BigDecimal("2"),
            denominator = BigDecimal("1"),
        )

        val opening = openingTransaction(lot)
        val laterSale = opening.copy(
            id = 3L,
            tradeType = TradeType.SELL_CASH,
            shares = BigDecimal("1000"),
            date = LocalDate.of(2025, 8, 1),
        )

        val result = useCase(
            dividends = listOf(dividend),
            longOpenLots = listOf(lot),
            allSplits = listOf(splitBeforeEx),
            transactions = listOf(opening, laterSale),
        )

        assertEquals(BigDecimal("10000"), result.inventoryPortionBySymbol["0050"])
        assertEquals(BigDecimal("10000"), result.soldPortionBySymbol["0050"])
    }

    @Test
    fun allocateDividend_groupsByAccountAndSymbolSeparately() {
        // 帳戶 1 已賣光 2330；帳戶 2 仍持有 1,000 股 2330
        val divAccount1 = Dividend(
            id = 10L,
            accountId = 1L,
            stockSymbol = "2330",
            stockName = "台積電",
            exDate = LocalDate.of(2025, 6, 15),
            payDate = LocalDate.of(2025, 7, 10),
            cashPerShare = BigDecimal("5"),
            stockPerShare = BigDecimal.ZERO,
            heldShares = BigDecimal("1000"),
            nhiFee = BigDecimal.ZERO,
            remittanceFee = BigDecimal.ZERO,
            netCash = BigDecimal("5000"),
        )
        val divAccount2 = divAccount1.copy(id = 20L, accountId = 2L)
        val lotAccount2 = InventoryLot(
            id = 2L,
            accountId = 2L,
            stockSymbol = "2330",
            buyTxId = 2L,
            originalShares = BigDecimal("1000"),
            remainingShares = BigDecimal("1000"),
            unitCost = BigDecimal("500"),
            buyDate = LocalDate.of(2025, 1, 10),
        )

        val result = useCase(
            dividends = listOf(divAccount1, divAccount2),
            longOpenLots = listOf(lotAccount2),
            allSplits = emptyList(),
            transactions = listOf(openingTransaction(lotAccount2)),
        )

        assertEquals(BigDecimal.ZERO, result.inventoryPortionByDividendId[10L])
        assertEquals(BigDecimal("5000"), result.soldPortionByDividendId[10L])
        assertEquals(BigDecimal("5000"), result.inventoryPortionByDividendId[20L])
        assertEquals(BigDecimal.ZERO, result.soldPortionByDividendId[20L])
    }
}
