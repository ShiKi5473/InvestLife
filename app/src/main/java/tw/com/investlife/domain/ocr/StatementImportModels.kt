package tw.com.investlife.domain.ocr

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.LedgerDraft

/**
 * 成交單 OCR 解析來源引擎。
 */
enum class StatementParseSource {
    RULE_BASED,
    ON_DEVICE_LLM,
}

/**
 * 截圖解析後的單筆候選匯入項目。
 */
@Immutable
data class StatementImportCandidate(
    val id: String,
    val draft: LedgerDraft,
    val needsLotCheck: Boolean = false,
    val isSuspectedDuplicate: Boolean = false,
    val duplicateHint: String? = null,
    val numericWarnings: List<String> = emptyList(),
    val selected: Boolean = !isSuspectedDuplicate,
)

/**
 * 截圖解析整體結果（含原始聚類文字、候選清單與警示／拒單資訊）。
 */
@Immutable
data class StatementImportParseOutcome(
    val rawOcrText: String,
    val source: StatementParseSource,
    val candidates: List<StatementImportCandidate>,
    val warnings: List<String> = emptyList(),
    val rejectedReason: String? = null,
    val isVerified: Boolean = true,
    val unrecognizedLines: List<String> = emptyList(),
)
