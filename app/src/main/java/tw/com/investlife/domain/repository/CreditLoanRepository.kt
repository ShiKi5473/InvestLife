package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import java.time.LocalDate

interface CreditLoanRepository {
    fun observeAllLoans(): Flow<List<CreditLoan>>
    suspend fun getAllLoans(): List<CreditLoan>
    suspend fun getLoansByDepositAccount(accountId: Long): List<CreditLoan>
    suspend fun getLoanById(id: Long): CreditLoan?
    suspend fun saveLoanWithTiers(loan: CreditLoan, tiers: List<CreditLoanRateTier>): Long
    suspend fun deleteLoanById(id: Long)

    fun observeAllRateTiers(): Flow<List<CreditLoanRateTier>>
    fun observeRateTiersByLoan(loanId: Long): Flow<List<CreditLoanRateTier>>
    suspend fun getAllRateTiers(): List<CreditLoanRateTier>
    suspend fun getRateTiersByLoan(loanId: Long): List<CreditLoanRateTier>

    fun observeAllPayments(): Flow<List<CreditLoanPayment>>
    fun observePaymentsByLoan(loanId: Long): Flow<List<CreditLoanPayment>>
    suspend fun getAllPayments(): List<CreditLoanPayment>
    suspend fun getPaymentsByLoan(loanId: Long): List<CreditLoanPayment>
    suspend fun getPaymentById(id: Long): CreditLoanPayment?
    suspend fun getPaymentsByDepositAccountUpTo(accountId: Long, upToDate: LocalDate): List<CreditLoanPayment>
    suspend fun upsertPayment(payment: CreditLoanPayment): Long
    suspend fun deletePaymentById(id: Long)
}

object NoOpCreditLoanRepository : CreditLoanRepository {
    override fun observeAllLoans(): Flow<List<CreditLoan>> = flowOf(emptyList())
    override suspend fun getAllLoans(): List<CreditLoan> = emptyList()
    override suspend fun getLoansByDepositAccount(accountId: Long): List<CreditLoan> = emptyList()
    override suspend fun getLoanById(id: Long): CreditLoan? = null
    override suspend fun saveLoanWithTiers(loan: CreditLoan, tiers: List<CreditLoanRateTier>): Long = 0L
    override suspend fun deleteLoanById(id: Long) = Unit

    override fun observeAllRateTiers(): Flow<List<CreditLoanRateTier>> = flowOf(emptyList())
    override fun observeRateTiersByLoan(loanId: Long): Flow<List<CreditLoanRateTier>> = flowOf(emptyList())
    override suspend fun getAllRateTiers(): List<CreditLoanRateTier> = emptyList()
    override suspend fun getRateTiersByLoan(loanId: Long): List<CreditLoanRateTier> = emptyList()

    override fun observeAllPayments(): Flow<List<CreditLoanPayment>> = flowOf(emptyList())
    override fun observePaymentsByLoan(loanId: Long): Flow<List<CreditLoanPayment>> = flowOf(emptyList())
    override suspend fun getAllPayments(): List<CreditLoanPayment> = emptyList()
    override suspend fun getPaymentsByLoan(loanId: Long): List<CreditLoanPayment> = emptyList()
    override suspend fun getPaymentById(id: Long): CreditLoanPayment? = null
    override suspend fun getPaymentsByDepositAccountUpTo(
        accountId: Long,
        upToDate: LocalDate,
    ): List<CreditLoanPayment> = emptyList()
    override suspend fun upsertPayment(payment: CreditLoanPayment): Long = 0L
    override suspend fun deletePaymentById(id: Long) = Unit
}
