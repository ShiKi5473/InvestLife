package tw.com.investlife

import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.util.ThousandsSeparatorVisualTransformation
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal

class DecimalInputUtilsTest {

    @Test
    fun toDecimalInputOrNull_handlesCommasWhitespaceAndInvalid() {
        assertNull("".toDecimalInputOrNull())
        assertNull("   ".toDecimalInputOrNull())
        assertNull("abc".toDecimalInputOrNull())
        assertEquals(0, "1000".toDecimalInputOrNull()!!.compareTo(BigDecimal("1000")))
        assertEquals(0, " 1,234,567.89 ".toDecimalInputOrNull()!!.compareTo(BigDecimal("1234567.89")))
        assertEquals(0, "1，000，500".toDecimalInputOrNull()!!.compareTo(BigDecimal("1000500")))
        assertEquals(0, "-2500.5".toDecimalInputOrNull()!!.compareTo(BigDecimal("-2500.5")))
        // 錯誤的逗號位置不可被當成千分位移除（例如 52,3 不可變成 523）
        assertNull("52,3".toDecimalInputOrNull())
        assertNull("52，3".toDecimalInputOrNull())
        assertNull("1,23".toDecimalInputOrNull())
        assertNull("1,,000".toDecimalInputOrNull())
        assertNull(",100".toDecimalInputOrNull())
    }

    @Test
    fun thousandsSeparatorVisualTransformation_formatsAndMapsOffsetsSafely() {
        val transformation = ThousandsSeparatorVisualTransformation()

        val cases = listOf(
            "" to "",
            "0" to "0",
            "123" to "123",
            "1234" to "1,234",
            "123456" to "123,456",
            "1234567" to "1,234,567",
            "1234567.89" to "1,234,567.89",
            "-12345.67" to "-12,345.67",
            "1234." to "1,234.",
            ".5" to ".5",
            "abc" to "abc",
        )

        for ((raw, expected) in cases) {
            val transformed = transformation.filter(AnnotatedString(raw))
            assertEquals("Formatting failed for '$raw'", expected, transformed.text.text)

            val mapping = transformed.offsetMapping
            for (origOffset in 0..raw.length) {
                val mapped = mapping.originalToTransformed(origOffset)
                assertTrue(
                    "origToTrans out of bounds for '$raw' at $origOffset -> $mapped",
                    mapped in 0..expected.length,
                )
            }
            for (transOffset in 0..expected.length) {
                val mapped = mapping.transformedToOriginal(transOffset)
                assertTrue(
                    "transToOrig out of bounds for '$raw' at $transOffset -> $mapped",
                    mapped in 0..raw.length,
                )
            }
            assertEquals(expected.length, mapping.originalToTransformed(raw.length))
            assertEquals(raw.length, mapping.transformedToOriginal(expected.length))
        }

        // 游標精準對應檢查："1234567" -> "1,234,567"
        val result = transformation.filter(AnnotatedString("1234567"))
        assertEquals(0, result.offsetMapping.originalToTransformed(0))
        assertEquals(2, result.offsetMapping.originalToTransformed(1)) // '1' 後在逗號之後 -> "1,|234,567"
        assertEquals(6, result.offsetMapping.originalToTransformed(4)) // "1,234,|567"
        assertEquals(1, result.offsetMapping.transformedToOriginal(2))
        assertEquals(4, result.offsetMapping.transformedToOriginal(5)) // 逗號位置退回原始索引 4
    }
}
