package tw.com.investlife.ui.main

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import tw.com.investlife.R
import tw.com.investlife.data.local.DatabaseCorruptionHandler
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.ui.account.detail.AccountDetailScreen
import tw.com.investlife.ui.account.detail.AccountDetailTab
import tw.com.investlife.ui.account.detail.AccountDetailViewModel
import tw.com.investlife.ui.account.editor.AccountEditorScreen
import tw.com.investlife.ui.account.editor.AccountEditorViewModel
import tw.com.investlife.ui.analytics.AnalyticsScreen
import tw.com.investlife.ui.analytics.AnalyticsViewModel
import tw.com.investlife.ui.credit.CreditLoanScreen
import tw.com.investlife.ui.credit.CreditLoanViewModel
import tw.com.investlife.ui.home.HomeScreen
import tw.com.investlife.ui.home.HomeViewModel
import tw.com.investlife.ui.navigation.AppDestination
import tw.com.investlife.ui.pledge.PledgeOverviewScreen
import tw.com.investlife.ui.pledge.PledgeOverviewViewModel
import tw.com.investlife.ui.recurring.RecurringScheduleScreen
import tw.com.investlife.ui.recurring.RecurringScheduleViewModel
import tw.com.investlife.ui.tools.calculator.ProfitCalculatorScreen
import tw.com.investlife.ui.tools.calculator.ProfitCalculatorViewModel
import tw.com.investlife.ui.tools.settings.SettingsScreen
import tw.com.investlife.ui.tools.settings.SettingsViewModel
import tw.com.investlife.ui.tools.splits.StockSplitManageScreen
import tw.com.investlife.ui.tools.splits.StockSplitManageViewModel
import tw.com.investlife.ui.update.AppUpdateDialog
import tw.com.investlife.ui.update.AppUpdateViewModel

/**
 * 單一 Activity 導覽根圖（連接首頁儀表板、帳戶編輯、帳戶四大分頁、視覺化投資分析與系統工具）
 */
@Composable
fun MainAppShell(
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val corruptNoticeFileName by remember { DatabaseCorruptionHandler.observeCorruptionNotice(context) }
        .collectAsStateWithLifecycle()

    corruptNoticeFileName?.let { fileName ->
        AlertDialog(
            onDismissRequest = { DatabaseCorruptionHandler.clearCorruptionNotice(context) },
            title = { Text(stringResource(R.string.db_corrupt_dialog_title)) },
            text = { Text(stringResource(R.string.db_corrupt_dialog_msg_format, fileName)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        DatabaseCorruptionHandler.clearCorruptionNotice(context)
                        navController.navigate(AppDestination.Settings)
                    },
                ) {
                    Text(stringResource(R.string.db_corrupt_dialog_go_settings))
                }
            },
            dismissButton = {
                TextButton(onClick = { DatabaseCorruptionHandler.clearCorruptionNotice(context) }) {
                    Text(stringResource(R.string.common_confirm))
                }
            },
        )
    }

    NavHost(
        navController = navController,
        startDestination = AppDestination.Home,
        modifier = modifier,
    ) {
        composable<AppDestination.Home> {
            val viewModel: HomeViewModel = hiltViewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val isSystemDark = isSystemInDarkTheme()
            val isCurrentlyDark = when (uiState.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemDark
            }

            HomeScreen(
                uiState = uiState,
                onTogglePrivacy = viewModel::togglePrivacyMode,
                onToggleTheme = { viewModel.toggleThemeMode(isCurrentlyDark) },
                onAddAccount = {
                    navController.navigate(AppDestination.AccountEditor(accountId = -1L))
                },
                onEditAccount = { accountId ->
                    navController.navigate(AppDestination.AccountEditor(accountId = accountId))
                },
                onDeleteAccount = viewModel::deleteAccount,
                onToggleIncludeInSummary = viewModel::toggleIncludeInSummary,
                onOpenAccountDetail = { accountId ->
                    navController.navigate(AppDestination.AccountDetail(accountId = accountId))
                },
                onOpenAccountDetailWithTab = { accountId, tab ->
                    navController.navigate(
                        AppDestination.AccountDetail(
                            accountId = accountId,
                            initialTab = tab.name,
                        ),
                    )
                },
                onOpenPledgeOverview = {
                    navController.navigate(AppDestination.PledgeOverview)
                },
                onOpenCreditLoans = {
                    navController.navigate(AppDestination.CreditLoanManage)
                },
                onOpenRecurringSchedules = {
                    navController.navigate(AppDestination.RecurringSchedules())
                },
                onConfirmPendingDca = { item ->
                    navController.navigate(
                        AppDestination.AccountDetail(
                            accountId = item.accountId,
                            initialTab = AccountDetailTab.INVENTORY.name,
                            pendingDcaScheduleId = item.scheduleId,
                            pendingDcaDueEpochDay = item.dueDate.toEpochDay(),
                        ),
                    )
                },
                onSkipPendingDca = { item ->
                    viewModel.skipPendingDca(item.scheduleId, item.dueDate)
                },
                onOpenAnalysis = {
                    navController.navigate(AppDestination.InvestmentAnalysis)
                },
                onOpenProfitCalculator = {
                    navController.navigate(AppDestination.ProfitCalculator)
                },
                onOpenStockSplitManage = {
                    navController.navigate(AppDestination.StockSplitManage)
                },
                onOpenSettings = {
                    navController.navigate(AppDestination.Settings)
                },
                onRefreshQuotes = viewModel::refreshQuotesNow,
                onPullToRefreshQuotes = viewModel::refreshQuotesFromPull,
                onClearError = viewModel::clearErrorMessage,
            )

            // 只在首頁自動提示，不打斷其他頁面填寫中的內容
            val updateViewModel: AppUpdateViewModel = hiltViewModel()
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { updateViewModel.checkIfDue() }
            AppUpdateDialogHost(updateViewModel)
        }

        composable<AppDestination.AccountEditor> {
            val viewModel: AccountEditorViewModel = hiltViewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            AccountEditorScreen(
                uiState = uiState,
                onNavigateBack = dropUnlessResumed { navController.popBackStack() },
                onNameChange = viewModel::onNameChange,
                onNoteChange = viewModel::onNoteChange,
                onInitialCapitalChange = viewModel::onInitialCapitalChange,
                onInitialDateChange = viewModel::onInitialDateChange,
                onIncludeInSummaryChange = viewModel::onIncludeInSummaryChange,
                onFeeDiscountChange = viewModel::onFeeDiscountChange,
                onMinFeeRegularChange = viewModel::onMinFeeRegularChange,
                onMinFeeOddLotChange = viewModel::onMinFeeOddLotChange,
                onMarginRateChange = viewModel::onMarginRateChange,
                onShortRateChange = viewModel::onShortRateChange,
                onShortFeeRateChange = viewModel::onShortFeeRateChange,
                onMarginLoanRatioChange = viewModel::onMarginLoanRatioChange,
                onShortDepositRatioChange = viewModel::onShortDepositRatioChange,
                onSave = viewModel::saveAccount,
                onRetryLoad = viewModel::retryLoad,
                onClearError = viewModel::clearErrorMessage,
            )
        }

        composable<AppDestination.AccountDetail> {
            val viewModel: AccountDetailViewModel = hiltViewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val statementImportState by viewModel.statementImportState.collectAsStateWithLifecycle()
            val tradeDetail by viewModel.tradeDetail.collectAsStateWithLifecycle()
            val editingTrade by viewModel.editingTrade.collectAsStateWithLifecycle()
            val pendingTradeReplay by viewModel.pendingTradeReplay.collectAsStateWithLifecycle()

            AccountDetailScreen(
                uiState = uiState,
                onNavigateBack = dropUnlessResumed { navController.popBackStack() },
                onSelectTab = viewModel::selectTab,
                onSelectDateRange = viewModel::selectDateRange,
                onUpdateSelectedStocks = viewModel::updateSelectedStocks,
                onUpdateCashFlowSort = viewModel::updateCashFlowSort,
                onUpdateHoldingSort = viewModel::updateHoldingSort,
                onUpdateRealizedSort = viewModel::updateRealizedSort,
                onUpdateDividendSort = viewModel::updateDividendSort,
                onTogglePrivacy = viewModel::togglePrivacyMode,
                onPersistManualOrder = viewModel::persistManualHoldingOrder,
                onPreviewCashFlow = viewModel::previewCashFlow,
                onRecordCashFlow = viewModel::recordCashFlow,
                onDeleteCashFlow = viewModel::deleteCashFlow,
                tradeDetail = tradeDetail,
                pendingTradeReplay = pendingTradeReplay,
                onConfirmTradeReplay = viewModel::confirmPendingTradeReplay,
                onDismissTradeReplay = viewModel::dismissPendingTradeReplay,
                onOpenTradeDetail = viewModel::openTradeDetail,
                onCloseTradeDetail = viewModel::closeTradeDetail,
                editingTrade = editingTrade,
                onOpenEditTrade = viewModel::openEditTrade,
                onCloseEditTrade = viewModel::closeEditTrade,
                onEditTrade = viewModel::editTrade,
                onDeleteTrade = viewModel::deleteTrade,
                onPreviewTradeCost = viewModel::previewTradeCost,
                onPreviewCloseTrade = viewModel::previewCloseTrade,
                onPreviewBackdatedCloseTrade = viewModel::previewBackdatedCloseTrade,
                onExecuteTrade = viewModel::executeTrade,
                onUpdateQuotePrice = viewModel::updateStockQuotePrice,
                onCalculateDividendPreview = viewModel::calculateDividendPreview,
                onSaveDividend = viewModel::saveDividend,
                onDeleteDividend = viewModel::deleteDividend,
                onRefreshQuotes = viewModel::refreshQuotesNow,
                onPullToRefreshQuotes = viewModel::refreshQuotesFromPull,
                onClearError = viewModel::clearError,
                onSavePledgeLoan = viewModel::savePledgeLoan,
                onDeletePledgeLoan = viewModel::deletePledgeLoan,
                onSetPledgeLoanStatus = viewModel::setPledgeLoanStatus,
                onAddPledgeEvent = viewModel::addPledgeLoanEvent,
                onDeletePledgeEvent = viewModel::deletePledgeLoanEvent,
                onAddPledgeCollateral = viewModel::addPledgeCollateral,
                onReleasePledgeCollateral = viewModel::releasePledgeCollateral,
                onOpenRecurringSchedules = {
                    navController.navigate(
                        AppDestination.RecurringSchedules(
                            initialType = RecurringScheduleType.STOCK_DCA.name,
                            initialTargetId = uiState.account?.id ?: -1L,
                        ),
                    )
                },
                onConfirmPendingDcaTrade = viewModel::executeTradeConfirmingPendingDca,
                onSkipPendingDca = viewModel::skipPendingDca,
                onConsumeAutoOpenPendingDca = viewModel::consumeAutoOpenPendingDca,
                onRecordFailedParse = viewModel::recordFailedParseIfEnabled,
                statementImportState = statementImportState,
                onStartStatementOcr = viewModel::startStatementOcrFromUri,
                onToggleStatementCandidate = viewModel::toggleStatementCandidate,
                onConfirmBatchStatementImport = viewModel::confirmBatchStatementImport,
                onResetStatementImport = viewModel::resetStatementImport,
                onStatementCandidateRecorded = viewModel::markStatementCandidateRecorded,
            )
        }

        composable<AppDestination.PledgeOverview> {
            val viewModel: PledgeOverviewViewModel = hiltViewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            PledgeOverviewScreen(
                uiState = uiState,
                onNavigateBack = dropUnlessResumed { navController.popBackStack() },
                onOpenAccountPledge = { accountId ->
                    navController.navigate(
                        AppDestination.AccountDetail(
                            accountId = accountId,
                            initialTab = AccountDetailTab.PLEDGE.name,
                        ),
                    )
                },
                onRetry = viewModel::retry,
            )
        }

        composable<AppDestination.CreditLoanManage> {
            val viewModel: CreditLoanViewModel = hiltViewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            CreditLoanScreen(
                uiState = uiState,
                onNavigateBack = dropUnlessResumed { navController.popBackStack() },
                onSaveLoan = viewModel::saveLoan,
                onDeleteLoan = viewModel::deleteLoan,
                onSavePayment = viewModel::savePayment,
                onDeletePayment = viewModel::deletePayment,
                onSimulatePrepayment = viewModel::simulatePrepayment,
                onClearError = viewModel::clearError,
                onOpenRecurring = {
                    navController.navigate(
                        AppDestination.RecurringSchedules(
                            initialType = RecurringScheduleType.CREDIT_LOAN_REPAYMENT.name,
                        ),
                    )
                },
            )
        }

        composable<AppDestination.RecurringSchedules> {
            val viewModel: RecurringScheduleViewModel = hiltViewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            RecurringScheduleScreen(
                uiState = uiState,
                onNavigateBack = dropUnlessResumed { navController.popBackStack() },
                onSaveSchedule = viewModel::saveSchedule,
                onToggleEnabled = viewModel::toggleEnabled,
                onDeleteSchedule = viewModel::deleteSchedule,
                onClearError = viewModel::clearError,
            )
        }

        composable<AppDestination.InvestmentAnalysis> {
            val viewModel: AnalyticsViewModel = hiltViewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val backfillState by viewModel.backfillState.collectAsStateWithLifecycle()

            AnalyticsScreen(
                uiState = uiState,
                onNavigateBack = dropUnlessResumed { navController.popBackStack() },
                onSelectMode = viewModel::setMode,
                onSelectAccount = viewModel::selectAccount,
                onSelectFundsPeriod = viewModel::setFundsPeriod,
                onSelectTrendPeriod = viewModel::setTrendPeriod,
                onSelectTrendScope = viewModel::setTrendScope,
                onSelectTrendSymbol = viewModel::setSelectedTrendSymbol,
                onSelectDonutDimension = viewModel::setDonutDimension,
                onRetry = viewModel::retry,
                onSaveThresholds = viewModel::saveDiagnosticThresholds,
                onSaveIncomeCoverageBasis = viewModel::saveIncomeCoverageBasis,
                onResetThresholds = viewModel::resetDiagnosticThresholds,
                onSelectStressTargetRatio = viewModel::setStressTargetMaintenanceRatio,
                backfillState = backfillState,
                onStartHistoryBackfill = viewModel::startHistoryBackfill,
            )
        }

        composable<AppDestination.ProfitCalculator> {
            val viewModel: ProfitCalculatorViewModel = hiltViewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            ProfitCalculatorScreen(
                uiState = uiState,
                onSelectAccount = viewModel::selectAccount,
                onSymbolChange = viewModel::onSymbolChange,
                onSharesChange = viewModel::onSharesChange,
                onBuyPriceChange = viewModel::onBuyPriceChange,
                onSellPriceChange = viewModel::onSellPriceChange,
                onDiscountChange = viewModel::onDiscountChange,
                onNavigateBack = dropUnlessResumed { navController.popBackStack() },
            )
        }

        composable<AppDestination.StockSplitManage> {
            val viewModel: StockSplitManageViewModel = hiltViewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            StockSplitManageScreen(
                uiState = uiState,
                onAddSplit = viewModel::addSplit,
                onDeleteSplit = viewModel::deleteSplit,
                onDismissMessage = viewModel::clearStatusMessage,
                onClearError = viewModel::clearError,
                onNavigateBack = dropUnlessResumed { navController.popBackStack() },
            )
        }

        composable<AppDestination.Settings> {
            val viewModel: SettingsViewModel = hiltViewModel()
            val prefs by viewModel.prefs.collectAsStateWithLifecycle()
            val pendingRestore by viewModel.pendingRestoreBackup.collectAsStateWithLifecycle()
            val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
            val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

            val updateViewModel: AppUpdateViewModel = hiltViewModel()
            val updateState by updateViewModel.state.collectAsStateWithLifecycle()

            SettingsScreen(
                prefs = prefs,
                pendingRestoreBackup = pendingRestore,
                statusMessage = statusMessage,
                isBusy = isBusy,
                viewModel = viewModel,
                updateState = updateState,
                onCheckForUpdate = updateViewModel::checkNow,
                onNavigateBack = dropUnlessResumed { navController.popBackStack() },
            )
            AppUpdateDialogHost(updateViewModel)
        }
    }
}

@Composable
private fun AppUpdateDialogHost(viewModel: AppUpdateViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AppUpdateDialog(
        state = state,
        onDownload = viewModel::download,
        onCancelDownload = viewModel::cancelDownload,
        onSkipVersion = viewModel::skipAvailableVersion,
        onDismiss = viewModel::dismiss,
    )
}
