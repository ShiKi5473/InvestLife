package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.ui.account.detail.FundsTabState
import tw.com.investlife.ui.account.detail.MarginMaintenanceUiModel
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.InlineLabeledAmount
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.RecordActions
import tw.com.investlife.ui.components.RecordRow
import tw.com.investlife.ui.components.RecordRowGap
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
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
    var expandedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val sectionModifier = Modifier.padding(bottom = spacing.elementSpacing - RecordRowGap)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = spacing.screenHorizontal,
            vertical = spacing.compactSpacing,
        ),
        verticalArrangement = Arrangement.spacedBy(RecordRowGap),
    ) {
        item(key = "funds_summary", contentType = "FundsSummary") {
            FundsSummaryCard(state, isPrivacyMode, onOpenPledgeTab, sectionModifier)
        }

        state.marginMaintenance?.let { margin ->
            item(key = "funds_margin_maintenance", contentType = "MarginMaintenance") {
                MarginMaintenanceCard(margin, isPrivacyMode, sectionModifier)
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
            itemsIndexed(
                items = state.items,
                key = { _, cf -> "cashflow_${cf.id}" },
                contentType = { _, _ -> "CashFlowRow" },
            ) { index, cf ->
                val isDeposit = cf.type == CashFlowType.ADD_CAPITAL || cf.type == CashFlowType.REPLENISH
                RecordRow(
                    title = cf.type.toDisplayLabel(),
                    supporting = listOf(cf.date.format(dateFormatter), cf.note)
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    index = index,
                    count = state.items.size,
                    isExpanded = expandedId == cf.id,
                    onClick = { expandedId = if (expandedId == cf.id) null else cf.id },
                    details = {
                        RecordActions(onDelete = { cashFlowPendingDelete = cf })
                    },
                ) {
                    PrivacyMaskableText(
                        amount = if (isDeposit) cf.amount else cf.amount.negate(),
                        style = InvestLifeTheme.financialTypography.listValue,
                        isMasked = isPrivacyMode,
                        showPlusSign = true,
                        color = if (isDeposit) colors.brandAccent else colors.warning,
                    )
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
                    if (isPrivacyMode) SHORT_PRIVACY_MASK else target.amount.formatFinancial(),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FundsSummaryCard(
    state: FundsTabState,
    isPrivacyMode: Boolean,
    onOpenPledgeTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    MetricCard(
        title = stringResource(R.string.funds_cash_balance),
        modifier = modifier,
        featured = true,
    ) {
        PrivacyMaskableText(
            amount = state.cashBalance,
            style = InvestLifeTheme.financialTypography.primaryAsset,
            isMasked = isPrivacyMode,
            prefix = "NT$ ",
        )
        MetricGrid(
            isMasked = isPrivacyMode,
            items = buildList {
                add(GridMetric(stringResource(R.string.pledge_own_capital), state.investedCapital))
                add(GridMetric(stringResource(R.string.funds_withdrawable_profit), state.withdrawableProfit))
                if (state.totalWithdrawn.signum() > 0) {
                    add(GridMetric(stringResource(R.string.funds_total_withdrawn), state.totalWithdrawn))
                }
                if (state.totalDeposited.compareTo(state.investedCapital) != 0) {
                    add(GridMetric(stringResource(R.string.funds_total_deposited), state.totalDeposited))
                }
            },
        )
        if (state.pledgeLoanOutstanding.signum() > 0 || state.marginLoanOutstanding.signum() > 0) {
            HorizontalDivider(color = colors.cardBorder)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        onClickLabel = stringResource(R.string.pledge_funds_source_tap_hint),
                        onClick = onOpenPledgeTab,
                    )
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (state.pledgeLoanOutstanding.signum() > 0) {
                        InlineLabeledAmount(
                            label = stringResource(R.string.tab_pledge),
                            amount = state.pledgeLoanOutstanding,
                            isMasked = isPrivacyMode,
                        )
                    }
                    if (state.marginLoanOutstanding.signum() > 0) {
                        InlineLabeledAmount(
                            label = stringResource(R.string.pledge_margin_loan),
                            amount = state.marginLoanOutstanding,
                            isMasked = isPrivacyMode,
                        )
                    }
                }
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.textSecondary)
            }
        }
    }
}

@Composable
private fun MarginMaintenanceCard(
    margin: MarginMaintenanceUiModel,
    isPrivacyMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    MetricCard(
        title = stringResource(R.string.margin_maintenance_card_title),
        modifier = modifier,
        headerTrailing = {
            ProfitLossBadge(
                text = margin.maintenanceRatioPercent
                    ?.let { "${it.formatFinancial(scale = 2)}%" }
                    ?: stringResource(R.string.pledge_ratio_placeholder),
                tone = margin.riskLevel.toBadgeTone(),
                isMasked = false,
            )
        },
    ) {
        MetricGrid(
            columns = 2,
            isMasked = isPrivacyMode,
            items = buildList {
                add(GridMetric(stringResource(R.string.margin_maintenance_collateral_mv), margin.marginCollateralMarketValue))
                add(GridMetric(stringResource(R.string.margin_maintenance_loan_outstanding), margin.marginLoanOutstanding))
                if (margin.shortCollateralReceivable.signum() > 0 || margin.shortMarketValueForMaintenance.signum() > 0) {
                    add(GridMetric(stringResource(R.string.margin_maintenance_short_collateral), margin.shortCollateralReceivable))
                    add(GridMetric(stringResource(R.string.margin_maintenance_short_mv), margin.shortMarketValueForMaintenance))
                }
            },
        )
        Text(
            text = stringResource(
                R.string.margin_maintenance_thresholds_format,
                margin.warningRatioPercent.formatFinancial(),
                margin.callRatioPercent.formatFinancial(),
            ),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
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

@Composable
private fun CashFlowType.toDisplayLabel(): String = when (this) {
    CashFlowType.ADD_CAPITAL -> stringResource(R.string.funds_type_add_capital)
    CashFlowType.REPLENISH -> stringResource(R.string.funds_type_replenish)
    CashFlowType.WITHDRAW_PROFIT -> stringResource(R.string.funds_type_withdraw_profit)
    CashFlowType.WITHDRAW_CAPITAL -> stringResource(R.string.funds_type_withdraw_capital)
}
