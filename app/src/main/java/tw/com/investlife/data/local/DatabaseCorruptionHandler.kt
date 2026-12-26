package tw.com.investlife.data.local

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * 資料庫損毀時將原檔改名保留（而不是像 Android 預設直接刪檔），並記下通知旗標提醒使用者從備份還原。
 */
object DatabaseCorruptionHandler {
    private const val PREFS_NAME = "db_integrity"
    private const val KEY_CORRUPT_BACKUP_NAME = "corrupt_backup_name"

    private val notice = MutableStateFlow<String?>(null)
    private val corruptionLock = Any()
    private var isFileQuarantined = false

    /** 保留下來的損毀檔名；使用中才發現損毀時也會立即更新 */
    fun observeCorruptionNotice(context: Context): StateFlow<String?> {
        val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CORRUPT_BACKUP_NAME, null)
            ?.takeIf { it.isNotBlank() }
        notice.compareAndSet(null, stored)
        return notice.asStateFlow()
    }

    fun clearCorruptionNotice(context: Context) {
        notice.value = null
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_CORRUPT_BACKUP_NAME)
            .apply()
    }

    internal fun recordCorruptionNotice(context: Context, backupFileName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CORRUPT_BACKUP_NAME, backupFileName)
            .commit()
        notice.value = backupFileName
    }

    /** 將損毀的 DB 主檔與 `-wal`/`-shm` 改名保留；回傳主檔改名後的 [File]，失敗時回傳 null。 */
    internal fun quarantineCorruptedFiles(dbFile: File, timestampMillis: Long = System.currentTimeMillis()): File? {
        if (!dbFile.exists()) return null
        val target = File(dbFile.parentFile, "${dbFile.name}.corrupt.$timestampMillis")
        val renamed = dbFile.renameTo(target)
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            val sidecar = File("${dbFile.path}$suffix")
            if (sidecar.exists()) {
                sidecar.renameTo(File("${target.path}$suffix"))
            }
        }
        return if (renamed) target else null
    }

    fun openHelperFactory(context: Context): SupportSQLiteOpenHelper.Factory {
        val delegate = FrameworkSQLiteOpenHelperFactory()
        val appContext = context.applicationContext
        return SupportSQLiteOpenHelper.Factory { config ->
            val originalCallback = config.callback
            val preservingCallback = object : SupportSQLiteOpenHelper.Callback(originalCallback.version) {
                override fun onConfigure(db: SupportSQLiteDatabase) = originalCallback.onConfigure(db)
                override fun onCreate(db: SupportSQLiteDatabase) = originalCallback.onCreate(db)
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                    originalCallback.onUpgrade(db, oldVersion, newVersion)
                override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                    originalCallback.onDowngrade(db, oldVersion, newVersion)
                override fun onOpen(db: SupportSQLiteDatabase) = originalCallback.onOpen(db)

                override fun onCorruption(db: SupportSQLiteDatabase) {
                    synchronized(corruptionLock) {
                        val wasOpen = db.isOpen
                        // 同時進行的其他查詢也會回報同一次損毀，這時檔案已改名，不能再動到新建立的資料庫
                        if (!wasOpen && isFileQuarantined) return
                        val path = db.path
                        if (wasOpen) runCatching { db.close() }
                        val preserved = path?.takeIf { it.isNotBlank() }?.let { quarantineCorruptedFiles(File(it)) }
                        isFileQuarantined = isFileQuarantined || preserved != null
                        recordCorruptionNotice(appContext, preserved?.name ?: config.name ?: "invest_life.db")
                    }
                }
            }
            delegate.create(
                SupportSQLiteOpenHelper.Configuration.builder(config.context)
                    .name(config.name)
                    .callback(preservingCallback)
                    .noBackupDirectory(config.useNoBackupDirectory)
                    .build(),
            )
        }
    }
}
