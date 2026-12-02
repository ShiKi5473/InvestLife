package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.CreditLoanEntity
import tw.com.investlife.data.local.entity.CreditLoanPaymentEntity
import tw.com.investlife.data.local.entity.CreditLoanRateTierEntity
import java.time.LocalDate

@Dao
interface CreditLoanDao {
    @Query("SELECT * FROM credit_loans ORDER BY startDate DESC, id DESC")
    fun observeAllLoans(): Flow<List<CreditLoanEntity>>

    @Query("SELECT * FROM credit_loans ORDER BY id ASC")
    suspend fun getAllLoans(): List<CreditLoanEntity>

    @Query("SELECT * FROM credit_loans WHERE depositAccountId = :accountId ORDER BY id ASC")
    suspend fun getLoansByDepositAccount(accountId: Long): List<CreditLoanEntity>

    @Query("SELECT * FROM credit_loans WHERE id = :id LIMIT 1")
    suspend fun getLoanById(id: Long): CreditLoanEntity?

    @Upsert
    suspend fun upsertLoan(loan: CreditLoanEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllLoans(loans: List<CreditLoanEntity>)

    @Query("DELETE FROM credit_loans WHERE id = :id")
    suspend fun deleteLoanById(id: Long)

    @Query("DELETE FROM credit_loans")
    suspend fun deleteAllLoans()

    @Query("SELECT * FROM credit_loan_rate_tiers ORDER BY loanId ASC, fromPeriod ASC")
    fun observeAllRateTiers(): Flow<List<CreditLoanRateTierEntity>>

    @Query("SELECT * FROM credit_loan_rate_tiers WHERE loanId = :loanId ORDER BY fromPeriod ASC")
    fun observeRateTiersByLoan(loanId: Long): Flow<List<CreditLoanRateTierEntity>>

    @Query("SELECT * FROM credit_loan_rate_tiers ORDER BY loanId ASC, fromPeriod ASC")
    suspend fun getAllRateTiers(): List<CreditLoanRateTierEntity>

    @Query("SELECT * FROM credit_loan_rate_tiers WHERE loanId = :loanId ORDER BY fromPeriod ASC")
    suspend fun getRateTiersByLoan(loanId: Long): List<CreditLoanRateTierEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllRateTiers(tiers: List<CreditLoanRateTierEntity>)

    @Query("DELETE FROM credit_loan_rate_tiers WHERE loanId = :loanId")
    suspend fun deleteRateTiersByLoan(loanId: Long)

    @Query("DELETE FROM credit_loan_rate_tiers")
    suspend fun deleteAllRateTiers()

    @Transaction
    suspend fun replaceRateTiers(loanId: Long, tiers: List<CreditLoanRateTierEntity>) {
        deleteRateTiersByLoan(loanId)
        if (tiers.isNotEmpty()) {
            insertAllRateTiers(tiers)
        }
    }

    @Transaction
    suspend fun saveLoanWithTiers(
        loan: CreditLoanEntity,
        tiers: List<CreditLoanRateTierEntity>,
    ): Long {
        val resolvedId = if (loan.id > 0L) {
            upsertLoan(loan)
            loan.id
        } else {
            upsertLoan(loan)
        }
        replaceRateTiers(resolvedId, tiers.map { it.copy(loanId = resolvedId) })
        return resolvedId
    }

    @Query("SELECT * FROM credit_loan_payments ORDER BY paidDate DESC, id DESC")
    fun observeAllPayments(): Flow<List<CreditLoanPaymentEntity>>

    @Query("SELECT * FROM credit_loan_payments WHERE loanId = :loanId ORDER BY paidDate DESC, id DESC")
    fun observePaymentsByLoan(loanId: Long): Flow<List<CreditLoanPaymentEntity>>

    @Query("SELECT * FROM credit_loan_payments ORDER BY paidDate ASC, id ASC")
    suspend fun getAllPayments(): List<CreditLoanPaymentEntity>

    @Query("SELECT * FROM credit_loan_payments WHERE loanId = :loanId ORDER BY paidDate ASC, id ASC")
    suspend fun getPaymentsByLoan(loanId: Long): List<CreditLoanPaymentEntity>

    @Query("SELECT * FROM credit_loan_payments WHERE id = :id LIMIT 1")
    suspend fun getPaymentById(id: Long): CreditLoanPaymentEntity?

    @Query(
        "SELECT p.* FROM credit_loan_payments p INNER JOIN credit_loans l ON p.loanId = l.id WHERE l.depositAccountId = :accountId AND p.paidDate <= :upToDate ORDER BY p.paidDate ASC, p.id ASC",
    )
    suspend fun getPaymentsByDepositAccountUpTo(
        accountId: Long,
        upToDate: LocalDate,
    ): List<CreditLoanPaymentEntity>

    @Upsert
    suspend fun upsertPayment(payment: CreditLoanPaymentEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllPayments(payments: List<CreditLoanPaymentEntity>)

    @Query("DELETE FROM credit_loan_payments WHERE id = :id")
    suspend fun deletePaymentById(id: Long)

    @Query("DELETE FROM credit_loan_payments")
    suspend fun deleteAllPayments()
}
