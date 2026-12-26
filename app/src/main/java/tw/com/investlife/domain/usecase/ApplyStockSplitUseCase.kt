package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.AdjustedHoldingSummary
import tw.com.investlife.domain.model.AdjustedInventoryLot
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PositionKey
import tw.com.investlife.domain.model.PositionKind
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject

/**
 * 動態還原股票分割／反分割比例的 UseCase。
 * 查詢歷史持股與均價時，將交易日之後生效的 StockSplitEntity 比例累乘，不修改資料庫中的原始紀錄。
 *
 * 換發新股依持股合計計算，不是逐筆買進計算，因此不足 1 股的部分以整個部位（見 [PositionKey]）合併捨去一次，
 * 再依比例由經過分割的批次分攤：單批可能是小數，但部位合計一定是整數，成本不變。
 */
class ApplyStockSplitUseCase @Inject constructor() {

    /**
     * 計算單一交易／庫存日期在指定基準日前的累積分割倍率（不含畸零股捨去）：
     * factor = ∏ (numerator / denominator)，條件為 lotDate < split.effectiveDate <= asOfDate
     */
    fun computeSplitFactor(
        splitsForSymbol: List<StockSplit>,
        lotBuyDate: LocalDate,
        asOfDate: LocalDate,
    ): BigDecimal = effectiveSplits(splitsForSymbol, asOfDate)
        .filter { it.effectiveDate.isAfter(lotBuyDate) }
        .fold(BigDecimal.ONE) { factor, split -> factor.multiply(split.ratio, FinancialConstants.DIVISION_CONTEXT) }

    /**
     * 計算 [lot] 從買進日到 [asOfDate] 的實際倍率，包含各次分割捨去畸零股的影響。
     *
     * @param transactions 這檔股票的全部交易
     * @param unitDates [findUnitDates] 的結果；[transactions] 只有一部分交易時，須以全部交易算好再傳入
     */
    fun computeSettledFactor(
        lot: InventoryLot,
        splitsForSymbol: List<StockSplit>,
        transactions: List<Transaction>,
        asOfDate: LocalDate,
        unitDates: Map<Long, LocalDate> = findUnitDates(splitsForSymbol, transactions.ofSymbol(lot.stockSymbol)),
    ): BigDecimal {
        val key = lot.positionKey(transactions.associateBy { it.id })
        val allSplits = splitsForSymbol.sortedWith(compareBy({ it.effectiveDate }, { it.id }))
        return settleSplits(
            allSplits = allSplits,
            splits = effectiveSplits(allSplits, asOfDate),
            positionTransactions = transactions.filter { it.positionKey == key },
            asOfDate = asOfDate,
            unitDates = unitDates,
        ).factorFor(lot)
    }

    /**
     * 將同一檔股票的庫存批次還原為 [asOfDate] 當時的股數，回傳順序與 [lots] 相同。
     *
     * 部位合計以交易重算的持股為準：各批的剩餘股數是平倉當時換算的，之後若補登更早的買進、補登分割，
     * 或由換算方式不同的舊版本記錄，逐批換算的合計會與實際持股不同。
     *
     * @param lots [asOfDate] 當天各部位的全部未沖銷批次；只需要其中幾批時，換算後再篩選
     * @param transactions 這檔股票的全部交易（包含 [asOfDate] 之後的），用來還原每次分割當時的整體持股；
     *   只看目前剩餘的批次無法得知分割時捨去多少（之後可能已賣出一部分）
     * @param unitDates [findUnitDates] 的結果；[transactions] 只有一部分交易時，須以全部交易算好再傳入
     */
    fun adjustLots(
        lots: List<InventoryLot>,
        splitsForSymbol: List<StockSplit>,
        transactions: List<Transaction>,
        asOfDate: LocalDate,
        unitDates: Map<Long, LocalDate> =
            findUnitDates(splitsForSymbol, transactions.ofSymbol(lots.firstOrNull()?.stockSymbol.orEmpty())),
    ): List<AdjustedInventoryLot> {
        val allSplits = splitsForSymbol.sortedWith(compareBy({ it.effectiveDate }, { it.id }))
        val splits = effectiveSplits(allSplits, asOfDate)
        val hasFutureUnit = lots.any { it.unitDate(unitDates).isAfter(asOfDate) }
        if (splits.isEmpty() && !hasFutureUnit) {
            return lots.map { it.withAdjustedShares(snapIfNearInt(it.remainingShares)) }
        }

        val txById = transactions.associateBy { it.id }
        val txsByPosition = transactions.groupBy { it.positionKey }
        val adjusted = arrayOfNulls<AdjustedInventoryLot>(lots.size)
        lots.indices.groupBy { lots[it].positionKey(txById) }.forEach { (key, indices) ->
            val settled = settleSplits(allSplits, splits, txsByPosition[key].orEmpty(), asOfDate, unitDates)
            val (splitIndices, otherIndices) = indices.partition { index ->
                val unitDate = lots[index].unitDate(unitDates)
                !unitDate.isAfter(asOfDate) && splits.any { it.effectiveDate.isAfter(unitDate) }
            }
            val otherExactShares = otherIndices.map { index ->
                val lot = lots[index]
                val factor = settled.factorFor(lot)
                if (factor.compareTo(BigDecimal.ONE) == 0) {
                    snapIfNearInt(lot.remainingShares)
                } else {
                    snapIfNearInt(lot.remainingShares.multiply(factor, FinancialConstants.DIVISION_CONTEXT))
                }
            }
            val exactShares = splitIndices.map { index ->
                lots[index].remainingShares.multiply(settled.factorFor(lots[index]), FinancialConstants.DIVISION_CONTEXT)
            }
            // 分割後才買進的批次也可能剩下小數（先賣完前一批的小數股再賣這一批），只有整個部位的合計是整數
            val otherShares = otherIndices.indices
                .filter { !lots[otherIndices[it]].buyDate.isAfter(asOfDate) }
                .fold(BigDecimal.ZERO) { acc, i -> acc.add(otherExactShares[i]) }
            // 找不到開倉交易的批次，交易重算的持股不會包含它
            val allHaveOpening = indices.all { index -> lots[index].buyTxId in txById }
            if (splitIndices.isNotEmpty()) {
                otherIndices.forEachIndexed { pos, index ->
                    adjusted[index] = lots[index].withAdjustedShares(otherExactShares[pos])
                }
                val heldShares = settled.heldShares
                    ?.takeIf { allHaveOpening && it >= otherShares }
                    ?: floorToWholeShares(exactShares.fold(otherShares, BigDecimal::add))
                val total = heldShares.subtract(otherShares).max(BigDecimal.ZERO)
                allocateShares(exactShares, total).forEachIndexed { position, shares ->
                    adjusted[splitIndices[position]] = lots[splitIndices[position]].withAdjustedShares(shares)
                }
            } else {
                val activeOtherPos = otherIndices.indices.filter { !lots[otherIndices[it]].buyDate.isAfter(asOfDate) }
                val hasClosingUpToDate = txsByPosition[key].orEmpty().any { it.isClosing && !it.date.isAfter(asOfDate) }
                val heldShares = settled.heldShares?.takeIf {
                    splits.isNotEmpty() && hasClosingUpToDate && allHaveOpening && activeOtherPos.isNotEmpty() && it > otherShares &&
                        // 分割前的那幾批都賣完了；單位有疑慮時，多出的股數可能只是多乘一次比例，不能算到其他批次
                        !mayContainPostSplitUnits(txsByPosition[key].orEmpty(), splits, asOfDate, unitDates)
                }
                if (heldShares != null) {
                    otherIndices.forEachIndexed { pos, index ->
                        adjusted[index] = lots[index].withAdjustedShares(otherExactShares[pos])
                    }
                    allocateShares(activeOtherPos.map { otherExactShares[it] }, heldShares)
                        .forEachIndexed { idx, shares ->
                            adjusted[otherIndices[activeOtherPos[idx]]] =
                                lots[otherIndices[activeOtherPos[idx]]].withAdjustedShares(shares)
                        }
                } else {
                    otherIndices.forEachIndexed { pos, index ->
                        adjusted[index] = lots[index].withAdjustedShares(otherExactShares[pos])
                    }
                }
            }
        }
        return adjusted.map { checkNotNull(it) }
    }

    /**
     * 將所有未沖銷庫存批次依標的彙總，還原股數與均價（支援選項：以現金股利降成本）
     *
     * @param transactions 批次所屬帳戶的全部交易（見 [adjustLots]）
     */
    fun adjustHoldings(
        lots: List<InventoryLot>,
        allSplits: List<StockSplit>,
        transactions: List<Transaction>,
        asOfDate: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
        receivedDividendsBySymbol: Map<String, BigDecimal> = emptyMap(),
        adjustCostWithDividendInventory: Boolean = false,
        referencePrices: Map<String, Pair<LocalDate, BigDecimal>> = emptyMap(),
    ): List<AdjustedHoldingSummary> {
        val splitsBySymbol = allSplits.groupBy { it.stockSymbol.trim().uppercase() }

        return lots
            .asSequence()
            .filter { it.remainingShares > BigDecimal.ZERO && !it.buyDate.isAfter(asOfDate) }
            .groupBy { it.stockSymbol }
            .entries
            .sortedBy { it.key }
            .mapNotNull { (symbol, symbolLots) ->
                val normSymbol = symbol.trim().uppercase()
                val symbolSplits = splitsBySymbol[normSymbol].orEmpty()
                val symbolTxs = transactions.ofSymbol(symbol)
                val refPrice = referencePrices[normSymbol] ?: referencePrices[symbol]
                val unitDates = findUnitDates(symbolSplits, symbolTxs, referencePrice = refPrice)
                val adjustedLots = adjustLots(
                    lots = symbolLots,
                    splitsForSymbol = symbolSplits,
                    transactions = symbolTxs,
                    asOfDate = asOfDate,
                    unitDates = unitDates,
                ).filter { it.adjustedRemainingShares > BigDecimal.ZERO }

                if (adjustedLots.isEmpty()) return@mapNotNull null

                val totalShares = adjustedLots.fold(BigDecimal.ZERO) { acc, item ->
                    acc.add(item.adjustedRemainingShares)
                }
                val rawCostBasis = adjustedLots.fold(BigDecimal.ZERO) { acc, item ->
                    acc.add(item.costBasis)
                }
                val dividendDeduction = if (adjustCostWithDividendInventory) {
                    receivedDividendsBySymbol[symbol] ?: BigDecimal.ZERO
                } else {
                    BigDecimal.ZERO
                }
                val effectiveCostBasis = rawCostBasis.subtract(dividendDeduction)
                val averageUnitCost = if (totalShares > BigDecimal.ZERO) {
                    effectiveCostBasis.divide(totalShares, 4, RoundingMode.HALF_UP)
                } else {
                    BigDecimal.ZERO
                }

                AdjustedHoldingSummary(
                    stockSymbol = symbol,
                    totalShares = totalShares,
                    averageUnitCost = averageUnitCost,
                    totalCostBasis = effectiveCostBasis,
                    lots = adjustedLots,
                )
            }
    }

    private fun effectiveSplits(splitsForSymbol: List<StockSplit>, asOfDate: LocalDate): List<StockSplit> =
        splitsForSymbol
            .filter { !it.effectiveDate.isAfter(asOfDate) }
            .sortedWith(compareBy({ it.effectiveDate }, { it.id }))

    /** 一次分割對某個部位的實際倍率：捨去畸零股後的股數 ÷ 分割前股數 */
    private data class SettledSplit(val effectiveDate: LocalDate, val ratio: BigDecimal)

    /** @property heldShares 基準日的持股；基準日之後還有平倉時為 null，因為各批的剩餘股數已扣掉那些平倉 */
    private class SettledPosition(
        private val allSplits: List<StockSplit>,
        private val splits: List<SettledSplit>,
        val heldShares: BigDecimal?,
        private val asOfDate: LocalDate,
        private val unitDates: Map<Long, LocalDate>,
    ) {
        fun factorFor(lot: InventoryLot): BigDecimal {
            val unitDate = lot.unitDate(unitDates)
            return if (!unitDate.isAfter(asOfDate)) {
                splits.filter { it.effectiveDate.isAfter(unitDate) }
                    .fold(BigDecimal.ONE) { factor, split -> factor.multiply(split.ratio, FinancialConstants.DIVISION_CONTEXT) }
            } else {
                allSplits.filter { it.effectiveDate.isAfter(asOfDate) && !it.effectiveDate.isAfter(unitDate) }
                    .fold(BigDecimal.ONE) { factor, split ->
                        factor.multiply(split.denominator).divide(split.numerator, FinancialConstants.DIVISION_CONTEXT)
                    }
            }
        }
    }

    private fun settleSplits(
        allSplits: List<StockSplit>,
        splits: List<StockSplit>,
        positionTransactions: List<Transaction>,
        asOfDate: LocalDate,
        unitDates: Map<Long, LocalDate>,
    ): SettledPosition {
        val trades = positionTransactions.sortedBy { it.date }
        var held = BigDecimal.ZERO
        var nextTrade = 0
        fun applyTradesWhile(isIncluded: (LocalDate) -> Boolean) {
            while (nextTrade < trades.size && isIncluded(trades[nextTrade].date)) {
                val trade = trades[nextTrade++]
                val shares = sharesOnTradeDate(trade, allSplits, unitDates)
                held = if (trade.isClosing) held.subtract(shares) else held.add(shares)
            }
        }
        val settledSplits = splits.map { split ->
            applyTradesWhile { it.isBefore(split.effectiveDate) }
            val settled = sharesAfterSplit(held, split)
            // 先登錄賣出、之後才補登分割時，還原的持股可能不是正數，只能套用原始比例
            val ratio = if (held.signum() > 0) {
                settled.divide(held, FinancialConstants.DIVISION_CONTEXT)
            } else {
                split.ratio
            }
            held = settled
            SettledSplit(split.effectiveDate, ratio)
        }
        applyTradesWhile { !it.isAfter(asOfDate) }
        val isClosedLater = trades.drop(nextTrade).any { it.isClosing }
        return SettledPosition(allSplits, settledSplits, held.takeUnless { isClosedLater }, asOfDate, unitDates)
    }

    /** 將各批股數依比例縮放，使合計等於 [total]；換算誤差併入股數最多的一批 */
    private fun allocateShares(exactShares: List<BigDecimal>, total: BigDecimal): List<BigDecimal> {
        val exactTotal = exactShares.fold(BigDecimal.ZERO, BigDecimal::add)
        if (total.signum() == 0 || exactTotal.signum() == 0) return exactShares.map { BigDecimal.ZERO }
        val allocated = exactShares.mapTo(mutableListOf()) { shares ->
            shares.multiply(total)
                .divide(exactTotal, FinancialConstants.DIVISION_CONTEXT)
                .setScale(LOT_SHARES_SCALE, RoundingMode.HALF_UP)
        }
        val largest = allocated.indices.maxBy { allocated[it] }
        val residual = total.subtract(allocated.fold(BigDecimal.ZERO, BigDecimal::add))
        allocated[largest] = allocated[largest].add(residual)
        return allocated.map(::stripFraction)
    }

    private fun InventoryLot.withAdjustedShares(shares: BigDecimal): AdjustedInventoryLot =
        AdjustedInventoryLot(
            lot = this,
            adjustedRemainingShares = shares,
            adjustedUnitCost = when {
                shares.signum() <= 0 -> BigDecimal.ZERO
                shares.compareTo(snapIfNearInt(remainingShares)) == 0 -> unitCost
                else -> remainingShares.multiply(unitCost).divide(shares, 8, RoundingMode.HALF_UP)
            },
            costBasis = remainingCost,
        )

    private fun snapIfNearInt(value: BigDecimal): BigDecimal {
        if (value <= BigDecimal.ZERO) return BigDecimal.ZERO
        val nearestInt = value.setScale(0, RoundingMode.HALF_UP)
        return if (value.subtract(nearestInt).abs() <= SNAP_EPSILON) nearestInt else stripFraction(value)
    }

    private fun stripFraction(value: BigDecimal): BigDecimal {
        val stripped = value.stripTrailingZeros()
        return if (stripped.scale() < 0) stripped.setScale(0) else stripped
    }

    companion object {
        fun isShortOriginType(tradeType: TradeType?): Boolean =
            tradeType == TradeType.SELL_SHORT ||
                tradeType == TradeType.DAY_TRADE_SHORT_SELL ||
                tradeType == TradeType.DAY_TRADE_SELL_FIRST

        /**
         * 共用多空未沖銷批次拆分：依開倉交易類型將批次分為「多單」與「空單」。
         */
        fun partitionLongShort(
            openLots: List<InventoryLot>,
            txById: Map<Long, Transaction>,
        ): Pair<List<InventoryLot>, List<InventoryLot>> =
            openLots.partition { lot -> !isShortOriginType(txById[lot.buyTxId]?.tradeType) }

        /**
         * 找出分割前的日期、卻以分割後股數記錄的交易（例如事後照券商換算過的明細補登），
         * 回傳「交易 id → 股數單位的日期」，也就是已包含的最後一次分割生效日。這些分割不能再乘一次。
         *
         * 以成交價和分割後最早一筆交易比較：依日期視為分割前單位時，漲跌幅大到不合理，視為分割後單位時則合理。
         * 比例小或相隔久而無法確定時不列入，維持依日期判斷。
         *
         * @param transactions 這檔股票的全部交易
         * @param pendingTrade 正要記錄的交易，還沒有其他分割後的交易時用來比較
         * @param referencePrice 最近的報價日期與價格，沒有任何分割後的交易時用來比較
         */
        fun findUnitDates(
            splitsForSymbol: List<StockSplit>,
            transactions: List<Transaction>,
            pendingTrade: ExecuteTradeRequest? = null,
            referencePrice: Pair<LocalDate, BigDecimal>? = null,
        ): Map<Long, LocalDate> {
            if (splitsForSymbol.isEmpty()) return emptyMap()
            val splits = splitsForSymbol.sortedWith(compareBy({ it.effectiveDate }, { it.id }))
            val firstPriceAfter = firstPricesAfter(splits, transactions, pendingTrade, referencePrice)
            return buildMap {
                transactions.forEach { trade ->
                    findUnitDate(trade.date, trade.price, splits, firstPriceAfter)?.let { put(trade.id, it) }
                }
            }
        }

        /** 判斷正要記錄的交易是否已使用分割後的股數單位 */
        fun findPendingUnitDate(
            splitsForSymbol: List<StockSplit>,
            transactions: List<Transaction>,
            pendingTrade: ExecuteTradeRequest,
            referencePrice: Pair<LocalDate, BigDecimal>? = null,
        ): LocalDate? {
            if (splitsForSymbol.isEmpty() || pendingTrade.price.signum() <= 0) return null
            val splits = splitsForSymbol.sortedWith(compareBy({ it.effectiveDate }, { it.id }))
            val firstPriceAfter = firstPricesAfter(splits, transactions, pendingTrade, referencePrice)
            return findUnitDate(pendingTrade.date, pendingTrade.price, splits, firstPriceAfter)
        }

        private fun firstPricesAfter(
            splits: List<StockSplit>,
            transactions: List<Transaction>,
            pendingTrade: ExecuteTradeRequest?,
            referencePrice: Pair<LocalDate, BigDecimal>?,
        ): List<PricePoint?> {
            val tradePrices = (
                transactions.map {
                    PricePoint(it.date, it.price, if (it.id > 0L) it.id else Long.MAX_VALUE - 1)
                } +
                    listOfNotNull(pendingTrade?.let { PricePoint(it.date, it.price, Long.MAX_VALUE) })
                )
                .filter { it.price.signum() > 0 }
                .sortedWith(compareBy<PricePoint>({ it.date }, { it.order }))
            val quote = referencePrice?.takeIf { it.second.signum() > 0 }
                ?.let { (date, price) -> PricePoint(date, price, Long.MAX_VALUE, isQuote = true) }
            // 每次分割之後、下一次分割之前最早的成交價；沒有成交才用報價
            return splits.mapIndexed { index, split ->
                val nextSplitDate = splits.getOrNull(index + 1)?.effectiveDate
                (tradePrices + listOfNotNull(quote)).firstOrNull {
                    !it.date.isBefore(split.effectiveDate) && (nextSplitDate == null || it.date.isBefore(nextSplitDate))
                }
            }
        }

        private fun findUnitDate(
            tradeDate: LocalDate,
            tradePrice: BigDecimal,
            splits: List<StockSplit>,
            firstPriceAfter: List<PricePoint?>,
        ): LocalDate? {
            if (tradePrice.signum() <= 0) return null
            var factor = BigDecimal.ONE
            var closestMove: BigDecimal? = null
            var result: LocalDate? = null
            splits.forEachIndexed { index, split ->
                if (!split.effectiveDate.isAfter(tradeDate)) return@forEachIndexed
                factor = factor.multiply(split.ratio, FinancialConstants.DIVISION_CONTEXT)
                val reference = firstPriceAfter[index] ?: return@forEachIndexed
                val change = reference.price.divide(tradePrice, FinancialConstants.DIVISION_CONTEXT)
                val elapsedDays = ChronoUnit.DAYS.between(tradeDate, reference.date)
                // 報價的日期每天往後，若採用三個月內的寬鬆標準，滿三個月那天股數會突然改變
                val days = if (reference.isQuote) elapsedDays.coerceAtLeast(SHORT_TERM_DAYS + 1) else elapsedDays
                val move = timesApart(change)
                // 有多次分割時，取漲跌最小的那一種單位
                if (isRecordedAfterSplit(change, factor, days) && (closestMove?.let { move < it } != false)) {
                    closestMove = move
                    result = split.effectiveDate
                }
            }
            return result
        }

        /** 將股數由 [unitDate] 單位除回 [tradeDate] 當時的單位 */
        fun sharesOnDate(
            shares: BigDecimal,
            tradeDate: LocalDate,
            unitDate: LocalDate?,
            splits: List<StockSplit>,
        ): BigDecimal {
            if (unitDate == null || !unitDate.isAfter(tradeDate)) return shares
            return splits
                .filter { it.effectiveDate.isAfter(tradeDate) && !it.effectiveDate.isAfter(unitDate) }
                .fold(shares) { acc, split ->
                    acc.multiply(split.denominator).divide(split.numerator, FinancialConstants.DIVISION_CONTEXT)
                }
        }

        /** 交易日當時單位的股數；以分割後股數記錄的交易要先除回比例 */
        fun sharesOnTradeDate(
            trade: Transaction,
            splits: List<StockSplit>,
            unitDates: Map<Long, LocalDate>,
        ): BigDecimal = sharesOnDate(trade.shares, trade.date, unitDates[trade.id], splits)

        private data class PricePoint(val date: LocalDate, val price: BigDecimal, val order: Long, val isQuote: Boolean = false)

        /** @param change 分割後的成交價 ÷ 這筆的成交價 */
        private fun isRecordedAfterSplit(change: BigDecimal, factor: BigDecimal, days: Long): Boolean {
            val moveIfAfterSplit = timesApart(change)
            val moveIfBeforeSplit = timesApart(change.multiply(factor, FinancialConstants.DIVISION_CONTEXT))
            val minConfidence = if (days <= SHORT_TERM_DAYS) MIN_UNIT_CONFIDENCE_SHORT_TERM else MIN_UNIT_CONFIDENCE
            val basePlausible = PLAUSIBLE_PRICE_MOVES.firstOrNull { (maxDays, _) -> days <= maxDays }?.second
                ?: PLAUSIBLE_LONG_TERM_PRICE_MOVE
            val plausibleMove = if (factor < BigDecimal.ONE) {
                basePlausible.max(REVERSE_SPLIT_MIN_PLAUSIBLE_MOVE)
            } else {
                basePlausible
            }
            return moveIfBeforeSplit > plausibleMove &&
                moveIfBeforeSplit >= moveIfAfterSplit.multiply(minConfidence)
        }

        /**
         * 是否有分割前的開倉不在 [unitDates]，但視為分割後單位時漲跌較小：不足以認定用了分割後的股數，也無法排除。
         */
        private fun mayContainPostSplitUnits(
            positionTransactions: List<Transaction>,
            splits: List<StockSplit>,
            asOfDate: LocalDate,
            unitDates: Map<Long, LocalDate>,
        ): Boolean {
            val priced = positionTransactions.filter { it.price.signum() > 0 && !it.date.isAfter(asOfDate) }.sortedBy { it.date }
            return priced.any { opening ->
                if (opening.isClosing || opening.id in unitDates) return@any false
                var factor = BigDecimal.ONE
                splits.filter { it.effectiveDate.isAfter(opening.date) }.any { split ->
                    factor = factor.multiply(split.ratio, FinancialConstants.DIVISION_CONTEXT)
                    val reference = priced.firstOrNull { !it.date.isBefore(split.effectiveDate) } ?: return@any false
                    val change = reference.price.divide(opening.price, FinancialConstants.DIVISION_CONTEXT)
                    timesApart(change) < timesApart(change.multiply(factor, FinancialConstants.DIVISION_CONTEXT))
                }
            }
        }

        /** 漲跌都以大於 1 的倍數表示：漲到 3 倍與跌到 1/3 都是 3 */
        private fun timesApart(change: BigDecimal): BigDecimal =
            change.max(BigDecimal.ONE.divide(change, FinancialConstants.DIVISION_CONTEXT))

        /** 部位在 [split] 生效當天的股數，不足 1 股的部分捨去 */
        fun sharesAfterSplit(shares: BigDecimal, split: StockSplit): BigDecimal =
            floorToWholeShares(
                shares.multiply(split.numerator).divide(split.denominator, FinancialConstants.DIVISION_CONTEXT),
            )

        /** 換算誤差造成的 99.999999… 先還原為整數，再捨去不足 1 股的部分 */
        fun floorToWholeShares(shares: BigDecimal): BigDecimal {
            if (shares <= BigDecimal.ZERO) return BigDecimal.ZERO
            val nearestInt = shares.setScale(0, RoundingMode.HALF_UP)
            return if (shares.subtract(nearestInt).abs() <= SNAP_EPSILON) {
                nearestInt
            } else {
                shares.setScale(0, RoundingMode.FLOOR)
            }
        }

        private fun InventoryLot.unitDate(unitDates: Map<Long, LocalDate>): LocalDate = unitDates[buyTxId] ?: buyDate

        private fun List<Transaction>.ofSymbol(symbol: String): List<Transaction> =
            filter { it.stockSymbol.trim().equals(symbol.trim(), ignoreCase = true) }

        private fun InventoryLot.positionKey(txById: Map<Long, Transaction>): PositionKey = PositionKey(
            accountId = accountId,
            stockSymbol = stockSymbol.trim().uppercase(),
            kind = txById[buyTxId]?.tradeType?.positionKind ?: PositionKind.SPOT,
        )

        private val SNAP_EPSILON = BigDecimal("0.000001")

        private const val LOT_SHARES_SCALE = 8

        private const val SHORT_TERM_DAYS = 90L

        /**
         * 相隔天數以內，股價漲跌仍屬合理的最大倍數。
         * 股票常在大漲途中分割（2025 年有 1 拆 4 前後十個月漲七倍的例子），正確的紀錄被誤判會少算股數，
         * 因此超過三個月就採寬鬆的上限，寧可認不出比例小的分割。
         */
        private val PLAUSIBLE_PRICE_MOVES = listOf(
            SHORT_TERM_DAYS to BigDecimal("2.5"),
            365L to BigDecimal("10"),
            1_095L to BigDecimal("15"),
            1_825L to BigDecimal("40"),
            2_920L to BigDecimal("80"),
        )

        /** 正向兩倍 ETF 從 2015 年的低點起算，十年可以漲四十幾倍，少數個股超過百倍 */
        private val PLAUSIBLE_LONG_TERM_PRICE_MOVE = BigDecimal("200")

        /** 減資或反分割多發生於大跌後，門檻須更保守 */
        private val REVERSE_SPLIT_MIN_PLAUSIBLE_MOVE = BigDecimal("8")

        /** 兩種單位的漲跌倍數至少要差這麼多才能確定 */
        private val MIN_UNIT_CONFIDENCE = BigDecimal("2.5")

        /** 三個月內漲跌有限，可以放寬；否則 1 拆 4 後跌兩成多就認不出來 */
        private val MIN_UNIT_CONFIDENCE_SHORT_TERM = BigDecimal("2")
    }
}
