package tw.com.investlife

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import tw.com.investlife.domain.analytics.PortfolioDiagnosticsUseCase
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanAmortization
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.NoOpSnapshotRebuildScheduler
import tw.com.investlife.domain.usecase.CreditLoanSchedulePeriod
import tw.com.investlife.domain.usecase.CreditLoanScheduleCalculator
import tw.com.investlife.domain.usecase.DeleteCreditLoanUseCase
import tw.com.investlife.ui.credit.CreditLoanViewModel
import java.math.BigDecimal
import java.time.LocalDate

/** 提前還本後的應繳金額。貸款 1,200,000、年利率 3%、60 期，月付金 21,562，第 1 期利息 3,000、繳款日 2026-02-05 */
@OptIn(ExperimentalCoroutinesApi::class)
class CreditLoanPrepaymentTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setupDispatcher() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDownDispatcher() {
        Dispatchers.resetMain()
    }

    private val calculator = CreditLoanScheduleCalculator()
    private val loan = CreditLoan(
        id = 10L,
        name = "信貸",
        bank = "富邦",
        principal = BigDecimal("1200000"),
        startDate = LocalDate.of(2026, 1, 5),
        termMonths = 60,
        paymentDay = 5,
    )
    private val tiers = listOf(CreditLoanRateTier(loanId = 10L, fromPeriod = 1, annualRate = BigDecimal("0.03")))
    private val schedule = calculator.generateSchedule(loan, tiers)

    @Test
    fun equalPayment_keepsMonthlyPaymentAndPaysMorePrincipal() {
        // 期初就已提前還本 600,000：利息 1,500，其餘 20,062 還本
        val payable = nextPayable(prepayment(LocalDate.of(2026, 1, 5)))
        assertAmounts(principal = "20062", interest = "1500", payable)
        assertMoney("21562", payable.scheduledPayment)
        assertMoney("579938", payable.endingBalance)
    }

    @Test
    fun equalPrincipalAndGracePeriod_keepScheduledPrincipal() {
        val equalPrincipal = loan.copy(amortization = CreditLoanAmortization.EQUAL_PRINCIPAL)
        assertAmounts(
            principal = "20000",
            interest = "1500",
            nextPayable(prepayment(LocalDate.of(2026, 1, 5)), loan = equalPrincipal),
        )
        val withGrace = loan.copy(gracePeriodMonths = 6)
        assertAmounts(
            principal = "0",
            interest = "1500",
            nextPayable(prepayment(LocalDate.of(2026, 1, 5)), loan = withGrace),
        )
    }

    @Test
    fun prepaymentWithinPeriod_accruesInterestUntilItIsPaid() {
        // 2/3 還本：600,000 在 31 天中仍計息 29 天，(600,000 + 600,000 × 29/31) × 0.25% = 2,903
        assertAmounts(principal = "18659", interest = "2903", nextPayable(prepayment(LocalDate.of(2026, 2, 3))))
        // 繳款日當天還本，整期利息不變
        assertAmounts(principal = "18562", interest = "3000", nextPayable(prepayment(LocalDate.of(2026, 2, 5))))
        // 還本時已一併繳息，該部分不再計息
        val settled = prepayment(LocalDate.of(2026, 2, 3)).copy(interest = BigDecimal("1430"))
        assertAmounts(principal = "20062", interest = "1500", nextPayable(settled))
        // 下期繳款日之後才還的本金不影響這一期
        assertEquals(schedule.first(), nextPayable(prepayment(LocalDate.of(2026, 2, 20))))
    }

    @Test
    fun lastPayment_isCappedAtOutstandingPrincipal() {
        assertAmounts(principal = "4000", interest = "10", nextPayable(prepayment(LocalDate.of(2026, 1, 5), "1196000")))
        val repaid = nextPayable(prepayment(LocalDate.of(2026, 1, 5), "1200000"))
        assertAmounts(principal = "0", interest = "0", repaid)
        assertMoney("0", repaid.scheduledPayment)
    }

    @Test
    fun amounts_neverExceedWhatIsLeftAfterAllRecordedPayments() {
        // 第 1 期拖到第 2 期繳款日之後才還，剩餘 30,000 − 21,487 = 8,513
        val latePayment = CreditLoanPayment(
            loanId = 10L,
            periodNo = 1,
            paidDate = LocalDate.of(2026, 3, 10),
            principal = BigDecimal("21487"),
            interest = BigDecimal("75"),
        )
        val capped = nextPayable(prepayment(LocalDate.of(2026, 1, 5), "1170000"), latePayment)
        assertAmounts(principal = "8513", interest = "75", capped)
        assertMoney("8588", capped.scheduledPayment)
        assertMoney("0", capped.endingBalance)

        // 已全部結清，不論結清日在繳款日之前或之後
        for (payoffDate in listOf(LocalDate.of(2026, 2, 3), LocalDate.of(2026, 2, 20))) {
            assertAmounts(principal = "0", interest = "0", nextPayable(prepayment(payoffDate, "1200000")))
        }
    }

    @Test
    fun prepaymentOnPeriodStart_accruesNoInterestForShortOrMonthEndPeriods() {
        // 撥款日 1/25、每月 5 日繳款：撥款日當天還本
        val shortFirstPeriod = loan.copy(startDate = LocalDate.of(2026, 1, 25))
        assertMoney(
            "1500",
            nextPayable(prepayment(LocalDate.of(2026, 1, 25)), loan = shortFirstPeriod).scheduledInterest,
        )
        // 每月 31 日繳款：1/31 繳第 1 期並還本，第 2 期（2/28）只以剩餘 581,438 計息
        val monthEnd = loan.copy(startDate = LocalDate.of(2025, 12, 31), paymentDay = 31)
        val firstPeriod = calculator.generateSchedule(monthEnd, tiers).first()
        assertMoney(
            "1454",
            nextPayable(payment(firstPeriod), prepayment(LocalDate.of(2026, 1, 31)), loan = monthEnd).scheduledInterest,
        )
    }

    @Test
    fun withoutPrepayment_usesScheduledAmounts() {
        assertEquals(schedule[0], nextPayable())
        assertEquals(schedule[1], nextPayable(payment(schedule[0])))
        // 漏記第 1 期還款：帳上本金較高，仍沿用表定金額
        assertEquals(schedule[1], nextPayable(payment(schedule[0]).copy(principal = BigDecimal.ZERO)))
    }

    @Test
    fun diagnostics_monthlyOutflowFollowsOutstandingPrincipalAndSkipsPaidPeriod() {
        val asOf = LocalDate.of(2026, 1, 25)
        val prepaid = prepayment(LocalDate.of(2026, 1, 20))
        assertDebtCost(annualInterest = "36000", monthlyOutflow = "21562", asOf, payments = emptyList())
        assertDebtCost(annualInterest = "18000", monthlyOutflow = "21562", asOf, payments = listOf(prepaid))

        // 第 1 期提早繳清後改看第 2 期，月付金不變
        val paidEarly = payment(schedule[0]).copy(paidDate = LocalDate.of(2026, 1, 24))
        val secondInterest = schedule[1].scheduledInterest.multiply(BigDecimal("12")).toPlainString()
        assertDebtCost(annualInterest = secondInterest, monthlyOutflow = "21562", asOf, payments = listOf(paidEarly))
    }

    @Test
    fun paymentForm_prefillsAmountsAfterPrepayment() = runTest(testDispatcher) {
        val creditRepo = FakeCreditLoanRepository()
        creditRepo.saveLoanWithTiers(loan, tiers)
        creditRepo.upsertPayment(prepayment(LocalDate.of(2026, 1, 5)))
        val store = InMemoryLedgerStore()
        val runner = FakeDatabaseTransactionRunner(store)
        val recurringRepo = FakeRecurringScheduleRepository()
        val viewModel = CreditLoanViewModel(
            creditLoanRepository = creditRepo,
            accountRepository = FakeAccountRepository(store),
            userPreferencesRepository = FakeUserPreferencesRepository(),
            scheduleCalculator = calculator,
            transactionRunner = runner,
            snapshotInvalidator = NoOpSnapshotInvalidator,
            snapshotRebuildScheduler = NoOpSnapshotRebuildScheduler,
            recurringScheduleRepository = recurringRepo,
            deleteCreditLoanUseCase = DeleteCreditLoanUseCase(creditRepo, recurringRepo, runner),
        )

        val card = viewModel.uiState.first { !it.isLoading }.loans.single()
        viewModel.viewModelScope.coroutineContext.job.cancelAndJoin()

        assertEquals(1, card.nextPeriod?.periodNo)
        assertAmounts(principal = "20062", interest = "1500", card.nextPeriod!!)
    }

    private fun prepayment(date: LocalDate, principal: String = "600000") =
        CreditLoanPayment(loanId = 10L, paidDate = date, principal = BigDecimal(principal))

    private fun payment(period: CreditLoanSchedulePeriod) = CreditLoanPayment(
        loanId = 10L,
        periodNo = period.periodNo,
        paidDate = period.dueDate,
        principal = period.scheduledPrincipal,
        interest = period.scheduledInterest,
    )

    private fun nextPayable(vararg payments: CreditLoanPayment, loan: CreditLoan = this.loan): CreditLoanSchedulePeriod =
        calculator.nextPayablePeriod(loan, calculator.generateSchedule(loan, tiers), payments.toList())!!

    private fun assertDebtCost(
        annualInterest: String,
        monthlyOutflow: String,
        asOf: LocalDate,
        payments: List<CreditLoanPayment>,
    ) {
        val facts = PortfolioDiagnosticsUseCase()(
            asOfDate = asOf,
            accountMetrics = emptyList(),
            pledgeSummaries = emptyList(),
            dividends = emptyList(),
            matches = emptyList(),
            creditLoans = listOf(loan),
            creditRateTiers = tiers,
            creditPayments = payments,
            includeUnassignedCreditLoans = true,
            incomeCoverageBasis = IncomeCoverageBasis.PRINCIPAL_AND_INTEREST,
        )
        assertMoney(annualInterest, facts.estimatedAnnualInterest)
        assertMoney(monthlyOutflow, facts.estimatedMonthlyDebtOutflow)
    }

    private fun assertAmounts(principal: String, interest: String, actual: CreditLoanSchedulePeriod) {
        assertMoney(interest, actual.scheduledInterest)
        assertMoney(principal, actual.scheduledPrincipal)
    }

    private fun assertMoney(expected: String, actual: BigDecimal) =
        assertEquals(BigDecimal(expected).stripTrailingZeros(), actual.stripTrailingZeros())
}
