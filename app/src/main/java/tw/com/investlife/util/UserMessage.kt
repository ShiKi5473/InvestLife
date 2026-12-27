package tw.com.investlife.util

import android.database.SQLException
import android.database.sqlite.SQLiteFullException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.serialization.SerializationException
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.DateTimeException

private const val MAX_CAUSE_DEPTH = 5
private const val MAX_DETAIL_LENGTH = 80
private val CHINESE = Regex("\\p{IsHan}")

/**
 * 給使用者看的錯誤說明。
 *
 * App 自己寫的中文說明直接使用；系統與套件丟出的英文訊息改成白話。
 * 認不出原因時顯示 [fallback]，並附上原始訊息方便回報問題。
 */
fun Throwable.toUserMessage(fallback: String): String {
    if (isWrittenByApp()) return message.orEmpty()
    val causes = generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).toList()
    return causes.firstNotNullOfOrNull { it.knownProblem() } ?: "$fallback（${technicalDetail()}）"
}

/** 解析與檔案錯誤的訊息會夾帶原始內容或檔名，裡面有中文也不是寫給使用者看的 */
private fun Throwable.isWrittenByApp(): Boolean = when (this) {
    is SerializationException, is DateTimeException, is NumberFormatException, is IOException, is SQLException -> false
    else -> message?.contains(CHINESE) == true
}

private fun Throwable.knownProblem(): String? = when {
    this is SQLiteFullException || message?.contains("ENOSPC") == true -> "手機儲存空間不足，請清出空間後再試一次"
    this is UnknownHostException || this is SocketException || this is SocketTimeoutException ||
        this is HttpRequestTimeoutException -> "連線失敗，請檢查網路後再試一次"
    this is SerializationException -> "檔案內容無法讀取，可能選錯檔案，或檔案已經損壞"
    this is FileNotFoundException -> "無法開啟檔案，可能已被移動或刪除"
    this is OutOfMemoryError -> "手機記憶體不足，請關閉其他 App 後再試一次"
    else -> null
}

private fun Throwable.technicalDetail(): String =
    message?.lineSequence()?.first()?.trim()?.take(MAX_DETAIL_LENGTH)?.takeIf { it.isNotEmpty() } ?: javaClass.simpleName
