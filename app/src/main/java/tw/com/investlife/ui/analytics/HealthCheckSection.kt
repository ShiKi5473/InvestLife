package tw.com.investlife.ui.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import tw.com.investlife.domain.analytics.OverlapExposureItem
import tw.com.investlife.domain.analytics.PortfolioDiagnosticsUseCase
import tw.com.investlife.domain.analytics.PortfolioFacts
import tw.com.investlife.domain.analytics.UnifiedStressTestReport
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.ui.account.detail.tabs.toBadgeTone
import tw.com.investlife.ui.analytics.charts.HoldingsDonutChart
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.CollapsibleCard
import tw.com.investlife.ui.components.GridMetric
import tw.com.investlife.ui.components.InlineLabeledAmount
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.MetricGrid
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal fun LazyListScope.healthCheckItems(
    facts: PortfolioFacts,
    stressReport: UnifiedStressTestReport?,
    isPrivacyMode: Boolean,
    onEditThresholds: () -> Unit,
    onSelectStressTargetRatio: (BigDecimal) -> Unit,
    itemModifier: Modifier,
) {
    item(key = "health_summary", contentType = "HealthSummary") {
        HealthSummaryCard(facts, onEditThresholds, itemModifier)
    }
    if (stressReport != null) {
        item(key = "health_stress", contentType = "HealthStress") {
            StressTestCard(stressReport, isPrivacyMode, onSelectStressTargetRatio, itemModifier)
        }
    }
    item(key = "health_overview", contentType = "HealthOverview") {
        HealthOverviewCard(facts, isPrivacyMode, itemModifier)
    }
    if (facts.sectorExposures.isNotEmpty() || facts.inverseHedgeAmount.signum() > 0) {
        item(key = "health_sector", contentType = "HealthSector") {
            LookThroughSectorCard(facts, isPrivacyMode, itemModifier)
        }
    }
    if (facts.topOverlapExposures.isNotEmpty()) {
        item(key = "health_overlap", contentType = "HealthOverlap") {
            OverlapExposureCard(facts, isPrivacyMode, itemModifier)
        }
    }
    item(key = "health_disclaimer", contentType = "HealthDisclaimer") {
        Text(
            text = stringResource(R.string.health_disclaimer, facts.asOfDate.format(AS_OF_FORMAT)),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.textMuted,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

private val AS_OF_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd")

/** 需要處理的項目直接列出；良好與參考項目收在下方，點開才看。 */
@Composable
private fun HealthSummaryCard(facts: PortfolioFacts, onEditThresholds: () -> Unit, modifier: Modifier = Modifier) {
    val colors = InvestLifeTheme.colors
    val (concerns, others) = remember(facts.findings) {
        facts.findings.partition { it.severity == DiagnosticSeverity.DANGER || it.severity == DiagnosticSeverity.WARNING }
    }
    var showOthers by rememberSaveable { mutableStateOf(false) }
    MetricCard(
        title = stringResource(R.string.health_summary_title),
        modifier = modifier,
        featured = true,
        headerTrailing = {
            IconButton(onClick = onEditThresholds) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = stringResource(R.string.health_thresholds_button),
                    tint = colors.textSecondary,
                )
            }
        },
    ) {
        if (concerns.isEmpty()) {
            Text(
                text = stringResource(if (others.isEmpty()) R.string.health_no_findings else R.string.health_all_clear),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        }
        FindingList(concerns, facts.incomeCoverageBasis)
        if (others.isNotEmpty()) {
            if (showOthers) {
                HorizontalDivider(color = colors.cardBorder)
                FindingList(others, facts.incomeCoverageBasis)
            }
            TextButton(onClick = { showOthers = !showOthers }) {
                Text(
                    if (showOthers) {
                        stringResource(R.string.common_show_less)
                    } else {
                        stringResource(R.string.health_show_others, others.size)
                    },
                )
            }
        }
    }
}

@Composable
private fun FindingList(findings: List<DiagnosticFinding>, coverageBasis: IncomeCoverageBasis) {
    findings.forEachIndexed { index, finding ->
        if (index > 0) HorizontalDivider(color = InvestLifeTheme.colors.cardBorder)
        FindingRow(finding, coverageBasis)
    }
}

@Composable
private fun FindingRow(finding: DiagnosticFinding, coverageBasis: IncomeCoverageBasis) {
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
            text = findingDescription(finding, coverageBasis),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
    }
}

/** 資產、損益與借款支出；負債比、曝險倍數等已在健檢結果逐條列出，不再重複。 */
@Composable
private fun HealthOverviewCard(facts: PortfolioFacts, isPrivacyMode: Boolean, modifier: Modifier = Modifier) {
    val hasDebt = facts.totalLiabilities.signum() > 0
    val outflowBasis = stringResource(
        when (facts.incomeCoverageBasis) {
            IncomeCoverageBasis.INTEREST_ONLY -> R.string.health_coverage_basis_interest_only
            IncomeCoverageBasis.PRINCIPAL_AND_INTEREST -> R.string.health_coverage_basis_principal_and_interest
        },
    )
    CollapsibleCard(
        title = stringResource(R.string.health_overview_title),
        modifier = modifier,
        summary = stringResource(
            R.string.health_overview_summary,
            maskedAmount(facts.netAssetValue, isPrivacyMode),
            maskedAmount(facts.totalLiabilities, isPrivacyMode),
        ),
    ) {
        MetricGrid(
            items = buildList {
                add(GridMetric(stringResource(R.string.health_overview_unrealized), facts.unrealizedPnl, trend = true))
                add(GridMetric(stringResource(R.string.health_overview_realized), facts.realizedPnl, trend = true))
                add(GridMetric(stringResource(R.string.health_income_ttm_dividend), facts.ttmDividendIncome))
                if (hasDebt) {
                    add(GridMetric(stringResource(R.string.health_income_annual_interest), facts.estimatedAnnualInterest))
                    add(
                        GridMetric(
                            stringResource(R.string.health_income_monthly_outflow, outflowBasis),
                            facts.estimatedMonthlyDebtOutflow,
                        ),
                    )
                }
            },
            columns = 2,
            isMasked = isPrivacyMode,
        )
        facts.weightedDebtAprPercent?.let { apr ->
            DetailText(stringResource(R.string.health_overview_weighted_apr, apr.formatFinancial(scale = 2)))
        }
        if (facts.maxDrawdownPercent == null) {
            DetailText(
                stringResource(
                    R.string.health_overview_drawdown_pending,
                    facts.navSampleDays,
                    PortfolioDiagnosticsUseCase.MIN_DRAWDOWN_SAMPLES,
                ),
            )
        }
    }
}

/** 直接持股與 ETF 成分依槓桿乘數加權後的產業占比；反向避險部位另列。 */
@Composable
private fun LookThroughSectorCard(facts: PortfolioFacts, isPrivacyMode: Boolean, modifier: Modifier = Modifier) {
    val slices = remember(facts.sectorExposures) {
        facts.sectorExposures.mapIndexed { index, item ->
            DonutSliceData(
                symbol = item.sector,
                name = "",
                value = item.amount,
                ratioPercent = item.ratioPercent,
                colorIndex = index,
            )
        }
    }
    CollapsibleCard(
        title = stringResource(R.string.health_lookthrough_sector_card_title),
        modifier = modifier,
        summary = facts.sectorExposures.take(2)
            .joinToString(" · ") { "${it.sector} ${it.ratioPercent.formatFinancial(scale = 1)}%" }
            .ifEmpty { null },
    ) {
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
            InlineLabeledAmount(
                label = stringResource(R.string.health_lookthrough_inverse_hedge),
                amount = facts.inverseHedgeAmount,
                isMasked = isPrivacyMode,
            )
        }
        DetailText(stringResource(R.string.health_lookthrough_sector_note))
    }
}

/** 同一家公司的直接持股加上各檔 ETF 內含部位，列出前三大。 */
@Composable
private fun OverlapExposureCard(facts: PortfolioFacts, isPrivacyMode: Boolean, modifier: Modifier = Modifier) {
    val top = facts.topOverlapExposures.first()
    CollapsibleCard(
        title = stringResource(R.string.health_overlap_card_title),
        modifier = modifier,
        summary = listOfNotNull(
            "${top.symbol} ${top.name}".trim(),
            top.ratioOfNavPercent?.let { stringResource(R.string.health_overlap_nav_ratio, it.formatFinancial(scale = 1)) },
        ).joinToString(" "),
    ) {
        facts.topOverlapExposures.forEach { item -> OverlapExposureRow(item, isPrivacyMode) }
        DetailText(stringResource(R.string.health_lookthrough_sector_note))
    }
}

@Composable
private fun OverlapExposureRow(item: OverlapExposureItem, isPrivacyMode: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "${item.symbol} ${item.name}".trim(),
                style = MaterialTheme.typography.bodyMedium,
                color = InvestLifeTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            DetailText(
                stringResource(
                    R.string.health_overlap_breakdown,
                    maskedAmount(item.directExposure, isPrivacyMode),
                    maskedAmount(item.etfExposure, isPrivacyMode),
                ),
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            PrivacyMaskableText(
                amount = item.totalExposure,
                style = InvestLifeTheme.financialTypography.listValue,
                isMasked = isPrivacyMode,
            )
            item.ratioOfNavPercent?.let {
                DetailText(stringResource(R.string.health_overlap_nav_ratio, it.formatFinancial(scale = 1)))
            }
        }
    }
}

@Composable
private fun DetailText(text: String) {
    Text(
        text = text,
        style = InvestLifeTheme.financialTypography.secondaryLabel,
        color = InvestLifeTheme.colors.textSecondary,
    )
}

internal fun maskedAmount(amount: BigDecimal, isPrivacyMode: Boolean): String =
    if (isPrivacyMode) SHORT_PRIVACY_MASK else amount.formatFinancial()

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
private fun findingDescription(finding: DiagnosticFinding, coverageBasis: IncomeCoverageBasis): String {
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
                when (coverageBasis) {
                    IncomeCoverageBasis.INTEREST_ONLY -> R.string.health_income_coverage_desc
                    IncomeCoverageBasis.PRINCIPAL_AND_INTEREST -> R.string.health_income_coverage_principal_desc
                },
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
        HealthSummaryCard(facts = previewFacts(), onEditThresholds = {})
    }
}

@Preview(name = "HealthSummaryCard - Light", showBackground = true)
@Composable
private fun HealthSummaryCardLightPreview() {
    InvestLifeTheme(darkTheme = false) {
        HealthSummaryCard(facts = previewFacts(), onEditThresholds = {})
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
