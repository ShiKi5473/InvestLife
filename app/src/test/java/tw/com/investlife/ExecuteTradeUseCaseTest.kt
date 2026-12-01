package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.InsufficientInventoryException
import tw.com.investlife.domain.usecase.LotAllocation
import java.math.BigDecimal
import java.time.LocalDate

class ExecuteTradeUseCaseTest {

    private lateinit var store: InMemoryLedgerStore
    private lateinit var accountRepo: FakeAccountRepository
    private lateinit var txRepo: FakeTransactionRepository
    private lateinit var lotRepo: FakeInventoryLotRepository
    private lateinit var splitRepo: FakeStockSplitRepository
    private lateinit var prefsRepo: FakeUserPreferencesRepository
    private lateinit var executeTrade: ExecuteTradeUseCase

    private var accountId: Long = 0L

    @Before
    fun setup() = runTest {
        store = InMemoryLedgerStore()
        accountRepo = FakeAccountRepository(store)
        txRepo = FakeTransactionRepository(store)
        lotRepo = FakeInventoryLotRepository(store)
        splitRepo = FakeStockSplitRepository(store)
        prefsRepo = FakeUserPreferencesRepository()

        executeTrade = ExecuteTradeUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = FakeTradeLotMatchRepository(store),
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
        )

        accountId = accountRepo.upsertAccount(
            Account(
                name = "元大主力戶",
                initialCapital = BigDecimal("2000000"),
                initialDate = LocalDate.of(2026, 1, 1),
                feeDiscount = BigDecimal("0.28"),
            ),
        )
    }

    @Test
    fun fifoSell_consumesOldestLotFirstAcrossMultipleLotsAndComputesRealizedPnl() = runTest {
        // Lot 1: 2026-01-10 買 1000 股 @ 100 -> fee=39, net=100,039
        val buy1 = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        // Lot 2: 2026-02-10 買 1000 股 @ 120 -> fee=47, net=120,047
        val buy2 = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("120"),
                date = LocalDate.of(2026, 2, 10),
            ),
        )

        // 2026-03-01 FIFO 賣出 1500 股 @ 130
        // gross = 195,000; fee = floor(195000*0.001425*0.28)=77; tax = floor(195000*0.003)=585
        // netAmount = 195,000 - 77 - 585 = 194,338
        // 沖銷成本 = 1000 * 100.039 + 500 * 120.047 = 100,039 + 60,023.5 = 160,062.5 -> HALF_UP 160,063
        // 實現損益 = 194,338 - 160,063 = 34,275
        val sell = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("1500"),
                price = BigDecimal("130"),
                date = LocalDate.of(2026, 3, 1),
            ),
        )

        assertEquals(BigDecimal("194338"), sell.transaction.netAmount)
        assertEquals(BigDecimal("160063"), sell.transaction.matchedCostBasis)
        assertEquals(BigDecimal("34275"), sell.transaction.realizedPnl)

        val lot1 = store.lots.getValue(buy1.createdLot!!.id)
        val lot2 = store.lots.getValue(buy2.createdLot!!.id)
        assertEquals(0, lot1.remainingShares.compareTo(BigDecimal.ZERO))
        assertEquals(0, lot2.remainingShares.compareTo(BigDecimal("500")))
    }

    @Test
    fun manualLotSelection_closesSpecifiedNewerLotInsteadOfFifo() = runTest {
        prefsRepo.setManualLotSelectionEnabled(true)

        val buy1 = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        val buy2 = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("120"),
                date = LocalDate.of(2026, 2, 10),
            ),
        )

        // 指定沖銷 Lot 2（120 元那筆）
        val sell = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("130"),
                date = LocalDate.of(2026, 3, 1),
                selectedLotAllocations = listOf(
                    LotAllocation(lotId = buy2.createdLot!!.id, sharesToClose = BigDecimal("1000")),
                ),
            ),
        )

        // net = 130000 - 51 - 390 = 129,559; matchedCost = 120,047 -> realizedPnl = 9,512
        assertEquals(BigDecimal("120047"), sell.transaction.matchedCostBasis)
        assertEquals(BigDecimal("9512"), sell.transaction.realizedPnl)

        val lot1 = store.lots.getValue(buy1.createdLot!!.id)
        val lot2 = store.lots.getValue(buy2.createdLot!!.id)
        assertEquals(0, lot1.remainingShares.compareTo(BigDecimal("1000")))
        assertEquals(0, lot2.remainingShares.compareTo(BigDecimal.ZERO))
    }

    @Test
    fun shortSellAndCover_andDayTradeSellFirst_computeCorrectRealizedPnl() = runTest {
        // 先賣空當沖 1000 股 @ 150 -> fee=59, tax=225 -> net=149,716
        val dtSell = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2454",
                stockName = "聯發科",
                tradeType = TradeType.DAY_TRADE_SELL_FIRST,
                shares = BigDecimal("1000"),
                price = BigDecimal("150"),
                date = LocalDate.of(2026, 4, 1),
            ),
        )
        assertNotNull(dtSell.createdLot)
        assertNull(dtSell.transaction.realizedPnl)

        // 同日買進回補 1000 股 @ 140 -> fee=55 -> net=140,055
        // 空單損益 = 149,716 - 140,055 = +9,661
        val dtCover = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2454",
                stockName = "聯發科",
                tradeType = TradeType.DAY_TRADE_BUY_FIRST,
                shares = BigDecimal("1000"),
                price = BigDecimal("140"),
                date = LocalDate.of(2026, 4, 1),
            ),
        )
        assertEquals(BigDecimal("149716"), dtCover.transaction.matchedCostBasis)
        assertEquals(BigDecimal("9661"), dtCover.transaction.realizedPnl)
        assertEquals(0, store.lots.getValue(dtSell.createdLot!!.id).remainingShares.compareTo(BigDecimal.ZERO))
    }

    @Test
    fun sellAfterStockSplit_scalesPreSplitLotCorrectly() = runTest {
        // 2026-01-10 買 1000 股 @ 400 -> fee = floor(400000*0.001425*0.28)=159 -> net = 400,159
        val buy = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "0050",
                stockName = "元大台灣50",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("400"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        // 2026-06-01 1 拆 4
        splitRepo.upsert(
            StockSplit(
                stockSymbol = "0050",
                effectiveDate = LocalDate.of(2026, 6, 1),
                numerator = BigDecimal("4"),
                denominator = BigDecimal("1"),
            ),
        )

        // 分割後賣出 2000 股（相當於分割前 500 股）@ 110
        // gross = 220,000; fee = 87; tax = 220 (ETF 0.1%) -> net = 219,693
        // 沖銷成本 = 200,079.5 -> 200,080; 實現損益 = 219,693 - 200,080 = 19,613
        val sell = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "0050",
                stockName = "元大台灣50",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("2000"),
                price = BigDecimal("110"),
                date = LocalDate.of(2026, 7, 1),
            ),
        )
        assertEquals(BigDecimal("200080"), sell.transaction.matchedCostBasis)
        assertEquals(BigDecimal("19613"), sell.transaction.realizedPnl)
        assertEquals(0, store.lots.getValue(buy.createdLot!!.id).remainingShares.compareTo(BigDecimal("500")))
    }

    @Test
    fun sellExceedingInventory_throwsAndRollsBackTransaction() = runTest {
        executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("500"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        val txCountBefore = store.transactions.size

        try {
            executeTrade(
                ExecuteTradeRequest(
                    accountId = accountId,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.SELL_CASH,
                    shares = BigDecimal("1000"),
                    price = BigDecimal("110"),
                    date = LocalDate.of(2026, 2, 1),
                ),
            )
            fail("預期應拋出 InsufficientInventoryException")
        } catch (expected: InsufficientInventoryException) {
            assertEquals(txCountBefore, store.transactions.size)
        }
    }

    @Test
    fun partialThenFullCloseAfter24xSplit_succeedsViaBothFifoAndManualLotSelection() = runTest {
        splitRepo.upsert(
            StockSplit(
                stockSymbol = "00685L",
                effectiveDate = LocalDate.of(2026, 7, 15),
                numerator = BigDecimal("24"),
                denominator = BigDecimal("1"),
            ),
        )

        // 1) FIFO：買 260 股 @ 1000 -> 分割後 6,240 股 -> 先賣 1,000，再賣剩餘 5,240
        val buyFifo = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "00685L",
                stockName = "群益臺灣加權正2",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("260"),
                price = BigDecimal("1000"),
                date = LocalDate.of(2026, 5, 26),
            ),
        )
        val fifoLotId = buyFifo.createdLot!!.id

        val sellPart = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "00685L",
                stockName = "群益臺灣加權正2",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("45"),
                date = LocalDate.of(2026, 8, 1),
            ),
        )
        val sellRestFifo = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "00685L",
                stockName = "群益臺灣加權正2",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("5240"),
                price = BigDecimal("50"),
                date = LocalDate.of(2026, 9, 1),
            ),
        )

        assertEquals(0, store.lots.getValue(fifoLotId).remainingShares.compareTo(BigDecimal.ZERO))
        assertEquals(0, sellRestFifo.lotMatches.first().matchedShares.compareTo(BigDecimal("5240")))
        assertEquals(
            0,
            sellPart.transaction.matchedCostBasis!!
                .add(sellRestFifo.transaction.matchedCostBasis!!)
                .compareTo(buyFifo.transaction.netAmount),
        )

        // 2) 手動指定批次：再買 260 股（不同日期/假設分割後另建一筆預分割批），先部分 FIFO 賣出 1000，再手動勾選剩餘 5,240 股全數平倉
        prefsRepo.setManualLotSelectionEnabled(true)
        val buyManual = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "00685L",
                stockName = "群益臺灣加權正2",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("260"),
                price = BigDecimal("1000"),
                date = LocalDate.of(2026, 6, 1),
            ),
        )
        val manualLotId = buyManual.createdLot!!.id

        executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "00685L",
                stockName = "群益臺灣加權正2",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("45"),
                date = LocalDate.of(2026, 8, 5),
                selectedLotAllocations = listOf(LotAllocation(manualLotId, BigDecimal("1000"))),
            ),
        )
        val sellRestManual = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "00685L",
                stockName = "群益臺灣加權正2",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("5240"),
                price = BigDecimal("50"),
                date = LocalDate.of(2026, 9, 5),
                selectedLotAllocations = listOf(LotAllocation(manualLotId, BigDecimal("5240"))),
            ),
        )

        assertEquals(0, store.lots.getValue(manualLotId).remainingShares.compareTo(BigDecimal.ZERO))
        assertEquals(0, sellRestManual.lotMatches.first().matchedShares.compareTo(BigDecimal("5240")))
    }

    @Test
    fun reverseSplitOddLot_partialThenFullSellClosesCleanlyWithZeroPhantomRemainder() = runTest {
        val buy = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2002",
                stockName = "中鋼",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("105"),
                price = BigDecimal("200"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        val lotId = buy.createdLot!!.id

        // 2 併 1 反分割：105 股 -> 52 整數股（畸零 0.5 捨去）
        splitRepo.upsert(
            StockSplit(
                stockSymbol = "2002",
                effectiveDate = LocalDate.of(2026, 3, 1),
                numerator = BigDecimal("1"),
                denominator = BigDecimal("2"),
            ),
        )

        val sell1 = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2002",
                stockName = "中鋼",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("26"),
                price = BigDecimal("410"),
                date = LocalDate.of(2026, 4, 1),
            ),
        )
        val sell2 = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2002",
                stockName = "中鋼",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("26"),
                price = BigDecimal("430"),
                date = LocalDate.of(2026, 5, 1),
            ),
        )

        assertEquals(0, store.lots.getValue(lotId).remainingShares.compareTo(BigDecimal.ZERO))
        assertEquals(0, sell2.lotMatches.first().matchedShares.compareTo(BigDecimal("26")))
        assertEquals(
            0,
            sell1.transaction.matchedCostBasis!!
                .add(sell2.transaction.matchedCostBasis!!)
                .compareTo(buy.transaction.netAmount),
        )
    }

    @Test
    fun shortPositionAcrossReverseSplit_coversPostSplitSharesAndComputesExactPnl() = runTest {
        // 先融券賣出 100 股 @ 20（net = proceeds）
        val shortSell = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2002",
                stockName = "中鋼",
                tradeType = TradeType.SELL_SHORT,
                shares = BigDecimal("100"),
                price = BigDecimal("20"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        val lotId = shortSell.createdLot!!.id

        splitRepo.upsert(
            StockSplit(
                stockSymbol = "2002",
                effectiveDate = LocalDate.of(2026, 3, 1),
                numerator = BigDecimal("1"),
                denominator = BigDecimal("2"),
            ),
        )

        // 反分割 2 併 1 後融券回補 50 股 @ 35
        val cover = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2002",
                stockName = "中鋼",
                tradeType = TradeType.BUY_SHORT,
                shares = BigDecimal("50"),
                price = BigDecimal("35"),
                date = LocalDate.of(2026, 4, 1),
            ),
        )

        assertEquals(0, store.lots.getValue(lotId).remainingShares.compareTo(BigDecimal.ZERO))
        assertEquals(0, cover.transaction.matchedCostBasis!!.compareTo(shortSell.transaction.netAmount))
        val expectedPnl = shortSell.transaction.netAmount
            .subtract(cover.transaction.netAmount)
            .subtract(shortSell.transaction.borrowFee)
            .add(cover.transaction.interest)
        assertEquals(0, cover.transaction.realizedPnl!!.compareTo(expectedPnl))
    }

    @Test
    fun dayTradeBuyFirst_doesNotCloseExistingSellShortLot() = runTest {
        val shortSell = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_SHORT,
                shares = BigDecimal("1000"),
                price = BigDecimal("500"),
                date = LocalDate.of(2026, 4, 1),
            ),
        )
        val shortLotId = shortSell.createdLot!!.id

        val dtBuy = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.DAY_TRADE_BUY_FIRST,
                shares = BigDecimal("1000"),
                price = BigDecimal("490"),
                date = LocalDate.of(2026, 4, 1),
            ),
        )

        assertNotNull(dtBuy.createdLot)
        assertNull(dtBuy.transaction.realizedPnl)
        assertEquals(0, dtBuy.lotMatches.size)
        assertEquals(0, store.lots.getValue(shortLotId).remainingShares.compareTo(BigDecimal("1000")))
    }

    @Test
    fun dayTradeSellFirst_withOnlyPriorWeekBuyCash_opensNewShortLotWithDayTradeTax() = runTest {
        val priorBuy = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("500"),
                date = LocalDate.of(2026, 4, 1),
            ),
        )
        val priorLotId = priorBuy.createdLot!!.id

        val dtSell = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.DAY_TRADE_SELL_FIRST,
                shares = BigDecimal("1000"),
                price = BigDecimal("520"),
                date = LocalDate.of(2026, 4, 8),
            ),
        )

        // 不應沖銷上週現股，應開立新先賣當沖倉位並套用 0.15% 當沖證交稅 (520,000 * 0.0015 = 780)
        assertNotNull(dtSell.createdLot)
        assertNull(dtSell.transaction.realizedPnl)
        assertEquals(0, dtSell.lotMatches.size)
        assertEquals(0, dtSell.transaction.tax.compareTo(BigDecimal("780")))
        assertEquals(0, store.lots.getValue(priorLotId).remainingShares.compareTo(BigDecimal("1000")))
    }

    @Test
    fun dayTradeSellFirst_withSameDayBuyCash_closesSameDayLotWithDayTradeTax() = runTest {
        val sameDayBuy = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("500"),
                date = LocalDate.of(2026, 4, 8),
            ),
        )
        val sameDayLotId = sameDayBuy.createdLot!!.id

        val dtSell = executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.DAY_TRADE_SELL_FIRST,
                shares = BigDecimal("1000"),
                price = BigDecimal("520"),
                date = LocalDate.of(2026, 4, 8),
            ),
        )

        assertNull(dtSell.createdLot)
        assertEquals(1, dtSell.lotMatches.size)
        assertEquals(0, dtSell.transaction.tax.compareTo(BigDecimal("780")))
        assertEquals(0, store.lots.getValue(sameDayLotId).remainingShares.compareTo(BigDecimal.ZERO))
    }

    @Test
    fun sellMargin_succeedsWhenCashSharesArePledged() = runTest {
        val pledgeRepo = FakePledgeRepository(store)
        val tradeUseCaseWithPledge = ExecuteTradeUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = FakeTradeLotMatchRepository(store),
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
            pledgeRepository = pledgeRepo,
        )

        tradeUseCaseWithPledge(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("500"),
                date = LocalDate.of(2026, 4, 1),
            ),
        )
        tradeUseCaseWithPledge(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_MARGIN,
                shares = BigDecimal("1000"),
                price = BigDecimal("510"),
                date = LocalDate.of(2026, 4, 2),
            ),
        )
        val loanId = pledgeRepo.upsertLoan(
            PledgeLoan(
                accountId = accountId,
                lender = "元大證金",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                annualRate = BigDecimal("0.02"),
                startDate = LocalDate.of(2026, 4, 3),
                status = PledgeLoanStatus.ACTIVE,
            ),
        )
        pledgeRepo.upsertCollateral(
            PledgeCollateral(
                loanId = loanId,
                stockSymbol = "2330",
                stockName = "台積電",
                shares = BigDecimal("1000"),
                source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                sourceAccountId = accountId,
                pledgedDate = LocalDate.of(2026, 4, 3),
            ),
        )

        val marginSell = tradeUseCaseWithPledge(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_MARGIN,
                shares = BigDecimal("1000"),
                price = BigDecimal("530"),
                date = LocalDate.of(2026, 4, 5),
            ),
        )
        assertEquals(0, marginSell.transaction.shares.compareTo(BigDecimal("1000")))
        assertEquals(1, marginSell.lotMatches.size)
    }

    @Test
    fun backdatedSellDuringPledgePeriod_isBlockedEvenAfterCollateralReleased() = runTest {
        val pledgeRepo = FakePledgeRepository(store)
        val tradeUseCaseWithPledge = ExecuteTradeUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = FakeTradeLotMatchRepository(store),
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
            pledgeRepository = pledgeRepo,
        )
        tradeUseCaseWithPledge(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("500"),
                date = LocalDate.of(2026, 4, 1),
            ),
        )
        val loanId = pledgeRepo.upsertLoan(
            PledgeLoan(
                accountId = accountId,
                lender = "元大證金",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                annualRate = BigDecimal("0.02"),
                startDate = LocalDate.of(2026, 4, 3),
                status = PledgeLoanStatus.ACTIVE,
            ),
        )
        // 4/3 設質、4/20 已解除
        pledgeRepo.upsertCollateral(
            PledgeCollateral(
                loanId = loanId,
                stockSymbol = "2330",
                stockName = "台積電",
                shares = BigDecimal("1000"),
                source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                sourceAccountId = accountId,
                pledgedDate = LocalDate.of(2026, 4, 3),
                releasedDate = LocalDate.of(2026, 4, 20),
            ),
        )

        // 補登 4/10（質押期間內）的賣出：仍須被擋下
        try {
            tradeUseCaseWithPledge(
                ExecuteTradeRequest(
                    accountId = accountId,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.SELL_CASH,
                    shares = BigDecimal("1000"),
                    price = BigDecimal("520"),
                    date = LocalDate.of(2026, 4, 10),
                ),
            )
            fail("質押期間內的補登賣出應被擋下")
        } catch (expected: InsufficientInventoryException) {
            // expected
        }

        // 解除質押之後（4/25）的賣出可以成交
        val afterRelease = tradeUseCaseWithPledge(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("520"),
                date = LocalDate.of(2026, 4, 25),
            ),
        )
        assertEquals(0, afterRelease.transaction.shares.compareTo(BigDecimal("1000")))
    }
}
