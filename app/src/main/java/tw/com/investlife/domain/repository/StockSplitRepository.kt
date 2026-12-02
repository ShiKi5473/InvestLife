package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.StockSplit
import java.time.LocalDate

interface StockSplitRepository {
    fun observeAllSplits(): Flow<List<StockSplit>>
    suspend fun getSplitsForSymbolUpTo(stockSymbol: String, upToDate: LocalDate): List<StockSplit>
    suspend fun getAllSplitsUpTo(upToDate: LocalDate): List<StockSplit>
    suspend fun getById(id: Long): StockSplit?
    suspend fun upsert(split: StockSplit): Long
    suspend fun deleteById(id: Long)
}
