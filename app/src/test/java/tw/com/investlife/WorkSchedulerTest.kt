package tw.com.investlife

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.workDataOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.resolveValuationTradingDate
import tw.com.investlife.worker.WorkScheduler
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

class WorkSchedulerTest {

    private data class RecordedWork(
        val name: String,
        val policy: ExistingWorkPolicy,
        val request: OneTimeWorkRequest,
    )

    @Test
    fun resolveValuationTradingDate_beforeMarketCloseUsesPreviousTradingDayAndSkipsWeekend() {
        val zone = TAIPEI_ZONE
        // 週一凌晨 01:00 補跑，應歸屬上週五
        val mondayEarlyMorning = ZonedDateTime.of(2026, 11, 30, 1, 0, 0, 0, zone)
        assertEquals(LocalDate.of(2026, 11, 27), resolveValuationTradingDate(mondayEarlyMorning))

        // 週五收盤後 15:00，應歸屬當日週五
        val fridayAfterClose = ZonedDateTime.of(2026, 11, 27, 15, 0, 0, 0, zone)
        assertEquals(LocalDate.of(2026, 11, 27), resolveValuationTradingDate(fridayAfterClose))

        // 週日中午觸發，應退回週五
        val sundayNoon = ZonedDateTime.of(2026, 11, 29, 12, 0, 0, 0, zone)
        assertEquals(LocalDate.of(2026, 11, 27), resolveValuationTradingDate(sundayNoon))
    }

    @Test
    fun computeDelayUntil_fridayAfterCloseSkipsWeekendToNextMonday1430() {
        val friday1500 = ZonedDateTime.of(2026, 11, 27, 15, 0, 0, 0, TAIPEI_ZONE)
        val monday1430 = ZonedDateTime.of(2026, 11, 30, 14, 30, 0, 0, TAIPEI_ZONE)
        val delay = WorkScheduler.computeDelayUntil(
            targetTime = LocalTime.of(14, 30),
            now = friday1500,
            skipWeekends = true,
        )

        assertEquals(Duration.between(friday1500, monday1430), delay)
        assertEquals(LocalDate.of(2026, 11, 30), friday1500.plus(delay).toLocalDate())
    }

    @Test
    fun scheduleDailyTasks_usesKeepOnStartupAndReplaceOnSelfReschedule() {
        val recorded = mutableListOf<RecordedWork>()
        val scheduler = WorkScheduler(
            testEnqueueWork = { name, policy, request ->
                recorded.add(RecordedWork(name, policy, request))
            },
        )

        scheduler.scheduleDailyTasks(ExistingWorkPolicy.KEEP)
        assertEquals(3, recorded.size)
        assertEquals(WorkScheduler.DAILY_CLOSING_SYNC_WORK, recorded[0].name)
        assertEquals(ExistingWorkPolicy.KEEP, recorded[0].policy)
        assertTrue(WorkScheduler.shouldSelfRescheduleClosingSync(recorded[0].request.workSpec.input))
        assertEquals(WorkScheduler.DAILY_DIVIDEND_CHECK_WORK, recorded[1].name)
        assertEquals(ExistingWorkPolicy.KEEP, recorded[1].policy)
        assertEquals(WorkScheduler.DAILY_STATIC_BUNDLE_SYNC_WORK, recorded[2].name)
        assertEquals(ExistingWorkPolicy.KEEP, recorded[2].policy)

        recorded.clear()
        scheduler.scheduleClosingSyncAt1430()
        scheduler.scheduleDividendCheckAt0830()
        assertEquals(ExistingWorkPolicy.REPLACE, recorded[0].policy)
        assertEquals(ExistingWorkPolicy.REPLACE, recorded[1].policy)
    }

    @Test
    fun triggerImmediateClosingSync_marksFlagToSkipSelfReschedule() {
        val recorded = mutableListOf<RecordedWork>()
        val scheduler = WorkScheduler(
            testEnqueueWork = { name, policy, request ->
                recorded.add(RecordedWork(name, policy, request))
            },
        )

        scheduler.triggerImmediateClosingSync()
        assertEquals(1, recorded.size)
        assertEquals(WorkScheduler.IMMEDIATE_CLOSING_SYNC_WORK, recorded[0].name)
        assertEquals(ExistingWorkPolicy.REPLACE, recorded[0].policy)
        assertFalse(WorkScheduler.shouldSelfRescheduleClosingSync(recorded[0].request.workSpec.input))

        assertTrue(
            WorkScheduler.shouldSelfRescheduleClosingSync(
                workDataOf(WorkScheduler.KEY_IS_IMMEDIATE_SYNC to false),
            ),
        )
        assertFalse(
            WorkScheduler.shouldSelfRescheduleClosingSync(
                workDataOf(WorkScheduler.KEY_IS_IMMEDIATE_SYNC to true),
            ),
        )
    }
}
