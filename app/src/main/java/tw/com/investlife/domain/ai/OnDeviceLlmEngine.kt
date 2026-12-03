package tw.com.investlife.domain.ai

import kotlinx.coroutines.flow.StateFlow
import java.math.BigDecimal

/**
 * 端側推論硬體後端偏好。
 */
enum class LlmBackendPreference {
    AUTO_GPU_FALLBACK_CPU,
    GPU_ONLY,
    CPU_ONLY,
}

/**
 * 期望模型輸出的回應格式。
 */
enum class LlmResponseFormat {
    TEXT,
    JSON,
}

/**
 * 端側語言模型引擎狀態。
 */
sealed class LlmEngineState {
    data object Unloaded : LlmEngineState()

    data class Loading(val modelName: String) : LlmEngineState()

    data class Ready(
        val modelName: String,
        val modelPath: String,
        val activeBackend: String,
    ) : LlmEngineState()

    data class Running(
        val modelName: String,
        val activeBackend: String,
    ) : LlmEngineState()

    data class Error(
        val message: String,
        val modelName: String? = null,
    ) : LlmEngineState()
}

/**
 * 端側推論單次請求設定。
 *
 * 注意：`temperature` / `topP` 屬取樣超參數，非金融數值。
 */
data class LlmGenerationRequest(
    val systemPrompt: String,
    val userPrompt: String,
    val responseFormat: LlmResponseFormat = LlmResponseFormat.JSON,
    val jsonSchema: String? = null,
    val enableThinking: Boolean = false,
    val temperature: Double = 0.0,
    val topK: Int = 1,
    val topP: Double = 1.0,
    val maxOutputTokens: Int = 512,
)

/**
 * 端側推論單次輸出結果與效能遙測。
 */
data class LlmGenerationResult(
    val text: String,
    val ttftMillis: Long,
    val totalLatencyMillis: Long,
    val estimatedOutputTokens: Int,
    val tokensPerSecond: BigDecimal,
    val activeBackend: String,
)

/**
 * 端側 LLM 共用推論介面（純介面，不依賴 Android 或具體推論 SDK）。
 */
interface OnDeviceLlmEngine {

    val state: StateFlow<LlmEngineState>

    suspend fun load(
        modelPath: String,
        modelName: String,
        backend: LlmBackendPreference = LlmBackendPreference.AUTO_GPU_FALLBACK_CPU,
    ): Result<Unit>

    suspend fun generate(request: LlmGenerationRequest): Result<LlmGenerationResult>

    suspend fun unload()

    fun isLoaded(): Boolean
}
