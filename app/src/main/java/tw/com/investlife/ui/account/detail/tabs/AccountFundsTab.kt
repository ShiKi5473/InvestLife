package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DeleteOutline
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
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.usecase.CashFlowInputMode
import tw.com.investlife.domain.usecase.CashFlowPreview
import tw.com.investlife.ui.account.detail.FundsTabState
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.ThousandsSeparatorVisualTransformation
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun AccountFundsTab(
    state: FundsTabState,
    isPrivacyMode: Boolean,
    onDeleteCashFlow: (Long) -> Unit,
    onOpenPledgeTab: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val spacing = InvestLifeTheme.spacing
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    var cashFlowPendingDelete by remember { mutableStateOf<CashFlow?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = spacing.screenHorizontal,
            vertical = spacing.elementSpacing,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
    ) {
        item(key = "funds_summary", contentType = "FundsSummary") {
            MetricCard(
                title = stringResource(R.string.funds_summary_title),
                featured = true,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.funds_total_deposited),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = state.totalDeposited,
                            style = InvestLifeTheme.financialTypography.cardMetric,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.funds_total_withdrawn),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = state.totalWithdrawn,
                            style = InvestLifeTheme.financialTypography.cardMetric,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                }
                HorizontalDivider(color = colors.cardBorder)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.funds_cash_balance),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = state.cashBalance,
                            style = InvestLifeTheme.financialTypography.primaryAsset,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = stringResource(R.string.funds_withdrawable_profit),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = state.withdrawableProfit,
                            style = InvestLifeTheme.financialTypography.cardMetric,
                            color = colors.brandAccent,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                }
                HorizontalDivider(color = colors.cardBorder)
                Surface(
                    onClick = onOpenPledgeTab,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.cardBorder),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.pledge_funding_source_header),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                            Text(
                                text = stringResource(R.string.pledge_funds_source_tap_hint),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.brandAccent,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.pledge_own_capital),
                                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                                    color = colors.textSecondary,
                                )
                                PrivacyMaskableText(
                                    amount = state.investedCapital,
                                    style = InvestLifeTheme.financialTypography.listValue,
                                    isMasked = isPrivacyMode,
                                    prefix = "NT$ ",
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.tab_pledge),
                                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                                    color = colors.textSecondary,
                                )
                                PrivacyMaskableText(
                                    amount = state.pledgeLoanOutstanding,
                                    style = InvestLifeTheme.financialTypography.listValue,
                                    isMasked = isPrivacyMode,
                                    prefix = "NT$ ",
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.pledge_margin_loan),
                                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                                    color = colors.textSecondary,
                                )
                                PrivacyMaskableText(
                                    amount = state.marginLoanOutstanding,
                                    style = InvestLifeTheme.financialTypography.listValue,
                                    isMasked = isPrivacyMode,
                                    prefix = "NT$ ",
                                )
                            }
                        }
                    }
                }
            }
        }

        state.marginMaintenance?.let { margin ->
            item(key = "funds_margin_maintenance", contentType = "MarginMaintenance") {
                val ratioText = margin.maintenanceRatioPercent
                    ?.let { "${it.formatFinancial(scale = 2)}%" }
                    ?: stringResource(R.string.pledge_ratio_placeholder)
                MetricCard(
                    title = stringResource(R.string.margin_maintenance_card_title),
                    headerTrailing = {
                        ProfitLossBadge(
                            text = ratioText,
                            tone = margin.riskLevel.toBadgeTone(),
                            isMasked = false,
                        )
                    },
                ) {
                    Text(
                        text = stringResource(
                            R.string.margin_maintenance_thresholds_format,
                            margin.warningRatioPercent.formatFinancial(),
                            margin.callRatioPercent.formatFinancial(),
                        ),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    HorizontalDivider(color = colors.cardBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.margin_maintenance_collateral_mv),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                            PrivacyMaskableText(
                                amount = margin.marginCollateralMarketValue,
                                style = InvestLifeTheme.financialTypography.listValue,
                                isMasked = isPrivacyMode,
                                prefix = "NT$ ",
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text(
                                text = stringResource(R.string.margin_maintenance_loan_outstanding),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                            PrivacyMaskableText(
                                amount = margin.marginLoanOutstanding,
                                style = InvestLifeTheme.financialTypography.listValue,
                                isMasked = isPrivacyMode,
                                prefix = "NT$ ",
                            )
                        }
                    }
                    if (margin.shortCollateralReceivable.signum() > 0 ||
                        margin.shortMarketValueForMaintenance.signum() > 0
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.margin_maintenance_short_collateral),
                                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                                    color = colors.textSecondary,
                                )
                                PrivacyMaskableText(
                                    amount = margin.shortCollateralReceivable,
                                    style = InvestLifeTheme.financialTypography.listValue,
                                    isMasked = isPrivacyMode,
                                    prefix = "NT$ ",
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.End,
                            ) {
                                Text(
                                    text = stringResource(R.string.margin_maintenance_short_mv),
                                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                                    color = colors.textSecondary,
                                )
                                PrivacyMaskableText(
                                    amount = margin.shortMarketValueForMaintenance,
                                    style = InvestLifeTheme.financialTypography.listValue,
                                    isMasked = isPrivacyMode,
                                    prefix = "NT$ ",
                                )
                            }
                        }
                    }
                    if (margin.missingQuoteSymbols.isNotEmpty()) {
                        Text(
                            text = stringResource(
                                R.string.margin_maintenance_missing_quotes_format,
                                margin.missingQuoteSymbols.joinToString("、"),
                            ),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.warning,
                        )
                    }
                }
            }
        }

        if (state.items.isEmpty()) {
            item(key = "funds_empty", contentType = "EmptyState") {
                MetricCard(title = stringResource(R.string.funds_empty_title)) {
                    Text(
                        text = stringResource(R.string.funds_empty_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            }
        } else {
            items(
                items = state.items,
                key = { cf -> "cashflow_${cf.id}" },
                contentType = { "CashFlowRow" },
            ) { cf ->
                val isDeposit = cf.type == CashFlowType.ADD_CAPITAL || cf.type == CashFlowType.REPLENISH
                MetricCard(
                    title = cf.date.format(dateFormatter),
                    headerTrailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ProfitLossBadge(
                                text = cf.type.toDisplayLabel(),
                                tone = if (isDeposit) BadgeTone.BRAND else BadgeTone.WARNING,
                            )
                            IconButton(onClick = { cashFlowPendingDelete = cf }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.funds_delete_desc),
                                    tint = colors.textMuted,
                                )
                            }
                        }
                    },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = cf.note.ifBlank { stringResource(R.string.funds_no_note) },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        PrivacyMaskableText(
                            amount = if (isDeposit) cf.amount else cf.amount.negate(),
                            style = InvestLifeTheme.financialTypography.cardMetric,
                            isMasked = isPrivacyMode,
                            showPlusSign = true,
                            color = if (isDeposit) colors.brandAccent else colors.warning,
                            prefix = "NT$ ",
                        )
                    }
                }
            }
        }

        item(key = "funds_bottom_spacer", contentType = "Spacer") {
            Spacer(modifier = Modifier.height(72.dp))
        }
    }

    cashFlowPendingDelete?.let { target ->
        val groupCount = target.groupId?.let { gid ->
            state.items.count { it.groupId == gid }
        } ?: 1
        AlertDialog(
            onDismissRequest = { cashFlowPendingDelete = null },
            title = { Text(stringResource(R.string.funds_delete_confirm_title)) },
            text = {
                val baseMsg = stringResource(
                    R.string.funds_delete_msg_format,
                    target.date.format(dateFormatter),
                    target.type.toDisplayLabel(),
                    target.amount.toPlainString(),
                )
                val message = if (groupCount > 1) {
                    baseMsg + stringResource(R.string.funds_delete_group_extra_format, groupCount)
                } else {
                    baseMsg
                }
                Text(message)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteCashFlow(target.id)
                        cashFlowPendingDelete = null
                    },
                ) {
                    Text(stringResource(R.string.common_confirm_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { cashFlowPendingDelete = null }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddCashFlowBottomSheet(
    onDismissRequest: () -> Unit,
    onPreview: (CashFlowInputMode, BigDecimal) -> CashFlowPreview,
    onSubmit: (CashFlowInputMode, BigDecimal, LocalDate, String) -> Unit,
    initialDraft: LedgerDraft.CashFlowDraft? = null,
) {
    val (resolvedDeposit, resolvedMode) = remember(initialDraft) {
        when (initialDraft?.type) {
            CashFlowType.ADD_CAPITAL, null -> true to CashFlowInputMode.ADD_CAPITAL
            CashFlowType.REPLENISH -> true to CashFlowInputMode.REPLENISH
            CashFlowType.WITHDRAW_PROFIT -> false to CashFlowInputMode.WITHDRAW_PROFIT_FIRST
            CashFlowType.WITHDRAW_CAPITAL -> false to CashFlowInputMode.WITHDRAW_CAPITAL
        }
    }
    var isDepositCategory by remember { mutableStateOf(resolvedDeposit) }
    var selectedMode by remember { mutableStateOf(resolvedMode) }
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
    var date by remember { mutableStateOf(initialDraft?.date ?: LocalDate.now()) }
    var showDatePicker by remember { mutableStateOf(false) }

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
                },
                label = { Text(stringResource(R.string.funds_category_deposit)) },
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                selected = !isDepositCategory,
                onClick = {
                    isDepositCategory = false
                    selectedMode = CashFlowInputMode.WITHDRAW_PROFIT_FIRST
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
                    selected = selectedMode == mode,
                    onClick = { selectedMode = mode },
                    label = { Text(stringResource(labelRes)) },
                )
            }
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

        OutlinedButton(
            onClick = { showDatePicker = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
            Text(stringResource(R.string.funds_date_button_format, date.format(dateFormatter)))
        }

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
                val valid = parsedAmount ?: return@Button
                onSubmit(selectedMode, valid, date, noteInput)
                onDismissRequest()
            },
            enabled = parsedAmount != null && parsedAmount > BigDecimal.ZERO && noteError == null,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(stringResource(R.string.funds_save_button))
        }
    }

    if (showDatePicker) {
        LocalDatePickerDialog(
            initialDate = date,
            onDismiss = { showDatePicker = false },
            onConfirm = { picked ->
                date = picked
                showDatePicker = false
            },
        )
    }
}

@Composable
private fun CashFlowType.toDisplayLabel(): String = when (this) {
    CashFlowType.ADD_CAPITAL -> stringResource(R.string.funds_type_add_capital)
    CashFlowType.REPLENISH -> stringResource(R.string.funds_type_replenish)
    CashFlowType.WITHDRAW_PROFIT -> stringResource(R.string.funds_type_withdraw_profit)
    CashFlowType.WITHDRAW_CAPITAL -> stringResource(R.string.funds_type_withdraw_capital)
}
