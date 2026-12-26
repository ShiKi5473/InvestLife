package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 同一帳戶、同一檔股票的純函式整段重算引擎（T6 第 2、3 步）。
 *
 * - 依日期升冪重跑開倉與平倉，沿用 [CloseTradeCalculator] 與 [ApplyStockSplitUseCase]。
 * - 既有交易的手續費與證交稅預設沿用已存數值，不重算。
 * - 保留既有開倉批次的 `id` 與 `customSortOrder`。
 * - 手動指定批次的平倉若原批次不足，直接拋出 [InsufficientInventoryException]，絕不默默改配。
 * - 檢查質押日期、現股賣出日與今天的質押股數是否充足。
 */
class PositionReplayCalculator(
    private val calculateTradeCostUseCase: CalculateTradeCostUseCase,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
) {
    private val closeTradeCalculator = CloseTradeCalculator(calculateTradeCostUseCase, applyStockSplitUseCase)

    data class Input(
        val account: Account,
        val stockSymbol: String,
        val transactions: List<Transaction>,
        val existingLotsByBuyTxId: Map<Long, InventoryLot>,
        val manualAllocationsByCloseTxId: Map<Long, List<LotAllocation>> = emptyMap(),
        val splits: List<StockSplit>,
        val pledgeCollaterals: List<PledgeCollateral>,
        val feeRoundingMode: FeeRoundingMode,
        val recomputeCostForTxIds: Set<Long> = emptySet(),
        val overrideFeesByTxId: Map<Long, BigDecimal> = emptyMap(),
        val overrideTaxesByTxId: Map<Long, BigDecimal> = emptyMap(),
        val today: LocalDate,
    )

    data class Output(
        val transactions: List<Transaction>,
        val lots: List<InventoryLot>,
        val matches: List<TradeLotMatch>,
    )

    fun replay(input: Input): Output {
        val normSymbol = input.stockSymbol.trim().uppercase()
        // 依全部交易判斷一次；重算途中只看得到較早的交易，無法比較分割前後的價格
        val unitDates = ApplyStockSplitUseCase.findUnitDates(input.splits, input.transactions)
        val sortedByDate = input.transactions.groupBy { it.date }.toSortedMap()

        val replayedTxs = mutableListOf<Transaction>()
        val lotsById = linkedMapOf<Long, InventoryLot>()
        val allMatches = mutableListOf<TradeLotMatch>()
        var nextTempLotId = -1L

        val baseCustomSortOrder = input.existingLotsByBuyTxId.values.maxOfOrNull { it.customSortOrder } ?: 0
        val activeCollaterals = input.pledgeCollaterals
            .filter { it.stockSymbol.trim().uppercase() == normSymbol }
        val pledgeDates = activeCollaterals
            .map { it.pledgedDate }
            .filter { !it.isAfter(input.today) }
            .distinct()
            .sorted()
        var pledgeIdx = 0

        for ((date, dayTxsRaw) in sortedByDate) {
            while (pledgeIdx < pledgeDates.size && pledgeDates[pledgeIdx].isBefore(date)) {
                val pDate = pledgeDates[pledgeIdx++]
                checkPledgeAtDate(
                    date = pDate,
                    collaterals = activeCollaterals,
                    lots = lotsById.values.toList(),
                    txs = replayedTxs,
                    splits = input.splits,
                    unitDates = unitDates,
                    reasonPrefix = "${pDate.format(DATE_FORMAT)} 質押擔保品不足",
                )
            }

            val orderedInitial = dayTxsRaw.sortedWith(
                compareBy<Transaction>(
                    { if (it.id > 0L) 0 else 1 },
                    { if (it.id > 0L) it.id else 0L },
                ),
            )
            val daySplits = input.splits.filter { !it.effectiveDate.isAfter(date) }

            val dayResult = tryReplayDay(
                input = input,
                date = date,
                dayTxs = orderedInitial,
                priorTxs = replayedTxs,
                priorLots = lotsById,
                daySplits = daySplits,
                unitDates = unitDates,
                activeCollaterals = activeCollaterals,
                nextTempLotIdStart = nextTempLotId,
                defaultCustomSortOrder = baseCustomSortOrder,
            ) ?: run {
                val dayTradesThenOpenings = orderedInitial.sortedWith(
                    compareBy<Transaction>(
                        { dayTradesThenOpeningsPriority(it.tradeType) },
                        { if (it.id > 0L) 0 else 1 },
                        { if (it.id > 0L) it.id else 0L },
                    ),
                )
                val keepDayTradeOrder = orderedInitial.sortedWith(
                    compareBy<Transaction>(
                        { openingsBeforeClosingsKeepDayTradeOrder(it.tradeType) },
                        { if (it.id > 0L) 0 else 1 },
                        { if (it.id > 0L) it.id else 0L },
                    ),
                )
                val openingsFirst = orderedInitial.sortedWith(
                    compareBy<Transaction>(
                        { dayRetryPriority(it.tradeType) },
                        { if (it.id > 0L) 0 else 1 },
                        { if (it.id > 0L) it.id else 0L },
                    ),
                )
                val candidates = listOf(dayTradesThenOpenings, keepDayTradeOrder, openingsFirst)
                    .distinct()
                    .filter { it != orderedInitial }

                var matched: DayReplayResult? = null
                for (candidate in candidates) {
                    matched = tryReplayDay(
                        input = input,
                        date = date,
                        dayTxs = candidate,
                        priorTxs = replayedTxs,
                        priorLots = lotsById,
                        daySplits = daySplits,
                        unitDates = unitDates,
                        activeCollaterals = activeCollaterals,
                        nextTempLotIdStart = nextTempLotId,
                        defaultCustomSortOrder = baseCustomSortOrder,
                    )
                    if (matched != null) break
                }
                matched ?: tryReplayDay(
                    input = input,
                    date = date,
                    dayTxs = candidates.lastOrNull() ?: orderedInitial,
                    priorTxs = replayedTxs,
                    priorLots = lotsById,
                    daySplits = daySplits,
                    unitDates = unitDates,
                    activeCollaterals = activeCollaterals,
                    nextTempLotIdStart = nextTempLotId,
                    defaultCustomSortOrder = baseCustomSortOrder,
                    rethrow = true,
                )!!
            }

            replayedTxs += dayResult.transactions
            dayResult.lots.forEach { (id, lot) -> lotsById[id] = lot }
            allMatches += dayResult.matches
            nextTempLotId = dayResult.nextTempLotId

            // 若有在當天（或之前的無交易日）新設的質押，於當天收盤後檢查現股股數是否足夠
            while (pledgeIdx < pledgeDates.size && !pledgeDates[pledgeIdx].isAfter(date)) {
                val pDate = pledgeDates[pledgeIdx++]
                checkPledgeAtDate(
                    date = pDate,
                    collaterals = activeCollaterals,
                    lots = lotsById.values.toList(),
                    txs = replayedTxs,
                    splits = input.splits,
                    unitDates = unitDates,
                    reasonPrefix = "${pDate.format(DATE_FORMAT)} 質押擔保品不足",
                )
            }
        }

        while (pledgeIdx < pledgeDates.size) {
            val pDate = pledgeDates[pledgeIdx++]
            checkPledgeAtDate(
                date = pDate,
                collaterals = activeCollaterals,
                lots = lotsById.values.toList(),
                txs = replayedTxs,
                splits = input.splits,
                unitDates = unitDates,
                reasonPrefix = "${pDate.format(DATE_FORMAT)} 質押擔保品不足",
            )
        }

        // 最後再確認截至今天仍有效的質押股數是否充足
        if (activeCollaterals.any { !it.pledgedDate.isAfter(input.today) && (it.releasedDate == null || it.releasedDate.isAfter(input.today)) }) {
            checkPledgeAtDate(
                date = input.today,
                collaterals = activeCollaterals,
                lots = lotsById.values.toList(),
                txs = replayedTxs,
                splits = input.splits,
                unitDates = unitDates,
                reasonPrefix = "目前有效質押股數不足",
            )
        }

        return Output(
            transactions = replayedTxs,
            lots = lotsById.values.toList(),
            matches = allMatches,
        )
    }

    /**
     * 比對資料庫現有配對與基準配對，回傳批次分配不同的平倉及其現有分配。
     */
    fun findDifferingAllocations(
        existingMatches: List<TradeLotMatch>,
        baselineFifoMatches: List<TradeLotMatch>,
    ): Map<Long, List<LotAllocation>> {
        val existingByClose = existingMatches.groupBy { it.closeTxId }
        val fifoByClose = baselineFifoMatches.groupBy { it.closeTxId }
        val result = linkedMapOf<Long, List<LotAllocation>>()
        for ((closeTxId, matches) in existingByClose) {
            val existingSummary = matches
                .groupBy { it.lotId }
                .mapValues { (_, list) -> list.sumOf { it.matchedShares } }
            val fifoSummary = fifoByClose[closeTxId].orEmpty()
                .groupBy { it.lotId }
                .mapValues { (_, list) -> list.sumOf { it.matchedShares } }
            val differs = existingSummary.keys != fifoSummary.keys ||
                existingSummary.any { (lotId, existingShares) ->
                    val fifoShares = fifoSummary[lotId] ?: return@any true
                    existingShares.subtract(fifoShares).abs() > MANUAL_SHARE_TOLERANCE
                }
            if (differs) {
                result[closeTxId] = existingSummary.map { (lotId, shares) ->
                    LotAllocation(lotId = lotId, sharesToClose = shares.stripTrailingZeros())
                }
            }
        }
        return result
    }

    /**
     * 當基準 FIFO 無法完成重算時，直接將資料庫既有配對轉為手動指定清單，避免靜默重設為 FIFO。
     */
    fun extractStoredAllocations(
        existingMatches: List<TradeLotMatch>,
    ): Map<Long, List<LotAllocation>> = existingMatches
        .groupBy { it.closeTxId }
        .mapValues { (_, matches) ->
            matches
                .groupBy { it.lotId }
                .map { (lotId, list) ->
                    LotAllocation(
                        lotId = lotId,
                        sharesToClose = list.sumOf { it.matchedShares }.stripTrailingZeros(),
                    )
                }
        }

    private data class DayReplayResult(
        val transactions: List<Transaction>,
        val lots: Map<Long, InventoryLot>,
        val matches: List<TradeLotMatch>,
        val nextTempLotId: Long,
    )

    private fun tryReplayDay(
        input: Input,
        date: LocalDate,
        dayTxs: List<Transaction>,
        priorTxs: List<Transaction>,
        priorLots: Map<Long, InventoryLot>,
        daySplits: List<StockSplit>,
        unitDates: Map<Long, LocalDate>,
        activeCollaterals: List<PledgeCollateral>,
        nextTempLotIdStart: Long,
        defaultCustomSortOrder: Int,
        rethrow: Boolean = false,
    ): DayReplayResult? {
        val workingTxs = priorTxs.toMutableList()
        val workingLots = LinkedHashMap(priorLots)
        val dayOutTxs = mutableListOf<Transaction>()
        val dayMatches = mutableListOf<TradeLotMatch>()
        var nextTempLotId = nextTempLotIdStart

        for (tx in dayTxs) {
            val openLots = workingLots.values.filter { it.remainingShares > BigDecimal.ZERO }
            val txById = workingTxs.associateBy { it.id }
            val closableLots = closeTradeCalculator.closableLots(
                tradeType = tx.tradeType,
                openLots = openLots,
                openingTxById = txById,
                tradeDate = date,
            )
            val isClosingAction = shouldClosePosition(tx.tradeType, closableLots)

            if (!isClosingAction) {
                val shouldRecompute = tx.id in input.recomputeCostForTxIds
                val overrideFee = input.overrideFeesByTxId[tx.id] ?: if (shouldRecompute) null else tx.fee
                val overrideTax = input.overrideTaxesByTxId[tx.id] ?: if (shouldRecompute) null else tx.tax

                val savedTx = if (tx.tradeType == TradeType.STOCK_DIVIDEND) {
                    tx.copy(
                        isManualLotSelection = null,
                        fee = BigDecimal.ZERO,
                        tax = BigDecimal.ZERO,
                        netAmount = BigDecimal.ZERO,
                        borrowFee = BigDecimal.ZERO,
                        interest = BigDecimal.ZERO,
                        leverageAmount = BigDecimal.ZERO,
                        realizedPnl = null,
                        matchedCostBasis = null,
                    )
                } else {
                    val computed = calculateTradeCostUseCase(
                        account = input.account,
                        stockSymbol = tx.stockSymbol,
                        tradeType = tx.tradeType,
                        shares = tx.shares,
                        price = tx.price,
                        feeRoundingMode = input.feeRoundingMode,
                        tradeDate = tx.date,
                    )
                    val fee = overrideFee ?: computed.fee
                    val tax = overrideTax ?: computed.tax
                    val netAmount = if (tx.tradeType.isBuySide) {
                        computed.grossAmount.add(fee)
                    } else {
                        computed.grossAmount.subtract(fee).subtract(tax)
                    }
                    tx.copy(
                        fee = fee,
                        tax = tax,
                        netAmount = netAmount,
                        borrowFee = if (shouldRecompute) computed.borrowFee else tx.borrowFee,
                        interest = BigDecimal.ZERO,
                        leverageAmount = if (shouldRecompute) computed.leverageAmount else tx.leverageAmount,
                        isManualLotSelection = null,
                        realizedPnl = null,
                        matchedCostBasis = null,
                    )
                }

                val existingLot = input.existingLotsByBuyTxId[tx.id]
                val lotId = existingLot?.id ?: nextTempLotId--
                val unitCost = if (savedTx.tradeType == TradeType.STOCK_DIVIDEND) {
                    BigDecimal.ZERO
                } else {
                    savedTx.netAmount.divide(savedTx.shares, 8, RoundingMode.HALF_UP)
                }
                val newLot = InventoryLot(
                    id = lotId,
                    accountId = savedTx.accountId,
                    stockSymbol = savedTx.stockSymbol,
                    buyTxId = savedTx.id,
                    originalShares = savedTx.shares,
                    remainingShares = savedTx.shares,
                    unitCost = unitCost,
                    buyDate = savedTx.date,
                    customSortOrder = existingLot?.customSortOrder ?: defaultCustomSortOrder,
                )
                workingLots[lotId] = newLot
                workingTxs += savedTx
                dayOutTxs += savedTx
            } else {
                // 先檢查現股質押保護
                if (tx.tradeType == TradeType.SELL_CASH || tx.tradeType == TradeType.DAY_TRADE_SELL_FIRST) {
                    val pledged = pledgedSharesAtDate(activeCollaterals, date, daySplits)
                    if (pledged > BigDecimal.ZERO) {
                        val spotTotal = applyStockSplitUseCase.adjustLots(
                            lots = openLots.filter { lot ->
                                !lot.buyDate.isAfter(date) &&
                                    txById[lot.buyTxId]?.tradeType in TradeType.SPOT_CASH_ORIGIN_TYPES
                            },
                            splitsForSymbol = input.splits,
                            transactions = workingTxs,
                            asOfDate = date,
                            unitDates = unitDates,
                        ).sumOf { it.adjustedRemainingShares }
                        val sellable = spotTotal.subtract(pledged).max(BigDecimal.ZERO)
                        val txSharesOnDate = ApplyStockSplitUseCase.sharesOnDate(
                            shares = tx.shares,
                            tradeDate = date,
                            unitDate = unitDates[tx.id],
                            splits = input.splits,
                        )
                        if (txSharesOnDate > sellable) {
                            val msg = "${formatTradeRef(tx)} 無法完成：當天已質押 ${formatShares(pledged)} 股，最多只能賣出 ${formatShares(sellable)} 股"
                            if (rethrow) throw InsufficientInventoryException(msg) else return null
                        }
                    }
                }

                val shouldRecompute = tx.id in input.recomputeCostForTxIds
                val overrideFee = input.overrideFeesByTxId[tx.id] ?: if (shouldRecompute) null else tx.fee
                val overrideTax = input.overrideTaxesByTxId[tx.id] ?: if (shouldRecompute) null else tx.tax
                val manualAllocations = input.manualAllocationsByCloseTxId[tx.id]

                val closeResult = try {
                    closeTradeCalculator.close(
                        account = input.account,
                        request = ExecuteTradeRequest(
                            accountId = tx.accountId,
                            stockSymbol = tx.stockSymbol,
                            stockName = tx.stockName,
                            tradeType = tx.tradeType,
                            shares = tx.shares,
                            price = tx.price,
                            date = tx.date,
                            note = tx.note,
                            selectedLotAllocations = manualAllocations,
                            overrideFee = overrideFee,
                            overrideTax = overrideTax,
                        ),
                        openLots = openLots,
                        closableLots = closableLots,
                        splits = input.splits,
                        transactions = workingTxs,
                        feeRoundingMode = input.feeRoundingMode,
                        selectedLots = manualAllocations,
                        unitDates = unitDates,
                        requestUnitDate = unitDates[tx.id],
                    )
                } catch (e: InsufficientInventoryException) {
                    if (rethrow) {
                        val suffix = if (manualAllocations != null) {
                            "（此筆為手動指定批次，系統不會自動改配其他批次）"
                        } else {
                            ""
                        }
                        throw InsufficientInventoryException("${formatTradeRef(tx)}：${e.message}$suffix")
                    }
                    return null
                }

                val savedTx = closeResult.transaction.copy(id = tx.id, isManualLotSelection = tx.isManualLotSelection)
                closeResult.updatedLots.forEach { workingLots[it.id] = it }
                workingTxs += savedTx
                dayOutTxs += savedTx
                dayMatches += closeResult.matches.map { it.copy(closeTxId = tx.id) }
            }
        }

        return DayReplayResult(
            transactions = dayOutTxs,
            lots = workingLots,
            matches = dayMatches,
            nextTempLotId = nextTempLotId,
        )
    }

    private fun checkPledgeAtDate(
        date: LocalDate,
        collaterals: List<PledgeCollateral>,
        lots: List<InventoryLot>,
        txs: List<Transaction>,
        splits: List<StockSplit>,
        unitDates: Map<Long, LocalDate>,
        reasonPrefix: String,
    ) {
        val pledged = pledgedSharesAtDate(collaterals, date, splits)
        if (pledged.signum() <= 0) return
        val txById = txs.associateBy { it.id }
        val held = applyStockSplitUseCase.adjustLots(
            lots = lots.filter { lot ->
                lot.remainingShares > BigDecimal.ZERO &&
                    !lot.buyDate.isAfter(date) &&
                    txById[lot.buyTxId]?.tradeType in TradeType.SPOT_CASH_ORIGIN_TYPES
            },
            splitsForSymbol = splits,
            transactions = txs,
            asOfDate = date,
            unitDates = unitDates,
        ).sumOf { it.adjustedRemainingShares }
        if (held < pledged) {
            throw InsufficientInventoryException(
                "$reasonPrefix：質押 ${formatShares(pledged)} 股，但當天只剩 ${formatShares(held)} 股",
            )
        }
    }

    private fun pledgedSharesAtDate(
        collaterals: List<PledgeCollateral>,
        date: LocalDate,
        splits: List<StockSplit>,
    ): BigDecimal = collaterals
        .filter { !it.pledgedDate.isAfter(date) && (it.releasedDate == null || it.releasedDate.isAfter(date)) }
        .fold(BigDecimal.ZERO) { acc, c ->
            acc.add(
                CalculatePledgeStatusUseCase.adjustSharesForSplits(
                    baseShares = c.shares,
                    startDate = c.pledgedDate,
                    asOfDate = date,
                    splits = splits,
                ),
            )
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

    /** 同日重試第一順位：先保留當沖原始順序（避免先買現股被同日先賣當沖誤配），再純開倉、最後純平倉 */
    private fun dayTradesThenOpeningsPriority(tradeType: TradeType): Int = when (tradeType) {
        TradeType.DAY_TRADE_BUY_FIRST,
        TradeType.DAY_TRADE_MARGIN_BUY,
        TradeType.DAY_TRADE_SELL_FIRST,
        TradeType.DAY_TRADE_SHORT_SELL -> 0

        TradeType.BUY_CASH,
        TradeType.BUY_MARGIN,
        TradeType.SELL_SHORT,
        TradeType.STOCK_DIVIDEND -> 1

        TradeType.SELL_CASH,
        TradeType.SELL_MARGIN,
        TradeType.BUY_SHORT -> 2
    }

    /** 同日重試第二順位：先純開倉、保留當沖原始順序、最後純平倉 */
    private fun openingsBeforeClosingsKeepDayTradeOrder(tradeType: TradeType): Int = when (tradeType) {
        TradeType.BUY_CASH,
        TradeType.BUY_MARGIN,
        TradeType.SELL_SHORT,
        TradeType.STOCK_DIVIDEND -> 0

        TradeType.DAY_TRADE_BUY_FIRST,
        TradeType.DAY_TRADE_MARGIN_BUY,
        TradeType.DAY_TRADE_SELL_FIRST,
        TradeType.DAY_TRADE_SHORT_SELL -> 1

        TradeType.SELL_CASH,
        TradeType.SELL_MARGIN,
        TradeType.BUY_SHORT -> 2
    }

    /** 同日重試第二順位：先買進／開倉再平倉（排除先賣後買當沖的先賣方，避免誤排到買進後面） */
    private fun dayRetryPriority(tradeType: TradeType): Int = when (tradeType) {
        TradeType.BUY_CASH,
        TradeType.BUY_MARGIN,
        TradeType.SELL_SHORT,
        TradeType.STOCK_DIVIDEND,
        TradeType.DAY_TRADE_BUY_FIRST,
        TradeType.DAY_TRADE_MARGIN_BUY -> 0

        TradeType.SELL_CASH,
        TradeType.SELL_MARGIN,
        TradeType.BUY_SHORT,
        TradeType.DAY_TRADE_SELL_FIRST,
        TradeType.DAY_TRADE_SHORT_SELL -> 1
    }

    private fun formatTradeRef(tx: Transaction): String {
        val typeLabel = when (tx.tradeType) {
            TradeType.BUY_CASH -> "現股買進"
            TradeType.SELL_CASH -> "現股賣出"
            TradeType.BUY_MARGIN -> "融資買進"
            TradeType.SELL_MARGIN -> "融資賣出"
            TradeType.SELL_SHORT -> "融券賣出"
            TradeType.BUY_SHORT -> "融券回補"
            TradeType.STOCK_DIVIDEND -> "股票股利"
            TradeType.DAY_TRADE_BUY_FIRST -> "現股當沖買"
            TradeType.DAY_TRADE_SELL_FIRST -> "現股當沖賣"
            TradeType.DAY_TRADE_MARGIN_BUY -> "資買當沖"
            TradeType.DAY_TRADE_SHORT_SELL -> "券賣當沖"
        }
        return "${tx.date.format(DATE_FORMAT)} ${tx.stockSymbol} $typeLabel ${formatShares(tx.shares)} 股 @ ${tx.price.stripTrailingZeros().toPlainString()}"
    }

    private fun formatShares(value: BigDecimal): String =
        value.stripTrailingZeros().toPlainString()

    companion object {
        const val NEW_TX_TEMP_ID = -1L
        private val MANUAL_SHARE_TOLERANCE = BigDecimal("0.000001")
        private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd")
    }
}
