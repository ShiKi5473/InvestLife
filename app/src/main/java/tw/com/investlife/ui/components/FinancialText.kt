package tw.com.investlife.ui.components

import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.ui.theme.TABULAR_NUMS_FEATURE
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 使用純 BigDecimal 字串處理格式化金額、股價、股數與報酬率（嚴禁轉成 Double）。
 */
fun BigDecimal.formatFinancial(
    scale: Int = 0,
    roundingMode: RoundingMode = RoundingMode.HALF_UP,
    useGrouping: Boolean = true,
    showPlusSign: Boolean = false,
    prefix: String = "",
    suffix: String = "",
): String {
    val scaled = setScale(scale, roundingMode)
    val signum = scaled.signum()
    val unsignedText = scaled.abs().toPlainString()

    val formattedNumber = if (useGrouping) {
        val parts = unsignedText.split('.')
        val integerPart = parts[0].reversed().chunked(3).joinToString(",").reversed()
        if (parts.size > 1) "$integerPart.${parts[1]}" else integerPart
    } else {
        unsignedText
    }

    val signPrefix = when {
        signum < 0 -> "-"
        signum > 0 && showPlusSign -> "+"
        else -> ""
    }

    return buildString {
        append(prefix)
        append(signPrefix)
        append(formattedNumber)
        append(suffix)
    }
}

/** 股價與股數：去掉尾端的 0，最多保留兩位小數，例如 1,511、121.9。 */
fun BigDecimal.formatPrice(): String =
    formatFinancial(scale = stripTrailingZeros().scale().coerceIn(0, 2))

/** 股數：加千分位，有小數時最多兩位並去掉尾端的 0（分割後單批可能是小數）。 */
fun BigDecimal.formatShares(): String {
    val rounded = setScale(2, RoundingMode.HALF_UP).stripTrailingZeros()
    return rounded.formatFinancial(scale = rounded.scale().coerceAtLeast(0))
}

/**
 * 強制套用等寬數字 (`fontFeatureSettings = "tnum"`) 的數值顯示元件（BigDecimal 版本）。
 */
@Composable
fun FinancialText(
    amount: BigDecimal,
    modifier: Modifier = Modifier,
    style: TextStyle = InvestLifeTheme.financialTypography.cardMetric,
    color: Color = InvestLifeTheme.colors.textPrimary,
    trendColoring: Boolean = false,
    scale: Int = 0,
    roundingMode: RoundingMode = RoundingMode.HALF_UP,
    useGrouping: Boolean = true,
    showPlusSign: Boolean = trendColoring,
    prefix: String = "",
    suffix: String = "",
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    val resolvedColor = if (trendColoring) {
        when {
            amount.signum() > 0 -> InvestLifeTheme.colors.profit
            amount.signum() < 0 -> InvestLifeTheme.colors.loss
            else -> InvestLifeTheme.colors.flat
        }
    } else {
        color
    }

    val formatted = amount.formatFinancial(
        scale = scale,
        roundingMode = roundingMode,
        useGrouping = useGrouping,
        showPlusSign = showPlusSign,
        prefix = prefix,
        suffix = suffix,
    )

    FinancialText(
        text = formatted,
        modifier = modifier,
        style = style,
        color = resolvedColor,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = overflow,
    )
}

/**
 * 強制套用等寬數字 (`fontFeatureSettings = "tnum"`) 的通用金融文字元件（字串版本）。
 */
@Composable
fun FinancialText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = InvestLifeTheme.financialTypography.cardMetric,
    color: Color = InvestLifeTheme.colors.textPrimary,
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    Text(
        text = text,
        modifier = modifier,
        style = style.copy(fontFeatureSettings = TABULAR_NUMS_FEATURE),
        color = color,
        textAlign = textAlign,
        maxLines = maxLines,
        softWrap = maxLines > 1,
        overflow = overflow,
    )
}

@Preview(name = "Dark", showBackground = true)
@Composable
private fun FinancialTextDarkPreview() {
    InvestLifeTheme(darkTheme = true) {
        Surface(color = InvestLifeTheme.colors.cardBackground) {
            FinancialText(
                amount = BigDecimal("125800"),
                trendColoring = true,
                prefix = "NT$ ",
            )
        }
    }
}

@Preview(name = "Light", showBackground = true)
@Composable
private fun FinancialTextLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        Surface(color = InvestLifeTheme.colors.cardBackground) {
            FinancialText(
                amount = BigDecimal("-32400"),
                trendColoring = true,
                prefix = "NT$ ",
            )
        }
    }
}
