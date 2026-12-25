package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.repository.CreditLoanRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import javax.inject.Inject

/** 刪除信貸與其定期還款排程；排程沒有外鍵，殘留時會使備份無法還原。 */
class DeleteCreditLoanUseCase @Inject constructor(
    private val creditLoanRepository: CreditLoanRepository,
    private val recurringScheduleRepository: RecurringScheduleRepository,
    private val transactionRunner: DatabaseTransactionRunner,
) {
    suspend operator fun invoke(loanId: Long) = transactionRunner {
        recurringScheduleRepository.getAllSchedules()
            .filter { it.scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT && it.targetId == loanId }
            .forEach { recurringScheduleRepository.deleteScheduleById(it.id) }
        creditLoanRepository.deleteLoanById(loanId)
    }
}
