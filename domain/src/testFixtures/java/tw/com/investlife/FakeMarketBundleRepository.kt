package tw.com.investlife

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import tw.com.investlife.domain.model.BundleFileState
import tw.com.investlife.domain.model.EtfSectorWeight
import tw.com.investlife.domain.model.EtfTopHolding
import tw.com.investlife.domain.model.HolidayTradingCalendar
import tw.com.investlife.domain.model.MarketHoliday
import tw.com.investlife.domain.model.MarketMetadata
import tw.com.investlife.domain.model.TradingCalendar
import tw.com.investlife.domain.model.UserMetadataOverride
import tw.com.investlife.domain.repository.MarketBundleRepository
import java.time.LocalDate

/** 只提供休市日，其他資料一律為空 */
class FakeMarketBundleRepository(
    private val holidayDates: Set<LocalDate> = emptySet(),
) : MarketBundleRepository {
    override suspend fun getAllMetadata(): List<MarketMetadata> = emptyList()
    override suspend fun getMetadataBySymbols(symbols: Collection<String>): List<MarketMetadata> = emptyList()
    override suspend fun replaceAllMetadata(
        metadata: List<MarketMetadata>,
        sectorWeights: List<EtfSectorWeight>,
        topHoldings: List<EtfTopHolding>,
    ) = Unit
    override suspend fun getAllSectorWeights(): List<EtfSectorWeight> = emptyList()
    override suspend fun getAllTopHoldings(): List<EtfTopHolding> = emptyList()
    override suspend fun getAllUserOverrides(): List<UserMetadataOverride> = emptyList()
    override suspend fun upsertUserOverride(override: UserMetadataOverride) = Unit
    override suspend fun deleteUserOverride(symbol: String) = Unit
    override suspend fun getAllHolidays(): List<MarketHoliday> =
        holidayDates.map { MarketHoliday(date = it, name = "Holiday") }
    override fun observeAllHolidays(): Flow<List<MarketHoliday>> =
        MutableStateFlow(holidayDates.map { MarketHoliday(date = it, name = "Holiday") })
    override suspend fun replaceHolidays(year: Int, holidays: List<MarketHoliday>) = Unit
    override suspend fun getAllFileStates(): Map<String, BundleFileState> = emptyMap()
    override suspend fun upsertFileState(state: BundleFileState) = Unit
    override suspend fun loadTradingCalendar(): TradingCalendar =
        HolidayTradingCalendar(holidayDates)
}
