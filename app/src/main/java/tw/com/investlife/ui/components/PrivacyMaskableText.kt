package tw.com.investlife.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import tw.com.investlife.R
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.math.RoundingMode

internal const val DEFAULT_PRIVACY_MASK = "••••••"
internal const val SHORT_PRIVACY_MASK = "••••"

/**
 * 支援全域隱私模式遮罩的金融數值元件（BigDecimal 版本）。
 * 切換時使用 AnimatedContent 在實值與 `••••••` 間平滑過渡，並保持等寬字體不跳動。
 */
@Composable
fun PrivacyMaskableText(
    amount: BigDecimal,
    modifier: Modifier = Modifier,
    isMasked: Boolean = InvestLifeTheme.isPrivacyMode,
    maskText: String = DEFAULT_PRIVACY_MASK,
    style: TextStyle = InvestLifeTheme.financialTypography.primaryAsset,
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
    val resolvedColor = when {
        isMasked -> InvestLifeTheme.colors.textSecondary
        trendColoring -> when {
            amount.signum() > 0 -> InvestLifeTheme.colors.profit
            amount.signum() < 0 -> InvestLifeTheme.colors.loss
            else -> InvestLifeTheme.colors.flat
        }
        else -> color
    }

    val unmaskedText = amount.formatFinancial(
        scale = scale,
        roundingMode = roundingMode,
        useGrouping = useGrouping,
        showPlusSign = showPlusSign,
        prefix = prefix,
        suffix = suffix,
    )

    PrivacyMaskableText(
        text = unmaskedText,
        modifier = modifier,
        isMasked = isMasked,
        maskText = maskText,
        style = style,
        color = resolvedColor,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = overflow,
    )
}

/**
 * 支援全域隱私模式遮罩的文字元件（字串版本）。
 */
@Composable
fun PrivacyMaskableText(
    text: String,
    modifier: Modifier = Modifier,
    isMasked: Boolean = InvestLifeTheme.isPrivacyMode,
    maskText: String = DEFAULT_PRIVACY_MASK,
    style: TextStyle = InvestLifeTheme.financialTypography.cardMetric,
    color: Color = InvestLifeTheme.colors.textPrimary,
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    val hiddenContentDescription = stringResource(R.string.common_amount_hidden)
    AnimatedContent(
        targetState = isMasked,
        modifier = modifier.semantics {
            if (isMasked) {
                contentDescription = hiddenContentDescription
            }
        },
        transitionSpec = {
            (fadeIn(animationSpec = tween(durationMillis = 180)) +
                scaleIn(initialScale = 0.96f, animationSpec = tween(durationMillis = 180)))
                .togetherWith(
                    fadeOut(animationSpec = tween(durationMillis = 120)) +
                        scaleOut(targetScale = 0.96f, animationSpec = tween(durationMillis = 120)),
                )
        },
        label = "PrivacyMaskTransition",
    ) { masked ->
        FinancialText(
            text = if (masked) maskText else text,
            style = style,
            color = if (masked) InvestLifeTheme.colors.textSecondary else color,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = overflow,
        )
    }
}

@Preview(name = "Dark", showBackground = true)
@Composable
private fun PrivacyMaskableTextDarkPreview() {
    InvestLifeTheme(darkTheme = true) {
        Surface(color = InvestLifeTheme.colors.cardBackground) {
            PrivacyMaskableText(
                amount = BigDecimal("256000"),
                isMasked = false,
                prefix = "NT$ ",
            )
        }
    }
}

@Preview(name = "Light", showBackground = true)
@Composable
private fun PrivacyMaskableTextLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        Surface(color = InvestLifeTheme.colors.cardBackground) {
            PrivacyMaskableText(
                amount = BigDecimal("256000"),
                isMasked = true,
                prefix = "NT$ ",
            )
        }
    }
}
