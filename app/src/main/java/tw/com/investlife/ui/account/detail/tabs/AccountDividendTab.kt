package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.usecase.DividendCalculationResult
import tw.com.investlife.ui.account.detail.DividendTabState
import tw.com.investlife.ui.account.detail.InventoryHoldingUiModel
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.DEFAULT_PRIVACY_MASK
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun AccountDividendTab(
    state: DividendTabState,
    isPrivacyMode: Boolean,
    onEditDividend: (Dividend) -> Unit,
    onDeleteDividend: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = InvestLifeTheme.spacing
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    var dividendPendingDelete by remember { mutableStateOf<Dividend?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = spacing.screenHorizontal,
            vertical = spacing.elementSpacing,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
    ) {
        item(key = "dividend_summary", contentType = "DividendSummary") {
            MetricCard(
                title = stringResource(R.string.dividend_summary_title),
                featured = true,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.dividend_net_cash),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = state.totalNetCash,
                            style = InvestLifeTheme.financialTypography.primaryAsset,
                            color = colors.brandAccent,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = stringResource(R.string.dividend_stock_shares),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = state.totalStockShares,
                            style = InvestLifeTheme.financialTypography.cardMetric,
                            isMasked = isPrivacyMode,
                            scale = 2,
                            suffix = stringResource(R.string.common_shares_suffix),
                        )
                    }
                }
            }
        }

        if (state.items.isEmpty()) {
            item(key = "dividend_empty", contentType = "EmptyState") {
                MetricCard(title = stringResource(R.string.dividend_empty_title)) {
                    Text(
                        text = stringResource(R.string.dividend_empty_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            }
        } else {
            items(
                items = state.items,
                key = { item -> "dividend_${item.dividend.id}" },
                contentType = { "DividendCard" },
            ) { item ->
                val div = item.dividend
                MetricCard(
                    title = "${div.stockSymbol} ${div.stockName}".trim(),
                    headerTrailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (div.nhiFee > BigDecimal.ZERO) {
                                ProfitLossBadge(
                                    text = stringResource(
                                        R.string.dividend_nhi_badge_format,
                                        div.nhiFee.toPlainString(),
                                    ),
                                    tone = BadgeTone.WARNING,
                                    isMasked = isPrivacyMode,
                                )
                            }
                            IconButton(onClick = { onEditDividend(div) }) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = stringResource(R.string.dividend_edit_desc),
                                    tint = colors.textSecondary,
                                )
                            }
                            IconButton(onClick = { dividendPendingDelete = div }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.dividend_delete_desc),
                                    tint = colors.danger,
                                )
                            }
                        }
                    },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.dividend_ex_date_format,
                                div.exDate.format(dateFormatter),
                            ),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = stringResource(
                                R.string.dividend_pay_date_format,
                                div.payDate.format(dateFormatter),
                            ),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                    }
                    HorizontalDivider(color = colors.cardBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.dividend_per_share_header),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                            FinancialText(
                                text = if (isPrivacyMode) {
                                    "$SHORT_PRIVACY_MASK / $SHORT_PRIVACY_MASK"
                                } else {
                                    "${div.cashPerShare.toPlainString()} / ${div.stockPerShare.toPlainString()}"
                                },
                                style = InvestLifeTheme.financialTypography.listValue,
                            )
                            PrivacyMaskableText(
                                amount = div.heldShares,
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                                isMasked = isPrivacyMode,
                                suffix = stringResource(R.string.dividend_held_shares_base_suffix),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.dividend_nhi_remittance_header),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                            FinancialText(
                                text = if (isPrivacyMode) {
                                    "$SHORT_PRIVACY_MASK / $SHORT_PRIVACY_MASK"
                                } else {
                                    "${div.nhiFee.toPlainString()} / ${div.remittanceFee.toPlainString()}"
                                },
                                style = InvestLifeTheme.financialTypography.listValue,
                            )
                            if (item.stockSharesReceived > BigDecimal.ZERO) {
                                PrivacyMaskableText(
                                    amount = item.stockSharesReceived,
                                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                                    color = colors.brandAccent,
                                    isMasked = isPrivacyMode,
                                    scale = 2,
                                    prefix = stringResource(R.string.dividend_stock_bonus_prefix),
                                    suffix = stringResource(R.string.common_shares_suffix),
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text(
                                text = stringResource(R.string.dividend_net_cash_label),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                            PrivacyMaskableText(
                                amount = div.netCash,
                                style = InvestLifeTheme.financialTypography.cardMetric,
                                color = colors.brandAccent,
                                isMasked = isPrivacyMode,
                                prefix = "NT$ ",
                            )
                        }
                    }
                }
            }
        }

        item(key = "dividend_bottom_spacer", contentType = "Spacer") {
            Spacer(modifier = Modifier.height(72.dp))
        }
    }

    dividendPendingDelete?.let { target ->
        val stockLabel = "${target.stockSymbol} ${target.stockName}".trim()
        val amountDisplay = if (isPrivacyMode) {
            DEFAULT_PRIVACY_MASK
        } else {
            target.netCash.formatFinancial(prefix = "NT$ ")
        }
        AlertDialog(
            onDismissRequest = { dividendPendingDelete = null },
            title = { Text(stringResource(R.string.dividend_delete_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.dividend_delete_confirm_msg,
                        stockLabel,
                        target.payDate.format(dateFormatter),
                        amountDisplay,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteDividend(target.id)
                        dividendPendingDelete = null
                    },
                ) {
                    Text(stringResource(R.string.common_confirm_delete), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { dividendPendingDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DividendEditorBottomSheet(
    accountId: Long,
    initialDividend: Dividend?,
    onDismissRequest: () -> Unit,
    onCalculatePreview: (
        heldShares: BigDecimal,
        cashPerShare: BigDecimal,
        stockPerShare: BigDecimal,
        remittanceFee: BigDecimal,
        overrideNhiFee: BigDecimal?,
    ) -> DividendCalculationResult,
    onSave: (Dividend) -> Unit,
    initialSymbol: String = "",
    initialName: String = "",
    initialHeldShares: BigDecimal? = null,
    holdings: List<InventoryHoldingUiModel> = emptyList(),
    initialDraft: LedgerDraft.DividendDraft? = null,
) {
    val resolvedSymbol = initialDividend?.stockSymbol ?: initialDraft?.stockSymbol ?: initialSymbol
    val matchedHoldingForDraft = remember(initialDividend, initialDraft, resolvedSymbol, holdings) {
        if (initialDividend == null && initialDraft != null && initialDraft.heldShares == null && resolvedSymbol.isNotBlank()) {
            holdings.firstOrNull { it.stockSymbol.equals(resolvedSymbol, ignoreCase = true) }
        } else {
            null
        }
    }
    val resolvedName = initialDividend?.stockName
        ?: initialDraft?.stockName
        ?: matchedHoldingForDraft?.stockName
        ?: initialName
    val resolvedExDate = initialDividend?.exDate ?: initialDraft?.exDate ?: LocalDate.now()
    val resolvedPayDate = initialDividend?.payDate ?: initialDraft?.payDate ?: resolvedExDate.plusWeeks(3)
    val resolvedHeldShares = initialDividend?.heldShares
        ?: initialDraft?.heldShares
        ?: matchedHoldingForDraft?.shares
        ?: initialHeldShares
    val resolvedCashPerShare = initialDividend?.cashPerShare ?: initialDraft?.cashPerShare
    val resolvedStockPerShare = initialDividend?.stockPerShare ?: initialDraft?.stockPerShare
    val resolvedRemittance = initialDividend?.remittanceFee ?: initialDraft?.remittanceFee
    val resolvedNhiOverride = initialDividend?.nhiFee ?: initialDraft?.nhiFee

    var symbolInput by remember { mutableStateOf(resolvedSymbol) }
    var nameInput by remember { mutableStateOf(resolvedName) }
    var exDate by remember { mutableStateOf(resolvedExDate) }
    var payDate by remember { mutableStateOf(resolvedPayDate) }
    var heldSharesInput by remember {
        mutableStateOf(resolvedHeldShares?.stripTrailingZeros()?.toPlainString() ?: "1000")
    }
    var cashPerShareInput by remember {
        mutableStateOf(resolvedCashPerShare?.stripTrailingZeros()?.toPlainString() ?: "0")
    }
    var stockPerShareInput by remember {
        mutableStateOf(resolvedStockPerShare?.stripTrailingZeros()?.toPlainString() ?: "0")
    }
    var remittanceInput by remember {
        mutableStateOf(resolvedRemittance?.stripTrailingZeros()?.toPlainString() ?: "10")
    }
    var nhiOverrideInput by remember {
        mutableStateOf(resolvedNhiOverride?.stripTrailingZeros()?.toPlainString())
    }
    var hasPrefilledFromChip by remember {
        mutableStateOf(initialHeldShares != null || matchedHoldingForDraft != null)
    }

    var datePickerTarget by remember { mutableStateOf<String?>(null) }

    val heldTrimmed = heldSharesInput.trim()
    val parsedHeldShares = heldSharesInput.toDecimalInputOrNull()
    val invalidNumberMsg = stringResource(R.string.common_invalid_number)
    val nonNegativeErrorMsg = stringResource(R.string.common_non_negative_error)
    val heldSharesError = when {
        heldTrimmed.isEmpty() || parsedHeldShares == null -> stringResource(R.string.dividend_error_valid_shares)
        parsedHeldShares <= BigDecimal.ZERO -> stringResource(R.string.dividend_error_shares_positive)
        else -> null
    }
    val heldShares = parsedHeldShares?.takeIf { it > BigDecimal.ZERO } ?: BigDecimal.ZERO

    val cashTrimmed = cashPerShareInput.trim()
    val parsedCash = if (cashTrimmed.isEmpty()) BigDecimal.ZERO else cashPerShareInput.toDecimalInputOrNull()
    val cashError = when {
        cashTrimmed.isNotEmpty() && parsedCash == null -> invalidNumberMsg
        parsedCash != null && parsedCash < BigDecimal.ZERO -> nonNegativeErrorMsg
        else -> null
    }
    val cashPerShare = parsedCash?.takeIf { it >= BigDecimal.ZERO } ?: BigDecimal.ZERO

    val stockTrimmed = stockPerShareInput.trim()
    val parsedStock = if (stockTrimmed.isEmpty()) BigDecimal.ZERO else stockPerShareInput.toDecimalInputOrNull()
    val stockError = when {
        stockTrimmed.isNotEmpty() && parsedStock == null -> invalidNumberMsg
        parsedStock != null && parsedStock < BigDecimal.ZERO -> nonNegativeErrorMsg
        else -> null
    }
    val stockPerShare = parsedStock?.takeIf { it >= BigDecimal.ZERO } ?: BigDecimal.ZERO

    val remTrimmed = remittanceInput.trim()
    val parsedRemittance = if (remTrimmed.isEmpty()) BigDecimal.ZERO else remittanceInput.toDecimalInputOrNull()
    val remittanceError = when {
        remTrimmed.isNotEmpty() && parsedRemittance == null -> invalidNumberMsg
        parsedRemittance != null && parsedRemittance < BigDecimal.ZERO -> nonNegativeErrorMsg
        else -> null
    }
    val remittance = parsedRemittance?.takeIf { it >= BigDecimal.ZERO } ?: BigDecimal.ZERO

    val nhiTrimmed = nhiOverrideInput?.trim()
    val manualNhi = nhiTrimmed?.takeIf { it.isNotEmpty() }?.toDecimalInputOrNull()
    val nhiError = when {
        nhiTrimmed != null && nhiTrimmed.isNotEmpty() && manualNhi == null -> invalidNumberMsg
        manualNhi != null && manualNhi < BigDecimal.ZERO -> nonNegativeErrorMsg
        else -> null
    }
    val bothDividendsZero = cashError == null &&
        stockError == null &&
        cashPerShare.signum() == 0 &&
        stockPerShare.signum() == 0

    val calc = onCalculatePreview(heldShares, cashPerShare, stockPerShare, remittance, manualNhi)
    val displayedNhi = nhiOverrideInput ?: calc.suggestedNhiFee.toPlainString()

    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(
            if (initialDividend == null) R.string.dividend_sheet_add_title else R.string.dividend_sheet_edit_title,
        ),
        subtitle = stringResource(R.string.dividend_sheet_subtitle),
    ) {
        if (initialDividend == null && holdings.isNotEmpty()) {
            Text(
                text = stringResource(R.string.dividend_prefill_holdings_label),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(
                    items = holdings,
                    key = { index, h -> "div_holding_${h.stockSymbol}_$index" },
                ) { _, h ->
                    FilterChip(
                        selected = symbolInput.equals(h.stockSymbol, ignoreCase = true),
                        onClick = {
                            symbolInput = h.stockSymbol
                            nameInput = h.stockName
                            heldSharesInput = h.shares.stripTrailingZeros().toPlainString()
                            nhiOverrideInput = null
                            hasPrefilledFromChip = true
                        },
                        label = { Text("${h.stockSymbol} ${h.stockName}".trim()) },
                    )
                }
            }
            if (hasPrefilledFromChip) {
                Text(
                    text = stringResource(R.string.dividend_prefill_shares_hint),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.warning,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = symbolInput,
                onValueChange = { symbolInput = it },
                label = { Text(stringResource(R.string.common_stock_symbol_required_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                label = { Text(stringResource(R.string.common_stock_name_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { datePickerTarget = "EX" },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                Text(stringResource(R.string.dividend_ex_date_chip_format, exDate.format(dateFormatter)))
            }
            OutlinedButton(
                onClick = { datePickerTarget = "PAY" },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                Text(stringResource(R.string.dividend_pay_date_chip_format, payDate.format(dateFormatter)))
            }
        }

        OutlinedTextField(
            value = heldSharesInput,
            onValueChange = {
                heldSharesInput = it
                nhiOverrideInput = null
            },
            label = { Text(stringResource(R.string.dividend_held_shares_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Next,
            ),
            isError = heldSharesError != null,
            supportingText = heldSharesError?.let { err -> { Text(err) } },
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = cashPerShareInput,
                onValueChange = {
                    cashPerShareInput = it
                    nhiOverrideInput = null
                },
                label = { Text(stringResource(R.string.dividend_cash_per_share_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = cashError != null,
                supportingText = cashError?.let { err -> { Text(err) } },
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = stockPerShareInput,
                onValueChange = {
                    stockPerShareInput = it
                    nhiOverrideInput = null
                },
                label = { Text(stringResource(R.string.dividend_stock_per_share_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = stockError != null,
                supportingText = stockError?.let { err -> { Text(err) } },
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = displayedNhi,
                onValueChange = { nhiOverrideInput = it },
                label = { Text(stringResource(R.string.dividend_nhi_fee_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = nhiError != null,
                supportingText = nhiError?.let { err -> { Text(err) } },
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = remittanceInput,
                onValueChange = { remittanceInput = it },
                label = { Text(stringResource(R.string.dividend_remittance_fee_label)) },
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
                isError = remittanceError != null,
                supportingText = remittanceError?.let { err -> { Text(err) } },
                modifier = Modifier.weight(1f),
            )
        }

        MetricCard(
            title = stringResource(R.string.dividend_preview_card_title),
            headerTrailing = {
                if (calc.isNhiTriggered) {
                    ProfitLossBadge(
                        text = stringResource(R.string.dividend_nhi_triggered_badge),
                        tone = BadgeTone.WARNING,
                    )
                }
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.dividend_preview_net_cash_label),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = calc.netCash,
                        style = InvestLifeTheme.financialTypography.cardMetric,
                        color = colors.brandAccent,
                        prefix = "NT$ ",
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(R.string.dividend_preview_stock_shares_label),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = calc.stockSharesReceived,
                        style = InvestLifeTheme.financialTypography.cardMetric,
                        scale = 2,
                        suffix = stringResource(R.string.common_shares_suffix),
                    )
                }
            }
        }

        Button(
            onClick = {
                onSave(
                    Dividend(
                        id = initialDividend?.id ?: 0L,
                        accountId = accountId,
                        stockSymbol = symbolInput.trim().uppercase(),
                        stockName = nameInput.trim(),
                        exDate = exDate,
                        payDate = payDate,
                        cashPerShare = cashPerShare,
                        stockPerShare = stockPerShare,
                        heldShares = heldShares,
                        nhiFee = manualNhi ?: calc.suggestedNhiFee,
                        remittanceFee = remittance,
                        netCash = calc.netCash,
                    ),
                )
                onDismissRequest()
            },
            enabled = symbolInput.isNotBlank() &&
                heldSharesError == null &&
                cashError == null &&
                stockError == null &&
                remittanceError == null &&
                nhiError == null &&
                !bothDividendsZero,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(stringResource(R.string.dividend_save_button))
        }
    }

    datePickerTarget?.let { target ->
        val initialDate = if (target == "EX") exDate else payDate
        LocalDatePickerDialog(
            initialDate = initialDate,
            onDismiss = { datePickerTarget = null },
            onConfirm = { picked ->
                if (target == "EX") exDate = picked else payDate = picked
                datePickerTarget = null
            },
        )
    }
}
