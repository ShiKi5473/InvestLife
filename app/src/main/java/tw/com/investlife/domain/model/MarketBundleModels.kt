package tw.com.investlife.domain.model

import java.math.BigDecimal
import java.time.LocalDate

data class MarketMetadata(
    val symbol: String,
    val name: String,
    val exchange: String,
    val market: String = "TW",
    val currency: String = "TWD",
    val isin: String? = null,
    val assetType: String,
    val industryCode: String? = null,
    val industryName: String? = null,
    val gicsSector: String? = null,
    val etfScope: String? = null,
    val exposureMultiplier: BigDecimal = BigDecimal.ONE,
    val proxySymbol: String? = null,
    val updatedAtEpochMillis: Long,
)

data class EtfSectorWeight(
    val etfSymbol: String,
    val sector: String,
    val weight: BigDecimal,
)

data class EtfTopHolding(
    val etfSymbol: String,
    val holdingSymbol: String,
    val weight: BigDecimal,
)

data class UserMetadataOverride(
    val symbol: String,
    val industryName: String? = null,
    val etfScope: String? = null,
    val exposureMultiplier: BigDecimal? = null,
    val proxySymbol: String? = null,
    val note: String = "",
)

data class MarketHoliday(
    val date: LocalDate,
    val name: String,
)

data class BundleFileState(
    val path: String,
    val sha256: String,
    val appliedAtEpochMillis: Long,
)
