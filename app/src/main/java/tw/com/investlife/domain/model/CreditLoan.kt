package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

enum class CreditLoanAmortization {
    /** 本息平均攤還（年金法） */
    EQUAL_PAYMENT,

    /** 本金平均攤還 */
    EQUAL_PRINCIPAL,
}

/** 提前還本後，銀行重新計算後續還款的方式 */
enum class CreditLoanPrepaymentMode {
    /** 每期金額不變，提早還清 */
    SHORTEN_TERM,

    /** 總期數不變，依剩餘本金與剩餘期數重算每期金額 */
    REDUCE_PAYMENT,
}

enum class CreditLoanStatus {
    ACTIVE,
    CLOSED,
}

enum class CreditLoanFundSource {
    /** 外部資金（例如薪資帳戶還款） */
    EXTERNAL_FUNDS,

    /** 證券交割帳戶現金還款（僅限撥入帳戶） */
    ACCOUNT_CASH,
}

@Immutable
data class CreditLoan(
    val id: Long = 0L,
    val name: String,
    val bank: String,
    val principal: BigDecimal,
    val originationFee: BigDecimal = BigDecimal.ZERO,
    val feeDeductedFromProceeds: Boolean = true,
    val startDate: LocalDate,
    val termMonths: Int,
    val paymentDay: Int,
    val amortization: CreditLoanAmortization = CreditLoanAmortization.EQUAL_PAYMENT,
    val prepaymentMode: CreditLoanPrepaymentMode = CreditLoanPrepaymentMode.SHORTEN_TERM,
    val gracePeriodMonths: Int = 0,
    val lockInEndDate: LocalDate? = null,
    val depositAccountId: Long? = null,
    val status: CreditLoanStatus = CreditLoanStatus.ACTIVE,
    val note: String = "",
)

@Immutable
data class CreditLoanRateTier(
    val loanId: Long = 0L,
    val fromPeriod: Int,
    val annualRate: BigDecimal,
)

@Immutable
data class CreditLoanPayment(
    val id: Long = 0L,
    val loanId: Long,
    val periodNo: Int? = null,
    val paidDate: LocalDate,
    val principal: BigDecimal,
    val interest: BigDecimal = BigDecimal.ZERO,
    val penalty: BigDecimal = BigDecimal.ZERO,
    val fee: BigDecimal = BigDecimal.ZERO,
    val fundSource: CreditLoanFundSource = CreditLoanFundSource.EXTERNAL_FUNDS,
    val note: String = "",
) {
    val totalCashOutflow: BigDecimal
        get() = principal + interest + penalty + fee
}
