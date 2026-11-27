package tw.com.investlife.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "stock_splits",
    indices = [Index(value = ["stockSymbol", "effectiveDate"])],
)
data class StockSplitEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val stockSymbol: String,
    val effectiveDate: LocalDate,
    val numerator: BigDecimal,
    val denominator: BigDecimal,
)
