package tw.com.investlife.ui.account.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Paid
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import tw.com.investlife.R
import tw.com.investlife.domain.input.ParseResult
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.usecase.CashFlowInputMode
import tw.com.investlife.domain.usecase.CashFlowPreview
import tw.com.investlife.domain.usecase.DividendCalculationResult
import tw.com.investlife.domain.usecase.EditTradeRequest
import tw.com.investlife.domain.usecase.LotAllocation
import tw.com.investlife.domain.usecase.PendingDcaItem
import tw.com.investlife.domain.usecase.TradeCostBreakdown
import tw.com.investlife.ui.account.detail.tabs.AccountDividendTab
import tw.com.investlife.ui.account.detail.tabs.AccountFundsTab
import tw.com.investlife.ui.account.detail.tabs.AccountInventoryTab
import tw.com.investlife.ui.account.detail.tabs.AccountPledgeTab
import tw.com.investlife.ui.account.detail.tabs.AccountRealizedTab
import tw.com.investlife.ui.account.detail.tabs.AddBuyTradeBottomSheet
import tw.com.investlife.ui.account.detail.tabs.AddCashFlowBottomSheet
import tw.com.investlife.ui.account.detail.tabs.AddSellTradeBottomSheet
import tw.com.investlife.ui.account.detail.tabs.DividendEditorBottomSheet
import tw.com.investlife.ui.account.detail.tabs.EditTradeBottomSheet
import tw.com.investlife.ui.account.detail.tabs.PledgeLoanEditorBottomSheet
import tw.com.investlife.ui.account.detail.tabs.TradeDetailDialog
import tw.com.investlife.ui.account.detail.tabs.TradeReplayConfirmDialog
import tw.com.investlife.ui.account.detail.tabs.UpdateQuotePriceBottomSheet
import tw.com.investlife.ui.account.detail.tabs.toBadgeTone
import tw.com.investlife.ui.components.ActionErrorDialog
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.DropdownChip
import tw.com.investlife.ui.components.DropdownOption
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.components.OverflowMenu
import tw.com.investlife.ui.components.OverflowMenuItem
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountDetailScreen(
    uiState: AccountDetailUiState,
    onNavigateBack: () -> Unit,
    onSelectTab: (AccountDetailTab) -> Unit,
    onSelectDateRange: (DateRangeFilter) -> Unit,
    onUpdateSelectedStocks: (Set<String>) -> Unit,
    onUpdateCashFlowSort: (CashFlowSortOption) -> Unit,
    onUpdateHoldingSort: (HoldingSortField, SortDirection) -> Unit,
    onUpdateRealizedSort: (RealizedSortOption) -> Unit,
    onUpdateDividendSort: (DividendSortOption) -> Unit,
    onTogglePrivacy: () -> Unit,
    onPersistManualOrder: (List<String>) -> Unit,
    onPreviewCashFlow: (CashFlowInputMode, BigDecimal) -> CashFlowPreview,
    onRecordCashFlow: (CashFlowInputMode, BigDecimal, LocalDate, String, onSuccess: () -> Unit, onComplete: () -> Unit) -> Unit,
    onDeleteCashFlow: (Long) -> Unit,
    tradeDetail: TradeDetailUiModel?,
    pendingTradeReplay: PendingTradeReplayUiModel? = null,
    onConfirmTradeReplay: () -> Unit = {},
    onDismissTradeReplay: () -> Unit = {},
    onOpenTradeDetail: (transactionId: Long) -> Unit,
    onCloseTradeDetail: () -> Unit,
    editingTrade: Transaction? = null,
    onOpenEditTrade: (Transaction) -> Unit = {},
    onCloseEditTrade: () -> Unit = {},
    onEditTrade: (EditTradeRequest, onSuccess: () -> Unit, onComplete: () -> Unit) -> Unit = { _, _, _ -> },
    onDeleteTrade: (transactionId: Long) -> Unit,
    onPreviewTradeCost: (String, TradeType, BigDecimal, BigDecimal, LocalDate) -> TradeCostBreakdown?,
    onPreviewCloseTrade: (
        holding: SellableHoldingOption,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        selectedLotAllocations: List<LotAllocation>?,
    ) -> Transaction?,
    onPreviewBackdatedCloseTrade: suspend (
        holding: SellableHoldingOption,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        selectedLotAllocations: List<LotAllocation>?,
    ) -> Transaction?,
    onExecuteTrade: (
        stockSymbol: String,
        stockName: String,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        note: String,
        selectedLotAllocations: List<LotAllocation>?,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit,
    onUpdateQuotePrice: (String, String, BigDecimal, BigDecimal, BigDecimal) -> Unit,
    onCalculateDividendPreview: (BigDecimal, BigDecimal, BigDecimal, BigDecimal, BigDecimal?) -> DividendCalculationResult,
    onSaveDividend: (Dividend, onSuccess: () -> Unit, onComplete: () -> Unit) -> Unit,
    onDeleteDividend: (Long) -> Unit,
    onRefreshQuotes: () -> Unit = {},
    onPullToRefreshQuotes: () -> Unit = onRefreshQuotes,
    onClearError: () -> Unit,
    onSavePledgeLoan: (
        existingLoanId: Long?,
        lender: String,
        loanType: PledgeLoanType,
        annualRatePercent: BigDecimal,
        warningRatio: BigDecimal,
        callRatio: BigDecimal,
        startDate: LocalDate,
        maturityDate: LocalDate?,
        note: String,
        initialCollateral: PledgeCollateral?,
        initialDrawAmount: BigDecimal?,
        initialDrawAffectsCash: Boolean,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
    onDeletePledgeLoan: (Long) -> Unit = {},
    onSetPledgeLoanStatus: (PledgeLoan, PledgeLoanStatus) -> Unit = { _, _ -> },
    onAddPledgeEvent: (
        loanId: Long,
        type: PledgeLoanEventType,
        amount: BigDecimal,
        date: LocalDate,
        affectsAccountCash: Boolean,
        note: String,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onDeletePledgeEvent: (Long) -> Unit = {},
    onAddPledgeCollateral: (
        loanId: Long,
        stockSymbol: String,
        stockName: String,
        shares: BigDecimal,
        source: PledgeCollateralSource,
        pledgedDate: LocalDate,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onReleasePledgeCollateral: (PledgeCollateral) -> Unit = {},
    onOpenRecurringSchedules: () -> Unit = {},
    onConfirmPendingDcaTrade: (
        scheduleId: Long,
        dueDate: LocalDate,
        stockSymbol: String,
        stockName: String,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        date: LocalDate,
        note: String,
        selectedLotAllocations: List<LotAllocation>?,
        onSuccess: () -> Unit,
        onComplete: () -> Unit,
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
    onSkipPendingDca: (Long, LocalDate) -> Unit = { _, _ -> },
    onConsumeAutoOpenPendingDca: () -> Unit = {},
    onRecordFailedParse: (ParseResult) -> Unit = {},
    statementImportState: StatementImportUiState = StatementImportUiState(),
    onStartStatementOcr: (android.net.Uri, Boolean) -> Unit = { _, _ -> },
    onToggleStatementCandidate: (String) -> Unit = {},
    onConfirmBatchStatementImport: ((Int) -> Unit) -> Unit = {},
    onResetStatementImport: () -> Unit = {},
    onStatementCandidateRecorded: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingImportedCount by remember { mutableStateOf<Int?>(null) }
    val importedSnackbarText = pendingImportedCount?.let { count ->
        stringResource(R.string.statement_import_done_format, count)
    }
    LaunchedEffect(importedSnackbarText) {
        importedSnackbarText?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            pendingImportedCount = null
        }
    }
    pendingTradeReplay?.let { pending ->
        TradeReplayConfirmDialog(
            preview = pending.preview,
            isPrivacyMode = InvestLifeTheme.isPrivacyMode,
            isSubmitting = pending.isSubmitting,
            onConfirm = onConfirmTradeReplay,
            onDismiss = onDismissTradeReplay,
        )
    }
    tradeDetail?.let { detail ->
        TradeDetailDialog(
            detail = detail,
            isPrivacyMode = InvestLifeTheme.isPrivacyMode,
            onEdit = {
                onOpenEditTrade(detail.transaction)
                onCloseTradeDetail()
            },
            onDelete = { onDeleteTrade(detail.transaction.id) },
            onDismiss = onCloseTradeDetail,
        )
    }
    editingTrade?.let { target ->
        EditTradeBottomSheet(
            transaction = target,
            isPrivacyMode = InvestLifeTheme.isPrivacyMode,
            onDismissRequest = onCloseEditTrade,
            onPreviewCost = onPreviewTradeCost,
            onSubmitEdit = onEditTrade,
        )
    }
    ActionErrorDialog(message = uiState.errorMessage, onDismiss = onClearError)

    var showStockSearchSheet by rememberSaveable { mutableStateOf(false) }
    var showSortSheet by rememberSaveable { mutableStateOf(false) }
    var showAddActionSheet by rememberSaveable { mutableStateOf(false) }
    var showQuickEntrySheet by rememberSaveable { mutableStateOf(false) }
    var showStatementImportSheet by rememberSaveable { mutableStateOf(false) }
    var quickEntryTarget by remember { mutableStateOf<QuickEntryTarget?>(null) }
    // 從截圖清單開啟單筆表單時記下是哪一筆，存檔成功後把它標成已記錄
    var quickEntryCandidateId by remember { mutableStateOf<String?>(null) }
    var editingQuoteTarget by remember { mutableStateOf<InventoryHoldingUiModel?>(null) }
    var editingDividendTarget by remember { mutableStateOf<Dividend?>(null) }
    var quickBuyTarget by remember { mutableStateOf<InventoryHoldingUiModel?>(null) }
    var quickSellTarget by remember { mutableStateOf<InventoryHoldingUiModel?>(null) }
    var quickDividendTarget by remember { mutableStateOf<InventoryHoldingUiModel?>(null) }
    var confirmingDcaItem by remember { mutableStateOf<PendingDcaItem?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(uiState.autoOpenPendingDca) {
        val autoItem = uiState.autoOpenPendingDca ?: return@LaunchedEffect
        // App 上鎖時畫面不在 RESUMED，等解鎖後才開啟買進表單
        lifecycleOwner.lifecycle.withResumed {
            confirmingDcaItem = autoItem
            onConsumeAutoOpenPendingDca()
        }
    }

    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val isPrivacyMode = InvestLifeTheme.isPrivacyMode

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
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
                        text = uiState.account?.name ?: stringResource(R.string.detail_default_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
                actions = {
                    // 庫存分頁的摘要已標示更新狀態
                    if (uiState.isRefreshingQuotes && uiState.selectedTab != AccountDetailTab.INVENTORY) {
                        val refreshing = stringResource(R.string.quote_refreshing)
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(18.dp)
                                .semantics { contentDescription = refreshing },
                            color = colors.brandAccent,
                            strokeWidth = 2.dp,
                        )
                    }
                    IconButton(onClick = { showQuickEntrySheet = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = stringResource(R.string.quick_entry_title),
                            tint = colors.brandAccent,
                        )
                    }
                    IconButton(onClick = onTogglePrivacy) {
                        Icon(
                            imageVector = if (isPrivacyMode) {
                                Icons.Rounded.VisibilityOff
                            } else {
                                Icons.Rounded.Visibility
                            },
                            contentDescription = stringResource(
                                if (isPrivacyMode) R.string.common_show_amount else R.string.common_hide_amount,
                            ),
                            tint = colors.textSecondary,
                        )
                    }
                    OverflowMenu(
                        contentDescription = stringResource(R.string.common_more_actions),
                        items = listOf(
                            OverflowMenuItem(
                                label = stringResource(R.string.statement_import_action),
                                icon = Icons.Rounded.DocumentScanner,
                                onClick = {
                                    onResetStatementImport()
                                    showStatementImportSheet = true
                                },
                            ),
                            OverflowMenuItem(
                                label = stringResource(R.string.recurring_shortcut_button),
                                icon = Icons.Rounded.Repeat,
                                onClick = onOpenRecurringSchedules,
                            ),
                            OverflowMenuItem(
                                label = stringResource(R.string.quote_refresh_action),
                                icon = Icons.Rounded.Refresh,
                                enabled = !uiState.isRefreshingQuotes,
                                onClick = onRefreshQuotes,
                            ),
                        ),
                    )
                },
            )
        },
        floatingActionButton = {
            val fabLabelRes = when (uiState.selectedTab) {
                AccountDetailTab.FUNDS -> R.string.detail_fab_add_funds
                AccountDetailTab.INVENTORY -> R.string.detail_fab_add_buy
                AccountDetailTab.REALIZED -> R.string.detail_fab_add_sell
                AccountDetailTab.DIVIDEND -> R.string.detail_fab_add_dividend
                AccountDetailTab.PLEDGE -> R.string.detail_fab_add_pledge
            }
            ExtendedFloatingActionButton(
                onClick = { showAddActionSheet = true },
                containerColor = colors.brandAccent,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp),
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        // 按鈕文字不會提供給螢幕報讀，名稱要寫在圖示上
                        contentDescription = stringResource(fabLabelRes),
                    )
                },
                text = {
                    Text(
                        text = stringResource(fabLabelRes),
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                AccountDetailTab.entries.forEach { tab ->
                    val icon = when (tab) {
                        AccountDetailTab.FUNDS -> Icons.Rounded.AccountBalanceWallet
                        AccountDetailTab.INVENTORY -> Icons.Rounded.Inventory2
                        AccountDetailTab.REALIZED -> Icons.Rounded.Paid
                        AccountDetailTab.DIVIDEND -> Icons.Rounded.Payments
                        AccountDetailTab.PLEDGE -> Icons.Rounded.Lock
                    }
                    val tabLabel = stringResource(tab.labelRes)
                    NavigationBarItem(
                        selected = uiState.selectedTab == tab,
                        onClick = { onSelectTab(tab) },
                        icon = { Icon(icon, contentDescription = tabLabel) },
                        label = {
                            Text(
                                text = tabLabel,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = colors.brandAccent,
                            selectedTextColor = colors.brandAccent,
                            indicatorColor = colors.brandAccentContainer,
                            unselectedIconColor = colors.textSecondary,
                            unselectedTextColor = colors.textSecondary,
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (uiState.isLoading && uiState.account == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = spacing.screenHorizontal, vertical = spacing.elementSpacing),
                ) {
                    LoadingStateCard()
                }
            } else {
                // 依當前分頁動態呈現適用的篩選與排序列（質借分頁不適用日期/股票篩選）
                if (uiState.selectedTab != AccountDetailTab.PLEDGE) {
                    val sortLabel = when (uiState.selectedTab) {
                        AccountDetailTab.FUNDS -> stringResource(uiState.cashFlowSort.labelRes)
                        AccountDetailTab.INVENTORY -> {
                            val fieldLabel = stringResource(uiState.holdingSortField.labelRes)
                            if (uiState.holdingSortField == HoldingSortField.MANUAL) {
                                fieldLabel
                            } else {
                                val dirArrow = if (uiState.holdingSortDirection == SortDirection.DESC) "↓" else "↑"
                                "$fieldLabel $dirArrow"
                            }
                        }
                        AccountDetailTab.REALIZED -> stringResource(uiState.realizedSort.labelRes)
                        AccountDetailTab.DIVIDEND -> stringResource(uiState.dividendSort.labelRes)
                        AccountDetailTab.PLEDGE -> ""
                    }
                    val isCustomSort = when (uiState.selectedTab) {
                        AccountDetailTab.FUNDS -> uiState.cashFlowSort != CashFlowSortOption.DATE_DESC
                        AccountDetailTab.INVENTORY -> uiState.holdingSortField != HoldingSortField.MANUAL
                        AccountDetailTab.REALIZED -> uiState.realizedSort != RealizedSortOption.LATEST_DESC
                        AccountDetailTab.DIVIDEND -> uiState.dividendSort != DividendSortOption.PAY_DATE_DESC
                        AccountDetailTab.PLEDGE -> false
                    }
                    SharedFilterToolbar(
                        dateRangeFilter = uiState.dateRangeFilter,
                        selectedStockCount = uiState.selectedStockSymbols.size,
                        showStockFilter = uiState.selectedTab != AccountDetailTab.FUNDS,
                        sortLabel = sortLabel,
                        isCustomSort = isCustomSort,
                        onSelectDateRange = onSelectDateRange,
                        onOpenStockSearch = { showStockSearchSheet = true },
                        onOpenSortSheet = { showSortSheet = true },
                        modifier = Modifier.padding(
                            horizontal = spacing.screenHorizontal,
                            vertical = 4.dp,
                        ),
                    )
                }

                val marginMaintenance = uiState.marginMaintenance
                if (uiState.selectedTab == AccountDetailTab.INVENTORY && marginMaintenance != null) {
                    MarginMaintenanceStatusStrip(
                        model = marginMaintenance,
                        onClick = { onSelectTab(AccountDetailTab.FUNDS) },
                        modifier = Modifier.padding(
                            horizontal = spacing.screenHorizontal,
                            vertical = 4.dp,
                        ),
                    )
                }

                when (uiState.selectedTab) {
                    AccountDetailTab.FUNDS -> AccountFundsTab(
                        state = uiState.fundsTab,
                        isPrivacyMode = isPrivacyMode,
                        onDeleteCashFlow = onDeleteCashFlow,
                        onOpenPledgeTab = { onSelectTab(AccountDetailTab.PLEDGE) },
                        modifier = Modifier.weight(1f),
                    )

                    AccountDetailTab.INVENTORY -> AccountInventoryTab(
                        state = uiState.inventoryTab,
                        isPrivacyMode = isPrivacyMode,
                        onPersistManualOrder = onPersistManualOrder,
                        onEditStockQuote = { editingQuoteTarget = it },
                        isManualSort = uiState.holdingSortField == HoldingSortField.MANUAL,
                        hasActiveFilter = uiState.selectedStockSymbols.isNotEmpty() ||
                            uiState.dateRangeFilter != DateRangeFilter.ALL,
                        onRefreshQuotes = onPullToRefreshQuotes,
                        onQuickBuy = { quickBuyTarget = it },
                        onQuickSell = { quickSellTarget = it },
                        onQuickDividend = { quickDividendTarget = it },
                        pendingDcaItems = uiState.inventoryTab.pendingDcaItems,
                        onConfirmPendingDca = { confirmingDcaItem = it },
                        onSkipPendingDca = { onSkipPendingDca(it.scheduleId, it.dueDate) },
                        onOpenTradeDetail = onOpenTradeDetail,
                        modifier = Modifier.weight(1f),
                    )

                    AccountDetailTab.REALIZED -> AccountRealizedTab(
                        state = uiState.realizedTab,
                        isPrivacyMode = isPrivacyMode,
                        onOpenTradeDetail = onOpenTradeDetail,
                        modifier = Modifier.weight(1f),
                    )

                    AccountDetailTab.DIVIDEND -> AccountDividendTab(
                        state = uiState.dividendTab,
                        isPrivacyMode = isPrivacyMode,
                        onEditDividend = { editingDividendTarget = it },
                        onDeleteDividend = onDeleteDividend,
                        modifier = Modifier.weight(1f),
                    )

                    AccountDetailTab.PLEDGE -> AccountPledgeTab(
                        state = uiState.pledgeTab,
                        pledgeableHoldings = uiState.pledgeableHoldings,
                        stockDirectory = uiState.stockDirectory,
                        isPrivacyMode = isPrivacyMode,
                        onSaveLoan = onSavePledgeLoan,
                        onDeleteLoan = onDeletePledgeLoan,
                        onSetLoanStatus = onSetPledgeLoanStatus,
                        onAddEvent = onAddPledgeEvent,
                        onDeleteEvent = onDeletePledgeEvent,
                        onAddCollateral = onAddPledgeCollateral,
                        onReleaseCollateral = onReleasePledgeCollateral,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    if (showStockSearchSheet) {
        MultiStockSearchBottomSheet(
            availableStocks = uiState.availableStocks,
            initialSelection = uiState.selectedStockSymbols,
            onDismissRequest = { showStockSearchSheet = false },
            onApplySelection = { selection ->
                onUpdateSelectedStocks(selection)
                showStockSearchSheet = false
            },
        )
    }

    if (showSortSheet) {
        ContextualSortBottomSheet(
            uiState = uiState,
            onDismissRequest = { showSortSheet = false },
            onUpdateCashFlowSort = onUpdateCashFlowSort,
            onUpdateHoldingSort = onUpdateHoldingSort,
            onUpdateRealizedSort = onUpdateRealizedSort,
            onUpdateDividendSort = onUpdateDividendSort,
        )
    }

    if (showAddActionSheet) {
        when (uiState.selectedTab) {
            AccountDetailTab.FUNDS -> AddCashFlowBottomSheet(
                onDismissRequest = { showAddActionSheet = false },
                onPreview = onPreviewCashFlow,
                onSubmit = { mode, amount, date, note, onSuccess, onComplete ->
                    onRecordCashFlow(mode, amount, date, note, onSuccess, onComplete)
                },
            )

            AccountDetailTab.INVENTORY -> AddBuyTradeBottomSheet(
                recentTenStocks = uiState.recentTenStocks,
                stockDirectory = uiState.stockDirectory,
                onDismissRequest = { showAddActionSheet = false },
                onPreviewCost = onPreviewTradeCost,
                onSubmitTrade = { symbol, name, type, shares, price, date, note, onSuccess, onComplete ->
                    onExecuteTrade(symbol, name, type, shares, price, date, note, null, onSuccess, onComplete)
                },
            )

            AccountDetailTab.REALIZED -> AddSellTradeBottomSheet(
                sellableHoldings = uiState.realizedTab.sellableHoldings,
                manualLotSelectionEnabled = uiState.manualLotSelectionEnabled,
                onDismissRequest = { showAddActionSheet = false },
                onPreviewClose = onPreviewCloseTrade,
                onPreviewBackdatedClose = onPreviewBackdatedCloseTrade,
                onSubmitSell = onExecuteTrade,
            )

            AccountDetailTab.DIVIDEND -> DividendEditorBottomSheet(
                accountId = uiState.account?.id ?: 0L,
                initialDividend = null,
                onDismissRequest = { showAddActionSheet = false },
                onCalculatePreview = onCalculateDividendPreview,
                onSave = { dividend, onSuccess, onComplete -> onSaveDividend(dividend, onSuccess, onComplete) },
                holdings = uiState.unfilteredLongHoldings,
            )

            AccountDetailTab.PLEDGE -> PledgeLoanEditorBottomSheet(
                initialLoan = null,
                pledgeableHoldings = uiState.pledgeableHoldings,
                stockDirectory = uiState.stockDirectory,
                onDismissRequest = { showAddActionSheet = false },
                onSaveLoan = { lender, type, ratePct, warnRatio, callRatio, startDate, maturityDate, note, initCol, initDraw, affectsCash, onSuccess, onComplete ->
                    onSavePledgeLoan(
                        null,
                        lender,
                        type,
                        ratePct,
                        warnRatio,
                        callRatio,
                        startDate,
                        maturityDate,
                        note,
                        initCol,
                        initDraw,
                        affectsCash,
                        onSuccess,
                        onComplete,
                    )
                },
            )
        }
    }

    editingQuoteTarget?.let { target ->
        UpdateQuotePriceBottomSheet(
            holding = target,
            onDismissRequest = { editingQuoteTarget = null },
            onConfirm = { newPrice, dailyChange, yieldPercent ->
                onUpdateQuotePrice(
                    target.stockSymbol,
                    target.stockName,
                    newPrice,
                    dailyChange,
                    yieldPercent,
                )
            },
        )
    }

    editingDividendTarget?.let { div ->
        DividendEditorBottomSheet(
            accountId = uiState.account?.id ?: 0L,
            initialDividend = div,
            onDismissRequest = { editingDividendTarget = null },
            onCalculatePreview = onCalculateDividendPreview,
            onSave = { dividend, onSuccess, onComplete -> onSaveDividend(dividend, onSuccess, onComplete) },
        )
    }

    quickBuyTarget?.let { target ->
        val sellable = uiState.realizedTab.sellableHoldings.firstOrNull {
            it.stockSymbol.equals(target.stockSymbol, ignoreCase = true)
        }
        AddBuyTradeBottomSheet(
            recentTenStocks = uiState.recentTenStocks,
            stockDirectory = uiState.stockDirectory,
            initialSymbol = target.stockSymbol,
            initialName = target.stockName,
            initialTradeType = resolveInitialAddTradeType(sellable, target.isShortPosition),
            onDismissRequest = { quickBuyTarget = null },
            onPreviewCost = onPreviewTradeCost,
            onSubmitTrade = { symbol, name, type, shares, price, date, note, onSuccess, onComplete ->
                onExecuteTrade(symbol, name, type, shares, price, date, note, null, onSuccess, onComplete)
            },
        )
    }

    confirmingDcaItem?.let { item ->
        AddBuyTradeBottomSheet(
            recentTenStocks = uiState.recentTenStocks,
            stockDirectory = uiState.stockDirectory,
            initialDraft = item.draft,
            onDismissRequest = { confirmingDcaItem = null },
            onPreviewCost = onPreviewTradeCost,
            onSubmitTrade = { symbol, name, type, shares, price, date, note, onSuccess, onComplete ->
                onConfirmPendingDcaTrade(
                    item.scheduleId,
                    item.dueDate,
                    symbol,
                    name,
                    type,
                    shares,
                    price,
                    date,
                    note,
                    null,
                    {
                        confirmingDcaItem = null
                        onSuccess()
                    },
                    onComplete,
                )
            },
        )
    }

    quickSellTarget?.let { target ->
        val sellable = uiState.realizedTab.sellableHoldings.firstOrNull {
            it.stockSymbol.equals(target.stockSymbol, ignoreCase = true)
        }
        AddSellTradeBottomSheet(
            sellableHoldings = uiState.realizedTab.sellableHoldings,
            manualLotSelectionEnabled = uiState.manualLotSelectionEnabled,
            initialSymbol = target.stockSymbol,
            initialTradeType = resolveInitialCloseTradeType(sellable, target.isShortPosition),
            onDismissRequest = { quickSellTarget = null },
            onPreviewClose = onPreviewCloseTrade,
            onPreviewBackdatedClose = onPreviewBackdatedCloseTrade,
            onSubmitSell = onExecuteTrade,
        )
    }

    quickDividendTarget?.let { target ->
        DividendEditorBottomSheet(
            accountId = uiState.account?.id ?: 0L,
            initialDividend = null,
            initialSymbol = target.stockSymbol,
            initialName = target.stockName,
            initialHeldShares = target.shares,
            onDismissRequest = { quickDividendTarget = null },
            onCalculatePreview = onCalculateDividendPreview,
            onSave = { dividend, onSuccess, onComplete -> onSaveDividend(dividend, onSuccess, onComplete) },
        )
    }

    if (showQuickEntrySheet) {
        QuickLedgerEntryBottomSheet(
            stockDirectory = uiState.stockDirectory,
            sellableHoldings = uiState.realizedTab.sellableHoldings,
            onDismissRequest = { showQuickEntrySheet = false },
            onApplyDraft = { target ->
                quickEntryCandidateId = null
                quickEntryTarget = target
            },
            onRecordFailedParse = onRecordFailedParse,
        )
    }

    if (showStatementImportSheet) {
        StatementImportBottomSheet(
            state = statementImportState,
            sellableHoldings = uiState.realizedTab.sellableHoldings,
            onDismissRequest = {
                showStatementImportSheet = false
                onResetStatementImport()
            },
            onPickImageUri = onStartStatementOcr,
            onToggleCandidate = onToggleStatementCandidate,
            onConfirmBatchImport = {
                onConfirmBatchStatementImport { importedCount ->
                    showStatementImportSheet = false
                    pendingImportedCount = importedCount
                }
            },
            onEditCandidateInSingleSheet = { candidateId, target ->
                // 保留其餘辨識結果，關閉單筆表單後可繼續匯入
                quickEntryCandidateId = candidateId
                quickEntryTarget = target
            },
        )
    }

    quickEntryTarget?.let { target ->
        val candidateId = quickEntryCandidateId
        val onRecorded: () -> Unit = { candidateId?.let(onStatementCandidateRecorded) }
        when (target) {
            is QuickEntryTarget.BuyTrade -> AddBuyTradeBottomSheet(
                recentTenStocks = uiState.recentTenStocks,
                stockDirectory = uiState.stockDirectory,
                initialDraft = target.draft,
                fillMissingPriceFromQuote = false,
                onDismissRequest = { quickEntryTarget = null },
                onPreviewCost = onPreviewTradeCost,
                onSubmitTrade = { symbol, name, type, shares, price, date, note, onSuccess, onComplete ->
                    onExecuteTrade(
                        symbol, name, type, shares, price, date, note, null,
                        {
                            onRecorded()
                            onSuccess()
                        },
                        onComplete,
                    )
                },
            )

            is QuickEntryTarget.SellTrade -> AddSellTradeBottomSheet(
                sellableHoldings = uiState.realizedTab.sellableHoldings,
                manualLotSelectionEnabled = uiState.manualLotSelectionEnabled,
                initialDraft = target.draft,
                onDismissRequest = { quickEntryTarget = null },
                onPreviewClose = onPreviewCloseTrade,
                onPreviewBackdatedClose = onPreviewBackdatedCloseTrade,
                onSubmitSell = { symbol, name, type, shares, price, date, note, lots, onSuccess, onComplete ->
                    onExecuteTrade(
                        symbol, name, type, shares, price, date, note, lots,
                        {
                            onRecorded()
                            onSuccess()
                        },
                        onComplete,
                    )
                },
            )

            is QuickEntryTarget.Dividend -> DividendEditorBottomSheet(
                accountId = uiState.account?.id ?: 0L,
                initialDividend = null,
                initialDraft = target.draft,
                holdings = uiState.unfilteredLongHoldings,
                onDismissRequest = { quickEntryTarget = null },
                onCalculatePreview = onCalculateDividendPreview,
                onSave = { dividend, onSuccess, onComplete ->
                    onSaveDividend(
                        dividend,
                        {
                            onRecorded()
                            onSuccess()
                        },
                        onComplete,
                    )
                },
            )

            is QuickEntryTarget.CashFlow -> AddCashFlowBottomSheet(
                initialDraft = target.draft,
                onDismissRequest = { quickEntryTarget = null },
                onPreview = onPreviewCashFlow,
                onSubmit = { mode, amount, date, note, onSuccess, onComplete ->
                    onRecordCashFlow(
                        mode,
                        amount,
                        date,
                        note,
                        {
                            onRecorded()
                            onSuccess()
                        },
                        onComplete,
                    )
                },
            )
        }
    }
}

@Composable
private fun SharedFilterToolbar(
    dateRangeFilter: DateRangeFilter,
    selectedStockCount: Int,
    showStockFilter: Boolean,
    sortLabel: String,
    isCustomSort: Boolean,
    onSelectDateRange: (DateRangeFilter) -> Unit,
    onOpenStockSearch: () -> Unit,
    onOpenSortSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "sort_chip") {
            FilterChip(
                selected = isCustomSort,
                onClick = onOpenSortSheet,
                leadingIcon = {
                    Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = null)
                },
                label = { Text(sortLabel) },
            )
        }
        if (showStockFilter) {
            item(key = "stock_search_chip") {
                FilterChip(
                    selected = selectedStockCount > 0,
                    onClick = onOpenStockSearch,
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null)
                    },
                    label = {
                        Text(
                            if (selectedStockCount > 0) {
                                stringResource(R.string.detail_stock_multi_selected, selectedStockCount)
                            } else {
                                stringResource(R.string.detail_stock_multi)
                            },
                        )
                    },
                )
            }
        }
        item(key = "date_range_chip") {
            DateRangeChip(selected = dateRangeFilter, onSelect = onSelectDateRange)
        }
    }
}

@Composable
private fun DateRangeChip(selected: DateRangeFilter, onSelect: (DateRangeFilter) -> Unit) {
    DropdownChip(
        label = stringResource(if (selected == DateRangeFilter.ALL) R.string.detail_all_dates else selected.labelRes),
        options = DateRangeFilter.entries.map { DropdownOption(it, stringResource(it.labelRes)) },
        selected = selected,
        onSelect = onSelect,
        contentDescription = stringResource(R.string.detail_date_range_desc),
        isHighlighted = selected != DateRangeFilter.ALL,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MultiStockSearchBottomSheet(
    availableStocks: List<StockFilterOption>,
    initialSelection: Set<String>,
    onDismissRequest: () -> Unit,
    onApplySelection: (Set<String>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selection by remember(initialSelection) { mutableStateOf(initialSelection) }

    val filtered = remember(availableStocks, query) {
        val q = query.trim()
        if (q.isEmpty()) availableStocks
        else availableStocks.filter {
            it.symbol.contains(q, ignoreCase = true) || it.name.contains(q, ignoreCase = true)
        }
    }

    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.detail_search_sheet_title),
        headerAction = {
            TextButton(onClick = { selection = emptySet() }) {
                Text(stringResource(R.string.detail_clear_all))
            }
        },
    ) {
        val focusManager = LocalFocusManager.current
        val keyboardController = LocalSoftwareKeyboardController.current
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.detail_search_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                },
            ),
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            modifier = Modifier.fillMaxWidth(),
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 280.dp),
        ) {
            items(filtered, key = { it.symbol }) { item ->
                val checked = item.symbol in selection
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { isChecked ->
                            selection = if (isChecked) {
                                selection + item.symbol
                            } else {
                                selection - item.symbol
                            }
                        },
                    )
                    Text(
                        text = "${item.symbol} ${item.name}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = InvestLifeTheme.colors.textPrimary,
                    )
                }
            }
        }

        Button(
            onClick = { onApplySelection(selection) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(Icons.Rounded.Check, contentDescription = null)
            Text(stringResource(R.string.detail_apply_filter, selection.size))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContextualSortBottomSheet(
    uiState: AccountDetailUiState,
    onDismissRequest: () -> Unit,
    onUpdateCashFlowSort: (CashFlowSortOption) -> Unit,
    onUpdateHoldingSort: (HoldingSortField, SortDirection) -> Unit,
    onUpdateRealizedSort: (RealizedSortOption) -> Unit,
    onUpdateDividendSort: (DividendSortOption) -> Unit,
) {
    AppBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.detail_sort_title_format, stringResource(uiState.selectedTab.labelRes)),
    ) {
        when (uiState.selectedTab) {
            AccountDetailTab.FUNDS -> {
                CashFlowSortOption.entries.forEach { option ->
                    SortOptionRow(
                        label = stringResource(option.labelRes),
                        selected = uiState.cashFlowSort == option,
                        onClick = {
                            onUpdateCashFlowSort(option)
                            onDismissRequest()
                        },
                    )
                }
            }

            AccountDetailTab.INVENTORY -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SortDirection.entries.forEach { dir ->
                        FilterChip(
                            selected = uiState.holdingSortDirection == dir,
                            onClick = { onUpdateHoldingSort(uiState.holdingSortField, dir) },
                            label = { Text(stringResource(dir.labelRes)) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                HorizontalDivider(color = InvestLifeTheme.colors.cardBorder)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                ) {
                    items(HoldingSortField.entries, key = { it.name }) { field ->
                        SortOptionRow(
                            label = stringResource(field.labelRes),
                            selected = uiState.holdingSortField == field,
                            onClick = {
                                onUpdateHoldingSort(field, uiState.holdingSortDirection)
                                onDismissRequest()
                            },
                        )
                    }
                }
            }

            AccountDetailTab.REALIZED -> {
                RealizedSortOption.entries.forEach { option ->
                    SortOptionRow(
                        label = stringResource(option.labelRes),
                        selected = uiState.realizedSort == option,
                        onClick = {
                            onUpdateRealizedSort(option)
                            onDismissRequest()
                        },
                    )
                }
            }

            AccountDetailTab.DIVIDEND -> {
                DividendSortOption.entries.forEach { option ->
                    SortOptionRow(
                        label = stringResource(option.labelRes),
                        selected = uiState.dividendSort == option,
                        onClick = {
                            onUpdateDividendSort(option)
                            onDismissRequest()
                        },
                    )
                }
            }

            AccountDetailTab.PLEDGE -> {
                Text(
                    text = stringResource(R.string.pledge_sort_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = InvestLifeTheme.colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun SortOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        TextButton(onClick = onClick) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (selected) {
                    InvestLifeTheme.colors.brandAccent
                } else {
                    InvestLifeTheme.colors.textPrimary
                },
            )
        }
    }
}

@Composable
private fun MarginMaintenanceStatusStrip(
    model: MarginMaintenanceUiModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val ratioText = model.maintenanceRatioPercent
        ?.let { "${it.formatFinancial(scale = 2)}%" }
        ?: stringResource(R.string.pledge_ratio_placeholder)
    val summaryText = if (model.missingQuoteSymbols.isNotEmpty()) {
        stringResource(
            R.string.margin_maintenance_banner_missing_quote_format,
            model.missingQuoteSymbols.joinToString("、"),
        )
    } else {
        stringResource(
            R.string.margin_maintenance_banner_format,
            model.callRatioPercent.formatFinancial(),
        )
    }
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.cardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = summaryText,
                style = InvestLifeTheme.financialTypography.secondaryLabel,
                color = if (model.riskLevel == tw.com.investlife.domain.model.PledgeRiskLevel.SAFE) {
                    colors.textSecondary
                } else {
                    colors.textPrimary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ProfitLossBadge(
                text = ratioText,
                tone = model.riskLevel.toBadgeTone(),
                isMasked = false,
            )
        }
    }
}
