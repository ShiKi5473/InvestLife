package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.usecase.TradePnlImpact
import tw.com.investlife.domain.usecase.TradeReplayPreview
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.components.formatShares
import tw.com.investlife.ui.home.toDisplayLabel
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.time.format.DateTimeFormatter

private val REPLAY_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd")

/**
 * 補登較早交易、修改或刪除交易前的影響確認視窗：
 * 列出哪些既有已實現交易的損益或利息會改變，使用者按「確認並重算」後才會寫入。
 */
@Composable
internal fun TradeReplayConfirmDialog(
    preview: TradeReplayPreview,
    isPrivacyMode: Boolean,
    isSubmitting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val target = preview.targetTransaction

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = {
            Text(
                text = stringResource(
                    when {
                        preview.isDelete -> R.string.trade_replay_delete_title
                        preview.isEdit -> R.string.trade_replay_edit_title
                        else -> R.string.trade_replay_backdated_title
                    },
                ),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "${preview.stockSymbol} ${preview.stockName}".trim(),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                FinancialText(
                    text = if (isPrivacyMode) {
                        "${target.date.format(REPLAY_DATE_FORMAT)} · ${target.tradeType.toDisplayLabel()} · $SHORT_PRIVACY_MASK"
                    } else {
                        "${target.date.format(REPLAY_DATE_FORMAT)} · ${target.tradeType.toDisplayLabel()} · ${target.shares.formatShares()} 股 @ ${target.price.stripTrailingZeros().toPlainString()}"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )

                if (preview.resetManualAllocationOnTarget) {
                    HorizontalDivider()
                    Text(
                        text = stringResource(R.string.trade_replay_manual_reset_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warning,
                    )
                }

                if (preview.baselineDiscrepancies.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        text = stringResource(R.string.trade_replay_baseline_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warning,
                    )
                    preview.baselineDiscrepancies.forEach { impact ->
                        ImpactRow(impact = impact, isPrivacyMode = isPrivacyMode)
                    }
                }

                if (preview.affectedClosings.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        text = stringResource(R.string.trade_replay_affected_header, preview.affectedClosings.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary,
                    )
                    preview.affectedClosings.forEach { impact ->
                        ImpactRow(impact = impact, isPrivacyMode = isPrivacyMode)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !isSubmitting) {
                Text(
                    text = stringResource(
                        if (preview.isDelete) R.string.trade_replay_delete_action else R.string.trade_replay_confirm_action,
                    ),
                    color = if (preview.isDelete) colors.danger else colors.brandAccent,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSubmitting) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
private fun ImpactRow(
    impact: TradePnlImpact,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    val deltaColor = when {
        impact.pnlDelta.signum() > 0 -> colors.profit
        impact.pnlDelta.signum() < 0 -> colors.loss
        else -> colors.textSecondary
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${impact.date.format(REPLAY_DATE_FORMAT)} ${impact.tradeType.toDisplayLabel()}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
            )
            FinancialText(
                text = if (isPrivacyMode) {
                    SHORT_PRIVACY_MASK
                } else {
                    val sign = if (impact.pnlDelta.signum() > 0) "+" else ""
                    "$sign${impact.pnlDelta.formatFinancial()}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (isPrivacyMode) colors.textSecondary else deltaColor,
            )
        }
        FinancialText(
            text = if (isPrivacyMode) {
                stringResource(R.string.trade_replay_impact_masked)
            } else {
                buildString {
                    append(
                        stringResource(
                            R.string.trade_replay_pnl_change_format,
                            impact.beforeRealizedPnl.formatFinancial(),
                            impact.afterRealizedPnl.formatFinancial(),
                        ),
                    )
                    if (impact.interestDelta.compareTo(BigDecimal.ZERO) != 0) {
                        append(" · ")
                        append(
                            stringResource(
                                R.string.trade_replay_interest_change_format,
                                impact.beforeInterest.formatFinancial(),
                                impact.afterInterest.formatFinancial(),
                            ),
                        )
                    }
                }
            },
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
        )
    }
}
