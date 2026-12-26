package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

/**
 * 台股股票代號分類輔助（00 開頭視為 ETF；00xxxB 為債券 ETF、00xxxC 為外幣計價債券 ETF、00xxxD 為主動式債券 ETF）
 */
object StockSymbolClassifier {
    fun isEtf(stockSymbol: String): Boolean =
        stockSymbol.trim().uppercase().startsWith("00")

    /** 不動產投資信託受益證券（REITs，01xxxT）；依不動產證券化條例第 49 條免徵證交稅 */
    fun isReit(stockSymbol: String): Boolean {
        val code = stockSymbol.trim().uppercase()
        return code.length == 6 && code.startsWith("01") && code.endsWith("T")
    }

    /** 指數投資證券（ETN，02xxxx）；依證交稅條例適用 0.1% */
    fun isEtn(stockSymbol: String): Boolean {
        val code = stockSymbol.trim().uppercase()
        return code.length == 6 && code.startsWith("02")
    }

    /** 臺灣存託憑證（TDR，91 開頭 4 碼或 6 碼）；依財政部函釋適用 0.1% */
    fun isTdr(stockSymbol: String): Boolean {
        val code = stockSymbol.trim().uppercase()
        return code.startsWith("91") && (code.length == 4 || code.length == 6)
    }

    /** 認購（售）權證／牛熊證：上市 03–08 開頭、上櫃 70–73 開頭的 6 碼代號；適用 0.1% */
    fun isWarrant(stockSymbol: String): Boolean {
        val code = stockSymbol.trim().uppercase()
        if (code.length != 6) return false
        val prefix = code.substring(0, 2)
        return prefix in WARRANT_PREFIXES
    }

    private val WARRANT_PREFIXES = setOf("03", "04", "05", "06", "07", "08", "70", "71", "72", "73")

    /** 含主動式；槓桿型（L）與反向型（R）債券 ETF 不適用停徵證交稅，不列入 */
    fun isBondEtf(stockSymbol: String): Boolean =
        isEtf(stockSymbol) && stockSymbol.trim().uppercase().last() in "BCD"

    fun isActiveBondEtf(stockSymbol: String): Boolean =
        isEtf(stockSymbol) && stockSymbol.trim().endsWith("D", ignoreCase = true)

    /** [tradeDate] 賣出時是否停徵證交稅 */
    fun isBondEtfTaxExempt(stockSymbol: String, tradeDate: LocalDate): Boolean =
        isBondEtf(stockSymbol) &&
            !tradeDate.isAfter(FinancialConstants.BOND_ETF_TAX_EXEMPT_UNTIL) &&
            (!isActiveBondEtf(stockSymbol) || !tradeDate.isBefore(FinancialConstants.ACTIVE_BOND_ETF_TAX_EXEMPT_FROM))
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
    val borrowFee: BigDecimal = BigDecimal.ZERO,
    val leverageAmount: BigDecimal = BigDecimal.ZERO,
)

/**
 * 計算台股買賣手續費（含整股/零股低消與進位模式）與證交稅（現股 0.3%、當沖 0.15%、ETF 0.1%、債券 ETF 停徵免稅）。
 * 當沖減半與債券 ETF 停徵都有適用期限，依 `tradeDate` 判斷。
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
        tradeDate: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
        dayTradeEligibleShares: BigDecimal? = null,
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
        tradeDate = tradeDate,
        dayTradeEligibleShares = dayTradeEligibleShares,
        marginLoanRatio = account.marginLoanRatio,
        shortDepositRatio = account.shortDepositRatio,
        shortFeeRate = account.shortFeeRate,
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
        tradeDate: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
        dayTradeEligibleShares: BigDecimal? = null,
        marginLoanRatio: BigDecimal = BigDecimal("0.6"),
        shortDepositRatio: BigDecimal = BigDecimal("0.9"),
        shortFeeRate: BigDecimal = BigDecimal.ZERO,
    ): TradeCostBreakdown {
        if (tradeType == TradeType.STOCK_DIVIDEND) {
            return TradeCostBreakdown(
                grossAmount = BigDecimal.ZERO,
                fee = BigDecimal.ZERO,
                tax = BigDecimal.ZERO,
                netAmount = BigDecimal.ZERO,
                signedCashFlow = BigDecimal.ZERO,
            )
        }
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

        val isBondEtfTaxExempt = isEtf != false && StockSymbolClassifier.isBondEtfTaxExempt(stockSymbol, tradeDate)
        val isReitExempt = isEtf != false && StockSymbolClassifier.isReit(stockSymbol)
        val isDayTradeTaxReduced = !tradeDate.isAfter(FinancialConstants.DAY_TRADE_TAX_REDUCED_UNTIL)
        val resolvedIsEtf = isEtf ?: StockSymbolClassifier.isEtf(stockSymbol)
        val isPointOnePercentSecurity = resolvedIsEtf ||
            (
                isEtf != false && (
                    StockSymbolClassifier.isEtn(stockSymbol) ||
                        StockSymbolClassifier.isTdr(stockSymbol) ||
                        StockSymbolClassifier.isWarrant(stockSymbol)
                    )
                )
        val tax = when {
            tradeType.isBuySide -> BigDecimal.ZERO
            isBondEtfTaxExempt || isReitExempt -> BigDecimal.ZERO
            isPointOnePercentSecurity -> grossAmount.multiply(FinancialConstants.TW_TAX_RATE_ETF).setScale(0, RoundingMode.FLOOR)
            tradeType == TradeType.DAY_TRADE_SHORT_SELL || !isDayTradeTaxReduced ->
                grossAmount.multiply(FinancialConstants.TW_TAX_RATE_NORMAL).setScale(0, RoundingMode.FLOOR)
            dayTradeEligibleShares != null -> {
                val eligible = dayTradeEligibleShares.coerceAtLeast(BigDecimal.ZERO).min(shares)
                when {
                    eligible.signum() == 0 ->
                        grossAmount.multiply(FinancialConstants.TW_TAX_RATE_NORMAL).setScale(0, RoundingMode.FLOOR)
                    eligible.compareTo(shares) == 0 ->
                        grossAmount.multiply(FinancialConstants.TW_TAX_RATE_DAY_TRADE).setScale(0, RoundingMode.FLOOR)
                    else -> {
                        val dayTradeGross = grossAmount.multiply(eligible)
                            .divide(shares, 0, RoundingMode.HALF_UP)
                        val normalGross = grossAmount.subtract(dayTradeGross)
                        val dayTradeTax = dayTradeGross
                            .multiply(FinancialConstants.TW_TAX_RATE_DAY_TRADE)
                            .setScale(0, RoundingMode.FLOOR)
                        val normalTax = normalGross
                            .multiply(FinancialConstants.TW_TAX_RATE_NORMAL)
                            .setScale(0, RoundingMode.FLOOR)
                        dayTradeTax.add(normalTax)
                    }
                }
            }
            tradeType.isDayTrade ->
                grossAmount.multiply(FinancialConstants.TW_TAX_RATE_DAY_TRADE).setScale(0, RoundingMode.FLOOR)
            else ->
                grossAmount.multiply(FinancialConstants.TW_TAX_RATE_NORMAL).setScale(0, RoundingMode.FLOOR)
        }

        val netAmount = if (tradeType.isBuySide) {
            grossAmount.add(fee)
        } else {
            grossAmount.subtract(fee).subtract(tax)
        }

        val borrowFee = if (tradeType == TradeType.SELL_SHORT) {
            grossAmount.multiply(shortFeeRate).setScale(0, RoundingMode.FLOOR)
        } else {
            BigDecimal.ZERO
        }

        val leverageAmount = when (tradeType) {
            TradeType.BUY_MARGIN -> grossAmount
                .multiply(marginLoanRatio)
                .divide(FinancialConstants.SHARES_PER_LOT, 0, RoundingMode.FLOOR)
                .multiply(FinancialConstants.SHARES_PER_LOT)
                .min(grossAmount)
            TradeType.SELL_SHORT -> grossAmount
                .multiply(shortDepositRatio)
                .setScale(0, RoundingMode.FLOOR)
            else -> BigDecimal.ZERO
        }

        val signedCashFlow = when (tradeType) {
            TradeType.BUY_MARGIN -> netAmount.subtract(leverageAmount).negate()
            TradeType.SELL_SHORT -> if (leverageAmount.signum() > 0) {
                leverageAmount.add(borrowFee).negate()
            } else {
                netAmount
            }
            else -> if (tradeType.isBuySide) netAmount.negate() else netAmount
        }

        return TradeCostBreakdown(
            grossAmount = grossAmount,
            fee = fee,
            tax = tax,
            netAmount = netAmount,
            signedCashFlow = signedCashFlow,
            borrowFee = borrowFee,
            leverageAmount = leverageAmount,
        )
    }
}
