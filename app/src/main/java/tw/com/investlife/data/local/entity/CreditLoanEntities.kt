package tw.com.investlife.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import tw.com.investlife.domain.model.CreditLoanAmortization
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPrepaymentMode
import tw.com.investlife.domain.model.CreditLoanStatus
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "credit_loans",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["depositAccountId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index(value = ["depositAccountId", "status"])],
)
data class CreditLoanEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val bank: String,
    val principal: BigDecimal,
    @ColumnInfo(defaultValue = "0")
    val originationFee: BigDecimal = BigDecimal.ZERO,
    @ColumnInfo(defaultValue = "1")
    val feeDeductedFromProceeds: Boolean = true,
    val startDate: LocalDate,
    val termMonths: Int,
    val paymentDay: Int,
    @ColumnInfo(defaultValue = "EQUAL_PAYMENT")
    val amortization: CreditLoanAmortization = CreditLoanAmortization.EQUAL_PAYMENT,
    @ColumnInfo(defaultValue = "0")
    val gracePeriodMonths: Int = 0,
    val lockInEndDate: LocalDate? = null,
    val depositAccountId: Long? = null,
    @ColumnInfo(defaultValue = "ACTIVE")
    val status: CreditLoanStatus = CreditLoanStatus.ACTIVE,
    @ColumnInfo(defaultValue = "")
    val note: String = "",
    @ColumnInfo(defaultValue = "SHORTEN_TERM")
    val prepaymentMode: CreditLoanPrepaymentMode = CreditLoanPrepaymentMode.SHORTEN_TERM,
)

@Entity(
    tableName = "credit_loan_rate_tiers",
    primaryKeys = ["loanId", "fromPeriod"],
    foreignKeys = [
        ForeignKey(
            entity = CreditLoanEntity::class,
            parentColumns = ["id"],
            childColumns = ["loanId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class CreditLoanRateTierEntity(
    val loanId: Long,
    val fromPeriod: Int,
    val annualRate: BigDecimal,
)

@Entity(
    tableName = "credit_loan_payments",
    foreignKeys = [
        ForeignKey(
            entity = CreditLoanEntity::class,
            parentColumns = ["id"],
            childColumns = ["loanId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["loanId", "paidDate"])],
)
data class CreditLoanPaymentEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val loanId: Long,
    val periodNo: Int? = null,
    val paidDate: LocalDate,
    val principal: BigDecimal,
    @ColumnInfo(defaultValue = "0")
    val interest: BigDecimal = BigDecimal.ZERO,
    @ColumnInfo(defaultValue = "0")
    val penalty: BigDecimal = BigDecimal.ZERO,
    @ColumnInfo(defaultValue = "0")
    val fee: BigDecimal = BigDecimal.ZERO,
    @ColumnInfo(defaultValue = "EXTERNAL_FUNDS")
    val fundSource: CreditLoanFundSource = CreditLoanFundSource.EXTERNAL_FUNDS,
    @ColumnInfo(defaultValue = "")
    val note: String = "",
)
