package tw.com.investlife.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "inventory_lots",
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
            childColumns = ["buyTxId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["accountId", "stockSymbol", "buyDate"]),
        Index(value = ["buyTxId"]),
    ],
)
data class InventoryLotEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val accountId: Long,
    val stockSymbol: String,
    val buyTxId: Long,
    val originalShares: BigDecimal,
    val remainingShares: BigDecimal,
    val unitCost: BigDecimal,
    val buyDate: LocalDate,
    val customSortOrder: Int = 0,
)
