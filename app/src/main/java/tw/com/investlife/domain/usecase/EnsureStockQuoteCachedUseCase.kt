package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.domain.repository.StockQuoteRepository
import java.math.BigDecimal
import javax.inject.Inject

/**
 * 交易成交後若尚無該股即時報價快取，寫入成交價／收盤價作為預設即時價基準並保留上市／上櫃市場別。
 */
class EnsureStockQuoteCachedUseCase @Inject constructor(
    private val stockQuoteRepository: StockQuoteRepository,
) {
    suspend operator fun invoke(
        stockSymbol: String,
        stockName: String,
        price: BigDecimal,
    ) {
        val symbol = stockSymbol.trim().uppercase()
        if (symbol.isEmpty() || price.signum() <= 0) return
        if (stockQuoteRepository.getQuoteBySymbol(symbol) != null) return

        val seedMarket = TwStockCatalog.seeds.firstOrNull {
            it.symbol.equals(symbol, ignoreCase = true)
        }?.market?.takeIf { it.isNotBlank() }

        stockQuoteRepository.upsertQuotes(
            listOf(
                StockQuote(
                    symbol = symbol,
                    name = stockName.trim().ifBlank { symbol },
                    market = seedMarket ?: "TSE",
                    lastPrice = price,
                    previousClose = price,
                    changeAmount = BigDecimal.ZERO,
                    changePercent = BigDecimal.ZERO,
                    updatedAtEpochMillis = System.currentTimeMillis(),
                ),
            ),
        )
    }
}
