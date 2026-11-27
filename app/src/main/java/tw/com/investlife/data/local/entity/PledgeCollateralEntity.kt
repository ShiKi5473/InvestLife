package tw.com.investlife.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import tw.com.investlife.domain.model.PledgeCollateralSource
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "pledge_collaterals",
    foreignKeys = [
        ForeignKey(
            entity = PledgeLoanEntity::class,
            parentColumns = ["id"],
            childColumns = ["loanId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["loanId"]),
        Index(value = ["sourceAccountId", "stockSymbol"]),
    ],
)
data class PledgeCollateralEntity(
    @PrimaryKey(autoGenerate = true)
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
