package tw.com.investlife.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 外部市場中繼資料（v6）：個股產業別與 ETF 追蹤／槓桿屬性（不納入備份，整包同步覆寫）。
 */
@Entity(tableName = "market_metadata")
data class MarketMetadataEntity(
    @PrimaryKey
    val symbol: String,
    val name: String,
    val exchange: String,
    @ColumnInfo(defaultValue = "'TW'")
    val market: String = "TW",
    @ColumnInfo(defaultValue = "'TWD'")
    val currency: String = "TWD",
    val isin: String? = null,
    val assetType: String,
    val industryCode: String? = null,
    val industryName: String? = null,
    val gicsSector: String? = null,
    val etfScope: String? = null,
    @ColumnInfo(defaultValue = "'1'")
    val exposureMultiplier: BigDecimal = BigDecimal.ONE,
    val proxySymbol: String? = null,
    val updatedAtEpochMillis: Long,
)

/**
 * ETF 產業權重拆分表（v6，不納入備份，隨 metadata 整包覆寫）。
 */
@Entity(
    tableName = "etf_sector_weights",
    primaryKeys = ["etfSymbol", "sector"],
)
data class EtfSectorWeightEntity(
    val etfSymbol: String,
    val sector: String,
    val weight: BigDecimal,
)

/**
 * ETF 前十大成分持股權重（v6，不納入備份，隨 metadata 整包覆寫）。
 */
@Entity(
    tableName = "etf_top_holdings",
    primaryKeys = ["etfSymbol", "holdingSymbol"],
)
data class EtfTopHoldingEntity(
    val etfSymbol: String,
    val holdingSymbol: String,
    val weight: BigDecimal,
)

/**
 * 使用者自訂證券屬性覆寫（v6，納入 JSON 備份）。
 */
@Entity(tableName = "user_metadata_override")
data class UserMetadataOverrideEntity(
    @PrimaryKey
    val symbol: String,
    val industryName: String? = null,
    val etfScope: String? = null,
    val exposureMultiplier: BigDecimal? = null,
    val proxySymbol: String? = null,
    @ColumnInfo(defaultValue = "''")
    val note: String = "",
)

/**
 * 台股休市日曆（v6，不納入備份）。date 以 EpochDay 儲存。
 */
@Entity(tableName = "market_holidays")
data class MarketHolidayEntity(
    @PrimaryKey
    val date: LocalDate,
    val name: String,
)

/**
 * 外部資料包已套用檔案紀錄（v6，記錄 sha256 以略過未變動檔案，不納入備份）。
 */
@Entity(tableName = "bundle_file_state")
data class BundleFileStateEntity(
    @PrimaryKey
    val path: String,
    val sha256: String,
    val appliedAtEpochMillis: Long,
)
