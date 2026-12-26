package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.analytics.AssetProfileResolver
import tw.com.investlife.domain.analytics.ConcentrationSnapshot
import tw.com.investlife.domain.analytics.DiagnosticCode
import tw.com.investlife.domain.analytics.DiagnosticFinding
import tw.com.investlife.domain.analytics.DiagnosticSeverity
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.EtfScope
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.PortfolioAnalyticsCalculator
import tw.com.investlife.domain.analytics.PortfolioDiagnosticsUseCase
import tw.com.investlife.domain.analytics.PortfolioFacts
import tw.com.investlife.domain.analytics.PortfolioPosition
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AccountMetrics
import tw.com.investlife.domain.model.AdjustedHoldingSummary
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.EtfSectorWeight
import tw.com.investlife.domain.model.EtfTopHolding
import tw.com.investlife.domain.model.MarketMetadata
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.UserMetadataOverride
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.PledgeLoanStatusSummary
import java.math.BigDecimal
import java.time.LocalDate

class PortfolioDiagnosticsUseCaseTest {

    private val diagnose = PortfolioDiagnosticsUseCase()
    private val pledgeStatus = CalculatePledgeStatusUseCase()
    private val today = LocalDate.of(2026, 11, 30)
    private val account = Account(
        id = 1L,
        name = "主帳戶",
        initialCapital = BigDecimal("800000"),
        initialDate = LocalDate.of(2024, 1, 1),
        marginRate = BigDecimal("0.0625"),
    )

    // ---------- 集中度 ----------

    @Test
    fun singleStockConcentration_appliesWarningAndDangerThresholds() {
        val danger = run(concentration = concentration(top1 = "55", top3 = "80", count = 5))
        assertEquals(DiagnosticSeverity.DANGER, danger.finding(DiagnosticCode.SINGLE_STOCK_CONCENTRATION).severity)
        assertEquals("2330", danger.finding(DiagnosticCode.SINGLE_STOCK_CONCENTRATION).subject)

        val warning = run(concentration = concentration(top1 = "35", top3 = "60", count = 5))
        assertEquals(DiagnosticSeverity.WARNING, warning.finding(DiagnosticCode.SINGLE_STOCK_CONCENTRATION).severity)

        val good = run(concentration = concentration(top1 = "20", top3 = "50", count = 5))
        assertEquals(DiagnosticSeverity.GOOD, good.finding(DiagnosticCode.SINGLE_STOCK_CONCENTRATION).severity)
    }

    @Test
    fun top3Concentration_onlyJudgedWhenMoreThanThreeHoldings() {
        val fewHoldings = run(concentration = concentration(top1 = "40", top3 = "100", count = 3))
        assertTrue(fewHoldings.findings.none { it.code == DiagnosticCode.TOP3_CONCENTRATION })

        val manyHoldings = run(concentration = concentration(top1 = "40", top3 = "75", count = 6))
        assertEquals(DiagnosticSeverity.WARNING, manyHoldings.finding(DiagnosticCode.TOP3_CONCENTRATION).severity)
    }

    @Test
    fun noHoldings_producesNoConcentrationFinding() {
        val facts = run(concentration = concentration(top1 = "0", top3 = "0", count = 0))
        assertTrue(facts.findings.none { it.code == DiagnosticCode.SINGLE_STOCK_CONCENTRATION })
    }

    // ---------- 槓桿與總報酬 ----------

    @Test
    fun leverageRatio_isLiabilitiesOverNetAssetValue() {
        val facts = run(
            metrics = metrics(nav = "1000000", invested = "800000", liabilities = "700000"),
        )
        assertEquals(0, BigDecimal("70.00").compareTo(facts.leverageRatioPercent))
        assertEquals(DiagnosticSeverity.DANGER, facts.finding(DiagnosticCode.LEVERAGE).severity)
    }

    @Test
    fun noLiabilities_skipsLeverageFinding() {
        val facts = run(metrics = metrics(nav = "1000000", invested = "800000", liabilities = "0"))
        assertNull(facts.leverageRatioPercent)
        assertTrue(facts.findings.none { it.code == DiagnosticCode.LEVERAGE })
    }

    @Test
    fun totalReturn_matchesHomeFormulaIncludingWithdrawnProfit() {
        // (1,000,000 + 100,000 − 800,000) ÷ 800,000 = 37.50%
        val facts = run(
            metrics = metrics(nav = "1000000", invested = "800000", liabilities = "0", withdrawnProfit = "100000"),
        )
        assertEquals(0, BigDecimal("37.50").compareTo(facts.totalReturnRatePercent))
        assertEquals(DiagnosticSeverity.GOOD, facts.finding(DiagnosticCode.TOTAL_RETURN).severity)
    }

    // ---------- 質押壓力測試 ----------

    @Test
    fun pledgeStress_computesScenariosAndCallTriggerDrop() {
        // 擔保市值 2,000,000 ÷ 借款 1,000,000 = 200%；追繳線 130 → 觸及跌幅 1 − 130/200 = 35%
        val facts = run(pledgeSummaries = listOf(pledgeSummary(price = "2000")))
        val stress = facts.pledgeStress.single()

        assertEquals(0, BigDecimal("200").compareTo(stress.currentRatioPercent))
        assertEquals(0, BigDecimal("35.00").compareTo(stress.callTriggerDropPercent))
        val ratios = stress.scenarios.associate { (drop, ratio) -> drop.toPlainString() to ratio }
        assertEquals(0, BigDecimal("180").compareTo(ratios.getValue("10")))
        assertEquals(0, BigDecimal("160").compareTo(ratios.getValue("20")))
        assertEquals(0, BigDecimal("140").compareTo(ratios.getValue("30")))
        assertEquals(DiagnosticSeverity.GOOD, facts.finding(DiagnosticCode.PLEDGE_STRESS).severity)
    }

    @Test
    fun pledgeStress_smallTriggerDrop_isDanger() {
        // 150% → 觸及跌幅 1 − 130/150 ≈ 13.33% ≤ 15% → DANGER
        val facts = run(pledgeSummaries = listOf(pledgeSummary(price = "1500")))
        val finding = facts.finding(DiagnosticCode.PLEDGE_STRESS)
        assertEquals(DiagnosticSeverity.DANGER, finding.severity)
        assertEquals(0, BigDecimal("13.33").compareTo(finding.value))
    }

    @Test
    fun pledgeBelowCall_isDangerWithZeroTriggerDrop() {
        // 120% < 追繳線 130%
        val facts = run(pledgeSummaries = listOf(pledgeSummary(price = "1200")))
        assertEquals(DiagnosticSeverity.DANGER, facts.finding(DiagnosticCode.PLEDGE_BELOW_CALL).severity)
        assertEquals(0, facts.pledgeStress.single().callTriggerDropPercent.signum())
        assertTrue(facts.findings.none { it.code == DiagnosticCode.PLEDGE_STRESS })
    }

    @Test
    fun pledgeMissingQuote_isWarningAndExcludedFromStress() {
        val facts = run(pledgeSummaries = listOf(pledgeSummary(price = null)))
        assertEquals(DiagnosticSeverity.WARNING, facts.finding(DiagnosticCode.PLEDGE_MISSING_QUOTE).severity)
        assertTrue(facts.pledgeStress.isEmpty())
    }

    // ---------- 股息覆蓋利息 ----------

    @Test
    fun incomeCoverage_usesTrailing12MonthDividendsAndCurrentBalances() {
        val dividends = listOf(
            dividend(payDate = today.minusDays(30), netCash = "20000"),
            dividend(payDate = today.minusDays(200), netCash = "10000"),
            dividend(payDate = today.minusDays(400), netCash = "99999"), // 超過 12 個月，排除
            dividend(payDate = today.plusDays(10), netCash = "88888"), // 尚未發放，排除
        )
        // 質押 1,000,000 × 2.25% = 22,500；融資 200,000 × 6.25% = 12,500 → 年利息 35,000
        val facts = run(
            metrics = metrics(nav = "3000000", invested = "2000000", liabilities = "1200000", marginOutstanding = "200000"),
            pledgeSummaries = listOf(pledgeSummary(price = "3000")),
            dividends = dividends,
        )
        assertEquals(0, BigDecimal("30000").compareTo(facts.ttmDividendIncome))
        assertEquals(0, BigDecimal("35000").compareTo(facts.estimatedAnnualInterest))
        // 30,000 ÷ 35,000 = 0.86 < 1 → DANGER
        assertEquals(0, BigDecimal("0.86").compareTo(facts.incomeCoverageRatio))
        assertEquals(DiagnosticSeverity.DANGER, facts.finding(DiagnosticCode.INCOME_COVERAGE).severity)
    }

    @Test
    fun noInterest_skipsIncomeCoverage() {
        val facts = run(dividends = listOf(dividend(payDate = today.minusDays(30), netCash = "20000")))
        assertNull(facts.incomeCoverageRatio)
        assertTrue(facts.findings.none { it.code == DiagnosticCode.INCOME_COVERAGE })
    }

    // ---------- 交易行為 ----------

    @Test
    fun tradingBehavior_winRateByCloseTransaction_andCostWeightedHoldingDays() {
        val matches = listOf(
            // 平倉交易 1：兩筆配對合計 +70 → 獲利
            match(closeTxId = 1L, openDate = today.minusDays(20), closeDate = today.minusDays(10), cost = "1000", pnl = "100"),
            match(closeTxId = 1L, openDate = today.minusDays(40), closeDate = today.minusDays(10), cost = "3000", pnl = "-30"),
            // 平倉交易 2：虧損
            match(closeTxId = 2L, openDate = today.minusDays(55), closeDate = today.minusDays(5), cost = "1000", pnl = "-50"),
            // 平倉交易 3：超過 12 個月，排除
            match(closeTxId = 3L, openDate = today.minusDays(500), closeDate = today.minusDays(400), cost = "9000", pnl = "900"),
        )
        val facts = run(matches = matches)

        assertEquals(2, facts.closedTradeCount)
        assertEquals(0, BigDecimal("50.0").compareTo(facts.winRatePercent))
        // (1000×10 + 3000×30 + 1000×50) ÷ 5000 = 30.0 天
        assertEquals(0, BigDecimal("30.0").compareTo(facts.avgHoldingDays))
        assertEquals(2, facts.finding(DiagnosticCode.TRADING_BEHAVIOR).count)
    }

    // ---------- 排序與邊界 ----------

    @Test
    fun findings_areSortedDangerFirst() {
        val facts = run(
            metrics = metrics(nav = "1000000", invested = "800000", liabilities = "700000"),
            concentration = concentration(top1 = "35", top3 = "60", count = 5),
        )
        val severities = facts.findings.map { it.severity.ordinal }
        assertEquals(severities.sortedDescending(), severities)
        assertEquals(DiagnosticSeverity.DANGER, facts.findings.first().severity)
    }

    @Test
    fun emptyPortfolio_doesNotCrash_andHasNoFindings() {
        val facts = diagnose(
            asOfDate = today,
            accountMetrics = emptyList(),
            concentration = concentration(top1 = "0", top3 = "0", count = 0),
            pledgeSummaries = emptyList(),
            dividends = emptyList(),
            matches = emptyList(),
        )
        assertTrue(facts.findings.isEmpty())
        assertNull(facts.totalReturnRatePercent)
        assertNull(facts.winRatePercent)
        assertNull(facts.avgHoldingDays)
    }

    // ---------- 最大回撤（時間加權） ----------

    @Test
    fun drawdown_insufficientSamples_returnsNullWithSampleCount() {
        val snaps = (0 until 5).map { snapshot(accountId = 1L, dayIndex = it, nav = "100000") }
        val facts = run(snapshots = snaps)
        assertNull(facts.maxDrawdownPercent)
        assertEquals(5, facts.navSampleDays)
        assertTrue(facts.findings.none { it.code == DiagnosticCode.MAX_DRAWDOWN })
    }

    @Test
    fun drawdown_excludesDepositsAndWithdrawals() {
        // 0–9：100,000；10：存入 50,000 → 150,000；11–14：跌到 135,000（−10%）；
        // 15：提領 35,000 → 100,000（不應算虧損）；16–24：漲到 110,000（+10%）
        val navs = List(10) { "100000" } +
            listOf("150000", "145000", "140000", "135000", "135000") +
            listOf("100000") + List(9) { "110000" }
        val snaps = navs.mapIndexed { i, nav -> snapshot(accountId = 1L, dayIndex = i, nav = nav) }
        val flows = listOf(
            cashFlow(CashFlowType.ADD_CAPITAL, dayIndex = 10, amount = "50000"),
            cashFlow(CashFlowType.WITHDRAW_PROFIT, dayIndex = 15, amount = "35000"),
        )

        val facts = run(snapshots = snaps, cashFlows = flows)

        assertEquals(25, facts.navSampleDays)
        assertEquals(0, BigDecimal("10.00").compareTo(facts.maxDrawdownPercent))
        // 指數 0.9 × 1.1 = 0.99 → 距高點 1%
        assertEquals(0, BigDecimal("1.00").compareTo(facts.currentDrawdownPercent))
        assertEquals(DiagnosticSeverity.GOOD, facts.finding(DiagnosticCode.MAX_DRAWDOWN).severity)
    }

    @Test
    fun drawdown_largeDepositInvestedSameDay_isMeasuredAgainstDepositedCapital() {
        // (存入前淨值, 當日存入, 當日收盤淨值, 時間加權報酬率)
        val cases = listOf(
            listOf("3000", "300000", "298500", "-1.49"),
            listOf("100000", "300000", "386000", "-3.50"),
            listOf("10000", "1000000", "1060000", "4.95"),
        )
        for ((before, deposit, close, expectedTwr) in cases) {
            val navs = List(10) { before } + List(15) { close }
            val facts = run(
                snapshots = navs.mapIndexed { i, nav -> snapshot(accountId = 1L, dayIndex = i, nav = nav) },
                cashFlows = listOf(cashFlow(CashFlowType.ADD_CAPITAL, dayIndex = 10, amount = deposit)),
            )

            val expected = BigDecimal(expectedTwr)
            assertEquals(expected, facts.twr12MonthPercent)
            assertEquals(0, expected.negate().max(BigDecimal.ZERO).compareTo(facts.maxDrawdownPercent))
            assertEquals(facts.maxDrawdownPercent, facts.currentDrawdownPercent)
        }
    }

    @Test
    fun drawdown_largeDepositAndWithdrawalBetweenSnapshots_areNotNettedFirst() {
        // 淨值 10,000，當天存入 1,000,000、虧 30,000、提領 970,000 → −30,000 ÷ 1,010,000
        val facts = run(
            snapshots = List(25) { snapshot(accountId = 1L, dayIndex = it, nav = "10000") },
            cashFlows = listOf(
                cashFlow(CashFlowType.ADD_CAPITAL, dayIndex = 10, amount = "1000000"),
                cashFlow(CashFlowType.WITHDRAW_CAPITAL, dayIndex = 10, amount = "970000"),
            ),
        )
        assertEquals(BigDecimal("-2.97"), facts.twr12MonthPercent)
        assertEquals(0, BigDecimal("2.97").compareTo(facts.maxDrawdownPercent))
    }

    @Test
    fun drawdown_newAccountAppearing_isNotCountedAsReturn() {
        val accountB = account.copy(id = 2L, name = "副帳戶", initialDate = dayOf(10))
        val snaps = (0 until 25).map { snapshot(accountId = 1L, dayIndex = it, nav = "100000") } +
            (10 until 25).map { snapshot(accountId = 2L, dayIndex = it, nav = "50000") }

        val facts = diagnose(
            asOfDate = today,
            accountMetrics = listOf(
                account to metrics(nav = "100000", invested = "100000", liabilities = "0"),
                accountB to metrics(nav = "50000", invested = "50000", liabilities = "0"),
            ),
            concentration = concentration(top1 = "20", top3 = "50", count = 5),
            pledgeSummaries = emptyList(),
            dividends = emptyList(),
            matches = emptyList(),
            snapshots = snaps,
        )

        assertEquals(0, BigDecimal.ZERO.compareTo(facts.maxDrawdownPercent))
        assertEquals(0, BigDecimal.ZERO.compareTo(facts.currentDrawdownPercent))
    }

    @Test
    fun drawdown_pledgeDrawNotIntoAccountCash_isTreatedAsOutflow() {
        // 撥款 100,000 未入帳戶現金：負債增加使淨資產 200,000 → 100,000，不應算成回撤
        val navs = List(13) { "200000" } + List(12) { "100000" }
        val snaps = navs.mapIndexed { i, nav -> snapshot(accountId = 1L, dayIndex = i, nav = nav) }
        val loan = PledgeLoan(
            id = 9L,
            accountId = account.id,
            lender = "銀行",
            loanType = PledgeLoanType.BANK_PLEDGE,
            annualRate = BigDecimal("0.025"),
            startDate = dayOf(13),
        )
        val draw = PledgeLoanEvent(
            loanId = 9L,
            type = PledgeLoanEventType.DRAW,
            amount = BigDecimal("100000"),
            date = dayOf(13),
            affectsAccountCash = false,
        )
        val summary = pledgeStatus(
            loan = loan,
            collaterals = emptyList(),
            events = listOf(draw),
            quotesBySymbol = emptyMap(),
            allSplits = emptyList(),
            asOfDate = today,
        )

        val facts = run(snapshots = snaps, pledgeSummaries = listOf(summary))

        assertEquals(0, BigDecimal.ZERO.compareTo(facts.maxDrawdownPercent))
    }

    @Test
    fun drawdown_legacySnapshotsWithoutNav_areIgnored() {
        val legacy = (0 until 30).map { snapshot(accountId = 1L, dayIndex = it, nav = null) }
        val facts = run(snapshots = legacy)
        assertNull(facts.maxDrawdownPercent)
        assertEquals(0, facts.navSampleDays)
    }

    // ---------- 門檻 ----------

    @Test
    fun customThresholds_changeSeverity() {
        val relaxed = DiagnosticThresholds(
            singleStockWarningPercent = BigDecimal("60"),
            singleStockDangerPercent = BigDecimal("80"),
        )
        val facts = diagnose(
            asOfDate = today,
            accountMetrics = listOf(account to metrics(nav = "1000000", invested = "800000", liabilities = "0")),
            concentration = concentration(top1 = "55", top3 = "80", count = 5),
            pledgeSummaries = emptyList(),
            dividends = emptyList(),
            matches = emptyList(),
            thresholds = relaxed,
        )
        assertEquals(DiagnosticSeverity.GOOD, facts.finding(DiagnosticCode.SINGLE_STOCK_CONCENTRATION).severity)
    }

    @Test
    fun thresholds_validation_rejectsWrongOrderZeroAndOverHundred() {
        assertTrue(DiagnosticThresholds().isValid())
        // 越高越危險：留意必須小於高風險
        assertFalse(DiagnosticThresholds(leverageWarningPercent = BigDecimal("60"), leverageDangerPercent = BigDecimal("60")).isValid())
        // 越低越危險：高風險必須小於留意
        assertFalse(
            DiagnosticThresholds(
                pledgeStressWarningDropPercent = BigDecimal("10"),
                pledgeStressDangerDropPercent = BigDecimal("20"),
            ).isValid(),
        )
        assertFalse(DiagnosticThresholds(incomeCoverageDangerRatio = BigDecimal.ZERO).isValid())
        assertFalse(DiagnosticThresholds(drawdownDangerPercent = BigDecimal("120")).isValid())
        // 曝險倍數不受 100 上限限制；穿透產業與重疊曝險仍受 100% 限制
        assertTrue(
            DiagnosticThresholds(
                exposureMultiplierWarning = BigDecimal("2.5"),
                exposureMultiplierDanger = BigDecimal("150"),
            ).isValid(),
        )
        assertFalse(DiagnosticThresholds(exposureMultiplierWarning = BigDecimal("2.5"), exposureMultiplierDanger = BigDecimal("2.0")).isValid())
        assertFalse(DiagnosticThresholds(sectorConcentrationDangerPercent = BigDecimal("105")).isValid())
        assertFalse(DiagnosticThresholds(overlapExposureDangerPercent = BigDecimal("110")).isValid())
    }

    // ---------- 穿透式健檢與實質曝險倍數 ----------

    @Test
    fun exposureMultiplier_leveragedEtfWithCashAndFullLeverage_calculatesCorrectly() {
        val resolver = baseResolver()
        // 50% 正 2（00685L，乘數 2，市值 500,000）+ 50% 現金（淨資產 1,000,000）→ 1.00 倍 GOOD
        val halfCash = runWithPositions(
            nav = "1000000",
            positions = listOf(PortfolioPosition("00685L", "群益臺灣加權正2", BigDecimal("500000"))),
            resolver = resolver,
        )
        assertEquals(0, BigDecimal("1.00").compareTo(halfCash.effectiveExposureMultiplier))
        assertEquals(DiagnosticSeverity.GOOD, halfCash.finding(DiagnosticCode.EXPOSURE_MULTIPLIER).severity)

        // 100% 正 2（市值 1,000,000 / 淨資產 1,000,000 × 2）→ 2.00 倍 DANGER
        val fullPos2 = runWithPositions(
            nav = "1000000",
            positions = listOf(PortfolioPosition("00685L", "群益臺灣加權正2", BigDecimal("1000000"))),
            resolver = resolver,
        )
        assertEquals(0, BigDecimal("2.00").compareTo(fullPos2.effectiveExposureMultiplier))
        assertEquals(DiagnosticSeverity.DANGER, fullPos2.finding(DiagnosticCode.EXPOSURE_MULTIPLIER).severity)
    }

    @Test
    fun exposureMultiplier_withMarginShortAndZeroNav_usesNetAssetValueDenominator() {
        val resolver = baseResolver()
        // 融資情境：2330 市值 1,600,000、負債 600,000、淨資產 1,000,000 → 1,600,000 / 1,000,000 = 1.60 倍 WARNING
        val marginFacts = runWithPositions(
            nav = "1000000",
            liabilities = "600000",
            marginOutstanding = "600000",
            positions = listOf(PortfolioPosition("2330", "台積電", BigDecimal("1600000"))),
            resolver = resolver,
        )
        assertEquals(0, BigDecimal("1.60").compareTo(marginFacts.effectiveExposureMultiplier))
        assertEquals(DiagnosticSeverity.WARNING, marginFacts.finding(DiagnosticCode.EXPOSURE_MULTIPLIER).severity)

        // 含空單扣減：(1,000,000 - 300,000) / 1,000,000 = 0.70 倍
        val longShortFacts = runWithPositions(
            nav = "1000000",
            positions = listOf(
                PortfolioPosition("2330", "台積電", BigDecimal("1000000"), isShort = false),
                PortfolioPosition("2317", "鴻海", BigDecimal("300000"), isShort = true),
            ),
            resolver = resolver,
        )
        assertEquals(0, BigDecimal("0.70").compareTo(longShortFacts.effectiveExposureMultiplier))

        // 淨資產 ≤ 0 且持有部位 → 倍數為 null 且直接列為 DANGER
        val zeroNavFacts = runWithPositions(
            nav = "0",
            liabilities = "500000",
            positions = listOf(PortfolioPosition("2330", "台積電", BigDecimal("500000"))),
            resolver = resolver,
        )
        assertNull(zeroNavFacts.effectiveExposureMultiplier)
        val finding = zeroNavFacts.finding(DiagnosticCode.EXPOSURE_MULTIPLIER)
        assertEquals(DiagnosticSeverity.DANGER, finding.severity)
        assertNull(finding.value)
    }

    @Test
    fun overlapExposure_combinesDirect2330And0050TopHoldingsUsingNavDenominator() {
        val resolver = baseResolver()
        // 淨資產 1,000,000：0050 市值 600,000（含 2330 50%、2317 10%、2454 5%）+ 直接持有 2330 200,000
        // 2330 實質曝險 = 200,000 + 300,000 = 500,000 → 占淨資產 50.00% → DANGER
        val facts = runWithPositions(
            nav = "1000000",
            positions = listOf(
                PortfolioPosition("0050", "元大台灣50", BigDecimal("600000")),
                PortfolioPosition("2330", "台積電", BigDecimal("200000")),
            ),
            resolver = resolver,
        )

        assertEquals(3, facts.topOverlapExposures.size)
        val top1 = facts.topOverlapExposures.first()
        assertEquals("2330", top1.symbol)
        assertEquals(0, BigDecimal("200000").compareTo(top1.directExposure))
        assertEquals(0, BigDecimal("300000").compareTo(top1.etfExposure))
        assertEquals(0, BigDecimal("500000").compareTo(top1.totalExposure))
        assertEquals(0, BigDecimal("50.00").compareTo(top1.ratioOfNavPercent))
        assertEquals(DiagnosticSeverity.DANGER, facts.finding(DiagnosticCode.OVERLAP_EXPOSURE).severity)
    }

    @Test
    fun proxyCycle_isTreatedAsNoProxy_andChainStopsAtOneHop() {
        val resolver = AssetProfileResolver(
            metadata = listOf(
                meta("00901A", "ETF A", "ETF", etfScope = "OTHER", proxySymbol = "00902B"),
                meta("00902B", "ETF B", "ETF", etfScope = "OTHER", proxySymbol = "00901A"),
                meta("00903S", "Self", "ETF", etfScope = "OTHER", proxySymbol = "00903S"),
                meta("00904X", "Hop1", "ETF", etfScope = "OTHER", proxySymbol = "00905Y"),
                meta("00905Y", "Hop2", "ETF", etfScope = "BROAD_EQUITY", proxySymbol = "00906Z"),
                meta("00906Z", "Hop3", "ETF", etfScope = "COMMODITY"),
            ),
            sectorWeights = listOf(
                EtfSectorWeight("00905Y", "半導體", BigDecimal("1.0")),
                EtfSectorWeight("00906Z", "黃金", BigDecimal("1.0")),
            ),
        )

        val cycleA = resolver.resolve("00901A")
        val selfLoop = resolver.resolve("00903S")
        assertNull(cycleA.proxySymbol)
        assertNull(selfLoop.proxySymbol)

        // A → B → C 只解析一層（X → Y），不追蹤到 Z
        val hop1 = resolver.resolve("00904X")
        assertEquals("00905Y", hop1.proxySymbol)
        assertEquals(EtfScope.BROAD_EQUITY, hop1.etfScope)
        assertEquals("半導體", hop1.sectorWeights.single().sector)
    }

    @Test
    fun missingMetadataEtf_fallsBackConservativelyToThematicSectorAndEmitsInfo() {
        val resolver = baseResolver()
        // 00999 無任何 metadata 與成分：etfScope 保守為 THEMATIC_SECTOR，計入集中度並歸入未分類
        val facts = runWithPositions(
            nav = "1000000",
            positions = listOf(
                PortfolioPosition("00999", "未知ETF", BigDecimal("600000")),
                PortfolioPosition("2330", "台積電", BigDecimal("400000")),
            ),
            resolver = resolver,
        )

        assertEquals(1, facts.missingMetadataEtfCount)
        assertEquals("00999", facts.concentration.top1Symbol)
        assertEquals(0, BigDecimal("60.00").compareTo(facts.concentration.top1RatioPercent))
        val info = facts.finding(DiagnosticCode.METADATA_MISSING)
        assertEquals(DiagnosticSeverity.INFO, info.severity)
        assertEquals(1, info.count)
        val sectors = facts.sectorExposures.associateBy { it.sector }
        assertEquals(0, BigDecimal("60.00").compareTo(sectors.getValue(AssetProfileResolver.UNCLASSIFIED_SECTOR).ratioPercent))
    }

    @Test
    fun inverseEtf_excludedFromSectorBreakdownAndListedAsInverseHedge() {
        val resolver = baseResolver()
        val facts = runWithPositions(
            nav = "1000000",
            positions = listOf(
                PortfolioPosition("2330", "台積電", BigDecimal("800000")),
                PortfolioPosition("00632R", "元大台灣50反1", BigDecimal("200000")),
            ),
            resolver = resolver,
        )

        assertEquals(0, BigDecimal("200000").compareTo(facts.inverseHedgeAmount))
        assertEquals(0, BigDecimal("800000").compareTo(facts.totalLongSectorExposure))
        assertEquals(1, facts.sectorExposures.size)
        assertEquals("半導體", facts.sectorExposures.single().sector)
        assertEquals(0, BigDecimal("100.00").compareTo(facts.sectorExposures.single().ratioPercent))
        // 實質曝險：(800,000×1 + 200,000×(-1)) ÷ 1,000,000 = 0.60
        assertEquals(0, BigDecimal("0.60").compareTo(facts.effectiveExposureMultiplier))
    }

    @Test
    fun concentration_excludesBroadEquityAndProxyBroadEtf_fromNumeratorButKeepsTotalLongDenominator() {
        val resolver = baseResolver()
        val facts = runWithPositions(
            nav = "1000000",
            positions = listOf(
                PortfolioPosition("0050", "元大台灣50", BigDecimal("500000")),
                PortfolioPosition("00685L", "群益臺灣加權正2", BigDecimal("200000")),
                PortfolioPosition("2330", "台積電", BigDecimal("300000")),
            ),
            resolver = resolver,
        )

        // 0050 與代理為 0050 之 00685L 皆排除於集中度分子，分母維持多單總市值 1,000,000
        assertEquals("2330", facts.concentration.top1Symbol)
        assertEquals(0, BigDecimal("30.00").compareTo(facts.concentration.top1RatioPercent))
        assertEquals(DiagnosticSeverity.WARNING, facts.finding(DiagnosticCode.SINGLE_STOCK_CONCENTRATION).severity)
    }

    @Test
    fun userOverride_beatsMetadata_andDrivesHoldingsIndustryDonut() {
        val resolver = AssetProfileResolver(
            metadata = listOf(meta("2330", "台積電", "STOCK", industryName = "半導體")),
            overrides = listOf(UserMetadataOverride(symbol = "2330", industryName = "晶圓代工")),
        )
        val holdings = listOf(
            AdjustedHoldingSummary("2330", BigDecimal("1000"), BigDecimal("500"), BigDecimal("500000"), emptyList()),
        )
        val quotes = mapOf(
            "2330" to StockQuote("2330", "台積電", "TSE", BigDecimal("600"), BigDecimal("600"), BigDecimal.ZERO, BigDecimal.ZERO),
        )
        val report = PortfolioAnalyticsCalculator().computeHoldingsAnalytics(
            holdings = holdings,
            transactions = emptyList(),
            matches = emptyList(),
            dailyValues = emptyList(),
            quotes = quotes,
            trendScope = HoldingTrendScope.CURRENT_HELD,
            selectedTrendSymbol = null,
            trendPeriod = AnalyticsPeriod.MONTH,
            donutDimension = DonutDimension.INDUSTRY,
            today = today,
            profileResolver = resolver,
        )
        assertEquals("晶圓代工", report.industryDistribution.single().label)
        assertEquals("晶圓代工", report.donutSlices.single().symbol)
        assertEquals(0, BigDecimal("600000").compareTo(report.donutTotal))
    }

    @Test
    fun holdingsIndustryDonut_includesEtfLookThroughBondInverseAndUnclassified() {
        val resolver = AssetProfileResolver(
            metadata = listOf(
                meta("0050", "元大台灣50", "ETF", etfScope = "BROAD_EQUITY"),
                meta("00685L", "群益臺灣加權正2", "ETF", etfScope = "OTHER", multiplier = "2", proxySymbol = "0050"),
                meta("00679B", "元大美債20年", "ETF", etfScope = "BOND"),
                meta("00632R", "元大台灣50反1", "ETF", etfScope = "OTHER", multiplier = "-1", proxySymbol = "0050"),
            ),
            sectorWeights = listOf(
                EtfSectorWeight("0050", "半導體", BigDecimal("0.60")),
                EtfSectorWeight("0050", "AI與電子代工", BigDecimal("0.20")),
                EtfSectorWeight("0050", "金融保險", BigDecimal("0.20")),
            ),
        )
        // 純 ETF 投資組合（無任何個股）：0050(100k) + 00685L(50k) + 00679B(30k) + 00632R(20k) + 00999(40k) = 240k
        val holdings = listOf(
            AdjustedHoldingSummary("0050", BigDecimal("1000"), BigDecimal("100"), BigDecimal("100000"), emptyList()),
            AdjustedHoldingSummary("00685L", BigDecimal("1000"), BigDecimal("50"), BigDecimal("50000"), emptyList()),
            AdjustedHoldingSummary("00679B", BigDecimal("1000"), BigDecimal("30"), BigDecimal("30000"), emptyList()),
            AdjustedHoldingSummary("00632R", BigDecimal("1000"), BigDecimal("20"), BigDecimal("20000"), emptyList()),
            AdjustedHoldingSummary("00999", BigDecimal("1000"), BigDecimal("40"), BigDecimal("40000"), emptyList()),
        )
        val quotes = mapOf(
            "0050" to StockQuote("0050", "元大台灣50", "TSE", BigDecimal("100"), BigDecimal("100"), BigDecimal.ZERO, BigDecimal.ZERO),
            "00685L" to StockQuote("00685L", "群益臺灣加權正2", "TSE", BigDecimal("50"), BigDecimal("50"), BigDecimal.ZERO, BigDecimal.ZERO),
            "00679B" to StockQuote("00679B", "元大美債20年", "OTC", BigDecimal("30"), BigDecimal("30"), BigDecimal.ZERO, BigDecimal.ZERO),
            "00632R" to StockQuote("00632R", "元大台灣50反1", "TSE", BigDecimal("20"), BigDecimal("20"), BigDecimal.ZERO, BigDecimal.ZERO),
            "00999" to StockQuote("00999", "未知ETF", "TSE", BigDecimal("40"), BigDecimal("40"), BigDecimal.ZERO, BigDecimal.ZERO),
        )
        val report = PortfolioAnalyticsCalculator().computeHoldingsAnalytics(
            holdings = holdings,
            transactions = emptyList(),
            matches = emptyList(),
            dailyValues = emptyList(),
            quotes = quotes,
            trendScope = HoldingTrendScope.CURRENT_HELD,
            selectedTrendSymbol = null,
            trendPeriod = AnalyticsPeriod.MONTH,
            donutDimension = DonutDimension.INDUSTRY,
            today = today,
            profileResolver = resolver,
        )

        // 個股產業卡片維持空清單（排除 ETF），但圓餅圖「產業」維度應依持股＋ETF 穿透完整拆解
        assertTrue(report.industryDistribution.isEmpty())
        assertEquals(0, BigDecimal("240000").compareTo(report.donutTotal))
        val bySector = report.donutSlices.associate { it.symbol to it.value }
        assertEquals(0, BigDecimal("90000").compareTo(bySector.getValue("半導體")))
        assertEquals(0, BigDecimal("30000").compareTo(bySector.getValue("AI與電子代工")))
        assertEquals(0, BigDecimal("30000").compareTo(bySector.getValue("金融保險")))
        assertEquals(0, BigDecimal("30000").compareTo(bySector.getValue(AssetProfileResolver.BOND_SECTOR)))
        assertEquals(0, BigDecimal("20000").compareTo(bySector.getValue(AssetProfileResolver.INVERSE_HEDGE_SECTOR)))
        assertEquals(0, BigDecimal("40000").compareTo(bySector.getValue(AssetProfileResolver.UNCLASSIFIED_SECTOR)))
    }

    private fun baseResolver() = AssetProfileResolver(
        metadata = listOf(
            meta("2330", "台積電", "STOCK", industryName = "半導體"),
            meta("2317", "鴻海", "STOCK", industryName = "AI與電子代工"),
            meta("2454", "聯發科", "STOCK", industryName = "半導體"),
            meta("0050", "元大台灣50", "ETF", etfScope = "BROAD_EQUITY"),
            meta("00685L", "群益臺灣加權正2", "ETF", etfScope = "OTHER", multiplier = "2", proxySymbol = "0050"),
            meta("00632R", "元大台灣50反1", "ETF", etfScope = "OTHER", multiplier = "-1", proxySymbol = "0050"),
        ),
        sectorWeights = listOf(
            EtfSectorWeight("0050", "半導體", BigDecimal("0.60")),
            EtfSectorWeight("0050", "AI與電子代工", BigDecimal("0.20")),
            EtfSectorWeight("0050", "金融保險", BigDecimal("0.20")),
        ),
        topHoldings = listOf(
            EtfTopHolding("0050", "2330", BigDecimal("0.50")),
            EtfTopHolding("0050", "2317", BigDecimal("0.10")),
            EtfTopHolding("0050", "2454", BigDecimal("0.05")),
        ),
    )

    private fun meta(
        symbol: String,
        name: String,
        assetType: String,
        industryName: String? = null,
        etfScope: String? = null,
        multiplier: String = "1",
        proxySymbol: String? = null,
    ) = MarketMetadata(
        symbol = symbol,
        name = name,
        exchange = "TSE",
        assetType = assetType,
        industryName = industryName,
        etfScope = etfScope,
        exposureMultiplier = BigDecimal(multiplier),
        proxySymbol = proxySymbol,
        updatedAtEpochMillis = 1_000L,
    )

    private fun runWithPositions(
        nav: String,
        liabilities: String = "0",
        marginOutstanding: String = "0",
        positions: List<PortfolioPosition>,
        resolver: AssetProfileResolver,
    ): PortfolioFacts = diagnose(
        asOfDate = today,
        accountMetrics = listOf(
            account to metrics(
                nav = nav,
                invested = nav,
                liabilities = liabilities,
                marginOutstanding = marginOutstanding,
            ),
        ),
        pledgeSummaries = emptyList(),
        dividends = emptyList(),
        matches = emptyList(),
        positions = positions,
        profileResolver = resolver,
    )

    // ---------- helpers ----------

    private fun dayOf(dayIndex: Int): LocalDate = today.minusDays(30).plusDays(dayIndex.toLong())

    private fun snapshot(accountId: Long, dayIndex: Int, nav: String?) = DailySnapshot(
        date = dayOf(dayIndex),
        accountId = accountId,
        totalMarketValue = BigDecimal("1"),
        totalCost = BigDecimal("1"),
        cashBalance = BigDecimal.ZERO,
        netAssetValue = nav?.let(::BigDecimal),
        totalLiabilities = nav?.let { BigDecimal.ZERO },
    )

    private fun cashFlow(type: CashFlowType, dayIndex: Int, amount: String) = CashFlow(
        accountId = account.id,
        type = type,
        amount = BigDecimal(amount),
        date = dayOf(dayIndex),
    )

    private fun run(
        metrics: AccountMetrics = metrics(nav = "1000000", invested = "800000", liabilities = "0"),
        concentration: ConcentrationSnapshot = concentration(top1 = "20", top3 = "50", count = 5),
        pledgeSummaries: List<PledgeLoanStatusSummary> = emptyList(),
        dividends: List<Dividend> = emptyList(),
        matches: List<TradeLotMatch> = emptyList(),
        snapshots: List<DailySnapshot> = emptyList(),
        cashFlows: List<CashFlow> = emptyList(),
    ): PortfolioFacts = diagnose(
        asOfDate = today,
        accountMetrics = listOf(account to metrics),
        concentration = concentration,
        pledgeSummaries = pledgeSummaries,
        dividends = dividends,
        matches = matches,
        snapshots = snapshots,
        cashFlows = cashFlows,
    )

    private fun PortfolioFacts.finding(code: DiagnosticCode): DiagnosticFinding =
        findings.single { it.code == code }

    private fun concentration(top1: String, top3: String, count: Int) = ConcentrationSnapshot(
        holdingCount = count,
        top1Symbol = if (count > 0) "2330" else null,
        top1Name = if (count > 0) "台積電" else null,
        top1RatioPercent = BigDecimal(top1),
        top3RatioPercent = BigDecimal(top3),
    )

    private fun metrics(
        nav: String,
        invested: String,
        liabilities: String,
        withdrawnProfit: String = "0",
        marginOutstanding: String = "0",
    ): AccountMetrics {
        val navValue = BigDecimal(nav)
        val liabilitiesValue = BigDecimal(liabilities)
        return AccountMetrics(
            accountPresentValue = navValue.add(liabilitiesValue),
            investedCapital = BigDecimal(invested),
            totalReturnRatePercent = BigDecimal.ZERO,
            cashBalance = BigDecimal.ZERO,
            stockMarketValue = navValue.add(liabilitiesValue),
            annualizedReturnXirrPercent = BigDecimal.ZERO,
            unrealizedPnl = BigDecimal.ZERO,
            realizedPnl = BigDecimal.ZERO,
            receivedCashDividend = BigDecimal.ZERO,
            withdrawableProfit = BigDecimal.ZERO,
            withdrawnProfit = BigDecimal(withdrawnProfit),
            marginLoanOutstanding = BigDecimal(marginOutstanding),
            totalLiabilities = liabilitiesValue,
            netAssetValue = navValue,
        )
    }

    /** 借款 1,000,000、擔保 2330 共 1000 股；price 為 null 代表缺報價 */
    private fun pledgeSummary(price: String?): PledgeLoanStatusSummary {
        val loan = PledgeLoan(
            id = 1L,
            accountId = account.id,
            lender = "元大證金",
            loanType = PledgeLoanType.BROKER_UNRESTRICTED,
            annualRate = BigDecimal("0.0225"),
            warningRatio = BigDecimal("150"),
            callRatio = BigDecimal("130"),
            startDate = LocalDate.of(2026, 1, 1),
        )
        val collateral = PledgeCollateral(
            id = 1L,
            loanId = 1L,
            stockSymbol = "2330",
            stockName = "台積電",
            shares = BigDecimal("1000"),
            source = PledgeCollateralSource.ACCOUNT_INVENTORY,
            sourceAccountId = account.id,
            pledgedDate = LocalDate.of(2026, 1, 1),
        )
        val draw = PledgeLoanEvent(
            id = 1L,
            loanId = 1L,
            type = PledgeLoanEventType.DRAW,
            amount = BigDecimal("1000000"),
            date = LocalDate.of(2026, 1, 2),
        )
        val quotes = if (price == null) {
            emptyMap()
        } else {
            mapOf(
                "2330" to StockQuote(
                    symbol = "2330",
                    name = "台積電",
                    market = "TWSE",
                    lastPrice = BigDecimal(price),
                    previousClose = BigDecimal(price),
                    changeAmount = BigDecimal.ZERO,
                    changePercent = BigDecimal.ZERO,
                ),
            )
        }
        return pledgeStatus(
            loan = loan,
            collaterals = listOf(collateral),
            events = listOf(draw),
            quotesBySymbol = quotes,
            allSplits = emptyList(),
            asOfDate = today,
        )
    }

    private fun dividend(payDate: LocalDate, netCash: String) = Dividend(
        accountId = account.id,
        stockSymbol = "0056",
        exDate = payDate.minusDays(30),
        payDate = payDate,
        cashPerShare = BigDecimal("1"),
        stockPerShare = BigDecimal.ZERO,
        heldShares = BigDecimal(netCash),
        nhiFee = BigDecimal.ZERO,
        remittanceFee = BigDecimal.ZERO,
        netCash = BigDecimal(netCash),
    )

    private fun match(
        closeTxId: Long,
        openDate: LocalDate,
        closeDate: LocalDate,
        cost: String,
        pnl: String,
    ) = TradeLotMatch(
        closeTxId = closeTxId,
        openTxId = 100L,
        lotId = 1L,
        accountId = account.id,
        stockSymbol = "2330",
        stockName = "台積電",
        matchedShares = BigDecimal("1"),
        openDate = openDate,
        openUnitCost = BigDecimal(cost),
        closeDate = closeDate,
        closePrice = BigDecimal(cost),
        allocatedCostBasis = BigDecimal(cost),
        allocatedNetProceeds = BigDecimal(cost).add(BigDecimal(pnl)),
        allocatedFee = BigDecimal.ZERO,
        allocatedTax = BigDecimal.ZERO,
        realizedPnl = BigDecimal(pnl),
    )
}
