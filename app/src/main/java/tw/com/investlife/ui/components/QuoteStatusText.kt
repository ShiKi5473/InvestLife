package tw.com.investlife.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import tw.com.investlife.R
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.worker.WorkScheduler
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 報價更新中／盤中報價的更新時間／收盤價所屬的交易日 [quoteDate]；尚未取得報價時不顯示。 */
@Composable
fun QuoteStatusText(isRefreshing: Boolean, updatedMillis: Long?, isIntraday: Boolean, quoteDate: LocalDate?) {
    val timeFormatter = remember { DateTimeFormatter.ofPattern("MM/dd HH:mm") }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("MM/dd") }
    val text = when {
        isRefreshing -> stringResource(R.string.quote_refreshing)
        !isIntraday && quoteDate != null ->
            stringResource(R.string.quote_updated_closing, quoteDate.format(dateFormatter))
        updatedMillis != null -> stringResource(
            if (isIntraday) R.string.quote_updated_intraday else R.string.quote_updated_closing,
            Instant.ofEpochMilli(updatedMillis).atZone(WorkScheduler.TAIPEI_ZONE).format(timeFormatter),
        )
        else -> return
    }
    Text(
        text = text,
        style = InvestLifeTheme.financialTypography.secondaryLabel,
        color = InvestLifeTheme.colors.textMuted,
    )
}
