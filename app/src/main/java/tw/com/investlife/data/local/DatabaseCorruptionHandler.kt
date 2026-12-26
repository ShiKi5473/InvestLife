package tw.com.investlife.data.local

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import java.io.File

/**
 * 資料庫損毀時將原檔改名保留（而不是像 Android 預設直接刪檔），並記下通知旗標提醒使用者從備份還原。
 */
object DatabaseCorruptionHandler {
    private const val PREFS_NAME = "db_integrity"
    private const val KEY_CORRUPT_BACKUP_NAME = "corrupt_backup_name"

    fun pendingCorruptionNotice(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CORRUPT_BACKUP_NAME, null)
            ?.takeIf { it.isNotBlank() }

    fun clearCorruptionNotice(context: Context) {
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
                    val path = db.path
                    runCatching { db.close() }
                    if (!path.isNullOrBlank()) {
                        val dbFile = File(path)
                        val preserved = quarantineCorruptedFiles(dbFile)
                        recordCorruptionNotice(appContext, preserved?.name ?: dbFile.name)
                    } else {
                        recordCorruptionNotice(appContext, config.name ?: "invest_life.db")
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
