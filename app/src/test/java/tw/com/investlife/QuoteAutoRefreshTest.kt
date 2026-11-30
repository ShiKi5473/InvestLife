package tw.com.investlife

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.data.remote.TwseClosingSyncService
import tw.com.investlife.data.remote.TwseMisResponseDto
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZonedDateTime

class QuoteAutoRefreshTest {

    @Test
    fun intradayAndPostCloseWindows_resolveTaipeiHoursAndWeekendsCorrectly() {
        val monday0900 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 9, 0), WorkScheduler.TAIPEI_ZONE)
        val monday1335 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 13, 35), WorkScheduler.TAIPEI_ZONE)
        val monday1400 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 14, 0), WorkScheduler.TAIPEI_ZONE)
        val monday1415 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 14, 15), WorkScheduler.TAIPEI_ZONE)
        val saturday1000 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 28, 10, 0), WorkScheduler.TAIPEI_ZONE)

        assertTrue(TwseClosingSyncService.isTaiwanMarketIntraday(monday0900))
        assertTrue(TwseClosingSyncService.isTaiwanMarketIntraday(monday1335))
        assertFalse(TwseClosingSyncService.isTaiwanMarketIntraday(monday1400))
        assertTrue(TwseClosingSyncService.isPostClosePreOfficialWindow(monday1400))
        assertFalse(TwseClosingSyncService.isPostClosePreOfficialWindow(monday1415))
        assertFalse(TwseClosingSyncService.isTaiwanMarketIntraday(saturday1000))
        assertFalse(TwseClosingSyncService.isPostClosePreOfficialWindow(saturday1000))
    }

    @Test
    fun latestExpectedClosingReleaseEpochMillis_picksPreviousTradingDayBefore1415() {
        val monday1000 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 10, 0), WorkScheduler.TAIPEI_ZONE)
        val friday1415 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 27, 14, 15), WorkScheduler.TAIPEI_ZONE)
        assertEquals(
            friday1415.toInstant().toEpochMilli(),
            TwseClosingSyncService.latestExpectedClosingReleaseEpochMillis(monday1000),
        )

        val monday1500 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 15, 0), WorkScheduler.TAIPEI_ZONE)
        val monday1415 = ZonedDateTime.of(LocalDateTime.of(2026, 11, 30, 14, 15), WorkScheduler.TAIPEI_ZONE)
        assertEquals(
            monday1415.toInstant().toEpochMilli(),
            TwseClosingSyncService.latestExpectedClosingReleaseEpochMillis(monday1500),
        )
    }

    @Test
    fun selectIntradayPrice_fallsBackCleanlyFromLastTradeToBidAskPrevClose() {
        assertEquals(
            BigDecimal("1045.00"),
            TwseClosingSyncService.selectIntradayPrice("1045.00", "1040.00_1035.00_", "1050.00_", "1030.00"),
        )
        assertEquals(
            BigDecimal("1040.00"),
            TwseClosingSyncService.selectIntradayPrice("-", "1040.00_1035.00_", "1050.00_", "1030.00"),
        )
        assertEquals(
            BigDecimal("1050.00"),
            TwseClosingSyncService.selectIntradayPrice("-", "-", "1050.00_1055.00_", "1030.00"),
        )
        assertEquals(
            BigDecimal("1030.00"),
            TwseClosingSyncService.selectIntradayPrice("-", "-", "-", "1030.00"),
        )
        assertNull(TwseClosingSyncService.selectIntradayPrice("-", "0", "-", "-"))
    }

    @Test
    fun twseMisResponseDto_decodesValidAndPlaceholderPayloads() {
        val raw = """
            {
              "rtcode": "0000",
              "msgArray": [
                {"c": "2330", "n": "台積電", "ex": "tse", "z": "1040.0000", "b": "1035.0000_", "a": "1045.0000_", "y": "1020.0000"},
                {"c": "00679B", "n": "元大美債20年", "ex": "otc", "z": "-", "b": "28.50_", "a": "28.55_", "y": "28.40"}
              ]
            }
        """.trimIndent()
        val parsed = Json { ignoreUnknownKeys = true }.decodeFromString<TwseMisResponseDto>(raw)
        assertEquals(2, parsed.msgArray.size)
        assertEquals("2330", parsed.msgArray[0].symbol)
        assertEquals("otc", parsed.msgArray[1].exchange)
    }
}
