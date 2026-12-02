package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.HistoricalClose
import java.time.LocalDate
import java.time.YearMonth

/**
 * 歷史收盤價快取（證交所／櫃買中心逐月下載，僅存本機、不納入備份）。
 */
interface StockPriceHistoryRepository {
    suspend fun getCloses(symbols: Collection<String>, from: LocalDate, to: LocalDate): List<HistoricalClose>
    suspend fun getDistinctDatesInRange(from: LocalDate, to: LocalDate): List<LocalDate>
    suspend fun upsertCloses(closes: List<HistoricalClose>)

    /** 收盤價總筆數；新增收盤價時發出新值，供畫面重新計算 */
    fun observeCloseCount(): Flow<Int>

    /** 回傳各股票各月份的最後下載時間（epoch millis） */
    suspend fun getFetchLog(): Map<Pair<String, YearMonth>, Long>
    suspend fun markFetched(symbol: String, month: YearMonth, fetchedAtEpochMillis: Long)
}
