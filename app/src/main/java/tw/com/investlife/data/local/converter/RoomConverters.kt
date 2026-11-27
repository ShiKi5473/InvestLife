package tw.com.investlife.data.local.converter

import androidx.room.TypeConverter
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.TradeType
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Room TypeConverters：
 * - BigDecimal <-> String（使用 toPlainString() 避免科學記號與浮點誤差）
 * - LocalDate <-> Long (EpochDay)
 * - Enum <-> String
 */
class RoomConverters {
    @TypeConverter
    fun fromBigDecimal(value: BigDecimal?): String? = value?.toPlainString()

    @TypeConverter
    fun toBigDecimal(value: String?): BigDecimal? =
        value?.takeIf { it.isNotBlank() }?.let(::BigDecimal)

    @TypeConverter
    fun fromLocalDate(date: LocalDate?): Long? = date?.toEpochDay()

    @TypeConverter
    fun toLocalDate(epochDay: Long?): LocalDate? = epochDay?.let(LocalDate::ofEpochDay)

    @TypeConverter
    fun fromCashFlowType(type: CashFlowType?): String? = type?.name

    @TypeConverter
    fun toCashFlowType(raw: String?): CashFlowType? =
        raw?.let { name -> CashFlowType.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromTradeType(type: TradeType?): String? = type?.name

    @TypeConverter
    fun toTradeType(raw: String?): TradeType? =
        raw?.let { name -> TradeType.entries.firstOrNull { it.name == name } }
}
