package tw.com.investlife.data.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tw.com.investlife.R
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.util.toUserMessage
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 讓備份匯出與還原在 Application 等級的 Scope 執行，避免使用者離開設定頁時悄悄取消、留下 0 byte 檔案或遺漏設定寫入。
 */
@Singleton
class BackupOperationCoordinator private constructor(
    private val backupManager: BackupManager,
    private val scope: CoroutineScope,
    private val formatNotRestorable: (String) -> String,
    private val formatExportFailed: (String) -> String,
    private val showOutsideSettings: (String) -> Unit,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        backupManager: BackupManager,
    ) : this(
        backupManager = backupManager,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        formatNotRestorable = { message -> context.getString(R.string.settings_backup_not_restorable_format, message) },
        formatExportFailed = { message -> context.getString(R.string.settings_backup_export_failed_format, message) },
        showOutsideSettings = { message ->
            context.mainExecutor.execute { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
        },
    )

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _exportProblem = MutableStateFlow<String?>(null)
    val exportProblem: StateFlow<String?> = _exportProblem.asStateFlow()

    private val _pendingRestoreBackup = MutableStateFlow<ValidatedBackup?>(null)
    val pendingRestoreBackup: StateFlow<ValidatedBackup?> = _pendingRestoreBackup.asStateFlow()

    fun consumeStatusMessage() {
        _statusMessage.value = null
    }

    fun dismissExportProblem() {
        _exportProblem.value = null
    }

    fun cancelRestoreBackup() {
        _pendingRestoreBackup.value = null
    }

    fun setPendingRestoreBackup(validated: ValidatedBackup) {
        _pendingRestoreBackup.value = validated
    }

    fun exportBackupToUri(contentResolver: ContentResolver, uri: Uri): Job? =
        exportBackup(
            isNewFile = { isEmptyDocument(contentResolver, uri) },
            writeJson = { json ->
                contentResolver.openOutputStream(uri, "wt")
                    ?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    ?: error("無法寫入所選檔案")
            },
            deleteFile = { deleteDocument(contentResolver, uri) },
        )

    /**
     * @param isNewFile 目標是否為剛建立的空檔。使用者可能選擇覆寫既有的備份，這時匯出失敗不能刪除，
     *   內容無法還原時也不能蓋掉它
     */
    internal fun exportBackup(
        isNewFile: () -> Boolean,
        writeJson: suspend (String) -> Unit,
        deleteFile: () -> Unit,
    ): Job? {
        if (_isBusy.value) return null
        _isBusy.value = true
        return scope.launch {
            try {
                val isNew = runCatching { isNewFile() }.getOrDefault(false)
                runSuspendCatching {
                    val export = backupManager.exportVerifiedBackup()
                    check(isNew || export.verificationError == null) { export.verificationError.orEmpty() }
                    writeJson(export.json)
                    export
                }.onSuccess { export ->
                    if (export.verificationError == null) {
                        _statusMessage.value = "備份匯出成功"
                    } else {
                        reportExportProblem(formatNotRestorable(export.verificationError))
                    }
                }.onFailure { e ->
                    if (isNew) deleteFile()
                    reportExportProblem(formatExportFailed(e.toUserMessage("未知錯誤")))
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun confirmRestoreBackup(): Job? {
        if (_isBusy.value) return null
        val validated = _pendingRestoreBackup.value ?: return null
        _pendingRestoreBackup.value = null
        _isBusy.value = true
        return scope.launch {
            try {
                runSuspendCatching {
                    backupManager.restoreValidatedBackupWithResult(validated)
                }.onSuccess { result ->
                    _statusMessage.value = if (result.preferencesError == null) {
                        "還原完成：共匯入 ${validated.accountCount} 個帳戶、${validated.transactionCount} 筆交易"
                    } else {
                        "帳本已還原（${validated.accountCount} 個帳戶、${validated.transactionCount} 筆交易），但部分設定套用失敗：${result.preferencesError}"
                    }
                }.onFailure { e ->
                    _statusMessage.value = "還原失敗，原本的資料沒有變動：${e.toUserMessage("未知錯誤")}"
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun wipeAllAccountData(): Job? {
        if (_isBusy.value) return null
        _isBusy.value = true
        return scope.launch {
            try {
                runSuspendCatching {
                    backupManager.wipeAllAccountData()
                }.onSuccess {
                    _statusMessage.value = "已清除所有帳戶與交易資料"
                }.onFailure { e ->
                    _statusMessage.value = "清除失敗，資料沒有變動：${e.toUserMessage("未知錯誤")}"
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    private fun reportExportProblem(message: String) {
        // 從還原對話框選擇「先備份」時，備份沒有成功就不該能直接覆寫
        _pendingRestoreBackup.value = null
        // 已離開設定頁時看不到對話框，另外提示以免誤以為已有備份；回到設定頁仍會顯示完整說明
        if (_exportProblem.subscriptionCount.value == 0) showOutsideSettings(message)
        _exportProblem.value = message
    }

    companion object {
        /** 查不到大小時視為既有檔案 */
        private fun isEmptyDocument(resolver: ContentResolver, uri: Uri): Boolean =
            resolver.openFileDescriptor(uri, "r")?.use { it.statSize == 0L } ?: false

        private fun deleteDocument(resolver: ContentResolver, uri: Uri) {
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                .onFailure { runCatching { resolver.delete(uri, null, null) } }
        }

        internal fun forTest(
            backupManager: BackupManager,
            scope: CoroutineScope,
            formatNotRestorable: (String) -> String = { "無法還原：$it" },
            formatExportFailed: (String) -> String = { "匯出失敗：$it" },
            showOutsideSettings: (String) -> Unit = {},
        ) = BackupOperationCoordinator(
            backupManager = backupManager,
            scope = scope,
            formatNotRestorable = formatNotRestorable,
            formatExportFailed = formatExportFailed,
            showOutsideSettings = showOutsideSettings,
        )
    }
}
