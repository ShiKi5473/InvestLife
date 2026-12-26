package tw.com.investlife.ui.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.ui.components.DropdownChip
import tw.com.investlife.ui.components.DropdownOption
import tw.com.investlife.ui.components.EmptyStateCard
import tw.com.investlife.ui.components.ErrorStateCard
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.components.RecordRowGap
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

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            InvestLifeTopAppBar(
                title = stringResource(R.string.analytics_title),
                onNavigateBack = onNavigateBack,
                actions = {
                    // 只有一個帳戶時，彙總與單一帳戶相同
                    if (uiState.accounts.size > 1) {
                        AccountScopeChip(
                            accounts = uiState.accounts,
                            selectedAccountId = uiState.selectedAccountId,
                            onSelect = onSelectAccount,
                        )
                    }
                },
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

            // 各分頁保留自己的捲動位置與展開狀態
            val tabStates = rememberSaveableStateHolder()
            tabStates.SaveableStateProvider(uiState.mode.name) {
                val dailyState = rememberDailyMarketValueState(uiState.selectedAccountId)
                val sectionGap = Modifier.padding(bottom = spacing.elementSpacing - RecordRowGap)
                LazyColumn(
                    state = rememberLazyListState(),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        horizontal = spacing.screenHorizontal,
                        vertical = spacing.elementSpacing,
                    ),
                    verticalArrangement = Arrangement.spacedBy(RecordRowGap),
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
                            fundsAnalyticsItems(
                                report = report,
                                period = uiState.fundsPeriod,
                                selectionKey = uiState.selectedAccountId to uiState.fundsPeriod,
                                isPrivacyMode = uiState.isPrivacyMode,
                                onSelectPeriod = onSelectFundsPeriod,
                                itemModifier = sectionGap,
                            )
                        }
                    } else if (uiState.mode == AnalyticsMode.HEALTH) {
                        val facts = uiState.portfolioFacts
                        if (facts != null) {
                            healthCheckItems(
                                facts = facts,
                                stressReport = uiState.unifiedStressTest,
                                isPrivacyMode = uiState.isPrivacyMode,
                                onEditThresholds = { showThresholdsSheet = true },
                                onSelectStressTargetRatio = onSelectStressTargetRatio,
                                itemModifier = sectionGap,
                            )
                        }
                    } else {
                        val report = uiState.holdingsReport
                        if (report != null) {
                            holdingsAnalyticsItems(
                                uiState = uiState,
                                report = report,
                                onSelectTrendPeriod = onSelectTrendPeriod,
                                onSelectTrendScope = onSelectTrendScope,
                                onSelectTrendSymbol = onSelectTrendSymbol,
                                onSelectDonutDimension = onSelectDonutDimension,
                                itemModifier = sectionGap,
                            )
                            dailyMarketValueItems(
                                state = dailyState,
                                points = uiState.dailyValues,
                                isPrivacyMode = uiState.isPrivacyMode,
                                firstTransactionDate = uiState.firstTransactionDate,
                                backfillState = backfillState,
                                onStartBackfill = onStartHistoryBackfill,
                            )
                        }
                    }

                    item(key = "analytics_bottom_spacer", contentType = "Spacer") {
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountScopeChip(accounts: List<Account>, selectedAccountId: Long?, onSelect: (Long?) -> Unit) {
    val allLabel = stringResource(R.string.analytics_all_accounts)
    val options = remember(accounts, allLabel) {
        listOf(DropdownOption<Long?>(null, allLabel)) + accounts.map { DropdownOption<Long?>(it.id, it.name) }
    }
    DropdownChip(
        label = options.firstOrNull { it.value == selectedAccountId }?.label ?: allLabel,
        options = options,
        selected = selectedAccountId,
        onSelect = onSelect,
        contentDescription = stringResource(R.string.analytics_account_scope_desc),
        modifier = Modifier
            .padding(end = 12.dp)
            .widthIn(max = 180.dp),
        isHighlighted = selectedAccountId != null,
    )
}
