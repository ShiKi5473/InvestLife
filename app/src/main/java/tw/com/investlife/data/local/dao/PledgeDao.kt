package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.PledgeCollateralEntity
import tw.com.investlife.data.local.entity.PledgeLoanEntity
import tw.com.investlife.data.local.entity.PledgeLoanEventEntity
import java.time.LocalDate

@Dao
interface PledgeDao {
    @Query("SELECT * FROM pledge_loans ORDER BY startDate DESC, id DESC")
    fun observeAllLoans(): Flow<List<PledgeLoanEntity>>

    @Query("SELECT * FROM pledge_loans WHERE accountId = :accountId ORDER BY startDate DESC, id DESC")
    fun observeLoansByAccount(accountId: Long): Flow<List<PledgeLoanEntity>>

    @Query("SELECT * FROM pledge_loans ORDER BY id ASC")
    suspend fun getAllLoans(): List<PledgeLoanEntity>

    @Query("SELECT * FROM pledge_loans WHERE accountId = :accountId ORDER BY id ASC")
    suspend fun getLoansByAccount(accountId: Long): List<PledgeLoanEntity>

    @Query("SELECT * FROM pledge_loans WHERE id = :id LIMIT 1")
    suspend fun getLoanById(id: Long): PledgeLoanEntity?

    @Upsert
    suspend fun upsertLoan(loan: PledgeLoanEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllLoans(loans: List<PledgeLoanEntity>)

    @Query("DELETE FROM pledge_loans WHERE id = :id")
    suspend fun deleteLoanById(id: Long)

    @Query("DELETE FROM pledge_loans")
    suspend fun deleteAllLoans()

    @Query("SELECT * FROM pledge_collaterals ORDER BY pledgedDate DESC, id DESC")
    fun observeAllCollaterals(): Flow<List<PledgeCollateralEntity>>

    @Query("SELECT * FROM pledge_collaterals WHERE loanId = :loanId ORDER BY pledgedDate DESC, id DESC")
    fun observeCollateralsByLoan(loanId: Long): Flow<List<PledgeCollateralEntity>>

    @Query("SELECT * FROM pledge_collaterals ORDER BY id ASC")
    suspend fun getAllCollaterals(): List<PledgeCollateralEntity>

    // 不在 SQL 過濾 releasedDate：呼叫端依交易日判斷「設質日 ≤ 交易日 < 解除日」，
    // 補登解除質押前的歷史賣出時，已解除的擔保品仍須納入檢查。
    @Query(
        "SELECT c.* FROM pledge_collaterals c INNER JOIN pledge_loans l ON c.loanId = l.id WHERE l.status = 'ACTIVE' AND c.source = 'ACCOUNT_INVENTORY' AND c.sourceAccountId = :accountId AND c.stockSymbol = :stockSymbol",
    )
    suspend fun getActiveAccountCollateralsForSymbol(
        accountId: Long,
        stockSymbol: String,
    ): List<PledgeCollateralEntity>

    @Upsert
    suspend fun upsertCollateral(collateral: PledgeCollateralEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllCollaterals(items: List<PledgeCollateralEntity>)

    @Query("DELETE FROM pledge_collaterals WHERE id = :id")
    suspend fun deleteCollateralById(id: Long)

    @Query("DELETE FROM pledge_collaterals")
    suspend fun deleteAllCollaterals()

    @Query("SELECT * FROM pledge_loan_events ORDER BY date DESC, id DESC")
    fun observeAllEvents(): Flow<List<PledgeLoanEventEntity>>

    @Query("SELECT * FROM pledge_loan_events WHERE loanId = :loanId ORDER BY date DESC, id DESC")
    fun observeEventsByLoan(loanId: Long): Flow<List<PledgeLoanEventEntity>>

    @Query("SELECT * FROM pledge_loan_events ORDER BY date ASC, id ASC")
    suspend fun getAllEvents(): List<PledgeLoanEventEntity>

    @Query("SELECT * FROM pledge_loan_events WHERE id = :id LIMIT 1")
    suspend fun getEventById(id: Long): PledgeLoanEventEntity?

    @Query("SELECT MIN(date) FROM pledge_loan_events WHERE loanId = :loanId")
    suspend fun getEarliestEventDateByLoan(loanId: Long): LocalDate?

    @Query(
        "SELECT e.* FROM pledge_loan_events e INNER JOIN pledge_loans l ON e.loanId = l.id WHERE l.accountId = :accountId AND e.date <= :upToDate ORDER BY e.date ASC, e.id ASC",
    )
    suspend fun getEventsByAccountUpTo(
        accountId: Long,
        upToDate: LocalDate,
    ): List<PledgeLoanEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(event: PledgeLoanEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllEvents(events: List<PledgeLoanEventEntity>)

    @Query("DELETE FROM pledge_loan_events WHERE id = :id")
    suspend fun deleteEventById(id: Long)

    @Query("DELETE FROM pledge_loan_events")
    suspend fun deleteAllEvents()
}
