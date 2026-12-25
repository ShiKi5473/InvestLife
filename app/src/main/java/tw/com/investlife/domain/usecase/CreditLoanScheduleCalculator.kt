package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.math.BigDecimalMath
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanAmortization
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.CreditLoanStatus
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

@Immutable
data class CreditLoanSchedulePeriod(
    val periodNo: Int,
    val dueDate: LocalDate,
    val annualRate: BigDecimal,
    val scheduledPrincipal: BigDecimal,
    val scheduledInterest: BigDecimal,
    val scheduledPayment: BigDecimal,
    val endingBalance: BigDecimal,
    val isGracePeriod: Boolean,
)

/**
 * 信用貸款攤還表與餘額計算器（純 [BigDecimal]）。
 *
 * - 本息平均：年金公式 P·r / (1 − (1+r)^−n)，透過 [BigDecimalMath.powOrNull] 計算次方。
 * - 本金平均：每期應還本金均分（寬限期除外）。
 * - 利率換段時，依台灣銀行慣例以剩餘本金與剩餘期數重算月付金。
 * - 每期利息四捨五入到元；最後一期吸收尾差，確保各期表定本金總和等於借款本金。
 * - 任意日期的未償本金以 `principal − Σ 已登錄還款本金` 計算，不以表定金額代替。
 * - 攤還表不反映提前還本；實際應繳金額以 [payablePeriod] 換算。
 */
class CreditLoanScheduleCalculator @Inject constructor() {

    fun dueDateForPeriod(
        startDate: LocalDate,
        paymentDay: Int,
        periodNo: Int,
    ): LocalDate {
        require(periodNo >= 1) { "期數必須大於等於 1" }
        val targetMonth = startDate.plusMonths(periodNo.toLong())
        val clampedDay = paymentDay.coerceIn(1, targetMonth.lengthOfMonth())
        return targetMonth.withDayOfMonth(clampedDay)
    }

    fun activeTierRateForPeriod(
        rateTiers: List<CreditLoanRateTier>,
        periodNo: Int,
    ): BigDecimal {
        if (rateTiers.isEmpty()) return BigDecimal.ZERO
        val sorted = rateTiers.sortedBy { it.fromPeriod }
        return sorted.lastOrNull { it.fromPeriod <= periodNo }?.annualRate
            ?: sorted.first().annualRate
    }

    fun generateSchedule(
        loan: CreditLoan,
        rateTiers: List<CreditLoanRateTier>,
    ): List<CreditLoanSchedulePeriod> {
        if (loan.termMonths <= 0 || loan.principal.signum() <= 0) return emptyList()

        val sortedTiers = rateTiers
            .filter { it.loanId == 0L || loan.id == 0L || it.loanId == loan.id }
            .sortedBy { it.fromPeriod }

        val effectiveGrace = loan.gracePeriodMonths.coerceIn(0, (loan.termMonths - 1).coerceAtLeast(0))
        val amortizingPeriodsTotal = (loan.termMonths - effectiveGrace).coerceAtLeast(1)
        val equalPrincipalPerPeriod = loan.principal.divide(
            BigDecimal(amortizingPeriodsTotal),
            0,
            RoundingMode.HALF_UP,
        )

        var remainingBalance = loan.principal
        var currentMonthlyPayment: BigDecimal? = null
        var previousAnnualRate: BigDecimal? = null
        val periods = ArrayList<CreditLoanSchedulePeriod>(loan.termMonths)

        for (periodNo in 1..loan.termMonths) {
            val dueDate = dueDateForPeriod(loan.startDate, loan.paymentDay, periodNo)
            val annualRate = activeTierRateForPeriod(sortedTiers, periodNo)

            if (remainingBalance.signum() <= 0) {
                periods += CreditLoanSchedulePeriod(
                    periodNo = periodNo,
                    dueDate = dueDate,
                    annualRate = annualRate,
                    scheduledPrincipal = BigDecimal.ZERO,
                    scheduledInterest = BigDecimal.ZERO,
                    scheduledPayment = BigDecimal.ZERO,
                    endingBalance = BigDecimal.ZERO,
                    isGracePeriod = periodNo <= effectiveGrace,
                )
                previousAnnualRate = annualRate
                continue
            }

            val monthlyRate = annualRate.divide(TWELVE, BigDecimalMath.MATH_CONTEXT)
            val interest = monthlyInterest(remainingBalance, annualRate)
            val isGrace = periodNo <= effectiveGrace

            val principal: BigDecimal = when {
                periodNo == loan.termMonths -> remainingBalance
                isGrace -> BigDecimal.ZERO
                loan.amortization == CreditLoanAmortization.EQUAL_PRINCIPAL ->
                    equalPrincipalPerPeriod.coerceAtMost(remainingBalance)
                else -> {
                    val remainingPeriods = loan.termMonths - periodNo + 1
                    val shouldRecalculate = currentMonthlyPayment == null ||
                        periodNo == effectiveGrace + 1 ||
                        (previousAnnualRate != null && annualRate.compareTo(previousAnnualRate) != 0)
                    if (shouldRecalculate) {
                        currentMonthlyPayment = calculateEqualPaymentAmount(
                            remainingPrincipal = remainingBalance,
                            monthlyRate = monthlyRate,
                            remainingPeriods = remainingPeriods,
                        )
                    }
                    val targetPayment = currentMonthlyPayment ?: remainingBalance
                    (targetPayment - interest)
                        .coerceAtLeast(BigDecimal.ZERO)
                        .coerceAtMost(remainingBalance)
                }
            }

            remainingBalance = (remainingBalance - principal).coerceAtLeast(BigDecimal.ZERO)
            val totalPayment = principal + interest
            periods += CreditLoanSchedulePeriod(
                periodNo = periodNo,
                dueDate = dueDate,
                annualRate = annualRate,
                scheduledPrincipal = principal,
                scheduledInterest = interest,
                scheduledPayment = totalPayment,
                endingBalance = remainingBalance,
                isGracePeriod = isGrace,
            )
            previousAnnualRate = annualRate
        }
        return periods
    }

    fun calculateEqualPaymentAmount(
        remainingPrincipal: BigDecimal,
        monthlyRate: BigDecimal,
        remainingPeriods: Int,
    ): BigDecimal {
        if (remainingPrincipal.signum() <= 0 || remainingPeriods <= 0) return BigDecimal.ZERO
        if (monthlyRate.signum() <= 0) {
            return remainingPrincipal.divide(
                BigDecimal(remainingPeriods),
                0,
                RoundingMode.HALF_UP,
            )
        }
        val base = BigDecimal.ONE + monthlyRate
        val discount = BigDecimalMath.powOrNull(base, BigDecimal(-remainingPeriods))
        val denominator = discount?.let { BigDecimal.ONE - it }
        if (denominator == null || denominator.signum() <= 0) {
            return remainingPrincipal.divide(
                BigDecimal(remainingPeriods),
                0,
                RoundingMode.HALF_UP,
            )
        }
        val exact = (remainingPrincipal * monthlyRate)
            .divide(denominator, BigDecimalMath.MATH_CONTEXT)
        return exact.setScale(0, RoundingMode.HALF_UP)
    }

    fun outstandingPrincipal(
        loan: CreditLoan,
        payments: List<CreditLoanPayment>,
        asOfDate: LocalDate? = null,
    ): BigDecimal {
        if (asOfDate == null && loan.status == CreditLoanStatus.CLOSED) return BigDecimal.ZERO
        return LiabilityMath.creditLoanOutstanding(
            loans = listOf(loan),
            payments = payments,
            asOfDate = asOfDate,
        )
    }

    fun currentScheduledPeriod(
        loan: CreditLoan,
        rateTiers: List<CreditLoanRateTier>,
        asOfDate: LocalDate,
    ): CreditLoanSchedulePeriod? {
        if (loan.status == CreditLoanStatus.CLOSED) return null
        val schedule = generateSchedule(loan, rateTiers)
        if (schedule.isEmpty()) return null
        return schedule.firstOrNull { !it.dueDate.isBefore(asOfDate) } ?: schedule.last()
    }

    /**
     * 依帳上未償本金 [outstandingPrincipal] 換算 [period] 實際應繳金額。
     * 提前還本後利息改以未償本金計算；銀行重算月付或縮短年限的方式各異，本金沿用表定金額，但不超過未償本金。
     * 帳上本金不低於該期期初餘額時（例如漏記先前還款）沿用表定金額。
     */
    fun payablePeriod(
        period: CreditLoanSchedulePeriod,
        outstandingPrincipal: BigDecimal,
    ): CreditLoanSchedulePeriod {
        val openingBalance = period.endingBalance + period.scheduledPrincipal
        if (outstandingPrincipal >= openingBalance) return period
        val outstanding = outstandingPrincipal.coerceAtLeast(BigDecimal.ZERO)
        val principal = period.scheduledPrincipal.coerceAtMost(outstanding)
        val interest = monthlyInterest(outstanding, period.annualRate)
        return period.copy(
            scheduledPrincipal = principal,
            scheduledInterest = interest,
            scheduledPayment = principal + interest,
            endingBalance = outstanding - principal,
        )
    }

    fun activeAnnualRate(
        loan: CreditLoan,
        rateTiers: List<CreditLoanRateTier>,
        asOfDate: LocalDate,
    ): BigDecimal {
        val period = currentScheduledPeriod(loan, rateTiers, asOfDate)
        return period?.annualRate ?: activeTierRateForPeriod(rateTiers, 1)
    }

    private fun monthlyInterest(balance: BigDecimal, annualRate: BigDecimal): BigDecimal =
        (balance * annualRate.divide(TWELVE, BigDecimalMath.MATH_CONTEXT)).setScale(0, RoundingMode.HALF_UP)

    private companion object {
        val TWELVE: BigDecimal = BigDecimal("12")
    }
}
