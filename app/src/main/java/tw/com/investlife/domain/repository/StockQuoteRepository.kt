package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.StockQuote
import java.time.LocalDate

interface StockQuoteRepository {
    fun observeAllQuotes(): Flow<List<StockQuote>>
    suspend fun count(): Int
    suspend fun maxUpdatedAt(): Long?
    suspend fun maxQuoteDate(): LocalDate?

    /**
     * 已寫入 [tradingDate]（含）之後官方收盤價的市場代碼：
     * 至少 [minQuoteCount] 檔的行情日期已到，且於 [releasedAtEpochMillis] 公布後才寫入
     */
    suspend fun getMarketsUpdatedForClose(
        tradingDate: LocalDate,
        releasedAtEpochMillis: Long,
        minQuoteCount: Int,
    ): Set<String>
    suspend fun getBySymbols(symbols: Collection<String>): List<StockQuote>
    suspend fun getSymbolMarkets(): Map<String, String>
    suspend fun getQuoteBySymbol(symbol: String): StockQuote?
    suspend fun upsertQuotes(quotes: List<StockQuote>)

    /** 刪除上櫃權證的報價，保留 [keepSymbols]（大寫代號） */
    suspend fun deleteOtcWarrantsExcept(keepSymbols: Set<String>)
}
