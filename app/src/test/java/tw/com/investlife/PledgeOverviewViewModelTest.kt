package tw.com.investlife

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.Ledger
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.repository.LedgerRepository
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.ui.pledge.PledgeOverviewViewModel
import java.math.BigDecimal
import java.time.LocalDate

class PledgeOverviewViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val startDate = LocalDate.of(2026, 2, 2)

    @Test
    fun loansAreGroupedByAccount_andClosedLoansAreNotCounted() = runTest {
        // 每張擔保品市值 100,000：甲帳戶借 40,000（250%）、乙帳戶借 72,000（138.89%，低於 150% 警戒線）
        val ledger = Ledger(
            accounts = listOf(account(1L, "甲"), account(2L, "乙")),
            pledgeLoans = listOf(loan(1L, 1L), loan(2L, 2L), loan(3L, 2L, PledgeLoanStatus.CLOSED)),
            pledgeCollaterals = listOf(collateral(1L), collateral(2L), collateral(3L)),
            pledgeEvents = listOf(draw(1L, "40000"), draw(2L, "72000"), draw(3L, "90000")),
        )
        val state = viewModel(FixedLedgerRepository { ledger }).uiState.first { !it.isLoading }

        assertFalse(state.hasLoadError)
        assertMoney("112000", state.totalOutstandingPrincipal)
        assertMoney("200000", state.totalCollateralMarketValue)
        assertMoney("178.57", state.weightedMaintenanceRatioPercent)
        assertEquals(PledgeRiskLevel.WARNING, state.overallRiskLevel)
        assertEquals(listOf("乙" to 2L), state.alertSummaries.map { (name, summary) -> name to summary.loan.id })

        val (first, second) = state.accountGroups.sortedBy { it.accountId }
        assertEquals("甲" to PledgeRiskLevel.SAFE, first.accountName to first.riskLevel)
        assertMoney("138.89", second.maintenanceRatioPercent)
        // 已結清的仍列在帳戶底下，排在進行中的後面
        assertEquals(listOf(2L, 3L), second.loanSummaries.map { it.loan.id })
    }

    @Test
    fun noLoans_showsEmptyInsteadOfZeroRatio() = runTest {
        val state = viewModel(FixedLedgerRepository { Ledger(accounts = listOf(account(1L, "甲"))) })
            .uiState.first { !it.isLoading }
        assertNull(state.weightedMaintenanceRatioPercent)
        assertTrue(state.accountGroups.isEmpty())
    }

    @Test
    fun loadFailure_canBeRetried() = runTest {
        var isBroken = true
        val viewModel = viewModel(FixedLedgerRepository { if (isBroken) error("disk I/O error") else Ledger() })
        val failed = viewModel.uiState.first { !it.isLoading }
        assertTrue(failed.hasLoadError)
        assertEquals("無法載入股票質借資料，請稍後再試。", failed.errorMessage)

        isBroken = false
        viewModel.retry()
        assertFalse(viewModel.uiState.first { !it.isLoading && !it.hasLoadError }.hasLoadError)
    }

    private fun viewModel(ledgerRepository: LedgerRepository) = PledgeOverviewViewModel(
        ledgerRepository = ledgerRepository,
        stockQuoteRepository = FakeStockQuoteRepository(
            listOf(
                StockQuote(
                    symbol = "0050",
                    name = "元大台灣50",
                    market = "TSE",
                    lastPrice = BigDecimal("100"),
                    previousClose = BigDecimal("100"),
                    changeAmount = BigDecimal.ZERO,
                    changePercent = BigDecimal.ZERO,
                ),
            ),
        ),
        calculatePledgeStatusUseCase = CalculatePledgeStatusUseCase(),
    ).also(mainDispatcherRule::track)

    private class FixedLedgerRepository(private val load: () -> Ledger) : LedgerRepository {
        override fun observe() = flow { emit(load()) }
    }

    private fun account(id: Long, name: String) = Account(
        id = id,
        name = name,
        initialCapital = BigDecimal("1000000"),
        initialDate = LocalDate.of(2026, 1, 2),
    )

    private fun loan(id: Long, accountId: Long, status: PledgeLoanStatus = PledgeLoanStatus.ACTIVE) = PledgeLoan(
        id = id,
        accountId = accountId,
        lender = "銀行",
        loanType = PledgeLoanType.BANK_PLEDGE,
        annualRate = BigDecimal("0.025"),
        startDate = startDate,
        status = status,
    )

    private fun collateral(loanId: Long) = PledgeCollateral(
        id = loanId,
        loanId = loanId,
        stockSymbol = "0050",
        stockName = "元大台灣50",
        shares = BigDecimal("1000"),
        source = PledgeCollateralSource.EXTERNAL,
        pledgedDate = startDate,
    )

    private fun draw(loanId: Long, amount: String) = PledgeLoanEvent(
        id = loanId,
        loanId = loanId,
        type = PledgeLoanEventType.DRAW,
        amount = BigDecimal(amount),
        date = startDate,
    )

    private fun assertMoney(expected: String, actual: BigDecimal?) =
        assertEquals("$expected != $actual", 0, BigDecimal(expected).compareTo(actual))
}
