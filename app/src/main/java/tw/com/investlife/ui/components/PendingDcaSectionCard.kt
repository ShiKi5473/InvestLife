package tw.com.investlife.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.usecase.PendingDcaItem
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.format.DateTimeFormatter

/**
 * 首頁與帳戶庫存頁共用的「今日定期定額待確認」卡片。
 */
@Composable
fun PendingDcaSectionCard(
    items: List<PendingDcaItem>,
    showAccountName: Boolean,
    isPrivacyMode: Boolean,
    onConfirm: (PendingDcaItem) -> Unit,
    onSkip: (PendingDcaItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    MetricCard(
        title = stringResource(R.string.recurring_pending_card_title, items.size),
        modifier = modifier,
        featured = true,
    ) {
        items.forEachIndexed { idx, item ->
            if (idx > 0) HorizontalDivider(color = colors.cardBorder)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = buildString {
                            if (showAccountName) {
                                append(item.accountName)
                                append(" · ")
                            }
                            append(item.stockSymbol)
                            if (item.stockName.isNotBlank()) {
                                append(" ")
                                append(item.stockName)
                            }
                        },
                        style = InvestLifeTheme.financialTypography.listValue,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = item.scheduledFor.format(dateFormatter),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                }

                val sharesText = if (isPrivacyMode) {
                    SHORT_PRIVACY_MASK
                } else {
                    item.draft.shares?.stripTrailingZeros()?.toPlainString()
                        ?: stringResource(R.string.recurring_pending_no_shares)
                }
                val priceText = if (isPrivacyMode) {
                    SHORT_PRIVACY_MASK
                } else {
                    item.draft.price?.formatFinancial(scale = 2)
                        ?: stringResource(R.string.recurring_pending_no_price)
                }
                val budgetSuffix = item.budgetAmount?.let { budget ->
                    if (isPrivacyMode) {
                        " · " + stringResource(R.string.recurring_pending_budget_format, SHORT_PRIVACY_MASK)
                    } else {
                        " · " + stringResource(R.string.recurring_pending_budget_format, budget.formatFinancial())
                    }
                }.orEmpty()
                Text(
                    text = stringResource(R.string.recurring_pending_detail_format, sharesText, priceText) + budgetSuffix,
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { onSkip(item) }) {
                        Text(stringResource(R.string.recurring_pending_skip))
                    }
                    Button(onClick = { onConfirm(item) }) {
                        Text(stringResource(R.string.recurring_pending_confirm))
                    }
                }
            }
        }
    }
}
