package tw.com.investlife

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tw.com.investlife.data.update.AppUpdateManager
import tw.com.investlife.data.update.GitHubReleaseService
import tw.com.investlife.domain.update.AppUpdateFailure
import tw.com.investlife.domain.update.AppUpdateState
import tw.com.investlife.domain.update.AppVersion
import java.io.File
import java.security.MessageDigest

/** App 內檢查更新、下載與驗證 */
class AppUpdateTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val prefs = FakeUserPreferencesRepository()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val apkBytes = ByteArray(200_000) { (it % 251).toByte() }
    private val updatesDir by lazy { File(temporaryFolder.root, "updates") }

    private var releaseJson = releaseJson("v1.2.0")
    private var apkStatus = HttpStatusCode.OK
    private var apkGate: CompletableDeferred<Unit>? = null
    private var checkCount = 0
    private var downloadCount = 0

    @After
    fun tearDown() = scope.cancel()

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun releaseJson(
        tag: String,
        digest: String = "sha256:${sha256(apkBytes)}",
        url: String = "https://github.com/ShiKi5473/InvestLife/releases/download/$tag/InvestLife.apk",
    ) = """{"tag_name":"$tag","body":"- 修正\r\n","draft":false,"assets":[
        {"name":"notes.txt","size":3,"digest":null,"browser_download_url":"$url.txt"},
        {"name":"InvestLife.apk","size":${apkBytes.size},"digest":"$digest","browser_download_url":"$url"}]}"""

    private fun manager(
        currentVersion: String = "1.1.0",
        isAutoCheckSupported: Boolean = true,
        problem: AppUpdateFailure? = null,
    ): AppUpdateManager {
        val engine = MockEngine { request ->
            if (request.url.host == "api.github.com") {
                checkCount++
                assertEquals("/repos/ShiKi5473/InvestLife/releases/latest", request.url.encodedPath)
                if (releaseJson.isEmpty()) respond("{}", HttpStatusCode.NotFound) else respond(releaseJson)
            } else {
                downloadCount++
                apkGate?.await()
                respond(apkBytes, apkStatus)
            }
        }
        return AppUpdateManager(
            releaseService = GitHubReleaseService(HttpClient(engine) { install(HttpTimeout) }),
            preferencesRepository = prefs,
            updatesDir = updatesDir,
            currentVersion = AppVersion.parse(currentVersion)!!,
            isAutoCheckSupported = isAutoCheckSupported,
            findApkProblem = { problem },
            scope = scope,
        )
    }

    private suspend fun AppUpdateManager.awaitSettled(): AppUpdateState =
        state.first { it !is AppUpdateState.Checking && it !is AppUpdateState.Downloading }

    @Test
    fun versions_areComparedNumerically() {
        assertTrue(AppVersion.parse("v1.10.0")!! > AppVersion.parse("1.9.9")!!)
        assertEquals("1.2.3", AppVersion.parse("v1.2.3").toString())
        assertNull(AppVersion.parse("v1.2"))
        assertNull(AppVersion.parse("v1.2.3-beta"))
    }

    @Test
    fun newerRelease_isDownloadedVerifiedAndReused() = runTest {
        val manager = manager()
        manager.checkNow()
        val release = (manager.awaitSettled() as AppUpdateState.Available).release
        assertEquals("1.2.0", release.version.toString())
        assertEquals("- 修正", release.notes)

        manager.download()
        val ready = manager.awaitSettled() as AppUpdateState.ReadyToInstall
        assertArrayEquals(apkBytes, ready.apk.readBytes())

        // 選擇稍後再安裝時，不重複下載同一個檔案
        manager.dismiss()
        manager.checkNow()
        manager.awaitSettled()
        manager.download()
        assertTrue(manager.awaitSettled() is AppUpdateState.ReadyToInstall)
        assertEquals(1, downloadCount)
    }

    @Test
    fun sameVersionOrNoRelease_isUpToDateAndCleansOldDownloads() = runTest {
        updatesDir.mkdirs()
        File(updatesDir, "InvestLife-1.1.0.apk").writeText("old")
        val manager = manager(currentVersion = "1.2.0")
        manager.checkNow()
        assertEquals(AppUpdateState.UpToDate, manager.awaitSettled())
        assertFalse(updatesDir.exists())

        releaseJson = ""
        manager.checkNow()
        assertEquals(AppUpdateState.UpToDate, manager.awaitSettled())
    }

    @Test
    fun downloadFromAnotherLocation_isIgnored() = runTest {
        releaseJson = releaseJson("v1.2.0", url = "https://github.com/someone/else/releases/download/v1.2.0/InvestLife.apk")
        val manager = manager()
        manager.checkNow()
        assertEquals(AppUpdateState.UpToDate, manager.awaitSettled())
    }

    @Test
    fun corruptedOrFailedDownload_isReportedAndCanBeRetried() = runTest {
        releaseJson = releaseJson("v1.2.0", digest = "sha256:${"0".repeat(64)}")
        val manager = manager()
        manager.checkNow()
        manager.awaitSettled()
        manager.download()
        assertEquals(AppUpdateFailure.CORRUPTED, (manager.awaitSettled() as AppUpdateState.Failed).reason)
        assertTrue(updatesDir.listFiles().orEmpty().isEmpty())

        apkStatus = HttpStatusCode.ServiceUnavailable
        manager.download()
        assertEquals(AppUpdateFailure.DOWNLOAD_FAILED, (manager.awaitSettled() as AppUpdateState.Failed).reason)
        assertEquals(2, downloadCount)
    }

    @Test
    fun apkSignedWithAnotherKey_isNotOffered() = runTest {
        val manager = manager(problem = AppUpdateFailure.SIGNATURE_MISMATCH)
        manager.checkNow()
        manager.awaitSettled()
        manager.download()
        assertEquals(AppUpdateFailure.SIGNATURE_MISMATCH, (manager.awaitSettled() as AppUpdateState.Failed).reason)
        assertTrue(updatesDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun cancelledDownload_returnsToAvailable() = runTest {
        apkGate = CompletableDeferred()
        val manager = manager()
        manager.checkNow()
        manager.awaitSettled()
        manager.download()
        manager.dismiss()
        assertTrue(manager.state.value is AppUpdateState.Downloading)
        manager.cancelDownload()
        assertTrue(manager.awaitSettled() is AppUpdateState.Available)
    }

    @Test
    fun autoCheck_respectsIntervalSkippedVersionAndSetting() = runTest {
        val interval = AppUpdateManager.AUTO_CHECK_INTERVAL_MS
        val manager = manager()
        manager.checkIfDue(nowMillis = interval)
        manager.state.first { it is AppUpdateState.Available }
        manager.skipAvailableVersion()
        prefs.preferencesFlow.first { it.skippedUpdateVersion == "1.2.0" }

        // 間隔未到，不再查詢
        manager.checkIfDue(nowMillis = interval * 2 - 1)
        // 已略過的版本不提示，但主動檢查仍會顯示
        manager.checkIfDue(nowMillis = interval * 2)
        prefs.preferencesFlow.first { it.lastUpdateCheckEpochMillis == interval * 2 }
        manager.state.first { it is AppUpdateState.Idle }
        assertEquals(2, checkCount)
        manager.checkNow(nowMillis = interval * 2)
        assertTrue(manager.awaitSettled() is AppUpdateState.Available)
        manager.dismiss()

        // 之後的新版本仍會提示
        releaseJson = releaseJson("v1.3.0")
        manager.checkIfDue(nowMillis = interval * 3)
        assertEquals("1.3.0", (manager.state.first { it is AppUpdateState.Available } as AppUpdateState.Available).release.version.toString())
    }

    @Test
    fun autoCheck_isSkippedWhenDisabledOrUnsupported() = runTest {
        prefs.setAutoUpdateCheckEnabled(false)
        manager().checkIfDue(nowMillis = 1L)
        prefs.setAutoUpdateCheckEnabled(true)
        manager(isAutoCheckSupported = false).checkIfDue(nowMillis = 1L)
        // 等背景工作有機會執行；主動檢查只應留下一次查詢
        val manager = manager()
        manager.checkNow(nowMillis = 1L)
        manager.awaitSettled()
        assertEquals(1, checkCount)
    }

    @Test
    fun failedCheck_isReportedOnlyWhenRequestedByUser() = runTest {
        releaseJson = "not json"
        val manager = manager()
        manager.checkNow(nowMillis = 1L)
        assertEquals(AppUpdateState.Failed(AppUpdateFailure.CHECK_FAILED, release = null), manager.awaitSettled())
        assertNull(prefs.getSnapshot().lastUpdateCheckEpochMillis)

        // 失敗訊息不妨礙之後的自動檢查
        releaseJson = releaseJson("v1.2.0")
        manager.checkIfDue(nowMillis = 2L)
        assertTrue(manager.state.first { it is AppUpdateState.Available } is AppUpdateState.Available)
    }
}
