package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.HolidayTradingCalendar
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.RecurringExecutionMode
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringHolidayPolicy
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.WeekendOnlyTradingCalendar
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.RecurringNotificationDispatcher
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.StockPriceHistoryRepository
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.CreditLoanScheduleCalculator
import tw.com.investlife.domain.usecase.EnsureStockQuoteCachedUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.RecurringScheduleCalculator
import tw.com.investlife.domain.usecase.RecurringScheduleProcessor
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId

class RecurringScheduleTest {

    private val calculator = RecurringScheduleCalculator()
    private val costCalculator = CalculateTradeCostUseCase()

    @Test
    fun expandDueDates_day31ClampingHolidayPolicyAndCrossYear() {
        // 2025/12/31 假設為連假休市，2026/01/01 元旦休市，2026/01/02 開盤；2026/02/28 為週六，2026/02/27 週五開盤
        val holidays = setOf(
            LocalDate.of(2025, 12, 31),
            LocalDate.of(2026, 1, 1),
        )
        val calendar = HolidayTradingCalendar(holidays)

        val nextPolicySchedule = RecurringSchedule(
            id = 1L,
            scheduleType = RecurringScheduleType.STOCK_DCA,
            targetId = 1L,
            stockSymbol = "0050",
            amount = BigDecimal("5000"),
            frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
            daysSpec = "31",
            holidayPolicy = RecurringHolidayPolicy.NEXT_TRADING_DAY,
            startDate = LocalDate.of(2025, 12, 1),
        )

        val dueNext = calculator.expandDueDates(
            schedule = nextPolicySchedule,
            fromDate = LocalDate.of(2025, 12, 1),
            today = LocalDate.of(2026, 4, 30),
            calendar = calendar,
        )

        // 2025/12/31 -> 跨年至 2026/01/02（週五開盤）；2026/01/31（週六）-> 2026/02/02；
        // 2026/02/28（非閏年 clamp 至 28 日且週六）-> 2026/03/02；2026/03/31（週二）-> 2026/03/31；
        // 2026/04/30（4月小月 clamp 至 30 日，週四）-> 2026/04/30
        assertEquals(
            listOf(
                LocalDate.of(2025, 12, 31) to LocalDate.of(2026, 1, 2),
                LocalDate.of(2026, 1, 31) to LocalDate.of(2026, 2, 2),
                LocalDate.of(2026, 2, 28) to LocalDate.of(2026, 3, 2),
                LocalDate.of(2026, 3, 31) to LocalDate.of(2026, 3, 31),
                LocalDate.of(2026, 4, 30) to LocalDate.of(2026, 4, 30),
            ),
            dueNext.map { it.dueDate to it.scheduledFor },
        )
        assertTrue(dueNext.all { it.calendarConfirmed })

        // 閏年 2024/02 應 clamp 至 2024/02/29，遇到國定假日 2/28 不影響 2/29 週四；
        // 若採 PREVIOUS_TRADING_DAY 搭配 2026/01/01 當月 1 日遇休市則退至跨年 2025/12/30
        val prevPolicySchedule = nextPolicySchedule.copy(
            daysSpec = "1",
            holidayPolicy = RecurringHolidayPolicy.PREVIOUS_TRADING_DAY,
            startDate = LocalDate.of(2025, 12, 15),
        )
        val duePrev = calculator.expandDueDates(
            schedule = prevPolicySchedule,
            fromDate = LocalDate.of(2025, 12, 15),
            today = LocalDate.of(2026, 1, 10),
            calendar = calendar,
        )
        assertEquals(
            listOf(LocalDate.of(2026, 1, 1) to LocalDate.of(2025, 12, 30)),
            duePrev.map { it.dueDate to it.scheduledFor },
        )

        val leapFeb = calculator.expandDueDates(
            schedule = nextPolicySchedule.copy(startDate = LocalDate.of(2024, 2, 1)),
            fromDate = LocalDate.of(2024, 2, 1),
            today = LocalDate.of(2024, 2, 29),
            calendar = HolidayTradingCalendar(setOf(LocalDate.of(2024, 2, 28))),
        )
        assertEquals(listOf(LocalDate.of(2024, 2, 29)), leapFeb.map { it.dueDate })
    }

    @Test
    fun nextOccurrence_skipsProcessedPeriodsAndAppliesHolidays() {
        val calendar = HolidayTradingCalendar(setOf(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 16)))
        val schedule = RecurringSchedule(
            id = 1L,
            scheduleType = RecurringScheduleType.STOCK_DCA,
            targetId = 1L,
            stockSymbol = "0050",
            amount = BigDecimal("5000"),
            frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
            daysSpec = "16",
            startDate = LocalDate.of(2025, 12, 1),
            lastProcessedDate = LocalDate.of(2025, 12, 16),
        )
        fun next(schedule: RecurringSchedule, today: LocalDate) =
            calculator.nextOccurrence(schedule, today, calendar)?.let { it.dueDate to it.scheduledFor }

        // 1/16 休市順延至 1/19；1/17、1/18 查詢時應執行日已過，仍應顯示 1/19
        val moved = LocalDate.of(2026, 1, 16) to LocalDate.of(2026, 1, 19)
        assertEquals(moved, next(schedule, LocalDate.of(2025, 12, 17)))
        assertEquals(moved, next(schedule, LocalDate.of(2026, 1, 18)))
        // 當天處理完就看下一期
        val processed = schedule.copy(lastProcessedDate = LocalDate.of(2026, 1, 16))
        assertEquals(LocalDate.of(2026, 2, 16), next(processed, LocalDate.of(2026, 1, 19))?.second)
        // 尚未開始、已結束
        val future = schedule.copy(startDate = LocalDate.of(2026, 5, 20), lastProcessedDate = null)
        assertEquals(LocalDate.of(2026, 6, 16), next(future, LocalDate.of(2026, 1, 2))?.second)
        assertEquals(null, next(schedule.copy(endDate = LocalDate.of(2026, 1, 15)), LocalDate.of(2026, 1, 2)))
        // 每週一、三：週二查詢得週三
        val weekly = schedule.copy(frequencyType = RecurringFrequencyType.WEEKLY_DAYS, daysSpec = "MON,WED")
        assertEquals(LocalDate.of(2026, 1, 7), next(weekly, LocalDate.of(2026, 1, 6))?.second)
    }

    @Test
    fun expandDueDates_unconfirmedCalendarFallsBackToWeekdaysOnly() {
        val schedule = RecurringSchedule(
            id = 2L,
            scheduleType = RecurringScheduleType.STOCK_DCA,
            targetId = 1L,
            stockSymbol = "0050",
            amount = BigDecimal("3000"),
            frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
            daysSpec = "1,4,5",
            holidayPolicy = RecurringHolidayPolicy.NEXT_TRADING_DAY,
            startDate = LocalDate.of(2026, 4, 1),
        )

        // 2026/04/04 週六、2026/04/05 週日，WeekendOnlyTradingCalendar 應跳至 2026/04/06 並標記 calendarConfirmed = false
        val due = calculator.expandDueDates(
            schedule = schedule,
            fromDate = LocalDate.of(2026, 4, 1),
            today = LocalDate.of(2026, 4, 10),
            calendar = WeekendOnlyTradingCalendar,
        )

        assertEquals(3, due.size)
        assertTrue(due.none { it.calendarConfirmed })
        assertEquals(LocalDate.of(2026, 4, 1), due[0].scheduledFor)
        assertEquals(LocalDate.of(2026, 4, 6), due[1].scheduledFor)
        assertEquals(LocalDate.of(2026, 4, 6), due[2].scheduledFor)
    }

    @Test
    fun processor_processDue_isIdempotentForCreditAndDca() = runTest {
        val env = TestRecurringEnv()
        env.accountRepo.upsertAccount(
            Account(id = 1L, name = "主帳戶", initialCapital = BigDecimal("100000"), initialDate = LocalDate.of(2026, 1, 1)),
        )
        env.creditRepo.saveLoanWithTiers(
            loan = CreditLoan(
                id = 10L,
                name = "日常信貸",
                bank = "富邦",
                principal = BigDecimal("120000"),
                startDate = LocalDate.of(2026, 1, 5),
                termMonths = 12,
                paymentDay = 5,
                depositAccountId = 1L,
            ),
            tiers = listOf(CreditLoanRateTier(loanId = 10L, fromPeriod = 1, annualRate = BigDecimal("0.024"))),
        )
        env.recurringRepo.upsertSchedule(
            RecurringSchedule(
                id = 1L,
                scheduleType = RecurringScheduleType.CREDIT_LOAN_REPAYMENT,
                targetId = 10L,
                fundSource = CreditLoanFundSource.ACCOUNT_CASH,
                frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                daysSpec = "5",
                holidayPolicy = RecurringHolidayPolicy.CALENDAR_DAY,
                startDate = LocalDate.of(2026, 2, 5),
            ),
        )

        val today = LocalDate.of(2026, 3, 5)
        val firstRun = env.processor.processDue(today = today, isPostClose = false, nowMillis = 1000L)
        assertEquals(2, firstRun.createdOccurrences)
        assertEquals(2, firstRun.creditPaymentsCreated)
        assertEquals(2, env.creditRepo.getPaymentsByLoan(10L).size)
        assertEquals(2, env.notifications.creditNotices.size)
        // 還款與「過去的市值要重算」必須一起存檔，中途中斷才不會只留下還款
        assertEquals(listOf(LocalDate.of(2026, 2, 5) to true), env.dirtyMarks)

        val secondRun = env.processor.processDue(today = today, isPostClose = false, nowMillis = 2000L)
        assertEquals(0, secondRun.createdOccurrences)
        assertEquals(0, secondRun.creditPaymentsCreated)
        assertEquals(2, env.creditRepo.getPaymentsByLoan(10L).size)
        assertEquals(2, env.notifications.creditNotices.size)
    }

    @Test
    fun processor_creditRepaymentAfterPrepayment_keepsMonthlyPaymentUntilLoanIsRepaid() = runTest {
        val env = TestRecurringEnv()
        env.accountRepo.upsertAccount(
            Account(id = 1L, name = "主帳戶", initialCapital = BigDecimal("100000"), initialDate = LocalDate.of(2026, 1, 1)),
        )
        env.creditRepo.saveLoanWithTiers(
            loan = CreditLoan(
                id = 10L,
                name = "日常信貸",
                bank = "富邦",
                principal = BigDecimal("1200000"),
                startDate = LocalDate.of(2026, 1, 5),
                termMonths = 60,
                paymentDay = 5,
                depositAccountId = 1L,
            ),
            tiers = listOf(CreditLoanRateTier(loanId = 10L, fromPeriod = 1, annualRate = BigDecimal("0.03"))),
        )
        // 提前還本不屬於任何一期
        env.creditRepo.upsertPayment(
            CreditLoanPayment(
                loanId = 10L,
                paidDate = LocalDate.of(2026, 1, 20),
                principal = BigDecimal("600000"),
                interest = BigDecimal.ZERO,
            ),
        )
        env.recurringRepo.upsertSchedule(
            RecurringSchedule(
                id = 1L,
                scheduleType = RecurringScheduleType.CREDIT_LOAN_REPAYMENT,
                targetId = 10L,
                fundSource = CreditLoanFundSource.ACCOUNT_CASH,
                frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                daysSpec = "5",
                holidayPolicy = RecurringHolidayPolicy.CALENDAR_DAY,
                startDate = LocalDate.of(2026, 2, 5),
            ),
        )

        env.processor.processDue(today = LocalDate.of(2031, 1, 5), isPostClose = false)

        val allPayments = env.creditRepo.getPaymentsByLoan(10L)
        val payments = allPayments.filter { it.periodNo != null }.sortedBy { it.periodNo }
        // 第 1 期：600,000 在 1/20 還款前仍計息 15/31 個月
        assertEquals(0, BigDecimal("2226").compareTo(payments[0].interest))
        // 第 2 期依扣除第 1 期本金後的餘額計息
        val remaining = BigDecimal("600000").subtract(payments[0].principal)
        val expectedInterest = remaining.multiply(BigDecimal("0.0025")).setScale(0, RoundingMode.HALF_UP)
        assertEquals(0, expectedInterest.compareTo(payments[1].interest))

        // 每月扣款維持原月付金，最後一筆只還剩餘本金，之後不再扣款
        assertTrue(payments.dropLast(1).all { it.totalCashOutflow.compareTo(BigDecimal("21562")) == 0 })
        assertTrue(payments.last().totalCashOutflow < BigDecimal("21562"))
        assertEquals(0, BigDecimal("1200000").compareTo(allPayments.sumOf { it.principal }))
        assertEquals(29, payments.size)
        val statuses = env.recurringRepo.getAllOccurrences().sortedBy { it.dueDate }.map { it.status }
        assertEquals(
            List(29) { RecurringOccurrenceStatus.DONE } + List(31) { RecurringOccurrenceStatus.SKIPPED },
            statuses,
        )
    }

    @Test
    fun processor_overdueCreditRepayment_isSkippedWhenLoanWasPaidOffLater() = runTest {
        val env = TestRecurringEnv()
        env.creditRepo.saveLoanWithTiers(
            loan = CreditLoan(
                id = 10L,
                name = "日常信貸",
                bank = "富邦",
                principal = BigDecimal("120000"),
                startDate = LocalDate.of(2026, 1, 5),
                termMonths = 12,
                paymentDay = 5,
            ),
            tiers = listOf(CreditLoanRateTier(loanId = 10L, fromPeriod = 1, annualRate = BigDecimal("0.024"))),
        )
        env.creditRepo.upsertPayment(
            CreditLoanPayment(loanId = 10L, paidDate = LocalDate.of(2026, 2, 20), principal = BigDecimal("120000")),
        )
        env.recurringRepo.upsertSchedule(
            RecurringSchedule(
                id = 1L,
                scheduleType = RecurringScheduleType.CREDIT_LOAN_REPAYMENT,
                targetId = 10L,
                fundSource = CreditLoanFundSource.EXTERNAL_FUNDS,
                frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                daysSpec = "5",
                holidayPolicy = RecurringHolidayPolicy.CALENDAR_DAY,
                startDate = LocalDate.of(2026, 2, 5),
            ),
        )

        // 2/5 到期時 App 沒有執行，2/25 才補處理，期間已全部結清
        val summary = env.processor.processDue(today = LocalDate.of(2026, 2, 25), isPostClose = false)

        assertEquals(0, summary.creditPaymentsCreated)
        assertEquals(1, env.creditRepo.getPaymentsByLoan(10L).size)
        assertEquals(
            RecurringOccurrenceStatus.SKIPPED,
            env.recurringRepo.getOccurrence(1L, LocalDate.of(2026, 2, 5))?.status,
        )
    }

    /** 每月 5 日還款的排程；信貸自 2026-01-05 起、每月 5 日應繳 */
    private suspend fun monthlyRepaymentEnv(schedule: (RecurringSchedule) -> RecurringSchedule = { it }): TestRecurringEnv {
        val env = TestRecurringEnv(holidays = emptySet())
        env.creditRepo.saveLoanWithTiers(
            loan = CreditLoan(
                id = 10L,
                name = "信貸",
                bank = "富邦",
                principal = BigDecimal("1200000"),
                startDate = LocalDate.of(2026, 1, 5),
                termMonths = 60,
                paymentDay = 5,
            ),
            tiers = listOf(CreditLoanRateTier(loanId = 10L, fromPeriod = 1, annualRate = BigDecimal("0.03"))),
        )
        env.recurringRepo.upsertSchedule(
            schedule(
                RecurringSchedule(
                    id = 1L,
                    scheduleType = RecurringScheduleType.CREDIT_LOAN_REPAYMENT,
                    targetId = 10L,
                    frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                    daysSpec = "5",
                    startDate = LocalDate.of(2026, 2, 5),
                ),
            ),
        )
        return env
    }

    @Test
    fun reEnabledSchedule_doesNotBackfillPeriodsMissedWhilePaused() = runTest {
        val env = monthlyRepaymentEnv()
        env.processor.processDue(today = LocalDate.of(2026, 3, 5))
        env.processor.setScheduleEnabled(1L, isEnabled = false, today = LocalDate.of(2026, 3, 10))
        env.processor.processDue(today = LocalDate.of(2026, 6, 10))
        assertEquals(2, env.creditRepo.getPaymentsByLoan(10L).size)

        env.processor.setScheduleEnabled(1L, isEnabled = true, today = LocalDate.of(2026, 6, 10))
        env.processor.processDue(today = LocalDate.of(2026, 6, 10))
        assertEquals(2, env.creditRepo.getPaymentsByLoan(10L).size)
        env.processor.processDue(today = LocalDate.of(2026, 7, 6))
        assertEquals(
            listOf(LocalDate.of(2026, 2, 5), LocalDate.of(2026, 3, 5), LocalDate.of(2026, 7, 6)),
            env.creditRepo.getPaymentsByLoan(10L).map { it.paidDate }.sorted(),
        )
    }

    @Test
    fun reEnabledSchedule_stillRunsPeriodPostponedToToday() = runTest {
        // 2026-07-05 是週日，順延到 07-06
        val env = monthlyRepaymentEnv { it.copy(isEnabled = false) }
        val monday = LocalDate.of(2026, 7, 6)
        env.processor.setScheduleEnabled(1L, isEnabled = true, today = monday)
        env.processor.processDue(today = monday)
        assertEquals(listOf(monday), env.creditRepo.getPaymentsByLoan(10L).map { it.paidDate })
    }

    @Test
    fun removingExpiredEndDate_doesNotBackfill_butOfflineCatchUpStillWorks() = runTest {
        val env = monthlyRepaymentEnv { it.copy(endDate = LocalDate.of(2026, 3, 31)) }
        val today = LocalDate.of(2026, 6, 10)
        // App 一直沒開：啟用中的排程仍要補處理
        env.processor.processDue(today = today)
        assertEquals(2, env.creditRepo.getPaymentsByLoan(10L).size)

        env.processor.saveSchedule(env.recurringRepo.getScheduleById(1L)!!.copy(endDate = null), today)
        env.processor.processDue(today = today)
        assertEquals(2, env.creditRepo.getPaymentsByLoan(10L).size)
    }

    @Test
    fun creditRepayment_prepaymentBetweenDueDateAndPostponedDebit_keepsFullInterest() = runTest {
        // 2026-04-05 是週日，扣款順延到 04-06；同日有提前還本
        val env = monthlyRepaymentEnv()
        env.processor.processDue(today = LocalDate.of(2026, 3, 5))
        env.creditRepo.upsertPayment(
            CreditLoanPayment(loanId = 10L, paidDate = LocalDate.of(2026, 4, 6), principal = BigDecimal("600000")),
        )
        env.processor.processDue(today = LocalDate.of(2026, 4, 6))
        val repayment = env.creditRepo.getPaymentsByLoan(10L).single { it.periodNo == 3 }
        val scheduled = CreditLoanScheduleCalculator().generateSchedule(
            loan = env.creditRepo.getLoanById(10L)!!,
            rateTiers = env.creditRepo.getRateTiersByLoan(10L),
        )[2]
        assertEquals(scheduled.scheduledInterest, repayment.interest)
        assertTrue(repayment.interest > BigDecimal("2800"))
    }

    @Test
    fun autoDca_budgetBelowOneShare_isSkippedWithItsOwnNotice() = runTest {
        val today = LocalDate.of(2026, 4, 6)
        val env = autoDcaEnv(today)
        val schedule = env.recurringRepo.getAllSchedules().single()
        env.recurringRepo.upsertSchedule(schedule.copy(amount = BigDecimal("50"), shares = null))
        env.priceHistoryRepo.upsertCloses(
            listOf(HistoricalClose(symbol = "0050", date = today, close = BigDecimal("100"))),
        )
        val summary = env.processor.processDue(today = today, isPostClose = true)
        assertEquals(0, summary.dcaInsufficientCash)
        assertEquals(listOf("0050"), env.notifications.budgetNotices)
        assertEquals(RecurringOccurrenceStatus.SKIPPED, env.recurringRepo.getAllOccurrences().single().status)
    }

    @Test
    fun readMonthlyDays_acceptsCommonSeparatorsAndReportsUnreadableParts() {
        for (input in listOf("6,16,28", "28，6， 16", "6日、16日、28日", "6\u300016 28")) {
            val days = RecurringScheduleCalculator.readMonthlyDays(input)
            assertEquals(input, listOf(6, 16, 28), days.days)
            assertTrue(input, days.isValid)
        }
        val outOfRange = RecurringScheduleCalculator.readMonthlyDays("6,16,32")
        assertEquals(listOf("32"), outOfRange.invalidTokens)
        assertFalse(outOfRange.isValid)
        assertFalse(calculator.isValidDaysSpec(RecurringFrequencyType.MONTHLY_DAYS, "6,16,32"))
        assertFalse(RecurringScheduleCalculator.readMonthlyDays("，").isValid)
    }

    @Test
    fun skipPendingOccurrence_doesNotOverwriteFinishedPeriod() = runTest {
        val env = monthlyRepaymentEnv()
        val due = LocalDate.of(2026, 2, 5)
        env.processor.processDue(today = due)
        env.recurringRepo.skipPendingOccurrence(1L, due)
        assertEquals(RecurringOccurrenceStatus.DONE, env.recurringRepo.getOccurrence(1L, due)?.status)
    }

    @Test
    fun calculateDcaShares_respectsOddVsRegularMinFeeAndSmallBudgetReturnsZero() {
        val account = Account(
            id = 1L,
            name = "折扣戶",
            initialCapital = BigDecimal("500000"),
            initialDate = LocalDate.of(2026, 1, 1),
            feeDiscount = BigDecimal("0.6"),
            minFeeRegular = BigDecimal("20"),
            minFeeOddLot = BigDecimal("1"),
        )
        val price = BigDecimal("50")
        val tradeDate = LocalDate.of(2026, 4, 7)

        // 零股預算：10,000 元買 50 元，零股低消 1 元，手續費為 round(shares*50*0.001425*0.6) -> 約 8 元，應可買 199 股（9950+8=9958 <= 10000）
        val oddShares = calculator.calculateDcaShares(
            budget = BigDecimal("10000"),
            price = price,
            account = account,
            stockSymbol = "0050",
            feeRoundingMode = FeeRoundingMode.FLOOR,
            tradeDate = tradeDate,
            costCalculator = costCalculator,
        )
        assertEquals(0, BigDecimal("199").compareTo(oddShares))

        // 整股邊界：預算 50,025 元買 50 元 -> 1000 股原手續費 50000*0.001425*0.6=42 元（總交割 50042 > 50025）；
        // 999 股為零股適用 minFeeOddLot = 1 元，49950+42=49992 <= 50025，不應錯誤套用整股低消
        val nearLotShares = calculator.calculateDcaShares(
            budget = BigDecimal("50025"),
            price = price,
            account = account.copy(minFeeRegular = BigDecimal("50")),
            stockSymbol = "0050",
            feeRoundingMode = FeeRoundingMode.FLOOR,
            tradeDate = tradeDate,
            costCalculator = costCalculator,
        )
        assertEquals(0, BigDecimal("999").compareTo(nearLotShares))

        // 預算足夠整股含整股低消：50,050 元買 50 元（minFeeRegular=50），總 50050 <= 50050 -> 剛好 1000 股
        val exactLotShares = calculator.calculateDcaShares(
            budget = BigDecimal("50050"),
            price = price,
            account = account.copy(minFeeRegular = BigDecimal("50")),
            stockSymbol = "0050",
            feeRoundingMode = FeeRoundingMode.FLOOR,
            tradeDate = tradeDate,
            costCalculator = costCalculator,
        )
        assertEquals(0, BigDecimal("1000").compareTo(exactLotShares))

        // 預算不足 1 股含最低手續費（50 元股價 + 1 元零股低消 = 51 元；給 50 元）-> 回傳 0
        val tooSmallShares = calculator.calculateDcaShares(
            budget = BigDecimal("50"),
            price = price,
            account = account,
            stockSymbol = "0050",
            feeRoundingMode = FeeRoundingMode.FLOOR,
            tradeDate = tradeDate,
            costCalculator = costCalculator,
        )
        assertEquals(0, BigDecimal.ZERO.compareTo(tooSmallShares))
    }

    @Test
    fun processor_oneFailingSchedule_doesNotBlockOthersAndIsRetried() = runTest {
        val today = LocalDate.of(2026, 4, 6)
        var isBroken = true
        val env = TestRecurringEnv(
            wrapPriceHistory = { repo ->
                object : StockPriceHistoryRepository by repo {
                    override suspend fun getCloses(symbols: Collection<String>, from: LocalDate, to: LocalDate) =
                        if (isBroken && "0050" in symbols) error("讀取股價失敗") else repo.getCloses(symbols, from, to)
                }
            },
        )
        env.accountRepo.upsertAccount(
            Account(id = 1L, name = "交割戶", initialCapital = BigDecimal("100000"), initialDate = LocalDate.of(2026, 1, 1)),
        )
        listOf("0050", "006208").forEachIndexed { index, symbol ->
            env.priceHistoryRepo.upsertCloses(listOf(HistoricalClose(symbol, today, BigDecimal("100"))))
            env.recurringRepo.upsertSchedule(
                RecurringSchedule(
                    id = index + 1L,
                    scheduleType = RecurringScheduleType.STOCK_DCA,
                    targetId = 1L,
                    stockSymbol = symbol,
                    shares = BigDecimal("50"),
                    frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                    daysSpec = "6",
                    holidayPolicy = RecurringHolidayPolicy.CALENDAR_DAY,
                    executionMode = RecurringExecutionMode.AUTO_EXECUTE,
                    startDate = LocalDate.of(2026, 4, 1),
                ),
            )
        }
        fun boughtSymbols() = env.store.transactions.values.map { it.stockSymbol }

        // 第一筆讀不到股價，第二筆仍要買進；錯誤要回報，背景工作才會重試
        val error = runCatching { env.processor.processDue(today = today, isPostClose = true) }.exceptionOrNull()
        assertEquals("讀取股價失敗", error?.message)
        assertEquals(listOf("006208"), boughtSymbols())

        // 重試只補第一筆，不重複買進第二筆
        isBroken = false
        val retried = env.processor.processDue(today = today, isPostClose = true)
        assertEquals(1, retried.dcaAutoExecuted)
        assertEquals(listOf("006208", "0050"), boughtSymbols())
    }

    @Test
    fun processor_autoExecuteDca_handlesPreCloseInsufficientCashAndSuccess() = runTest {
        val today = LocalDate.of(2026, 4, 6)
        val env = TestRecurringEnv(holidays = emptySet())
        env.accountRepo.upsertAccount(
            Account(id = 1L, name = "交割戶", initialCapital = BigDecimal("1000"), initialDate = LocalDate.of(2026, 1, 1)),
        )
        env.priceHistoryRepo.upsertCloses(
            listOf(HistoricalClose(symbol = "0050", date = today, close = BigDecimal("100"))),
        )
        env.recurringRepo.upsertSchedule(
            RecurringSchedule(
                id = 5L,
                scheduleType = RecurringScheduleType.STOCK_DCA,
                targetId = 1L,
                stockSymbol = "0050",
                shares = BigDecimal("50"), // 需要 ~5,007 元，帳戶僅 1,000 元
                frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                daysSpec = "6",
                holidayPolicy = RecurringHolidayPolicy.CALENDAR_DAY,
                executionMode = RecurringExecutionMode.AUTO_EXECUTE,
                startDate = LocalDate.of(2026, 4, 1),
            ),
        )

        // 1. App 啟動 (isPostClose = false) 只建立 PENDING，不自動下單
        val preClose = env.processor.processDue(today = today, isPostClose = false)
        assertEquals(1, preClose.createdOccurrences)
        assertEquals(0, preClose.dcaAutoExecuted)
        assertEquals(0, env.store.transactions.size)
        assertEquals(RecurringOccurrenceStatus.PENDING, env.recurringRepo.getOccurrence(5L, today)?.status)

        // 2. 收盤同步後 (isPostClose = true) 現金不足 -> INSUFFICIENT_CASH + 通知 + 不寫交易
        val insufficient = env.processor.processDue(today = today, isPostClose = true)
        assertEquals(1, insufficient.dcaInsufficientCash)
        assertEquals(0, env.store.transactions.size)
        assertEquals(RecurringOccurrenceStatus.INSUFFICIENT_CASH, env.recurringRepo.getOccurrence(5L, today)?.status)
        assertEquals(1, env.notifications.dcaInsufficientNotices.size)

        // 3. 補入金並重設新排程至同日執行 -> 寫入 BUY_CASH、補快取報價、標記 DONE 與通知
        env.store.cashFlows[1L] = CashFlow(
            id = 1L,
            accountId = 1L,
            groupId = 1L,
            type = CashFlowType.ADD_CAPITAL,
            amount = BigDecimal("20000"),
            date = today,
        )
        env.recurringRepo.upsertSchedule(
            RecurringSchedule(
                id = 6L,
                scheduleType = RecurringScheduleType.STOCK_DCA,
                targetId = 1L,
                stockSymbol = "006208",
                amount = BigDecimal("5000"),
                frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                daysSpec = "6",
                holidayPolicy = RecurringHolidayPolicy.CALENDAR_DAY,
                executionMode = RecurringExecutionMode.AUTO_EXECUTE,
                startDate = LocalDate.of(2026, 4, 1),
            ),
        )
        env.priceHistoryRepo.upsertCloses(
            listOf(HistoricalClose(symbol = "006208", date = today, close = BigDecimal("100"))),
        )

        val success = env.processor.processDue(today = today, isPostClose = true)
        assertEquals(1, success.dcaAutoExecuted)
        val occ6 = env.recurringRepo.getOccurrence(6L, today)
        assertEquals(RecurringOccurrenceStatus.DONE, occ6?.status)
        assertNotNull(occ6?.resultRefId)
        val tx = env.store.transactions[occ6?.resultRefId]
        assertNotNull(tx)
        assertEquals(TradeType.BUY_CASH, tx?.tradeType)
        assertEquals("006208", env.quoteRepo.getQuoteBySymbol("006208")?.symbol)
        assertEquals(1, env.notifications.dcaDoneNotices.size)
    }

    private suspend fun autoDcaEnv(today: LocalDate): TestRecurringEnv {
        val env = TestRecurringEnv(holidays = emptySet())
        env.accountRepo.upsertAccount(
            Account(id = 1L, name = "交割戶", initialCapital = BigDecimal("100000"), initialDate = LocalDate.of(2026, 1, 1)),
        )
        env.recurringRepo.upsertSchedule(
            RecurringSchedule(
                id = 5L,
                scheduleType = RecurringScheduleType.STOCK_DCA,
                targetId = 1L,
                stockSymbol = "0050",
                shares = BigDecimal("50"),
                frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                daysSpec = today.dayOfMonth.toString(),
                holidayPolicy = RecurringHolidayPolicy.NEXT_TRADING_DAY,
                executionMode = RecurringExecutionMode.AUTO_EXECUTE,
                startDate = today.withDayOfMonth(1),
            ),
        )
        return env
    }

    private fun quote0050(date: LocalDate, updatedAtHour: Int) = StockQuote(
        symbol = "0050",
        name = "元大台灣50",
        market = "TSE",
        lastPrice = BigDecimal("101"),
        previousClose = BigDecimal("100"),
        changeAmount = BigDecimal("1"),
        changePercent = BigDecimal("1"),
        updatedAtEpochMillis = LocalDate.of(2026, 4, 6).atTime(updatedAtHour, 0)
            .atZone(ZoneId.of("Asia/Taipei")).toInstant().toEpochMilli(),
        quoteDate = date,
    )

    @Test
    fun autoDca_onUnscheduledClosure_staysPendingInsteadOfUsingOlderPrice() = runTest {
        // 臨時休市：官方資料仍停在 4/2，當日晚間重新下載後寫入時間雖新、行情日期仍舊
        val today = LocalDate.of(2026, 4, 6)
        val lastTradingDay = LocalDate.of(2026, 4, 2)
        val env = autoDcaEnv(today)
        env.priceHistoryRepo.upsertCloses(
            listOf(HistoricalClose(symbol = "0050", date = lastTradingDay, close = BigDecimal("100"))),
        )
        env.quoteRepo.upsertQuotes(listOf(quote0050(date = lastTradingDay, updatedAtHour = 18)))

        val result = env.processor.processDue(today = today, isPostClose = true)

        assertEquals(0, result.dcaAutoExecuted)
        assertTrue(env.store.transactions.isEmpty())
        assertEquals(RecurringOccurrenceStatus.PENDING, env.recurringRepo.getOccurrence(5L, today)?.status)
    }

    @Test
    fun autoDca_withoutOfficialPriceSource_staysPending() = runTest {
        // 興櫃或手動輸入：歷史表中的價格來自快取，不是官方收盤價
        val today = LocalDate.of(2026, 4, 6)
        val env = autoDcaEnv(today)
        env.quoteRepo.upsertQuotes(listOf(quote0050(date = today, updatedAtHour = 18).copy(quoteDate = null)))
        env.priceHistoryRepo.upsertCloses(listOf(HistoricalClose(symbol = "0050", date = today, close = BigDecimal("100"))))

        assertEquals(setOf("0050"), env.processor.getDueAutoDcaSymbols(today))
        assertTrue(env.processor.getDueAutoDcaSymbols(today.minusDays(1)).isEmpty())
        assertEquals(0, env.processor.processDue(today = today, isPostClose = true).dcaAutoExecuted)
        assertEquals(RecurringOccurrenceStatus.PENDING, env.recurringRepo.getOccurrence(5L, today)?.status)
    }

    @Test
    fun autoDca_acceptsClosingQuoteButNotIntradayQuoteOfThatDay() = runTest {
        val today = LocalDate.of(2026, 4, 6)
        val env = autoDcaEnv(today)

        env.quoteRepo.upsertQuotes(listOf(quote0050(date = today, updatedAtHour = 10)))
        assertEquals(0, env.processor.processDue(today = today, isPostClose = true).dcaAutoExecuted)
        assertTrue(env.store.transactions.isEmpty())

        // 13:30–14:15 仍可能是盤中來源的委買價
        env.quoteRepo.upsertQuotes(listOf(quote0050(date = today, updatedAtHour = 14)))
        assertEquals(0, env.processor.processDue(today = today, isPostClose = true).dcaAutoExecuted)

        env.quoteRepo.upsertQuotes(listOf(quote0050(date = today, updatedAtHour = 15)))
        assertEquals(1, env.processor.processDue(today = today, isPostClose = true).dcaAutoExecuted)
        val tx = env.store.transactions.values.single()
        assertEquals(today, tx.date)
        assertEquals(0, BigDecimal("101").compareTo(tx.price))
    }

    @Test
    fun tradeDraft_rejectsDayTradeShortSell() {
        try {
            LedgerDraft.TradeDraft(
                stockSymbol = "2330",
                tradeType = TradeType.DAY_TRADE_SHORT_SELL,
            )
            fail("Expected IllegalArgumentException for DAY_TRADE_SHORT_SELL")
        } catch (expected: IllegalArgumentException) {
            assertFalse(expected.message.isNullOrBlank())
        }
    }

    private class RecordingNotifier : RecurringNotificationDispatcher {
        val creditNotices = mutableListOf<String>()
        val dcaInsufficientNotices = mutableListOf<String>()
        val dcaDoneNotices = mutableListOf<String>()
        val budgetNotices = mutableListOf<String>()

        override fun notifyCreditPaymentCreated(
            scheduleId: Long,
            dueDate: LocalDate,
            loanName: String,
            principal: BigDecimal,
            interest: BigDecimal,
        ) {
            creditNotices += "$loanName@$dueDate"
        }

        override fun notifyDcaInsufficientCash(
            scheduleId: Long,
            dueDate: LocalDate,
            accountName: String,
            stockSymbol: String,
            requiredAmount: BigDecimal,
            availableCash: BigDecimal,
        ) {
            dcaInsufficientNotices += "$accountName:$stockSymbol"
        }

        override fun notifyDcaBudgetTooSmall(
            scheduleId: Long,
            dueDate: LocalDate,
            accountName: String,
            stockSymbol: String,
            budget: BigDecimal,
            price: BigDecimal,
        ) {
            budgetNotices += stockSymbol
        }

        override fun notifyDcaExecuted(
            scheduleId: Long,
            dueDate: LocalDate,
            accountName: String,
            stockSymbol: String,
            shares: BigDecimal,
            price: BigDecimal,
        ) {
            dcaDoneNotices += "$accountName:$stockSymbol:$shares"
        }
    }

    private class TestRecurringEnv(
        holidays: Set<LocalDate> = emptySet(),
        wrapPriceHistory: (StockPriceHistoryRepository) -> StockPriceHistoryRepository = { it },
    ) {
        val store = InMemoryLedgerStore()

        /** 標記過去市值要重算的日期，以及當時是否還在寫入帳務的交易內 */
        val dirtyMarks = mutableListOf<Pair<LocalDate, Boolean>>()
        val txRunner = FakeDatabaseTransactionRunner(store)
        val accountRepo = FakeAccountRepository(store)
        val cashFlowRepo = FakeCashFlowRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val dividendRepo = FakeDividendRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val pledgeRepo = FakePledgeRepository(store)
        val creditRepo = FakeCreditLoanRepository()
        val recurringRepo = FakeRecurringScheduleRepository()
        val priceHistoryRepo = FakeStockPriceHistoryRepository()
        val quoteRepo = FakeStockQuoteRepository()
        val prefsRepo = FakeUserPreferencesRepository()
        val bundleRepo = FakeMarketBundleRepository(holidays)
        val notifications = RecordingNotifier()

        val costCalculator = CalculateTradeCostUseCase()
        val splitUseCase = ApplyStockSplitUseCase()
        val metricsUseCase = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            dividendRepository = dividendRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            applyStockSplitUseCase = splitUseCase,
            calculateTradeCostUseCase = costCalculator,
            pledgeRepository = pledgeRepo,
            creditLoanRepository = creditRepo,
        )
        val executeTradeUseCase = ExecuteTradeUseCase(
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            pledgeRepository = pledgeRepo,
            transactionRunner = txRunner,
            calculateTradeCostUseCase = costCalculator,
            applyStockSplitUseCase = splitUseCase,
        )

        val processor = RecurringScheduleProcessor(
            recurringScheduleRepository = recurringRepo,
            creditLoanRepository = creditRepo,
            accountRepository = accountRepo,
            marketBundleRepository = bundleRepo,
            stockPriceHistoryRepository = wrapPriceHistory(priceHistoryRepo),
            stockQuoteRepository = quoteRepo,
            userPreferencesRepository = prefsRepo,
            scheduleCalculator = RecurringScheduleCalculator(),
            creditScheduleCalculator = CreditLoanScheduleCalculator(),
            calculateAccountMetricsUseCase = metricsUseCase,
            calculateTradeCostUseCase = costCalculator,
            executeTradeUseCase = executeTradeUseCase,
            ensureStockQuoteCachedUseCase = EnsureStockQuoteCachedUseCase(quoteRepo),
            transactionRunner = txRunner,
            snapshotInvalidator = object : SnapshotInvalidator by NoOpSnapshotInvalidator {
                override suspend fun markDirty(fromDate: LocalDate) {
                    dirtyMarks += fromDate to store.isInTransaction
                }
            },
            notificationDispatcher = notifications,
        )
    }
}
