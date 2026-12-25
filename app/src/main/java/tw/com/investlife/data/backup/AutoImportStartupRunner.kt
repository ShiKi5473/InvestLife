package tw.com.investlife.data.backup

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import tw.com.investlife.BuildConfig
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.WorkScheduler
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 檢查應用程式外部專屬目錄是否存在一次性自動匯入備份檔 (`auto_import_backup.json`)。
 * - 僅於 DEBUG 組態執行，避免正式環境無提示覆蓋使用者資料。
 * - 還原前先匯出既有資料作為復原點；還原成功後更名封存或刪除，並記錄時間戳記防止重複覆寫。
 */
@Singleton
class AutoImportStartupRunner @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val backupManager: BackupManager,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val workScheduler: WorkScheduler,
) {
    suspend fun importPendingExternalBackupIfPresent() {
        if (!BuildConfig.DEBUG) return

        val baseDir = context.getExternalFilesDir(null) ?: return
        val importFile = File(baseDir, PENDING_BACKUP_FILE_NAME)
        if (!importFile.exists() || !importFile.isFile) return

        val fileLastModified = importFile.lastModified()
        if (fileLastModified > 0L &&
            fileLastModified == userPreferencesRepository.getLastAutoImportedModifiedMillis()
        ) {
            return
        }

        runSuspendCatching {
            val rawJson = importFile.readText(Charsets.UTF_8)
            val validated = backupManager.validateBackupJson(rawJson).getOrThrow()

            // 還原前先備份既有資料作為本地復原點；備份失敗或無法還原時中止，保留現有資料
            val preBackup = backupManager.exportVerifiedBackup()
            File(baseDir, "pre_auto_import_${System.currentTimeMillis()}.json")
                .writeText(preBackup.json, Charsets.UTF_8)
            check(preBackup.verificationError == null) { "現有資料的復原點無法還原：${preBackup.verificationError}" }

            backupManager.restoreValidatedBackup(validated)

            val archivedFile = File(baseDir, ARCHIVED_BACKUP_FILE_NAME)
            if (archivedFile.exists()) {
                archivedFile.delete()
            }
            val archivedOrDeleted = importFile.renameTo(archivedFile) || importFile.delete()
            if (!archivedOrDeleted) {
                if (fileLastModified > 0L) {
                    userPreferencesRepository.setLastAutoImportedModifiedMillis(fileLastModified)
                }
                Log.w(TAG, "已匯入備份檔，但無法更名或刪除暫存檔: ${importFile.absolutePath}")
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
        const val ARCHIVED_BACKUP_FILE_NAME = "auto_import_backup.imported.json"
    }
}
