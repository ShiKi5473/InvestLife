package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.AdjustedHoldingSummary
import tw.com.investlife.domain.model.AdjustedInventoryLot
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

/**
 * 動態還原股票分割／反分割比例的 UseCase。
 * 查詢歷史持股與均價時，將交易日之後生效的 StockSplitEntity 比例累乘，不修改資料庫中的原始紀錄。
 */
class ApplyStockSplitUseCase @Inject constructor() {

    private fun applicableSplits(
        splitsForSymbol: List<StockSplit>,
        lotBuyDate: LocalDate,
        asOfDate: LocalDate,
    ): List<StockSplit> = splitsForSymbol
        .asSequence()
        .filter { split ->
            split.effectiveDate.isAfter(lotBuyDate) &&
                !split.effectiveDate.isAfter(asOfDate) &&
                split.numerator > BigDecimal.ZERO &&
                split.denominator > BigDecimal.ZERO
        }
        .sortedWith(compareBy<StockSplit> { it.effectiveDate }.thenBy { it.id })
        .toList()

    private fun snapIfNearInt(value: BigDecimal): BigDecimal {
        if (value <= BigDecimal.ZERO) return BigDecimal.ZERO
        val nearestInt = value.setScale(0, RoundingMode.HALF_UP)
        if (value.subtract(nearestInt).abs() <= SNAP_EPSILON) {
            return nearestInt
        }
        val stripped = value.stripTrailingZeros()
        return if (stripped.scale() < 0) stripped.setScale(0) else stripped
    }

    private fun normalizePostSplitShares(raw: BigDecimal): BigDecimal {
        if (raw <= BigDecimal.ZERO) return BigDecimal.ZERO
        val nearestInt = raw.setScale(0, RoundingMode.HALF_UP)
        if (raw.subtract(nearestInt).abs() <= SNAP_EPSILON) {
            return nearestInt
        }
        return raw.setScale(0, RoundingMode.FLOOR)
    }

    /**
     * 計算單一交易／庫存日期在指定基準日前的累積分割倍率：
     * factor = ∏ (numerator / denominator)，條件為 lotDate < split.effectiveDate <= asOfDate
     */
    fun computeSplitFactor(
        splitsForSymbol: List<StockSplit>,
        lotBuyDate: LocalDate,
        asOfDate: LocalDate,
    ): BigDecimal {
        var factor = BigDecimal.ONE
        for (split in applicableSplits(splitsForSymbol, lotBuyDate, asOfDate)) {
            val ratio = split.numerator.divide(
                split.denominator,
                FinancialConstants.DIVISION_CONTEXT,
            )
            factor = factor.multiply(ratio, FinancialConstants.DIVISION_CONTEXT)
        }
        return factor
    }

    /**
     * 將單筆 InventoryLot 依分割倍率動態還原為顯示與估值用庫存批次
     */
    fun adjustLot(
        lot: InventoryLot,
        splitsForSymbol: List<StockSplit>,
        asOfDate: LocalDate = LocalDate.now(),
    ): AdjustedInventoryLot {
        val activeSplits = applicableSplits(splitsForSymbol, lot.buyDate, asOfDate)
        var factor = BigDecimal.ONE
        for (split in activeSplits) {
            val ratio = split.numerator.divide(
                split.denominator,
                FinancialConstants.DIVISION_CONTEXT,
            )
            factor = factor.multiply(ratio, FinancialConstants.DIVISION_CONTEXT)
        }

        val rawCostBasis = lot.remainingShares.multiply(lot.unitCost)
        val costBasis = rawCostBasis.setScale(0, RoundingMode.HALF_UP)

        val adjustedOriginal: BigDecimal
        val adjustedRemaining: BigDecimal
        val adjustedUnitCost: BigDecimal

        if (activeSplits.isEmpty()) {
            adjustedOriginal = snapIfNearInt(lot.originalShares)
            adjustedRemaining = snapIfNearInt(lot.remainingShares)
            adjustedUnitCost = if (adjustedRemaining > BigDecimal.ZERO) {
                lot.unitCost
            } else {
                BigDecimal.ZERO
            }
        } else {
            var currentOriginal = lot.originalShares
            for (split in activeSplits) {
                val ratio = split.numerator.divide(
                    split.denominator,
                    FinancialConstants.DIVISION_CONTEXT,
                )
                currentOriginal = normalizePostSplitShares(
                    currentOriginal.multiply(ratio, FinancialConstants.DIVISION_CONTEXT),
                )
            }
            adjustedOriginal = currentOriginal

            adjustedRemaining = when {
                lot.remainingShares <= BigDecimal.ZERO ||
                    adjustedOriginal <= BigDecimal.ZERO ||
                    lot.originalShares <= BigDecimal.ZERO -> BigDecimal.ZERO
                lot.remainingShares.compareTo(lot.originalShares) == 0 -> adjustedOriginal
                else -> normalizePostSplitShares(
                    lot.remainingShares
                        .multiply(adjustedOriginal, FinancialConstants.DIVISION_CONTEXT)
                        .divide(lot.originalShares, FinancialConstants.DIVISION_CONTEXT),
                )
            }

            adjustedUnitCost = if (adjustedRemaining > BigDecimal.ZERO) {
                rawCostBasis.divide(adjustedRemaining, 8, RoundingMode.HALF_UP)
            } else {
                BigDecimal.ZERO
            }
        }

        return AdjustedInventoryLot(
            lot = lot,
            splitFactor = factor,
            adjustedOriginalShares = adjustedOriginal,
            adjustedRemainingShares = adjustedRemaining,
            adjustedUnitCost = adjustedUnitCost,
            costBasis = costBasis,
        )
    }

    /**
     * 將所有未沖銷庫存批次依標的彙總，還原股數與均價（支援選項：以現金股利降成本）
     */
    fun adjustHoldings(
        lots: List<InventoryLot>,
        allSplits: List<StockSplit>,
        asOfDate: LocalDate = LocalDate.now(),
        receivedDividendsBySymbol: Map<String, BigDecimal> = emptyMap(),
        adjustCostWithDividendInventory: Boolean = false,
    ): List<AdjustedHoldingSummary> {
        val splitsBySymbol = allSplits.groupBy { it.stockSymbol }

        return lots
            .asSequence()
            .filter { it.remainingShares > BigDecimal.ZERO && !it.buyDate.isAfter(asOfDate) }
            .groupBy { it.stockSymbol }
            .entries
            .sortedBy { it.key }
            .mapNotNull { (symbol, symbolLots) ->
                val symbolSplits = splitsBySymbol[symbol].orEmpty()
                val adjustedLots = symbolLots
                    .map { lot -> adjustLot(lot = lot, splitsForSymbol = symbolSplits, asOfDate = asOfDate) }
                    .filter { it.adjustedRemainingShares > BigDecimal.ZERO }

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
            txById: Map<Long, tw.com.investlife.domain.model.Transaction>,
        ): Pair<List<InventoryLot>, List<InventoryLot>> =
            openLots.partition { lot -> !isShortOriginType(txById[lot.buyTxId]?.tradeType) }

        private val SNAP_EPSILON = BigDecimal("0.000001")
    }
}
