package tw.com.investlife.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 可正確重新拋出 [CancellationException] 的 suspend／一般工作例外擷取包裝。
 */
inline fun <T> runSuspendCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (t: Throwable) {
    Result.failure(t)
}

/**
 * 啟動協程並安全攔截非取消類型的例外，避免未捕捉例外導致整頁閃退或沉默失敗。
 */
fun CoroutineScope.launchCatching(
    onError: (Throwable) -> Unit,
    block: suspend CoroutineScope.() -> Unit,
): Job = launch {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        onError(t)
    }
}
