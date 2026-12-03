package tw.com.investlife.domain.repository

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

@Immutable
data class FailedParseLogEntry(
    val timestampEpochMillis: Long,
    val rawInput: String,
    val missingFields: List<String>,
    val ambiguousQueries: List<String>,
    val rejectionMessage: String?,
    val detectedKind: String?,
)

/**
 * 本機解析失敗句紀錄（預設關閉、僅存於手機內部儲存、供後續 P8-0 評估真實語料）。
 */
interface FailedParseLogRepository {
    val countFlow: Flow<Int>
    suspend fun record(entry: FailedParseLogEntry)
    suspend fun readAll(): List<FailedParseLogEntry>
    suspend fun exportJsonl(): String
    suspend fun clear()
}

object NoOpFailedParseLogRepository : FailedParseLogRepository {
    override val countFlow: Flow<Int> = flowOf(0)
    override suspend fun record(entry: FailedParseLogEntry) = Unit
    override suspend fun readAll(): List<FailedParseLogEntry> = emptyList()
    override suspend fun exportJsonl(): String = ""
    override suspend fun clear() = Unit
}
