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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanAmortization
import tw.com.investlife.domain.model.CreditLoanPrepaymentMode
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.CreditLoanStatus
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.SettingSwitchRow
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import tw.com.investlife.worker.WorkScheduler
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private data class RateTierInput(
    val fromPeriodText: String,
    val ratePercentText: String,
)

/** 旋轉螢幕或切到背景時保留填寫中的分段利率。 */
private val RateTierInputsSaver = listSaver<List<RateTierInput>, String>(
    save = { tiers -> tiers.flatMap { listOf(it.fromPeriodText, it.ratePercentText) } },
    restore = { saved -> saved.chunked(2) { (fromPeriod, rate) -> RateTierInput(fromPeriod, rate) } },
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CreditLoanEditorSheet(
    initialLoan: CreditLoan?,
    initialTiers: List<CreditLoanRateTier>,
    accounts: List<Account>,
    onDismiss: () -> Unit,
    onSave: (CreditLoan, List<CreditLoanRateTier>) -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    var name by rememberSaveable(initialLoan) { mutableStateOf(initialLoan?.name.orEmpty()) }
    var bank by rememberSaveable(initialLoan) { mutableStateOf(initialLoan?.bank.orEmpty()) }
    var principalText by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.principal?.toPlainString().orEmpty())
    }
    var originationFeeText by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.originationFee?.toPlainString() ?: "0")
    }
    var feeDeducted by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.feeDeductedFromProceeds ?: true)
    }
    var startDate by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.startDate ?: LocalDate.now(WorkScheduler.TAIPEI_ZONE))
    }
    var lockInEndDate by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.lockInEndDate)
    }
    var termMonthsText by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.termMonths?.toString() ?: "84")
    }
    var paymentDayText by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.paymentDay?.toString() ?: startDate.dayOfMonth.toString())
    }
    var graceMonthsText by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.gracePeriodMonths?.toString() ?: "0")
    }
    var amortization by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.amortization ?: CreditLoanAmortization.EQUAL_PAYMENT)
    }
    var prepaymentMode by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.prepaymentMode ?: CreditLoanPrepaymentMode.SHORTEN_TERM)
    }
    var status by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.status ?: CreditLoanStatus.ACTIVE)
    }
    var depositAccountId by rememberSaveable(initialLoan) {
        mutableStateOf(initialLoan?.depositAccountId)
    }
    var note by rememberSaveable(initialLoan) { mutableStateOf(initialLoan?.note.orEmpty()) }
    var tierInputs by rememberSaveable(initialLoan, initialTiers, stateSaver = RateTierInputsSaver) {
        mutableStateOf(
            if (initialTiers.isEmpty()) {
                listOf(RateTierInput(fromPeriodText = "1", ratePercentText = "2.5"))
            } else {
                initialTiers.sortedBy { it.fromPeriod }.map { tier ->
                    RateTierInput(
                        fromPeriodText = tier.fromPeriod.toString(),
                        ratePercentText = tier.annualRate.multiply(FinancialConstants.HUNDRED)
                            .stripTrailingZeros().toPlainString(),
                    )
                }
            },
        )
    }

    var accountMenuOpen by remember { mutableStateOf(false) }
    var showStartPicker by remember { mutableStateOf(false) }
    var showLockInPicker by remember { mutableStateOf(false) }

    if (showStartPicker) {
        LocalDatePickerDialog(
            initialDate = startDate,
            onDismiss = { showStartPicker = false },
            onConfirm = { picked ->
                startDate = picked
                showStartPicker = false
            },
        )
    }
    if (showLockInPicker) {
        LocalDatePickerDialog(
            initialDate = lockInEndDate ?: startDate.plusYears(1),
            onDismiss = { showLockInPicker = false },
            onConfirm = { picked ->
                lockInEndDate = picked
                showLockInPicker = false
            },
        )
    }

    val principal = principalText.toDecimalInputOrNull()
    val originationFee = originationFeeText.toDecimalInputOrNull()
    val termMonths = termMonthsText.toIntOrNull()
    val paymentDay = paymentDayText.toIntOrNull()
    val graceMonths = graceMonthsText.toIntOrNull()
    val parsedTiers = tierInputs.mapIndexedNotNull { idx, input ->
        val fromPeriod = if (idx == 0) 1 else input.fromPeriodText.toIntOrNull() ?: return@mapIndexedNotNull null
        val pct = input.ratePercentText.toDecimalInputOrNull() ?: return@mapIndexedNotNull null
        if (fromPeriod < 1 || pct.signum() < 0) return@mapIndexedNotNull null
        CreditLoanRateTier(
            loanId = initialLoan?.id ?: 0L,
            fromPeriod = fromPeriod,
            annualRate = pct.divide(FinancialConstants.HUNDRED, FinancialConstants.DIVISION_CONTEXT),
        )
    }
    val canSave = name.isNotBlank() &&
        bank.isNotBlank() &&
        principal != null && principal.signum() > 0 &&
        originationFee != null && originationFee.signum() >= 0 &&
        termMonths != null && termMonths >= 1 &&
        paymentDay != null && paymentDay in 1..31 &&
        graceMonths != null && graceMonths >= 0 && graceMonths < termMonths &&
        parsedTiers.size == tierInputs.size &&
        parsedTiers.isNotEmpty() &&
        parsedTiers.first().fromPeriod == 1 &&
        parsedTiers.map { it.fromPeriod }.distinct().size == parsedTiers.size &&
        parsedTiers.all { it.fromPeriod in 1..termMonths }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (initialLoan == null) R.string.credit_loan_form_add_title else R.string.credit_loan_form_edit_title,
        ),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(stringResource(R.string.credit_loan_name_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = bank,
            onValueChange = { bank = it },
            label = { Text(stringResource(R.string.credit_loan_bank_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = principalText,
                onValueChange = { principalText = it },
                label = { Text(stringResource(R.string.credit_loan_principal_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = originationFeeText,
                onValueChange = { originationFeeText = it },
                label = { Text(stringResource(R.string.credit_loan_origination_fee_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
        }
        SettingSwitchRow(
            title = stringResource(R.string.credit_loan_fee_deducted_title),
            subtitle = stringResource(R.string.credit_loan_fee_deducted_subtitle),
            checked = feeDeducted,
            onCheckedChange = { feeDeducted = it },
        )

        val selectedAccountName = depositAccountId?.let { id ->
            accounts.firstOrNull { it.id == id }?.name
        } ?: stringResource(R.string.credit_loan_deposit_account_none)

        ExposedDropdownMenuBox(
            expanded = accountMenuOpen,
            onExpandedChange = { accountMenuOpen = !accountMenuOpen },
        ) {
            OutlinedTextField(
                value = selectedAccountName,
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(R.string.credit_loan_deposit_account_label)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = accountMenuOpen) },
                modifier = Modifier
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth(),
            )
            ExposedDropdownMenu(
                expanded = accountMenuOpen,
                onDismissRequest = { accountMenuOpen = false },
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.credit_loan_deposit_account_none)) },
                    onClick = {
                        depositAccountId = null
                        accountMenuOpen = false
                    },
                )
                accounts.forEach { account ->
                    DropdownMenuItem(
                        text = { Text(account.name) },
                        onClick = {
                            depositAccountId = account.id
                            accountMenuOpen = false
                        },
                    )
                }
            }
        }

        OutlinedButton(
            onClick = { showStartPicker = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Rounded.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                text = " " + stringResource(
                    R.string.credit_loan_start_date_format,
                    startDate.format(dateFormatter),
                ),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { showLockInPicker = true },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    stringResource(
                        R.string.credit_loan_lockin_button_format,
                        lockInEndDate?.format(dateFormatter) ?: stringResource(R.string.credit_loan_lockin_unset),
                    ),
                )
            }
            if (lockInEndDate != null) {
                TextButton(onClick = { lockInEndDate = null }) {
                    Text(stringResource(R.string.credit_loan_clear_lockin))
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = termMonthsText,
                onValueChange = { termMonthsText = it },
                label = { Text(stringResource(R.string.credit_loan_term_months_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = paymentDayText,
                onValueChange = { paymentDayText = it },
                label = { Text(stringResource(R.string.credit_loan_payment_day_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = graceMonthsText,
                onValueChange = { graceMonthsText = it },
                label = { Text(stringResource(R.string.credit_loan_grace_months_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }

        Text(
            text = stringResource(R.string.credit_loan_amortization_label),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = amortization == CreditLoanAmortization.EQUAL_PAYMENT,
                onClick = { amortization = CreditLoanAmortization.EQUAL_PAYMENT },
                label = { Text(stringResource(R.string.credit_loan_amort_equal_payment)) },
            )
            FilterChip(
                selected = amortization == CreditLoanAmortization.EQUAL_PRINCIPAL,
                onClick = { amortization = CreditLoanAmortization.EQUAL_PRINCIPAL },
                label = { Text(stringResource(R.string.credit_loan_amort_equal_principal)) },
            )
        }

        Text(
            text = stringResource(R.string.credit_loan_prepayment_mode_label),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = prepaymentMode == CreditLoanPrepaymentMode.SHORTEN_TERM,
                onClick = { prepaymentMode = CreditLoanPrepaymentMode.SHORTEN_TERM },
                label = { Text(stringResource(R.string.credit_loan_prepayment_mode_shorten)) },
            )
            FilterChip(
                selected = prepaymentMode == CreditLoanPrepaymentMode.REDUCE_PAYMENT,
                onClick = { prepaymentMode = CreditLoanPrepaymentMode.REDUCE_PAYMENT },
                label = { Text(stringResource(R.string.credit_loan_prepayment_mode_reduce)) },
            )
        }

        Text(
            text = stringResource(R.string.credit_loan_status_label),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = status == CreditLoanStatus.ACTIVE,
                onClick = { status = CreditLoanStatus.ACTIVE },
                label = { Text(stringResource(R.string.credit_loan_status_active)) },
            )
            FilterChip(
                selected = status == CreditLoanStatus.CLOSED,
                onClick = { status = CreditLoanStatus.CLOSED },
                label = { Text(stringResource(R.string.credit_loan_status_closed)) },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.credit_loan_rate_tiers_header),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
            TextButton(
                onClick = {
                    val nextPeriod = (tierInputs.lastOrNull()?.fromPeriodText?.toIntOrNull() ?: 1) + 12
                    val lastRate = tierInputs.lastOrNull()?.ratePercentText ?: "2.5"
                    tierInputs = tierInputs + RateTierInput(
                        fromPeriodText = nextPeriod.toString(),
                        ratePercentText = lastRate,
                    )
                },
            ) {
                Text(stringResource(R.string.credit_loan_add_tier_button))
            }
        }

        tierInputs.forEachIndexed { idx, tier ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = if (idx == 0) "1" else tier.fromPeriodText,
                    onValueChange = { raw ->
                        tierInputs = tierInputs.toMutableList().also {
                            it[idx] = tier.copy(fromPeriodText = raw)
                        }
                    },
                    enabled = idx > 0,
                    label = { Text(stringResource(R.string.credit_loan_tier_from_period_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = tier.ratePercentText,
                    onValueChange = { raw ->
                        tierInputs = tierInputs.toMutableList().also {
                            it[idx] = tier.copy(ratePercentText = raw)
                        }
                    },
                    label = { Text(stringResource(R.string.credit_loan_tier_rate_percent_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                if (idx > 0) {
                    IconButton(
                        onClick = {
                            tierInputs = tierInputs.toMutableList().also { it.removeAt(idx) }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = stringResource(R.string.credit_loan_remove_tier_desc),
                            tint = colors.danger,
                        )
                    }
                }
            }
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
                val validFee = originationFee ?: return@Button
                val validTerm = termMonths ?: return@Button
                val validDay = paymentDay ?: return@Button
                val validGrace = graceMonths ?: return@Button
                val loan = CreditLoan(
                    id = initialLoan?.id ?: 0L,
                    name = name.trim(),
                    bank = bank.trim(),
                    principal = validPrincipal,
                    originationFee = validFee,
                    feeDeductedFromProceeds = feeDeducted,
                    startDate = startDate,
                    termMonths = validTerm,
                    paymentDay = validDay,
                    amortization = amortization,
                    prepaymentMode = prepaymentMode,
                    gracePeriodMonths = validGrace,
                    lockInEndDate = lockInEndDate,
                    depositAccountId = depositAccountId,
                    status = status,
                    note = note.trim(),
                )
                onSave(loan, parsedTiers)
            },
            enabled = canSave,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.credit_loan_save_button))
        }
    }
}
