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
     */
    fun computeSettledFactor(
        lot: InventoryLot,
        splitsForSymbol: List<StockSplit>,
        transactions: List<Transaction>,
        asOfDate: LocalDate,
    ): BigDecimal {
        val key = lot.positionKey(transactions.associateBy { it.id })
        return settleSplits(
            splits = effectiveSplits(splitsForSymbol, asOfDate),
            positionTransactions = transactions.filter { it.positionKey == key },
            asOfDate = asOfDate,
        ).factorFor(lot)
    }

    /**
     * 將同一檔股票的庫存批次還原為 [asOfDate] 當時的股數，回傳順序與 [lots] 相同。
     *
     * 部位合計以交易重算的持股為準：各批的剩餘股數是平倉當時換算的，之後若補登更早的買進、補登分割，
     * 或由換算方式不同的舊版本記錄，逐批換算的合計會與實際持股不同。
     * 但重算的持股超過這些批次買進時的股數，又不是補登分割造成的，表示交易與批次對不起來
     * （例如分割前的交易以分割後的股數記錄，重算會多乘一次比例），此時以批次為準，不把多出來的股數分給其他批次。
     *
     * @param lots [asOfDate] 當天各部位的全部未沖銷批次；只需要其中幾批時，換算後再篩選
     * @param transactions 這檔股票的全部交易（包含 [asOfDate] 之後的），用來還原每次分割當時的整體持股；
     *   只看目前剩餘的批次無法得知分割時捨去多少（之後可能已賣出一部分）
     */
    fun adjustLots(
        lots: List<InventoryLot>,
        splitsForSymbol: List<StockSplit>,
        transactions: List<Transaction>,
        asOfDate: LocalDate,
    ): List<AdjustedInventoryLot> {
        val splits = effectiveSplits(splitsForSymbol, asOfDate)
        if (splits.none { split -> lots.any { it.buyDate.isBefore(split.effectiveDate) } }) {
            return lots.map { it.withAdjustedShares(snapIfNearInt(it.remainingShares)) }
        }

        val txById = transactions.associateBy { it.id }
        val txsByPosition = transactions.groupBy { it.positionKey }
        val adjusted = arrayOfNulls<AdjustedInventoryLot>(lots.size)
        lots.indices.groupBy { lots[it].positionKey(txById) }.forEach { (key, indices) ->
            val (splitIndices, otherIndices) = indices.partition { index ->
                splits.any { it.effectiveDate.isAfter(lots[index].buyDate) }
            }
            otherIndices.forEach { adjusted[it] = lots[it].withAdjustedShares(snapIfNearInt(lots[it].remainingShares)) }

            val settled = settleSplits(splits, txsByPosition[key].orEmpty(), asOfDate)
            val exactShares = splitIndices.map { index ->
                lots[index].remainingShares.multiply(settled.factorFor(lots[index]), FinancialConstants.DIVISION_CONTEXT)
            }
            // 分割後才買進的批次也可能剩下小數（先賣完前一批的小數股再賣這一批），只有整個部位的合計是整數
            val otherShares = otherIndices.filter { !lots[it].buyDate.isAfter(asOfDate) }.sumOf { lots[it].remainingShares }
            val maxSplitShares = splitIndices.sumOf { index ->
                lots[index].originalShares.multiply(settled.factorFor(lots[index]), FinancialConstants.DIVISION_CONTEXT)
            }.add(roundingAllowance(splits))
            // 找不到開倉交易的批次，交易重算的持股不會包含它
            val heldShares = settled.heldShares
                ?.takeIf { indices.all { index -> lots[index].buyTxId in txById } && it >= otherShares }
                ?.takeIf {
                    it.subtract(otherShares) <= maxSplitShares ||
                        isSplitRecordedAfterClosing(splits, txsByPosition[key].orEmpty())
                }
                ?: floorToWholeShares(exactShares.fold(otherShares, BigDecimal::add))
            val total = heldShares.subtract(otherShares).max(BigDecimal.ZERO)
            allocateShares(exactShares, total).forEachIndexed { position, shares ->
                adjusted[splitIndices[position]] = lots[splitIndices[position]].withAdjustedShares(shares)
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
    ): List<AdjustedHoldingSummary> {
        val splitsBySymbol = allSplits.groupBy { it.stockSymbol.trim().uppercase() }

        return lots
            .asSequence()
            .filter { it.remainingShares > BigDecimal.ZERO && !it.buyDate.isAfter(asOfDate) }
            .groupBy { it.stockSymbol }
            .entries
            .sortedBy { it.key }
            .mapNotNull { (symbol, symbolLots) ->
                val adjustedLots = adjustLots(
                    lots = symbolLots,
                    splitsForSymbol = splitsBySymbol[symbol.trim().uppercase()].orEmpty(),
                    transactions = transactions,
                    asOfDate = asOfDate,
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
    private class SettledPosition(private val splits: List<SettledSplit>, val heldShares: BigDecimal?) {
        fun factorFor(lot: InventoryLot): BigDecimal =
            splits.filter { it.effectiveDate.isAfter(lot.buyDate) }
                .fold(BigDecimal.ONE) { factor, split -> factor.multiply(split.ratio, FinancialConstants.DIVISION_CONTEXT) }
    }

    private fun settleSplits(
        splits: List<StockSplit>,
        positionTransactions: List<Transaction>,
        asOfDate: LocalDate,
    ): SettledPosition {
        val trades = positionTransactions.sortedBy { it.date }
        var held = BigDecimal.ZERO
        var nextTrade = 0
        fun applyTradesWhile(isIncluded: (LocalDate) -> Boolean) {
            while (nextTrade < trades.size && isIncluded(trades[nextTrade].date)) {
                val trade = trades[nextTrade++]
                held = if (trade.isClosing) held.subtract(trade.shares) else held.add(trade.shares)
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
        return SettledPosition(settledSplits, held.takeUnless { isClosedLater })
    }

    /** 分割後有平倉，而且分割前的開倉價格都是分割前的價位：平倉後才補登分割，批次少扣了比例 */
    private fun isSplitRecordedAfterClosing(splits: List<StockSplit>, positionTransactions: List<Transaction>): Boolean {
        val firstSplitDate = splits.minOf { it.effectiveDate }
        val closings = positionTransactions.filter { it.isClosing && !it.date.isBefore(firstSplitDate) }
        return closings.isNotEmpty() && positionTransactions.none { opening ->
            !opening.isClosing && closings.any { closing ->
                hasPostSplitPrice(opening, closing, computeSplitFactor(splits, opening.date, closing.date))
            }
        }
    }

    /** 每次分割捨去不足 1 股的差異，經過之後各次分割放大後的上限 */
    private fun roundingAllowance(splits: List<StockSplit>): BigDecimal =
        splits.fold(BigDecimal.ZERO) { allowance, split ->
            allowance.multiply(split.ratio, FinancialConstants.DIVISION_CONTEXT).add(BigDecimal.ONE)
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
         * 分割前開倉的成交價是否已是分割後的價位：平倉價 ÷ 開倉價較接近 1，而不是較接近 1 ÷ [factor]。
         * 比例接近 1 的分割與減資分不出是單位不同還是漲跌，一律視為否。
         */
        fun hasPostSplitPrice(opening: Transaction, closing: Transaction, factor: BigDecimal): Boolean {
            if (opening.price.signum() <= 0 || closing.price.signum() <= 0) return false
            val priceRatio = closing.price.divide(opening.price, FinancialConstants.DIVISION_CONTEXT)
            val versusSplit = priceRatio.multiply(priceRatio).multiply(factor)
            return when {
                factor >= MIN_DISTINCT_SPLIT_FACTOR -> versusSplit > BigDecimal.ONE
                factor <= MAX_DISTINCT_REVERSE_FACTOR -> versusSplit < BigDecimal.ONE
                else -> false
            }
        }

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

        private fun InventoryLot.positionKey(txById: Map<Long, Transaction>): PositionKey = PositionKey(
            accountId = accountId,
            stockSymbol = stockSymbol.trim().uppercase(),
            kind = txById[buyTxId]?.tradeType?.positionKind ?: PositionKind.SPOT,
        )

        private val SNAP_EPSILON = BigDecimal("0.000001")

        private val MIN_DISTINCT_SPLIT_FACTOR = BigDecimal("2")
        private val MAX_DISTINCT_REVERSE_FACTOR = BigDecimal("0.5")

        private const val LOT_SHARES_SCALE = 8
    }
}
