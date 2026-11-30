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
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import tw.com.investlife.R
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.domain.usecase.TradeCostBreakdown
import tw.com.investlife.ui.account.detail.InventoryHoldingUiModel
import tw.com.investlife.ui.account.detail.InventoryTabState
import tw.com.investlife.ui.account.detail.StockFilterOption
import tw.com.investlife.ui.account.detail.StockSuggestionUiModel
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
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
                        MetricCard(title = "尚無持有庫存") {
                            Text(
                                text = "點擊右下角「+ 新增買進」記錄買進、融資買進、融券賣出或當沖交易。",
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
                            text = "融券／先賣部位",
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
        title = "庫存損益摘要",
        modifier = modifier,
        featured = true,
        headerTrailing = {
            IconButton(onClick = onTogglePin) {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = if (state.pinSummaryBar) "取消固定摘要條" else "固定摘要條",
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
                    text = "今日損益",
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
                    text = "累積損益",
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
                    text = "市值／成本",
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
                            contentDescription = "長按拖曳排序",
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
                                prefix = "現價 ",
                            )
                            ProfitLossBadge(
                                value = holding.dailyChangePercent,
                                showArrow = true,
                            )
                            if (holding.isShortPosition) {
                                ProfitLossBadge(
                                    text = "空單負債",
                                    tone = BadgeTone.WARNING,
                                    isMasked = false,
                                )
                            } else {
                                if (holding.dividendYieldPercent > BigDecimal.ZERO) {
                                    ProfitLossBadge(
                                        text = "殖利率 ${holding.dividendYieldPercent.toPlainString()}%",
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
                            contentDescription = "更新即時報價",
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
                        text = "股數／均價",
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = holding.shares,
                        style = InvestLifeTheme.financialTypography.listValue,
                        isMasked = isPrivacyMode,
                        suffix = " 股",
                    )
                    PrivacyMaskableText(
                        amount = holding.averageCost,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                        isMasked = isPrivacyMode,
                        scale = 2,
                        prefix = "均價 ",
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (holding.isShortPosition) "空單負債市值" else "持有市值",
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
                        prefix = "成本 ",
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        text = "未實現損益",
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
                                            "•••• 股 · 成本 ••••"
                                        } else {
                                            val sharesText = adjLot.adjustedRemainingShares.formatFinancial(
                                                scale = adjLot.adjustedRemainingShares.stripTrailingZeros().scale().coerceAtLeast(0),
                                            )
                                            "$sharesText 股 · 成本 ${adjLot.adjustedUnitCost.formatFinancial(scale = 2)}"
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
fun AddBuyTradeBottomSheet(
    recentTenStocks: List<StockFilterOption>,
    stockDirectory: List<StockSuggestionUiModel> = emptyList(),
    onDismissRequest: () -> Unit,
    onPreviewCost: (String, TradeType, BigDecimal, BigDecimal, LocalDate, BigDecimal?) -> TradeCostBreakdown?,
    onSubmitTrade: (
        stockSymbol: String,
        stockName: String,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        note: String,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit,
    initialSymbol: String = "",
    initialName: String = "",
    initialTradeType: TradeType = TradeType.BUY_CASH,
) {
    val buyTradeTypes = remember {
        listOf(
            TradeType.BUY_CASH to "現買",
            TradeType.BUY_MARGIN to "資買",
            TradeType.SELL_SHORT to "券賣",
            TradeType.DAY_TRADE_SELL_FIRST to "現沖賣",
        )
    }

    val initialRefPrice = remember(initialSymbol, stockDirectory) {
        if (initialSymbol.isBlank()) null
        else stockDirectory.firstOrNull { it.symbol.equals(initialSymbol, ignoreCase = true) }
            ?.lastPrice
            ?.takeIf { it > BigDecimal.ZERO }
    }

    var continuousMode by remember { mutableStateOf(false) }
    var symbolInput by remember { mutableStateOf(initialSymbol) }
    var nameInput by remember { mutableStateOf(initialName) }
    var selectedType by remember { mutableStateOf(initialTradeType) }
    var sharesInput by remember { mutableStateOf("") }
    var priceInput by remember { mutableStateOf(initialRefPrice?.stripTrailingZeros()?.toPlainString().orEmpty()) }
    var priceAutoFilled by remember { mutableStateOf(initialRefPrice != null) }
    var suggestionsDismissedForQuery by remember { mutableStateOf<String?>(initialSymbol.takeIf { it.isNotBlank() }) }
    var noteInput by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var showDatePicker by remember { mutableStateOf(false) }
    var savedCount by remember { mutableStateOf(0) }
    var isSubmitting by remember { mutableStateOf(false) }

    fun applyStockSuggestion(item: StockSuggestionUiModel) {
        symbolInput = item.symbol
        nameInput = item.name
        val refPrice = item.lastPrice
        if (refPrice != null && refPrice > BigDecimal.ZERO && (priceInput.isBlank() || priceAutoFilled)) {
            priceInput = refPrice.stripTrailingZeros().toPlainString()
            priceAutoFilled = true
        }
        suggestionsDismissedForQuery = item.symbol
    }

    val activeQuery = symbolInput.trim().ifEmpty { nameInput.trim() }
    val suggestions = remember(stockDirectory, activeQuery) {
        TwStockCatalog.search(
            query = activeQuery,
            items = stockDirectory,
            symbolOf = { it.symbol },
            nameOf = { it.name },
            isHeld = { it.heldShares > BigDecimal.ZERO },
            isRecent = { it.isRecent },
            limit = 6,
        )
    }
    val matchedStock = remember(stockDirectory, symbolInput) {
        val clean = symbolInput.trim()
        if (clean.isEmpty()) null else stockDirectory.firstOrNull { it.symbol.equals(clean, ignoreCase = true) }
    }

    val parsedShares = sharesInput.toDecimalInputOrNull()
    val sharesValid = parsedShares != null &&
        parsedShares > BigDecimal.ZERO &&
        parsedShares.stripTrailingZeros().scale() <= 0
    val sharesError = when {
        sharesInput.isBlank() -> null
        parsedShares == null -> "請輸入有效數字"
        parsedShares <= BigDecimal.ZERO || parsedShares.stripTrailingZeros().scale() > 0 ->
            "股數須為正整數"
        else -> null
    }
    val parsedPrice = priceInput.toDecimalInputOrNull()
    val priceError = if (priceInput.isNotBlank() && (parsedPrice == null || parsedPrice <= BigDecimal.ZERO)) {
        "成交價須大於 0"
    } else {
        null
    }
    val preview = if (sharesValid && parsedPrice != null && parsedPrice > BigDecimal.ZERO && symbolInput.isNotBlank()) {
        onPreviewCost(symbolInput.trim().uppercase(), selectedType, parsedShares!!, parsedPrice, date, null)
    } else {
        null
    }

    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = "新增買進／開倉交易",
        subtitle = if (savedCount > 0) "已連續儲存 $savedCount 筆交易" else "支援部分代號搜尋、參考價代入與手續費即時試算",
        headerAction = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (continuousMode) "連續記帳" else "單筆",
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                Switch(
                    checked = continuousMode,
                    onCheckedChange = { continuousMode = it },
                )
            }
        },
    ) {
        if (recentTenStocks.isNotEmpty()) {
            Text(
                text = "最近常用股票",
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(recentTenStocks, key = { it.symbol }) { stock ->
                    FilterChip(
                        selected = symbolInput.equals(stock.symbol, ignoreCase = true),
                        onClick = {
                            val match = stockDirectory.firstOrNull {
                                it.symbol.equals(stock.symbol, ignoreCase = true)
                            }
                            if (match != null) {
                                applyStockSuggestion(match)
                            } else {
                                symbolInput = stock.symbol
                                nameInput = stock.name
                                suggestionsDismissedForQuery = stock.symbol
                            }
                        },
                        label = { Text("${stock.symbol} ${stock.name}") },
                    )
                }
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(buyTradeTypes) { (type, label) ->
                FilterChip(
                    selected = selectedType == type,
                    onClick = { selectedType = type },
                    label = { Text(label) },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = symbolInput,
                onValueChange = {
                    symbolInput = it
                    suggestionsDismissedForQuery = null
                },
                label = { Text("股票代號 *") },
                placeholder = { Text("如 233 / 685") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    imeAction = ImeAction.Next,
                ),
                trailingIcon = if (symbolInput.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = {
                                symbolInput = ""
                                nameInput = ""
                                suggestionsDismissedForQuery = null
                                if (priceAutoFilled) {
                                    priceInput = ""
                                    priceAutoFilled = false
                                }
                            },
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "清除股票代號")
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = nameInput,
                onValueChange = {
                    nameInput = it
                    suggestionsDismissedForQuery = null
                },
                label = { Text("股票名稱") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.weight(1f),
            )
        }

        AnimatedVisibility(
            visible = activeQuery.isNotEmpty() &&
                suggestionsDismissedForQuery != activeQuery &&
                suggestions.isNotEmpty(),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.cardBorder),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    suggestions.forEachIndexed { idx, item ->
                        StockSuggestionRow(
                            item = item,
                            onClick = { applyStockSuggestion(item) },
                        )
                        if (idx < suggestions.lastIndex) {
                            HorizontalDivider(color = colors.cardBorder)
                        }
                    }
                }
            }
        }

        if (matchedStock != null) {
            MatchedStockDetailCard(
                item = matchedStock,
                parsedPrice = parsedPrice,
                onFillReferencePrice = { refPrice ->
                    priceInput = refPrice.stripTrailingZeros().toPlainString()
                    priceAutoFilled = true
                },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = sharesInput,
                onValueChange = { sharesInput = it },
                label = { Text("股數 *") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                ),
                isError = sharesError != null,
                supportingText = sharesError?.let { err -> { Text(err) } },
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = priceInput,
                onValueChange = {
                    priceInput = it
                    priceAutoFilled = it.isBlank()
                },
                label = { Text("成交價 *") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = priceError != null,
                supportingText = priceError?.let { err -> { Text(err) } },
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { showDatePicker = true },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                Text(" ${date.format(dateFormatter)}")
            }
            OutlinedTextField(
                value = noteInput,
                onValueChange = { noteInput = it },
                label = { Text("備註") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                    },
                ),
                modifier = Modifier.weight(1f),
            )
        }

        if (preview != null) {
            val isMasked = InvestLifeTheme.isPrivacyMode
            MetricCard(title = "交割試算") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "手續費 / 證交稅",
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            text = "NT$ ${preview.fee.formatFinancial()} / ${preview.tax.formatFinancial()}",
                            isMasked = isMasked,
                            style = InvestLifeTheme.financialTypography.listValue,
                        )
                        if (selectedType == TradeType.BUY_MARGIN && preview.leverageAmount > BigDecimal.ZERO) {
                            PrivacyMaskableText(
                                text = "融資 ${preview.leverageAmount.formatFinancial()} · 自備款 ${preview.signedCashFlow.abs().formatFinancial()}",
                                isMasked = isMasked,
                                maskText = "融資 •••• · 自備款 ••••",
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                        } else if (selectedType == TradeType.SELL_SHORT && preview.leverageAmount > BigDecimal.ZERO) {
                            PrivacyMaskableText(
                                text = "保證金 ${preview.leverageAmount.formatFinancial()} · 借券費 ${preview.borrowFee.formatFinancial()}",
                                isMasked = isMasked,
                                maskText = "保證金 •••• · 借券費 ••••",
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = when (selectedType) {
                                TradeType.BUY_MARGIN -> "自備交割現金"
                                TradeType.SELL_SHORT -> "需扣保證金＋借券費"
                                else -> if (selectedType.isBuySide) "應付交割股款" else "預估應收股款"
                            },
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        val displayCash = when {
                            selectedType == TradeType.BUY_MARGIN || selectedType == TradeType.SELL_SHORT ->
                                preview.signedCashFlow.abs()
                            else -> preview.netAmount
                        }
                        PrivacyMaskableText(
                            amount = displayCash,
                            isMasked = isMasked,
                            style = InvestLifeTheme.financialTypography.cardMetric,
                            color = colors.brandAccent,
                            prefix = "NT$ ",
                        )
                    }
                }
            }
        }

        Button(
            onClick = {
                val shares = parsedShares ?: return@Button
                val price = parsedPrice ?: return@Button
                if (isSubmitting) return@Button
                isSubmitting = true
                onSubmitTrade(
                    symbolInput,
                    nameInput,
                    selectedType,
                    shares,
                    price,
                    date,
                    noteInput,
                    {
                        if (continuousMode) {
                            savedCount++
                            symbolInput = ""
                            nameInput = ""
                            sharesInput = ""
                            priceInput = ""
                            priceAutoFilled = false
                            suggestionsDismissedForQuery = null
                            noteInput = ""
                        } else {
                            onDismissRequest()
                        }
                    },
                    { isSubmitting = false },
                )
            },
            enabled = !isSubmitting &&
                symbolInput.isNotBlank() &&
                sharesValid &&
                parsedPrice != null && parsedPrice > BigDecimal.ZERO,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(if (continuousMode) "儲存並繼續下一筆" else "確認記錄交易")
        }
    }

    if (showDatePicker) {
        LocalDatePickerDialog(
            initialDate = date,
            onDismiss = { showDatePicker = false },
            onConfirm = { picked ->
                date = picked
                showDatePicker = false
            },
        )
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
        "請輸入大於 0 的有效股價"
    } else {
        null
    }

    val changeTrimmed = changeInput.trim()
    val parsedChange = if (changeTrimmed.isEmpty()) BigDecimal.ZERO else changeInput.toDecimalInputOrNull()
    val changeError = if (changeTrimmed.isNotEmpty() && parsedChange == null) {
        "請輸入有效數字"
    } else {
        null
    }

    val yieldTrimmed = yieldInput.trim()
    val parsedYield = if (yieldTrimmed.isEmpty()) BigDecimal.ZERO else yieldInput.toDecimalInputOrNull()
    val yieldError = if (yieldTrimmed.isNotEmpty() && (parsedYield == null || parsedYield < BigDecimal.ZERO)) {
        "殖利率不可小於 0"
    } else {
        null
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = "更新即時報價",
        subtitle = "${holding.stockSymbol} ${holding.stockName}",
    ) {
        OutlinedTextField(
            value = priceInput,
            onValueChange = { priceInput = it },
            label = { Text("最新股價（TWD）") },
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
                label = { Text("當日漲跌 (元)") },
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
                label = { Text("現金殖利率 (%)") },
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
            Text("更新報價並重算損益")
        }
    }
}

@Composable
private fun StockSuggestionRow(
    item: StockSuggestionUiModel,
    onClick: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    Surface(
        onClick = onClick,
        color = Color.Transparent,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "${item.symbol} ${item.name}",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val metaParts = buildList {
                    if (item.marketLabel.isNotEmpty()) add(item.marketLabel)
                    add(if (item.isEtf) "ETF" else "個股")
                    if (item.heldShares > BigDecimal.ZERO) {
                        add("庫存 ${item.heldShares.stripTrailingZeros().toPlainString()} 股")
                    }
                }
                Text(
                    text = metaParts.joinToString(" · "),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (item.lastPrice != null && item.lastPrice > BigDecimal.ZERO) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    FinancialText(
                        amount = item.lastPrice,
                        style = InvestLifeTheme.financialTypography.listValue,
                        scale = 2,
                        prefix = "NT$ ",
                    )
                    ProfitLossBadge(
                        value = item.changePercent,
                        showArrow = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun MatchedStockDetailCard(
    item: StockSuggestionUiModel,
    parsedPrice: BigDecimal?,
    onFillReferencePrice: (BigDecimal) -> Unit,
) {
    val colors = InvestLifeTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = colors.cardBackground,
        border = BorderStroke(1.dp, colors.cardBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${item.symbol} ${item.name}",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val badgeText = buildString {
                    if (item.marketLabel.isNotEmpty()) {
                        append(item.marketLabel)
                        append(" · ")
                    }
                    append(if (item.isEtf) "ETF 證交稅 0.1%" else "現股證交稅 0.3%")
                }
                ProfitLossBadge(
                    text = badgeText,
                    tone = BadgeTone.BRAND,
                )
            }

            if (item.lastPrice != null && item.lastPrice > BigDecimal.ZERO) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FinancialText(
                            amount = item.lastPrice,
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textPrimary,
                            scale = 2,
                            prefix = "參考收盤價 NT$ ",
                        )
                        ProfitLossBadge(
                            value = item.changePercent,
                            showArrow = true,
                        )
                    }
                    if (parsedPrice == null || parsedPrice.compareTo(item.lastPrice) != 0) {
                        TextButton(
                            onClick = { onFillReferencePrice(item.lastPrice) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text("帶入參考價")
                        }
                    }
                }
            }

            if (item.heldShares > BigDecimal.ZERO) {
                val displayText = if (InvestLifeTheme.isPrivacyMode) {
                    "目前庫存 •••• 股 ｜ 均價 ••••"
                } else {
                    val sharesText = item.heldShares.formatFinancial(
                        scale = item.heldShares.stripTrailingZeros().scale().coerceAtLeast(0),
                    )
                    val avgText = item.averageCost.formatFinancial(scale = 2)
                    "目前庫存 $sharesText 股 ｜ 均價 $avgText"
                }
                Text(
                    text = displayText,
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
            }
        }
    }
}
