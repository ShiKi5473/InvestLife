package tw.com.investlife.data.ai

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tw.com.investlife.domain.ai.OnDeviceModelInfo
import tw.com.investlife.util.runSuspendCatching
import java.io.File
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 本機端側模型檔案管理（儲存於 `filesDir/on_device_models/`）。
 *
 * - 透過 Android SAF 匯入 `.litertlm` 模型檔，複製過程使用 `.tmp` 緩衝並在完成後原子替換。
 * - 此目錄已於 `backup_rules.xml` 與 `data_extraction_rules.xml` 排除，且絕不納入 JSON 備份。
 */
@Singleton
class LocalModelStorageManager internal constructor(
    private val modelsDir: File,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(File(context.filesDir, MODELS_DIR_NAME))

    private val mutex = Mutex()
    private val _installedModels = MutableStateFlow(scanModelsDir())
    val installedModels: StateFlow<List<OnDeviceModelInfo>> = _installedModels.asStateFlow()

    fun refreshModels(): List<OnDeviceModelInfo> {
        val list = scanModelsDir()
        _installedModels.value = list
        return list
    }

    suspend fun importFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
    ): Result<OnDeviceModelInfo> = runSuspendCatching {
        withContext(Dispatchers.IO) {
            val displayName = resolveDisplayName(contentResolver, uri)
                ?: error("無法取得所選模型檔名稱")
            val stream = contentResolver.openInputStream(uri)
                ?: error("無法讀取所選檔案內容")
            stream.use { input ->
                importFromStream(displayName, input).getOrThrow()
            }
        }
    }

    suspend fun importFromStream(
        displayName: String,
        inputStream: InputStream,
    ): Result<OnDeviceModelInfo> = mutex.withLock {
        runSuspendCatching {
            withContext(Dispatchers.IO) {
                val safeName = sanitizeModelFileName(displayName)
                require(safeName.endsWith(MODEL_EXTENSION, ignoreCase = true)) {
                    "僅支援 $MODEL_EXTENSION 格式模型檔（目前為：$safeName）"
                }

                if (!modelsDir.exists()) {
                    modelsDir.mkdirs()
                }
                val targetFile = File(modelsDir, safeName)
                val tempFile = File(modelsDir, "$safeName.tmp")
                if (tempFile.exists()) {
                    tempFile.delete()
                }

                var totalBytes = 0L
                try {
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    tempFile.outputStream().use { output ->
                        while (true) {
                            val read = inputStream.read(buffer)
                            if (read < 0) break
                            if (read > 0) {
                                output.write(buffer, 0, read)
                                totalBytes += read
                            }
                        }
                        output.flush()
                    }
                    require(totalBytes > 0L) { "匯入的模型檔案為空（0 bytes）" }

                    if (targetFile.exists()) {
                        targetFile.delete()
                    }
                    check(tempFile.renameTo(targetFile)) {
                        "無法將暫存模型檔移至目標路徑：${targetFile.absolutePath}"
                    }
                } catch (t: Throwable) {
                    if (tempFile.exists()) {
                        tempFile.delete()
                    }
                    throw t
                }

                refreshModels()
                OnDeviceModelInfo(
                    fileName = targetFile.name,
                    absolutePath = targetFile.absolutePath,
                    sizeBytes = targetFile.length(),
                    importedAtEpochMillis = targetFile.lastModified(),
                )
            }
        }
    }

    suspend fun deleteModel(fileName: String): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            val safeName = File(fileName).name
            val targetFile = File(modelsDir, safeName)
            val deleted = if (targetFile.exists() && targetFile.isFile) {
                targetFile.delete()
            } else {
                false
            }
            refreshModels()
            deleted
        }
    }

    private fun scanModelsDir(): List<OnDeviceModelInfo> {
        if (!modelsDir.exists() || !modelsDir.isDirectory) return emptyList()
        return modelsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(MODEL_EXTENSION, ignoreCase = true) && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                OnDeviceModelInfo(
                    fileName = file.name,
                    absolutePath = file.absolutePath,
                    sizeBytes = file.length(),
                    importedAtEpochMillis = file.lastModified(),
                )
            }
            ?: emptyList()
    }

    private fun resolveDisplayName(contentResolver: ContentResolver, uri: Uri): String? {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun sanitizeModelFileName(rawName: String): String {
        val base = File(rawName).name.trim()
        val sanitized = base.replace(UNSAFE_FILENAME_REGEX, "_")
        require(sanitized.isNotBlank() && sanitized != "." && sanitized != "..") {
            "無效的模型檔名稱：$rawName"
        }
        return sanitized
    }

    companion object {
        const val MODELS_DIR_NAME = "on_device_models"
        const val MODEL_EXTENSION = ".litertlm"
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private val UNSAFE_FILENAME_REGEX = Regex("""[^A-Za-z0-9._-]""")
    }
}
