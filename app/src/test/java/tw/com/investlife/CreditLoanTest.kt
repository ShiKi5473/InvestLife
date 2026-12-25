package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.analytics.DiagnosticCode
import tw.com.investlife.domain.analytics.DiagnosticSeverity
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.analytics.PortfolioDiagnosticsUseCase
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanAmortization
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.domain.usecase.AccountLedgerData
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.CreditLoanScheduleCalculator
import tw.com.investlife.domain.usecase.ExternalCashFlowBuilder
import java.math.BigDecimal
import java.time.LocalDate

class CreditLoanTest {

    private val calculator = CreditLoanScheduleCalculator()

    // ---------- 1. 攤還表計算測試 ----------

    @Test
    fun schedule_equalPayment_absorbsRoundingTailInFinalPeriod() {
        val loan = CreditLoan(
            id = 1L,
            name = "台新信貸",
            bank = "台新銀行",
            principal = BigDecimal("600000"),
            startDate = LocalDate.of(2026, 1, 15),
            termMonths = 36,
            paymentDay = 15,
            amortization = CreditLoanAmortization.EQUAL_PAYMENT,
        )
        val schedule = calculator.generateSchedule(
            loan = loan,
            rateTiers = listOf(CreditLoanRateTier(loanId = 1L, fromPeriod = 1, annualRate = BigDecimal("0.025"))),
        )

        assertEquals(36, schedule.size)
        assertEquals(0, loan.principal.compareTo(schedule.sumOf { it.scheduledPrincipal }))
        assertEquals(0, BigDecimal.ZERO.compareTo(schedule.last().endingBalance))
        // 前幾期月付金應大致穩定（約 17,317 元左右）
        assertTrue(schedule[0].scheduledPayment > BigDecimal("17000"))
        assertTrue(schedule[0].scheduledInterest > schedule[1].scheduledInterest)
    }

    @Test
    fun schedule_equalPrincipal_keepsConstantPrincipalExceptFinalTail() {
        val loan = CreditLoan(
            id = 2L,
            name = "玉山信貸",
            bank = "玉山銀行",
            principal = BigDecimal("100000"),
            startDate = LocalDate.of(2026, 1, 10),
            termMonths = 12,
            paymentDay = 10,
            amortization = CreditLoanAmortization.EQUAL_PRINCIPAL,
        )
        val schedule = calculator.generateSchedule(
            loan = loan,
            rateTiers = listOf(CreditLoanRateTier(loanId = 2L, fromPeriod = 1, annualRate = BigDecimal("0.03"))),
        )

        assertEquals(12, schedule.size)
        // 100000 / 12 ≈ 8333，最後一期吸收尾差 4 元 = 8337
        assertEquals(0, BigDecimal("8333").compareTo(schedule[0].scheduledPrincipal))
        assertEquals(0, BigDecimal("8337").compareTo(schedule.last().scheduledPrincipal))
        assertEquals(0, loan.principal.compareTo(schedule.sumOf { it.scheduledPrincipal }))
    }

    @Test
    fun schedule_gracePeriodAndRateStepUp_recalculatesMonthlyPaymentAtTierBoundary() {
        val loan = CreditLoan(
            id = 3L,
            name = "階梯寬限",
            bank = "永豐銀行",
            principal = BigDecimal("240000"),
            startDate = LocalDate.of(2026, 1, 5),
            termMonths = 24,
            paymentDay = 5,
            amortization = CreditLoanAmortization.EQUAL_PAYMENT,
            gracePeriodMonths = 3,
        )
        val tiers = listOf(
            CreditLoanRateTier(loanId = 3L, fromPeriod = 1, annualRate = BigDecimal("0.02")),
            CreditLoanRateTier(loanId = 3L, fromPeriod = 13, annualRate = BigDecimal("0.04")),
        )
        val schedule = calculator.generateSchedule(loan, tiers)

        // 前 3 期為寬限期：表定本金 0，剩餘本金不變
        for (i in 0 until 3) {
            assertTrue(schedule[i].isGracePeriod)
            assertEquals(0, BigDecimal.ZERO.compareTo(schedule[i].scheduledPrincipal))
            assertEquals(0, BigDecimal("240000").compareTo(schedule[i].endingBalance))
        }
        // 第 4 期開始還本；第 13 期升息重算後月付金高於第 4 期
        assertTrue(!schedule[3].isGracePeriod)
        assertTrue(schedule[3].scheduledPrincipal.signum() > 0)
        assertTrue(schedule[12].scheduledPayment > schedule[3].scheduledPayment)
        assertEquals(0, loan.principal.compareTo(schedule.sumOf { it.scheduledPrincipal }))
        assertEquals(0, BigDecimal.ZERO.compareTo(schedule.last().endingBalance))
    }

    @Test
    fun outstandingPrincipal_usesActualPaymentsRatherThanSchedule() {
        val loan = CreditLoan(
            id = 4L,
            name = "提前還本",
            bank = "中信銀行",
            principal = BigDecimal("500000"),
            startDate = LocalDate.of(2026, 1, 10),
            termMonths = 60,
            paymentDay = 10,
        )
        val payments = listOf(
            CreditLoanPayment(
                id = 1L,
                loanId = 4L,
                paidDate = LocalDate.of(2026, 2, 10),
                principal = BigDecimal("50000"),
                interest = BigDecimal("1000"),
            ),
        )
        assertEquals(
            0,
            BigDecimal.ZERO.compareTo(calculator.outstandingPrincipal(loan, payments, LocalDate.of(2026, 1, 9))),
        )
        assertEquals(
            0,
            BigDecimal("500000").compareTo(calculator.outstandingPrincipal(loan, payments, LocalDate.of(2026, 1, 10))),
        )
        assertEquals(
            0,
            BigDecimal("450000").compareTo(calculator.outstandingPrincipal(loan, payments, LocalDate.of(2026, 2, 10))),
        )
    }

    @Test
    fun payablePeriod_afterPrepayment_chargesInterestOnOutstandingPrincipal() {
        val loan = CreditLoan(
            id = 5L,
            name = "提前還本",
            bank = "中信銀行",
            principal = BigDecimal("1200000"),
            startDate = LocalDate.of(2026, 1, 10),
            termMonths = 60,
            paymentDay = 10,
        )
        val first = calculator.generateSchedule(
            loan = loan,
            rateTiers = listOf(CreditLoanRateTier(loanId = 5L, fromPeriod = 1, annualRate = BigDecimal("0.03"))),
        ).first()
        assertEquals(0, BigDecimal("3000").compareTo(first.scheduledInterest))

        // 提前還本 600,000：600,000 × 3% ÷ 12 = 1,500，表定本金不變
        val halved = calculator.payablePeriod(first, outstandingPrincipal = BigDecimal("600000"))
        assertEquals(0, BigDecimal("1500").compareTo(halved.scheduledInterest))
        assertEquals(0, first.scheduledPrincipal.compareTo(halved.scheduledPrincipal))
        assertEquals(0, halved.scheduledPrincipal.add(BigDecimal("1500")).compareTo(halved.scheduledPayment))
        assertEquals(0, BigDecimal("600000").subtract(first.scheduledPrincipal).compareTo(halved.endingBalance))

        // 剩餘本金少於表定本金時只還剩餘的部分；已還清則不再有應繳金額
        val last = calculator.payablePeriod(first, outstandingPrincipal = BigDecimal("4000"))
        assertEquals(0, BigDecimal("4000").compareTo(last.scheduledPrincipal))
        assertEquals(0, BigDecimal("10").compareTo(last.scheduledInterest))
        assertEquals(0, BigDecimal.ZERO.compareTo(last.endingBalance))
        assertEquals(0, BigDecimal.ZERO.compareTo(calculator.payablePeriod(first, BigDecimal.ZERO).scheduledPayment))

        // 沒有提前還本，或漏記還款使帳上本金較高時，沿用表定金額
        assertEquals(first, calculator.payablePeriod(first, outstandingPrincipal = loan.principal))
        val second = calculator.generateSchedule(
            loan = loan,
            rateTiers = listOf(CreditLoanRateTier(loanId = 5L, fromPeriod = 1, annualRate = BigDecimal("0.03"))),
        )[1]
        assertEquals(second, calculator.payablePeriod(second, outstandingPrincipal = loan.principal))
    }

    // ---------- 2. 帳務整合與 D4 決策測試 ----------

    @Test
    fun accounting_depositedLoan_noReturnJumpOnStartDay_andExternalVsAccountCashPayments() {
        val store = InMemoryLedgerStore()
        val applySplit = ApplyStockSplitUseCase()
        val useCase = CalculateAccountMetricsUseCase(
            accountRepository = FakeAccountRepository(store),
            cashFlowRepository = FakeCashFlowRepository(store),
            transactionRepository = FakeTransactionRepository(store),
            inventoryLotRepository = FakeInventoryLotRepository(store),
            dividendRepository = FakeDividendRepository(store),
            stockSplitRepository = FakeStockSplitRepository(store),
            userPreferencesRepository = FakeUserPreferencesRepository(),
            applyStockSplitUseCase = applySplit,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            allocateDividendUseCase = AllocateDividendUseCase(applySplit),
        )

        val dInit = LocalDate.of(2026, 1, 1)
        val dLoan = LocalDate.of(2026, 1, 15)
        val dAccPay = LocalDate.of(2026, 2, 15)
        val dExtPay = LocalDate.of(2026, 3, 15)

        val account = Account(
            id = 1L,
            name = "國泰證券",
            initialCapital = BigDecimal("1000000"),
            initialDate = dInit,
        )
        val loanNoFee = CreditLoan(
            id = 10L,
            name = "低利信貸",
            bank = "將來銀行",
            principal = BigDecimal("500000"),
            originationFee = BigDecimal.ZERO,
            feeDeductedFromProceeds = true,
            startDate = dLoan,
            termMonths = 36,
            paymentDay = 15,
            depositAccountId = 1L,
        )

        // 撥款當天：現金 1,500,000、負債 500,000、淨資產維持 1,000,000、報酬率與 XIRR 為 0
        val onStart = useCase.calculate(
            account = account,
            data = AccountLedgerData(
                cashFlows = emptyList(),
                transactions = emptyList(),
                openLots = emptyList(),
                dividends = emptyList(),
                splits = emptyList(),
                creditLoans = listOf(loanNoFee),
                creditPayments = emptyList(),
            ),
            currentPrices = emptyMap(),
            valuationDate = dLoan,
        )
        assertEquals(0, BigDecimal("1500000").compareTo(onStart.cashBalance))
        assertEquals(0, BigDecimal("500000").compareTo(onStart.creditLoanOutstanding))
        assertEquals(0, BigDecimal("500000").compareTo(onStart.totalLiabilities))
        assertEquals(0, BigDecimal("1000000").compareTo(onStart.netAssetValue))
        assertEquals(0, BigDecimal("1000000").compareTo(onStart.investedCapital))
        assertEquals(0, BigDecimal.ZERO.compareTo(onStart.totalReturnRatePercent))

        // 帳戶現金還款 vs 外部資金還款對外部現金流的差異
        val payAcc = CreditLoanPayment(
            id = 1L,
            loanId = 10L,
            paidDate = dAccPay,
            principal = BigDecimal("10000"),
            interest = BigDecimal("1000"),
            penalty = BigDecimal.ZERO,
            fee = BigDecimal("100"),
            fundSource = CreditLoanFundSource.ACCOUNT_CASH,
        )
        val payExt = CreditLoanPayment(
            id = 2L,
            loanId = 10L,
            paidDate = dExtPay,
            principal = BigDecimal("20000"),
            interest = BigDecimal("950"),
            fundSource = CreditLoanFundSource.EXTERNAL_FUNDS,
        )
        val flows = ExternalCashFlowBuilder.buildForAccount(
            account = account,
            cashFlows = emptyList(),
            pledgeEvents = emptyList(),
            creditLoans = listOf(loanNoFee),
            creditPayments = listOf(payAcc, payExt),
        )
        // 期初本金 -1,000,000 + EXTERNAL_FUNDS 還本 -20,000（不含 ACCOUNT_CASH、不含撥款、不含利息費用）
        assertEquals(2, flows.size)
        assertEquals(0, BigDecimal("-20000").compareTo(flows[1].investorSignedAmount))

        val afterPayments = useCase.calculate(
            account = account,
            data = AccountLedgerData(
                cashFlows = emptyList(),
                transactions = emptyList(),
                openLots = emptyList(),
                dividends = emptyList(),
                splits = emptyList(),
                creditLoans = listOf(loanNoFee),
                creditPayments = listOf(payAcc, payExt),
            ),
            currentPrices = emptyMap(),
            valuationDate = dExtPay,
        )
        // cash = 1,000,000 + 500,000 - (10,000 + 1,000 + 100) = 1,488,900
        assertEquals(0, BigDecimal("1488900").compareTo(afterPayments.cashBalance))
        // outstanding = 500,000 - 10,000 - 20,000 = 470,000
        assertEquals(0, BigDecimal("470000").compareTo(afterPayments.creditLoanOutstanding))
        // interest & fees = 1,000 + 100 + 950 = 2,050
        assertEquals(0, BigDecimal("2050").compareTo(afterPayments.creditInterestPaid))
    }

    @Test
    fun accounting_unassignedLoan_excludedFromAccountAndDeductedOnlyInGlobalDiagnostics() = runTest {
        val asOf = LocalDate.of(2026, 6, 1)
        val account = Account(id = 1L, name = "證券戶", initialCapital = BigDecimal("1000000"), initialDate = LocalDate.of(2026, 1, 1))
        val metrics = tw.com.investlife.domain.model.AccountMetrics(
            accountPresentValue = BigDecimal("1200000"),
            investedCapital = BigDecimal("1000000"),
            totalReturnRatePercent = BigDecimal("20.00"),
            cashBalance = BigDecimal("200000"),
            stockMarketValue = BigDecimal("1000000"),
            annualizedReturnXirrPercent = BigDecimal("20.00"),
            unrealizedPnl = BigDecimal("200000"),
            realizedPnl = BigDecimal.ZERO,
            receivedCashDividend = BigDecimal.ZERO,
            withdrawableProfit = BigDecimal.ZERO,
            withdrawnProfit = BigDecimal.ZERO,
            netAssetValue = BigDecimal("1200000"),
        )
        val unassigned = CreditLoan(
            id = 99L,
            name = "未指定帳戶信貸",
            bank = "連線銀行",
            principal = BigDecimal("400000"),
            startDate = LocalDate.of(2026, 2, 1),
            termMonths = 48,
            paymentDay = 1,
            depositAccountId = null,
        )
        val diagnostics = PortfolioDiagnosticsUseCase()
        val facts = diagnostics(
            asOfDate = asOf,
            accountMetrics = listOf(account to metrics),
            pledgeSummaries = emptyList(),
            dividends = emptyList(),
            matches = emptyList(),
            creditLoans = listOf(unassigned),
            creditRateTiers = listOf(CreditLoanRateTier(loanId = 99L, fromPeriod = 1, annualRate = BigDecimal("0.025"))),
            creditPayments = emptyList(),
            includeUnassignedCreditLoans = true,
        )

        // 全資產總淨資產扣除未指定信貸（1,200,000 - 400,000 = 800,000），但投資報酬率維持 +20.00%（不失真）
        assertEquals(0, BigDecimal("800000").compareTo(facts.netAssetValue))
        assertEquals(0, BigDecimal("400000").compareTo(facts.totalLiabilities))
        assertEquals(0, BigDecimal("20.00").compareTo(facts.totalReturnRatePercent!!))
    }

    // ---------- 3. 健檢三條新規則測試 ----------

    @Test
    fun diagnostics_incomeCoverageBasis_andRunway_andNegativeCarry() {
        val asOf = LocalDate.of(2026, 6, 30)
        val account = Account(
            id = 1L,
            name = "主力戶",
            initialCapital = BigDecimal("1000000"),
            initialDate = LocalDate.of(2025, 1, 1),
        )
        val metrics = tw.com.investlife.domain.model.AccountMetrics(
            accountPresentValue = BigDecimal("1040000"),
            investedCapital = BigDecimal("1000000"),
            totalReturnRatePercent = BigDecimal("4.00"),
            cashBalance = BigDecimal("60000"),
            stockMarketValue = BigDecimal("980000"),
            annualizedReturnXirrPercent = BigDecimal("4.00"),
            unrealizedPnl = BigDecimal("40000"),
            realizedPnl = BigDecimal.ZERO,
            receivedCashDividend = BigDecimal("36000"),
            withdrawableProfit = BigDecimal.ZERO,
            withdrawnProfit = BigDecimal.ZERO,
            netAssetValue = BigDecimal("1040000"),
        )
        val creditLoan = CreditLoan(
            id = 1L,
            name = "信貸",
            bank = "國泰世華",
            principal = BigDecimal("240000"),
            startDate = LocalDate.of(2026, 1, 1),
            termMonths = 12,
            paymentDay = 15,
            amortization = CreditLoanAmortization.EQUAL_PRINCIPAL,
            depositAccountId = null,
        )
        // 年利率 5%（第 1 期月息 1000，本金 20000，共 21000/月）
        val tiers = listOf(CreditLoanRateTier(loanId = 1L, fromPeriod = 1, annualRate = BigDecimal("0.05")))
        val ttmDiv = listOf(
            Dividend(
                id = 1L,
                accountId = 1L,
                stockSymbol = "0056",
                exDate = LocalDate.of(2026, 4, 1),
                payDate = LocalDate.of(2026, 5, 1),
                cashPerShare = BigDecimal("1"),
                stockPerShare = BigDecimal.ZERO,
                heldShares = BigDecimal("36000"),
                nhiFee = BigDecimal.ZERO,
                remittanceFee = BigDecimal.ZERO,
                netCash = BigDecimal("36000"), // 月均股息 = 3000
            ),
        )
        // 建立 >= 20 個近 12 個月快照點使 TWR ≈ +2.0%（低於 5% APR，觸發負利差 WARNING）
        val snapshots = (0 until 21).map { idx ->
            val d = asOf.minusDays((20 - idx).toLong() * 5L)
            val nav = if (idx == 0) BigDecimal("1000000") else BigDecimal("1020000")
            DailySnapshot(
                date = d,
                accountId = 1L,
                totalMarketValue = nav,
                totalCost = BigDecimal("1000000"),
                cashBalance = BigDecimal("60000"),
                netAssetValue = nav,
                totalLiabilities = BigDecimal.ZERO,
            )
        }

        val diagnostics = PortfolioDiagnosticsUseCase()

        // 1) 僅利息口徑：月股息 3000 / 月息 ~500..1000 -> 高覆蓋倍數 GOOD
        val interestOnlyFacts = diagnostics(
            asOfDate = asOf,
            accountMetrics = listOf(account to metrics),
            pledgeSummaries = emptyList(),
            dividends = ttmDiv,
            matches = emptyList(),
            snapshots = snapshots,
            thresholds = DiagnosticThresholds(negativeCarryEnabled = true),
            creditLoans = listOf(creditLoan),
            creditRateTiers = tiers,
            creditPayments = emptyList(),
            incomeCoverageBasis = IncomeCoverageBasis.INTEREST_ONLY,
        )
        assertNotNull(interestOnlyFacts.incomeCoverageRatio)
        assertTrue(interestOnlyFacts.incomeCoverageRatio!! > BigDecimal("2"))

        // 2) 含本金口徑：月股息 3000 / 月繳 > 20500 -> 低覆蓋倍數 DANGER
        //    Runway：60000 / >20500 ≈ 2.9 個月 (< 3 個月 -> DANGER)
        //    Negative Carry：TWR 2.00% - APR 5.00% = -3.00% < 0% -> WARNING
        val fullBasisFacts = diagnostics(
            asOfDate = asOf,
            accountMetrics = listOf(account to metrics),
            pledgeSummaries = emptyList(),
            dividends = ttmDiv,
            matches = emptyList(),
            snapshots = snapshots,
            thresholds = DiagnosticThresholds(negativeCarryEnabled = true),
            creditLoans = listOf(creditLoan),
            creditRateTiers = tiers,
            creditPayments = emptyList(),
            incomeCoverageBasis = IncomeCoverageBasis.PRINCIPAL_AND_INTEREST,
        )
        assertNotNull(fullBasisFacts.incomeCoverageRatio)
        assertTrue(fullBasisFacts.incomeCoverageRatio!! < BigDecimal.ONE)
        val coverageFinding = fullBasisFacts.findings.first { it.code == DiagnosticCode.INCOME_COVERAGE }
        assertEquals(DiagnosticSeverity.DANGER, coverageFinding.severity)

        val runwayFinding = fullBasisFacts.findings.firstOrNull { it.code == DiagnosticCode.RUNWAY }
        assertNotNull(runwayFinding)
        assertEquals(DiagnosticSeverity.DANGER, runwayFinding!!.severity)

        assertEquals(0, BigDecimal("2.00").compareTo(fullBasisFacts.twr12MonthPercent!!))
        assertEquals(0, BigDecimal("5.00").compareTo(fullBasisFacts.weightedDebtAprPercent!!))
        val negCarryFinding = fullBasisFacts.findings.firstOrNull { it.code == DiagnosticCode.NEGATIVE_CARRY }
        assertNotNull(negCarryFinding)
        assertEquals(DiagnosticSeverity.WARNING, negCarryFinding!!.severity)

        // 關閉負利差開關後，不再發出 NEGATIVE_CARRY 判定
        val disabledNegCarry = diagnostics(
            asOfDate = asOf,
            accountMetrics = listOf(account to metrics),
            pledgeSummaries = emptyList(),
            dividends = ttmDiv,
            matches = emptyList(),
            snapshots = snapshots,
            thresholds = DiagnosticThresholds(negativeCarryEnabled = false),
            creditLoans = listOf(creditLoan),
            creditRateTiers = tiers,
            creditPayments = emptyList(),
        )
        assertNull(disabledNegCarry.findings.firstOrNull { it.code == DiagnosticCode.NEGATIVE_CARRY })
    }
}
