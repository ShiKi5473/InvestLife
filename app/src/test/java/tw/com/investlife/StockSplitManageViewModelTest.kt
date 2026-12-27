package tw.com.investlife

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tw.com.investlife.ui.tools.splits.StockSplitManageViewModel
import java.math.BigDecimal
import java.time.LocalDate

class StockSplitManageViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val baseDate = LocalDate.of(2026, 2, 1)

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun addSplit_routesValidationErrorsToErrorMessageAndKeepsSheetOpen() = runTest {
        val store = InMemoryLedgerStore()
        val vm = StockSplitManageViewModel(
            splitRepository = FakeStockSplitRepository(store),
            transactionRepository = FakeTransactionRepository(store),
        ).also(mainDispatcherRule::track)
        val collector = launch { vm.uiState.collect {} }
        try {
            advanceUntilIdle()
            var succeeded = false
            var completed = false

            vm.addSplit(
                symbol = "0050",
                numerator = BigDecimal.ONE,
                denominator = BigDecimal.ONE,
                date = baseDate,
                onSuccess = { succeeded = true },
                onComplete = { completed = true },
            )
            val errState = vm.uiState.first { it.errorMessage != null }
            assertTrue("驗證失敗必須呼叫 onComplete 解鎖送出狀態", completed)
            assertTrue("驗證失敗不可呼叫 onSuccess 關閉表單", !succeeded)
            assertNotNull("驗證錯誤須走 errorMessage（ActionErrorDialog）", errState.errorMessage)
            assertNull("驗證錯誤不可走 statusMessage（Snackbar）", errState.statusMessage)

            vm.clearError()
            completed = false
            vm.addSplit(
                symbol = "0050",
                numerator = BigDecimal("4"),
                denominator = BigDecimal("1"),
                date = baseDate,
                onSuccess = { succeeded = true },
                onComplete = { completed = true },
            )
            advanceUntilIdle()
            val okState = vm.uiState.first { it.statusMessage != null }
            assertTrue(completed)
            assertTrue(succeeded)
            assertNull(okState.errorMessage)
            assertNotNull(okState.statusMessage)
        } finally {
            collector.cancel()
        }
    }
}
