package tw.com.investlife.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "pledge_loans",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["accountId", "status"])],
)
data class PledgeLoanEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val accountId: Long,
    val lender: String,
    val loanType: PledgeLoanType,
    val annualRate: BigDecimal,
    @ColumnInfo(defaultValue = "150")
    val warningRatio: BigDecimal = BigDecimal("150"),
    @ColumnInfo(defaultValue = "130")
    val callRatio: BigDecimal = BigDecimal("130"),
    val startDate: LocalDate,
    val maturityDate: LocalDate? = null,
    @ColumnInfo(defaultValue = "ACTIVE")
    val status: PledgeLoanStatus = PledgeLoanStatus.ACTIVE,
    @ColumnInfo(defaultValue = "")
    val note: String = "",
)
