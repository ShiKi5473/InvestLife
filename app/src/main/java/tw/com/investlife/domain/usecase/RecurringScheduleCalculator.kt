package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringHolidayPolicy
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.TradingCalendar
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.domain.usecase.DueScheduleInstance
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

@Immutable
data class DueScheduleInstance(
    val dueDate: LocalDate,
    val scheduledFor: LocalDate,
    val calendarConfirmed: Boolean,
)

/** 每月扣款日的輸入內容；[invalidTokens] 為不是 1–31 的部分 */
@Immutable
data class MonthlyDaysInput(
    val days: List<Int>,
    val invalidTokens: List<String>,
) {
    val isValid: Boolean get() = days.isNotEmpty() && invalidTokens.isEmpty()
}

@Immutable
data class PendingDcaItem(
    val scheduleId: Long,
    val accountId: Long,
    val accountName: String,
    val dueDate: LocalDate,
    val scheduledFor: LocalDate,
    val stockSymbol: String,
    val stockName: String,
    val budgetAmount: BigDecimal?,
    val draft: LedgerDraft.TradeDraft,
)

/**
 * 定期排程展開與定期定額整數股數反推（純 [BigDecimal] 與 [LocalDate]）。
 */
class RecurringScheduleCalculator @Inject constructor() {

    fun parseMonthlyDays(daysSpec: String): List<Int> = readMonthlyDays(daysSpec).days

    fun parseWeeklyDays(daysSpec: String): Set<DayOfWeek> = daysSpec
        .split(',', ' ', '、')
        .asSequence()
        .mapNotNull { token -> parseDayOfWeekToken(token.trim()) }
        .toSet()

    fun isValidDaysSpec(
        frequencyType: RecurringFrequencyType,
        daysSpec: String,
    ): Boolean = when (frequencyType) {
        RecurringFrequencyType.MONTHLY_DAYS -> readMonthlyDays(daysSpec).isValid
        RecurringFrequencyType.WEEKLY_DAYS -> parseWeeklyDays(daysSpec).isNotEmpty()
    }

    fun applyHolidayPolicy(
        dueDate: LocalDate,
        policy: RecurringHolidayPolicy,
        calendar: TradingCalendar,
    ): LocalDate = when (policy) {
        RecurringHolidayPolicy.CALENDAR_DAY -> dueDate
        RecurringHolidayPolicy.NEXT_TRADING_DAY ->
            if (calendar.isTradingDay(dueDate)) dueDate else calendar.nextTradingDay(dueDate)
        RecurringHolidayPolicy.PREVIOUS_TRADING_DAY ->
            if (calendar.isTradingDay(dueDate)) dueDate else calendar.previousTradingDay(dueDate)
    }

    /**
     * 從 `max(schedule.startDate, fromDate)` 展開所有 `scheduledFor <= today` 的到期執行項目。
     * 掃描上界延伸至 `today + 14` 天（並受 `schedule.endDate` 限制），避免遇長假使用 `PREVIOUS_TRADING_DAY`
     * 時漏掉提前落於 `<= today` 的期別。
     */
    fun expandDueDates(
        schedule: RecurringSchedule,
        fromDate: LocalDate,
        today: LocalDate,
        calendar: TradingCalendar,
    ): List<DueScheduleInstance> {
        val instances = scheduledInstances(schedule, fromDate, today.plusDays(HOLIDAY_LOOKAHEAD_DAYS), calendar)
        return instances.filter { !it.scheduledFor.isAfter(today) }
    }

    /** 下一次執行（[today] 當天尚未處理者也算）；已超過結束日期時回傳 null。 */
    fun nextOccurrence(
        schedule: RecurringSchedule,
        today: LocalDate,
        calendar: TradingCalendar,
    ): DueScheduleInstance? {
        // 遇休市順延的期別，應執行日可能早於今天
        val earliestDue = today.minusDays(HOLIDAY_LOOKAHEAD_DAYS)
        val firstUnprocessed = schedule.lastProcessedDate?.plusDays(1) ?: schedule.startDate
        val fromDate = maxOf(earliestDue, firstUnprocessed, schedule.startDate)
        val scanHorizon = maxOf(fromDate, today).plusDays(NEXT_OCCURRENCE_SCAN_DAYS)
        return scheduledInstances(schedule, fromDate, scanHorizon, calendar)
            .filter { !it.scheduledFor.isBefore(today) }
            .minByOrNull { it.scheduledFor }
    }

    private fun scheduledInstances(
        schedule: RecurringSchedule,
        fromDate: LocalDate,
        scanHorizon: LocalDate,
        calendar: TradingCalendar,
    ): List<DueScheduleInstance> {
        val effectiveStart = if (fromDate.isAfter(schedule.startDate)) fromDate else schedule.startDate
        val effectiveEnd = schedule.endDate?.let { end ->
            if (end.isBefore(scanHorizon)) end else scanHorizon
        } ?: scanHorizon

        if (effectiveEnd.isBefore(effectiveStart)) return emptyList()

        val rawDueDates = when (schedule.frequencyType) {
            RecurringFrequencyType.MONTHLY_DAYS -> {
                val days = parseMonthlyDays(schedule.daysSpec)
                if (days.isEmpty()) return emptyList()
                buildList {
                    var ym = YearMonth.from(effectiveStart)
                    val endYm = YearMonth.from(effectiveEnd)
                    while (!ym.isAfter(endYm)) {
                        val maxDay = ym.lengthOfMonth()
                        val monthDates = days
                            .map { d -> ym.atDay(minOf(d, maxDay)) }
                            .distinct()
                            .filter { !it.isBefore(effectiveStart) && !it.isAfter(effectiveEnd) }
                        addAll(monthDates)
                        ym = ym.plusMonths(1)
                    }
                }
            }
            RecurringFrequencyType.WEEKLY_DAYS -> {
                val weekdays = parseWeeklyDays(schedule.daysSpec)
                if (weekdays.isEmpty()) return emptyList()
                buildList {
                    var cursor = effectiveStart
                    while (!cursor.isAfter(effectiveEnd)) {
                        if (cursor.dayOfWeek in weekdays) {
                            add(cursor)
                        }
                        cursor = cursor.plusDays(1)
                    }
                }
            }
        }

        return rawDueDates
            .asSequence()
            .map { due ->
                val scheduled = applyHolidayPolicy(due, schedule.holidayPolicy, calendar)
                val confirmed = if (schedule.holidayPolicy == RecurringHolidayPolicy.CALENDAR_DAY) {
                    true
                } else {
                    calendar.isConfirmed(due.year) && calendar.isConfirmed(scheduled.year)
                }
                DueScheduleInstance(
                    dueDate = due,
                    scheduledFor = scheduled,
                    calendarConfirmed = confirmed,
                )
            }
            .sortedBy { it.dueDate }
            .toList()
    }

    /**
     * 依預算 [budget] 與單價 [price] 反推最大整數買進股數 `s`，使 `s * price + fee(s * price) <= budget`。
     * 預算不足買進 1 股時回傳 `BigDecimal.ZERO`。
     */
    fun calculateDcaShares(
        budget: BigDecimal,
        price: BigDecimal,
        account: Account,
        stockSymbol: String,
        feeRoundingMode: FeeRoundingMode,
        tradeDate: LocalDate,
        costCalculator: CalculateTradeCostUseCase = CalculateTradeCostUseCase(),
    ): BigDecimal {
        if (budget.signum() <= 0 || price.signum() <= 0) return BigDecimal.ZERO
        val maxCandidate = budget.divide(price, 0, RoundingMode.DOWN).toLong()
        if (maxCandidate <= 0L) return BigDecimal.ZERO

        var lo = 1L
        var hi = maxCandidate
        var best = 0L
        while (lo <= hi) {
            val mid = lo + (hi - lo) / 2L
            val cost = costCalculator(
                account = account,
                stockSymbol = stockSymbol,
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal(mid),
                price = price,
                feeRoundingMode = feeRoundingMode,
                tradeDate = tradeDate,
            )
            if (cost.netAmount <= budget) {
                best = mid
                lo = mid + 1L
            } else {
                hi = mid - 1L
            }
        }
        return BigDecimal(best)
    }

    private fun parseDayOfWeekToken(raw: String): DayOfWeek? = when (raw.uppercase()) {
        "MON", "MONDAY", "1" -> DayOfWeek.MONDAY
        "TUE", "TUESDAY", "2" -> DayOfWeek.TUESDAY
        "WED", "WEDNESDAY", "3" -> DayOfWeek.WEDNESDAY
        "THU", "THURSDAY", "4" -> DayOfWeek.THURSDAY
        "FRI", "FRIDAY", "5" -> DayOfWeek.FRIDAY
        "SAT", "SATURDAY", "6" -> DayOfWeek.SATURDAY
        "SUN", "SUNDAY", "7" -> DayOfWeek.SUNDAY
        else -> null
    }

    fun buildPendingDcaItems(
        schedules: List<RecurringSchedule>,
        occurrences: List<RecurringOccurrence>,
        accountsById: Map<Long, Account>,
        quotesBySymbol: Map<String, StockQuote>,
        feeRoundingMode: FeeRoundingMode,
        today: LocalDate,
        costCalculator: CalculateTradeCostUseCase = CalculateTradeCostUseCase(),
    ): List<PendingDcaItem> {
        if (occurrences.isEmpty() || schedules.isEmpty()) return emptyList()
        val scheduleById = schedules.associateBy { it.id }
        return occurrences
            .asSequence()
            .filter { it.status == RecurringOccurrenceStatus.PENDING && !it.scheduledFor.isAfter(today) }
            .mapNotNull { occ ->
                val schedule = scheduleById[occ.scheduleId] ?: return@mapNotNull null
                if (schedule.scheduleType != RecurringScheduleType.STOCK_DCA) return@mapNotNull null
                val account = accountsById[schedule.targetId] ?: return@mapNotNull null
                val symbol = schedule.stockSymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val quote = quotesBySymbol[symbol]
                val price = quote?.lastPrice?.takeIf { it.signum() > 0 }
                val stockName = quote?.name?.takeIf { it.isNotBlank() }
                    ?: TwStockCatalog.seeds.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }?.name
                    ?: ""
                val shares = when {
                    schedule.shares != null && schedule.shares.signum() > 0 -> schedule.shares
                    schedule.amount != null && price != null -> calculateDcaShares(
                        budget = schedule.amount,
                        price = price,
                        account = account,
                        stockSymbol = symbol,
                        feeRoundingMode = feeRoundingMode,
                        tradeDate = occ.scheduledFor,
                        costCalculator = costCalculator,
                    ).takeIf { it.signum() > 0 }
                    else -> null
                }
                PendingDcaItem(
                    scheduleId = schedule.id,
                    accountId = account.id,
                    accountName = account.name,
                    dueDate = occ.dueDate,
                    scheduledFor = occ.scheduledFor,
                    stockSymbol = symbol,
                    stockName = stockName,
                    budgetAmount = schedule.amount,
                    draft = LedgerDraft.TradeDraft(
                        stockSymbol = symbol,
                        stockName = stockName,
                        tradeType = TradeType.BUY_CASH,
                        shares = shares,
                        price = price,
                        date = occ.scheduledFor,
                        note = schedule.note.ifBlank { "定期定額" },
                    ),
                )
            }
            .sortedWith(compareBy({ it.scheduledFor }, { it.accountId }, { it.scheduleId }))
            .toList()
    }

    companion object {
        private const val HOLIDAY_LOOKAHEAD_DAYS = 14L

        /** 每月排程兩期最多相隔 31 天，再加上連假順延 */
        private const val NEXT_OCCURRENCE_SCAN_DAYS = 31L + HOLIDAY_LOOKAHEAD_DAYS

        /** 中文輸入法常打出全形逗號與空格；「6日、16日」的單位也視為分隔 */
        private val MONTHLY_DAY_SEPARATORS = Regex("[,，、;；日號\\s\u3000]+")

        fun readMonthlyDays(input: String): MonthlyDaysInput {
            val tokens = input.split(MONTHLY_DAY_SEPARATORS).filter { it.isNotEmpty() }
            val (valid, invalid) = tokens.partition { it.toIntOrNull() in 1..31 }
            return MonthlyDaysInput(days = valid.map { it.toInt() }.distinct().sorted(), invalidTokens = invalid)
        }
    }
}
