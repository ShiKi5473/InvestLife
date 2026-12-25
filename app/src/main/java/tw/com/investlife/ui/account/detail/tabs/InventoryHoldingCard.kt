package tw.com.investlife.ui.account.detail.tabs

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.format.DateTimeFormatter
import tw.com.investlife.R
import tw.com.investlife.ui.account.detail.InventoryHoldingUiModel
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.InlineLabeledAmount
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.TrendPercentText
import tw.com.investlife.ui.components.formatPrice
import tw.com.investlife.ui.components.formatShares
import tw.com.investlife.ui.theme.InvestLifeTheme

private const val COLLAPSED_LOT_COUNT = 5

/** 庫存卡：收合時三行看完一檔持股；點一下展開快捷操作、其他指標與批次明細。 */
@Composable
internal fun InventoryHoldingCard(
    holding: InventoryHoldingUiModel,
    isPrivacyMode: Boolean,
    isDragging: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onEditQuote: () -> Unit,
    onQuickBuy: () -> Unit,
    onQuickSell: () -> Unit,
    onQuickDividend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val stateLabel = stringResource(if (isExpanded) R.string.common_expanded else R.string.common_collapsed)

    Surface(
        onClick = onToggleExpand,
        modifier = modifier
            .fillMaxWidth()
            .semantics { stateDescription = stateLabel },
        shape = RoundedCornerShape(spacing.cardCornerRadius),
        color = if (isDragging) colors.surfaceElevated else colors.cardBackground,
        border = BorderStroke(
            width = if (isDragging) 1.5.dp else 1.dp,
            color = if (isDragging) colors.brandAccent else colors.cardBorder,
        ),
    ) {
        Column(modifier = Modifier.padding(horizontal = spacing.cardPadding, vertical = 12.dp)) {
            HoldingOverview(holding, isPrivacyMode)
            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(color = colors.cardBorder)
                    MetricGrid(items = holding.detailMetrics(), isMasked = isPrivacyMode)
                    HoldingActions(holding, onEditQuote, onQuickBuy, onQuickSell, onQuickDividend)
                    if (holding.lots.isNotEmpty()) {
                        HorizontalDivider(color = colors.cardBorder)
                        HoldingLots(holding, isPrivacyMode)
                    }
                }
            }
        }
    }
}

@Composable
private fun HoldingOverview(holding: InventoryHoldingUiModel, isPrivacyMode: Boolean) {
    val colors = InvestLifeTheme.colors
    val labelStyle = InvestLifeTheme.financialTypography.secondaryLabel
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "${holding.stockSymbol} ${holding.stockName}",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (holding.pledgedShares.signum() > 0) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = stringResource(R.string.inventory_pledged_label),
                        tint = colors.warning,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FinancialText(
                    text = stringResource(R.string.inventory_current_price_format, holding.currentPrice.formatPrice()),
                    style = labelStyle,
                    color = colors.textSecondary,
                )
                TrendPercentText(value = holding.dailyChangePercent, isMasked = false)
            }
            FinancialText(
                text = stringResource(
                    R.string.inventory_holding_line_format,
                    if (isPrivacyMode) SHORT_PRIVACY_MASK else holding.shares.formatShares(),
                    if (isPrivacyMode) SHORT_PRIVACY_MASK else holding.averageCost.formatPrice(),
                ),
                style = labelStyle,
                color = colors.textSecondary,
            )
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            PrivacyMaskableText(
                amount = holding.unrealizedPnl,
                style = InvestLifeTheme.financialTypography.listValue,
                trendColoring = true,
                isMasked = isPrivacyMode,
            )
            TrendPercentText(value = holding.returnRatePercent, isMasked = isPrivacyMode)
            InlineLabeledAmount(
                label = stringResource(
                    if (holding.isShortPosition) R.string.inventory_short_mv_label else R.string.inventory_mv_label,
                ),
                amount = holding.marketValue,
                isMasked = isPrivacyMode,
            )
        }
    }
}

@Composable
private fun InventoryHoldingUiModel.detailMetrics(): List<GridMetric> = buildList {
    add(GridMetric(stringResource(R.string.inventory_today_pnl_label), todayPnl, trend = true))
    add(GridMetric(stringResource(R.string.inventory_cost_label), totalCost))
    if (dividendYieldPercent.signum() > 0) {
        add(GridMetric(stringResource(R.string.inventory_yield_label), dividendYieldPercent, isPercent = true))
    }
    if (pledgedShares.signum() > 0) {
        add(GridMetric(stringResource(R.string.inventory_pledged_shares_label), pledgedShares))
    }
}

@Composable
private fun HoldingActions(
    holding: InventoryHoldingUiModel,
    onEditQuote: () -> Unit,
    onQuickBuy: () -> Unit,
    onQuickSell: () -> Unit,
    onQuickDividend: () -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (holding.isShortPosition) {
            item(key = "cover") { ActionChip(R.string.inventory_action_cover, Icons.Rounded.Sell, onQuickSell) }
        } else {
            item(key = "buy") { ActionChip(R.string.inventory_action_buy_more, Icons.Rounded.Add, onQuickBuy) }
            item(key = "sell") { ActionChip(R.string.inventory_action_sell, Icons.Rounded.Sell, onQuickSell) }
            item(key = "dividend") {
                ActionChip(R.string.inventory_action_dividend, Icons.Rounded.Payments, onQuickDividend)
            }
        }
        item(key = "quote") { ActionChip(R.string.inventory_action_quote, Icons.Rounded.Edit, onEditQuote) }
    }
}

@Composable
private fun ActionChip(@StringRes labelRes: Int, icon: ImageVector, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        leadingIcon = {
            Icon(icon, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize))
        },
        label = { Text(stringResource(labelRes)) },
    )
}

@Composable
private fun HoldingLots(holding: InventoryHoldingUiModel, isPrivacyMode: Boolean) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    var showAll by rememberSaveable(holding.stockSymbol) { mutableStateOf(false) }
    val visibleLots = if (showAll) holding.lots else holding.lots.take(COLLAPSED_LOT_COUNT)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.inventory_lots_header, holding.lots.size),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        visibleLots.forEach { lot ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FinancialText(
                    text = stringResource(
                        R.string.inventory_lot_line_format,
                        lot.lot.buyDate.format(dateFormatter),
                        if (isPrivacyMode) SHORT_PRIVACY_MASK else lot.adjustedRemainingShares.formatShares(),
                        if (isPrivacyMode) SHORT_PRIVACY_MASK else lot.adjustedUnitCost.formatPrice(),
                    ),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                PrivacyMaskableText(
                    amount = lot.costBasis,
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    isMasked = isPrivacyMode,
                )
            }
        }
        if (holding.lots.size > COLLAPSED_LOT_COUNT) {
            TextButton(onClick = { showAll = !showAll }) {
                Text(
                    if (showAll) {
                        stringResource(R.string.common_show_less)
                    } else {
                        stringResource(R.string.common_show_all_format, holding.lots.size)
                    },
                )
            }
        }
    }
}
