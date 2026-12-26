package tw.com.investlife.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal

/** 小標籤在上、金額在下（null 表示無法計算，顯示「--」）；[percent] 不為 null 時在金額旁顯示漲跌幅。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabeledAmount(
    label: String,
    amount: BigDecimal?,
    modifier: Modifier = Modifier,
    percent: BigDecimal? = null,
    trendColoring: Boolean = false,
    alignment: Alignment.Horizontal = Alignment.Start,
    style: TextStyle = InvestLifeTheme.financialTypography.listValue,
    isMasked: Boolean = InvestLifeTheme.isPrivacyMode,
    scale: Int = 0,
    prefix: String = "",
    suffix: String = "",
) {
    Column(
        modifier = modifier,
        horizontalAlignment = alignment,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp, alignment),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (amount == null) {
                Text(
                    text = stringResource(R.string.common_value_unavailable),
                    style = style,
                    color = InvestLifeTheme.colors.textSecondary,
                )
            } else {
                PrivacyMaskableText(
                    amount = amount,
                    style = style,
                    isMasked = isMasked,
                    trendColoring = trendColoring,
                    scale = scale,
                    prefix = prefix,
                    suffix = suffix,
                )
            }
            if (percent != null) {
                TrendPercentText(value = percent, isMasked = isMasked)
            }
        }
    }
}

/** 標籤與金額排在同一行的次要數字；隱藏金額時仍看得到標籤。 */
@Composable
fun InlineLabeledAmount(
    label: String,
    amount: BigDecimal,
    modifier: Modifier = Modifier,
    isMasked: Boolean = InvestLifeTheme.isPrivacyMode,
) {
    val style = InvestLifeTheme.financialTypography.secondaryLabel
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = style,
            color = InvestLifeTheme.colors.textSecondary,
            modifier = Modifier.alignByBaseline(),
        )
        PrivacyMaskableText(
            amount = amount,
            modifier = Modifier.alignByBaseline(),
            style = style,
            color = InvestLifeTheme.colors.textSecondary,
            isMasked = isMasked,
        )
    }
}

/** 不帶底色的漲跌幅文字，用於數字較多的列表；需要強調時改用 [ProfitLossBadge]。 */
@Composable
fun TrendPercentText(
    value: BigDecimal,
    modifier: Modifier = Modifier,
    style: TextStyle = InvestLifeTheme.financialTypography.secondaryLabel,
    isMasked: Boolean = InvestLifeTheme.isPrivacyMode,
) {
    PrivacyMaskableText(
        amount = value,
        modifier = modifier,
        isMasked = isMasked,
        maskText = SHORT_PRIVACY_MASK,
        style = style,
        trendColoring = true,
        scale = 2,
        suffix = "%",
    )
}

@Immutable
data class GridMetric(
    val label: String,
    val amount: BigDecimal?,
    val trend: Boolean = false,
    val isPercent: Boolean = false,
    val scale: Int = if (isPercent) 2 else 0,
)

/** 每列 [columns] 格的指標網格；最後一列不足時留白以維持對齊。 */
@Composable
fun MetricGrid(
    items: List<GridMetric>,
    modifier: Modifier = Modifier,
    columns: Int = 3,
    isMasked: Boolean = InvestLifeTheme.isPrivacyMode,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(columns).forEach { rowItems ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { GridCell(it, isMasked) }
                repeat(columns - rowItems.size) {
                    Column(modifier = Modifier.weight(1f)) {}
                }
            }
        }
    }
}

@Composable
private fun RowScope.GridCell(item: GridMetric, isMasked: Boolean) {
    LabeledAmount(
        label = item.label,
        amount = item.amount,
        modifier = Modifier.weight(1f),
        trendColoring = item.trend,
        isMasked = isMasked,
        scale = item.scale,
        suffix = if (item.isPercent) "%" else "",
    )
}
