package tw.com.investlife.ui.input

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tw.com.investlife.R

private const val DOWNLOAD_SILENCE_LIMIT_MILLIS = 60_000L

data class SpeechFailure(val problem: SpeechProblem, val errorCode: Int = 0)

/** 快速記帳與設定頁共用的離線語音功能：檢查狀態、下載語音包與聆聽 */
@Stable
class OnDeviceSpeechState internal constructor(context: Context, private val scope: CoroutineScope) {
    var support by mutableStateOf(OnDeviceSpeechSupport(OnDeviceSpeechAvailability.CHECKING))
        private set
    var download by mutableStateOf<SpeechModelDownload?>(null)
        private set
    var isListening by mutableStateOf(false)
        private set

    /** 按下麥克風後正在重新檢查語音包 */
    var isPreparing by mutableStateOf(false)
        private set
    var failure by mutableStateOf<SpeechFailure?>(null)
        private set

    private val recognizer = OnDeviceRecognizer(context)
    private val session = OnDeviceSpeechSession(
        recognizer = recognizer,
        onListeningChanged = { isListening = it },
        onProblem = { problem, errorCode -> failure = SpeechFailure(problem, errorCode) },
    )
    private var refreshJob: Job? = null
    private var downloadJob: Job? = null

    fun refresh() {
        if (isListening) return
        refreshJob?.cancel()
        refreshJob = scope.launch { support = queryTaiwanMandarinSupport(recognizer) }
    }

    /** 聆聽中則停止；否則確認語音包可用後呼叫 [onReady]，不可用時在 [failure] 說明原因 */
    fun onMicrophoneTap(onReady: () -> Unit) {
        if (isListening) {
            session.stop()
            return
        }
        if (isPreparing) return
        failure = null
        if (support.availability.knownProblem() == null) {
            onReady()
            return
        }
        // 先前檢查時不能用，語音包可能剛下載完
        isPreparing = true
        scope.launch {
            support = queryTaiwanMandarinSupport(recognizer)
            isPreparing = false
            val problem = support.availability.knownProblem()
            if (problem == null) onReady() else failure = SpeechFailure(problem)
        }
    }

    fun startListening(onPartialText: (String) -> Unit, onFinalText: (String) -> Unit) {
        failure = null
        // 實際辨識的結果比先前回報的下載完成更準
        if (download == SpeechModelDownload.Completed) download = null
        session.start(support.languageTags, onPartialText, onFinalText)
    }

    fun onPermissionDenied() {
        failure = SpeechFailure(SpeechProblem.PERMISSION_DENIED)
    }

    fun clearFailure() {
        failure = null
    }

    fun startDownload() {
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            val events = downloadTaiwanMandarin(recognizer, support.languageTags).produceIn(this)
            while (true) {
                val event = withTimeoutOrNull(DOWNLOAD_SILENCE_LIMIT_MILLIS) { events.receiveCatching() }
                if (event == null) {
                    events.cancel()
                    download = downloadResultWithoutEvents()
                    break
                }
                download = event.getOrNull() ?: break
            }
            when (download) {
                SpeechModelDownload.Completed -> refresh()
                // 連線可能已失效，下次重新建立
                SpeechModelDownload.Failed -> if (!isListening) recognizer.release()
                else -> Unit
            }
        }
    }

    /** 手機一直沒有回報進度時，改查詢語音包的狀態 */
    private suspend fun downloadResultWithoutEvents(): SpeechModelDownload {
        support = queryTaiwanMandarinSupport(recognizer)
        return when (support.availability) {
            OnDeviceSpeechAvailability.AVAILABLE -> SpeechModelDownload.Completed
            // 有回應但還沒下載完，可能只是手機不回報進度
            OnDeviceSpeechAvailability.DOWNLOADING,
            OnDeviceSpeechAvailability.LANGUAGE_NOT_INSTALLED,
            -> SpeechModelDownload.Scheduled
            else -> SpeechModelDownload.Failed
        }
    }

    internal fun release() = recognizer.release()
}

/** 每次回到畫面都重新檢查，使用者可能剛從系統設定下載完語音包 */
@Composable
fun rememberOnDeviceSpeechState(): OnDeviceSpeechState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(context, scope) { OnDeviceSpeechState(context, scope) }
    DisposableEffect(state) {
        onDispose { state.release() }
    }
    LifecycleResumeEffect(state) {
        state.refresh()
        onPauseOrDispose { }
    }
    return state
}

/** 下載離線語音的進度說明；還沒按下載時為 null */
@Composable
fun speechDownloadMessage(download: SpeechModelDownload?): String? = when (download) {
    null -> null
    is SpeechModelDownload.InProgress -> download.percent
        ?.let { stringResource(R.string.voice_download_progress_format, it) }
        ?: stringResource(R.string.voice_download_started)
    SpeechModelDownload.Scheduled -> stringResource(R.string.voice_download_scheduled)
    SpeechModelDownload.Completed -> stringResource(R.string.voice_download_completed)
    SpeechModelDownload.Failed -> stringResource(R.string.voice_download_failed)
}
