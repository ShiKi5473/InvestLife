package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.dao.StockPriceHistoryDao
import tw.com.investlife.data.local.entity.PriceHistoryFetchLogEntity
import tw.com.investlife.data.local.entity.StockPriceHistoryEntity
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.repository.StockPriceHistoryRepository
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StockPriceHistoryRepositoryImpl @Inject constructor(
    private val dao: StockPriceHistoryDao,
) : StockPriceHistoryRepository {

    override suspend fun getCloses(
        symbols: Collection<String>,
        from: LocalDate,
        to: LocalDate,
    ): List<HistoricalClose> {
        if (symbols.isEmpty()) return emptyList()
        return dao.getCloses(symbols.toList(), from, to)
            .map { HistoricalClose(symbol = it.symbol, date = it.date, close = it.close) }
    }

    override suspend fun getDistinctDatesInRange(from: LocalDate, to: LocalDate): List<LocalDate> =
        dao.getDistinctDatesInRange(from, to)

    override suspend fun upsertCloses(closes: List<HistoricalClose>) {
        if (closes.isEmpty()) return
        dao.upsertCloses(closes.map { StockPriceHistoryEntity(symbol = it.symbol, date = it.date, close = it.close) })
    }

    override fun observeCloseCount(): Flow<Int> = dao.observeCloseCount()

    override suspend fun getFetchLog(): Map<Pair<String, YearMonth>, Long> =
        dao.getFetchLog().mapNotNull { log ->
            runCatching { YearMonth.parse(log.yearMonth) }.getOrNull()
                ?.let { month -> (log.symbol to month) to log.fetchedAtEpochMillis }
        }.toMap()

    override suspend fun markFetched(symbol: String, month: YearMonth, fetchedAtEpochMillis: Long) {
        dao.upsertFetchLog(
            PriceHistoryFetchLogEntity(
                symbol = symbol,
                yearMonth = month.toString(),
                fetchedAtEpochMillis = fetchedAtEpochMillis,
            ),
        )
    }
}
