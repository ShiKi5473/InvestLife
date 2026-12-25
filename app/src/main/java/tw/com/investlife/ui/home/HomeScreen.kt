package tw.com.investlife.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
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
import tw.com.investlife.ui.components.BrandLogoBadge
import tw.com.investlife.ui.components.LabeledAmount
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PendingDcaSectionCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme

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
            HomeDrawer(
                items = listOf(
                    HomeDrawerItem(stringResource(R.string.home_drawer_analysis), Icons.AutoMirrored.Rounded.TrendingUp, onOpenAnalysis),
                    HomeDrawerItem(stringResource(R.string.pledge_drawer_item), Icons.Rounded.Lock, onOpenPledgeOverview),
                    HomeDrawerItem(stringResource(R.string.credit_loan_drawer_item), Icons.Rounded.AccountBalanceWallet, onOpenCreditLoans),
                    HomeDrawerItem(stringResource(R.string.recurring_drawer_item), Icons.Rounded.Repeat, onOpenRecurringSchedules),
                    HomeDrawerItem(stringResource(R.string.home_drawer_calculator), Icons.Rounded.Calculate, onOpenProfitCalculator),
                    HomeDrawerItem(stringResource(R.string.home_drawer_split), Icons.AutoMirrored.Rounded.CallSplit, onOpenStockSplitManage),
                    HomeDrawerItem(stringResource(R.string.home_drawer_settings), Icons.Rounded.Settings, onOpenSettings),
                ),
                onItemSelected = { scope.launch { drawerState.close() } },
            )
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
                                onOpenLiabilities = onLiabilityClick,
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
                            HomeQuickTiles(
                                dividend = uiState.monthlyDividend,
                                onOpenAnalysis = onOpenAnalysis,
                                onOpenDividends = primaryDividendAccountId?.let { id ->
                                    { onOpenAccountDetailWithTab(id, AccountDetailTab.DIVIDEND) }
                                },
                            )
                        }

                        item(key = "accounts_section_header", contentType = "SectionHeader") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.home_accounts_section),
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
                            item(key = "recent_transactions", contentType = "RecentTransactions") {
                                RecentTransactionsCard(
                                    transactions = uiState.recentTransactions,
                                    onOpenTransaction = { tx ->
                                        onOpenAccountDetailWithTab(tx.accountId, tx.tradeType.accountDetailTab)
                                    },
                                )
                            }
                        }

                        item(key = "home_bottom_spacer", contentType = "Spacer") {
                            Spacer(modifier = Modifier.height(16.dp))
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

/** 投資分析與本月股利的捷徑；沒有配股時不顯示配股數。 */
@Composable
private fun HomeQuickTiles(
    dividend: MonthlyDividendEstimateUiModel,
    onOpenAnalysis: () -> Unit,
    onOpenDividends: (() -> Unit)?,
) {
    val colors = InvestLifeTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(InvestLifeTheme.spacing.elementSpacing),
    ) {
        QuickTile(icon = Icons.AutoMirrored.Rounded.TrendingUp, onClick = onOpenAnalysis) {
            Text(
                text = stringResource(R.string.home_quick_analysis_title),
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary,
            )
        }
        QuickTile(icon = Icons.Rounded.Payments, onClick = onOpenDividends) {
            LabeledAmount(
                label = stringResource(R.string.home_quick_dividend_title),
                amount = dividend.estimatedCashTotal,
                prefix = "NT$ ",
            )
            if (dividend.estimatedStockSharesTotal.signum() > 0) {
                PrivacyMaskableText(
                    amount = dividend.estimatedStockSharesTotal,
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

@Composable
private fun RowScope.QuickTile(
    icon: ImageVector,
    onClick: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = InvestLifeTheme.colors
    Surface(
        onClick = { onClick?.invoke() },
        enabled = onClick != null,
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
        shape = RoundedCornerShape(InvestLifeTheme.spacing.cardCornerRadius),
        color = colors.cardBackground,
        border = BorderStroke(1.dp, colors.cardBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = colors.brandAccent, modifier = Modifier.size(20.dp))
            Column(content = content)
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
