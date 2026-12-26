package tw.com.investlife.data.history

import kotlinx.coroutines.flow.first
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.toReferencePrices
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.DailySnapshotRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import java.time.LocalDate

/**
 * 共用的「即時帳務口徑寫入單日快照（isEstimated = false）」函式，
 * 供收盤同步與失效重算重寫今日快照時共用。
 */
internal suspend fun writeLiveDailySnapshots(
    valuationDate: LocalDate,
    accountRepository: AccountRepository,
    stockQuoteRepository: StockQuoteRepository,
    dailySnapshotRepository: DailySnapshotRepository,
    calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    transactionRunner: DatabaseTransactionRunner? = null,
): Boolean {
    val accounts = accountRepository.getAllAccounts()
        .filter { !it.initialDate.isAfter(valuationDate) }
    if (accounts.isEmpty()) return false

    val quotes = stockQuoteRepository.observeAllQuotes().first()
    val latestPrices = quotes.associate { it.symbol.trim().uppercase() to it.lastPrice }
    val referencePrices = quotes.toReferencePrices()

    val snapshots = accounts.map { account ->
        val metrics = calculateAccountMetricsUseCase(
            accountId = account.id,
            currentPrices = latestPrices,
            valuationDate = valuationDate,
            referencePrices = referencePrices,
        )
        DailySnapshot(
            date = valuationDate,
            accountId = account.id,
            totalMarketValue = metrics.stockMarketValue,
            totalCost = metrics.rawStockCostBasis,
            cashBalance = metrics.cashBalance,
            netAssetValue = metrics.netAssetValue,
            totalLiabilities = metrics.totalLiabilities,
            isEstimated = false,
        )
    }

    if (transactionRunner != null) {
        transactionRunner { dailySnapshotRepository.upsertAll(snapshots) }
    } else {
        dailySnapshotRepository.upsertAll(snapshots)
    }
    return true
}
