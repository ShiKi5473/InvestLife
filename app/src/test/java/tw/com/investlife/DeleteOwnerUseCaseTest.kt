package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.usecase.DeleteAccountUseCase
import tw.com.investlife.domain.usecase.DeleteCreditLoanUseCase
import java.math.BigDecimal
import java.time.LocalDate

class DeleteOwnerUseCaseTest {

    private val store = InMemoryLedgerStore()
    private val accountRepo = FakeAccountRepository(store)
    private val creditRepo = FakeCreditLoanRepository()
    private val recurringRepo = FakeRecurringScheduleRepository()
    private val txRunner = FakeDatabaseTransactionRunner(store)
    private val startDate = LocalDate.of(2026, 1, 5)

    /** 帳戶與信貸刻意使用相同的 id（1、2），確認排程依類型比對而非只看 targetId */
    private suspend fun seed() {
        for (id in 1L..2L) {
            accountRepo.upsertAccount(
                Account(id = id, name = "帳戶$id", initialCapital = BigDecimal("100000"), initialDate = startDate),
            )
            creditRepo.saveLoanWithTiers(
                CreditLoan(
                    id = id,
                    name = "信貸$id",
                    bank = "台新",
                    principal = BigDecimal("300000"),
                    startDate = startDate,
                    termMonths = 24,
                    paymentDay = 5,
                    depositAccountId = id,
                ),
                listOf(CreditLoanRateTier(loanId = id, fromPeriod = 1, annualRate = BigDecimal("0.025"))),
            )
            creditRepo.upsertPayment(
                CreditLoanPayment(
                    id = id,
                    loanId = id,
                    periodNo = 1,
                    paidDate = startDate.plusMonths(1),
                    principal = BigDecimal("12000"),
                    interest = BigDecimal("600"),
                    fundSource = CreditLoanFundSource.ACCOUNT_CASH,
                ),
            )
            recurringRepo.upsertSchedule(schedule(id = 10 + id, type = RecurringScheduleType.STOCK_DCA, targetId = id))
            recurringRepo.upsertSchedule(
                schedule(id = 20 + id, type = RecurringScheduleType.CREDIT_LOAN_REPAYMENT, targetId = id),
            )
        }
    }

    private fun schedule(id: Long, type: RecurringScheduleType, targetId: Long) = RecurringSchedule(
        id = id,
        scheduleType = type,
        targetId = targetId,
        stockSymbol = if (type == RecurringScheduleType.STOCK_DCA) "0050" else null,
        amount = if (type == RecurringScheduleType.STOCK_DCA) BigDecimal("5000") else null,
        fundSource = CreditLoanFundSource.ACCOUNT_CASH,
        frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
        daysSpec = "5",
        startDate = startDate,
    )

    @Test
    fun deleteAccount_removesItsDcaAndMovesLoanRepaymentsToExternalFunds() = runTest {
        seed()
        DeleteAccountUseCase(accountRepo, creditRepo, recurringRepo, txRunner)(1L)

        assertNull(accountRepo.getAccountById(1L))
        assertNotNull(accountRepo.getAccountById(2L))
        assertEquals(setOf(12L, 21L, 22L), recurringRepo.getAllSchedules().map { it.id }.toSet())
        assertEquals(CreditLoanFundSource.EXTERNAL_FUNDS, recurringRepo.getScheduleById(21L)?.fundSource)
        assertEquals(CreditLoanFundSource.ACCOUNT_CASH, recurringRepo.getScheduleById(22L)?.fundSource)
        assertEquals(CreditLoanFundSource.EXTERNAL_FUNDS, creditRepo.getPaymentById(1L)?.fundSource)
        assertEquals(CreditLoanFundSource.ACCOUNT_CASH, creditRepo.getPaymentById(2L)?.fundSource)
    }

    @Test
    fun deleteCreditLoan_removesOnlyItsRepaymentSchedule() = runTest {
        seed()
        DeleteCreditLoanUseCase(creditRepo, recurringRepo, txRunner)(1L)

        assertNull(creditRepo.getLoanById(1L))
        assertTrue(creditRepo.getPaymentsByLoan(1L).isEmpty())
        assertEquals(setOf(11L, 12L, 22L), recurringRepo.getAllSchedules().map { it.id }.toSet())
    }
}
