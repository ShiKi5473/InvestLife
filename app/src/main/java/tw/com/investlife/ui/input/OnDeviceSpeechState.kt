package tw.com.investlife.ui.input

import android.content.Context
import androidx.compose.runtime.Composable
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
import kotlinx.coroutines.launch
import tw.com.investlife.R

/** 快速記帳與設定頁共用的離線語音狀態與下載進度 */
@Stable
class OnDeviceSpeechState internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    var support by mutableStateOf(OnDeviceSpeechSupport(OnDeviceSpeechAvailability.CHECKING))
        private set
    var download by mutableStateOf<SpeechModelDownload?>(null)
        private set
    private var refreshJob: Job? = null
    private var downloadJob: Job? = null

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch { support = queryTaiwanMandarinSupport(context) }
    }

    fun startDownload() {
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            downloadTaiwanMandarin(context, support.languageTags.first()).collect { event ->
                download = event
                if (event == SpeechModelDownload.Completed) refresh()
            }
        }
    }
}

/** 每次回到畫面都重新檢查，使用者可能剛從系統設定下載完語音包 */
@Composable
fun rememberOnDeviceSpeechState(): OnDeviceSpeechState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(context, scope) { OnDeviceSpeechState(context, scope) }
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
