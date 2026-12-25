package tw.com.investlife.ui.credit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanAmortization
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanPrepaymentMode
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.CreditLoanStatus
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.EmptyStateCard
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.SettingSwitchRow
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private data class LoanEditorTarget(
    val loan: CreditLoan?,
    val tiers: List<CreditLoanRateTier>,
)

private data class PaymentEditorTarget(
    val card: CreditLoanCardUiModel,
    val editingPayment: CreditLoanPayment?,
)

private data class RateTierInput(
    val fromPeriodText: String,
    val ratePercentText: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreditLoanScreen(
    uiState: CreditLoanUiState,
    onNavigateBack: () -> Unit,
    onSaveLoan: (CreditLoan, List<CreditLoanRateTier>, () -> Unit) -> Unit,
    onDeleteLoan: (Long) -> Unit,
    onSavePayment: (CreditLoanPayment, () -> Unit) -> Unit,
    onDeletePayment: (Long) -> Unit,
    onClearError: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenRecurring: () -> Unit = {},
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }

    var editorTarget by remember { mutableStateOf<LoanEditorTarget?>(null) }
    var paymentTarget by remember { mutableStateOf<PaymentEditorTarget?>(null) }
    var scheduleCard by remember { mutableStateOf<CreditLoanCardUiModel?>(null) }
    var deleteConfirmLoan by remember { mutableStateOf<CreditLoan?>(null) }

    LaunchedEffect(uiState.errorMessage) {
        val message = uiState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onClearError()
    }

    deleteConfirmLoan?.let { loan ->
        AlertDialog(
            onDismissRequest = { deleteConfirmLoan = null },
            title = { Text(stringResource(R.string.credit_loan_delete_loan_desc)) },
            text = {
                Text(stringResource(R.string.credit_loan_delete_loan_confirm, loan.name, loan.bank))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteLoan(loan.id)
                        deleteConfirmLoan = null
                    },
                ) {
                    Text(stringResource(R.string.common_confirm_delete), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmLoan = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    editorTarget?.let { target ->
        CreditLoanEditorSheet(
            initialLoan = target.loan,
            initialTiers = target.tiers,
            accounts = uiState.accounts,
            onDismiss = { editorTarget = null },
            onSave = { loan, tiers ->
                onSaveLoan(loan, tiers) { editorTarget = null }
            },
        )
    }

    paymentTarget?.let { target ->
        CreditLoanPaymentSheet(
            card = target.card,
            isPrivacyMode = uiState.isPrivacyMode,
            editingPayment = target.editingPayment,
            onDismiss = { paymentTarget = null },
            onSave = { payment ->
                onSavePayment(payment) { paymentTarget = null }
            },
        )
    }

    scheduleCard?.let { card ->
        CreditLoanScheduleSheet(
            card = card,
            isPrivacyMode = uiState.isPrivacyMode,
            onDismiss = { scheduleCard = null },
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            InvestLifeTopAppBar(
                title = stringResource(R.string.credit_loan_screen_title),
                onNavigateBack = onNavigateBack,
                actions = {
                    IconButton(onClick = onOpenRecurring) {
                        Icon(
                            imageVector = Icons.Rounded.Repeat,
                            contentDescription = stringResource(R.string.recurring_shortcut_button),
                            tint = colors.textSecondary,
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editorTarget = LoanEditorTarget(loan = null, tiers = emptyList())
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.credit_loan_add_button),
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
            if (uiState.isLoading) {
                item(key = "credit_loading") {
                    LoadingStateCard(message = stringResource(R.string.common_loading))
                }
            } else if (uiState.loans.isEmpty()) {
                item(key = "credit_empty") {
                    EmptyStateCard(
                        title = stringResource(R.string.credit_loan_empty_title),
                        description = stringResource(R.string.credit_loan_empty_subtitle),
                        icon = Icons.Rounded.AccountBalanceWallet,
                        actionLabel = stringResource(R.string.credit_loan_add_button),
                        onAction = {
                            editorTarget = LoanEditorTarget(loan = null, tiers = emptyList())
                        },
                    )
                }
            } else {
                item(key = "credit_summary") {
                    MetricCard(
                        title = stringResource(R.string.credit_loan_outstanding_label),
                        featured = true,
                    ) {
                        PrivacyMaskableText(
                            amount = uiState.totalOutstanding,
                            style = InvestLifeTheme.financialTypography.primaryAsset,
                            isMasked = uiState.isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                }
                items(
                    items = uiState.loans,
                    key = { it.loan.id },
                ) { card ->
                    CreditLoanCard(
                        card = card,
                        isPrivacyMode = uiState.isPrivacyMode,
                        onEditLoan = {
                            editorTarget = LoanEditorTarget(card.loan, card.rateTiers)
                        },
                        onDeleteLoan = { deleteConfirmLoan = card.loan },
                        onViewSchedule = { scheduleCard = card },
                        onAddPayment = {
                            paymentTarget = PaymentEditorTarget(card, editingPayment = null)
                        },
                        onEditPayment = { payment ->
                            paymentTarget = PaymentEditorTarget(card, editingPayment = payment)
                        },
                        onDeletePayment = onDeletePayment,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreditLoanCard(
    card: CreditLoanCardUiModel,
    isPrivacyMode: Boolean,
    onEditLoan: () -> Unit,
    onDeleteLoan: () -> Unit,
    onViewSchedule: () -> Unit,
    onAddPayment: () -> Unit,
    onEditPayment: (CreditLoanPayment) -> Unit,
    onDeletePayment: (Long) -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val loan = card.loan

    MetricCard(
        title = "${loan.name}（${loan.bank}）",
        headerTrailing = {
            IconButton(onClick = onDeleteLoan) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = stringResource(R.string.credit_loan_delete_loan_desc),
                    tint = colors.danger,
                )
            }
        },
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ProfitLossBadge(
                text = stringResource(
                    if (loan.status == CreditLoanStatus.ACTIVE) {
                        R.string.credit_loan_status_active
                    } else {
                        R.string.credit_loan_status_closed
                    },
                ),
                tone = if (loan.status == CreditLoanStatus.ACTIVE) BadgeTone.WARNING else BadgeTone.SAFE,
                isMasked = false,
            )
            ProfitLossBadge(
                text = card.depositAccountName?.let {
                    stringResource(R.string.credit_loan_deposited_badge_format, it)
                } ?: stringResource(R.string.credit_loan_unassigned_badge),
                tone = BadgeTone.FLAT,
                isMasked = false,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = stringResource(R.string.credit_loan_outstanding_label),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = card.outstandingPrincipal,
                    style = InvestLifeTheme.financialTypography.cardMetric,
                    isMasked = isPrivacyMode,
                    prefix = "NT$ ",
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = stringResource(R.string.credit_loan_rate_label),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                Text(
                    text = "${card.currentAnnualRatePercent.formatFinancial(scale = 2)}%",
                    style = InvestLifeTheme.financialTypography.listValue,
                    color = colors.textPrimary,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.credit_loan_principal_total_label) +
                    ": " +
                    if (isPrivacyMode) SHORT_PRIVACY_MASK else "NT$ ${loan.principal.formatFinancial()}",
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
            Text(
                text = stringResource(R.string.credit_loan_term_format, loan.termMonths, loan.paymentDay),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        }

        if (loan.gracePeriodMonths > 0 || loan.lockInEndDate != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (loan.gracePeriodMonths > 0) {
                    Text(
                        text = stringResource(R.string.credit_loan_grace_format, loan.gracePeriodMonths),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                }
                loan.lockInEndDate?.let { lockDate ->
                    Text(
                        text = stringResource(R.string.credit_loan_lockin_format, lockDate.format(dateFormatter)),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onEditLoan,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.credit_loan_edit_button))
            }
            OutlinedButton(
                onClick = onViewSchedule,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.credit_loan_schedule_button))
            }
            Button(
                onClick = onAddPayment,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.credit_loan_add_payment_button))
            }
        }

        HorizontalDivider(color = colors.cardBorder)

        Text(
            text = stringResource(R.string.credit_loan_payments_header_format, card.payments.size),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        if (card.payments.isEmpty()) {
            Text(
                text = stringResource(R.string.credit_loan_payments_empty),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textMuted,
            )
        } else {
            card.payments.forEach { payment ->
                PaymentRow(
                    payment = payment,
                    dateFormatter = dateFormatter,
                    isPrivacyMode = isPrivacyMode,
                    onEdit = { onEditPayment(payment) },
                    onDelete = { onDeletePayment(payment.id) },
                )
            }
        }
    }
}

@Composable
private fun PaymentRow(
    payment: CreditLoanPayment,
    dateFormatter: DateTimeFormatter,
    isPrivacyMode: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val sourceLabel = stringResource(
        when (payment.fundSource) {
            CreditLoanFundSource.EXTERNAL_FUNDS -> R.string.credit_loan_fund_external
            CreditLoanFundSource.ACCOUNT_CASH -> R.string.credit_loan_fund_account_cash
        },
    )
    val periodPrefix = payment.periodNo?.let {
        stringResource(R.string.credit_loan_payment_period_prefix, it)
    }.orEmpty()
    val principalText = if (isPrivacyMode) SHORT_PRIVACY_MASK else payment.principal.formatFinancial()
    val interestText = if (isPrivacyMode) SHORT_PRIVACY_MASK else payment.interest.formatFinancial()
    val extraFeeText = if (isPrivacyMode) {
        SHORT_PRIVACY_MASK
    } else {
        payment.penalty.add(payment.fee).formatFinancial()
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = periodPrefix + stringResource(
                    R.string.credit_loan_payment_row_title_format,
                    payment.paidDate.format(dateFormatter),
                    principalText,
                ),
                style = InvestLifeTheme.financialTypography.listValue,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(
                    R.string.credit_loan_payment_detail_format,
                    interestText,
                    extraFeeText,
                    sourceLabel,
                ),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onEdit) {
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = stringResource(R.string.credit_loan_edit_payment_desc),
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(onClick = onDelete) {
            Icon(
                imageVector = Icons.Rounded.Delete,
                contentDescription = stringResource(R.string.credit_loan_delete_payment_desc),
                tint = colors.danger,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CreditLoanEditorSheet(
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
        mutableStateOf(initialLoan?.startDate ?: LocalDate.now())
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
    var tierInputs by remember(initialLoan, initialTiers) {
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CreditLoanPaymentSheet(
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
        mutableStateOf(editingPayment?.paidDate ?: nextPeriod?.dueDate ?: LocalDate.now())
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreditLoanScheduleSheet(
    card: CreditLoanCardUiModel,
    isPrivacyMode: Boolean,
    onDismiss: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val totalInterest = remember(card.schedule) {
        card.schedule.fold(BigDecimal.ZERO) { acc, item -> acc.add(item.scheduledInterest) }
    }
    val totalInterestText = if (isPrivacyMode) SHORT_PRIVACY_MASK else totalInterest.formatFinancial()

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.credit_loan_schedule_title_format, card.loan.name),
        subtitle = stringResource(
            R.string.credit_loan_schedule_summary_format,
            card.schedule.size,
            totalInterestText,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            card.schedule.forEach { period ->
                val pText = if (isPrivacyMode) SHORT_PRIVACY_MASK else period.scheduledPrincipal.formatFinancial()
                val iText = if (isPrivacyMode) SHORT_PRIVACY_MASK else period.scheduledInterest.formatFinancial()
                val tText = if (isPrivacyMode) SHORT_PRIVACY_MASK else period.scheduledPayment.formatFinancial()
                val balText = if (isPrivacyMode) SHORT_PRIVACY_MASK else period.endingBalance.formatFinancial()
                val aprPct = period.annualRate.multiply(FinancialConstants.HUNDRED)
                    .setScale(2, RoundingMode.HALF_UP)
                    .formatFinancial(scale = 2)

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.credit_loan_schedule_period_format, period.periodNo) +
                                " · ${period.dueDate.format(dateFormatter)}" +
                                if (period.isGracePeriod) {
                                    " (${stringResource(R.string.credit_loan_schedule_grace_badge)})"
                                } else {
                                    ""
                                },
                            style = InvestLifeTheme.financialTypography.listValue,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = tText,
                            style = InvestLifeTheme.financialTypography.listValue,
                            color = colors.textPrimary,
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.credit_loan_schedule_row_format, pText, iText, tText),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    Text(
                        text = stringResource(R.string.credit_loan_schedule_balance_format, balText, aprPct),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textMuted,
                    )
                    HorizontalDivider(
                        color = colors.cardBorder,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}
