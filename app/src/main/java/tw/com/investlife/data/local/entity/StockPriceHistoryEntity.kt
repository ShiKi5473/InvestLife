package tw.com.investlife.data.local.entity

import androidx.room.Entity
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 歷史收盤價快取（v5）。複合主鍵 (symbol, date)。
 */
@Entity(
    tableName = "stock_price_history",
    primaryKeys = ["symbol", "date"],
)
data class StockPriceHistoryEntity(
    val symbol: String,
    val date: LocalDate,
    val close: BigDecimal,
)

/**
 * 歷史收盤價逐月下載紀錄（v5）。yearMonth 格式為 "yyyy-MM"。
 * 下載時間晚於該月月底即視為完整月份，之後不再重抓。
 */
@Entity(
    tableName = "price_history_fetch_log",
    primaryKeys = ["symbol", "yearMonth"],
)
data class PriceHistoryFetchLogEntity(
    val symbol: String,
    val yearMonth: String,
    val fetchedAtEpochMillis: Long,
)
