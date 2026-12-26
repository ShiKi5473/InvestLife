package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.math.BigDecimalMath
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanAmortization
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanPrepaymentMode
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.CreditLoanStatus
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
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

/** 從現在起到還清為止的概況 */
@Immutable
data class CreditLoanPayoff(
    val payoffDate: LocalDate,
    val periodCount: Int,
    val totalInterest: BigDecimal,
    /** 之後每期的應繳金額；提前還本當期仍含還本前的利息、寬限期與最後一期金額較少，都不具代表性 */
    val regularPayment: BigDecimal,
)

/** 提前還本前後的比較；[after] 為 null 表示可全部還清 */
@Immutable
data class PrepaymentSimulation(
    val before: CreditLoanPayoff,
    val after: CreditLoanPayoff?,
    val savedInterest: BigDecimal,
)

/**
 * 信用貸款攤還表與餘額計算器（純 [BigDecimal]）。
 *
 * - 本息平均：年金公式 P·r / (1 − (1+r)^−n)，透過 [BigDecimalMath.powOrNull] 計算次方。
 * - 本金平均：每期應還本金均分（寬限期除外）。
 * - 利率換段時，依台灣銀行慣例以剩餘本金與剩餘期數重算月付金。
 * - 每期利息四捨五入到元；最後一期吸收尾差，確保各期表定本金總和等於借款本金。
 * - 任意日期的未償本金以 `principal − Σ 已登錄還款本金` 計算，不以表定金額代替。
 * - 攤還表不反映提前還本；實際應繳金額以 [nextPayablePeriod]、後續各期以 [remainingSchedule] 換算。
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
        paidPeriodNos: Set<Int> = emptySet(),
    ): CreditLoanSchedulePeriod? {
        if (loan.status == CreditLoanStatus.CLOSED) return null
        return currentScheduledPeriod(generateSchedule(loan, rateTiers), asOfDate, paidPeriodNos)
    }

    fun currentScheduledPeriod(
        schedule: List<CreditLoanSchedulePeriod>,
        asOfDate: LocalDate,
        paidPeriodNos: Set<Int> = emptySet(),
    ): CreditLoanSchedulePeriod? =
        schedule.firstOrNull { !it.dueDate.isBefore(asOfDate) && it.periodNo !in paidPeriodNos }
            ?: schedule.lastOrNull()

    /**
     * 下一筆還款的應繳金額：[schedule] 中第一個尚未登錄還款的期別，依 [paymentDate]（預設為該期繳款日）的帳上本金換算。
     * [payments] 為該貸款的所有還款紀錄；其中日期較晚的還款不影響利息，但應繳本金不會超過全部還款後的剩餘本金。
     */
    fun nextPayablePeriod(
        loan: CreditLoan,
        schedule: List<CreditLoanSchedulePeriod>,
        payments: List<CreditLoanPayment>,
        paymentDate: LocalDate? = null,
    ): CreditLoanSchedulePeriod? {
        val paidPeriodNos = payments.mapNotNull { it.periodNo }.toSet()
        val period = schedule.firstOrNull { it.periodNo !in paidPeriodNos } ?: schedule.lastOrNull() ?: return null
        val unpaidPrincipal = LiabilityMath.creditLoanOutstanding(listOf(loan), payments)
        if (unpaidPrincipal.signum() <= 0) {
            return period.withAmounts(BigDecimal.ZERO, BigDecimal.ZERO, endingBalance = BigDecimal.ZERO)
        }
        val asOfDate = paymentDate ?: period.dueDate
        // 扣款日順延時，繳款日之後才還的本金整期都要計息，本期應繳金額不受影響
        val prepaidAfterDueDate = prepaidPrincipalAfterDueDate(loan, period, payments, asOfDate)
        val outstanding = LiabilityMath.creditLoanOutstanding(listOf(loan), payments, asOfDate) + prepaidAfterDueDate
        val payable = payablePeriod(
            loan = loan,
            schedule = schedule,
            period = period,
            payments = payments,
            outstandingPrincipal = outstanding,
            interestBearingPrincipal = outstanding + prepaidPrincipalStillAccruing(loan, period, payments, asOfDate),
        )
        if (payable.scheduledPrincipal > unpaidPrincipal) {
            return payable.withAmounts(unpaidPrincipal, payable.scheduledInterest, endingBalance = BigDecimal.ZERO)
        }
        if (prepaidAfterDueDate.signum() == 0) return payable
        return payable.copy(
            endingBalance = (payable.endingBalance - prepaidAfterDueDate).coerceAtLeast(BigDecimal.ZERO),
        )
    }

    /**
     * 從下一筆應繳期別起，依帳上本金推算到還清為止的各期應繳金額；最後一期的繳款日即預計結清日。
     * 已登錄還款的期別不列入，已還清時回傳空清單。
     */
    fun remainingSchedule(
        loan: CreditLoan,
        schedule: List<CreditLoanSchedulePeriod>,
        payments: List<CreditLoanPayment>,
    ): List<CreditLoanSchedulePeriod> {
        val next = nextPayablePeriod(loan, schedule, payments) ?: return emptyList()
        if (LiabilityMath.creditLoanOutstanding(listOf(loan), payments).signum() <= 0) return emptyList()

        val paidPrincipal = payments.filter { it.periodNo != null }.groupBy { it.periodNo }
            .mapValues { (_, paid) -> paid.sumOf { it.principal } }
        val prepayments = payments.filter { it.periodNo == null }
        val tracker = InstallmentTracker(loan).also { it.replay(schedule, payments, next.periodNo) }
        val result = mutableListOf(next)
        var balance = next.endingBalance
        val nextOpening = schedule.first { it.periodNo == next.periodNo }.openingBalance
        if (LiabilityMath.creditLoanOutstanding(listOf(loan), payments, next.dueDate) < nextOpening) {
            // 依帳上本金換算時只計入繳款日前的還款，較早期別若延後才繳，要在這裡扣除
            balance -= payments
                .filter { it.periodNo != null && it.periodNo < next.periodNo && it.paidDate.isAfter(next.dueDate) }
                .sumOf { it.principal }
        }
        var previousDueDate = next.dueDate
        for (period in schedule) {
            if (period.periodNo <= next.periodNo) continue
            balance -= prepayments
                .filter { it.paidDate.isAfter(previousDueDate) && !it.paidDate.isAfter(period.dueDate) }
                .sumOf { it.principal }
            previousDueDate = period.dueDate
            val alreadyPaid = paidPrincipal[period.periodNo]
            if (alreadyPaid != null) {
                balance -= alreadyPaid
                continue
            }
            if (balance.signum() <= 0) break
            val installment = tracker.next(period, balance)
            val accruing = prepaidPrincipalStillAccruing(loan, period, prepayments, period.dueDate)
            val payable = payableAmounts(loan, period, installment, balance, balance + accruing)
            result += payable
            balance = payable.endingBalance
        }
        return result
    }

    /** 假設在 [paidDate] 提前還本 [amount]，依 [CreditLoan.prepaymentMode] 比較還清日、期數與利息；已還清時回傳 null。 */
    fun simulatePrepayment(
        loan: CreditLoan,
        schedule: List<CreditLoanSchedulePeriod>,
        payments: List<CreditLoanPayment>,
        amount: BigDecimal,
        paidDate: LocalDate,
    ): PrepaymentSimulation? {
        val before = remainingSchedule(loan, schedule, payments).takeIf { it.isNotEmpty() } ?: return null
        val prepayment = CreditLoanPayment(loanId = loan.id, paidDate = paidDate, principal = amount)
        val after = remainingSchedule(loan, schedule, payments + prepayment)

        // 前後比較同一期，本金平均攤還的金額才有可比性
        val regularPeriodNo = after.regularPeriodNo(loan, paidDate) ?: before.regularPeriodNo(loan, paidDate)
        val beforePayoff = before.toPayoff(paidDate, regularPeriodNo)
        val afterPayoff = after.takeIf { it.isNotEmpty() }?.toPayoff(paidDate, regularPeriodNo)
        val interestStillDue = afterPayoff?.totalInterest ?: before.sumOf { accruedInterest(loan, it, paidDate) }
        return PrepaymentSimulation(
            before = beforePayoff,
            after = afterPayoff,
            savedInterest = (beforePayoff.totalInterest - interestStillDue).coerceAtLeast(BigDecimal.ZERO),
        )
    }

    private fun List<CreditLoanSchedulePeriod>.toPayoff(paidDate: LocalDate, regularPeriodNo: Int?) =
        CreditLoanPayoff(
            // 剩下的都是逾期期別時，最快也要到還本當天才能還清
            payoffDate = maxOf(last().dueDate, paidDate),
            periodCount = size,
            totalInterest = sumOf { it.scheduledInterest },
            regularPayment = (firstOrNull { it.periodNo == regularPeriodNo } ?: first()).scheduledPayment,
        )

    /** [paidDate] 還本後第一個整期都以新本金計息的期別；寬限期只繳利息、最後一期只剩尾數，都不採用 */
    private fun List<CreditLoanSchedulePeriod>.regularPeriodNo(loan: CreditLoan, paidDate: LocalDate): Int? =
        dropLast(1).firstOrNull { !it.isGracePeriod && !accrualStart(loan, it).isBefore(paidDate) }?.periodNo

    /** [period] 到 [asOfDate] 為止已產生的利息：已到期為整期，尚未到期則按天數計算 */
    private fun accruedInterest(loan: CreditLoan, period: CreditLoanSchedulePeriod, asOfDate: LocalDate): BigDecimal {
        val start = accrualStart(loan, period)
        return when {
            !period.dueDate.isAfter(asOfDate) -> period.scheduledInterest
            !start.isBefore(asOfDate) -> BigDecimal.ZERO
            else -> (period.scheduledInterest * BigDecimal(ChronoUnit.DAYS.between(start, asOfDate)))
                .divide(BigDecimal(ChronoUnit.DAYS.between(start, period.dueDate)), 0, RoundingMode.HALF_UP)
        }
    }

    private fun accrualStart(loan: CreditLoan, period: CreditLoanSchedulePeriod): LocalDate =
        if (period.periodNo == 1) {
            loan.startDate
        } else {
            dueDateForPeriod(loan.startDate, loan.paymentDay, period.periodNo - 1)
        }

    /**
     * 依帳上未償本金 [outstandingPrincipal] 換算 [period] 實際應繳金額；攤還表本身不反映提前還本。
     * 利息以 [interestBearingPrincipal] 計算。帳上本金不低於該期期初餘額時（例如漏記先前還款）沿用表定金額，
     * 否則依 [CreditLoan.prepaymentMode]：
     * - 縮短年限：本息平均攤還維持原月付金，省下的利息用來多還本金；本金平均攤還維持每期本金。
     * - 降低月付金：依提前還本當時的剩餘本金與剩餘期數重算每期金額。
     */
    fun payablePeriod(
        loan: CreditLoan,
        schedule: List<CreditLoanSchedulePeriod>,
        period: CreditLoanSchedulePeriod,
        payments: List<CreditLoanPayment>,
        outstandingPrincipal: BigDecimal,
        interestBearingPrincipal: BigDecimal = outstandingPrincipal,
    ): CreditLoanSchedulePeriod {
        if (outstandingPrincipal >= period.openingBalance) return period
        val installment = InstallmentTracker(loan).replay(schedule, payments, period.periodNo)
        return payableAmounts(loan, period, installment, outstandingPrincipal, interestBearingPrincipal)
    }

    private fun payableAmounts(
        loan: CreditLoan,
        period: CreditLoanSchedulePeriod,
        installment: BigDecimal,
        outstandingPrincipal: BigDecimal,
        interestBearingPrincipal: BigDecimal,
    ): CreditLoanSchedulePeriod {
        if (outstandingPrincipal >= period.openingBalance) return period
        val outstanding = outstandingPrincipal.coerceAtLeast(BigDecimal.ZERO)
        val interest = monthlyInterest(interestBearingPrincipal.coerceAtLeast(BigDecimal.ZERO), period.annualRate)
            .coerceAtMost(period.scheduledInterest)
        val principal = when {
            period.isGracePeriod -> period.scheduledPrincipal
            loan.amortization == CreditLoanAmortization.EQUAL_PRINCIPAL -> installment
            loan.prepaymentMode == CreditLoanPrepaymentMode.SHORTEN_TERM -> installment - interest
            // 還本前的利息另外收取，不從重算後的月付金扣除
            else -> installment - monthlyInterest(outstanding, period.annualRate)
        }.coerceIn(BigDecimal.ZERO, outstanding)
        val isLastPeriod = period.periodNo == loan.termMonths
        val due = if (isLastPeriod) outstanding else principal
        return period.withAmounts(due, interest, endingBalance = outstanding - due)
    }

    /**
     * 逐期推算每期金額：本息平均攤還為月付金，本金平均攤還為每期本金。
     * 縮短年限沿用攤還表；降低月付金則在實際期初本金低於預期時（表示有提前還本）重算，之後維持到下次還本或利率換段。
     */
    private inner class InstallmentTracker(private val loan: CreditLoan) {
        private var installment: BigDecimal? = null
        private var expectedOpening = loan.principal
        private var previousRate: BigDecimal? = null

        /** 依 [payments] 重播到 [untilPeriodNo]，回傳該期的每期金額。 */
        fun replay(
            schedule: List<CreditLoanSchedulePeriod>,
            payments: List<CreditLoanPayment>,
            untilPeriodNo: Int,
        ): BigDecimal {
            var result = BigDecimal.ZERO
            for (period in schedule) {
                if (period.periodNo > untilPeriodNo) break
                val paid = if (loan.prepaymentMode == CreditLoanPrepaymentMode.SHORTEN_TERM) {
                    BigDecimal.ZERO
                } else {
                    payments.filter { payment ->
                        payment.periodNo?.let { it < period.periodNo } ?: !payment.paidDate.isAfter(period.dueDate)
                    }.sumOf { it.principal }
                }
                result = next(period, loan.principal - paid)
            }
            return result
        }

        fun next(period: CreditLoanSchedulePeriod, actualOpening: BigDecimal): BigDecimal {
            if (loan.prepaymentMode == CreditLoanPrepaymentMode.SHORTEN_TERM) {
                return if (loan.amortization == CreditLoanAmortization.EQUAL_PRINCIPAL) {
                    period.scheduledPrincipal
                } else {
                    period.scheduledPayment
                }
            }
            val opening = actualOpening.coerceIn(BigDecimal.ZERO, period.openingBalance)
            if (period.isGracePeriod) {
                expectedOpening = opening
                return BigDecimal.ZERO
            }
            val isEqualPrincipal = loan.amortization == CreditLoanAmortization.EQUAL_PRINCIPAL
            val rateChanged = !isEqualPrincipal && previousRate?.compareTo(period.annualRate) != 0
            val current = installment?.takeUnless { rateChanged || opening < expectedOpening }
                ?: installmentFor(opening, period, isEqualPrincipal)
            installment = current
            previousRate = period.annualRate
            val principal = if (isEqualPrincipal) current else current - monthlyInterest(opening, period.annualRate)
            expectedOpening = opening - principal.coerceIn(BigDecimal.ZERO, opening)
            return current
        }

        private fun installmentFor(
            opening: BigDecimal,
            period: CreditLoanSchedulePeriod,
            isEqualPrincipal: Boolean,
        ): BigDecimal {
            val remainingPeriods = loan.termMonths - period.periodNo + 1
            return if (isEqualPrincipal) {
                opening.divide(BigDecimal(remainingPeriods), 0, RoundingMode.HALF_UP)
            } else {
                calculateEqualPaymentAmount(
                    remainingPrincipal = opening,
                    monthlyRate = period.annualRate.divide(TWELVE, BigDecimalMath.MATH_CONTEXT),
                    remainingPeriods = remainingPeriods,
                )
            }
        }
    }

    private val CreditLoanSchedulePeriod.openingBalance: BigDecimal
        get() = endingBalance + scheduledPrincipal

    private fun CreditLoanSchedulePeriod.withAmounts(
        principal: BigDecimal,
        interest: BigDecimal,
        endingBalance: BigDecimal,
    ): CreditLoanSchedulePeriod = copy(
        scheduledPrincipal = principal,
        scheduledInterest = interest,
        scheduledPayment = principal + interest,
        endingBalance = endingBalance,
    )

    fun activeAnnualRate(
        loan: CreditLoan,
        rateTiers: List<CreditLoanRateTier>,
        asOfDate: LocalDate,
    ): BigDecimal {
        val period = currentScheduledPeriod(loan, rateTiers, asOfDate)
        return period?.annualRate ?: activeTierRateForPeriod(rateTiers, 1)
    }

    /**
     * [period] 計息期間（上一期繳款日至本期繳款日）內、[asOfDate] 前提前還的本金，在還款前仍計息；
     * 回傳依天數比例折算的本金。提前還本時已一併登錄利息者，視為該部分利息已結清。
     */
    private fun prepaidPrincipalStillAccruing(
        loan: CreditLoan,
        period: CreditLoanSchedulePeriod,
        payments: List<CreditLoanPayment>,
        asOfDate: LocalDate,
    ): BigDecimal {
        val accrualStart = accrualStart(loan, period)
        val daysInPeriod = BigDecimal(ChronoUnit.DAYS.between(accrualStart, period.dueDate))
        return payments
            .filter { it.periodNo == null && it.interest.signum() == 0 }
            .filter { it.paidDate.isAfter(accrualStart) && !it.paidDate.isAfter(minOf(period.dueDate, asOfDate)) }
            .fold(BigDecimal.ZERO) { acc, prepayment ->
                val accruedDays = BigDecimal(ChronoUnit.DAYS.between(accrualStart, prepayment.paidDate))
                acc + (prepayment.principal * accruedDays).divide(daysInPeriod, BigDecimalMath.MATH_CONTEXT)
            }
    }

    /** [period] 繳款日之後、[asOfDate] 前（最晚到下一期繳款日）提前還的本金；利息已一併登錄者除外 */
    private fun prepaidPrincipalAfterDueDate(
        loan: CreditLoan,
        period: CreditLoanSchedulePeriod,
        payments: List<CreditLoanPayment>,
        asOfDate: LocalDate,
    ): BigDecimal {
        val nextDueDate = dueDateForPeriod(loan.startDate, loan.paymentDay, period.periodNo + 1)
        return payments
            .filter { it.periodNo == null && it.interest.signum() == 0 }
            .filter { it.paidDate.isAfter(period.dueDate) && !it.paidDate.isAfter(minOf(asOfDate, nextDueDate)) }
            .sumOf { it.principal }
    }

    private fun monthlyInterest(balance: BigDecimal, annualRate: BigDecimal): BigDecimal =
        (balance * annualRate.divide(TWELVE, BigDecimalMath.MATH_CONTEXT)).setScale(0, RoundingMode.HALF_UP)

    private companion object {
        val TWELVE: BigDecimal = BigDecimal("12")
    }
}
