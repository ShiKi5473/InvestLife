package tw.com.investlife.domain.model

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate

/**
 * 台股金融運算規範常數（Domain 層嚴禁使用 Double，全數以 BigDecimal 計算）
 */
object FinancialConstants {
    val DIVISION_CONTEXT: MathContext = MathContext(16, RoundingMode.HALF_UP)

    /** 券商法定手續費率 0.1425% */
    val TW_FEE_RATE: BigDecimal = BigDecimal("0.001425")

    /** 一般整股／零股最低手續費（元） */
    val TW_MIN_FEE_REGULAR: BigDecimal = BigDecimal("20")
    val TW_MIN_FEE_ODD_LOT: BigDecimal = BigDecimal("1")

    /** 證交稅率：一般 0.3%、當沖減半 0.15%、ETF 0.1% */
    val TW_TAX_RATE_NORMAL: BigDecimal = BigDecimal("0.003")
    val TW_TAX_RATE_DAY_TRADE: BigDecimal = BigDecimal("0.0015")
    val TW_TAX_RATE_ETF: BigDecimal = BigDecimal("0.001")

    /** 現股當沖減半稅率適用截止日（證券交易稅條例第 2 條之 2；政策延長時調整此處） */
    val DAY_TRADE_TAX_REDUCED_UNTIL: LocalDate = LocalDate.of(2027, 12, 31)

    /** 債券 ETF 停徵證交稅截止日（證券交易稅條例第 2 條之 1，2026-12-22 三讀延長 10 年） */
    val BOND_ETF_TAX_EXEMPT_UNTIL: LocalDate = LocalDate.of(2036, 12, 31)

    /** 主動式債券 ETF 自此日起才納入停徵，截止日與債券 ETF 相同 */
    val ACTIVE_BOND_ETF_TAX_EXEMPT_FROM: LocalDate = LocalDate.of(2027, 1, 1)

    val HUNDRED: BigDecimal = BigDecimal("100")
    val SHARES_PER_LOT: BigDecimal = BigDecimal("1000")
}
