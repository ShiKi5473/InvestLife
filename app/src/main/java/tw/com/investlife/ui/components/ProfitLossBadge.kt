package tw.com.investlife.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.math.RoundingMode

@Immutable
enum class BadgeTone {
    /** 依 BigDecimal 正負自動對應台股紅漲綠跌 */
    AUTO_TREND,
    PROFIT,
    LOSS,
    FLAT,
    WARNING,
    BRAND,
    SAFE,
    DANGER,
}

/**
 * 台股損益與漲跌幅膠囊標籤（紅漲綠跌，搭配 12% 透明度語意底色與 tnum 等寬數字）。
 */
@Composable
fun ProfitLossBadge(
    value: BigDecimal,
    modifier: Modifier = Modifier,
    isPercentage: Boolean = true,
    scale: Int = 2,
    showArrow: Boolean = true,
    showPlusSign: Boolean = false,
    prefix: String = "",
    isMasked: Boolean = InvestLifeTheme.isPrivacyMode,
    tone: BadgeTone = BadgeTone.AUTO_TREND,
) {
    val resolvedTone = when (tone) {
        BadgeTone.AUTO_TREND -> when {
            value.signum() > 0 -> BadgeTone.PROFIT
            value.signum() < 0 -> BadgeTone.LOSS
            else -> BadgeTone.FLAT
        }
        else -> tone
    }

    val arrowPrefix = if (showArrow) {
        when {
            value.signum() > 0 -> "▲ "
            value.signum() < 0 -> "▼ "
            else -> ""
        }
    } else {
        ""
    }

    val suffix = if (isPercentage) "%" else ""
    // 箭頭已表示方向，畫面上不再重複負號；朗讀時仍以帶正負號的數字表達
    val formattedValue = (if (showArrow) value.abs() else value).formatFinancial(
        scale = scale,
        roundingMode = RoundingMode.HALF_UP,
        useGrouping = !isPercentage,
        showPlusSign = showPlusSign && !showArrow,
        prefix = "$arrowPrefix$prefix",
        suffix = suffix,
    )

    ProfitLossBadge(
        text = formattedValue,
        tone = resolvedTone,
        modifier = modifier,
        isMasked = isMasked,
        accessibilityText = value.formatFinancial(
            scale = scale,
            useGrouping = !isPercentage,
            showPlusSign = true,
            prefix = prefix,
            suffix = suffix,
        ),
    )
}

/**
 * 通用語意狀態標籤（支援獲利、虧損、平盤、琥珀橘警告、品牌藍資訊）。
 */
@Composable
fun ProfitLossBadge(
    text: String,
    tone: BadgeTone,
    modifier: Modifier = Modifier,
    isMasked: Boolean = InvestLifeTheme.isPrivacyMode,
    accessibilityText: String = text,
) {
    val (foregroundColor, backgroundColor) = resolveBadgeColors(tone)
    val hiddenLabel = stringResource(R.string.common_hidden)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(backgroundColor)
            .clearAndSetSemantics {
                contentDescription = if (isMasked) hiddenLabel else accessibilityText
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = isMasked,
            transitionSpec = {
                fadeIn(tween(150)).togetherWith(fadeOut(tween(120)))
            },
            label = "BadgePrivacyTransition",
        ) { masked ->
            FinancialText(
                text = if (masked) SHORT_PRIVACY_MASK else text,
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = if (masked) InvestLifeTheme.colors.textSecondary else foregroundColor,
            )
        }
    }
}

@Preview(name = "Dark", showBackground = true)
@Composable
private fun ProfitLossBadgeDarkPreview() {
    InvestLifeTheme(darkTheme = true) {
        Surface(color = InvestLifeTheme.colors.cardBackground) {
            ProfitLossBadge(
                text = "+12.50%",
                tone = BadgeTone.PROFIT,
                isMasked = false,
            )
        }
    }
}

@Preview(name = "Light", showBackground = true)
@Composable
private fun ProfitLossBadgeLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        Surface(color = InvestLifeTheme.colors.cardBackground) {
            ProfitLossBadge(
                text = "-4.20%",
                tone = BadgeTone.LOSS,
                isMasked = false,
            )
        }
    }
}

@Composable
private fun resolveBadgeColors(tone: BadgeTone): Pair<Color, Color> {
    val colors = InvestLifeTheme.colors
    return when (tone) {
        BadgeTone.PROFIT, BadgeTone.AUTO_TREND -> colors.profit to colors.profitContainer
        BadgeTone.LOSS -> colors.loss to colors.lossContainer
        BadgeTone.FLAT -> colors.flat to colors.flatContainer
        BadgeTone.WARNING -> colors.warning to colors.warningContainer
        BadgeTone.BRAND -> colors.brandAccent to colors.brandAccentContainer
        BadgeTone.SAFE -> colors.safe to colors.safeContainer
        BadgeTone.DANGER -> colors.danger to colors.dangerContainer
    }
}
