package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TAIPEI_ZONE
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
 * 刪除一筆交易。
 *
 * 刪除後其他交易的配對與損益都不變時直接刪除：
 * - 開倉：該批庫存沒有賣出過，且剩餘庫存仍足夠質押
 * - 平倉：同一部位日期最晚的平倉，沖銷的股數加回原批次
 *
 * 其他情況由 [ReplayPositionTradesUseCase] 整段重算，結果與從未記錄過這筆交易相同；
 * 重算後股數不足就不能刪除。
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
    private val replayPositionTradesUseCase: ReplayPositionTradesUseCase,
) {
    /** 不能刪除的原因；可以刪除時回傳 null */
    suspend fun findBlocker(transactionId: Long): String? = try {
        findReplay(transactionId)
        null
    } catch (e: TradeNotDeletableException) {
        e.message
    }

    /** 刪除後會改變其他交易的損益時，回傳要讓使用者確認的影響；沒有影響時回傳 null */
    suspend fun previewImpact(transactionId: Long): TradeReplayPreview? =
        findReplay(transactionId)?.takeIf { it.affectedClosings.isNotEmpty() }

    suspend operator fun invoke(transactionId: Long) {
        if (findReplay(transactionId) == null) {
            deleteDirectly(transactionId)
        } else {
            replayPositionTradesUseCase.commitDeleteTrade(transactionId)
        }
    }

    /** 需要整段重算時回傳重算預覽，可以直接刪除時回傳 null，都不行時拋出 [TradeNotDeletableException] */
    private suspend fun findReplay(transactionId: Long): TradeReplayPreview? {
        val transaction = getTransaction(transactionId)
        if (transaction.tradeType == TradeType.STOCK_DIVIDEND) {
            throw TradeNotDeletableException("這是股票股利，請到「股利發放」分頁刪除")
        }
        val directBlocker = try {
            transactionRunner { restoredLotsAfterDeleting(transaction) }
            null
        } catch (e: TradeNotDeletableException) {
            e
        }
        // 質押過的股票要重算，確認每個質押日的庫存都足夠；
        // 之後才匯入的較早平倉可能因這筆而不照先進先出，也要重算
        if (directBlocker == null && !hasPledgeRecord(transaction) && !hasClosingRecordedAfter(transaction)) return null

        val replayError = try {
            return replayPositionTradesUseCase.previewDeleteTrade(transactionId)
        } catch (e: InsufficientInventoryException) {
            e
        } catch (e: TradeNotDeletableException) {
            e
        }
        if (directBlocker != null) throw directBlocker
        // 原本就無法重算的舊紀錄仍可直接刪除；是這次刪除造成不足時才拒絕
        if (replayPositionTradesUseCase.canReplay(transaction.accountId, transaction.stockSymbol)) {
            throw TradeNotDeletableException("刪除後庫存不足。${replayError.message}")
        }
        return null
    }

    private suspend fun hasClosingRecordedAfter(transaction: Transaction): Boolean = transaction.isClosing &&
        transactionRepository.getByAccountUpTo(transaction.accountId, LocalDate.MAX)
            .any { it.isClosing && it.positionKey == transaction.positionKey && it.id > transaction.id }

    private suspend fun hasPledgeRecord(transaction: Transaction): Boolean =
        !transaction.isClosing &&
            transaction.tradeType in TradeType.SPOT_CASH_ORIGIN_TYPES &&
            pledgeRepository
                .getActiveAccountCollateralsForSymbol(transaction.accountId, transaction.stockSymbol.trim().uppercase())
                .isNotEmpty()

    private suspend fun deleteDirectly(transactionId: Long) {
        val deletedDate = transactionRunner {
            val transaction = getTransaction(transactionId)
            val restoredLots = restoredLotsAfterDeleting(transaction)
            // 定期定額產生的交易改記為略過，之後不會再補記同一期
            recurringScheduleRepository.skipOccurrenceOfTrade(transaction.id)
            // 開倉批次或平倉配對會隨交易一起刪除
            transactionRepository.deleteById(transaction.id)
            inventoryLotRepository.updateLots(restoredLots)
            transaction.date
        }
        snapshotInvalidator.markDirty(deletedDate)
    }

    private suspend fun getTransaction(id: Long): Transaction =
        transactionRepository.getByIds(listOf(id)).firstOrNull()
            ?: throw TradeNotDeletableException("這筆交易已經刪除")

    private suspend fun restoredLotsAfterDeleting(transaction: Transaction): List<InventoryLot> {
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
        val today = LocalDate.now(TAIPEI_ZONE)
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
            .filter { it.isClosing && it.positionKey == closing.positionKey && LEDGER_ORDER.compare(it, closing) > 0 }
            .maxWithOrNull(LEDGER_ORDER)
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
        val rescale = splitRescaleAt(closing, records)
        return matches.groupBy { it.lotId }.map { (lotId, lotMatches) ->
            val lot = lotById.getValue(lotId)
            val isOnlyClosing = records.matches.none { it.lotId == lotId && it.closeTxId != closing.id }
            val restored = if (isOnlyClosing) {
                lot.originalShares
            } else {
                val consumed = consumedShares(closing, lot, lotMatches, records, rescale)
                val total = snapToWhole(lot.remainingShares.add(consumed.shares), consumed.tolerance)
                if (total > lot.originalShares.add(consumed.tolerance)) {
                    throw TradeNotDeletableException("這筆交易與庫存紀錄對不起來，無法刪除")
                }
                total.min(lot.originalShares)
            }
            lot.copy(remainingShares = restored)
        }
    }

    /** @property tolerance 換算誤差的上限 */
    private class ConsumedShares(val shares: BigDecimal, val tolerance: BigDecimal)

    private data class SplitRescale(val factor: BigDecimal, val appliesToOtherLots: Boolean)

    /** 平倉時的股數換算回買進日單位 */
    private fun consumedShares(
        closing: Transaction,
        lot: InventoryLot,
        matches: List<TradeLotMatch>,
        records: PositionRecords,
        rescale: SplitRescale,
    ): ConsumedShares {
        val recordedThen = records.transactions.filter { it.id <= closing.id }
        val lotUnitDate = records.unitDates[lot.buyTxId] ?: lot.buyDate
        val closingUnitDate = records.unitDates[closing.id] ?: closing.date
        val isInSplitGroup = !lotUnitDate.isAfter(closing.date) && records.splits.any {
            it.effectiveDate.isAfter(lotUnitDate) && !it.effectiveDate.isAfter(closing.date)
        }
        var factor = applyStockSplitUseCase.computeSettledFactor(lot, records.splits, recordedThen, closing.date, records.unitDates)
        if (isInSplitGroup || rescale.appliesToOtherLots) {
            factor = factor.multiply(rescale.factor, FinancialConstants.DIVISION_CONTEXT)
        }
        if (closingUnitDate.isAfter(closing.date)) {
            val closingFactor = records.splits
                .filter { it.effectiveDate.isAfter(closing.date) && !it.effectiveDate.isAfter(closingUnitDate) }
                .fold(BigDecimal.ONE) { acc, split -> acc.multiply(split.ratio, FinancialConstants.DIVISION_CONTEXT) }
            factor = factor.multiply(closingFactor, FinancialConstants.DIVISION_CONTEXT)
        }
        val isReproduced = factor.signum() > 0 && matches.all {
            val expectedUnitCost = lot.unitCost.divide(factor, FinancialConstants.DIVISION_CONTEXT)
            it.openUnitCost.subtract(expectedUnitCost).abs() <= UNIT_COST_PRECISION
        }
        if (isReproduced || lot.unitCost.signum() <= 0) {
            val divisor = factor.takeIf { it.signum() > 0 } ?: BigDecimal.ONE
            return ConsumedShares(
                shares = matches.sumOf { it.matchedShares }.divide(divisor, FinancialConstants.DIVISION_CONTEXT),
                tolerance = SHARES_TOLERANCE,
            )
        }
        // 平倉後才補登或修改過分割，或由換算方式不同的舊版本記錄：依當時記下的單位成本換算
        return ConsumedShares(
            shares = matches.sumOf { it.matchedShares.multiply(it.openUnitCost) }
                .divide(lot.unitCost, FinancialConstants.DIVISION_CONTEXT),
            tolerance = matches.sumOf { it.matchedShares }
                .multiply(UNIT_COST_PRECISION)
                .divide(lot.unitCost, FinancialConstants.DIVISION_CONTEXT)
                .max(SHARES_TOLERANCE),
        )
    }

    /**
     * 記錄 [closing] 當時，為了讓部位合計等於實際持股，對經過分割的批次再套用的倍率
     * （見 [ApplyStockSplitUseCase.adjustLots]）。平倉前後的倍率相同，因此可由目前剩餘的批次算出；
     * 經過分割的批次都已賣完時，若還有其他批次承接差額則改從其他批次計算，否則視為 1。
     */
    private suspend fun splitRescaleAt(closing: Transaction, records: PositionRecords): SplitRescale {
        val splitsUpToClose = records.splits.filter { !it.effectiveDate.isAfter(closing.date) }
        if (splitsUpToClose.isEmpty()) return SplitRescale(BigDecimal.ONE, appliesToOtherLots = false)
        val recordedThen = records.transactions.filter { it.id <= closing.id }
        val txById = recordedThen.associateBy { it.id }
        val adjusted = applyStockSplitUseCase.adjustLots(
            lots = inventoryLotRepository.getOpenLotsForSymbol(closing.accountId, closing.stockSymbol)
                .filter { !it.buyDate.isAfter(closing.date) && txById[it.buyTxId]?.positionKey == closing.positionKey },
            splitsForSymbol = records.splits,
            transactions = recordedThen,
            asOfDate = closing.date,
            unitDates = records.unitDates,
        )
        val (splitItems, otherItems) = adjusted.partition { item ->
            val unitDate = records.unitDates[item.lot.buyTxId] ?: item.lot.buyDate
            !unitDate.isAfter(closing.date) && splitsUpToClose.any { it.effectiveDate.isAfter(unitDate) }
        }
        val appliesToOtherLots = splitItems.isEmpty()
        val largest = (if (appliesToOtherLots) otherItems else splitItems)
            .maxByOrNull { it.adjustedRemainingShares }
            ?.takeIf { it.adjustedRemainingShares.signum() > 0 }
            ?: return SplitRescale(BigDecimal.ONE, appliesToOtherLots = false)
        val unscaled = largest.lot.remainingShares.multiply(
            applyStockSplitUseCase.computeSettledFactor(largest.lot, records.splits, recordedThen, closing.date, records.unitDates),
            FinancialConstants.DIVISION_CONTEXT,
        )
        val factor = if (unscaled.signum() > 0) {
            largest.adjustedRemainingShares.divide(unscaled, FinancialConstants.DIVISION_CONTEXT)
        } else {
            BigDecimal.ONE
        }
        return SplitRescale(factor, appliesToOtherLots = appliesToOtherLots)
    }

    private fun snapToWhole(shares: BigDecimal, tolerance: BigDecimal): BigDecimal {
        val whole = shares.setScale(0, RoundingMode.HALF_UP)
        return if (shares.subtract(whole).abs() <= tolerance) whole else shares
    }

    private fun closingLabel(closing: Transaction?): String =
        if (closing?.tradeType?.isBuySide == true) "回補" else "賣出"

    /** 同一帳戶、同一檔股票的全部紀錄；配對以批次與交易編號篩選 */
    private class PositionRecords(
        val transactions: List<Transaction>,
        val matches: List<TradeLotMatch>,
        val splits: List<StockSplit>,
    ) {
        /** 以全部交易判斷；只看平倉當時已記錄的交易會無法比較 */
        val unitDates: Map<Long, LocalDate> by lazy { ApplyStockSplitUseCase.findUnitDates(splits, transactions) }
    }

    private companion object {
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd")

        /** 與整段重算相同：依日期，同一天依記錄順序 */
        val LEDGER_ORDER: Comparator<Transaction> = compareBy({ it.date }, { it.id })
        val SHARES_TOLERANCE = BigDecimal("0.000001")

        /** 配對的單位成本只記到小數 4 位 */
        val UNIT_COST_PRECISION = BigDecimal("0.0001")
    }
}
