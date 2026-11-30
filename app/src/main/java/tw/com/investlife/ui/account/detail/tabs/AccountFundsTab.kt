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
import tw.com.investlife.domain.usecase.CashFlowInputMode
import tw.com.investlife.domain.usecase.CashFlowPreview
import tw.com.investlife.ui.account.detail.FundsTabState
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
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
                                    contentDescription = "刪除資金紀錄",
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
                            text = cf.note.ifBlank { "無備註" },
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
                val baseMsg = "確定刪除 ${target.date.format(dateFormatter)} 的${target.type.toDisplayLabel()}（NT$ ${target.amount.toPlainString()}）？"
                val message = if (groupCount > 1) {
                    "$baseMsg\n此筆屬於「盈餘優先提領」拆筆紀錄，將一併刪除 $groupCount 筆同組紀錄。"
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
) {
    var isDepositCategory by remember { mutableStateOf(true) }
    var selectedMode by remember { mutableStateOf(CashFlowInputMode.ADD_CAPITAL) }
    var amountInput by remember { mutableStateOf("") }
    var noteInput by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var showDatePicker by remember { mutableStateOf(false) }

    val parsedAmount = amountInput.toDecimalInputOrNull()
    val noteCodePoints = noteInput.codePointCount(0, noteInput.length)
    val noteError = if (noteCodePoints > CashFlow.MAX_NOTE_LENGTH) {
        "備註不可超過 ${CashFlow.MAX_NOTE_LENGTH} 字 ($noteCodePoints/${CashFlow.MAX_NOTE_LENGTH})"
    } else {
        null
    }
    val amountError = if (amountInput.isNotBlank() && (parsedAmount == null || parsedAmount <= BigDecimal.ZERO)) {
        "請輸入大於 0 的金額"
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
        title = "新增帳戶資金紀錄",
        subtitle = "輸入金額即時試算更新後的投資本金與可提領盈餘",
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
                label = { Text("存入資金") },
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                selected = !isDepositCategory,
                onClick = {
                    isDepositCategory = false
                    selectedMode = CashFlowInputMode.WITHDRAW_PROFIT_FIRST
                },
                label = { Text("提領資金") },
                modifier = Modifier.weight(1f),
            )
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val subModes = if (isDepositCategory) {
                listOf(
                    CashFlowInputMode.ADD_CAPITAL to "新增本金",
                    CashFlowInputMode.REPLENISH to "回補提領",
                )
            } else {
                listOf(
                    CashFlowInputMode.WITHDRAW_PROFIT_FIRST to "盈餘優先",
                    CashFlowInputMode.WITHDRAW_CAPITAL to "提領本金",
                )
            }
            items(subModes) { (mode, label) ->
                FilterChip(
                    selected = selectedMode == mode,
                    onClick = { selectedMode = mode },
                    label = { Text(label) },
                )
            }
        }

        OutlinedTextField(
            value = amountInput,
            onValueChange = { amountInput = it },
            label = { Text("金額（TWD）") },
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
            label = { Text("備註（上限 10 字，$noteCodePoints/10）") },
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
            Text(" 異動日期：${date.format(dateFormatter)}")
        }

        // 即時試算預覽卡片
        MetricCard(title = "異動後即時試算預覽") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "更新後投資本金",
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
                        text = "更新後可提領盈餘",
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
                    "••••"
                } else {
                    "NT$ ${preview.capitalDeducted.toPlainString()}"
                }
                Text(
                    text = "可提領盈餘不足部分將自動從本金扣除 $deductedDisplay",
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
            Text("儲存資金紀錄")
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

private fun CashFlowType.toDisplayLabel(): String = when (this) {
    CashFlowType.ADD_CAPITAL -> "新增本金"
    CashFlowType.REPLENISH -> "回補提領"
    CashFlowType.WITHDRAW_PROFIT -> "提領盈餘"
    CashFlowType.WITHDRAW_CAPITAL -> "提領本金"
}
