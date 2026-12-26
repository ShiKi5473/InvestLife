package tw.com.investlife.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.ui.theme.InvestLifeTheme

/** 連續紀錄之間的間距；清單其他項目需自行補足 [InvestLifeTheme.spacing] 的間距。 */
val RecordRowGap = 2.dp

/**
 * 多筆紀錄接成一張卡的其中一列（第一筆與最後一筆才有大圓角），可直接放在 LazyColumn 逐筆載入。
 * 平常只顯示兩行重點；有 [details] 時點一下展開明細與操作。
 */
@Composable
fun RecordRow(
    title: String,
    supporting: String,
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    isExpanded: Boolean = false,
    onClick: () -> Unit = {},
    details: (@Composable ColumnScope.() -> Unit)? = null,
    trailing: @Composable ColumnScope.() -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val shape = recordRowShape(index, count)
    val content: @Composable () -> Unit = {
        Column(modifier = Modifier.padding(horizontal = InvestLifeTheme.spacing.cardPadding, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FinancialText(
                        text = supporting,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                        // 平常一行；放大字級時換行，不截掉數字
                        maxLines = 2,
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    content = trailing,
                )
            }
            if (details != null) {
                AnimatedVisibility(visible = isExpanded) {
                    Column(
                        modifier = Modifier.padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = details,
                    )
                }
            }
        }
    }
    if (details == null) {
        Surface(modifier = modifier.fillMaxWidth(), shape = shape, color = colors.cardBackground, content = content)
    } else {
        val stateLabel = stringResource(if (isExpanded) R.string.common_expanded else R.string.common_collapsed)
        Surface(
            onClick = onClick,
            modifier = modifier
                .fillMaxWidth()
                .semantics { stateDescription = stateLabel },
            shape = shape,
            color = colors.cardBackground,
            content = content,
        )
    }
}

/** 長清單先列幾筆，按下後顯示全部。 */
@Composable
fun ShowAllButton(isShowingAll: Boolean, total: Int, onToggle: () -> Unit) {
    TextButton(onClick = onToggle) {
        Text(
            if (isShowingAll) {
                stringResource(R.string.common_show_less)
            } else {
                stringResource(R.string.common_show_all_format, total)
            },
        )
    }
}

/** 展開紀錄後的操作列。 */
@Composable
fun RecordActions(onDelete: () -> Unit, onEdit: (() -> Unit)? = null) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onDelete) {
            Text(stringResource(R.string.common_delete), color = InvestLifeTheme.colors.danger)
        }
        if (onEdit != null) {
            TextButton(onClick = onEdit) { Text(stringResource(R.string.pledge_edit_action)) }
        }
    }
}

@Composable
private fun recordRowShape(index: Int, count: Int): Shape {
    val outer = InvestLifeTheme.spacing.cardCornerRadius
    val inner = 4.dp
    val top = if (index == 0) outer else inner
    val bottom = if (index == count - 1) outer else inner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}
