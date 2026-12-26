package tw.com.investlife.domain.analytics

import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PositionKey
import tw.com.investlife.domain.model.PositionKind
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 以交易紀錄、分割、批次／沖銷明細與逐日收盤價，還原任一過去日期的「各股持股、收盤價與未沖銷成本」。
 * 供歷史市值回補（[HistoricalSnapshotBuilder]）與趨勢圖（單一股票／目前持有）共用，確保兩邊口徑一致。
 *
 * - 持股：依日期套用交易與分割，淨部位 = 多 − 空；分割在生效日當天、該日交易之前換算股數並捨去畸零股，
 *   與 [ApplyStockSplitUseCase] 一致。沒有未沖銷批次的部位一律視為 0。
 * - 成本：買進日 ≤ 當日的批次剩餘成本 ＋ 開倉日 ≤ 當日 < 平倉日的配對成本（多單為正、空單為負）。
 * - 收盤價：取當日或往前最近一筆，最多沿用 [MAX_CARRY_FORWARD_DAYS] 天；超過即視為缺價。
 */
class HoldingHistory(
    transactions: List<Transaction>,
    splits: List<StockSplit>,
    private val lots: List<InventoryLot>,
    private val matches: List<TradeLotMatch>,
    closes: List<HistoricalClose>,
) {
    data class SymbolValuation(
        val shares: BigDecimal,
        val close: BigDecimal?,
        val costBasis: BigDecimal,
    ) {
        /** 缺收盤價時為 null */
        val marketValue: BigDecimal?
            get() = close?.let { shares.multiply(it).setScale(0, RoundingMode.HALF_UP) }
    }

    private val txById = transactions.associateBy { it.id }

    private val closesBySymbol: Map<String, List<HistoricalClose>> = closes
        .groupBy { normalize(it.symbol) }
        .mapValues { (_, list) -> list.sortedBy { it.date } }

    private val validSplitsBySymbol: Map<String, List<StockSplit>> = splits
        .filter { it.numerator.signum() > 0 && it.denominator.signum() > 0 }
        .groupBy { normalize(it.stockSymbol) }

    private val unitDates: Map<Long, LocalDate> = transactions
        .groupBy { normalize(it.stockSymbol) }
        .flatMap { (symbol, list) ->
            ApplyStockSplitUseCase.findUnitDates(validSplitsBySymbol[symbol].orEmpty(), list).entries
        }
        .associate { it.key to it.value }

    // 同一天先套用分割、再套用交易
    private val events: List<PositionEvent> = buildList {
        validSplitsBySymbol.forEach { (symbol, list) ->
            list.forEach { split -> add(PositionEvent.Split(split.effectiveDate, symbol, split)) }
        }
        transactions.forEach { tx ->
            val symbol = normalize(tx.stockSymbol)
            add(PositionEvent.Trade(tx.date, symbol, tx, effectiveShares(tx, symbol)))
        }
    }.sortedWith(compareBy<PositionEvent>({ it.date }, { it.order }, { it.tieBreaker }))

    /**
     * 分割生效日之前的交易，若成交價明顯落在「分割後」的價位（較接近當日收盤 ÷ 分割比例），
     * 代表該筆是以分割後股數登錄（例如事後依券商對帳單補登），先換回分割前股數，
     * 讓之後套用分割時不會重複放大。沒有當日收盤價時，改和分割後的成交價比較（見 [ApplyStockSplitUseCase.findUnitDates]）。
     */
    private fun effectiveShares(tx: Transaction, symbol: String): BigDecimal {
        if (tx.price.signum() <= 0) return tx.shares
        val splitsAfter = validSplitsBySymbol[symbol].orEmpty()
            .filter { tx.date.isBefore(it.effectiveDate) }
            .sortedWith(compareBy({ it.effectiveDate }, { it.id }))
        if (splitsAfter.isEmpty()) return tx.shares
        val close = closeOn(symbol, tx.date)
            ?: return ApplyStockSplitUseCase.sharesOnTradeDate(tx, splitsAfter, unitDates)
        val priceToClose = tx.price.divide(close, FinancialConstants.DIVISION_CONTEXT)
        if (priceToClose in SAME_DAY_PRICE_RANGE) return tx.shares
        var factor = BigDecimal.ONE
        var bestFactor = BigDecimal.ONE
        var bestDistance = tx.price.subtract(close).abs()
        for (split in splitsAfter) {
            factor = factor.multiply(split.ratio, FinancialConstants.DIVISION_CONTEXT)
            val postSplitLevel = close.divide(factor, FinancialConstants.DIVISION_CONTEXT)
            val distance = tx.price.subtract(postSplitLevel).abs()
            if (distance < bestDistance) {
                bestDistance = distance
                bestFactor = factor
            }
        }
        return if (bestFactor.compareTo(BigDecimal.ONE) == 0) {
            tx.shares
        } else {
            tx.shares.divide(bestFactor, FinancialConstants.DIVISION_CONTEXT)
        }
    }

    /**
     * 依序計算每個日期的各股估值。
     *
     * @param dates 由舊到新排序的日期
     * @param symbols 只計算這些代號（null = 全部）
     * @return 與 [dates] 對應的「代號 → 估值」，只包含持股或成本不為 0 的代號
     */
    fun valuations(
        dates: List<LocalDate>,
        symbols: Set<String>? = null,
    ): List<Map<String, SymbolValuation>> {
        val filter = symbols?.map(::normalize)?.toSet()
        val positions = mutableMapOf<PositionKey, BigDecimal>()
        var eventIndex = 0
        return dates.map { date ->
            while (eventIndex < events.size && !events[eventIndex].date.isAfter(date)) {
                apply(events[eventIndex], positions)
                eventIndex++
            }
            openCostBasis(date, filter).entries.groupBy { it.key.stockSymbol }.mapValues { (symbol, costs) ->
                val shares = costs.sumOf { (key, _) -> signed(positions[key] ?: BigDecimal.ZERO, key) }
                SymbolValuation(
                    shares = shares,
                    close = if (shares.signum() == 0) null else closeOn(symbol, date),
                    costBasis = costs.sumOf { (key, cost) -> signed(cost, key) },
                )
            }
        }
    }

    private fun apply(event: PositionEvent, positions: MutableMap<PositionKey, BigDecimal>) {
        when (event) {
            is PositionEvent.Split -> positions.replaceAll { key, shares ->
                if (key.stockSymbol == event.symbol) ApplyStockSplitUseCase.sharesAfterSplit(shares, event.split) else shares
            }
            is PositionEvent.Trade -> {
                val key = event.tx.positionKey
                val change = if (event.tx.isClosing) event.shares.negate() else event.shares
                positions[key] = (positions[key] ?: BigDecimal.ZERO).add(change)
            }
        }
    }

    /** 當日仍有未沖銷批次的部位與其成本 */
    private fun openCostBasis(date: LocalDate, filter: Set<String>?): Map<PositionKey, BigDecimal> {
        val result = mutableMapOf<PositionKey, BigDecimal>()
        fun addCost(accountId: Long, stockSymbol: String, openTxId: Long, cost: BigDecimal) {
            val symbol = normalize(stockSymbol)
            if (filter != null && symbol !in filter) return
            val kind = txById[openTxId]?.tradeType?.positionKind ?: PositionKind.SPOT
            result.merge(PositionKey(accountId, symbol, kind), cost, BigDecimal::add)
        }
        lots.forEach { lot ->
            if (lot.buyDate.isAfter(date) || lot.remainingShares.signum() <= 0) return@forEach
            addCost(lot.accountId, lot.stockSymbol, lot.buyTxId, lot.remainingShares.multiply(lot.unitCost))
        }
        matches.forEach { match ->
            if (match.openDate.isAfter(date) || !match.closeDate.isAfter(date)) return@forEach
            addCost(match.accountId, match.stockSymbol, match.openTxId, match.allocatedCostBasis)
        }
        return result
    }

    private fun closeOn(symbol: String, date: LocalDate): BigDecimal? {
        val closes = closesBySymbol[symbol]
        if (closes.isNullOrEmpty()) return null
        var low = 0
        var high = closes.lastIndex
        var found: HistoricalClose? = null
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (closes[mid].date.isAfter(date)) {
                high = mid - 1
            } else {
                found = closes[mid]
                low = mid + 1
            }
        }
        return found?.takeIf { ChronoUnit.DAYS.between(it.date, date) <= MAX_CARRY_FORWARD_DAYS }?.close
    }

    private fun signed(value: BigDecimal, key: PositionKey): BigDecimal = when (key.kind) {
        PositionKind.SPOT, PositionKind.MARGIN -> value
        PositionKind.SHORT, PositionKind.DAY_TRADE_SHORT -> value.negate()
    }

    private sealed class PositionEvent(val date: LocalDate, val symbol: String, val order: Int, val tieBreaker: Long) {
        class Split(date: LocalDate, symbol: String, val split: StockSplit) :
            PositionEvent(date, symbol, order = 0, tieBreaker = split.id)

        /** @param shares 已換算成交易當日單位的股數（見 effectiveShares） */
        class Trade(date: LocalDate, symbol: String, val tx: Transaction, val shares: BigDecimal) :
            PositionEvent(date, symbol, order = 1, tieBreaker = tx.id)
    }

    companion object {
        /** 停牌或無成交時，最多沿用前一筆收盤價的天數 */
        const val MAX_CARRY_FORWARD_DAYS: Long = 31

        /** 漲跌幅限制 10%，成交價與同一天收盤價的比值不會超出這個範圍；範圍內不需要猜測分割單位 */
        private val SAME_DAY_PRICE_RANGE = BigDecimal("0.8")..BigDecimal("1.25")

        fun normalize(symbol: String): String = symbol.trim().uppercase()
    }
}
