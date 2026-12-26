package tw.com.investlife.domain.analytics

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AccountMetrics
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.CreditLoanStatus
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.usecase.AccountExternalFlow
import tw.com.investlife.domain.usecase.CreditLoanScheduleCalculator
import tw.com.investlife.domain.usecase.ExternalCashFlowBuilder
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.domain.usecase.PledgeLoanStatusSummary
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject

/**
 * 投資健檢判定嚴重度（GOOD = 狀態良好、INFO = 參考資訊、WARNING = 留意、DANGER = 高風險）
 */
enum class DiagnosticSeverity {
    GOOD,
    INFO,
    WARNING,
    DANGER,
}

/**
 * 投資健檢規則代碼；UI 依代碼對應字串資源，domain 層不含顯示文字。
 */
enum class DiagnosticCode {
    /** 單一持股占比 */
    SINGLE_STOCK_CONCENTRATION,

    /** 前三大持股占比 */
    TOP3_CONCENTRATION,

    /** 負債 ÷ 淨資產 */
    LEVERAGE,

    /** 質押借款目前已低於追繳線 */
    PLEDGE_BELOW_CALL,

    /** 質押借款觸及追繳線所需跌幅 */
    PLEDGE_STRESS,

    /** 質押擔保品缺報價，無法完整計算維持率 */
    PLEDGE_MISSING_QUOTE,

    /** 近 12 個月股息 ÷ 預估年利息 */
    INCOME_COVERAGE,

    /** 整體報酬率 */
    TOTAL_RETURN,

    /** 近 12 個月平倉勝率與平均持有天數 */
    TRADING_BEHAVIOR,

    /** 近 12 個月最大回撤（時間加權，已排除出入金） */
    MAX_DRAWDOWN,

    /** 實質市場曝險倍數 */
    EXPOSURE_MULTIPLIER,

    /** 單一穿透產業占比 */
    SECTOR_CONCENTRATION,

    /** 重疊權值股對單一公司的實質曝險 */
    OVERLAP_EXPOSURE,

    /** 部分 ETF 缺乏公開成分資料 */
    METADATA_MISSING,

    /** 現金防禦月數（可用正現金 ÷ 每月含本金借款支出） */
    RUNWAY,

    /** 負利差檢核（近 12 個月 TWR − 加權借款年利率） */
    NEGATIVE_CARRY,
}

/**
 * 單條健檢判定結果。
 *
 * @param value 主要指標數值（百分比、倍數或天數，依 [code] 而定）
 * @param threshold 觸發此嚴重度的門檻值（無門檻時為 null）
 * @param subject 指標對象（如股票代號、借款機構），可為 null
 * @param secondaryValue 補充數值（如平均持有天數），可為 null
 * @param count 補充筆數（如平倉筆數），可為 null
 */
@Immutable
data class DiagnosticFinding(
    val code: DiagnosticCode,
    val severity: DiagnosticSeverity,
    val value: BigDecimal?,
    val threshold: BigDecimal? = null,
    val subject: String? = null,
    val secondaryValue: BigDecimal? = null,
    val count: Int? = null,
)

/**
 * 健檢門檻值（百分比以 0–100 表示；倍數以小數倍表示）。
 */
@Immutable
data class DiagnosticThresholds(
    val singleStockWarningPercent: BigDecimal = BigDecimal("30"),
    val singleStockDangerPercent: BigDecimal = BigDecimal("50"),
    val top3WarningPercent: BigDecimal = BigDecimal("70"),
    val leverageWarningPercent: BigDecimal = BigDecimal("30"),
    val leverageDangerPercent: BigDecimal = BigDecimal("60"),
    /** 跌幅小於等於此值即觸及追繳線 → WARNING */
    val pledgeStressWarningDropPercent: BigDecimal = BigDecimal("30"),
    /** 跌幅小於等於此值即觸及追繳線 → DANGER */
    val pledgeStressDangerDropPercent: BigDecimal = BigDecimal("15"),
    /** 股息覆蓋倍數低於此值 → WARNING */
    val incomeCoverageWarningRatio: BigDecimal = BigDecimal("1.5"),
    /** 股息覆蓋倍數低於此值 → DANGER */
    val incomeCoverageDangerRatio: BigDecimal = BigDecimal("1"),
    /** 近 12 個月最大回撤大於等於此值 → WARNING */
    val drawdownWarningPercent: BigDecimal = BigDecimal("15"),
    /** 近 12 個月最大回撤大於等於此值 → DANGER */
    val drawdownDangerPercent: BigDecimal = BigDecimal("30"),
    /** 實質市場曝險倍數大於等於此值 → WARNING */
    val exposureMultiplierWarning: BigDecimal = BigDecimal("1.5"),
    /** 實質市場曝險倍數大於等於此值 → DANGER */
    val exposureMultiplierDanger: BigDecimal = BigDecimal("2.0"),
    /** 單一穿透產業占多單總曝險大於等於此值 → WARNING */
    val sectorConcentrationWarningPercent: BigDecimal = BigDecimal("40"),
    /** 單一穿透產業占多單總曝險大於等於此值 → DANGER */
    val sectorConcentrationDangerPercent: BigDecimal = BigDecimal("60"),
    /** 單一公司重疊實質曝險占淨資產大於等於此值 → WARNING */
    val overlapExposureWarningPercent: BigDecimal = BigDecimal("35"),
    /** 單一公司重疊實質曝險占淨資產大於等於此值 → DANGER */
    val overlapExposureDangerPercent: BigDecimal = BigDecimal("50"),
    /** 現金防禦月數（Runway）低於此值 → WARNING */
    val runwayWarningMonths: BigDecimal = BigDecimal("6"),
    /** 現金防禦月數（Runway）低於此值 → DANGER */
    val runwayDangerMonths: BigDecimal = BigDecimal("3"),
    /** 是否啟用負利差檢核（12 個月 TWR − 加權借款年利率） */
    val negativeCarryEnabled: Boolean = true,
    /** 負利差容忍門檻（%）：TWR − APR < 此值時 → WARNING */
    val negativeCarryTolerancePercent: BigDecimal = BigDecimal.ZERO,
    /** 融資融券整戶維持率警戒線（%，低於此值 → WARNING） */
    val marginMaintenanceWarningPercent: BigDecimal = BigDecimal("140"),
    /** 融資融券整戶維持率追繳線（%，低於此值 → CALL） */
    val marginMaintenanceCallPercent: BigDecimal = BigDecimal("130"),
) {
    /**
     * 門檻是否合理：全部大於 0、百分比類（不含負債比與倍數）不超過 100，
     * 且「越高越危險」的指標留意 < 高風險，「越低越危險」的指標高風險 < 留意。
     */
    fun isValid(): Boolean {
        val all = listOf(
            singleStockWarningPercent, singleStockDangerPercent, top3WarningPercent,
            leverageWarningPercent, leverageDangerPercent,
            pledgeStressWarningDropPercent, pledgeStressDangerDropPercent,
            incomeCoverageWarningRatio, incomeCoverageDangerRatio,
            drawdownWarningPercent, drawdownDangerPercent,
            exposureMultiplierWarning, exposureMultiplierDanger,
            sectorConcentrationWarningPercent, sectorConcentrationDangerPercent,
            overlapExposureWarningPercent, overlapExposureDangerPercent,
            runwayWarningMonths, runwayDangerMonths,
            marginMaintenanceWarningPercent, marginMaintenanceCallPercent,
        )
        if (all.any { it.signum() <= 0 }) return false
        val percents = listOf(
            singleStockWarningPercent, singleStockDangerPercent, top3WarningPercent,
            pledgeStressWarningDropPercent, pledgeStressDangerDropPercent,
            drawdownWarningPercent, drawdownDangerPercent,
            sectorConcentrationWarningPercent, sectorConcentrationDangerPercent,
            overlapExposureWarningPercent, overlapExposureDangerPercent,
        )
        if (percents.any { it > FinancialConstants.HUNDRED }) return false
        if (negativeCarryTolerancePercent < BigDecimal("-100") ||
            negativeCarryTolerancePercent > FinancialConstants.HUNDRED
        ) {
            return false
        }
        return singleStockWarningPercent < singleStockDangerPercent &&
            leverageWarningPercent < leverageDangerPercent &&
            drawdownWarningPercent < drawdownDangerPercent &&
            exposureMultiplierWarning < exposureMultiplierDanger &&
            sectorConcentrationWarningPercent < sectorConcentrationDangerPercent &&
            overlapExposureWarningPercent < overlapExposureDangerPercent &&
            pledgeStressDangerDropPercent < pledgeStressWarningDropPercent &&
            incomeCoverageDangerRatio < incomeCoverageWarningRatio &&
            runwayDangerMonths < runwayWarningMonths &&
            marginMaintenanceCallPercent < marginMaintenanceWarningPercent
    }
}

/**
 * 持股集中度輸入（由 [HoldingsAnalyticsReport] 轉入，避免健檢引擎依賴整份報表）。
 */
@Immutable
data class ConcentrationSnapshot(
    val holdingCount: Int,
    val top1Symbol: String?,
    val top1Name: String?,
    val top1RatioPercent: BigDecimal,
    val top3RatioPercent: BigDecimal,
)

/**
 * 單筆質押借款壓力測試結果（假設全部擔保品同幅下跌）。
 *
 * @param scenarios 跌幅（%）→ 下跌後維持率（%）
 * @param callTriggerDropPercent 觸及追繳線所需跌幅（%），目前已低於追繳線時為 0
 */
@Immutable
data class PledgeStressResult(
    val loanId: Long,
    val accountId: Long,
    val lender: String,
    val outstandingPrincipal: BigDecimal,
    val currentRatioPercent: BigDecimal,
    val callRatioPercent: BigDecimal,
    val warningRatioPercent: BigDecimal,
    val scenarios: List<Pair<BigDecimal, BigDecimal>>,
    val callTriggerDropPercent: BigDecimal,
)

/**
 * 健檢引擎使用的部位輸入（可為多單或空單）。
 */
@Immutable
data class PortfolioPosition(
    val symbol: String,
    val name: String = "",
    val marketValue: BigDecimal,
    val isShort: Boolean = false,
)

/**
 * 單一穿透產業之多單曝險彙總。
 */
@Immutable
data class SectorExposureItem(
    val sector: String,
    val amount: BigDecimal,
    val ratioPercent: BigDecimal,
)

/**
 * 單一公司重疊實質曝險明細（直接持股＋各檔 ETF 穿透權重×倍數）。
 */
@Immutable
data class OverlapExposureItem(
    val symbol: String,
    val name: String,
    val directExposure: BigDecimal,
    val etfExposure: BigDecimal,
    val totalExposure: BigDecimal,
    val ratioOfNavPercent: BigDecimal?,
)

/**
 * 投資健檢事實與判定結果（所有數值皆由 BigDecimal 規則計算，不含任何推論或預測）。
 */
@Immutable
data class PortfolioFacts(
    val asOfDate: LocalDate,
    val netAssetValue: BigDecimal,
    val investedCapital: BigDecimal,
    val totalLiabilities: BigDecimal,
    val leverageRatioPercent: BigDecimal?,
    val totalReturnRatePercent: BigDecimal?,
    val unrealizedPnl: BigDecimal,
    val realizedPnl: BigDecimal,
    val concentration: ConcentrationSnapshot,
    val ttmDividendIncome: BigDecimal,
    val estimatedAnnualInterest: BigDecimal,
    val incomeCoverageRatio: BigDecimal?,
    val pledgeStress: List<PledgeStressResult>,
    val closedTradeCount: Int,
    val winRatePercent: BigDecimal?,
    val avgHoldingDays: BigDecimal?,
    /** 近 12 個月最大回撤（%）；淨值快照不足 [PortfolioDiagnosticsUseCase.MIN_DRAWDOWN_SAMPLES] 筆時為 null */
    val maxDrawdownPercent: BigDecimal? = null,
    /** 目前距離近 12 個月高點的回撤（%） */
    val currentDrawdownPercent: BigDecimal? = null,
    /** 近 12 個月內含淨資產的快照日數 */
    val navSampleDays: Int = 0,
    /** 實質市場曝險倍數（(Σ 多單×乘數 − Σ 空單×乘數) ÷ 淨資產）；淨資產 ≤ 0 或無部位時為 null */
    val effectiveExposureMultiplier: BigDecimal? = null,
    /** 穿透產業分布之多單正曝險總額（不含反向避險部位） */
    val totalLongSectorExposure: BigDecimal = BigDecimal.ZERO,
    /** 穿透產業曝險分布（依金額由大到小） */
    val sectorExposures: List<SectorExposureItem> = emptyList(),
    /** 反向避險 ETF 之名目曝險金額（正值顯示） */
    val inverseHedgeAmount: BigDecimal = BigDecimal.ZERO,
    /** 重疊權值股實質曝險前三大 */
    val topOverlapExposures: List<OverlapExposureItem> = emptyList(),
    /** 缺乏成分資料的 ETF 檔數 */
    val missingMetadataEtfCount: Int = 0,
    /** 股息覆蓋倍數口徑 */
    val incomeCoverageBasis: IncomeCoverageBasis = IncomeCoverageBasis.INTEREST_ONLY,
    /** 依所選口徑換算的每月借款支出 */
    val estimatedMonthlyDebtOutflow: BigDecimal = BigDecimal.ZERO,
    /** 現金防禦月數（可用現金 ÷ 含本金每月借款支出）；無借款支出時為 null */
    val runwayMonths: BigDecimal? = null,
    /** 近 12 個月時間加權報酬率（%） */
    val twr12MonthPercent: BigDecimal? = null,
    /** 加權借款年利率（%） */
    val weightedDebtAprPercent: BigDecimal? = null,
    /** 近 12 個月 TWR − 加權借款年利率（%） */
    val negativeCarrySpreadPercent: BigDecimal? = null,
    val findings: List<DiagnosticFinding>,
)

/**
 * 規則式投資健檢引擎（純 BigDecimal，嚴禁 Double / Float；不含股價預測或買賣建議）。
 */
class PortfolioDiagnosticsUseCase @Inject constructor(
    private val creditScheduleCalculator: CreditLoanScheduleCalculator,
) {
    constructor() : this(CreditLoanScheduleCalculator())

    /**
     * @param accountMetrics 目標帳戶與其指標（成對傳入，避免順序錯位）
     * @param positions 多單與空單部位明細（提供時用於計算穿透產業、重疊權值股、實質曝險倍數與排除寬基 ETF 的集中度）
     * @param profileResolver 資產屬性與 ETF 成分解析器
     */
    operator fun invoke(
        asOfDate: LocalDate,
        accountMetrics: List<Pair<Account, AccountMetrics>>,
        concentration: ConcentrationSnapshot = ConcentrationSnapshot(0, null, null, BigDecimal.ZERO, BigDecimal.ZERO),
        pledgeSummaries: List<PledgeLoanStatusSummary>,
        dividends: List<Dividend>,
        matches: List<TradeLotMatch>,
        snapshots: List<DailySnapshot> = emptyList(),
        cashFlows: List<CashFlow> = emptyList(),
        thresholds: DiagnosticThresholds = DiagnosticThresholds(),
        positions: List<PortfolioPosition> = emptyList(),
        profileResolver: AssetProfileResolver = AssetProfileResolver(),
        creditLoans: List<CreditLoan> = emptyList(),
        creditRateTiers: List<CreditLoanRateTier> = emptyList(),
        creditPayments: List<CreditLoanPayment> = emptyList(),
        incomeCoverageBasis: IncomeCoverageBasis = IncomeCoverageBasis.INTEREST_ONLY,
        includeUnassignedCreditLoans: Boolean = true,
    ): PortfolioFacts {
        val metrics = accountMetrics.map { it.second }
        val includedAccountIds = accountMetrics.map { it.first.id }.toSet()
        val eligibleCreditLoans = creditLoans.filter { loan ->
            loan.depositAccountId in includedAccountIds ||
                (includeUnassignedCreditLoans && loan.depositAccountId == null)
        }
        val unassignedCreditLoans = if (includeUnassignedCreditLoans) {
            creditLoans.filter { it.depositAccountId == null }
        } else {
            emptyList()
        }
        val unassignedCreditOutstanding = LiabilityMath.creditLoanOutstanding(
            loans = unassignedCreditLoans,
            payments = creditPayments,
            asOfDate = asOfDate,
        )

        val accountsNetAssetValue = metrics.sumOf { it.netAssetValue }
        val netAssetValue = accountsNetAssetValue.subtract(unassignedCreditOutstanding)
        val investedCapital = metrics.sumOf { it.investedCapital }
        val totalLiabilities = metrics.sumOf { it.totalLiabilities }.add(unassignedCreditOutstanding)
        val withdrawnProfit = metrics.sumOf { it.withdrawnProfit }
        val unrealizedPnl = metrics.sumOf { it.unrealizedPnl }
        val realizedPnl = metrics.sumOf { it.realizedPnl }

        // 與首頁總報酬率一致：(帳戶淨資產 + 已提領盈餘 − 投資本金) ÷ 投資本金（未撥入帳戶之信貸不扭曲投資報酬率）
        val totalReturnRatePercent = if (investedCapital.signum() > 0) {
            accountsNetAssetValue.add(withdrawnProfit).subtract(investedCapital)
                .multiply(FinancialConstants.HUNDRED)
                .divide(investedCapital, 2, RoundingMode.HALF_UP)
        } else {
            null
        }

        val leverageRatioPercent = if (totalLiabilities.signum() > 0 && netAssetValue.signum() > 0) {
            totalLiabilities.multiply(FinancialConstants.HUNDRED)
                .divide(netAssetValue, 2, RoundingMode.HALF_UP)
        } else {
            null
        }

        val activeSummaries = pledgeSummaries.filter {
            it.loan.status == PledgeLoanStatus.ACTIVE && it.outstandingPrincipal.signum() > 0
        }
        val pledgeStress = activeSummaries.mapNotNull { buildStressResult(it) }

        val ttmStart = asOfDate.minusDays(365)
        val ttmDividendIncome = dividends
            .filter { it.payDate.isAfter(ttmStart) && !it.payDate.isAfter(asOfDate) }
            .sumOf { it.netCash }

        // 借款利息與每月固定支出（融資＋質押＋信貸）
        val pledgeAnnualInterest = activeSummaries.sumOf { summary ->
            summary.outstandingPrincipal.multiply(summary.loan.annualRate)
        }
        val marginAnnualInterest = accountMetrics.sumOf { (account, m) ->
            m.marginLoanOutstanding.multiply(account.marginRate)
        }

        val tiersByLoan = creditRateTiers.groupBy { it.loanId }
        val activeCreditLoans = eligibleCreditLoans.mapNotNull { loan ->
            if (loan.status != CreditLoanStatus.ACTIVE || asOfDate.isBefore(loan.startDate)) return@mapNotNull null
            val outstanding = LiabilityMath.creditLoanOutstanding(
                loans = listOf(loan),
                payments = creditPayments,
                asOfDate = asOfDate,
            )
            if (outstanding.signum() <= 0) null else loan to outstanding
        }

        var creditMonthlyInterest = BigDecimal.ZERO
        var creditMonthlyPrincipal = BigDecimal.ZERO
        for ((loan, outstanding) in activeCreditLoans) {
            val schedule = creditScheduleCalculator.generateSchedule(loan, tiersByLoan[loan.id].orEmpty())
            val payments = creditPayments.filter { it.loanId == loan.id && !it.paidDate.isAfter(asOfDate) }
            // 本期已繳時改看下一期，才與已扣除該筆本金的未償餘額一致
            val period = creditScheduleCalculator.currentScheduledPeriod(
                schedule = schedule,
                asOfDate = asOfDate,
                paidPeriodNos = payments.mapNotNull { it.periodNo }.toSet(),
            )?.let { creditScheduleCalculator.payablePeriod(loan, schedule, it, payments, outstanding) }
            if (period != null) {
                creditMonthlyInterest = creditMonthlyInterest.add(period.scheduledInterest)
                creditMonthlyPrincipal = creditMonthlyPrincipal.add(period.scheduledPrincipal)
            }
        }

        val estimatedAnnualInterest = pledgeAnnualInterest
            .add(marginAnnualInterest)
            .add(creditMonthlyInterest.multiply(TWELVE))
            .setScale(0, RoundingMode.HALF_UP)

        val monthlyMarginInterest = marginAnnualInterest.divide(TWELVE, FinancialConstants.DIVISION_CONTEXT)
        val monthlyPledgeInterest = pledgeAnnualInterest.divide(TWELVE, FinancialConstants.DIVISION_CONTEXT)
        val monthlyInterestOutflow = monthlyMarginInterest
            .add(monthlyPledgeInterest)
            .add(creditMonthlyInterest)
        val monthlyFullOutflow = monthlyInterestOutflow.add(creditMonthlyPrincipal)

        val selectedMonthlyOutflow = when (incomeCoverageBasis) {
            IncomeCoverageBasis.INTEREST_ONLY -> monthlyInterestOutflow
            IncomeCoverageBasis.PRINCIPAL_AND_INTEREST -> monthlyFullOutflow
        }
        val estimatedMonthlyDebtOutflow = selectedMonthlyOutflow.setScale(0, RoundingMode.HALF_UP)

        val monthlyDividend = ttmDividendIncome.divide(TWELVE, FinancialConstants.DIVISION_CONTEXT)
        val incomeCoverageRatio = if (selectedMonthlyOutflow.signum() > 0) {
            monthlyDividend.divide(selectedMonthlyOutflow, 2, RoundingMode.HALF_UP)
        } else {
            null
        }

        val availableCash = metrics.sumOf { it.cashBalance.max(BigDecimal.ZERO) }
        val runwayMonths = if (monthlyFullOutflow.signum() > 0) {
            availableCash.divide(monthlyFullOutflow, 1, RoundingMode.HALF_UP)
        } else {
            null
        }

        val recentMatches = matches.filter { it.closeDate.isAfter(ttmStart) && !it.closeDate.isAfter(asOfDate) }
        val pnlByCloseTx = recentMatches.groupBy { it.closeTxId }
            .mapValues { (_, list) -> list.sumOf { it.realizedPnl } }
        val closedTradeCount = pnlByCloseTx.size
        val winRatePercent = if (closedTradeCount > 0) {
            BigDecimal(pnlByCloseTx.values.count { it.signum() > 0 })
                .multiply(FinancialConstants.HUNDRED)
                .divide(BigDecimal(closedTradeCount), 1, RoundingMode.HALF_UP)
        } else {
            null
        }
        val avgHoldingDays = costWeightedHoldingDays(recentMatches)

        val drawdown = computeDrawdown(
            asOfDate = asOfDate,
            accounts = accountMetrics.map { it.first },
            snapshots = snapshots,
            cashFlows = cashFlows,
            pledgeSummaries = pledgeSummaries,
            creditLoans = creditLoans.filter { it.depositAccountId in includedAccountIds },
            creditPayments = creditPayments,
        )

        var weightedPrincipalAprSum = BigDecimal.ZERO
        var totalDebtPrincipal = BigDecimal.ZERO
        for (summary in activeSummaries) {
            totalDebtPrincipal = totalDebtPrincipal.add(summary.outstandingPrincipal)
            weightedPrincipalAprSum = weightedPrincipalAprSum.add(
                summary.outstandingPrincipal.multiply(summary.loan.annualRate),
            )
        }
        for ((account, m) in accountMetrics) {
            if (m.marginLoanOutstanding.signum() > 0) {
                totalDebtPrincipal = totalDebtPrincipal.add(m.marginLoanOutstanding)
                weightedPrincipalAprSum = weightedPrincipalAprSum.add(
                    m.marginLoanOutstanding.multiply(account.marginRate),
                )
            }
        }
        for ((loan, outstanding) in activeCreditLoans) {
            val apr = creditScheduleCalculator.activeAnnualRate(
                loan = loan,
                rateTiers = tiersByLoan[loan.id].orEmpty(),
                asOfDate = asOfDate,
            )
            totalDebtPrincipal = totalDebtPrincipal.add(outstanding)
            weightedPrincipalAprSum = weightedPrincipalAprSum.add(outstanding.multiply(apr))
        }
        val weightedDebtAprPercent = if (totalDebtPrincipal.signum() > 0) {
            weightedPrincipalAprSum
                .divide(totalDebtPrincipal, FinancialConstants.DIVISION_CONTEXT)
                .multiply(FinancialConstants.HUNDRED)
                .setScale(2, RoundingMode.HALF_UP)
        } else {
            null
        }
        val twr12MonthPercent = drawdown.twr12MonthPercent
        // 報酬率是整段期間的累計值，紀錄太短時不能直接減去年利率
        val negativeCarrySpreadPercent = if (
            twr12MonthPercent != null &&
            weightedDebtAprPercent != null &&
            drawdown.coveredDays >= MIN_CARRY_COVERAGE_DAYS
        ) {
            twr12MonthPercent.subtract(weightedDebtAprPercent)
        } else {
            null
        }

        val lookThrough = computeLookThrough(
            positions = positions,
            netAssetValue = netAssetValue,
            fallbackConcentration = concentration,
            profileResolver = profileResolver,
        )

        val findings = buildList {
            addConcentrationFindings(lookThrough.concentration, thresholds)
            addExposureMultiplierFinding(lookThrough.hasPositions, lookThrough.effectiveExposureMultiplier, thresholds)
            addSectorConcentrationFinding(lookThrough.sectorExposures, lookThrough.totalLongSectorExposure, thresholds)
            addOverlapExposureFinding(lookThrough.topOverlapExposures, thresholds)
            if (lookThrough.missingMetadataEtfCount > 0) {
                add(
                    DiagnosticFinding(
                        code = DiagnosticCode.METADATA_MISSING,
                        severity = DiagnosticSeverity.INFO,
                        value = null,
                        count = lookThrough.missingMetadataEtfCount,
                    ),
                )
            }
            addLeverageFinding(leverageRatioPercent, thresholds)
            addPledgeFindings(activeSummaries, pledgeStress, thresholds)
            addIncomeCoverageFinding(incomeCoverageRatio, thresholds)
            addRunwayFinding(runwayMonths, thresholds)
            addNegativeCarryFinding(
                spreadPercent = negativeCarrySpreadPercent,
                weightedAprPercent = weightedDebtAprPercent,
                thresholds = thresholds,
            )
            drawdown.maxDrawdownPercent?.let { maxDd ->
                val (severity, threshold) = classifyHigherRiskier(
                    maxDd,
                    thresholds.drawdownWarningPercent,
                    thresholds.drawdownDangerPercent,
                )
                add(
                    DiagnosticFinding(
                        code = DiagnosticCode.MAX_DRAWDOWN,
                        severity = severity,
                        value = maxDd,
                        threshold = threshold,
                        secondaryValue = drawdown.currentDrawdownPercent,
                        count = drawdown.sampleDays,
                    ),
                )
            }
            if (totalReturnRatePercent != null) {
                add(
                    DiagnosticFinding(
                        code = DiagnosticCode.TOTAL_RETURN,
                        severity = if (totalReturnRatePercent.signum() >= 0) DiagnosticSeverity.GOOD else DiagnosticSeverity.INFO,
                        value = totalReturnRatePercent,
                    ),
                )
            }
            if (winRatePercent != null) {
                add(
                    DiagnosticFinding(
                        code = DiagnosticCode.TRADING_BEHAVIOR,
                        severity = DiagnosticSeverity.INFO,
                        value = winRatePercent,
                        secondaryValue = avgHoldingDays,
                        count = closedTradeCount,
                    ),
                )
            }
        }.sortedByDescending { it.severity.ordinal }

        return PortfolioFacts(
            asOfDate = asOfDate,
            netAssetValue = netAssetValue,
            investedCapital = investedCapital,
            totalLiabilities = totalLiabilities,
            leverageRatioPercent = leverageRatioPercent,
            totalReturnRatePercent = totalReturnRatePercent,
            unrealizedPnl = unrealizedPnl,
            realizedPnl = realizedPnl,
            concentration = lookThrough.concentration,
            ttmDividendIncome = ttmDividendIncome,
            estimatedAnnualInterest = estimatedAnnualInterest,
            incomeCoverageRatio = incomeCoverageRatio,
            pledgeStress = pledgeStress,
            closedTradeCount = closedTradeCount,
            winRatePercent = winRatePercent,
            avgHoldingDays = avgHoldingDays,
            maxDrawdownPercent = drawdown.maxDrawdownPercent,
            currentDrawdownPercent = drawdown.currentDrawdownPercent,
            navSampleDays = drawdown.sampleDays,
            effectiveExposureMultiplier = lookThrough.effectiveExposureMultiplier,
            totalLongSectorExposure = lookThrough.totalLongSectorExposure,
            sectorExposures = lookThrough.sectorExposures,
            inverseHedgeAmount = lookThrough.inverseHedgeAmount,
            topOverlapExposures = lookThrough.topOverlapExposures,
            missingMetadataEtfCount = lookThrough.missingMetadataEtfCount,
            incomeCoverageBasis = incomeCoverageBasis,
            estimatedMonthlyDebtOutflow = estimatedMonthlyDebtOutflow,
            runwayMonths = runwayMonths,
            twr12MonthPercent = twr12MonthPercent,
            weightedDebtAprPercent = weightedDebtAprPercent,
            negativeCarrySpreadPercent = negativeCarrySpreadPercent,
            findings = findings,
        )
    }

    private data class LookThroughResult(
        val hasPositions: Boolean,
        val concentration: ConcentrationSnapshot,
        val effectiveExposureMultiplier: BigDecimal?,
        val totalLongSectorExposure: BigDecimal,
        val sectorExposures: List<SectorExposureItem>,
        val inverseHedgeAmount: BigDecimal,
        val topOverlapExposures: List<OverlapExposureItem>,
        val missingMetadataEtfCount: Int,
    )

    private fun computeLookThrough(
        positions: List<PortfolioPosition>,
        netAssetValue: BigDecimal,
        fallbackConcentration: ConcentrationSnapshot,
        profileResolver: AssetProfileResolver,
    ): LookThroughResult {
        val positive = positions.filter { it.marketValue.signum() > 0 }
        if (positive.isEmpty()) {
            return LookThroughResult(
                hasPositions = false,
                concentration = fallbackConcentration,
                effectiveExposureMultiplier = null,
                totalLongSectorExposure = BigDecimal.ZERO,
                sectorExposures = emptyList(),
                inverseHedgeAmount = BigDecimal.ZERO,
                topOverlapExposures = emptyList(),
                missingMetadataEtfCount = 0,
            )
        }

        val displayNames = linkedMapOf<String, String>()
        val aggregated = positive
            .groupBy { AssetProfileResolver.normalize(it.symbol) to it.isShort }
            .map { (key, list) ->
                val (norm, isShort) = key
                val name = list.firstNotNullOfOrNull { it.name.trim().takeIf(String::isNotEmpty) }
                    ?: profileResolver.displayNameOrNull(norm)
                    ?: ""
                if (name.isNotEmpty()) displayNames.putIfAbsent(norm, name)
                PortfolioPosition(
                    symbol = norm,
                    name = name,
                    marketValue = list.fold(BigDecimal.ZERO) { acc, p -> acc.add(p.marketValue) },
                    isShort = isShort,
                )
            }

        val profiles = aggregated.map { it.symbol }.distinct().associateWith { profileResolver.resolve(it) }
        profiles.forEach { (sym, p) ->
            if (p.name.isNotEmpty()) displayNames.putIfAbsent(sym, p.name)
        }

        val missingMetadataEtfCount = profiles.values.count {
            it.assetType == ResolvedAssetType.ETF && it.isDataInsufficient
        }

        // 1. 排除寬基 ETF 後之個股／主題集中度（分母維持多單總市值）
        val longPositions = aggregated.filter { !it.isShort }
        val totalLongMv = longPositions.fold(BigDecimal.ZERO) { acc, p -> acc.add(p.marketValue) }
        val concentration = if (longPositions.isNotEmpty() && totalLongMv.signum() > 0) {
            val nonBroadLongs = longPositions
                .filter { profiles.getValue(it.symbol).etfScope != EtfScope.BROAD_EQUITY }
                .sortedByDescending { it.marketValue }
            val top1 = nonBroadLongs.firstOrNull()
            val top1Ratio = top1?.marketValue
                ?.multiply(FinancialConstants.HUNDRED)
                ?.divide(totalLongMv, 2, RoundingMode.HALF_UP)
                ?: BigDecimal.ZERO
            val top3Mv = nonBroadLongs.take(3).fold(BigDecimal.ZERO) { acc, p -> acc.add(p.marketValue) }
            val top3Ratio = top3Mv.multiply(FinancialConstants.HUNDRED)
                .divide(totalLongMv, 2, RoundingMode.HALF_UP)
            ConcentrationSnapshot(
                holdingCount = longPositions.size,
                top1Symbol = top1?.symbol,
                top1Name = top1?.name,
                top1RatioPercent = top1Ratio,
                top3RatioPercent = top3Ratio,
            )
        } else {
            ConcentrationSnapshot(0, null, null, BigDecimal.ZERO, BigDecimal.ZERO)
        }

        // 2. 穿透產業分布（僅計多單；反向 ETF 單獨列為反向避險，不併入產業）
        val sectorRaw = linkedMapOf<String, BigDecimal>()
        var totalLongSectorExposure = BigDecimal.ZERO
        var inverseHedgeRaw = BigDecimal.ZERO

        for (pos in longPositions) {
            val profile = profiles.getValue(pos.symbol)
            val multSign = profile.exposureMultiplier.signum()
            if (multSign < 0) {
                inverseHedgeRaw = inverseHedgeRaw.add(
                    pos.marketValue.multiply(profile.exposureMultiplier.abs()),
                )
            } else if (multSign > 0) {
                val expMv = pos.marketValue.multiply(profile.exposureMultiplier.abs())
                totalLongSectorExposure = totalLongSectorExposure.add(expMv)
                AssetProfileResolver.allocateToSectors(profile, expMv, sectorRaw)
            }
        }

        val sectorExposures = if (totalLongSectorExposure.signum() > 0) {
            sectorRaw.entries
                .map { (sector, rawAmount) ->
                    SectorExposureItem(
                        sector = sector,
                        amount = rawAmount.setScale(0, RoundingMode.HALF_UP),
                        ratioPercent = rawAmount.multiply(FinancialConstants.HUNDRED)
                            .divide(totalLongSectorExposure, 2, RoundingMode.HALF_UP),
                    )
                }
                .sortedByDescending { it.amount }
        } else {
            emptyList()
        }

        // 3. 重疊權值股實質曝險與 4. 實質市場曝險倍數（計入多單與空單）
        val directExp = linkedMapOf<String, BigDecimal>()
        val etfExp = linkedMapOf<String, BigDecimal>()
        var netExposure = BigDecimal.ZERO

        for (pos in aggregated) {
            val profile = profiles.getValue(pos.symbol)
            val dir = if (pos.isShort) BigDecimal.ONE.negate() else BigDecimal.ONE
            val signedExp = pos.marketValue.multiply(profile.exposureMultiplier).multiply(dir)
            netExposure = netExposure.add(signedExp)

            if (profile.assetType == ResolvedAssetType.STOCK) {
                directExp[pos.symbol] = (directExp[pos.symbol] ?: BigDecimal.ZERO).add(signedExp)
            } else {
                profile.topHoldings.forEach { holding ->
                    val hSym = AssetProfileResolver.normalize(holding.holdingSymbol)
                    val part = signedExp.multiply(holding.weight)
                    etfExp[hSym] = (etfExp[hSym] ?: BigDecimal.ZERO).add(part)
                }
            }
        }

        val topOverlapExposures = if (etfExp.isNotEmpty()) {
            etfExp.keys
                .mapNotNull { sym ->
                    val direct = directExp[sym] ?: BigDecimal.ZERO
                    val etf = etfExp[sym] ?: BigDecimal.ZERO
                    val total = direct.add(etf)
                    if (total.signum() == 0) return@mapNotNull null
                    val ratioOfNav = if (netAssetValue.signum() > 0) {
                        total.abs().multiply(FinancialConstants.HUNDRED)
                            .divide(netAssetValue, 2, RoundingMode.HALF_UP)
                    } else {
                        null
                    }
                    OverlapExposureItem(
                        symbol = sym,
                        name = displayNames[sym] ?: profileResolver.displayNameOrNull(sym) ?: "",
                        directExposure = direct.setScale(0, RoundingMode.HALF_UP),
                        etfExposure = etf.setScale(0, RoundingMode.HALF_UP),
                        totalExposure = total.setScale(0, RoundingMode.HALF_UP),
                        ratioOfNavPercent = ratioOfNav,
                    )
                }
                .sortedByDescending { it.totalExposure.abs() }
                .take(TOP_OVERLAP_COUNT)
        } else {
            emptyList()
        }

        val effectiveMultiplier = if (netAssetValue.signum() > 0) {
            netExposure.divide(netAssetValue, 2, RoundingMode.HALF_UP)
        } else {
            null
        }

        return LookThroughResult(
            hasPositions = true,
            concentration = concentration,
            effectiveExposureMultiplier = effectiveMultiplier,
            totalLongSectorExposure = totalLongSectorExposure.setScale(0, RoundingMode.HALF_UP),
            sectorExposures = sectorExposures,
            inverseHedgeAmount = inverseHedgeRaw.setScale(0, RoundingMode.HALF_UP),
            topOverlapExposures = topOverlapExposures,
            missingMetadataEtfCount = missingMetadataEtfCount,
        )
    }

    private fun classifyHigherRiskier(
        value: BigDecimal,
        warning: BigDecimal,
        danger: BigDecimal,
    ): Pair<DiagnosticSeverity, BigDecimal> = when {
        value >= danger -> DiagnosticSeverity.DANGER to danger
        value >= warning -> DiagnosticSeverity.WARNING to warning
        else -> DiagnosticSeverity.GOOD to warning
    }

    private data class DrawdownResult(
        val maxDrawdownPercent: BigDecimal?,
        val currentDrawdownPercent: BigDecimal?,
        val twr12MonthPercent: BigDecimal?,
        val sampleDays: Int,
        val coveredDays: Long,
    )

    /**
     * 以時間加權報酬（TWR）串接近 12 個月的淨資產快照，計算最大回撤、目前回撤與近 12 個月 TWR。
     *
     * - 每段報酬只計入「前後兩個快照日都有淨資產」的帳戶，新帳戶首次出現不會被當成獲利。
     * - 外部現金流（本金存入／回補為流入，提領為流出，期初本金於建立日流入，
     *   不入帳戶現金的質押撥款為流出、還本為流入，信貸外部資金還本為流入）的淨額若為流入，視為期初就投入，
     *   加進期初淨值；若為流出，視為期末才提領，加回期末淨值。大額存入當天買進時，報酬才不會只除以存入前的小額淨值。
     */
    private fun computeDrawdown(
        asOfDate: LocalDate,
        accounts: List<Account>,
        snapshots: List<DailySnapshot>,
        cashFlows: List<CashFlow>,
        pledgeSummaries: List<PledgeLoanStatusSummary>,
        creditLoans: List<CreditLoan> = emptyList(),
        creditPayments: List<CreditLoanPayment> = emptyList(),
    ): DrawdownResult {
        val windowStart = asOfDate.minusDays(365)
        val targetIds = accounts.map { it.id }.toSet()
        val navByDate: Map<LocalDate, Map<Long, BigDecimal>> = snapshots
            .filter { snap ->
                snap.netAssetValue != null &&
                    snap.accountId in targetIds &&
                    snap.date.isAfter(windowStart) &&
                    !snap.date.isAfter(asOfDate)
            }
            .groupBy { it.date }
            .mapValues { (_, list) -> list.associate { it.accountId to it.netAssetValue!! } }
        val dates = navByDate.keys.sorted()
        if (dates.size < MIN_DRAWDOWN_SAMPLES) {
            return DrawdownResult(null, null, null, sampleDays = dates.size, coveredDays = 0)
        }

        val cashFlowsByAccount = cashFlows.groupBy { it.accountId }
        val pledgeEventsByAccount = pledgeSummaries
            .groupBy { it.loan.accountId }
            .mapValues { (_, list) -> list.flatMap { it.events } }
        val creditLoansByAccount = creditLoans.filter { it.depositAccountId != null }.groupBy { it.depositAccountId!! }
        val creditPaymentsByLoan = creditPayments.groupBy { it.loanId }
        val externalFlows = accounts.flatMap { account ->
            val accCreditLoans = creditLoansByAccount[account.id].orEmpty()
            val accCreditPayments = accCreditLoans.flatMap { creditPaymentsByLoan[it.id].orEmpty() }
            ExternalCashFlowBuilder.buildForAccount(
                account = account,
                cashFlows = cashFlowsByAccount[account.id].orEmpty(),
                pledgeEvents = pledgeEventsByAccount[account.id].orEmpty(),
                creditLoans = accCreditLoans,
                creditPayments = accCreditPayments,
            )
        }

        var index = BigDecimal.ONE
        var peak = BigDecimal.ONE
        var maxDrawdown = BigDecimal.ZERO
        for (i in 1 until dates.size) {
            val d0 = dates[i - 1]
            val d1 = dates[i]
            val nav0 = navByDate.getValue(d0)
            val nav1 = navByDate.getValue(d1)
            val common = nav0.keys.intersect(nav1.keys)
            // 存入與提領分開計算：先相抵的話，同一段期間大額存入又提領時，損益會全部算在原本的小額資金上
            val flows = withoutInternalTransfers(
                externalFlows.filter { it.accountId in common && it.date.isAfter(d0) && !it.date.isAfter(d1) },
            )
            val deposits = flows.sumOf { it.portfolioInflowAmount.max(BigDecimal.ZERO) }
            val withdrawals = flows.sumOf { it.portfolioInflowAmount.negate().max(BigDecimal.ZERO) }
            val denominator = common.sumOf { nav0.getValue(it) }.add(deposits)
            if (denominator.signum() <= 0) continue
            val numerator = common.sumOf { nav1.getValue(it) }.add(withdrawals)
            val growth = numerator.divide(denominator, FinancialConstants.DIVISION_CONTEXT).max(BigDecimal.ZERO)
            index = index.multiply(growth, FinancialConstants.DIVISION_CONTEXT)
            if (index > peak) peak = index
            val drawdown = peak.subtract(index).divide(peak, FinancialConstants.DIVISION_CONTEXT)
            if (drawdown > maxDrawdown) maxDrawdown = drawdown
        }
        val current = peak.subtract(index).divide(peak, FinancialConstants.DIVISION_CONTEXT)
        val twr12MonthPercent = index
            .subtract(BigDecimal.ONE)
            .multiply(FinancialConstants.HUNDRED)
            .setScale(2, RoundingMode.HALF_UP)
        return DrawdownResult(
            maxDrawdownPercent = maxDrawdown.multiply(FinancialConstants.HUNDRED).setScale(2, RoundingMode.HALF_UP),
            currentDrawdownPercent = current.multiply(FinancialConstants.HUNDRED).setScale(2, RoundingMode.HALF_UP),
            twr12MonthPercent = twr12MonthPercent,
            sampleDays = dates.size,
            coveredDays = ChronoUnit.DAYS.between(dates.first(), dates.last()),
        )
    }

    /** 去掉同一天、同金額，從一個帳戶轉到另一個帳戶的資金 */
    private fun withoutInternalTransfers(flows: List<AccountExternalFlow>): List<AccountExternalFlow> {
        val remaining = flows.toMutableList()
        for (deposit in flows) {
            if (deposit.portfolioInflowAmount.signum() <= 0) continue
            val withdrawal = remaining.firstOrNull {
                it.date == deposit.date && it.accountId != deposit.accountId &&
                    it.portfolioInflowAmount.negate().compareTo(deposit.portfolioInflowAmount) == 0
            } ?: continue
            remaining.remove(withdrawal)
            remaining.remove(deposit)
        }
        return remaining
    }

    private fun buildStressResult(summary: PledgeLoanStatusSummary): PledgeStressResult? {
        val currentRatio = summary.maintenanceRatioPercent ?: return null
        if (summary.missingQuoteSymbols.isNotEmpty()) return null
        // 全部擔保品同幅下跌時，維持率與擔保品市值呈線性關係：ratio(d) = ratio × (1 − d)
        val scenarios = STRESS_DROPS_PERCENT.map { drop ->
            val factor = BigDecimal.ONE.subtract(drop.divide(FinancialConstants.HUNDRED, FinancialConstants.DIVISION_CONTEXT))
            drop to currentRatio.multiply(factor).setScale(2, RoundingMode.HALF_UP)
        }
        val callRatio = summary.loan.callRatio
        val callTriggerDropPercent = if (currentRatio <= callRatio || currentRatio.signum() <= 0) {
            BigDecimal.ZERO.setScale(2)
        } else {
            BigDecimal.ONE.subtract(callRatio.divide(currentRatio, FinancialConstants.DIVISION_CONTEXT))
                .multiply(FinancialConstants.HUNDRED)
                .setScale(2, RoundingMode.HALF_UP)
        }
        return PledgeStressResult(
            loanId = summary.loan.id,
            accountId = summary.loan.accountId,
            lender = summary.loan.lender,
            outstandingPrincipal = summary.outstandingPrincipal,
            currentRatioPercent = currentRatio,
            callRatioPercent = callRatio,
            warningRatioPercent = summary.loan.warningRatio,
            scenarios = scenarios,
            callTriggerDropPercent = callTriggerDropPercent,
        )
    }

    private fun MutableList<DiagnosticFinding>.addConcentrationFindings(
        concentration: ConcentrationSnapshot,
        thresholds: DiagnosticThresholds,
    ) {
        if (concentration.holdingCount == 0) return
        if (concentration.top1Symbol != null) {
            val top1 = concentration.top1RatioPercent
            val (singleSeverity, threshold) = classifyHigherRiskier(
                top1,
                thresholds.singleStockWarningPercent,
                thresholds.singleStockDangerPercent,
            )
            add(
                DiagnosticFinding(
                    code = DiagnosticCode.SINGLE_STOCK_CONCENTRATION,
                    severity = singleSeverity,
                    value = top1,
                    threshold = threshold,
                    subject = concentration.top1Symbol,
                ),
            )
        }
        // 持股不超過 3 檔時前三大必然為 100%，不另行判定
        if (concentration.holdingCount > 3 && concentration.top3RatioPercent >= thresholds.top3WarningPercent) {
            add(
                DiagnosticFinding(
                    code = DiagnosticCode.TOP3_CONCENTRATION,
                    severity = DiagnosticSeverity.WARNING,
                    value = concentration.top3RatioPercent,
                    threshold = thresholds.top3WarningPercent,
                ),
            )
        }
    }

    private fun MutableList<DiagnosticFinding>.addExposureMultiplierFinding(
        hasPositions: Boolean,
        effectiveExposureMultiplier: BigDecimal?,
        thresholds: DiagnosticThresholds,
    ) {
        if (!hasPositions) return
        if (effectiveExposureMultiplier == null) {
            add(
                DiagnosticFinding(
                    code = DiagnosticCode.EXPOSURE_MULTIPLIER,
                    severity = DiagnosticSeverity.DANGER,
                    value = null,
                    threshold = thresholds.exposureMultiplierDanger,
                ),
            )
            return
        }
        val (severity, threshold) = classifyHigherRiskier(
            effectiveExposureMultiplier.abs(),
            thresholds.exposureMultiplierWarning,
            thresholds.exposureMultiplierDanger,
        )
        add(
            DiagnosticFinding(
                code = DiagnosticCode.EXPOSURE_MULTIPLIER,
                severity = severity,
                value = effectiveExposureMultiplier,
                threshold = threshold,
            ),
        )
    }

    private fun MutableList<DiagnosticFinding>.addSectorConcentrationFinding(
        sectorExposures: List<SectorExposureItem>,
        totalLongSectorExposure: BigDecimal,
        thresholds: DiagnosticThresholds,
    ) {
        if (totalLongSectorExposure.signum() <= 0) return
        val topClassified = sectorExposures.firstOrNull {
            it.sector != AssetProfileResolver.UNCLASSIFIED_SECTOR
        } ?: return
        val (severity, threshold) = classifyHigherRiskier(
            topClassified.ratioPercent,
            thresholds.sectorConcentrationWarningPercent,
            thresholds.sectorConcentrationDangerPercent,
        )
        add(
            DiagnosticFinding(
                code = DiagnosticCode.SECTOR_CONCENTRATION,
                severity = severity,
                value = topClassified.ratioPercent,
                threshold = threshold,
                subject = topClassified.sector,
            ),
        )
    }

    private fun MutableList<DiagnosticFinding>.addOverlapExposureFinding(
        topOverlapExposures: List<OverlapExposureItem>,
        thresholds: DiagnosticThresholds,
    ) {
        val top = topOverlapExposures.firstOrNull() ?: return
        val ratio = top.ratioOfNavPercent ?: return
        val (severity, threshold) = classifyHigherRiskier(
            ratio,
            thresholds.overlapExposureWarningPercent,
            thresholds.overlapExposureDangerPercent,
        )
        add(
            DiagnosticFinding(
                code = DiagnosticCode.OVERLAP_EXPOSURE,
                severity = severity,
                value = ratio,
                threshold = threshold,
                subject = "${top.symbol} ${top.name}".trim(),
            ),
        )
    }

    private fun MutableList<DiagnosticFinding>.addLeverageFinding(
        leverageRatioPercent: BigDecimal?,
        thresholds: DiagnosticThresholds,
    ) {
        if (leverageRatioPercent == null) return
        val (severity, threshold) = classifyHigherRiskier(
            leverageRatioPercent,
            thresholds.leverageWarningPercent,
            thresholds.leverageDangerPercent,
        )
        add(
            DiagnosticFinding(
                code = DiagnosticCode.LEVERAGE,
                severity = severity,
                value = leverageRatioPercent,
                threshold = threshold,
            ),
        )
    }

    private fun MutableList<DiagnosticFinding>.addPledgeFindings(
        activeSummaries: List<PledgeLoanStatusSummary>,
        pledgeStress: List<PledgeStressResult>,
        thresholds: DiagnosticThresholds,
    ) {
        activeSummaries
            .filter { it.missingQuoteSymbols.isNotEmpty() }
            .forEach { summary ->
                add(
                    DiagnosticFinding(
                        code = DiagnosticCode.PLEDGE_MISSING_QUOTE,
                        severity = DiagnosticSeverity.WARNING,
                        value = null,
                        subject = summary.loan.lender,
                    ),
                )
            }
        pledgeStress.forEach { stress ->
            if (stress.callTriggerDropPercent.signum() == 0) {
                add(
                    DiagnosticFinding(
                        code = DiagnosticCode.PLEDGE_BELOW_CALL,
                        severity = DiagnosticSeverity.DANGER,
                        value = stress.currentRatioPercent,
                        threshold = stress.callRatioPercent,
                        subject = stress.lender,
                    ),
                )
            } else {
                val drop = stress.callTriggerDropPercent
                val severity = when {
                    drop <= thresholds.pledgeStressDangerDropPercent -> DiagnosticSeverity.DANGER
                    drop <= thresholds.pledgeStressWarningDropPercent -> DiagnosticSeverity.WARNING
                    else -> DiagnosticSeverity.GOOD
                }
                add(
                    DiagnosticFinding(
                        code = DiagnosticCode.PLEDGE_STRESS,
                        severity = severity,
                        value = drop,
                        threshold = stress.callRatioPercent,
                        subject = stress.lender,
                        secondaryValue = stress.currentRatioPercent,
                    ),
                )
            }
        }
    }

    private fun MutableList<DiagnosticFinding>.addIncomeCoverageFinding(
        incomeCoverageRatio: BigDecimal?,
        thresholds: DiagnosticThresholds,
    ) {
        if (incomeCoverageRatio == null) return
        val severity = when {
            incomeCoverageRatio < thresholds.incomeCoverageDangerRatio -> DiagnosticSeverity.DANGER
            incomeCoverageRatio < thresholds.incomeCoverageWarningRatio -> DiagnosticSeverity.WARNING
            else -> DiagnosticSeverity.GOOD
        }
        add(
            DiagnosticFinding(
                code = DiagnosticCode.INCOME_COVERAGE,
                severity = severity,
                value = incomeCoverageRatio,
                threshold = if (severity == DiagnosticSeverity.DANGER) {
                    thresholds.incomeCoverageDangerRatio
                } else {
                    thresholds.incomeCoverageWarningRatio
                },
            ),
        )
    }

    private fun MutableList<DiagnosticFinding>.addRunwayFinding(
        runwayMonths: BigDecimal?,
        thresholds: DiagnosticThresholds,
    ) {
        if (runwayMonths == null) return
        val severity = when {
            runwayMonths < thresholds.runwayDangerMonths -> DiagnosticSeverity.DANGER
            runwayMonths < thresholds.runwayWarningMonths -> DiagnosticSeverity.WARNING
            else -> DiagnosticSeverity.GOOD
        }
        add(
            DiagnosticFinding(
                code = DiagnosticCode.RUNWAY,
                severity = severity,
                value = runwayMonths,
                threshold = if (severity == DiagnosticSeverity.DANGER) {
                    thresholds.runwayDangerMonths
                } else {
                    thresholds.runwayWarningMonths
                },
            ),
        )
    }

    private fun MutableList<DiagnosticFinding>.addNegativeCarryFinding(
        spreadPercent: BigDecimal?,
        weightedAprPercent: BigDecimal?,
        thresholds: DiagnosticThresholds,
    ) {
        if (!thresholds.negativeCarryEnabled || spreadPercent == null || weightedAprPercent == null) return
        val severity = if (spreadPercent < thresholds.negativeCarryTolerancePercent) {
            DiagnosticSeverity.WARNING
        } else {
            DiagnosticSeverity.GOOD
        }
        add(
            DiagnosticFinding(
                code = DiagnosticCode.NEGATIVE_CARRY,
                severity = severity,
                value = spreadPercent,
                threshold = thresholds.negativeCarryTolerancePercent,
                secondaryValue = weightedAprPercent,
            ),
        )
    }

    /**
     * 以配對成本加權的平均持有天數；無配對或成本皆為 0 時回傳 null。
     */
    private fun costWeightedHoldingDays(matches: List<TradeLotMatch>): BigDecimal? {
        if (matches.isEmpty()) return null
        val totalCost = matches.sumOf { it.allocatedCostBasis.abs() }
        if (totalCost.signum() <= 0) return null
        val weightedDays = matches.sumOf { match ->
            val days = ChronoUnit.DAYS.between(match.openDate, match.closeDate).coerceAtLeast(0L)
            match.allocatedCostBasis.abs().multiply(BigDecimal.valueOf(days))
        }
        return weightedDays.divide(totalCost, 1, RoundingMode.HALF_UP)
    }

    companion object {
        /** 計算最大回撤所需的最少淨值快照日數（約一個月交易日） */
        const val MIN_DRAWDOWN_SAMPLES: Int = 20

        private const val MIN_CARRY_COVERAGE_DAYS = 330L

        /** 重疊權值股實質曝險顯示上限 */
        const val TOP_OVERLAP_COUNT: Int = 3

        /** 壓力測試情境跌幅（%） */
        val STRESS_DROPS_PERCENT: List<BigDecimal> = listOf(
            BigDecimal("10"),
            BigDecimal("20"),
            BigDecimal("30"),
        )

        private val TWELVE: BigDecimal = BigDecimal("12")
    }
}
