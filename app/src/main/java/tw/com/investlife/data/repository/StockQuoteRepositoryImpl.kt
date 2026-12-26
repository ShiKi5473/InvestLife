package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.StockQuoteCacheDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.repository.StockQuoteRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StockQuoteRepositoryImpl @Inject constructor(
    private val dao: StockQuoteCacheDao,
) : StockQuoteRepository {
    override fun observeAllQuotes(): Flow<List<StockQuote>> =
        dao.observeAllQuotes().map { list -> list.map { it.toDomain() } }

    override suspend fun count(): Int = dao.count()

    override suspend fun maxUpdatedAt(): Long? = dao.maxUpdatedAt()

    override suspend fun maxQuoteDate(): LocalDate? = dao.maxQuoteDate()

    override suspend fun getMarketsUpdatedForClose(
        tradingDate: LocalDate,
        releasedAtEpochMillis: Long,
        minQuoteCount: Int,
    ): Set<String> = dao.getMarketsUpdatedForClose(tradingDate, releasedAtEpochMillis, minQuoteCount).toSet()

    override suspend fun getBySymbols(symbols: Collection<String>): List<StockQuote> {
        val normalized = symbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        if (normalized.isEmpty()) return emptyList()
        return normalized.chunked(900).flatMap { chunk ->
            dao.getBySymbols(chunk).map { it.toDomain() }
        }
    }

    override suspend fun getSymbolMarkets(): Map<String, String> =
        dao.getSymbolMarkets().associate { it.symbol.trim().uppercase() to it.market }

    override suspend fun getQuoteBySymbol(symbol: String): StockQuote? =
        dao.getQuoteBySymbol(symbol)?.toDomain()

    override suspend fun upsertQuotes(quotes: List<StockQuote>) {
        if (quotes.isNotEmpty()) {
            dao.upsertQuotes(quotes.map { it.toEntity() })
        }
    }

    override suspend fun deleteOtcWarrantsExcept(keepSymbols: Set<String>) = dao.deleteOtcWarrantsExcept(keepSymbols)
}
