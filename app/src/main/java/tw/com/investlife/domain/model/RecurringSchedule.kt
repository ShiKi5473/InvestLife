package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

enum class RecurringScheduleType {
    /** 信用貸款定期還款 */
    CREDIT_LOAN_REPAYMENT,

    /** 股票／ETF 定期定額或定股買進 */
    STOCK_DCA,
}

enum class RecurringFrequencyType {
    /** 每月固定幾號（如 "6,16,26"） */
    MONTHLY_DAYS,

    /** 每週固定星期幾（如 "MON,THU"） */
    WEEKLY_DAYS,
}

enum class RecurringHolidayPolicy {
    /** 遇休市順延至下一個交易日 */
    NEXT_TRADING_DAY,

    /** 遇休市提前至前一個交易日 */
    PREVIOUS_TRADING_DAY,

    /** 依日曆日執行，不調整 */
    CALENDAR_DAY,
}

enum class RecurringExecutionMode {
    /** 產生待確認項目，由使用者點擊預填單確認記帳（預設） */
    PENDING_CONFIRMATION,

    /** 收盤同步完成後自動檢查現金並寫入交易 */
    AUTO_EXECUTE,
}

enum class RecurringOccurrenceStatus {
    PENDING,
    DONE,
    SKIPPED,
    INSUFFICIENT_CASH,
    FAILED,
}

@Immutable
data class RecurringSchedule(
    val id: Long = 0L,
    val scheduleType: RecurringScheduleType,
    /** CREDIT_LOAN_REPAYMENT -> loanId; STOCK_DCA -> accountId */
    val targetId: Long,
    val stockSymbol: String? = null,
    val amount: BigDecimal? = null,
    val shares: BigDecimal? = null,
    val fundSource: CreditLoanFundSource = CreditLoanFundSource.EXTERNAL_FUNDS,
    val frequencyType: RecurringFrequencyType,
    val daysSpec: String,
    val holidayPolicy: RecurringHolidayPolicy = RecurringHolidayPolicy.NEXT_TRADING_DAY,
    val executionMode: RecurringExecutionMode = RecurringExecutionMode.PENDING_CONFIRMATION,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    val isEnabled: Boolean = true,
    val lastProcessedDate: LocalDate? = null,
    val note: String = "",
)

@Immutable
data class RecurringOccurrence(
    val scheduleId: Long,
    val dueDate: LocalDate,
    val scheduledFor: LocalDate,
    val status: RecurringOccurrenceStatus = RecurringOccurrenceStatus.PENDING,
    val resultRefId: Long? = null,
    val calendarConfirmed: Boolean = false,
    val createdAt: Long = 0L,
)
