package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.CashFlowInputMode
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.InsufficientInventoryException
import tw.com.investlife.domain.usecase.RecordCashFlowUseCase
import tw.com.investlife.domain.usecase.RecordStockDividendUseCase
import java.math.BigDecimal
import java.time.LocalDate

class Phase3DomainLogicTest {

    @Test
    fun recordCashFlow_withdrawProfitFirst_splitsProfitAndCapitalOnOverflow() = runTest {
        val store = InMemoryLedgerStore()
        val cashFlowRepo = FakeCashFlowRepository(store)
        val useCase = RecordCashFlowUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            cashFlowRepository = cashFlowRepo,
        )

        val preview = useCase.previewImpact(
            mode = CashFlowInputMode.WITHDRAW_PROFIT_FIRST,
            amount = BigDecimal("80000"),
            currentInvestedCapital = BigDecimal("500000"),
            currentWithdrawableProfit = BigDecimal("30000"),
            currentCashBalance = BigDecimal("100000"),
        )
        assertEquals(BigDecimal("30000"), preview.profitDeducted)
        assertEquals(BigDecimal("50000"), preview.capitalDeducted)
        assertEquals(BigDecimal("450000"), preview.newInvestedCapital)
        assertEquals(BigDecimal("0"), preview.newWithdrawableProfit)
        assertEquals(BigDecimal("20000"), preview.newCashBalance)

        val entries = useCase(
            accountId = 1L,
            mode = CashFlowInputMode.WITHDRAW_PROFIT_FIRST,
            amount = BigDecimal("80000"),
            date = LocalDate.of(2026, 6, 1),
            note = "提領測試",
            currentWithdrawableProfit = BigDecimal("30000"),
        )
        assertEquals(2, entries.size)
        assertEquals(CashFlowType.WITHDRAW_PROFIT, entries[0].type)
        assertEquals(BigDecimal("30000"), entries[0].amount)
        assertEquals(entries[0].id, entries[0].groupId)
        assertEquals(CashFlowType.WITHDRAW_CAPITAL, entries[1].type)
        assertEquals(BigDecimal("50000"), entries[1].amount)
        assertEquals(entries[0].groupId, entries[1].groupId)

        // 插入另一筆無關資金異動，驗證群組刪除只刪除同組兩筆（H5）
        val unrelatedId = cashFlowRepo.insert(
            tw.com.investlife.domain.model.CashFlow(
                accountId = 1L,
                type = CashFlowType.ADD_CAPITAL,
                amount = BigDecimal("10000"),
                date = LocalDate.of(2026, 6, 2),
                note = "加碼",
            ),
        )
        cashFlowRepo.deleteGroupOf(entries[1].id)
        assertEquals(setOf(unrelatedId), store.cashFlows.keys)
    }

    @Test
    fun calculateDividendNhi_autoTriggersAtTwentyThousandAndAllowsOverride() {
        val useCase = CalculateDividendNhiUseCase()

        // 19,999 -> 免扣二代健保
        val below = useCase(
            heldShares = BigDecimal("1000"),
            cashPerShare = BigDecimal("19.999"),
            stockPerShare = BigDecimal.ZERO,
            remittanceFee = BigDecimal("10"),
        )
        assertFalse(below.isNhiTriggered)
        assertEquals(BigDecimal.ZERO, below.suggestedNhiFee)
        assertEquals(BigDecimal("19989"), below.netCash)

        // 20,000 -> 自動扣 2.11% = 422 元
        val triggered = useCase(
            heldShares = BigDecimal("2000"),
            cashPerShare = BigDecimal("10"),
            stockPerShare = BigDecimal("1"),
            remittanceFee = BigDecimal("10"),
        )
        // grossCash = 20,000; stockParValue = 2,000; totalBasis = 22,000 -> 22,000 * 0.0211 = 464.2 -> 464
        assertTrue(triggered.isNhiTriggered)
        assertEquals(BigDecimal("464"), triggered.suggestedNhiFee)
        assertEquals(BigDecimal("200.00"), triggered.stockSharesReceived)
        assertEquals(BigDecimal("19526"), triggered.netCash)

        // 手動覆寫二代健保
        val overridden = useCase(
            heldShares = BigDecimal("2000"),
            cashPerShare = BigDecimal("10"),
            stockPerShare = BigDecimal("1"),
            remittanceFee = BigDecimal("10"),
            overrideNhiFee = BigDecimal("500"),
        )
        assertEquals(BigDecimal("19490"), overridden.netCash)
    }

    @Test
    fun executeTrade_generatesReconciledTradeLotMatchesAcrossMultipleLots() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val prefsRepo = FakeUserPreferencesRepository()

        val accountId = accountRepo.upsertAccount(
            Account(
                name = "測試帳戶",
                initialCapital = BigDecimal("1000000"),
                initialDate = LocalDate.of(2026, 1, 1),
            ),
        )

        val executeTrade = ExecuteTradeUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
        )

        executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 5),
            ),
        )
        executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("110"),
                date = LocalDate.of(2026, 1, 15),
            ),
        )
        val sellResult = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("1500"),
                price = BigDecimal("120"),
                date = LocalDate.of(2026, 2, 1),
            ),
        )

        assertEquals(2, sellResult.lotMatches.size)
        val sumMatchPnl = sellResult.lotMatches.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.realizedPnl) }
        val sumMatchCost = sellResult.lotMatches.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.allocatedCostBasis) }
        val sumMatchNet = sellResult.lotMatches.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.allocatedNetProceeds) }

        assertEquals(sellResult.transaction.realizedPnl, sumMatchPnl)
        assertEquals(sellResult.transaction.matchedCostBasis, sumMatchCost)
        assertEquals(sellResult.transaction.netAmount, sumMatchNet)
    }

    @Test
    fun executeTrade_dayTradeTaxDependsOnMatchedLotDatesAndTypes() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val prefsRepo = FakeUserPreferencesRepository()

        val accountId = accountRepo.upsertAccount(
            Account(
                name = "當沖稅率測試戶",
                initialCapital = BigDecimal("1000000"),
                initialDate = LocalDate.of(2026, 1, 1),
            ),
        )

        val executeTrade = ExecuteTradeUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
        )

        // 前一日現股買進 500 股 @ 100
        executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("500"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 2, 1),
            ),
        )
        // 同日現股買進 500 股 @ 100
        executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("500"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 2, 2),
            ),
        )
        // 同日 2026-02-02 賣出 1,000 股 @ 100（500 同日當沖 0.15% + 500 跨日 0.3%）=> 75 + 150 = 225
        val mixedSell = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 2, 2),
            ),
        )
        assertEquals(BigDecimal("225"), mixedSell.transaction.tax)
    }

    @Test
    fun recordStockDividend_writesZeroCostLotAndBlocksEditAfterPartialSell() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val dividendRepo = FakeDividendRepository(store)
        val prefsRepo = FakeUserPreferencesRepository()

        val accountId = accountRepo.upsertAccount(
            Account(
                name = "配股測試戶",
                initialCapital = BigDecimal("500000"),
                initialDate = LocalDate.of(2026, 1, 1),
            ),
        )

        val recordStockDividend = RecordStockDividendUseCase(
            dividendRepository = dividendRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            calculateDividendNhiUseCase = CalculateDividendNhiUseCase(),
            transactionRunner = FakeDatabaseTransactionRunner(store),
        )
        val executeTrade = ExecuteTradeUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
        )

        // 每股配股 1 元（100 股 / 千股），持股 1,000 股 => 入庫 100 股、單位成本 0
        val divId = recordStockDividend.save(
            Dividend(
                accountId = accountId,
                stockSymbol = "2884",
                stockName = "玉山金",
                exDate = LocalDate.of(2026, 7, 1),
                payDate = LocalDate.of(2026, 8, 1),
                cashPerShare = BigDecimal.ZERO,
                stockPerShare = BigDecimal("1"),
                heldShares = BigDecimal("1000"),
                nhiFee = BigDecimal.ZERO,
                remittanceFee = BigDecimal.ZERO,
                netCash = BigDecimal.ZERO,
            ),
        )
        val savedDiv = dividendRepo.getById(divId)!!
        val stockLot = lotRepo.getLotByBuyTxId(savedDiv.stockDividendTxId!!)!!
        assertEquals(BigDecimal("100"), stockLot.originalShares)
        assertEquals(BigDecimal.ZERO, stockLot.unitCost)

        // 賣出 100 股 @ 30：配股成本為 0，已實現損益應等於賣出淨收入
        val sell = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2884",
                stockName = "玉山金",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("100"),
                price = BigDecimal("30"),
                date = LocalDate.of(2026, 9, 1),
            ),
        )
        assertEquals(sell.transaction.netAmount, sell.transaction.realizedPnl)

        // 配股已賣出後，禁止修改或刪除股票股利
        val error = runCatching {
            recordStockDividend.save(savedDiv.copy(stockPerShare = BigDecimal("2")))
        }.exceptionOrNull()
        assertTrue(error is IllegalStateException && error.message!!.contains("配股已部分賣出"))
    }

    @Test
    fun executeTrade_blocksSellingPledgedInventoryShares() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val pledgeRepo = FakePledgeRepository(store)
        val accountId = accountRepo.upsertAccount(
            Account(
                name = "質押限制測試戶",
                initialCapital = BigDecimal("1000000"),
                initialDate = LocalDate.of(2026, 1, 1),
            ),
        )
        val executeTrade = ExecuteTradeUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            accountRepository = accountRepo,
            transactionRepository = FakeTransactionRepository(store),
            inventoryLotRepository = FakeInventoryLotRepository(store),
            tradeLotMatchRepository = FakeTradeLotMatchRepository(store),
            stockSplitRepository = FakeStockSplitRepository(store),
            userPreferencesRepository = FakeUserPreferencesRepository(),
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
            pledgeRepository = pledgeRepo,
        )

        executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("500"),
                date = LocalDate.of(2026, 1, 5),
            ),
        )

        val loanId = pledgeRepo.upsertLoan(
            PledgeLoan(
                accountId = accountId,
                lender = "元大證金",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                annualRate = BigDecimal("0.02"),
                startDate = LocalDate.of(2026, 1, 6),
                status = PledgeLoanStatus.ACTIVE,
            ),
        )
        pledgeRepo.upsertCollateral(
            PledgeCollateral(
                loanId = loanId,
                stockSymbol = "2330",
                stockName = "台積電",
                shares = BigDecimal("600"),
                source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                sourceAccountId = accountId,
                pledgedDate = LocalDate.of(2026, 1, 6),
            ),
        )

        // 1,000 股中已設質 600 股 -> 嘗試賣出 500 股須被擋下並提示「已質押」
        val blocked = runCatching {
            executeTrade(
                ExecuteTradeRequest(
                    accountId = accountId,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.SELL_CASH,
                    shares = BigDecimal("500"),
                    price = BigDecimal("550"),
                    date = LocalDate.of(2026, 1, 10),
                ),
            )
        }.exceptionOrNull()
        assertTrue(blocked is InsufficientInventoryException)
        assertTrue(blocked?.message?.contains("已質押") == true)

        // 賣出未質押之 400 股應成功
        val allowed = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("400"),
                price = BigDecimal("550"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        assertEquals(BigDecimal("400"), allowed.transaction.shares)
    }

    @Test
    fun recordCashFlow_replenishPreview_usesUnclampedProfitAfterLosses() {
        val store = InMemoryLedgerStore()
        val useCase = RecordCashFlowUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            cashFlowRepository = FakeCashFlowRepository(store),
        )

        // 已實現虧損 -50,000，可提領盈餘顯示 0；回補 10,000 後未夾限仍為 -40,000，預覽應維持 0
        val stillNegative = useCase.previewImpact(
            mode = CashFlowInputMode.REPLENISH,
            amount = BigDecimal("10000"),
            currentInvestedCapital = BigDecimal("500000"),
            currentWithdrawableProfit = BigDecimal.ZERO,
            currentCashBalance = BigDecimal("450000"),
            unclampedWithdrawableProfit = BigDecimal("-50000"),
        )
        assertEquals(BigDecimal.ZERO, stillNegative.newWithdrawableProfit)
        assertEquals(BigDecimal("460000"), stillNegative.newCashBalance)

        // 回補 60,000 後才超出虧損 10,000，預覽應為 10,000
        val turnsPositive = useCase.previewImpact(
            mode = CashFlowInputMode.REPLENISH,
            amount = BigDecimal("60000"),
            currentInvestedCapital = BigDecimal("500000"),
            currentWithdrawableProfit = BigDecimal.ZERO,
            currentCashBalance = BigDecimal("450000"),
            unclampedWithdrawableProfit = BigDecimal("-50000"),
        )
        assertEquals(BigDecimal("10000"), turnsPositive.newWithdrawableProfit)
    }
}
