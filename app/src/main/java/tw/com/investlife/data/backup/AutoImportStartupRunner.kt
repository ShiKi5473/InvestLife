package tw.com.investlife.data.backup

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import tw.com.investlife.worker.WorkScheduler
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 檢查應用程式外部專屬目錄是否存在一次性自動匯入備份檔 (`auto_import_backup.json`)。
 * 若存在且通過 Schema 與完整性驗證，則原子寫入資料庫並刪除暫存檔，避免重複覆寫後續異動。
 */
@Singleton
class AutoImportStartupRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backupManager: BackupManager,
    private val workScheduler: WorkScheduler,
) {
    suspend fun importPendingExternalBackupIfPresent() {
        val baseDir = context.getExternalFilesDir(null) ?: return
        val importFile = File(baseDir, PENDING_BACKUP_FILE_NAME)
        if (!importFile.exists() || !importFile.isFile) return

        runCatching {
            val rawJson = importFile.readText(Charsets.UTF_8)
            val validated = backupManager.validateBackupJson(rawJson).getOrThrow()
            backupManager.restoreValidatedBackup(validated)
            if (!importFile.delete()) {
                Log.w(TAG, "已匯入備份檔，但無法刪除暫存檔: ${importFile.absolutePath}")
            }
            workScheduler.triggerImmediateClosingSync()
            Log.i(
                TAG,
                "自動匯入完成：${validated.accountCount} 帳戶 / ${validated.transactionCount} 筆交易 / ${validated.dividendCount} 筆股利",
            )
        }.onFailure { error ->
            Log.e(TAG, "自動匯入外部備份失敗，已略過不影響啟動", error)
        }
    }

    companion object {
        private const val TAG = "AutoImportStartupRunner"
        const val PENDING_BACKUP_FILE_NAME = "auto_import_backup.json"
    }
}
