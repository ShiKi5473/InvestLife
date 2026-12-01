package tw.com.investlife.domain.analytics

import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

/**
 * 以交易紀錄與歷史收盤價重建過去每個交易日的帳戶快照（純函式，不存取資料庫）。
 *
 * - 持股、收盤價與成本：由 [HoldingHistory] 還原（與趨勢圖共用同一套口徑）。
 * - 現金：與 CalculateAccountMetricsUseCase 相同口徑（期初本金、資金異動、交易現金流、質押入帳、已發股利）。
 * - 淨資產：只在帳戶從未使用融資／融券時計算（歷史融資餘額與融券擔保無法可靠還原），否則為 null。
 * - 任一持有中的股票在當日（含往前 [MAX_CARRY_FORWARD_DAYS] 天）找不到收盤價時，略過該日，不寫入錯誤市值。
 */
class HistoricalSnapshotBuilder @Inject constructor() {

    data class AccountLedger(
        val account: Account,
        val transactions: List<Transaction>,
        val lots: List<InventoryLot>,
        val matches: List<TradeLotMatch>,
        val cashFlows: List<CashFlow>,
        val dividends: List<Dividend>,
        val pledgeLoans: List<PledgeLoan>,
        val pledgeEvents: List<PledgeLoanEvent>,
    )

    fun build(
        ledger: AccountLedger,
        splits: List<StockSplit>,
        closes: List<HistoricalClose>,
        dates: List<LocalDate>,
        skipDates: Set<LocalDate> = emptySet(),
    ): List<DailySnapshot> {
        val account = ledger.account
        val sortedDates = dates.distinct().sorted().filter { !it.isBefore(account.initialDate) }
        if (sortedDates.isEmpty()) return emptyList()

        val usesLeverage = ledger.transactions.any { it.tradeType in LEVERAGE_TYPES }
        val loanIds = ledger.pledgeLoans.filter { it.accountId == account.id }.map { it.id }.toSet()
        val pledgeEvents = ledger.pledgeEvents.filter { it.loanId in loanIds }

        val history = HoldingHistory(
            transactions = ledger.transactions,
            splits = splits,
            lots = ledger.lots,
            matches = ledger.matches,
            closes = closes,
        )
        val valuationsByDate = sortedDates.zip(history.valuations(sortedDates))

        return valuationsByDate.mapNotNull { (date, valuations) ->
            if (date in skipDates) return@mapNotNull null

            // 1. 市值：任一持有中的股票缺收盤價就略過該日
            var marketValue = BigDecimal.ZERO
            for (valuation in valuations.values) {
                if (valuation.shares.signum() == 0) continue
                val mv = valuation.marketValue ?: return@mapNotNull null
                marketValue = marketValue.add(mv)
            }

            // 2. 成本：當日仍未沖銷部分（多單為正、空單為負）
            val totalCost = valuations.values
                .fold(BigDecimal.ZERO) { acc, v -> acc.add(v.costBasis) }
                .setScale(0, RoundingMode.HALF_UP)

            // 3. 現金與質押未償本金
            val cashBalance = cashBalanceOn(ledger, pledgeEvents, date)
            val pledgeOutstanding = pledgeOutstandingOn(pledgeEvents, date)
            val liabilities = if (usesLeverage) null else pledgeOutstanding
            val netAssetValue = liabilities?.let { cashBalance.add(marketValue).subtract(it) }

            DailySnapshot(
                date = date,
                accountId = account.id,
                totalMarketValue = marketValue,
                totalCost = totalCost,
                cashBalance = cashBalance,
                netAssetValue = netAssetValue,
                totalLiabilities = liabilities,
                isEstimated = true,
            )
        }
    }

    private fun cashBalanceOn(
        ledger: AccountLedger,
        pledgeEvents: List<PledgeLoanEvent>,
        date: LocalDate,
    ): BigDecimal {
        var cash = ledger.account.initialCapital
        ledger.cashFlows.filter { !it.date.isAfter(date) }.forEach { cf ->
            cash = when (cf.type) {
                CashFlowType.ADD_CAPITAL, CashFlowType.REPLENISH -> cash.add(cf.amount)
                CashFlowType.WITHDRAW_CAPITAL, CashFlowType.WITHDRAW_PROFIT -> cash.subtract(cf.amount)
            }
        }
        ledger.transactions.filter { !it.date.isAfter(date) }.forEach { tx -> cash = cash.add(tx.signedCashFlow) }
        pledgeEvents.filter { it.affectsAccountCash && !it.date.isAfter(date) }.forEach { event ->
            cash = when (event.type) {
                PledgeLoanEventType.DRAW -> cash.add(event.amount)
                PledgeLoanEventType.REPAY, PledgeLoanEventType.INTEREST, PledgeLoanEventType.FEE ->
                    cash.subtract(event.amount)
            }
        }
        ledger.dividends.filter { !it.payDate.isAfter(date) }.forEach { dividend -> cash = cash.add(dividend.netCash) }
        return cash
    }

    private fun pledgeOutstandingOn(pledgeEvents: List<PledgeLoanEvent>, date: LocalDate): BigDecimal =
        pledgeEvents
            .filter { !it.date.isAfter(date) }
            .groupBy { it.loanId }
            .values
            .fold(BigDecimal.ZERO) { acc, events ->
                val draws = events.filter { it.type == PledgeLoanEventType.DRAW }
                    .fold(BigDecimal.ZERO) { sum, e -> sum.add(e.amount) }
                val repays = events.filter { it.type == PledgeLoanEventType.REPAY }
                    .fold(BigDecimal.ZERO) { sum, e -> sum.add(e.amount) }
                acc.add(draws.subtract(repays).max(BigDecimal.ZERO))
            }

    companion object {
        /** 停牌或無成交時，最多沿用前一筆收盤價的天數 */
        const val MAX_CARRY_FORWARD_DAYS: Long = HoldingHistory.MAX_CARRY_FORWARD_DAYS

        private val LEVERAGE_TYPES = setOf(
            TradeType.BUY_MARGIN,
            TradeType.SELL_MARGIN,
            TradeType.SELL_SHORT,
            TradeType.BUY_SHORT,
            TradeType.DAY_TRADE_MARGIN_BUY,
            TradeType.DAY_TRADE_SHORT_SELL,
        )

        fun normalize(symbol: String): String = HoldingHistory.normalize(symbol)
    }
}
