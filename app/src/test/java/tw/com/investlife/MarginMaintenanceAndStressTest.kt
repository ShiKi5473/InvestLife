package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tw.com.investlife.domain.analytics.AssetProfileResolver
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.analytics.StressTestAccountInput
import tw.com.investlife.domain.analytics.StressTestPledgeInput
import tw.com.investlife.domain.analytics.UnifiedStressTestUseCase
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AccountMetrics
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.CreditLoanStatus
import tw.com.investlife.domain.model.MarketMetadata
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.toReferencePrices
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.AccountLedgerData
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.worker.PledgeRiskNotifier
import java.math.BigDecimal
import java.time.LocalDate

class MarginMaintenanceAndStressTest {

    private lateinit var store: InMemoryLedgerStore
    private lateinit var accountRepo: FakeAccountRepository
    private lateinit var cashFlowRepo: FakeCashFlowRepository
    private lateinit var txRepo: FakeTransactionRepository
    private lateinit var lotRepo: FakeInventoryLotRepository
    private lateinit var dividendRepo: FakeDividendRepository
    private lateinit var splitRepo: FakeStockSplitRepository
    private lateinit var prefsRepo: FakeUserPreferencesRepository
    private lateinit var pledgeRepo: FakePledgeRepository
    private lateinit var creditRepo: FakeCreditLoanRepository
    private lateinit var executeTrade: ExecuteTradeUseCase
    private lateinit var calculateMetrics: CalculateAccountMetricsUseCase
    private lateinit var calculatePledgeStatus: CalculatePledgeStatusUseCase
    private lateinit var stressTestUseCase: UnifiedStressTestUseCase

    private val valuationDate = LocalDate.of(2026, 6, 1)

    @Before
    fun setup() {
        store = InMemoryLedgerStore()
        accountRepo = FakeAccountRepository(store)
        cashFlowRepo = FakeCashFlowRepository(store)
        txRepo = FakeTransactionRepository(store)
        lotRepo = FakeInventoryLotRepository(store)
        dividendRepo = FakeDividendRepository(store)
        splitRepo = FakeStockSplitRepository(store)
        prefsRepo = FakeUserPreferencesRepository()
        pledgeRepo = FakePledgeRepository(store)
        creditRepo = FakeCreditLoanRepository()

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
            creditLoanRepository = creditRepo,
        )
        calculatePledgeStatus = CalculatePledgeStatusUseCase()
        stressTestUseCase = UnifiedStressTestUseCase(
            calculateAccountMetricsUseCase = calculateMetrics,
            calculatePledgeStatusUseCase = calculatePledgeStatus,
        )
    }

    // ---------- 1. 融資整戶維持率 ----------

    @Test
    fun maintenanceRatio_pureMargin_excludesSameSymbolCashPosition_andAppliesSplits() = runTest {
        val accId = accountRepo.upsertAccount(
            Account(
                name = "融資帳戶",
                initialCapital = BigDecimal("1000000"),
                initialDate = LocalDate.of(2026, 1, 1),
                marginLoanRatio = BigDecimal("0.6"),
            ),
        )
        // 同代號先現股買 1000 股 @ 100，再融資買 1000 股 @ 100 (融資金額 = 60,000)
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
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
                accountId = accId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_MARGIN,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        // 1 拆 2 分割於 2026-03-01 生效 -> 融資批次調整為 2000 股；現價 45 -> 融資市值 90,000；現股市值 90,000 (不計入融資市值)
        splitRepo.upsert(
            StockSplit(
                stockSymbol = "2330",
                effectiveDate = LocalDate.of(2026, 3, 1),
                numerator = BigDecimal("2"),
                denominator = BigDecimal("1"),
            ),
        )

        val metrics = calculateMetrics(
            accountId = accId,
            currentPrices = mapOf("2330" to BigDecimal("45")),
            valuationDate = valuationDate,
        )

        assertEquals(0, BigDecimal("180000").compareTo(metrics.longMarketValue))
        assertEquals(0, BigDecimal("90000").compareTo(metrics.marginCollateralMarketValue))
        assertEquals(0, BigDecimal("60000").compareTo(metrics.marginLoanOutstanding))
        assertEquals(0, BigDecimal.ZERO.compareTo(metrics.shortMarketValueForMaintenance))
        // 90,000 / 60,000 * 100 = 150.00%
        assertEquals(0, BigDecimal("150.00").compareTo(metrics.maintenanceRatioPercent))
        assertTrue(metrics.missingQuoteSymbols.isEmpty())
        assertTrue(metrics.hasMarginOrShortPosition)
    }

    @Test
    fun maintenanceRatio_pureShort_excludesDayTradeShortPositions() = runTest {
        val accId = accountRepo.upsertAccount(
            Account(
                name = "融券帳戶",
                initialCapital = BigDecimal("500000"),
                initialDate = LocalDate.of(2026, 1, 1),
                feeDiscount = BigDecimal("0.28"),
                shortDepositRatio = BigDecimal("0.9"),
            ),
        )
        // 融券賣出 2002 1000 股 @ 100 -> fee=39, tax=300, net=99,661, leverageAmount=90,000 => 擔保應收 = 189,661
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "2002",
                stockName = "中鋼",
                tradeType = TradeType.SELL_SHORT,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        // 當沖先賣 2603（未回補，屬 DAY_TRADE_SELL_FIRST）：不得計入整戶維持率之融券市值
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "2603",
                stockName = "長榮",
                tradeType = TradeType.DAY_TRADE_SELL_FIRST,
                shares = BigDecimal("1000"),
                price = BigDecimal("200"),
                date = LocalDate.of(2026, 2, 1),
            ),
        )

        val metrics = calculateMetrics(
            accountId = accId,
            currentPrices = mapOf(
                "2002" to BigDecimal("120"),
                "2603" to BigDecimal("200"),
            ),
            valuationDate = valuationDate,
        )

        // shortMarketValue 包含全部空單 (120,000 + 200,000)，但整戶維持率只計 SELL_SHORT (120,000)
        assertEquals(0, BigDecimal("320000").compareTo(metrics.shortMarketValue))
        assertEquals(0, BigDecimal("120000").compareTo(metrics.shortMarketValueForMaintenance))
        assertEquals(0, BigDecimal("189661").compareTo(metrics.shortCollateralReceivable))
        // 189,661 / 120,000 * 100 = 158.05%
        assertEquals(0, BigDecimal("158.05").compareTo(metrics.maintenanceRatioPercent))
        assertTrue(metrics.missingQuoteSymbols.isEmpty())
    }

    @Test
    fun maintenanceRatio_mixedMarginAndShort_combinesNumeratorsAndDenominators() = runTest {
        val accId = accountRepo.upsertAccount(
            Account(
                name = "資券混合戶",
                initialCapital = BigDecimal("1000000"),
                initialDate = LocalDate.of(2026, 1, 1),
                feeDiscount = BigDecimal("0.28"),
                marginLoanRatio = BigDecimal("0.6"),
                shortDepositRatio = BigDecimal("0.9"),
            ),
        )
        // 融資買進 2330 1000 股 @ 100 -> marginLoan = 60,000
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_MARGIN,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        // 融券賣出 2002 1000 股 @ 100 -> shortCollateralReceivable = 189,661
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "2002",
                stockName = "中鋼",
                tradeType = TradeType.SELL_SHORT,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 12),
            ),
        )

        val metrics = calculateMetrics(
            accountId = accId,
            currentPrices = mapOf(
                "2330" to BigDecimal("90"),
                "2002" to BigDecimal("110"),
            ),
            valuationDate = valuationDate,
        )

        // (90,000 + 189,661) / (60,000 + 110,000) * 100 = 279,661 / 170,000 * 100 = 164.51%
        assertEquals(0, BigDecimal("90000").compareTo(metrics.marginCollateralMarketValue))
        assertEquals(0, BigDecimal("110000").compareTo(metrics.shortMarketValueForMaintenance))
        assertEquals(0, BigDecimal("164.51").compareTo(metrics.maintenanceRatioPercent))
        assertTrue(metrics.missingQuoteSymbols.isEmpty())
    }

    @Test
    fun maintenanceRatio_missingQuote_returnsNullWithoutCostFallback_andListsMissingSymbols() = runTest {
        val accId = accountRepo.upsertAccount(
            Account(
                name = "缺報價測試戶",
                initialCapital = BigDecimal("1000000"),
                initialDate = LocalDate.of(2026, 1, 1),
                marginLoanRatio = BigDecimal("0.6"),
                shortDepositRatio = BigDecimal("0.9"),
            ),
        )
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_MARGIN,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "2002",
                stockName = "中鋼",
                tradeType = TradeType.SELL_SHORT,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 12),
            ),
        )

        // 只提供 2330 報價，缺 2002 報價：不可退回成本價，必須回傳 null 並列出 ["2002"]
        val partialMissing = calculateMetrics(
            accountId = accId,
            currentPrices = mapOf("2330" to BigDecimal("100")),
            valuationDate = valuationDate,
        )
        assertNull(partialMissing.maintenanceRatioPercent)
        assertEquals(listOf("2002"), partialMissing.missingQuoteSymbols)

        // 全部缺報價
        val allMissing = calculateMetrics(
            accountId = accId,
            currentPrices = emptyMap(),
            valuationDate = valuationDate,
        )
        assertNull(allMissing.maintenanceRatioPercent)
        assertEquals(listOf("2002", "2330"), allMissing.missingQuoteSymbols)
        assertTrue(allMissing.hasMarginOrShortPosition)
    }

    @Test
    fun maintenanceRatio_zeroDenominatorOrPureCash_returnsNullAndNoAlert() = runTest {
        val accId = accountRepo.upsertAccount(
            Account(
                name = "純現股帳戶",
                initialCapital = BigDecimal("500000"),
                initialDate = LocalDate.of(2026, 1, 1),
            ),
        )
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )

        val metrics = calculateMetrics(
            accountId = accId,
            currentPrices = mapOf("2330" to BigDecimal("100")),
            valuationDate = valuationDate,
        )
        assertNull(metrics.maintenanceRatioPercent)
        assertTrue(metrics.missingQuoteSymbols.isEmpty())
        assertFalse(metrics.hasMarginOrShortPosition)
        assertNull(
            PledgeRiskNotifier.evaluateMarginAlert(
                accountId = accId,
                accountName = "純現股帳戶",
                metrics = metrics,
                warningRatioPercent = BigDecimal("140"),
                callRatioPercent = BigDecimal("130"),
            ),
        )
    }

    @Test
    fun marginRiskClassification_andNotifierEvaluation_respectThresholds() {
        val warn = BigDecimal("140")
        val call = BigDecimal("130")

        assertEquals(
            PledgeRiskLevel.CALL,
            LiabilityMath.classifyMarginRiskLevel(true, BigDecimal("129.99"), emptyList(), warn, call),
        )
        assertEquals(
            PledgeRiskLevel.WARNING,
            LiabilityMath.classifyMarginRiskLevel(true, BigDecimal("130.00"), emptyList(), warn, call),
        )
        assertEquals(
            PledgeRiskLevel.WARNING,
            LiabilityMath.classifyMarginRiskLevel(true, BigDecimal("139.99"), emptyList(), warn, call),
        )
        assertEquals(
            PledgeRiskLevel.SAFE,
            LiabilityMath.classifyMarginRiskLevel(true, BigDecimal("140.00"), emptyList(), warn, call),
        )
        assertEquals(
            PledgeRiskLevel.WARNING,
            LiabilityMath.classifyMarginRiskLevel(true, null, listOf("2330"), warn, call),
        )

        val callMetrics = dummyMetrics(
            marginLoan = BigDecimal("60000"),
            marginMv = BigDecimal("77000"),
            ratio = BigDecimal("128.33"),
        )
        val alert = PledgeRiskNotifier.evaluateMarginAlert(1L, "主力融資戶", callMetrics, warn, call)
        assertNotNull(alert)
        assertEquals(PledgeRiskLevel.CALL, alert?.riskLevel)

        val safeMetrics = dummyMetrics(
            marginLoan = BigDecimal("60000"),
            marginMv = BigDecimal("90000"),
            ratio = BigDecimal("150.00"),
        )
        assertNull(PledgeRiskNotifier.evaluateMarginAlert(1L, "主力融資戶", safeMetrics, warn, call))
        assertTrue(DiagnosticThresholds(marginMaintenanceWarningPercent = BigDecimal("145"), marginMaintenanceCallPercent = BigDecimal("135")).isValid())
        assertFalse(DiagnosticThresholds(marginMaintenanceWarningPercent = BigDecimal("130"), marginMaintenanceCallPercent = BigDecimal("130")).isValid())
    }

    // ---------- 2. 統合壓力測試矩陣 ----------

    @Test
    fun stressTestMatrix_leveraged2xDrops80AtMinus40_shortGains_creditUnchanged_pledgeMatchesUseCase() = runTest {
        val accId = accountRepo.upsertAccount(
            Account(
                name = "整合測試戶",
                initialCapital = BigDecimal("1000000"),
                initialDate = LocalDate.of(2026, 1, 1),
                feeDiscount = BigDecimal("0.28"),
                marginLoanRatio = BigDecimal("0.6"),
                shortDepositRatio = BigDecimal("0.9"),
            ),
        )
        // 1. 融資買進 00631L（正2, exposureMultiplier = 2）1,000 股 @ 100 -> marginLoan = 60,000
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "00631L",
                stockName = "元大台灣50正2",
                tradeType = TradeType.BUY_MARGIN,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
                isEtf = true,
            ),
        )
        // 2. 融券賣出 2002（個股 beta = 1）1,000 股 @ 100 -> shortCollateralReceivable = 189,661
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "2002",
                stockName = "中鋼",
                tradeType = TradeType.SELL_SHORT,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 12),
            ),
        )
        // 3. 質押借款：擔保品 2330 1,000 股 @ 1000（現值 1,000,000），借款 500,000
        val pledgeLoan = PledgeLoan(
            id = 10L,
            accountId = accId,
            lender = "元大證金",
            loanType = PledgeLoanType.BROKER_UNRESTRICTED,
            annualRate = BigDecimal("0.025"),
            warningRatio = BigDecimal("150"),
            callRatio = BigDecimal("130"),
            startDate = LocalDate.of(2026, 1, 15),
            status = PledgeLoanStatus.ACTIVE,
        )
        pledgeRepo.upsertLoan(pledgeLoan)
        val pledgeCol = PledgeCollateral(
            id = 11L,
            loanId = 10L,
            stockSymbol = "2330",
            stockName = "台積電",
            shares = BigDecimal("1000"),
            source = PledgeCollateralSource.EXTERNAL,
            pledgedDate = LocalDate.of(2026, 1, 15),
        )
        pledgeRepo.upsertCollateral(pledgeCol)
        val pledgeEvent = PledgeLoanEvent(
            id = 12L,
            loanId = 10L,
            type = PledgeLoanEventType.DRAW,
            amount = BigDecimal("500000"),
            date = LocalDate.of(2026, 1, 15),
            affectsAccountCash = false,
        )
        pledgeRepo.insertEvent(pledgeEvent)

        // 4. 信貸：撥入帳戶 300,000 + 未指定帳戶 200,000 -> 合計 500,000（壓力測試維持不變）
        creditRepo.saveLoanWithTiers(
            loan = CreditLoan(
                id = 20L,
                name = "投資信貸",
                bank = "樂天",
                principal = BigDecimal("300000"),
                startDate = LocalDate.of(2026, 1, 1),
                termMonths = 60,
                paymentDay = 5,
                depositAccountId = accId,
                status = CreditLoanStatus.ACTIVE,
            ),
            tiers = listOf(
                CreditLoanRateTier(
                    loanId = 20L,
                    fromPeriod = 1,
                    annualRate = BigDecimal("0.02"),
                ),
            ),
        )
        val unassignedCreditOutstanding = BigDecimal("200000")

        val quotes = mapOf(
            "00631L" to StockQuote("00631L", "元大台灣50正2", "TSE", BigDecimal("100"), BigDecimal("100"), BigDecimal.ZERO, BigDecimal.ZERO),
            "2002" to StockQuote("2002", "中鋼", "TSE", BigDecimal("100"), BigDecimal("100"), BigDecimal.ZERO, BigDecimal.ZERO),
            "2330" to StockQuote("2330", "台積電", "TSE", BigDecimal("1000"), BigDecimal("1000"), BigDecimal.ZERO, BigDecimal.ZERO),
        )
        val priceMap = quotes.mapValues { it.value.lastPrice }
        val account = accountRepo.getAccountById(accId)!!
        val ledgerData = AccountLedgerData(
            cashFlows = cashFlowRepo.getByAccountUpTo(accId, valuationDate),
            transactions = txRepo.getByAccountUpTo(accId, valuationDate),
            openLots = lotRepo.getOpenLotsByAccount(accId, valuationDate),
            dividends = dividendRepo.getByAccountUpToPayDate(accId, valuationDate),
            splits = emptyList(),
            pledgeLoans = listOf(pledgeLoan),
            pledgeEvents = listOf(pledgeEvent),
            creditLoans = creditRepo.getLoansByDepositAccount(accId),
            creditPayments = emptyList(),
        )
        val baseMetrics = calculateMetrics.calculate(account, ledgerData, priceMap, valuationDate, AppPreferences())
        val profileResolver = AssetProfileResolver(
            metadata = listOf(
                MarketMetadata(
                    symbol = "00631L",
                    name = "元大台灣50正2",
                    exchange = "TSE",
                    assetType = "ETF",
                    etfScope = "BROAD_EQUITY",
                    exposureMultiplier = BigDecimal("2"),
                    updatedAtEpochMillis = 0L,
                ),
            ),
        )

        val report = stressTestUseCase(
            asOfDate = valuationDate,
            accounts = listOf(StressTestAccountInput(account, ledgerData, baseMetrics)),
            pledgeInputs = listOf(
                StressTestPledgeInput(
                    accountName = account.name,
                    loan = pledgeLoan,
                    collaterals = listOf(pledgeCol),
                    events = listOf(pledgeEvent),
                ),
            ),
            quotesBySymbol = quotes,
            allSplits = emptyList(),
            prefs = AppPreferences(),
            profileResolver = profileResolver,
            unassignedCreditLoanOutstanding = unassignedCreditOutstanding,
        )

        assertEquals(listOf(BigDecimal("10"), BigDecimal("20"), BigDecimal("30"), BigDecimal("40")), report.scenarios.map { it.marketDropPercent })
        assertEquals(0, BigDecimal("500000").compareTo(report.creditLoanOutstanding))

        // 驗證大盤 -40% 情境：
        val drop40 = report.scenarios.last()
        assertEquals(0, BigDecimal("500000").compareTo(drop40.creditLoanOutstanding))

        // 00631L 正 2 跌 80% -> 股價從 100 跌到 20，1000 股融資市值 = 20,000
        // 2002 空單跌 40% -> 股價從 100 跌到 60，1000 股空單市值 = 60,000（空單反向獲利 40,000）
        val marginRow = drop40.marginAccountRows.single()
        assertEquals(0, BigDecimal("20000").compareTo(marginRow.stressedMarginCollateralMarketValue))
        assertEquals(0, BigDecimal("60000").compareTo(marginRow.stressedShortMarketValue))
        // 維持率 = (20,000 + 189,661) / (60,000 + 60,000) * 100 = 209,661 / 120,000 * 100 = 174.72%
        assertEquals(0, BigDecimal("174.72").compareTo(marginRow.maintenanceRatioPercent))
        assertEquals(PledgeRiskLevel.SAFE, marginRow.riskLevel)
        assertEquals(0, BigDecimal.ZERO.compareTo(marginRow.requiredMarginRepaymentToTarget))
        assertFalse(marginRow.needsShortCover)

        // 質押 2330 跌 40% -> 股價 600，市值 600,000，維持率 = 600,000 / 500,000 * 100 = 120.00% (CALL)
        // 重用 CalculatePledgeStatusUseCase 傳入打折報價必須完全一致
        val expectedPledge = calculatePledgeStatus(
            loan = pledgeLoan,
            collaterals = listOf(pledgeCol),
            events = listOf(pledgeEvent),
            quotesBySymbol = mapOf("2330" to quotes.getValue("2330").copy(lastPrice = BigDecimal("600"))),
            allSplits = emptyList(),
            asOfDate = valuationDate,
            allowZeroPrice = true,
        )
        val pledgeRow = drop40.pledgeRows.single()
        assertEquals(0, expectedPledge.maintenanceRatioPercent!!.compareTo(pledgeRow.maintenanceRatioPercent))
        assertEquals(PledgeRiskLevel.CALL, pledgeRow.riskLevel)
        // 回到 160% 需還款：500,000 - 600,000 / 1.6 = 125,000
        assertEquals(0, BigDecimal("125000").compareTo(pledgeRow.requiredRepaymentToTarget))
    }

    @Test
    fun stressTestMatrix_pledgeMissingQuote_isExcludedFromRatioAndTotalRepayment() {
        val quotes = mapOf(
            "2330" to StockQuote("2330", "台積電", "TSE", BigDecimal("1000"), BigDecimal("1000"), BigDecimal.ZERO, BigDecimal.ZERO),
        )
        fun pledge(id: Long, vararg symbols: String) = StressTestPledgeInput(
            accountName = "主帳戶",
            loan = PledgeLoan(
                id = id,
                accountId = 1L,
                lender = "元大證金",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                annualRate = BigDecimal("0.025"),
                startDate = LocalDate.of(2026, 1, 15),
                status = PledgeLoanStatus.ACTIVE,
            ),
            collaterals = symbols.map { symbol ->
                PledgeCollateral(
                    loanId = id,
                    stockSymbol = symbol,
                    stockName = symbol,
                    shares = BigDecimal("1000"),
                    source = PledgeCollateralSource.EXTERNAL,
                    pledgedDate = LocalDate.of(2026, 1, 15),
                )
            },
            events = listOf(
                PledgeLoanEvent(
                    loanId = id,
                    type = PledgeLoanEventType.DRAW,
                    amount = BigDecimal("700000"),
                    date = LocalDate.of(2026, 1, 15),
                    affectsAccountCash = false,
                ),
            ),
        )

        val scenario = stressTestUseCase(
            asOfDate = valuationDate,
            accounts = emptyList(),
            pledgeInputs = listOf(pledge(1L, "2330"), pledge(2L, "2330", "9999")),
            quotesBySymbol = quotes,
            allSplits = emptyList(),
            marketDropPercents = listOf(BigDecimal.ZERO),
        ).scenarios.single()

        val (complete, missing) = scenario.pledgeRows
        // 回到 160% 需還款：700,000 - 1,000,000 / 1.6 = 75,000
        assertEquals(0, BigDecimal("75000").compareTo(complete.requiredRepaymentToTarget))
        assertEquals(listOf("9999"), missing.missingQuoteSymbols)
        assertNull(missing.maintenanceRatioPercent)
        assertNull(missing.requiredRepaymentToTarget)
        assertEquals(PledgeRiskLevel.WARNING, missing.riskLevel)
        assertEquals(0, BigDecimal("75000").compareTo(scenario.totalRequiredRepaymentToTarget))
    }

    @Test
    fun stressTestMatrix_shortOnlyPosition_gainsValueWhenMarketDrops() = runTest {
        val accId = accountRepo.upsertAccount(
            Account(
                name = "純空單帳戶",
                initialCapital = BigDecimal("500000"),
                initialDate = LocalDate.of(2026, 1, 1),
                shortDepositRatio = BigDecimal("0.9"),
            ),
        )
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.SELL_SHORT,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )
        val quotes = mapOf(
            "2330" to StockQuote("2330", "台積電", "TSE", BigDecimal("100"), BigDecimal("100"), BigDecimal.ZERO, BigDecimal.ZERO),
        )
        val account = accountRepo.getAccountById(accId)!!
        val ledgerData = AccountLedgerData(
            cashFlows = emptyList(),
            transactions = txRepo.getByAccountUpTo(accId, valuationDate),
            openLots = lotRepo.getOpenLotsByAccount(accId, valuationDate),
            dividends = emptyList(),
            splits = emptyList(),
        )
        val baseMetrics = calculateMetrics.calculate(account, ledgerData, mapOf("2330" to BigDecimal("100")), valuationDate, AppPreferences())

        val report = stressTestUseCase(
            asOfDate = valuationDate,
            accounts = listOf(StressTestAccountInput(account, ledgerData, baseMetrics)),
            pledgeInputs = emptyList(),
            quotesBySymbol = quotes,
            allSplits = emptyList(),
        )

        val drop40 = report.scenarios.last()
        // 空單在市場跌 40% 時：名目空頭負債減少 40,000，淨資產增加 40,000
        assertEquals(0, BigDecimal("40000").compareTo(drop40.navChangeAmount))
        val marginRow = drop40.marginAccountRows.single()
        assertEquals(0, BigDecimal("60000").compareTo(marginRow.stressedShortMarketValue))
        assertTrue(marginRow.maintenanceRatioPercent!! > baseMetrics.maintenanceRatioPercent!!)
    }

    /** 模擬跌價不可改變股數單位的判斷，否則市場下跌反而讓淨資產增加 */
    @Test
    fun stressTestMatrix_keepsSplitUnitsWhenPriceDrops() = runTest {
        val accId = accountRepo.upsertAccount(
            Account(name = "分割帳戶", initialCapital = BigDecimal("500000"), initialDate = LocalDate.of(2026, 1, 1)),
        )
        // 分割前買進，但以分割後的股數與價格記錄
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("66"),
                date = LocalDate.of(2026, 4, 20),
            ),
        )
        val splits = listOf(StockSplit(1L, "2330", LocalDate.of(2026, 5, 4), BigDecimal("24"), BigDecimal.ONE))
        val account = accountRepo.getAccountById(accId)!!
        val ledgerData = AccountLedgerData(
            cashFlows = emptyList(),
            transactions = txRepo.getByAccountUpTo(accId, valuationDate),
            openLots = lotRepo.getOpenLotsByAccount(accId, valuationDate),
            dividends = emptyList(),
            splits = splits,
        )
        val price = BigDecimal("45")
        val quote = StockQuote(
            "2330", "台積電", "TSE", price, price, BigDecimal.ZERO, BigDecimal.ZERO, quoteDate = valuationDate,
        )
        val baseMetrics = calculateMetrics.calculate(
            account = account,
            data = ledgerData,
            currentPrices = mapOf("2330" to price),
            valuationDate = valuationDate,
            referencePrices = listOf(quote).toReferencePrices(),
        )
        assertEquals(0, BigDecimal("45000").compareTo(baseMetrics.stockMarketValue))
        // 沒有行情日期的報價可能是分割前的價格，和庫存頁一樣不用來判斷
        val undated = calculateMetrics.calculate(
            account = account,
            data = ledgerData,
            currentPrices = mapOf("2330" to price),
            valuationDate = valuationDate,
            referencePrices = listOf(quote.copy(quoteDate = null)).toReferencePrices(),
        )
        assertEquals(0, BigDecimal("1080000").compareTo(undated.stockMarketValue))

        val report = stressTestUseCase(
            asOfDate = valuationDate,
            accounts = listOf(StressTestAccountInput(account, ledgerData, baseMetrics)),
            pledgeInputs = emptyList(),
            quotesBySymbol = mapOf("2330" to quote),
            allSplits = splits,
        )
        // 1000 股 × 45 元 × 40%
        assertEquals(0, BigDecimal("-18000").compareTo(report.scenarios.last().navChangeAmount))
    }

    @Test
    fun stressTestMatrix_3xEtfAtMinus40_clampsPriceToZero_andCountsAsCallNotMissingQuote() = runTest {
        val accId = accountRepo.upsertAccount(
            Account(
                name = "高倍數測試戶",
                initialCapital = BigDecimal("500000"),
                initialDate = LocalDate.of(2026, 1, 1),
                marginLoanRatio = BigDecimal("0.6"),
            ),
        )
        executeTrade(
            ExecuteTradeRequest(
                accountId = accId,
                stockSymbol = "00999L",
                stockName = "假設正3",
                tradeType = TradeType.BUY_MARGIN,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                date = LocalDate.of(2026, 1, 10),
                isEtf = true,
            ),
        )
        val quotes = mapOf(
            "00999L" to StockQuote("00999L", "假設正3", "TSE", BigDecimal("100"), BigDecimal("100"), BigDecimal.ZERO, BigDecimal.ZERO),
        )
        val account = accountRepo.getAccountById(accId)!!
        val ledgerData = AccountLedgerData(
            cashFlows = emptyList(),
            transactions = txRepo.getByAccountUpTo(accId, valuationDate),
            openLots = lotRepo.getOpenLotsByAccount(accId, valuationDate),
            dividends = emptyList(),
            splits = emptyList(),
        )
        val baseMetrics = calculateMetrics.calculate(account, ledgerData, mapOf("00999L" to BigDecimal("100")), valuationDate, AppPreferences())
        val profileResolver = AssetProfileResolver(
            metadata = listOf(
                MarketMetadata(
                    symbol = "00999L",
                    name = "假設正3",
                    exchange = "TSE",
                    assetType = "ETF",
                    exposureMultiplier = BigDecimal("3"),
                    updatedAtEpochMillis = 0L,
                ),
            ),
        )

        val report = stressTestUseCase(
            asOfDate = valuationDate,
            accounts = listOf(StressTestAccountInput(account, ledgerData, baseMetrics)),
            pledgeInputs = emptyList(),
            quotesBySymbol = quotes,
            allSplits = emptyList(),
            profileResolver = profileResolver,
        )

        val drop40 = report.scenarios.last()
        val marginRow = drop40.marginAccountRows.single()
        assertTrue(marginRow.missingQuoteSymbols.isEmpty())
        assertEquals(0, BigDecimal.ZERO.compareTo(marginRow.stressedMarginCollateralMarketValue))
        assertEquals(0, BigDecimal("0.00").compareTo(marginRow.maintenanceRatioPercent))
        assertEquals(PledgeRiskLevel.CALL, marginRow.riskLevel)
        assertEquals(0, marginRow.marginLoanOutstanding.compareTo(marginRow.requiredMarginRepaymentToTarget))
    }

    @Test
    fun repaymentFormulas_coverAllBoundaryCases() {
        val target160 = BigDecimal("160")

        // 質押：已達目標 -> 0
        assertEquals(
            0,
            BigDecimal.ZERO.compareTo(
                UnifiedStressTestUseCase.calculatePledgeRepaymentToTarget(
                    outstandingPrincipal = BigDecimal("500000"),
                    collateralMarketValue = BigDecimal("800000"),
                    targetRatioPercent = target160,
                ),
            ),
        )
        // 質押：未達目標 (500,000 - 640,000 / 1.6 = 100,000)
        assertEquals(
            0,
            BigDecimal("100000").compareTo(
                UnifiedStressTestUseCase.calculatePledgeRepaymentToTarget(
                    outstandingPrincipal = BigDecimal("500000"),
                    collateralMarketValue = BigDecimal("640000"),
                    targetRatioPercent = target160,
                ),
            ),
        )
        // 質押：擔保品歸零 -> 需還全部本金
        assertEquals(
            0,
            BigDecimal("500000").compareTo(
                UnifiedStressTestUseCase.calculatePledgeRepaymentToTarget(
                    outstandingPrincipal = BigDecimal("500000"),
                    collateralMarketValue = BigDecimal.ZERO,
                    targetRatioPercent = target160,
                ),
            ),
        )

        // 融資：已達目標 -> 0, needsShortCover = false
        val safeMargin = UnifiedStressTestUseCase.calculateMarginRepaymentToTarget(
            marginLoanOutstanding = BigDecimal("60000"),
            marginCollateralMarketValue = BigDecimal("100000"),
            shortCollateralReceivable = BigDecimal.ZERO,
            shortMarketValue = BigDecimal.ZERO,
            targetRatioPercent = target160,
        )
        assertEquals(0, BigDecimal.ZERO.compareTo(safeMargin.requiredMarginRepayment))
        assertFalse(safeMargin.needsShortCover)

        // 融資：介於 0..融資金額之間 (60,000 + 0 - 80,000 / 1.6 = 10,000)
        val partialMargin = UnifiedStressTestUseCase.calculateMarginRepaymentToTarget(
            marginLoanOutstanding = BigDecimal("60000"),
            marginCollateralMarketValue = BigDecimal("80000"),
            shortCollateralReceivable = BigDecimal.ZERO,
            shortMarketValue = BigDecimal.ZERO,
            targetRatioPercent = target160,
        )
        assertEquals(0, BigDecimal("10000").compareTo(partialMargin.requiredMarginRepayment))
        assertFalse(partialMargin.needsShortCover)

        // 融資：混合部位且還清融資 60,000 後仍達不到 160%（空單市值 100,000，總擔保 150,000 -> 150,000 / 100,000 = 150% < 160%）-> 需回補融券
        val shortCoverCase = UnifiedStressTestUseCase.calculateMarginRepaymentToTarget(
            marginLoanOutstanding = BigDecimal("60000"),
            marginCollateralMarketValue = BigDecimal("50000"),
            shortCollateralReceivable = BigDecimal("100000"),
            shortMarketValue = BigDecimal("100000"),
            targetRatioPercent = target160,
        )
        assertEquals(0, BigDecimal("60000").compareTo(shortCoverCase.requiredMarginRepayment))
        assertTrue(shortCoverCase.needsShortCover)

        // 融資：還清融資剛好等於目標（空單市值 100,000，總擔保 160,000 -> 160,000 / 100,000 = 160.00%）-> 不需回補融券
        val exactBoundary = UnifiedStressTestUseCase.calculateMarginRepaymentToTarget(
            marginLoanOutstanding = BigDecimal("60000"),
            marginCollateralMarketValue = BigDecimal("60000"),
            shortCollateralReceivable = BigDecimal("100000"),
            shortMarketValue = BigDecimal("100000"),
            targetRatioPercent = target160,
        )
        assertEquals(0, BigDecimal("60000").compareTo(exactBoundary.requiredMarginRepayment))
        assertFalse(exactBoundary.needsShortCover)
    }

    private fun dummyMetrics(
        marginLoan: BigDecimal,
        marginMv: BigDecimal,
        ratio: BigDecimal?,
        missingQuotes: List<String> = emptyList(),
    ) = AccountMetrics(
        accountPresentValue = BigDecimal("100000"),
        investedCapital = BigDecimal("100000"),
        totalReturnRatePercent = BigDecimal.ZERO,
        cashBalance = BigDecimal("20000"),
        stockMarketValue = marginMv,
        annualizedReturnXirrPercent = BigDecimal.ZERO,
        unrealizedPnl = BigDecimal.ZERO,
        realizedPnl = BigDecimal.ZERO,
        receivedCashDividend = BigDecimal.ZERO,
        withdrawableProfit = BigDecimal.ZERO,
        withdrawnProfit = BigDecimal.ZERO,
        marginLoanOutstanding = marginLoan,
        marginCollateralMarketValue = marginMv,
        maintenanceRatioPercent = ratio,
        missingQuoteSymbols = missingQuotes,
    )
}
