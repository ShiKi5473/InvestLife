package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.ui.account.detail.RealizedStockGroupUiModel
import tw.com.investlife.ui.account.detail.RealizedTabState
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.InlineLabeledAmount
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.RecordRow
import tw.com.investlife.ui.components.RecordRowGap
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.ShowAllButton
import tw.com.investlife.ui.components.TrendPercentText
import tw.com.investlife.ui.components.formatPrice
import tw.com.investlife.ui.components.formatShares
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.format.DateTimeFormatter

private const val COLLAPSED_MATCH_COUNT = 10

@Composable
fun AccountRealizedTab(
    state: RealizedTabState,
    isPrivacyMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val spacing = InvestLifeTheme.spacing
    var expandedSymbol by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = spacing.screenHorizontal,
            vertical = spacing.compactSpacing,
        ),
        verticalArrangement = Arrangement.spacedBy(RecordRowGap),
    ) {
        item(key = "realized_summary", contentType = "RealizedSummary") {
            MetricCard(
                title = stringResource(R.string.realized_total_pnl_label),
                modifier = Modifier.padding(bottom = spacing.elementSpacing - RecordRowGap),
                featured = true,
                headerTrailing = {
                    state.totalReturnRatePercent?.let { ProfitLossBadge(value = it, isMasked = isPrivacyMode) }
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PrivacyMaskableText(
                        amount = state.totalRealizedPnl,
                        style = InvestLifeTheme.financialTypography.primaryAsset,
                        trendColoring = true,
                        isMasked = isPrivacyMode,
                    )
                    InlineLabeledAmount(
                        label = stringResource(R.string.inventory_cost_label),
                        amount = state.totalHoldingCost,
                        isMasked = isPrivacyMode,
                    )
                }
            }
        }

        if (state.groups.isEmpty()) {
            item(key = "realized_empty", contentType = "EmptyState") {
                MetricCard(title = stringResource(R.string.realized_empty_title)) {
                    Text(
                        text = stringResource(R.string.realized_empty_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = InvestLifeTheme.colors.textSecondary,
                    )
                }
            }
        } else {
            itemsIndexed(
                items = state.groups,
                key = { _, group -> "realized_${group.stockSymbol}" },
                contentType = { _, _ -> "RealizedGroupRow" },
            ) { index, group ->
                val isExpanded = expandedSymbol == group.stockSymbol
                val hasMatches = group.totalMatchedShares.signum() > 0
                RecordRow(
                    title = "${group.stockSymbol} ${group.stockName}".trim(),
                    supporting = if (hasMatches) {
                        stringResource(
                            R.string.realized_matched_shares_format,
                            if (isPrivacyMode) SHORT_PRIVACY_MASK else group.totalMatchedShares.formatShares(),
                        )
                    } else {
                        stringResource(R.string.realized_dividend_only_label)
                    },
                    index = index,
                    count = state.groups.size,
                    isExpanded = isExpanded,
                    onClick = {
                        if (hasMatches) {
                            expandedSymbol = if (isExpanded) null else group.stockSymbol
                        }
                    },
                    details = if (hasMatches) {
                        { RealizedGroupDetails(group, isPrivacyMode) }
                    } else {
                        null
                    },
                ) {
                    PrivacyMaskableText(
                        amount = group.totalRealizedPnl,
                        style = InvestLifeTheme.financialTypography.listValue,
                        trendColoring = true,
                        isMasked = isPrivacyMode,
                    )
                    if (group.totalMatchedCost.signum() > 0) {
                        TrendPercentText(value = group.returnRatePercent, isMasked = isPrivacyMode)
                    }
                }
            }
        }

        item(key = "realized_bottom_spacer", contentType = "Spacer") {
            Spacer(modifier = Modifier.height(72.dp))
        }
    }
}

@Composable
private fun RealizedGroupDetails(group: RealizedStockGroupUiModel, isPrivacyMode: Boolean) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    var showAll by rememberSaveable(group.stockSymbol) { mutableStateOf(false) }
    val visibleMatches = if (showAll) group.matches else group.matches.take(COLLAPSED_MATCH_COUNT)

    HorizontalDivider(color = colors.cardBorder)
    MetricGrid(
        isMasked = isPrivacyMode,
        columns = 2,
        items = listOf(
            GridMetric(stringResource(R.string.realized_avg_buy_cost_label), group.avgBuyCost, scale = 2),
            GridMetric(stringResource(R.string.realized_avg_sell_price_label), group.avgSellPrice, scale = 2),
            GridMetric(stringResource(R.string.realized_fee_total_label), group.totalFee),
            GridMetric(stringResource(R.string.realized_tax_total_label), group.totalTax),
        ),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.realized_matches_header_format, group.matches.size),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        visibleMatches.forEach { match ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    FinancialText(
                        text = "${match.openDate.format(dateFormatter)} → ${match.closeDate.format(dateFormatter)}",
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                    )
                    FinancialText(
                        text = stringResource(
                            R.string.realized_match_detail_format,
                            if (isPrivacyMode) SHORT_PRIVACY_MASK else match.matchedShares.formatShares(),
                            if (isPrivacyMode) SHORT_PRIVACY_MASK else match.openUnitCost.formatPrice(),
                            if (isPrivacyMode) SHORT_PRIVACY_MASK else match.closePrice.formatPrice(),
                        ),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                }
                PrivacyMaskableText(
                    amount = match.realizedPnl,
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    trendColoring = true,
                    isMasked = isPrivacyMode,
                )
            }
        }
        if (group.matches.size > COLLAPSED_MATCH_COUNT) {
            ShowAllButton(showAll, group.matches.size) { showAll = !showAll }
        }
    }
}
