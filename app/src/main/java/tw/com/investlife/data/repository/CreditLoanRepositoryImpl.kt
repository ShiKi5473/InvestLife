package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.CreditLoanDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.repository.CreditLoanRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CreditLoanRepositoryImpl @Inject constructor(
    private val dao: CreditLoanDao,
) : CreditLoanRepository {
    override fun observeAllLoans(): Flow<List<CreditLoan>> =
        dao.observeAllLoans().map { list -> list.map { it.toDomain() } }

    override suspend fun getAllLoans(): List<CreditLoan> =
        dao.getAllLoans().map { it.toDomain() }

    override suspend fun getLoansByDepositAccount(accountId: Long): List<CreditLoan> =
        dao.getLoansByDepositAccount(accountId).map { it.toDomain() }

    override suspend fun getLoanById(id: Long): CreditLoan? =
        dao.getLoanById(id)?.toDomain()

    override suspend fun saveLoanWithTiers(
        loan: CreditLoan,
        tiers: List<CreditLoanRateTier>,
    ): Long = dao.saveLoanWithTiers(loan.toEntity(), tiers.map { it.toEntity() })

    override suspend fun deleteLoanById(id: Long) =
        dao.deleteLoanById(id)

    override fun observeAllRateTiers(): Flow<List<CreditLoanRateTier>> =
        dao.observeAllRateTiers().map { list -> list.map { it.toDomain() } }

    override fun observeRateTiersByLoan(loanId: Long): Flow<List<CreditLoanRateTier>> =
        dao.observeRateTiersByLoan(loanId).map { list -> list.map { it.toDomain() } }

    override suspend fun getAllRateTiers(): List<CreditLoanRateTier> =
        dao.getAllRateTiers().map { it.toDomain() }

    override suspend fun getRateTiersByLoan(loanId: Long): List<CreditLoanRateTier> =
        dao.getRateTiersByLoan(loanId).map { it.toDomain() }

    override fun observeAllPayments(): Flow<List<CreditLoanPayment>> =
        dao.observeAllPayments().map { list -> list.map { it.toDomain() } }

    override fun observePaymentsByLoan(loanId: Long): Flow<List<CreditLoanPayment>> =
        dao.observePaymentsByLoan(loanId).map { list -> list.map { it.toDomain() } }

    override suspend fun getAllPayments(): List<CreditLoanPayment> =
        dao.getAllPayments().map { it.toDomain() }

    override suspend fun getPaymentsByLoan(loanId: Long): List<CreditLoanPayment> =
        dao.getPaymentsByLoan(loanId).map { it.toDomain() }

    override suspend fun getPaymentById(id: Long): CreditLoanPayment? =
        dao.getPaymentById(id)?.toDomain()

    override suspend fun getPaymentsByDepositAccountUpTo(
        accountId: Long,
        upToDate: LocalDate,
    ): List<CreditLoanPayment> =
        dao.getPaymentsByDepositAccountUpTo(accountId, upToDate).map { it.toDomain() }

    override suspend fun upsertPayment(payment: CreditLoanPayment): Long =
        dao.upsertPayment(payment.toEntity())

    override suspend fun deletePaymentById(id: Long) =
        dao.deletePaymentById(id)
}
