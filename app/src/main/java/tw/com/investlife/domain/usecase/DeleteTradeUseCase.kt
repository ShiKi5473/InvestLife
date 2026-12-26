package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TradeLotMatchRepository
import tw.com.investlife.domain.repository.TransactionRepository
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/** 刪除後會影響其他紀錄；[message] 說明要先處理哪一筆 */
class TradeNotDeletableException(override val message: String) : IllegalStateException(message)

/**
 * 刪除一筆交易。只允許刪除後其他交易的配對與損益都不變的情況：
 * - 開倉：該批庫存沒有賣出過，且剩餘庫存仍足夠質押
 * - 平倉：同一部位最後記錄的平倉，沖銷的股數加回原批次
 */
class DeleteTradeUseCase @Inject constructor(
    private val transactionRunner: DatabaseTransactionRunner,
    private val transactionRepository: TransactionRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val tradeLotMatchRepository: TradeLotMatchRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val pledgeRepository: PledgeRepository,
    private val recurringScheduleRepository: RecurringScheduleRepository,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val snapshotInvalidator: SnapshotInvalidator,
) {
    /** 不能刪除的原因；可以刪除時回傳 null */
    suspend fun findBlocker(transactionId: Long): String? = try {
        transactionRunner { restoredLotsAfterDeleting(getTransaction(transactionId)) }
        null
    } catch (e: TradeNotDeletableException) {
        e.message
    }

    suspend operator fun invoke(transactionId: Long) {
        snapshotInvalidator.markDirty(getTransaction(transactionId).date)
        transactionRunner {
            val transaction = getTransaction(transactionId)
            val restoredLots = restoredLotsAfterDeleting(transaction)
            // 定期定額產生的交易改記為略過，之後不會再補記同一期
            recurringScheduleRepository.skipOccurrenceOfTrade(transaction.id)
            // 開倉批次或平倉配對會隨交易一起刪除
            transactionRepository.deleteById(transaction.id)
            inventoryLotRepository.updateLots(restoredLots)
        }
    }

    private suspend fun getTransaction(id: Long): Transaction =
        transactionRepository.getByIds(listOf(id)).firstOrNull()
            ?: throw TradeNotDeletableException("這筆交易已經刪除")

    private suspend fun restoredLotsAfterDeleting(transaction: Transaction): List<InventoryLot> {
        if (transaction.tradeType == TradeType.STOCK_DIVIDEND) {
            throw TradeNotDeletableException("這是股票股利，請到「股利發放」分頁刪除")
        }
        val position = PositionRecords(
            transactions = transactionRepository.getByAccountUpTo(transaction.accountId, LocalDate.MAX)
                .filter { it.stockSymbol.trim().equals(transaction.stockSymbol.trim(), ignoreCase = true) },
            matches = tradeLotMatchRepository.getByAccount(transaction.accountId),
            splits = stockSplitRepository.getSplitsForSymbolUpTo(transaction.stockSymbol, LocalDate.MAX),
        )
        return if (transaction.isClosing) {
            restoreClosedLots(transaction, position)
        } else {
            checkOpeningIsUnused(transaction, position)
            emptyList()
        }
    }

    private suspend fun checkOpeningIsUnused(opening: Transaction, records: PositionRecords) {
        val lot = inventoryLotRepository.getLotByBuyTxId(opening.id) ?: return
        val txById = records.transactions.associateBy { it.id }
        records.matches.filter { it.openTxId == opening.id }.maxByOrNull { it.closeTxId }?.let { match ->
            val closing = closingLabel(txById[match.closeTxId])
            throw TradeNotDeletableException(
                "這筆交易的股數已在 ${match.closeDate.format(DATE_FORMAT)} $closing，請先刪除那筆$closing",
            )
        }
        if (lot.remainingShares.compareTo(lot.originalShares) != 0) {
            throw TradeNotDeletableException("這筆交易的股數已有一部分平倉，無法刪除")
        }

        // 分割的畸零股依整個部位計算，少了這一批會改變分割後的可賣股數
        val firstSplit = records.splits.map { it.effectiveDate }.filter { it.isAfter(opening.date) }.minOrNull()
        val hasClosingAfterSplit = firstSplit != null && records.transactions.any {
            it.isClosing && it.positionKey == opening.positionKey && !it.date.isBefore(firstSplit)
        }
        if (hasClosingAfterSplit) {
            throw TradeNotDeletableException("這筆交易之後有股票分割，分割後也已經平倉過，無法刪除")
        }
        if (opening.tradeType in TradeType.SPOT_CASH_ORIGIN_TYPES) checkPledgedSharesStillHeld(opening, lot, records)
    }

    private suspend fun checkPledgedSharesStillHeld(
        opening: Transaction,
        lot: InventoryLot,
        records: PositionRecords,
    ) {
        val today = LocalDate.now(RecurringScheduleProcessor.TAIPEI_ZONE)
        val splits = records.splits.filter { !it.effectiveDate.isAfter(today) }
        val pledgedShares = pledgeRepository
            .getActiveAccountCollateralsForSymbol(opening.accountId, opening.stockSymbol.trim().uppercase())
            .filter { it.releasedDate == null || it.releasedDate.isAfter(today) }
            .sumOf { CalculatePledgeStatusUseCase.adjustSharesForSplits(it.shares, it.pledgedDate, today, splits) }
        if (pledgedShares.signum() <= 0) return

        val remainingTransactions = records.transactions.filter { it.id != opening.id }
        val originTypeById = remainingTransactions.associate { it.id to it.tradeType }
        val heldShares = applyStockSplitUseCase.adjustLots(
            lots = inventoryLotRepository.getOpenLotsForSymbol(opening.accountId, opening.stockSymbol)
                .filter { it.id != lot.id && originTypeById[it.buyTxId] in TradeType.SPOT_CASH_ORIGIN_TYPES },
            splitsForSymbol = splits,
            transactions = remainingTransactions,
            asOfDate = today,
        ).sumOf { it.adjustedRemainingShares }
        if (heldShares < pledgedShares) {
            throw TradeNotDeletableException(
                "已質押 ${pledgedShares.stripTrailingZeros().toPlainString()} 股，刪除後庫存不足，請先解除質押",
            )
        }
    }

    private suspend fun restoreClosedLots(closing: Transaction, records: PositionRecords): List<InventoryLot> {
        records.transactions
            .filter { it.isClosing && it.positionKey == closing.positionKey && it.id > closing.id }
            .maxByOrNull { it.id }
            ?.let { later ->
                val label = closingLabel(later)
                throw TradeNotDeletableException(
                    "之後還有同一檔股票的$label，請先刪除 ${later.date.format(DATE_FORMAT)} 的$label",
                )
            }

        val matches = records.matches.filter { it.closeTxId == closing.id }
        val lotById = inventoryLotRepository.getLotsByIds(matches.map { it.lotId }.distinct()).associateBy { it.id }
        if (matches.isEmpty() || matches.any { it.lotId !in lotById }) {
            throw TradeNotDeletableException("找不到這筆交易對應的庫存，無法刪除")
        }
        return matches.groupBy { it.lotId }.map { (lotId, lotMatches) ->
            val lot = lotById.getValue(lotId)
            val isOnlyClosing = records.matches.none { it.lotId == lotId && it.closeTxId != closing.id }
            val restored = if (isOnlyClosing) {
                lot.originalShares
            } else {
                snapToWhole(lot.remainingShares.add(consumedShares(closing, lot, lotMatches, records)))
            }
            if (restored > lot.originalShares) throw inconsistentSplit()
            lot.copy(remainingShares = restored)
        }
    }

    /** 平倉時的股數換算回買進日單位 */
    private fun consumedShares(
        closing: Transaction,
        lot: InventoryLot,
        matches: List<TradeLotMatch>,
        records: PositionRecords,
    ): BigDecimal {
        val factor = applyStockSplitUseCase.computeSettledFactor(
            lot = lot,
            splitsForSymbol = records.splits,
            transactions = records.transactions.filter { !it.date.isAfter(closing.date) },
            asOfDate = closing.date,
        )
        // 平倉後才補登的分割不在當時的換算內，兩者的單位成本會不同
        val expectedUnitCost = lot.unitCost.divide(factor, FinancialConstants.DIVISION_CONTEXT)
        if (matches.any { it.openUnitCost.subtract(expectedUnitCost).abs() > UNIT_COST_TOLERANCE }) {
            throw inconsistentSplit()
        }
        return matches.sumOf { it.matchedShares }.divide(factor, FinancialConstants.DIVISION_CONTEXT)
    }

    private fun inconsistentSplit() =
        TradeNotDeletableException("這筆交易記錄後，股票分割的資料有變動，無法刪除")

    private fun snapToWhole(shares: BigDecimal): BigDecimal {
        val whole = shares.setScale(0, RoundingMode.HALF_UP)
        return if (shares.subtract(whole).abs() <= SHARES_TOLERANCE) whole else shares
    }

    private fun closingLabel(closing: Transaction?): String =
        if (closing?.tradeType?.isBuySide == true) "回補" else "賣出"

    /** 同一帳戶、同一檔股票的全部紀錄；配對以批次與交易編號篩選 */
    private class PositionRecords(
        val transactions: List<Transaction>,
        val matches: List<TradeLotMatch>,
        val splits: List<StockSplit>,
    )

    private companion object {
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd")
        val SHARES_TOLERANCE = BigDecimal("0.000001")
        val UNIT_COST_TOLERANCE = BigDecimal("0.01")
    }
}
