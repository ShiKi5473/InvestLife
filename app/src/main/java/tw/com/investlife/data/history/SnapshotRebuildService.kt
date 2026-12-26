package tw.com.investlife.data.history

import kotlinx.coroutines.flow.first
import tw.com.investlife.domain.analytics.HistoricalSnapshotBuilder
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.CreditLoanRepository
import tw.com.investlife.domain.repository.DailySnapshotRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.NoOpCreditLoanRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.StockPriceHistoryRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TradeLotMatchRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.worker.WorkScheduler
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 依據失效標記或回補區間重建每日快照（不須網路連線）：
 * - 失效重算（`overwriteActual = true`）會覆寫 `[fromDate, 昨天]` 內既有實際與推估快照並標記 `isEstimated = true`。
 * - 歷史回補與補齊缺少的收盤價（`overwriteActual = false`）維持不覆寫實際快照。
 * - 缺收盤價無法計算的日期保留原快照、不清空，並計數回報。
 * - 今天若已有快照且落於重算範圍內，改走共用即時寫入邏輯重寫並維持 `isEstimated = false`。
 */
@Singleton
class SnapshotRebuildService @Inject constructor(
    private val accountRepository: AccountRepository,
    private val transactionRepository: TransactionRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val tradeLotMatchRepository: TradeLotMatchRepository,
    private val cashFlowRepository: CashFlowRepository,
    private val dividendRepository: DividendRepository,
    private val pledgeRepository: PledgeRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val stockQuoteRepository: StockQuoteRepository,
    private val dailySnapshotRepository: DailySnapshotRepository,
    private val stockPriceHistoryRepository: StockPriceHistoryRepository,
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    private val transactionRunner: DatabaseTransactionRunner,
    private val snapshotBuilder: HistoricalSnapshotBuilder,
    private val snapshotInvalidator: SnapshotInvalidator,
    private val snapshotWriteLock: SnapshotWriteLock,
    private val creditLoanRepository: CreditLoanRepository = NoOpCreditLoanRepository,
) {
    data class RebuildOutcome(
        val rebuiltDays: Int,
        val skippedMissingCloseDays: Int,
        val todayRewritten: Boolean,
    )

    data class RangeRebuildResult(
        val rebuiltDays: Int,
        val skippedMissingCloseDays: Int,
        val earliestRebuiltDate: LocalDate?,
    )

    suspend fun rebuildIfDirty(
        today: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
    ): RebuildOutcome = snapshotWriteLock.withLock {
        val mark = snapshotInvalidator.peek() ?: return@withLock RebuildOutcome(0, 0, false)
        val yesterday = today.minusDays(1)
        val hasTodaySnapshot = dailySnapshotRepository.getDatesInRange(today, today).isNotEmpty()

        if (mark.fromDate.isAfter(yesterday) && !hasTodaySnapshot) {
            snapshotInvalidator.clearIfUnchanged(mark)
            return@withLock RebuildOutcome(0, 0, false)
        }

        // 只是補到缺少的收盤價的日子，不能把之後的實際快照改寫成推估
        val overwriteFrom = mark.overwriteFrom
        val gapEnd = minOf(yesterday, overwriteFrom?.minusDays(1) ?: yesterday)
        val gapResult = if (mark.fromDate.isAfter(gapEnd)) {
            RangeRebuildResult(0, 0, null)
        } else {
            rebuildRangeLocked(fromDate = mark.fromDate, toDate = gapEnd, overwriteActual = false)
        }
        val overwriteResult = if (overwriteFrom == null) {
            RangeRebuildResult(0, 0, null)
        } else {
            rebuildRangeLocked(fromDate = overwriteFrom, toDate = yesterday, overwriteActual = true)
        }

        val todayRewritten = if (hasTodaySnapshot && overwriteFrom != null && !overwriteFrom.isAfter(today)) {
            writeLiveDailySnapshots(
                valuationDate = today,
                accountRepository = accountRepository,
                stockQuoteRepository = stockQuoteRepository,
                dailySnapshotRepository = dailySnapshotRepository,
                calculateAccountMetricsUseCase = calculateAccountMetricsUseCase,
                transactionRunner = transactionRunner,
            )
        } else {
            false
        }

        snapshotInvalidator.clearIfUnchanged(mark)
        RebuildOutcome(
            rebuiltDays = gapResult.rebuiltDays + overwriteResult.rebuiltDays,
            skippedMissingCloseDays = gapResult.skippedMissingCloseDays + overwriteResult.skippedMissingCloseDays,
            todayRewritten = todayRewritten,
        )
    }

    suspend fun rebuildRange(
        fromDate: LocalDate,
        toDate: LocalDate,
        overwriteActual: Boolean,
    ): RangeRebuildResult = snapshotWriteLock.withLock {
        rebuildRangeLocked(
            fromDate = fromDate,
            toDate = toDate,
            overwriteActual = overwriteActual,
        )
    }

    private suspend fun rebuildRangeLocked(
        fromDate: LocalDate,
        toDate: LocalDate,
        overwriteActual: Boolean,
    ): RangeRebuildResult {
        val accounts = accountRepository.getAllAccounts()
        if (accounts.isEmpty()) return RangeRebuildResult(0, 0, null)

        if (fromDate.isAfter(toDate)) {
            for (account in accounts) {
                transactionRunner {
                    dailySnapshotRepository.deleteByAccountBefore(account.id, account.initialDate)
                }
            }
            return RangeRebuildResult(0, 0, null)
        }

        val priceDates = stockPriceHistoryRepository.getDistinctDatesInRange(fromDate, toDate)
        val existingDates = dailySnapshotRepository.getDatesInRange(fromDate, toDate)
        val targetDates = (priceDates + existingDates).distinct().sorted()

        if (targetDates.isEmpty()) {
            for (account in accounts) {
                transactionRunner {
                    dailySnapshotRepository.deleteByAccountBefore(account.id, account.initialDate)
                }
            }
            return RangeRebuildResult(0, 0, null)
        }

        val transactions = transactionRepository.observeAll().first()
        val lots = inventoryLotRepository.getAllLots()
        val matches = tradeLotMatchRepository.observeAll().first()
        val cashFlows = cashFlowRepository.observeAll().first()
        val dividends = dividendRepository.observeAll().first()
        val pledgeLoans = pledgeRepository.observeAllLoans().first()
        val pledgeEvents = pledgeRepository.observeAllEvents().first()
        val creditLoans = creditLoanRepository.getAllLoans()
        val creditPayments = creditLoanRepository.getAllPayments()
        val splits = stockSplitRepository.observeAllSplits().first()

        val symbols = (
            transactions.map { HistoricalSnapshotBuilder.normalize(it.stockSymbol) } +
                lots.map { HistoricalSnapshotBuilder.normalize(it.stockSymbol) }
            ).filter { it.isNotEmpty() }.toSet()

        val closes = if (symbols.isEmpty()) {
            emptyList()
        } else {
            stockPriceHistoryRepository.getCloses(
                symbols = symbols,
                from = targetDates.first().minusDays(HistoricalSnapshotBuilder.MAX_CARRY_FORWARD_DAYS),
                to = targetDates.last(),
            )
        }

        val existingSnapshotsByAccount = if (overwriteActual) {
            dailySnapshotRepository.getAll()
                .filter { !it.isEstimated }
                .groupBy { it.accountId }
                .mapValues { (_, list) -> list.associateBy { it.date } }
        } else {
            emptyMap()
        }
        val realSnapshotDates = if (overwriteActual) {
            emptyMap()
        } else {
            dailySnapshotRepository.getAll()
                .filter { !it.isEstimated }
                .groupBy { it.accountId }
                .mapValues { (_, list) -> list.map { it.date }.toSet() }
        }

        val rebuiltDateSet = linkedSetOf<LocalDate>()
        val skippedDateSet = linkedSetOf<LocalDate>()

        for (account in accounts) {
            val skipDates = realSnapshotDates[account.id].orEmpty()
            val eligibleDates = targetDates.filter { !it.isBefore(account.initialDate) && it !in skipDates }
            val built = if (eligibleDates.isEmpty()) {
                emptyList()
            } else {
                snapshotBuilder.build(
                    ledger = HistoricalSnapshotBuilder.AccountLedger(
                        account = account,
                        transactions = transactions.filter { it.accountId == account.id },
                        lots = lots.filter { it.accountId == account.id },
                        matches = matches.filter { it.accountId == account.id },
                        cashFlows = cashFlows.filter { it.accountId == account.id },
                        dividends = dividends.filter { it.accountId == account.id },
                        pledgeLoans = pledgeLoans.filter { it.accountId == account.id },
                        pledgeEvents = pledgeEvents,
                        creditLoans = creditLoans.filter { it.depositAccountId == account.id },
                        creditPayments = creditPayments,
                    ),
                    splits = splits,
                    closes = closes,
                    dates = eligibleDates,
                    skipDates = skipDates,
                )
            }

            val builtDates = built.map { it.date }.toSet()
            val skippedDates = eligibleDates.filter { it !in builtDates }
            rebuiltDateSet.addAll(builtDates)
            skippedDateSet.addAll(skippedDates)
            // 髒重建跳過的舊真實快照可能因缺收盤價而失真，標為推估讓後續回補會重算
            val existingForAccount = existingSnapshotsByAccount[account.id].orEmpty()
            val markedEstimated = skippedDates.mapNotNull { date ->
                existingForAccount[date]?.copy(isEstimated = true)
            }

            transactionRunner {
                dailySnapshotRepository.deleteByAccountBefore(account.id, account.initialDate)
                val toUpsert = built + markedEstimated
                if (toUpsert.isNotEmpty()) {
                    dailySnapshotRepository.upsertAll(toUpsert)
                }
            }
        }

        return RangeRebuildResult(
            rebuiltDays = rebuiltDateSet.size,
            skippedMissingCloseDays = skippedDateSet.size,
            earliestRebuiltDate = rebuiltDateSet.minOrNull(),
        )
    }
}
