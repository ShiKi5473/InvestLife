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
     * 將 [TradeLotMatch.matchedShares]（平倉日分割後單位）換算回所屬批次買進日（分割前）單位。
     */
    fun matchSharesToPreSplit(
        lot: InventoryLot,
        match: TradeLotMatch,
        splitsForSymbol: List<StockSplit>,
    ): BigDecimal {
        if (match.matchedShares.signum() <= 0) return BigDecimal.ZERO
        val hasApplicableSplit = splitsForSymbol.any { split ->
            split.effectiveDate.isAfter(lot.buyDate) &&
                !split.effectiveDate.isAfter(match.closeDate) &&
                split.numerator.signum() > 0 &&
                split.denominator.signum() > 0
        }
        if (!hasApplicableSplit) return match.matchedShares

        val adjustedAtClose = applyStockSplitUseCase.adjustLot(
            lot = lot,
            splitsForSymbol = splitsForSymbol,
            asOfDate = match.closeDate,
        )
        if (adjustedAtClose.adjustedOriginalShares.signum() > 0 && lot.originalShares.signum() > 0) {
            return match.matchedShares
                .multiply(lot.originalShares, FinancialConstants.DIVISION_CONTEXT)
                .divide(adjustedAtClose.adjustedOriginalShares, 16, RoundingMode.HALF_UP)
        }
        val splitFactor = adjustedAtClose.splitFactor
        if (splitFactor.signum() > 0) {
            return match.matchedShares.divide(splitFactor, 16, RoundingMode.HALF_UP)
        }
        return BigDecimal.ZERO
    }

    /**
     * 還原單一批次在指定日期 [asOfDate] 的剩餘股數（買進日分割前單位）。
     * `remaining(lot, D) = lot.remainingShares + Σ preSplitMatchedShares（同 lotId 且 closeDate > D）`
     */
    fun reconstructRemainingSharesOn(
        lot: InventoryLot,
        matchesForLot: List<TradeLotMatch>,
        splitsForSymbol: List<StockSplit>,
        asOfDate: LocalDate,
    ): BigDecimal {
        if (lot.buyDate.isAfter(asOfDate)) return BigDecimal.ZERO
        val preSplitMatches = matchesForLot
            .asSequence()
            .filter { it.lotId == lot.id && it.closeDate.isAfter(asOfDate) }
            .map { it.closeDate to matchSharesToPreSplit(lot, it, splitsForSymbol) }
            .toList()
        return reconstructRemainingSharesOn(lot, preSplitMatches, asOfDate)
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
