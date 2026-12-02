package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.PledgeDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.repository.PledgeRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PledgeRepositoryImpl @Inject constructor(
    private val dao: PledgeDao,
) : PledgeRepository {
    override fun observeAllLoans(): Flow<List<PledgeLoan>> =
        dao.observeAllLoans().map { list -> list.map { it.toDomain() } }

    override fun observeLoansByAccount(accountId: Long): Flow<List<PledgeLoan>> =
        dao.observeLoansByAccount(accountId).map { list -> list.map { it.toDomain() } }

    override suspend fun getAllLoans(): List<PledgeLoan> =
        dao.getAllLoans().map { it.toDomain() }

    override suspend fun getLoansByAccount(accountId: Long): List<PledgeLoan> =
        dao.getLoansByAccount(accountId).map { it.toDomain() }

    override suspend fun getLoanById(id: Long): PledgeLoan? =
        dao.getLoanById(id)?.toDomain()

    override suspend fun upsertLoan(loan: PledgeLoan): Long =
        dao.upsertLoan(loan.toEntity())

    override suspend fun deleteLoanById(id: Long) =
        dao.deleteLoanById(id)

    override fun observeAllCollaterals(): Flow<List<PledgeCollateral>> =
        dao.observeAllCollaterals().map { list -> list.map { it.toDomain() } }

    override fun observeCollateralsByLoan(loanId: Long): Flow<List<PledgeCollateral>> =
        dao.observeCollateralsByLoan(loanId).map { list -> list.map { it.toDomain() } }

    override suspend fun getAllCollaterals(): List<PledgeCollateral> =
        dao.getAllCollaterals().map { it.toDomain() }

    override suspend fun getActiveAccountCollateralsForSymbol(
        accountId: Long,
        stockSymbol: String,
    ): List<PledgeCollateral> =
        dao.getActiveAccountCollateralsForSymbol(accountId, stockSymbol).map { it.toDomain() }

    override suspend fun upsertCollateral(collateral: PledgeCollateral): Long =
        dao.upsertCollateral(collateral.toEntity())

    override suspend fun deleteCollateralById(id: Long) =
        dao.deleteCollateralById(id)

    override fun observeAllEvents(): Flow<List<PledgeLoanEvent>> =
        dao.observeAllEvents().map { list -> list.map { it.toDomain() } }

    override fun observeEventsByLoan(loanId: Long): Flow<List<PledgeLoanEvent>> =
        dao.observeEventsByLoan(loanId).map { list -> list.map { it.toDomain() } }

    override suspend fun getAllEvents(): List<PledgeLoanEvent> =
        dao.getAllEvents().map { it.toDomain() }

    override suspend fun getEventById(id: Long): PledgeLoanEvent? =
        dao.getEventById(id)?.toDomain()

    override suspend fun getEarliestEventDateByLoan(loanId: Long): LocalDate? =
        dao.getEarliestEventDateByLoan(loanId)

    override suspend fun getEventsByAccountUpTo(
        accountId: Long,
        upToDate: LocalDate,
    ): List<PledgeLoanEvent> =
        dao.getEventsByAccountUpTo(accountId, upToDate).map { it.toDomain() }

    override suspend fun insertEvent(event: PledgeLoanEvent): Long =
        dao.insertEvent(event.toEntity())

    override suspend fun deleteEventById(id: Long) =
        dao.deleteEventById(id)
}
