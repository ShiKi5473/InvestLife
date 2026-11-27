package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.StockQuoteCacheDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.repository.StockQuoteRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StockQuoteRepositoryImpl @Inject constructor(
    private val dao: StockQuoteCacheDao,
) : StockQuoteRepository {
    override fun observeAllQuotes(): Flow<List<StockQuote>> =
        dao.observeAllQuotes().map { list -> list.map { it.toDomain() } }

    override suspend fun getQuoteBySymbol(symbol: String): StockQuote? =
        dao.getQuoteBySymbol(symbol)?.toDomain()

    override suspend fun upsertQuotes(quotes: List<StockQuote>) {
        if (quotes.isNotEmpty()) {
            dao.upsertQuotes(quotes.map { it.toEntity() })
        }
    }
}
