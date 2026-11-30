package tw.com.investlife.ui.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.CapitalActivityLevel
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.FundsAnalyticsReport
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.HoldingsAnalyticsReport
import tw.com.investlife.domain.analytics.RankedHoldingItem
import tw.com.investlife.domain.analytics.WithdrawalHealthStatus
import tw.com.investlife.ui.analytics.charts.AnalyticsAreaLineChart
import tw.com.investlife.ui.analytics.charts.HoldingsDonutChart
import tw.com.investlife.ui.analytics.charts.PeriodFundsColumnChart
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal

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
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    var modeDropdownOpen by remember { mutableStateOf(false) }
    var accountDropdownOpen by remember { mutableStateOf(false) }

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
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                            tint = colors.textPrimary,
                        )
                    }
                },
                title = {
                    Text(
                        text = stringResource(R.string.analytics_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // 頂部雙下拉切換列：分析維度 + 帳戶範圍
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.screenHorizontal, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    OutlinedButton(
                        onClick = { modeDropdownOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = stringResource(uiState.mode.labelRes),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(
                        expanded = modeDropdownOpen,
                        onDismissRequest = { modeDropdownOpen = false },
                    ) {
                        AnalyticsMode.entries.forEach { mode ->
                            DropdownMenuItem(
                                text = { Text(stringResource(mode.labelRes)) },
                                onClick = {
                                    modeDropdownOpen = false
                                    onSelectMode(mode)
                                },
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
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
                            onClick = {
                                accountDropdownOpen = false
                                onSelectAccount(null)
                            },
                        )
                        uiState.accounts.forEach { account ->
                            DropdownMenuItem(
                                text = { Text(account.name) },
                                onClick = {
                                    accountDropdownOpen = false
                                    onSelectAccount(account.id)
                                },
                            )
                        }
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
                if (uiState.mode == AnalyticsMode.FUNDS) {
                    val report = uiState.fundsReport
                    if (report != null) {
                        item(key = "funds_insight_card", contentType = "FundsInsight") {
                            FundsInsightCard(
                                report = report,
                                isPrivacyMode = uiState.isPrivacyMode,
                            )
                        }
                        item(key = "funds_period_bar_chart", contentType = "FundsBarChart") {
                            MetricCard(
                                title = stringResource(R.string.analytics_funds_bar_title),
                                headerTrailing = {
                                    PeriodSegmentedSelector(
                                        selected = uiState.fundsPeriod,
                                        onSelect = onSelectFundsPeriod,
                                    )
                                },
                            ) {
                                PeriodFundsColumnChart(
                                    points = report.periodFlowSeries,
                                    isPrivacyMode = uiState.isPrivacyMode,
                                )
                            }
                        }
                        item(key = "funds_cumulative_line_chart", contentType = "FundsAreaChart") {
                            MetricCard(title = stringResource(R.string.analytics_funds_line_title)) {
                                AnalyticsAreaLineChart(
                                    points = report.cumulativeCapitalSeries,
                                    primaryTitle = "累積資金",
                                    secondaryTitle = null,
                                    isPrivacyMode = uiState.isPrivacyMode,
                                )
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
                            MetricCard(
                                title = stringResource(R.string.analytics_holdings_trend_title),
                                headerTrailing = {
                                    PeriodSegmentedSelector(
                                        selected = uiState.trendPeriod,
                                        onSelect = onSelectTrendPeriod,
                                    )
                                },
                            ) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(HoldingTrendScope.entries, key = { it.name }) { scope ->
                                        FilterChip(
                                            selected = uiState.trendScope == scope,
                                            onClick = { onSelectTrendScope(scope) },
                                            label = { Text(scope.label) },
                                        )
                                    }
                                }
                                if (uiState.trendScope == HoldingTrendScope.SINGLE_STOCK &&
                                    report.availableTrendSymbols.isNotEmpty()
                                ) {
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
                                AnalyticsAreaLineChart(
                                    points = report.trendSeries,
                                    primaryTitle = "總市值",
                                    secondaryTitle = "累計損益",
                                    isPrivacyMode = uiState.isPrivacyMode,
                                )
                            }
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
) {
    SingleChoiceSegmentedButtonRow {
        AnalyticsPeriod.entries.forEachIndexed { index, period ->
            SegmentedButton(
                selected = selected == period,
                onClick = { onSelect(period) },
                shape = SegmentedButtonDefaults.itemShape(
                    index = index,
                    count = AnalyticsPeriod.entries.size,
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
    val healthTone = when (report.healthStatus) {
        WithdrawalHealthStatus.HEALTHY -> BadgeTone.LOSS // 台股綠代表健康安全
        WithdrawalHealthStatus.CAUTION -> BadgeTone.WARNING
        WithdrawalHealthStatus.WARNING -> BadgeTone.PROFIT
    }
    val activityTone = when (report.activityLevel) {
        CapitalActivityLevel.HIGH -> BadgeTone.BRAND
        CapitalActivityLevel.MODERATE -> BadgeTone.LOSS
        CapitalActivityLevel.LOW -> BadgeTone.FLAT
    }

    MetricCard(
        title = stringResource(R.string.analytics_funds_insight_title),
        featured = true,
        headerTrailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProfitLossBadge(text = "提領${report.healthStatus.label}", tone = healthTone)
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
                        "•••• / ••••"
                    } else {
                        "${report.totalDeposited.toPlainString()} / ${report.totalWithdrawn.toPlainString()}"
                    },
                    style = InvestLifeTheme.financialTypography.listValue,
                )
            }
        }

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
                    text = "提領獲利 ${report.withdrawnProfitRatioPercent.toPlainString()}%",
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.warning,
                )
                FinancialText(
                    text = "新投入本金 ${report.newCapitalRatioPercent.toPlainString()}%",
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.brandAccent,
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

        HorizontalDivider(color = colors.cardBorder)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "已提領獲利",
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = report.withdrawnProfitNet,
                    style = InvestLifeTheme.financialTypography.listValue,
                    isMasked = isPrivacyMode,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "已提領本金",
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = report.withdrawnCapitalTotal,
                    style = InvestLifeTheme.financialTypography.listValue,
                    isMasked = isPrivacyMode,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.End,
            ) {
                Text(
                    text = "待回補金額",
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = report.pendingReplenishAmount,
                    style = InvestLifeTheme.financialTypography.listValue,
                    color = if (report.pendingReplenishAmount > BigDecimal.ZERO) colors.profit else colors.textPrimary,
                    isMasked = isPrivacyMode,
                )
            }
        }

        Text(
            text = report.healthAdvice,
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        Text(
            text = "活躍度評級：${report.activityDescription}",
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textMuted,
        )
    }
}

@Composable
private fun HoldingsInsightCard(
    report: HoldingsAnalyticsReport,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors

    MetricCard(
        title = stringResource(R.string.analytics_holdings_insight_title),
        featured = true,
    ) {
        // 1. 商品類別占比條（個股 / ETF / 債券）
        Text(
            text = "商品類別占比（個股 / ETF / 債券）",
            style = InvestLifeTheme.financialTypography.secondaryLabel,
            color = colors.textSecondary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            report.categoryBreakdown.forEach { cat ->
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = cat.label,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    FinancialText(
                        amount = cat.ratioPercent,
                        style = InvestLifeTheme.financialTypography.listValue,
                        scale = 1,
                        suffix = "%",
                    )
                }
            }
        }

        val barColors = listOf(
            colors.brandAccent,
            if (colors.isDark) Color(0xFFF0E8DA) else Color(0xFF5C5346),
            colors.warning,
        )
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
            ConcentrationMetric("最大單一持股", report.top1RatioPercent, Modifier.weight(1f))
            ConcentrationMetric("前 3 大占比", report.top3RatioPercent, Modifier.weight(1f))
            ConcentrationMetric("前 5 大占比", report.top5RatioPercent, Modifier.weight(1f))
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
                text = "個股產業分布（已自動排除 ETF／債券）",
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textSecondary,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(report.industryDistribution, key = { it.label }) { item ->
                    ProfitLossBadge(
                        text = "${item.label} ${item.ratioPercent.toPlainString()}%",
                        tone = BadgeTone.BRAND,
                    )
                }
            }
        }

        // 4. Top 3 排行榜
        if (report.topMarketValue.isNotEmpty()) {
            HorizontalDivider(color = colors.cardBorder)
            TopThreeSection("市值 Top 3", report.topMarketValue, isPrivacyMode, trend = false)
            TopThreeSection("未實現損益 Top 3", report.topUnrealizedPnl, isPrivacyMode, trend = true)
            TopThreeSection("今日損益 Top 3", report.topTodayPnl, isPrivacyMode, trend = true)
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
