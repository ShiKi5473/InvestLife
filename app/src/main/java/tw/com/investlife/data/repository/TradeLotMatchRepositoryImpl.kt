package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.TradeLotMatchDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.repository.TradeLotMatchRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TradeLotMatchRepositoryImpl @Inject constructor(
    private val dao: TradeLotMatchDao,
) : TradeLotMatchRepository {
    override fun observeAll(): Flow<List<TradeLotMatch>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeByAccount(accountId: Long): Flow<List<TradeLotMatch>> =
        dao.observeByAccount(accountId).map { list -> list.map { it.toDomain() } }

    override suspend fun getByAccount(accountId: Long): List<TradeLotMatch> =
        dao.getByAccount(accountId).map { it.toDomain() }

    override suspend fun insertAll(matches: List<TradeLotMatch>) {
        if (matches.isNotEmpty()) {
            dao.insertAll(matches.map { it.toEntity() })
        }
    }

    override suspend fun deleteByAccountAndSymbol(accountId: Long, stockSymbol: String) {
        dao.deleteByAccountAndSymbol(accountId, stockSymbol.trim().uppercase())
    }
}
