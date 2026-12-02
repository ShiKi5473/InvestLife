package tw.com.investlife.domain.model

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * 交易日曆：判斷是否為台股開市日、尋找前後最近交易日，並指出該年份是否有已同步的官方休市日曆。
 */
interface TradingCalendar {
    fun isTradingDay(date: LocalDate): Boolean

    fun previousTradingDay(date: LocalDate): LocalDate {
        var cursor = date.minusDays(1)
        while (!isTradingDay(cursor)) {
            cursor = cursor.minusDays(1)
        }
        return cursor
    }

    fun nextTradingDay(date: LocalDate): LocalDate {
        var cursor = date.plusDays(1)
        while (!isTradingDay(cursor)) {
            cursor = cursor.plusDays(1)
        }
        return cursor
    }

    /** 該年度是否已有實際休市日曆資料；false 時僅退回週末判斷 */
    fun isConfirmed(year: Int): Boolean
}

/**
 * 無日曆資料時的預設實作：僅排除週六日，所有年份 [isConfirmed] 皆為 false。
 */
object WeekendOnlyTradingCalendar : TradingCalendar {
    override fun isTradingDay(date: LocalDate): Boolean =
        date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY

    override fun isConfirmed(year: Int): Boolean = false
}

/**
 * 結合週末與官方休市日（`market_holidays`）的交易日曆。
 * 若某年度尚無任何休市紀錄（例如尚未取得隔年日曆），該年自動退回僅判斷週末且 [isConfirmed] 回傳 false。
 */
class HolidayTradingCalendar(
    private val holidays: Set<LocalDate>,
    private val confirmedYears: Set<Int> = holidays.map { it.year }.toSet(),
) : TradingCalendar {
    override fun isTradingDay(date: LocalDate): Boolean {
        if (date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY) {
            return false
        }
        if (date.year in confirmedYears && date in holidays) {
            return false
        }
        return true
    }

    override fun isConfirmed(year: Int): Boolean = year in confirmedYears
}
