package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.CashFlowDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.repository.CashFlowRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CashFlowRepositoryImpl @Inject constructor(
    private val dao: CashFlowDao,
) : CashFlowRepository {
    override fun observeAll(): Flow<List<CashFlow>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeByAccount(accountId: Long): Flow<List<CashFlow>> =
        dao.observeByAccount(accountId).map { list -> list.map { it.toDomain() } }

    override suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<CashFlow> =
        dao.getByAccountUpTo(accountId, upToDate).map { it.toDomain() }

    override suspend fun insert(cashFlow: CashFlow): Long =
        dao.insert(cashFlow.toEntity())

    override suspend fun updateGroupId(id: Long, groupId: Long) =
        dao.updateGroupId(id, groupId)

    override suspend fun getEarliestDateInGroupOf(id: Long): LocalDate? {
        val gid = dao.getGroupIdById(id)
        return if (gid != null) {
            dao.getEarliestDateByGroupId(gid) ?: dao.getDateById(id)
        } else {
            dao.getDateById(id)
        }
    }

    override suspend fun deleteById(id: Long) =
        dao.deleteById(id)

    override suspend fun deleteGroupOf(id: Long) =
        dao.deleteGroupOf(id)
}
