package tw.com.investlife.ui.tools.settings

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tw.com.investlife.R
import tw.com.investlife.data.backup.BackupManager
import tw.com.investlife.data.backup.ValidatedBackup
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.SettingSwitchRow
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.WorkScheduler
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val prefsRepo: UserPreferencesRepository,
    private val backupManager: BackupManager,
    private val workScheduler: WorkScheduler,
) : ViewModel() {
    val prefs: StateFlow<AppPreferences> = prefsRepo.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AppPreferences(),
    )

    private val _pendingRestoreBackup = MutableStateFlow<ValidatedBackup?>(null)
    val pendingRestoreBackup: StateFlow<ValidatedBackup?> = _pendingRestoreBackup.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    fun setAdjustDividendInventory(v: Boolean) = viewModelScope.launch {
        prefsRepo.setAdjustCostWithDividendInventory(v)
    }

    fun setAdjustDividendRealized(v: Boolean) = viewModelScope.launch {
        prefsRepo.setAdjustCostWithDividendRealized(v)
    }

    fun setIncludeFeeDiscountUnrealized(v: Boolean) = viewModelScope.launch {
        prefsRepo.setIncludeFeeDiscountInUnrealized(v)
    }

    fun setFeeRoundingMode(mode: FeeRoundingMode) = viewModelScope.launch {
        prefsRepo.setFeeRoundingMode(mode)
    }

    fun setManualLotSelection(v: Boolean) = viewModelScope.launch {
        prefsRepo.setManualLotSelectionEnabled(v)
    }

    fun setShowHomeAnnualized(v: Boolean) = viewModelScope.launch {
        prefsRepo.setShowHomeAnnualizedReturn(v)
    }

    fun setPinInventorySummaryBar(v: Boolean) = viewModelScope.launch {
        prefsRepo.setPinInventorySummaryBar(v)
    }

    fun setPrivacyMask(v: Boolean) = viewModelScope.launch {
        prefsRepo.setPrivacyMaskEnabled(v)
    }

    fun setPreventRecentsScreenshot(v: Boolean) = viewModelScope.launch {
        prefsRepo.setPreventRecentsScreenshot(v)
    }

    fun setKeepScreenOn(v: Boolean) = viewModelScope.launch {
        prefsRepo.setKeepScreenOn(v)
    }

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch {
        prefsRepo.setThemeMode(mode)
    }

    fun setBiometricLock(v: Boolean) = viewModelScope.launch {
        prefsRepo.setBiometricLockEnabled(v)
    }

    fun setAutoRefreshQuotes(v: Boolean) = viewModelScope.launch {
        prefsRepo.setAutoRefreshQuotesEnabled(v)
    }

    fun defaultBackupFileName(): String = backupManager.defaultBackupFileName()

    fun exportBackupToUri(contentResolver: android.content.ContentResolver, uri: Uri) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                runSuspendCatching {
                    val json = withContext(Dispatchers.IO) { backupManager.exportBackupJson() }
                    withContext(Dispatchers.IO) {
                        contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(json.toByteArray(Charsets.UTF_8))
                        } ?: error("無法寫入所選檔案")
                    }
                }.onSuccess {
                    _statusMessage.value = "備份匯出成功"
                }.onFailure { e ->
                    _statusMessage.value = "備份匯出失敗：${e.message}"
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun prepareRestoreFromUri(contentResolver: android.content.ContentResolver, uri: Uri) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                runSuspendCatching {
                    val rawJson = withContext(Dispatchers.IO) {
                        contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                            it.readText()
                        } ?: error("無法讀取所選備份檔")
                    }
                    withContext(Dispatchers.Default) {
                        backupManager.validateBackupJson(rawJson).getOrThrow()
                    }
                }.onSuccess { validated ->
                    _pendingRestoreBackup.value = validated
                }.onFailure { e ->
                    _statusMessage.value = "備份檔驗證失敗：${e.message}"
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun confirmRestoreBackup() {
        if (_isBusy.value) return
        val validated = _pendingRestoreBackup.value ?: return
        _pendingRestoreBackup.value = null
        viewModelScope.launch {
            _isBusy.value = true
            try {
                runSuspendCatching {
                    withContext(Dispatchers.IO) { backupManager.restoreValidatedBackup(validated) }
                }.onSuccess {
                    _statusMessage.value =
                        "還原完成：共匯入 ${validated.accountCount} 個帳戶、${validated.transactionCount} 筆交易"
                }.onFailure { e ->
                    _statusMessage.value = "還原失敗（已回滾）：${e.message}"
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun cancelRestoreBackup() {
        _pendingRestoreBackup.value = null
    }

    fun wipeAllAccountData() {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                runSuspendCatching {
                    withContext(Dispatchers.IO) { backupManager.wipeAllAccountData() }
                }.onSuccess {
                    _statusMessage.value = "已清空所有帳戶與帳務資料"
                }.onFailure { e ->
                    _statusMessage.value = "清除失敗：${e.message}"
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun triggerImmediateClosingSync() {
        workScheduler.triggerImmediateClosingSync()
        _statusMessage.value = "已排程執行收盤報價同步與今日快照寫入"
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }
}

@Composable
fun SettingsScreen(
    prefs: AppPreferences,
    pendingRestoreBackup: ValidatedBackup?,
    statusMessage: String?,
    isBusy: Boolean,
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    var hasNotificationPermission by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    var hasRequestedNotificationPermission by remember { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        hasNotificationPermission = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose {}
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        hasNotificationPermission = NotificationManagerCompat.from(context).areNotificationsEnabled()
        hasRequestedNotificationPermission = true
    }

    val activity = context as? Activity
    val shouldOpenNotificationSettings = hasRequestedNotificationPermission &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        activity != null &&
        !ActivityCompat.shouldShowRequestPermissionRationale(
            activity,
            Manifest.permission.POST_NOTIFICATIONS,
        )

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackupToUri(context.contentResolver, uri)
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.prepareRestoreFromUri(context.contentResolver, uri)
        }
    }

    var showWipeDialog by remember { mutableStateOf(false) }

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
            item(key = "accounting_prefs") {
                MetricCard(title = "帳務計算規則") {
                    SettingSwitchRow(
                        title = "庫存頁以現金股利降成本",
                        checked = prefs.adjustCostWithDividendInventory,
                        onCheckedChange = viewModel::setAdjustDividendInventory,
                    )
                    SettingSwitchRow(
                        title = "實現頁含息計算總損益",
                        checked = prefs.adjustCostWithDividendRealized,
                        onCheckedChange = viewModel::setAdjustDividendRealized,
                    )
                    SettingSwitchRow(
                        title = "未實現損益計入手續費折扣",
                        checked = prefs.includeFeeDiscountInUnrealized,
                        onCheckedChange = viewModel::setIncludeFeeDiscountUnrealized,
                    )
                    SettingSwitchRow(
                        title = "賣出時手動指定沖銷特定庫存",
                        subtitle = "關閉則預設採用 FIFO 先進先出",
                        checked = prefs.manualLotSelectionEnabled,
                        onCheckedChange = viewModel::setManualLotSelection,
                    )
                    Text(
                        text = "手續費進位模式",
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(FeeRoundingMode.entries) { mode ->
                            val label = when (mode) {
                                FeeRoundingMode.FLOOR -> "無條件捨去"
                                FeeRoundingMode.HALF_UP -> "四捨五入"
                                FeeRoundingMode.CEILING -> "無條件進位"
                            }
                            FilterChip(
                                selected = prefs.feeRoundingMode == mode,
                                onClick = { viewModel.setFeeRoundingMode(mode) },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }

            item(key = "security_and_display_prefs") {
                MetricCard(title = "隱私安全與顯示") {
                    Text(
                        text = "外觀主題",
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ThemeMode.entries) { mode ->
                            val label = when (mode) {
                                ThemeMode.DARK -> "深色"
                                ThemeMode.LIGHT -> "淺色"
                                ThemeMode.SYSTEM -> "跟隨系統"
                            }
                            FilterChip(
                                selected = prefs.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = { Text(label) },
                            )
                        }
                    }
                    SettingSwitchRow(
                        title = "首頁顯示年化報酬率 (XIRR)",
                        checked = prefs.showHomeAnnualizedReturn,
                        onCheckedChange = viewModel::setShowHomeAnnualized,
                    )
                    SettingSwitchRow(
                        title = "庫存損益頁固定頂部摘要條",
                        checked = prefs.pinInventorySummaryBar,
                        onCheckedChange = viewModel::setPinInventorySummaryBar,
                    )
                    SettingSwitchRow(
                        title = "全域隱私遮罩",
                        checked = prefs.privacyMaskEnabled,
                        onCheckedChange = viewModel::setPrivacyMask,
                    )
                    SettingSwitchRow(
                        title = "隱藏多工畫面預覽截圖",
                        subtitle = "切換多工頁面時顯示毛玻璃隱私遮罩，防止洩漏資產金額",
                        checked = prefs.preventRecentsScreenshot,
                        onCheckedChange = viewModel::setPreventRecentsScreenshot,
                    )
                    SettingSwitchRow(
                        title = "瀏覽時保持螢幕恆亮",
                        checked = prefs.keepScreenOn,
                        onCheckedChange = viewModel::setKeepScreenOn,
                    )
                    SettingSwitchRow(
                        title = "生物辨識與裝置 PIN 鎖定",
                        subtitle = "離開 App 超過 30 秒返回時自動重新上鎖",
                        checked = prefs.biometricLockEnabled,
                        onCheckedChange = viewModel::setBiometricLock,
                    )
                }
            }

            item(key = "background_sync_settings") {
                MetricCard(title = "背景排程與系統省電權限") {
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_auto_refresh_quotes_title),
                        subtitle = stringResource(R.string.settings_auto_refresh_quotes_subtitle),
                        checked = prefs.autoRefreshQuotesEnabled,
                        onCheckedChange = viewModel::setAutoRefreshQuotes,
                    )
                    Text(
                        text = "系統已排程每日 08:30 檢查除權息與發放日通知、每日 14:30 同步 TWSE/TPEx 收盤價並寫入資產快照。若於部分廠商系統上發現排程延遲，請至應用程式資訊頁開啟「自啟動」並將電池用量設為「無限制」。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                )
                                context.startActivity(intent)
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
                            Text(" 應用程式設定")
                        }
                        OutlinedButton(
                            onClick = viewModel::triggerImmediateClosingSync,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.Sync, contentDescription = null)
                            Text(" 立即寫入快照")
                        }
                    }

                    if (!hasNotificationPermission) {
                        Button(
                            onClick = {
                                if (shouldOpenNotificationSettings || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    }
                                    context.startActivity(intent)
                                } else {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.NotificationsActive, contentDescription = null)
                            Text(
                                if (shouldOpenNotificationSettings) {
                                    " 前往系統開啟通知權限"
                                } else {
                                    " 允許發送股利與風險通知"
                                },
                            )
                        }
                    }
                }
            }

            item(key = "backup_and_restore") {
                MetricCard(title = "本地備份與還原 (JSON)") {
                    if (isBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                exportBackupLauncher.launch(viewModel.defaultBackupFileName())
                            },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null)
                            Text(" 匯出完整備份")
                        }
                        OutlinedButton(
                            onClick = {
                                importBackupLauncher.launch(arrayOf("application/json", "*/*"))
                            },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null)
                            Text(" 從檔案還原")
                        }
                    }

                    OutlinedButton(
                        onClick = { showWipeDialog = true },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.danger),
                    ) {
                        Icon(Icons.Rounded.DeleteForever, contentDescription = null)
                        Text(" 一鍵清除所有帳戶資料")
                    }
                }
            }
        }
    }

    pendingRestoreBackup?.let { validated ->
        AlertDialog(
            onDismissRequest = { if (!isBusy) viewModel.cancelRestoreBackup() },
            title = { Text("確認從備份檔案還原？") },
            text = {
                Text(
                    "備份版本：Schema v${validated.schemaVersion}\n" +
                        "匯出時間：${validated.exportedAt}\n" +
                        "包含 ${validated.accountCount} 個帳戶、${validated.transactionCount} 筆交易與 ${validated.dividendCount} 筆股利。\n\n" +
                        "確認後將覆寫現有資料庫內容（於單一交易內原子執行）。",
                )
            },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmRestoreBackup,
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.danger,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("確認覆寫還原")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { exportBackupLauncher.launch(viewModel.defaultBackupFileName()) },
                        enabled = !isBusy,
                    ) {
                        Text("先備份")
                    }
                    TextButton(
                        onClick = viewModel::cancelRestoreBackup,
                        enabled = !isBusy,
                    ) {
                        Text("取消")
                    }
                }
            },
        )
    }

    if (showWipeDialog) {
        var confirmText by remember { mutableStateOf("") }
        val focusManager = LocalFocusManager.current
        val keyboardController = LocalSoftwareKeyboardController.current
        AlertDialog(
            onDismissRequest = { if (!isBusy) showWipeDialog = false },
            title = { Text("危險操作：清除所有帳戶資料") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("此操作將永久清空所有帳戶、交易、庫存、資金與股利紀錄且無法復原。請輸入 DELETE 以確認：")
                    OutlinedTextField(
                        value = confirmText,
                        onValueChange = { confirmText = it },
                        label = { Text("輸入 DELETE") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.wipeAllAccountData()
                        showWipeDialog = false
                    },
                    enabled = !isBusy && confirmText.trim() == "DELETE",
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.danger,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("確認清除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeDialog = false }) {
                    Text("取消")
                }
            },
        )
    }
}
