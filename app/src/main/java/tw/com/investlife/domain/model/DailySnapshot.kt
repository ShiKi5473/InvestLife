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
)
