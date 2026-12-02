package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import java.time.LocalDate

interface PledgeRepository {
    fun observeAllLoans(): Flow<List<PledgeLoan>>
    fun observeLoansByAccount(accountId: Long): Flow<List<PledgeLoan>>
    suspend fun getAllLoans(): List<PledgeLoan>
    suspend fun getLoansByAccount(accountId: Long): List<PledgeLoan>
    suspend fun getLoanById(id: Long): PledgeLoan?
    suspend fun upsertLoan(loan: PledgeLoan): Long
    suspend fun deleteLoanById(id: Long)

    fun observeAllCollaterals(): Flow<List<PledgeCollateral>>
    fun observeCollateralsByLoan(loanId: Long): Flow<List<PledgeCollateral>>
    suspend fun getAllCollaterals(): List<PledgeCollateral>
    suspend fun getActiveAccountCollateralsForSymbol(
        accountId: Long,
        stockSymbol: String,
    ): List<PledgeCollateral>
    suspend fun upsertCollateral(collateral: PledgeCollateral): Long
    suspend fun deleteCollateralById(id: Long)

    fun observeAllEvents(): Flow<List<PledgeLoanEvent>>
    fun observeEventsByLoan(loanId: Long): Flow<List<PledgeLoanEvent>>
    suspend fun getAllEvents(): List<PledgeLoanEvent>
    suspend fun getEventById(id: Long): PledgeLoanEvent?
    suspend fun getEarliestEventDateByLoan(loanId: Long): LocalDate?
    suspend fun getEventsByAccountUpTo(accountId: Long, upToDate: LocalDate): List<PledgeLoanEvent>
    suspend fun insertEvent(event: PledgeLoanEvent): Long
    suspend fun deleteEventById(id: Long)
}
