package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CreditLoanRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import javax.inject.Inject

/**
 * 刪除帳戶並處理外鍵無法涵蓋的關聯資料，避免殘留資料使備份無法還原：
 * - 刪除以該帳戶買進的定期定額排程（執行紀錄由資料庫連帶刪除）。
 * - 撥入該帳戶的信貸會保留，但已無帳戶可扣款，「帳戶扣款」的還款紀錄與還款排程改列外部資金。
 */
class DeleteAccountUseCase @Inject constructor(
    private val accountRepository: AccountRepository,
    private val creditLoanRepository: CreditLoanRepository,
    private val recurringScheduleRepository: RecurringScheduleRepository,
    private val transactionRunner: DatabaseTransactionRunner,
) {
    suspend operator fun invoke(accountId: Long) = transactionRunner {
        val loanIds = creditLoanRepository.getLoansByDepositAccount(accountId).map { it.id }.toSet()
        for (loanId in loanIds) {
            creditLoanRepository.getPaymentsByLoan(loanId)
                .filter { it.fundSource == CreditLoanFundSource.ACCOUNT_CASH }
                .forEach { creditLoanRepository.upsertPayment(it.copy(fundSource = CreditLoanFundSource.EXTERNAL_FUNDS)) }
        }

        for (schedule in recurringScheduleRepository.getAllSchedules()) {
            when (schedule.scheduleType) {
                RecurringScheduleType.STOCK_DCA ->
                    if (schedule.targetId == accountId) {
                        recurringScheduleRepository.deleteScheduleById(schedule.id)
                    }
                RecurringScheduleType.CREDIT_LOAN_REPAYMENT ->
                    if (schedule.targetId in loanIds && schedule.fundSource == CreditLoanFundSource.ACCOUNT_CASH) {
                        recurringScheduleRepository.upsertSchedule(
                            schedule.copy(fundSource = CreditLoanFundSource.EXTERNAL_FUNDS),
                        )
                    }
            }
        }

        accountRepository.deleteAccountById(accountId)
    }
}
