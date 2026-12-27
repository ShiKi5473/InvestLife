package tw.com.investlife

import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionSupport
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSpeechRecognizer
import tw.com.investlife.ui.input.OnDeviceSpeechAvailability
import tw.com.investlife.ui.input.OnDeviceSpeechState
import tw.com.investlife.ui.input.SpeechFailure
import tw.com.investlife.ui.input.SpeechModelDownload
import tw.com.investlife.ui.input.SpeechProblem
import java.time.Duration

@RunWith(AndroidJUnit4::class)
class OnDeviceSpeechStateTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var state: OnDeviceSpeechState
    private val heard = mutableListOf<String>()

    private val recognizer: SpeechRecognizer get() = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
    private val phone: ShadowSpeechRecognizer get() = shadowOf(recognizer)

    @Before
    fun setUp() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        state = OnDeviceSpeechState(ApplicationProvider.getApplicationContext<Context>(), scope)
    }

    @After
    fun tearDown() {
        state.release()
        scope.cancel()
        idle()
    }

    /** 每次都銷毀再重建時，Android 16 會中斷新的連線，變成一次成功、一次失敗 */
    @Test
    fun repeatedTaps_keepUsingTheSameRecognizer() {
        reportSupport { addInstalledOnDeviceLanguage("cmn-Hant-TW") }
        val first = recognizer

        listOf("買台積電", "賣台積電").forEach { text ->
            tapMicrophone()
            assertTrue(state.isListening)
            assertEquals("cmn-Hant-TW", requestedLanguage())
            phone.triggerOnReadyForSpeech(Bundle())
            phone.triggerOnResults(speech(text))
            idle()
            assertFalse(state.isListening)
        }

        assertEquals(listOf("買台積電", "賣台積電"), heard)
        assertSame(first, recognizer)
        assertFalse(phone.isDestroyed)
        assertNull(state.failure)
    }

    @Test
    fun rejectedLanguageTag_triesTheNextOneOnTheSameRecognizer() {
        reportSupport { addSupportedOnDeviceLanguage("en-US") }
        val first = recognizer
        tapMicrophone()
        assertEquals("zh-TW", requestedLanguage())

        fail(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        assertEquals("cmn-Hant-TW", requestedLanguage())
        assertTrue(state.isListening)
        assertSame(first, recognizer)

        fail(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        assertFalse(state.isListening)
        assertEquals(SpeechProblem.LANGUAGE_MISSING, state.failure?.problem)
    }

    @Test
    fun stoppingWhileTheTagIsRejected_doesNotReopenTheMicrophone() {
        reportSupport { addSupportedOnDeviceLanguage("en-US") }
        tapMicrophone()
        tapMicrophone()
        assertFalse(state.isListening)

        fail(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)

        assertFalse(state.isListening)
        assertEquals("zh-TW", requestedLanguage())
        assertNull(state.failure)
    }

    /** 停止後馬上再按一次，前一次晚到的結果不可以算在這一次 */
    @Test
    fun restartingBeforeThePreviousResultArrives_ignoresThatResult() {
        reportSupport { addInstalledOnDeviceLanguage("zh-TW") }
        tapMicrophone()
        phone.triggerOnReadyForSpeech(Bundle())
        tapMicrophone()
        tapMicrophone()

        phone.triggerOnResults(speech("前一次"))
        idle()
        assertTrue(state.isListening)

        phone.triggerOnReadyForSpeech(Bundle())
        phone.triggerOnResults(speech("這一次"))
        idle()
        assertEquals(listOf("這一次"), heard)
    }

    @Test
    fun packStillDownloading_isExplained_andFirstTapAfterwardsStartsListening() {
        reportSupport { addPendingOnDeviceLanguage("cmn-Hant-TW") }
        assertEquals(OnDeviceSpeechAvailability.DOWNLOADING, state.support.availability)

        tapMicrophone()
        assertTrue(state.isPreparing)
        phone.triggerSupportResult(support { addPendingOnDeviceLanguage("cmn-Hant-TW") })
        idle()
        assertEquals(SpeechFailure(SpeechProblem.LANGUAGE_DOWNLOADING), state.failure)
        assertFalse(state.isPreparing)

        tapMicrophone()
        phone.triggerSupportResult(support { addInstalledOnDeviceLanguage("cmn-Hant-TW") })
        idle()
        assertNull(state.failure)
        assertTrue(state.isListening)
    }

    /** 語音服務完全沒有回應時，不可以一直停在下載中 */
    @Test
    fun downloadWithoutAnyResponse_endsAsFailed() {
        reportSupport { addSupportedOnDeviceLanguage("cmn-Hant-TW") }
        state.startDownload()
        idle()
        assertEquals(SpeechModelDownload.InProgress(percent = null), state.download)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(70))

        assertEquals(SpeechModelDownload.Failed, state.download)
    }

    /** 有些手機下載時完全不回報進度，不可以誤報失敗 */
    @Test
    fun downloadWithoutProgressEvents_isNotReportedAsFailedWhenThePhoneStillAnswers() {
        reportSupport { addSupportedOnDeviceLanguage("cmn-Hant-TW") }
        state.startDownload()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61))
        phone.triggerSupportResult(support { addSupportedOnDeviceLanguage("cmn-Hant-TW") })
        idle()

        assertEquals(SpeechModelDownload.Scheduled, state.download)
    }

    private fun tapMicrophone() {
        state.onMicrophoneTap { state.startListening(onPartialText = {}, onFinalText = heard::add) }
        idle()
    }

    private fun fail(errorCode: Int) {
        phone.triggerOnError(errorCode)
        idle()
    }

    private fun reportSupport(languages: RecognitionSupport.Builder.() -> Unit) {
        state.refresh()
        idle()
        phone.triggerSupportResult(support(languages))
        idle()
    }

    private fun support(languages: RecognitionSupport.Builder.() -> Unit): RecognitionSupport =
        RecognitionSupport.Builder().apply(languages).build()

    private fun requestedLanguage(): String? = phone.lastRecognizerIntent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)

    private fun speech(text: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
}
