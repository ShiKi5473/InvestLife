package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.math.DatedCashFlow
import tw.com.investlife.domain.math.XirrCalculator
import tw.com.investlife.domain.model.AccountMetrics
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

/**
 * 計算證券帳戶 11 項核心績效指標：
 * 1. 帳戶現值  2. 投資本金  3. 整體報酬率  4. 帳戶餘額  5. 股票市值
 * 6. 年化報酬率 (XIRR：牛頓法優先，不收斂自動退回二分法)
 * 7. 未實現損益  8. 已實現損益  9. 已發現金股息  10. 可提領盈餘  11. 已提領盈餘
 */
class CalculateAccountMetricsUseCase @Inject constructor(
    private val accountRepository: AccountRepository,
    private val cashFlowRepository: CashFlowRepository,
    private val transactionRepository: TransactionRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val dividendRepository: DividendRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val calculateTradeCostUseCase: CalculateTradeCostUseCase,
) {

    suspend operator fun invoke(
        accountId: Long,
        currentPrices: Map<String, BigDecimal>,
        valuationDate: LocalDate = LocalDate.now(),
    ): AccountMetrics {
        val account = accountRepository.getAccountById(accountId)
            ?: throw IllegalArgumentException("找不到帳戶 ID=$accountId")
        return calculateForAccount(
            account = account,
            currentPrices = currentPrices,
            valuationDate = valuationDate,
        )
    }

    suspend fun invokeOrNull(
        accountId: Long,
        currentPrices: Map<String, BigDecimal>,
        valuationDate: LocalDate = LocalDate.now(),
    ): AccountMetrics? {
        val account = accountRepository.getAccountById(accountId) ?: return null
        return calculateForAccount(
            account = account,
            currentPrices = currentPrices,
            valuationDate = valuationDate,
        )
    }

    private suspend fun calculateForAccount(
        account: tw.com.investlife.domain.model.Account,
        currentPrices: Map<String, BigDecimal>,
        valuationDate: LocalDate,
    ): AccountMetrics {
        val accountId = account.id

        val prefs = userPreferencesRepository.getSnapshot()
        val cashFlows = cashFlowRepository.getByAccountUpTo(accountId, valuationDate)
        val transactions = transactionRepository.getByAccountUpTo(accountId, valuationDate)
        val openLots = inventoryLotRepository.getOpenLotsByAccount(accountId, valuationDate)
        val dividends = dividendRepository.getByAccountUpToPayDate(accountId, valuationDate)
        val splits = stockSplitRepository.getAllSplitsUpTo(valuationDate)

        // 1. 資金異動匯總
        var addCapitalSum = BigDecimal.ZERO
        var replenishSum = BigDecimal.ZERO
        var withdrawProfitSum = BigDecimal.ZERO
        var withdrawCapitalSum = BigDecimal.ZERO

        for (cf in cashFlows) {
            when (cf.type) {
                CashFlowType.ADD_CAPITAL -> addCapitalSum = addCapitalSum.add(cf.amount)
                CashFlowType.REPLENISH -> replenishSum = replenishSum.add(cf.amount)
                CashFlowType.WITHDRAW_PROFIT -> withdrawProfitSum = withdrawProfitSum.add(cf.amount)
                CashFlowType.WITHDRAW_CAPITAL -> withdrawCapitalSum = withdrawCapitalSum.add(cf.amount)
            }
        }

        val investedCapital = account.initialCapital
            .add(addCapitalSum)
            .subtract(withdrawCapitalSum)

        val withdrawnProfit = withdrawProfitSum.subtract(replenishSum)

        // 2. 已發現金股息
        val receivedDividendsBySymbol = dividends
            .groupBy { it.stockSymbol }
            .mapValues { (_, list) -> list.fold(BigDecimal.ZERO) { acc, d -> acc.add(d.netCash) } }

        val receivedCashDividend = dividends.fold(BigDecimal.ZERO) { acc, d ->
            acc.add(d.netCash)
        }

        // 3. 交易現金流與純交易已實現損益
        var netTradeCashImpact = BigDecimal.ZERO
        var pureTradeRealizedPnl = BigDecimal.ZERO
        val txById = transactions.associateBy { it.id }

        for (tx in transactions) {
            netTradeCashImpact = netTradeCashImpact.add(tx.signedCashFlow)
            if (tx.realizedPnl != null) {
                pureTradeRealizedPnl = pureTradeRealizedPnl.add(tx.realizedPnl)
            }
        }

        val cashBalance = account.initialCapital
            .add(addCapitalSum)
            .add(replenishSum)
            .subtract(withdrawCapitalSum)
            .subtract(withdrawProfitSum)
            .add(netTradeCashImpact)
            .add(receivedCashDividend)

        // 4. 動態分割還原後之股票市值與未實現損益
        val (longLots, shortLots) = openLots.partition { lot ->
            val originType = txById[lot.buyTxId]?.tradeType
            originType != TradeType.SELL_SHORT &&
                originType != TradeType.DAY_TRADE_SHORT_SELL &&
                originType != TradeType.DAY_TRADE_SELL_FIRST
        }

        val longHoldings = applyStockSplitUseCase.adjustHoldings(
            lots = longLots,
            allSplits = splits,
            asOfDate = valuationDate,
            receivedDividendsBySymbol = receivedDividendsBySymbol,
            adjustCostWithDividendInventory = prefs.adjustCostWithDividendInventory,
        )

        val shortHoldings = applyStockSplitUseCase.adjustHoldings(
            lots = shortLots,
            allSplits = splits,
            asOfDate = valuationDate,
            adjustCostWithDividendInventory = false,
        )

        val effectiveUnrealizedDiscount = if (prefs.includeFeeDiscountInUnrealized) {
            account.feeDiscount
        } else {
            BigDecimal.ONE
        }

        var stockMarketValue = BigDecimal.ZERO
        var unrealizedPnl = BigDecimal.ZERO

        for (holding in longHoldings) {
            val price = currentPrices[holding.stockSymbol] ?: holding.averageUnitCost.max(BigDecimal.ZERO)
            val marketValue = holding.totalShares.multiply(price).setScale(0, RoundingMode.HALF_UP)
            stockMarketValue = stockMarketValue.add(marketValue)

            val estCloseCost = if (holding.totalShares > BigDecimal.ZERO && price > BigDecimal.ZERO) {
                calculateTradeCostUseCase(
                    shares = holding.totalShares,
                    price = price,
                    tradeType = TradeType.SELL_CASH,
                    feeDiscount = effectiveUnrealizedDiscount,
                    minFeeRegular = account.minFeeRegular,
                    minFeeOddLot = account.minFeeOddLot,
                    feeRoundingMode = prefs.feeRoundingMode,
                    stockSymbol = holding.stockSymbol,
                )
            } else {
                null
            }

            val netLiquidationValue = estCloseCost?.netAmount ?: marketValue
            unrealizedPnl = unrealizedPnl.add(netLiquidationValue.subtract(holding.totalCostBasis))
        }

        for (shortHolding in shortHoldings) {
            val price = currentPrices[shortHolding.stockSymbol] ?: shortHolding.averageUnitCost.max(BigDecimal.ZERO)
            val shortLiability = shortHolding.totalShares.multiply(price).setScale(0, RoundingMode.HALF_UP)
            stockMarketValue = stockMarketValue.subtract(shortLiability)

            val estCoverCost = if (shortHolding.totalShares > BigDecimal.ZERO && price > BigDecimal.ZERO) {
                calculateTradeCostUseCase(
                    shares = shortHolding.totalShares,
                    price = price,
                    tradeType = TradeType.BUY_SHORT,
                    feeDiscount = effectiveUnrealizedDiscount,
                    minFeeRegular = account.minFeeRegular,
                    minFeeOddLot = account.minFeeOddLot,
                    feeRoundingMode = prefs.feeRoundingMode,
                    stockSymbol = shortHolding.stockSymbol,
                )
            } else {
                null
            }

            val coverOutlay = estCoverCost?.netAmount ?: shortLiability
            unrealizedPnl = unrealizedPnl.add(shortHolding.totalCostBasis.subtract(coverOutlay))
        }

        // 5. 彙總其餘指標
        val accountPresentValue = cashBalance.add(stockMarketValue)
        val realizedPnl = if (prefs.adjustCostWithDividendRealized) {
            pureTradeRealizedPnl.add(receivedCashDividend)
        } else {
            pureTradeRealizedPnl
        }

        val withdrawableProfit = pureTradeRealizedPnl
            .add(receivedCashDividend)
            .subtract(withdrawnProfit)
            .max(BigDecimal.ZERO)

        val totalReturnRatePercent = if (investedCapital > BigDecimal.ZERO) {
            accountPresentValue
                .add(withdrawnProfit)
                .subtract(investedCapital)
                .multiply(FinancialConstants.HUNDRED)
                .divide(investedCapital, 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }

        // 6. XIRR（牛頓法 + 二分法退回機制）
        val xirrFlows = buildList {
            if (account.initialCapital.signum() != 0) {
                add(DatedCashFlow(date = account.initialDate, amount = account.initialCapital.negate()))
            }
            for (cf in cashFlows) {
                val signedFlow = when (cf.type) {
                    CashFlowType.ADD_CAPITAL, CashFlowType.REPLENISH -> cf.amount.negate()
                    CashFlowType.WITHDRAW_CAPITAL, CashFlowType.WITHDRAW_PROFIT -> cf.amount
                }
                add(DatedCashFlow(date = cf.date, amount = signedFlow))
            }
            add(DatedCashFlow(date = valuationDate, amount = accountPresentValue))
        }
        val annualizedReturnXirrPercent = XirrCalculator.calculateXirrPercent(xirrFlows)

        return AccountMetrics(
            accountPresentValue = accountPresentValue,
            investedCapital = investedCapital,
            totalReturnRatePercent = totalReturnRatePercent,
            cashBalance = cashBalance,
            stockMarketValue = stockMarketValue,
            annualizedReturnXirrPercent = annualizedReturnXirrPercent,
            unrealizedPnl = unrealizedPnl,
            realizedPnl = realizedPnl,
            receivedCashDividend = receivedCashDividend,
            withdrawableProfit = withdrawableProfit,
            withdrawnProfit = withdrawnProfit,
        )
    }
}
