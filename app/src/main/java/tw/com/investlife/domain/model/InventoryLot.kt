package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 未沖銷庫存批次領域模型
 */
@Immutable
data class InventoryLot(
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

/**
 * 經股票分割比例還原後的動態庫存批次（不回寫修改原始資料庫紀錄）
 */
@Immutable
data class AdjustedInventoryLot(
    val lot: InventoryLot,
    val splitFactor: BigDecimal,
    val adjustedOriginalShares: BigDecimal,
    val adjustedRemainingShares: BigDecimal,
    val adjustedUnitCost: BigDecimal,
    val costBasis: BigDecimal,
)

/**
 * 依個股彙總的還原後庫存摘要
 */
@Immutable
data class AdjustedHoldingSummary(
    val stockSymbol: String,
    val totalShares: BigDecimal,
    val averageUnitCost: BigDecimal,
    val totalCostBasis: BigDecimal,
    val lots: List<AdjustedInventoryLot>,
)
