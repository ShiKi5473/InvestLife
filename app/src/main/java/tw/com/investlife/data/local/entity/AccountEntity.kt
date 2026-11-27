package tw.com.investlife.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "accounts",
    indices = [Index(value = ["sortOrder"])],
)
data class AccountEntity(
    @PrimaryKey(autoGenerate = true)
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
    @ColumnInfo(defaultValue = "0.6")
    val marginLoanRatio: BigDecimal = BigDecimal("0.6"),
    @ColumnInfo(defaultValue = "0.9")
    val shortDepositRatio: BigDecimal = BigDecimal("0.9"),
    val includeInSummary: Boolean = true,
    val sortOrder: Int = 0,
)
