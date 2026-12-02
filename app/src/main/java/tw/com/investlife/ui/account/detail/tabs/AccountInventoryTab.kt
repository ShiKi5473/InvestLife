package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import tw.com.investlife.R
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.PendingDcaItem
import tw.com.investlife.domain.usecase.TradeCostBreakdown
import tw.com.investlife.ui.account.detail.InventoryHoldingUiModel
import tw.com.investlife.ui.account.detail.InventoryTabState
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PendingDcaSectionCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountInventoryTab(
    state: InventoryTabState,
    isPrivacyMode: Boolean,
    onTogglePinSummaryBar: () -> Unit,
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
) {
    val spacing = InvestLifeTheme.spacing
    val colors = InvestLifeTheme.colors
    val haptic = LocalHapticFeedback.current
    val dragThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }

    // 本機拖曳暫存順序，確保 120Hz 長按拖曳流暢不卡頓，放手後一次寫入 Room
    var draggingSymbol by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var localOrderedHoldings by remember(state.holdings) { mutableStateOf(state.holdings) }
    var expandedSymbols by remember { mutableStateOf(setOf<String>()) }

    Column(modifier = modifier.fillMaxSize()) {
        if (state.pinSummaryBar) {
            InventorySummaryBar(
                state = state,
                isPrivacyMode = isPrivacyMode,
                onTogglePin = onTogglePinSummaryBar,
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
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    horizontal = spacing.screenHorizontal,
                    vertical = spacing.elementSpacing,
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
            ) {
                if (!state.pinSummaryBar) {
                    item(key = "inventory_summary_unpinned", contentType = "InventorySummary") {
                        InventorySummaryBar(
                            state = state,
                            isPrivacyMode = isPrivacyMode,
                            onTogglePin = onTogglePinSummaryBar,
                        )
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

                if (isManualSort && hasActiveFilter) {
                    item(key = "manual_sort_filter_notice", contentType = "Notice") {
                        Text(
                            text = stringResource(R.string.inventory_manual_sort_disabled_by_filter),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                    }
                }

                if (localOrderedHoldings.isEmpty()) {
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
                    itemsIndexed(
                        items = localOrderedHoldings,
                        key = { _, holding -> "holding_${holding.stockSymbol}" },
                        contentType = { _, _ -> "HoldingCard" },
                    ) { _, holding ->
                        val isDragging = draggingSymbol == holding.stockSymbol
                        val isExpanded = holding.stockSymbol in expandedSymbols

                        val dragModifier = if (dragEnabled) {
                            Modifier
                                .zIndex(if (isDragging) 1f else 0f)
                                .graphicsLayer {
                                    translationY = if (isDragging) dragOffsetY else 0f
                                    scaleX = if (isDragging) 1.02f else 1f
                                    scaleY = if (isDragging) 1.02f else 1f
                                }
                                .pointerInput(holding.stockSymbol, localOrderedHoldings.size) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            draggingSymbol = holding.stockSymbol
                                            dragOffsetY = 0f
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragOffsetY += dragAmount.y
                                            val currentIndex = localOrderedHoldings.indexOfFirst {
                                                it.stockSymbol == holding.stockSymbol
                                            }
                                            if (currentIndex >= 0) {
                                                if (dragOffsetY > dragThresholdPx &&
                                                    currentIndex < localOrderedHoldings.lastIndex
                                                ) {
                                                    val mutable = localOrderedHoldings.toMutableList()
                                                    val moved = mutable.removeAt(currentIndex)
                                                    mutable.add(currentIndex + 1, moved)
                                                    localOrderedHoldings = mutable
                                                    dragOffsetY -= dragThresholdPx
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                } else if (dragOffsetY < -dragThresholdPx && currentIndex > 0) {
                                                    val mutable = localOrderedHoldings.toMutableList()
                                                    val moved = mutable.removeAt(currentIndex)
                                                    mutable.add(currentIndex - 1, moved)
                                                    localOrderedHoldings = mutable
                                                    dragOffsetY += dragThresholdPx
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                            }
                                        },
                                        onDragEnd = {
                                            draggingSymbol = null
                                            dragOffsetY = 0f
                                            onPersistManualOrder(localOrderedHoldings.map { it.stockSymbol })
                                        },
                                        onDragCancel = {
                                            draggingSymbol = null
                                            dragOffsetY = 0f
                                            localOrderedHoldings = state.holdings
                                        },
                                    )
                                }
                        } else {
                            Modifier
                        }

                        InventoryHoldingCard(
                            holding = holding,
                            isPrivacyMode = isPrivacyMode,
                            isDragging = isDragging,
                            isExpanded = isExpanded,
                            showDragHandle = dragEnabled,
                            onToggleExpand = {
                                expandedSymbols = if (isExpanded) {
                                    expandedSymbols - holding.stockSymbol
                                } else {
                                    expandedSymbols + holding.stockSymbol
                                }
                            },
                            onEditQuote = { onEditStockQuote(holding) },
                            onQuickBuy = { onQuickBuy(holding) },
                            onQuickSell = { onQuickSell(holding) },
                            onQuickDividend = { onQuickDividend(holding) },
                            modifier = dragModifier,
                        )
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
                        contentType = { "ShortHoldingCard" },
                    ) { shortHolding ->
                        val shortKey = "short_${shortHolding.stockSymbol}"
                        val isExpanded = shortKey in expandedSymbols
                        InventoryHoldingCard(
                            holding = shortHolding,
                            isPrivacyMode = isPrivacyMode,
                            isDragging = false,
                            isExpanded = isExpanded,
                            showDragHandle = false,
                            onToggleExpand = {
                                expandedSymbols = if (isExpanded) {
                                    expandedSymbols - shortKey
                                } else {
                                    expandedSymbols + shortKey
                                }
                            },
                            onEditQuote = { onEditStockQuote(shortHolding) },
                            onQuickBuy = { onQuickBuy(shortHolding) },
                            onQuickSell = { onQuickSell(shortHolding) },
                            onQuickDividend = { onQuickDividend(shortHolding) },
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
    onTogglePin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val timeFormatter = remember { DateTimeFormatter.ofPattern("MM/dd HH:mm") }

    MetricCard(
        title = stringResource(R.string.inventory_summary_card_title),
        modifier = modifier,
        featured = true,
        headerTrailing = {
            IconButton(onClick = onTogglePin) {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = stringResource(
                        if (state.pinSummaryBar) R.string.inventory_unpin_summary_desc else R.string.inventory_pin_summary_desc,
                    ),
                    tint = if (state.pinSummaryBar) colors.brandAccent else colors.textMuted,
                )
            }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.inventory_today_pnl_label),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = state.todayPnl,
                    style = InvestLifeTheme.financialTypography.listValue,
                    trendColoring = true,
                    isMasked = isPrivacyMode,
                )
                ProfitLossBadge(
                    value = state.todayPnlPercent,
                    isMasked = isPrivacyMode,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.inventory_cumulative_pnl_label),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = state.cumulativeUnrealizedPnl,
                    style = InvestLifeTheme.financialTypography.listValue,
                    trendColoring = true,
                    isMasked = isPrivacyMode,
                )
                ProfitLossBadge(
                    value = state.cumulativeReturnRatePercent,
                    isMasked = isPrivacyMode,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.End,
            ) {
                Text(
                    text = stringResource(R.string.inventory_mv_cost_label),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = state.totalMarketValue,
                    style = InvestLifeTheme.financialTypography.listValue,
                    isMasked = isPrivacyMode,
                )
                PrivacyMaskableText(
                    amount = state.totalCost,
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                    isMasked = isPrivacyMode,
                )
            }
        }
        if (state.isRefreshingQuotes || state.lastQuoteUpdatedMillis != null) {
            val statusText = if (state.isRefreshingQuotes) {
                stringResource(R.string.quote_refreshing)
            } else {
                val formatted = Instant.ofEpochMilli(state.lastQuoteUpdatedMillis!!)
                    .atZone(WorkScheduler.TAIPEI_ZONE)
                    .format(timeFormatter)
                stringResource(
                    if (state.isIntradayQuote) R.string.quote_updated_intraday else R.string.quote_updated_closing,
                    formatted,
                )
            }
            Text(
                text = statusText,
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textMuted,
            )
        }
    }
}

@Composable
private fun InventoryHoldingCard(
    holding: InventoryHoldingUiModel,
    isPrivacyMode: Boolean,
    isDragging: Boolean,
    isExpanded: Boolean,
    showDragHandle: Boolean,
    onToggleExpand: () -> Unit,
    onEditQuote: () -> Unit,
    onQuickBuy: () -> Unit,
    onQuickSell: () -> Unit,
    onQuickDividend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    Surface(
        onClick = onToggleExpand,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(spacing.cardCornerRadius),
        color = if (isDragging) colors.surfaceElevated else colors.cardBackground,
        border = BorderStroke(
            width = if (isDragging) 1.5.dp else 1.dp,
            color = if (isDragging) colors.brandAccent else colors.cardBorder,
        ),
    ) {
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
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (showDragHandle) {
                        Icon(
                            imageVector = Icons.Rounded.DragIndicator,
                            contentDescription = stringResource(R.string.inventory_drag_handle_desc),
                            tint = colors.textMuted,
                        )
                    }
                    Column {
                        Text(
                            text = "${holding.stockSymbol} ${holding.stockName}",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FinancialText(
                                amount = holding.currentPrice,
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                scale = 2,
                                prefix = stringResource(R.string.inventory_current_price_prefix),
                            )
                            ProfitLossBadge(
                                value = holding.dailyChangePercent,
                                showArrow = true,
                            )
                            if (holding.isShortPosition) {
                                ProfitLossBadge(
                                    text = stringResource(R.string.inventory_short_liability_badge),
                                    tone = BadgeTone.WARNING,
                                    isMasked = false,
                                )
                            } else {
                                if (holding.dividendYieldPercent > BigDecimal.ZERO) {
                                    ProfitLossBadge(
                                        text = stringResource(
                                            R.string.inventory_yield_badge_format,
                                            holding.dividendYieldPercent.toPlainString(),
                                        ),
                                        tone = BadgeTone.BRAND,
                                        isMasked = isPrivacyMode,
                                    )
                                }
                                if (holding.pledgedShares.signum() > 0) {
                                    ProfitLossBadge(
                                        text = stringResource(
                                            R.string.inventory_pledged_badge,
                                            holding.pledgedShares.stripTrailingZeros().toPlainString(),
                                        ),
                                        tone = BadgeTone.WARNING,
                                        isMasked = isPrivacyMode,
                                    )
                                }
                            }
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onEditQuote) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.inventory_edit_quote_desc),
                            tint = colors.textSecondary,
                        )
                    }
                    Icon(
                        imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = stringResource(
                            if (isExpanded) R.string.inventory_collapse_lots else R.string.inventory_expand_lots,
                        ),
                        tint = colors.textSecondary,
                    )
                }
            }

            HorizontalDivider(color = colors.cardBorder)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.inventory_shares_avg_cost_label),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = holding.shares,
                        style = InvestLifeTheme.financialTypography.listValue,
                        isMasked = isPrivacyMode,
                        suffix = stringResource(R.string.common_shares_suffix),
                    )
                    PrivacyMaskableText(
                        amount = holding.averageCost,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                        isMasked = isPrivacyMode,
                        scale = 2,
                        prefix = stringResource(R.string.inventory_avg_cost_prefix),
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (holding.isShortPosition) {
                                R.string.inventory_short_liability_mv_label
                            } else {
                                R.string.inventory_holding_mv_label
                            },
                        ),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = holding.marketValue,
                        style = InvestLifeTheme.financialTypography.listValue,
                        isMasked = isPrivacyMode,
                        prefix = "NT$ ",
                    )
                    PrivacyMaskableText(
                        amount = holding.totalCost,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                        isMasked = isPrivacyMode,
                        prefix = stringResource(R.string.inventory_cost_prefix),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        text = stringResource(R.string.inventory_unrealized_pnl_label),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = holding.unrealizedPnl,
                        style = InvestLifeTheme.financialTypography.listValue,
                        trendColoring = true,
                        isMasked = isPrivacyMode,
                    )
                    ProfitLossBadge(
                        value = holding.returnRatePercent,
                        isMasked = isPrivacyMode,
                    )
                }
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(color = colors.cardBorder)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!holding.isShortPosition) {
                            item(key = "quick_buy") {
                                AssistChip(
                                    onClick = onQuickBuy,
                                    leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                                    label = { Text(stringResource(R.string.inventory_action_buy_more)) },
                                )
                            }
                            item(key = "quick_sell") {
                                AssistChip(
                                    onClick = onQuickSell,
                                    leadingIcon = { Icon(Icons.Rounded.Sell, contentDescription = null) },
                                    label = { Text(stringResource(R.string.inventory_action_sell)) },
                                )
                            }
                            item(key = "quick_dividend") {
                                AssistChip(
                                    onClick = onQuickDividend,
                                    leadingIcon = { Icon(Icons.Rounded.Payments, contentDescription = null) },
                                    label = { Text(stringResource(R.string.inventory_action_dividend)) },
                                )
                            }
                            item(key = "quick_quote") {
                                AssistChip(
                                    onClick = onEditQuote,
                                    leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                    label = { Text(stringResource(R.string.inventory_action_quote)) },
                                )
                            }
                        } else {
                            item(key = "quick_cover") {
                                AssistChip(
                                    onClick = onQuickSell,
                                    leadingIcon = { Icon(Icons.Rounded.Sell, contentDescription = null) },
                                    label = { Text(stringResource(R.string.inventory_action_cover)) },
                                )
                            }
                            item(key = "quick_quote_short") {
                                AssistChip(
                                    onClick = onEditQuote,
                                    leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                    label = { Text(stringResource(R.string.inventory_action_quote)) },
                                )
                            }
                        }
                    }

                    if (holding.lots.isNotEmpty()) {
                        HorizontalDivider(color = colors.cardBorder)
                        Text(
                            text = stringResource(R.string.inventory_lots_header, holding.lots.size),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        holding.lots.forEach { adjLot ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = adjLot.lot.buyDate.format(dateFormatter),
                                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                                        color = colors.textPrimary,
                                    )
                                    FinancialText(
                                        text = if (isPrivacyMode) {
                                            stringResource(
                                                R.string.inventory_lot_line_format,
                                                SHORT_PRIVACY_MASK,
                                                SHORT_PRIVACY_MASK,
                                            )
                                        } else {
                                            val sharesText = adjLot.adjustedRemainingShares.formatFinancial(
                                                scale = adjLot.adjustedRemainingShares.stripTrailingZeros().scale().coerceAtLeast(0),
                                            )
                                            stringResource(
                                                R.string.inventory_lot_line_format,
                                                sharesText,
                                                adjLot.adjustedUnitCost.formatFinancial(scale = 2),
                                            )
                                        },
                                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                                        color = colors.textSecondary,
                                    )
                                }
                                PrivacyMaskableText(
                                    amount = adjLot.costBasis,
                                    style = InvestLifeTheme.financialTypography.listValue,
                                    isMasked = isPrivacyMode,
                                    prefix = "NT$ ",
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateQuotePriceBottomSheet(
    holding: InventoryHoldingUiModel,
    onDismissRequest: () -> Unit,
    onConfirm: (newPrice: BigDecimal, dailyChange: BigDecimal, dividendYieldPercent: BigDecimal) -> Unit,
) {
    var priceInput by remember { mutableStateOf(holding.currentPrice.stripTrailingZeros().toPlainString()) }
    var changeInput by remember { mutableStateOf(holding.dailyChangeAmount.stripTrailingZeros().toPlainString()) }
    var yieldInput by remember { mutableStateOf(holding.dividendYieldPercent.stripTrailingZeros().toPlainString()) }

    val parsedPrice = priceInput.toDecimalInputOrNull()
    val priceError = if (priceInput.isBlank() || parsedPrice == null || parsedPrice <= BigDecimal.ZERO) {
        stringResource(R.string.inventory_quote_price_positive_error)
    } else {
        null
    }

    val changeTrimmed = changeInput.trim()
    val parsedChange = if (changeTrimmed.isEmpty()) BigDecimal.ZERO else changeInput.toDecimalInputOrNull()
    val changeError = if (changeTrimmed.isNotEmpty() && parsedChange == null) {
        stringResource(R.string.common_invalid_number)
    } else {
        null
    }

    val yieldTrimmed = yieldInput.trim()
    val parsedYield = if (yieldTrimmed.isEmpty()) BigDecimal.ZERO else yieldInput.toDecimalInputOrNull()
    val yieldError = if (yieldTrimmed.isNotEmpty() && (parsedYield == null || parsedYield < BigDecimal.ZERO)) {
        stringResource(R.string.inventory_quote_yield_error)
    } else {
        null
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.inventory_quote_sheet_title),
        subtitle = "${holding.stockSymbol} ${holding.stockName}",
    ) {
        OutlinedTextField(
            value = priceInput,
            onValueChange = { priceInput = it },
            label = { Text(stringResource(R.string.inventory_quote_price_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Next,
            ),
            isError = priceError != null,
            supportingText = priceError?.let { err -> { Text(err) } },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = changeInput,
                onValueChange = { changeInput = it },
                label = { Text(stringResource(R.string.inventory_quote_daily_change_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = changeError != null,
                supportingText = changeError?.let { err -> { Text(err) } },
                trailingIcon = {
                    TextButton(
                        onClick = {
                            val trimmed = changeInput.trim()
                            changeInput = if (trimmed.startsWith("-")) {
                                trimmed.removePrefix("-")
                            } else if (trimmed.isEmpty()) {
                                "-"
                            } else {
                                "-$trimmed"
                            }
                        },
                    ) {
                        Text("±")
                    }
                },
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = yieldInput,
                onValueChange = { yieldInput = it },
                label = { Text(stringResource(R.string.inventory_quote_yield_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                    },
                ),
                isError = yieldError != null,
                supportingText = yieldError?.let { err -> { Text(err) } },
                modifier = Modifier.weight(1f),
            )
        }
        Button(
            onClick = {
                val validPrice = parsedPrice ?: return@Button
                val validChange = parsedChange ?: return@Button
                val validYield = parsedYield ?: return@Button
                onConfirm(validPrice, validChange, validYield)
                onDismissRequest()
            },
            enabled = priceError == null && changeError == null && yieldError == null,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(stringResource(R.string.inventory_quote_submit_button))
        }
    }
}
