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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.ui.account.detail.PledgeLoanUiModel
import tw.com.investlife.ui.account.detail.PledgeTabState
import tw.com.investlife.ui.account.detail.PledgeableHoldingOption
import tw.com.investlife.ui.account.detail.StockSuggestionUiModel
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.DEFAULT_PRIVACY_MASK
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.LocalDatePickerDialog
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.SettingSwitchRow
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.ThousandsSeparatorVisualTransformation
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun AccountPledgeTab(
    state: PledgeTabState,
    pledgeableHoldings: List<PledgeableHoldingOption>,
    stockDirectory: List<StockSuggestionUiModel>,
    isPrivacyMode: Boolean,
    onSaveLoan: (
        existingLoanId: Long?,
        lender: String,
        loanType: PledgeLoanType,
        annualRatePercent: BigDecimal,
        warningRatio: BigDecimal,
        callRatio: BigDecimal,
        startDate: LocalDate,
        maturityDate: LocalDate?,
        note: String,
        initialCollateral: PledgeCollateral?,
        initialDrawAmount: BigDecimal?,
        initialDrawAffectsCash: Boolean,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit,
    onDeleteLoan: (Long) -> Unit,
    onSetLoanStatus: (PledgeLoan, PledgeLoanStatus) -> Unit,
    onAddEvent: (
        loanId: Long,
        type: PledgeLoanEventType,
        amount: BigDecimal,
        date: LocalDate,
        affectsAccountCash: Boolean,
        note: String,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit,
    onDeleteEvent: (Long) -> Unit,
    onAddCollateral: (
        loanId: Long,
        stockSymbol: String,
        stockName: String,
        shares: BigDecimal,
        source: PledgeCollateralSource,
        pledgedDate: LocalDate,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit,
    onReleaseCollateral: (PledgeCollateral) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = InvestLifeTheme.spacing
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    var selectedLoanId by remember { mutableStateOf<Long?>(null) }
    var editingLoan by remember { mutableStateOf<PledgeLoan?>(null) }

    val selectedLoanModel = state.loans.firstOrNull { it.summary.loan.id == selectedLoanId }

    val totalDebt = state.totalOutstandingPrincipal.add(state.marginLoanOutstanding)
    val leverageRatioPercent = if (state.investedCapital > BigDecimal.ZERO) {
        totalDebt.multiply(FinancialConstants.HUNDRED)
            .divide(state.investedCapital, 2, RoundingMode.HALF_UP)
    } else {
        BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = spacing.screenHorizontal,
            vertical = spacing.elementSpacing,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
    ) {
        item(key = "pledge_summary", contentType = "PledgeSummary") {
            MetricCard(
                title = stringResource(R.string.tab_pledge),
                featured = true,
                headerTrailing = {
                    val ratio = state.overallMaintenanceRatioPercent
                    val badgeText = ratio?.let { "${it.toPlainString()}%" }
                        ?: stringResource(R.string.pledge_ratio_placeholder)
                    ProfitLossBadge(
                        text = badgeText,
                        tone = state.overallRiskLevel.toBadgeTone(),
                        isMasked = false,
                    )
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.pledge_total_outstanding),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = state.totalOutstandingPrincipal,
                            style = InvestLifeTheme.financialTypography.primaryAsset,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            text = stringResource(R.string.pledge_total_collateral_mv),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = state.totalCollateralMarketValue,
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
                    Text(
                        text = stringResource(R.string.pledge_cumulative_interest_fee),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = state.cumulativeInterestAndFees,
                        style = InvestLifeTheme.financialTypography.listValue,
                        isMasked = isPrivacyMode,
                        prefix = "NT$ ",
                    )
                }

                HorizontalDivider(color = colors.cardBorder)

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
                        text = "${stringResource(R.string.pledge_leverage_ratio)} ${leverageRatioPercent.toPlainString()}%",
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
                            amount = state.totalOutstandingPrincipal,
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

        if (state.loans.isEmpty()) {
            item(key = "pledge_empty", contentType = "EmptyState") {
                MetricCard(title = stringResource(R.string.pledge_empty_title)) {
                    Text(
                        text = stringResource(R.string.pledge_empty_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            }
        } else {
            items(
                items = state.loans,
                key = { item -> "pledge_loan_${item.summary.loan.id}" },
                contentType = { "PledgeLoanCard" },
            ) { item ->
                val summary = item.summary
                val loan = summary.loan
                val ratePct = loan.annualRate.multiply(FinancialConstants.HUNDRED).setScale(2, RoundingMode.HALF_UP)

                Surface(
                    onClick = { selectedLoanId = loan.id },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(spacing.cardCornerRadius),
                    color = colors.cardBackground,
                    border = BorderStroke(1.dp, colors.cardBorder),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(spacing.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = loan.lender,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${loan.loanType.localizedLabel()} · ${ratePct.toPlainString()}%",
                                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                                    color = colors.textSecondary,
                                )
                                if (summary.missingQuoteSymbols.isNotEmpty()) {
                                    Text(
                                        text = stringResource(
                                            R.string.pledge_missing_quotes_subtitle,
                                            summary.missingQuoteSymbols.joinToString("、"),
                                        ),
                                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                                        color = colors.warning,
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val days = summary.daysToMaturity
                                if (loan.status == PledgeLoanStatus.ACTIVE && days != null && days <= 7L) {
                                    ProfitLossBadge(
                                        text = stringResource(
                                            if (days < 0L) R.string.pledge_overdue_badge else R.string.pledge_maturing_soon_badge,
                                        ),
                                        tone = if (days < 0L) BadgeTone.DANGER else BadgeTone.WARNING,
                                        isMasked = false,
                                    )
                                }
                                ProfitLossBadge(
                                    text = if (loan.status == PledgeLoanStatus.ACTIVE) {
                                        summary.maintenanceRatioPercent?.let { "${it.toPlainString()}%" }
                                            ?: stringResource(R.string.pledge_ratio_placeholder)
                                    } else {
                                        stringResource(R.string.pledge_status_closed)
                                    },
                                    tone = if (loan.status == PledgeLoanStatus.ACTIVE) {
                                        summary.riskLevel.toBadgeTone()
                                    } else {
                                        BadgeTone.FLAT
                                    },
                                    isMasked = false,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(
                                    text = stringResource(R.string.pledge_total_outstanding),
                                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                                    color = colors.textSecondary,
                                )
                                PrivacyMaskableText(
                                    amount = summary.outstandingPrincipal,
                                    style = InvestLifeTheme.financialTypography.cardMetric,
                                    isMasked = isPrivacyMode,
                                    prefix = "NT$ ",
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = stringResource(R.string.pledge_total_collateral_mv),
                                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                                    color = colors.textSecondary,
                                )
                                PrivacyMaskableText(
                                    amount = summary.collateralMarketValue,
                                    style = InvestLifeTheme.financialTypography.cardMetric,
                                    isMasked = isPrivacyMode,
                                    prefix = "NT$ ",
                                )
                            }
                        }

                        if (summary.collateralValuations.isNotEmpty()) {
                            val noQuoteLabel = stringResource(R.string.pledge_no_quote)
                            val collateralText = summary.collateralValuations.map { v ->
                                val quoteNote = if (!v.hasQuote) "($noQuoteLabel)" else ""
                                val sharesStr = if (isPrivacyMode) SHORT_PRIVACY_MASK else v.adjustedShares.stripTrailingZeros().toPlainString()
                                stringResource(
                                    R.string.pledge_collateral_summary_item_format,
                                    v.collateral.stockSymbol,
                                    sharesStr,
                                    quoteNote,
                                )
                            }.joinToString("、")
                            Text(
                                text = collateralText,
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Text(
                            text = loan.maturityDate?.let {
                                "${stringResource(R.string.pledge_maturity_date_label)}：${it.format(dateFormatter)}"
                            } ?: stringResource(R.string.pledge_maturity_none),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textMuted,
                        )
                    }
                }
            }
        }

        item(key = "pledge_bottom_spacer", contentType = "Spacer") {
            Spacer(modifier = Modifier.height(72.dp))
        }
    }

    if (selectedLoanModel != null) {
        PledgeLoanDetailBottomSheet(
            model = selectedLoanModel,
            pledgeableHoldings = pledgeableHoldings,
            stockDirectory = stockDirectory,
            isPrivacyMode = isPrivacyMode,
            onDismissRequest = { selectedLoanId = null },
            onEditLoan = {
                editingLoan = selectedLoanModel.summary.loan
                selectedLoanId = null
            },
            onSetStatus = { status ->
                onSetLoanStatus(selectedLoanModel.summary.loan, status)
            },
            onDeleteLoan = {
                val idToDelete = selectedLoanModel.summary.loan.id
                selectedLoanId = null
                onDeleteLoan(idToDelete)
            },
            onAddEvent = onAddEvent,
            onDeleteEvent = onDeleteEvent,
            onAddCollateral = onAddCollateral,
            onReleaseCollateral = onReleaseCollateral,
        )
    }

    if (editingLoan != null) {
        val target = editingLoan!!
        PledgeLoanEditorBottomSheet(
            initialLoan = target,
            pledgeableHoldings = pledgeableHoldings,
            stockDirectory = stockDirectory,
            onDismissRequest = { editingLoan = null },
            onSaveLoan = { lender, type, ratePct, warnRatio, callRatio, startDate, maturityDate, note, initCol, initDraw, affectsCash, onSuccess, onComplete ->
                onSaveLoan(
                    target.id,
                    lender,
                    type,
                    ratePct,
                    warnRatio,
                    callRatio,
                    startDate,
                    maturityDate,
                    note,
                    initCol,
                    initDraw,
                    affectsCash,
                    onSuccess,
                    onComplete,
                )
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PledgeLoanDetailBottomSheet(
    model: PledgeLoanUiModel,
    pledgeableHoldings: List<PledgeableHoldingOption>,
    stockDirectory: List<StockSuggestionUiModel>,
    isPrivacyMode: Boolean,
    onDismissRequest: () -> Unit,
    onEditLoan: () -> Unit,
    onSetStatus: (PledgeLoanStatus) -> Unit,
    onDeleteLoan: () -> Unit,
    onAddEvent: (Long, PledgeLoanEventType, BigDecimal, LocalDate, Boolean, String, () -> Unit, () -> Unit) -> Unit,
    onDeleteEvent: (Long) -> Unit,
    onAddCollateral: (Long, String, String, BigDecimal, PledgeCollateralSource, LocalDate, () -> Unit, () -> Unit) -> Unit,
    onReleaseCollateral: (PledgeCollateral) -> Unit,
) {
    val summary = model.summary
    val loan = summary.loan
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var collateralPendingRelease by remember { mutableStateOf<PledgeCollateral?>(null) }
    var eventPendingDelete by remember { mutableStateOf<PledgeLoanEvent?>(null) }
    var showAddEventForm by remember { mutableStateOf(false) }
    var showAddCollateralForm by remember { mutableStateOf(false) }

    // 新增事件表單狀態
    var eventType by remember { mutableStateOf(PledgeLoanEventType.DRAW) }
    var eventAmountInput by remember { mutableStateOf("") }
    var eventDate by remember { mutableStateOf(LocalDate.now()) }
    var eventAffectsCash by remember { mutableStateOf(true) }
    var eventNote by remember { mutableStateOf("") }
    var showEventDatePicker by remember { mutableStateOf(false) }
    var isSubmittingEvent by remember { mutableStateOf(false) }

    // 新增擔保品表單狀態
    var colSource by remember { mutableStateOf(PledgeCollateralSource.ACCOUNT_INVENTORY) }
    var colQuery by remember { mutableStateOf("") }
    var colSymbol by remember { mutableStateOf(pledgeableHoldings.firstOrNull()?.stockSymbol.orEmpty()) }
    var colName by remember { mutableStateOf(pledgeableHoldings.firstOrNull()?.stockName.orEmpty()) }
    var colSharesInput by remember { mutableStateOf("") }
    var colDate by remember { mutableStateOf(LocalDate.now()) }
    var showColDatePicker by remember { mutableStateOf(false) }
    var isSubmittingCol by remember { mutableStateOf(false) }

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = loan.lender,
        subtitle = "${loan.loanType.localizedLabel()} · ${
            if (loan.status == PledgeLoanStatus.ACTIVE) {
                stringResource(R.string.pledge_status_active)
            } else {
                stringResource(R.string.pledge_status_closed)
            }
        }",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onEditLoan,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.Edit, contentDescription = null)
                Text(" ${stringResource(R.string.pledge_edit_action)}")
            }
            OutlinedButton(
                onClick = {
                    val next = if (loan.status == PledgeLoanStatus.ACTIVE) {
                        PledgeLoanStatus.CLOSED
                    } else {
                        PledgeLoanStatus.ACTIVE
                    }
                    onSetStatus(next)
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = if (loan.status == PledgeLoanStatus.ACTIVE) {
                        stringResource(R.string.pledge_close_loan)
                    } else {
                        stringResource(R.string.pledge_reopen_loan)
                    },
                )
            }
            IconButton(onClick = { showDeleteConfirm = true }) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.pledge_delete_loan),
                    tint = colors.danger,
                )
            }
        }

        MetricCard(title = stringResource(R.string.pledge_overall_ratio)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.pledge_total_outstanding),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = summary.outstandingPrincipal,
                        style = InvestLifeTheme.financialTypography.cardMetric,
                        isMasked = isPrivacyMode,
                        prefix = "NT$ ",
                    )
                }
                ProfitLossBadge(
                    text = summary.maintenanceRatioPercent?.let { "${it.toPlainString()}%" }
                        ?: stringResource(R.string.pledge_ratio_placeholder),
                    tone = summary.riskLevel.toBadgeTone(),
                    isMasked = false,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${stringResource(R.string.pledge_warning_ratio_label)} ${loan.warningRatio.toPlainString()}%",
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                Text(
                    text = "${stringResource(R.string.pledge_call_ratio_label)} ${loan.callRatio.toPlainString()}%",
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
            }
        }

        // 擔保品區塊（注意：AppBottomSheet 內禁放 LazyColumn，改用 Column + forEach）
        MetricCard(
            title = stringResource(R.string.pledge_collateral_section),
            headerTrailing = {
                TextButton(onClick = { showAddCollateralForm = !showAddCollateralForm }) {
                    Text(stringResource(R.string.pledge_add_collateral))
                }
            },
        ) {
            if (summary.collaterals.isEmpty()) {
                Text(
                    text = stringResource(R.string.pledge_collaterals_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                val valById = summary.collateralValuations.associateBy { it.collateral.id }
                summary.collaterals.forEach { col ->
                    val valuation = valById[col.id]
                    val isReleased = col.releasedDate != null
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${col.stockSymbol} ${col.stockName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textPrimary,
                                )
                                ProfitLossBadge(
                                    text = if (col.source == PledgeCollateralSource.ACCOUNT_INVENTORY) {
                                        stringResource(R.string.pledge_collateral_source_inventory)
                                    } else {
                                        stringResource(R.string.pledge_collateral_source_external)
                                    },
                                    tone = BadgeTone.FLAT,
                                    isMasked = false,
                                )
                                if (isReleased) {
                                    ProfitLossBadge(
                                        text = stringResource(R.string.pledge_released_badge),
                                        tone = BadgeTone.FLAT,
                                        isMasked = false,
                                    )
                                }
                            }
                            val displayShares = valuation?.adjustedShares ?: col.shares
                            FinancialText(
                                text = if (isPrivacyMode) {
                                    stringResource(R.string.pledge_collateral_shares_format, SHORT_PRIVACY_MASK)
                                } else {
                                    stringResource(
                                        R.string.pledge_collateral_shares_format,
                                        displayShares.stripTrailingZeros().toPlainString(),
                                    ) +
                                        when {
                                            isReleased -> stringResource(
                                                R.string.pledge_collateral_released_date_format,
                                                col.releasedDate?.format(dateFormatter).orEmpty(),
                                            )
                                            valuation != null && !valuation.hasQuote -> " · ${stringResource(R.string.pledge_no_quote)}"
                                            valuation != null -> stringResource(
                                                R.string.pledge_collateral_market_value_format,
                                                valuation.marketValue.toPlainString(),
                                            )
                                            else -> ""
                                        }
                                },
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                        }
                        if (!isReleased) {
                            TextButton(onClick = { collateralPendingRelease = col }) {
                                Text(stringResource(R.string.pledge_release_collateral))
                            }
                        }
                    }
                    HorizontalDivider(color = colors.cardBorder)
                }
            }

            if (showAddCollateralForm) {
                CollateralSelectorFields(
                    source = colSource,
                    onSourceChange = { src ->
                        colSource = src
                        if (src == PledgeCollateralSource.ACCOUNT_INVENTORY) {
                            val first = pledgeableHoldings.firstOrNull()
                            colSymbol = first?.stockSymbol.orEmpty()
                            colName = first?.stockName.orEmpty()
                        } else {
                            colSymbol = ""
                            colName = ""
                        }
                    },
                    pledgeableHoldings = pledgeableHoldings,
                    stockDirectory = stockDirectory,
                    query = colQuery,
                    onQueryChange = { colQuery = it },
                    selectedSymbol = colSymbol,
                    selectedName = colName,
                    onSelectStock = { sym, name ->
                        colSymbol = sym
                        colName = name
                    },
                    sharesInput = colSharesInput,
                    onSharesChange = { colSharesInput = it },
                    date = colDate,
                    onOpenDatePicker = { showColDatePicker = true },
                    dateFormatter = dateFormatter,
                )

                val parsedShares = parsePositiveIntShares(colSharesInput)
                val selectedOption = pledgeableHoldings.firstOrNull {
                    it.stockSymbol.equals(colSymbol, ignoreCase = true)
                }
                val sharesWithinCap = colSource != PledgeCollateralSource.ACCOUNT_INVENTORY ||
                    (selectedOption != null && parsedShares != null && parsedShares <= selectedOption.pledgeableShares)
                val symbolValid = colSymbol.trim().isNotEmpty()
                val formValid = symbolValid && parsedShares != null && sharesWithinCap

                Button(
                    onClick = {
                        val shares = parsedShares ?: return@Button
                        if (isSubmittingCol) return@Button
                        isSubmittingCol = true
                        onAddCollateral(
                            loan.id,
                            colSymbol,
                            colName,
                            shares,
                            colSource,
                            colDate,
                            {
                                colSharesInput = ""
                                showAddCollateralForm = false
                            },
                            { isSubmittingCol = false },
                        )
                    },
                    enabled = formValid && !isSubmittingCol,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(stringResource(R.string.pledge_submit_collateral))
                }
            }
        }

        // 事件明細與新增事件
        MetricCard(
            title = stringResource(R.string.pledge_events_history),
            headerTrailing = {
                TextButton(onClick = { showAddEventForm = !showAddEventForm }) {
                    Text(stringResource(R.string.pledge_add_event))
                }
            },
        ) {
            if (showAddEventForm) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(PledgeLoanEventType.entries, key = { it.name }) { type ->
                        FilterChip(
                            selected = eventType == type,
                            onClick = { eventType = type },
                            label = { Text(type.localizedLabel()) },
                        )
                    }
                }
                val focusManager = LocalFocusManager.current
                val keyboardController = LocalSoftwareKeyboardController.current
                val amountTransformation = remember { ThousandsSeparatorVisualTransformation() }
                val parsedAmt = parsePositiveDecimal(eventAmountInput)
                OutlinedTextField(
                    value = eventAmountInput,
                    onValueChange = { eventAmountInput = it },
                    label = { Text(stringResource(R.string.pledge_amount_label)) },
                    singleLine = true,
                    visualTransformation = amountTransformation,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Next,
                    ),
                    isError = eventAmountInput.isNotBlank() && parsedAmt == null,
                    supportingText = if (eventAmountInput.isNotBlank() && parsedAmt == null) {
                        { Text(stringResource(R.string.pledge_error_positive_number)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { showEventDatePicker = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                        Text(" ${eventDate.format(dateFormatter)}")
                    }
                    OutlinedTextField(
                        value = eventNote,
                        onValueChange = { eventNote = it },
                        label = { Text(stringResource(R.string.pledge_note_label)) },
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
                SettingSwitchRow(
                    title = stringResource(R.string.pledge_affects_cash_label),
                    checked = eventAffectsCash,
                    onCheckedChange = { eventAffectsCash = it },
                )
                Button(
                    onClick = {
                        val amt = parsedAmt ?: return@Button
                        if (isSubmittingEvent) return@Button
                        isSubmittingEvent = true
                        onAddEvent(
                            loan.id,
                            eventType,
                            amt,
                            eventDate,
                            eventAffectsCash,
                            eventNote,
                            {
                                eventAmountInput = ""
                                eventNote = ""
                                showAddEventForm = false
                            },
                            { isSubmittingEvent = false },
                        )
                    },
                    enabled = parsedAmt != null && !isSubmittingEvent,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(stringResource(R.string.pledge_submit_event))
                }
                HorizontalDivider(color = colors.cardBorder)
            }

            if (model.events.isEmpty()) {
                Text(
                    text = stringResource(R.string.pledge_events_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                model.events.forEach { ev ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${ev.type.localizedLabel()} · ${ev.date.format(dateFormatter)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                            )
                            val cashLinkedLabel = if (ev.affectsAccountCash) {
                                stringResource(R.string.pledge_affects_cash_yes)
                            } else {
                                stringResource(R.string.pledge_affects_cash_no)
                            }
                            val meta = buildList {
                                add(cashLinkedLabel)
                                if (ev.note.isNotBlank()) add(ev.note)
                            }.joinToString(" · ")
                            Text(
                                text = meta,
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PrivacyMaskableText(
                                amount = ev.amount,
                                style = InvestLifeTheme.financialTypography.listValue,
                                isMasked = isPrivacyMode,
                                prefix = "NT$ ",
                            )
                            IconButton(onClick = { eventPendingDelete = ev }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.pledge_delete_event_desc),
                                    tint = colors.danger,
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = colors.cardBorder)
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.pledge_delete_confirm_title)) },
            text = { Text(stringResource(R.string.pledge_delete_confirm_msg)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteLoan()
                    },
                ) {
                    Text(stringResource(R.string.pledge_delete_loan), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    collateralPendingRelease?.let { target ->
        val displayShares = summary.collateralValuations
            .firstOrNull { it.collateral.id == target.id }
            ?.adjustedShares ?: target.shares
        val sharesDisplay = if (isPrivacyMode) {
            SHORT_PRIVACY_MASK
        } else {
            displayShares.stripTrailingZeros().toPlainString()
        }
        AlertDialog(
            onDismissRequest = { collateralPendingRelease = null },
            title = { Text(stringResource(R.string.pledge_release_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.pledge_release_confirm_msg,
                        "${target.stockSymbol} ${target.stockName}".trim(),
                        sharesDisplay,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onReleaseCollateral(target)
                        collateralPendingRelease = null
                    },
                ) {
                    Text(stringResource(R.string.pledge_release_collateral), color = colors.warning)
                }
            },
            dismissButton = {
                TextButton(onClick = { collateralPendingRelease = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    eventPendingDelete?.let { target ->
        val amountDisplay = if (isPrivacyMode) {
            DEFAULT_PRIVACY_MASK
        } else {
            target.amount.formatFinancial(prefix = "NT$ ")
        }
        AlertDialog(
            onDismissRequest = { eventPendingDelete = null },
            title = { Text(stringResource(R.string.pledge_delete_event_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.pledge_delete_event_confirm_msg,
                        target.date.format(dateFormatter),
                        target.type.localizedLabel(),
                        amountDisplay,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteEvent(target.id)
                        eventPendingDelete = null
                    },
                ) {
                    Text(stringResource(R.string.common_confirm_delete), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { eventPendingDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (showEventDatePicker) {
        LocalDatePickerDialog(
            initialDate = eventDate,
            onDismiss = { showEventDatePicker = false },
            onConfirm = {
                eventDate = it
                showEventDatePicker = false
            },
        )
    }

    if (showColDatePicker) {
        LocalDatePickerDialog(
            initialDate = colDate,
            onDismiss = { showColDatePicker = false },
            onConfirm = {
                colDate = it
                showColDatePicker = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PledgeLoanEditorBottomSheet(
    initialLoan: PledgeLoan?,
    pledgeableHoldings: List<PledgeableHoldingOption>,
    stockDirectory: List<StockSuggestionUiModel>,
    onDismissRequest: () -> Unit,
    onSaveLoan: (
        lender: String,
        loanType: PledgeLoanType,
        annualRatePercent: BigDecimal,
        warningRatio: BigDecimal,
        callRatio: BigDecimal,
        startDate: LocalDate,
        maturityDate: LocalDate?,
        note: String,
        initialCollateral: PledgeCollateral?,
        initialDrawAmount: BigDecimal?,
        initialDrawAffectsCash: Boolean,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit,
) {
    val isEdit = initialLoan != null
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    var lender by remember(initialLoan?.id) { mutableStateOf(initialLoan?.lender.orEmpty()) }
    var loanType by remember(initialLoan?.id) {
        mutableStateOf(initialLoan?.loanType ?: PledgeLoanType.BROKER_UNRESTRICTED)
    }
    var ratePctInput by remember(initialLoan?.id) {
        mutableStateOf(
            initialLoan?.annualRate?.multiply(FinancialConstants.HUNDRED)?.stripTrailingZeros()?.toPlainString()
                ?: "2.25",
        )
    }
    var warningRatioInput by remember(initialLoan?.id) {
        mutableStateOf(initialLoan?.warningRatio?.stripTrailingZeros()?.toPlainString() ?: "150")
    }
    var callRatioInput by remember(initialLoan?.id) {
        mutableStateOf(initialLoan?.callRatio?.stripTrailingZeros()?.toPlainString() ?: "130")
    }
    var startDate by remember(initialLoan?.id) { mutableStateOf(initialLoan?.startDate ?: LocalDate.now()) }
    var maturityDate by remember(initialLoan?.id) { mutableStateOf(initialLoan?.maturityDate) }
    var note by remember(initialLoan?.id) { mutableStateOf(initialLoan?.note.orEmpty()) }

    // 僅新增模式提供初始擔保品與初始撥款
    var colSource by remember { mutableStateOf(PledgeCollateralSource.ACCOUNT_INVENTORY) }
    var colQuery by remember { mutableStateOf("") }
    var colSymbol by remember {
        mutableStateOf(pledgeableHoldings.firstOrNull()?.stockSymbol.orEmpty())
    }
    var colName by remember {
        mutableStateOf(pledgeableHoldings.firstOrNull()?.stockName.orEmpty())
    }
    var colSharesInput by remember { mutableStateOf("") }
    var initialDrawInput by remember { mutableStateOf("") }
    var initialDrawAffectsCash by remember { mutableStateOf(true) }

    var showStartDatePicker by remember { mutableStateOf(false) }
    var showMaturityDatePicker by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }

    val parsedRate = parseNonNegativeDecimal(ratePctInput)
    val parsedWarning = parsePositiveDecimal(warningRatioInput)
    val parsedCall = parsePositiveDecimal(callRatioInput)
    val ratioRelationValid = parsedWarning != null && parsedCall != null && parsedCall < parsedWarning
    val parsedInitColShares = if (colSharesInput.isBlank()) null else parsePositiveIntShares(colSharesInput)
    val selectedInitHolding = pledgeableHoldings.firstOrNull {
        it.stockSymbol.equals(colSymbol, ignoreCase = true)
    }
    val colSharesWithinCap = colSharesInput.isBlank() ||
        colSource != PledgeCollateralSource.ACCOUNT_INVENTORY ||
        (selectedInitHolding != null && parsedInitColShares != null && parsedInitColShares <= selectedInitHolding.pledgeableShares)
    val colSharesError = colSharesInput.isNotBlank() && (parsedInitColShares == null || !colSharesWithinCap)
    val parsedInitDraw = if (initialDrawInput.isBlank()) null else parsePositiveDecimal(initialDrawInput)
    val initDrawError = initialDrawInput.isNotBlank() && parsedInitDraw == null

    val formValid = lender.trim().isNotEmpty() &&
        parsedRate != null &&
        ratioRelationValid &&
        !colSharesError &&
        !initDrawError &&
        (colSharesInput.isBlank() || colSymbol.trim().isNotEmpty())

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val amountTransformation = remember { ThousandsSeparatorVisualTransformation() }

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = if (isEdit) {
            stringResource(R.string.pledge_edit_loan)
        } else {
            stringResource(R.string.pledge_add_loan)
        },
        subtitle = stringResource(R.string.pledge_editor_subtitle),
    ) {
        OutlinedTextField(
            value = lender,
            onValueChange = { lender = it },
            label = { Text(stringResource(R.string.pledge_lender_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = stringResource(R.string.pledge_loan_type_label),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(PledgeLoanType.entries, key = { it.name }) { type ->
                FilterChip(
                    selected = loanType == type,
                    onClick = { loanType = type },
                    label = { Text(type.localizedLabel()) },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = ratePctInput,
                onValueChange = { ratePctInput = it },
                label = { Text(stringResource(R.string.pledge_rate_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = ratePctInput.isNotBlank() && parsedRate == null,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = warningRatioInput,
                onValueChange = { warningRatioInput = it },
                label = { Text(stringResource(R.string.pledge_warning_ratio_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = !ratioRelationValid,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = callRatioInput,
                onValueChange = { callRatioInput = it },
                label = { Text(stringResource(R.string.pledge_call_ratio_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = !ratioRelationValid,
                modifier = Modifier.weight(1f),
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
                Text(" ${startDate.format(dateFormatter)}")
            }
            OutlinedButton(
                onClick = { showMaturityDatePicker = true },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                Text(" ${maturityDate?.format(dateFormatter) ?: stringResource(R.string.pledge_maturity_none)}")
            }
            if (maturityDate != null) {
                TextButton(onClick = { maturityDate = null }) {
                    Text(stringResource(R.string.common_clear))
                }
            }
        }

        if (!isEdit) {
            HorizontalDivider(color = colors.cardBorder)
            Text(
                text = stringResource(R.string.pledge_initial_collateral_optional),
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
            )
            CollateralSelectorFields(
                source = colSource,
                onSourceChange = { src ->
                    colSource = src
                    if (src == PledgeCollateralSource.ACCOUNT_INVENTORY) {
                        val first = pledgeableHoldings.firstOrNull()
                        colSymbol = first?.stockSymbol.orEmpty()
                        colName = first?.stockName.orEmpty()
                    } else {
                        colSymbol = ""
                        colName = ""
                    }
                },
                pledgeableHoldings = pledgeableHoldings,
                stockDirectory = stockDirectory,
                query = colQuery,
                onQueryChange = { colQuery = it },
                selectedSymbol = colSymbol,
                selectedName = colName,
                onSelectStock = { sym, name ->
                    colSymbol = sym
                    colName = name
                },
                sharesInput = colSharesInput,
                onSharesChange = { colSharesInput = it },
                date = startDate,
                onOpenDatePicker = { showStartDatePicker = true },
                dateFormatter = dateFormatter,
                showDateButton = false,
                sharesImeAction = ImeAction.Next,
            )

            OutlinedTextField(
                value = initialDrawInput,
                onValueChange = { initialDrawInput = it },
                label = { Text(stringResource(R.string.pledge_initial_draw_label)) },
                singleLine = true,
                visualTransformation = amountTransformation,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                isError = initDrawError,
                modifier = Modifier.fillMaxWidth(),
            )
            if (parsedInitDraw != null) {
                SettingSwitchRow(
                    title = stringResource(R.string.pledge_affects_cash_label),
                    checked = initialDrawAffectsCash,
                    onCheckedChange = { initialDrawAffectsCash = it },
                )
            }
        }

        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text(stringResource(R.string.pledge_note_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = {
                if (isSubmitting) return@Button
                val rate = parsedRate ?: return@Button
                val warn = parsedWarning ?: return@Button
                val call = parsedCall ?: return@Button
                val initCol = parsedInitColShares?.let { shares ->
                    PledgeCollateral(
                        loanId = 0L,
                        stockSymbol = colSymbol.trim().uppercase(),
                        stockName = colName.trim().ifBlank { colSymbol.trim().uppercase() },
                        shares = shares,
                        source = colSource,
                        pledgedDate = startDate,
                    )
                }
                isSubmitting = true
                onSaveLoan(
                    lender,
                    loanType,
                    rate,
                    warn,
                    call,
                    startDate,
                    maturityDate,
                    note,
                    initCol,
                    parsedInitDraw,
                    initialDrawAffectsCash,
                    onDismissRequest,
                    { isSubmitting = false },
                )
            },
            enabled = formValid && !isSubmitting,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(stringResource(R.string.pledge_save_button))
        }
    }

    if (showStartDatePicker) {
        LocalDatePickerDialog(
            initialDate = startDate,
            onDismiss = { showStartDatePicker = false },
            onConfirm = {
                startDate = it
                showStartDatePicker = false
            },
        )
    }
    if (showMaturityDatePicker) {
        LocalDatePickerDialog(
            initialDate = maturityDate ?: startDate.plusYears(1),
            onDismiss = { showMaturityDatePicker = false },
            onConfirm = {
                maturityDate = it
                showMaturityDatePicker = false
            },
        )
    }
}

@Composable
private fun CollateralSelectorFields(
    source: PledgeCollateralSource,
    onSourceChange: (PledgeCollateralSource) -> Unit,
    pledgeableHoldings: List<PledgeableHoldingOption>,
    stockDirectory: List<StockSuggestionUiModel>,
    query: String,
    onQueryChange: (String) -> Unit,
    selectedSymbol: String,
    selectedName: String,
    onSelectStock: (String, String) -> Unit,
    sharesInput: String,
    onSharesChange: (String) -> Unit,
    date: LocalDate,
    onOpenDatePicker: () -> Unit,
    dateFormatter: DateTimeFormatter,
    showDateButton: Boolean = true,
    sharesImeAction: ImeAction = ImeAction.Done,
) {
    val colors = InvestLifeTheme.colors
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "pledge_source_inventory") {
            FilterChip(
                selected = source == PledgeCollateralSource.ACCOUNT_INVENTORY,
                onClick = { onSourceChange(PledgeCollateralSource.ACCOUNT_INVENTORY) },
                label = { Text(stringResource(R.string.pledge_collateral_source_inventory)) },
            )
        }
        item(key = "pledge_source_external") {
            FilterChip(
                selected = source == PledgeCollateralSource.EXTERNAL,
                onClick = { onSourceChange(PledgeCollateralSource.EXTERNAL) },
                label = { Text(stringResource(R.string.pledge_collateral_source_external)) },
            )
        }
    }

    if (source == PledgeCollateralSource.ACCOUNT_INVENTORY) {
        if (pledgeableHoldings.isEmpty()) {
            Text(
                text = stringResource(R.string.pledge_no_inventory_collateral),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(
                    items = pledgeableHoldings,
                    key = { index, h -> "pledge_holding_${h.stockSymbol}_$index" },
                ) { _, h ->
                    val available = h.pledgeableShares
                    FilterChip(
                        selected = selectedSymbol.equals(h.stockSymbol, ignoreCase = true),
                        onClick = { onSelectStock(h.stockSymbol, h.stockName) },
                        label = {
                            Text(
                                stringResource(
                                    R.string.pledge_holding_option_format,
                                    h.stockSymbol,
                                    h.stockName,
                                    available.stripTrailingZeros().toPlainString(),
                                ),
                            )
                        },
                    )
                }
            }
        }
    } else {
        OutlinedTextField(
            value = query,
            onValueChange = { input ->
                onQueryChange(input)
                val trimmed = input.trim().uppercase()
                val exact = stockDirectory.firstOrNull { it.symbol.equals(trimmed, ignoreCase = true) }
                if (exact != null) {
                    onSelectStock(exact.symbol, exact.name)
                } else {
                    onSelectStock(trimmed, selectedName)
                }
            },
            label = { Text(stringResource(R.string.pledge_symbol_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                imeAction = ImeAction.Next,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        val suggestions = remember(query, stockDirectory) {
            val q = query.trim().uppercase()
            if (q.isEmpty()) emptyList()
            else stockDirectory.filter {
                it.symbol.contains(q, ignoreCase = true) || it.name.contains(q, ignoreCase = true)
            }.take(5)
        }
        if (suggestions.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(suggestions, key = { "pledge_sug_${it.symbol}" }) { sug ->
                    FilterChip(
                        selected = selectedSymbol.equals(sug.symbol, ignoreCase = true),
                        onClick = {
                            onQueryChange(sug.symbol)
                            onSelectStock(sug.symbol, sug.name)
                        },
                        label = { Text("${sug.symbol} ${sug.name}") },
                    )
                }
            }
        }
        OutlinedTextField(
            value = selectedName,
            onValueChange = { onSelectStock(selectedSymbol, it) },
            label = { Text(stringResource(R.string.pledge_name_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
    }

    val selectedHolding = pledgeableHoldings.firstOrNull { it.stockSymbol.equals(selectedSymbol, ignoreCase = true) }
    val maxPledgeable = selectedHolding?.pledgeableShares
    val parsedShares = parsePositiveIntShares(sharesInput)
    val sharesError = sharesInput.isNotBlank() && (
        parsedShares == null ||
            (source == PledgeCollateralSource.ACCOUNT_INVENTORY && maxPledgeable != null && parsedShares > maxPledgeable)
        )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = sharesInput,
            onValueChange = onSharesChange,
            label = { Text(stringResource(R.string.pledge_shares_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = sharesImeAction,
            ),
            keyboardActions = if (sharesImeAction == ImeAction.Done) {
                KeyboardActions(
                    onDone = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                    },
                )
            } else {
                KeyboardActions.Default
            },
            isError = sharesError,
            supportingText = if (sharesError) {
                { Text(stringResource(R.string.pledge_collateral_shares_error)) }
            } else {
                null
            },
            modifier = Modifier.weight(1f),
        )
        if (showDateButton) {
            OutlinedButton(
                onClick = onOpenDatePicker,
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                Text(" ${date.format(dateFormatter)}")
            }
        }
    }
}

@Composable
private fun PledgeLoanType.localizedLabel(): String = when (this) {
    PledgeLoanType.BROKER_UNRESTRICTED -> stringResource(R.string.pledge_loan_type_broker)
    PledgeLoanType.BANK_PLEDGE -> stringResource(R.string.pledge_loan_type_bank)
    PledgeLoanType.OTHER -> stringResource(R.string.pledge_loan_type_other)
}

@Composable
private fun PledgeLoanEventType.localizedLabel(): String = when (this) {
    PledgeLoanEventType.DRAW -> stringResource(R.string.pledge_event_draw)
    PledgeLoanEventType.REPAY -> stringResource(R.string.pledge_event_repay)
    PledgeLoanEventType.INTEREST -> stringResource(R.string.pledge_event_interest)
    PledgeLoanEventType.FEE -> stringResource(R.string.pledge_event_fee)
}

fun PledgeRiskLevel.toBadgeTone(): BadgeTone = when (this) {
    PledgeRiskLevel.SAFE -> BadgeTone.SAFE
    PledgeRiskLevel.WARNING -> BadgeTone.WARNING
    PledgeRiskLevel.CALL -> BadgeTone.DANGER
}

private fun parsePositiveIntShares(raw: String): BigDecimal? {
    val parsed = raw.toDecimalInputOrNull() ?: return null
    return parsed.takeIf { it > BigDecimal.ZERO && it.stripTrailingZeros().scale() <= 0 }
}

private fun parsePositiveDecimal(raw: String): BigDecimal? {
    val parsed = raw.toDecimalInputOrNull() ?: return null
    return parsed.takeIf { it > BigDecimal.ZERO }
}

private fun parseNonNegativeDecimal(raw: String): BigDecimal? {
    val parsed = raw.toDecimalInputOrNull() ?: return null
    return parsed.takeIf { it >= BigDecimal.ZERO }
}
