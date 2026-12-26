package tw.com.investlife.ui.tools.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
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
import tw.com.investlife.R
import tw.com.investlife.data.ai.LocalModelStorageManager
import tw.com.investlife.data.ai.OnDeviceLlmBenchmarkService
import tw.com.investlife.data.backup.BackupManager
import tw.com.investlife.data.backup.ValidatedBackup
import tw.com.investlife.data.remote.BundleSyncFailure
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
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.HistoricalBackfillScheduler
import tw.com.investlife.worker.SnapshotRebuildWorker
import tw.com.investlife.worker.WorkManagerSnapshotRebuildScheduler
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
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
            workScheduler.triggerImmediateStaticBundleSync()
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
                        context.getString(
                            when (result.failure) {
                                BundleSyncFailure.NOT_CONFIGURED -> R.string.settings_static_bundle_failure_not_configured
                                BundleSyncFailure.NETWORK -> R.string.settings_static_bundle_failure_network
                                BundleSyncFailure.APP_OUTDATED -> R.string.settings_static_bundle_failure_app_outdated
                                BundleSyncFailure.SOURCE_NOT_READY, null ->
                                    R.string.settings_static_bundle_failure_source_not_ready
                            },
                        ),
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
