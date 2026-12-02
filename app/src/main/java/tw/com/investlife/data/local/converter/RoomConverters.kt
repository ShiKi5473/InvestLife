package tw.com.investlife.data.local.converter

import androidx.room.TypeConverter
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.CreditLoanAmortization
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanStatus
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.RecurringExecutionMode
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringHolidayPolicy
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringScheduleType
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

    @TypeConverter
    fun fromPledgeLoanType(type: PledgeLoanType?): String? = type?.name

    @TypeConverter
    fun toPledgeLoanType(raw: String?): PledgeLoanType? =
        raw?.let { name -> PledgeLoanType.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromPledgeLoanStatus(status: PledgeLoanStatus?): String? = status?.name

    @TypeConverter
    fun toPledgeLoanStatus(raw: String?): PledgeLoanStatus? =
        raw?.let { name -> PledgeLoanStatus.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromPledgeCollateralSource(source: PledgeCollateralSource?): String? = source?.name

    @TypeConverter
    fun toPledgeCollateralSource(raw: String?): PledgeCollateralSource? =
        raw?.let { name -> PledgeCollateralSource.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromPledgeLoanEventType(type: PledgeLoanEventType?): String? = type?.name

    @TypeConverter
    fun toPledgeLoanEventType(raw: String?): PledgeLoanEventType? =
        raw?.let { name -> PledgeLoanEventType.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromCreditLoanAmortization(value: CreditLoanAmortization?): String? = value?.name

    @TypeConverter
    fun toCreditLoanAmortization(raw: String?): CreditLoanAmortization? =
        raw?.let { name -> CreditLoanAmortization.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromCreditLoanStatus(value: CreditLoanStatus?): String? = value?.name

    @TypeConverter
    fun toCreditLoanStatus(raw: String?): CreditLoanStatus? =
        raw?.let { name -> CreditLoanStatus.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromCreditLoanFundSource(value: CreditLoanFundSource?): String? = value?.name

    @TypeConverter
    fun toCreditLoanFundSource(raw: String?): CreditLoanFundSource? =
        raw?.let { name -> CreditLoanFundSource.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromRecurringScheduleType(value: RecurringScheduleType?): String? = value?.name

    @TypeConverter
    fun toRecurringScheduleType(raw: String?): RecurringScheduleType? =
        raw?.let { name -> RecurringScheduleType.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromRecurringFrequencyType(value: RecurringFrequencyType?): String? = value?.name

    @TypeConverter
    fun toRecurringFrequencyType(raw: String?): RecurringFrequencyType? =
        raw?.let { name -> RecurringFrequencyType.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromRecurringHolidayPolicy(value: RecurringHolidayPolicy?): String? = value?.name

    @TypeConverter
    fun toRecurringHolidayPolicy(raw: String?): RecurringHolidayPolicy? =
        raw?.let { name -> RecurringHolidayPolicy.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromRecurringExecutionMode(value: RecurringExecutionMode?): String? = value?.name

    @TypeConverter
    fun toRecurringExecutionMode(raw: String?): RecurringExecutionMode? =
        raw?.let { name -> RecurringExecutionMode.entries.firstOrNull { it.name == name } }

    @TypeConverter
    fun fromRecurringOccurrenceStatus(value: RecurringOccurrenceStatus?): String? = value?.name

    @TypeConverter
    fun toRecurringOccurrenceStatus(raw: String?): RecurringOccurrenceStatus? =
        raw?.let { name -> RecurringOccurrenceStatus.entries.firstOrNull { it.name == name } }
}
