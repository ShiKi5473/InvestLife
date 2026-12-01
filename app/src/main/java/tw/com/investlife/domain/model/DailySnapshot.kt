package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 帳戶每日資產快照
 */
@Immutable
data class DailySnapshot(
    val date: LocalDate,
    val accountId: Long,
    val totalMarketValue: BigDecimal,
    val totalCost: BigDecimal,
    val cashBalance: BigDecimal,
    /** 帳戶淨資產（帳戶現值 − 總負債）；Room v4 之前寫入的舊快照為 null */
    val netAssetValue: BigDecimal? = null,
    /** 總負債（質押＋融資未償）；Room v4 之前寫入的舊快照為 null */
    val totalLiabilities: BigDecimal? = null,
)
