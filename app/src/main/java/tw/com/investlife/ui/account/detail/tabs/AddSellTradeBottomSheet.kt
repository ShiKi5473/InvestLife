package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import kotlinx.coroutines.delay
import tw.com.investlife.R
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.LotAllocation
import tw.com.investlife.domain.usecase.toWholeShareAllocations
import tw.com.investlife.ui.account.detail.SellableHoldingOption
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.DateFieldButton
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatShares
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 輸入停頓後才重算，避免每打一個字就讀取資料庫 */
private const val BACKDATED_PREVIEW_DEBOUNCE_MS = 150L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSellTradeBottomSheet(
    sellableHoldings: List<SellableHoldingOption>,
    manualLotSelectionEnabled: Boolean,
    onDismissRequest: () -> Unit,
    onPreviewClose: (
        holding: SellableHoldingOption,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        selectedLots: List<LotAllocation>?,
    ) -> Transaction?,
    onPreviewBackdatedClose: suspend (
        holding: SellableHoldingOption,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        selectedLots: List<LotAllocation>?,
    ) -> Transaction?,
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
    val today = remember { LocalDate.now(WorkScheduler.TAIPEI_ZONE) }
    // 草稿沒有的欄位一律留空讓使用者補，不拿今天、最新價或全部庫存代替
    var pickedDate by remember { mutableStateOf(if (initialDraft != null) initialDraft.date else today) }
    val date = pickedDate ?: today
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
    val unitDates = remember(holding) {
        if (holding == null) {
            emptyMap()
        } else {
            val referencePrice = holding.latestQuoteDate?.let { d ->
                holding.latestQuotePrice?.takeIf { it.signum() > 0 }?.let { p -> d to p }
            }
            ApplyStockSplitUseCase.findUnitDates(holding.splits, holding.transactions, referencePrice = referencePrice)
        }
    }
    val effectiveLots = remember(holding, date, eligibleOriginTypes, unitDates) {
        if (holding == null) {
            emptyList()
        } else if (holding.rawLots.isNotEmpty()) {
            splitAdjuster.adjustLots(
                lots = holding.rawLots.filter { !it.buyDate.isAfter(date) && it.remainingShares > BigDecimal.ZERO },
                splitsForSymbol = holding.splits,
                transactions = holding.transactions,
                asOfDate = date,
                unitDates = unitDates,
            ).filter { item ->
                val originOk = holding.lotOriginTypeById.isEmpty() ||
                    holding.lotOriginTypeById[item.lot.id] in eligibleOriginTypes
                originOk && item.adjustedRemainingShares > BigDecimal.ZERO
            }
        } else {
            holding.lots
                .filter { !it.lot.buyDate.isAfter(date) && it.adjustedRemainingShares > BigDecimal.ZERO }
        }
    }
    val isLongPledgeRestricted = selectedType == TradeType.SELL_CASH || selectedType == TradeType.DAY_TRADE_SELL_FIRST
    val pledgedShares = if (isLongPledgeRestricted) {
        (holding?.pledgedShares ?: BigDecimal.ZERO).max(BigDecimal.ZERO)
    } else {
        BigDecimal.ZERO
    }
    val hasLaterReplayTrigger = remember(holding, date) {
        holding != null && holding.transactions.any {
            (it.isClosing || it.tradeType.isDayTrade) && !it.date.isBefore(date)
        }
    }
    val rawAvailableShares = remember(effectiveLots, holding, date, selectedType, hasLaterReplayTrigger) {
        val fromLots = effectiveLots.fold(BigDecimal.ZERO) { acc, lot -> acc.add(lot.adjustedRemainingShares) }
        if (!hasLaterReplayTrigger || holding == null) {
            fromLots
        } else {
            // 補登日期早於或等於後續平倉／當沖時，依日期順序與分割比例推算當時可賣股數（實際寫入前仍會整段重算驗證）
            val origins = selectedType.closableOriginTypes()
            val closeTypes = TradeType.entries.filter { it.closableOriginTypes().any { o -> o in origins } }.toSet()
            val trades = holding.transactions
                .filter { !it.date.isAfter(date) }
                .sortedWith(compareBy({ it.date }, { it.id }))
            val splits = holding.splits
                .filter { !it.effectiveDate.isAfter(date) }
                .sortedBy { it.effectiveDate }
            var held = BigDecimal.ZERO
            var tradeIdx = 0
            fun applyTradesWhile(predicate: (java.time.LocalDate) -> Boolean) {
                while (tradeIdx < trades.size && predicate(trades[tradeIdx].date)) {
                    val tx = trades[tradeIdx++]
                    val shares = ApplyStockSplitUseCase.sharesOnTradeDate(tx, holding.splits, unitDates)
                    when {
                        !tx.isClosing && tx.tradeType in origins -> held = held.add(shares)
                        tx.isClosing && tx.tradeType in closeTypes -> held = held.subtract(shares)
                    }
                }
            }
            for (split in splits) {
                applyTradesWhile { it.isBefore(split.effectiveDate) }
                held = ApplyStockSplitUseCase.sharesAfterSplit(held.max(BigDecimal.ZERO), split)
            }
            applyTradesWhile { !it.isAfter(date) }
            held.max(fromLots).max(BigDecimal.ZERO)
        }
    }
    val isBackdatedClose = hasLaterReplayTrigger
    val effectiveAvailableShares = remember(rawAvailableShares, pledgedShares) {
        rawAvailableShares.subtract(pledgedShares).max(BigDecimal.ZERO)
    }

    // M10：以股票代號（而非會隨報價異動的 holding 物件）作為 remember key，避免即時報價更新時清空使用者輸入
    val matchingDraft = initialDraft?.takeIf {
        resolvedInitialSymbol == null || selectedSymbol.equals(resolvedInitialSymbol, ignoreCase = true)
    }
    var sharesInput by remember(selectedSymbol, selectedType) {
        val initialShares = if (initialDraft != null) matchingDraft?.shares else effectiveAvailableShares
        mutableStateOf(initialShares?.stripTrailingZeros()?.toPlainString().orEmpty())
    }
    var priceInput by remember(selectedSymbol, selectedType) {
        val initialPrice = if (initialDraft != null) matchingDraft?.price else holding?.latestPrice
        mutableStateOf(initialPrice?.stripTrailingZeros()?.toPlainString().orEmpty())
    }
    var noteInput by remember { mutableStateOf(initialDraft?.note.orEmpty()) }
    var isSubmitting by remember { mutableStateOf(false) }

    val selectedLotMap = remember(selectedSymbol, manualLotSelectionEnabled, selectedType) {
        mutableStateMapOf<Long, Boolean>()
    }
    val selectedLotIds by remember {
        derivedStateOf { selectedLotMap.filterValues { it }.keys.toSet() }
    }

    val selectedAllocations = if (manualLotSelectionEnabled) {
        effectiveLots.filter { it.lot.id in selectedLotIds }.toWholeShareAllocations()
    } else {
        null
    }
    val parsedShares = selectedAllocations?.sumOf { it.sharesToClose } ?: sharesInput.toDecimalInputOrNull()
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

    val canPreview = holding != null && parsedShares != null && parsedShares > BigDecimal.ZERO &&
        parsedPrice != null && parsedPrice > BigDecimal.ZERO
    val directPreview = remember(holding, selectedType, parsedShares, parsedPrice, date, selectedAllocations, isBackdatedClose) {
        if (isBackdatedClose || !canPreview) {
            null
        } else {
            onPreviewClose(holding, selectedType, parsedShares, parsedPrice, date, selectedAllocations)
        }
    }
    // 補登時目前剩餘的批次已被後面的平倉用掉一部分，要依日期順序重算才是存檔後的結果
    var backdatedPreview by remember(selectedSymbol, selectedType) { mutableStateOf<Transaction?>(null) }
    LaunchedEffect(selectedSymbol, holding, selectedType, parsedShares, parsedPrice, date, selectedAllocations, isBackdatedClose) {
        if (!isBackdatedClose || !canPreview) {
            backdatedPreview = null
        } else {
            delay(BACKDATED_PREVIEW_DEBOUNCE_MS)
            backdatedPreview = onPreviewBackdatedClose(holding, selectedType, parsedShares, parsedPrice, date, selectedAllocations)
        }
    }
    val previewTrade = if (isBackdatedClose) backdatedPreview else directPreview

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
                                                    adjLot.adjustedRemainingShares.formatShares(),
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
                                if (InvestLifeTheme.isPrivacyMode) SHORT_PRIVACY_MASK else effectiveAvailableShares.formatShares(),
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

            if (isBackdatedClose) {
                Text(
                    text = stringResource(R.string.trade_backdated_hint),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.warning,
                )
            }

            if (pledgedShares.signum() > 0) {
                Text(
                    text = stringResource(
                        R.string.sell_pledged_cap_notice,
                        if (InvestLifeTheme.isPrivacyMode) SHORT_PRIVACY_MASK else pledgedShares.formatShares(),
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
                DateFieldButton(
                    text = pickedDate?.let { " ${it.format(dateFormatter)}" },
                    missingText = stringResource(R.string.common_date_missing),
                    onClick = { showDatePicker = true },
                    modifier = Modifier.weight(1f),
                )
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

            if (previewTrade != null) {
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
                                amount = previewTrade.netAmount,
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
                                        previewTrade.fee.toPlainString(),
                                        previewTrade.tax.toPlainString(),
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
                                amount = previewTrade.realizedPnl ?: BigDecimal.ZERO,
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
                    onSubmitSell(
                        target.stockSymbol,
                        target.stockName,
                        selectedType,
                        shares,
                        price,
                        date,
                        noteInput,
                        selectedAllocations,
                        { onDismissRequest() },
                        { isSubmitting = false },
                    )
                },
                enabled = !isSubmitting &&
                    holding != null &&
                    pickedDate != null &&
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
            maxDate = today,
            onDismiss = { showDatePicker = false },
            onConfirm = { picked ->
                pickedDate = picked
                showDatePicker = false
            },
        )
    }
}
