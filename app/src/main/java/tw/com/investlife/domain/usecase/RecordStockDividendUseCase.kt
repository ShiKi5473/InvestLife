package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.TransactionRepository
import java.math.BigDecimal
import java.math.RoundingMode
import javax.inject.Inject

/**
 * 儲存／更新／刪除股利紀錄並同步維護股票股利（配股）之 0 成本庫存批次（M4）。
 * - 配股入庫股數取整股（floor），不足 1 股之畸零股通常改發現金，不寫入庫存。
 * - 若對應之配股庫存批次已被部分賣出，禁止修改或刪除以免破壞已實現損益歷史紀錄。
 */
class RecordStockDividendUseCase @Inject constructor(
    private val dividendRepository: DividendRepository,
    private val transactionRepository: TransactionRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val calculateDividendNhiUseCase: CalculateDividendNhiUseCase,
    private val transactionRunner: DatabaseTransactionRunner,
    private val snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
) {

    suspend fun save(dividend: Dividend): Long {
        val existingBefore = if (dividend.id > 0L) dividendRepository.getById(dividend.id) else null
        val dirtyDate = if (existingBefore != null && existingBefore.payDate.isBefore(dividend.payDate)) {
            existingBefore.payDate
        } else {
            dividend.payDate
        }
        snapshotInvalidator.markDirty(dirtyDate)

        return transactionRunner {
        val calc = calculateDividendNhiUseCase(
            heldShares = dividend.heldShares,
            cashPerShare = dividend.cashPerShare,
            stockPerShare = dividend.stockPerShare,
            remittanceFee = dividend.remittanceFee,
            overrideNhiFee = dividend.nhiFee,
        )
        val wholeStockShares = calc.stockSharesReceived.setScale(0, RoundingMode.FLOOR)

        val existing = if (dividend.id > 0L) dividendRepository.getById(dividend.id) else null
        val oldStockTxId = existing?.stockDividendTxId ?: dividend.stockDividendTxId
        if (oldStockTxId != null) {
            val existingLot = inventoryLotRepository.getLotByBuyTxId(oldStockTxId)
            if (existingLot == null ||
                existingLot.remainingShares.compareTo(existingLot.originalShares) != 0
            ) {
                throw IllegalStateException("配股已部分賣出，無法修改股票股利")
            }
            transactionRepository.deleteById(oldStockTxId)
        }

        val normalizedSymbol = dividend.stockSymbol.trim().uppercase()
        val normalizedName = dividend.stockName.trim().ifBlank { normalizedSymbol }
        val baseDividend = dividend.copy(
            stockSymbol = normalizedSymbol,
            stockName = normalizedName,
            stockDividendTxId = null,
        )
        val savedDividendId = dividendRepository.upsert(baseDividend).let { returnedId ->
            if (dividend.id > 0L) dividend.id else returnedId
        }

        if (wholeStockShares > BigDecimal.ZERO) {
            val stockTxId = transactionRepository.insert(
                Transaction(
                    accountId = dividend.accountId,
                    stockSymbol = normalizedSymbol,
                    stockName = normalizedName,
                    tradeType = TradeType.STOCK_DIVIDEND,
                    shares = wholeStockShares,
                    price = BigDecimal.ZERO,
                    fee = BigDecimal.ZERO,
                    tax = BigDecimal.ZERO,
                    netAmount = BigDecimal.ZERO,
                    date = dividend.payDate,
                    note = "配股入帳（每股配股 ${dividend.stockPerShare.stripTrailingZeros().toPlainString()} 股）",
                ),
            )
            inventoryLotRepository.insert(
                InventoryLot(
                    accountId = dividend.accountId,
                    stockSymbol = normalizedSymbol,
                    buyTxId = stockTxId,
                    originalShares = wholeStockShares,
                    remainingShares = wholeStockShares,
                    unitCost = BigDecimal.ZERO,
                    buyDate = dividend.payDate,
                    // 沿用使用者拖曳排序的位置
                    customSortOrder = inventoryLotRepository
                        .getOpenLotsForSymbol(dividend.accountId, normalizedSymbol)
                        .maxOfOrNull { it.customSortOrder } ?: 0,
                ),
            )
            dividendRepository.upsert(
                baseDividend.copy(
                    id = savedDividendId,
                    stockDividendTxId = stockTxId,
                ),
            )
        }

        savedDividendId
        }
    }

    suspend fun delete(dividendId: Long) {
        val existingBefore = dividendRepository.getById(dividendId) ?: return
        snapshotInvalidator.markDirty(existingBefore.payDate)

        transactionRunner {
            val existing = dividendRepository.getById(dividendId) ?: return@transactionRunner
            val stockTxId = existing.stockDividendTxId
            if (stockTxId != null) {
                val existingLot = inventoryLotRepository.getLotByBuyTxId(stockTxId)
                if (existingLot == null ||
                    existingLot.remainingShares.compareTo(existingLot.originalShares) != 0
                ) {
                    throw IllegalStateException("配股已部分賣出，無法刪除股票股利")
                }
                transactionRepository.deleteById(stockTxId)
            }
            dividendRepository.deleteById(dividendId)
        }
    }
}
