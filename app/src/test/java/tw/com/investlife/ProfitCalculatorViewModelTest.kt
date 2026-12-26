package tw.com.investlife

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.ui.tools.calculator.ProfitCalculatorViewModel
import java.math.BigDecimal

class ProfitCalculatorViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun viewModel() = ProfitCalculatorViewModel(
        accountRepository = FakeAccountRepository(InMemoryLedgerStore()),
        userPreferencesRepository = FakeUserPreferencesRepository(),
        costCalculator = CalculateTradeCostUseCase(),
    )

    @Test
    fun result_isComputedFromBothSides() = runTest {
        val state = viewModel().uiState.first { it.netPnl != null }
        // 買 100,000＋手續費 39；賣 110,000－手續費 43－證交稅 330
        assertEquals(0, state.netPnl!!.compareTo(BigDecimal("9588")))
        assertNotNull(state.breakevenPrice)
    }

    @Test
    fun incompleteInput_hasNoResultInsteadOfZero() = runTest {
        val viewModel = viewModel()
        viewModel.onSellPriceChange("")
        val cleared = viewModel.uiState.first { it.sellPriceInput.isEmpty() }
        assertNull(cleared.netPnl)
        assertNull(cleared.returnRatePercent)
        assertFalse(cleared.showsSellError)

        viewModel.onSellPriceChange("0")
        assertEquals(true, viewModel.uiState.first { it.sellPriceInput == "0" }.showsSellError)
    }
}
