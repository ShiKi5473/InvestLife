package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.ui.account.detail.TradeDetailUiModel
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.home.toDisplayLabel
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.format.DateTimeFormatter

private val DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd")

/** 單筆交易的完整內容；可以刪除時再多一步確認，不能刪除時說明原因。 */
@Composable
internal fun TradeDetailDialog(
    detail: TradeDetailUiModel,
    isPrivacyMode: Boolean,
    onEdit: () -> Unit = {},
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val transaction = detail.transaction
    var isConfirmingDelete by rememberSaveable(transaction.id) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isConfirmingDelete) {
                    stringResource(R.string.trade_delete_confirm_title)
                } else {
                    "${transaction.stockSymbol} ${transaction.stockName}".trim()
                },
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "${transaction.date.format(DATE_FORMAT)}  ${transaction.tradeType.toDisplayLabel()}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (isConfirmingDelete) {
                    Text(
                        text = stringResource(
                            if (transaction.isClosing) R.string.trade_delete_close_msg else R.string.trade_delete_open_msg,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    MetricGrid(items = transaction.detailMetrics(), columns = 2, isMasked = isPrivacyMode)
                    if (transaction.note.isNotBlank()) {
                        Text(text = transaction.note, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (transaction.tradeType == TradeType.STOCK_DIVIDEND) {
                        Text(
                            text = stringResource(R.string.trade_edit_stock_dividend_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    detail.deleteBlocker?.let {
                        Text(text = it, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
            }
        },
        confirmButton = {
            if (isConfirmingDelete) {
                TextButton(onClick = onDelete) {
                    Text(stringResource(R.string.common_confirm_delete), color = colors.danger)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (transaction.tradeType != TradeType.STOCK_DIVIDEND) {
                        TextButton(onClick = onEdit) {
                            Text(stringResource(R.string.trade_edit_action))
                        }
                    }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_action_close)) }
                }
            }
        },
        dismissButton = {
            if (isConfirmingDelete) {
                TextButton(onClick = { isConfirmingDelete = false }) { Text(stringResource(R.string.common_cancel)) }
            } else if (detail.deleteBlocker == null) {
                TextButton(onClick = { isConfirmingDelete = true }) {
                    Text(stringResource(R.string.common_delete), color = colors.danger)
                }
            }
        },
    )
}

/** 庫存批次與沖銷明細的一列；點一下看該筆交易 */
@Composable
internal fun TradeDetailRow(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClickLabel = stringResource(R.string.trade_detail_open_action), onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = InvestLifeTheme.colors.textSecondary,
        )
    }
}

/** 金額為 0 的費用不列出 */
@Composable
private fun Transaction.detailMetrics(): List<GridMetric> = buildList {
    add(GridMetric(stringResource(R.string.calculator_shares_label), shares))
    add(GridMetric(stringResource(R.string.trade_detail_price_label), price, scale = 2))
    if (fee.signum() != 0) add(GridMetric(stringResource(R.string.realized_fee_total_label), fee))
    if (tax.signum() != 0) add(GridMetric(stringResource(R.string.realized_tax_total_label), tax))
    if (borrowFee.signum() != 0) add(GridMetric(stringResource(R.string.trade_detail_borrow_fee_label), borrowFee))
    if (interest.signum() != 0) add(GridMetric(stringResource(R.string.trade_detail_interest_label), interest))
    if (signedCashFlow.signum() != 0) {
        add(GridMetric(stringResource(R.string.trade_detail_settlement_label), signedCashFlow.abs()))
    }
}
