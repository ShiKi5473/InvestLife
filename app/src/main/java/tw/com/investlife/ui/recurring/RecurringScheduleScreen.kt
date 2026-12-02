package tw.com.investlife.ui.recurring

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.ui.account.detail.StockSuggestionUiModel
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.EmptyStateCard
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SettingSwitchRow
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private data class RecurringEditorTarget(
    val editing: RecurringSchedule?,
)

private enum class DcaSizingMode {
    BY_AMOUNT,
    BY_SHARES,
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecurringScheduleScreen(
    uiState: RecurringScheduleUiState,
    onNavigateBack: () -> Unit,
    onSaveSchedule: (RecurringSchedule, () -> Unit) -> Unit,
    onToggleEnabled: (Long, Boolean) -> Unit,
    onDeleteSchedule: (Long) -> Unit,
    onClearError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedFilter by rememberSaveable { mutableStateOf(uiState.initialFilterType) }
    var editorTarget by remember { mutableStateOf<RecurringEditorTarget?>(null) }
    var deleteConfirmSchedule by remember { mutableStateOf<RecurringSchedule?>(null) }

    LaunchedEffect(uiState.errorMessage) {
        val msg = uiState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        onClearError()
    }

    deleteConfirmSchedule?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirmSchedule = null },
            title = { Text(stringResource(R.string.recurring_delete_desc)) },
            text = { Text(stringResource(R.string.recurring_delete_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSchedule(target.id)
                        deleteConfirmSchedule = null
                    },
                ) {
                    Text(stringResource(R.string.common_confirm_delete), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmSchedule = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    editorTarget?.let { target ->
        RecurringScheduleEditorSheet(
            initialSchedule = target.editing,
            defaultType = selectedFilter ?: uiState.initialFilterType ?: RecurringScheduleType.STOCK_DCA,
            defaultTargetId = uiState.initialTargetId,
            accounts = uiState.accounts,
            creditLoans = uiState.creditLoans,
            stockDirectory = uiState.stockDirectory,
            onDismiss = { editorTarget = null },
            onSave = { schedule ->
                onSaveSchedule(schedule) { editorTarget = null }
            },
        )
    }

    val filteredCards = remember(uiState.schedules, selectedFilter) {
        val filter = selectedFilter
        if (filter == null) uiState.schedules else uiState.schedules.filter { it.schedule.scheduleType == filter }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            InvestLifeTopAppBar(
                title = stringResource(R.string.recurring_screen_title),
                onNavigateBack = onNavigateBack,
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { editorTarget = RecurringEditorTarget(editing = null) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.recurring_add_button),
                )
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = spacing.screenHorizontal,
                end = spacing.screenHorizontal,
                top = spacing.elementSpacing,
                bottom = 88.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            item(key = "recurring_filter_chips") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FilterChip(
                        selected = selectedFilter == null,
                        onClick = { selectedFilter = null },
                        label = { Text(stringResource(R.string.filter_all)) },
                    )
                    FilterChip(
                        selected = selectedFilter == RecurringScheduleType.STOCK_DCA,
                        onClick = { selectedFilter = RecurringScheduleType.STOCK_DCA },
                        label = { Text(stringResource(R.string.recurring_type_dca)) },
                    )
                    FilterChip(
                        selected = selectedFilter == RecurringScheduleType.CREDIT_LOAN_REPAYMENT,
                        onClick = { selectedFilter = RecurringScheduleType.CREDIT_LOAN_REPAYMENT },
                        label = { Text(stringResource(R.string.recurring_type_credit)) },
                    )
                }
            }

            if (uiState.isLoading) {
                item(key = "recurring_loading") {
                    LoadingStateCard(message = stringResource(R.string.common_loading))
                }
            } else if (filteredCards.isEmpty()) {
                item(key = "recurring_empty") {
                    EmptyStateCard(
                        title = stringResource(R.string.recurring_empty_title),
                        description = stringResource(R.string.recurring_empty_subtitle),
                        icon = Icons.Rounded.Repeat,
                        actionLabel = stringResource(R.string.recurring_add_button),
                        onAction = { editorTarget = RecurringEditorTarget(editing = null) },
                    )
                }
            } else {
                items(
                    items = filteredCards,
                    key = { it.schedule.id },
                    contentType = { "RecurringScheduleCard" },
                ) { card ->
                    RecurringScheduleCard(
                        card = card,
                        onToggleEnabled = { enabled -> onToggleEnabled(card.schedule.id, enabled) },
                        onEdit = { editorTarget = RecurringEditorTarget(editing = card.schedule) },
                        onDelete = { deleteConfirmSchedule = card.schedule },
                    )
                }
            }
        }
    }
}

@Composable
private fun RecurringScheduleCard(
    card: RecurringScheduleCardUiModel,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val schedule = card.schedule

    MetricCard(
        title = card.targetTitle,
        headerTrailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ProfitLossBadge(
                    text = stringResource(
                        when (schedule.scheduleType) {
                            RecurringScheduleType.CREDIT_LOAN_REPAYMENT -> R.string.recurring_type_credit
                            RecurringScheduleType.STOCK_DCA -> R.string.recurring_type_dca
                        },
                    ),
                    tone = BadgeTone.BRAND,
                )
                Switch(
                    checked = schedule.isEnabled,
                    onCheckedChange = onToggleEnabled,
                )
            }
        },
    ) {
        if (card.targetSubtitle.isNotBlank()) {
            Text(
                text = card.targetSubtitle,
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        }

        val detailParts = buildList {
            when (schedule.scheduleType) {
                RecurringScheduleType.CREDIT_LOAN_REPAYMENT -> {
                    add(
                        stringResource(
                            if (schedule.fundSource == CreditLoanFundSource.ACCOUNT_CASH) {
                                R.string.credit_loan_fund_account_cash
                            } else {
                                R.string.credit_loan_fund_external
                            },
                        ),
                    )
                }
                RecurringScheduleType.STOCK_DCA -> {
                    schedule.amount?.let { amt ->
                        add(stringResource(R.string.recurring_pending_budget_format, amt.formatFinancial()))
                    }
                    schedule.shares?.let { sh ->
                        add("${sh.stripTrailingZeros().toPlainString()} 股")
                    }
                    add(
                        stringResource(
                            if (schedule.executionMode == RecurringExecutionMode.AUTO_EXECUTE) {
                                R.string.recurring_mode_auto
                            } else {
                                R.string.recurring_mode_pending
                            },
                        ),
                    )
                }
            }
            val freqLabel = stringResource(
                if (schedule.frequencyType == RecurringFrequencyType.MONTHLY_DAYS) {
                    R.string.recurring_freq_monthly
                } else {
                    R.string.recurring_freq_weekly
                },
            )
            add("$freqLabel（${schedule.daysSpec}）")
            add(
                stringResource(
                    when (schedule.holidayPolicy) {
                        RecurringHolidayPolicy.NEXT_TRADING_DAY -> R.string.recurring_holiday_next
                        RecurringHolidayPolicy.PREVIOUS_TRADING_DAY -> R.string.recurring_holiday_prev
                        RecurringHolidayPolicy.CALENDAR_DAY -> R.string.recurring_holiday_calendar
                    },
                ),
            )
        }
        Text(
            text = detailParts.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )

        val dateRangeText = buildString {
            append(stringResource(R.string.recurring_start_date_format, schedule.startDate.format(dateFormatter)))
            schedule.endDate?.let { end ->
                append(" · ")
                append(stringResource(R.string.recurring_end_date_format, end.format(dateFormatter)))
            }
            schedule.lastProcessedDate?.let { last ->
                append(" · ")
                append(stringResource(R.string.recurring_last_processed_format, last.format(dateFormatter)))
            }
        }
        Text(
            text = dateRangeText,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )

        if (card.recentOccurrences.isNotEmpty()) {
            HorizontalDivider(color = colors.cardBorder)
            Text(
                text = stringResource(R.string.recurring_occurrences_header),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
            card.recentOccurrences.forEach { occ ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (occ.dueDate == occ.scheduledFor) {
                            occ.scheduledFor.format(dateFormatter)
                        } else {
                            "${occ.dueDate.format(dateFormatter)} -> ${occ.scheduledFor.format(dateFormatter)}"
                        },
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textPrimary,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!occ.calendarConfirmed) {
                            ProfitLossBadge(
                                text = stringResource(R.string.recurring_calendar_unconfirmed_badge),
                                tone = BadgeTone.WARNING,
                            )
                        }
                        val (statusRes, tone) = when (occ.status) {
                            RecurringOccurrenceStatus.PENDING -> R.string.recurring_status_pending to BadgeTone.WARNING
                            RecurringOccurrenceStatus.DONE -> R.string.recurring_status_done to BadgeTone.SAFE
                            RecurringOccurrenceStatus.SKIPPED -> R.string.recurring_status_skipped to BadgeTone.FLAT
                            RecurringOccurrenceStatus.INSUFFICIENT_CASH ->
                                R.string.recurring_status_insufficient_cash to BadgeTone.DANGER
                            RecurringOccurrenceStatus.FAILED -> R.string.recurring_status_failed to BadgeTone.DANGER
                        }
                        ProfitLossBadge(
                            text = stringResource(statusRes),
                            tone = tone,
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = stringResource(R.string.credit_loan_edit_button),
                    tint = colors.textSecondary,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = stringResource(R.string.recurring_delete_desc),
                    tint = colors.danger,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RecurringScheduleEditorSheet(
    initialSchedule: RecurringSchedule?,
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
    var startDate by remember { mutableStateOf(initialSchedule?.startDate ?: LocalDate.now()) }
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

    val daysSpec = if (frequencyType == RecurringFrequencyType.MONTHLY_DAYS) {
        monthlyDaysInput.trim()
    } else {
        weekdayOptions.map { it.first }.filter { it in weeklyTokens }.joinToString(",")
    }
    val parsedMonthlyValid = monthlyDaysInput
        .split(',', ' ', '、')
        .mapNotNull { it.trim().toIntOrNull() }
        .any { it in 1..31 }
    val daysValid = if (frequencyType == RecurringFrequencyType.MONTHLY_DAYS) {
        parsedMonthlyValid
    } else {
        weeklyTokens.isNotEmpty()
    }

    val parsedAmount = amountInput.toDecimalInputOrNull()
    val parsedShares = sharesInput.toDecimalInputOrNull()
    val targetValid = when (scheduleType) {
        RecurringScheduleType.CREDIT_LOAN_REPAYMENT -> selectedLoan != null
        RecurringScheduleType.STOCK_DCA -> selectedAccountId > 0L &&
            symbolInput.isNotBlank() &&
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
                                color = androidx.compose.ui.graphics.Color.Transparent,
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
                            symbolInput.trim().uppercase()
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
