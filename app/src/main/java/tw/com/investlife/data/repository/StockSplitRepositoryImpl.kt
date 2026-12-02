package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.StockSplitDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.repository.StockSplitRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StockSplitRepositoryImpl @Inject constructor(
    private val dao: StockSplitDao,
) : StockSplitRepository {
    override fun observeAllSplits(): Flow<List<StockSplit>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun getSplitsForSymbolUpTo(
        stockSymbol: String,
        upToDate: LocalDate,
    ): List<StockSplit> = dao.getForSymbolUpTo(stockSymbol, upToDate).map { it.toDomain() }

    override suspend fun getAllSplitsUpTo(upToDate: LocalDate): List<StockSplit> =
        dao.getAllUpTo(upToDate).map { it.toDomain() }

    override suspend fun getById(id: Long): StockSplit? =
        dao.getById(id)?.toDomain()

    override suspend fun upsert(split: StockSplit): Long =
        dao.upsert(split.toEntity())

    override suspend fun deleteById(id: Long) =
        dao.deleteById(id)
}
