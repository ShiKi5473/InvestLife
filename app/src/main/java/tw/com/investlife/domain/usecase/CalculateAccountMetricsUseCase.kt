package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.math.DatedCashFlow
import tw.com.investlife.domain.math.XirrCalculator
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AccountMetrics
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.CreditLoanRepository
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.NoOpCreditLoanRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

/**
 * 單一帳戶計算指標所需的已載入帳本資料（供記憶體內批次計算使用，不查詢資料庫）。
 */
data class AccountLedgerData(
    val cashFlows: List<CashFlow>,
    val transactions: List<Transaction>,
    val openLots: List<InventoryLot>,
    val dividends: List<Dividend>,
    val splits: List<StockSplit>,
    val pledgeLoans: List<PledgeLoan> = emptyList(),
    val pledgeEvents: List<PledgeLoanEvent> = emptyList(),
    val creditLoans: List<CreditLoan> = emptyList(),
    val creditPayments: List<CreditLoanPayment> = emptyList(),
)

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
    private val allocateDividendUseCase: AllocateDividendUseCase = AllocateDividendUseCase(applyStockSplitUseCase),
    private val pledgeRepository: PledgeRepository = NoOpPledgeRepository,
    private val creditLoanRepository: CreditLoanRepository = NoOpCreditLoanRepository,
) {

    suspend operator fun invoke(
        accountId: Long,
        currentPrices: Map<String, BigDecimal>,
        valuationDate: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
        referencePrices: Map<String, Pair<LocalDate, BigDecimal>> = emptyMap(),
    ): AccountMetrics {
        val account = accountRepository.getAccountById(accountId)
            ?: throw IllegalArgumentException("找不到帳戶 ID=$accountId")
        return calculateForAccount(
            account = account,
            currentPrices = currentPrices,
            valuationDate = valuationDate,
            referencePrices = referencePrices,
        )
    }

    suspend fun invokeOrNull(
        accountId: Long,
        currentPrices: Map<String, BigDecimal>,
        valuationDate: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
        referencePrices: Map<String, Pair<LocalDate, BigDecimal>> = emptyMap(),
    ): AccountMetrics? {
        val account = accountRepository.getAccountById(accountId) ?: return null
        return calculateForAccount(
            account = account,
            currentPrices = currentPrices,
            valuationDate = valuationDate,
            referencePrices = referencePrices,
        )
    }

    private suspend fun calculateForAccount(
        account: Account,
        currentPrices: Map<String, BigDecimal>,
        valuationDate: LocalDate,
        referencePrices: Map<String, Pair<LocalDate, BigDecimal>>,
    ): AccountMetrics {
        val accountId = account.id
        val prefs = userPreferencesRepository.getSnapshot()
        val data = AccountLedgerData(
            cashFlows = cashFlowRepository.getByAccountUpTo(accountId, valuationDate),
            transactions = transactionRepository.getByAccountUpTo(accountId, valuationDate),
            openLots = inventoryLotRepository.getOpenLotsByAccount(accountId, valuationDate),
            dividends = dividendRepository.getByAccountUpToPayDate(accountId, valuationDate),
            splits = stockSplitRepository.getAllSplitsUpTo(valuationDate),
            pledgeLoans = pledgeRepository.getLoansByAccount(accountId),
            pledgeEvents = pledgeRepository.getEventsByAccountUpTo(accountId, valuationDate),
            creditLoans = creditLoanRepository.getLoansByDepositAccount(accountId),
            creditPayments = creditLoanRepository.getPaymentsByDepositAccountUpTo(accountId, valuationDate),
        )
        return calculate(
            account = account,
            data = data,
            currentPrices = currentPrices,
            valuationDate = valuationDate,
            prefs = prefs,
            referencePrices = referencePrices,
        )
    }

    /**
     * 以已載入的帳本資料純函式計算單一帳戶指標，不進行任何資料庫查詢。
     * XIRR 需要迭代求解，只有會顯示它的畫面才傳 [computeXirr] = true。
     *
     * @param referencePrices 各股報價的行情日期與價格（見 toReferencePrices），用來判斷交易使用分割前或分割後單位；
     * 壓力測試也要傳實際報價，不可傳模擬價格
     */
    fun calculate(
        account: Account,
        data: AccountLedgerData,
        currentPrices: Map<String, BigDecimal>,
        valuationDate: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
        prefs: AppPreferences = AppPreferences(),
        computeXirr: Boolean = false,
        allowZeroQuoteInMaintenance: Boolean = false,
        referencePrices: Map<String, Pair<LocalDate, BigDecimal>> = emptyMap(),
    ): AccountMetrics {
        val cashFlows = data.cashFlows.filter { !it.date.isAfter(valuationDate) }
        val transactions = data.transactions.filter { !it.date.isAfter(valuationDate) }
        val openLots = data.openLots.filter { !it.buyDate.isAfter(valuationDate) && it.remainingShares.signum() > 0 }
        val dividends = data.dividends.filter { !it.payDate.isAfter(valuationDate) }
        val splits = data.splits.filter { !it.effectiveDate.isAfter(valuationDate) }
        val pledgeLoans = data.pledgeLoans.filter { it.accountId == account.id }
        val accountLoanIds = pledgeLoans.map { it.id }.toSet()
        val pledgeEvents = data.pledgeEvents.filter {
            it.loanId in accountLoanIds && !it.date.isAfter(valuationDate)
        }
        val accountCreditLoans = data.creditLoans.filter {
            it.depositAccountId == account.id && !it.startDate.isAfter(valuationDate)
        }
        val accountCreditLoanIds = accountCreditLoans.map { it.id }.toSet()
        val accountCreditPayments = data.creditPayments.filter {
            it.loanId in accountCreditLoanIds && !it.paidDate.isAfter(valuationDate)
        }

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
        val receivedCashDividend = dividends.fold(BigDecimal.ZERO) { acc, d ->
            acc.add(d.netCash)
        }

        // 3. 交易現金流、純交易已實現損益與質押借款現金流／成本
        var netTradeCashImpact = BigDecimal.ZERO
        var pureTradeRealizedPnl = BigDecimal.ZERO
        var marginInterestPaid = BigDecimal.ZERO
        val txById = transactions.associateBy { it.id }

        for (tx in transactions) {
            netTradeCashImpact = netTradeCashImpact.add(tx.signedCashFlow)
            if (tx.realizedPnl != null) {
                pureTradeRealizedPnl = pureTradeRealizedPnl.add(tx.realizedPnl)
            }
            if (tx.tradeType == TradeType.SELL_MARGIN) {
                marginInterestPaid = marginInterestPaid.add(tx.interest)
            }
        }

        var pledgeCashImpact = BigDecimal.ZERO
        var pledgeInterestAndFees = BigDecimal.ZERO
        for (event in pledgeEvents) {
            when (event.type) {
                PledgeLoanEventType.DRAW -> {
                    if (event.affectsAccountCash) pledgeCashImpact = pledgeCashImpact.add(event.amount)
                }
                PledgeLoanEventType.REPAY -> {
                    if (event.affectsAccountCash) pledgeCashImpact = pledgeCashImpact.subtract(event.amount)
                }
                PledgeLoanEventType.INTEREST, PledgeLoanEventType.FEE -> {
                    if (event.affectsAccountCash) pledgeCashImpact = pledgeCashImpact.subtract(event.amount)
                    pledgeInterestAndFees = pledgeInterestAndFees.add(event.amount)
                }
            }
        }
        val pledgeLoanOutstanding = LiabilityMath.pledgeOutstanding(pledgeEvents)
        val creditCashImpact = LiabilityMath.creditLoanAccountCashImpact(
            loans = accountCreditLoans,
            payments = accountCreditPayments,
            accountId = account.id,
            asOfDate = valuationDate,
        )
        val creditInterestPaid = LiabilityMath.creditLoanInterestAndFees(
            loans = accountCreditLoans,
            payments = accountCreditPayments,
            accountId = account.id,
            asOfDate = valuationDate,
        )
        val creditLoanOutstanding = LiabilityMath.creditLoanOutstanding(
            loans = accountCreditLoans,
            payments = accountCreditPayments,
            asOfDate = valuationDate,
        )
        val loanInterestPaid = pledgeInterestAndFees
            .add(marginInterestPaid)
            .add(creditInterestPaid)

        val cashBalance = account.initialCapital
            .add(addCapitalSum)
            .add(replenishSum)
            .subtract(withdrawCapitalSum)
            .subtract(withdrawProfitSum)
            .add(netTradeCashImpact)
            .add(pledgeCashImpact)
            .add(creditCashImpact)
            .add(receivedCashDividend)

        // 4. 動態分割還原後之股票市值與未實現損益（M3 依持有比例分配股利；M5a 共用多空拆分）
        val (longLots, shortLots) = ApplyStockSplitUseCase.partitionLongShort(openLots, txById)
        val dividendAllocation = allocateDividendUseCase(
            dividends = dividends,
            longOpenLots = longLots,
            allSplits = splits,
            transactions = transactions,
        )

        val longHoldings = applyStockSplitUseCase.adjustHoldings(
            lots = longLots,
            allSplits = splits,
            transactions = transactions,
            asOfDate = valuationDate,
            receivedDividendsBySymbol = dividendAllocation.inventoryPortionBySymbol,
            adjustCostWithDividendInventory = prefs.adjustCostWithDividendInventory,
            referencePrices = referencePrices,
        )

        val shortHoldings = applyStockSplitUseCase.adjustHoldings(
            lots = shortLots,
            allSplits = splits,
            transactions = transactions,
            asOfDate = valuationDate,
            adjustCostWithDividendInventory = false,
            referencePrices = referencePrices,
        )

        val marginLoanOutstanding = longLots.fold(BigDecimal.ZERO) { acc, lot ->
            acc.add(
                LiabilityMath.marginLoanLeft(
                    openTx = txById[lot.buyTxId],
                    remainingShares = lot.remainingShares,
                    originalShares = lot.originalShares,
                ),
            )
        }

        val shortCollateralReceivable = shortLots.fold(BigDecimal.ZERO) { acc, lot ->
            acc.add(
                LiabilityMath.shortCollateralLeft(
                    openTx = txById[lot.buyTxId],
                    remainingShares = lot.remainingShares,
                    originalShares = lot.originalShares,
                ),
            )
        }

        val rawLongHoldings = if (prefs.adjustCostWithDividendInventory) {
            applyStockSplitUseCase.adjustHoldings(
                lots = longLots,
                allSplits = splits,
                transactions = transactions,
                asOfDate = valuationDate,
                adjustCostWithDividendInventory = false,
                referencePrices = referencePrices,
            )
        } else {
            longHoldings
        }
        val rawLongCostBasis = rawLongHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.totalCostBasis) }
        val longCostBasis = longHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.totalCostBasis) }
        val shortCostBasis = shortHoldings.fold(BigDecimal.ZERO) { acc, h -> acc.add(h.totalCostBasis) }
        val stockCostBasis = longCostBasis.subtract(shortCostBasis)
        val rawStockCostBasis = rawLongCostBasis.subtract(shortCostBasis)

        val effectiveUnrealizedDiscount = if (prefs.includeFeeDiscountInUnrealized) {
            account.feeDiscount
        } else {
            BigDecimal.ONE
        }

        var stockMarketValue = BigDecimal.ZERO
        var longMarketValue = BigDecimal.ZERO
        var shortMarketValue = BigDecimal.ZERO
        var unrealizedPnl = BigDecimal.ZERO

        for (holding in longHoldings) {
            val price = currentPrices[holding.stockSymbol] ?: holding.averageUnitCost.max(BigDecimal.ZERO)
            val marketValue = holding.totalShares.multiply(price).setScale(0, RoundingMode.HALF_UP)
            longMarketValue = longMarketValue.add(marketValue)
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
                    tradeDate = valuationDate,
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
            shortMarketValue = shortMarketValue.add(shortLiability)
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
                    tradeDate = valuationDate,
                )
            } else {
                null
            }

            val coverOutlay = estCoverCost?.netAmount ?: shortLiability
            unrealizedPnl = unrealizedPnl.add(shortHolding.totalCostBasis.subtract(coverOutlay))
        }

        // 4b. 融資融券整戶擔保維持率（逐批計算，不可使用合併現股後的持股合計，且不退回成本價）
        val upperPrices = currentPrices.entries.associate { (k, v) -> k.trim().uppercase() to v }
        val missingMaintenanceQuoteSymbols = linkedSetOf<String>()
        var marginCollateralMarketValue = BigDecimal.ZERO
        var shortMarketValueForMaintenance = BigDecimal.ZERO

        for (adjusted in longHoldings.flatMap { it.lots }) {
            val openTx = txById[adjusted.lot.buyTxId]
            if (openTx?.tradeType != TradeType.BUY_MARGIN || openTx.leverageAmount.signum() <= 0) continue
            val sym = adjusted.lot.stockSymbol.trim().uppercase()
            val quotePrice = upperPrices[sym]?.takeIf {
                if (allowZeroQuoteInMaintenance) it.signum() >= 0 else it.signum() > 0
            }
            if (quotePrice == null) {
                missingMaintenanceQuoteSymbols += sym
            } else {
                val mv = adjusted.adjustedRemainingShares.multiply(quotePrice).setScale(0, RoundingMode.HALF_UP)
                marginCollateralMarketValue = marginCollateralMarketValue.add(mv)
            }
        }

        for (adjusted in shortHoldings.flatMap { it.lots }) {
            val openTx = txById[adjusted.lot.buyTxId]
            if (openTx?.tradeType != TradeType.SELL_SHORT || openTx.leverageAmount.signum() <= 0) continue
            val sym = adjusted.lot.stockSymbol.trim().uppercase()
            val quotePrice = upperPrices[sym]?.takeIf {
                if (allowZeroQuoteInMaintenance) it.signum() >= 0 else it.signum() > 0
            }
            if (quotePrice == null) {
                missingMaintenanceQuoteSymbols += sym
            } else {
                val mv = adjusted.adjustedRemainingShares.multiply(quotePrice).setScale(0, RoundingMode.HALF_UP)
                shortMarketValueForMaintenance = shortMarketValueForMaintenance.add(mv)
            }
        }

        val missingQuoteSymbols = missingMaintenanceQuoteSymbols.sorted()
        val maintenanceNumerator = marginCollateralMarketValue.add(shortCollateralReceivable)
        val maintenanceDenominator = marginLoanOutstanding.add(shortMarketValueForMaintenance)
        val maintenanceRatioPercent = when {
            missingQuoteSymbols.isNotEmpty() -> null
            maintenanceDenominator.signum() <= 0 -> null
            else -> maintenanceNumerator
                .multiply(FinancialConstants.HUNDRED)
                .divide(maintenanceDenominator, 2, RoundingMode.HALF_UP)
        }

        // 5. 彙總其餘指標
        val accountPresentValue = cashBalance
            .add(stockMarketValue)
            .add(shortCollateralReceivable)
        val totalLiabilities = pledgeLoanOutstanding
            .add(marginLoanOutstanding)
            .add(creditLoanOutstanding)
        val netAssetValue = accountPresentValue.subtract(totalLiabilities)

        val totalSoldDividendPortion = dividendAllocation.soldPortionBySymbol.values
            .fold(BigDecimal.ZERO) { acc, v -> acc.add(v) }
        val realizedPnl = when {
            !prefs.adjustCostWithDividendRealized -> pureTradeRealizedPnl
            prefs.adjustCostWithDividendInventory -> pureTradeRealizedPnl.add(totalSoldDividendPortion)
            else -> pureTradeRealizedPnl.add(receivedCashDividend)
        }

        val withdrawableProfit = pureTradeRealizedPnl
            .add(receivedCashDividend)
            .subtract(pledgeInterestAndFees)
            .subtract(creditInterestPaid)
            .subtract(withdrawnProfit)
            .max(BigDecimal.ZERO)

        val totalReturnRatePercent = if (investedCapital > BigDecimal.ZERO) {
            netAssetValue
                .add(withdrawnProfit)
                .subtract(investedCapital)
                .multiply(FinancialConstants.HUNDRED)
                .divide(investedCapital, 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }

        // 6. XIRR（牛頓法 + 二分法退回機制；共用外部現金流口徑，納入不入帳戶現金之質押撥款／還本）
        val xirrFlows = if (computeXirr) {
            buildList {
                ExternalCashFlowBuilder.buildForAccount(
                    account = account,
                    cashFlows = cashFlows,
                    pledgeEvents = pledgeEvents,
                    accountLoanIds = accountLoanIds,
                    creditLoans = accountCreditLoans,
                    creditPayments = accountCreditPayments,
                ).forEach { add(it.toDatedCashFlow()) }
                add(DatedCashFlow(date = valuationDate, amount = netAssetValue))
            }
        } else {
            emptyList()
        }

        return AccountMetrics(
            accountPresentValue = accountPresentValue,
            investedCapital = investedCapital,
            totalReturnRatePercent = totalReturnRatePercent,
            cashBalance = cashBalance,
            stockMarketValue = stockMarketValue,
            annualizedReturnXirrPercent = XirrCalculator.calculateXirrPercent(xirrFlows),
            unrealizedPnl = unrealizedPnl,
            realizedPnl = realizedPnl,
            receivedCashDividend = receivedCashDividend,
            withdrawableProfit = withdrawableProfit,
            withdrawnProfit = withdrawnProfit,
            tradeRealizedPnl = pureTradeRealizedPnl,
            stockCostBasis = stockCostBasis,
            rawStockCostBasis = rawStockCostBasis,
            marginLoanOutstanding = marginLoanOutstanding,
            shortCollateralReceivable = shortCollateralReceivable,
            pledgeLoanOutstanding = pledgeLoanOutstanding,
            totalLiabilities = totalLiabilities,
            loanInterestPaid = loanInterestPaid,
            netAssetValue = netAssetValue,
            longMarketValue = longMarketValue,
            shortMarketValue = shortMarketValue,
            creditLoanOutstanding = creditLoanOutstanding,
            creditInterestPaid = creditInterestPaid,
            marginCollateralMarketValue = marginCollateralMarketValue,
            shortMarketValueForMaintenance = shortMarketValueForMaintenance,
            maintenanceRatioPercent = maintenanceRatioPercent,
            missingQuoteSymbols = missingQuoteSymbols,
            isXirrPeriodTooShort = XirrCalculator.isPeriodTooShort(xirrFlows),
        )
    }
}
