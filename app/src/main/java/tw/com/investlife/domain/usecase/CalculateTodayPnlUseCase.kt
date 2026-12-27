package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.AdjustedInventoryLot
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject

/**
 * 單一標的的今日損益（未計手續費與稅）。
 *
 * @property heldLong 目前仍持有的多單
 * @property heldShort 目前仍持有的空單
 * @property closed 當日已平倉的部分
 * @property base 今日損益率的分母：開盤前部位以昨收計的淨市值（空單為負），加上當日開倉的成交金額
 */
data class SymbolTodayPnl(
    val heldLong: BigDecimal,
    val heldShort: BigDecimal,
    val closed: BigDecimal,
    val base: BigDecimal,
) {
    val total: BigDecimal get() = heldLong.add(heldShort).add(closed)
}

/**
 * 計算單一帳戶各標的的今日損益。
 *
 * 「今日」是所有報價中最新的行情日期，因此週末或開盤前看到的仍是最近交易日的損益。
 * 報價較舊的標的（例如昨天賣光後不再更新、暫停交易）視為今日尚無漲跌，以免把前一天的漲跌再算一次；
 * 今天才買進的也因為還不知道今天的價格，暫不計損益。
 *
 * 當日成交的股數從成交價起算，不是從昨收起算：
 * `期末淨股數 × 漲跌 − Σ買進股數 ×（成交價 − 昨收）+ Σ賣出股數 ×（成交價 − 昨收）`，空單以負股數計。
 * 配股沒有成交價，視為整日持有。
 */
class CalculateTodayPnlUseCase @Inject constructor(
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
) {
    /** [quotes] 須為完整報價，鍵與回傳值皆為 [normalize] 後的股票代號；沒有報價的標的不列入 */
    operator fun invoke(
        openLots: List<InventoryLot>,
        transactions: List<Transaction>,
        splits: List<StockSplit>,
        quotes: Map<String, StockQuote>,
        asOfDate: LocalDate,
    ): Map<String, SymbolTodayPnl> {
        val marketDate = marketDate(quotes.values, asOfDate)
        val lotsBySymbol = openLots
            .filter { it.remainingShares.signum() > 0 && !it.buyDate.isAfter(asOfDate) }
            .groupBy { normalize(it.stockSymbol) }
        val txsBySymbol = transactions.filter { !it.date.isAfter(asOfDate) }.groupBy { normalize(it.stockSymbol) }
        val splitsBySymbol = splits.groupBy { normalize(it.stockSymbol) }

        return (lotsBySymbol.keys + txsBySymbol.keys).mapNotNull { symbol ->
            val quote = quotes[symbol] ?: return@mapNotNull null
            symbol to calculateSymbol(
                lots = lotsBySymbol[symbol].orEmpty(),
                transactions = txsBySymbol[symbol].orEmpty(),
                splits = splitsBySymbol[symbol].orEmpty(),
                quote = quote,
                marketDate = marketDate,
            )
        }.toMap()
    }

    private fun calculateSymbol(
        lots: List<InventoryLot>,
        transactions: List<Transaction>,
        splits: List<StockSplit>,
        quote: StockQuote,
        marketDate: LocalDate,
    ): SymbolTodayPnl {
        // 手動輸入的報價沒有 quoteDate，改以寫入時間（台北時區）判斷是否過期，避免漲跌每天重複計算
        val effectiveQuoteDate = quote.quoteDate ?: quote.updatedAtEpochMillis
            .takeIf { it > 0L }
            ?.let { Instant.ofEpochMilli(it).atZone(TAIPEI_ZONE).toLocalDate() }
        val staleDate = effectiveQuoteDate?.takeIf { it.isBefore(marketDate) }
        val lastPrice = if (staleDate == null) {
            quote.lastPrice
        } else {
            quote.lastPrice.divideBy(applyStockSplitUseCase.computeSplitFactor(splits, staleDate, marketDate))
        }
        val change = if (staleDate == null) quote.changeAmount else BigDecimal.ZERO
        val previousClose = lastPrice.subtract(change)
        val txById = transactions.associateBy { it.id }

        /** 將行情日期之後的股數換算為行情日期當天的分割基準 */
        fun sharesOnMarketDate(shares: BigDecimal, date: LocalDate): BigDecimal =
            shares.divideBy(applyStockSplitUseCase.computeSplitFactor(splits, marketDate, date))

        fun heldPnl(adjustedLots: List<AdjustedInventoryLot>): BigDecimal =
            adjustedLots.fold(BigDecimal.ZERO) { acc, item ->
                val openingTx = txById[item.lot.buyTxId]
                val isOpenedOnMarketDate = item.lot.buyDate == marketDate &&
                    openingTx != null &&
                    openingTx.tradeType != TradeType.STOCK_DIVIDEND
                val pnlPerShare = when {
                    item.lot.buyDate.isAfter(marketDate) -> BigDecimal.ZERO
                    isOpenedOnMarketDate -> lastPrice.subtract(openingTx.price)
                    else -> change
                }
                acc.add(item.adjustedRemainingShares.multiply(pnlPerShare))
            }

        fun heldShares(adjustedLots: List<AdjustedInventoryLot>): BigDecimal =
            adjustedLots.fold(BigDecimal.ZERO) { acc, item ->
                acc.add(sharesOnMarketDate(item.adjustedRemainingShares, item.lot.buyDate))
            }

        val (longLots, shortLots) = ApplyStockSplitUseCase.partitionLongShort(lots, txById)
        val referencePrice = quote.quoteDate
            ?.takeIf { quote.lastPrice.signum() > 0 }
            ?.let { it to quote.lastPrice }
        val unitDates = ApplyStockSplitUseCase.findUnitDates(splits, transactions, referencePrice = referencePrice)
        val adjustedLong = applyStockSplitUseCase.adjustLots(longLots, splits, transactions, marketDate, unitDates)
        val adjustedShort = applyStockSplitUseCase.adjustLots(shortLots, splits, transactions, marketDate, unitDates)
        val heldLong = heldPnl(adjustedLong)
        val heldShort = heldPnl(adjustedShort).negate()

        var closingShares = heldShares(adjustedLong).subtract(heldShares(adjustedShort))
        for (tx in transactions) {
            if (tx.date.isAfter(marketDate)) {
                // 行情日期之後的成交不屬於這一天，還原回當天的股數
                closingShares = closingShares.subtract(tx.signed(sharesOnMarketDate(tx.shares, tx.date)))
            }
        }

        var total = closingShares.multiply(change)
        var openingShares = closingShares
        var openedAmount = BigDecimal.ZERO
        for (tx in transactions) {
            if (tx.date != marketDate || tx.tradeType == TradeType.STOCK_DIVIDEND) continue
            val signedShares = tx.signed(tx.shares)
            total = total.subtract(signedShares.multiply(tx.price.subtract(previousClose)))
            openingShares = openingShares.subtract(signedShares)
            if (!tx.isClosing) {
                openedAmount = openedAmount.add(tx.shares.multiply(tx.price))
            }
        }

        val hasMarketPrice = staleDate == null
        return SymbolTodayPnl(
            heldLong = if (hasMarketPrice) roundToDollar(heldLong) else BigDecimal.ZERO,
            heldShort = if (hasMarketPrice) roundToDollar(heldShort) else BigDecimal.ZERO,
            closed = roundToDollar(total.subtract(heldLong).subtract(heldShort)),
            base = openingShares.multiply(previousClose).add(openedAmount),
        )
    }

    companion object {
        /** 所有報價中最新的行情日期；都沒有行情日期時用估值日 */
        fun marketDate(quotes: Collection<StockQuote>, asOfDate: LocalDate): LocalDate =
            quotes.mapNotNull { it.quoteDate }.maxOrNull() ?: asOfDate

        fun normalize(symbol: String): String = symbol.trim().uppercase()

        private fun Transaction.signed(value: BigDecimal): BigDecimal =
            if (tradeType.isBuySide) value else value.negate()

        private fun BigDecimal.divideBy(factor: BigDecimal): BigDecimal =
            if (factor.compareTo(BigDecimal.ONE) == 0) this else divide(factor, FinancialConstants.DIVISION_CONTEXT)

        private fun roundToDollar(value: BigDecimal): BigDecimal = value.setScale(0, RoundingMode.HALF_UP)
    }
}
