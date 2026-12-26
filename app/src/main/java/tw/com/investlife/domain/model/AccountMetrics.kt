package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable
import java.math.BigDecimal

/**
 * 帳戶 11 項核心績效指標（全數採用 BigDecimal 計算）
 */
@Immutable
data class AccountMetrics(
    /** 1. 帳戶現值（帳戶餘額 + 股票市值） */
    val accountPresentValue: BigDecimal,
    /** 2. 投資本金（期初本金 + 新增本金 - 提領本金） */
    val investedCapital: BigDecimal,
    /** 3. 整體報酬率（%） */
    val totalReturnRatePercent: BigDecimal,
    /** 4. 帳戶餘額 */
    val cashBalance: BigDecimal,
    /** 5. 股票市值 */
    val stockMarketValue: BigDecimal,
    /** 6. 年化報酬率 XIRR（%）；未要求計算、期間太短或無解時為 null */
    val annualizedReturnXirrPercent: BigDecimal?,
    /** 7. 未實現損益 */
    val unrealizedPnl: BigDecimal,
    /** 8. 已實現損益 */
    val realizedPnl: BigDecimal,
    /** 9. 已發現金股息 */
    val receivedCashDividend: BigDecimal,
    /** 10. 可提領盈餘 */
    val withdrawableProfit: BigDecimal,
    /** 11. 已提領盈餘 */
    val withdrawnProfit: BigDecimal,
    /** 12. 純交易已實現損益（不含股利調整） */
    val tradeRealizedPnl: BigDecimal = realizedPnl,
    /** 13. 淨庫存成本基礎（多單成本 − 空單成本基礎） */
    val stockCostBasis: BigDecimal = BigDecimal.ZERO,
    /** 未扣現金股利的原始淨庫存成本基礎（供每日快照與歷史重建保持一致） */
    val rawStockCostBasis: BigDecimal = stockCostBasis,
    /** 14. 未償融資借款金額 */
    val marginLoanOutstanding: BigDecimal = BigDecimal.ZERO,
    /** 15. 融券擔保金與擔保價款應收餘額 */
    val shortCollateralReceivable: BigDecimal = BigDecimal.ZERO,
    /** 16. 未償股票質押借款本金 */
    val pledgeLoanOutstanding: BigDecimal = BigDecimal.ZERO,
    /** 17. 總負債（質押借款未償＋融資借款未償） */
    val totalLiabilities: BigDecimal = BigDecimal.ZERO,
    /** 18. 累計借款利息與費用（含質押利息／手續費與已結算融資利息） */
    val loanInterestPaid: BigDecimal = BigDecimal.ZERO,
    /** 19. 帳戶淨資產（帳戶現值 − 總負債） */
    val netAssetValue: BigDecimal = accountPresentValue,
    /** 20. 多單股票總市值（不含空單相抵） */
    val longMarketValue: BigDecimal = stockMarketValue.max(BigDecimal.ZERO),
    /** 21. 空單股票總市值（正值表示名目空頭部位市值） */
    val shortMarketValue: BigDecimal = BigDecimal.ZERO,
    /** 22. 撥入此帳戶之信用貸款未償本金 */
    val creditLoanOutstanding: BigDecimal = BigDecimal.ZERO,
    /** 23. 撥入此帳戶之信用貸款累計利息與費用 */
    val creditInterestPaid: BigDecimal = BigDecimal.ZERO,
    /** 24. 融資買進（BUY_MARGIN）擔保品市值（逐批依分割還原與現價計算，不含現股） */
    val marginCollateralMarketValue: BigDecimal = BigDecimal.ZERO,
    /** 25. 融券賣出（SELL_SHORT）空單市值（僅計整戶維持率口徑之融券空單，不含當沖） */
    val shortMarketValueForMaintenance: BigDecimal = BigDecimal.ZERO,
    /** 26. 融資融券整戶擔保維持率（%）；分母為 0 或任一相關代號缺報價時為 null */
    val maintenanceRatioPercent: BigDecimal? = null,
    /** 27. 計算整戶維持率時缺少有效報價之代號清單（大寫去重排序） */
    val missingQuoteSymbols: List<String> = emptyList(),
    /** 28. XIRR 為 null 是因為第一筆投入至今不足 30 天 */
    val isXirrPeriodTooShort: Boolean = false,
) {
    /** 帳戶目前是否持有融資或融券整戶維持率部位 */
    val hasMarginOrShortPosition: Boolean
        get() = marginLoanOutstanding.signum() > 0 ||
            shortCollateralReceivable.signum() > 0 ||
            marginCollateralMarketValue.signum() > 0 ||
            shortMarketValueForMaintenance.signum() > 0 ||
            missingQuoteSymbols.isNotEmpty()
}
