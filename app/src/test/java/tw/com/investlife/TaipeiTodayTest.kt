package tw.com.investlife

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.ui.account.editor.AccountEditorUiState
import tw.com.investlife.worker.WorkScheduler
import java.io.File
import java.time.LocalDate
import java.util.TimeZone

/** 手機設成其他時區時，「今天」仍要是台北的日期 */
class TaipeiTodayTest {

    private val originalTimeZone = TimeZone.getDefault()

    @After
    fun restoreTimeZone() = TimeZone.setDefault(originalTimeZone)

    @Test
    fun defaultDates_followTaipeiRegardlessOfDeviceTimeZone() {
        // 這兩個時區與台北合起來，任何時刻都至少有一個日期不同
        listOf("Etc/GMT+12", "Etc/GMT-14").forEach { zoneId ->
            TimeZone.setDefault(TimeZone.getTimeZone(zoneId))
            val today = LocalDate.now(WorkScheduler.TAIPEI_ZONE)

            assertEquals(zoneId, today, AccountEditorUiState().initialDate)
            val draft = LedgerIntentParser.parse("存入 5000").draft as LedgerDraft.CashFlowDraft
            assertEquals(zoneId, today, draft.date)
        }
    }

    @Test
    fun sources_neverUseDeviceTimeZoneForToday() {
        val offenders = File("src/main/java").walk()
            .filter { it.extension == "kt" && "LocalDate.now()" in it.readText() }
            .map { it.name }
            .toList()

        assertEquals("請改用 LocalDate.now(WorkScheduler.TAIPEI_ZONE)", emptyList<String>(), offenders)
    }
}
