package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

enum class PledgeLoanType {
    /** 券商不限用途款項借貸 */
    BROKER_UNRESTRICTED,

    /** 銀行股票質借 */
    BANK_PLEDGE,

    /** 其他質押借款 */
    OTHER,
}

enum class PledgeLoanStatus {
    ACTIVE,
    CLOSED,
}

enum class PledgeCollateralSource {
    /** 本 App 證券帳戶庫存 */
    ACCOUNT_INVENTORY,

    /** App 外手動輸入之擔保股票 */
    EXTERNAL,
}

enum class PledgeLoanEventType {
    /** 撥款（現金增加、未償本金增加） */
    DRAW,

    /** 還本（現金減少、未償本金減少） */
    REPAY,

    /** 付息（現金減少、計入融資成本） */
    INTEREST,

    /** 手續費（現金減少、計入融資成本） */
    FEE,
}

enum class PledgeRiskLevel {
    SAFE,
    WARNING,
    CALL,
}

@Immutable
data class PledgeLoan(
    val id: Long = 0L,
    val accountId: Long,
    val lender: String,
    val loanType: PledgeLoanType,
    val annualRate: BigDecimal,
    val warningRatio: BigDecimal = BigDecimal("150"),
    val callRatio: BigDecimal = BigDecimal("130"),
    val startDate: LocalDate,
    val maturityDate: LocalDate? = null,
    val status: PledgeLoanStatus = PledgeLoanStatus.ACTIVE,
    val note: String = "",
)

@Immutable
data class PledgeCollateral(
    val id: Long = 0L,
    val loanId: Long,
    val stockSymbol: String,
    val stockName: String,
    val shares: BigDecimal,
    val source: PledgeCollateralSource,
    val sourceAccountId: Long? = null,
    val pledgedDate: LocalDate,
    val releasedDate: LocalDate? = null,
)

@Immutable
data class PledgeLoanEvent(
    val id: Long = 0L,
    val loanId: Long,
    val type: PledgeLoanEventType,
    val amount: BigDecimal,
    val date: LocalDate,
    val note: String = "",
    val affectsAccountCash: Boolean = true,
)
