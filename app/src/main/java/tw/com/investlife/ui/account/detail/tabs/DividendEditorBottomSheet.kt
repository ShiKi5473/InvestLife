package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import tw.com.investlife.ui.account.detail.InventoryHoldingUiModel
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.DateFieldButton
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private const val ESTIMATED_PAY_DELAY_WEEKS = 3L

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
    onSave: (Dividend, onSuccess: () -> Unit, onComplete: () -> Unit) -> Unit,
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
    // 草稿沒有除息日時留空讓使用者選，不直接用今天
    var exDate by remember {
        mutableStateOf(
            when {
                initialDividend != null -> initialDividend.exDate
                initialDraft != null -> initialDraft.exDate
                else -> LocalDate.now(WorkScheduler.TAIPEI_ZONE)
            },
        )
    }
    var pickedPayDate by remember { mutableStateOf(initialDividend?.payDate ?: initialDraft?.payDate) }
    // 還沒選發放日時，先以除息日後三週估計，並標明是預估
    val payDate = pickedPayDate ?: exDate?.plusWeeks(ESTIMATED_PAY_DELAY_WEEKS)
    var heldSharesInput by remember {
        mutableStateOf(
            resolvedHeldShares?.stripTrailingZeros()?.toPlainString()
                ?: if (initialDraft != null) "" else "1000",
        )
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
    var isSubmitting by remember { mutableStateOf(false) }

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
            DateFieldButton(
                text = exDate?.let { stringResource(R.string.dividend_ex_date_chip_format, it.format(dateFormatter)) },
                missingText = stringResource(R.string.dividend_ex_date_missing),
                onClick = { datePickerTarget = "EX" },
                modifier = Modifier.weight(1f),
            )
            DateFieldButton(
                text = payDate?.let {
                    stringResource(
                        if (pickedPayDate == null) {
                            R.string.dividend_pay_date_estimated_chip_format
                        } else {
                            R.string.dividend_pay_date_chip_format
                        },
                        it.format(dateFormatter),
                    )
                },
                missingText = stringResource(R.string.dividend_pay_date_missing),
                onClick = { datePickerTarget = "PAY" },
                modifier = Modifier.weight(1f),
            )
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
                if (isSubmitting) return@Button
                val savedExDate = exDate ?: return@Button
                val savedPayDate = payDate ?: return@Button
                isSubmitting = true
                onSave(
                    Dividend(
                        id = initialDividend?.id ?: 0L,
                        accountId = accountId,
                        stockSymbol = symbolInput.trim().uppercase(),
                        stockName = nameInput.trim(),
                        exDate = savedExDate,
                        payDate = savedPayDate,
                        cashPerShare = cashPerShare,
                        stockPerShare = stockPerShare,
                        heldShares = heldShares,
                        nhiFee = manualNhi ?: calc.suggestedNhiFee,
                        remittanceFee = remittance,
                        netCash = calc.netCash,
                    ),
                    { onDismissRequest() },
                    { isSubmitting = false },
                )
            },
            enabled = !isSubmitting &&
                symbolInput.isNotBlank() &&
                exDate != null &&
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
            initialDate = initialDate ?: LocalDate.now(WorkScheduler.TAIPEI_ZONE),
            onDismiss = { datePickerTarget = null },
            onConfirm = { picked ->
                if (target == "EX") exDate = picked else pickedPayDate = picked
                datePickerTarget = null
            },
        )
    }
}
