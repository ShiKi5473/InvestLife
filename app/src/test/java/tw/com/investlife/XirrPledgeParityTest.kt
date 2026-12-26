package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.analytics.ConcentrationSnapshot
import tw.com.investlife.domain.analytics.PortfolioDiagnosticsUseCase
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AccountMetrics
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import java.math.BigDecimal
import java.time.LocalDate

class XirrPledgeParityTest {

    @Test
    fun xirr_nonCashPledgeDrawAndRepay_leaveZeroReturnXirrUnchanged_andMatchEquivalentCapitalFlow() = runTest {
        val startDate = LocalDate.of(2026, 1, 1)
        val buyDate = LocalDate.of(2026, 1, 10)
        val drawDate = LocalDate.of(2026, 4, 1)
        val repayDate = LocalDate.of(2026, 7, 1)
        val valuationDate = LocalDate.of(2026, 12, 31)

        suspend fun runScenario(
            stockPriceEnd: String,
            nonCashDrawOn: LocalDate? = null,
            nonCashRepayOn: LocalDate? = null,
            equivalentWithdrawCapitalOn: LocalDate? = null,
        ): AccountMetrics {
            val store = InMemoryLedgerStore()
            val txRunner = FakeDatabaseTransactionRunner(store)
            val accountRepo = FakeAccountRepository(store)
            val cashFlowRepo = FakeCashFlowRepository(store)
            val txRepo = FakeTransactionRepository(store)
            val lotRepo = FakeInventoryLotRepository(store)
            val matchRepo = FakeTradeLotMatchRepository(store)
            val dividendRepo = FakeDividendRepository(store)
            val splitRepo = FakeStockSplitRepository(store)
            val pledgeRepo = FakePledgeRepository(store)
            val prefsRepo = FakeUserPreferencesRepository()

            val applySplit = ApplyStockSplitUseCase()
            val calcCost = CalculateTradeCostUseCase()
            val executeTrade = ExecuteTradeUseCase(
                transactionRunner = txRunner,
                accountRepository = accountRepo,
                transactionRepository = txRepo,
                inventoryLotRepository = lotRepo,
                tradeLotMatchRepository = matchRepo,
                stockSplitRepository = splitRepo,
                userPreferencesRepository = prefsRepo,
                calculateTradeCostUseCase = calcCost,
                applyStockSplitUseCase = applySplit,
                pledgeRepository = pledgeRepo,
            )
            val calcMetrics = CalculateAccountMetricsUseCase(
                accountRepository = accountRepo,
                cashFlowRepository = cashFlowRepo,
                transactionRepository = txRepo,
                inventoryLotRepository = lotRepo,
                dividendRepository = dividendRepo,
                stockSplitRepository = splitRepo,
                userPreferencesRepository = prefsRepo,
                applyStockSplitUseCase = applySplit,
                calculateTradeCostUseCase = calcCost,
                allocateDividendUseCase = AllocateDividendUseCase(applySplit),
                pledgeRepository = pledgeRepo,
            )

            val accountId = accountRepo.upsertAccount(
                Account(
                    name = "不入帳撥款測試戶",
                    initialCapital = BigDecimal("1000000"),
                    initialDate = startDate,
                ),
            )
            executeTrade(
                ExecuteTradeRequest(
                    accountId = accountId,
                    stockSymbol = "0050",
                    stockName = "台灣50",
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal("5000"),
                    price = BigDecimal("160"),
                    date = buyDate,
                    isEtf = true,
                    overrideFee = BigDecimal.ZERO,
                ),
            )
            if (equivalentWithdrawCapitalOn != null) {
                cashFlowRepo.insert(
                    CashFlow(
                        accountId = accountId,
                        type = CashFlowType.WITHDRAW_CAPITAL,
                        amount = BigDecimal("100000"),
                        date = equivalentWithdrawCapitalOn,
                    ),
                )
            }
            if (nonCashDrawOn != null) {
                val loanId = pledgeRepo.upsertLoan(
                    PledgeLoan(
                        accountId = accountId,
                        lender = "元大證金",
                        loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                        annualRate = BigDecimal("0.025"),
                        startDate = nonCashDrawOn,
                        status = PledgeLoanStatus.ACTIVE,
                    ),
                )
                pledgeRepo.insertEvent(
                    PledgeLoanEvent(
                        loanId = loanId,
                        type = PledgeLoanEventType.DRAW,
                        amount = BigDecimal("100000"),
                        date = nonCashDrawOn,
                        affectsAccountCash = false,
                    ),
                )
                if (nonCashRepayOn != null) {
                    pledgeRepo.insertEvent(
                        PledgeLoanEvent(
                            loanId = loanId,
                            type = PledgeLoanEventType.REPAY,
                            amount = BigDecimal("40000"),
                            date = nonCashRepayOn,
                            affectsAccountCash = false,
                        ),
                    )
                }
            }
            return calcMetrics.calculate(
                account = store.accounts.getValue(accountId),
                data = store.ledgerData(accountId),
                currentPrices = mapOf("0050" to BigDecimal(stockPriceEnd)),
                valuationDate = valuationDate,
                computeXirr = true,
            )
        }

        // 1. 零報酬情境下，年中加入不入帳撥款 10 萬元（含還本 4 萬元）XIRR 仍與無撥款相同（0.00%，不會被算成 -10% 虧損）
        val flatNoDraw = runScenario(stockPriceEnd = "160").annualizedReturnXirrPercent!!
        val flatWithDraw = runScenario(stockPriceEnd = "160", nonCashDrawOn = drawDate).annualizedReturnXirrPercent!!
        val flatWithDrawAndRepay = runScenario(stockPriceEnd = "160", nonCashDrawOn = drawDate, nonCashRepayOn = repayDate).annualizedReturnXirrPercent!!
        assertEquals(0, BigDecimal.ZERO.compareTo(flatNoDraw))
        assertTrue(flatNoDraw.subtract(flatWithDraw).abs() <= BigDecimal("0.01"))
        assertTrue(flatNoDraw.subtract(flatWithDrawAndRepay).abs() <= BigDecimal("0.01"))

        // 2. 有報酬（+10 萬）時：
        //    - 估值日當天的不入帳撥款 10 萬與無撥款完全相同（容差 0.01%）
        //    - 年中（4/1）的不入帳撥款 10 萬與同日提領本金 10 萬的 XIRR 完全一致（外部現金流等價）
        val gainNoDraw = runScenario(stockPriceEnd = "180").annualizedReturnXirrPercent!!
        val gainDrawAtValuation = runScenario(stockPriceEnd = "180", nonCashDrawOn = valuationDate).annualizedReturnXirrPercent!!
        assertTrue(gainNoDraw.subtract(gainDrawAtValuation).abs() <= BigDecimal("0.01"))

        val gainMidYearDrawMetrics = runScenario(stockPriceEnd = "180", nonCashDrawOn = drawDate)
        val gainMidYearDraw = gainMidYearDrawMetrics.annualizedReturnXirrPercent!!
        val gainMidYearWithdraw = runScenario(stockPriceEnd = "180", equivalentWithdrawCapitalOn = drawDate).annualizedReturnXirrPercent!!
        assertTrue(gainMidYearDraw.subtract(gainMidYearWithdraw).abs() <= BigDecimal("0.01"))

        // 3. 驗證 TWR（PortfolioDiagnosticsUseCase.computeDrawdown）仍將不入帳撥款視為流出而維持最大回撤不變
        val account = Account(id = 1L, name = "TWR", initialCapital = BigDecimal("1000000"), initialDate = startDate)
        val loan = PledgeLoan(id = 1L, accountId = 1L, lender = "元大證金", loanType = PledgeLoanType.BROKER_UNRESTRICTED, annualRate = BigDecimal("0.025"), startDate = drawDate)
        val drawEvent = PledgeLoanEvent(id = 1L, loanId = 1L, type = PledgeLoanEventType.DRAW, amount = BigDecimal("100000"), date = drawDate, affectsAccountCash = false)
        val pledgeSummary = CalculatePledgeStatusUseCase()(
            loan = loan,
            collaterals = emptyList(),
            events = listOf(drawEvent),
            quotesBySymbol = emptyMap(),
            allSplits = emptyList(),
            asOfDate = valuationDate,
        )
        val dates = (0L..24L).map { drawDate.minusDays(5).plusDays(it) }
        val snapshots = dates.map { d ->
            val nav = if (d.isBefore(drawDate)) BigDecimal("1000000") else BigDecimal("900000")
            DailySnapshot(d, 1L, BigDecimal("800000"), BigDecimal("800000"), BigDecimal("200000"), nav, if (d.isBefore(drawDate)) BigDecimal.ZERO else BigDecimal("100000"))
        }
        val facts = PortfolioDiagnosticsUseCase()(
            asOfDate = dates.last(),
            accountMetrics = listOf(account to gainMidYearDrawMetrics),
            concentration = ConcentrationSnapshot(1, "0050", "台灣50", BigDecimal("100"), BigDecimal("100")),
            pledgeSummaries = listOf(pledgeSummary),
            dividends = emptyList(),
            matches = emptyList(),
            snapshots = snapshots,
            cashFlows = emptyList(),
        )
        assertEquals(0, BigDecimal("0.00").compareTo(facts.maxDrawdownPercent!!))
    }
}
