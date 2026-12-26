package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.math.BigDecimalMath
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.Transaction
import java.math.BigDecimal
import java.math.RoundingMode
import javax.inject.Inject

/**
 * 現金股利歸屬拆分結果（避免庫存成本扣減與已實現損益重複計算）
 */
data class DividendAllocationResult(
    val inventoryPortionBySymbol: Map<String, BigDecimal> = emptyMap(),
    val soldPortionBySymbol: Map<String, BigDecimal> = emptyMap(),
    val inventoryPortionByDividendId: Map<Long, BigDecimal> = emptyMap(),
    val soldPortionByDividendId: Map<Long, BigDecimal> = emptyMap(),
)

/**
 * 依除息日前買進且目前仍未沖銷的庫存比例，將每筆現金股利拆分為「仍持有部分」與「已賣出部分」。
 */
class AllocateDividendUseCase @Inject constructor(
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
) {
    operator fun invoke(
        dividends: List<Dividend>,
        longOpenLots: List<InventoryLot>,
        allSplits: List<StockSplit>,
        transactions: List<Transaction>,
    ): DividendAllocationResult {
        if (dividends.isEmpty()) return DividendAllocationResult()

        val lotsByAccountAndSymbol = longOpenLots
            .filter { it.remainingShares > BigDecimal.ZERO }
            .groupBy { it.accountId to it.stockSymbol.trim().uppercase() }
        val splitsBySymbol = allSplits.groupBy { it.stockSymbol.trim().uppercase() }
        val transactionsBySymbol = transactions.groupBy { it.stockSymbol.trim().uppercase() }
        val unitDatesBySymbol = mutableMapOf<String, Map<Long, java.time.LocalDate>>()

        val invBySymbol = linkedMapOf<String, BigDecimal>()
        val soldBySymbol = linkedMapOf<String, BigDecimal>()
        val invByDivId = linkedMapOf<Long, BigDecimal>()
        val soldByDivId = linkedMapOf<Long, BigDecimal>()

        for (div in dividends) {
            val symbol = div.stockSymbol.trim().uppercase()
            val symbolSplits = splitsBySymbol[symbol].orEmpty()
            val symbolTxs = transactionsBySymbol[symbol].orEmpty()
            val unitDates = unitDatesBySymbol.getOrPut(symbol) {
                ApplyStockSplitUseCase.findUnitDates(symbolSplits, symbolTxs)
            }
            val stillHeldAtExDate = applyStockSplitUseCase.adjustLots(
                lots = lotsByAccountAndSymbol[div.accountId to symbol].orEmpty()
                    .filter { !it.buyDate.isAfter(div.exDate) },
                splitsForSymbol = symbolSplits,
                transactions = symbolTxs,
                asOfDate = div.exDate,
                unitDates = unitDates,
            )
                // 除息日當天買進不參與當次除息
                .filter { it.lot.buyDate.isBefore(div.exDate) }
                .sumOf { it.adjustedRemainingShares }

            val ratio = if (div.heldShares.signum() <= 0 || stillHeldAtExDate.signum() <= 0) {
                BigDecimal.ZERO
            } else {
                BigDecimal.ONE.min(
                    stillHeldAtExDate.divide(div.heldShares, BigDecimalMath.MATH_CONTEXT),
                )
            }

            val invPortion = div.netCash
                .multiply(ratio, BigDecimalMath.MATH_CONTEXT)
                .setScale(0, RoundingMode.HALF_UP)
            val soldPortion = div.netCash.subtract(invPortion)

            invBySymbol[symbol] = (invBySymbol[symbol] ?: BigDecimal.ZERO).add(invPortion)
            soldBySymbol[symbol] = (soldBySymbol[symbol] ?: BigDecimal.ZERO).add(soldPortion)
            if (div.id > 0L) {
                invByDivId[div.id] = invPortion
                soldByDivId[div.id] = soldPortion
            }
        }

        return DividendAllocationResult(
            inventoryPortionBySymbol = invBySymbol,
            soldPortionBySymbol = soldBySymbol,
            inventoryPortionByDividendId = invByDivId,
            soldPortionByDividendId = soldByDivId,
        )
    }
}
