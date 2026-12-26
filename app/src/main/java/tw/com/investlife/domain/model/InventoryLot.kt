package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.math.RoundingMode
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
) {
    /**
     * 剩餘股數的成本（元）。平倉成本以平倉前後的差額計算，讓各次平倉成本加上剩餘成本永遠等於買進成本；
     * 剛好 0.5 元時歸入先平倉的部分。
     */
    val remainingCost: BigDecimal
        get() = remainingShares.multiply(unitCost).setScale(0, RoundingMode.HALF_DOWN)
}

/**
 * 經股票分割比例還原後的動態庫存批次（不回寫修改原始資料庫紀錄）
 *
 * @property adjustedRemainingShares 分割後的剩餘股數；畸零股由同部位各批分攤，單批可能是小數，合計為整數
 */
@Immutable
data class AdjustedInventoryLot(
    val lot: InventoryLot,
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
