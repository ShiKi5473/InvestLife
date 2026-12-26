package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.Transaction
import java.time.LocalDate

interface TransactionRepository {
    fun observeAll(): Flow<List<Transaction>>
    fun observeRecent(limit: Int): Flow<List<Transaction>>
    fun observeByAccount(accountId: Long): Flow<List<Transaction>>
    suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<Transaction>
    suspend fun getByIds(ids: List<Long>): List<Transaction>
    suspend fun getEarliestDateForSymbol(stockSymbol: String): LocalDate?
    suspend fun getEarliestDate(): LocalDate?
    suspend fun getSymbolsTradedAfter(afterDate: LocalDate): List<String>
    suspend fun insert(transaction: Transaction): Long
    suspend fun updateAll(transactions: List<Transaction>)
    suspend fun deleteById(id: Long)
}
