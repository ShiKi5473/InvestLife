package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import tw.com.investlife.domain.model.BundleFileState
import tw.com.investlife.domain.model.EtfSectorWeight
import tw.com.investlife.domain.model.EtfTopHolding
import tw.com.investlife.domain.model.HolidayTradingCalendar
import tw.com.investlife.domain.model.MarketHoliday
import tw.com.investlife.domain.model.MarketMetadata
import tw.com.investlife.domain.model.TradingCalendar
import tw.com.investlife.domain.model.UserMetadataOverride
import tw.com.investlife.domain.model.WeekendOnlyTradingCalendar

interface MarketBundleRepository {
    suspend fun getAllMetadata(): List<MarketMetadata>
    suspend fun getMetadataBySymbols(symbols: Collection<String>): List<MarketMetadata>
    suspend fun replaceAllMetadata(
        metadata: List<MarketMetadata>,
        sectorWeights: List<EtfSectorWeight>,
        topHoldings: List<EtfTopHolding>,
    )

    suspend fun getAllSectorWeights(): List<EtfSectorWeight>
    suspend fun getAllTopHoldings(): List<EtfTopHolding>

    suspend fun getAllUserOverrides(): List<UserMetadataOverride>
    suspend fun upsertUserOverride(override: UserMetadataOverride)
    suspend fun deleteUserOverride(symbol: String)

    suspend fun getAllHolidays(): List<MarketHoliday>
    fun observeAllHolidays(): Flow<List<MarketHoliday>>

    /** 以 [holidays] 取代 [year] 全年的休市日（原本公布的休市日可能取消）；清單是空的則不變動 */
    suspend fun replaceHolidays(year: Int, holidays: List<MarketHoliday>)

    suspend fun getAllFileStates(): Map<String, BundleFileState>
    suspend fun upsertFileState(state: BundleFileState)

    fun observeBundleRevision(): Flow<Long> = flowOf(0L)

    suspend fun loadTradingCalendar(): TradingCalendar {
        return getAllHolidays().toTradingCalendar()
    }

    fun observeTradingCalendar(): Flow<TradingCalendar> = observeAllHolidays().map { it.toTradingCalendar() }
}

private fun List<MarketHoliday>.toTradingCalendar(): TradingCalendar =
    if (isEmpty()) WeekendOnlyTradingCalendar else HolidayTradingCalendar(map { it.date }.toSet())
