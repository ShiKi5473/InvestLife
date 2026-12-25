package tw.com.investlife.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.ui.account.detail.AccountDetailTab
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatPrice
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.format.DateTimeFormatter

/** 首頁最近交易：合併在同一張卡片，點列開啟該帳戶對應的分頁。 */
@Composable
internal fun RecentTransactionsCard(
    transactions: List<RecentTransactionUiModel>,
    onOpenTransaction: (RecentTransactionUiModel) -> Unit,
) {
    MetricCard(title = stringResource(R.string.home_recent_tx_header)) {
        Column {
            transactions.forEachIndexed { index, tx ->
                if (index > 0) HorizontalDivider(color = InvestLifeTheme.colors.cardBorder)
                RecentTransactionRow(tx = tx, onClick = { onOpenTransaction(tx) })
            }
        }
    }
}

internal val TradeType.accountDetailTab: AccountDetailTab
    get() = when (this) {
        TradeType.STOCK_DIVIDEND -> AccountDetailTab.DIVIDEND
        TradeType.SELL_CASH, TradeType.SELL_MARGIN, TradeType.BUY_SHORT -> AccountDetailTab.REALIZED
        else -> AccountDetailTab.INVENTORY
    }

@Composable
private fun RecentTransactionRow(tx: RecentTransactionUiModel, onClick: () -> Unit) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "${tx.stockSymbol} ${tx.stockName}",
                style = InvestLifeTheme.financialTypography.listValue,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${tx.date.format(dateFormatter)} · ${tx.accountName}",
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = tx.tradeType.toDisplayLabel(),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = if (tx.tradeType.isBuySide) colors.profit else colors.loss,
                )
                PrivacyMaskableText(
                    amount = tx.netAmount,
                    style = InvestLifeTheme.financialTypography.listValue,
                )
            }
            PrivacyMaskableText(
                text = stringResource(
                    R.string.home_recent_tx_detail_format,
                    tx.shares.formatPrice(),
                    tx.price.formatPrice(),
                ),
                maskText = SHORT_PRIVACY_MASK,
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        }
    }
}
