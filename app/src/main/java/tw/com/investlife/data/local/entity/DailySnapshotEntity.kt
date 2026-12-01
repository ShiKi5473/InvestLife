package tw.com.investlife.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "daily_snapshots",
    primaryKeys = ["date", "accountId"],
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["accountId", "date"])],
)
data class DailySnapshotEntity(
    val date: LocalDate,
    val accountId: Long,
    val totalMarketValue: BigDecimal,
    val totalCost: BigDecimal,
    val cashBalance: BigDecimal,
    // v4：淨資產與總負債（舊資料為 NULL，不回填推估值）
    val netAssetValue: BigDecimal? = null,
    val totalLiabilities: BigDecimal? = null,
    // v5：是否為歷史市值回補的推估快照
    @ColumnInfo(defaultValue = "0")
    val isEstimated: Boolean = false,
)
