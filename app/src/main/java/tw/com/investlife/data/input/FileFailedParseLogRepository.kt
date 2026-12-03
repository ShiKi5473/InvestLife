package tw.com.investlife.data.input

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tw.com.investlife.domain.repository.FailedParseLogEntry
import tw.com.investlife.domain.repository.FailedParseLogRepository
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class FailedParseLogDto(
    val timestampEpochMillis: Long,
    val rawInput: String,
    val missingFields: List<String> = emptyList(),
    val ambiguousQueries: List<String> = emptyList(),
    val rejectionMessage: String? = null,
    val detectedKind: String? = null,
)

@Singleton
class FileFailedParseLogRepository internal constructor(
    private val file: File,
    baseJson: Json,
) : FailedParseLogRepository {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        json: Json,
    ) : this(
        file = File(File(context.filesDir, LOG_DIR_NAME), LOG_FILE_NAME),
        baseJson = json,
    )

    private val mutex = Mutex()
    private val lineJson = Json(baseJson) {
        prettyPrint = false
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val _countFlow = MutableStateFlow(countNonEmptyLines(file))
    override val countFlow: Flow<Int> = _countFlow.asStateFlow()

    override suspend fun record(entry: FailedParseLogEntry) {
        if (entry.rawInput.isBlank()) return
        mutex.withLock {
            val dto = FailedParseLogDto(
                timestampEpochMillis = entry.timestampEpochMillis,
                rawInput = entry.rawInput,
                missingFields = entry.missingFields,
                ambiguousQueries = entry.ambiguousQueries,
                rejectionMessage = entry.rejectionMessage,
                detectedKind = entry.detectedKind,
            )
            val encodedLine = lineJson.encodeToString(FailedParseLogDto.serializer(), dto)
            val existingLines = readNonEmptyLinesUnsafe()
            val updated = (existingLines + encodedLine).takeLast(MAX_ENTRIES)
            writeLinesUnsafe(updated)
            _countFlow.value = updated.size
        }
    }

    override suspend fun readAll(): List<FailedParseLogEntry> = mutex.withLock {
        val lines = readNonEmptyLinesUnsafe()
        lines.mapNotNull { line ->
            runCatching {
                val dto = lineJson.decodeFromString(FailedParseLogDto.serializer(), line)
                FailedParseLogEntry(
                    timestampEpochMillis = dto.timestampEpochMillis,
                    rawInput = dto.rawInput,
                    missingFields = dto.missingFields,
                    ambiguousQueries = dto.ambiguousQueries,
                    rejectionMessage = dto.rejectionMessage,
                    detectedKind = dto.detectedKind,
                )
            }.getOrNull()
        }
    }

    override suspend fun exportJsonl(): String = mutex.withLock {
        val lines = readNonEmptyLinesUnsafe()
        if (lines.isEmpty()) "" else lines.joinToString(separator = "\n", postfix = "\n")
    }

    override suspend fun clear() {
        mutex.withLock {
            if (file.exists()) {
                file.delete()
            }
            _countFlow.value = 0
        }
    }

    private fun readNonEmptyLinesUnsafe(): List<String> {
        if (!file.exists()) return emptyList()
        return file.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
    }

    private fun writeLinesUnsafe(lines: List<String>) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val text = if (lines.isEmpty()) "" else lines.joinToString(separator = "\n", postfix = "\n")
        file.writeText(text, Charsets.UTF_8)
    }

    companion object {
        const val LOG_DIR_NAME = "nl_parse_failures"
        const val LOG_FILE_NAME = "failures.jsonl"
        const val MAX_ENTRIES = 1_000

        private fun countNonEmptyLines(file: File): Int {
            if (!file.exists()) return 0
            return runCatching {
                file.useLines(Charsets.UTF_8) { seq -> seq.count { it.isNotBlank() } }
            }.getOrDefault(0)
        }
    }
}
