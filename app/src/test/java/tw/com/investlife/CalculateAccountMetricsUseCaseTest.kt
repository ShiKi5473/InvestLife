package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.Dividend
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
        // 淨清算值 = 650,000 - 926 - 1,950 = 647,124；剩餘成本 = 500,200 => 未實現 = 146,924
        assertEquals(BigDecimal("146924"), metricsDefault.unrealizedPnl)

        // 開啟：庫存股利降成本 + 實現含息 + 未實現含手續費折扣
        prefsRepo.setAdjustCostWithDividendInventory(true)
        prefsRepo.setAdjustCostWithDividendRealized(true)
        prefsRepo.setIncludeFeeDiscountInUnrealized(true)

        val metricsAdjusted = calculateMetrics(
            accountId = accountId,
            currentPrices = mapOf("2330" to BigDecimal("650")),
            valuationDate = valuationDate,
        )
        // 實現損益含息 = 97,761 + 9,000 = 106,761
        assertEquals(BigDecimal("106761"), metricsAdjusted.realizedPnl)
        // 賣出預估費用含 0.28 折：fee = floor(650,000 * 0.001425 * 0.28) = 259；tax = 1,950
        // 淨清算值 = 650,000 - 259 - 1,950 = 647,791；剩餘成本降股利 = 500,200 - 9,000 = 491,200
        // 未實現 = 647,791 - 491,200 = 156,591
        assertEquals(BigDecimal("156591"), metricsAdjusted.unrealizedPnl)
    }
}
