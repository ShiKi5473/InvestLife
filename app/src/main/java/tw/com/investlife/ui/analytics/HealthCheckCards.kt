package tw.com.investlife.ui.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.ConcentrationSnapshot
import tw.com.investlife.domain.analytics.DiagnosticCode
import tw.com.investlife.domain.analytics.DiagnosticFinding
import tw.com.investlife.domain.analytics.DiagnosticSeverity
import tw.com.investlife.domain.analytics.DonutSliceData
import tw.com.investlife.domain.analytics.PledgeStressResult
import tw.com.investlife.domain.analytics.PortfolioDiagnosticsUseCase
import tw.com.investlife.domain.analytics.PortfolioFacts
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.ui.analytics.charts.HoldingsDonutChart
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 健檢結果總覽：免責說明、資料日期、各嚴重度計數與逐條判定。
 */
@Composable
internal fun HealthSummaryCard(
    facts: PortfolioFacts,
    onEditThresholds: (() -> Unit)? = null,
) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    val dangerCount = facts.findings.count { it.severity == DiagnosticSeverity.DANGER }
    val warningCount = facts.findings.count { it.severity == DiagnosticSeverity.WARNING }
    val goodCount = facts.findings.count { it.severity == DiagnosticSeverity.GOOD }

    MetricCard(
        title = stringResource(R.string.health_summary_title),
        featured = true,
        headerTrailing = onEditThresholds?.let { onClick ->
            {
                TextButton(onClick = onClick) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.health_thresholds_button))
                }
            }
        },
    ) {
        Text(
            text = stringResource(R.string.health_disclaimer),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        Text(
            text = stringResource(R.string.health_as_of, facts.asOfDate.format(dateFormatter)) +
                "　" + stringResource(R.string.health_summary_counts, dangerCount, warningCount, goodCount),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textPrimary,
        )

        if (facts.findings.isEmpty()) {
            Text(
                text = stringResource(R.string.health_no_findings),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
        } else {
            facts.findings.forEach { finding ->
                HorizontalDivider(color = colors.cardBorder)
                FindingRow(finding)
            }
        }
    }
}

@Composable
private fun FindingRow(finding: DiagnosticFinding) {
    val colors = InvestLifeTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProfitLossBadge(
                text = severityLabel(finding.severity),
                tone = finding.severity.toBadgeTone(),
                isMasked = false,
            )
            Text(
                text = findingTitle(finding.code),
                style = InvestLifeTheme.financialTypography.listValue,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = findingDescription(finding),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
    }
}

/**
 * 資產與槓桿概況（金額套用隱私遮罩，比率不遮罩，與持股分析頁一致）。
 */
@Composable
internal fun HealthOverviewCard(
    facts: PortfolioFacts,
    isPrivacyMode: Boolean,
) {
    MetricCard(title = stringResource(R.string.health_overview_title)) {
        AmountRow(stringResource(R.string.health_overview_nav), facts.netAssetValue, isPrivacyMode)
        AmountRow(stringResource(R.string.health_overview_liabilities), facts.totalLiabilities, isPrivacyMode)
        ValueRow(
            label = stringResource(R.string.health_overview_leverage),
            value = facts.leverageRatioPercent?.let { "${it.formatFinancial(scale = 1)}%" }
                ?: stringResource(R.string.health_value_unavailable),
        )
        ValueRow(
            label = stringResource(R.string.health_overview_exposure_multiplier),
            value = facts.effectiveExposureMultiplier?.let { "${it.formatFinancial(scale = 2)} ×" }
                ?: stringResource(R.string.health_value_unavailable),
        )
        AmountRow(stringResource(R.string.health_overview_unrealized), facts.unrealizedPnl, isPrivacyMode, trend = true)
        AmountRow(stringResource(R.string.health_overview_realized), facts.realizedPnl, isPrivacyMode, trend = true)
        ValueRow(
            label = stringResource(R.string.health_overview_runway),
            value = facts.runwayMonths?.let {
                stringResource(R.string.health_overview_runway_months, it.formatFinancial(scale = 1))
            } ?: stringResource(R.string.health_value_unavailable),
        )
        ValueRow(
            label = stringResource(R.string.health_overview_weighted_apr),
            value = facts.weightedDebtAprPercent?.let { "${it.formatFinancial(scale = 2)}%" }
                ?: stringResource(R.string.health_value_unavailable),
        )
        ValueRow(
            label = stringResource(R.string.health_overview_drawdown),
            value = facts.maxDrawdownPercent?.let { "${it.formatFinancial(scale = 1)}%" }
                ?: stringResource(
                    R.string.health_overview_drawdown_pending,
                    facts.navSampleDays,
                    PortfolioDiagnosticsUseCase.MIN_DRAWDOWN_SAMPLES,
                ),
        )
    }
}

/**
 * 質押壓力測試：逐筆借款列出目前與各跌幅情境的維持率，以及觸及追繳線的跌幅。
 */
@Composable
internal fun PledgeStressCard(
    stressResults: List<PledgeStressResult>,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    MetricCard(title = stringResource(R.string.health_stress_card_title)) {
        stressResults.forEachIndexed { index, stress ->
            if (index > 0) HorizontalDivider(color = colors.cardBorder)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stress.lender,
                    style = InvestLifeTheme.financialTypography.listValue,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                PrivacyMaskableText(
                    amount = stress.outstandingPrincipal,
                    style = InvestLifeTheme.financialTypography.listValue,
                    isMasked = isPrivacyMode,
                    prefix = "NT$ ",
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RatioChip(
                    text = stringResource(R.string.health_stress_current, stress.currentRatioPercent.formatFinancial(scale = 1)),
                    color = ratioColor(stress.currentRatioPercent, stress),
                )
                stress.scenarios.forEach { (drop, ratio) ->
                    RatioChip(
                        text = stringResource(R.string.health_stress_scenario, drop.formatFinancial()) +
                            " → ${ratio.formatFinancial(scale = 1)}%",
                        color = ratioColor(ratio, stress),
                    )
                }
            }
            Text(
                text = if (stress.callTriggerDropPercent.signum() == 0) {
                    stringResource(R.string.health_stress_below_call, stress.callRatioPercent.formatFinancial())
                } else {
                    stringResource(
                        R.string.health_stress_trigger,
                        stress.callTriggerDropPercent.formatFinancial(scale = 1),
                        stress.callRatioPercent.formatFinancial(),
                    )
                },
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = if (stress.callTriggerDropPercent.signum() == 0) colors.danger else colors.textSecondary,
            )
        }
    }
}

/**
 * 股息與利息：近 12 個月淨股息、預估年利息與覆蓋倍數。
 */
@Composable
internal fun IncomeCoverageCard(
    facts: PortfolioFacts,
    isPrivacyMode: Boolean,
) {
    val basisLabel = stringResource(
        when (facts.incomeCoverageBasis) {
            IncomeCoverageBasis.INTEREST_ONLY -> R.string.health_coverage_basis_interest_only
            IncomeCoverageBasis.PRINCIPAL_AND_INTEREST -> R.string.health_coverage_basis_principal_and_interest
        },
    )
    MetricCard(title = stringResource(R.string.health_income_card_title)) {
        AmountRow(stringResource(R.string.health_income_ttm_dividend), facts.ttmDividendIncome, isPrivacyMode)
        AmountRow(stringResource(R.string.health_income_annual_interest), facts.estimatedAnnualInterest, isPrivacyMode)
        AmountRow(
            label = stringResource(R.string.health_income_monthly_outflow, basisLabel),
            amount = facts.estimatedMonthlyDebtOutflow,
            isPrivacyMode = isPrivacyMode,
        )
        ValueRow(
            label = stringResource(R.string.health_income_coverage_label),
            value = facts.incomeCoverageRatio?.let { "${it.formatFinancial(scale = 2)} ×" }
                ?: stringResource(R.string.health_value_unavailable),
        )
    }
}

/**
 * 穿透產業曝險分布卡：將直接持股與 ETF 成分依槓桿乘數加權拆解為產業占比，反向避險另行標示。
 */
@Composable
internal fun LookThroughSectorCard(
    facts: PortfolioFacts,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    val slices = remember(facts.sectorExposures) {
        facts.sectorExposures.mapIndexed { idx, item ->
            DonutSliceData(
                symbol = item.sector,
                name = "",
                value = item.amount,
                ratioPercent = item.ratioPercent,
                colorIndex = idx,
            )
        }
    }
    MetricCard(title = stringResource(R.string.health_lookthrough_sector_card_title)) {
        Text(
            text = stringResource(R.string.health_lookthrough_sector_note),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        if (slices.isNotEmpty() && facts.totalLongSectorExposure.signum() > 0) {
            HoldingsDonutChart(
                slices = slices,
                totalAmount = facts.totalLongSectorExposure,
                dimensionLabel = stringResource(R.string.health_lookthrough_total_exposure),
                isPrivacyMode = isPrivacyMode,
                selectionKey = facts.asOfDate,
            )
        }
        if (facts.inverseHedgeAmount.signum() > 0) {
            HorizontalDivider(color = colors.cardBorder)
            AmountRow(
                label = stringResource(R.string.health_lookthrough_inverse_hedge),
                amount = facts.inverseHedgeAmount,
                isPrivacyMode = isPrivacyMode,
            )
        }
    }
}

/**
 * 重疊權值股實質曝險卡：顯示直接持股與各檔 ETF 穿透合計曝險前三大。
 */
@Composable
internal fun OverlapExposureCard(
    facts: PortfolioFacts,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    MetricCard(title = stringResource(R.string.health_overlap_card_title)) {
        Text(
            text = stringResource(R.string.health_lookthrough_sector_note),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        facts.topOverlapExposures.forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider(color = colors.cardBorder)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${index + 1}. ${item.symbol} ${item.name}".trim(),
                    style = InvestLifeTheme.financialTypography.listValue,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                PrivacyMaskableText(
                    amount = item.totalExposure,
                    style = InvestLifeTheme.financialTypography.listValue,
                    isMasked = isPrivacyMode,
                    prefix = "NT$ ",
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val directStr = if (isPrivacyMode) SHORT_PRIVACY_MASK else "NT$ ${item.directExposure.formatFinancial()}"
                val etfStr = if (isPrivacyMode) SHORT_PRIVACY_MASK else "NT$ ${item.etfExposure.formatFinancial()}"
                Text(
                    text = stringResource(R.string.health_overlap_direct_label, directStr) +
                        " · " +
                        stringResource(R.string.health_overlap_etf_label, etfStr),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = item.ratioOfNavPercent?.let {
                        stringResource(R.string.health_overlap_nav_ratio, it.formatFinancial(scale = 1))
                    } ?: stringResource(R.string.health_value_unavailable),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textPrimary,
                )
            }
        }
    }
}

@Composable
private fun AmountRow(
    label: String,
    amount: BigDecimal,
    isPrivacyMode: Boolean,
    trend: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        PrivacyMaskableText(
            amount = amount,
            style = InvestLifeTheme.financialTypography.listValue,
            trendColoring = trend,
            isMasked = isPrivacyMode,
            prefix = "NT$ ",
        )
    }
}

@Composable
private fun ValueRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = InvestLifeTheme.financialTypography.listValue,
            color = InvestLifeTheme.colors.textPrimary,
        )
    }
}

@Composable
private fun RatioChip(text: String, color: Color) {
    val colors = InvestLifeTheme.colors
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = colors.surfaceElevated,
    ) {
        Text(
            text = text,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = color,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun ratioColor(ratio: BigDecimal, stress: PledgeStressResult): Color {
    val colors = InvestLifeTheme.colors
    return when {
        ratio < stress.callRatioPercent -> colors.danger
        ratio < stress.warningRatioPercent -> colors.warning
        else -> colors.textPrimary
    }
}

private fun DiagnosticSeverity.toBadgeTone(): BadgeTone = when (this) {
    DiagnosticSeverity.GOOD -> BadgeTone.SAFE
    DiagnosticSeverity.INFO -> BadgeTone.FLAT
    DiagnosticSeverity.WARNING -> BadgeTone.WARNING
    DiagnosticSeverity.DANGER -> BadgeTone.DANGER
}

@Composable
private fun severityLabel(severity: DiagnosticSeverity): String = stringResource(
    when (severity) {
        DiagnosticSeverity.GOOD -> R.string.health_severity_good
        DiagnosticSeverity.INFO -> R.string.health_severity_info
        DiagnosticSeverity.WARNING -> R.string.health_severity_warning
        DiagnosticSeverity.DANGER -> R.string.health_severity_danger
    },
)

@Composable
private fun findingTitle(code: DiagnosticCode): String = stringResource(
    when (code) {
        DiagnosticCode.SINGLE_STOCK_CONCENTRATION -> R.string.health_single_stock_title
        DiagnosticCode.TOP3_CONCENTRATION -> R.string.health_top3_title
        DiagnosticCode.LEVERAGE -> R.string.health_leverage_title
        DiagnosticCode.PLEDGE_BELOW_CALL -> R.string.health_pledge_below_call_title
        DiagnosticCode.PLEDGE_STRESS -> R.string.health_pledge_stress_title
        DiagnosticCode.PLEDGE_MISSING_QUOTE -> R.string.health_pledge_missing_quote_title
        DiagnosticCode.INCOME_COVERAGE -> R.string.health_income_coverage_title
        DiagnosticCode.TOTAL_RETURN -> R.string.health_total_return_title
        DiagnosticCode.TRADING_BEHAVIOR -> R.string.health_trading_title
        DiagnosticCode.MAX_DRAWDOWN -> R.string.health_drawdown_title
        DiagnosticCode.EXPOSURE_MULTIPLIER -> R.string.health_exposure_multiplier_title
        DiagnosticCode.SECTOR_CONCENTRATION -> R.string.health_sector_concentration_title
        DiagnosticCode.OVERLAP_EXPOSURE -> R.string.health_overlap_exposure_title
        DiagnosticCode.METADATA_MISSING -> R.string.health_metadata_missing_title
        DiagnosticCode.RUNWAY -> R.string.health_runway_title
        DiagnosticCode.NEGATIVE_CARRY -> R.string.health_negative_carry_title
    },
)

@Composable
private fun findingDescription(finding: DiagnosticFinding): String {
    val value = finding.value.pct()
    val threshold = finding.threshold.pct()
    val subject = finding.subject.orEmpty()
    return when (finding.code) {
        DiagnosticCode.SINGLE_STOCK_CONCENTRATION ->
            stringResource(R.string.health_single_stock_desc, subject, value, threshold)
        DiagnosticCode.TOP3_CONCENTRATION ->
            stringResource(R.string.health_top3_desc, value, threshold)
        DiagnosticCode.LEVERAGE ->
            stringResource(R.string.health_leverage_desc, value, threshold)
        DiagnosticCode.PLEDGE_BELOW_CALL ->
            stringResource(R.string.health_pledge_below_call_desc, subject, value, threshold)
        DiagnosticCode.PLEDGE_STRESS ->
            stringResource(
                R.string.health_pledge_stress_desc,
                subject,
                finding.secondaryValue.pct(),
                value,
                threshold,
            )
        DiagnosticCode.PLEDGE_MISSING_QUOTE ->
            stringResource(R.string.health_pledge_missing_quote_desc, subject)
        DiagnosticCode.INCOME_COVERAGE ->
            stringResource(
                R.string.health_income_coverage_desc,
                finding.value?.formatFinancial(scale = 2).orEmpty(),
                finding.threshold?.formatFinancial(scale = 1).orEmpty(),
            )
        DiagnosticCode.TOTAL_RETURN ->
            stringResource(R.string.health_total_return_desc, finding.value?.formatFinancial(scale = 2, showPlusSign = true).orEmpty())
        DiagnosticCode.TRADING_BEHAVIOR ->
            stringResource(
                R.string.health_trading_desc,
                finding.count ?: 0,
                value,
                finding.secondaryValue?.formatFinancial(scale = 0) ?: stringResource(R.string.health_value_unavailable),
            )
        DiagnosticCode.MAX_DRAWDOWN ->
            stringResource(
                R.string.health_drawdown_desc,
                value,
                finding.secondaryValue.pct(),
                threshold,
                finding.count ?: 0,
            )
        DiagnosticCode.EXPOSURE_MULTIPLIER ->
            if (finding.value == null) {
                stringResource(R.string.health_exposure_multiplier_invalid_nav_desc)
            } else {
                stringResource(
                    R.string.health_exposure_multiplier_desc,
                    finding.value.formatFinancial(scale = 2),
                    finding.threshold?.formatFinancial(scale = 1).orEmpty(),
                )
            }
        DiagnosticCode.SECTOR_CONCENTRATION ->
            stringResource(R.string.health_sector_concentration_desc, subject, value, threshold)
        DiagnosticCode.OVERLAP_EXPOSURE ->
            stringResource(R.string.health_overlap_exposure_desc, subject, value, threshold)
        DiagnosticCode.METADATA_MISSING ->
            stringResource(R.string.health_metadata_missing_desc, finding.count ?: 0)
        DiagnosticCode.RUNWAY ->
            stringResource(
                R.string.health_runway_desc,
                finding.value?.formatFinancial(scale = 1).orEmpty(),
                finding.threshold?.formatFinancial(scale = 1).orEmpty(),
            )
        DiagnosticCode.NEGATIVE_CARRY ->
            stringResource(
                R.string.health_negative_carry_desc,
                finding.value?.formatFinancial(scale = 2, showPlusSign = true).orEmpty(),
                finding.secondaryValue?.formatFinancial(scale = 2).orEmpty(),
                finding.threshold?.formatFinancial(scale = 1, showPlusSign = true).orEmpty(),
            )
    }
}

private fun BigDecimal?.pct(): String = this?.formatFinancial(scale = 1).orEmpty()

@Preview(name = "HealthSummaryCard - Dark", showBackground = true, backgroundColor = 0xFF0B0B0D)
@Composable
private fun HealthSummaryCardDarkPreview() {
    InvestLifeTheme(darkTheme = true) {
        HealthSummaryCard(facts = previewFacts())
    }
}

@Preview(name = "HealthSummaryCard - Light", showBackground = true)
@Composable
private fun HealthSummaryCardLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        HealthSummaryCard(facts = previewFacts())
    }
}

private fun previewFacts(): PortfolioFacts = PortfolioFacts(
    asOfDate = LocalDate.of(2026, 11, 30),
    netAssetValue = BigDecimal("2500000"),
    investedCapital = BigDecimal("2000000"),
    totalLiabilities = BigDecimal("800000"),
    leverageRatioPercent = BigDecimal("32.00"),
    totalReturnRatePercent = BigDecimal("25.00"),
    unrealizedPnl = BigDecimal("380000"),
    realizedPnl = BigDecimal("120000"),
    concentration = ConcentrationSnapshot(
        holdingCount = 5,
        top1Symbol = "2330",
        top1Name = "台積電",
        top1RatioPercent = BigDecimal("42.5"),
        top3RatioPercent = BigDecimal("78.0"),
    ),
    ttmDividendIncome = BigDecimal("60000"),
    estimatedAnnualInterest = BigDecimal("24000"),
    incomeCoverageRatio = BigDecimal("2.50"),
    pledgeStress = emptyList(),
    closedTradeCount = 12,
    winRatePercent = BigDecimal("58.3"),
    avgHoldingDays = BigDecimal("86.0"),
    findings = listOf(
        DiagnosticFinding(DiagnosticCode.SINGLE_STOCK_CONCENTRATION, DiagnosticSeverity.WARNING, BigDecimal("42.5"), BigDecimal("30"), "2330"),
        DiagnosticFinding(DiagnosticCode.LEVERAGE, DiagnosticSeverity.WARNING, BigDecimal("32.00"), BigDecimal("30")),
        DiagnosticFinding(DiagnosticCode.INCOME_COVERAGE, DiagnosticSeverity.GOOD, BigDecimal("2.50"), BigDecimal("1.5")),
    ),
)
