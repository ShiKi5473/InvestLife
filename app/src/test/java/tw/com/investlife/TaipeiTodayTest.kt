package tw.com.investlife

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.ui.account.editor.AccountEditorUiState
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
            val today = LocalDate.now(TAIPEI_ZONE)

            assertEquals(zoneId, today, AccountEditorUiState().initialDate)
            val draft = LedgerIntentParser.parse("存入 5000").draft as LedgerDraft.CashFlowDraft
            assertEquals(zoneId, today, draft.date)
        }
    }

    @Test
    fun sources_neverUseDeviceTimeZoneForToday() {
        val offenders = listOf("src/main/java", "../domain/src/main/java")
            .map { File(it).also { dir -> assertTrue("找不到 $dir", dir.isDirectory) } }
            .flatMap { it.walk() }
            .filter { it.extension == "kt" && DEVICE_TIME_ZONE.containsMatchIn(it.readText()) }
            .map { it.name }

        assertEquals("日期與時間請指定 TAIPEI_ZONE", emptyList<String>(), offenders)
    }

    private companion object {
        val DEVICE_TIME_ZONE = Regex("""\b(LocalDate|LocalDateTime|LocalTime|YearMonth|ZonedDateTime)\.now\(\)|ZoneId\.systemDefault\(\)""")
    }
}
