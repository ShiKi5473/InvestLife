package tw.com.investlife.ui.credit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import tw.com.investlife.worker.WorkScheduler
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CreditLoanPaymentSheet(
    card: CreditLoanCardUiModel,
    isPrivacyMode: Boolean,
    editingPayment: CreditLoanPayment?,
    onDismiss: () -> Unit,
    onSave: (CreditLoanPayment) -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val loan = card.loan
    val nextPeriod = card.nextPeriod
    val canUseAccountCash = loan.depositAccountId != null

    var paidDate by rememberSaveable(editingPayment, card.loan.id) {
        mutableStateOf(editingPayment?.paidDate ?: nextPeriod?.dueDate ?: LocalDate.now(WorkScheduler.TAIPEI_ZONE))
    }
    var periodNoText by rememberSaveable(editingPayment, card.loan.id) {
        mutableStateOf((editingPayment?.periodNo ?: nextPeriod?.periodNo)?.toString().orEmpty())
    }
    var principalText by rememberSaveable(editingPayment, card.loan.id) {
        mutableStateOf(
            editingPayment?.principal?.toPlainString()
                ?: nextPeriod?.scheduledPrincipal?.toPlainString()
                ?: "0",
        )
    }
    var interestText by rememberSaveable(editingPayment, card.loan.id) {
        mutableStateOf(
            editingPayment?.interest?.toPlainString()
                ?: nextPeriod?.scheduledInterest?.toPlainString()
                ?: "0",
        )
    }
    var penaltyText by rememberSaveable(editingPayment, card.loan.id) {
        mutableStateOf(editingPayment?.penalty?.toPlainString() ?: "0")
    }
    var feeText by rememberSaveable(editingPayment, card.loan.id) {
        mutableStateOf(editingPayment?.fee?.toPlainString() ?: "0")
    }
    var fundSource by rememberSaveable(editingPayment, card.loan.id) {
        mutableStateOf(
            if (!canUseAccountCash) {
                CreditLoanFundSource.EXTERNAL_FUNDS
            } else {
                editingPayment?.fundSource ?: CreditLoanFundSource.ACCOUNT_CASH
            },
        )
    }
    var note by rememberSaveable(editingPayment, card.loan.id) {
        mutableStateOf(editingPayment?.note.orEmpty())
    }
    var showDatePicker by remember { mutableStateOf(false) }

    if (showDatePicker) {
        LocalDatePickerDialog(
            initialDate = paidDate,
            onDismiss = { showDatePicker = false },
            onConfirm = { picked ->
                paidDate = picked
                showDatePicker = false
            },
        )
    }

    val periodNo = periodNoText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
    val periodValid = periodNoText.isBlank() || (periodNo != null && periodNo in 1..loan.termMonths)
    val principal = principalText.toDecimalInputOrNull()
    val interest = interestText.toDecimalInputOrNull()
    val penalty = penaltyText.toDecimalInputOrNull()
    val fee = feeText.toDecimalInputOrNull()
    val canSave = periodValid &&
        principal != null && principal.signum() >= 0 &&
        interest != null && interest.signum() >= 0 &&
        penalty != null && penalty.signum() >= 0 &&
        fee != null && fee.signum() >= 0 &&
        (fundSource != CreditLoanFundSource.ACCOUNT_CASH || canUseAccountCash)

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (editingPayment == null) R.string.credit_loan_payment_add_title else R.string.credit_loan_payment_edit_title,
        ),
        subtitle = stringResource(
            R.string.credit_loan_payment_subtitle_format,
            loan.name,
            if (isPrivacyMode) SHORT_PRIVACY_MASK else card.outstandingPrincipal.formatFinancial(),
        ),
    ) {
        if (editingPayment == null && nextPeriod != null) {
            OutlinedButton(
                onClick = {
                    periodNoText = nextPeriod.periodNo.toString()
                    paidDate = nextPeriod.dueDate
                    principalText = nextPeriod.scheduledPrincipal.toPlainString()
                    interestText = nextPeriod.scheduledInterest.toPlainString()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.credit_loan_payment_prefill_button, nextPeriod.periodNo))
            }
        }

        OutlinedButton(
            onClick = { showDatePicker = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Rounded.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(" " + stringResource(R.string.credit_loan_payment_date_format, paidDate.format(dateFormatter)))
        }

        OutlinedTextField(
            value = periodNoText,
            onValueChange = { periodNoText = it },
            label = { Text(stringResource(R.string.credit_loan_payment_period_label)) },
            singleLine = true,
            isError = !periodValid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = principalText,
                onValueChange = { principalText = it },
                label = { Text(stringResource(R.string.credit_loan_payment_principal_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = interestText,
                onValueChange = { interestText = it },
                label = { Text(stringResource(R.string.credit_loan_payment_interest_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = penaltyText,
                onValueChange = { penaltyText = it },
                label = { Text(stringResource(R.string.credit_loan_payment_penalty_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = feeText,
                onValueChange = { feeText = it },
                label = { Text(stringResource(R.string.credit_loan_payment_fee_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
        }

        Text(
            text = stringResource(R.string.credit_loan_payment_fund_source_label),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = fundSource == CreditLoanFundSource.EXTERNAL_FUNDS,
                onClick = { fundSource = CreditLoanFundSource.EXTERNAL_FUNDS },
                label = { Text(stringResource(R.string.credit_loan_fund_external)) },
            )
            FilterChip(
                selected = fundSource == CreditLoanFundSource.ACCOUNT_CASH,
                onClick = { if (canUseAccountCash) fundSource = CreditLoanFundSource.ACCOUNT_CASH },
                enabled = canUseAccountCash,
                label = { Text(stringResource(R.string.credit_loan_fund_account_cash)) },
            )
        }
        if (!canUseAccountCash) {
            Text(
                text = stringResource(R.string.credit_loan_fund_account_disabled_hint),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        }

        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text(stringResource(R.string.common_note_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = {
                val validPrincipal = principal ?: return@Button
                val validInterest = interest ?: return@Button
                val validPenalty = penalty ?: return@Button
                val validFee = fee ?: return@Button
                onSave(
                    CreditLoanPayment(
                        id = editingPayment?.id ?: 0L,
                        loanId = loan.id,
                        periodNo = periodNo,
                        paidDate = paidDate,
                        principal = validPrincipal,
                        interest = validInterest,
                        penalty = validPenalty,
                        fee = validFee,
                        fundSource = fundSource,
                        note = note.trim(),
                    ),
                )
            },
            enabled = canSave,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.credit_loan_payment_save_button))
        }
    }
}
