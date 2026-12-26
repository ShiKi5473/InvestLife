package tw.com.investlife.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.math.XirrCalculator
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.components.OverflowMenu
import tw.com.investlife.ui.components.OverflowMenuItem
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme

/** 首頁帳戶卡：預設只列淨資產與三項最常看的數字，其餘指標按箭頭展開。 */
@Composable
internal fun BrokerAccountSummaryCard(
    model: AccountCardUiModel,
    isPrivacyMode: Boolean,
    onClick: () -> Unit,
    onToggleIncludeInSummary: () -> Unit,
    onEdit: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    var metricsExpanded by rememberSaveable(model.account.id) { mutableStateOf(false) }
    val metrics = model.metrics

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(spacing.cardCornerRadius),
        color = colors.cardBackground,
        border = BorderStroke(1.dp, colors.cardBorder),
    ) {
        Column(modifier = Modifier.padding(start = spacing.cardPadding, top = 4.dp, bottom = spacing.cardPadding)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = model.account.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!model.account.includeInSummary) {
                        ProfitLossBadge(
                            text = stringResource(R.string.home_excluded_badge),
                            tone = BadgeTone.FLAT,
                            isMasked = false,
                        )
                    }
                }
                IconButton(onClick = { metricsExpanded = !metricsExpanded }) {
                    Icon(
                        imageVector = if (metricsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = stringResource(
                            if (metricsExpanded) R.string.home_collapse_metrics else R.string.home_expand_metrics,
                        ),
                        tint = colors.textSecondary,
                    )
                }
                OverflowMenu(
                    contentDescription = stringResource(R.string.home_account_options_desc),
                    items = listOf(
                        OverflowMenuItem(
                            label = stringResource(
                                if (model.account.includeInSummary) {
                                    R.string.home_menu_exclude_summary
                                } else {
                                    R.string.home_menu_include_summary
                                },
                            ),
                            onClick = onToggleIncludeInSummary,
                        ),
                        OverflowMenuItem(label = stringResource(R.string.home_menu_edit_account), onClick = onEdit),
                        OverflowMenuItem(
                            label = stringResource(R.string.home_menu_delete_account),
                            isDestructive = true,
                            onClick = onRequestDelete,
                        ),
                    ),
                )
            }

            Column(
                modifier = Modifier.padding(end = spacing.cardPadding),
                verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
            ) {
                val headline = stringResource(
                    R.string.home_account_headline_desc,
                    if (isPrivacyMode) stringResource(R.string.common_hidden) else metrics.netAssetValue.formatFinancial(),
                    if (isPrivacyMode) {
                        stringResource(R.string.common_hidden)
                    } else {
                        metrics.totalReturnRatePercent.formatFinancial(scale = 2, showPlusSign = true, suffix = "%")
                    },
                )
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clearAndSetSemantics { contentDescription = headline },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    PrivacyMaskableText(
                        amount = metrics.netAssetValue,
                        style = InvestLifeTheme.financialTypography.primaryAsset,
                        isMasked = isPrivacyMode,
                        prefix = "NT$ ",
                    )
                    ProfitLossBadge(value = metrics.totalReturnRatePercent, isMasked = isPrivacyMode)
                }
                MetricGrid(
                    isMasked = isPrivacyMode,
                    items = listOf(
                        GridMetric(stringResource(R.string.home_today_pnl), model.todayPnl, trend = true),
                        GridMetric(stringResource(R.string.home_metric_unrealized_pnl), metrics.unrealizedPnl, trend = true),
                        GridMetric(stringResource(R.string.home_metric_cash_balance), metrics.cashBalance),
                    ),
                )
                AnimatedVisibility(visible = metricsExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing)) {
                        HorizontalDivider(color = colors.cardBorder)
                        MetricGrid(isMasked = isPrivacyMode, items = model.detailMetrics())
                        if (metrics.isXirrPeriodTooShort) {
                            Text(
                                text = stringResource(
                                    R.string.home_xirr_too_short_note_format,
                                    XirrCalculator.MIN_PERIOD_DAYS,
                                ),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 展開後的明細；為 0 的負債與提領不列出。 */
@Composable
private fun AccountCardUiModel.detailMetrics(): List<GridMetric> = buildList {
    add(GridMetric(stringResource(R.string.home_metric_stock_mv), metrics.stockMarketValue))
    add(GridMetric(stringResource(R.string.home_metric_invested_capital), metrics.investedCapital))
    if (metrics.totalLiabilities.signum() > 0) {
        add(GridMetric(stringResource(R.string.home_outstanding_liabilities), metrics.totalLiabilities))
    }
    add(
        GridMetric(
            label = stringResource(R.string.home_metric_xirr),
            amount = metrics.annualizedReturnXirrPercent,
            trend = true,
            isPercent = true,
        ),
    )
    add(GridMetric(stringResource(R.string.home_metric_realized_pnl), metrics.realizedPnl, trend = true))
    add(GridMetric(stringResource(R.string.home_metric_received_cash_div), metrics.receivedCashDividend))
    add(GridMetric(stringResource(R.string.home_metric_withdrawable_profit), metrics.withdrawableProfit))
    if (metrics.withdrawnProfit.signum() > 0) {
        add(GridMetric(stringResource(R.string.home_metric_withdrawn_profit), metrics.withdrawnProfit))
    }
}
