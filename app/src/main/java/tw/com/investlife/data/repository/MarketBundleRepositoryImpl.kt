package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.MarketBundleDao
import tw.com.investlife.data.local.entity.BundleFileStateEntity
import tw.com.investlife.data.local.entity.EtfSectorWeightEntity
import tw.com.investlife.data.local.entity.EtfTopHoldingEntity
import tw.com.investlife.data.local.entity.MarketHolidayEntity
import tw.com.investlife.data.local.entity.MarketMetadataEntity
import tw.com.investlife.data.local.entity.UserMetadataOverrideEntity
import tw.com.investlife.domain.model.BundleFileState
import tw.com.investlife.domain.model.EtfSectorWeight
import tw.com.investlife.domain.model.EtfTopHolding
import tw.com.investlife.domain.model.MarketHoliday
import tw.com.investlife.domain.model.MarketMetadata
import tw.com.investlife.domain.model.UserMetadataOverride
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.MarketBundleRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MarketBundleRepositoryImpl @Inject constructor(
    private val dao: MarketBundleDao,
    private val transactionRunner: DatabaseTransactionRunner,
) : MarketBundleRepository {

    override suspend fun getAllMetadata(): List<MarketMetadata> =
        dao.getAllMetadata().map { it.toDomain() }

    override suspend fun getMetadataBySymbols(symbols: Collection<String>): List<MarketMetadata> {
        val normalized = symbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        if (normalized.isEmpty()) return emptyList()
        return normalized.chunked(500).flatMap { chunk ->
            dao.getMetadataBySymbols(chunk).map { it.toDomain() }
        }
    }

    override suspend fun replaceAllMetadata(
        metadata: List<MarketMetadata>,
        sectorWeights: List<EtfSectorWeight>,
        topHoldings: List<EtfTopHolding>,
    ) {
        transactionRunner {
            dao.deleteAllTopHoldings()
            dao.deleteAllSectorWeights()
            dao.deleteAllMetadata()
            if (metadata.isNotEmpty()) {
                metadata.chunked(500).forEach { dao.upsertMetadata(it.map { m -> m.toEntity() }) }
            }
            if (sectorWeights.isNotEmpty()) {
                sectorWeights.chunked(500).forEach {
                    dao.upsertSectorWeights(it.map { w -> EtfSectorWeightEntity(w.etfSymbol, w.sector, w.weight) })
                }
            }
            if (topHoldings.isNotEmpty()) {
                topHoldings.chunked(500).forEach {
                    dao.upsertTopHoldings(it.map { h -> EtfTopHoldingEntity(h.etfSymbol, h.holdingSymbol, h.weight) })
                }
            }
        }
    }

    override suspend fun getAllSectorWeights(): List<EtfSectorWeight> =
        dao.getAllSectorWeights().map { EtfSectorWeight(it.etfSymbol, it.sector, it.weight) }

    override suspend fun getAllTopHoldings(): List<EtfTopHolding> =
        dao.getAllTopHoldings().map { EtfTopHolding(it.etfSymbol, it.holdingSymbol, it.weight) }

    override suspend fun getAllUserOverrides(): List<UserMetadataOverride> =
        dao.getAllUserOverrides().map { it.toDomain() }

    override suspend fun upsertUserOverride(override: UserMetadataOverride) {
        dao.upsertUserOverride(override.toEntity())
    }

    override suspend fun deleteUserOverride(symbol: String) {
        dao.deleteUserOverride(symbol.trim().uppercase())
    }

    override suspend fun getAllHolidays(): List<MarketHoliday> =
        dao.getAllHolidays().map { MarketHoliday(it.date, it.name) }

    override fun observeAllHolidays(): Flow<List<MarketHoliday>> =
        dao.observeAllHolidays().map { list -> list.map { MarketHoliday(it.date, it.name) } }

    override suspend fun replaceHolidays(year: Int, holidays: List<MarketHoliday>) {
        if (holidays.isEmpty()) return
        transactionRunner {
            // 新清單明顯變少多半是來源不完整，只新增不刪除，避免把春節等假日當成交易日
            val existingCount = dao.getAllHolidays().count { it.date.year == year }
            if (holidays.size * 2 >= existingCount) {
                dao.deleteHolidaysBetween(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))
            }
            dao.upsertHolidays(holidays.map { MarketHolidayEntity(it.date, it.name) })
        }
    }

    override suspend fun getAllFileStates(): Map<String, BundleFileState> =
        dao.getAllFileStates().associate { it.path to BundleFileState(it.path, it.sha256, it.appliedAtEpochMillis) }

    override suspend fun upsertFileState(state: BundleFileState) {
        dao.upsertFileState(BundleFileStateEntity(state.path, state.sha256, state.appliedAtEpochMillis))
    }

    override fun observeBundleRevision(): Flow<Long> =
        combine(dao.observeMetadataRevision(), dao.observeUserOverrides()) { metaRev, overrides ->
            metaRev * 31L + overrides.hashCode().toLong()
        }

    private fun MarketMetadataEntity.toDomain() = MarketMetadata(
        symbol = symbol,
        name = name,
        exchange = exchange,
        market = market,
        currency = currency,
        isin = isin,
        assetType = assetType,
        industryCode = industryCode,
        industryName = industryName,
        gicsSector = gicsSector,
        etfScope = etfScope,
        exposureMultiplier = exposureMultiplier,
        proxySymbol = proxySymbol,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

    private fun MarketMetadata.toEntity() = MarketMetadataEntity(
        symbol = symbol.trim().uppercase(),
        name = name,
        exchange = exchange,
        market = market,
        currency = currency,
        isin = isin,
        assetType = assetType,
        industryCode = industryCode,
        industryName = industryName,
        gicsSector = gicsSector,
        etfScope = etfScope,
        exposureMultiplier = exposureMultiplier,
        proxySymbol = proxySymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
        updatedAtEpochMillis = updatedAtEpochMillis,
    )

    private fun UserMetadataOverrideEntity.toDomain() = UserMetadataOverride(
        symbol = symbol,
        industryName = industryName,
        etfScope = etfScope,
        exposureMultiplier = exposureMultiplier,
        proxySymbol = proxySymbol,
        note = note,
    )

    private fun UserMetadataOverride.toEntity() = UserMetadataOverrideEntity(
        symbol = symbol.trim().uppercase(),
        industryName = industryName,
        etfScope = etfScope,
        exposureMultiplier = exposureMultiplier,
        proxySymbol = proxySymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
        note = note,
    )
}
