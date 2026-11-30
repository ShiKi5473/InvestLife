package tw.com.investlife

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.usecase.PledgeLoanStatusSummary
import tw.com.investlife.ui.account.detail.SellableHoldingOption
import tw.com.investlife.ui.account.detail.resolveInitialAddTradeType
import tw.com.investlife.ui.account.detail.resolveInitialCloseTradeType
import tw.com.investlife.ui.account.editor.AccountEditorViewModel
import tw.com.investlife.ui.pledge.PledgeOverviewViewModel
import java.math.BigDecimal
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class UiBugFixTests {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setupDispatcher() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDownDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun resolveInitialTradeTypes_handlesCashMarginShortAndDayTrade() {
        val marginOnly = SellableHoldingOption(
            stockSymbol = "2330",
            stockName = "台積電",
            totalAvailableShares = BigDecimal("1000"),
            latestPrice = BigDecimal("900"),
            latestTradeDate = LocalDate.of(2026, 5, 1),
            lots = emptyList(),
            lotOriginTypeById = mapOf(1L to TradeType.BUY_MARGIN),
        )
        assertEquals(TradeType.SELL_MARGIN, resolveInitialCloseTradeType(marginOnly, isShortPosition = false))
        assertEquals(TradeType.BUY_MARGIN, resolveInitialAddTradeType(marginOnly, isShortPosition = false))

        val dayTradeShort = marginOnly.copy(
            lotOriginTypeById = mapOf(2L to TradeType.DAY_TRADE_SELL_FIRST),
        )
        assertEquals(TradeType.DAY_TRADE_BUY_FIRST, resolveInitialCloseTradeType(dayTradeShort, isShortPosition = true))
        assertEquals(TradeType.DAY_TRADE_SELL_FIRST, resolveInitialAddTradeType(dayTradeShort, isShortPosition = true))

        val regularShort = marginOnly.copy(
            lotOriginTypeById = mapOf(3L to TradeType.SELL_SHORT),
        )
        assertEquals(TradeType.BUY_SHORT, resolveInitialCloseTradeType(regularShort, isShortPosition = true))
        assertEquals(TradeType.SELL_SHORT, resolveInitialAddTradeType(regularShort, isShortPosition = true))
    }

    @Test
    fun pledgeOverviewAlert_includesOverdueLoans() {
        val baseLoan = PledgeLoan(
            id = 1L,
            accountId = 1L,
            lender = "元大證金",
            loanType = PledgeLoanType.BROKER_UNRESTRICTED,
            annualRate = BigDecimal("0.025"),
            startDate = LocalDate.of(2025, 1, 1),
            maturityDate = LocalDate.of(2026, 5, 1),
            status = PledgeLoanStatus.ACTIVE,
        )
        fun summaryWithDays(days: Long?, risk: PledgeRiskLevel = PledgeRiskLevel.SAFE) = PledgeLoanStatusSummary(
            loan = baseLoan,
            collaterals = emptyList(),
            events = emptyList(),
            collateralValuations = emptyList(),
            outstandingPrincipal = BigDecimal("100000"),
            collateralMarketValue = BigDecimal("200000"),
            maintenanceRatioPercent = BigDecimal("200.00"),
            riskLevel = risk,
            cumulativeInterest = BigDecimal.ZERO,
            cumulativeFees = BigDecimal.ZERO,
            cumulativeInterestAndFees = BigDecimal.ZERO,
            missingQuoteSymbols = emptyList(),
            daysToMaturity = days,
        )

        assertTrue(PledgeOverviewViewModel.isAlertSummary(summaryWithDays(-3L)))
        assertTrue(PledgeOverviewViewModel.isAlertSummary(summaryWithDays(0L)))
        assertTrue(PledgeOverviewViewModel.isAlertSummary(summaryWithDays(7L)))
        assertFalse(PledgeOverviewViewModel.isAlertSummary(summaryWithDays(10L)))
        assertTrue(PledgeOverviewViewModel.isAlertSummary(summaryWithDays(30L, PledgeRiskLevel.WARNING)))
    }

    @Test
    fun accountEditorViewModel_blocksSaveWhenLoadFails() = runTest {
        var upsertCalled = false
        val failingRepo = object : AccountRepository {
            override fun observeAccounts(): Flow<List<Account>> = emptyFlow()
            override suspend fun getAllAccounts(): List<Account> = emptyList()
            override suspend fun getAccountById(id: Long): Account? {
                throw IllegalStateException("DB read error")
            }

            override suspend fun upsertAccount(account: Account): Long {
                upsertCalled = true
                return 1L
            }

            override suspend fun deleteAccountById(id: Long) = Unit
        }

        val vm = AccountEditorViewModel(accountIdForTest = 5L, accountRepository = failingRepo)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.loadFailed)
        assertFalse(vm.uiState.value.canSave)

        vm.onNameChange("嘗試覆蓋名稱")
        assertFalse(vm.uiState.value.canSave)

        vm.saveAccount()
        advanceUntilIdle()
        assertFalse(upsertCalled)
    }
}
