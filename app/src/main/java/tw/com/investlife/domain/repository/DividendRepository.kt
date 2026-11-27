package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.Dividend
import java.time.LocalDate

interface DividendRepository {
    fun observeAll(): Flow<List<Dividend>>
    fun observeByAccount(accountId: Long): Flow<List<Dividend>>
    suspend fun getById(id: Long): Dividend?
    suspend fun getByAccountUpToPayDate(accountId: Long, upToDate: LocalDate): List<Dividend>
    suspend fun upsert(dividend: Dividend): Long
    suspend fun deleteById(id: Long)
}
