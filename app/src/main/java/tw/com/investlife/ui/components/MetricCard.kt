package tw.com.investlife.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal

@Immutable
enum class MetricSize {
    /** 主要資產指標：24sp Bold */
    HERO,
    /** 卡片標準指標：16sp SemiBold */
    STANDARD,
}

/**
 * 台股記帳標準指標卡片。
 * 固定 16dp 圓角、16dp 內距、12dp 內部元件垂直間距，支援隱私遮罩、台股損益著色與黑金主視覺高亮模式。
 */
@Composable
fun MetricCard(
    title: String,
    amount: BigDecimal,
    modifier: Modifier = Modifier,
    metricSize: MetricSize = MetricSize.HERO,
    scale: Int = 0,
    prefix: String = "NT$ ",
    suffix: String = "",
    trendColoring: Boolean = false,
    featured: Boolean = false,
    isMasked: Boolean = InvestLifeTheme.isPrivacyMode,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    headerTrailing: (@Composable () -> Unit)? = null,
    badge: (@Composable () -> Unit)? = null,
) {
    MetricCard(
        title = title,
        modifier = modifier,
        featured = featured,
        onClick = onClick,
        headerTrailing = headerTrailing,
    ) {
        val valueStyle = when (metricSize) {
            MetricSize.HERO -> InvestLifeTheme.financialTypography.primaryAsset
            MetricSize.STANDARD -> InvestLifeTheme.financialTypography.cardMetric
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PrivacyMaskableText(
                amount = amount,
                modifier = Modifier.weight(1f, fill = false),
                isMasked = isMasked,
                style = valueStyle,
                trendColoring = trendColoring,
                scale = scale,
                prefix = prefix,
                suffix = suffix,
            )

            if (badge != null) {
                badge()
            }
        }

        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = InvestLifeTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 可自訂內容槽位的金融資訊卡片（維持 16dp 圓角與 12dp 內部元件間距規範）。
 * `featured = true` 時套用呼應品牌 Logo 左上柔光與香檳刷金細框的私銀主視覺質感。
 */
@Composable
fun MetricCard(
    title: String,
    modifier: Modifier = Modifier,
    featured: Boolean = false,
    onClick: (() -> Unit)? = null,
    headerTrailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = InvestLifeTheme.spacing
    val colors = InvestLifeTheme.colors
    val cardShape = RoundedCornerShape(spacing.cardCornerRadius)
    val cardBorder = BorderStroke(
        width = 1.dp,
        color = if (featured) colors.heroBorder else colors.cardBorder,
    )

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = cardShape,
            color = if (featured) Color.Transparent else colors.cardBackground,
            border = cardBorder,
        ) {
            MetricCardInnerContainer(
                featured = featured,
                title = title,
                headerTrailing = headerTrailing,
                content = content,
            )
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = cardShape,
            color = if (featured) Color.Transparent else colors.cardBackground,
            border = cardBorder,
        ) {
            MetricCardInnerContainer(
                featured = featured,
                title = title,
                headerTrailing = headerTrailing,
                content = content,
            )
        }
    }
}

@Composable
private fun MetricCardInnerContainer(
    featured: Boolean,
    title: String,
    headerTrailing: (@Composable () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val bgModifier = if (featured) {
        Modifier.background(
            brush = Brush.linearGradient(
                colors = listOf(
                    colors.cardHeroTop,
                    colors.cardBackground,
                ),
            ),
        )
    } else {
        Modifier
    }

    Box(modifier = bgModifier.fillMaxWidth()) {
        MetricCardContent(
            title = title,
            featured = featured,
            headerTrailing = headerTrailing,
            content = content,
        )
    }
}

@Composable
private fun MetricCardContent(
    title: String,
    featured: Boolean,
    headerTrailing: (@Composable () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = InvestLifeTheme.spacing
    val colors = InvestLifeTheme.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(spacing.cardPadding),
        verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = if (featured) colors.brandAccent else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (headerTrailing != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    headerTrailing()
                }
            }
        }
        content()
    }
}

@Preview(name = "Dark", showBackground = true)
@Composable
private fun MetricCardDarkPreview() {
    InvestLifeTheme(darkTheme = true) {
        MetricCard(
            title = "Total Equity",
            amount = BigDecimal("1580000"),
            trendColoring = true,
            featured = true,
            isMasked = false,
            subtitle = "Today +12,400",
        )
    }
}

@Preview(name = "Light", showBackground = true)
@Composable
private fun MetricCardLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        MetricCard(
            title = "Total Equity",
            amount = BigDecimal("1580000"),
            trendColoring = false,
            isMasked = false,
            subtitle = "Updated today",
        )
    }
}
