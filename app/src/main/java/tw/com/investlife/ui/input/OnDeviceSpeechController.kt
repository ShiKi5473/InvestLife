package tw.com.investlife.ui.input

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat

private const val ZH_TW_LOCALE = "zh-TW"

enum class OnDeviceSpeechAvailability {
    CHECKING,
    AVAILABLE,
    LANGUAGE_NOT_INSTALLED,
    UNAVAILABLE,
}

internal fun isZhTwLocaleTag(tag: String): Boolean {
    val normalized = tag.trim().replace('_', '-').lowercase()
    return normalized == "zh-tw" || normalized == "zh-hant-tw"
}

/**
 * 檢查裝置是否支援端側語音辨識且已安裝繁體中文（zh-TW）離線語音包。
 * 絕對不退回雲端語音辨識，以符合離線隱私原則。
 */
fun checkOnDeviceZhTwSupport(
    context: Context,
    onResult: (OnDeviceSpeechAvailability) -> Unit,
) {
    if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
        onResult(OnDeviceSpeechAvailability.UNAVAILABLE)
        return
    }
    val recognizer = runCatching {
        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    }.getOrNull() ?: run {
        onResult(OnDeviceSpeechAvailability.UNAVAILABLE)
        return
    }

    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, ZH_TW_LOCALE)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
    }

    var completed = false
    runCatching {
        recognizer.checkRecognitionSupport(
            intent,
            ContextCompat.getMainExecutor(context),
            object : RecognitionSupportCallback {
                override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                    if (completed) return
                    completed = true
                    val installed = recognitionSupport.installedOnDeviceLanguages.any(::isZhTwLocaleTag)
                    runCatching { recognizer.destroy() }
                    onResult(
                        if (installed) {
                            OnDeviceSpeechAvailability.AVAILABLE
                        } else {
                            OnDeviceSpeechAvailability.LANGUAGE_NOT_INSTALLED
                        },
                    )
                }

                override fun onError(error: Int) {
                    if (completed) return
                    completed = true
                    runCatching { recognizer.destroy() }
                    onResult(OnDeviceSpeechAvailability.UNAVAILABLE)
                }
            },
        )
    }.onFailure {
        if (!completed) {
            completed = true
            runCatching { recognizer.destroy() }
            onResult(OnDeviceSpeechAvailability.UNAVAILABLE)
        }
    }
}

/**
 * 僅使用 [SpeechRecognizer.createOnDeviceSpeechRecognizer] 的端側語音辨識會話控制器。
 */
class OnDeviceSpeechSession(
    private val context: Context,
    private val onPartialText: (String) -> Unit,
    private val onFinalText: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onError: (Int) -> Unit,
) {
    private var recognizer: SpeechRecognizer? = null
    private var isDestroyed = false

    fun startListening() {
        if (isDestroyed) return
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            onListeningChanged(false)
            onError(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        stopAndDestroyInternal()
        val instance = runCatching {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        }.getOrNull() ?: run {
            onListeningChanged(false)
            onError(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        recognizer = instance
        instance.setRecognitionListener(
            object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    onListeningChanged(true)
                }

                override fun onBeginningOfSpeech() = Unit

                override fun onRmsChanged(rmsdB: Float) = Unit

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    onListeningChanged(false)
                }

                override fun onError(error: Int) {
                    onListeningChanged(false)
                    this@OnDeviceSpeechSession.onError(error)
                }

                override fun onResults(results: Bundle?) {
                    onListeningChanged(false)
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (text.isNotEmpty()) {
                        onFinalText(text)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (text.isNotEmpty()) {
                        onPartialText(text)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            },
        )

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, ZH_TW_LOCALE)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching {
            onListeningChanged(true)
            instance.startListening(intent)
        }.onFailure {
            onListeningChanged(false)
            stopAndDestroyInternal()
            onError(SpeechRecognizer.ERROR_CLIENT)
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
}
