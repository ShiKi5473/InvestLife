package tw.com.investlife.ui.tools.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tw.com.investlife.BuildConfig
import tw.com.investlife.R
import tw.com.investlife.data.ai.LocalModelStorageManager
import tw.com.investlife.data.ai.OnDeviceLlmBenchmarkService
import tw.com.investlife.data.backup.BackupManager
import tw.com.investlife.data.backup.ValidatedBackup
import tw.com.investlife.data.remote.StaticBundleSyncService
import tw.com.investlife.domain.ai.LlmBenchmarkProgress
import tw.com.investlife.domain.ai.LlmBenchmarkReport
import tw.com.investlife.domain.ai.LlmEngineState
import tw.com.investlife.domain.ai.OnDeviceLlmEngine
import tw.com.investlife.domain.ai.OnDeviceModelInfo
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.HolidayTradingCalendar
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.domain.model.WeekendOnlyTradingCalendar
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.FailedParseLogRepository
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.security.BiometricLockManager
import tw.com.investlife.domain.update.AppUpdateState
import tw.com.investlife.security.LockAvailability
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.SettingSwitchRow
import tw.com.investlife.ui.input.OnDeviceSpeechAvailability
import tw.com.investlife.ui.input.checkOnDeviceZhTwSupport
import tw.com.investlife.ui.theme.InvestLifeTheme
import tw.com.investlife.ui.update.updateFailureMessage
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.HistoricalBackfillScheduler
import tw.com.investlife.worker.SnapshotRebuildWorker
import tw.com.investlife.worker.WorkManagerSnapshotRebuildScheduler
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val prefsRepo: UserPreferencesRepository,
    private val backupManager: BackupManager,
    private val workScheduler: WorkScheduler,
    private val accountRepository: AccountRepository,
    private val transactionRepository: TransactionRepository,
    private val snapshotInvalidator: SnapshotInvalidator,
    private val snapshotRebuildScheduler: WorkManagerSnapshotRebuildScheduler,
    private val staticBundleSyncService: StaticBundleSyncService,
    private val marketBundleRepository: MarketBundleRepository,
    private val historicalBackfillScheduler: HistoricalBackfillScheduler,
    private val failedParseLogRepository: FailedParseLogRepository,
    private val localModelStorageManager: LocalModelStorageManager,
    private val onDeviceLlmEngine: OnDeviceLlmEngine,
    private val onDeviceLlmBenchmarkService: OnDeviceLlmBenchmarkService,
) : ViewModel() {
    val prefs: StateFlow<AppPreferences> = prefsRepo.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AppPreferences(),
    )

    val isBundleStale: StateFlow<Boolean> = combine(
        prefsRepo.preferencesFlow,
        marketBundleRepository.observeAllHolidays(),
    ) { currentPrefs, holidays ->
        if (!currentPrefs.staticBundleEnabled) return@combine false
        val calendar = if (holidays.isEmpty()) {
            WeekendOnlyTradingCalendar
        } else {
            HolidayTradingCalendar(holidays.map { it.date }.toSet())
        }
        StaticBundleSyncService.isBundleStale(
            latestEodDate = currentPrefs.latestBundleEodDate,
            calendar = calendar,
        ) || (currentPrefs.lastBundleSyncEpochMillis != null && currentPrefs.latestBundleEodDate == null)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = false,
    )

    fun isBundleUrlConfigured(): Boolean = BuildConfig.DATA_BUNDLE_BASE_URL.isNotBlank()

    private val _pendingRestoreBackup = MutableStateFlow<ValidatedBackup?>(null)
    val pendingRestoreBackup: StateFlow<ValidatedBackup?> = _pendingRestoreBackup.asStateFlow()

    /** 匯出失敗或匯出的備份無法還原；須由使用者確認，以免誤以為已有備份而清除或覆寫資料 */
    private val _exportProblem = MutableStateFlow<String?>(null)
    val exportProblem: StateFlow<String?> = _exportProblem.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    val failedParseLogCount: StateFlow<Int> = failedParseLogRepository.countFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = 0,
    )

    val installedModels: StateFlow<List<OnDeviceModelInfo>> = localModelStorageManager.installedModels
    val llmEngineState: StateFlow<LlmEngineState> = onDeviceLlmEngine.state

    private val _benchmarkProgress = MutableStateFlow<LlmBenchmarkProgress?>(null)
    val benchmarkProgress: StateFlow<LlmBenchmarkProgress?> = _benchmarkProgress.asStateFlow()

    private val _benchmarkReport = MutableStateFlow<LlmBenchmarkReport?>(null)
    val benchmarkReport: StateFlow<LlmBenchmarkReport?> = _benchmarkReport.asStateFlow()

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

    fun setStaticBundleEnabled(v: Boolean) = viewModelScope.launch {
        prefsRepo.setStaticBundleEnabled(v)
        if (v) {
            val calendar = runSuspendCatching { marketBundleRepository.loadTradingCalendar() }.getOrNull()
                ?: WeekendOnlyTradingCalendar
            workScheduler.scheduleStaticBundleSyncAt1930(ExistingWorkPolicy.KEEP, calendar)
        }
    }

    fun setYahooFallbackEnabled(v: Boolean) = viewModelScope.launch {
        prefsRepo.setYahooFallbackEnabled(v)
    }

    fun setAutoUpdateCheckEnabled(v: Boolean) = viewModelScope.launch {
        prefsRepo.setAutoUpdateCheckEnabled(v)
    }

    fun setFailedParseLogEnabled(v: Boolean) = viewModelScope.launch {
        prefsRepo.setFailedParseLogEnabled(v)
    }

    fun defaultFailedParseLogFileName(): String {
        val stamp = LocalDate.now(WorkScheduler.TAIPEI_ZONE).format(DateTimeFormatter.BASIC_ISO_DATE)
        return "investlife_failed_parse_$stamp.jsonl"
    }

    fun exportFailedParseLogToUri(contentResolver: android.content.ContentResolver, uri: Uri) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                runSuspendCatching {
                    val content = withContext(Dispatchers.IO) { failedParseLogRepository.exportJsonl() }
                    withContext(Dispatchers.IO) { contentResolver.overwriteText(uri, content) }
                }.onSuccess {
                    _statusMessage.value = context.getString(R.string.settings_failed_parse_export_ok)
                }.onFailure { e ->
                    _statusMessage.value = context.getString(
                        R.string.settings_failed_parse_export_failed_format,
                        e.message ?: "未知錯誤",
                    )
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun clearFailedParseLog() {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                runSuspendCatching {
                    withContext(Dispatchers.IO) { failedParseLogRepository.clear() }
                }.onSuccess {
                    _statusMessage.value = context.getString(R.string.settings_failed_parse_cleared)
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun syncStaticBundleNow() {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val result = withContext(Dispatchers.IO) { staticBundleSyncService.sync() }
                _statusMessage.value = if (result.success) {
                    context.getString(
                        R.string.settings_static_bundle_sync_ok_format,
                        result.updatedFiles,
                        result.upsertedClosesCount,
                    )
                } else {
                    context.getString(
                        R.string.settings_static_bundle_sync_failed_format,
                        result.errorMessage ?: "未知錯誤",
                    )
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun triggerPerSymbolBackfill() {
        historicalBackfillScheduler.enqueue()
        _statusMessage.value = context.getString(R.string.settings_advanced_backfill_started)
    }

    fun defaultBackupFileName(): String = backupManager.defaultBackupFileName()

    fun exportBackupToUri(contentResolver: android.content.ContentResolver, uri: Uri) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                runSuspendCatching {
                    val export = withContext(Dispatchers.IO) { backupManager.exportVerifiedBackup() }
                    withContext(Dispatchers.IO) { contentResolver.overwriteText(uri, export.json) }
                    export
                }.onSuccess { export ->
                    if (export.verificationError == null) {
                        _statusMessage.value = "備份匯出成功"
                    } else {
                        reportExportProblem(
                            context.getString(R.string.settings_backup_not_restorable_format, export.verificationError),
                        )
                    }
                }.onFailure { e ->
                    reportExportProblem(context.getString(R.string.settings_backup_export_failed_format, e.message ?: "未知錯誤"))
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    private fun reportExportProblem(message: String) {
        // 從還原對話框選擇「先備份」時，備份沒有成功就不該能直接覆寫
        _pendingRestoreBackup.value = null
        _exportProblem.value = message
    }

    fun dismissExportProblem() {
        _exportProblem.value = null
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

    fun triggerManualSnapshotRebuild() {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                runSuspendCatching {
                    val earliestTxDate = withContext(Dispatchers.IO) {
                        transactionRepository.getEarliestDate()
                    }
                    val earliestAccountDate = withContext(Dispatchers.IO) {
                        accountRepository.getAllAccounts().minOfOrNull { it.initialDate }
                    }
                    val earliestDate = listOfNotNull(earliestTxDate, earliestAccountDate).minOrNull()
                    if (earliestDate == null) {
                        _statusMessage.value = context.getString(R.string.settings_rebuild_no_data)
                        return@runSuspendCatching
                    }
                    snapshotInvalidator.markDirty(earliestDate)
                    val workId = snapshotRebuildScheduler.scheduleImmediate(keepExisting = false)
                    val finalInfo = snapshotRebuildScheduler.observeWork(workId)
                        .first { info -> info != null && info.state.isFinished }
                    if (finalInfo?.state == WorkInfo.State.SUCCEEDED) {
                        val rebuiltDays = finalInfo.outputData.getInt(SnapshotRebuildWorker.KEY_REBUILT_DAYS, 0)
                        val skippedDays = finalInfo.outputData.getInt(SnapshotRebuildWorker.KEY_SKIPPED_DAYS, 0)
                        val todayRewritten = finalInfo.outputData.getBoolean(SnapshotRebuildWorker.KEY_TODAY_REWRITTEN, false)
                        val todaySuffix = if (todayRewritten) {
                            context.getString(R.string.settings_rebuild_today_rewritten_suffix)
                        } else {
                            ""
                        }
                        _statusMessage.value = context.getString(
                            R.string.settings_rebuild_done_format,
                            rebuiltDays,
                            skippedDays,
                            todaySuffix,
                        )
                    } else {
                        _statusMessage.value = context.getString(R.string.settings_rebuild_failed)
                    }
                }.onFailure {
                    _statusMessage.value = context.getString(R.string.settings_rebuild_failed)
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun showMessage(message: String) {
        _statusMessage.value = message
    }

    fun importOnDeviceModelFromUri(contentResolver: android.content.ContentResolver, uri: Uri) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val result = localModelStorageManager.importFromUri(contentResolver, uri)
                result.onSuccess { model ->
                    val sizeMb = BigDecimal(model.sizeBytes)
                        .divide(BigDecimal(1024 * 1024), 1, RoundingMode.HALF_UP)
                        .toPlainString()
                    _statusMessage.value = context.getString(
                        R.string.settings_ai_import_ok_format,
                        model.fileName,
                        sizeMb,
                    )
                }.onFailure { err ->
                    _statusMessage.value = context.getString(
                        R.string.settings_ai_import_failed_format,
                        err.message ?: "未知錯誤",
                    )
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun loadOnDeviceModel(model: OnDeviceModelInfo) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                onDeviceLlmEngine.load(
                    modelPath = model.absolutePath,
                    modelName = model.fileName,
                ).onSuccess {
                    _statusMessage.value = context.getString(R.string.settings_ai_load_ok_format, model.fileName)
                }.onFailure { err ->
                    _statusMessage.value = context.getString(
                        R.string.settings_ai_load_failed_format,
                        err.message ?: "未知錯誤",
                    )
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun unloadOnDeviceModel() {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                onDeviceLlmEngine.unload()
                _statusMessage.value = context.getString(R.string.settings_ai_unloaded_ok)
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun deleteOnDeviceModel(model: OnDeviceModelInfo) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val state = onDeviceLlmEngine.state.value
                if (state is LlmEngineState.Ready && state.modelPath == model.absolutePath) {
                    onDeviceLlmEngine.unload()
                }
                localModelStorageManager.deleteModel(model.fileName)
                if (_benchmarkReport.value?.modelName == model.fileName) {
                    _benchmarkReport.value = null
                }
                _statusMessage.value = context.getString(R.string.settings_ai_deleted_ok_format, model.fileName)
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun runOnDeviceBenchmark(model: OnDeviceModelInfo) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _benchmarkProgress.value = LlmBenchmarkProgress(0, 11, model.fileName)
            try {
                val result = onDeviceLlmBenchmarkService.runBenchmark(model = model) { progress ->
                    _benchmarkProgress.value = progress
                }
                result.onSuccess { report ->
                    _benchmarkReport.value = report
                    _statusMessage.value = context.getString(
                        if (report.allGatesPassed) {
                            R.string.settings_ai_benchmark_done_pass
                        } else {
                            R.string.settings_ai_benchmark_done_fail
                        },
                    )
                }.onFailure { err ->
                    _statusMessage.value = context.getString(
                        R.string.settings_ai_benchmark_failed_format,
                        err.message ?: "未知錯誤",
                    )
                }
            } finally {
                _benchmarkProgress.value = null
                _isBusy.value = false
            }
        }
    }
}

/** 覆寫既有檔案時須截斷（"wt"），否則新內容較短時檔尾會殘留舊內容 */
private fun android.content.ContentResolver.overwriteText(uri: Uri, text: String) {
    openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: error("無法寫入所選檔案")
}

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
    val isBundleStale by viewModel.isBundleStale.collectAsStateWithLifecycle()
    val failedParseLogCount by viewModel.failedParseLogCount.collectAsStateWithLifecycle()
    val installedModels by viewModel.installedModels.collectAsStateWithLifecycle()
    val llmEngineState by viewModel.llmEngineState.collectAsStateWithLifecycle()
    val benchmarkProgress by viewModel.benchmarkProgress.collectAsStateWithLifecycle()
    val benchmarkReport by viewModel.benchmarkReport.collectAsStateWithLifecycle()
    val bundleUrlConfigured = remember { viewModel.isBundleUrlConfigured() }
    val dateTimeFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm") }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    var speechAvailability by remember { mutableStateOf(OnDeviceSpeechAvailability.CHECKING) }

    LaunchedEffect(Unit) {
        checkOnDeviceZhTwSupport(context) { speechAvailability = it }
    }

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
        checkOnDeviceZhTwSupport(context) { speechAvailability = it }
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

    val exportFailedLogLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportFailedParseLogToUri(context.contentResolver, uri)
        }
    }

    val importOnDeviceModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importOnDeviceModelFromUri(context.contentResolver, uri)
        }
    }

    var showWipeDialog by remember { mutableStateOf(false) }
    var pendingDeleteModel by remember { mutableStateOf<OnDeviceModelInfo?>(null) }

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
                MetricCard(title = stringResource(R.string.settings_card_accounting)) {
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_adjust_div_inventory),
                        checked = prefs.adjustCostWithDividendInventory,
                        onCheckedChange = viewModel::setAdjustDividendInventory,
                    )
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_adjust_div_realized),
                        checked = prefs.adjustCostWithDividendRealized,
                        onCheckedChange = viewModel::setAdjustDividendRealized,
                    )
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_include_fee_unrealized),
                        checked = prefs.includeFeeDiscountInUnrealized,
                        onCheckedChange = viewModel::setIncludeFeeDiscountUnrealized,
                    )
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_manual_lot_title),
                        subtitle = stringResource(R.string.settings_manual_lot_subtitle),
                        checked = prefs.manualLotSelectionEnabled,
                        onCheckedChange = viewModel::setManualLotSelection,
                    )
                    Text(
                        text = stringResource(R.string.settings_fee_rounding_label),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(FeeRoundingMode.entries) { mode ->
                            val labelRes = when (mode) {
                                FeeRoundingMode.FLOOR -> R.string.common_rounding_floor
                                FeeRoundingMode.HALF_UP -> R.string.common_rounding_half_up
                                FeeRoundingMode.CEILING -> R.string.common_rounding_ceiling
                            }
                            FilterChip(
                                selected = prefs.feeRoundingMode == mode,
                                onClick = { viewModel.setFeeRoundingMode(mode) },
                                label = { Text(stringResource(labelRes)) },
                            )
                        }
                    }
                }
            }

            item(key = "security_and_display_prefs") {
                MetricCard(title = stringResource(R.string.settings_card_security_display)) {
                    Text(
                        text = stringResource(R.string.settings_theme_mode_label),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ThemeMode.entries) { mode ->
                            val labelRes = when (mode) {
                                ThemeMode.DARK -> R.string.settings_theme_dark
                                ThemeMode.LIGHT -> R.string.settings_theme_light
                                ThemeMode.SYSTEM -> R.string.settings_theme_system
                            }
                            FilterChip(
                                selected = prefs.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = { Text(stringResource(labelRes)) },
                            )
                        }
                    }
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_show_home_xirr),
                        checked = prefs.showHomeAnnualizedReturn,
                        onCheckedChange = viewModel::setShowHomeAnnualized,
                    )
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_pin_inventory_bar),
                        checked = prefs.pinInventorySummaryBar,
                        onCheckedChange = viewModel::setPinInventorySummaryBar,
                    )
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_global_privacy_mask),
                        checked = prefs.privacyMaskEnabled,
                        onCheckedChange = viewModel::setPrivacyMask,
                    )
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_prevent_recents_title),
                        subtitle = stringResource(R.string.settings_prevent_recents_subtitle),
                        checked = prefs.preventRecentsScreenshot,
                        onCheckedChange = viewModel::setPreventRecentsScreenshot,
                    )
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_keep_screen_on),
                        checked = prefs.keepScreenOn,
                        onCheckedChange = viewModel::setKeepScreenOn,
                    )
                    val fragmentActivity = context as? FragmentActivity
                    val lockManager = remember(fragmentActivity) {
                        fragmentActivity?.let { BiometricLockManager(it) }
                    }
                    val noCredentialMsg = stringResource(R.string.biometric_error_none_enrolled)
                    val unsupportedMsg = stringResource(R.string.biometric_error_unsupported)
                    val tempUnavailableMsg = stringResource(R.string.biometric_error_temporarily_unavailable)
                    val disablePromptSubtitle = stringResource(R.string.biometric_prompt_disable_subtitle)
                    val disableCancelledMsg = stringResource(R.string.biometric_disable_cancelled)
                    fun availabilityErrorMessage(availability: LockAvailability): String = when (availability) {
                        LockAvailability.NoCredentialEnrolled -> noCredentialMsg
                        LockAvailability.Unsupported -> unsupportedMsg
                        LockAvailability.TemporarilyUnavailable,
                        LockAvailability.Available -> tempUnavailableMsg
                    }
                    val enableUnavailableNoCred = stringResource(
                        R.string.biometric_enable_unavailable_format,
                        noCredentialMsg,
                    )
                    val enableUnavailableUnsupported = stringResource(
                        R.string.biometric_enable_unavailable_format,
                        unsupportedMsg,
                    )
                    val enableUnavailableTemp = stringResource(
                        R.string.biometric_enable_unavailable_format,
                        tempUnavailableMsg,
                    )
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_biometric_title),
                        subtitle = stringResource(R.string.settings_biometric_subtitle),
                        checked = prefs.biometricLockEnabled,
                        onCheckedChange = { wantEnabled ->
                            val manager = lockManager
                            if (manager == null) {
                                viewModel.showMessage(tempUnavailableMsg)
                            } else if (wantEnabled) {
                                val availability = manager.checkAvailability()
                                when (availability) {
                                    LockAvailability.Available -> viewModel.setBiometricLock(true)
                                    LockAvailability.NoCredentialEnrolled -> viewModel.showMessage(enableUnavailableNoCred)
                                    LockAvailability.Unsupported -> viewModel.showMessage(enableUnavailableUnsupported)
                                    LockAvailability.TemporarilyUnavailable -> viewModel.showMessage(enableUnavailableTemp)
                                }
                            } else {
                                val availability = manager.authenticate(
                                    subtitle = disablePromptSubtitle,
                                    onSuccess = { viewModel.setBiometricLock(false) },
                                    onError = { viewModel.showMessage(disableCancelledMsg) },
                                )
                                if (availability != LockAvailability.Available) {
                                    viewModel.showMessage(availabilityErrorMessage(availability))
                                }
                            }
                        },
                    )
                }
            }

            item(key = "background_sync_settings") {
                MetricCard(title = stringResource(R.string.settings_card_background_sync)) {
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_auto_refresh_quotes_title),
                        subtitle = stringResource(R.string.settings_auto_refresh_quotes_subtitle),
                        checked = prefs.autoRefreshQuotesEnabled,
                        onCheckedChange = viewModel::setAutoRefreshQuotes,
                    )
                    Text(
                        text = stringResource(R.string.settings_background_sync_desc),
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
                            Text(stringResource(R.string.settings_app_info_button))
                        }
                        OutlinedButton(
                            onClick = viewModel::triggerImmediateClosingSync,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.Sync, contentDescription = null)
                            Text(stringResource(R.string.settings_sync_now_button))
                        }
                    }

                    OutlinedButton(
                        onClick = viewModel::triggerManualSnapshotRebuild,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.Sync, contentDescription = null)
                        Text(stringResource(R.string.settings_rebuild_snapshots_button))
                    }

                    HorizontalDivider(color = colors.cardBorder)

                    SettingSwitchRow(
                        title = stringResource(R.string.settings_static_bundle_title),
                        subtitle = stringResource(R.string.settings_static_bundle_subtitle),
                        checked = prefs.staticBundleEnabled,
                        onCheckedChange = viewModel::setStaticBundleEnabled,
                    )
                    if (!bundleUrlConfigured) {
                        Text(
                            text = stringResource(R.string.settings_static_bundle_not_configured),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.warning,
                        )
                    }
                    val lastSyncLabel = prefs.lastBundleSyncEpochMillis?.let { millis ->
                        val formatted = Instant.ofEpochMilli(millis)
                            .atZone(WorkScheduler.TAIPEI_ZONE)
                            .format(dateTimeFormatter)
                        stringResource(R.string.settings_static_bundle_last_sync_format, formatted)
                    } ?: stringResource(R.string.settings_static_bundle_never_synced)
                    Text(
                        text = lastSyncLabel,
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    prefs.latestBundleEodDate?.let { latestEod ->
                        Text(
                            text = stringResource(
                                R.string.settings_static_bundle_latest_eod_format,
                                latestEod.format(dateFormatter),
                            ),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                    }
                    if (isBundleStale) {
                        Text(
                            text = stringResource(R.string.settings_static_bundle_stale_warning),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.danger,
                        )
                    }
                    OutlinedButton(
                        onClick = viewModel::syncStaticBundleNow,
                        enabled = !isBusy && bundleUrlConfigured,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.Sync, contentDescription = null)
                        Text(stringResource(R.string.settings_static_bundle_sync_now_button))
                    }

                    HorizontalDivider(color = colors.cardBorder)

                    SettingSwitchRow(
                        title = stringResource(R.string.settings_yahoo_fallback_title),
                        subtitle = stringResource(R.string.settings_yahoo_fallback_subtitle),
                        checked = prefs.yahooFallbackEnabled,
                        onCheckedChange = viewModel::setYahooFallbackEnabled,
                    )
                    OutlinedButton(
                        onClick = viewModel::triggerPerSymbolBackfill,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null)
                        Text(stringResource(R.string.settings_advanced_backfill_button))
                    }

                    if (!hasNotificationPermission) {
                        Button(
                            onClick = {
                                if (shouldOpenNotificationSettings) {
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
                                stringResource(
                                    if (shouldOpenNotificationSettings) {
                                        R.string.settings_open_notification_settings
                                    } else {
                                        R.string.settings_request_notification_permission
                                    },
                                ),
                            )
                        }
                    }
                }
            }

            item(key = "quick_entry_and_voice") {
                MetricCard(title = stringResource(R.string.settings_card_quick_entry_voice)) {
                    val voiceStatusText = when (speechAvailability) {
                        OnDeviceSpeechAvailability.CHECKING ->
                            stringResource(R.string.settings_voice_status_checking)
                        OnDeviceSpeechAvailability.AVAILABLE ->
                            stringResource(R.string.settings_voice_status_ready)
                        OnDeviceSpeechAvailability.LANGUAGE_NOT_INSTALLED ->
                            stringResource(R.string.settings_voice_status_not_installed)
                        OnDeviceSpeechAvailability.UNAVAILABLE ->
                            stringResource(R.string.settings_voice_status_unavailable)
                    }
                    val voiceStatusColor = when (speechAvailability) {
                        OnDeviceSpeechAvailability.AVAILABLE -> colors.brandAccent
                        OnDeviceSpeechAvailability.LANGUAGE_NOT_INSTALLED -> colors.warning
                        else -> colors.textSecondary
                    }
                    Text(
                        text = voiceStatusText,
                        style = InvestLifeTheme.financialTypography.listValue,
                        color = voiceStatusColor,
                    )
                    Text(
                        text = stringResource(R.string.settings_voice_offline_pack_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_LOCALE_SETTINGS))
                            }.onFailure {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_SETTINGS))
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
                        Text(stringResource(R.string.settings_voice_open_language_settings))
                    }

                    HorizontalDivider(color = colors.cardBorder)

                    SettingSwitchRow(
                        title = stringResource(R.string.settings_failed_parse_log_title),
                        subtitle = stringResource(R.string.settings_failed_parse_log_subtitle),
                        checked = prefs.failedParseLogEnabled,
                        onCheckedChange = viewModel::setFailedParseLogEnabled,
                    )
                    Text(
                        text = stringResource(R.string.settings_failed_parse_log_count_format, failedParseLogCount),
                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                        color = colors.textSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                exportFailedLogLauncher.launch(viewModel.defaultFailedParseLogFileName())
                            },
                            enabled = !isBusy && failedParseLogCount > 0,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null)
                            Text(stringResource(R.string.settings_failed_parse_export_button))
                        }
                        OutlinedButton(
                            onClick = viewModel::clearFailedParseLog,
                            enabled = !isBusy && failedParseLogCount > 0,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.danger),
                        ) {
                            Icon(Icons.Rounded.DeleteForever, contentDescription = null)
                            Text(stringResource(R.string.settings_failed_parse_clear_button))
                        }
                    }
                }
            }

            item(key = "on_device_ai") {
                MetricCard(title = stringResource(R.string.settings_card_on_device_ai)) {
                    Text(
                        text = stringResource(R.string.settings_ai_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                    val engineStatusText = when (val s = llmEngineState) {
                        LlmEngineState.Unloaded ->
                            stringResource(R.string.settings_ai_engine_status_unloaded)
                        is LlmEngineState.Loading ->
                            stringResource(R.string.settings_ai_engine_status_loading_format, s.modelName)
                        is LlmEngineState.Ready ->
                            stringResource(R.string.settings_ai_engine_status_ready_format, s.modelName, s.activeBackend)
                        is LlmEngineState.Running ->
                            stringResource(R.string.settings_ai_engine_status_running_format, s.modelName, s.activeBackend)
                        is LlmEngineState.Error ->
                            stringResource(R.string.settings_ai_engine_status_error_format, s.message)
                    }
                    val engineStatusColor = when (llmEngineState) {
                        is LlmEngineState.Ready, is LlmEngineState.Running -> colors.brandAccent
                        is LlmEngineState.Error -> colors.danger
                        else -> colors.textSecondary
                    }
                    Text(
                        text = engineStatusText,
                        style = InvestLifeTheme.financialTypography.listValue,
                        color = engineStatusColor,
                    )

                    if (installedModels.isEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_ai_no_model_installed),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    } else {
                        installedModels.forEach { model ->
                            val sizeMb = remember(model.sizeBytes) {
                                BigDecimal(model.sizeBytes)
                                    .divide(BigDecimal(1024 * 1024), 1, RoundingMode.HALF_UP)
                                    .toPlainString()
                            }
                            val isLoadedThis = (llmEngineState as? LlmEngineState.Ready)?.modelPath == model.absolutePath
                            HorizontalDivider(color = colors.cardBorder)
                            Text(
                                text = stringResource(R.string.settings_ai_model_item_format, model.fileName, sizeMb),
                                style = InvestLifeTheme.financialTypography.listValue,
                                color = colors.textPrimary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        if (isLoadedThis) {
                                            viewModel.unloadOnDeviceModel()
                                        } else {
                                            viewModel.loadOnDeviceModel(model)
                                        }
                                    },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text(
                                        stringResource(
                                            if (isLoadedThis) {
                                                R.string.settings_ai_unload_model_button
                                            } else {
                                                R.string.settings_ai_load_model_button
                                            },
                                        ),
                                    )
                                }
                                OutlinedButton(
                                    onClick = { pendingDeleteModel = model },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.danger),
                                ) {
                                    Icon(Icons.Rounded.DeleteForever, contentDescription = null)
                                    Text(stringResource(R.string.settings_ai_delete_model_button))
                                }
                            }
                            Button(
                                onClick = { viewModel.runOnDeviceBenchmark(model) },
                                enabled = !isBusy,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text(stringResource(R.string.settings_ai_run_benchmark_button))
                            }
                        }
                    }

                    benchmarkProgress?.let { progress ->
                        LinearProgressIndicator(
                            progress = {
                                if (progress.totalSteps > 0) {
                                    progress.currentStep.toFloat() / progress.totalSteps.toFloat()
                                } else {
                                    0f
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = stringResource(
                                R.string.settings_ai_benchmark_progress_format,
                                progress.phaseLabel,
                                progress.currentStep,
                                progress.totalSteps,
                            ),
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = colors.textSecondary,
                        )
                    }

                    benchmarkReport?.let { report ->
                        val passText = stringResource(R.string.settings_ai_gate_pass)
                        val failText = stringResource(R.string.settings_ai_gate_fail)
                        HorizontalDivider(color = colors.cardBorder)
                        Text(
                            text = stringResource(
                                R.string.settings_ai_benchmark_summary_title,
                                report.modelName,
                                report.activeBackend,
                            ),
                            style = InvestLifeTheme.financialTypography.listValue,
                            color = if (report.allGatesPassed) colors.brandAccent else colors.warning,
                        )
                        Text(
                            text = stringResource(
                                R.string.settings_ai_benchmark_accuracy_format,
                                report.passedCases,
                                report.totalCases,
                                report.jsonAccuracyPercent.toPlainString(),
                                if (report.passedAccuracyGate) passText else failText,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = stringResource(
                                R.string.settings_ai_benchmark_ttft_format,
                                report.medianTtftMillis,
                                report.p90TtftMillis,
                                if (report.passedTtftGate) passText else failText,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = stringResource(
                                R.string.settings_ai_benchmark_tps_format,
                                report.baselineTps.toPlainString(),
                                report.tailTps.toPlainString(),
                                report.tpsDegradationPercent.toPlainString(),
                                if (report.passedTpsDegradationGate) passText else failText,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = stringResource(
                                R.string.settings_ai_benchmark_memory_format,
                                report.peakMemoryMb.toPlainString(),
                                if (report.passedMemoryGate) passText else failText,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                        )
                        val failedCases = report.outcomes.filterNot { it.passed }
                        if (failedCases.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.settings_ai_benchmark_failed_cases_title),
                                style = InvestLifeTheme.financialTypography.secondaryLabel,
                                color = colors.warning,
                            )
                            failedCases.forEach { item ->
                                Text(
                                    text = stringResource(
                                        R.string.settings_ai_benchmark_failed_case_format,
                                        item.caseId,
                                        item.errorReason ?: "未通過",
                                        item.rawOutputPreview ?: "-",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = { importOnDeviceModelLauncher.launch(arrayOf("*/*")) },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null)
                        Text(stringResource(R.string.settings_ai_import_model_button))
                    }
                }
            }

            item(key = "app_update") {
                MetricCard(title = stringResource(R.string.settings_card_app_update)) {
                    Text(
                        text = stringResource(R.string.settings_current_version_format, BuildConfig.VERSION_NAME),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_auto_update_check_title),
                        subtitle = stringResource(R.string.settings_auto_update_check_subtitle),
                        checked = prefs.autoUpdateCheckEnabled,
                        onCheckedChange = viewModel::setAutoUpdateCheckEnabled,
                    )
                    val isChecking = updateState == AppUpdateState.Checking
                    val checkResult = when {
                        updateState == AppUpdateState.UpToDate -> stringResource(R.string.settings_update_up_to_date)
                        updateState is AppUpdateState.Failed && updateState.release == null ->
                            updateFailureMessage(updateState.reason)
                        else -> null
                    }
                    if (checkResult != null) {
                        Text(
                            text = checkResult,
                            style = InvestLifeTheme.financialTypography.secondaryLabel,
                            color = if (updateState is AppUpdateState.Failed) colors.danger else colors.brandAccent,
                        )
                    }
                    OutlinedButton(
                        onClick = onCheckForUpdate,
                        enabled = !isChecking,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.Sync, contentDescription = null)
                        Text(
                            stringResource(
                                if (isChecking) R.string.settings_update_checking else R.string.settings_check_update_button,
                            ),
                        )
                    }
                }
            }

            item(key = "backup_and_restore") {
                MetricCard(title = stringResource(R.string.settings_card_backup)) {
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
                            Text(stringResource(R.string.settings_export_backup))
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
                            Text(stringResource(R.string.settings_import_backup))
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
                        Text(stringResource(R.string.settings_wipe_all_button))
                    }
                }
            }
        }
    }

    exportProblem?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissExportProblem,
            title = { Text(stringResource(R.string.settings_backup_problem_title)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissExportProblem) {
                    Text(stringResource(R.string.common_confirm))
                }
            },
        )
    }

    pendingRestoreBackup?.let { validated ->
        AlertDialog(
            onDismissRequest = { if (!isBusy) viewModel.cancelRestoreBackup() },
            title = { Text(stringResource(R.string.settings_restore_dialog_title)) },
            text = {
                val message = stringResource(
                    R.string.settings_restore_dialog_msg_format,
                    validated.schemaVersion,
                    validated.exportedAt,
                    validated.accountCount,
                    validated.transactionCount,
                    validated.dividendCount,
                )
                val droppedNote = if (validated.droppedScheduleCount > 0) {
                    "\n\n" + stringResource(
                        R.string.settings_restore_dropped_schedules_format,
                        validated.droppedScheduleCount,
                    )
                } else {
                    ""
                }
                Text(message + droppedNote)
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
                    Text(stringResource(R.string.settings_restore_confirm_button))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { exportBackupLauncher.launch(viewModel.defaultBackupFileName()) },
                        enabled = !isBusy,
                    ) {
                        Text(stringResource(R.string.settings_restore_backup_first_button))
                    }
                    TextButton(
                        onClick = viewModel::cancelRestoreBackup,
                        enabled = !isBusy,
                    ) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        )
    }

    pendingDeleteModel?.let { targetModel ->
        AlertDialog(
            onDismissRequest = { if (!isBusy) pendingDeleteModel = null },
            title = { Text(stringResource(R.string.settings_ai_delete_dialog_title)) },
            text = {
                Text(stringResource(R.string.settings_ai_delete_dialog_msg_format, targetModel.fileName))
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteOnDeviceModel(targetModel)
                        pendingDeleteModel = null
                    },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.danger,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(stringResource(R.string.settings_ai_delete_confirm_button))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDeleteModel = null },
                    enabled = !isBusy,
                ) {
                    Text(stringResource(R.string.common_cancel))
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
            title = { Text(stringResource(R.string.settings_wipe_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_wipe_dialog_msg))
                    OutlinedTextField(
                        value = confirmText,
                        onValueChange = { confirmText = it },
                        label = { Text(stringResource(R.string.settings_wipe_input_label)) },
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
                    Text(stringResource(R.string.settings_wipe_confirm_button))
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}
