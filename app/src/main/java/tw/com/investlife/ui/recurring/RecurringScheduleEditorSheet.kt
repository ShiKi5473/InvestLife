package tw.com.investlife.ui.recurring

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.RecurringExecutionMode
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringHolidayPolicy
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.domain.usecase.RecurringScheduleCalculator
import tw.com.investlife.domain.usecase.RecurringScheduleProcessor
import tw.com.investlife.ui.account.detail.StockSuggestionUiModel
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.SettingSwitchRow
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val STOCK_SYMBOL_PATTERN = Regex("[0-9]{4,6}[A-Z]?")

/** 輸入內容對應的股票代號；只輸入名稱且清單中沒有時為 null，否則會存成永遠查不到股價的代號 */
private fun resolveStockSymbol(input: String, directory: List<StockSuggestionUiModel>): String? {
    val text = input.trim()
    val match = directory.firstOrNull { it.symbol.equals(text, ignoreCase = true) }
        ?: directory.firstOrNull { it.name == text }
    return match?.symbol ?: text.uppercase().takeIf(STOCK_SYMBOL_PATTERN::matches)
}

private enum class DcaSizingMode {
    BY_AMOUNT,
    BY_SHARES,
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun RecurringScheduleEditorSheet(
    initialSchedule: RecurringSchedule?,
    pendingCount: Int,
    defaultType: RecurringScheduleType,
    defaultTargetId: Long,
    accounts: List<Account>,
    creditLoans: List<CreditLoan>,
    stockDirectory: List<StockSuggestionUiModel>,
    onDismiss: () -> Unit,
    onSave: (RecurringSchedule) -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    var scheduleType by remember {
        mutableStateOf(initialSchedule?.scheduleType ?: defaultType)
    }
    var selectedLoanId by remember {
        mutableStateOf(
            initialSchedule?.takeIf { it.scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT }?.targetId
                ?: defaultTargetId.takeIf { it > 0L && creditLoans.any { l -> l.id == it } }
                ?: creditLoans.firstOrNull()?.id
                ?: 0L,
        )
    }
    var selectedAccountId by remember {
        mutableStateOf(
            initialSchedule?.takeIf { it.scheduleType == RecurringScheduleType.STOCK_DCA }?.targetId
                ?: defaultTargetId.takeIf { it > 0L && accounts.any { a -> a.id == it } }
                ?: accounts.firstOrNull()?.id
                ?: 0L,
        )
    }
    var loanMenuOpen by remember { mutableStateOf(false) }
    var accountMenuOpen by remember { mutableStateOf(false) }

    var fundSource by remember {
        mutableStateOf(initialSchedule?.fundSource ?: CreditLoanFundSource.EXTERNAL_FUNDS)
    }
    var symbolInput by remember { mutableStateOf(initialSchedule?.stockSymbol.orEmpty()) }
    var suggestionsDismissed by remember { mutableStateOf(initialSchedule != null) }

    var dcaSizingMode by remember {
        mutableStateOf(
            if (initialSchedule?.shares != null) DcaSizingMode.BY_SHARES else DcaSizingMode.BY_AMOUNT,
        )
    }
    var amountInput by remember {
        mutableStateOf(initialSchedule?.amount?.stripTrailingZeros()?.toPlainString().orEmpty())
    }
    var sharesInput by remember {
        mutableStateOf(initialSchedule?.shares?.stripTrailingZeros()?.toPlainString().orEmpty())
    }

    var frequencyType by remember {
        mutableStateOf(initialSchedule?.frequencyType ?: RecurringFrequencyType.MONTHLY_DAYS)
    }
    var monthlyDaysInput by remember {
        mutableStateOf(
            if (initialSchedule?.frequencyType == RecurringFrequencyType.MONTHLY_DAYS) {
                initialSchedule.daysSpec
            } else {
                "6,16,26"
            },
        )
    }
    var weeklyTokens by remember {
        mutableStateOf(
            if (initialSchedule?.frequencyType == RecurringFrequencyType.WEEKLY_DAYS) {
                initialSchedule.daysSpec.split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
            } else {
                setOf("MON")
            },
        )
    }
    var holidayPolicy by remember {
        mutableStateOf(initialSchedule?.holidayPolicy ?: RecurringHolidayPolicy.NEXT_TRADING_DAY)
    }
    var executionMode by remember {
        mutableStateOf(initialSchedule?.executionMode ?: RecurringExecutionMode.PENDING_CONFIRMATION)
    }
    var startDate by remember { mutableStateOf(initialSchedule?.startDate ?: LocalDate.now(RecurringScheduleProcessor.TAIPEI_ZONE)) }
    var endDate by remember { mutableStateOf(initialSchedule?.endDate) }
    var showStartDatePicker by remember { mutableStateOf(false) }
    var showEndDatePicker by remember { mutableStateOf(false) }
    var isEnabled by remember { mutableStateOf(initialSchedule?.isEnabled ?: true) }
    var note by remember { mutableStateOf(initialSchedule?.note.orEmpty()) }

    val selectedLoan = creditLoans.firstOrNull { it.id == selectedLoanId }
    LaunchedEffect(selectedLoan?.depositAccountId, scheduleType) {
        if (scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT && selectedLoan?.depositAccountId == null) {
            fundSource = CreditLoanFundSource.EXTERNAL_FUNDS
        }
    }

    val weekdayOptions = remember {
        listOf(
            "MON" to R.string.recurring_weekday_mon,
            "TUE" to R.string.recurring_weekday_tue,
            "WED" to R.string.recurring_weekday_wed,
            "THU" to R.string.recurring_weekday_thu,
            "FRI" to R.string.recurring_weekday_fri,
        )
    }

    val activeQuery = symbolInput.trim()
    val stockSuggestions = remember(stockDirectory, activeQuery) {
        TwStockCatalog.search(
            query = activeQuery,
            items = stockDirectory,
            symbolOf = { it.symbol },
            nameOf = { it.name },
            isHeld = { it.heldShares > BigDecimal.ZERO },
            isRecent = { it.isRecent },
            limit = 5,
        )
    }

    val monthlyDays = RecurringScheduleCalculator.readMonthlyDays(monthlyDaysInput)
    val daysSpec = if (frequencyType == RecurringFrequencyType.MONTHLY_DAYS) {
        monthlyDays.days.joinToString(",")
    } else {
        weekdayOptions.map { it.first }.filter { it in weeklyTokens }.joinToString(",")
    }
    val daysValid = if (frequencyType == RecurringFrequencyType.MONTHLY_DAYS) {
        monthlyDays.isValid
    } else {
        weeklyTokens.isNotEmpty()
    }

    val resolvedSymbol = remember(stockDirectory, symbolInput) { resolveStockSymbol(symbolInput, stockDirectory) }
    val parsedAmount = amountInput.toDecimalInputOrNull()
    val parsedShares = sharesInput.toDecimalInputOrNull()
    val targetValid = when (scheduleType) {
        RecurringScheduleType.CREDIT_LOAN_REPAYMENT -> selectedLoan != null
        RecurringScheduleType.STOCK_DCA -> selectedAccountId > 0L &&
            resolvedSymbol != null &&
            when (dcaSizingMode) {
                DcaSizingMode.BY_AMOUNT -> parsedAmount != null && parsedAmount > BigDecimal.ZERO
                DcaSizingMode.BY_SHARES -> parsedShares != null &&
                    parsedShares > BigDecimal.ZERO &&
                    parsedShares.stripTrailingZeros().scale() <= 0
            }
    }
    val datesValid = endDate?.let { !it.isBefore(startDate) } ?: true
    val canSave = targetValid && daysValid && datesValid

    if (showStartDatePicker) {
        LocalDatePickerDialog(
            initialDate = startDate,
            onDismiss = { showStartDatePicker = false },
            onConfirm = { picked ->
                startDate = picked
                showStartDatePicker = false
            },
        )
    }
    if (showEndDatePicker) {
        LocalDatePickerDialog(
            initialDate = endDate ?: startDate,
            onDismiss = { showEndDatePicker = false },
            onConfirm = { picked ->
                endDate = picked
                showEndDatePicker = false
            },
        )
    }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (initialSchedule == null) R.string.recurring_form_add_title else R.string.recurring_form_edit_title,
        ),
    ) {
        Text(
            text = stringResource(R.string.recurring_type_label),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = scheduleType == RecurringScheduleType.STOCK_DCA,
                onClick = { scheduleType = RecurringScheduleType.STOCK_DCA },
                label = { Text(stringResource(R.string.recurring_type_dca)) },
            )
            FilterChip(
                selected = scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT,
                onClick = { scheduleType = RecurringScheduleType.CREDIT_LOAN_REPAYMENT },
                label = { Text(stringResource(R.string.recurring_type_credit)) },
            )
        }

        if (scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT) {
            val loanLabel = selectedLoan?.let { "${it.name}（${it.bank}）" }
                ?: stringResource(R.string.recurring_target_loan_label)
            ExposedDropdownMenuBox(
                expanded = loanMenuOpen,
                onExpandedChange = { loanMenuOpen = !loanMenuOpen },
            ) {
                OutlinedTextField(
                    value = loanLabel,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.recurring_target_loan_label)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = loanMenuOpen) },
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth(),
                )
                ExposedDropdownMenu(
                    expanded = loanMenuOpen,
                    onDismissRequest = { loanMenuOpen = false },
                ) {
                    creditLoans.forEach { loan ->
                        DropdownMenuItem(
                            text = { Text("${loan.name}（${loan.bank}）") },
                            onClick = {
                                selectedLoanId = loan.id
                                loanMenuOpen = false
                            },
                        )
                    }
                }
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
                    enabled = selectedLoan?.depositAccountId != null,
                    onClick = { fundSource = CreditLoanFundSource.ACCOUNT_CASH },
                    label = { Text(stringResource(R.string.credit_loan_fund_account_cash)) },
                )
            }
            if (selectedLoan != null && selectedLoan.depositAccountId == null) {
                Text(
                    text = stringResource(R.string.credit_loan_fund_account_disabled_hint),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
            }
        } else {
            val selectedAccount = accounts.firstOrNull { it.id == selectedAccountId }
            ExposedDropdownMenuBox(
                expanded = accountMenuOpen,
                onExpandedChange = { accountMenuOpen = !accountMenuOpen },
            ) {
                OutlinedTextField(
                    value = selectedAccount?.name.orEmpty(),
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.recurring_target_account_label)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = accountMenuOpen) },
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth(),
                )
                ExposedDropdownMenu(
                    expanded = accountMenuOpen,
                    onDismissRequest = { accountMenuOpen = false },
                ) {
                    accounts.forEach { account ->
                        DropdownMenuItem(
                            text = { Text(account.name) },
                            onClick = {
                                selectedAccountId = account.id
                                accountMenuOpen = false
                            },
                        )
                    }
                }
            }

            OutlinedTextField(
                value = symbolInput,
                onValueChange = {
                    symbolInput = it
                    suggestionsDismissed = false
                },
                label = { Text(stringResource(R.string.common_stock_symbol_required_label)) },
                singleLine = true,
                supportingText = if (symbolInput.isBlank()) {
                    null
                } else {
                    {
                        Text(
                            stockDirectory.firstOrNull { it.symbol == resolvedSymbol }?.name
                                ?: if (resolvedSymbol == null) stringResource(R.string.recurring_symbol_hint) else "",
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth(),
            )
            if (activeQuery.isNotEmpty() && !suggestionsDismissed && stockSuggestions.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.cardBorder),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        stockSuggestions.forEachIndexed { idx, item ->
                            Surface(
                                onClick = {
                                    symbolInput = item.symbol
                                    suggestionsDismissed = true
                                },
                                color = Color.Transparent,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "${item.symbol} ${item.name}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (idx < stockSuggestions.lastIndex) {
                                HorizontalDivider(color = colors.cardBorder)
                            }
                        }
                    }
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = dcaSizingMode == DcaSizingMode.BY_AMOUNT,
                    onClick = { dcaSizingMode = DcaSizingMode.BY_AMOUNT },
                    label = { Text(stringResource(R.string.recurring_dca_by_amount)) },
                )
                FilterChip(
                    selected = dcaSizingMode == DcaSizingMode.BY_SHARES,
                    onClick = { dcaSizingMode = DcaSizingMode.BY_SHARES },
                    label = { Text(stringResource(R.string.recurring_dca_by_shares)) },
                )
            }

            if (dcaSizingMode == DcaSizingMode.BY_AMOUNT) {
                OutlinedTextField(
                    value = amountInput,
                    onValueChange = { amountInput = it },
                    label = { Text(stringResource(R.string.recurring_budget_amount_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                OutlinedTextField(
                    value = sharesInput,
                    onValueChange = { sharesInput = it },
                    label = { Text(stringResource(R.string.recurring_fixed_shares_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text(
                text = stringResource(R.string.recurring_execution_mode_label),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = executionMode == RecurringExecutionMode.PENDING_CONFIRMATION,
                    onClick = { executionMode = RecurringExecutionMode.PENDING_CONFIRMATION },
                    label = { Text(stringResource(R.string.recurring_mode_pending)) },
                )
                FilterChip(
                    selected = executionMode == RecurringExecutionMode.AUTO_EXECUTE,
                    onClick = { executionMode = RecurringExecutionMode.AUTO_EXECUTE },
                    label = { Text(stringResource(R.string.recurring_mode_auto)) },
                )
            }
            if (executionMode == RecurringExecutionMode.AUTO_EXECUTE) {
                Text(
                    text = stringResource(R.string.recurring_auto_execute_disclaimer),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.warning,
                )
                if (pendingCount > 0 && initialSchedule?.executionMode == RecurringExecutionMode.PENDING_CONFIRMATION) {
                    Text(
                        text = stringResource(R.string.recurring_auto_execute_pending_warning, pendingCount),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.warning,
                    )
                }
            }
        }

        Text(
            text = stringResource(R.string.recurring_frequency_label),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = frequencyType == RecurringFrequencyType.MONTHLY_DAYS,
                onClick = { frequencyType = RecurringFrequencyType.MONTHLY_DAYS },
                label = { Text(stringResource(R.string.recurring_freq_monthly)) },
            )
            FilterChip(
                selected = frequencyType == RecurringFrequencyType.WEEKLY_DAYS,
                onClick = { frequencyType = RecurringFrequencyType.WEEKLY_DAYS },
                label = { Text(stringResource(R.string.recurring_freq_weekly)) },
            )
        }

        if (frequencyType == RecurringFrequencyType.MONTHLY_DAYS) {
            OutlinedTextField(
                value = monthlyDaysInput,
                onValueChange = { monthlyDaysInput = it },
                label = { Text(stringResource(R.string.recurring_days_monthly_label)) },
                singleLine = true,
                isError = monthlyDays.invalidTokens.isNotEmpty(),
                supportingText = if (monthlyDays.invalidTokens.isEmpty()) {
                    null
                } else {
                    {
                        Text(
                            stringResource(
                                R.string.recurring_days_monthly_error,
                                monthlyDays.invalidTokens.joinToString("、"),
                            ),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Text(
                text = stringResource(R.string.recurring_days_weekly_label),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                weekdayOptions.forEach { (token, labelRes) ->
                    val selected = token in weeklyTokens
                    FilterChip(
                        selected = selected,
                        onClick = {
                            weeklyTokens = if (selected) weeklyTokens - token else weeklyTokens + token
                        },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
            }
        }

        Text(
            text = stringResource(R.string.recurring_holiday_label),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = holidayPolicy == RecurringHolidayPolicy.NEXT_TRADING_DAY,
                onClick = { holidayPolicy = RecurringHolidayPolicy.NEXT_TRADING_DAY },
                label = { Text(stringResource(R.string.recurring_holiday_next)) },
            )
            FilterChip(
                selected = holidayPolicy == RecurringHolidayPolicy.PREVIOUS_TRADING_DAY,
                onClick = { holidayPolicy = RecurringHolidayPolicy.PREVIOUS_TRADING_DAY },
                label = { Text(stringResource(R.string.recurring_holiday_prev)) },
            )
            FilterChip(
                selected = holidayPolicy == RecurringHolidayPolicy.CALENDAR_DAY,
                onClick = { holidayPolicy = RecurringHolidayPolicy.CALENDAR_DAY },
                label = { Text(stringResource(R.string.recurring_holiday_calendar)) },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { showStartDatePicker = true },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                Text(
                    text = " " + stringResource(
                        R.string.recurring_start_date_format,
                        startDate.format(dateFormatter),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = { showEndDatePicker = true },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    text = endDate?.let {
                        stringResource(R.string.recurring_end_date_format, it.format(dateFormatter))
                    } ?: stringResource(R.string.recurring_end_date_unset),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (endDate != null) {
                TextButton(onClick = { endDate = null }) {
                    Text(stringResource(R.string.common_clear))
                }
            }
        }

        if (initialSchedule == null && startDate.isBefore(LocalDate.now(RecurringScheduleProcessor.TAIPEI_ZONE))) {
            Text(
                text = stringResource(R.string.recurring_past_start_hint),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.warning,
            )
        }

        SettingSwitchRow(
            title = stringResource(R.string.recurring_enabled_switch),
            checked = isEnabled,
            onCheckedChange = { isEnabled = it },
        )

        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text(stringResource(R.string.common_note_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = {
                val resolvedTargetId = if (scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT) {
                    selectedLoanId
                } else {
                    selectedAccountId
                }
                onSave(
                    RecurringSchedule(
                        id = initialSchedule?.id ?: 0L,
                        scheduleType = scheduleType,
                        targetId = resolvedTargetId,
                        stockSymbol = if (scheduleType == RecurringScheduleType.STOCK_DCA) {
                            resolvedSymbol
                        } else {
                            null
                        },
                        amount = if (scheduleType == RecurringScheduleType.STOCK_DCA && dcaSizingMode == DcaSizingMode.BY_AMOUNT) {
                            parsedAmount
                        } else {
                            null
                        },
                        shares = if (scheduleType == RecurringScheduleType.STOCK_DCA && dcaSizingMode == DcaSizingMode.BY_SHARES) {
                            parsedShares
                        } else {
                            null
                        },
                        fundSource = if (scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT) {
                            fundSource
                        } else {
                            CreditLoanFundSource.ACCOUNT_CASH
                        },
                        frequencyType = frequencyType,
                        daysSpec = daysSpec,
                        holidayPolicy = holidayPolicy,
                        executionMode = if (scheduleType == RecurringScheduleType.STOCK_DCA) {
                            executionMode
                        } else {
                            RecurringExecutionMode.PENDING_CONFIRMATION
                        },
                        startDate = startDate,
                        endDate = endDate,
                        isEnabled = isEnabled,
                        lastProcessedDate = initialSchedule?.lastProcessedDate,
                        note = note.trim(),
                    ),
                )
            },
            enabled = canSave,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(stringResource(R.string.recurring_save_button))
        }
    }
}
