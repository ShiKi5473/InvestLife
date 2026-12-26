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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.usecase.PledgeLoanStatusSummary
import tw.com.investlife.ui.account.detail.PledgeTabState
import tw.com.investlife.ui.account.detail.PledgeableHoldingOption
import tw.com.investlife.ui.account.detail.StockSuggestionUiModel
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.components.formatPrice
import tw.com.investlife.ui.components.formatShares
import tw.com.investlife.ui.theme.InvestLifeTheme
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

    // 只有一筆借款時摘要與借款卡完全相同，直接把摘要指標併入借款卡
    val isSingleLoan = state.loans.size == 1
    val totals = buildList {
        if (state.loans.isNotEmpty()) {
            add(GridMetric(stringResource(R.string.pledge_cumulative_interest_fee), state.cumulativeInterestAndFees))
        }
        if (totalDebt.signum() > 0) {
            add(GridMetric(stringResource(R.string.pledge_leverage_ratio), leverageRatioPercent, isPercent = true))
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = spacing.screenHorizontal,
            vertical = spacing.elementSpacing,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
    ) {
        if (state.loans.size > 1) {
            item(key = "pledge_summary", contentType = "PledgeSummary") {
                MetricCard(
                    title = stringResource(R.string.pledge_total_outstanding),
                    featured = true,
                    headerTrailing = {
                        ProfitLossBadge(
                            text = state.overallMaintenanceRatioPercent.toRatioText(),
                            tone = state.overallRiskLevel.toBadgeTone(),
                            isMasked = false,
                        )
                    },
                ) {
                    PrivacyMaskableText(
                        amount = state.totalOutstandingPrincipal,
                        style = InvestLifeTheme.financialTypography.primaryAsset,
                        isMasked = isPrivacyMode,
                        prefix = "NT$ ",
                    )
                    MetricGrid(
                        isMasked = isPrivacyMode,
                        items = listOf(
                            GridMetric(stringResource(R.string.pledge_total_collateral_mv), state.totalCollateralMarketValue),
                        ) + totals,
                    )
                }
            }
        }

        if (state.loans.isEmpty() && state.marginLoanOutstanding.signum() > 0) {
            item(key = "margin_summary", contentType = "PledgeSummary") {
                MetricCard(title = stringResource(R.string.pledge_margin_loan), featured = true) {
                    PrivacyMaskableText(
                        amount = state.marginLoanOutstanding,
                        style = InvestLifeTheme.financialTypography.primaryAsset,
                        isMasked = isPrivacyMode,
                        prefix = "NT$ ",
                    )
                    MetricGrid(items = totals, isMasked = isPrivacyMode)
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
                PledgeLoanCard(
                    summary = item.summary,
                    isPrivacyMode = isPrivacyMode,
                    extraMetrics = if (isSingleLoan) totals else emptyList(),
                    onClick = { selectedLoanId = item.summary.loan.id },
                )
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

@Composable
private fun PledgeLoanCard(
    summary: PledgeLoanStatusSummary,
    isPrivacyMode: Boolean,
    extraMetrics: List<GridMetric>,
    onClick: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val labelStyle = InvestLifeTheme.financialTypography.secondaryLabel
    val loan = summary.loan
    val ratePercent = loan.annualRate.multiply(FinancialConstants.HUNDRED).formatPrice()
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(spacing.cardCornerRadius),
        color = colors.cardBackground,
        border = BorderStroke(1.dp, colors.cardBorder),
    ) {
        Column(
            modifier = Modifier.padding(spacing.cardPadding),
            verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        text = listOfNotNull(
                            loan.loanType.localizedLabel(),
                            "$ratePercent%",
                            loan.maturityDate?.let {
                                stringResource(R.string.pledge_maturity_date_format, it.format(dateFormatter))
                            },
                        ).joinToString(" · "),
                        style = labelStyle,
                        color = colors.textSecondary,
                    )
                }
                PledgeLoanBadges(summary)
            }
            val hasUnpaidPrincipal = summary.outstandingPrincipal.signum() > 0
            val isActive = loan.status == PledgeLoanStatus.ACTIVE
            if (isActive || hasUnpaidPrincipal) {
                PrivacyMaskableText(
                    amount = summary.outstandingPrincipal,
                    style = InvestLifeTheme.financialTypography.primaryAsset,
                    isMasked = isPrivacyMode,
                    prefix = "NT$ ",
                )
            }
            if (!isActive && hasUnpaidPrincipal) {
                Text(
                    text = stringResource(R.string.pledge_closed_with_principal),
                    style = labelStyle,
                    color = colors.warning,
                )
            }
            MetricGrid(
                isMasked = isPrivacyMode,
                items = buildList {
                    if (isActive) {
                        add(GridMetric(stringResource(R.string.pledge_total_collateral_mv), summary.collateralMarketValue))
                    }
                    addAll(extraMetrics)
                },
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (summary.missingQuoteSymbols.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.pledge_missing_quotes_subtitle,
                            summary.missingQuoteSymbols.joinToString("、"),
                        ),
                        style = labelStyle,
                        color = colors.warning,
                    )
                }
                val collateralItems = summary.collateralValuations.map { valuation ->
                    stringResource(
                        R.string.pledge_collateral_summary_item_format,
                        valuation.collateral.stockSymbol,
                        if (isPrivacyMode) SHORT_PRIVACY_MASK else valuation.adjustedShares.formatShares(),
                        if (valuation.hasQuote) "" else "（${stringResource(R.string.pledge_no_quote)}）",
                    )
                }
                if (collateralItems.isNotEmpty()) {
                    Text(
                        text = collateralItems.joinToString("、"),
                        style = labelStyle,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PledgeLoanBadges(summary: PledgeLoanStatusSummary) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (summary.loan.status != PledgeLoanStatus.ACTIVE) {
            ProfitLossBadge(
                text = stringResource(R.string.pledge_status_closed),
                tone = BadgeTone.FLAT,
                isMasked = false,
            )
            return@Row
        }
        val days = summary.daysToMaturity
        if (days != null && days <= 7L) {
            ProfitLossBadge(
                text = stringResource(if (days < 0L) R.string.pledge_overdue_badge else R.string.pledge_maturing_soon_badge),
                tone = if (days < 0L) BadgeTone.DANGER else BadgeTone.WARNING,
                isMasked = false,
            )
        }
        ProfitLossBadge(
            text = summary.maintenanceRatioPercent.toRatioText(),
            tone = summary.riskLevel.toBadgeTone(),
            isMasked = false,
        )
    }
}

@Composable
private fun BigDecimal?.toRatioText(): String =
    this?.let { "${it.formatFinancial(scale = 2)}%" } ?: stringResource(R.string.pledge_ratio_placeholder)
