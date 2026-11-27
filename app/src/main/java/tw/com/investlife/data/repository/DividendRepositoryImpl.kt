package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.DividendDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.repository.DividendRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DividendRepositoryImpl @Inject constructor(
    private val dao: DividendDao,
) : DividendRepository {
    override fun observeAll(): Flow<List<Dividend>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeByAccount(accountId: Long): Flow<List<Dividend>> =
        dao.observeByAccount(accountId).map { list -> list.map { it.toDomain() } }

    override suspend fun getById(id: Long): Dividend? =
        dao.getById(id)?.toDomain()

    override suspend fun getByAccountUpToPayDate(
        accountId: Long,
        upToDate: LocalDate,
    ): List<Dividend> = dao.getByAccountUpToPayDate(accountId, upToDate).map { it.toDomain() }

    override suspend fun upsert(dividend: Dividend): Long =
        dao.upsert(dividend.toEntity())

    override suspend fun deleteById(id: Long) =
        dao.deleteById(id)
}
