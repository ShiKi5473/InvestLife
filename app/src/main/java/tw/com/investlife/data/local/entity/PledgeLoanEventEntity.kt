package tw.com.investlife.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import tw.com.investlife.domain.model.PledgeLoanEventType
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "pledge_loan_events",
    foreignKeys = [
        ForeignKey(
            entity = PledgeLoanEntity::class,
            parentColumns = ["id"],
            childColumns = ["loanId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["loanId", "date"])],
)
data class PledgeLoanEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val loanId: Long,
    val type: PledgeLoanEventType,
    val amount: BigDecimal,
    val date: LocalDate,
    @ColumnInfo(defaultValue = "")
    val note: String = "",
    @ColumnInfo(defaultValue = "1")
    val affectsAccountCash: Boolean = true,
)
