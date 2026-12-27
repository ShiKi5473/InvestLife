package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AdjustedInventoryLot
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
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

/** 整批沖銷選取的批次。分割後單批可能是小數，合計不足 1 股的部分留在最後面的批次 */
fun List<AdjustedInventoryLot>.toWholeShareAllocations(): List<LotAllocation> {
    var toClose = ApplyStockSplitUseCase.floorToWholeShares(sumOf { it.adjustedRemainingShares })
    return mapNotNull { item ->
        val shares = item.adjustedRemainingShares.min(toClose)
        toClose = toClose.subtract(shares)
        LotAllocation(item.lot.id, shares).takeIf { shares.signum() > 0 }
    }
}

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
    private val pledgeRepository: PledgeRepository = NoOpPledgeRepository,
    private val snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
) {
    private val closeTradeCalculator = CloseTradeCalculator(calculateTradeCostUseCase, applyStockSplitUseCase)

    suspend operator fun invoke(request: ExecuteTradeRequest): ExecuteTradeResult {
        require(request.shares > BigDecimal.ZERO) { "交易股數必須大於 0" }
        require(request.price > BigDecimal.ZERO) { "成交價格必須大於 0" }
        require(request.stockSymbol.isNotBlank()) { "股票代號不可為空" }
        // 庫存股數立即變動，現金要到成交日才計入；未來的日期會讓中間這段時間的淨資產算錯
        require(!request.date.isAfter(LocalDate.now(TAIPEI_ZONE))) {
            "${request.stockSymbol} 的成交日期 ${request.date} 晚於今天，請修改日期"
        }

        snapshotInvalidator.markDirty(request.date)
        return transactionRunner {
            val account = accountRepository.getAccountById(request.accountId)
                ?: throw IllegalArgumentException("找不到帳戶 ID=${request.accountId}")
            val prefs = userPreferencesRepository.getSnapshot()

            val openLots = inventoryLotRepository.getOpenLotsForSymbol(
                accountId = request.accountId,
                stockSymbol = request.stockSymbol,
            )
            val openingTxMap = transactionRepository
                .getByIds(openLots.map { it.buyTxId }.distinct())
                .associateBy { it.id }

            val closableLots = closeTradeCalculator.closableLots(
                tradeType = request.tradeType,
                openLots = openLots,
                openingTxById = openingTxMap,
                tradeDate = request.date,
            )

            if (!shouldClosePosition(request.tradeType, closableLots)) {
                val computed = calculateTradeCostUseCase(
                    account = account,
                    stockSymbol = request.stockSymbol,
                    tradeType = request.tradeType,
                    shares = request.shares,
                    price = request.price,
                    feeRoundingMode = prefs.feeRoundingMode,
                    isEtf = request.isEtf,
                    tradeDate = request.date,
                )

                val fee = request.overrideFee ?: computed.fee
                val tax = request.overrideTax ?: computed.tax
                val netAmount = if (request.tradeType.isBuySide) {
                    computed.grossAmount.add(fee)
                } else {
                    computed.grossAmount.subtract(fee).subtract(tax)
                }
                val openBorrowFee = computed.borrowFee
                val openLeverageAmount = computed.leverageAmount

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
                        borrowFee = openBorrowFee,
                        interest = BigDecimal.ZERO,
                        leverageAmount = openLeverageAmount,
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
                    // 加碼時沿用使用者拖曳排序的位置
                    customSortOrder = openLots.maxOfOrNull { it.customSortOrder } ?: 0,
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
                    borrowFee = openBorrowFee,
                    interest = BigDecimal.ZERO,
                    leverageAmount = openLeverageAmount,
                )
                ExecuteTradeResult(
                    transaction = savedTx,
                    createdLot = newLot.copy(id = lotId),
                )
            } else {
                val splits = stockSplitRepository.getSplitsForSymbolUpTo(
                    stockSymbol = request.stockSymbol,
                    upToDate = LocalDate.MAX,
                )
                val symbolTransactions = if (splits.isEmpty()) {
                    openingTxMap.values.toList()
                } else {
                    transactionRepository.getByAccountUpTo(request.accountId, LocalDate.MAX)
                        .filter { it.stockSymbol.trim().equals(request.stockSymbol.trim(), ignoreCase = true) }
                }

                val unitDates = ApplyStockSplitUseCase.findUnitDates(splits, symbolTransactions, request)
                val requestUnitDate = ApplyStockSplitUseCase.findPendingUnitDate(splits, symbolTransactions, request)

                // Part 2：檢查帳戶庫存擔保質押股數，僅現股賣出／先賣當沖受現股質押限制，且僅計入現股來源批次
                if (request.tradeType == TradeType.SELL_CASH ||
                    request.tradeType == TradeType.DAY_TRADE_SELL_FIRST
                ) {
                    val activeCollaterals = pledgeRepository.getActiveAccountCollateralsForSymbol(
                        accountId = request.accountId,
                        stockSymbol = request.stockSymbol.trim().uppercase(),
                    )
                    if (activeCollaterals.isNotEmpty()) {
                        val pledgedShares = activeCollaterals
                            .filter { c ->
                                !c.pledgedDate.isAfter(request.date) &&
                                    (c.releasedDate == null || c.releasedDate.isAfter(request.date))
                            }
                            .fold(BigDecimal.ZERO) { acc, c ->
                                acc.add(
                                    CalculatePledgeStatusUseCase.adjustSharesForSplits(
                                        baseShares = c.shares,
                                        startDate = c.pledgedDate,
                                        asOfDate = request.date,
                                        splits = splits,
                                    ),
                                )
                            }
                        if (pledgedShares > BigDecimal.ZERO) {
                            val spotTotalShares = applyStockSplitUseCase.adjustLots(
                                lots = openLots.filter { lot ->
                                    !lot.buyDate.isAfter(request.date) &&
                                        openingTxMap[lot.buyTxId]?.tradeType in TradeType.SPOT_CASH_ORIGIN_TYPES
                                },
                                splitsForSymbol = splits,
                                transactions = symbolTransactions,
                                asOfDate = request.date,
                                unitDates = unitDates,
                            ).sumOf { it.adjustedRemainingShares }
                            val sellableShares = spotTotalShares.subtract(pledgedShares).max(BigDecimal.ZERO)
                            val requestedSharesOnDate = ApplyStockSplitUseCase.sharesOnDate(
                                shares = request.shares,
                                tradeDate = request.date,
                                unitDate = requestUnitDate,
                                splits = splits,
                            )
                            if (requestedSharesOnDate > sellableShares) {
                                throw InsufficientInventoryException(
                                    "已質押 ${pledgedShares.stripTrailingZeros().toPlainString()} 股，請先解除質押",
                                )
                            }
                        }
                    }
                }

                val useManualSelection = prefs.manualLotSelectionEnabled &&
                    !request.selectedLotAllocations.isNullOrEmpty()
                val result = closeTradeCalculator.close(
                    account = account,
                    request = request,
                    openLots = openLots,
                    closableLots = closableLots,
                    splits = splits,
                    transactions = symbolTransactions,
                    feeRoundingMode = prefs.feeRoundingMode,
                    selectedLots = request.selectedLotAllocations.takeIf { useManualSelection },
                    unitDates = unitDates,
                    requestUnitDate = requestUnitDate,
                )
                val txId = transactionRepository.insert(result.transaction)
                val matches = result.matches.map { it.copy(closeTxId = txId) }
                inventoryLotRepository.updateLots(result.updatedLots)
                tradeLotMatchRepository.insertAll(matches)

                ExecuteTradeResult(
                    transaction = result.transaction.copy(id = txId),
                    updatedLots = result.updatedLots,
                    lotMatches = matches,
                )
            }
        }
    }

    /**
     * 以 [invoke] 相同的規則試算平倉交易，不寫入資料；可沖銷的股數不足時回傳 null。
     *
     * @param openLots 這檔股票的全部未沖銷批次
     * @param transactions 這檔股票的全部交易
     */
    fun previewClose(
        account: Account,
        request: ExecuteTradeRequest,
        openLots: List<InventoryLot>,
        transactions: List<Transaction>,
        splits: List<StockSplit>,
        feeRoundingMode: FeeRoundingMode,
    ): Transaction? = try {
        closeTradeCalculator.close(
            account = account,
            request = request,
            openLots = openLots,
            closableLots = closeTradeCalculator.closableLots(
                tradeType = request.tradeType,
                openLots = openLots,
                openingTxById = transactions.associateBy { it.id },
                tradeDate = request.date,
            ),
            splits = splits,
            transactions = transactions,
            feeRoundingMode = feeRoundingMode,
            selectedLots = request.selectedLotAllocations,
        ).transaction
    } catch (_: InsufficientInventoryException) {
        null
    }

    private fun shouldClosePosition(
        tradeType: TradeType,
        closableLots: List<InventoryLot>,
    ): Boolean = when (tradeType) {
        TradeType.BUY_CASH, TradeType.BUY_MARGIN, TradeType.SELL_SHORT, TradeType.STOCK_DIVIDEND -> false
        TradeType.SELL_CASH, TradeType.SELL_MARGIN, TradeType.BUY_SHORT -> true
        TradeType.DAY_TRADE_SELL_FIRST,
        TradeType.DAY_TRADE_BUY_FIRST,
        TradeType.DAY_TRADE_MARGIN_BUY,
        TradeType.DAY_TRADE_SHORT_SELL -> closableLots.isNotEmpty()
    }
}
