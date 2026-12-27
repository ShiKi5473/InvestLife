package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.domain.usecase.StockSymbolClassifier
import tw.com.investlife.domain.usecase.TradeCostBreakdown
import tw.com.investlife.ui.account.detail.StockFilterOption
import tw.com.investlife.ui.account.detail.StockSuggestionUiModel
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.DateFieldButton
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.components.formatShares
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddBuyTradeBottomSheet(
    recentTenStocks: List<StockFilterOption>,
    stockDirectory: List<StockSuggestionUiModel> = emptyList(),
    onDismissRequest: () -> Unit,
    onPreviewCost: (String, TradeType, BigDecimal, BigDecimal, LocalDate) -> TradeCostBreakdown?,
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
    initialDraft: LedgerDraft.TradeDraft? = null,
    fillMissingPriceFromQuote: Boolean = true,
) {
    val buyTradeTypes = remember {
        listOf(
            TradeType.BUY_CASH to R.string.inventory_buy_type_cash_short,
            TradeType.BUY_MARGIN to R.string.inventory_buy_type_margin_short,
            TradeType.SELL_SHORT to R.string.inventory_buy_type_short_sell,
            TradeType.DAY_TRADE_SELL_FIRST to R.string.inventory_buy_type_day_sell_first,
        )
    }

    val resolvedInitialSymbol = initialDraft?.stockSymbol ?: initialSymbol
    val resolvedInitialName = initialDraft?.stockName ?: initialName
    val resolvedInitialType = initialDraft?.tradeType
        ?.takeIf { candidate -> buyTradeTypes.any { it.first == candidate } }
        ?: initialTradeType

    val initialRefPrice = remember(resolvedInitialSymbol, stockDirectory) {
        if (resolvedInitialSymbol.isBlank()) null
        else stockDirectory.firstOrNull { it.symbol.equals(resolvedInitialSymbol, ignoreCase = true) }
            ?.lastPrice
            ?.takeIf { it > BigDecimal.ZERO }
    }
    val prefilledRefPrice = initialRefPrice.takeIf { fillMissingPriceFromQuote }
    val startingPrice = initialDraft?.price?.takeIf { it > BigDecimal.ZERO } ?: prefilledRefPrice

    var continuousMode by remember { mutableStateOf(false) }
    var symbolInput by remember { mutableStateOf(resolvedInitialSymbol) }
    var nameInput by remember { mutableStateOf(resolvedInitialName) }
    var selectedType by remember { mutableStateOf(resolvedInitialType) }
    var sharesInput by remember {
        mutableStateOf(initialDraft?.shares?.stripTrailingZeros()?.toPlainString().orEmpty())
    }
    var priceInput by remember {
        mutableStateOf(startingPrice?.stripTrailingZeros()?.toPlainString().orEmpty())
    }
    var priceAutoFilled by remember { mutableStateOf(initialDraft?.price == null && prefilledRefPrice != null) }
    var suggestionsDismissedForQuery by remember {
        mutableStateOf<String?>(resolvedInitialSymbol.takeIf { it.isNotBlank() })
    }
    var noteInput by remember { mutableStateOf(initialDraft?.note.orEmpty()) }
    val today = remember { LocalDate.now(TAIPEI_ZONE) }
    // 草稿沒有日期時留空讓使用者選，不直接用今天
    var pickedDate by remember { mutableStateOf(if (initialDraft != null) initialDraft.date else today) }
    val date = pickedDate ?: today
    var showDatePicker by remember { mutableStateOf(false) }
    var savedCount by remember { mutableIntStateOf(0) }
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
        parsedShares == null -> stringResource(R.string.common_invalid_number)
        parsedShares <= BigDecimal.ZERO || parsedShares.stripTrailingZeros().scale() > 0 ->
            stringResource(R.string.common_shares_integer_error)
        else -> null
    }
    val parsedPrice = priceInput.toDecimalInputOrNull()
    val priceError = if (priceInput.isNotBlank() && (parsedPrice == null || parsedPrice <= BigDecimal.ZERO)) {
        stringResource(R.string.inventory_price_positive_error)
    } else {
        null
    }
    val preview = if (sharesValid && parsedPrice != null && parsedPrice > BigDecimal.ZERO && symbolInput.isNotBlank()) {
        onPreviewCost(symbolInput.trim().uppercase(), selectedType, parsedShares!!, parsedPrice, date)
    } else {
        null
    }

    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.inventory_buy_sheet_title),
        subtitle = if (savedCount > 0) {
            stringResource(R.string.inventory_buy_sheet_continuous_subtitle_format, savedCount)
        } else {
            stringResource(R.string.inventory_buy_sheet_subtitle)
        },
        headerAction = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(
                        if (continuousMode) R.string.inventory_continuous_mode_on else R.string.inventory_continuous_mode_off,
                    ),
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
                text = stringResource(R.string.inventory_recent_stocks_label),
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
            items(buyTradeTypes) { (type, labelRes) ->
                FilterChip(
                    selected = selectedType == type,
                    onClick = { selectedType = type },
                    label = { Text(stringResource(labelRes)) },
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
                label = { Text(stringResource(R.string.common_stock_symbol_required_label)) },
                placeholder = { Text(stringResource(R.string.inventory_symbol_placeholder)) },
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
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.inventory_clear_symbol_desc),
                            )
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
                label = { Text(stringResource(R.string.common_stock_name_label)) },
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
                tradeDate = date,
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
                label = { Text(stringResource(R.string.inventory_shares_required_label)) },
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
                label = { Text(stringResource(R.string.inventory_trade_price_required_label)) },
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

        if (preview != null) {
            val isMasked = InvestLifeTheme.isPrivacyMode
            MetricCard(title = stringResource(R.string.inventory_settlement_card_title)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.inventory_fee_tax_label),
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
                                text = stringResource(
                                    R.string.inventory_margin_breakdown_format,
                                    preview.leverageAmount.formatFinancial(),
                                    preview.signedCashFlow.abs().formatFinancial(),
                                ),
                                isMasked = isMasked,
                                maskText = stringResource(
                                    R.string.inventory_margin_breakdown_format,
                                    SHORT_PRIVACY_MASK,
                                    SHORT_PRIVACY_MASK,
                                ),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                        } else if (selectedType == TradeType.SELL_SHORT && preview.leverageAmount > BigDecimal.ZERO) {
                            PrivacyMaskableText(
                                text = stringResource(
                                    R.string.inventory_short_breakdown_format,
                                    preview.leverageAmount.formatFinancial(),
                                    preview.borrowFee.formatFinancial(),
                                ),
                                isMasked = isMasked,
                                maskText = stringResource(
                                    R.string.inventory_short_breakdown_format,
                                    SHORT_PRIVACY_MASK,
                                    SHORT_PRIVACY_MASK,
                                ),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = stringResource(
                                when (selectedType) {
                                    TradeType.BUY_MARGIN -> R.string.inventory_margin_cash_required_label
                                    TradeType.SELL_SHORT -> R.string.inventory_short_cash_required_label
                                    else -> if (selectedType.isBuySide) {
                                        R.string.inventory_payable_settlement_label
                                    } else {
                                        R.string.inventory_receivable_settlement_label
                                    }
                                },
                            ),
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
                pickedDate != null &&
                sharesValid &&
                parsedPrice != null && parsedPrice > BigDecimal.ZERO,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                stringResource(
                    if (continuousMode) R.string.inventory_submit_and_continue else R.string.inventory_submit_single,
                ),
            )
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
                    add(
                        stringResource(
                            if (item.isEtf) R.string.inventory_suggestion_type_etf else R.string.inventory_suggestion_type_stock,
                        ),
                    )
                    if (item.heldShares > BigDecimal.ZERO) {
                        add(
                            stringResource(
                                R.string.inventory_suggestion_held_format,
                                if (InvestLifeTheme.isPrivacyMode) SHORT_PRIVACY_MASK else item.heldShares.formatShares(),
                            ),
                        )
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
    tradeDate: LocalDate,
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
                val taxLabel = stringResource(
                    when {
                        StockSymbolClassifier.isBondEtfTaxExempt(item.symbol, tradeDate) ->
                            R.string.inventory_tax_badge_bond_etf_exempt
                        StockSymbolClassifier.isReit(item.symbol) -> R.string.inventory_tax_badge_reit_exempt
                        StockSymbolClassifier.isEtn(item.symbol) -> R.string.inventory_tax_badge_etn
                        StockSymbolClassifier.isTdr(item.symbol) -> R.string.inventory_tax_badge_tdr
                        StockSymbolClassifier.isWarrant(item.symbol) -> R.string.inventory_tax_badge_warrant
                        item.isEtf -> R.string.inventory_tax_badge_etf
                        else -> R.string.inventory_tax_badge_stock
                    },
                )
                val badgeText = buildString {
                    if (item.marketLabel.isNotEmpty()) {
                        append(item.marketLabel)
                        append(" · ")
                    }
                    append(taxLabel)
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
                            prefix = stringResource(R.string.inventory_ref_price_prefix),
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
                            Text(stringResource(R.string.inventory_fill_ref_price_button))
                        }
                    }
                }
            }

            if (item.heldShares > BigDecimal.ZERO) {
                val displayText = if (InvestLifeTheme.isPrivacyMode) {
                    stringResource(
                        R.string.inventory_matched_held_format,
                        SHORT_PRIVACY_MASK,
                        SHORT_PRIVACY_MASK,
                    )
                } else {
                    val sharesText = item.heldShares.formatFinancial(
                        scale = item.heldShares.stripTrailingZeros().scale().coerceAtLeast(0),
                    )
                    val avgText = item.averageCost.formatFinancial(scale = 2)
                    stringResource(R.string.inventory_matched_held_format, sharesText, avgText)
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
