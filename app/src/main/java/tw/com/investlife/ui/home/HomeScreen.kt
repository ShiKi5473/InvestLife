package tw.com.investlife.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import tw.com.investlife.R
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.PendingDcaItem
import tw.com.investlife.ui.account.detail.AccountDetailTab
import tw.com.investlife.ui.account.detail.tabs.toBadgeTone
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.BrandLogoBadge
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PendingDcaSectionCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.time.Instant
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    onTogglePrivacy: () -> Unit,
    onToggleTheme: () -> Unit,
    onAddAccount: () -> Unit,
    onEditAccount: (Long) -> Unit,
    onDeleteAccount: (Long) -> Unit,
    onToggleIncludeInSummary: (Account) -> Unit,
    onOpenAccountDetail: (Long) -> Unit,
    onOpenPledgeOverview: () -> Unit = {},
    onOpenCreditLoans: () -> Unit = {},
    onOpenRecurringSchedules: () -> Unit = {},
    onConfirmPendingDca: (PendingDcaItem) -> Unit = {},
    onSkipPendingDca: (PendingDcaItem) -> Unit = {},
    onOpenAnalysis: () -> Unit,
    onOpenProfitCalculator: () -> Unit,
    onOpenStockSplitManage: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefreshQuotes: () -> Unit = {},
    onPullToRefreshQuotes: () -> Unit = onRefreshQuotes,
    onClearError: () -> Unit = {},
    onOpenAccountDetailWithTab: (Long, AccountDetailTab) -> Unit = { accountId, _ -> onOpenAccountDetail(accountId) },
    modifier: Modifier = Modifier,
) {
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var pendingDeleteAccount by remember { mutableStateOf<Account?>(null) }
    var mixedLiabilityTarget by remember { mutableStateOf<HomeLiabilityRoute.Mixed?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.errorMessage) {
        val message = uiState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onClearError()
    }

    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing

    ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = modifier,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BrandLogoBadge(
                        size = 46.dp,
                        contentDescription = "InvestLife Logo",
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = stringResource(R.string.home_drawer_subtitle),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.brandAccent,
                        )
                    }
                }
                HorizontalDivider(color = colors.cardBorder)
                Spacer(modifier = Modifier.height(8.dp))
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.pledge_drawer_item)) },
                    selected = false,
                    icon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenPledgeOverview()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.credit_loan_drawer_item)) },
                    selected = false,
                    icon = { Icon(Icons.Rounded.AccountBalanceWallet, contentDescription = null) },
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenCreditLoans()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.recurring_drawer_item)) },
                    selected = false,
                    icon = { Icon(Icons.Rounded.Repeat, contentDescription = null) },
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenRecurringSchedules()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.home_drawer_analysis)) },
                    selected = false,
                    icon = { Icon(Icons.AutoMirrored.Rounded.TrendingUp, contentDescription = null) },
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenAnalysis()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.home_drawer_calculator)) },
                    selected = false,
                    icon = { Icon(Icons.Rounded.Calculate, contentDescription = null) },
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenProfitCalculator()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.home_drawer_split)) },
                    selected = false,
                    icon = { Icon(Icons.AutoMirrored.Rounded.CallSplit, contentDescription = null) },
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenStockSplitManage()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.home_drawer_settings)) },
                    selected = false,
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenSettings()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        },
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            containerColor = colors.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(
                                imageVector = Icons.Rounded.Menu,
                                contentDescription = stringResource(R.string.home_open_drawer),
                                tint = colors.textPrimary,
                            )
                        }
                    },
                    title = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BrandLogoBadge(
                                size = 28.dp,
                                contentDescription = null,
                            )
                            Text(
                                text = stringResource(R.string.home_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = colors.background,
                    ),
                    actions = {
                        IconButton(
                            onClick = onRefreshQuotes,
                            enabled = !uiState.isRefreshingQuotes,
                        ) {
                            if (uiState.isRefreshingQuotes) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.brandAccent,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = stringResource(R.string.quote_refresh_action),
                                    tint = colors.textSecondary,
                                )
                            }
                        }
                        IconButton(onClick = onTogglePrivacy) {
                            Icon(
                                imageVector = if (uiState.isPrivacyMode) {
                                    Icons.Rounded.VisibilityOff
                                } else {
                                    Icons.Rounded.Visibility
                                },
                                contentDescription = stringResource(
                                    if (uiState.isPrivacyMode) R.string.common_show_amount else R.string.common_hide_amount,
                                ),
                                tint = colors.textSecondary,
                            )
                        }
                        val isDarkTheme = when (uiState.themeMode) {
                            ThemeMode.DARK -> true
                            ThemeMode.LIGHT -> false
                            ThemeMode.SYSTEM -> isSystemInDarkTheme()
                        }
                        IconButton(onClick = onToggleTheme) {
                            Icon(
                                imageVector = if (isDarkTheme) {
                                    Icons.Rounded.LightMode
                                } else {
                                    Icons.Rounded.DarkMode
                                },
                                contentDescription = stringResource(R.string.home_toggle_theme),
                                tint = colors.textSecondary,
                            )
                        }
                    },
                )
            },
            floatingActionButton = {
                FloatingActionButton(
                    onClick = onAddAccount,
                    containerColor = colors.brandAccent,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.home_add_account),
                    )
                }
            },
        ) { innerPadding ->
            PullToRefreshBox(
                isRefreshing = uiState.isUserRefreshing,
                onRefresh = onPullToRefreshQuotes,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        horizontal = spacing.screenHorizontal,
                        vertical = spacing.elementSpacing,
                    ),
                    verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
                ) {
                    if (uiState.isLoading && uiState.accounts.isEmpty()) {
                        item(key = "home_loading", contentType = "LoadingState") {
                            LoadingStateCard()
                        }
                    } else {
                        item(key = "home_hero_summary", contentType = "HeroSummary") {
                            val onLiabilityClick: () -> Unit = when (val route = uiState.summary.liabilityRoute) {
                                HomeLiabilityRoute.PledgeOverview -> onOpenPledgeOverview
                                HomeLiabilityRoute.CreditLoanManage -> onOpenCreditLoans
                                is HomeLiabilityRoute.AccountMargin -> {
                                    { onOpenAccountDetailWithTab(route.accountId, AccountDetailTab.FUNDS) }
                                }
                                is HomeLiabilityRoute.Mixed -> {
                                    { mixedLiabilityTarget = route }
                                }
                                HomeLiabilityRoute.None -> onOpenPledgeOverview
                            }
                            HomeHeroSummaryCard(
                                summary = uiState.summary,
                                isRefreshingQuotes = uiState.isRefreshingQuotes,
                                lastQuoteUpdatedMillis = uiState.lastQuoteUpdatedMillis,
                                isIntradayQuote = uiState.isIntradayQuote,
                                onOpenPledgeOverview = onLiabilityClick,
                            )
                        }

                        if (uiState.marginAlertAccounts.isNotEmpty()) {
                            item(key = "home_margin_alerts", contentType = "MarginAlerts") {
                                HomeMarginAlertsCard(
                                    alerts = uiState.marginAlertAccounts,
                                    onOpenAccountFunds = { accountId ->
                                        onOpenAccountDetailWithTab(accountId, AccountDetailTab.FUNDS)
                                    },
                                )
                            }
                        }

                        if (uiState.pendingDcaItems.isNotEmpty()) {
                            item(key = "home_pending_dca", contentType = "PendingDcaSection") {
                                PendingDcaSectionCard(
                                    items = uiState.pendingDcaItems,
                                    showAccountName = true,
                                    isPrivacyMode = uiState.isPrivacyMode,
                                    onConfirm = onConfirmPendingDca,
                                    onSkip = onSkipPendingDca,
                                )
                            }
                        }

                        item(key = "home_quick_cards", contentType = "QuickCards") {
                            val fallbackDividendAccountId = uiState.accounts
                                .firstOrNull { it.account.includeInSummary }
                                ?.account
                                ?.id
                                ?: uiState.accounts.firstOrNull()?.account?.id
                            val primaryDividendAccountId = uiState.monthlyDividend.primaryAccountId
                                ?: fallbackDividendAccountId
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
                            ) {
                                MetricCard(
                                    title = stringResource(R.string.home_quick_analysis_title),
                                    modifier = Modifier.weight(1f),
                                    onClick = onOpenAnalysis,
                                    headerTrailing = {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.TrendingUp,
                                            contentDescription = null,
                                            tint = colors.brandAccent,
                                        )
                                    },
                                ) {
                                    Text(
                                        text = stringResource(R.string.home_quick_analysis_subtitle),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = stringResource(R.string.home_quick_analysis_hint),
                                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                                        color = colors.textSecondary,
                                    )
                                }

                                MetricCard(
                                    title = stringResource(R.string.home_quick_dividend_title, uiState.monthlyDividend.yearMonthLabel),
                                    modifier = Modifier.weight(1f),
                                    onClick = primaryDividendAccountId?.let { id ->
                                        { onOpenAccountDetailWithTab(id, AccountDetailTab.DIVIDEND) }
                                    },
                                    headerTrailing = {
                                        Icon(
                                            imageVector = Icons.Rounded.Payments,
                                            contentDescription = null,
                                            tint = colors.warning,
                                        )
                                    },
                                ) {
                                    PrivacyMaskableText(
                                        amount = uiState.monthlyDividend.estimatedCashTotal,
                                        style = InvestLifeTheme.financialTypography.cardMetric,
                                        prefix = "NT$ ",
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = stringResource(
                                                R.string.home_dividend_records_format,
                                                uiState.monthlyDividend.recordCount,
                                            ),
                                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                                            color = colors.textSecondary,
                                        )
                                        PrivacyMaskableText(
                                            amount = uiState.monthlyDividend.estimatedStockSharesTotal,
                                            isMasked = uiState.isPrivacyMode,
                                            maskText = SHORT_PRIVACY_MASK,
                                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                                            color = colors.textSecondary,
                                            scale = 2,
                                            prefix = stringResource(R.string.home_dividend_stock_prefix),
                                            suffix = stringResource(R.string.common_shares_suffix),
                                        )
                                    }
                                }
                            }
                        }

                        item(key = "accounts_section_header", contentType = "SectionHeader") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.home_accounts_section, uiState.accounts.size),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                )
                                TextButton(onClick = onAddAccount) {
                                    Text(stringResource(R.string.home_add_account_btn))
                                }
                            }
                        }

                        if (uiState.accounts.isEmpty()) {
                            item(key = "accounts_empty", contentType = "EmptyState") {
                                MetricCard(
                                    title = stringResource(R.string.home_empty_accounts_title),
                                    onClick = onAddAccount,
                                    headerTrailing = {
                                        Icon(
                                            imageVector = Icons.Rounded.AccountBalance,
                                            contentDescription = null,
                                            tint = colors.brandAccent,
                                        )
                                    },
                                ) {
                                    Text(
                                        text = stringResource(R.string.home_empty_accounts_desc),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                        } else {
                            items(
                                items = uiState.accounts,
                                key = { card -> "account_${card.account.id}" },
                                contentType = { "AccountCard" },
                            ) { card ->
                                BrokerAccountSummaryCard(
                                    model = card,
                                    isPrivacyMode = uiState.isPrivacyMode,
                                    onClick = { onOpenAccountDetail(card.account.id) },
                                    onToggleIncludeInSummary = { onToggleIncludeInSummary(card.account) },
                                    onEdit = { onEditAccount(card.account.id) },
                                    onRequestDelete = { pendingDeleteAccount = card.account },
                                )
                            }
                        }

                        item(key = "recent_transactions_header", contentType = "SectionHeader") {
                            Text(
                                text = stringResource(R.string.home_recent_tx_header),
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                                modifier = Modifier.padding(top = spacing.microSpacing),
                            )
                        }

                        if (uiState.recentTransactions.isEmpty()) {
                            item(key = "recent_transactions_empty", contentType = "EmptyState") {
                                MetricCard(title = stringResource(R.string.home_empty_tx_title)) {
                                    Text(
                                        text = stringResource(R.string.home_empty_tx_desc),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                        } else {
                            items(
                                items = uiState.recentTransactions,
                                key = { tx -> "recent_tx_${tx.id}" },
                                contentType = { "RecentTransactionRow" },
                            ) { tx ->
                                val targetTab = when (tx.tradeType) {
                                    TradeType.STOCK_DIVIDEND -> AccountDetailTab.DIVIDEND
                                    TradeType.SELL_CASH, TradeType.SELL_MARGIN, TradeType.BUY_SHORT ->
                                        AccountDetailTab.REALIZED
                                    else -> AccountDetailTab.INVENTORY
                                }
                                RecentTransactionRowCard(
                                    tx = tx,
                                    onClick = { onOpenAccountDetailWithTab(tx.accountId, targetTab) },
                                )
                            }
                        }

                        item(key = "home_bottom_spacer", contentType = "Spacer") {
                            Spacer(modifier = Modifier.height(72.dp))
                        }
                    }
                }
            }
        }
    }

    pendingDeleteAccount?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteAccount = null },
            title = { Text(stringResource(R.string.home_delete_account_title_format, target.name)) },
            text = { Text(stringResource(R.string.home_delete_account_msg)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteAccount(target.id)
                        pendingDeleteAccount = null
                    },
                ) {
                    Text(stringResource(R.string.common_confirm_delete), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAccount = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    mixedLiabilityTarget?.let { mixed ->
        AlertDialog(
            onDismissRequest = { mixedLiabilityTarget = null },
            title = { Text(stringResource(R.string.home_liabilities_mixed_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (mixed.hasPledge) {
                        TextButton(
                            onClick = {
                                mixedLiabilityTarget = null
                                onOpenPledgeOverview()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.home_liabilities_mixed_pledge))
                        }
                    }
                    if (mixed.hasCredit) {
                        TextButton(
                            onClick = {
                                mixedLiabilityTarget = null
                                onOpenCreditLoans()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.home_liabilities_mixed_credit))
                        }
                    }
                    mixed.marginAccountId?.let { marginAccId ->
                        TextButton(
                            onClick = {
                                mixedLiabilityTarget = null
                                onOpenAccountDetailWithTab(marginAccId, AccountDetailTab.FUNDS)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.home_liabilities_mixed_margin))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { mixedLiabilityTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun HomeHeroSummaryCard(
    summary: HomeSummaryUiModel,
    isRefreshingQuotes: Boolean = false,
    lastQuoteUpdatedMillis: Long? = null,
    isIntradayQuote: Boolean = false,
    onOpenPledgeOverview: () -> Unit = {},
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val timeFormatter = remember { DateTimeFormatter.ofPattern("MM/dd HH:mm") }

    MetricCard(
        title = stringResource(R.string.home_summary_card_title_format, summary.includedAccountCount),
        featured = true,
        headerTrailing = {
            if (summary.showAnnualizedReturn) {
                ProfitLossBadge(
                    text = "XIRR ${summary.annualizedXirrPercent.toPlainString()}%",
                    tone = BadgeTone.BRAND,
                )
            }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(spacing.microSpacing),
            ) {
                Text(
                    text = stringResource(R.string.home_total_net_asset_value),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = summary.totalPresentValue,
                    style = InvestLifeTheme.financialTypography.primaryAsset,
                    prefix = "NT$ ",
                )
                if (summary.totalLiabilities.signum() > 0) {
                    Surface(
                        onClick = onOpenPledgeOverview,
                        shape = RoundedCornerShape(8.dp),
                        color = colors.warningContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.home_outstanding_liabilities),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.warning,
                            )
                            PrivacyMaskableText(
                                amount = summary.totalLiabilities,
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textPrimary,
                                prefix = "NT$ ",
                            )
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = stringResource(R.string.home_liabilities_tap_hint),
                                tint = colors.warning,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(spacing.microSpacing),
            ) {
                Text(
                    text = stringResource(R.string.home_total_invested_capital),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = summary.totalInvestedCapital,
                    style = InvestLifeTheme.financialTypography.cardMetric,
                    color = colors.textSecondary,
                    prefix = "NT$ ",
                )
            }
        }

        HorizontalDivider(color = colors.cardBorder)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(spacing.microSpacing),
            ) {
                Text(
                    text = stringResource(R.string.home_today_pnl),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PrivacyMaskableText(
                        amount = summary.todayPnl,
                        style = InvestLifeTheme.financialTypography.cardMetric,
                        trendColoring = true,
                        prefix = "NT$ ",
                    )
                }
                ProfitLossBadge(value = summary.todayPnlPercent)
            }

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(spacing.microSpacing),
            ) {
                Text(
                    text = stringResource(R.string.home_account_total_pnl),
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
                PrivacyMaskableText(
                    amount = summary.totalPnl,
                    style = InvestLifeTheme.financialTypography.cardMetric,
                    trendColoring = true,
                    prefix = "NT$ ",
                )
                ProfitLossBadge(value = summary.totalReturnRatePercent)
            }
        }
        if (isRefreshingQuotes || lastQuoteUpdatedMillis != null) {
            val statusText = if (isRefreshingQuotes) {
                stringResource(R.string.quote_refreshing)
            } else {
                val formatted = Instant.ofEpochMilli(lastQuoteUpdatedMillis!!)
                    .atZone(WorkScheduler.TAIPEI_ZONE)
                    .format(timeFormatter)
                stringResource(
                    if (isIntradayQuote) R.string.quote_updated_intraday else R.string.quote_updated_closing,
                    formatted,
                )
            }
            Text(
                text = statusText,
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = colors.textMuted,
            )
        }
    }
}

@Composable
private fun BrokerAccountSummaryCard(
    model: AccountCardUiModel,
    isPrivacyMode: Boolean,
    onClick: () -> Unit,
    onToggleIncludeInSummary: () -> Unit,
    onEdit: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    var menuExpanded by remember { mutableStateOf(false) }
    var metricsExpanded by rememberSaveable(model.account.id) { mutableStateOf(false) }
    val m = model.metrics

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(spacing.cardCornerRadius),
        color = colors.cardBackground,
        border = BorderStroke(1.dp, colors.cardBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.cardPadding),
            verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            // 標題列與右側管理選單
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(18.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(colors.brandAccent),
                    )
                    Text(
                        text = model.account.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ProfitLossBadge(
                        text = stringResource(
                            if (model.account.includeInSummary) R.string.home_included_badge else R.string.home_excluded_badge,
                        ),
                        tone = if (model.account.includeInSummary) BadgeTone.BRAND else BadgeTone.FLAT,
                    )
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.home_account_options_desc),
                            tint = colors.textSecondary,
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (model.account.includeInSummary) {
                                            R.string.home_menu_exclude_summary
                                        } else {
                                            R.string.home_menu_include_summary
                                        },
                                    ),
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleIncludeInSummary()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.home_menu_edit_account)) },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.home_menu_delete_account), color = colors.danger) },
                            onClick = {
                                menuExpanded = false
                                onRequestDelete()
                            },
                        )
                    }
                }
            }

            // 視覺重點列：帳戶現值 + 整體報酬率 + 未實現損益
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.home_net_asset_value),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    PrivacyMaskableText(
                        amount = m.netAssetValue,
                        style = InvestLifeTheme.financialTypography.primaryAsset,
                        isMasked = isPrivacyMode,
                        prefix = "NT$ ",
                    )
                    if (m.totalLiabilities.signum() > 0) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.home_outstanding_liabilities),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                            )
                            PrivacyMaskableText(
                                amount = m.totalLiabilities,
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.textSecondary,
                                isMasked = isPrivacyMode,
                                prefix = "NT$ ",
                            )
                        }
                    }
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ProfitLossBadge(
                        value = m.totalReturnRatePercent,
                        isMasked = isPrivacyMode,
                    )
                    PrivacyMaskableText(
                        amount = m.unrealizedPnl,
                        style = InvestLifeTheme.financialTypography.cardMetric,
                        trendColoring = true,
                        isMasked = isPrivacyMode,
                        prefix = stringResource(R.string.home_unrealized_prefix),
                    )
                }
            }

            HorizontalDivider(color = colors.cardBorder)

            // 核心指標列預設展示，其餘 6 項進階指標可按需展開
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricGridRow(
                    items = listOf(
                        GridMetricItem(stringResource(R.string.home_today_pnl), model.todayPnl, trend = true),
                        GridMetricItem(stringResource(R.string.home_metric_cash_balance), m.cashBalance, trend = false),
                        GridMetricItem(stringResource(R.string.home_metric_stock_mv), m.stockMarketValue, trend = false),
                    ),
                    isPrivacyMode = isPrivacyMode,
                )
                AnimatedVisibility(visible = metricsExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetricGridRow(
                            items = listOf(
                                GridMetricItem(stringResource(R.string.home_metric_invested_capital), m.investedCapital, trend = false),
                                GridMetricItem(
                                    label = stringResource(R.string.home_metric_xirr),
                                    amount = m.annualizedReturnXirrPercent,
                                    trend = true,
                                    isPercent = true,
                                ),
                                GridMetricItem(stringResource(R.string.home_metric_realized_pnl), m.realizedPnl, trend = true),
                            ),
                            isPrivacyMode = isPrivacyMode,
                        )
                        MetricGridRow(
                            items = listOf(
                                GridMetricItem(stringResource(R.string.home_metric_received_cash_div), m.receivedCashDividend, trend = false),
                                GridMetricItem(stringResource(R.string.home_metric_withdrawable_profit), m.withdrawableProfit, trend = false),
                                GridMetricItem(stringResource(R.string.home_metric_withdrawn_profit), m.withdrawnProfit, trend = false),
                            ),
                            isPrivacyMode = isPrivacyMode,
                        )
                    }
                }
                TextButton(
                    onClick = { metricsExpanded = !metricsExpanded },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (metricsExpanded) R.string.home_collapse_metrics else R.string.home_expand_metrics,
                        ),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.brandAccent,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (metricsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = colors.brandAccent,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

private data class GridMetricItem(
    val label: String,
    val amount: BigDecimal,
    val trend: Boolean,
    val isPercent: Boolean = false,
)

@Composable
private fun MetricGridRow(
    items: List<GridMetricItem>,
    isPrivacyMode: Boolean,
) {
    val colors = InvestLifeTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item ->
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.label,
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PrivacyMaskableText(
                    amount = item.amount,
                    style = InvestLifeTheme.financialTypography.listValue,
                    isMasked = isPrivacyMode,
                    trendColoring = item.trend,
                    scale = if (item.isPercent) 2 else 0,
                    suffix = if (item.isPercent) "%" else "",
                )
            }
        }
    }
}

@Composable
private fun RecentTransactionRowCard(
    tx: RecentTransactionUiModel,
    onClick: () -> Unit,
) {
    val colors = InvestLifeTheme.colors
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    MetricCard(
        title = "${tx.accountName} · ${tx.date.format(dateFormatter)}",
        onClick = onClick,
        headerTrailing = {
            ProfitLossBadge(
                text = tx.tradeType.toDisplayLabel(),
                tone = if (tx.tradeType.isBuySide) BadgeTone.PROFIT else BadgeTone.LOSS,
                isMasked = false,
            )
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${tx.stockSymbol} ${tx.stockName}",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FinancialText(
                    text = if (InvestLifeTheme.isPrivacyMode) {
                        SHORT_PRIVACY_MASK
                    } else {
                        stringResource(
                            R.string.home_recent_tx_detail_format,
                            tx.shares.stripTrailingZeros().toPlainString(),
                            tx.price.toPlainString(),
                        )
                    },
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
            }
            PrivacyMaskableText(
                amount = tx.netAmount,
                style = InvestLifeTheme.financialTypography.cardMetric,
                prefix = "NT$ ",
            )
        }
    }
}

@Composable
private fun HomeMarginAlertsCard(
    alerts: List<MarginAlertAccountUiModel>,
    onOpenAccountFunds: (Long) -> Unit,
) {
    val colors = InvestLifeTheme.colors
    MetricCard(title = stringResource(R.string.home_margin_alert_section_title)) {
        alerts.forEachIndexed { index, alert ->
            if (index > 0) {
                HorizontalDivider(color = colors.cardBorder)
            }
            val ratioText = alert.maintenanceRatioPercent
                ?.let { "${it.formatFinancial(scale = 2)}%" }
                ?: stringResource(R.string.pledge_ratio_placeholder)
            val detailText = if (alert.missingQuoteSymbols.isNotEmpty()) {
                stringResource(
                    R.string.home_margin_alert_missing_quote_format,
                    alert.missingQuoteSymbols.joinToString("、"),
                )
            } else {
                stringResource(
                    R.string.home_margin_alert_detail_format,
                    alert.maintenanceRatioPercent?.formatFinancial(scale = 2)
                        ?: stringResource(R.string.pledge_ratio_placeholder),
                    alert.warningRatioPercent.formatFinancial(),
                    alert.callRatioPercent.formatFinancial(),
                )
            }
            Surface(
                onClick = { onOpenAccountFunds(alert.accountId) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceElevated,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = alert.accountName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = detailText,
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                    }
                    ProfitLossBadge(
                        text = ratioText,
                        tone = alert.riskLevel.toBadgeTone(),
                        isMasked = false,
                    )
                }
            }
        }
    }
}

@Composable
fun TradeType.toDisplayLabel(): String = when (this) {
    TradeType.BUY_CASH -> stringResource(R.string.trade_type_buy_cash)
    TradeType.SELL_CASH -> stringResource(R.string.trade_type_sell_cash)
    TradeType.BUY_MARGIN -> stringResource(R.string.trade_type_buy_margin)
    TradeType.SELL_MARGIN -> stringResource(R.string.trade_type_sell_margin)
    TradeType.SELL_SHORT -> stringResource(R.string.trade_type_sell_short)
    TradeType.BUY_SHORT -> stringResource(R.string.trade_type_buy_short)
    TradeType.DAY_TRADE_SELL_FIRST -> stringResource(R.string.trade_type_day_trade_sell_first)
    TradeType.DAY_TRADE_BUY_FIRST -> stringResource(R.string.trade_type_day_trade_buy_first)
    TradeType.DAY_TRADE_MARGIN_BUY -> stringResource(R.string.trade_type_day_trade_margin_buy)
    TradeType.DAY_TRADE_SHORT_SELL -> stringResource(R.string.trade_type_day_trade_short_sell)
    TradeType.STOCK_DIVIDEND -> stringResource(R.string.trade_type_stock_dividend)
}
