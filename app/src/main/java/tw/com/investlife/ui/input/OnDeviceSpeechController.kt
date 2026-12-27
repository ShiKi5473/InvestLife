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
import java.util.concurrent.Executor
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

/** 已知按下麥克風也不能用的原因；狀態不明時回傳 null，讓使用者實際試用 */
internal fun OnDeviceSpeechAvailability.knownProblem(): SpeechProblem? = when (this) {
    OnDeviceSpeechAvailability.LANGUAGE_NOT_INSTALLED -> SpeechProblem.LANGUAGE_MISSING
    OnDeviceSpeechAvailability.DOWNLOADING -> SpeechProblem.LANGUAGE_DOWNLOADING
    OnDeviceSpeechAvailability.UNAVAILABLE -> SpeechProblem.NO_RECOGNIZER
    OnDeviceSpeechAvailability.CHECKING,
    OnDeviceSpeechAvailability.AVAILABLE,
    OnDeviceSpeechAvailability.UNKNOWN,
    -> null
}

enum class SpeechProblem {
    NO_SPEECH,
    LANGUAGE_MISSING,
    LANGUAGE_DOWNLOADING,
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

private fun recognizeIntent(languageTag: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
}

/**
 * 一個畫面共用的裝置端辨識器，絕不退回雲端語音辨識。
 *
 * 檢查、下載與聆聽都要用同一個：Android 16 的 [SpeechRecognizer.destroy] 會延後執行，
 * 銷毀後馬上建立新的，系統會把新的連線一起中斷（錯誤 11）。
 */
internal class OnDeviceRecognizer(private val context: Context) {
    private var instance: SpeechRecognizer? = null

    /** 目前的聆聽；沒有在聆聽時，連線錯誤交給 [onIdleError] */
    var session: RecognitionListener? = null
    var onIdleError: (() -> Unit)? = null

    val mainExecutor: Executor get() = ContextCompat.getMainExecutor(context)

    fun getOrCreate(): SpeechRecognizer? = instance ?: runCatching {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return null
        // 連線失敗時系統不會套用之後才更換的監聽器，因此只設定一次，再轉交給目前的聆聽
        SpeechRecognizer.createOnDeviceSpeechRecognizer(context).also { it.setRecognitionListener(Dispatcher()) }
    }.getOrNull().also { instance = it }

    fun release() {
        session = null
        instance?.let { recognizer -> runCatching { recognizer.destroy() } }
        instance = null
    }

    private inner class Dispatcher : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            session?.onReadyForSpeech(params)
        }

        override fun onBeginningOfSpeech() {
            session?.onBeginningOfSpeech()
        }

        override fun onEndOfSpeech() {
            session?.onEndOfSpeech()
        }

        override fun onError(error: Int) {
            session?.onError(error) ?: onIdleError?.invoke()
        }

        override fun onResults(results: Bundle?) {
            session?.onResults(results)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            session?.onPartialResults(partialResults)
        }

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}

/** 查詢手機是否已下載台灣中文的離線語音；手機沒有回應時回傳 [OnDeviceSpeechAvailability.UNKNOWN] */
internal suspend fun queryTaiwanMandarinSupport(recognizer: OnDeviceRecognizer): OnDeviceSpeechSupport =
    withContext(Dispatchers.Main.immediate) {
        val unknown = OnDeviceSpeechSupport(OnDeviceSpeechAvailability.UNKNOWN)
        val instance = recognizer.getOrCreate()
            ?: return@withContext OnDeviceSpeechSupport(OnDeviceSpeechAvailability.UNAVAILABLE)
        try {
            withTimeoutOrNull(SUPPORT_CHECK_TIMEOUT_MILLIS) {
                suspendCancellableCoroutine { continuation ->
                    instance.checkRecognitionSupport(
                        recognizeIntent(TAIWAN_MANDARIN_TAGS.first()),
                        recognizer.mainExecutor,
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
        }
    }

sealed interface SpeechModelDownload {
    data class InProgress(val percent: Int?) : SpeechModelDownload

    /** 已交給系統下載，App 不會收到完成通知 */
    data object Scheduled : SpeechModelDownload
    data object Completed : SpeechModelDownload
    data object Failed : SpeechModelDownload
}

/** 請系統下載台灣中文的離線語音；手機不認得第一個語言代碼時改用下一個 */
internal fun downloadTaiwanMandarin(
    recognizer: OnDeviceRecognizer,
    languageTags: List<String>,
): Flow<SpeechModelDownload> = callbackFlow {
    fun finish(result: SpeechModelDownload) {
        trySend(result)
        close()
    }

    fun request(tags: List<String>) {
        val instance = recognizer.getOrCreate() ?: return finish(SpeechModelDownload.Failed)
        val intent = recognizeIntent(tags.first())
        val listener = object : ModelDownloadListener {
            override fun onProgress(completedPercent: Int) {
                trySend(SpeechModelDownload.InProgress(completedPercent.coerceIn(0, 100)))
            }

            override fun onSuccess() = finish(SpeechModelDownload.Completed)

            override fun onScheduled() = finish(SpeechModelDownload.Scheduled)

            override fun onError(error: Int) {
                when {
                    // 不支援回報進度的手機，改用不回報進度的方式下載
                    error == SpeechRecognizer.ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS -> {
                        val requested = runCatching { instance.triggerModelDownload(intent) }.isSuccess
                        finish(if (requested) SpeechModelDownload.Scheduled else SpeechModelDownload.Failed)
                    }
                    speechProblemOf(error) == SpeechProblem.LANGUAGE_MISSING && tags.size > 1 -> request(tags.drop(1))
                    else -> finish(SpeechModelDownload.Failed)
                }
            }
        }
        runCatching { instance.triggerModelDownload(intent, recognizer.mainExecutor, listener) }
            .onFailure { finish(SpeechModelDownload.Failed) }
    }

    trySend(SpeechModelDownload.InProgress(percent = null))
    // 連不上語音服務時，系統只會通知辨識監聽器，不會通知下載監聽器
    recognizer.onIdleError = { finish(SpeechModelDownload.Failed) }
    request(languageTags)
    awaitClose { recognizer.onIdleError = null }
}.flowOn(Dispatchers.Main.immediate)

/** 使用共用的 [OnDeviceRecognizer] 聆聽，一次只有一個進行中 */
internal class OnDeviceSpeechSession(
    private val recognizer: OnDeviceRecognizer,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onProblem: (SpeechProblem, errorCode: Int) -> Unit,
) {
    private var stopRequested = false

    /** 依序嘗試 [languageTags]，手機不認得第一個代碼時改用下一個 */
    fun start(languageTags: List<String>, onPartialText: (String) -> Unit, onFinalText: (String) -> Unit) {
        val instance = recognizer.getOrCreate()
        if (instance == null) {
            fail(SpeechProblem.NO_RECOGNIZER, SpeechRecognizer.ERROR_CLIENT)
            return
        }
        val replacesUnfinished = recognizer.session != null
        stopRequested = false
        recognizer.session = Listener(languageTags.drop(1), replacesUnfinished, onPartialText, onFinalText)
        val intent = recognizeIntent(languageTags.first()).apply {
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching {
            onListeningChanged(true)
            if (replacesUnfinished) instance.cancel()
            instance.startListening(intent)
        }.onFailure { fail(SpeechProblem.OTHER, SpeechRecognizer.ERROR_CLIENT) }
    }

    fun stop() {
        stopRequested = true
        runCatching { recognizer.getOrCreate()?.stopListening() }
        onListeningChanged(false)
    }

    private fun fail(problem: SpeechProblem, errorCode: Int) {
        recognizer.session = null
        // 可能是連線已失效，下次重新建立
        if (problem == SpeechProblem.OTHER || problem == SpeechProblem.BUSY) recognizer.release()
        onListeningChanged(false)
        onProblem(problem, errorCode)
    }

    /** @property ignoreUntilReady 前一次聆聽還沒結束就重新開始，準備好之前收到的結果屬於前一次 */
    private inner class Listener(
        private val remainingTags: List<String>,
        private var ignoreUntilReady: Boolean,
        private val onPartialText: (String) -> Unit,
        private val onFinalText: (String) -> Unit,
    ) : RecognitionListener {

        override fun onReadyForSpeech(params: Bundle?) {
            ignoreUntilReady = false
            if (!stopRequested) onListeningChanged(true)
        }

        override fun onEndOfSpeech() {
            if (!ignoreUntilReady) onListeningChanged(false)
        }

        override fun onError(error: Int) {
            val problem = speechProblemOf(error)
            when {
                ignoreUntilReady && problem == SpeechProblem.NO_SPEECH -> Unit
                problem == SpeechProblem.LANGUAGE_MISSING && remainingTags.isNotEmpty() -> {
                    recognizer.session = null
                    // 還有其他代碼可試，已經按停止時不必當成錯誤
                    if (!stopRequested) start(remainingTags, onPartialText, onFinalText)
                }
                else -> fail(problem, error)
            }
        }

        override fun onResults(results: Bundle?) {
            if (ignoreUntilReady) return
            val text = results.firstText()
            if (text.isEmpty()) {
                fail(SpeechProblem.NO_SPEECH, SpeechRecognizer.ERROR_NO_MATCH)
                return
            }
            recognizer.session = null
            onListeningChanged(false)
            onFinalText(text)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults.firstText()
            if (!ignoreUntilReady && text.isNotEmpty()) onPartialText(text)
        }

        /** 有些語音服務不會通知已準備好 */
        override fun onBeginningOfSpeech() {
            ignoreUntilReady = false
        }

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        private fun Bundle?.firstText(): String = this
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
    }
}
