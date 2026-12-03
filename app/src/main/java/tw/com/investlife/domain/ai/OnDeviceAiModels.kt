package tw.com.investlife.domain.ai

import androidx.compose.runtime.Immutable
import java.math.BigDecimal

/**
 * 本機已匯入之 `.litertlm` 模型檔案資訊（不納入任何備份）。
 */
@Immutable
data class OnDeviceModelInfo(
    val fileName: String,
    val absolutePath: String,
    val sizeBytes: Long,
    val importedAtEpochMillis: Long,
)

/**
 * 離線基準測試（Benchmark）即時進度。
 */
@Immutable
data class LlmBenchmarkProgress(
    val currentStep: Int,
    val totalSteps: Int,
    val phaseLabel: String,
)

/**
 * 基準測試單題結果。
 */
@Immutable
data class LlmBenchmarkCaseOutcome(
    val caseId: String,
    val passed: Boolean,
    val ttftMillis: Long,
    val tokensPerSecond: BigDecimal,
    val errorReason: String? = null,
    val rawOutputPreview: String? = null,
)

/**
 * POCO F7 Ultra 離線實測基準報告，對應 P8-0 四項決策門檻：
 * 1. JSON 全欄位正確率 ≥ 90%
 * 2. 首字延遲（TTFT）≤ 2000 ms
 * 3. 連續推論 10 次後，TPS 下降 ≤ 30%
 * 4. 記憶體峰值 ≤ 4096 MB
 */
@Immutable
data class LlmBenchmarkReport(
    val modelName: String,
    val activeBackend: String,
    val totalCases: Int,
    val passedCases: Int,
    val jsonAccuracyPercent: BigDecimal,
    val medianTtftMillis: Long,
    val p90TtftMillis: Long,
    val baselineTps: BigDecimal,
    val tailTps: BigDecimal,
    val tpsDegradationPercent: BigDecimal,
    val peakMemoryMb: BigDecimal,
    val passedAccuracyGate: Boolean,
    val passedTtftGate: Boolean,
    val passedTpsDegradationGate: Boolean,
    val passedMemoryGate: Boolean,
    val allGatesPassed: Boolean,
    val outcomes: List<LlmBenchmarkCaseOutcome>,
)
