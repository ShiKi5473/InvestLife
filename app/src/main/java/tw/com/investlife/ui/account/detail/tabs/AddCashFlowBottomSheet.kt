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
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.usecase.CashFlowInputMode
import tw.com.investlife.domain.usecase.CashFlowPreview
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.DateFieldButton
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.ThousandsSeparatorVisualTransformation
import tw.com.investlife.util.toDecimalInputOrNull
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddCashFlowBottomSheet(
    onDismissRequest: () -> Unit,
    onPreview: (CashFlowInputMode, BigDecimal) -> CashFlowPreview,
    onSubmit: (
        CashFlowInputMode,
        BigDecimal,
        LocalDate,
        String,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit,
    initialDraft: LedgerDraft.CashFlowDraft? = null,
) {
    val (resolvedDeposit, resolvedMode) = remember(initialDraft) {
        when (initialDraft?.type) {
            CashFlowType.ADD_CAPITAL -> true to CashFlowInputMode.ADD_CAPITAL
            null -> if (initialDraft?.isWithdrawal == true) {
                false to CashFlowInputMode.WITHDRAW_PROFIT_FIRST
            } else {
                true to CashFlowInputMode.ADD_CAPITAL
            }
            CashFlowType.REPLENISH -> true to CashFlowInputMode.REPLENISH
            CashFlowType.WITHDRAW_PROFIT -> false to CashFlowInputMode.WITHDRAW_PROFIT_FIRST
            CashFlowType.WITHDRAW_CAPITAL -> false to CashFlowInputMode.WITHDRAW_CAPITAL
        }
    }
    var isDepositCategory by remember { mutableStateOf(resolvedDeposit) }
    var selectedMode by remember { mutableStateOf(resolvedMode) }
    // 語句只說提領、沒說本金或盈餘時，由使用者選，不先選好
    var isModeChosen by remember { mutableStateOf(initialDraft == null || initialDraft.type != null) }
    var amountInput by remember {
        mutableStateOf(initialDraft?.amount?.stripTrailingZeros()?.toPlainString().orEmpty())
    }
    var noteInput by remember {
        val rawNote = initialDraft?.note.orEmpty()
        val clipped = if (rawNote.codePointCount(0, rawNote.length) <= CashFlow.MAX_NOTE_LENGTH) {
            rawNote
        } else {
            val endIdx = rawNote.offsetByCodePoints(0, CashFlow.MAX_NOTE_LENGTH)
            rawNote.substring(0, endIdx)
        }
        mutableStateOf(clipped)
    }
    var pickedDate by remember {
        mutableStateOf(if (initialDraft != null) initialDraft.date else LocalDate.now(WorkScheduler.TAIPEI_ZONE))
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }

    val parsedAmount = amountInput.toDecimalInputOrNull()
    val noteCodePoints = noteInput.codePointCount(0, noteInput.length)
    val noteError = if (noteCodePoints > CashFlow.MAX_NOTE_LENGTH) {
        stringResource(
            R.string.funds_error_note_length,
            CashFlow.MAX_NOTE_LENGTH,
            noteCodePoints,
            CashFlow.MAX_NOTE_LENGTH,
        )
    } else {
        null
    }
    val amountError = if (amountInput.isNotBlank() && (parsedAmount == null || parsedAmount <= BigDecimal.ZERO)) {
        stringResource(R.string.funds_error_amount_positive)
    } else {
        null
    }

    val preview = onPreview(selectedMode, parsedAmount ?: BigDecimal.ZERO)
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val amountTransformation = remember { ThousandsSeparatorVisualTransformation() }

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.funds_sheet_title),
        subtitle = stringResource(R.string.funds_sheet_subtitle),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = isDepositCategory,
                onClick = {
                    isDepositCategory = true
                    selectedMode = CashFlowInputMode.ADD_CAPITAL
                    isModeChosen = true
                },
                label = { Text(stringResource(R.string.funds_category_deposit)) },
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                selected = !isDepositCategory,
                onClick = {
                    isDepositCategory = false
                    selectedMode = CashFlowInputMode.WITHDRAW_PROFIT_FIRST
                    isModeChosen = true
                },
                label = { Text(stringResource(R.string.funds_category_withdraw)) },
                modifier = Modifier.weight(1f),
            )
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val subModes = if (isDepositCategory) {
                listOf(
                    CashFlowInputMode.ADD_CAPITAL to R.string.funds_type_add_capital,
                    CashFlowInputMode.REPLENISH to R.string.funds_type_replenish,
                )
            } else {
                listOf(
                    CashFlowInputMode.WITHDRAW_PROFIT_FIRST to R.string.funds_type_withdraw_profit_first,
                    CashFlowInputMode.WITHDRAW_CAPITAL to R.string.funds_type_withdraw_capital,
                )
            }
            items(subModes) { (mode, labelRes) ->
                FilterChip(
                    selected = isModeChosen && selectedMode == mode,
                    onClick = {
                        selectedMode = mode
                        isModeChosen = true
                    },
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
        if (!isModeChosen) {
            Text(
                text = stringResource(R.string.funds_mode_missing),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.warning,
            )
        }

        OutlinedTextField(
            value = amountInput,
            onValueChange = { amountInput = it },
            label = { Text(stringResource(R.string.funds_amount_label)) },
            singleLine = true,
            visualTransformation = amountTransformation,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Next,
            ),
            isError = amountError != null,
            supportingText = amountError?.let { err -> { Text(err) } },
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = noteInput,
            onValueChange = { if (it.codePointCount(0, it.length) <= CashFlow.MAX_NOTE_LENGTH) noteInput = it },
            label = { Text(stringResource(R.string.funds_note_label_format, noteCodePoints)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                },
            ),
            isError = noteError != null,
            supportingText = noteError?.let { err -> { Text(err) } },
            modifier = Modifier.fillMaxWidth(),
        )

        DateFieldButton(
            text = pickedDate?.let { stringResource(R.string.funds_date_button_format, it.format(dateFormatter)) },
            missingText = stringResource(R.string.common_date_missing),
            onClick = { showDatePicker = true },
            modifier = Modifier.fillMaxWidth(),
        )

        // 即時試算預覽卡片
        MetricCard(title = stringResource(R.string.funds_preview_card_title)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.funds_preview_capital_label),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = preview.newInvestedCapital,
                        style = InvestLifeTheme.financialTypography.cardMetric,
                        prefix = "NT$ ",
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        text = stringResource(R.string.funds_preview_withdrawable_label),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = preview.newWithdrawableProfit,
                        style = InvestLifeTheme.financialTypography.cardMetric,
                        color = colors.brandAccent,
                        prefix = "NT$ ",
                    )
                }
            }
            if (selectedMode == CashFlowInputMode.WITHDRAW_PROFIT_FIRST &&
                preview.capitalDeducted > BigDecimal.ZERO
            ) {
                val deductedDisplay = if (InvestLifeTheme.isPrivacyMode) {
                    SHORT_PRIVACY_MASK
                } else {
                    "NT$ ${preview.capitalDeducted.toPlainString()}"
                }
                Text(
                    text = stringResource(R.string.funds_preview_capital_deducted_format, deductedDisplay),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.warning,
                )
            }
        }

        Button(
            onClick = {
                if (isSubmitting) return@Button
                val valid = parsedAmount ?: return@Button
                val date = pickedDate ?: return@Button
                isSubmitting = true
                onSubmit(
                    selectedMode,
                    valid,
                    date,
                    noteInput,
                    { onDismissRequest() },
                    { isSubmitting = false },
                )
            },
            enabled = !isSubmitting && parsedAmount != null && parsedAmount > BigDecimal.ZERO &&
                noteError == null && isModeChosen && pickedDate != null,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(stringResource(R.string.funds_save_button))
        }
    }

    if (showDatePicker) {
        LocalDatePickerDialog(
            initialDate = pickedDate ?: LocalDate.now(WorkScheduler.TAIPEI_ZONE),
            onDismiss = { showDatePicker = false },
            onConfirm = { picked ->
                pickedDate = picked
                showDatePicker = false
            },
        )
    }
}
