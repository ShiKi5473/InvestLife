package tw.com.investlife

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.DirtyMark
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.ManagePledgeLoanUseCase
import tw.com.investlife.ui.tools.splits.StockSplitManageViewModel
import java.math.BigDecimal
import java.time.LocalDate

class ManagePledgeLoanUseCaseTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val baseDate = LocalDate.of(2026, 2, 1)

    private class Harness {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val pledgeRepo = FakePledgeRepository(store)
        val prefsRepo = FakeUserPreferencesRepository()
        val runner = FakeDatabaseTransactionRunner(store)
        val splitUseCase = ApplyStockSplitUseCase()
        val dirtyDates = mutableListOf<LocalDate>()
        val invalidator = object : SnapshotInvalidator {
            override suspend fun markDirty(fromDate: LocalDate) {
                dirtyDates += fromDate
            }
            override suspend fun markMissing(fromDate: LocalDate) = Unit
            override suspend fun peek(): DirtyMark? = null
            override suspend fun clearIfUnchanged(mark: DirtyMark) = Unit
        }
        val executeTrade = ExecuteTradeUseCase(
            transactionRunner = runner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = splitUseCase,
            pledgeRepository = pledgeRepo,
            snapshotInvalidator = invalidator,
        )
        val useCase = ManagePledgeLoanUseCase(
            transactionRunner = runner,
            pledgeRepository = pledgeRepo,
            inventoryLotRepository = lotRepo,
            transactionRepository = txRepo,
            stockSplitRepository = splitRepo,
            applyStockSplitUseCase = splitUseCase,
            snapshotInvalidator = invalidator,
        )
        var accountId = 0L

        suspend fun open() = apply {
            accountId = accountRepo.upsertAccount(
                Account(
                    name = "質押測試帳戶",
                    initialCapital = BigDecimal("10000000"),
                    initialDate = LocalDate.of(2025, 1, 1),
                ),
            )
        }

        suspend fun buyCash(symbol: String, shares: Long, price: String, day: Long) {
            executeTrade(
                ExecuteTradeRequest(
                    accountId = accountId,
                    stockSymbol = symbol,
                    stockName = symbol,
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal.valueOf(shares),
                    price = BigDecimal(price),
                    date = LocalDate.of(2026, 2, 1).plusDays(day),
                ),
            )
        }
    }

    @Test
    fun saveLoan_validatesInputsAndMarksDirtyOnlyOnInitialDrawCommit() = runTest {
        val h = Harness().open()
        h.buyCash("2330", 1000, "1000", day = 0)
        h.dirtyDates.clear()

        try {
            h.useCase.saveLoan(
                accountId = h.accountId, existingLoanId = null, lender = "   ",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED, annualRatePercent = BigDecimal("2.5"),
                warningRatio = BigDecimal("140"), callRatio = BigDecimal("130"),
                startDate = baseDate.plusDays(1), maturityDate = null, note = "",
                initialCollateral = null, initialDrawAmount = BigDecimal("100000"), initialDrawAffectsCash = false,
            )
            fail("空白貸方應拒絕")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertTrue(h.dirtyDates.isEmpty())

        try {
            h.useCase.saveLoan(
                accountId = h.accountId, existingLoanId = null, lender = "元大",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED, annualRatePercent = BigDecimal("2.5"),
                warningRatio = BigDecimal("130"), callRatio = BigDecimal("140"),
                startDate = baseDate.plusDays(1), maturityDate = null, note = "",
                initialCollateral = null, initialDrawAmount = BigDecimal("100000"), initialDrawAffectsCash = false,
            )
            fail("警戒線 <= 追繳線應拒絕")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertTrue(h.dirtyDates.isEmpty())

        try {
            h.useCase.saveLoan(
                accountId = h.accountId, existingLoanId = null, lender = "元大",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED, annualRatePercent = BigDecimal("2.5"),
                warningRatio = BigDecimal("140"), callRatio = BigDecimal("130"),
                startDate = baseDate.plusDays(1), maturityDate = null, note = "",
                initialCollateral = PledgeCollateral(
                    loanId = 0L, stockSymbol = "   ", stockName = "",
                    shares = BigDecimal("100"), source = PledgeCollateralSource.EXTERNAL,
                    pledgedDate = baseDate.plusDays(1),
                ),
                initialDrawAmount = null, initialDrawAffectsCash = false,
            )
            fail("初始擔保品空白代號應拒絕")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            h.useCase.saveLoan(
                accountId = h.accountId, existingLoanId = null, lender = "元大",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED, annualRatePercent = BigDecimal("2.5"),
                warningRatio = BigDecimal("140"), callRatio = BigDecimal("130"),
                startDate = baseDate.plusDays(1), maturityDate = null, note = "",
                initialCollateral = PledgeCollateral(
                    loanId = 0L, stockSymbol = "2330", stockName = "台積電",
                    shares = BigDecimal.ZERO, source = PledgeCollateralSource.EXTERNAL,
                    pledgedDate = baseDate.plusDays(1),
                ),
                initialDrawAmount = null, initialDrawAffectsCash = false,
            )
            fail("初始擔保品 0 股應拒絕")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertTrue("初始擔保品驗證失敗不應標記快照失效", h.dirtyDates.isEmpty())

        try {
            h.useCase.saveLoan(
                accountId = h.accountId, existingLoanId = null, lender = "元大",
                loanType = PledgeLoanType.BROKER_UNRESTRICTED, annualRatePercent = BigDecimal("2.5"),
                warningRatio = BigDecimal("140"), callRatio = BigDecimal("130"),
                startDate = baseDate.plusDays(1), maturityDate = null, note = "",
                initialCollateral = PledgeCollateral(
                    loanId = 0L, stockSymbol = "2330", stockName = "台積電",
                    shares = BigDecimal("1200"), source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                    pledgedDate = baseDate.plusDays(1),
                ),
                initialDrawAmount = BigDecimal("100000"), initialDrawAffectsCash = false,
            )
            fail("超額設質應拒絕")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertTrue("設質失敗不應標記快照失效", h.dirtyDates.isEmpty())

        val loanId = h.useCase.saveLoan(
            accountId = h.accountId, existingLoanId = null, lender = "元大",
            loanType = PledgeLoanType.BROKER_UNRESTRICTED, annualRatePercent = BigDecimal("2.5"),
            warningRatio = BigDecimal("140"), callRatio = BigDecimal("130"),
            startDate = baseDate.plusDays(2), maturityDate = null, note = "",
            initialCollateral = PledgeCollateral(
                loanId = 0L, stockSymbol = "2330", stockName = "台積電",
                shares = BigDecimal("600"), source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                pledgedDate = baseDate.plusDays(2),
            ),
            initialDrawAmount = BigDecimal("300000"), initialDrawAffectsCash = true,
        )
        assertTrue(loanId > 0L)
        assertEquals(listOf(baseDate.plusDays(2)), h.dirtyDates)
    }

    @Test
    fun addEvent_enforcesRepaymentCapWithoutMarkingDirtyOnFailure() = runTest {
        val h = Harness().open()
        val loanId = h.useCase.saveLoan(
            accountId = h.accountId, existingLoanId = null, lender = "元大",
            loanType = PledgeLoanType.BROKER_UNRESTRICTED, annualRatePercent = BigDecimal("2.5"),
            warningRatio = BigDecimal("140"), callRatio = BigDecimal("130"),
            startDate = baseDate, maturityDate = null, note = "",
            initialCollateral = null, initialDrawAmount = BigDecimal("200000"), initialDrawAffectsCash = false,
        )
        h.dirtyDates.clear()

        try {
            h.useCase.addEvent(
                loanId = loanId, type = PledgeLoanEventType.REPAY,
                amount = BigDecimal("250000"), date = baseDate.plusDays(5),
                affectsAccountCash = false, note = "",
            )
            fail("還本超過未償本金應拒絕")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertTrue("還本驗證失敗不可標記快照失效", h.dirtyDates.isEmpty())

        h.useCase.addEvent(
            loanId = loanId, type = PledgeLoanEventType.REPAY,
            amount = BigDecimal("200000"), date = baseDate.plusDays(6),
            affectsAccountCash = false, note = "全額結清",
        )
        assertEquals(listOf(baseDate.plusDays(6)), h.dirtyDates)

        h.useCase.setLoanStatus(h.pledgeRepo.getLoanById(loanId)!!, PledgeLoanStatus.CLOSED)
        assertEquals(PledgeLoanStatus.CLOSED, h.pledgeRepo.getLoanById(loanId)?.status)
    }

    @Test
    fun addCollateral_respectsStockSplitAndExistingPledges_andReleaseClampsDate() = runTest {
        val h = Harness().open()
        h.buyCash("0050", 1000, "200", day = 0)
        h.splitRepo.upsert(
            StockSplit(
                stockSymbol = "0050",
                effectiveDate = baseDate.plusDays(5),
                numerator = BigDecimal("2"),
                denominator = BigDecimal("1"),
            ),
        )
        val loanId = h.useCase.saveLoan(
            accountId = h.accountId, existingLoanId = null, lender = "元大",
            loanType = PledgeLoanType.BROKER_UNRESTRICTED, annualRatePercent = BigDecimal("2.5"),
            warningRatio = BigDecimal("140"), callRatio = BigDecimal("130"),
            startDate = baseDate.plusDays(6), maturityDate = null, note = "",
            initialCollateral = null, initialDrawAmount = null, initialDrawAffectsCash = false,
        )

        h.useCase.addCollateral(
            accountId = h.accountId, loanId = loanId,
            stockSymbol = "0050", stockName = "元大台灣50",
            shares = BigDecimal("1500"), source = PledgeCollateralSource.ACCOUNT_INVENTORY,
            pledgedDate = baseDate.plusDays(6),
        )
        try {
            h.useCase.addCollateral(
                accountId = h.accountId, loanId = loanId,
                stockSymbol = "0050", stockName = "元大台灣50",
                shares = BigDecimal("600"), source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                pledgedDate = baseDate.plusDays(7),
            )
            fail("分割後剩餘未質押僅 500 股，應拒絕 600 股")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        val col = h.pledgeRepo.getAllCollaterals().single()
        h.useCase.releaseCollateral(col, releasedDate = baseDate.plusDays(1))
        assertEquals(baseDate.plusDays(6), h.pledgeRepo.getAllCollaterals().single().releasedDate)
    }

    @Test
    fun deleteEventAndLoan_markDirtyFromEarliestDateAfterDelete() = runTest {
        val h = Harness().open()
        val loanId = h.useCase.saveLoan(
            accountId = h.accountId, existingLoanId = null, lender = "元大",
            loanType = PledgeLoanType.BROKER_UNRESTRICTED, annualRatePercent = BigDecimal("2.5"),
            warningRatio = BigDecimal("140"), callRatio = BigDecimal("130"),
            startDate = baseDate, maturityDate = null, note = "",
            initialCollateral = null, initialDrawAmount = BigDecimal("100000"), initialDrawAffectsCash = false,
        )
        h.useCase.addEvent(
            loanId = loanId, type = PledgeLoanEventType.REPAY,
            amount = BigDecimal("10000"), date = baseDate.plusDays(10),
            affectsAccountCash = false, note = "",
        )
        h.dirtyDates.clear()

        val repayEvent = h.pledgeRepo.getAllEvents().single { it.type == PledgeLoanEventType.REPAY }
        h.useCase.deleteEvent(repayEvent.id)
        assertEquals(listOf(baseDate.plusDays(10)), h.dirtyDates)

        h.dirtyDates.clear()
        h.useCase.deleteLoan(loanId)
        assertEquals(listOf(baseDate), h.dirtyDates)
        assertTrue(h.pledgeRepo.getAllLoans().isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun stockSplitViewModel_routesValidationErrorsToErrorMessageAndKeepsSheetOpen() = runTest {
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

