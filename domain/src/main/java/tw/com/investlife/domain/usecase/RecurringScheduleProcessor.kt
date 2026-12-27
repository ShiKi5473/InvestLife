package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanStatus
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.RecurringExecutionMode
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.TradingCalendar
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CreditLoanRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.NoOpRecurringNotificationDispatcher
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.NoOpSnapshotRebuildScheduler
import tw.com.investlife.domain.repository.RecurringNotificationDispatcher
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotRebuildScheduler
import tw.com.investlife.domain.repository.StockPriceHistoryRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.util.runSuspendCatching
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
data class RecurringProcessSummary(
    val createdOccurrences: Int = 0,
    val creditPaymentsCreated: Int = 0,
    val dcaAutoExecuted: Int = 0,
    val dcaInsufficientCash: Int = 0,
)

/**
 * 共用定期排程執行引擎（信貸自動還款 + 股票定期定額）。
 *
 * - 使用 [processMutex] 防止 App 啟動與背景同步同時重入。
 * - 每條排程獨立包在一個 [DatabaseTransactionRunner] 交易中，搭配 `INSERT OR IGNORE` 主鍵 `(scheduleId, dueDate)` 確保冪等。
 * - `AUTO_EXECUTE` 定期定額僅在盤後同步／資料包同步成功後（`isPostClose == true`）以收盤價檢查帳戶現金並下單。
 * - 執行日當天沒有收盤價（臨時休市、資料未更新）時不下單，保留待確認由使用者決定。
 */
@Singleton
class RecurringScheduleProcessor @Inject constructor(
    private val recurringScheduleRepository: RecurringScheduleRepository,
    private val creditLoanRepository: CreditLoanRepository,
    private val accountRepository: AccountRepository,
    private val marketBundleRepository: MarketBundleRepository,
    private val stockPriceHistoryRepository: StockPriceHistoryRepository,
    private val stockQuoteRepository: StockQuoteRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val scheduleCalculator: RecurringScheduleCalculator,
    private val creditScheduleCalculator: CreditLoanScheduleCalculator,
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    private val calculateTradeCostUseCase: CalculateTradeCostUseCase,
    private val executeTradeUseCase: ExecuteTradeUseCase,
    private val ensureStockQuoteCachedUseCase: EnsureStockQuoteCachedUseCase,
    private val transactionRunner: DatabaseTransactionRunner,
    private val snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
    private val snapshotRebuildScheduler: SnapshotRebuildScheduler = NoOpSnapshotRebuildScheduler,
    private val notificationDispatcher: RecurringNotificationDispatcher = NoOpRecurringNotificationDispatcher,
) {
    private val processMutex = Mutex()

    /** 截至 [today] 應自動買進的標的；尚未持有時，收盤同步也必須取得它們的當日收盤價 */
    suspend fun getDueAutoDcaSymbols(today: LocalDate): Set<String> {
        val calendar = marketBundleRepository.loadTradingCalendar()
        return recurringScheduleRepository.getEnabledSchedules()
            .filter {
                it.scheduleType == RecurringScheduleType.STOCK_DCA &&
                    it.executionMode == RecurringExecutionMode.AUTO_EXECUTE
            }
            .filter { schedule ->
                recurringScheduleRepository.getPendingOccurrencesForScheduleUpTo(schedule.id, today).isNotEmpty() ||
                    scheduleCalculator.expandDueDates(
                        schedule = schedule,
                        fromDate = schedule.lastProcessedDate?.plusDays(1) ?: schedule.startDate,
                        today = today,
                        calendar = calendar,
                    ).isNotEmpty()
            }
            .mapNotNull { it.stockSymbol?.trim()?.uppercase()?.takeIf(String::isNotEmpty) }
            .toSet()
    }

    suspend fun processDue(
        today: LocalDate = LocalDate.now(TAIPEI_ZONE),
        isPostClose: Boolean = false,
        nowMillis: Long = System.currentTimeMillis(),
    ): RecurringProcessSummary = processMutex.withLock {
        val enabledSchedules = recurringScheduleRepository.getEnabledSchedules()
        if (enabledSchedules.isEmpty()) return@withLock RecurringProcessSummary()

        val calendar = marketBundleRepository.loadTradingCalendar()
        val prefs = userPreferencesRepository.getSnapshot()

        val summaries = mutableListOf<RecurringProcessSummary>()
        var firstFailure: Throwable? = null
        for (schedule in enabledSchedules) {
            // 一筆排程出錯不影響其他排程；全部處理完再回報，讓背景工作稍後重試
            runSuspendCatching { processSchedule(schedule, today, isPostClose, nowMillis, calendar, prefs.feeRoundingMode) }
                .onSuccess(summaries::add)
                .onFailure { if (firstFailure == null) firstFailure = it }
        }
        firstFailure?.let { throw it }

        RecurringProcessSummary(
            createdOccurrences = summaries.sumOf { it.createdOccurrences },
            creditPaymentsCreated = summaries.sumOf { it.creditPaymentsCreated },
            dcaAutoExecuted = summaries.sumOf { it.dcaAutoExecuted },
            dcaInsufficientCash = summaries.sumOf { it.dcaInsufficientCash },
        )
    }

    private suspend fun processSchedule(
        schedule: RecurringSchedule,
        today: LocalDate,
        isPostClose: Boolean,
        nowMillis: Long,
        calendar: TradingCalendar,
        feeRoundingMode: FeeRoundingMode,
    ): RecurringProcessSummary {
        var createdOccurrences = 0
        var creditPaymentsCreated = 0
        var dcaAutoExecuted = 0
        var dcaInsufficientCash = 0

        val fromDate = schedule.lastProcessedDate?.plusDays(1) ?: schedule.startDate
        val dueInstances = scheduleCalculator.expandDueDates(
            schedule = schedule,
            fromDate = fromDate,
            today = today,
            calendar = calendar,
        )

        val notifications = mutableListOf<() -> Unit>()
        var earliestDirtyDate: LocalDate? = null

        transactionRunner {
            // 讀取清單後，使用者可能已刪除帳戶或信貸而連帶刪除此排程
            if (recurringScheduleRepository.getScheduleById(schedule.id) == null) return@transactionRunner

            for (due in dueInstances) {
                val inserted = recurringScheduleRepository.insertOccurrenceIgnore(
                    RecurringOccurrence(
                        scheduleId = schedule.id,
                        dueDate = due.dueDate,
                        scheduledFor = due.scheduledFor,
                        status = RecurringOccurrenceStatus.PENDING,
                        resultRefId = null,
                        calendarConfirmed = due.calendarConfirmed,
                        createdAt = nowMillis,
                    ),
                )
                if (!inserted) continue
                createdOccurrences++

                if (schedule.scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT) {
                    val outcome = processCreditLoanRepaymentOccurrence(
                        schedule = schedule,
                        dueDate = due.dueDate,
                        scheduledFor = due.scheduledFor,
                    )
                    if (outcome.createdPayment) {
                        creditPaymentsCreated++
                        outcome.dirtyDate?.let { d ->
                            earliestDirtyDate = earliestDirtyDate?.let { minOf(it, d) } ?: d
                        }
                        outcome.notification?.let(notifications::add)
                    }
                }
            }

            if (schedule.scheduleType == RecurringScheduleType.STOCK_DCA &&
                schedule.executionMode == RecurringExecutionMode.AUTO_EXECUTE &&
                isPostClose
            ) {
                val pendingAuto = recurringScheduleRepository.getPendingOccurrencesForScheduleUpTo(
                    scheduleId = schedule.id,
                    today = today,
                )
                for (occ in pendingAuto) {
                    when (
                        val dcaOutcome = processAutoStockDcaOccurrence(
                            schedule = schedule,
                            occurrence = occ,
                            prefsFeeRounding = feeRoundingMode,
                        )
                    ) {
                        is AutoDcaResult.Executed -> {
                            dcaAutoExecuted++
                            notifications += dcaOutcome.notification
                        }
                        is AutoDcaResult.InsufficientCash -> {
                            dcaInsufficientCash++
                            notifications += dcaOutcome.notification
                        }
                        is AutoDcaResult.BudgetTooSmall -> notifications += dcaOutcome.notification
                        AutoDcaResult.DeferredNoPrice, AutoDcaResult.Failed -> Unit
                    }
                }
            }

            val maxDue = dueInstances.maxOfOrNull { it.dueDate }
            if (maxDue != null && (schedule.lastProcessedDate == null || maxDue.isAfter(schedule.lastProcessedDate))) {
                recurringScheduleRepository.updateLastProcessedDate(schedule.id, maxDue)
            }
        }

        earliestDirtyDate?.let { dirtyDate ->
            snapshotInvalidator.markDirty(dirtyDate)
            snapshotRebuildScheduler.scheduleDebounced()
        }
        notifications.forEach { dispatch -> dispatch() }

        return RecurringProcessSummary(
            createdOccurrences = createdOccurrences,
            creditPaymentsCreated = creditPaymentsCreated,
            dcaAutoExecuted = dcaAutoExecuted,
            dcaInsufficientCash = dcaInsufficientCash,
        )
    }

    /**
     * 儲存排程。由停用轉為啟用、或延長已過期的結束日期時，不補登停止期間的各期：
     * 那段期間的扣款使用者可能已自行記帳，補登會重複。
     */
    suspend fun saveSchedule(schedule: RecurringSchedule, today: LocalDate = LocalDate.now(TAIPEI_ZONE)): Long =
        processMutex.withLock {
            val existing = recurringScheduleRepository.getScheduleById(schedule.id)
            val isResumed = existing != null && schedule.isEnabled &&
                (!existing.isEnabled || existing.endDate?.isBefore(today) == true)
            val lastProcessedDate = existing?.lastProcessedDate ?: schedule.lastProcessedDate
            recurringScheduleRepository.upsertSchedule(
                schedule.copy(
                    lastProcessedDate = if (isResumed) {
                        lastDueDateBefore(today, schedule, lastProcessedDate) ?: lastProcessedDate
                    } else {
                        lastProcessedDate
                    },
                ),
            )
        }

    suspend fun setScheduleEnabled(
        scheduleId: Long,
        isEnabled: Boolean,
        today: LocalDate = LocalDate.now(TAIPEI_ZONE),
    ) {
        val schedule = recurringScheduleRepository.getScheduleById(scheduleId) ?: return
        saveSchedule(schedule.copy(isEnabled = isEnabled), today)
    }

    /** 執行日早於 [today] 的最後一期；應扣款日遇休市順延到今天的期別仍要執行 */
    private suspend fun lastDueDateBefore(
        today: LocalDate,
        schedule: RecurringSchedule,
        lastProcessedDate: LocalDate?,
    ): LocalDate? = scheduleCalculator.expandDueDates(
        schedule = schedule,
        fromDate = lastProcessedDate?.plusDays(1) ?: schedule.startDate,
        today = today.minusDays(1),
        calendar = marketBundleRepository.loadTradingCalendar(),
    ).maxOfOrNull { it.dueDate }

    private suspend fun processCreditLoanRepaymentOccurrence(
        schedule: RecurringSchedule,
        dueDate: LocalDate,
        scheduledFor: LocalDate,
    ): CreditRepayOutcome {
        val loan = creditLoanRepository.getLoanById(schedule.targetId)
        if (loan == null || loan.status != CreditLoanStatus.ACTIVE) {
            recurringScheduleRepository.updateOccurrenceStatus(
                schedule.id,
                dueDate,
                RecurringOccurrenceStatus.SKIPPED,
            )
            return CreditRepayOutcome()
        }
        if (schedule.fundSource == CreditLoanFundSource.ACCOUNT_CASH && loan.depositAccountId == null) {
            recurringScheduleRepository.updateOccurrenceStatus(
                schedule.id,
                dueDate,
                RecurringOccurrenceStatus.FAILED,
            )
            return CreditRepayOutcome()
        }
        val existingPayments = creditLoanRepository.getPaymentsByLoan(loan.id)
        val outstanding = LiabilityMath.creditLoanOutstanding(
            loans = listOf(loan),
            payments = existingPayments,
            asOfDate = scheduledFor,
        )
        // 補處理逾期的期別時，貸款可能已在較晚的日期結清
        val unpaidPrincipal = LiabilityMath.creditLoanOutstanding(loans = listOf(loan), payments = existingPayments)
        if (outstanding.signum() <= 0 || unpaidPrincipal.signum() <= 0) {
            recurringScheduleRepository.updateOccurrenceStatus(
                schedule.id,
                dueDate,
                RecurringOccurrenceStatus.SKIPPED,
            )
            return CreditRepayOutcome()
        }

        val rateTiers = creditLoanRepository.getRateTiersByLoan(loan.id)
        val fullSchedule = creditScheduleCalculator.generateSchedule(loan, rateTiers)
        val matchedPeriod = creditScheduleCalculator.nextPayablePeriod(
            loan = loan,
            schedule = fullSchedule,
            payments = existingPayments,
            paymentDate = scheduledFor,
        )

        val principalToPay = (matchedPeriod?.scheduledPrincipal ?: BigDecimal.ZERO)
            .coerceAtMost(outstanding)
        val interestToPay = matchedPeriod?.scheduledInterest ?: BigDecimal.ZERO

        val paymentId = creditLoanRepository.upsertPayment(
            CreditLoanPayment(
                loanId = loan.id,
                periodNo = matchedPeriod?.periodNo,
                paidDate = scheduledFor,
                principal = principalToPay,
                interest = interestToPay,
                penalty = BigDecimal.ZERO,
                fee = BigDecimal.ZERO,
                fundSource = schedule.fundSource,
                note = schedule.note.ifBlank { "定期自動還款" },
            ),
        )
        recurringScheduleRepository.updateOccurrenceStatus(
            scheduleId = schedule.id,
            dueDate = dueDate,
            status = RecurringOccurrenceStatus.DONE,
            resultRefId = paymentId,
        )

        return CreditRepayOutcome(
            createdPayment = true,
            dirtyDate = scheduledFor.takeIf { loan.depositAccountId != null },
            notification = {
                notificationDispatcher.notifyCreditPaymentCreated(
                    scheduleId = schedule.id,
                    dueDate = dueDate,
                    loanName = loan.name,
                    principal = principalToPay,
                    interest = interestToPay,
                )
            },
        )
    }

    private suspend fun processAutoStockDcaOccurrence(
        schedule: RecurringSchedule,
        occurrence: RecurringOccurrence,
        prefsFeeRounding: FeeRoundingMode,
    ): AutoDcaResult {
        val account = accountRepository.getAccountById(schedule.targetId)
        val symbol = schedule.stockSymbol?.trim()?.uppercase().orEmpty()
        if (account == null || symbol.isEmpty()) {
            recurringScheduleRepository.updateOccurrenceStatus(
                schedule.id,
                occurrence.dueDate,
                RecurringOccurrenceStatus.FAILED,
            )
            return AutoDcaResult.Failed
        }

        val quote = stockQuoteRepository.getQuoteBySymbol(symbol)
        if (quote != null && quote.quoteDate == null) {
            // 興櫃或手動輸入的報價沒有官方收盤價可核對，留待使用者確認
            return AutoDcaResult.DeferredNoPrice
        }
        val closePrice = stockPriceHistoryRepository.getCloses(
            symbols = listOf(symbol),
            from = occurrence.scheduledFor,
            to = occurrence.scheduledFor,
        ).firstOrNull()?.close
            ?: quote?.closingPriceOn(occurrence.scheduledFor)

        if (closePrice == null || closePrice.signum() <= 0) {
            return AutoDcaResult.DeferredNoPrice
        }

        val targetShares = when {
            schedule.shares != null -> schedule.shares
            schedule.amount != null -> scheduleCalculator.calculateDcaShares(
                budget = schedule.amount,
                price = closePrice,
                account = account,
                stockSymbol = symbol,
                feeRoundingMode = prefsFeeRounding,
                tradeDate = occurrence.scheduledFor,
                costCalculator = calculateTradeCostUseCase,
            )
            else -> BigDecimal.ZERO
        }

        if (targetShares.signum() <= 0) {
            recurringScheduleRepository.updateOccurrenceStatus(
                schedule.id,
                occurrence.dueDate,
                RecurringOccurrenceStatus.SKIPPED,
            )
            return AutoDcaResult.BudgetTooSmall {
                notificationDispatcher.notifyDcaBudgetTooSmall(
                    scheduleId = schedule.id,
                    dueDate = occurrence.dueDate,
                    accountName = account.name,
                    stockSymbol = symbol,
                    budget = schedule.amount ?: BigDecimal.ZERO,
                    price = closePrice,
                )
            }
        }

        val metrics = calculateAccountMetricsUseCase(
            accountId = account.id,
            currentPrices = emptyMap(),
            valuationDate = occurrence.scheduledFor,
        )

        val cost = calculateTradeCostUseCase(
            account = account,
            stockSymbol = symbol,
            tradeType = TradeType.BUY_CASH,
            shares = targetShares,
            price = closePrice,
            feeRoundingMode = prefsFeeRounding,
            tradeDate = occurrence.scheduledFor,
        )

        if (metrics.cashBalance < cost.netAmount) {
            recurringScheduleRepository.updateOccurrenceStatus(
                schedule.id,
                occurrence.dueDate,
                RecurringOccurrenceStatus.INSUFFICIENT_CASH,
            )
            return AutoDcaResult.InsufficientCash {
                notificationDispatcher.notifyDcaInsufficientCash(
                    scheduleId = schedule.id,
                    dueDate = occurrence.dueDate,
                    accountName = account.name,
                    stockSymbol = symbol,
                    requiredAmount = cost.netAmount,
                    availableCash = metrics.cashBalance,
                )
            }
        }

        val cachedName = stockQuoteRepository.getQuoteBySymbol(symbol)?.name?.takeIf { it.isNotBlank() } ?: symbol
        val tradeResult = executeTradeUseCase(
            ExecuteTradeRequest(
                accountId = account.id,
                stockSymbol = symbol,
                stockName = cachedName,
                tradeType = TradeType.BUY_CASH,
                shares = targetShares,
                price = closePrice,
                date = occurrence.scheduledFor,
                note = schedule.note.ifBlank { "定期定額自動執行" },
            ),
        )
        ensureStockQuoteCachedUseCase(
            stockSymbol = symbol,
            stockName = cachedName,
            price = closePrice,
        )
        recurringScheduleRepository.updateOccurrenceStatus(
            scheduleId = schedule.id,
            dueDate = occurrence.dueDate,
            status = RecurringOccurrenceStatus.DONE,
            resultRefId = tradeResult.transaction.id,
        )

        return AutoDcaResult.Executed {
            notificationDispatcher.notifyDcaExecuted(
                scheduleId = schedule.id,
                dueDate = occurrence.dueDate,
                accountName = account.name,
                stockSymbol = symbol,
                shares = targetShares,
                price = closePrice,
            )
        }
    }

    /** 官方收盤價公布後取得的 [date] 價格；盤中價（可能只是委買價）或其他交易日的價格都不能用來自動下單 */
    private fun StockQuote.closingPriceOn(date: LocalDate): BigDecimal? {
        val closeReleasedAtMillis = date.atTime(OFFICIAL_CLOSE_RELEASE).atZone(TAIPEI_ZONE).toInstant().toEpochMilli()
        return lastPrice.takeIf { quoteDate == date && updatedAtEpochMillis >= closeReleasedAtMillis }
    }

    private data class CreditRepayOutcome(
        val createdPayment: Boolean = false,
        val dirtyDate: LocalDate? = null,
        val notification: (() -> Unit)? = null,
    )

    private sealed interface AutoDcaResult {
        data class Executed(val notification: () -> Unit) : AutoDcaResult
        data class BudgetTooSmall(val notification: () -> Unit) : AutoDcaResult
        data class InsufficientCash(val notification: () -> Unit) : AutoDcaResult
        data object DeferredNoPrice : AutoDcaResult
        data object Failed : AutoDcaResult
    }

    private companion object {
        /** 此時間後不再抓取盤中報價，當日價格只會來自官方收盤資料 */
        val OFFICIAL_CLOSE_RELEASE: LocalTime = LocalTime.of(14, 15)
    }
}
