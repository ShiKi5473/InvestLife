package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 帳戶資金異動紀錄（備註上限 10 個 Unicode 字元）
 */
@Immutable
data class CashFlow(
    val id: Long = 0L,
    val accountId: Long,
    val type: CashFlowType,
    val amount: BigDecimal,
    val date: LocalDate,
    val note: String = "",
    val groupId: Long? = null,
) {
    init {
        require(amount > BigDecimal.ZERO) { "資金異動金額必須大於 0" }
        require(note.codePointCount(0, note.length) <= MAX_NOTE_LENGTH) {
            "備註不可超過 $MAX_NOTE_LENGTH 個字元"
        }
    }

    companion object {
        const val MAX_NOTE_LENGTH = 10
    }
}
