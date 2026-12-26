package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * 融資、融券與質押負債及歷史批次剩餘股數還原之共用純函式。
 */
object LiabilityMath {

    private val applyStockSplitUseCase = ApplyStockSplitUseCase()

    /**
     * 依借款分組計算質押未償本金：Σ max(DRAW − REPAY, 0)。
     */
    fun pledgeOutstanding(events: List<PledgeLoanEvent>): BigDecimal =
        events
            .groupBy { it.loanId }
            .values
            .fold(BigDecimal.ZERO) { acc, loanEvents ->
                var draws = BigDecimal.ZERO
                var repays = BigDecimal.ZERO
                for (event in loanEvents) {
                    when (event.type) {
                        PledgeLoanEventType.DRAW -> draws = draws.add(event.amount)
                        PledgeLoanEventType.REPAY -> repays = repays.add(event.amount)
                        PledgeLoanEventType.INTEREST, PledgeLoanEventType.FEE -> Unit
                    }
                }
                acc.add(draws.subtract(repays).max(BigDecimal.ZERO))
            }

    /**
     * 計算指定信貸清單的未償本金總和：Σ max(principal − Σ 已登錄還款本金, 0)。
     * 若提供 [asOfDate]，僅計入撥款日小於等於該日之信貸與還款日小於等於該日之付款。
     */
    fun creditLoanOutstanding(
        loans: List<CreditLoan>,
        payments: List<CreditLoanPayment>,
        asOfDate: LocalDate? = null,
    ): BigDecimal {
        if (loans.isEmpty()) return BigDecimal.ZERO
        val paidByLoan = payments
            .asSequence()
            .filter { asOfDate == null || !it.paidDate.isAfter(asOfDate) }
            .groupBy { it.loanId }
        return loans.fold(BigDecimal.ZERO) { acc, loan ->
            if (asOfDate != null && asOfDate.isBefore(loan.startDate)) {
                acc
            } else {
                val repaid = paidByLoan[loan.id]
                    .orEmpty()
                    .fold(BigDecimal.ZERO) { sum, p -> sum.add(p.principal) }
                acc.add(loan.principal.subtract(repaid).max(BigDecimal.ZERO))
            }
        }
    }

    /**
     * 計算撥入指定帳戶之信貸在現金餘額上的累計淨影響（撥款＋扣開辦費 − ACCOUNT_CASH 還款總支出）。
     */
    fun creditLoanAccountCashImpact(
        loans: List<CreditLoan>,
        payments: List<CreditLoanPayment>,
        accountId: Long,
        asOfDate: LocalDate? = null,
    ): BigDecimal {
        val depositedLoans = loans.filter {
            it.depositAccountId == accountId && (asOfDate == null || !asOfDate.isBefore(it.startDate))
        }
        if (depositedLoans.isEmpty()) return BigDecimal.ZERO
        val loanIds = depositedLoans.map { it.id }.toSet()
        var cash = BigDecimal.ZERO
        for (loan in depositedLoans) {
            cash = cash.add(loan.principal)
            if (loan.feeDeductedFromProceeds) {
                cash = cash.subtract(loan.originationFee)
            }
        }
        for (payment in payments) {
            if (payment.loanId !in loanIds) continue
            if (payment.fundSource != CreditLoanFundSource.ACCOUNT_CASH) continue
            if (asOfDate != null && payment.paidDate.isAfter(asOfDate)) continue
            cash = cash.subtract(payment.totalCashOutflow)
        }
        return cash
    }

    /**
     * 計算撥入指定帳戶之信貸累計融資成本（內扣開辦費 ＋ 已登錄利息／違約金／手續費）。
     */
    fun creditLoanInterestAndFees(
        loans: List<CreditLoan>,
        payments: List<CreditLoanPayment>,
        accountId: Long,
        asOfDate: LocalDate? = null,
    ): BigDecimal {
        val depositedLoans = loans.filter {
            it.depositAccountId == accountId && (asOfDate == null || !asOfDate.isBefore(it.startDate))
        }
        if (depositedLoans.isEmpty()) return BigDecimal.ZERO
        val loanIds = depositedLoans.map { it.id }.toSet()
        var cost = BigDecimal.ZERO
        for (loan in depositedLoans) {
            if (loan.feeDeductedFromProceeds) {
                cost = cost.add(loan.originationFee)
            }
        }
        for (payment in payments) {
            if (payment.loanId !in loanIds) continue
            if (asOfDate != null && payment.paidDate.isAfter(asOfDate)) continue
            cost = cost.add(payment.interest).add(payment.penalty).add(payment.fee)
        }
        return cost
    }

    /**
     * 計算單筆融資批次的未償融資金額（HALF_UP 取到整數）。
     */
    fun marginLoanLeft(
        openTx: Transaction?,
        remainingShares: BigDecimal,
        originalShares: BigDecimal,
    ): BigDecimal {
        if (openTx == null ||
            openTx.tradeType != TradeType.BUY_MARGIN ||
            openTx.leverageAmount.signum() <= 0 ||
            originalShares.signum() <= 0 ||
            remainingShares.signum() <= 0
        ) {
            return BigDecimal.ZERO
        }
        return openTx.leverageAmount
            .multiply(remainingShares, FinancialConstants.DIVISION_CONTEXT)
            .divide(originalShares, 0, RoundingMode.HALF_UP)
    }

    /**
     * 計算單筆融券批次的擔保應收款項（保證金 + 擔保價款）× 剩餘比例，HALF_UP 取到整數。
     */
    fun shortCollateralLeft(
        openTx: Transaction?,
        remainingShares: BigDecimal,
        originalShares: BigDecimal,
    ): BigDecimal {
        if (openTx == null ||
            openTx.tradeType != TradeType.SELL_SHORT ||
            openTx.leverageAmount.signum() <= 0 ||
            originalShares.signum() <= 0 ||
            remainingShares.signum() <= 0
        ) {
            return BigDecimal.ZERO
        }
        val remainingRatio = remainingShares.divide(originalShares, FinancialConstants.DIVISION_CONTEXT)
        return openTx.leverageAmount.add(openTx.netAmount)
            .multiply(remainingRatio, FinancialConstants.DIVISION_CONTEXT)
            .setScale(0, RoundingMode.HALF_UP)
    }

    /**
     * 計算單筆融券批次尚未攤入損益的借券費，HALF_UP 取到整數。
     */
    fun shortBorrowFeeLeft(
        openTx: Transaction,
        remainingShares: BigDecimal,
        originalShares: BigDecimal,
    ): BigDecimal {
        if (originalShares.signum() <= 0 || remainingShares.signum() <= 0) return BigDecimal.ZERO
        return openTx.borrowFee
            .multiply(remainingShares, FinancialConstants.DIVISION_CONTEXT)
            .divide(originalShares, 0, RoundingMode.HALF_UP)
    }

    /**
     * 將批次的平倉配對（平倉日分割後單位）換算回買進日（分割前）單位，回傳 `(closeDate, preSplitShares)`。
     * 經過分割的批次，合計固定等於該批已平倉的股數（原始 − 剩餘），不受畸零股捨去影響。
     *
     * @param transactions 這檔股票的全部交易
     */
    fun matchSharesToPreSplit(
        lot: InventoryLot,
        matchesForLot: List<TradeLotMatch>,
        splitsForSymbol: List<StockSplit>,
        transactions: List<Transaction>,
    ): List<Pair<LocalDate, BigDecimal>> {
        val splitsAfterOpen = splitsForSymbol.filter { it.effectiveDate.isAfter(lot.buyDate) }
        if (matchesForLot.isEmpty() || splitsAfterOpen.isEmpty()) return matchesForLot.map { it.closeDate to it.matchedShares }
        val symbolTxs = transactions.filter { it.stockSymbol.trim().equals(lot.stockSymbol.trim(), ignoreCase = true) }
        val unitDates = ApplyStockSplitUseCase.findUnitDates(splitsForSymbol, symbolTxs)
        // 買進與平倉之間沒有分割，也沒有哪一邊以分割後單位記錄時，股數不必換算
        val isSameUnit = lot.buyTxId !in unitDates && matchesForLot.none { match ->
            match.closeTxId in unitDates || splitsAfterOpen.any { !it.effectiveDate.isAfter(match.closeDate) }
        }
        if (isSameUnit) return matchesForLot.map { it.closeDate to it.matchedShares }
        val estimated = matchesForLot.map { match ->
            val settled = applyStockSplitUseCase.computeSettledFactor(
                lot,
                splitsForSymbol,
                symbolTxs,
                match.closeDate,
                unitDates,
            )
            val factor = if (settled.signum() > 0) {
                settled
            } else {
                applyStockSplitUseCase.computeSplitFactor(splitsForSymbol, lot.buyDate, match.closeDate)
            }
            ApplyStockSplitUseCase
                .sharesOnDate(match.matchedShares, match.closeDate, unitDates[match.closeTxId], splitsForSymbol)
                .divide(factor, FinancialConstants.DIVISION_CONTEXT)
        }
        val estimatedTotal = estimated.fold(BigDecimal.ZERO, BigDecimal::add)
        val closedShares = lot.originalShares.subtract(lot.remainingShares).max(BigDecimal.ZERO)
        return matchesForLot.zip(estimated) { match, shares ->
            match.closeDate to if (estimatedTotal.signum() > 0) {
                shares.multiply(closedShares).divide(estimatedTotal, FinancialConstants.DIVISION_CONTEXT)
            } else {
                BigDecimal.ZERO
            }
        }
    }

    /**
     * 以預先換算成買進日分割前單位的 `(closeDate, preSplitShares)` 配對清單還原指定日期的批次剩餘股數。
     */
    fun reconstructRemainingSharesOn(
        lot: InventoryLot,
        preSplitMatches: List<Pair<LocalDate, BigDecimal>>,
        asOfDate: LocalDate,
    ): BigDecimal {
        if (lot.buyDate.isAfter(asOfDate)) return BigDecimal.ZERO
        var restored = lot.remainingShares.max(BigDecimal.ZERO)
        for ((closeDate, preSplitShares) in preSplitMatches) {
            if (closeDate.isAfter(asOfDate)) {
                restored = restored.add(preSplitShares)
            }
        }
        if (lot.originalShares.signum() > 0 && restored.compareTo(lot.originalShares) > 0) {
            restored = lot.originalShares
        }
        return restored
    }

    /**
     * 依融資融券整戶維持率、缺報價與警戒／追繳門檻判定風險等級。
     */
    fun classifyMarginRiskLevel(
        hasPosition: Boolean,
        maintenanceRatioPercent: BigDecimal?,
        missingQuoteSymbols: List<String>,
        warningRatioPercent: BigDecimal,
        callRatioPercent: BigDecimal,
    ): PledgeRiskLevel {
        if (!hasPosition) return PledgeRiskLevel.SAFE
        if (maintenanceRatioPercent == null) {
            return if (missingQuoteSymbols.isNotEmpty()) PledgeRiskLevel.WARNING else PledgeRiskLevel.SAFE
        }
        return when {
            maintenanceRatioPercent < callRatioPercent -> PledgeRiskLevel.CALL
            maintenanceRatioPercent < warningRatioPercent -> PledgeRiskLevel.WARNING
            else -> PledgeRiskLevel.SAFE
        }
    }
}
