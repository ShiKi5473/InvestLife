package tw.com.investlife.ui.analytics

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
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
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.SettingSwitchRow
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal

private enum class ThresholdDirection {
    HIGHER_IS_RISKIER,
    LOWER_IS_RISKIER,
}

private data class ThresholdSpec(
    val key: String,
    @param:StringRes val titleRes: Int,
    val unit: String,
    val direction: ThresholdDirection,
    val isPercent: Boolean = false,
    val allowZeroOrNegative: Boolean = false,
    val getWarning: (DiagnosticThresholds) -> BigDecimal,
    val getDanger: ((DiagnosticThresholds) -> BigDecimal)? = null,
    val setWarning: (DiagnosticThresholds, BigDecimal) -> DiagnosticThresholds,
    val setDanger: ((DiagnosticThresholds, BigDecimal) -> DiagnosticThresholds)? = null,
) {
    fun warningKey(): String = "$key:warning"
    fun dangerKey(): String = "$key:danger"
    val hasDanger: Boolean get() = getDanger != null && setDanger != null
}

private val THRESHOLD_SPECS: List<ThresholdSpec> = listOf(
    ThresholdSpec(
        key = "single_stock",
        titleRes = R.string.health_thresholds_single_stock,
        unit = "%",
        direction = ThresholdDirection.HIGHER_IS_RISKIER,
        isPercent = true,
        getWarning = { it.singleStockWarningPercent },
        getDanger = { it.singleStockDangerPercent },
        setWarning = { t, v -> t.copy(singleStockWarningPercent = v) },
        setDanger = { t, v -> t.copy(singleStockDangerPercent = v) },
    ),
    ThresholdSpec(
        key = "top3",
        titleRes = R.string.health_thresholds_top3,
        unit = "%",
        direction = ThresholdDirection.HIGHER_IS_RISKIER,
        isPercent = true,
        getWarning = { it.top3WarningPercent },
        setWarning = { t, v -> t.copy(top3WarningPercent = v) },
    ),
    ThresholdSpec(
        key = "leverage",
        titleRes = R.string.health_thresholds_leverage,
        unit = "%",
        direction = ThresholdDirection.HIGHER_IS_RISKIER,
        getWarning = { it.leverageWarningPercent },
        getDanger = { it.leverageDangerPercent },
        setWarning = { t, v -> t.copy(leverageWarningPercent = v) },
        setDanger = { t, v -> t.copy(leverageDangerPercent = v) },
    ),
    ThresholdSpec(
        key = "pledge_stress",
        titleRes = R.string.health_thresholds_pledge_stress,
        unit = "%",
        direction = ThresholdDirection.LOWER_IS_RISKIER,
        isPercent = true,
        getWarning = { it.pledgeStressWarningDropPercent },
        getDanger = { it.pledgeStressDangerDropPercent },
        setWarning = { t, v -> t.copy(pledgeStressWarningDropPercent = v) },
        setDanger = { t, v -> t.copy(pledgeStressDangerDropPercent = v) },
    ),
    ThresholdSpec(
        key = "income_coverage",
        titleRes = R.string.health_thresholds_income_coverage,
        unit = "倍",
        direction = ThresholdDirection.LOWER_IS_RISKIER,
        getWarning = { it.incomeCoverageWarningRatio },
        getDanger = { it.incomeCoverageDangerRatio },
        setWarning = { t, v -> t.copy(incomeCoverageWarningRatio = v) },
        setDanger = { t, v -> t.copy(incomeCoverageDangerRatio = v) },
    ),
    ThresholdSpec(
        key = "drawdown",
        titleRes = R.string.health_thresholds_drawdown,
        unit = "%",
        direction = ThresholdDirection.HIGHER_IS_RISKIER,
        isPercent = true,
        getWarning = { it.drawdownWarningPercent },
        getDanger = { it.drawdownDangerPercent },
        setWarning = { t, v -> t.copy(drawdownWarningPercent = v) },
        setDanger = { t, v -> t.copy(drawdownDangerPercent = v) },
    ),
    ThresholdSpec(
        key = "exposure_multiplier",
        titleRes = R.string.health_thresholds_exposure_multiplier,
        unit = "倍",
        direction = ThresholdDirection.HIGHER_IS_RISKIER,
        getWarning = { it.exposureMultiplierWarning },
        getDanger = { it.exposureMultiplierDanger },
        setWarning = { t, v -> t.copy(exposureMultiplierWarning = v) },
        setDanger = { t, v -> t.copy(exposureMultiplierDanger = v) },
    ),
    ThresholdSpec(
        key = "sector_concentration",
        titleRes = R.string.health_thresholds_sector_concentration,
        unit = "%",
        direction = ThresholdDirection.HIGHER_IS_RISKIER,
        isPercent = true,
        getWarning = { it.sectorConcentrationWarningPercent },
        getDanger = { it.sectorConcentrationDangerPercent },
        setWarning = { t, v -> t.copy(sectorConcentrationWarningPercent = v) },
        setDanger = { t, v -> t.copy(sectorConcentrationDangerPercent = v) },
    ),
    ThresholdSpec(
        key = "overlap_exposure",
        titleRes = R.string.health_thresholds_overlap_exposure,
        unit = "%",
        direction = ThresholdDirection.HIGHER_IS_RISKIER,
        isPercent = true,
        getWarning = { it.overlapExposureWarningPercent },
        getDanger = { it.overlapExposureDangerPercent },
        setWarning = { t, v -> t.copy(overlapExposureWarningPercent = v) },
        setDanger = { t, v -> t.copy(overlapExposureDangerPercent = v) },
    ),
    ThresholdSpec(
        key = "runway",
        titleRes = R.string.health_thresholds_runway,
        unit = "月",
        direction = ThresholdDirection.LOWER_IS_RISKIER,
        getWarning = { it.runwayWarningMonths },
        getDanger = { it.runwayDangerMonths },
        setWarning = { t, v -> t.copy(runwayWarningMonths = v) },
        setDanger = { t, v -> t.copy(runwayDangerMonths = v) },
    ),
    ThresholdSpec(
        key = "negative_carry_tolerance",
        titleRes = R.string.health_thresholds_negative_carry_tolerance,
        unit = "%",
        direction = ThresholdDirection.LOWER_IS_RISKIER,
        isPercent = false,
        allowZeroOrNegative = true,
        getWarning = { it.negativeCarryTolerancePercent },
        setWarning = { t, v -> t.copy(negativeCarryTolerancePercent = v) },
    ),
    ThresholdSpec(
        key = "margin_maintenance",
        titleRes = R.string.health_thresholds_margin_maintenance,
        unit = "%",
        direction = ThresholdDirection.LOWER_IS_RISKIER,
        isPercent = false,
        getWarning = { it.marginMaintenanceWarningPercent },
        getDanger = { it.marginMaintenanceCallPercent },
        setWarning = { t, v -> t.copy(marginMaintenanceWarningPercent = v) },
        setDanger = { t, v -> t.copy(marginMaintenanceCallPercent = v) },
    ),
)

private val ThresholdInputMapSaver = Saver<Map<String, String>, List<String>>(
    save = { map -> map.entries.flatMap { listOf(it.key, it.value) } },
    restore = { flat ->
        buildMap {
            var i = 0
            while (i + 1 < flat.size) {
                put(flat[i], flat[i + 1])
                i += 2
            }
        }
    },
)

private fun buildInitialThresholdInputs(thresholds: DiagnosticThresholds): Map<String, String> =
    buildMap {
        THRESHOLD_SPECS.forEach { spec ->
            put(spec.warningKey(), spec.getWarning(thresholds).toPlainString())
            spec.getDanger?.let { getDanger ->
                put(spec.dangerKey(), getDanger(thresholds).toPlainString())
            }
        }
    }

private fun parseThresholdsFromInputs(
    base: DiagnosticThresholds,
    negativeCarryEnabled: Boolean,
    inputs: Map<String, String>,
): DiagnosticThresholds? {
    var acc = base.copy(negativeCarryEnabled = negativeCarryEnabled)
    for (spec in THRESHOLD_SPECS) {
        val warn = inputs[spec.warningKey()]?.toDecimalInputOrNull() ?: return null
        acc = spec.setWarning(acc, warn)
        val setDanger = spec.setDanger
        if (spec.hasDanger && setDanger != null) {
            val danger = inputs[spec.dangerKey()]?.toDecimalInputOrNull() ?: return null
            acc = setDanger(acc, danger)
        }
    }
    return acc.takeIf { it.isValid() }
}

private fun isFieldValidForSpec(
    spec: ThresholdSpec,
    rawValue: String,
): Boolean {
    val parsed = rawValue.toDecimalInputOrNull() ?: return false
    if (spec.allowZeroOrNegative) {
        return parsed >= NEG_HUNDRED && parsed <= FinancialConstants.HUNDRED
    }
    if (parsed.signum() <= 0) return false
    if (spec.isPercent && parsed > FinancialConstants.HUNDRED) return false
    return true
}

private val NEG_HUNDRED: BigDecimal = BigDecimal("-100")

/**
 * 投資健檢門檻編輯面板：由 [THRESHOLD_SPECS] 資料驅動，儲存前以 [DiagnosticThresholds.isValid] 驗證。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HealthThresholdsSheet(
    current: DiagnosticThresholds,
    incomeCoverageBasis: IncomeCoverageBasis = IncomeCoverageBasis.INTEREST_ONLY,
    onDismissRequest: () -> Unit,
    onSave: (DiagnosticThresholds) -> Unit,
    onSaveIncomeCoverageBasis: (IncomeCoverageBasis) -> Unit = {},
    onReset: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val focusManager = LocalFocusManager.current

    var inputs by rememberSaveable(current, stateSaver = ThresholdInputMapSaver) {
        mutableStateOf(buildInitialThresholdInputs(current))
    }
    var negativeCarryEnabled by rememberSaveable(current) {
        mutableStateOf(current.negativeCarryEnabled)
    }
    var selectedBasisName by rememberSaveable(incomeCoverageBasis) {
        mutableStateOf(incomeCoverageBasis.name)
    }
    val selectedBasis = IncomeCoverageBasis.entries.firstOrNull { it.name == selectedBasisName }
        ?: IncomeCoverageBasis.INTEREST_ONLY

    val parsed = parseThresholdsFromInputs(current, negativeCarryEnabled, inputs)

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.health_thresholds_title),
        subtitle = stringResource(R.string.health_thresholds_subtitle),
    ) {
        Text(
            text = stringResource(R.string.health_thresholds_coverage_basis_label),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = selectedBasis == IncomeCoverageBasis.INTEREST_ONLY,
                onClick = { selectedBasisName = IncomeCoverageBasis.INTEREST_ONLY.name },
                label = { Text(stringResource(R.string.health_coverage_basis_interest_only)) },
            )
            FilterChip(
                selected = selectedBasis == IncomeCoverageBasis.PRINCIPAL_AND_INTEREST,
                onClick = { selectedBasisName = IncomeCoverageBasis.PRINCIPAL_AND_INTEREST.name },
                label = { Text(stringResource(R.string.health_coverage_basis_principal_and_interest)) },
            )
        }
        SettingSwitchRow(
            title = stringResource(R.string.health_thresholds_negative_carry_enabled),
            subtitle = stringResource(R.string.health_thresholds_negative_carry_subtitle),
            checked = negativeCarryEnabled,
            onCheckedChange = { negativeCarryEnabled = it },
        )
        HorizontalDivider(color = colors.cardBorder)
        THRESHOLD_SPECS.forEachIndexed { idx, spec ->
            val warnText = inputs[spec.warningKey()].orEmpty()
            val dangerText = if (spec.hasDanger) inputs[spec.dangerKey()].orEmpty() else null
            ThresholdPairRow(
                spec = spec,
                warning = warnText,
                onWarningChange = { value -> inputs = inputs + (spec.warningKey() to value) },
                danger = dangerText,
                onDangerChange = { value -> inputs = inputs + (spec.dangerKey() to value) },
                isLast = idx == THRESHOLD_SPECS.lastIndex,
                onDone = { focusManager.clearFocus() },
            )
        }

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
                onClick = {
                    parsed?.let { validThresholds ->
                        onSaveIncomeCoverageBasis(selectedBasis)
                        onSave(validThresholds)
                    }
                },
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
    spec: ThresholdSpec,
    warning: String,
    onWarningChange: (String) -> Unit,
    danger: String?,
    onDangerChange: (String) -> Unit,
    isLast: Boolean = false,
    onDone: () -> Unit = {},
) {
    val colors = InvestLifeTheme.colors
    val warnNum = warning.toDecimalInputOrNull()
    val dangerNum = danger?.toDecimalInputOrNull()
    val pairOrderInvalid = if (warnNum != null && dangerNum != null) {
        when (spec.direction) {
            ThresholdDirection.HIGHER_IS_RISKIER -> warnNum >= dangerNum
            ThresholdDirection.LOWER_IS_RISKIER -> dangerNum >= warnNum
        }
    } else {
        false
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(spec.titleRes),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ThresholdField(
                label = stringResource(R.string.health_thresholds_warning_label),
                unit = spec.unit,
                value = warning,
                isError = !isFieldValidForSpec(spec, warning) || pairOrderInvalid,
                onValueChange = onWarningChange,
                imeAction = if (isLast && danger == null) ImeAction.Done else ImeAction.Next,
                onDone = onDone,
                allowNegative = spec.allowZeroOrNegative,
                modifier = Modifier.weight(1f),
            )
            if (danger != null) {
                ThresholdField(
                    label = stringResource(R.string.health_thresholds_danger_label),
                    unit = spec.unit,
                    value = danger,
                    isError = !isFieldValidForSpec(spec, danger) || pairOrderInvalid,
                    onValueChange = onDangerChange,
                    imeAction = if (isLast) ImeAction.Done else ImeAction.Next,
                    onDone = onDone,
                    allowNegative = spec.allowZeroOrNegative,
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
    unit: String,
    value: String,
    isError: Boolean,
    onValueChange: (String) -> Unit,
    imeAction: ImeAction,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    allowNegative: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        suffix = if (unit.isNotBlank()) {
            { Text(unit) }
        } else {
            null
        },
        singleLine = true,
        isError = isError,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (allowNegative) KeyboardType.Text else KeyboardType.Decimal,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier,
    )
}
