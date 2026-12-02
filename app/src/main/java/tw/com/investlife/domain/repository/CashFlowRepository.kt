package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.CashFlow
import java.time.LocalDate

interface CashFlowRepository {
    fun observeAll(): Flow<List<CashFlow>>
    fun observeByAccount(accountId: Long): Flow<List<CashFlow>>
    suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<CashFlow>
    suspend fun insert(cashFlow: CashFlow): Long
    suspend fun updateGroupId(id: Long, groupId: Long)
    suspend fun getEarliestDateInGroupOf(id: Long): LocalDate?
    suspend fun deleteById(id: Long)
    suspend fun deleteGroupOf(id: Long)
}
