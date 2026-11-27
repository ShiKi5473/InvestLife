package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.StockQuote

interface StockQuoteRepository {
    fun observeAllQuotes(): Flow<List<StockQuote>>
    suspend fun getQuoteBySymbol(symbol: String): StockQuote?
    suspend fun upsertQuotes(quotes: List<StockQuote>)
}
