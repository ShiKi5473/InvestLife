package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.absoluteValue

/**
 * 平倉試算（純函式，不存取資料庫）：批次沖銷、融資償還與利息、融券退還與借券費、證交稅與已實現損益。
 * 實際下單與下單前的預估共用，兩邊結果才會一致。
 */
class CloseTradeCalculator(
    private val calculateTradeCostUseCase: CalculateTradeCostUseCase,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
) {

    /**
     * @property transaction 平倉交易（尚未寫入，id 為 0）
     * @property matches 逐批配對明細，`closeTxId` 待交易寫入後填入
     */
    data class Result(
        val transaction: Transaction,
        val updatedLots: List<InventoryLot>,
        val matches: List<TradeLotMatch>,
    )

    /** [tradeType] 在 [tradeDate] 可沖銷的批次，依沖銷順序排列 */
    fun closableLots(
        tradeType: TradeType,
        openLots: List<InventoryLot>,
        openingTxById: Map<Long, Transaction>,
        tradeDate: LocalDate,
    ): List<InventoryLot> {
        val originTypes = tradeType.closableOriginTypes()
        return openLots
            .filter { lot ->
                val dateMatches = if (tradeType == TradeType.DAY_TRADE_SELL_FIRST) {
                    lot.buyDate == tradeDate
                } else {
                    !lot.buyDate.isAfter(tradeDate)
                }
                dateMatches && openingTxById[lot.buyTxId]?.tradeType in originTypes
            }
            .sortedWith(closingOrder(tradeType, tradeDate))
    }

    /**
     * @param openLots 這檔股票的全部未沖銷批次
     * @param closableLots [closableLots] 的結果
     * @param transactions 這檔股票的全部交易
     * @param selectedLots 手動指定的批次；null 時依 [closableLots] 的順序沖銷
     */
    fun close(
        account: Account,
        request: ExecuteTradeRequest,
        openLots: List<InventoryLot>,
        closableLots: List<InventoryLot>,
        splits: List<StockSplit>,
        transactions: List<Transaction>,
        feeRoundingMode: FeeRoundingMode,
        selectedLots: List<LotAllocation>? = null,
        unitDates: Map<Long, LocalDate> = ApplyStockSplitUseCase.findUnitDates(splits, transactions, request),
        requestUnitDate: LocalDate? = ApplyStockSplitUseCase.findPendingUnitDate(splits, transactions, request),
    ): Result {
        val txById = transactions.associateBy { it.id }
        val slices = matchLots(
            request = request,
            openLots = openLots,
            closableLots = closableLots,
            splits = splits,
            transactions = transactions,
            selectedLots = selectedLots,
            unitDates = unitDates,
            requestUnitDate = requestUnitDate,
        )

        // M1：賣出先依實際配對結果計算當日同日現股買進沖銷股數，再重算證交稅
        val dayTradeEligibleShares = if (
            request.tradeType == TradeType.SELL_CASH ||
            request.tradeType == TradeType.DAY_TRADE_SELL_FIRST
        ) {
            slices.sumOf { slice ->
                val originType = txById[slice.lot.buyTxId]?.tradeType
                val isSameDayCashLot = slice.lot.buyDate == request.date &&
                    (originType == TradeType.BUY_CASH || originType == TradeType.DAY_TRADE_BUY_FIRST)
                if (isSameDayCashLot) slice.shares else BigDecimal.ZERO
            }
        } else {
            null
        }

        val computed = calculateTradeCostUseCase(
            account = account,
            stockSymbol = request.stockSymbol,
            tradeType = request.tradeType,
            shares = request.shares,
            price = request.price,
            feeRoundingMode = feeRoundingMode,
            isEtf = request.isEtf,
            tradeDate = request.date,
            dayTradeEligibleShares = dayTradeEligibleShares,
        )
        val fee = request.overrideFee ?: computed.fee
        val tax = request.overrideTax ?: computed.tax
        val netAmount = if (request.tradeType.isBuySide) {
            computed.grossAmount.add(fee)
        } else {
            computed.grossAmount.subtract(fee).subtract(tax)
        }

        val settlements = slices.map { slice ->
            settleLeverage(account, request, slice, txById[slice.lot.buyTxId])
        }
        val matchedCostBasis = slices.sumOf { it.costBasis }
        val basePnl = if (request.tradeType.isSellSide) {
            netAmount.subtract(matchedCostBasis)
        } else {
            matchedCostBasis.subtract(netAmount)
        }

        return Result(
            transaction = Transaction(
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
                realizedPnl = basePnl.add(settlements.sumOf { it.pnlAdjustment }),
                matchedCostBasis = matchedCostBasis,
                interest = settlements.sumOf { it.interest },
                leverageAmount = settlements.sumOf { it.leverageAmount },
                isManualLotSelection = selectedLots != null,
            ),
            updatedLots = slices.map { it.lot.copy(remainingShares = it.remainingAfter) },
            matches = buildLotMatches(
                request = request,
                totalFee = fee,
                totalTax = tax,
                totalNetAmount = netAmount,
                slices = slices,
                settlements = settlements,
            ),
        )
    }

    /**
     * @property shares 平倉日單位的股數
     * @property remainingAfter 沖銷後的剩餘股數（買進日單位）
     */
    private data class LotSlice(
        val lot: InventoryLot,
        val shares: BigDecimal,
        val remainingAfter: BigDecimal,
        val adjustedUnitCost: BigDecimal,
    ) {
        val costBasis: BigDecimal
            get() = lot.remainingCost.subtract(lot.copy(remainingShares = remainingAfter).remainingCost)
    }

    private data class LeverageSettlement(
        val leverageAmount: BigDecimal = BigDecimal.ZERO,
        val interest: BigDecimal = BigDecimal.ZERO,
        val pnlAdjustment: BigDecimal = BigDecimal.ZERO,
    )

    private fun matchLots(
        request: ExecuteTradeRequest,
        openLots: List<InventoryLot>,
        closableLots: List<InventoryLot>,
        splits: List<StockSplit>,
        transactions: List<Transaction>,
        selectedLots: List<LotAllocation>?,
        unitDates: Map<Long, LocalDate>,
        requestUnitDate: LocalDate?,
    ): List<LotSlice> {
        val adjustedById = applyStockSplitUseCase.adjustLots(
            lots = openLots.filter { !it.buyDate.isAfter(request.date) },
            splitsForSymbol = splits,
            transactions = transactions,
            asOfDate = request.date,
            unitDates = unitDates,
        ).associateBy { it.lot.id }
        val requestFactor = if (requestUnitDate != null && requestUnitDate.isAfter(request.date)) {
            splits.filter { it.effectiveDate.isAfter(request.date) && !it.effectiveDate.isAfter(requestUnitDate) }
                .fold(BigDecimal.ONE) { acc, split -> acc.multiply(split.ratio, FinancialConstants.DIVISION_CONTEXT) }
        } else {
            BigDecimal.ONE
        }
        val available = closableLots.map { closable ->
            val item = adjustedById.getValue(closable.id)
            if (requestFactor.compareTo(BigDecimal.ONE) == 0) {
                item
            } else {
                item.copy(
                    adjustedRemainingShares = item.adjustedRemainingShares.multiply(requestFactor, FinancialConstants.DIVISION_CONTEXT),
                    adjustedUnitCost = item.adjustedUnitCost.divide(requestFactor, FinancialConstants.DIVISION_CONTEXT),
                )
            }
        }
        if (selectedLots == null) {
            var remainingToClose = request.shares
            val slices = mutableListOf<LotSlice>()
            for (item in available) {
                if (remainingToClose.signum() <= 0) break
                if (item.adjustedRemainingShares.signum() <= 0) continue
                val shares = item.adjustedRemainingShares.min(remainingToClose)
                slices += sliceOf(item.lot, shares, item.adjustedRemainingShares, item.adjustedUnitCost)
                remainingToClose = remainingToClose.subtract(shares)
            }
            if (remainingToClose.signum() > 0) {
                val shortage = remainingToClose.stripTrailingZeros().toPlainString()
                val closable = request.shares.subtract(remainingToClose).stripTrailingZeros().toPlainString()
                throw InsufficientInventoryException(
                    if (request.tradeType.isDayTrade) {
                        "當天可沖銷的只有 $closable 股，請分成兩筆記錄：先記 $closable 股，再記其餘 $shortage 股"
                    } else {
                        "庫存股數不足，尚欠 $shortage 股無法沖銷"
                    },
                )
            }
            return slices
        }

        require(selectedLots.all { it.sharesToClose.signum() > 0 }) { "指定沖銷股數必須大於 0" }
        val totalSelected = selectedLots.sumOf { it.sharesToClose }
        require(totalSelected.compareTo(request.shares) == 0) {
            "指定沖銷總股數 ($totalSelected) 必須等於成交股數 (${request.shares})"
        }
        val availableById = available.associateBy { it.lot.id }
        // 減資或分割後各批都有不足 1 股的零頭，重算後可能移到別批，差額由其他批次補足。
        // 不足 1 股的配對就是這樣補來的，不是使用者選的批次：先補回選的批次，還原補登時才會回到原本的配對
        val sharesByLotId = linkedMapOf<Long, BigDecimal>()
        val (picked, fractions) = selectedLots.groupBy { it.lotId }
            .mapValues { (_, allocations) -> allocations.sumOf { it.sharesToClose } }
            .entries
            .partition { it.value >= BigDecimal.ONE }
        var fraction = fractions.sumOf { it.value }
        for ((lotId, shares) in picked) {
            val item = availableById[lotId]
                ?: throw InsufficientInventoryException("指定的批次已沒有剩餘股數，或不能用這種交易沖銷")
            val shortage = shares.subtract(item.adjustedRemainingShares).max(BigDecimal.ZERO)
            if (shortage >= BigDecimal.ONE) {
                val left = item.adjustedRemainingShares.setScale(0, RoundingMode.FLOOR).toPlainString()
                throw InsufficientInventoryException(
                    "${item.lot.buyDate} 買進的批次只剩 $left 股，不夠沖銷 ${shares.stripTrailingZeros().toPlainString()} 股",
                )
            }
            sharesByLotId[lotId] = shares.subtract(shortage)
            fraction = fraction.add(shortage)
        }
        for (item in (picked + fractions).mapNotNull { availableById[it.key] } + available) {
            if (fraction.signum() <= 0) break
            val taken = sharesByLotId[item.lot.id] ?: BigDecimal.ZERO
            val extra = item.adjustedRemainingShares.subtract(taken).min(fraction)
            if (extra.signum() <= 0) continue
            sharesByLotId[item.lot.id] = taken.add(extra)
            fraction = fraction.subtract(extra)
        }
        if (fraction.signum() > 0) {
            throw InsufficientInventoryException("庫存股數不足，尚欠 ${fraction.stripTrailingZeros().toPlainString()} 股無法沖銷")
        }
        return sharesByLotId.filterValues { it.signum() > 0 }.map { (lotId, shares) ->
            val item = availableById.getValue(lotId)
            sliceOf(item.lot, shares, item.adjustedRemainingShares, item.adjustedUnitCost)
        }
    }

    private fun sliceOf(
        lot: InventoryLot,
        shares: BigDecimal,
        availableShares: BigDecimal,
        adjustedUnitCost: BigDecimal,
    ): LotSlice {
        val remainingAfter = if (shares.compareTo(availableShares) == 0) {
            BigDecimal.ZERO
        } else {
            val consumed = lot.remainingShares
                .multiply(shares, FinancialConstants.DIVISION_CONTEXT)
                .divide(availableShares, 16, RoundingMode.HALF_UP)
            lot.remainingShares.subtract(consumed).max(BigDecimal.ZERO)
        }
        return LotSlice(
            lot = lot,
            shares = shares,
            remainingAfter = remainingAfter,
            adjustedUnitCost = adjustedUnitCost.setScale(4, RoundingMode.HALF_UP),
        )
    }

    /**
     * M5b：依沖銷的開倉交易計算融資償還／利息，或融券退還保證金與價款／借券費／保證金利息。
     * 金額都以沖銷前後的餘額相減，分批平倉的合計才會等於開倉時的金額。
     */
    private fun settleLeverage(
        account: Account,
        request: ExecuteTradeRequest,
        slice: LotSlice,
        openTx: Transaction?,
    ): LeverageSettlement {
        if (openTx == null || openTx.leverageAmount.signum() <= 0) return LeverageSettlement()
        val lot = slice.lot
        val daysHeld = ChronoUnit.DAYS.between(openTx.date, request.date).coerceAtLeast(0L)
        return when (request.tradeType) {
            TradeType.SELL_MARGIN -> {
                val repaidLoan = LiabilityMath.marginLoanLeft(openTx, lot.remainingShares, lot.originalShares)
                    .subtract(LiabilityMath.marginLoanLeft(openTx, slice.remainingAfter, lot.originalShares))
                val interest = accruedInterest(repaidLoan, account.marginRate, daysHeld)
                LeverageSettlement(
                    leverageAmount = repaidLoan,
                    interest = interest,
                    pnlAdjustment = interest.negate(),
                )
            }
            TradeType.BUY_SHORT -> {
                val returned = LiabilityMath.shortCollateralLeft(openTx, lot.remainingShares, lot.originalShares)
                    .subtract(LiabilityMath.shortCollateralLeft(openTx, slice.remainingAfter, lot.originalShares))
                val borrowFee = LiabilityMath.shortBorrowFeeLeft(openTx, lot.remainingShares, lot.originalShares)
                    .subtract(LiabilityMath.shortBorrowFeeLeft(openTx, slice.remainingAfter, lot.originalShares))
                val interest = accruedInterest(returned, account.shortRate, daysHeld)
                LeverageSettlement(
                    leverageAmount = returned,
                    interest = interest,
                    pnlAdjustment = interest.subtract(borrowFee),
                )
            }
            else -> LeverageSettlement()
        }
    }

    private fun accruedInterest(principal: BigDecimal, annualRate: BigDecimal, days: Long): BigDecimal =
        principal
            .multiply(annualRate)
            .multiply(BigDecimal.valueOf(days))
            .divide(DAYS_PER_YEAR, 0, RoundingMode.FLOOR)

    private fun buildLotMatches(
        request: ExecuteTradeRequest,
        totalFee: BigDecimal,
        totalTax: BigDecimal,
        totalNetAmount: BigDecimal,
        slices: List<LotSlice>,
        settlements: List<LeverageSettlement>,
    ): List<TradeLotMatch> {
        var usedFee = BigDecimal.ZERO
        var usedTax = BigDecimal.ZERO
        var usedNet = BigDecimal.ZERO

        return slices.mapIndexed { index, slice ->
            val isLast = index == slices.lastIndex
            val ratio = slice.shares.divide(request.shares, FinancialConstants.DIVISION_CONTEXT)
            fun allocate(total: BigDecimal, used: BigDecimal): BigDecimal =
                if (isLast) total.subtract(used) else total.multiply(ratio).setScale(0, RoundingMode.HALF_UP)

            val fee = allocate(totalFee, usedFee)
            val tax = allocate(totalTax, usedTax)
            val net = allocate(totalNetAmount, usedNet)
            usedFee = usedFee.add(fee)
            usedTax = usedTax.add(tax)
            usedNet = usedNet.add(net)

            val basePnl = if (request.tradeType.isSellSide) {
                net.subtract(slice.costBasis)
            } else {
                slice.costBasis.subtract(net)
            }
            TradeLotMatch(
                closeTxId = 0L,
                openTxId = slice.lot.buyTxId,
                lotId = slice.lot.id,
                accountId = request.accountId,
                stockSymbol = request.stockSymbol,
                stockName = request.stockName,
                matchedShares = slice.shares,
                openDate = slice.lot.buyDate,
                openUnitCost = slice.adjustedUnitCost,
                closeDate = request.date,
                closePrice = request.price,
                allocatedCostBasis = slice.costBasis,
                allocatedNetProceeds = net,
                allocatedFee = fee,
                allocatedTax = tax,
                realizedPnl = basePnl.add(settlements[index].pnlAdjustment),
            )
        }
    }

    private companion object {
        val DAYS_PER_YEAR = BigDecimal("365")

        /** 先進先出；當沖優先沖銷當天的批次 */
        fun closingOrder(tradeType: TradeType, tradeDate: LocalDate): Comparator<InventoryLot> =
            compareByDescending<InventoryLot> { tradeType.isDayTrade && it.buyDate == tradeDate }
                .thenBy { it.buyDate }
                .thenBy { it.customSortOrder }
                // 重算時新批次的暫時編號是 -1、-2…，要排在同日既有批次之後，和寫入後的順序一致
                .thenBy { it.id <= 0L }
                .thenBy { it.id.absoluteValue }
    }
}
