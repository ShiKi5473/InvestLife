package tw.com.investlife

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tw.com.investlife.data.local.converter.RoomConverters
import tw.com.investlife.data.remote.serializer.BigDecimalSerializer
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.ui.components.formatFinancial
import java.math.BigDecimal
import java.time.LocalDate

class FinancialPrecisionTest {

    @Test
    fun formatFinancial_formatsPositiveNegativeAndGroupingWithoutDouble() {
        assertEquals(
            "NT$ +1,842,650",
            BigDecimal("1842650").formatFinancial(
                scale = 0,
                showPlusSign = true,
                prefix = "NT$ ",
            ),
        )
        assertEquals(
            "NT$ -8,780.50",
            BigDecimal("-8780.5").formatFinancial(
                scale = 2,
                showPlusSign = true,
                prefix = "NT$ ",
            ),
        )
        assertEquals(
            "0.00%",
            BigDecimal.ZERO.formatFinancial(
                scale = 2,
                useGrouping = false,
                showPlusSign = true,
                suffix = "%",
            ),
        )
    }

    @Test
    fun roomConverters_preserveExactBigDecimalLocalDateAndEnums() {
        val converter = RoomConverters()
        val exact = BigDecimal("1055.5000")
        val stored = converter.fromBigDecimal(exact)
        assertEquals("1055.5000", stored)
        assertEquals(0, exact.compareTo(converter.toBigDecimal(stored)))
        assertNull(converter.toBigDecimal(null))
        assertNull(converter.toBigDecimal("  "))

        val date = LocalDate.of(2026, 5, 20)
        val epochDay = converter.fromLocalDate(date)
        assertEquals(date, converter.toLocalDate(epochDay))

        assertEquals(
            CashFlowType.REPLENISH,
            converter.toCashFlowType(converter.fromCashFlowType(CashFlowType.REPLENISH)),
        )
        assertEquals(
            TradeType.DAY_TRADE_SELL_FIRST,
            converter.toTradeType(converter.fromTradeType(TradeType.DAY_TRADE_SELL_FIRST)),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun cashFlow_rejectsNoteExceedingTenCharacters() {
        CashFlow(
            accountId = 1L,
            type = CashFlowType.ADD_CAPITAL,
            amount = BigDecimal("50000"),
            date = LocalDate.of(2026, 1, 10),
            note = "超過十個中文字元的備註內容",
        )
    }

    @Test
    fun bigDecimalSerializer_parsesCommaAndDashSafely() {
        val json = Json
        val parsed = json.decodeFromString(BigDecimalSerializer, "\"1,234.56\"")
        assertEquals(BigDecimal("1234.56"), parsed)

        val dash = json.decodeFromString(BigDecimalSerializer, "\"--\"")
        assertEquals(BigDecimal.ZERO, dash)
    }
}
