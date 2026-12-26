package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import java.math.BigDecimal
import java.time.LocalDate

class CalculateAccountMetricsUseCaseTest {

    private lateinit var store: InMemoryLedgerStore
    private lateinit var accountRepo: FakeAccountRepository
    private lateinit var cashFlowRepo: FakeCashFlowRepository
    private lateinit var txRepo: FakeTransactionRepository
    private lateinit var lotRepo: FakeInventoryLotRepository
    private lateinit var dividendRepo: FakeDividendRepository
    private lateinit var splitRepo: FakeStockSplitRepository
    private lateinit var prefsRepo: FakeUserPreferencesRepository
    private lateinit var pledgeRepo: FakePledgeRepository
    private lateinit var executeTrade: ExecuteTradeUseCase
    private lateinit var calculateMetrics: CalculateAccountMetricsUseCase

    private var accountId: Long = 0L

    @Before
    fun setup() = runTest {
        store = InMemoryLedgerStore()
        accountRepo = FakeAccountRepository(store)
        cashFlowRepo = FakeCashFlowRepository(store)
        txRepo = FakeTransactionRepository(store)
        lotRepo = FakeInventoryLotRepository(store)
        dividendRepo = FakeDividendRepository(store)
        splitRepo = FakeStockSplitRepository(store)
        prefsRepo = FakeUserPreferencesRepository()
        pledgeRepo = FakePledgeRepository(store)

        val costUseCase = CalculateTradeCostUseCase()
        val splitUseCase = ApplyStockSplitUseCase()

        executeTrade = ExecuteTradeUseCase(
            transactionRunner = FakeDatabaseTransactionRunner(store),
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = FakeTradeLotMatchRepository(store),
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = costUseCase,
            applyStockSplitUseCase = splitUseCase,
            pledgeRepository = pledgeRepo,
        )

        calculateMetrics = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            dividendRepository = dividendRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            applyStockSplitUseCase = splitUseCase,
            calculateTradeCostUseCase = costUseCase,
            pledgeRepository = pledgeRepo,
        )

        accountId = accountRepo.upsertAccount(
            Account(
                name = "長期存股帳戶",
                initialCapital = BigDecimal("1000000"),
                initialDate = LocalDate.of(2025, 1, 1),
                feeDiscount = BigDecimal("0.28"),
            ),
        )
    }

    @Test
    fun allElevenMetrics_andPreferenceToggles_reconcileExactly() = runTest {
        // 1. 資金異動：新增本金 +200,000；提領本金 -100,000 => 投資本金 = 1,100,000
        cashFlowRepo.insert(
            CashFlow(
                accountId = accountId,
                type = CashFlowType.ADD_CAPITAL,
                amount = BigDecimal("200000"),
                date = LocalDate.of(2025, 2, 1),
                note = "年終加碼",
            ),
        )
        cashFlowRepo.insert(
            CashFlow(
                accountId = accountId,
                type = CashFlowType.WITHDRAW_CAPITAL,
                amount = BigDecimal("100000"),
                date = LocalDate.of(2025, 3, 1),
                note = "資金調度",
            ),
        )

        // 2. 買進 2330 2000 股 @ 500 -> gross=1,000,000, fee=399, net=1,000,399
        executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("2000"),
                price = BigDecimal("500"),
                date = LocalDate.of(2025, 4, 1),
            ),
        )

        // 3. 賣出 2330 1000 股 @ 600 -> gross=600,000, fee=239, tax=1,800, net=597,961
        // 沖銷成本 = 1,000 * 500.1995 = 500,200 -> 實現損益 = 97,761
        executeTrade(
            ExecuteTradeRequest(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("600"),
                date = LocalDate.of(2025, 8, 1),
            ),
        )

        // 4. 配發股利 netCash = 9,000（已發）+ 未來尚未發放的股利（不應計入）
        dividendRepo.upsert(
            Dividend(
                accountId = accountId,
                stockSymbol = "2330",
                exDate = LocalDate.of(2025, 9, 10),
                payDate = LocalDate.of(2025, 10, 10),
                cashPerShare = BigDecimal("9"),
                stockPerShare = BigDecimal.ZERO,
                heldShares = BigDecimal("1000"),
                nhiFee = BigDecimal.ZERO,
                remittanceFee = BigDecimal.ZERO,
                netCash = BigDecimal("9000"),
            ),
        )
        dividendRepo.upsert(
            Dividend(
                accountId = accountId,
                stockSymbol = "2330",
                exDate = LocalDate.of(2025, 12, 10),
                payDate = LocalDate.of(2026, 2, 15),
                cashPerShare = BigDecimal("4.5"),
                stockPerShare = BigDecimal.ZERO,
                heldShares = BigDecimal("1000"),
                nhiFee = BigDecimal.ZERO,
                remittanceFee = BigDecimal.ZERO,
                netCash = BigDecimal("4500"),
            ),
        )

        // 5. 提領盈餘 30,000，之後回補提領 10,000 => 已提領盈餘 = 20,000
        cashFlowRepo.insert(
            CashFlow(
                accountId = accountId,
                type = CashFlowType.WITHDRAW_PROFIT,
                amount = BigDecimal("30000"),
                date = LocalDate.of(2025, 11, 1),
                note = "提領獲利",
            ),
        )
        cashFlowRepo.insert(
            CashFlow(
                accountId = accountId,
                type = CashFlowType.REPLENISH,
                amount = BigDecimal("10000"),
                date = LocalDate.of(2025, 11, 15),
                note = "回補資金",
            ),
        )

        val valuationDate = LocalDate.of(2026, 1, 1)
        val metricsDefault = calculateMetrics(
            accountId = accountId,
            currentPrices = mapOf("2330" to BigDecimal("650")),
            valuationDate = valuationDate,
        )

        // 驗算餘額：
        // 1,000,000 + 200,000 - 100,000 - 1,000,399 + 597,961 + 9,000 - 30,000 + 10,000 = 686,562
        assertEquals(BigDecimal("1100000"), metricsDefault.investedCapital)
        assertEquals(BigDecimal("686562"), metricsDefault.cashBalance)
        // 剩餘 1000 股 @ 650 => 市值 650,000
        assertEquals(BigDecimal("650000"), metricsDefault.stockMarketValue)
        // 帳戶現值 = 686,562 + 650,000 = 1,336,562
        assertEquals(BigDecimal("1336562"), metricsDefault.accountPresentValue)
        assertEquals(BigDecimal("9000"), metricsDefault.receivedCashDividend)
        assertEquals(BigDecimal("20000"), metricsDefault.withdrawnProfit)
        // 純交易已實現損益 = 97,761；可提領盈餘 = 97,761 + 9,000 - 20,000 = 86,761
        assertEquals(BigDecimal("97761"), metricsDefault.realizedPnl)
        assertEquals(BigDecimal("86761"), metricsDefault.withdrawableProfit)
        // 整體報酬率 = (1,336,562 + 20,000 - 1,100,000) / 1,100,000 * 100 = 23.32%
        assertEquals(BigDecimal("23.32"), metricsDefault.totalReturnRatePercent)

        // 未實現損益（預設不含手續費折扣）：
        // 賣出預估費用：fee = floor(650,000 * 0.001425 * 1.0) = 926；tax = 1,950
        // 淨清算值 = 650,000 - 926 - 1,950 = 647,124；剩餘成本 = 1,000,399 - 500,200 = 500,199 => 未實現 = 146,925
        assertEquals(BigDecimal("146925"), metricsDefault.unrealizedPnl)

        // 開啟：庫存股利降成本 + 實現含息 + 未實現含手續費折扣
        // 本案例 9,000 股利為除息時持有 1,000 股且目前全數仍持有，應全歸屬庫存成本扣除，不再重複計入已實現損益
        prefsRepo.setAdjustCostWithDividendInventory(true)
        prefsRepo.setAdjustCostWithDividendRealized(true)
        prefsRepo.setIncludeFeeDiscountInUnrealized(true)

        val metricsAdjusted = calculateMetrics(
            accountId = accountId,
            currentPrices = mapOf("2330" to BigDecimal("650")),
            valuationDate = valuationDate,
        )
        assertEquals(BigDecimal("97761"), metricsAdjusted.realizedPnl)
        assertEquals(BigDecimal("97761"), metricsAdjusted.tradeRealizedPnl)
        // 賣出預估費用含 0.28 折：fee = floor(650,000 * 0.001425 * 0.28) = 259；tax = 1,950
        // 淨清算值 = 650,000 - 259 - 1,950 = 647,791；剩餘成本降股利 = 500,199 - 9,000 = 491,199
        // 未實現 = 647,791 - 491,199 = 156,592
        assertEquals(BigDecimal("156592"), metricsAdjusted.unrealizedPnl)

        // 若僅開啟實現含息（未開庫存降成本），則全額 9,000 計入已實現損益 = 97,761 + 9,000 = 106,761
        prefsRepo.setAdjustCostWithDividendInventory(false)
        val metricsRealizedOnly = calculateMetrics(
            accountId = accountId,
            currentPrices = mapOf("2330" to BigDecimal("650")),
            valuationDate = valuationDate,
        )
        assertEquals(BigDecimal("106761"), metricsRealizedOnly.realizedPnl)
        assertEquals(BigDecimal("97761"), metricsRealizedOnly.tradeRealizedPnl)
    }

    @Test
    fun marginRoundTrip_tracksLoanLiabilityInterestAndNetAssetValueAccurately() = runTest {
        val marginAccId = accountRepo.upsertAccount(
            Account(
                name = "融資測試戶",
                initialCapital = BigDecimal("500000"),
                initialDate = LocalDate.of(2026, 1, 1),
                feeDiscount = BigDecimal("0.28"),
                marginRate = BigDecimal("0.0625"),
                marginLoanRatio = BigDecimal("0.6"),
            ),
        )

        // 融資買進 1,000 股 @ 100 -> fee=39, net=100,039, 融資金額=60,000, 自備款現金流出=40,039
        executeTrade(
            ExecuteTradeRequest(
                accountId = marginAccId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_MARGIN,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )

        val openMetrics = calculateMetrics(
            accountId = marginAccId,
            currentPrices = mapOf("2330" to BigDecimal("100")),
            valuationDate = LocalDate.of(2026, 1, 10),
        )
        assertEquals(BigDecimal("459961"), openMetrics.cashBalance)
        assertEquals(BigDecimal("60000"), openMetrics.marginLoanOutstanding)
        assertEquals(BigDecimal("499961"), openMetrics.netAssetValue)
        assertEquals(BigDecimal("100000"), openMetrics.longMarketValue)
        assertEquals(BigDecimal.ZERO, openMetrics.shortMarketValue)

        // 100 天後融資賣出 @ 120 -> fee=47, tax=360, sellNet=119,593, 還款=60,000, 利息=floor(60000*0.0625*100/365)=1027
        val sellResult = executeTrade(
            ExecuteTradeRequest(
                accountId = marginAccId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_MARGIN,
                shares = BigDecimal("1000"),
                price = BigDecimal("120"),
                date = LocalDate.of(2026, 4, 20),
            ),
        )
        assertEquals(BigDecimal("60000"), sellResult.transaction.leverageAmount)
        assertEquals(BigDecimal("1027"), sellResult.transaction.interest)
        assertEquals(BigDecimal("18527"), sellResult.transaction.realizedPnl)

        val closedMetrics = calculateMetrics(
            accountId = marginAccId,
            currentPrices = mapOf("2330" to BigDecimal("120")),
            valuationDate = LocalDate.of(2026, 4, 20),
        )
        assertEquals(BigDecimal.ZERO, closedMetrics.marginLoanOutstanding)
        assertEquals(BigDecimal("518527"), closedMetrics.cashBalance)
        assertEquals(BigDecimal("518527"), closedMetrics.netAssetValue)
    }

    @Test
    fun shortRoundTripAndLegacyZeroLeverage_reconcileCashAndStockCostBasis() = runTest {
        val shortAccId = accountRepo.upsertAccount(
            Account(
                name = "融券測試戶",
                initialCapital = BigDecimal("500000"),
                initialDate = LocalDate.of(2026, 1, 1),
                feeDiscount = BigDecimal("0.28"),
                shortRate = BigDecimal("0.002"),
                shortFeeRate = BigDecimal("0.0008"),
                shortDepositRatio = BigDecimal("0.9"),
            ),
        )

        // 融券賣出 1,000 股 @ 100 -> fee=39, tax=300, net=99,661, borrowFee=80, 保證金=90,000
        val shortOpen = executeTrade(
            ExecuteTradeRequest(
                accountId = shortAccId,
                stockSymbol = "2002",
                stockName = "中鋼",
                tradeType = TradeType.SELL_SHORT,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        val openMetrics = calculateMetrics(
            accountId = shortAccId,
            currentPrices = mapOf("2002" to BigDecimal("95")),
            valuationDate = LocalDate.of(2026, 1, 10),
        )
        assertEquals(BigDecimal("409920"), openMetrics.cashBalance)
        assertEquals(BigDecimal("189661"), openMetrics.shortCollateralReceivable)
        // M6: 空單市值為 -95,000，stockCostBasis 為 -99,661（兩者差額 = +4,661 未含回補費用之未實現獲利）
        assertEquals(BigDecimal("-95000"), openMetrics.stockMarketValue)
        assertEquals(BigDecimal.ZERO, openMetrics.longMarketValue)
        assertEquals(BigDecimal("95000"), openMetrics.shortMarketValue)
        assertEquals(BigDecimal("-99661"), openMetrics.stockCostBasis)
        assertEquals(BigDecimal("4661"), openMetrics.stockMarketValue.subtract(openMetrics.stockCostBasis))

        // 100 天後回補 @ 80 -> fee=31, coverNet=80,031, shortInterest=floor(189661*0.002*100/365)=103
        val cover = executeTrade(
            ExecuteTradeRequest(
                accountId = shortAccId,
                stockSymbol = "2002",
                stockName = "中鋼",
                tradeType = TradeType.BUY_SHORT,
                shares = BigDecimal("1000"),
                price = BigDecimal("80"),
                date = LocalDate.of(2026, 4, 20),
            ),
        )
        assertEquals(BigDecimal("103"), cover.transaction.interest)
        assertEquals(BigDecimal("19653"), cover.transaction.realizedPnl)

        val closedMetrics = calculateMetrics(
            accountId = shortAccId,
            currentPrices = emptyMap(),
            valuationDate = LocalDate.of(2026, 4, 20),
        )
        assertEquals(BigDecimal.ZERO, closedMetrics.shortCollateralReceivable)
        assertEquals(BigDecimal("519653"), closedMetrics.cashBalance)

        // 驗證舊資料 leverageAmount = 0 維持全額進出現金相容性
        val legacyShortOpen = shortOpen.transaction.copy(
            leverageAmount = BigDecimal.ZERO,
            borrowFee = BigDecimal.ZERO,
        )
        assertEquals(BigDecimal("99661"), legacyShortOpen.signedCashFlow)
    }

    @Test
    fun pledgeLoan_drawLeavesNetAssetAndReturnUnchanged_whileInterestReducesBoth() = runTest {
        val beforeMetrics = calculateMetrics(
            accountId = accountId,
            currentPrices = emptyMap(),
            valuationDate = LocalDate.of(2026, 2, 1),
        )
        assertEquals(BigDecimal("1000000"), beforeMetrics.investedCapital)
        assertEquals(BigDecimal("1000000"), beforeMetrics.cashBalance)
        assertEquals(BigDecimal("1000000"), beforeMetrics.netAssetValue)
        assertEquals(BigDecimal("0.00"), beforeMetrics.totalReturnRatePercent)

        val loanId = pledgeRepo.upsertLoan(
            PledgeLoan(
                accountId = accountId,
                lender = "元大證金",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                annualRate = BigDecimal("0.02"),
                startDate = LocalDate.of(2026, 2, 2),
                status = PledgeLoanStatus.ACTIVE,
            ),
        )
        pledgeRepo.insertEvent(
            PledgeLoanEvent(
                loanId = loanId,
                type = PledgeLoanEventType.DRAW,
                amount = BigDecimal("1000000"),
                date = LocalDate.of(2026, 2, 2),
                affectsAccountCash = true,
            ),
        )

        // 撥款 100 萬：本金不變、現金 +100 萬、未償借款 100 萬，淨資產與報酬率皆維持不變
        val afterDraw = calculateMetrics(
            accountId = accountId,
            currentPrices = emptyMap(),
            valuationDate = LocalDate.of(2026, 2, 10),
        )
        assertEquals(BigDecimal("1000000"), afterDraw.investedCapital)
        assertEquals(BigDecimal("2000000"), afterDraw.cashBalance)
        assertEquals(BigDecimal("1000000"), afterDraw.pledgeLoanOutstanding)
        assertEquals(BigDecimal("2000000"), afterDraw.accountPresentValue)
        assertEquals(BigDecimal("1000000"), afterDraw.netAssetValue)
        assertEquals(BigDecimal("0.00"), afterDraw.totalReturnRatePercent)

        // 付息 1 萬：現金 -1 萬、淨資產降至 99 萬、報酬率降至 -1.00%
        pledgeRepo.insertEvent(
            PledgeLoanEvent(
                loanId = loanId,
                type = PledgeLoanEventType.INTEREST,
                amount = BigDecimal("10000"),
                date = LocalDate.of(2026, 3, 1),
                affectsAccountCash = true,
            ),
        )
        val afterInterest = calculateMetrics(
            accountId = accountId,
            currentPrices = emptyMap(),
            valuationDate = LocalDate.of(2026, 3, 2),
        )
        assertEquals(BigDecimal("1990000"), afterInterest.cashBalance)
        assertEquals(BigDecimal("990000"), afterInterest.netAssetValue)
        assertEquals(BigDecimal("10000"), afterInterest.loanInterestPaid)
        assertEquals(BigDecimal("-1.00"), afterInterest.totalReturnRatePercent)
    }
}
