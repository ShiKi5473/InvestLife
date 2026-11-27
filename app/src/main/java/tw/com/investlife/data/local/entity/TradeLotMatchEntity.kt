package tw.com.investlife.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "trade_lot_matches",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["closeTxId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["accountId", "closeDate"]),
        Index(value = ["closeTxId"]),
    ],
)
data class TradeLotMatchEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val closeTxId: Long,
    val openTxId: Long,
    val lotId: Long,
    val accountId: Long,
    val stockSymbol: String,
    val stockName: String,
    val matchedShares: BigDecimal,
    val openDate: LocalDate,
    val openUnitCost: BigDecimal,
    val closeDate: LocalDate,
    val closePrice: BigDecimal,
    val allocatedCostBasis: BigDecimal,
    val allocatedNetProceeds: BigDecimal,
    val allocatedFee: BigDecimal,
    val allocatedTax: BigDecimal,
    val realizedPnl: BigDecimal,
)
