package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.ui.home.HomeViewModel
import java.math.BigDecimal
import java.time.LocalDate

class HomeTodayPnlTest {

    @Test
    fun calculateAccountTodayPnl_negatesShortPositionPnl() {
        val asOfDate = LocalDate.of(2026, 5, 10)
        val longTx = Transaction(
            id = 1L,
            accountId = 1L,
            stockSymbol = "2330",
            stockName = "台積電",
            tradeType = TradeType.BUY_CASH,
            shares = BigDecimal("1000"),
            price = BigDecimal("900"),
            fee = BigDecimal("359"),
            tax = BigDecimal.ZERO,
            netAmount = BigDecimal("900359"),
            date = LocalDate.of(2026, 5, 2),
        )
        val shortTx = Transaction(
            id = 2L,
            accountId = 1L,
            stockSymbol = "2454",
            stockName = "聯發科",
            tradeType = TradeType.SELL_SHORT,
            shares = BigDecimal("1000"),
            price = BigDecimal("1200"),
            fee = BigDecimal("479"),
            tax = BigDecimal("3600"),
            netAmount = BigDecimal("1195921"),
            date = LocalDate.of(2026, 5, 3),
        )
        val lots = listOf(
            InventoryLot(
                id = 10L,
                accountId = 1L,
                stockSymbol = "2330",
                buyTxId = 1L,
                originalShares = BigDecimal("1000"),
                remainingShares = BigDecimal("1000"),
                unitCost = BigDecimal("900.359"),
                buyDate = LocalDate.of(2026, 5, 2),
            ),
            InventoryLot(
                id = 11L,
                accountId = 1L,
                stockSymbol = "2454",
                buyTxId = 2L,
                originalShares = BigDecimal("1000"),
                remainingShares = BigDecimal("1000"),
                unitCost = BigDecimal("1195.921"),
                buyDate = LocalDate.of(2026, 5, 3),
            ),
        )
        val quotes = mapOf(
            // 多單漲 10 元 -> +10,000
            "2330" to StockQuote("2330", "台積電", "TSE", BigDecimal("910"), BigDecimal("900"), BigDecimal("10"), BigDecimal.ZERO),
            // 空單漲 15 元 -> -15,000
            "2454" to StockQuote("2454", "聯發科", "TSE", BigDecimal("1215"), BigDecimal("1200"), BigDecimal("15"), BigDecimal.ZERO),
        )

        val todayPnl = HomeViewModel.calculateAccountTodayPnl(
            accountLots = lots,
            openLotTxsById = mapOf(1L to longTx, 2L to shortTx),
            allSplits = emptyList(),
            quoteMap = quotes,
            asOfDate = asOfDate,
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
        )

        // +10,000 + (-15,000) = -5,000
        assertEquals(0, todayPnl.compareTo(BigDecimal("-5000")))
    }
}
