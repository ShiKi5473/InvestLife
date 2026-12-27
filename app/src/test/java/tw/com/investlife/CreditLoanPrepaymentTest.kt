package tw.com.investlife

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tw.com.investlife.domain.analytics.PortfolioDiagnosticsUseCase
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanAmortization
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanPrepaymentMode
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.NoOpSnapshotRebuildScheduler
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.usecase.CreditLoanScheduleCalculator
import tw.com.investlife.domain.usecase.CreditLoanSchedulePeriod
import tw.com.investlife.domain.usecase.DeleteCreditLoanUseCase
import tw.com.investlife.ui.credit.CreditLoanViewModel
import java.math.BigDecimal
import java.time.LocalDate

/** 提前還本後的應繳金額。貸款 1,200,000、年利率 3%、60 期，月付金 21,562，第 1 期利息 3,000、繳款日 2026-02-05 */
@OptIn(ExperimentalCoroutinesApi::class)
class CreditLoanPrepaymentTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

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
    fun reducePayment_recalculatesOnceAndKeepsTheTerm() {
        val reduce = loan.copy(prepaymentMode = CreditLoanPrepaymentMode.REDUCE_PAYMENT)
        // 600,000、3%、60 期重算後月付金 10,781
        val first = nextPayable(prepayment(LocalDate.of(2026, 1, 5)), loan = reduce)
        assertAmounts(principal = "9281", interest = "1500", first)

        val remaining = remaining(prepayment(LocalDate.of(2026, 1, 5)), loan = reduce)
        assertEquals(60, remaining.size)
        assertTrue(remaining.dropLast(1).all { it.scheduledPayment.compareTo(BigDecimal("10781")) == 0 })
        assertMoney("600000", remaining.sumOf { it.scheduledPrincipal })
        assertMoney("0", remaining.last().endingBalance)

        // 已繳過重算後的月付金，下一期金額不變；再次還本才重算（餘額 490,719、59 期）
        val paidFirst = payment(first)
        val second = nextPayable(prepayment(LocalDate.of(2026, 1, 5)), paidFirst, loan = reduce)
        assertMoney("10781", second.scheduledPayment)
        val again = nextPayable(
            prepayment(LocalDate.of(2026, 1, 5)),
            paidFirst,
            prepayment(LocalDate.of(2026, 2, 5), "100000"),
            loan = reduce,
        )
        assertMoney(
            calculator.calculateEqualPaymentAmount(BigDecimal("490719"), BigDecimal("0.0025"), 59).toPlainString(),
            again.scheduledPayment,
        )
    }

    @Test
    fun reducePayment_chargesAccruedInterestOnTopOfTheNewPayment() {
        val reduce = loan.copy(prepaymentMode = CreditLoanPrepaymentMode.REDUCE_PAYMENT)
        // 2/4 還掉大部分本金：剩 10,000，月付金約 180，還本前的利息 1,190,000 × 30/31 × 0.25% 另計
        val payable = nextPayable(prepayment(LocalDate.of(2026, 2, 4), "1190000"), loan = reduce)
        assertAmounts(principal = "155", interest = "2904", payable)
    }

    @Test
    fun reducePayment_equalPrincipalGraceAndRateTiers() {
        val prepaid = prepayment(LocalDate.of(2026, 1, 5))
        val equalPrincipal = loan.copy(
            amortization = CreditLoanAmortization.EQUAL_PRINCIPAL,
            prepaymentMode = CreditLoanPrepaymentMode.REDUCE_PAYMENT,
        )
        val byPrincipal = remaining(prepaid, loan = equalPrincipal)
        assertEquals(60, byPrincipal.size)
        assertTrue(byPrincipal.all { it.scheduledPrincipal.compareTo(BigDecimal("10000")) == 0 })

        // 寬限期內還本：寬限期只繳息，之後以 54 期攤還剩餘本金
        val withGrace = loan.copy(gracePeriodMonths = 6, prepaymentMode = CreditLoanPrepaymentMode.REDUCE_PAYMENT)
        val afterGrace = remaining(prepaid, loan = withGrace)
        assertEquals(60, afterGrace.size)
        assertTrue(afterGrace.take(6).all { it.scheduledPrincipal.signum() == 0 })
        assertMoney(
            calculator.calculateEqualPaymentAmount(BigDecimal("600000"), BigDecimal("0.0025"), 54).toPlainString(),
            afterGrace[6].scheduledPayment,
        )

        // 利率換段時依剩餘本金重算
        val twoTiers = tiers + CreditLoanRateTier(loanId = 10L, fromPeriod = 13, annualRate = BigDecimal("0.06"))
        val reduce = loan.copy(prepaymentMode = CreditLoanPrepaymentMode.REDUCE_PAYMENT)
        val tiered = calculator.remainingSchedule(reduce, calculator.generateSchedule(reduce, twoTiers), listOf(prepaid))
        assertEquals(60, tiered.size)
        assertMoney(
            calculator.calculateEqualPaymentAmount(tiered[11].endingBalance, BigDecimal("0.005"), 48).toPlainString(),
            tiered[12].scheduledPayment,
        )
        assertMoney("0", tiered.last().endingBalance)
    }

    @Test
    fun bothModes_matchTheOriginalScheduleWithoutPrepayment() {
        val twoTiers = tiers + CreditLoanRateTier(loanId = 10L, fromPeriod = 13, annualRate = BigDecimal("0.06"))
        for (mode in CreditLoanPrepaymentMode.entries) {
            for (amortization in CreditLoanAmortization.entries) {
                val variant = loan.copy(prepaymentMode = mode, amortization = amortization, gracePeriodMonths = 3)
                val planned = calculator.generateSchedule(variant, twoTiers)
                assertEquals(planned, calculator.remainingSchedule(variant, planned, emptyList()))
                val paid = planned.take(20).map(::payment)
                assertEquals(planned.drop(20), calculator.remainingSchedule(variant, planned, paid))
            }
        }
    }

    @Test
    fun shortenTerm_remainingScheduleEndsEarlier() {
        val remaining = remaining(prepayment(LocalDate.of(2026, 1, 5)))
        // 600,000 以月付 21,562 償還約 29 期
        assertEquals(29, remaining.size)
        assertMoney("600000", remaining.sumOf { it.scheduledPrincipal })
        assertMoney("0", remaining.last().endingBalance)
        assertEquals(LocalDate.of(2028, 6, 5), remaining.last().dueDate)
        assertTrue(remaining(prepayment(LocalDate.of(2026, 1, 5), "1200000")).isEmpty())
    }

    @Test
    fun simulation_comparesPayoffBeforeAndAfterPrepayment() {
        val start = LocalDate.of(2026, 1, 5)
        val totalInterest = schedule.sumOf { it.scheduledInterest }
        val shorten = simulate("600000", start, loan)!!
        assertEquals(LocalDate.of(2031, 1, 5), shorten.before.payoffDate)
        assertEquals(60, shorten.before.periodCount)
        assertEquals(LocalDate.of(2028, 6, 5), shorten.after!!.payoffDate)
        assertEquals(29, shorten.after!!.periodCount)
        assertMoney("21562", shorten.after!!.regularPayment)
        assertMoney(
            (totalInterest - remaining(prepayment(start)).sumOf { it.scheduledInterest }).toPlainString(),
            shorten.savedInterest,
        )

        // 降低月付金：還清日不變，省下的利息比縮短年限少
        val reduce = simulate("600000", start, loan.copy(prepaymentMode = CreditLoanPrepaymentMode.REDUCE_PAYMENT))!!
        assertEquals(LocalDate.of(2031, 1, 5), reduce.after!!.payoffDate)
        assertMoney("10781", reduce.after!!.regularPayment)
        assertTrue(reduce.savedInterest.signum() > 0 && reduce.savedInterest < shorten.savedInterest)
    }

    @Test
    fun simulation_fullRepaymentAndAlreadyRepaidLoan() {
        val start = LocalDate.of(2026, 1, 5)
        val full = simulate("1200000", start, loan)!!
        assertEquals(null, full.after)
        assertMoney(schedule.sumOf { it.scheduledInterest }.toPlainString(), full.savedInterest)
        assertEquals(null, simulate("1000", start, loan, prepayment(start, "1200000")))
    }

    @Test
    fun prepaymentBetweenDueDateAndPostponedDebit_doesNotChangeThatPeriod() {
        val afterDue = prepayment(LocalDate.of(2026, 2, 6))
        for (mode in CreditLoanPrepaymentMode.entries) {
            val payable = calculator.nextPayablePeriod(
                loan = loan.copy(prepaymentMode = mode),
                schedule = schedule,
                payments = listOf(afterDue),
                paymentDate = LocalDate.of(2026, 2, 9),
            )!!
            assertAmounts(principal = "18562", interest = "3000", payable)
            assertMoney("581438", payable.endingBalance)
        }
        // 還本時已一併繳清利息的部分不再計息
        val withInterest = calculator.nextPayablePeriod(
            loan = loan,
            schedule = schedule,
            payments = listOf(afterDue.copy(interest = BigDecimal("1550"))),
            paymentDate = LocalDate.of(2026, 2, 9),
        )!!
        assertAmounts(principal = "20062", interest = "1500", withInterest)
    }

    @Test
    fun remainingSchedule_repaysExactlyWhatIsOutstandingWhenAnInstallmentWasPaidLate() {
        val late = payment(schedule[0]).copy(paidDate = LocalDate.of(2026, 3, 10), principal = BigDecimal("20062"))
        val remaining = remaining(prepayment(LocalDate.of(2026, 1, 5)), late)
        assertMoney("579938", remaining.sumOf { it.scheduledPrincipal })
        assertEquals(LocalDate.of(2028, 6, 5), remaining.last().dueDate)
    }

    @Test
    fun simulation_withOverduePeriods_usesPeriodsAfterThePrepayment() {
        val reduce = loan.copy(prepaymentMode = CreditLoanPrepaymentMode.REDUCE_PAYMENT)
        val threeOverdue = simulate("600000", LocalDate.of(2026, 4, 20), reduce)!!
        assertMoney("21562", threeOverdue.before.regularPayment)
        assertMoney("10255", threeOverdue.after!!.regularPayment)

        // 一期逾期後才還本：還本當期仍依天數計算還本前的利息
        val oneOverdue = simulate("600000", LocalDate.of(2026, 3, 4), loan)!!
        val perDay = BigDecimal("600000") * BigDecimal("0.03") / BigDecimal("12")
        val wholePeriodSaved = simulate("600000", LocalDate.of(2026, 2, 5), loan)!!.savedInterest
        assertTrue(oneOverdue.savedInterest < wholePeriodSaved - perDay * BigDecimal("0.9"))
        assertEquals(LocalDate.of(2028, 7, 5), oneOverdue.after!!.payoffDate)

        // 只剩逾期期別時，還清日不會早於還本日
        val today = LocalDate.of(2026, 2, 20)
        assertEquals(today, simulate("1190000", today, loan)!!.after!!.payoffDate)
    }

    @Test
    fun simulation_fullRepayment_stillOwesInterestAccruedSoFar() {
        val today = LocalDate.of(2026, 12, 26)
        val paid = schedule.take(11).map(::payment).toTypedArray()
        val outstanding = schedule[10].endingBalance
        val full = simulate(outstanding.toPlainString(), today, loan, *paid)!!
        val almostFull = simulate((outstanding - BigDecimal.ONE).toPlainString(), today, loan, *paid)!!
        assertEquals(null, full.after)
        assertTrue((full.savedInterest - almostFull.savedInterest).abs() <= BigDecimal.ONE)

        // 尚未登錄的已到期各期，利息也不算省下
        val unregistered = simulate("1200000", today, loan)!!
        assertTrue((unregistered.savedInterest - full.savedInterest).abs() <= BigDecimal.ONE)
    }

    @Test
    fun simulation_regularPayment_ignoresFinalAndGracePeriods() {
        val paid = schedule.take(11).map(::payment).toTypedArray()
        val today = LocalDate.of(2026, 12, 26)
        val leaves44000 = (schedule[10].endingBalance - BigDecimal("44000")).toPlainString()
        val threeLeft = simulate(leaves44000, today, loan, *paid)!!.after!!
        assertEquals(3, threeLeft.periodCount)
        assertMoney("21562", threeLeft.regularPayment)

        val grace = loan.copy(gracePeriodMonths = 6)
        val shorten = simulate("600000", loan.startDate, grace)!!
        assertMoney("23784", shorten.before.regularPayment)
        assertMoney("23784", shorten.after!!.regularPayment)
        val reduced = simulate(
            "600000", loan.startDate, grace.copy(prepaymentMode = CreditLoanPrepaymentMode.REDUCE_PAYMENT),
        )!!
        assertMoney("11892", reduced.after!!.regularPayment)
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
    fun paymentForm_prefillsAmountsAfterPrepayment() = runTest(mainDispatcherRule.dispatcher) {
        val creditRepo = FakeCreditLoanRepository()
        creditRepo.saveLoanWithTiers(loan, tiers)
        creditRepo.upsertPayment(prepayment(LocalDate.of(2026, 1, 5)))
        val viewModel = viewModel(InMemoryLedgerStore(), creditRepo)

        val card = viewModel.uiState.first { !it.isLoading }.loans.single()
        viewModel.viewModelScope.coroutineContext.job.cancelAndJoin()

        assertEquals(1, card.nextPeriod?.periodNo)
        assertAmounts(principal = "20062", interest = "1500", card.nextPeriod!!)
    }

    /** 還款與「過去的市值要重算」一起存檔；分開存時若後者失敗，使用者會重複記一筆還款 */
    @Test
    fun savingAndDeleting_marksPastValuesInSameTransaction() = runTest(mainDispatcherRule.dispatcher) {
        val creditRepo = FakeCreditLoanRepository()
        creditRepo.saveLoanWithTiers(loan.copy(depositAccountId = 1L), tiers)
        val store = InMemoryLedgerStore()
        val marks = mutableListOf<Pair<LocalDate, Boolean>>()
        val viewModel = viewModel(
            store = store,
            creditRepo = creditRepo,
            invalidator = object : SnapshotInvalidator by NoOpSnapshotInvalidator {
                override suspend fun markDirty(fromDate: LocalDate) {
                    marks += fromDate to store.isInTransaction
                }
            },
        )
        var closedCount = 0
        viewModel.savePayment(payment(schedule.first())) { closedCount++ }
        viewModel.saveLoan(loan.copy(depositAccountId = 1L), tiers) { closedCount++ }
        advanceUntilIdle()
        viewModel.saveLoan(loan.copy(depositAccountId = 1L), tiers) { closedCount++ }
        advanceUntilIdle()

        viewModel.deletePayment(creditRepo.getPaymentsByLoan(loan.id).single().id)
        advanceUntilIdle()
        viewModel.deleteLoan(loan.id)
        advanceUntilIdle()

        assertEquals(2, closedCount)
        val (paymentDate, loanDate) = LocalDate.of(2026, 2, 5) to LocalDate.of(2026, 1, 5)
        assertEquals(listOf(paymentDate, loanDate, paymentDate, loanDate).map { it to true }, marks)
    }

    private fun viewModel(
        store: InMemoryLedgerStore,
        creditRepo: FakeCreditLoanRepository,
        invalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
    ): CreditLoanViewModel {
        val runner = FakeDatabaseTransactionRunner(store)
        val recurringRepo = FakeRecurringScheduleRepository()
        return CreditLoanViewModel(
            ledgerRepository = FakeLedgerRepository(store, creditRepo, recurringRepo),
            creditLoanRepository = creditRepo,
            scheduleCalculator = calculator,
            transactionRunner = runner,
            snapshotInvalidator = invalidator,
            snapshotRebuildScheduler = NoOpSnapshotRebuildScheduler,
            recurringScheduleRepository = recurringRepo,
            deleteCreditLoanUseCase = DeleteCreditLoanUseCase(creditRepo, recurringRepo, runner),
        ).also(mainDispatcherRule::track)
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

    private fun remaining(vararg payments: CreditLoanPayment, loan: CreditLoan = this.loan) =
        calculator.remainingSchedule(loan, calculator.generateSchedule(loan, tiers), payments.toList())

    private fun simulate(amount: String, date: LocalDate, loan: CreditLoan, vararg payments: CreditLoanPayment) =
        calculator.simulatePrepayment(
            loan = loan,
            schedule = calculator.generateSchedule(loan, tiers),
            payments = payments.toList(),
            amount = BigDecimal(amount),
            paidDate = date,
        )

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
