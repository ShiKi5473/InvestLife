package tw.com.investlife.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "dividends",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["accountId", "payDate"])],
)
data class DividendEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val accountId: Long,
    val stockSymbol: String,
    val stockName: String = "",
    val exDate: LocalDate,
    val payDate: LocalDate,
    val cashPerShare: BigDecimal,
    val stockPerShare: BigDecimal,
    val heldShares: BigDecimal,
    val nhiFee: BigDecimal,
    val remittanceFee: BigDecimal,
    val netCash: BigDecimal,
    val stockDividendTxId: Long? = null,
)
