package tw.com.investlife.data.ai

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tw.com.investlife.domain.ai.LlmBackendPreference
import tw.com.investlife.domain.ai.LlmEngineState
import tw.com.investlife.domain.ai.LlmGenerationRequest
import tw.com.investlife.domain.ai.LlmGenerationResult
import tw.com.investlife.domain.ai.LlmResponseFormat
import tw.com.investlife.domain.ai.OnDeviceLlmEngine
import tw.com.investlife.util.runSuspendCatching
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 基於 Google LiteRT-LM (`litertlm-android:0.19.1`) 的完全離線端側 LLM 推論引擎實作。
 *
 * - 不在建構子載入權重，須顯式呼叫 [load]。
 * - 所有載入、推論與釋放操作皆透過 [mutex] 序列執行，確保執行緒與 JNI 生命週期安全。
 * - 背景 Worker 禁止注入或呼叫本引擎。
 */
@Singleton
class LiteRtLmEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : OnDeviceLlmEngine {

    private val mutex = Mutex()

    private val _state = MutableStateFlow<LlmEngineState>(LlmEngineState.Unloaded)
    override val state: StateFlow<LlmEngineState> = _state.asStateFlow()

    private data class PrefaceCacheKey(
        val systemPrompt: String,
        val enableThinking: Boolean,
        val useConstrainedJson: Boolean,
        val topK: Int,
        val topP: Double,
        val temperature: Double,
        val maxOutputTokens: Int,
    )

    private var activeEngine: Engine? = null
    private var activeModelName: String? = null
    private var activeModelPath: String? = null
    private var activeBackendName: String = ""
    private var cachedPrefaceKey: PrefaceCacheKey? = null
    private var cachedTemplateConversation: Conversation? = null

    override fun isLoaded(): Boolean = activeEngine != null

    override suspend fun load(
        modelPath: String,
        modelName: String,
        backend: LlmBackendPreference,
    ): Result<Unit> = mutex.withLock {
        runSuspendCatching {
            val modelFile = File(modelPath)
            require(modelFile.exists() && modelFile.isFile && modelFile.length() > 0L) {
                "模型檔案不存在或為空：$modelPath"
            }

            closeEngineLocked()
            _state.value = LlmEngineState.Loading(modelName)

            val cacheDir = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }.absolutePath

            val (initializedEngine, resolvedBackend) = withContext(Dispatchers.IO) {
                Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
                initializeWithBackendPreference(
                    modelPath = modelFile.absolutePath,
                    cacheDir = cacheDir,
                    preference = backend,
                )
            }

            activeEngine = initializedEngine
            activeModelName = modelName
            activeModelPath = modelFile.absolutePath
            activeBackendName = resolvedBackend
            _state.value = LlmEngineState.Ready(
                modelName = modelName,
                modelPath = modelFile.absolutePath,
                activeBackend = resolvedBackend,
            )
        }.onFailure { err ->
            closeEngineLocked()
            _state.value = LlmEngineState.Error(
                message = err.message ?: "模型載入失敗",
                modelName = modelName,
            )
        }
    }

    @OptIn(ExperimentalApi::class)
    override suspend fun generate(request: LlmGenerationRequest): Result<LlmGenerationResult> = mutex.withLock {
        val engine = activeEngine
            ?: return Result.failure(IllegalStateException("尚未載入端側模型"))
        val modelName = activeModelName ?: "unknown"
        val modelPath = activeModelPath ?: ""
        val backendName = activeBackendName

        _state.value = LlmEngineState.Running(
            modelName = modelName,
            activeBackend = backendName,
        )

        return try {
            runSuspendCatching {
                withContext(Dispatchers.IO) {
                    val useConstrainedJson = request.responseFormat == LlmResponseFormat.JSON &&
                        !request.jsonSchema.isNullOrBlank()
                    if (useConstrainedJson) {
                        val constrainedAttempt = runCatching {
                            runSingleConversation(
                                engine = engine,
                                backendName = backendName,
                                request = request,
                                useConstrainedJson = true,
                            )
                        }
                        val constrainedResult = constrainedAttempt.getOrNull()
                        if (constrainedResult != null && constrainedResult.text.isNotBlank()) {
                            return@withContext constrainedResult
                        }
                    }
                    runSingleConversation(
                        engine = engine,
                        backendName = backendName,
                        request = request,
                        useConstrainedJson = false,
                    )
                }
            }
        } finally {
            if (activeEngine != null) {
                _state.value = LlmEngineState.Ready(
                    modelName = modelName,
                    modelPath = modelPath,
                    activeBackend = backendName,
                )
            }
        }
    }

    @OptIn(ExperimentalApi::class)
    private suspend fun runSingleConversation(
        engine: Engine,
        backendName: String,
        request: LlmGenerationRequest,
        useConstrainedJson: Boolean,
    ): LlmGenerationResult {
        val topK = request.topK.coerceAtLeast(1)
        val topP = request.topP.coerceIn(0.0, 1.0)
        val temperature = request.temperature.coerceAtLeast(0.0)
        val maxTokens = request.maxOutputTokens.coerceAtLeast(16)

        val thinkingConfig = ThinkingConfig(
            enableThinking = request.enableThinking,
            thinkingTokenBudget = if (request.enableThinking) -1 else 0,
        )
        val extraContext = mapOf("enable_thinking" to request.enableThinking)
        val baseConfig = ConversationConfig(
            systemInstruction = Contents.of(request.systemPrompt),
            samplerConfig = SamplerConfig(
                topK = topK,
                topP = topP,
                temperature = temperature,
            ),
            extraContext = extraContext,
            maxOutputToken = maxTokens,
            thinkingConfig = thinkingConfig,
            enableResponseFormat = useConstrainedJson,
            prefillPrefaceOnInit = true,
        )
        val responseFormat = if (useConstrainedJson) {
            ResponseFormat.json(request.jsonSchema!!)
        } else {
            null
        }

        val cacheKey = PrefaceCacheKey(
            systemPrompt = request.systemPrompt,
            enableThinking = request.enableThinking,
            useConstrainedJson = useConstrainedJson,
            topK = topK,
            topP = topP,
            temperature = temperature,
            maxOutputTokens = maxTokens,
        )
        val conversation = acquireConversationWithPrefaceCache(
            engine = engine,
            cacheKey = cacheKey,
            prefillConfig = baseConfig,
        )

        val startNano = System.nanoTime()
        var firstTokenNano: Long? = null
        var streamedPieceCount = 0
        val outputBuilder = StringBuilder()
        var nativeTtftSec: Double? = null
        var nativeDecodeTokens = 0
        var nativeDecodeTps = 0.0

        conversation.use { conv ->
            conv.sendMessageAsync(
                Message.user(request.userPrompt),
                extraContext = extraContext,
                thinkingConfig = thinkingConfig,
                responseFormat = responseFormat,
            ).collect { message ->
                val chunkText = extractText(message)
                if (chunkText.isNotEmpty()) {
                    if (firstTokenNano == null) {
                        firstTokenNano = System.nanoTime()
                    }
                    streamedPieceCount++
                    outputBuilder.append(chunkText)
                }
            }

            runCatching { conv.getBenchmarkInfo() }.getOrNull()?.let { info ->
                if (info.timeToFirstTokenInSecond > 0.0) {
                    nativeTtftSec = info.timeToFirstTokenInSecond
                }
                if (info.lastDecodeTokenCount > 0) {
                    nativeDecodeTokens = info.lastDecodeTokenCount
                }
                if (info.lastDecodeTokensPerSecond > 0.0) {
                    nativeDecodeTps = info.lastDecodeTokensPerSecond
                }
            }
        }

        val endNano = System.nanoTime()
        val totalLatencyMillis = ((endNano - startNano) / NANOS_PER_MILLI).coerceAtLeast(1L)
        val measuredTtftMillis = firstTokenNano?.let { ((it - startNano) / NANOS_PER_MILLI).coerceAtLeast(1L) }
            ?: totalLatencyMillis
        val ttftMillis = nativeTtftSec?.let {
            BigDecimal.valueOf(it).multiply(MILLIS_PER_SECOND).setScale(0, RoundingMode.HALF_UP).toLong()
        } ?: measuredTtftMillis

        val finalText = outputBuilder.toString().trim()
        val estimatedTokens = if (nativeDecodeTokens > 0) {
            nativeDecodeTokens
        } else {
            streamedPieceCount.coerceAtLeast(estimateTokenCount(finalText))
        }

        val tps = if (nativeDecodeTps > 0.0) {
            BigDecimal.valueOf(nativeDecodeTps).setScale(2, RoundingMode.HALF_UP)
        } else {
            val decodeMillis = (totalLatencyMillis - ttftMillis).coerceAtLeast(1L)
            BigDecimal(estimatedTokens)
                .multiply(MILLIS_PER_SECOND)
                .divide(BigDecimal(decodeMillis), 2, RoundingMode.HALF_UP)
        }

        return LlmGenerationResult(
            text = finalText,
            ttftMillis = ttftMillis,
            totalLatencyMillis = totalLatencyMillis,
            estimatedOutputTokens = estimatedTokens,
            tokensPerSecond = tps,
            activeBackend = backendName,
        )
    }

    override suspend fun unload() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                closeEngineLocked()
            }
            _state.value = LlmEngineState.Unloaded
        }
    }

    private fun initializeWithBackendPreference(
        modelPath: String,
        cacheDir: String,
        preference: LlmBackendPreference,
    ): Pair<Engine, String> {
        return when (preference) {
            LlmBackendPreference.CPU_ONLY -> {
                val engine = createAndInitEngine(modelPath, Backend.CPU(), cacheDir)
                engine to BACKEND_CPU
            }

            LlmBackendPreference.GPU_ONLY -> {
                val engine = createAndInitEngine(modelPath, Backend.GPU(), cacheDir)
                engine to BACKEND_GPU
            }

            LlmBackendPreference.AUTO_GPU_FALLBACK_CPU -> {
                val gpuAttempt = runCatching {
                    createAndInitEngine(modelPath, Backend.GPU(), cacheDir)
                }
                if (gpuAttempt.isSuccess) {
                    gpuAttempt.getOrThrow() to BACKEND_GPU
                } else {
                    val engine = createAndInitEngine(modelPath, Backend.CPU(), cacheDir)
                    engine to BACKEND_CPU
                }
            }
        }
    }

    private fun createAndInitEngine(
        modelPath: String,
        backend: Backend,
        cacheDir: String,
    ): Engine {
        val config = EngineConfig(
            modelPath = modelPath,
            backend = backend,
            cacheDir = cacheDir,
        )
        val engine = Engine(config)
        try {
            engine.initialize()
            return engine
        } catch (t: Throwable) {
            runCatching { engine.close() }
            throw t
        }
    }

    private fun acquireConversationWithPrefaceCache(
        engine: Engine,
        cacheKey: PrefaceCacheKey,
        prefillConfig: ConversationConfig,
    ): Conversation {
        val cloned = runCatching {
            val existing = cachedTemplateConversation
            val template = if (existing != null && cachedPrefaceKey == cacheKey && existing.isAlive) {
                existing
            } else {
                clearPrefaceCacheLocked()
                val created = engine.createConversation(prefillConfig)
                cachedTemplateConversation = created
                cachedPrefaceKey = cacheKey
                created
            }
            template.clone()
        }.getOrNull()
        if (cloned != null) return cloned

        clearPrefaceCacheLocked()
        return engine.createConversation(prefillConfig.copy(prefillPrefaceOnInit = false))
    }

    private fun clearPrefaceCacheLocked() {
        val template = cachedTemplateConversation
        cachedTemplateConversation = null
        cachedPrefaceKey = null
        if (template != null) {
            runCatching { template.close() }
        }
    }

    private fun closeEngineLocked() {
        clearPrefaceCacheLocked()
        val engine = activeEngine
        activeEngine = null
        activeModelName = null
        activeModelPath = null
        activeBackendName = ""
        if (engine != null) {
            runCatching { engine.close() }
        }
    }

    private fun extractText(message: Message): String {
        val textParts = message.contents.contents
            .filterIsInstance<Content.Text>()
            .joinToString(separator = "") { it.text }
        return if (textParts.isNotEmpty()) textParts else message.toString()
    }

    private fun estimateTokenCount(text: String): Int {
        if (text.isEmpty()) return 0
        return ((text.length + 1) / 2).coerceAtLeast(1)
    }

    companion object {
        private const val CACHE_DIR_NAME = "litertlm_cache"
        private const val BACKEND_GPU = "GPU"
        private const val BACKEND_CPU = "CPU"
        private const val NANOS_PER_MILLI = 1_000_000L
        private val MILLIS_PER_SECOND = BigDecimal(1000)
    }
}
