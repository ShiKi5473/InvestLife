package tw.com.investlife.data.update

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tw.com.investlife.BuildConfig
import tw.com.investlife.domain.update.AppRelease
import tw.com.investlife.domain.update.AppVersion
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val body: String? = null,
    val assets: List<GitHubAssetDto> = emptyList(),
)

@Serializable
internal data class GitHubAssetDto(
    val name: String = "",
    val size: Long = 0L,
    val digest: String? = null,
    @SerialName("browser_download_url") val downloadUrl: String = "",
)

/** 從 GitHub Releases 查詢與下載新版 APK；只讀取公開資料，不送出任何帳務或裝置資訊 */
@Singleton
class GitHubReleaseService @Inject constructor(
    private val httpClient: HttpClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /** 最新的正式版；尚未發佈任何版本，或該版本沒有可用的 APK 時為 `null` */
    suspend fun fetchLatest(): AppRelease? {
        val response = httpClient.get("https://api.github.com/repos/$REPOSITORY/releases/latest") {
            header("Accept", "application/vnd.github+json")
            header("X-GitHub-Api-Version", "2022-11-28")
            header("User-Agent", "InvestLife-Android")
        }
        if (response.status == HttpStatusCode.NotFound) return null
        if (!response.status.isSuccess()) throw IOException("GitHub HTTP ${response.status.value}")
        return parseRelease(response.bodyAsText())
    }

    internal fun parseRelease(body: String): AppRelease? {
        val dto = json.decodeFromString<GitHubReleaseDto>(body)
        val version = AppVersion.parse(dto.tagName) ?: return null
        val asset = dto.assets.firstOrNull {
            it.name.endsWith(".apk", ignoreCase = true) && it.size > 0L && it.downloadUrl.startsWith(DOWNLOAD_URL_PREFIX)
        } ?: return null
        return AppRelease(
            version = version,
            notes = dto.body.orEmpty().trim(),
            apkUrl = asset.downloadUrl,
            apkSizeBytes = asset.size,
            apkSha256 = asset.digest?.takeIf { it.startsWith(SHA256_PREFIX) }?.removePrefix(SHA256_PREFIX)?.lowercase(),
        )
    }

    suspend fun download(release: AppRelease, target: File, onProgress: (downloadedBytes: Long) -> Unit) {
        httpClient.prepareGet(release.apkUrl) {
            header("User-Agent", "InvestLife-Android")
            // 整體下載時間不設上限，只在連線停滯時中止
            timeout {
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                socketTimeoutMillis = DOWNLOAD_STALL_TIMEOUT_MS
            }
        }.execute { response ->
            if (!response.status.isSuccess()) throw IOException("GitHub HTTP ${response.status.value}")
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
            var downloaded = 0L
            target.outputStream().use { output ->
                while (true) {
                    val read = channel.readAvailable(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    downloaded += read
                    onProgress(downloaded)
                }
            }
        }
    }

    companion object {
        private const val REPOSITORY = BuildConfig.UPDATE_REPOSITORY
        private const val DOWNLOAD_URL_PREFIX = "https://github.com/$REPOSITORY/releases/download/"
        private const val SHA256_PREFIX = "sha256:"
        private const val DOWNLOAD_STALL_TIMEOUT_MS = 30_000L
        private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
    }
}
