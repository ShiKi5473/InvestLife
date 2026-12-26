package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.TransactionDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.TransactionRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TransactionRepositoryImpl @Inject constructor(
    private val dao: TransactionDao,
) : TransactionRepository {
    override fun observeAll(): Flow<List<Transaction>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeRecent(limit: Int): Flow<List<Transaction>> =
        dao.observeRecent(limit).map { list -> list.map { it.toDomain() } }

    override fun observeByAccount(accountId: Long): Flow<List<Transaction>> =
        dao.observeByAccount(accountId).map { list -> list.map { it.toDomain() } }

    override suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<Transaction> =
        dao.getByAccountUpTo(accountId, upToDate).map { it.toDomain() }

    override suspend fun getByIds(ids: List<Long>): List<Transaction> =
        if (ids.isEmpty()) emptyList() else dao.getByIds(ids).map { it.toDomain() }

    override suspend fun getEarliestDateForSymbol(stockSymbol: String): LocalDate? =
        dao.getEarliestDateForSymbol(stockSymbol.trim().uppercase())

    override suspend fun getEarliestDate(): LocalDate? = dao.getEarliestDate()

    override suspend fun getSymbolsTradedAfter(afterDate: LocalDate): List<String> =
        dao.getSymbolsTradedAfter(afterDate)

    override suspend fun insert(transaction: Transaction): Long =
        dao.insert(transaction.toEntity())

    override suspend fun updateAll(transactions: List<Transaction>) {
        if (transactions.isNotEmpty()) {
            dao.updateAll(transactions.map { it.toEntity() })
        }
    }

    override suspend fun deleteById(id: Long) =
        dao.deleteById(id)
}
