package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.TradeType
import java.math.BigDecimal
import java.math.RoundingMode
import javax.inject.Inject

/**
 * 台股股票代號分類輔助（00 開頭視為 ETF，適用 0.1% 證交稅率）
 */
object StockSymbolClassifier {
    fun isEtf(stockSymbol: String): Boolean = stockSymbol.trim().startsWith("00")
}

/**
 * 交易成本與交割淨額試算結果
 */
@Immutable
data class TradeCostBreakdown(
    val grossAmount: BigDecimal,
    val fee: BigDecimal,
    val tax: BigDecimal,
    val netAmount: BigDecimal,
    val signedCashFlow: BigDecimal,
)

/**
 * 計算台股買賣手續費（含整股/零股低消與進位模式）與證交稅（現股 0.3%、ETF 0.1%、當沖 0.15%）。
 */
class CalculateTradeCostUseCase @Inject constructor() {

    operator fun invoke(
        account: Account,
        stockSymbol: String,
        tradeType: TradeType,
        shares: BigDecimal,
        price: BigDecimal,
        feeRoundingMode: FeeRoundingMode = FeeRoundingMode.FLOOR,
        isEtf: Boolean? = null,
    ): TradeCostBreakdown = invoke(
        shares = shares,
        price = price,
        tradeType = tradeType,
        feeDiscount = account.feeDiscount,
        minFeeRegular = account.minFeeRegular,
        minFeeOddLot = account.minFeeOddLot,
        feeRoundingMode = feeRoundingMode,
        stockSymbol = stockSymbol,
        isEtf = isEtf,
    )

    operator fun invoke(
        shares: BigDecimal,
        price: BigDecimal,
        tradeType: TradeType,
        feeDiscount: BigDecimal,
        minFeeRegular: BigDecimal = FinancialConstants.TW_MIN_FEE_REGULAR,
        minFeeOddLot: BigDecimal = FinancialConstants.TW_MIN_FEE_ODD_LOT,
        feeRoundingMode: FeeRoundingMode = FeeRoundingMode.FLOOR,
        stockSymbol: String = "",
        isEtf: Boolean? = null,
    ): TradeCostBreakdown {
        require(shares > BigDecimal.ZERO) { "交易股數必須大於 0" }
        require(price > BigDecimal.ZERO) { "成交價格必須大於 0" }
        require(feeDiscount >= BigDecimal.ZERO) { "手續費折數不可小於 0" }

        val grossAmount = shares.multiply(price).setScale(0, RoundingMode.HALF_UP)

        val rawFee = grossAmount
            .multiply(FinancialConstants.TW_FEE_RATE)
            .multiply(feeDiscount)
            .setScale(0, feeRoundingMode.toJavaRoundingMode())

        val minimumFee = if (shares >= FinancialConstants.SHARES_PER_LOT) {
            minFeeRegular
        } else {
            minFeeOddLot
        }
        val fee = if (rawFee > minimumFee) rawFee else minimumFee

        val resolvedIsEtf = isEtf ?: StockSymbolClassifier.isEtf(stockSymbol)
        val tax = if (tradeType.isBuySide) {
            BigDecimal.ZERO
        } else {
            val taxRate = when {
                resolvedIsEtf -> FinancialConstants.TW_TAX_RATE_ETF
                tradeType.isDayTrade -> FinancialConstants.TW_TAX_RATE_DAY_TRADE
                else -> FinancialConstants.TW_TAX_RATE_NORMAL
            }
            grossAmount.multiply(taxRate).setScale(0, RoundingMode.FLOOR)
        }

        val netAmount = if (tradeType.isBuySide) {
            grossAmount.add(fee)
        } else {
            grossAmount.subtract(fee).subtract(tax)
        }
        val signedCashFlow = if (tradeType.isBuySide) netAmount.negate() else netAmount

        return TradeCostBreakdown(
            grossAmount = grossAmount,
            fee = fee,
            tax = tax,
            netAmount = netAmount,
            signedCashFlow = signedCashFlow,
        )
    }
}
