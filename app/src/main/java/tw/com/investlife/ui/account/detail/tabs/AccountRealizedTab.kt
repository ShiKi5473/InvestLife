package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.LotAllocation
import tw.com.investlife.domain.usecase.TradeCostBreakdown
import tw.com.investlife.ui.account.detail.RealizedStockGroupUiModel
import tw.com.investlife.ui.account.detail.RealizedTabState
import tw.com.investlife.ui.account.detail.SellableHoldingOption
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun AccountRealizedTab(
    state: RealizedTabState,
    isPrivacyMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val spacing = InvestLifeTheme.spacing
    val colors = InvestLifeTheme.colors
    var expandedSymbols by remember { mutableStateOf(setOf<String>()) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = spacing.screenHorizontal,
            vertical = spacing.elementSpacing,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
    ) {
        item(key = "realized_summary", contentType = "RealizedSummary") {
            MetricCard(
                title = stringResource(R.string.realized_summary_card_title),
                featured = true,
                headerTrailing = {
                    ProfitLossBadge(
                        value = state.totalReturnRatePercent,
                        isMasked = isPrivacyMode,
                    )
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.realized_total_pnl_label),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = state.totalRealizedPnl,
                            style = InvestLifeTheme.financialTypography.primaryAsset,
                            trendColoring = true,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = stringResource(R.string.realized_total_cost_label),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = state.totalHoldingCost,
                            style = InvestLifeTheme.financialTypography.cardMetric,
                            color = colors.textSecondary,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                }
            }
        }

        if (state.groups.isEmpty()) {
            item(key = "realized_empty", contentType = "EmptyState") {
                MetricCard(title = stringResource(R.string.realized_empty_title)) {
                    Text(
                        text = stringResource(R.string.realized_empty_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            }
        } else {
            items(
                items = state.groups,
                key = { group -> "realized_${group.stockSymbol}" },
                contentType = { "RealizedGroupCard" },
            ) { group ->
                val isExpanded = group.stockSymbol in expandedSymbols
                RealizedStockGroupCard(
                    group = group,
                    isExpanded = isExpanded,
                    isPrivacyMode = isPrivacyMode,
                    onToggleExpand = {
                        expandedSymbols = if (isExpanded) {
                            expandedSymbols - group.stockSymbol
                        } else {
                            expandedSymbols + group.stockSymbol
                        }
                    },
                )
            }
        }

        item(key = "realized_bottom_spacer", contentType = "Spacer") {
            Spacer(modifier = Modifier.height(72.dp))
        }
    }
}

@Composable
private fun RealizedStockGroupCard(
    group: RealizedStockGroupUiModel,
    isExpanded: Boolean,
    isPrivacyMode: Boolean,
    onToggleExpand: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    MetricCard(
        title = "${group.stockSymbol} ${group.stockName}",
        onClick = onToggleExpand,
        headerTrailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ProfitLossBadge(
                    value = group.returnRatePercent,
                    isMasked = isPrivacyMode,
                )
                Icon(
                    imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = stringResource(
                        if (isExpanded) R.string.realized_collapse_details_desc else R.string.realized_expand_details_desc,
                    ),
                    tint = colors.textSecondary,
                )
            }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = stringResource(R.string.realized_matched_shares_label),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = group.totalMatchedShares,
                    style = InvestLifeTheme.financialTypography.listValue,
                    isMasked = isPrivacyMode,
                    suffix = stringResource(R.string.common_shares_suffix),
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = stringResource(R.string.realized_pnl_label),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = group.totalRealizedPnl,
                    style = InvestLifeTheme.financialTypography.cardMetric,
                    trendColoring = true,
                    isMasked = isPrivacyMode,
                    prefix = "NT$ ",
                )
            }
        }

        AnimatedVisibility(visible = isExpanded) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HorizontalDivider(color = colors.cardBorder)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.realized_avg_buy_cost_label),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = group.avgBuyCost,
                            style = InvestLifeTheme.financialTypography.listValue,
                            isMasked = isPrivacyMode,
                            scale = 2,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.realized_avg_sell_price_label),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = group.avgSellPrice,
                            style = InvestLifeTheme.financialTypography.listValue,
                            isMasked = isPrivacyMode,
                            scale = 2,
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            text = stringResource(R.string.realized_fee_tax_header),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        FinancialText(
                            text = if (isPrivacyMode) {
                                "$SHORT_PRIVACY_MASK / $SHORT_PRIVACY_MASK"
                            } else {
                                "${group.totalFee.toPlainString()} / ${group.totalTax.toPlainString()}"
                            },
                            style = InvestLifeTheme.financialTypography.listValue,
                        )
                    }
                }

                HorizontalDivider(color = colors.cardBorder)
                Text(
                    text = stringResource(R.string.realized_matches_header_format, group.matches.size),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )

                group.matches.forEach { match ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${match.openDate.format(dateFormatter)} → ${match.closeDate.format(dateFormatter)}",
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textPrimary,
                            )
                            FinancialText(
                                text = if (isPrivacyMode) {
                                    stringResource(
                                        R.string.realized_match_detail_format,
                                        SHORT_PRIVACY_MASK,
                                        SHORT_PRIVACY_MASK,
                                        SHORT_PRIVACY_MASK,
                                    )
                                } else {
                                    stringResource(
                                        R.string.realized_match_detail_format,
                                        match.matchedShares.stripTrailingZeros().toPlainString(),
                                        match.openUnitCost.toPlainString(),
                                        match.closePrice.toPlainString(),
                                    )
                                },
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                        }
                        PrivacyMaskableText(
                            amount = match.realizedPnl,
                            style = InvestLifeTheme.financialTypography.listValue,
                            trendColoring = true,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSellTradeBottomSheet(
    sellableHoldings: List<SellableHoldingOption>,
    manualLotSelectionEnabled: Boolean,
    onDismissRequest: () -> Unit,
    onPreviewCost: (String, TradeType, BigDecimal, BigDecimal, LocalDate, BigDecimal?) -> TradeCostBreakdown?,
    onSubmitSell: (
        stockSymbol: String,
        stockName: String,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        note: String,
        selectedLots: List<LotAllocation>?,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit,
    initialSymbol: String? = null,
    initialTradeType: TradeType = TradeType.SELL_CASH,
    initialDraft: LedgerDraft.TradeDraft? = null,
) {
    val sellTypes = remember {
        listOf(
            TradeType.SELL_CASH to R.string.trade_type_sell_cash,
            TradeType.SELL_MARGIN to R.string.trade_type_sell_margin,
            TradeType.BUY_SHORT to R.string.realized_type_buy_short_cover,
            TradeType.DAY_TRADE_BUY_FIRST to R.string.realized_type_day_trade_buy,
        )
    }

    val resolvedInitialSymbol = initialDraft?.stockSymbol ?: initialSymbol
    val resolvedInitialType = initialDraft?.tradeType
        ?.takeIf { candidate -> sellTypes.any { it.first == candidate } }
        ?: initialTradeType

    var selectedType by remember { mutableStateOf(resolvedInitialType) }
    val eligibleOriginTypes = remember(selectedType) {
        selectedType.closableOriginTypes()
    }
    val typeFilteredHoldings = remember(sellableHoldings, eligibleOriginTypes) {
        sellableHoldings.filter { holding ->
            if (holding.lotOriginTypeById.isEmpty()) {
                selectedType == TradeType.SELL_CASH
            } else {
                holding.rawLots.any { holding.lotOriginTypeById[it.id] in eligibleOriginTypes }
            }
        }
    }

    var selectedSymbol by remember {
        mutableStateOf(
            if (resolvedInitialSymbol != null) {
                typeFilteredHoldings
                    .firstOrNull { it.stockSymbol.equals(resolvedInitialSymbol, ignoreCase = true) }
                    ?.stockSymbol
            } else {
                typeFilteredHoldings.firstOrNull()?.stockSymbol
            },
        )
    }
    LaunchedEffect(typeFilteredHoldings, resolvedInitialSymbol) {
        if (selectedSymbol == null || typeFilteredHoldings.none { it.stockSymbol == selectedSymbol }) {
            selectedSymbol = if (resolvedInitialSymbol != null) {
                typeFilteredHoldings
                    .firstOrNull { it.stockSymbol.equals(resolvedInitialSymbol, ignoreCase = true) }
                    ?.stockSymbol
            } else {
                typeFilteredHoldings.firstOrNull()?.stockSymbol
            }
        }
    }
    var date by remember { mutableStateOf(initialDraft?.date ?: LocalDate.now()) }
    var showDatePicker by remember { mutableStateOf(false) }

    val splitAdjuster = remember { ApplyStockSplitUseCase() }
    val holding = remember(typeFilteredHoldings, selectedSymbol, resolvedInitialSymbol) {
        if (resolvedInitialSymbol != null) {
            selectedSymbol?.let { sym ->
                typeFilteredHoldings.firstOrNull { it.stockSymbol == sym }
            }
        } else {
            typeFilteredHoldings.firstOrNull { it.stockSymbol == selectedSymbol }
                ?: typeFilteredHoldings.firstOrNull()
        }
    }
    val effectiveLots = remember(holding, date, eligibleOriginTypes) {
        if (holding == null) {
            emptyList()
        } else if (holding.rawLots.isNotEmpty()) {
            holding.rawLots
                .filter { lot ->
                    val originOk = holding.lotOriginTypeById.isEmpty() ||
                        holding.lotOriginTypeById[lot.id] in eligibleOriginTypes
                    originOk && !lot.buyDate.isAfter(date) && lot.remainingShares > BigDecimal.ZERO
                }
                .map { lot -> splitAdjuster.adjustLot(lot, holding.splits, date) }
                .filter { it.adjustedRemainingShares > BigDecimal.ZERO }
        } else {
            holding.lots
                .filter { !it.lot.buyDate.isAfter(date) && it.adjustedRemainingShares > BigDecimal.ZERO }
        }
    }
    val isLongPledgeRestricted = selectedType == TradeType.SELL_CASH
    val pledgedShares = if (isLongPledgeRestricted) {
        (holding?.pledgedShares ?: BigDecimal.ZERO).max(BigDecimal.ZERO)
    } else {
        BigDecimal.ZERO
    }
    val rawAvailableShares = remember(effectiveLots) {
        effectiveLots.fold(BigDecimal.ZERO) { acc, lot -> acc.add(lot.adjustedRemainingShares) }
    }
    val effectiveAvailableShares = remember(rawAvailableShares, pledgedShares) {
        rawAvailableShares.subtract(pledgedShares).max(BigDecimal.ZERO)
    }

    // M10：以股票代號（而非會隨報價異動的 holding 物件）作為 remember key，避免即時報價更新時清空使用者輸入
    val matchesDraftTarget = initialDraft != null &&
        (resolvedInitialSymbol == null || selectedSymbol.equals(resolvedInitialSymbol, ignoreCase = true)) &&
        selectedType == resolvedInitialType
    var sharesInput by remember(selectedSymbol, selectedType) {
        val draftShares = if (matchesDraftTarget) initialDraft?.shares else null
        mutableStateOf((draftShares ?: effectiveAvailableShares).stripTrailingZeros().toPlainString())
    }
    var priceInput by remember(selectedSymbol, selectedType) {
        val draftPrice = if (matchesDraftTarget) initialDraft?.price else null
        mutableStateOf((draftPrice ?: holding?.latestPrice)?.stripTrailingZeros()?.toPlainString().orEmpty())
    }
    var noteInput by remember { mutableStateOf(initialDraft?.note.orEmpty()) }
    var isSubmitting by remember { mutableStateOf(false) }

    val selectedLotMap = remember(selectedSymbol, manualLotSelectionEnabled, selectedType) {
        mutableStateMapOf<Long, Boolean>()
    }
    val selectedLotIds by remember {
        derivedStateOf { selectedLotMap.filterValues { it }.keys.toSet() }
    }

    val parsedShares = if (manualLotSelectionEnabled && holding != null) {
        effectiveLots
            .filter { it.lot.id in selectedLotIds }
            .fold(BigDecimal.ZERO) { acc, lot -> acc.add(lot.adjustedRemainingShares) }
    } else {
        sharesInput.toDecimalInputOrNull()
    }
    val sharesValid = parsedShares != null &&
        parsedShares > BigDecimal.ZERO &&
        parsedShares <= effectiveAvailableShares &&
        parsedShares.stripTrailingZeros().scale() <= 0
    val sharesError = if (sharesInput.isNotBlank() || manualLotSelectionEnabled) {
        when {
            !manualLotSelectionEnabled && parsedShares == null -> stringResource(R.string.common_invalid_number)
            !manualLotSelectionEnabled && (parsedShares!! <= BigDecimal.ZERO || parsedShares.stripTrailingZeros().scale() > 0) ->
                stringResource(R.string.common_shares_integer_error)
            parsedShares != null && parsedShares > effectiveAvailableShares ->
                stringResource(
                    R.string.realized_exceed_available_error_format,
                    effectiveAvailableShares.stripTrailingZeros().toPlainString(),
                )
            else -> null
        }
    } else {
        null
    }
    val parsedPrice = priceInput.toDecimalInputOrNull()
    val priceError = if (priceInput.isNotBlank() && (parsedPrice == null || parsedPrice <= BigDecimal.ZERO)) {
        stringResource(R.string.realized_price_positive_error)
    } else {
        null
    }

    val dayTradeEligibleShares = remember(
        effectiveLots,
        parsedShares,
        selectedType,
        date,
        manualLotSelectionEnabled,
        selectedLotIds,
        selectedSymbol,
    ) {
        val currentHolding = holding ?: return@remember null
        val requestedShares = parsedShares ?: return@remember null
        when {
            requestedShares <= BigDecimal.ZERO || selectedType != TradeType.SELL_CASH -> null
            manualLotSelectionEnabled -> effectiveLots
                .filter { adj ->
                    adj.lot.id in selectedLotIds &&
                        adj.lot.buyDate == date &&
                        currentHolding.lotOriginTypeById[adj.lot.id] in setOf(
                            TradeType.BUY_CASH,
                            TradeType.DAY_TRADE_BUY_FIRST,
                        )
                }
                .fold(BigDecimal.ZERO) { acc, adj -> acc.add(adj.adjustedRemainingShares) }
            else -> {
                var remaining: BigDecimal = requestedShares
                var eligible = BigDecimal.ZERO
                for (adj in effectiveLots) {
                    if (remaining <= BigDecimal.ZERO) break
                    val take = remaining.min(adj.adjustedRemainingShares)
                    val originType = currentHolding.lotOriginTypeById[adj.lot.id]
                    if (adj.lot.buyDate == date &&
                        (originType == null || originType == TradeType.BUY_CASH || originType == TradeType.DAY_TRADE_BUY_FIRST)
                    ) {
                        eligible = eligible.add(take)
                    }
                    remaining = remaining.subtract(take)
                }
                eligible
            }
        }
    }

    val previewCost = if (holding != null && parsedShares != null && parsedShares > BigDecimal.ZERO &&
        parsedPrice != null && parsedPrice > BigDecimal.ZERO
    ) {
        onPreviewCost(holding.stockSymbol, selectedType, parsedShares, parsedPrice, date, dayTradeEligibleShares)
    } else {
        null
    }

    // 預估沖銷成本與預估實現損益
    val estimatedCostBasis = remember(effectiveLots, parsedShares, manualLotSelectionEnabled, selectedLotIds) {
        if (effectiveLots.isEmpty() || parsedShares == null || parsedShares <= BigDecimal.ZERO) {
            BigDecimal.ZERO
        } else if (manualLotSelectionEnabled) {
            effectiveLots
                .filter { it.lot.id in selectedLotIds }
                .fold(BigDecimal.ZERO) { acc, lot -> acc.add(lot.costBasis) }
        } else {
            var remaining: BigDecimal = parsedShares
            var sum = BigDecimal.ZERO
            for (lot in effectiveLots) {
                if (remaining <= BigDecimal.ZERO) break
                val take = remaining.min(lot.adjustedRemainingShares)
                val sliceCost = if (take.compareTo(lot.adjustedRemainingShares) == 0) {
                    lot.costBasis
                } else {
                    take.multiply(lot.adjustedUnitCost)
                }
                sum = sum.add(sliceCost)
                remaining = remaining.subtract(take)
            }
            sum.setScale(0, RoundingMode.HALF_UP)
        }
    }
    val estimatedPnl = previewCost?.let { cost ->
        if (selectedType.isSellSide) cost.netAmount.subtract(estimatedCostBasis)
        else estimatedCostBasis.subtract(cost.netAmount)
    }

    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.realized_sheet_title),
        subtitle = stringResource(
            if (manualLotSelectionEnabled) R.string.realized_sheet_subtitle_manual else R.string.realized_sheet_subtitle_fifo,
        ),
    ) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sellTypes) { (type, labelRes) ->
                FilterChip(
                    selected = selectedType == type,
                    onClick = { selectedType = type },
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }

        if (typeFilteredHoldings.isEmpty()) {
            Text(
                text = stringResource(R.string.realized_no_eligible_holdings),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        } else {
            if (resolvedInitialSymbol != null && selectedSymbol == null) {
                val typeLabel = sellTypes.firstOrNull { it.first == selectedType }?.second?.let {
                    stringResource(it)
                } ?: selectedType.name
                Text(
                    text = stringResource(R.string.realized_initial_symbol_unavailable, resolvedInitialSymbol, typeLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.warning,
                )
            }
            Text(
                text = stringResource(R.string.realized_select_symbol_label),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(typeFilteredHoldings, key = { it.stockSymbol }) { item ->
                    FilterChip(
                        selected = holding?.stockSymbol == item.stockSymbol,
                        onClick = {
                            selectedSymbol = item.stockSymbol
                            selectedLotMap.clear()
                        },
                        label = { Text("${item.stockSymbol} ${item.stockName}") },
                    )
                }
            }

            if (manualLotSelectionEnabled && holding != null) {
                MetricCard(title = stringResource(R.string.realized_select_lots_card_title)) {
                    if (effectiveLots.isEmpty()) {
                        Text(
                            text = stringResource(R.string.realized_no_lots_on_date_format, date.format(dateFormatter)),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    } else {
                        effectiveLots.forEach { adjLot ->
                            val checked = selectedLotMap[adjLot.lot.id] == true
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { isChecked ->
                                            selectedLotMap[adjLot.lot.id] = isChecked
                                        },
                                    )
                                    Column {
                                        Text(
                                            text = stringResource(
                                                R.string.realized_lot_buy_date_format,
                                                adjLot.lot.buyDate.format(dateFormatter),
                                            ),
                                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                                            color = colors.textPrimary,
                                        )
                                        FinancialText(
                                            text = if (InvestLifeTheme.isPrivacyMode) {
                                                stringResource(
                                                    R.string.realized_lot_summary_format,
                                                    SHORT_PRIVACY_MASK,
                                                    SHORT_PRIVACY_MASK,
                                                )
                                            } else {
                                                stringResource(
                                                    R.string.realized_lot_summary_format,
                                                    adjLot.adjustedRemainingShares.stripTrailingZeros().toPlainString(),
                                                    adjLot.adjustedUnitCost.setScale(2, RoundingMode.HALF_UP).toPlainString(),
                                                )
                                            },
                                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                                            color = colors.textSecondary,
                                        )
                                    }
                                }
                                PrivacyMaskableText(
                                    amount = adjLot.costBasis,
                                    style = InvestLifeTheme.financialTypography.listValue,
                                    prefix = "NT$ ",
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = if (manualLotSelectionEnabled) {
                        parsedShares?.stripTrailingZeros()?.toPlainString() ?: "0"
                    } else {
                        sharesInput
                    },
                    onValueChange = { if (!manualLotSelectionEnabled) sharesInput = it },
                    enabled = !manualLotSelectionEnabled,
                    label = {
                        Text(
                            stringResource(
                                R.string.realized_close_shares_label_format,
                                effectiveAvailableShares.stripTrailingZeros().toPlainString(),
                            ),
                        )
                    },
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
                    onValueChange = { priceInput = it },
                    label = { Text(stringResource(R.string.realized_unit_price_label)) },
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

            if (pledgedShares.signum() > 0) {
                Text(
                    text = stringResource(
                        R.string.sell_pledged_cap_notice,
                        pledgedShares.stripTrailingZeros().toPlainString(),
                    ),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.warning,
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
                    label = { Text(stringResource(R.string.common_note_label)) },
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

            if (previewCost != null && estimatedPnl != null) {
                MetricCard(title = stringResource(R.string.realized_preview_card_title)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                text = stringResource(
                                    if (selectedType.isBuySide) R.string.realized_payable_cover_label else R.string.realized_receivable_net_label,
                                ),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                            PrivacyMaskableText(
                                amount = previewCost.netAmount,
                                style = InvestLifeTheme.financialTypography.cardMetric,
                                color = colors.brandAccent,
                                prefix = "NT$ ",
                            )
                            FinancialText(
                                text = if (InvestLifeTheme.isPrivacyMode) {
                                    stringResource(
                                        R.string.realized_preview_fee_tax_format,
                                        SHORT_PRIVACY_MASK,
                                        SHORT_PRIVACY_MASK,
                                    )
                                } else {
                                    stringResource(
                                        R.string.realized_preview_fee_tax_format,
                                        previewCost.fee.toPlainString(),
                                        previewCost.tax.toPlainString(),
                                    )
                                },
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = stringResource(R.string.realized_estimated_pnl_label),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                            PrivacyMaskableText(
                                amount = estimatedPnl,
                                style = InvestLifeTheme.financialTypography.cardMetric,
                                trendColoring = true,
                                prefix = "NT$ ",
                            )
                        }
                    }
                }
            }

            Button(
                onClick = {
                    val target = holding ?: return@Button
                    val shares = parsedShares ?: return@Button
                    val price = parsedPrice ?: return@Button
                    if (isSubmitting) return@Button
                    isSubmitting = true
                    val allocations = if (manualLotSelectionEnabled) {
                        effectiveLots
                            .filter { selectedLotMap[it.lot.id] == true }
                            .map { LotAllocation(it.lot.id, it.adjustedRemainingShares) }
                    } else {
                        null
                    }
                    onSubmitSell(
                        target.stockSymbol,
                        target.stockName,
                        selectedType,
                        shares,
                        price,
                        date,
                        noteInput,
                        allocations,
                        { onDismissRequest() },
                        { isSubmitting = false },
                    )
                },
                enabled = !isSubmitting &&
                    holding != null &&
                    sharesValid &&
                    parsedPrice != null && parsedPrice > BigDecimal.ZERO,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(stringResource(R.string.realized_submit_button))
            }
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
