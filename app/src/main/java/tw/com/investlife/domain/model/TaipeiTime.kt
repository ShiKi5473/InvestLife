package tw.com.investlife.domain.model

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** 台股的日期一律以台北時間為準，不受手機時區影響 */
val TAIPEI_ZONE: ZoneId = ZoneId.of("Asia/Taipei")

private val MARKET_CLOSE: LocalTime = LocalTime.of(13, 30)

/** 目前應以哪個交易日的收盤價估值；收盤前與休市日都往前找最近的交易日 */
fun resolveValuationTradingDate(
    now: ZonedDateTime = ZonedDateTime.now(TAIPEI_ZONE),
    calendar: TradingCalendar = WeekendOnlyTradingCalendar,
): LocalDate {
    val taipeiNow = now.withZoneSameInstant(TAIPEI_ZONE)
    var targetDate = if (taipeiNow.toLocalTime().isBefore(MARKET_CLOSE)) {
        taipeiNow.toLocalDate().minusDays(1)
    } else {
        taipeiNow.toLocalDate()
    }
    while (!calendar.isTradingDay(targetDate)) {
        targetDate = targetDate.minusDays(1)
    }
    return targetDate
}
