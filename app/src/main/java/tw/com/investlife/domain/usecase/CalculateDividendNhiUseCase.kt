package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.math.RoundingMode
import javax.inject.Inject

/**
 * 股利發放與二代健保補充保費試算結果
 */
@Immutable
data class DividendCalculationResult(
    val grossCashDividend: BigDecimal,
    val stockDividendParValue: BigDecimal,
    val totalDividendBasis: BigDecimal,
    val stockSharesReceived: BigDecimal,
    val isNhiTriggered: Boolean,
    val suggestedNhiFee: BigDecimal,
    val netCash: BigDecimal,
)

/**
 * 計算股利金額、配股股數與二代健保補充保費（單筆股利總額達 NT$ 20,000 自動計算 2.11%，支援手動覆寫）。
 */
class CalculateDividendNhiUseCase @Inject constructor() {

    operator fun invoke(
        heldShares: BigDecimal,
        cashPerShare: BigDecimal,
        stockPerShare: BigDecimal,
        remittanceFee: BigDecimal = BigDecimal.ZERO,
        overrideNhiFee: BigDecimal? = null,
    ): DividendCalculationResult {
        val safeShares = heldShares.max(BigDecimal.ZERO)
        val safeCashPerShare = cashPerShare.max(BigDecimal.ZERO)
        val safeStockPerShare = stockPerShare.max(BigDecimal.ZERO)
        val safeRemittance = remittanceFee.max(BigDecimal.ZERO)

        val grossCash = safeShares.multiply(safeCashPerShare).setScale(0, RoundingMode.FLOOR)
        // 台股每股面額 10 元，配股金額以 1 元 = 0.1 股計價；股利總額 = 現金股利 + 股票股利面額
        val stockParValue = safeShares.multiply(safeStockPerShare).setScale(0, RoundingMode.FLOOR)
        val totalDividendBasis = grossCash.add(stockParValue)
        // 無條件捨去：不足一股的畸零股不可進位成整股（避免 999.995 → 1000.00 再取整多配 1 股）
        val stockSharesReceived = safeShares.multiply(safeStockPerShare)
            .divide(PAR_VALUE_TWD, 2, RoundingMode.DOWN)

        val isNhiTriggered = totalDividendBasis >= NHI_THRESHOLD
        val suggestedNhiFee = if (isNhiTriggered) {
            // 補充保費單次給付計費上限 1,000 萬元
            totalDividendBasis.min(NHI_SINGLE_PAYMENT_CAP)
                .multiply(NHI_RATE)
                .setScale(0, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }

        val actualNhi = (overrideNhiFee ?: suggestedNhiFee).max(BigDecimal.ZERO)
        val netCash = grossCash.subtract(actualNhi).subtract(safeRemittance).max(BigDecimal.ZERO)

        return DividendCalculationResult(
            grossCashDividend = grossCash,
            stockDividendParValue = stockParValue,
            totalDividendBasis = totalDividendBasis,
            stockSharesReceived = stockSharesReceived,
            isNhiTriggered = isNhiTriggered,
            suggestedNhiFee = suggestedNhiFee,
            netCash = netCash,
        )
    }

    companion object {
        val NHI_THRESHOLD: BigDecimal = BigDecimal("20000")
        val NHI_RATE: BigDecimal = BigDecimal("0.0211")
        val NHI_SINGLE_PAYMENT_CAP: BigDecimal = BigDecimal("10000000")
        private val PAR_VALUE_TWD: BigDecimal = BigDecimal("10")
    }
}
