package tw.com.investlife

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.ui.input.OnDeviceSpeechAvailability
import tw.com.investlife.ui.input.SpeechProblem
import tw.com.investlife.ui.input.isTaiwanMandarinTag
import tw.com.investlife.ui.input.resolveTaiwanMandarinSupport
import tw.com.investlife.ui.input.speechProblemOf

class OnDeviceSpeechSupportTest {

    @Test
    fun taiwanMandarin_isRecognizedInEveryTagStyle() {
        listOf("zh-TW", "zh_TW", "zh-Hant-TW", "cmn-Hant-TW", "cmn-hant-tw", "cmn-TW", " cmn_Hant_TW ")
            .forEach { assertTrue(it, isTaiwanMandarinTag(it)) }
    }

    @Test
    fun otherChineseVariants_areNotTaiwanMandarin() {
        listOf("cmn-Hans-CN", "zh-CN", "zh-HK", "yue-Hant-HK", "zh-Hans-TW", "nan-TW", "en-US", "")
            .forEach { assertFalse(it, isTaiwanMandarinTag(it)) }
    }

    /** Google 的離線語音回報 cmn-Hant-TW，以前會被當成沒下載而隱藏麥克風 */
    @Test
    fun installedGooglePack_isAvailableAndItsTagIsTriedFirst() {
        val support = resolveTaiwanMandarinSupport(
            installed = listOf("en-US", "cmn-Hant-TW"),
            pending = emptyList(),
            supported = listOf("cmn-Hans-CN", "ja-JP"),
        )

        assertEquals(OnDeviceSpeechAvailability.AVAILABLE, support.availability)
        assertEquals(listOf("cmn-Hant-TW", "zh-TW"), support.languageTags)
        assertEquals(listOf("en-US", "cmn-Hant-TW"), support.installedLanguages)
    }

    @Test
    fun packNotDownloadedYet_isDistinguishedFromDownloading() {
        val notInstalled = resolveTaiwanMandarinSupport(listOf("en-US"), emptyList(), listOf("cmn-Hant-TW"))
        val downloading = resolveTaiwanMandarinSupport(listOf("en-US"), listOf("zh-TW"), listOf("zh-TW"))

        assertEquals(OnDeviceSpeechAvailability.LANGUAGE_NOT_INSTALLED, notInstalled.availability)
        assertEquals("cmn-Hant-TW", notInstalled.languageTags.first())
        assertEquals(OnDeviceSpeechAvailability.DOWNLOADING, downloading.availability)
        assertEquals(listOf("zh-TW", "cmn-Hant-TW"), downloading.languageTags)
    }

    /** 清單裡沒有台灣中文時不下定論，仍可試用麥克風 */
    @Test
    fun unlistedLanguage_staysUnknownSoTheMicrophoneCanBeTried() {
        val support = resolveTaiwanMandarinSupport(listOf("en-US"), emptyList(), listOf("cmn-Hans-CN"))

        assertEquals(OnDeviceSpeechAvailability.UNKNOWN, support.availability)
        assertEquals(listOf("zh-TW", "cmn-Hant-TW"), support.languageTags)
    }

    @Test
    fun errorCodes_mapToProblemsTheUserCanActOn() {
        assertEquals(SpeechProblem.NO_SPEECH, speechProblemOf(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(SpeechProblem.NO_SPEECH, speechProblemOf(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertEquals(SpeechProblem.LANGUAGE_MISSING, speechProblemOf(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE))
        assertEquals(SpeechProblem.LANGUAGE_MISSING, speechProblemOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED))
        assertEquals(SpeechProblem.PERMISSION_DENIED, speechProblemOf(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertEquals(SpeechProblem.BUSY, speechProblemOf(SpeechRecognizer.ERROR_RECOGNIZER_BUSY))
        assertEquals(SpeechProblem.OTHER, speechProblemOf(SpeechRecognizer.ERROR_AUDIO))
    }
}
