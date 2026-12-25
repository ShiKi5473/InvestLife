package tw.com.investlife.data.update

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tw.com.investlife.BuildConfig
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.update.AppRelease
import tw.com.investlife.domain.update.AppUpdateFailure
import tw.com.investlife.domain.update.AppUpdateState
import tw.com.investlife.domain.update.AppVersion
import tw.com.investlife.util.runSuspendCatching
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * App 更新流程：檢查 GitHub Releases → 下載並驗證 APK → 交由畫面開啟系統安裝程式。
 *
 * 狀態由首頁與設定頁共用；下載在此類別自己的 scope 執行，切換頁面不會中斷。
 */
@Singleton
class AppUpdateManager internal constructor(
    private val releaseService: GitHubReleaseService,
    private val preferencesRepository: UserPreferencesRepository,
    private val updatesDir: File,
    private val currentVersion: AppVersion,
    private val isAutoCheckSupported: Boolean,
    private val findApkProblem: (File) -> AppUpdateFailure?,
    private val scope: CoroutineScope,
) {
    @Inject
    constructor(
        releaseService: GitHubReleaseService,
        preferencesRepository: UserPreferencesRepository,
        apkVerifier: ApkVerifier,
        @ApplicationContext context: Context,
    ) : this(
        releaseService = releaseService,
        preferencesRepository = preferencesRepository,
        updatesDir = File(context.cacheDir, UPDATES_DIR_NAME),
        currentVersion = checkNotNull(AppVersion.parse(BuildConfig.VERSION_NAME)),
        // debug 版的簽章與發佈版不同，自動提示也無法安裝
        isAutoCheckSupported = !BuildConfig.DEBUG,
        findApkProblem = apkVerifier::findProblem,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    private var downloadJob: Job? = null

    /** 自動檢查：受設定開關與間隔限制，失敗、沒有新版或已略過的版本都不打擾使用者 */
    fun checkIfDue(nowMillis: Long = System.currentTimeMillis()) {
        if (!isAutoCheckSupported) return
        scope.launch {
            val prefs = preferencesRepository.getSnapshot()
            if (!prefs.autoUpdateCheckEnabled) return@launch
            val lastCheck = prefs.lastUpdateCheckEpochMillis
            if (lastCheck != null && nowMillis - lastCheck in 0 until AUTO_CHECK_INTERVAL_MS) return@launch
            val current = _state.value
            val canCheck = current == AppUpdateState.Idle || current == AppUpdateState.UpToDate ||
                (current is AppUpdateState.Failed && current.release == null)
            if (!canCheck || !_state.compareAndSet(current, AppUpdateState.Checking)) return@launch
            _state.value = runSuspendCatching {
                val release = findNewerRelease()
                preferencesRepository.setLastUpdateCheck(nowMillis)
                release?.takeIf { it.version.toString() != prefs.skippedUpdateVersion }
            }.getOrNull()?.let(AppUpdateState::Available) ?: AppUpdateState.Idle
        }
    }

    /** 使用者主動檢查：不受間隔與略過版本限制，並回報結果 */
    fun checkNow(nowMillis: Long = System.currentTimeMillis()) {
        val current = _state.value
        if (current is AppUpdateState.Checking || current is AppUpdateState.Downloading) return
        if (!_state.compareAndSet(current, AppUpdateState.Checking)) return
        scope.launch {
            _state.value = runSuspendCatching {
                val release = findNewerRelease()
                preferencesRepository.setLastUpdateCheck(nowMillis)
                release?.let(AppUpdateState::Available) ?: AppUpdateState.UpToDate
            }.getOrElse { AppUpdateState.Failed(AppUpdateFailure.CHECK_FAILED, release = null) }
        }
    }

    fun download() {
        val current = _state.value
        val release = when (current) {
            is AppUpdateState.Available -> current.release
            is AppUpdateState.Failed -> current.release
            else -> null
        } ?: return
        if (!_state.compareAndSet(current, AppUpdateState.Downloading(release, downloadedBytes = 0L))) return
        downloadJob = scope.launch {
            _state.value = try {
                prepareApk(release)
            } catch (e: CancellationException) {
                _state.value = AppUpdateState.Available(release)
                throw e
            } catch (_: Exception) {
                AppUpdateState.Failed(AppUpdateFailure.DOWNLOAD_FAILED, release)
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    /** 關閉提示；下載中不受影響 */
    fun dismiss() {
        val current = _state.value
        if (current is AppUpdateState.Downloading || current is AppUpdateState.Checking) return
        _state.compareAndSet(current, AppUpdateState.Idle)
    }

    /** 不再自動提示這個版本，之後的版本仍會提示 */
    fun skipAvailableVersion() {
        val current = _state.value as? AppUpdateState.Available ?: return
        scope.launch { preferencesRepository.setSkippedUpdateVersion(current.release.version.toString()) }
        dismiss()
    }

    private suspend fun findNewerRelease(): AppRelease? {
        val release = releaseService.fetchLatest()?.takeIf { it.version > currentVersion }
        // 已是最新版時清掉更新前下載的安裝檔
        if (release == null) updatesDir.deleteRecursively()
        return release
    }

    private suspend fun prepareApk(release: AppRelease): AppUpdateState {
        val apk = File(updatesDir, "InvestLife-${release.version}.apk")
        if (!isIntact(apk, release)) {
            updatesDir.deleteRecursively()
            check(updatesDir.mkdirs()) { "無法建立下載資料夾" }
            releaseService.download(release, apk) { downloaded ->
                _state.value = AppUpdateState.Downloading(release, downloaded)
            }
            if (!isIntact(apk, release)) {
                apk.delete()
                return AppUpdateState.Failed(AppUpdateFailure.CORRUPTED, release)
            }
        }
        val problem = findApkProblem(apk) ?: return AppUpdateState.ReadyToInstall(release, apk)
        apk.delete()
        return AppUpdateState.Failed(problem, release)
    }

    private fun isIntact(apk: File, release: AppRelease): Boolean =
        apk.length() == release.apkSizeBytes &&
            (release.apkSha256 == null || apk.sha256() == release.apkSha256)

    private fun File.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(inputStream(), digest).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (input.read(buffer) >= 0) Unit
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** 與 res/xml/file_paths.xml 的路徑一致 */
        private const val UPDATES_DIR_NAME = "updates"
        internal const val AUTO_CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000L
    }
}
