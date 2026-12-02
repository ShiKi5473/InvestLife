package tw.com.investlife.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.RecurringExecutionMode
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringHolidayPolicy
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringScheduleType
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "recurring_schedules",
    indices = [Index(value = ["scheduleType", "targetId", "isEnabled"])],
)
data class RecurringScheduleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val scheduleType: RecurringScheduleType,
    val targetId: Long,
    val stockSymbol: String? = null,
    val amount: BigDecimal? = null,
    val shares: BigDecimal? = null,
    @ColumnInfo(defaultValue = "EXTERNAL_FUNDS")
    val fundSource: CreditLoanFundSource = CreditLoanFundSource.EXTERNAL_FUNDS,
    val frequencyType: RecurringFrequencyType,
    val daysSpec: String,
    @ColumnInfo(defaultValue = "NEXT_TRADING_DAY")
    val holidayPolicy: RecurringHolidayPolicy = RecurringHolidayPolicy.NEXT_TRADING_DAY,
    @ColumnInfo(defaultValue = "PENDING_CONFIRMATION")
    val executionMode: RecurringExecutionMode = RecurringExecutionMode.PENDING_CONFIRMATION,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    @ColumnInfo(defaultValue = "1")
    val isEnabled: Boolean = true,
    val lastProcessedDate: LocalDate? = null,
    @ColumnInfo(defaultValue = "")
    val note: String = "",
)

@Entity(
    tableName = "recurring_occurrences",
    primaryKeys = ["scheduleId", "dueDate"],
    foreignKeys = [
        ForeignKey(
            entity = RecurringScheduleEntity::class,
            parentColumns = ["id"],
            childColumns = ["scheduleId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["status", "scheduledFor"])],
)
data class RecurringOccurrenceEntity(
    val scheduleId: Long,
    val dueDate: LocalDate,
    val scheduledFor: LocalDate,
    @ColumnInfo(defaultValue = "PENDING")
    val status: RecurringOccurrenceStatus = RecurringOccurrenceStatus.PENDING,
    val resultRefId: Long? = null,
    @ColumnInfo(defaultValue = "0")
    val calendarConfirmed: Boolean = false,
    val createdAt: Long = 0L,
)
