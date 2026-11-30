package tw.com.investlife.ui.tools

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tw.com.investlife.R
import tw.com.investlife.data.backup.BackupManager
import tw.com.investlife.data.backup.ValidatedBackup
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.ui.components.AppBottomSheet
import tw.com.investlife.ui.components.FinancialText
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.util.launchCatching
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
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
        viewModelScope.launch {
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
        }
    }

    fun prepareRestoreFromUri(contentResolver: android.content.ContentResolver, uri: Uri) {
        viewModelScope.launch {
            runSuspendCatching {
                val rawJson = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                        it.readText()
                    } ?: error("無法讀取所選備份檔")
                }
                backupManager.validateBackupJson(rawJson).getOrThrow()
            }.onSuccess { validated ->
                _pendingRestoreBackup.value = validated
            }.onFailure { e ->
                _statusMessage.value = "備份檔驗證失敗：${e.message}"
            }
        }
    }

    fun confirmRestoreBackup() {
        val validated = _pendingRestoreBackup.value ?: return
        _pendingRestoreBackup.value = null
        viewModelScope.launch {
            runSuspendCatching {
                withContext(Dispatchers.IO) { backupManager.restoreValidatedBackup(validated) }
            }.onSuccess {
                _statusMessage.value =
                    "還原完成：共匯入 ${validated.accountCount} 個帳戶、${validated.transactionCount} 筆交易"
            }.onFailure { e ->
                _statusMessage.value = "還原失敗（已回滾）：${e.message}"
            }
        }
    }

    fun cancelRestoreBackup() {
        _pendingRestoreBackup.value = null
    }

    fun wipeAllAccountData() {
        viewModelScope.launch {
            runSuspendCatching {
                withContext(Dispatchers.IO) { backupManager.wipeAllAccountData() }
            }.onSuccess {
                _statusMessage.value = "已清空所有帳戶與帳務資料"
            }.onFailure { e ->
                _statusMessage.value = "清除失敗：${e.message}"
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    prefs: AppPreferences,
    pendingRestoreBackup: ValidatedBackup?,
    statusMessage: String?,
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
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasNotificationPermission = granted
    }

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
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                title = { Text(stringResource(R.string.settings_title)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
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
                MetricCard(title = "隱私安全與顯示（Android 16 / Poco F7 Ultra）") {
                    SettingSwitchRow(
                        title = "深色 AMOLED 主題",
                        checked = prefs.themeMode == ThemeMode.DARK,
                        onCheckedChange = { dark ->
                            viewModel.setThemeMode(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
                        },
                    )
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

            item(key = "hyperos_background_sync") {
                MetricCard(title = "背景排程與 HyperOS 執行權限檢查") {
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_auto_refresh_quotes_title),
                        subtitle = stringResource(R.string.settings_auto_refresh_quotes_subtitle),
                        checked = prefs.autoRefreshQuotesEnabled,
                        onCheckedChange = viewModel::setAutoRefreshQuotes,
                    )
                    Text(
                        text = "系統已排程每日 08:30 檢查除權息與發放日通知、每日 14:30 同步 TWSE/TPEx 收盤價並寫入資產快照。若於小米 HyperOS 上發現排程延遲，請至系統詳細資訊頁開啟「自啟動」並將省電策略設為「無限制」。",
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
                            Text(" HyperOS 設定")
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
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.NotificationsActive, contentDescription = null)
                            Text(" 允許發送除權息通知 (Android 16)")
                        }
                    }
                }
            }

            item(key = "backup_and_restore") {
                MetricCard(title = "本地備份與還原 (JSON)") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                exportBackupLauncher.launch(viewModel.defaultBackupFileName())
                            },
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
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null)
                            Text(" 從檔案還原")
                        }
                    }

                    OutlinedButton(
                        onClick = { showWipeDialog = true },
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
            onDismissRequest = viewModel::cancelRestoreBackup,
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
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.danger,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("確認覆寫還原")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelRestoreBackup) {
                    Text("取消")
                }
            },
        )
    }

    if (showWipeDialog) {
        var confirmText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showWipeDialog = false },
            title = { Text("危險操作：清除所有帳戶資料") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("此操作將永久清空所有帳戶、交易、庫存、資金與股利紀錄且無法復原。請輸入 DELETE 以確認：")
                    OutlinedTextField(
                        value = confirmText,
                        onValueChange = { confirmText = it },
                        label = { Text("輸入 DELETE") },
                        singleLine = true,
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
                    enabled = confirmText.trim() == "DELETE",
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

@Composable
private fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
) {
    val colors = InvestLifeTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = InvestLifeTheme.financialTypography.secondaryLabel,
                    color = colors.textSecondary,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfitCalculatorScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val costCalculator = remember { CalculateTradeCostUseCase() }
    var symbolInput by remember { mutableStateOf("2330") }
    var sharesInput by remember { mutableStateOf("1000") }
    var buyPriceInput by remember { mutableStateOf("100") }
    var sellPriceInput by remember { mutableStateOf("110") }
    var discountInput by remember { mutableStateOf("0.28") }

    val shares = sharesInput.trim().replace(",", "").toBigDecimalOrNull()
    val buyPrice = buyPriceInput.trim().replace(",", "").toBigDecimalOrNull()
    val sellPrice = sellPriceInput.trim().replace(",", "").toBigDecimalOrNull()
    val discount = discountInput.trim().replace(",", "").toBigDecimalOrNull()

    val sharesValid = shares != null &&
        shares > BigDecimal.ZERO &&
        shares.stripTrailingZeros().scale() <= 0
    val buyValid = buyPrice != null && buyPrice > BigDecimal.ZERO
    val sellValid = sellPrice != null && sellPrice > BigDecimal.ZERO
    val discountValid = discount != null && discount > BigDecimal.ZERO && discount <= BigDecimal.ONE

    val buyCost = if (sharesValid && buyValid && discountValid) {
        costCalculator(shares!!, buyPrice!!, TradeType.BUY_CASH, discount!!, stockSymbol = symbolInput)
    } else {
        null
    }
    val sellCost = if (sharesValid && sellValid && discountValid) {
        costCalculator(shares!!, sellPrice!!, TradeType.SELL_CASH, discount!!, stockSymbol = symbolInput)
    } else {
        null
    }
    val netPnl = if (buyCost != null && sellCost != null) {
        sellCost.netAmount.subtract(buyCost.netAmount)
    } else {
        BigDecimal.ZERO
    }

    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                title = { Text(stringResource(R.string.calculator_title)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.elementSpacing),
            verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            MetricCard(title = "輸入成交條件") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = symbolInput,
                        onValueChange = { symbolInput = it },
                        label = { Text("代號 (00開頭為ETF)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = discountInput,
                        onValueChange = { discountInput = it },
                        label = { Text("券商折數") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = !discountValid,
                        supportingText = if (!discountValid) { { Text("折數須介於 0.01 ～ 1.00") } } else null,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = sharesInput,
                    onValueChange = { sharesInput = it },
                    label = { Text("股數") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = !sharesValid,
                    supportingText = if (!sharesValid) { { Text("股數須為正整數") } } else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = buyPriceInput,
                        onValueChange = { buyPriceInput = it },
                        label = { Text("買進價") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = !buyValid,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = sellPriceInput,
                        onValueChange = { sellPriceInput = it },
                        label = { Text("賣出價") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = !sellValid,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            MetricCard(title = "試算結果") {
                FinancialText(
                    amount = netPnl,
                    style = InvestLifeTheme.financialTypography.primaryAsset,
                    trendColoring = true,
                    prefix = "預估淨損益 NT$ ",
                )
                if (buyCost != null && sellCost != null) {
                    FinancialText(
                        text = "買進手續費 ${buyCost.fee.toPlainString()} · 賣出手續費 ${sellCost.fee.toPlainString()} · 證交稅 ${sellCost.tax.toPlainString()}",
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Immutable
data class StockSplitManageUiState(
    val splits: List<StockSplit> = emptyList(),
    val latestCloseDateBySymbol: Map<String, LocalDate> = emptyMap(),
    val statusMessage: String? = null,
)

@HiltViewModel
class StockSplitManageViewModel @Inject constructor(
    private val splitRepository: StockSplitRepository,
    private val transactionRepository: TransactionRepository,
) : ViewModel() {
    private val statusMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<StockSplitManageUiState> = combine(
        splitRepository.observeAllSplits(),
        transactionRepository.observeAll(),
        statusMessage,
    ) { splits, transactions, message ->
        val latestCloseMap = transactions
            .asSequence()
            .filter { it.realizedPnl != null }
            .groupBy { it.stockSymbol.trim().uppercase() }
            .mapValues { (_, list) -> list.maxOf { it.date } }

        StockSplitManageUiState(
            splits = splits,
            latestCloseDateBySymbol = latestCloseMap,
            statusMessage = message,
        )
    }.catch { e ->
        if (e is CancellationException) throw e
        emit(StockSplitManageUiState(statusMessage = e.message ?: "載入分割資料失敗"))
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = StockSplitManageUiState(),
    )

    fun addSplit(symbol: String, numerator: BigDecimal, denominator: BigDecimal, date: LocalDate) {
        val normSymbol = symbol.trim().uppercase()
        if (normSymbol.isBlank()) {
            statusMessage.value = "請輸入股票代號"
            return
        }
        if (numerator <= BigDecimal.ZERO || denominator <= BigDecimal.ZERO) {
            statusMessage.value = "分割比例分子與分母皆須大於 0"
            return
        }
        if (numerator.compareTo(denominator) == 0) {
            statusMessage.value = "分割比例為 1 : 1，股數與均價不會異動，無需新增"
            return
        }
        val currentState = uiState.value
        val duplicateExists = currentState.splits.any {
            it.stockSymbol.trim().uppercase() == normSymbol && it.effectiveDate == date
        }
        if (duplicateExists) {
            statusMessage.value = "$normSymbol 於 $date 已存在分割／反分割紀錄，請先刪除原紀錄再新增"
            return
        }

        launchCatching {
            splitRepository.upsert(
                StockSplit(
                    stockSymbol = normSymbol,
                    effectiveDate = date,
                    numerator = numerator,
                    denominator = denominator,
                ),
            )
            val latestClose = currentState.latestCloseDateBySymbol[normSymbol]
            val kindLabel = if (numerator > denominator) "正向分割" else "反分割／減資"
            statusMessage.value = if (latestClose != null && !latestClose.isBefore(date)) {
                "已儲存 $normSymbol $kindLabel。注意：$date 之後已有已結算賣出紀錄，歷史已實現損益維持原交割金額不變。"
            } else {
                "已新增 $normSymbol $kindLabel 事件（生效日 $date）"
            }
        }
    }

    fun deleteSplit(id: Long) {
        launchCatching {
            splitRepository.deleteById(id)
            statusMessage.value = "已刪除分割／反分割紀錄"
        }
    }

    fun clearStatusMessage() {
        statusMessage.value = null
    }

    private fun launchCatching(block: suspend () -> Unit) {
        viewModelScope.launchCatching(
            onError = { e -> statusMessage.value = e.message ?: "操作失敗" },
        ) {
            block()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockSplitManageScreen(
    uiState: StockSplitManageUiState,
    onAddSplit: (String, BigDecimal, BigDecimal, LocalDate) -> Unit,
    onDeleteSplit: (Long) -> Unit = {},
    onDismissMessage: () -> Unit = {},
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAddSheet by remember { mutableStateOf(false) }
    var splitPendingDelete by remember { mutableStateOf<StockSplit?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onDismissMessage()
    }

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
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                title = { Text(stringResource(R.string.splits_title)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddSheet = true },
                containerColor = colors.brandAccent,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "新增分割／反分割事件")
            }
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
            if (uiState.splits.isEmpty()) {
                item(key = "splits_empty") {
                    MetricCard(title = "尚無股票分割／反分割紀錄") {
                        Text(
                            text = "支援正向分割（如 0050 一拆四：換發新股 4 / 原股數 1）與反分割／減資換股（如 2 併 1：換發新股 1 / 原股數 2）。系統依生效日動態還原歷史持股與均價。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
            } else {
                items(uiState.splits, key = { it.id }) { split ->
                    val isReverse = split.numerator < split.denominator
                    val kindTag = if (isReverse) "反分割／減資" else "正向分割"
                    val nStr = split.numerator.stripTrailingZeros().toPlainString()
                    val dStr = split.denominator.stripTrailingZeros().toPlainString()
                    val detailText = if (isReverse) {
                        "換股比例：原 $dStr 股併為新 $nStr 股（畸零股捨去至整數股）"
                    } else {
                        "分割比例：原 $dStr 股拆為新 $nStr 股"
                    }
                    MetricCard(title = "${split.stockSymbol} · $kindTag · 生效日 ${split.effectiveDate.format(dateFormatter)}") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                FinancialText(
                                    text = "比例 $nStr : $dStr",
                                    style = InvestLifeTheme.financialTypography.cardMetric,
                                )
                                Text(
                                    text = detailText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                            IconButton(onClick = { splitPendingDelete = split }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteForever,
                                    contentDescription = "刪除此分割紀錄",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    splitPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { splitPendingDelete = null },
            title = { Text("確認刪除分割紀錄") },
            text = {
                Text(
                    "確定刪除 ${target.stockSymbol}（生效日 ${target.effectiveDate.format(dateFormatter)}，比例 ${target.numerator.stripTrailingZeros().toPlainString()} : ${target.denominator.stripTrailingZeros().toPlainString()}）？刪除後未平倉持股股數與均價將立即依剩餘規則重算。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSplit(target.id)
                        splitPendingDelete = null
                    },
                ) {
                    Text("確認刪除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { splitPendingDelete = null }) { Text("取消") }
            },
        )
    }

    if (showAddSheet) {
        var symbol by remember { mutableStateOf("0050") }
        var isReverseSplitMode by remember { mutableStateOf(false) }
        var numerator by remember { mutableStateOf("4") }
        var denominator by remember { mutableStateOf("1") }
        var effectiveDate by remember { mutableStateOf(LocalDate.now()) }
        var showDatePicker by remember { mutableStateOf(false) }

        val normSymbol = symbol.trim().uppercase()
        val parsedN = numerator.trim().toBigDecimalOrNull()
        val parsedD = denominator.trim().toBigDecimalOrNull()
        val hasValidRatio = parsedN != null && parsedD != null &&
            parsedN > BigDecimal.ZERO && parsedD > BigDecimal.ZERO &&
            parsedN.compareTo(parsedD) != 0
        val duplicateExists = normSymbol.isNotBlank() && uiState.splits.any {
            it.stockSymbol.trim().uppercase() == normSymbol && it.effectiveDate == effectiveDate
        }
        val latestCloseDate = uiState.latestCloseDateBySymbol[normSymbol]
        val hasRetroactiveClose = latestCloseDate != null && !latestCloseDate.isBefore(effectiveDate)

        AppBottomSheet(
            onDismissRequest = { showAddSheet = false },
            title = "新增股票分割／反分割事件",
            subtitle = "規則僅套用於「買進日 < 生效日」的持股批次",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = !isReverseSplitMode,
                    onClick = {
                        isReverseSplitMode = false
                        numerator = "4"
                        denominator = "1"
                    },
                    label = { Text("正向分割（一拆多）") },
                    modifier = Modifier.weight(1f),
                )
                FilterChip(
                    selected = isReverseSplitMode,
                    onClick = {
                        isReverseSplitMode = true
                        numerator = "1"
                        denominator = "2"
                    },
                    label = { Text("反分割／減資（多併一）") },
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = symbol,
                    onValueChange = { symbol = it },
                    label = { Text("股票代號 *") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                    Text(" ${effectiveDate.format(dateFormatter)}")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = numerator,
                    onValueChange = { numerator = it },
                    label = { Text("換發新股數（分子）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = denominator,
                    onValueChange = { denominator = it },
                    label = { Text("原持有股數（分母）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
            }

            if (hasValidRatio) {
                val factor = parsedN!!.divide(parsedD!!, FinancialConstants.DIVISION_CONTEXT)
                val sampleShares = BigDecimal("1000")
                val samplePrice = BigDecimal("100")
                val postSampleShares = sampleShares
                    .multiply(factor, FinancialConstants.DIVISION_CONTEXT)
                    .setScale(0, RoundingMode.FLOOR)
                val postSamplePrice = if (postSampleShares > BigDecimal.ZERO) {
                    sampleShares.multiply(samplePrice)
                        .divide(postSampleShares, 2, RoundingMode.HALF_UP)
                } else {
                    BigDecimal.ZERO
                }
                val oddLotPost = BigDecimal("105")
                    .multiply(factor, FinancialConstants.DIVISION_CONTEXT)
                    .setScale(0, RoundingMode.FLOOR)

                MetricCard(title = if (parsedN > parsedD) "試算預覽（正向分割）" else "試算預覽（反分割／減資）") {
                    FinancialText(
                        text = "1,000 股 @ 100 元（成本 NT$ 100,000）→ ${postSampleShares.toPlainString()} 股 @ ${postSamplePrice.stripTrailingZeros().toPlainString()} 元",
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                    )
                    if (parsedN < parsedD) {
                        Text(
                            text = "台股不足 1 股之畸零股將自動無條件捨去至整數股，例如 105 股 → ${oddLotPost.toPlainString()} 股，總持股成本基準不變。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            } else if (parsedN != null && parsedD != null && parsedN.compareTo(parsedD) == 0) {
                Text(
                    text = "分子與分母相等（1 : 1）不會改變股數與均價，請輸入實際分割或反分割比例。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (duplicateExists) {
                Text(
                    text = "$normSymbol 於 ${effectiveDate.format(dateFormatter)} 已有一筆事件，請先刪除舊紀錄再重新建立，避免重複累乘股數。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (hasRetroactiveClose) {
                Text(
                    text = "提醒：$normSymbol 在 ${latestCloseDate?.format(dateFormatter)} 已有已結算賣出紀錄。新增此回溯事件只會還原「尚未平倉」的剩餘庫存，歷史已實現損益維持原交割金額。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.brandAccent,
                )
            }

            Button(
                onClick = {
                    val n = parsedN ?: return@Button
                    val d = parsedD ?: return@Button
                    if (normSymbol.isNotBlank() && hasValidRatio && !duplicateExists) {
                        onAddSplit(normSymbol, n, d, effectiveDate)
                        showAddSheet = false
                    }
                },
                enabled = normSymbol.isNotBlank() && hasValidRatio && !duplicateExists,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("儲存分割／反分割事件")
            }
        }

        if (showDatePicker) {
            val millis = effectiveDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val pickerState = rememberDatePickerState(initialSelectedDateMillis = millis)
            DatePickerDialog(
                onDismissRequest = { showDatePicker = false },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pickerState.selectedDateMillis?.let { m ->
                                effectiveDate = Instant.ofEpochMilli(m).atZone(ZoneOffset.UTC).toLocalDate()
                            }
                            showDatePicker = false
                        },
                    ) { Text("確定") }
                },
                dismissButton = {
                    TextButton(onClick = { showDatePicker = false }) { Text("取消") }
                },
            ) { DatePicker(state = pickerState) }
        }
    }
}
