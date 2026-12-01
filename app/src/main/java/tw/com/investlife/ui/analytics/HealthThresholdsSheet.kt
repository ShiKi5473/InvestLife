package tw.com.investlife.ui.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull

/**
 * 投資健檢門檻編輯面板：每項門檻一列（留意／高風險），儲存前以 [DiagnosticThresholds.isValid] 驗證。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HealthThresholdsSheet(
    current: DiagnosticThresholds,
    onDismissRequest: () -> Unit,
    onSave: (DiagnosticThresholds) -> Unit,
    onReset: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val focusManager = LocalFocusManager.current

    var singleWarning by rememberSaveable { mutableStateOf(current.singleStockWarningPercent.toPlainString()) }
    var singleDanger by rememberSaveable { mutableStateOf(current.singleStockDangerPercent.toPlainString()) }
    var top3Warning by rememberSaveable { mutableStateOf(current.top3WarningPercent.toPlainString()) }
    var leverageWarning by rememberSaveable { mutableStateOf(current.leverageWarningPercent.toPlainString()) }
    var leverageDanger by rememberSaveable { mutableStateOf(current.leverageDangerPercent.toPlainString()) }
    var stressWarning by rememberSaveable { mutableStateOf(current.pledgeStressWarningDropPercent.toPlainString()) }
    var stressDanger by rememberSaveable { mutableStateOf(current.pledgeStressDangerDropPercent.toPlainString()) }
    var incomeWarning by rememberSaveable { mutableStateOf(current.incomeCoverageWarningRatio.toPlainString()) }
    var incomeDanger by rememberSaveable { mutableStateOf(current.incomeCoverageDangerRatio.toPlainString()) }
    var drawdownWarning by rememberSaveable { mutableStateOf(current.drawdownWarningPercent.toPlainString()) }
    var drawdownDanger by rememberSaveable { mutableStateOf(current.drawdownDangerPercent.toPlainString()) }

    val parsed: DiagnosticThresholds? = run {
        val values = listOf(
            singleWarning, singleDanger, top3Warning, leverageWarning, leverageDanger,
            stressWarning, stressDanger, incomeWarning, incomeDanger, drawdownWarning, drawdownDanger,
        ).map { it.toDecimalInputOrNull() }
        if (values.any { it == null }) {
            null
        } else {
            val v = values.map { it!! }
            DiagnosticThresholds(
                singleStockWarningPercent = v[0],
                singleStockDangerPercent = v[1],
                top3WarningPercent = v[2],
                leverageWarningPercent = v[3],
                leverageDangerPercent = v[4],
                pledgeStressWarningDropPercent = v[5],
                pledgeStressDangerDropPercent = v[6],
                incomeCoverageWarningRatio = v[7],
                incomeCoverageDangerRatio = v[8],
                drawdownWarningPercent = v[9],
                drawdownDangerPercent = v[10],
            ).takeIf { it.isValid() }
        }
    }

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.health_thresholds_title),
        subtitle = stringResource(R.string.health_thresholds_subtitle),
    ) {
        ThresholdPairRow(
            label = stringResource(R.string.health_thresholds_single_stock),
            warning = singleWarning,
            onWarningChange = { singleWarning = it },
            danger = singleDanger,
            onDangerChange = { singleDanger = it },
        )
        ThresholdPairRow(
            label = stringResource(R.string.health_thresholds_top3),
            warning = top3Warning,
            onWarningChange = { top3Warning = it },
            danger = null,
            onDangerChange = {},
        )
        ThresholdPairRow(
            label = stringResource(R.string.health_thresholds_leverage),
            warning = leverageWarning,
            onWarningChange = { leverageWarning = it },
            danger = leverageDanger,
            onDangerChange = { leverageDanger = it },
        )
        ThresholdPairRow(
            label = stringResource(R.string.health_thresholds_pledge_stress),
            warning = stressWarning,
            onWarningChange = { stressWarning = it },
            danger = stressDanger,
            onDangerChange = { stressDanger = it },
        )
        ThresholdPairRow(
            label = stringResource(R.string.health_thresholds_income_coverage),
            warning = incomeWarning,
            onWarningChange = { incomeWarning = it },
            danger = incomeDanger,
            onDangerChange = { incomeDanger = it },
        )
        ThresholdPairRow(
            label = stringResource(R.string.health_thresholds_drawdown),
            warning = drawdownWarning,
            onWarningChange = { drawdownWarning = it },
            danger = drawdownDanger,
            onDangerChange = { drawdownDanger = it },
            isLast = true,
            onDone = { focusManager.clearFocus() },
        )

        if (parsed == null) {
            Text(
                text = stringResource(R.string.health_thresholds_invalid),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.danger,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = onReset,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.health_thresholds_reset))
            }
            Button(
                onClick = { parsed?.let(onSave) },
                enabled = parsed != null,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.health_thresholds_save))
            }
        }
    }
}

@Composable
private fun ThresholdPairRow(
    label: String,
    warning: String,
    onWarningChange: (String) -> Unit,
    danger: String?,
    onDangerChange: (String) -> Unit,
    isLast: Boolean = false,
    onDone: () -> Unit = {},
) {
    val colors = InvestLifeTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ThresholdField(
                label = stringResource(R.string.health_thresholds_warning_label),
                value = warning,
                onValueChange = onWarningChange,
                imeAction = if (isLast && danger == null) ImeAction.Done else ImeAction.Next,
                onDone = onDone,
                modifier = Modifier.weight(1f),
            )
            if (danger != null) {
                ThresholdField(
                    label = stringResource(R.string.health_thresholds_danger_label),
                    value = danger,
                    onValueChange = onDangerChange,
                    imeAction = if (isLast) ImeAction.Done else ImeAction.Next,
                    onDone = onDone,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ThresholdField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    imeAction: ImeAction,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isError = value.toDecimalInputOrNull()?.let { it.signum() <= 0 } ?: true
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Decimal,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier,
    )
}
