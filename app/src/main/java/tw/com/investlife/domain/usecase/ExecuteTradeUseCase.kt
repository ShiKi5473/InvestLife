package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TradeLotMatchRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

/**
 * 手動指定沖銷單一庫存批次與欲沖銷股數（以交易日還原後股數為準）
 */
@Immutable
data class LotAllocation(
    val lotId: Long,
    val sharesToClose: BigDecimal,
)

@Immutable
data class ExecuteTradeRequest(
    val accountId: Long,
    val stockSymbol: String,
    val stockName: String,
    val tradeType: TradeType,
    val shares: BigDecimal,
    val price: BigDecimal,
    val date: LocalDate,
    val note: String = "",
    val isEtf: Boolean? = null,
    val selectedLotAllocations: List<LotAllocation>? = null,
    val overrideFee: BigDecimal? = null,
    val overrideTax: BigDecimal? = null,
)

@Immutable
data class ExecuteTradeResult(
    val transaction: Transaction,
    val createdLot: InventoryLot? = null,
    val updatedLots: List<InventoryLot> = emptyList(),
    val lotMatches: List<TradeLotMatch> = emptyList(),
)

class InsufficientInventoryException(message: String) : IllegalStateException(message)

/**
 * 執行下單與庫存沖銷核心 UseCase（於 Room @Transaction 原子交易內執行）。
 * - 買進／開倉時建立 TransactionEntity 與 InventoryLotEntity
 * - 賣出／回補時依設定採 FIFO 或手動指定 Lot 批次扣減 remainingShares，同步寫入實現損益與逐筆配對明細
 */
class ExecuteTradeUseCase @Inject constructor(
    private val transactionRunner: DatabaseTransactionRunner,
    private val accountRepository: AccountRepository,
    private val transactionRepository: TransactionRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val tradeLotMatchRepository: TradeLotMatchRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val calculateTradeCostUseCase: CalculateTradeCostUseCase,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
) {

    suspend operator fun invoke(request: ExecuteTradeRequest): ExecuteTradeResult {
        require(request.shares > BigDecimal.ZERO) { "交易股數必須大於 0" }
        require(request.price > BigDecimal.ZERO) { "成交價格必須大於 0" }
        require(request.stockSymbol.isNotBlank()) { "股票代號不可為空" }

        return transactionRunner {
            val account = accountRepository.getAccountById(request.accountId)
                ?: throw IllegalArgumentException("找不到帳戶 ID=${request.accountId}")
            val prefs = userPreferencesRepository.getSnapshot()

            val computed = calculateTradeCostUseCase(
                account = account,
                stockSymbol = request.stockSymbol,
                tradeType = request.tradeType,
                shares = request.shares,
                price = request.price,
                feeRoundingMode = prefs.feeRoundingMode,
                isEtf = request.isEtf,
            )

            val fee = request.overrideFee ?: computed.fee
            val tax = request.overrideTax ?: computed.tax
            val netAmount = if (request.tradeType.isBuySide) {
                computed.grossAmount.add(fee)
            } else {
                computed.grossAmount.subtract(fee).subtract(tax)
            }

            val openLots = inventoryLotRepository.getOpenLotsForSymbol(
                accountId = request.accountId,
                stockSymbol = request.stockSymbol,
            )
            val openingTxMap = transactionRepository
                .getByIds(openLots.map { it.buyTxId }.distinct())
                .associateBy { it.id }

            val compatibleOpenLots = findCompatibleOpenLots(
                tradeType = request.tradeType,
                openLots = openLots,
                openingTxMap = openingTxMap,
                tradeDate = request.date,
            )

            val shouldCloseExisting = shouldClosePosition(
                tradeType = request.tradeType,
                compatibleOpenLots = compatibleOpenLots,
            )

            if (!shouldCloseExisting) {
                val insertedTxId = transactionRepository.insert(
                    Transaction(
                        accountId = request.accountId,
                        stockSymbol = request.stockSymbol,
                        stockName = request.stockName,
                        tradeType = request.tradeType,
                        shares = request.shares,
                        price = request.price,
                        fee = fee,
                        tax = tax,
                        netAmount = netAmount,
                        date = request.date,
                        note = request.note,
                    ),
                )
                val unitCost = netAmount.divide(request.shares, 8, RoundingMode.HALF_UP)
                val newLot = InventoryLot(
                    accountId = request.accountId,
                    stockSymbol = request.stockSymbol,
                    buyTxId = insertedTxId,
                    originalShares = request.shares,
                    remainingShares = request.shares,
                    unitCost = unitCost,
                    buyDate = request.date,
                )
                val lotId = inventoryLotRepository.insert(newLot)
                val savedTx = Transaction(
                    id = insertedTxId,
                    accountId = request.accountId,
                    stockSymbol = request.stockSymbol,
                    stockName = request.stockName,
                    tradeType = request.tradeType,
                    shares = request.shares,
                    price = request.price,
                    fee = fee,
                    tax = tax,
                    netAmount = netAmount,
                    date = request.date,
                    note = request.note,
                )
                ExecuteTradeResult(
                    transaction = savedTx,
                    createdLot = newLot.copy(id = lotId),
                )
            } else {
                val splits = stockSplitRepository.getSplitsForSymbolUpTo(
                    stockSymbol = request.stockSymbol,
                    upToDate = request.date,
                )

                val useManualSelection = prefs.manualLotSelectionEnabled &&
                    !request.selectedLotAllocations.isNullOrEmpty()

                val closeResult = if (useManualSelection) {
                    closeManually(
                        allocations = request.selectedLotAllocations!!,
                        requestedShares = request.shares,
                        compatibleOpenLots = compatibleOpenLots,
                        splits = splits,
                        tradeDate = request.date,
                    )
                } else {
                    closeByFifo(
                        requestedShares = request.shares,
                        compatibleOpenLots = compatibleOpenLots,
                        splits = splits,
                        tradeDate = request.date,
                    )
                }

                val matchedCostBasis = closeResult.matchedCostBasis.setScale(0, RoundingMode.HALF_UP)
                val realizedPnl = if (request.tradeType.isSellSide) {
                    netAmount.subtract(matchedCostBasis)
                } else {
                    matchedCostBasis.subtract(netAmount)
                }

                val closingTx = Transaction(
                    accountId = request.accountId,
                    stockSymbol = request.stockSymbol,
                    stockName = request.stockName,
                    tradeType = request.tradeType,
                    shares = request.shares,
                    price = request.price,
                    fee = fee,
                    tax = tax,
                    netAmount = netAmount,
                    date = request.date,
                    note = request.note,
                    realizedPnl = realizedPnl,
                    matchedCostBasis = matchedCostBasis,
                )
                val txId = transactionRepository.insert(closingTx)
                inventoryLotRepository.updateLots(closeResult.updatedLots)

                val matches = buildLotMatches(
                    closeTxId = txId,
                    request = request,
                    totalFee = fee,
                    totalTax = tax,
                    totalNetAmount = netAmount,
                    totalMatchedCostBasis = matchedCostBasis,
                    matchedSlices = closeResult.matchedSlices,
                )
                tradeLotMatchRepository.insertAll(matches)

                ExecuteTradeResult(
                    transaction = closingTx.copy(id = txId),
                    updatedLots = closeResult.updatedLots,
                    lotMatches = matches,
                )
            }
        }
    }

    private fun buildLotMatches(
        closeTxId: Long,
        request: ExecuteTradeRequest,
        totalFee: BigDecimal,
        totalTax: BigDecimal,
        totalNetAmount: BigDecimal,
        totalMatchedCostBasis: BigDecimal,
        matchedSlices: List<MatchedLotSlice>,
    ): List<TradeLotMatch> {
        if (matchedSlices.isEmpty()) return emptyList()

        var usedFee = BigDecimal.ZERO
        var usedTax = BigDecimal.ZERO
        var usedNet = BigDecimal.ZERO
        var usedCost = BigDecimal.ZERO

        return matchedSlices.mapIndexed { index, slice ->
            val isLast = index == matchedSlices.lastIndex
            val ratio = slice.closedPostSplitShares.divide(
                request.shares,
                FinancialConstants.DIVISION_CONTEXT,
            )

            val allocFee = if (isLast) {
                totalFee.subtract(usedFee)
            } else {
                totalFee.multiply(ratio).setScale(0, RoundingMode.HALF_UP)
            }
            val allocTax = if (isLast) {
                totalTax.subtract(usedTax)
            } else {
                totalTax.multiply(ratio).setScale(0, RoundingMode.HALF_UP)
            }
            val allocNet = if (isLast) {
                totalNetAmount.subtract(usedNet)
            } else {
                totalNetAmount.multiply(ratio).setScale(0, RoundingMode.HALF_UP)
            }
            val allocCost = if (isLast) {
                totalMatchedCostBasis.subtract(usedCost)
            } else {
                slice.rawCostBasis.setScale(0, RoundingMode.HALF_UP)
            }

            usedFee = usedFee.add(allocFee)
            usedTax = usedTax.add(allocTax)
            usedNet = usedNet.add(allocNet)
            usedCost = usedCost.add(allocCost)

            val slicePnl = if (request.tradeType.isSellSide) {
                allocNet.subtract(allocCost)
            } else {
                allocCost.subtract(allocNet)
            }

            TradeLotMatch(
                closeTxId = closeTxId,
                openTxId = slice.lot.buyTxId,
                lotId = slice.lot.id,
                accountId = request.accountId,
                stockSymbol = request.stockSymbol,
                stockName = request.stockName,
                matchedShares = slice.closedPostSplitShares,
                openDate = slice.lot.buyDate,
                openUnitCost = slice.adjustedUnitCost,
                closeDate = request.date,
                closePrice = request.price,
                allocatedCostBasis = allocCost,
                allocatedNetProceeds = allocNet,
                allocatedFee = allocFee,
                allocatedTax = allocTax,
                realizedPnl = slicePnl,
            )
        }
    }

    private fun findCompatibleOpenLots(
        tradeType: TradeType,
        openLots: List<InventoryLot>,
        openingTxMap: Map<Long, Transaction>,
        tradeDate: LocalDate,
    ): List<InventoryLot> {
        val eligibleOriginTypes: Set<TradeType> = when (tradeType) {
            TradeType.SELL_CASH -> setOf(TradeType.BUY_CASH, TradeType.DAY_TRADE_BUY_FIRST)
            TradeType.SELL_MARGIN -> setOf(TradeType.BUY_MARGIN, TradeType.DAY_TRADE_MARGIN_BUY)
            TradeType.BUY_SHORT -> setOf(TradeType.SELL_SHORT, TradeType.DAY_TRADE_SHORT_SELL)
            TradeType.DAY_TRADE_SELL_FIRST -> setOf(TradeType.DAY_TRADE_BUY_FIRST, TradeType.BUY_CASH)
            TradeType.DAY_TRADE_BUY_FIRST -> setOf(TradeType.DAY_TRADE_SELL_FIRST, TradeType.SELL_SHORT)
            TradeType.DAY_TRADE_SHORT_SELL -> setOf(TradeType.DAY_TRADE_MARGIN_BUY, TradeType.BUY_MARGIN)
            TradeType.DAY_TRADE_MARGIN_BUY -> setOf(TradeType.DAY_TRADE_SHORT_SELL)
            TradeType.BUY_CASH, TradeType.BUY_MARGIN, TradeType.SELL_SHORT -> emptySet()
        }

        if (eligibleOriginTypes.isEmpty()) return emptyList()

        val filtered = openLots.filter { lot ->
            !lot.buyDate.isAfter(tradeDate) &&
                openingTxMap[lot.buyTxId]?.tradeType in eligibleOriginTypes
        }

        return if (tradeType.isDayTrade) {
            filtered.sortedWith(
                compareByDescending<InventoryLot> { it.buyDate == tradeDate }
                    .thenBy { it.buyDate }
                    .thenBy { it.customSortOrder }
                    .thenBy { it.id },
            )
        } else {
            filtered.sortedWith(
                compareBy<InventoryLot> { it.buyDate }
                    .thenBy { it.customSortOrder }
                    .thenBy { it.id },
            )
        }
    }

    private fun shouldClosePosition(
        tradeType: TradeType,
        compatibleOpenLots: List<InventoryLot>,
    ): Boolean = when (tradeType) {
        TradeType.BUY_CASH, TradeType.BUY_MARGIN, TradeType.SELL_SHORT -> false
        TradeType.SELL_CASH, TradeType.SELL_MARGIN, TradeType.BUY_SHORT -> true
        TradeType.DAY_TRADE_SELL_FIRST,
        TradeType.DAY_TRADE_BUY_FIRST,
        TradeType.DAY_TRADE_MARGIN_BUY,
        TradeType.DAY_TRADE_SHORT_SELL -> compatibleOpenLots.isNotEmpty()
    }

    private data class MatchedLotSlice(
        val lot: InventoryLot,
        val closedPostSplitShares: BigDecimal,
        val adjustedUnitCost: BigDecimal,
        val rawCostBasis: BigDecimal,
    )

    private data class LotClosingComputation(
        val updatedLots: List<InventoryLot>,
        val matchedCostBasis: BigDecimal,
        val matchedSlices: List<MatchedLotSlice>,
    )

    private fun closeByFifo(
        requestedShares: BigDecimal,
        compatibleOpenLots: List<InventoryLot>,
        splits: List<StockSplit>,
        tradeDate: LocalDate,
    ): LotClosingComputation {
        var remainingToClose = requestedShares
        var totalCostBasis = BigDecimal.ZERO
        val updatedLots = mutableListOf<InventoryLot>()
        val slices = mutableListOf<MatchedLotSlice>()

        for (lot in compatibleOpenLots) {
            if (remainingToClose <= BigDecimal.ZERO) break

            val adjustedLot = applyStockSplitUseCase.adjustLot(
                lot = lot,
                splitsForSymbol = splits,
                asOfDate = tradeDate,
            )
            val availablePostSplit = adjustedLot.adjustedRemainingShares
            if (availablePostSplit <= BigDecimal.ZERO) continue

            val closePostSplit = if (availablePostSplit <= remainingToClose) {
                availablePostSplit
            } else {
                remainingToClose
            }

            val isFullLotClose = closePostSplit.compareTo(availablePostSplit) == 0
            val consumedPreSplit = if (isFullLotClose) {
                lot.remainingShares
            } else {
                lot.remainingShares
                    .multiply(closePostSplit, FinancialConstants.DIVISION_CONTEXT)
                    .divide(availablePostSplit, 16, RoundingMode.HALF_UP)
            }
            val newRemainingPreSplit = if (isFullLotClose) {
                BigDecimal.ZERO
            } else {
                lot.remainingShares.subtract(consumedPreSplit).max(BigDecimal.ZERO)
            }

            val rawSliceCost = consumedPreSplit.multiply(lot.unitCost)
            totalCostBasis = totalCostBasis.add(rawSliceCost)
            updatedLots.add(lot.copy(remainingShares = newRemainingPreSplit))
            slices.add(
                MatchedLotSlice(
                    lot = lot,
                    closedPostSplitShares = closePostSplit,
                    adjustedUnitCost = adjustedLot.adjustedUnitCost.setScale(4, RoundingMode.HALF_UP),
                    rawCostBasis = rawSliceCost,
                ),
            )
            remainingToClose = remainingToClose.subtract(closePostSplit)
        }

        if (remainingToClose > BigDecimal("0.0001")) {
            throw InsufficientInventoryException(
                "庫存股數不足，尚欠 ${remainingToClose.stripTrailingZeros().toPlainString()} 股無法沖銷",
            )
        }

        return LotClosingComputation(
            updatedLots = updatedLots,
            matchedCostBasis = totalCostBasis,
            matchedSlices = slices,
        )
    }

    private fun closeManually(
        allocations: List<LotAllocation>,
        requestedShares: BigDecimal,
        compatibleOpenLots: List<InventoryLot>,
        splits: List<StockSplit>,
        tradeDate: LocalDate,
    ): LotClosingComputation {
        val totalAllocated = allocations.fold(BigDecimal.ZERO) { acc, item ->
            require(item.sharesToClose > BigDecimal.ZERO) { "指定沖銷股數必須大於 0" }
            acc.add(item.sharesToClose)
        }
        require(totalAllocated.compareTo(requestedShares) == 0) {
            "指定沖銷總股數 ($totalAllocated) 必須等於成交股數 ($requestedShares)"
        }

        val compatibleById = compatibleOpenLots.associateBy { it.id }
        val groupedAllocations = allocations.groupBy { it.lotId }
        val updatedLots = mutableListOf<InventoryLot>()
        val slices = mutableListOf<MatchedLotSlice>()
        var totalCostBasis = BigDecimal.ZERO

        for ((lotId, lotAllocations) in groupedAllocations) {
            val lot = compatibleById[lotId]
                ?: throw InsufficientInventoryException("指定的庫存批次 (ID=$lotId) 不存在或類型不相容")

            val adjustedLot = applyStockSplitUseCase.adjustLot(
                lot = lot,
                splitsForSymbol = splits,
                asOfDate = tradeDate,
            )
            val availablePostSplit = adjustedLot.adjustedRemainingShares
            val closePostSplit = lotAllocations.fold(BigDecimal.ZERO) { acc, it ->
                acc.add(it.sharesToClose)
            }

            if (availablePostSplit <= BigDecimal.ZERO || closePostSplit > availablePostSplit) {
                throw InsufficientInventoryException(
                    "庫存批次 (ID=$lotId) 可用股數不足：可用 $availablePostSplit，欲沖銷 $closePostSplit",
                )
            }

            val isFullLotClose = closePostSplit.compareTo(availablePostSplit) == 0
            val consumedPreSplit = if (isFullLotClose) {
                lot.remainingShares
            } else {
                lot.remainingShares
                    .multiply(closePostSplit, FinancialConstants.DIVISION_CONTEXT)
                    .divide(availablePostSplit, 16, RoundingMode.HALF_UP)
            }
            val newRemainingPreSplit = if (isFullLotClose) {
                BigDecimal.ZERO
            } else {
                lot.remainingShares.subtract(consumedPreSplit).max(BigDecimal.ZERO)
            }

            val rawSliceCost = consumedPreSplit.multiply(lot.unitCost)
            totalCostBasis = totalCostBasis.add(rawSliceCost)
            updatedLots.add(lot.copy(remainingShares = newRemainingPreSplit))
            slices.add(
                MatchedLotSlice(
                    lot = lot,
                    closedPostSplitShares = closePostSplit,
                    adjustedUnitCost = adjustedLot.adjustedUnitCost.setScale(4, RoundingMode.HALF_UP),
                    rawCostBasis = rawSliceCost,
                ),
            )
        }

        return LotClosingComputation(
            updatedLots = updatedLots,
            matchedCostBasis = totalCostBasis,
            matchedSlices = slices,
        )
    }
}
