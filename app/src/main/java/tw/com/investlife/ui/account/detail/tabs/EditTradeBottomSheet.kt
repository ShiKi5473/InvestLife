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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.usecase.EditTradeRequest
import tw.com.investlife.domain.usecase.TradeCostBreakdown
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.DateFieldButton
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.home.toDisplayLabel
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val EDITABLE_TRADE_TYPES = listOf(
    TradeType.BUY_CASH,
    TradeType.SELL_CASH,
    TradeType.BUY_MARGIN,
    TradeType.SELL_MARGIN,
    TradeType.SELL_SHORT,
    TradeType.BUY_SHORT,
    TradeType.DAY_TRADE_BUY_FIRST,
    TradeType.DAY_TRADE_SELL_FIRST,
)

/** 修改既有交易紀錄的表單；儲存時若會影響後續損益，會再跳出差異確認框。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditTradeBottomSheet(
    transaction: Transaction,
    isPrivacyMode: Boolean,
    onDismissRequest: () -> Unit,
    onPreviewCost: (String, TradeType, BigDecimal, BigDecimal, LocalDate) -> TradeCostBreakdown?,
    onSubmitEdit: (EditTradeRequest, onSuccess: () -> Unit, onComplete: () -> Unit) -> Unit,
) {
    val today = remember { LocalDate.now(WorkScheduler.TAIPEI_ZONE) }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val colors = InvestLifeTheme.colors

    var selectedType by remember(transaction.id) { mutableStateOf(transaction.tradeType) }
    var date by remember(transaction.id) { mutableStateOf(transaction.date) }
    var sharesInput by remember(transaction.id) {
        mutableStateOf(transaction.shares.stripTrailingZeros().toPlainString())
    }
    var priceInput by remember(transaction.id) {
        mutableStateOf(transaction.price.stripTrailingZeros().toPlainString())
    }
    var feeInput by remember(transaction.id) { mutableStateOf("") }
    var taxInput by remember(transaction.id) { mutableStateOf("") }
    var noteInput by remember(transaction.id) { mutableStateOf(transaction.note) }
    var showDatePicker by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }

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
    val priceValid = parsedPrice != null && parsedPrice > BigDecimal.ZERO
    val priceError = if (priceInput.isNotBlank() && !priceValid) {
        stringResource(R.string.inventory_price_positive_error)
    } else {
        null
    }

    val parsedFee = feeInput.takeIf { it.isNotBlank() }?.toDecimalInputOrNull()
    val feeValid = feeInput.isBlank() || (parsedFee != null && parsedFee >= BigDecimal.ZERO)
    val feeError = if (!feeValid) stringResource(R.string.common_invalid_number) else null

    val parsedTax = taxInput.takeIf { it.isNotBlank() }?.toDecimalInputOrNull()
    val taxValid = taxInput.isBlank() || (parsedTax != null && parsedTax >= BigDecimal.ZERO)
    val taxError = if (!taxValid) stringResource(R.string.common_invalid_number) else null

    val isNoteOnly = selectedType == transaction.tradeType &&
        date == transaction.date &&
        parsedShares != null && parsedShares.compareTo(transaction.shares) == 0 &&
        parsedPrice != null && parsedPrice.compareTo(transaction.price) == 0 &&
        (parsedFee == null || parsedFee.compareTo(transaction.fee) == 0) &&
        (parsedTax == null || parsedTax.compareTo(transaction.tax) == 0)

    val preview = if (!isNoteOnly && sharesValid && priceValid) {
        onPreviewCost(transaction.stockSymbol, selectedType, parsedShares!!, parsedPrice!!, date)
    } else {
        null
    }

    val effectiveFee = parsedFee ?: if (isNoteOnly) transaction.fee else preview?.fee ?: transaction.fee
    val effectiveTax = parsedTax ?: if (isNoteOnly) transaction.tax else preview?.tax ?: transaction.tax
    val canSubmit = !isSubmitting && sharesValid && priceValid && feeValid && taxValid

    val editableTypes = remember(transaction.tradeType) {
        if (transaction.tradeType in EDITABLE_TRADE_TYPES) {
            EDITABLE_TRADE_TYPES
        } else {
            listOf(transaction.tradeType) + EDITABLE_TRADE_TYPES
        }
    }

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.trade_edit_sheet_title),
        subtitle = "${transaction.stockSymbol} ${transaction.stockName}".trim() +
            "\n" + stringResource(R.string.trade_edit_sheet_subtitle),
    ) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(editableTypes) { type ->
                FilterChip(
                    selected = selectedType == type,
                    onClick = { selectedType = type },
                    label = { Text(type.toDisplayLabel()) },
                )
            }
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
                onValueChange = { priceInput = it },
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
        ) {
            OutlinedTextField(
                value = feeInput,
                onValueChange = { feeInput = it },
                label = { Text(stringResource(R.string.trade_edit_fee_label)) },
                placeholder = { Text(if (isPrivacyMode) SHORT_PRIVACY_MASK else effectiveFee.formatFinancial()) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = feeError != null,
                supportingText = feeError?.let { err -> { Text(err) } },
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = taxInput,
                onValueChange = { taxInput = it },
                label = { Text(stringResource(R.string.trade_edit_tax_label)) },
                placeholder = { Text(if (isPrivacyMode) SHORT_PRIVACY_MASK else effectiveTax.formatFinancial()) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = taxError != null,
                supportingText = taxError?.let { err -> { Text(err) } },
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DateFieldButton(
                text = " ${date.format(dateFormatter)}",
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

        MetricCard(title = stringResource(R.string.inventory_settlement_card_title)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.inventory_fee_tax_label),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    text = "NT$ ${effectiveFee.formatFinancial()} / ${effectiveTax.formatFinancial()}",
                    isMasked = isPrivacyMode,
                    style = InvestLifeTheme.financialTypography.listValue,
                )
            }
            if (!isNoteOnly) {
                Text(
                    text = stringResource(R.string.trade_edit_replay_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        Button(
            onClick = {
                if (!canSubmit) return@Button
                isSubmitting = true
                onSubmitEdit(
                    EditTradeRequest(
                        transactionId = transaction.id,
                        tradeType = selectedType,
                        shares = parsedShares!!,
                        price = parsedPrice!!,
                        date = date,
                        note = noteInput.trim(),
                        overrideFee = parsedFee,
                        overrideTax = parsedTax,
                    ),
                    { onDismissRequest() },
                    { isSubmitting = false },
                )
            },
            enabled = canSubmit,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(stringResource(R.string.trade_edit_save_button))
        }
    }

    if (showDatePicker) {
        LocalDatePickerDialog(
            initialDate = date,
            maxDate = today,
            onDismiss = { showDatePicker = false },
            onConfirm = { picked ->
                date = picked
                showDatePicker = false
            },
        )
    }
}
