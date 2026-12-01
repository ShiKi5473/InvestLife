package tw.com.investlife.domain.analytics

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AccountMetrics
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.TradeLotMatch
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
 * 健檢門檻值（百分比以 0–100 表示）。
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
) {
    /**
     * 門檻是否合理：全部大於 0、百分比不超過 100，
     * 且「越高越危險」的指標留意 < 高風險，「越低越危險」的指標高風險 < 留意。
     */
    fun isValid(): Boolean {
        val all = listOf(
            singleStockWarningPercent, singleStockDangerPercent, top3WarningPercent,
            leverageWarningPercent, leverageDangerPercent,
            pledgeStressWarningDropPercent, pledgeStressDangerDropPercent,
            incomeCoverageWarningRatio, incomeCoverageDangerRatio,
            drawdownWarningPercent, drawdownDangerPercent,
        )
        if (all.any { it.signum() <= 0 }) return false
        val percents = listOf(
            singleStockWarningPercent, singleStockDangerPercent, top3WarningPercent,
            pledgeStressWarningDropPercent, pledgeStressDangerDropPercent,
            drawdownWarningPercent, drawdownDangerPercent,
        )
        if (percents.any { it > FinancialConstants.HUNDRED }) return false
        return singleStockWarningPercent < singleStockDangerPercent &&
            leverageWarningPercent < leverageDangerPercent &&
            drawdownWarningPercent < drawdownDangerPercent &&
            pledgeStressDangerDropPercent < pledgeStressWarningDropPercent &&
            incomeCoverageDangerRatio < incomeCoverageWarningRatio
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
    val findings: List<DiagnosticFinding>,
)

/**
 * 規則式投資健檢引擎（純 BigDecimal，嚴禁 Double / Float；不含股價預測或買賣建議）。
 */
class PortfolioDiagnosticsUseCase @Inject constructor() {

    /**
     * @param accountMetrics 目標帳戶與其指標（成對傳入，避免順序錯位）
     */
    operator fun invoke(
        asOfDate: LocalDate,
        accountMetrics: List<Pair<Account, AccountMetrics>>,
        concentration: ConcentrationSnapshot,
        pledgeSummaries: List<PledgeLoanStatusSummary>,
        dividends: List<Dividend>,
        matches: List<TradeLotMatch>,
        snapshots: List<DailySnapshot> = emptyList(),
        cashFlows: List<CashFlow> = emptyList(),
        thresholds: DiagnosticThresholds = DiagnosticThresholds(),
    ): PortfolioFacts {
        val metrics = accountMetrics.map { it.second }
        val netAssetValue = metrics.sumOf { it.netAssetValue }
        val investedCapital = metrics.sumOf { it.investedCapital }
        val totalLiabilities = metrics.sumOf { it.totalLiabilities }
        val withdrawnProfit = metrics.sumOf { it.withdrawnProfit }
        val unrealizedPnl = metrics.sumOf { it.unrealizedPnl }
        val realizedPnl = metrics.sumOf { it.realizedPnl }

        // 與首頁總報酬率一致：(淨資產 + 已提領盈餘 − 投資本金) ÷ 投資本金
        val totalReturnRatePercent = if (investedCapital.signum() > 0) {
            netAssetValue.add(withdrawnProfit).subtract(investedCapital)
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

        // 預估年利息：質押未償本金 × 年利率（小數）＋ 融資未償 × 帳戶融資利率（小數）
        val pledgeAnnualInterest = activeSummaries.sumOf { summary ->
            summary.outstandingPrincipal.multiply(summary.loan.annualRate)
        }
        val marginAnnualInterest = accountMetrics.sumOf { (account, m) ->
            m.marginLoanOutstanding.multiply(account.marginRate)
        }
        val estimatedAnnualInterest = pledgeAnnualInterest.add(marginAnnualInterest)
            .setScale(0, RoundingMode.HALF_UP)
        val incomeCoverageRatio = if (estimatedAnnualInterest.signum() > 0) {
            ttmDividendIncome.divide(estimatedAnnualInterest, 2, RoundingMode.HALF_UP)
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
        )

        val findings = buildList {
            addConcentrationFindings(concentration, thresholds)
            addLeverageFinding(leverageRatioPercent, thresholds)
            addPledgeFindings(activeSummaries, pledgeStress, thresholds)
            addIncomeCoverageFinding(incomeCoverageRatio, thresholds)
            drawdown.maxDrawdownPercent?.let { maxDd ->
                val severity = when {
                    maxDd >= thresholds.drawdownDangerPercent -> DiagnosticSeverity.DANGER
                    maxDd >= thresholds.drawdownWarningPercent -> DiagnosticSeverity.WARNING
                    else -> DiagnosticSeverity.GOOD
                }
                add(
                    DiagnosticFinding(
                        code = DiagnosticCode.MAX_DRAWDOWN,
                        severity = severity,
                        value = maxDd,
                        threshold = if (severity == DiagnosticSeverity.DANGER) {
                            thresholds.drawdownDangerPercent
                        } else {
                            thresholds.drawdownWarningPercent
                        },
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
            concentration = concentration,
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
            findings = findings,
        )
    }

    private data class DrawdownResult(
        val maxDrawdownPercent: BigDecimal?,
        val currentDrawdownPercent: BigDecimal?,
        val sampleDays: Int,
    )

    /**
     * 以時間加權報酬（TWR）串接近 12 個月的淨資產快照，計算最大回撤與目前回撤。
     *
     * - 每段報酬只計入「前後兩個快照日都有淨資產」的帳戶，新帳戶首次出現不會被當成獲利。
     * - 外部現金流（本金存入／回補為流入，提領為流出，期初本金於建立日流入，
     *   不入帳戶現金的質押撥款為流出、還本為流入）視為發生在區間結束日，從期末淨值扣除。
     */
    private fun computeDrawdown(
        asOfDate: LocalDate,
        accounts: List<Account>,
        snapshots: List<DailySnapshot>,
        cashFlows: List<CashFlow>,
        pledgeSummaries: List<PledgeLoanStatusSummary>,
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
            return DrawdownResult(null, null, dates.size)
        }

        val externalFlows: List<Triple<Long, LocalDate, BigDecimal>> = buildList {
            accounts.forEach { account ->
                if (account.initialCapital.signum() != 0) {
                    add(Triple(account.id, account.initialDate, account.initialCapital))
                }
            }
            cashFlows.forEach { cf ->
                val signed = when (cf.type) {
                    CashFlowType.ADD_CAPITAL, CashFlowType.REPLENISH -> cf.amount
                    CashFlowType.WITHDRAW_PROFIT, CashFlowType.WITHDRAW_CAPITAL -> cf.amount.negate()
                }
                add(Triple(cf.accountId, cf.date, signed))
            }
            pledgeSummaries.forEach { summary ->
                summary.events
                    .filter { !it.affectsAccountCash }
                    .forEach { event ->
                        val signed = when (event.type) {
                            PledgeLoanEventType.DRAW -> event.amount.negate()
                            PledgeLoanEventType.REPAY -> event.amount
                            PledgeLoanEventType.INTEREST, PledgeLoanEventType.FEE -> null
                        }
                        if (signed != null) add(Triple(summary.loan.accountId, event.date, signed))
                    }
            }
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
            val denominator = common.sumOf { nav0.getValue(it) }
            if (denominator.signum() <= 0) continue
            val flow = externalFlows
                .filter { (accId, date, _) -> accId in common && date.isAfter(d0) && !date.isAfter(d1) }
                .sumOf { it.third }
            val numerator = common.sumOf { nav1.getValue(it) }.subtract(flow)
            val growth = numerator.divide(denominator, FinancialConstants.DIVISION_CONTEXT).max(BigDecimal.ZERO)
            index = index.multiply(growth, FinancialConstants.DIVISION_CONTEXT)
            if (index > peak) peak = index
            val drawdown = peak.subtract(index).divide(peak, FinancialConstants.DIVISION_CONTEXT)
            if (drawdown > maxDrawdown) maxDrawdown = drawdown
        }
        val current = peak.subtract(index).divide(peak, FinancialConstants.DIVISION_CONTEXT)
        return DrawdownResult(
            maxDrawdownPercent = maxDrawdown.multiply(FinancialConstants.HUNDRED).setScale(2, RoundingMode.HALF_UP),
            currentDrawdownPercent = current.multiply(FinancialConstants.HUNDRED).setScale(2, RoundingMode.HALF_UP),
            sampleDays = dates.size,
        )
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
        val top1 = concentration.top1RatioPercent
        val singleSeverity = when {
            top1 >= thresholds.singleStockDangerPercent -> DiagnosticSeverity.DANGER
            top1 >= thresholds.singleStockWarningPercent -> DiagnosticSeverity.WARNING
            else -> DiagnosticSeverity.GOOD
        }
        add(
            DiagnosticFinding(
                code = DiagnosticCode.SINGLE_STOCK_CONCENTRATION,
                severity = singleSeverity,
                value = top1,
                threshold = when (singleSeverity) {
                    DiagnosticSeverity.DANGER -> thresholds.singleStockDangerPercent
                    else -> thresholds.singleStockWarningPercent
                },
                subject = concentration.top1Symbol,
            ),
        )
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

    private fun MutableList<DiagnosticFinding>.addLeverageFinding(
        leverageRatioPercent: BigDecimal?,
        thresholds: DiagnosticThresholds,
    ) {
        if (leverageRatioPercent == null) return
        val severity = when {
            leverageRatioPercent >= thresholds.leverageDangerPercent -> DiagnosticSeverity.DANGER
            leverageRatioPercent >= thresholds.leverageWarningPercent -> DiagnosticSeverity.WARNING
            else -> DiagnosticSeverity.GOOD
        }
        add(
            DiagnosticFinding(
                code = DiagnosticCode.LEVERAGE,
                severity = severity,
                value = leverageRatioPercent,
                threshold = if (severity == DiagnosticSeverity.DANGER) {
                    thresholds.leverageDangerPercent
                } else {
                    thresholds.leverageWarningPercent
                },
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

        /** 壓力測試情境跌幅（%） */
        val STRESS_DROPS_PERCENT: List<BigDecimal> = listOf(
            BigDecimal("10"),
            BigDecimal("20"),
            BigDecimal("30"),
        )
    }
}
