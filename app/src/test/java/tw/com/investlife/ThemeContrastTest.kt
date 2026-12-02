package tw.com.investlife

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.ui.theme.DarkBackground
import tw.com.investlife.ui.theme.DarkCardBackground
import tw.com.investlife.ui.theme.DarkSurfaceElevated
import tw.com.investlife.ui.theme.DarkSurfaceVariant
import tw.com.investlife.ui.theme.DarkTextMuted
import tw.com.investlife.ui.theme.LightBackground
import tw.com.investlife.ui.theme.LightCardBackground
import tw.com.investlife.ui.theme.LightSurfaceElevated
import tw.com.investlife.ui.theme.LightSurfaceVariant
import tw.com.investlife.ui.theme.LightTextMuted
import tw.com.investlife.ui.theme.OnStatusDangerDark
import tw.com.investlife.ui.theme.StatusDangerDark
import tw.com.investlife.ui.theme.StatusDangerLight
import tw.com.investlife.ui.theme.StockUpLight
import kotlin.math.pow

class ThemeContrastTest {

    private fun linearizeChannel(channel: Float): Double {
        val c = channel.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun relativeLuminance(color: Color): Double =
        0.2126 * linearizeChannel(color.red) +
            0.7152 * linearizeChannel(color.green) +
            0.0722 * linearizeChannel(color.blue)

    private fun wcagContrastRatio(foreground: Color, background: Color): Double {
        val l1 = relativeLuminance(foreground)
        val l2 = relativeLuminance(background)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun darkAndLightMutedText_meetWcagAaNormalTextContrastOnAllSurfaces() {
        val pairs = listOf(
            "DarkTextMuted vs DarkBackground" to (DarkTextMuted to DarkBackground),
            "DarkTextMuted vs DarkCardBackground" to (DarkTextMuted to DarkCardBackground),
            "DarkTextMuted vs DarkSurfaceElevated" to (DarkTextMuted to DarkSurfaceElevated),
            "DarkTextMuted vs DarkSurfaceVariant" to (DarkTextMuted to DarkSurfaceVariant),
            "LightTextMuted vs LightBackground" to (LightTextMuted to LightBackground),
            "LightTextMuted vs LightCardBackground" to (LightTextMuted to LightCardBackground),
            "LightTextMuted vs LightSurfaceElevated" to (LightTextMuted to LightSurfaceElevated),
            "LightTextMuted vs LightSurfaceVariant" to (LightTextMuted to LightSurfaceVariant),
            "OnStatusDangerDark vs StatusDangerDark" to (OnStatusDangerDark to StatusDangerDark),
            "White vs StatusDangerLight" to (Color.White to StatusDangerLight),
        )

        assertNotEquals(
            "StatusDangerLight 應與 StockUpLight 分離，避免系統危險與台股上漲混淆",
            StockUpLight,
            StatusDangerLight,
        )
        pairs.forEach { (label, pair) ->
            val ratio = wcagContrastRatio(pair.first, pair.second)
            assertTrue("$label contrast ratio was $ratio (< 4.5)", ratio >= 4.5)
        }
    }
}
