package tw.com.investlife.ui.analytics

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.Instant
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * 分析頁頂端的回補進度橫幅：整體進度、目前階段；點擊切到庫存損益分頁看各檔明細。
 */
@Composable
internal fun HistoryBackfillBanner(
    state: HistoryBackfillUiState,
    onOpenDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val typography = InvestLifeTheme.financialTypography
    val fraction = state.overallFraction
    val accent = phaseColor(state)

    Surface(
        onClick = onOpenDetail,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = colors.cardBackground,
        border = BorderStroke(1.dp, colors.cardBorder),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = phaseIcon(state),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.backfill_banner_title),
                    style = typography.listValue,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (fraction != null) {
                    Text(
                        text = stringResource(R.string.backfill_banner_percent, (fraction * 100).roundToInt()),
                        style = typography.listValue,
                        color = accent,
                    )
                }
            }
            BackfillProgressBar(state = state, fraction = fraction)
            Text(
                text = phaseText(state) + "　" + stringResource(R.string.backfill_banner_open_detail),
                style = typography.secondaryLabel,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 每日市值紀錄卡片內的詳細進度：階段、本次下載佇列與剩餘時間、各股票月份進度條。
 */
@Composable
internal fun HistoryBackfillProgressPanel(state: HistoryBackfillUiState) {
    val colors = InvestLifeTheme.colors
    val typography = InvestLifeTheme.financialTypography
    val fraction = state.overallFraction

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = phaseIcon(state),
                contentDescription = null,
                tint = phaseColor(state),
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = phaseText(state),
                style = typography.secondaryLabel,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            if (fraction != null) {
                Text(
                    text = stringResource(R.string.backfill_banner_percent, (fraction * 100).roundToInt()),
                    style = typography.listValue,
                    color = phaseColor(state),
                )
            }
        }
        BackfillProgressBar(state = state, fraction = fraction)

        if (state.phase == HistoryBackfillPhase.DOWNLOADING && state.totalMonths > 0) {
            val eta = state.etaSeconds
            val etaText = when {
                eta == null -> ""
                eta >= 60 -> "　" + stringResource(R.string.backfill_eta_minutes, ((eta + 59) / 60).toInt())
                else -> "　" + stringResource(R.string.backfill_eta_seconds, eta.toInt())
            }
            Text(
                text = stringResource(R.string.backfill_queue_progress, state.fetchedMonths, state.totalMonths) + etaText,
                style = typography.secondaryLabel,
                color = colors.textSecondary,
            )
        }

        state.symbolProgress.forEach { item ->
            SymbolProgressRow(item = item, isCurrent = item.symbol == state.currentSymbol)
        }
    }
}

@Composable
private fun SymbolProgressRow(item: SymbolBackfillProgress, isCurrent: Boolean) {
    val colors = InvestLifeTheme.colors
    val typography = InvestLifeTheme.financialTypography
    val fraction = if (item.totalMonths > 0) item.doneMonths.toFloat() / item.totalMonths else 0f
    val complete = item.totalMonths > 0 && item.doneMonths >= item.totalMonths
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = "${item.symbol} ${item.doneMonths}/${item.totalMonths}"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = item.symbol,
            style = typography.secondaryLabel,
            color = if (isCurrent) colors.brandAccent else colors.textPrimary,
            modifier = Modifier.width(64.dp),
        )
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.weight(1f),
            color = if (complete) colors.safe else colors.brandAccent,
            trackColor = colors.cardBorder,
        )
        Text(
            text = stringResource(R.string.backfill_symbol_progress, item.doneMonths, item.totalMonths),
            style = typography.secondaryLabel,
            color = colors.textSecondary,
            modifier = Modifier.width(72.dp),
        )
    }
}

@Composable
private fun BackfillProgressBar(state: HistoryBackfillUiState, fraction: Float?) {
    val colors = InvestLifeTheme.colors
    when {
        state.phase == HistoryBackfillPhase.REBUILDING ||
            (state.phase == HistoryBackfillPhase.QUEUED && fraction == null) ->
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = phaseColor(state),
                trackColor = colors.cardBorder,
            )
        fraction != null ->
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
                color = phaseColor(state),
                trackColor = colors.cardBorder,
            )
    }
}

@Composable
private fun phaseText(state: HistoryBackfillUiState): String {
    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm") }
    return when (state.phase) {
        HistoryBackfillPhase.IDLE -> ""
        HistoryBackfillPhase.QUEUED -> stringResource(R.string.backfill_phase_queued)
        HistoryBackfillPhase.DOWNLOADING -> {
            val symbol = state.currentSymbol
            val month = state.currentMonth
            if (symbol != null && month != null) {
                stringResource(R.string.backfill_phase_downloading, symbol, monthText(month))
            } else {
                stringResource(R.string.backfill_phase_downloading_generic)
            }
        }
        HistoryBackfillPhase.REBUILDING -> stringResource(R.string.backfill_phase_rebuilding)
        HistoryBackfillPhase.WAITING_RETRY -> {
            val time = state.nextRunAtMillis?.let { millis ->
                Instant.ofEpochMilli(millis).atZone(TAIPEI_ZONE).format(timeFormatter)
            }
            when {
                !state.waitingBecauseBlocked && time != null ->
                    stringResource(R.string.backfill_phase_waiting_budget, time)
                time != null -> stringResource(R.string.backfill_phase_waiting, state.attempt, time)
                else -> stringResource(R.string.backfill_phase_waiting_unknown, state.attempt)
            }
        }
        HistoryBackfillPhase.FAILED -> stringResource(R.string.backfill_phase_failed)
    }
}

@Composable
private fun monthText(month: YearMonth): String =
    stringResource(R.string.backfill_month_format, month.year, month.monthValue)

@Composable
private fun phaseColor(state: HistoryBackfillUiState) = when (state.phase) {
    HistoryBackfillPhase.FAILED -> InvestLifeTheme.colors.danger
    HistoryBackfillPhase.WAITING_RETRY -> InvestLifeTheme.colors.warning
    else -> InvestLifeTheme.colors.brandAccent
}

private fun phaseIcon(state: HistoryBackfillUiState): ImageVector = when (state.phase) {
    HistoryBackfillPhase.FAILED -> Icons.Rounded.ErrorOutline
    HistoryBackfillPhase.WAITING_RETRY, HistoryBackfillPhase.QUEUED -> Icons.Rounded.Schedule
    else -> Icons.Rounded.CloudDownload
}

private val previewState = HistoryBackfillUiState(
    phase = HistoryBackfillPhase.DOWNLOADING,
    fetchedMonths = 23,
    totalMonths = 84,
    currentSymbol = "00675L",
    currentMonth = YearMonth.of(2025, 9),
    symbolProgress = listOf(
        SymbolBackfillProgress("0050", 18, 18),
        SymbolBackfillProgress("00631L", 5, 30),
        SymbolBackfillProgress("00670L", 0, 19),
        SymbolBackfillProgress("00675L", 0, 13),
        SymbolBackfillProgress("00685L", 0, 7),
    ),
    etaSeconds = 214,
)

@Preview(name = "Backfill progress - Dark", showBackground = true, backgroundColor = 0xFF0B0B0D)
@Composable
private fun HistoryBackfillProgressDarkPreview() {
    InvestLifeTheme(darkTheme = true) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(12.dp)) {
            HistoryBackfillBanner(state = previewState, onOpenDetail = {})
            HistoryBackfillProgressPanel(state = previewState)
        }
    }
}

@Preview(name = "Backfill progress - Light", showBackground = true)
@Composable
private fun HistoryBackfillProgressLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(12.dp)) {
            HistoryBackfillBanner(
                state = previewState.copy(phase = HistoryBackfillPhase.WAITING_RETRY, attempt = 1),
                onOpenDetail = {},
            )
            HistoryBackfillProgressPanel(state = previewState)
        }
    }
}
