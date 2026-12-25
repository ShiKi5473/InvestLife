package tw.com.investlife

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * 以測試用 dispatcher 取代 Dispatchers.Main。
 * ViewModel 的 `flowOn(Default)` 可能在測試結束後才回到 Main，若此時 Main 已還原，例外會算到下一個測試頭上；
 * 因此還原前先等 [track] 過的 ViewModel 全部停止。
 */
class MainDispatcherRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    private val viewModels = mutableListOf<ViewModel>()

    fun track(viewModel: ViewModel) {
        viewModels.add(viewModel)
    }

    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)

    override fun finished(description: Description) {
        try {
            viewModels.forEach(::stopAndAwait)
        } finally {
            viewModels.clear()
            Dispatchers.resetMain()
        }
    }

    private fun stopAndAwait(viewModel: ViewModel) {
        val job = viewModel.viewModelScope.coroutineContext.job
        job.cancel()
        val deadline = System.nanoTime() + STOP_TIMEOUT_NANOS
        while (!job.isCompleted) {
            check(System.nanoTime() < deadline) { "${viewModel::class.simpleName} 未能在測試結束時停止" }
            dispatcher.scheduler.runCurrent()
            Thread.sleep(1)
        }
    }

    private companion object {
        const val STOP_TIMEOUT_NANOS = 5_000_000_000L
    }
}
