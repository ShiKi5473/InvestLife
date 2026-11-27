package tw.com.investlife.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import java.math.BigDecimal
import java.time.LocalDate

@Entity(
    tableName = "cash_flows",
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
data class CashFlowEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val accountId: Long,
    val type: CashFlowType,
    val amount: BigDecimal,
    val date: LocalDate,
    val note: String = "",
    val groupId: Long? = null,
) {
    init {
        require(note.codePointCount(0, note.length) <= CashFlow.MAX_NOTE_LENGTH) {
            "資金異動備註不可超過 ${CashFlow.MAX_NOTE_LENGTH} 個字元"
        }
    }
}
