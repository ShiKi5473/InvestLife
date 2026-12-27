package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import java.math.BigDecimal
import java.time.LocalDate

class CalculatePledgeStatusUseCaseTest {

    private val calculateStatus = CalculatePledgeStatusUseCase()

    @Test
    fun pledgedSharesAcrossReverseSplit_areWholeShares() {
        fun split(date: LocalDate, numerator: String, denominator: String) = StockSplit(
            stockSymbol = "2002",
            effectiveDate = date,
            numerator = BigDecimal(numerator),
            denominator = BigDecimal(denominator),
        )
        // 105 股 2 併 1 → 52 股，再 1 拆 4 → 208 股（不是 210 股）；傳入順序不影響結果
        val splits = listOf(split(LocalDate.of(2026, 6, 1), "4", "1"), split(LocalDate.of(2026, 3, 1), "1", "2"))
        fun adjustedOn(date: LocalDate) = CalculatePledgeStatusUseCase.adjustSharesForSplits(
            baseShares = BigDecimal("105"),
            startDate = LocalDate.of(2026, 1, 1),
            asOfDate = date,
            splits = splits,
        )
        assertEquals(0, adjustedOn(LocalDate.of(2026, 2, 1)).compareTo(BigDecimal("105")))
        assertEquals(0, adjustedOn(LocalDate.of(2026, 4, 1)).compareTo(BigDecimal("52")))
        assertEquals(0, adjustedOn(LocalDate.of(2026, 7, 1)).compareTo(BigDecimal("208")))
    }

    @Test
    fun maintenanceRatio_thresholds_splits_andMissingQuotes_behaveCorrectly() {
        val baseLoan = PledgeLoan(
            id = 1L,
            accountId = 1L,
            lender = "元大證金",
            loanType = PledgeLoanType.BROKER_UNRESTRICTED,
            annualRate = BigDecimal("0.0225"),
            warningRatio = BigDecimal("150"),
            callRatio = BigDecimal("130"),
            startDate = LocalDate.of(2026, 1, 1),
            maturityDate = LocalDate.of(2026, 1, 15),
            status = PledgeLoanStatus.ACTIVE,
        )

        val colInventory = PledgeCollateral(
            id = 1L,
            loanId = 1L,
            stockSymbol = "2330",
            stockName = "台積電",
            shares = BigDecimal("1000"),
            source = PledgeCollateralSource.ACCOUNT_INVENTORY,
            sourceAccountId = 1L,
            pledgedDate = LocalDate.of(2026, 1, 1),
        )
        val colExternalMissing = PledgeCollateral(
            id = 2L,
            loanId = 1L,
            stockSymbol = "9999",
            stockName = "外部無報價",
            shares = BigDecimal("500"),
            source = PledgeCollateralSource.EXTERNAL,
            sourceAccountId = null,
            pledgedDate = LocalDate.of(2026, 1, 1),
        )

        val events = listOf(
            PledgeLoanEvent(
                id = 1L,
                loanId = 1L,
                type = PledgeLoanEventType.DRAW,
                amount = BigDecimal("600000"),
                date = LocalDate.of(2026, 1, 1),
            ),
            PledgeLoanEvent(
                id = 2L,
                loanId = 1L,
                type = PledgeLoanEventType.INTEREST,
                amount = BigDecimal("1200"),
                date = LocalDate.of(2026, 1, 10),
            ),
        )

        // 150.00% 邊界（900 * 1000 / 600,000 = 150.00% -> SAFE）
        val safeSummary = calculateStatus(
            loan = baseLoan,
            collaterals = listOf(colInventory),
            events = events,
            quotesBySymbol = mapOf(
                "2330" to StockQuote("2330", "台積電", "TSE", BigDecimal("900"), BigDecimal("900"), BigDecimal.ZERO, BigDecimal.ZERO),
            ),
            allSplits = emptyList(),
            asOfDate = LocalDate.of(2026, 1, 10),
        )
        assertEquals(BigDecimal("600000"), safeSummary.outstandingPrincipal)
        assertEquals(BigDecimal("900000"), safeSummary.collateralMarketValue)
        assertEquals(BigDecimal("150.00"), safeSummary.maintenanceRatioPercent)
        assertEquals(PledgeRiskLevel.SAFE, safeSummary.riskLevel)
        assertTrue(safeSummary.missingQuoteSymbols.isEmpty())
        assertEquals(5L, safeSummary.daysToMaturity)
        assertEquals(BigDecimal("1200"), safeSummary.cumulativeInterestAndFees)

        // 部分缺報價（2330 達 150.00% 但 9999 無報價）-> 風險等級至少 WARNING
        val partialMissingSummary = calculateStatus(
            loan = baseLoan,
            collaterals = listOf(colInventory, colExternalMissing),
            events = events,
            quotesBySymbol = mapOf(
                "2330" to StockQuote("2330", "台積電", "TSE", BigDecimal("900"), BigDecimal("900"), BigDecimal.ZERO, BigDecimal.ZERO),
            ),
            allSplits = emptyList(),
            asOfDate = LocalDate.of(2026, 1, 10),
        )
        assertEquals(BigDecimal("150.00"), partialMissingSummary.maintenanceRatioPercent)
        assertEquals(PledgeRiskLevel.WARNING, partialMissingSummary.riskLevel)
        assertEquals(listOf("9999"), partialMissingSummary.missingQuoteSymbols)

        // 全部擔保品缺報價且仍有未還本金 -> maintenanceRatioPercent 为 null，風險等級為 WARNING
        val allMissingSummary = calculateStatus(
            loan = baseLoan,
            collaterals = listOf(colInventory, colExternalMissing),
            events = events,
            quotesBySymbol = emptyMap(),
            allSplits = emptyList(),
            asOfDate = LocalDate.of(2026, 1, 10),
        )
        assertNull(allMissingSummary.maintenanceRatioPercent)
        assertEquals(PledgeRiskLevel.WARNING, allMissingSummary.riskLevel)
        assertEquals(listOf("2330", "9999"), allMissingSummary.missingQuoteSymbols)

        // 130.00% 邊界（780 * 1000 / 600,000 = 130.00% -> WARNING）
        val warningSummary = calculateStatus(
            loan = baseLoan,
            collaterals = listOf(colInventory),
            events = events,
            quotesBySymbol = mapOf(
                "2330" to StockQuote("2330", "台積電", "TSE", BigDecimal("780"), BigDecimal("780"), BigDecimal.ZERO, BigDecimal.ZERO),
            ),
            allSplits = emptyList(),
            asOfDate = LocalDate.of(2026, 1, 10),
        )
        assertEquals(BigDecimal("130.00"), warningSummary.maintenanceRatioPercent)
        assertEquals(PledgeRiskLevel.WARNING, warningSummary.riskLevel)

        // 129.83%（779 * 1000 / 600,000 -> CALL）
        val callSummary = calculateStatus(
            loan = baseLoan,
            collaterals = listOf(colInventory),
            events = events,
            quotesBySymbol = mapOf(
                "2330" to StockQuote("2330", "台積電", "TSE", BigDecimal("779"), BigDecimal("779"), BigDecimal.ZERO, BigDecimal.ZERO),
            ),
            allSplits = emptyList(),
            asOfDate = LocalDate.of(2026, 1, 10),
        )
        assertEquals(PledgeRiskLevel.CALL, callSummary.riskLevel)

        // 1 拆 4 分割於 2026-01-12 生效、除權後股價 200 -> 4000 * 200 = 800,000 (133.33% WARNING)
        val splitSummary = calculateStatus(
            loan = baseLoan,
            collaterals = listOf(colInventory),
            events = events,
            quotesBySymbol = mapOf(
                "2330" to StockQuote("2330", "台積電", "TSE", BigDecimal("200"), BigDecimal("200"), BigDecimal.ZERO, BigDecimal.ZERO),
            ),
            allSplits = listOf(
                StockSplit(
                    id = 1L,
                    stockSymbol = "2330",
                    effectiveDate = LocalDate.of(2026, 1, 12),
                    numerator = BigDecimal("4"),
                    denominator = BigDecimal("1"),
                ),
            ),
            asOfDate = LocalDate.of(2026, 1, 12),
        )
        assertEquals(BigDecimal("4000"), splitSummary.collateralValuations.first().adjustedShares)
        assertEquals(BigDecimal("800000"), splitSummary.collateralMarketValue)
        assertEquals(BigDecimal("133.33"), splitSummary.maintenanceRatioPercent)
        assertTrue(splitSummary.missingQuoteSymbols.isEmpty())

        // 還清全部本金後維持率為 null、SAFE
        val repaidSummary = calculateStatus(
            loan = baseLoan,
            collaterals = listOf(colInventory),
            events = events + PledgeLoanEvent(
                id = 3L,
                loanId = 1L,
                type = PledgeLoanEventType.REPAY,
                amount = BigDecimal("600000"),
                date = LocalDate.of(2026, 1, 13),
            ),
            quotesBySymbol = emptyMap(),
            allSplits = emptyList(),
            asOfDate = LocalDate.of(2026, 1, 13),
        )
        assertEquals(BigDecimal.ZERO, repaidSummary.outstandingPrincipal)
        assertNull(repaidSummary.maintenanceRatioPercent)
        assertEquals(PledgeRiskLevel.SAFE, repaidSummary.riskLevel)
    }
}
