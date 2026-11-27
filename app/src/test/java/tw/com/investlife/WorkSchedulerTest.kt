package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.worker.WorkScheduler
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

class WorkSchedulerTest {

    @Test
    fun resolveValuationTradingDate_beforeMarketCloseUsesPreviousTradingDayAndSkipsWeekend() {
        val zone = WorkScheduler.TAIPEI_ZONE
        // 週一凌晨 01:00 補跑，應歸屬上週五
        val mondayEarlyMorning = ZonedDateTime.of(2026, 11, 30, 1, 0, 0, 0, zone)
        assertEquals(LocalDate.of(2026, 11, 27), WorkScheduler.resolveValuationTradingDate(mondayEarlyMorning))

        // 週五收盤後 15:00，應歸屬當日週五
        val fridayAfterClose = ZonedDateTime.of(2026, 11, 27, 15, 0, 0, 0, zone)
        assertEquals(LocalDate.of(2026, 11, 27), WorkScheduler.resolveValuationTradingDate(fridayAfterClose))

        // 週日中午觸發，應退回週五
        val sundayNoon = ZonedDateTime.of(2026, 11, 29, 12, 0, 0, 0, zone)
        assertEquals(LocalDate.of(2026, 11, 27), WorkScheduler.resolveValuationTradingDate(sundayNoon))
    }

    @Test
    fun computeDelayUntil_fridayAfterCloseSkipsWeekendToNextMonday1430() {
        val friday1500 = ZonedDateTime.of(2026, 11, 27, 15, 0, 0, 0, WorkScheduler.TAIPEI_ZONE)
        val monday1430 = ZonedDateTime.of(2026, 11, 30, 14, 30, 0, 0, WorkScheduler.TAIPEI_ZONE)
        val delay = WorkScheduler.computeDelayUntil(
            targetTime = LocalTime.of(14, 30),
            now = friday1500,
            skipWeekends = true,
        )

        assertEquals(Duration.between(friday1500, monday1430), delay)
        assertEquals(LocalDate.of(2026, 11, 30), friday1500.plus(delay).toLocalDate())
    }
}
