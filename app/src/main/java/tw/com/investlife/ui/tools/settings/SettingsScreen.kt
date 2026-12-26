package tw.com.investlife.ui.tools.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import tw.com.investlife.R
import tw.com.investlife.data.backup.ValidatedBackup
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.update.AppUpdateState
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.theme.InvestLifeTheme

@Composable
fun SettingsScreen(
    prefs: AppPreferences,
    pendingRestoreBackup: ValidatedBackup?,
    statusMessage: String?,
    isBusy: Boolean,
    viewModel: SettingsViewModel,
    updateState: AppUpdateState,
    onCheckForUpdate: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }
    val exportProblem by viewModel.exportProblem.collectAsStateWithLifecycle()
    var showWipeDialog by remember { mutableStateOf(false) }

    val currentStatusMessage by rememberUpdatedState(statusMessage)
    LaunchedEffect(Unit) {
        snapshotFlow { currentStatusMessage }.filterNotNull().collect { message ->
            // 先清除再顯示，中途離開後回到設定頁才不會重複出現
            viewModel.clearStatusMessage()
            snackbarHostState.showSnackbar(message)
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let { viewModel.exportBackupToUri(context.contentResolver, it) } }
    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { viewModel.prepareRestoreFromUri(context.contentResolver, it) } }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            InvestLifeTopAppBar(
                title = stringResource(R.string.settings_title),
                onNavigateBack = onNavigateBack,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                horizontal = spacing.screenHorizontal,
                vertical = spacing.elementSpacing,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            item(key = "display") { DisplaySection(prefs, viewModel) }
            item(key = "security") { SecuritySection(prefs, viewModel) }
            item(key = "market_data") { MarketDataSection(prefs, isBusy, viewModel) }
            item(key = "accounting") { AccountingSection(prefs, viewModel) }
            item(key = "backup") {
                BackupSection(
                    isBusy = isBusy,
                    onExport = { exportBackupLauncher.launch(viewModel.defaultBackupFileName()) },
                    onImport = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                    onWipe = { showWipeDialog = true },
                )
            }
            item(key = "app_update") { UpdateSection(prefs, viewModel, updateState, onCheckForUpdate) }
            item(key = "maintenance") { MaintenanceSection(prefs, isBusy, viewModel) }
            item(key = "voice") { VoiceSection(prefs, isBusy, viewModel) }
            item(key = "on_device_ai") { OnDeviceModelSection(isBusy, viewModel) }
        }
    }

    exportProblem?.let { ExportProblemDialog(message = it, onDismiss = viewModel::dismissExportProblem) }
    pendingRestoreBackup?.let { validated ->
        RestoreBackupDialog(
            validated = validated,
            isBusy = isBusy,
            onConfirm = viewModel::confirmRestoreBackup,
            onBackupFirst = { exportBackupLauncher.launch(viewModel.defaultBackupFileName()) },
            onCancel = viewModel::cancelRestoreBackup,
        )
    }
    if (showWipeDialog) {
        WipeDataDialog(
            isBusy = isBusy,
            onConfirm = {
                viewModel.wipeAllAccountData()
                showWipeDialog = false
            },
            onDismiss = { showWipeDialog = false },
        )
    }
}
