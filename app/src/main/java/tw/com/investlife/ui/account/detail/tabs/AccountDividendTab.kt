package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.ui.account.detail.DividendTabState
import tw.com.investlife.ui.components.DEFAULT_PRIVACY_MASK
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.RecordActions
import tw.com.investlife.ui.components.RecordRow
import tw.com.investlife.ui.components.RecordRowGap
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.components.formatShares
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.time.format.DateTimeFormatter

@Composable
fun AccountDividendTab(
    state: DividendTabState,
    isPrivacyMode: Boolean,
    onEditDividend: (Dividend) -> Unit,
    onDeleteDividend: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = InvestLifeTheme.spacing
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    var dividendPendingDelete by remember { mutableStateOf<Dividend?>(null) }
    var expandedId by rememberSaveable { mutableStateOf<Long?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = spacing.screenHorizontal,
            vertical = spacing.compactSpacing,
        ),
        verticalArrangement = Arrangement.spacedBy(RecordRowGap),
    ) {
        item(key = "dividend_summary", contentType = "DividendSummary") {
            MetricCard(
                title = stringResource(R.string.dividend_net_cash),
                modifier = Modifier.padding(bottom = spacing.elementSpacing - RecordRowGap),
                featured = true,
            ) {
                PrivacyMaskableText(
                    amount = state.totalNetCash,
                    style = InvestLifeTheme.financialTypography.primaryAsset,
                    color = colors.brandAccent,
                    isMasked = isPrivacyMode,
                    prefix = "NT$ ",
                )
                if (state.totalStockShares.signum() > 0) {
                    FinancialText(
                        text = stringResource(
                            R.string.dividend_stock_total_format,
                            if (isPrivacyMode) SHORT_PRIVACY_MASK else state.totalStockShares.formatShares(),
                        ),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                }
            }
        }

        if (state.items.isEmpty()) {
            item(key = "dividend_empty", contentType = "EmptyState") {
                MetricCard(title = stringResource(R.string.dividend_empty_title)) {
                    Text(
                        text = stringResource(R.string.dividend_empty_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            }
        } else {
            itemsIndexed(
                items = state.items,
                key = { _, item -> "dividend_${item.dividend.id}" },
                contentType = { _, _ -> "DividendRow" },
            ) { index, item ->
                val dividend = item.dividend
                val isExpanded = expandedId == dividend.id
                RecordRow(
                    title = "${dividend.stockSymbol} ${dividend.stockName}".trim(),
                    supporting = stringResource(R.string.dividend_pay_date_format, dividend.payDate.format(dateFormatter)),
                    index = index,
                    count = state.items.size,
                    isExpanded = isExpanded,
                    onClick = { expandedId = if (isExpanded) null else dividend.id },
                    details = {
                        DividendDetails(
                            dividend = dividend,
                            exDateText = dividend.exDate.format(dateFormatter),
                            isPrivacyMode = isPrivacyMode,
                        )
                        RecordActions(
                            onDelete = { dividendPendingDelete = dividend },
                            onEdit = { onEditDividend(dividend) },
                        )
                    },
                ) {
                    if (dividend.netCash.signum() != 0 || item.stockSharesReceived.signum() == 0) {
                        PrivacyMaskableText(
                            amount = dividend.netCash,
                            style = InvestLifeTheme.financialTypography.listValue,
                            color = colors.brandAccent,
                            isMasked = isPrivacyMode,
                            showPlusSign = true,
                        )
                    }
                    if (item.stockSharesReceived.signum() > 0) {
                        FinancialText(
                            text = stringResource(
                                R.string.dividend_stock_received_format,
                                if (isPrivacyMode) SHORT_PRIVACY_MASK else item.stockSharesReceived.formatShares(),
                            ),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.brandAccent,
                        )
                    }
                }
            }
        }

        item(key = "dividend_bottom_spacer", contentType = "Spacer") {
            Spacer(modifier = Modifier.height(72.dp))
        }
    }

    dividendPendingDelete?.let { target ->
        val stockLabel = "${target.stockSymbol} ${target.stockName}".trim()
        val amountDisplay = if (isPrivacyMode) {
            DEFAULT_PRIVACY_MASK
        } else {
            target.netCash.formatFinancial(prefix = "NT$ ")
        }
        AlertDialog(
            onDismissRequest = { dividendPendingDelete = null },
            title = { Text(stringResource(R.string.dividend_delete_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.dividend_delete_confirm_msg,
                        stockLabel,
                        target.payDate.format(dateFormatter),
                        amountDisplay,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteDividend(target.id)
                        dividendPendingDelete = null
                    },
                ) {
                    Text(stringResource(R.string.common_confirm_delete), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { dividendPendingDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun DividendDetails(dividend: Dividend, exDateText: String, isPrivacyMode: Boolean) {
    val colors = InvestLifeTheme.colors
    HorizontalDivider(color = colors.cardBorder)
    FinancialText(
        text = stringResource(
            R.string.dividend_ex_date_held_format,
            exDateText,
            if (isPrivacyMode) SHORT_PRIVACY_MASK else dividend.heldShares.formatShares(),
        ),
        style = InvestLifeTheme.financialTypography.secondaryLabel,
        color = colors.textSecondary,
    )
    MetricGrid(
        isMasked = isPrivacyMode,
        items = buildList {
            if (dividend.cashPerShare.signum() > 0) {
                add(perShareMetric(stringResource(R.string.dividend_cash_per_share_short), dividend.cashPerShare))
            }
            if (dividend.stockPerShare.signum() > 0) {
                add(perShareMetric(stringResource(R.string.dividend_stock_per_share_short), dividend.stockPerShare))
            }
            if (dividend.nhiFee.signum() > 0) {
                add(GridMetric(stringResource(R.string.dividend_nhi_fee_label), dividend.nhiFee))
            }
            if (dividend.remittanceFee.signum() > 0) {
                add(GridMetric(stringResource(R.string.dividend_remittance_fee_short), dividend.remittanceFee))
            }
        },
    )
}

private fun perShareMetric(label: String, amount: BigDecimal) =
    GridMetric(label, amount, scale = amount.stripTrailingZeros().scale().coerceAtLeast(0))
