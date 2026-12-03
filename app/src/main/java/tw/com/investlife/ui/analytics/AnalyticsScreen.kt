package tw.com.investlife.ui.analytics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.CapitalActivityLevel
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.FundsAnalyticsReport
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.HoldingsAnalyticsReport
import tw.com.investlife.domain.analytics.RankedHoldingItem
import tw.com.investlife.domain.analytics.WithdrawalHealthStatus
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.ui.analytics.charts.AnalyticsAreaLineChart
import tw.com.investlife.ui.analytics.charts.HoldingsDonutChart
import tw.com.investlife.ui.analytics.charts.PeriodFundsColumnChart
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.EmptyStateCard
import tw.com.investlife.ui.components.ErrorStateCard
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal

/** 資金分析長條圖可選的週期（「日」只提供給持股走勢圖） */
private val FUNDS_PERIOD_OPTIONS = listOf(AnalyticsPeriod.MONTH, AnalyticsPeriod.QUARTER, AnalyticsPeriod.YEAR)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsScreen(
    uiState: AnalyticsUiState,
    onNavigateBack: () -> Unit,
    onSelectMode: (AnalyticsMode) -> Unit,
    onSelectAccount: (Long?) -> Unit,
    onSelectFundsPeriod: (AnalyticsPeriod) -> Unit,
    onSelectTrendPeriod: (AnalyticsPeriod) -> Unit,
    onSelectTrendScope: (HoldingTrendScope) -> Unit,
    onSelectTrendSymbol: (String) -> Unit,
    onSelectDonutDimension: (DonutDimension) -> Unit,
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier,
    onSaveThresholds: (DiagnosticThresholds) -> Unit = {},
    onSaveIncomeCoverageBasis: (IncomeCoverageBasis) -> Unit = {},
    onResetThresholds: () -> Unit = {},
    onSelectStressTargetRatio: (BigDecimal) -> Unit = {},
    backfillState: HistoryBackfillUiState = HistoryBackfillUiState(),
    onStartHistoryBackfill: () -> Unit = {},
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    var accountDropdownOpen by remember { mutableStateOf(false) }
    var showThresholdsSheet by rememberSaveable { mutableStateOf(false) }

    if (showThresholdsSheet) {
        HealthThresholdsSheet(
            current = uiState.diagnosticThresholds,
            incomeCoverageBasis = uiState.incomeCoverageBasis,
            onDismissRequest = { showThresholdsSheet = false },
            onSave = { thresholds ->
                onSaveThresholds(thresholds)
                showThresholdsSheet = false
            },
            onSaveIncomeCoverageBasis = onSaveIncomeCoverageBasis,
            onReset = {
                onResetThresholds()
                showThresholdsSheet = false
            },
        )
    }

    val allAccountsLabel = stringResource(R.string.analytics_all_accounts)
    val selectedAccountName = remember(uiState.selectedAccountId, uiState.accounts, allAccountsLabel) {
        if (uiState.selectedAccountId == null) {
            allAccountsLabel
        } else {
            uiState.accounts.firstOrNull { it.id == uiState.selectedAccountId }?.name ?: allAccountsLabel
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            InvestLifeTopAppBar(
                title = stringResource(R.string.analytics_title),
                onNavigateBack = onNavigateBack,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // 分析模式主分頁（資金分析 / 持股分析）
            PrimaryTabRow(
                selectedTabIndex = uiState.mode.ordinal,
                containerColor = colors.background,
                contentColor = colors.brandAccent,
            ) {
                AnalyticsMode.entries.forEach { mode ->
                    Tab(
                        selected = uiState.mode == mode,
                        onClick = { onSelectMode(mode) },
                        text = {
                            Text(
                                text = stringResource(mode.labelRes),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        selectedContentColor = colors.brandAccent,
                        unselectedContentColor = colors.textSecondary,
                    )
                }
            }

            // 歷史市值回補進度（任一分頁都看得到，點擊切到庫存損益分頁看各檔明細）
            if (backfillState.isVisible) {
                HistoryBackfillBanner(
                    state = backfillState,
                    onOpenDetail = { onSelectMode(AnalyticsMode.HOLDINGS) },
                    modifier = Modifier.padding(horizontal = spacing.screenHorizontal, vertical = 8.dp),
                )
            }

            // 帳戶範圍下拉選擇器
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.screenHorizontal, vertical = 8.dp),
            ) {
                OutlinedButton(
                    onClick = { accountDropdownOpen = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = selectedAccountName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
                }
                DropdownMenu(
                    expanded = accountDropdownOpen,
                    onDismissRequest = { accountDropdownOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(allAccountsLabel) },
                        trailingIcon = if (uiState.selectedAccountId == null) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = colors.brandAccent,
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            accountDropdownOpen = false
                            onSelectAccount(null)
                        },
                    )
                    uiState.accounts.forEach { account ->
                        val isSelected = uiState.selectedAccountId == account.id
                        DropdownMenuItem(
                            text = { Text(account.name) },
                            trailingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = colors.brandAccent,
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                accountDropdownOpen = false
                                onSelectAccount(account.id)
                            },
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    horizontal = spacing.screenHorizontal,
                    vertical = spacing.elementSpacing,
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
            ) {
                if (uiState.isLoading) {
                    item(key = "analytics_loading", contentType = "LoadingState") {
                        LoadingStateCard()
                    }
                } else if (uiState.hasLoadError || uiState.errorMessage != null) {
                    item(key = "analytics_error", contentType = "ErrorState") {
                        ErrorStateCard(
                            title = stringResource(R.string.common_error_title),
                            message = if (uiState.hasLoadError) {
                                stringResource(R.string.analytics_load_error)
                            } else {
                                uiState.errorMessage.orEmpty()
                            },
                            actionLabel = stringResource(R.string.common_retry),
                            onAction = onRetry,
                        )
                    }
                } else if (uiState.accounts.isEmpty() ||
                    (uiState.mode == AnalyticsMode.FUNDS && uiState.fundsReport == null) ||
                    (uiState.mode == AnalyticsMode.HOLDINGS && uiState.holdingsReport == null) ||
                    (uiState.mode == AnalyticsMode.HEALTH && uiState.portfolioFacts == null)
                ) {
                    item(key = "analytics_empty", contentType = "EmptyState") {
                        EmptyStateCard(
                            title = stringResource(R.string.analytics_empty_title),
                            description = stringResource(R.string.analytics_empty_desc),
                            icon = Icons.AutoMirrored.Rounded.TrendingUp,
                        )
                    }
                } else if (uiState.mode == AnalyticsMode.FUNDS) {
                    val report = uiState.fundsReport
                    if (report != null) {
                        item(key = "funds_insight_card", contentType = "FundsInsight") {
                            FundsInsightCard(
                                report = report,
                                isPrivacyMode = uiState.isPrivacyMode,
                            )
                        }
                        item(key = "funds_period_bar_chart", contentType = "FundsBarChart") {
                            MetricCard(title = stringResource(R.string.analytics_funds_bar_title)) {
                                PeriodSegmentedSelector(
                                    selected = uiState.fundsPeriod,
                                    onSelect = onSelectFundsPeriod,
                                    modifier = Modifier.fillMaxWidth(),
                                    // 資金進出以月／季／年彙總，不提供逐日
                                    options = FUNDS_PERIOD_OPTIONS,
                                )
                                PeriodFundsColumnChart(
                                    points = report.periodFlowSeries,
                                    isPrivacyMode = uiState.isPrivacyMode,
                                    selectionKey = uiState.selectedAccountId to uiState.fundsPeriod,
                                )
                            }
                        }
                        item(key = "funds_cumulative_line_chart", contentType = "FundsAreaChart") {
                            MetricCard(title = stringResource(R.string.analytics_funds_line_title)) {
                                AnalyticsAreaLineChart(
                                    points = report.cumulativeCapitalSeries,
                                    primaryTitle = stringResource(R.string.analytics_funds_cumulative_label),
                                    secondaryTitle = null,
                                    isPrivacyMode = uiState.isPrivacyMode,
                                    selectionKey = uiState.selectedAccountId to uiState.fundsPeriod,
                                )
                            }
                        }
                    }
                } else if (uiState.mode == AnalyticsMode.HEALTH) {
                    val facts = uiState.portfolioFacts
                    if (facts != null) {
                        item(key = "health_summary_card", contentType = "HealthSummary") {
                            HealthSummaryCard(
                                facts = facts,
                                onEditThresholds = { showThresholdsSheet = true },
                            )
                        }
                        item(key = "health_overview_card", contentType = "HealthOverview") {
                            HealthOverviewCard(facts = facts, isPrivacyMode = uiState.isPrivacyMode)
                        }
                        if (facts.sectorExposures.isNotEmpty() || facts.inverseHedgeAmount.signum() > 0) {
                            item(key = "health_lookthrough_sector_card", contentType = "HealthLookThroughSector") {
                                LookThroughSectorCard(facts = facts, isPrivacyMode = uiState.isPrivacyMode)
                            }
                        }
                        if (facts.topOverlapExposures.isNotEmpty()) {
                            item(key = "health_overlap_exposure_card", contentType = "HealthOverlapExposure") {
                                OverlapExposureCard(facts = facts, isPrivacyMode = uiState.isPrivacyMode)
                            }
                        }
                        if (facts.pledgeStress.isNotEmpty()) {
                            item(key = "health_pledge_stress_card", contentType = "HealthPledgeStress") {
                                PledgeStressCard(
                                    stressResults = facts.pledgeStress,
                                    isPrivacyMode = uiState.isPrivacyMode,
                                )
                            }
                        }
                        val stressReport = uiState.unifiedStressTest
                        if (stressReport != null &&
                            (stressReport.baseNetAssetValue.signum() != 0 ||
                                stressReport.creditLoanOutstanding.signum() > 0 ||
                                stressReport.scenarios.any { it.pledgeRows.isNotEmpty() || it.marginAccountRows.isNotEmpty() })
                        ) {
                            item(key = "health_unified_stress_matrix_card", contentType = "HealthUnifiedStress") {
                                UnifiedStressTestCard(
                                    report = stressReport,
                                    isPrivacyMode = uiState.isPrivacyMode,
                                    onSelectTargetRatio = onSelectStressTargetRatio,
                                )
                            }
                        }
                        if (facts.ttmDividendIncome.signum() > 0 ||
                            facts.estimatedAnnualInterest.signum() > 0 ||
                            facts.estimatedMonthlyDebtOutflow.signum() > 0
                        ) {
                            item(key = "health_income_card", contentType = "HealthIncome") {
                                IncomeCoverageCard(facts = facts, isPrivacyMode = uiState.isPrivacyMode)
                            }
                        }
                    }
                } else {
                    val report = uiState.holdingsReport
                    if (report != null) {
                        item(key = "holdings_insight_card", contentType = "HoldingsInsight") {
                            HoldingsInsightCard(
                                report = report,
                                isPrivacyMode = uiState.isPrivacyMode,
                            )
                        }
                        item(key = "holdings_trend_chart", contentType = "HoldingsTrendChart") {
                            MetricCard(title = stringResource(R.string.analytics_holdings_trend_title)) {
                                PeriodSegmentedSelector(
                                    selected = uiState.trendPeriod,
                                    onSelect = onSelectTrendPeriod,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(HoldingTrendScope.entries, key = { it.name }) { scope ->
                                        FilterChip(
                                            selected = uiState.trendScope == scope,
                                            onClick = { onSelectTrendScope(scope) },
                                            label = { Text(scope.label) },
                                        )
                                    }
                                }
                                if (uiState.trendScope == HoldingTrendScope.SINGLE_STOCK) {
                                    if (report.availableTrendSymbols.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.analytics_single_stock_empty),
                                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                                            color = colors.textSecondary,
                                        )
                                    } else {
                                        val activeSym = uiState.selectedTrendSymbol
                                            ?: report.availableTrendSymbols.first().first
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(report.availableTrendSymbols, key = { it.first }) { (sym, name) ->
                                                FilterChip(
                                                    selected = activeSym == sym,
                                                    onClick = { onSelectTrendSymbol(sym) },
                                                    label = { Text("$sym $name".trim()) },
                                                )
                                            }
                                        }
                                    }
                                }
                                AnalyticsAreaLineChart(
                                    points = report.trendSeries,
                                    primaryTitle = stringResource(R.string.analytics_trend_metric_mv),
                                    secondaryTitle = stringResource(R.string.analytics_trend_metric_pnl),
                                    isPrivacyMode = uiState.isPrivacyMode,
                                    selectionKey = listOf(
                                        uiState.selectedAccountId,
                                        uiState.trendPeriod,
                                        uiState.trendScope,
                                        uiState.selectedTrendSymbol,
                                    ),
                                    // 期數拉長到涵蓋最早資料後，超過 12 期改為整段縮放到圖寬
                                    fitToWidth = report.trendSeries.size > 12,
                                )
                            }
                        }
                        item(key = "holdings_daily_mv_card", contentType = "HoldingsDailyMv") {
                            DailyMarketValueCard(
                                points = uiState.dailyValues,
                                isPrivacyMode = uiState.isPrivacyMode,
                                selectionKey = uiState.selectedAccountId,
                                firstTransactionDate = uiState.firstTransactionDate,
                                staticBundleEnabled = uiState.staticBundleEnabled,
                                backfillState = backfillState,
                                onStartBackfill = onStartHistoryBackfill,
                            )
                        }
                        item(key = "holdings_donut_chart", contentType = "HoldingsDonutChart") {
                            MetricCard(title = stringResource(R.string.analytics_holdings_donut_title)) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(DonutDimension.entries, key = { it.name }) { dim ->
                                        FilterChip(
                                            selected = uiState.donutDimension == dim,
                                            onClick = { onSelectDonutDimension(dim) },
                                            label = { Text(dim.label) },
                                        )
                                    }
                                }
                                HoldingsDonutChart(
                                    slices = report.donutSlices,
                                    totalAmount = report.donutTotal,
                                    dimensionLabel = uiState.donutDimension.label,
                                    isPrivacyMode = uiState.isPrivacyMode,
                                    selectionKey = uiState.selectedAccountId,
                                )
                            }
                        }
                    }
                }

                item(key = "analytics_bottom_spacer", contentType = "Spacer") {
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun PeriodSegmentedSelector(
    selected: AnalyticsPeriod,
    onSelect: (AnalyticsPeriod) -> Unit,
    modifier: Modifier = Modifier,
    options: List<AnalyticsPeriod> = AnalyticsPeriod.entries,
) {
    SingleChoiceSegmentedButtonRow(modifier = modifier) {
        options.forEachIndexed { index, period ->
            SegmentedButton(
                selected = selected == period,
                onClick = { onSelect(period) },
                shape = SegmentedButtonDefaults.itemShape(
                    index = index,
                    count = options.size,
                ),
                label = { Text(period.label) },
            )
        }
    }
}

@Composable
private fun FundsInsightCard(
    report: FundsAnalyticsReport,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    var detailsExpanded by rememberSaveable(report.healthStatus) {
        mutableStateOf(report.healthStatus != WithdrawalHealthStatus.HEALTHY)
    }
    val healthTone = when (report.healthStatus) {
        WithdrawalHealthStatus.HEALTHY -> BadgeTone.SAFE
        WithdrawalHealthStatus.CAUTION -> BadgeTone.WARNING
        WithdrawalHealthStatus.WARNING -> BadgeTone.DANGER
    }
    val activityTone = when (report.activityLevel) {
        CapitalActivityLevel.HIGH -> BadgeTone.BRAND
        CapitalActivityLevel.MODERATE -> BadgeTone.SAFE
        CapitalActivityLevel.LOW -> BadgeTone.FLAT
    }

    MetricCard(
        title = stringResource(R.string.analytics_funds_insight_title),
        featured = true,
        headerTrailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProfitLossBadge(
                    text = stringResource(R.string.analytics_withdrawal_badge_format, report.healthStatus.label),
                    tone = healthTone,
                )
                ProfitLossBadge(text = report.activityLevel.label, tone = activityTone)
            }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = stringResource(R.string.analytics_total_net_asset),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = report.totalNetAssetValue,
                    style = InvestLifeTheme.financialTypography.cardMetric,
                    isMasked = isPrivacyMode,
                    prefix = "NT$ ",
                )
            }
            if (report.totalLiabilities.signum() > 0) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(R.string.analytics_outstanding_liabilities),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = report.totalLiabilities,
                        style = InvestLifeTheme.financialTypography.listValue,
                        color = colors.warning,
                        isMasked = isPrivacyMode,
                        prefix = "NT$ ",
                    )
                }
            }
        }
        HorizontalDivider(color = colors.cardBorder)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = stringResource(R.string.analytics_net_inflow),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = report.netInflow,
                    style = InvestLifeTheme.financialTypography.primaryAsset,
                    showPlusSign = true,
                    color = if (report.netInflow >= BigDecimal.ZERO) colors.brandAccent else colors.warning,
                    isMasked = isPrivacyMode,
                    prefix = "NT$ ",
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = stringResource(R.string.analytics_deposited_withdrawn),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                FinancialText(
                    text = if (isPrivacyMode) {
                        "$SHORT_PRIVACY_MASK / $SHORT_PRIVACY_MASK"
                    } else {
                        "${report.totalDeposited.formatFinancial()} / ${report.totalWithdrawn.formatFinancial()}"
                    },
                    style = InvestLifeTheme.financialTypography.listValue,
                )
            }
        }

        AnimatedVisibility(visible = detailsExpanded) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalDivider(color = colors.cardBorder)

                // 雙色進度條：提領獲利 vs 新投入資金占比
                val profitWeight = (report.withdrawnProfitRatioPercent.toPlainString().toFloatOrNull() ?: 0f)
                    .coerceIn(0f, 100f)
                val capitalWeight = (100f - profitWeight).coerceAtLeast(0f)

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        FinancialText(
                            amount = report.withdrawnProfitRatioPercent,
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.warning,
                            scale = 1,
                            prefix = stringResource(R.string.analytics_withdrawn_profit_prefix),
                            suffix = "%",
                        )
                        FinancialText(
                            amount = report.newCapitalRatioPercent,
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.brandAccent,
                            scale = 1,
                            prefix = stringResource(R.string.analytics_new_capital_prefix),
                            suffix = "%",
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.cardBorder),
                    ) {
                        if (profitWeight > 0f) {
                            Box(
                                modifier = Modifier
                                    .weight(profitWeight)
                                    .fillMaxHeight()
                                    .background(colors.warning),
                            )
                        }
                        if (capitalWeight > 0f) {
                            Box(
                                modifier = Modifier
                                    .weight(capitalWeight)
                                    .fillMaxHeight()
                                    .background(colors.brandAccent),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.analytics_withdrawn_profit_label),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = report.withdrawnProfitNet,
                            style = InvestLifeTheme.financialTypography.listValue,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.analytics_withdrawn_capital_label),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = report.withdrawnCapitalTotal,
                            style = InvestLifeTheme.financialTypography.listValue,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text(
                            text = stringResource(R.string.analytics_pending_replenish_label),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                        PrivacyMaskableText(
                            amount = report.pendingReplenishAmount,
                            style = InvestLifeTheme.financialTypography.listValue,
                            color = if (report.pendingReplenishAmount > BigDecimal.ZERO) colors.warning else colors.textPrimary,
                            isMasked = isPrivacyMode,
                            prefix = "NT$ ",
                        )
                    }
                }

                Text(
                    text = report.healthAdvice,
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                Text(
                    text = stringResource(R.string.analytics_activity_rating_format, report.activityDescription),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
            }
        }

        TextButton(
            onClick = { detailsExpanded = !detailsExpanded },
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(
                text = stringResource(
                    if (detailsExpanded) {
                        R.string.analytics_withdrawal_detail_collapse
                    } else {
                        R.string.analytics_withdrawal_detail_expand
                    },
                ),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.brandAccent,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = if (detailsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = colors.brandAccent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HoldingsInsightCard(
    report: HoldingsAnalyticsReport,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    val barColors = listOf(
        colors.brandAccent,
        colors.chartNeutral,
        colors.warning,
    )

    MetricCard(
        title = stringResource(R.string.analytics_holdings_insight_title),
        featured = true,
    ) {
        // 1. 商品類別占比條（個股 / ETF / 債券）
        Text(
            text = stringResource(R.string.analytics_category_breakdown_title),
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            report.categoryBreakdown.forEachIndexed { idx, cat ->
                val dotColor = barColors[idx % barColors.size]
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Text(
                            text = cat.label,
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                    }
                    FinancialText(
                        amount = cat.ratioPercent,
                        style = InvestLifeTheme.financialTypography.listValue,
                        scale = 1,
                        suffix = "%",
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(colors.cardBorder),
        ) {
            report.categoryBreakdown.forEachIndexed { idx, cat ->
                val weight = cat.ratioPercent.toPlainString().toFloatOrNull() ?: 0f
                if (weight > 0f) {
                    Box(
                        modifier = Modifier
                            .weight(weight)
                            .fillMaxHeight()
                            .background(barColors[idx % barColors.size]),
                    )
                }
            }
        }

        HorizontalDivider(color = colors.cardBorder)

        // 2. 集中度分析
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConcentrationMetric(stringResource(R.string.analytics_top1_label), report.top1RatioPercent, Modifier.weight(1f))
            ConcentrationMetric(stringResource(R.string.analytics_top3_label), report.top3RatioPercent, Modifier.weight(1f))
            ConcentrationMetric(stringResource(R.string.analytics_top5_label), report.top5RatioPercent, Modifier.weight(1f))
        }
        Text(
            text = report.concentrationRiskText,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = if (report.top1RatioPercent >= BigDecimal("40")) colors.warning else colors.textSecondary,
        )

        // 3. 產業分布（自動排除 ETF）
        if (report.industryDistribution.isNotEmpty()) {
            HorizontalDivider(color = colors.cardBorder)
            Text(
                text = stringResource(R.string.analytics_industry_breakdown_title),
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                report.industryDistribution.forEach { item ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = colors.surfaceElevated,
                        border = BorderStroke(1.dp, colors.cardBorder),
                    ) {
                        FinancialText(
                            text = "${item.label} ${item.ratioPercent.formatFinancial(scale = 1)}%",
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }

        // 4. Top 3 排行榜
        if (report.topMarketValue.isNotEmpty()) {
            HorizontalDivider(color = colors.cardBorder)
            TopThreeSection(stringResource(R.string.analytics_top3_mv_title), report.topMarketValue, isPrivacyMode, trend = false)
            TopThreeSection(stringResource(R.string.analytics_top3_unrealized_title), report.topUnrealizedPnl, isPrivacyMode, trend = true)
            TopThreeSection(stringResource(R.string.analytics_top3_today_title), report.topTodayPnl, isPrivacyMode, trend = true)
        }
    }
}

@Composable
private fun ConcentrationMetric(
    label: String,
    percent: BigDecimal,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = InvestLifeTheme.colors.textSecondary,
        )
        FinancialText(
            amount = percent,
            style = InvestLifeTheme.financialTypography.listValue,
            scale = 1,
            suffix = "%",
        )
    }
}

@Composable
private fun TopThreeSection(
    title: String,
    items: List<RankedHoldingItem>,
    isPrivacyMode: Boolean,
    trend: Boolean,
) {
    val colors = InvestLifeTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        items.forEachIndexed { idx, item ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${idx + 1}. ${item.stockSymbol} ${item.stockName}".trim(),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                PrivacyMaskableText(
                    amount = item.value,
                    style = InvestLifeTheme.financialTypography.listValue,
                    trendColoring = trend,
                    isMasked = isPrivacyMode,
                    prefix = "NT$ ",
                )
            }
        }
    }
}
