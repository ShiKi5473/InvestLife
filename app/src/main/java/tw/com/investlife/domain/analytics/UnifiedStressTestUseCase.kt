package tw.com.investlife.domain.analytics

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AccountMetrics
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.toReferencePrices
import tw.com.investlife.domain.usecase.AccountLedgerData
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.LiabilityMath
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

/**
 * 統合壓力測試輸入之單一帳戶資料（已載入帳本與基準指標）。
 */
data class StressTestAccountInput(
    val account: Account,
    val ledgerData: AccountLedgerData,
    val baseMetrics: AccountMetrics,
)

/**
 * 統合壓力測試輸入之單筆質押借款資料。
 */
data class StressTestPledgeInput(
    val accountName: String,
    val loan: PledgeLoan,
    val collaterals: List<PledgeCollateral>,
    val events: List<PledgeLoanEvent>,
)

/**
 * 單一跌幅情境下之單筆質押借款維持率與補救金額。
 */
@Immutable
data class StressedPledgeRow(
    val loanId: Long,
    val accountId: Long,
    val accountName: String,
    val lender: String,
    val outstandingPrincipal: BigDecimal,
    val stressedCollateralMarketValue: BigDecimal,
    val maintenanceRatioPercent: BigDecimal?,
    val riskLevel: PledgeRiskLevel,
    val callRatioPercent: BigDecimal,
    val warningRatioPercent: BigDecimal,
    val requiredRepaymentToTarget: BigDecimal?,
    val missingQuoteSymbols: List<String>,
)

/**
 * 單一跌幅情境下之單一帳戶融資融券整戶維持率與補救金額。
 */
@Immutable
data class StressedMarginAccountRow(
    val accountId: Long,
    val accountName: String,
    val marginLoanOutstanding: BigDecimal,
    val stressedMarginCollateralMarketValue: BigDecimal,
    val shortCollateralReceivable: BigDecimal,
    val stressedShortMarketValue: BigDecimal,
    val maintenanceRatioPercent: BigDecimal?,
    val riskLevel: PledgeRiskLevel,
    val requiredMarginRepaymentToTarget: BigDecimal?,
    val needsShortCover: Boolean,
    val missingQuoteSymbols: List<String>,
)

/**
 * 單一大盤跌幅情境之統合壓力測試結果。
 */
@Immutable
data class StressTestScenarioResult(
    val marketDropPercent: BigDecimal,
    val stressedNetAssetValue: BigDecimal,
    val navChangeAmount: BigDecimal,
    val navChangePercent: BigDecimal?,
    val creditLoanOutstanding: BigDecimal,
    val pledgeRows: List<StressedPledgeRow>,
    val marginAccountRows: List<StressedMarginAccountRow>,
    val totalRequiredRepaymentToTarget: BigDecimal,
    val anyNeedsShortCover: Boolean,
)

/**
 * 統合壓力測試矩陣（涵蓋淨資產、質押維持率、融資融券整戶維持率與信貸本金不變）。
 */
@Immutable
data class UnifiedStressTestReport(
    val asOfDate: LocalDate,
    val baseNetAssetValue: BigDecimal,
    val creditLoanOutstanding: BigDecimal,
    val targetMaintenanceRatioPercent: BigDecimal,
    val marginWarningRatioPercent: BigDecimal,
    val marginCallRatioPercent: BigDecimal,
    val scenarios: List<StressTestScenarioResult>,
)

/**
 * 融資還款回到目標維持率之結果。
 */
data class MarginRepaymentPlan(
    val requiredMarginRepayment: BigDecimal,
    val needsShortCover: Boolean,
)

/**
 * 統合壓力測試矩陣計算引擎（純 BigDecimal）。
 */
class UnifiedStressTestUseCase @Inject constructor(
    private val calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
    private val calculatePledgeStatusUseCase: CalculatePledgeStatusUseCase,
) {

    operator fun invoke(
        asOfDate: LocalDate,
        accounts: List<StressTestAccountInput>,
        pledgeInputs: List<StressTestPledgeInput>,
        quotesBySymbol: Map<String, StockQuote>,
        allSplits: List<StockSplit>,
        prefs: AppPreferences = AppPreferences(),
        profileResolver: AssetProfileResolver = AssetProfileResolver(),
        unassignedCreditLoanOutstanding: BigDecimal = BigDecimal.ZERO,
        targetMaintenanceRatioPercent: BigDecimal = DEFAULT_TARGET_MAINTENANCE_RATIO_PERCENT,
        marketDropPercents: List<BigDecimal> = DEFAULT_MARKET_DROP_PERCENTS,
    ): UnifiedStressTestReport {
        val upperQuotes = quotesBySymbol.entries.associate { (k, v) -> k.trim().uppercase() to v }

        val activePledges = pledgeInputs.filter { input ->
            if (input.loan.status != PledgeLoanStatus.ACTIVE) return@filter false
            val eligibleEvents = input.events.filter { !it.date.isAfter(asOfDate) }
            LiabilityMath.pledgeOutstanding(eligibleEvents).signum() > 0
        }

        val relevantSymbols = linkedSetOf<String>()
        for (accountInput in accounts) {
            for (lot in accountInput.ledgerData.openLots) {
                if (!lot.buyDate.isAfter(asOfDate) && lot.remainingShares.signum() > 0) {
                    relevantSymbols += lot.stockSymbol.trim().uppercase()
                }
            }
        }
        for (pledgeInput in activePledges) {
            for (col in pledgeInput.collaterals) {
                if (!col.pledgedDate.isAfter(asOfDate) &&
                    (col.releasedDate == null || col.releasedDate.isAfter(asOfDate))
                ) {
                    relevantSymbols += col.stockSymbol.trim().uppercase()
                }
            }
        }

        // 股數單位以實際報價判斷，不可隨模擬的跌幅改變
        val referencePrices = upperQuotes.values.toReferencePrices()
        val multiplierBySymbol = relevantSymbols.associateWith { sym ->
            profileResolver.resolve(sym).exposureMultiplier
        }

        val baseNetAssetValue = accounts
            .fold(BigDecimal.ZERO) { acc, item -> acc.add(item.baseMetrics.netAssetValue) }
            .subtract(unassignedCreditLoanOutstanding)
        val totalCreditLoanOutstanding = accounts
            .fold(BigDecimal.ZERO) { acc, item -> acc.add(item.baseMetrics.creditLoanOutstanding) }
            .add(unassignedCreditLoanOutstanding)

        val marginWarnRatio = prefs.diagnosticThresholds.marginMaintenanceWarningPercent
        val marginCallRatio = prefs.diagnosticThresholds.marginMaintenanceCallPercent

        val scenarios = marketDropPercents.map { dropPercent ->
            val stressedQuotesBySymbol = LinkedHashMap<String, StockQuote>(relevantSymbols.size)
            val stressedPricesBySymbol = LinkedHashMap<String, BigDecimal>(relevantSymbols.size)

            for (sym in relevantSymbols) {
                val quote = upperQuotes[sym] ?: continue
                if (quote.lastPrice.signum() <= 0) continue
                val multiplier = multiplierBySymbol[sym] ?: BigDecimal.ONE
                val shocked = shockPrice(
                    basePrice = quote.lastPrice,
                    marketDropPercent = dropPercent,
                    exposureMultiplier = multiplier,
                )
                stressedQuotesBySymbol[sym] = quote.copy(lastPrice = shocked)
                stressedPricesBySymbol[sym] = shocked
            }

            var stressedAccountsNav = BigDecimal.ZERO
            val marginAccountRows = mutableListOf<StressedMarginAccountRow>()

            for (accountInput in accounts) {
                val stressedMetrics = calculateAccountMetricsUseCase.calculate(
                    account = accountInput.account,
                    data = accountInput.ledgerData,
                    currentPrices = stressedPricesBySymbol,
                    valuationDate = asOfDate,
                    prefs = prefs,
                    allowZeroQuoteInMaintenance = true,
                    referencePrices = referencePrices,
                )
                stressedAccountsNav = stressedAccountsNav.add(stressedMetrics.netAssetValue)

                if (accountInput.baseMetrics.hasMarginOrShortPosition || stressedMetrics.hasMarginOrShortPosition) {
                    val ratio = stressedMetrics.maintenanceRatioPercent
                    val plan = if (ratio == null) {
                        null
                    } else {
                        calculateMarginRepaymentToTarget(
                            marginLoanOutstanding = stressedMetrics.marginLoanOutstanding,
                            marginCollateralMarketValue = stressedMetrics.marginCollateralMarketValue,
                            shortCollateralReceivable = stressedMetrics.shortCollateralReceivable,
                            shortMarketValue = stressedMetrics.shortMarketValueForMaintenance,
                            targetRatioPercent = targetMaintenanceRatioPercent,
                        )
                    }
                    val riskLevel = LiabilityMath.classifyMarginRiskLevel(
                        hasPosition = true,
                        maintenanceRatioPercent = ratio,
                        missingQuoteSymbols = stressedMetrics.missingQuoteSymbols,
                        warningRatioPercent = marginWarnRatio,
                        callRatioPercent = marginCallRatio,
                    )
                    marginAccountRows += StressedMarginAccountRow(
                        accountId = accountInput.account.id,
                        accountName = accountInput.account.name,
                        marginLoanOutstanding = stressedMetrics.marginLoanOutstanding,
                        stressedMarginCollateralMarketValue = stressedMetrics.marginCollateralMarketValue,
                        shortCollateralReceivable = stressedMetrics.shortCollateralReceivable,
                        stressedShortMarketValue = stressedMetrics.shortMarketValueForMaintenance,
                        maintenanceRatioPercent = ratio,
                        riskLevel = riskLevel,
                        requiredMarginRepaymentToTarget = plan?.requiredMarginRepayment,
                        needsShortCover = plan?.needsShortCover ?: false,
                        missingQuoteSymbols = stressedMetrics.missingQuoteSymbols,
                    )
                }
            }

            val stressedNetAssetValue = stressedAccountsNav.subtract(unassignedCreditLoanOutstanding)
            val navChangeAmount = stressedNetAssetValue.subtract(baseNetAssetValue)
            val navChangePercent = if (baseNetAssetValue.signum() > 0) {
                navChangeAmount
                    .multiply(FinancialConstants.HUNDRED)
                    .divide(baseNetAssetValue, 2, RoundingMode.HALF_UP)
            } else {
                null
            }

            val pledgeRows = activePledges.map { pledgeInput ->
                val summary = calculatePledgeStatusUseCase(
                    loan = pledgeInput.loan,
                    collaterals = pledgeInput.collaterals,
                    events = pledgeInput.events,
                    quotesBySymbol = stressedQuotesBySymbol,
                    allSplits = allSplits,
                    asOfDate = asOfDate,
                    allowZeroPrice = true,
                )
                // 與融資帳戶一致：缺報價時擔保品市值不完整，不試算維持率與還款金額
                val isMissingQuotes = summary.missingQuoteSymbols.isNotEmpty()
                val ratio = summary.maintenanceRatioPercent.takeUnless { isMissingQuotes }
                val requiredRepayment = ratio?.let {
                    calculatePledgeRepaymentToTarget(
                        outstandingPrincipal = summary.outstandingPrincipal,
                        collateralMarketValue = summary.collateralMarketValue,
                        targetRatioPercent = targetMaintenanceRatioPercent,
                    )
                }
                StressedPledgeRow(
                    loanId = pledgeInput.loan.id,
                    accountId = pledgeInput.loan.accountId,
                    accountName = pledgeInput.accountName,
                    lender = pledgeInput.loan.lender,
                    outstandingPrincipal = summary.outstandingPrincipal,
                    stressedCollateralMarketValue = summary.collateralMarketValue,
                    maintenanceRatioPercent = ratio,
                    riskLevel = if (isMissingQuotes) PledgeRiskLevel.WARNING else summary.riskLevel,
                    callRatioPercent = pledgeInput.loan.callRatio,
                    warningRatioPercent = pledgeInput.loan.warningRatio,
                    requiredRepaymentToTarget = requiredRepayment,
                    missingQuoteSymbols = summary.missingQuoteSymbols,
                )
            }

            val totalRequiredRepayment = pledgeRows
                .mapNotNull { it.requiredRepaymentToTarget }
                .fold(BigDecimal.ZERO) { acc, v -> acc.add(v) }
                .add(
                    marginAccountRows
                        .mapNotNull { it.requiredMarginRepaymentToTarget }
                        .fold(BigDecimal.ZERO) { acc, v -> acc.add(v) },
                )

            StressTestScenarioResult(
                marketDropPercent = dropPercent,
                stressedNetAssetValue = stressedNetAssetValue,
                navChangeAmount = navChangeAmount,
                navChangePercent = navChangePercent,
                creditLoanOutstanding = totalCreditLoanOutstanding,
                pledgeRows = pledgeRows,
                marginAccountRows = marginAccountRows,
                totalRequiredRepaymentToTarget = totalRequiredRepayment,
                anyNeedsShortCover = marginAccountRows.any { it.needsShortCover },
            )
        }

        return UnifiedStressTestReport(
            asOfDate = asOfDate,
            baseNetAssetValue = baseNetAssetValue,
            creditLoanOutstanding = totalCreditLoanOutstanding,
            targetMaintenanceRatioPercent = targetMaintenanceRatioPercent,
            marginWarningRatioPercent = marginWarnRatio,
            marginCallRatioPercent = marginCallRatio,
            scenarios = scenarios,
        )
    }

    companion object {
        val DEFAULT_TARGET_MAINTENANCE_RATIO_PERCENT: BigDecimal = BigDecimal("160")

        val DEFAULT_MARKET_DROP_PERCENTS: List<BigDecimal> = listOf(
            BigDecimal("10"),
            BigDecimal("20"),
            BigDecimal("30"),
            BigDecimal("40"),
        )

        /**
         * 依大盤跌幅與實質曝險乘數計算衝擊後股價（個股 beta = 1，價格最低為 0）。
         */
        fun shockPrice(
            basePrice: BigDecimal,
            marketDropPercent: BigDecimal,
            exposureMultiplier: BigDecimal,
        ): BigDecimal {
            if (basePrice.signum() <= 0) return BigDecimal.ZERO
            val dropRatio = marketDropPercent.divide(FinancialConstants.HUNDRED, FinancialConstants.DIVISION_CONTEXT)
            val factor = BigDecimal.ONE
                .subtract(dropRatio.multiply(exposureMultiplier, FinancialConstants.DIVISION_CONTEXT))
                .max(BigDecimal.ZERO)
            return basePrice.multiply(factor, FinancialConstants.DIVISION_CONTEXT)
        }

        /**
         * 質押回到目標安全維持率所需還款金額：
         * `X = 借款餘額 − 擔保品市值 ÷ 目標比率`（`< 0` 取 `0`，上限為借款餘額）。
         */
        fun calculatePledgeRepaymentToTarget(
            outstandingPrincipal: BigDecimal,
            collateralMarketValue: BigDecimal,
            targetRatioPercent: BigDecimal,
        ): BigDecimal {
            if (outstandingPrincipal.signum() <= 0 || targetRatioPercent.signum() <= 0) {
                return BigDecimal.ZERO
            }
            if (outstandingPrincipal.multiply(targetRatioPercent)
                    .compareTo(collateralMarketValue.multiply(FinancialConstants.HUNDRED)) <= 0
            ) {
                return BigDecimal.ZERO
            }
            val collateralOverTarget = collateralMarketValue
                .multiply(FinancialConstants.HUNDRED)
                .divide(targetRatioPercent, FinancialConstants.DIVISION_CONTEXT)
            val raw = outstandingPrincipal.subtract(collateralOverTarget)
            if (raw.signum() <= 0) return BigDecimal.ZERO
            return raw.setScale(0, RoundingMode.CEILING).min(outstandingPrincipal)
        }

        /**
         * 融資整戶回到目標安全維持率所需償還融資金額：
         * `X = 融資金額 + 融券市值 − (融資市值 + 融券擔保) ÷ 目標比率`，限制在 `0..融資金額`；
         * 若償還到 0 仍不足以達到目標維持率（由空單造成），標示 `needsShortCover = true`。
         */
        fun calculateMarginRepaymentToTarget(
            marginLoanOutstanding: BigDecimal,
            marginCollateralMarketValue: BigDecimal,
            shortCollateralReceivable: BigDecimal,
            shortMarketValue: BigDecimal,
            targetRatioPercent: BigDecimal,
        ): MarginRepaymentPlan {
            val totalDebt = marginLoanOutstanding.add(shortMarketValue)
            val totalCollateral = marginCollateralMarketValue.add(shortCollateralReceivable)
            if (totalDebt.signum() <= 0 || targetRatioPercent.signum() <= 0) {
                return MarginRepaymentPlan(BigDecimal.ZERO, needsShortCover = false)
            }
            if (totalDebt.multiply(targetRatioPercent)
                    .compareTo(totalCollateral.multiply(FinancialConstants.HUNDRED)) <= 0
            ) {
                return MarginRepaymentPlan(BigDecimal.ZERO, needsShortCover = false)
            }

            val cappedMaxRepay = marginLoanOutstanding.max(BigDecimal.ZERO)
            val needsShortCover = shortMarketValue.multiply(targetRatioPercent)
                .compareTo(totalCollateral.multiply(FinancialConstants.HUNDRED)) > 0
            if (needsShortCover) {
                return MarginRepaymentPlan(
                    requiredMarginRepayment = cappedMaxRepay,
                    needsShortCover = true,
                )
            }

            val collateralOverTarget = totalCollateral
                .multiply(FinancialConstants.HUNDRED)
                .divide(targetRatioPercent, FinancialConstants.DIVISION_CONTEXT)
            val raw = totalDebt.subtract(collateralOverTarget)
            val repay = if (raw.signum() <= 0) {
                BigDecimal.ZERO
            } else {
                raw.setScale(0, RoundingMode.CEILING).min(cappedMaxRepay)
            }
            return MarginRepaymentPlan(
                requiredMarginRepayment = repay,
                needsShortCover = false,
            )
        }
    }
}
