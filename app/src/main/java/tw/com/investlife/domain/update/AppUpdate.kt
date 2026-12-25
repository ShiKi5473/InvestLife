package tw.com.investlife.domain.update

import androidx.compose.runtime.Immutable
import java.io.File

/** 「主.次.修」三段式版本號 */
data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {

    override fun compareTo(other: AppVersion): Int =
        compareValuesBy(this, other, AppVersion::major, AppVersion::minor, AppVersion::patch)

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val PATTERN = Regex("""v?(\d{1,4})\.(\d{1,4})\.(\d{1,4})""")

        /** 接受 `1.2.3` 與標籤形式 `v1.2.3`；其他格式（例如預覽版後綴）回傳 `null` */
        fun parse(raw: String): AppVersion? = PATTERN.matchEntire(raw.trim())?.destructured
            ?.let { (major, minor, patch) -> AppVersion(major.toInt(), minor.toInt(), patch.toInt()) }
    }
}

/**
 * GitHub 上已發佈的版本。
 *
 * @property apkSha256 小寫十六進位；GitHub 未提供時為 `null`
 */
@Immutable
data class AppRelease(
    val version: AppVersion,
    val notes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val apkSha256: String?,
)

enum class AppUpdateFailure {
    CHECK_FAILED,
    DOWNLOAD_FAILED,

    /** 下載內容的大小或雜湊值與發佈的不符 */
    CORRUPTED,

    /** 與目前安裝的 App 簽章不同，系統不會允許直接覆蓋安裝 */
    SIGNATURE_MISMATCH,

    /** 不是本 App，或版本沒有比目前安裝的新 */
    NOT_AN_UPDATE,
}

@Immutable
sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data object UpToDate : AppUpdateState
    data class Available(val release: AppRelease) : AppUpdateState
    data class Downloading(val release: AppRelease, val downloadedBytes: Long) : AppUpdateState
    data class ReadyToInstall(val release: AppRelease, val apk: File) : AppUpdateState

    /** [release] 為 `null` 代表檢查階段就失敗 */
    data class Failed(val reason: AppUpdateFailure, val release: AppRelease?) : AppUpdateState
}
