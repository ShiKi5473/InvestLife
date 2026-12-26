package tw.com.investlife.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import tw.com.investlife.domain.model.TradeType
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["accountId", "date"]),
        Index(value = ["accountId", "stockSymbol", "date"]),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val accountId: Long,
    val stockSymbol: String,
    val stockName: String,
    val tradeType: TradeType,
    val shares: BigDecimal,
    val price: BigDecimal,
    val fee: BigDecimal,
    val tax: BigDecimal,
    val netAmount: BigDecimal,
    val date: LocalDate,
    val note: String = "",
    val realizedPnl: BigDecimal? = null,
    val matchedCostBasis: BigDecimal? = null,
    @ColumnInfo(defaultValue = "0")
    val borrowFee: BigDecimal = BigDecimal.ZERO,
    @ColumnInfo(defaultValue = "0")
    val interest: BigDecimal = BigDecimal.ZERO,
    @ColumnInfo(defaultValue = "0")
    val leverageAmount: BigDecimal = BigDecimal.ZERO,
    val isManualLotSelection: Boolean? = null,
)
