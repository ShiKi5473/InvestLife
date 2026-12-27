package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.ui.account.detail.SellableHoldingOption
import java.math.BigDecimal
import java.time.LocalDate

class SellableHoldingOptionTest {

    /** 只有報價時，賣出畫面的可賣股數要和存檔時以成交價判斷的結果相同 */
    @Test
    fun sellSheetUnits_matchUnitsUsedWhenSaving() = runTest {
        val start = LocalDate.of(2025, 1, 6)
        val store = InMemoryLedgerStore()
        val accounts = FakeAccountRepository(store)
        val splits = FakeStockSplitRepository(store)
        val applySplit = ApplyStockSplitUseCase()
        val execute = ExecuteTradeUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            accountRepository = accounts,
            transactionRepository = FakeTransactionRepository(store),
            inventoryLotRepository = FakeInventoryLotRepository(store),
            tradeLotMatchRepository = FakeTradeLotMatchRepository(store),
            stockSplitRepository = splits,
            userPreferencesRepository = FakeUserPreferencesRepository(),
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = applySplit,
            pledgeRepository = FakePledgeRepository(store),
        )
        val accountId = accounts.upsertAccount(
            Account(name = "測試", initialCapital = BigDecimal("10000000"), initialDate = start),
        )
        suspend fun trade(type: TradeType, day: Long, price: String) = execute(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = type,
                shares = BigDecimal("1000"),
                price = BigDecimal(price),
                date = start.plusDays(day),
            ),
        )
        trade(TradeType.BUY_CASH, day = 0, price = "47")
        splits.upsert(
            StockSplit(
                stockSymbol = "2330",
                effectiveDate = start.plusDays(30),
                numerator = BigDecimal("4"),
                denominator = BigDecimal.ONE,
            ),
        )
        val saleDate = start.plusDays(40)
        val option = SellableHoldingOption(
            stockSymbol = "2330",
            stockName = "台積電",
            totalAvailableShares = BigDecimal("4000"),
            latestPrice = BigDecimal("49"),
            latestTradeDate = start,
            lots = emptyList(),
            transactions = store.transactions.values.toList(),
            splits = store.splits.values.toList(),
            latestQuoteDate = start.plusDays(39),
            latestQuotePrice = BigDecimal("49"),
        )
        fun sellable(price: BigDecimal?) = applySplit.adjustLots(
            lots = store.lots.values.toList(),
            splitsForSymbol = option.splits,
            transactions = option.transactions,
            asOfDate = saleDate,
            unitDates = option.unitDatesForTrade(saleDate, price),
        ).sumOf { it.adjustedRemainingShares }.stripTrailingZeros().toPlainString()
        assertEquals("1000", sellable(BigDecimal("49")))
        assertEquals("4000", sellable(null))

        trade(TradeType.SELL_CASH, day = 40, price = "49")
        assertEquals(0, store.lots.values.single().remainingShares.signum())
    }
}
