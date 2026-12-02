package tw.com.investlife.data.history

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 共用的每日快照寫入互斥鎖，避免失效重算、歷史回補與收盤同步同時寫入造成競態。
 */
@Singleton
class SnapshotWriteLock @Inject constructor() {
    private val mutex = Mutex()

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
