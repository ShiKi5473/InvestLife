package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 證券帳戶領域模型
 */
@Immutable
data class Account(
    val id: Long = 0L,
    val name: String,
    val note: String = "",
    val initialCapital: BigDecimal,
    val initialDate: LocalDate,
    val feeDiscount: BigDecimal = BigDecimal("0.28"),
    val minFeeRegular: BigDecimal = BigDecimal("20"),
    val minFeeOddLot: BigDecimal = BigDecimal("1"),
    val marginRate: BigDecimal = BigDecimal("0.0625"),
    val shortRate: BigDecimal = BigDecimal("0.002"),
    val shortFeeRate: BigDecimal = BigDecimal("0.0008"),
    val marginLoanRatio: BigDecimal = BigDecimal("0.6"),
    val shortDepositRatio: BigDecimal = BigDecimal("0.9"),
    val includeInSummary: Boolean = true,
    val sortOrder: Int = 0,
)
