package tw.com.investlife.ui.analytics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.StressTestScenarioResult
import tw.com.investlife.domain.analytics.StressedMarginAccountRow
import tw.com.investlife.domain.analytics.StressedPledgeRow
import tw.com.investlife.domain.analytics.UnifiedStressTestReport
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.ui.account.detail.tabs.toBadgeTone
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.CollapsibleCard
import tw.com.investlife.ui.components.DropdownChip
import tw.com.investlife.ui.components.DropdownOption
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal

private val TARGET_RATIO_PRESETS = listOf(BigDecimal("150"), BigDecimal("160"), BigDecimal("170"), BigDecimal("180"))
private val TARGET_RATIO_MIN = BigDecimal("100")
private val TARGET_RATIO_MAX = BigDecimal("500")

/** 收合時摘要顯示的跌幅 */
private val SUMMARY_DROP = BigDecimal("20")

/**
 * 壓力測試：每列一個大盤跌幅，顯示淨資產、變動與最低維持率；點列看各筆借款，需要還款時直接列在該列下方。
 */
@Composable
internal fun StressTestCard(
    report: UnifiedStressTestReport,
    isPrivacyMode: Boolean,
    onSelectTargetRatio: (BigDecimal) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasRatios = report.scenarios.any { it.pledgeRows.isNotEmpty() || it.marginAccountRows.isNotEmpty() }
    var expandedIndex by rememberSaveable { mutableIntStateOf(-1) }
    CollapsibleCard(
        title = stringResource(R.string.stress_matrix_card_title),
        modifier = modifier,
        summary = stressSummary(report, isPrivacyMode),
    ) {
        if (hasRatios) TargetRatioSelector(report.targetMaintenanceRatioPercent, onSelectTargetRatio)
        Column(modifier = Modifier.fillMaxWidth()) {
            StressTableRow(
                cells = listOf(
                    stringResource(R.string.stress_matrix_column_drop),
                    stringResource(R.string.health_overview_nav),
                    stringResource(R.string.stress_matrix_column_change),
                    if (hasRatios) stringResource(R.string.stress_matrix_column_ratio) else null,
                ),
            )
            report.scenarios.forEachIndexed { index, scenario ->
                HorizontalDivider(color = InvestLifeTheme.colors.cardBorder)
                StressScenarioRow(
                    scenario = scenario,
                    report = report,
                    isExpanded = index == expandedIndex,
                    isPrivacyMode = isPrivacyMode,
                    onClick = { expandedIndex = if (index == expandedIndex) -1 else index },
                )
            }
        }
        StressAssumptions(report, isPrivacyMode)
    }
}

@Composable
private fun stressSummary(report: UnifiedStressTestReport, isPrivacyMode: Boolean): String? {
    val scenario = report.scenarios.firstOrNull { it.marketDropPercent.compareTo(SUMMARY_DROP) == 0 } ?: return null
    val change = scenario.navChangePercent ?: return null
    val changeText = if (isPrivacyMode) SHORT_PRIVACY_MASK else "${change.formatFinancial(scale = 1)}%"
    val ratio = scenario.lowestRatio()
    return if (ratio == null) {
        stringResource(R.string.stress_matrix_summary, SUMMARY_DROP.formatFinancial(), changeText)
    } else {
        stringResource(
            R.string.stress_matrix_summary_with_ratio,
            SUMMARY_DROP.formatFinancial(),
            changeText,
            ratio.first.formatFinancial(scale = 0),
        )
    }
}

/** 所有質押與融資帳戶中最低的維持率與其風險等級 */
private fun StressTestScenarioResult.lowestRatio(): Pair<BigDecimal, PledgeRiskLevel>? {
    val pledge = pledgeRows.mapNotNull { row -> row.maintenanceRatioPercent?.let { it to row.riskLevel } }
    val margin = marginAccountRows.mapNotNull { row -> row.maintenanceRatioPercent?.let { it to row.riskLevel } }
    return (pledge + margin).minByOrNull { it.first }
}

@Composable
private fun StressScenarioRow(
    scenario: StressTestScenarioResult,
    report: UnifiedStressTestReport,
    isExpanded: Boolean,
    isPrivacyMode: Boolean,
    onClick: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val hasRows = scenario.pledgeRows.isNotEmpty() || scenario.marginAccountRows.isNotEmpty()
    val ratio = scenario.lowestRatio()
    val stateLabel = stringResource(if (isExpanded) R.string.common_expanded else R.string.common_collapsed)
    val rowModifier = if (hasRows) {
        Modifier
            .clickable(onClick = onClick)
            .semantics { stateDescription = stateLabel }
    } else {
        Modifier
    }
    Column(
        modifier = rowModifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StressTableRow(
            cells = listOf(
                if (scenario.marketDropPercent.signum() == 0) {
                    stringResource(R.string.stress_matrix_current)
                } else {
                    "−${scenario.marketDropPercent.formatFinancial()}%"
                },
                maskedAmount(scenario.stressedNetAssetValue, isPrivacyMode),
                scenario.navChangePercent?.takeIf { it.signum() != 0 }?.let { change ->
                    if (isPrivacyMode) SHORT_PRIVACY_MASK else "${change.formatFinancial(scale = 1)}%"
                }.orEmpty(),
                if (hasRows) ratio?.let { "${it.first.formatFinancial(scale = 0)}%" } ?: "--" else null,
            ),
            isHeader = false,
            lastColor = when (ratio?.second) {
                PledgeRiskLevel.CALL -> colors.danger
                PledgeRiskLevel.WARNING -> colors.warning
                else -> colors.textPrimary
            },
        )
        val repayment = scenario.totalRequiredRepaymentToTarget
        if (repayment.signum() > 0 && scenario.marketDropPercent.signum() > 0) {
            val excludesLoans = scenario.pledgeRows.any { it.missingQuoteSymbols.isNotEmpty() } ||
                scenario.marginAccountRows.any { it.missingQuoteSymbols.isNotEmpty() }
            Text(
                text = stringResource(
                    if (excludesLoans) {
                        R.string.stress_matrix_total_repay_partial_format
                    } else {
                        R.string.stress_matrix_total_repay_format
                    },
                    maskedAmount(repayment, isPrivacyMode),
                    report.targetMaintenanceRatioPercent.formatFinancial(),
                ),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        }
        AnimatedVisibility(visible = isExpanded && hasRows) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                scenario.pledgeRows.forEach { StressedPledgeRowView(row = it, isPrivacyMode = isPrivacyMode) }
                scenario.marginAccountRows.forEach { row ->
                    StressedMarginAccountRowView(
                        row = row,
                        warningRatioPercent = report.marginWarningRatioPercent,
                        callRatioPercent = report.marginCallRatioPercent,
                        isPrivacyMode = isPrivacyMode,
                    )
                }
            }
        }
    }
}

/** 四欄：跌幅、淨資產、變動、最低維持率；沒有借款時最後一欄為 null。 */
@Composable
private fun StressTableRow(
    cells: List<String?>,
    isHeader: Boolean = true,
    lastColor: Color = Color.Unspecified,
) {
    val colors = InvestLifeTheme.colors
    val typography = InvestLifeTheme.financialTypography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = if (isHeader) 6.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        cells.forEachIndexed { index, cell ->
            if (cell == null) return@forEachIndexed
            FinancialText(
                text = cell,
                style = if (isHeader || index != 1) typography.secondaryLabel else typography.listValue,
                color = when {
                    isHeader -> colors.textSecondary
                    index == 3 -> lastColor
                    index == 1 -> colors.textPrimary
                    else -> colors.textSecondary
                },
                textAlign = if (index == 0) TextAlign.Start else TextAlign.End,
                modifier = Modifier.weight(STRESS_COLUMN_WEIGHTS[index]),
            )
        }
    }
}

private val STRESS_COLUMN_WEIGHTS = listOf(0.8f, 1.6f, 1f, 1f)

@Composable
private fun TargetRatioSelector(current: BigDecimal, onSelect: (BigDecimal) -> Unit) {
    val focusManager = LocalFocusManager.current
    var showCustom by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable(current) { mutableStateOf(current.stripTrailingZeros().toPlainString()) }
    val parsed = input.toDecimalInputOrNull()?.takeIf { it in TARGET_RATIO_MIN..TARGET_RATIO_MAX }
    val customLabel = stringResource(R.string.stress_matrix_target_custom_chip)
    val apply = {
        if (parsed != null) {
            focusManager.clearFocus()
            showCustom = false
            onSelect(parsed)
        }
    }
    DropdownChip(
        label = stringResource(R.string.stress_matrix_target_ratio_label, current.formatFinancial()),
        options = remember(customLabel) {
            TARGET_RATIO_PRESETS.map { DropdownOption<BigDecimal?>(it, "${it.toPlainString()}%") } +
                DropdownOption<BigDecimal?>(null, customLabel)
        },
        selected = TARGET_RATIO_PRESETS.firstOrNull { it.compareTo(current) == 0 },
        onSelect = { ratio ->
            showCustom = ratio == null
            if (ratio != null) onSelect(ratio)
        },
        contentDescription = stringResource(R.string.stress_matrix_target_custom_input_label),
    )
    if (showCustom) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text(stringResource(R.string.stress_matrix_target_custom_input_label)) },
                suffix = { Text("%") },
                supportingText = { Text(stringResource(R.string.stress_matrix_target_range)) },
                singleLine = true,
                isError = parsed == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { apply() }),
                modifier = Modifier.weight(1f),
            )
            Button(onClick = apply, enabled = parsed != null) {
                Text(stringResource(R.string.stress_matrix_target_apply))
            }
        }
    }
}

@Composable
private fun StressAssumptions(report: UnifiedStressTestReport, isPrivacyMode: Boolean) {
    var isShown by rememberSaveable { mutableStateOf(false) }
    if (isShown) {
        Text(
            text = listOfNotNull(
                stringResource(R.string.stress_matrix_assumptions),
                if (report.creditLoanOutstanding.signum() > 0) {
                    stringResource(
                        R.string.stress_matrix_credit_unchanged_format,
                        maskedAmount(report.creditLoanOutstanding, isPrivacyMode),
                    )
                } else {
                    null
                },
            ).joinToString("\n"),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.textSecondary,
        )
    }
    TextButton(onClick = { isShown = !isShown }) {
        Text(stringResource(if (isShown) R.string.common_show_less else R.string.stress_matrix_assumptions_title))
    }
}

@Composable
private fun StressedPledgeRowView(
    row: StressedPledgeRow,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    val ratioText = row.maintenanceRatioPercent?.let {
        stringResource(R.string.stress_matrix_ratio_text, it.formatFinancial(scale = 1))
    } ?: stringResource(R.string.pledge_ratio_placeholder)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.stress_matrix_pledge_row_label,
                    row.lender,
                    row.accountName,
                ),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            )
            ProfitLossBadge(
                text = ratioText,
                tone = row.riskLevel.toBadgeTone(),
                isMasked = false,
            )
        }
        val repay = row.requiredRepaymentToTarget
        if (row.missingQuoteSymbols.isNotEmpty()) {
            Text(
                text = stringResource(
                    R.string.stress_matrix_missing_quotes_format,
                    row.missingQuoteSymbols.joinToString("、"),
                ),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.warning,
            )
        } else if (repay != null && repay.signum() > 0) {
            val repayStr = if (isPrivacyMode) SHORT_PRIVACY_MASK else repay.formatFinancial()
            Text(
                text = stringResource(R.string.stress_matrix_repay_needed_format, repayStr),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.warning,
            )
        } else if (repay != null) {
            Text(
                text = stringResource(R.string.stress_matrix_repay_safe),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun StressedMarginAccountRowView(
    row: StressedMarginAccountRow,
    warningRatioPercent: BigDecimal,
    callRatioPercent: BigDecimal,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    val ratioText = row.maintenanceRatioPercent?.let {
        stringResource(R.string.stress_matrix_ratio_text, it.formatFinancial(scale = 1))
    } ?: stringResource(R.string.pledge_ratio_placeholder)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.stress_matrix_margin_row_label, row.accountName),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (row.needsShortCover) {
                    ProfitLossBadge(
                        text = stringResource(R.string.stress_matrix_needs_short_cover),
                        tone = BadgeTone.DANGER,
                        isMasked = false,
                    )
                }
                ProfitLossBadge(
                    text = ratioText,
                    tone = row.riskLevel.toBadgeTone(),
                    isMasked = false,
                )
            }
        }
        val repay = row.requiredMarginRepaymentToTarget
        if (row.missingQuoteSymbols.isNotEmpty()) {
            Text(
                text = stringResource(
                    R.string.stress_matrix_missing_quotes_format,
                    row.missingQuoteSymbols.joinToString("、"),
                ),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.warning,
            )
        } else if (repay != null && repay.signum() > 0) {
            val repayStr = if (isPrivacyMode) SHORT_PRIVACY_MASK else repay.formatFinancial()
            val detail = if (row.needsShortCover) {
                "${stringResource(R.string.stress_matrix_repay_needed_format, repayStr)} · ${stringResource(R.string.stress_matrix_needs_short_cover)}"
            } else {
                stringResource(R.string.stress_matrix_repay_needed_format, repayStr)
            }
            Text(
                text = detail,
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = if (row.riskLevel == PledgeRiskLevel.CALL || row.needsShortCover) colors.danger else colors.warning,
            )
        } else if (row.needsShortCover) {
            Text(
                text = stringResource(R.string.stress_matrix_needs_short_cover),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.danger,
            )
        } else if (repay != null) {
            val thresholdText = stringResource(
                R.string.margin_maintenance_thresholds_format,
                warningRatioPercent.formatFinancial(),
                callRatioPercent.formatFinancial(),
            )
            Text(
                text = "${stringResource(R.string.stress_matrix_repay_safe)}（$thresholdText）",
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        }
    }
}
