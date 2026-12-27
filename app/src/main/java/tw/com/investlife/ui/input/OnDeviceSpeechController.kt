package tw.com.investlife.ui.input

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

private const val SUPPORT_CHECK_TIMEOUT_MILLIS = 5_000L

/** 台灣中文的語言代碼；Google 的離線語音用 cmn-Hant-TW，其他廠商多半用 zh-TW */
private val TAIWAN_MANDARIN_TAGS = listOf("zh-TW", "cmn-Hant-TW")

enum class OnDeviceSpeechAvailability {
    CHECKING,
    AVAILABLE,
    LANGUAGE_NOT_INSTALLED,
    DOWNLOADING,

    /** 手機沒有回報台灣中文的狀態，要實際試用才知道 */
    UNKNOWN,
    UNAVAILABLE,
}

/**
 * @property languageTags 開始辨識時依序嘗試的語言代碼，手機回報的代碼排在最前面
 * @property installedLanguages 手機回報已下載的離線語音，供設定頁顯示
 */
data class OnDeviceSpeechSupport(
    val availability: OnDeviceSpeechAvailability,
    val languageTags: List<String> = TAIWAN_MANDARIN_TAGS,
    val installedLanguages: List<String> = emptyList(),
)

/** 是否為台灣中文；粵語（yue、zh-HK）與簡體不算 */
internal fun isTaiwanMandarinTag(tag: String): Boolean {
    val locale = Locale.forLanguageTag(tag.trim().replace('_', '-'))
    return locale.language in setOf("zh", "cmn") &&
        locale.country == "TW" &&
        locale.script in setOf("", "Hant")
}

/** 由手機回報的語言清單判斷台灣中文離線語音的狀態 */
internal fun resolveTaiwanMandarinSupport(
    installed: List<String>,
    pending: List<String>,
    supported: List<String>,
): OnDeviceSpeechSupport {
    fun support(availability: OnDeviceSpeechAvailability, reportedTag: String? = null) = OnDeviceSpeechSupport(
        availability = availability,
        languageTags = (listOfNotNull(reportedTag) + TAIWAN_MANDARIN_TAGS).distinctBy { it.lowercase(Locale.ROOT) },
        installedLanguages = installed,
    )
    installed.firstOrNull(::isTaiwanMandarinTag)
        ?.let { return support(OnDeviceSpeechAvailability.AVAILABLE, it) }
    pending.firstOrNull(::isTaiwanMandarinTag)
        ?.let { return support(OnDeviceSpeechAvailability.DOWNLOADING, it) }
    supported.firstOrNull(::isTaiwanMandarinTag)
        ?.let { return support(OnDeviceSpeechAvailability.LANGUAGE_NOT_INSTALLED, it) }
    return support(OnDeviceSpeechAvailability.UNKNOWN)
}

enum class SpeechProblem {
    NO_SPEECH,
    LANGUAGE_MISSING,
    PERMISSION_DENIED,
    BUSY,
    NO_RECOGNIZER,
    OTHER,
}

internal fun speechProblemOf(errorCode: Int): SpeechProblem = when (errorCode) {
    SpeechRecognizer.ERROR_NO_MATCH,
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
    -> SpeechProblem.NO_SPEECH

    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
    -> SpeechProblem.LANGUAGE_MISSING

    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechProblem.PERMISSION_DENIED

    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
    SpeechRecognizer.ERROR_TOO_MANY_REQUESTS,
    -> SpeechProblem.BUSY

    else -> SpeechProblem.OTHER
}

/** 只建立裝置端辨識器，絕不退回雲端語音辨識 */
private fun createRecognizerOrNull(context: Context): SpeechRecognizer? = runCatching {
    if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    } else {
        null
    }
}.getOrNull()

private fun recognizeIntent(languageTag: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
}

/** 查詢手機是否已下載台灣中文的離線語音；手機沒有回應時回傳 [OnDeviceSpeechAvailability.UNKNOWN] */
suspend fun queryTaiwanMandarinSupport(context: Context): OnDeviceSpeechSupport =
    withContext(Dispatchers.Main.immediate) {
        val unknown = OnDeviceSpeechSupport(OnDeviceSpeechAvailability.UNKNOWN)
        val recognizer = createRecognizerOrNull(context)
            ?: return@withContext OnDeviceSpeechSupport(OnDeviceSpeechAvailability.UNAVAILABLE)
        try {
            withTimeoutOrNull(SUPPORT_CHECK_TIMEOUT_MILLIS) {
                suspendCancellableCoroutine { continuation ->
                    recognizer.checkRecognitionSupport(
                        recognizeIntent(TAIWAN_MANDARIN_TAGS.first()),
                        ContextCompat.getMainExecutor(context),
                        object : RecognitionSupportCallback {
                            override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                                if (!continuation.isActive) return
                                continuation.resume(
                                    resolveTaiwanMandarinSupport(
                                        installed = recognitionSupport.installedOnDeviceLanguages,
                                        pending = recognitionSupport.pendingOnDeviceLanguages,
                                        supported = recognitionSupport.supportedOnDeviceLanguages,
                                    ),
                                )
                            }

                            override fun onError(error: Int) {
                                if (continuation.isActive) continuation.resume(unknown)
                            }
                        },
                    )
                }
            } ?: unknown
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            unknown
        } finally {
            runCatching { recognizer.destroy() }
        }
    }

sealed interface SpeechModelDownload {
    data class InProgress(val percent: Int?) : SpeechModelDownload

    /** 已交給系統下載，App 不會收到完成通知 */
    data object Scheduled : SpeechModelDownload
    data object Completed : SpeechModelDownload
    data object Failed : SpeechModelDownload
}

/** 請系統下載台灣中文的離線語音 */
fun downloadTaiwanMandarin(context: Context, languageTag: String): Flow<SpeechModelDownload> = callbackFlow {
    val recognizer = createRecognizerOrNull(context)
    if (recognizer == null) {
        trySend(SpeechModelDownload.Failed)
        close()
        return@callbackFlow
    }
    val intent = recognizeIntent(languageTag)

    fun finish(result: SpeechModelDownload) {
        trySend(result)
        close()
    }
    trySend(SpeechModelDownload.InProgress(percent = null))
    runCatching {
        recognizer.triggerModelDownload(
            intent,
            ContextCompat.getMainExecutor(context),
            object : ModelDownloadListener {
                override fun onProgress(completedPercent: Int) {
                    trySend(SpeechModelDownload.InProgress(completedPercent.coerceIn(0, 100)))
                }

                override fun onSuccess() = finish(SpeechModelDownload.Completed)

                override fun onScheduled() = finish(SpeechModelDownload.Scheduled)

                override fun onError(error: Int) {
                    if (error != SpeechRecognizer.ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS) {
                        finish(SpeechModelDownload.Failed)
                        return
                    }
                    // 不支援回報進度的手機，改用不回報進度的方式下載
                    val requested = runCatching { recognizer.triggerModelDownload(intent) }.isSuccess
                    finish(if (requested) SpeechModelDownload.Scheduled else SpeechModelDownload.Failed)
                }
            },
        )
    }.onFailure { finish(SpeechModelDownload.Failed) }
    awaitClose { runCatching { recognizer.destroy() } }
}.flowOn(Dispatchers.Main.immediate)

/**
 * 僅使用 [SpeechRecognizer.createOnDeviceSpeechRecognizer] 的端側語音辨識會話控制器。
 */
class OnDeviceSpeechSession(
    private val context: Context,
    private val onPartialText: (String) -> Unit,
    private val onFinalText: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onProblem: (SpeechProblem, errorCode: Int) -> Unit,
) {
    private var recognizer: SpeechRecognizer? = null
    private var isDestroyed = false

    /** 依序嘗試 [languageTags]，手機不認得第一個代碼時改用下一個 */
    fun startListening(languageTags: List<String>) {
        if (isDestroyed) return
        stopAndDestroyInternal()
        val instance = createRecognizerOrNull(context)
        if (instance == null) {
            onListeningChanged(false)
            onProblem(SpeechProblem.NO_RECOGNIZER, SpeechRecognizer.ERROR_CLIENT)
            return
        }
        recognizer = instance
        instance.setRecognitionListener(Listener(instance, remainingTags = languageTags.drop(1)))
        val intent = recognizeIntent(languageTags.first()).apply {
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching {
            onListeningChanged(true)
            instance.startListening(intent)
        }.onFailure {
            onListeningChanged(false)
            stopAndDestroyInternal()
            onProblem(SpeechProblem.OTHER, SpeechRecognizer.ERROR_CLIENT)
        }
    }

    fun stopListening() {
        runCatching { recognizer?.stopListening() }
        onListeningChanged(false)
    }

    fun destroy() {
        isDestroyed = true
        stopAndDestroyInternal()
    }

    private fun stopAndDestroyInternal() {
        recognizer?.let { rec ->
            runCatching { rec.cancel() }
            runCatching { rec.destroy() }
        }
        recognizer = null
    }

    private inner class Listener(
        private val owner: SpeechRecognizer,
        private val remainingTags: List<String>,
    ) : RecognitionListener {
        /** 換語言代碼重試後，忽略前一個辨識器晚到的回報 */
        private val isCurrent: Boolean get() = !isDestroyed && recognizer === owner

        override fun onReadyForSpeech(params: Bundle?) {
            if (isCurrent) onListeningChanged(true)
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            if (isCurrent) onListeningChanged(false)
        }

        override fun onError(error: Int) {
            if (!isCurrent) return
            val problem = speechProblemOf(error)
            if (problem == SpeechProblem.LANGUAGE_MISSING && remainingTags.isNotEmpty()) {
                startListening(remainingTags)
                return
            }
            onListeningChanged(false)
            onProblem(problem, error)
        }

        override fun onResults(results: Bundle?) {
            if (!isCurrent) return
            onListeningChanged(false)
            val text = results.firstText()
            if (text.isNotEmpty()) {
                onFinalText(text)
            } else {
                onProblem(SpeechProblem.NO_SPEECH, SpeechRecognizer.ERROR_NO_MATCH)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults.firstText()
            if (isCurrent && text.isNotEmpty()) onPartialText(text)
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        private fun Bundle?.firstText(): String = this
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
    }
}
