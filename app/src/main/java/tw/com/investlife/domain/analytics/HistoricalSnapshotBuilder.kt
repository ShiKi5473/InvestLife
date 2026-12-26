package tw.com.investlife.domain.analytics

import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanPayment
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
import tw.com.investlife.domain.usecase.LiabilityMath
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

/**
 * 以交易紀錄與歷史收盤價重建過去每個交易日的帳戶快照（純函式，不存取資料庫）。
 *
 * - 持股、收盤價與成本：由 [HoldingHistory] 還原（與趨勢圖共用同一套口徑）。
 * - 現金：與 CalculateAccountMetricsUseCase 相同口徑（期初本金、資金異動、交易現金流、質押入帳、已發股利）。
 * - 負債與淨資產：還原各日質押未償本金、融資未償金額與融券擔保應收，
 *   與 CalculateAccountMetricsUseCase 相同口徑計算 `totalLiabilities` 與 `netAssetValue`。
 *   呼叫端須於 [AccountLedger.lots] 傳入該帳戶全部批次（含已平倉剩餘 0 股）。
 * - 任一持有中的股票在當日（含往前 [MAX_CARRY_FORWARD_DAYS] 天）找不到收盤價時，略過該日，不寫入錯誤市值。
 */
class HistoricalSnapshotBuilder @Inject constructor() {

    private data class LeverageLotState(
        val lot: InventoryLot,
        val openTx: Transaction,
        val preSplitMatches: List<Pair<LocalDate, BigDecimal>>,
    )

    data class AccountLedger(
        val account: Account,
        val transactions: List<Transaction>,
        val lots: List<InventoryLot>,
        val matches: List<TradeLotMatch>,
        val cashFlows: List<CashFlow>,
        val dividends: List<Dividend>,
        val pledgeLoans: List<PledgeLoan>,
        val pledgeEvents: List<PledgeLoanEvent>,
        val creditLoans: List<CreditLoan> = emptyList(),
        val creditPayments: List<CreditLoanPayment> = emptyList(),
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

        val txById = ledger.transactions.associateBy { it.id }
        val validSplitsBySymbol = splits
            .filter { it.numerator.signum() > 0 && it.denominator.signum() > 0 }
            .groupBy { normalize(it.stockSymbol) }
        val matchesByLotId = ledger.matches.groupBy { it.lotId }
        val leverageLots = ledger.lots.mapNotNull { lot ->
            val openTx = txById[lot.buyTxId] ?: return@mapNotNull null
            if ((openTx.tradeType == TradeType.BUY_MARGIN || openTx.tradeType == TradeType.SELL_SHORT) &&
                openTx.leverageAmount.signum() > 0 &&
                lot.originalShares.signum() > 0
            ) {
                val symbolSplits = validSplitsBySymbol[normalize(lot.stockSymbol)].orEmpty()
                val preSplitMatches = LiabilityMath.matchSharesToPreSplit(
                    lot = lot,
                    matchesForLot = matchesByLotId[lot.id].orEmpty(),
                    splitsForSymbol = symbolSplits,
                    transactions = ledger.transactions,
                )
                LeverageLotState(lot = lot, openTx = openTx, preSplitMatches = preSplitMatches)
            } else {
                null
            }
        }

        val loanIds = ledger.pledgeLoans.filter { it.accountId == account.id }.map { it.id }.toSet()
        val pledgeEvents = ledger.pledgeEvents.filter { it.loanId in loanIds }
        val accountCreditLoans = ledger.creditLoans.filter { it.depositAccountId == account.id }
        val accountCreditLoanIds = accountCreditLoans.map { it.id }.toSet()
        val accountCreditPayments = ledger.creditPayments.filter { it.loanId in accountCreditLoanIds }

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

            // 3. 現金、質押／信貸／融資負債與融券擔保應收
            val cashBalance = cashBalanceOn(
                ledger = ledger,
                pledgeEvents = pledgeEvents,
                creditLoans = accountCreditLoans,
                creditPayments = accountCreditPayments,
                date = date,
            )
            val pledgeOutstanding = LiabilityMath.pledgeOutstanding(
                pledgeEvents.filter { !it.date.isAfter(date) },
            )
            val creditOutstanding = LiabilityMath.creditLoanOutstanding(
                loans = accountCreditLoans,
                payments = accountCreditPayments,
                asOfDate = date,
            )
            var marginOutstanding = BigDecimal.ZERO
            var shortCollateral = BigDecimal.ZERO
            for (state in leverageLots) {
                val remaining = LiabilityMath.reconstructRemainingSharesOn(
                    lot = state.lot,
                    preSplitMatches = state.preSplitMatches,
                    asOfDate = date,
                )
                if (remaining.signum() <= 0) continue
                marginOutstanding = marginOutstanding.add(
                    LiabilityMath.marginLoanLeft(state.openTx, remaining, state.lot.originalShares),
                )
                shortCollateral = shortCollateral.add(
                    LiabilityMath.shortCollateralLeft(state.openTx, remaining, state.lot.originalShares),
                )
            }
            val totalLiabilities = pledgeOutstanding
                .add(marginOutstanding)
                .add(creditOutstanding)
            val netAssetValue = cashBalance
                .add(marketValue)
                .add(shortCollateral)
                .subtract(totalLiabilities)

            DailySnapshot(
                date = date,
                accountId = account.id,
                totalMarketValue = marketValue,
                totalCost = totalCost,
                cashBalance = cashBalance,
                netAssetValue = netAssetValue,
                totalLiabilities = totalLiabilities,
                isEstimated = true,
            )
        }
    }

    private fun cashBalanceOn(
        ledger: AccountLedger,
        pledgeEvents: List<PledgeLoanEvent>,
        creditLoans: List<CreditLoan>,
        creditPayments: List<CreditLoanPayment>,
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
        cash = cash.add(
            LiabilityMath.creditLoanAccountCashImpact(
                loans = creditLoans,
                payments = creditPayments,
                accountId = ledger.account.id,
                asOfDate = date,
            ),
        )
        ledger.dividends.filter { !it.payDate.isAfter(date) }.forEach { dividend -> cash = cash.add(dividend.netCash) }
        return cash
    }

    companion object {
        /** 停牌或無成交時，最多沿用前一筆收盤價的天數 */
        const val MAX_CARRY_FORWARD_DAYS: Long = HoldingHistory.MAX_CARRY_FORWARD_DAYS

        fun normalize(symbol: String): String = HoldingHistory.normalize(symbol)
    }
}
