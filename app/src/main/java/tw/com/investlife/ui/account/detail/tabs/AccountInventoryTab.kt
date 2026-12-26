package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.usecase.PendingDcaItem
import tw.com.investlife.ui.account.detail.InventoryHoldingUiModel
import tw.com.investlife.ui.account.detail.InventoryTabState
import tw.com.investlife.ui.components.InlineLabeledAmount
import tw.com.investlife.ui.components.LabeledAmount
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PendingDcaSectionCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.QuoteStatusText
import tw.com.investlife.ui.theme.InvestLifeTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountInventoryTab(
    state: InventoryTabState,
    isPrivacyMode: Boolean,
    onPersistManualOrder: (List<String>) -> Unit,
    onEditStockQuote: (InventoryHoldingUiModel) -> Unit,
    modifier: Modifier = Modifier,
    isManualSort: Boolean = true,
    hasActiveFilter: Boolean = false,
    onRefreshQuotes: () -> Unit = {},
    onQuickBuy: (InventoryHoldingUiModel) -> Unit = {},
    onQuickSell: (InventoryHoldingUiModel) -> Unit = {},
    onQuickDividend: (InventoryHoldingUiModel) -> Unit = {},
    pendingDcaItems: List<PendingDcaItem> = emptyList(),
    onConfirmPendingDca: (PendingDcaItem) -> Unit = {},
    onSkipPendingDca: (PendingDcaItem) -> Unit = {},
    onOpenTradeDetail: (transactionId: Long) -> Unit = {},
) {
    val spacing = InvestLifeTheme.spacing
    val colors = InvestLifeTheme.colors
    val listState = rememberLazyListState()
    val reorder = rememberHoldingReorderState(listState, spacing.compactSpacing, onPersistManualOrder)
    LaunchedEffect(state.holdings) { reorder.onHoldingsChanged(state.holdings.map { it.stockSymbol }) }
    val holdings = reorder.arrange(state.holdings)
    var expandedSymbols by remember { mutableStateOf(setOf<String>()) }
    val toggleExpanded = { key: String ->
        expandedSymbols = if (key in expandedSymbols) expandedSymbols - key else expandedSymbols + key
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (state.pinSummaryBar) {
            InventorySummaryBar(
                state = state,
                isPrivacyMode = isPrivacyMode,
                modifier = Modifier.padding(
                    horizontal = spacing.screenHorizontal,
                    vertical = spacing.compactSpacing,
                ),
            )
        }

        PullToRefreshBox(
            isRefreshing = state.isUserRefreshing,
            onRefresh = onRefreshQuotes,
            modifier = Modifier.weight(1f),
        ) {
            val dragEnabled = isManualSort && !hasActiveFilter
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    horizontal = spacing.screenHorizontal,
                    vertical = spacing.compactSpacing,
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.compactSpacing),
            ) {
                if (!state.pinSummaryBar) {
                    item(key = "inventory_summary_unpinned", contentType = "InventorySummary") {
                        InventorySummaryBar(state = state, isPrivacyMode = isPrivacyMode)
                    }
                }

                if (pendingDcaItems.isNotEmpty()) {
                    item(key = "pending_dca_section", contentType = "PendingDcaSection") {
                        PendingDcaSectionCard(
                            items = pendingDcaItems,
                            showAccountName = false,
                            isPrivacyMode = isPrivacyMode,
                            onConfirm = onConfirmPendingDca,
                            onSkip = onSkipPendingDca,
                        )
                    }
                }

                if (holdings.isEmpty()) {
                    item(key = "inventory_empty", contentType = "EmptyState") {
                        MetricCard(title = stringResource(R.string.inventory_empty_title)) {
                            Text(
                                text = stringResource(R.string.inventory_empty_desc),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                            )
                        }
                    }
                } else {
                    items(
                        items = holdings,
                        key = { holding -> holdingItemKey(holding.stockSymbol) },
                        contentType = { "HoldingCard" },
                    ) { holding ->
                        InventoryHoldingCard(
                            holding = holding,
                            isPrivacyMode = isPrivacyMode,
                            isDragging = reorder.draggingSymbol == holding.stockSymbol,
                            isExpanded = holding.stockSymbol in expandedSymbols,
                            onToggleExpand = { toggleExpanded(holding.stockSymbol) },
                            onEditQuote = { onEditStockQuote(holding) },
                            onQuickBuy = { onQuickBuy(holding) },
                            onQuickSell = { onQuickSell(holding) },
                            onQuickDividend = { onQuickDividend(holding) },
                            onOpenTradeDetail = onOpenTradeDetail,
                            modifier = if (dragEnabled) {
                                Modifier.reorderable(reorder, holding.stockSymbol)
                            } else {
                                Modifier
                            },
                        )
                    }
                    if (isManualSort && holdings.size > 1) {
                        item(key = "manual_sort_hint", contentType = "Notice") {
                            Text(
                                text = stringResource(
                                    if (hasActiveFilter) {
                                        R.string.inventory_manual_sort_disabled_by_filter
                                    } else {
                                        R.string.inventory_drag_hint
                                    },
                                ),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textMuted,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                if (state.shortHoldings.isNotEmpty()) {
                    item(key = "short_holdings_header", contentType = "SectionHeader") {
                        Text(
                            text = stringResource(R.string.inventory_short_section_header),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    items(
                        items = state.shortHoldings,
                        key = { holding -> "short_${holding.stockSymbol}" },
                        contentType = { "HoldingCard" },
                    ) { shortHolding ->
                        val shortKey = "short_${shortHolding.stockSymbol}"
                        InventoryHoldingCard(
                            holding = shortHolding,
                            isPrivacyMode = isPrivacyMode,
                            isDragging = false,
                            isExpanded = shortKey in expandedSymbols,
                            onToggleExpand = { toggleExpanded(shortKey) },
                            onEditQuote = { onEditStockQuote(shortHolding) },
                            onQuickBuy = { onQuickBuy(shortHolding) },
                            onQuickSell = { onQuickSell(shortHolding) },
                            onQuickDividend = { onQuickDividend(shortHolding) },
                            onOpenTradeDetail = onOpenTradeDetail,
                        )
                    }
                }

                item(key = "inventory_bottom_spacer", contentType = "Spacer") {
                    Spacer(modifier = Modifier.height(72.dp))
                }
            }
        }
    }
}

@Composable
private fun InventorySummaryBar(
    state: InventoryTabState,
    isPrivacyMode: Boolean,
    modifier: Modifier = Modifier,
) {
    MetricCard(
        title = stringResource(
            if (state.shortHoldings.isEmpty()) R.string.inventory_summary_card_title else R.string.inventory_summary_net_title,
        ),
        modifier = modifier,
        featured = true,
        headerTrailing = {
            QuoteStatusText(state.isRefreshingQuotes, state.lastQuoteUpdatedMillis, state.isIntradayQuote, state.quoteDate)
        },
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            PrivacyMaskableText(
                amount = state.totalMarketValue,
                style = InvestLifeTheme.financialTypography.primaryAsset,
                isMasked = isPrivacyMode,
                prefix = "NT$ ",
            )
            InlineLabeledAmount(
                label = stringResource(R.string.inventory_cost_label),
                amount = state.totalCost,
                isMasked = isPrivacyMode,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(InvestLifeTheme.spacing.elementSpacing),
        ) {
            LabeledAmount(
                label = stringResource(R.string.inventory_today_pnl_label),
                amount = state.todayPnl,
                percent = state.todayPnlPercent,
                trendColoring = true,
                isMasked = isPrivacyMode,
                modifier = Modifier.weight(1f),
            )
            LabeledAmount(
                label = stringResource(R.string.inventory_unrealized_pnl_label),
                amount = state.cumulativeUnrealizedPnl,
                percent = state.cumulativeReturnRatePercent,
                trendColoring = true,
                isMasked = isPrivacyMode,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
