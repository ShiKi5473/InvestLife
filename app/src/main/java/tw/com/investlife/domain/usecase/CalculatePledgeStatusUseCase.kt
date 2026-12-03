package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.repository.PledgeRepository
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject

@Immutable
data class CollateralValuation(
    val collateral: PledgeCollateral,
    val adjustedShares: BigDecimal,
    val marketPrice: BigDecimal?,
    val marketValue: BigDecimal,
    val hasQuote: Boolean,
)

@Immutable
data class PledgeLoanStatusSummary(
    val loan: PledgeLoan,
    val collaterals: List<PledgeCollateral>,
    val events: List<PledgeLoanEvent>,
    val collateralValuations: List<CollateralValuation>,
    val outstandingPrincipal: BigDecimal,
    val collateralMarketValue: BigDecimal,
    val maintenanceRatioPercent: BigDecimal?,
    val riskLevel: PledgeRiskLevel,
    val cumulativeInterest: BigDecimal,
    val cumulativeFees: BigDecimal,
    val cumulativeInterestAndFees: BigDecimal,
    val missingQuoteSymbols: List<String>,
    val daysToMaturity: Long?,
)

/**
 * 計算單筆股票質押借款的未償本金、分割還原擔保品市值、整戶／單筆擔保維持率與風險等級。
 */
class CalculatePledgeStatusUseCase @Inject constructor() {

    operator fun invoke(
        loan: PledgeLoan,
        collaterals: List<PledgeCollateral>,
        events: List<PledgeLoanEvent>,
        quotesBySymbol: Map<String, StockQuote>,
        allSplits: List<StockSplit>,
        asOfDate: LocalDate = LocalDate.now(),
        allowZeroPrice: Boolean = false,
    ): PledgeLoanStatusSummary {
        val eligibleEvents = events.filter { !it.date.isAfter(asOfDate) }
        var totalInterest = BigDecimal.ZERO
        var totalFee = BigDecimal.ZERO

        for (event in eligibleEvents) {
            when (event.type) {
                PledgeLoanEventType.INTEREST -> totalInterest = totalInterest.add(event.amount)
                PledgeLoanEventType.FEE -> totalFee = totalFee.add(event.amount)
                PledgeLoanEventType.DRAW, PledgeLoanEventType.REPAY -> Unit
            }
        }
        val outstandingPrincipal = LiabilityMath.pledgeOutstanding(eligibleEvents)
        val cumulativeInterestAndFees = totalInterest.add(totalFee)

        val splitsBySymbol = allSplits.groupBy { it.stockSymbol.trim().uppercase() }
        val activeCollaterals = collaterals.filter { c ->
            !c.pledgedDate.isAfter(asOfDate) &&
                (c.releasedDate == null || c.releasedDate.isAfter(asOfDate))
        }

        val valuations = activeCollaterals.map { collateral ->
            val symbol = collateral.stockSymbol.trim().uppercase()
            val adjustedShares = adjustSharesForSplits(
                baseShares = collateral.shares,
                startDate = collateral.pledgedDate,
                asOfDate = asOfDate,
                splits = splitsBySymbol[symbol].orEmpty(),
            )
            val quotePrice = quotesBySymbol[symbol]?.lastPrice?.takeIf {
                if (allowZeroPrice) it.signum() >= 0 else it.signum() > 0
            }
            val hasQuote = quotePrice != null
            val marketValue = if (quotePrice != null) {
                adjustedShares.multiply(quotePrice).setScale(0, RoundingMode.HALF_UP)
            } else {
                BigDecimal.ZERO
            }
            CollateralValuation(
                collateral = collateral,
                adjustedShares = adjustedShares,
                marketPrice = quotePrice,
                marketValue = marketValue,
                hasQuote = hasQuote,
            )
        }

        val collateralMarketValue = valuations.fold(BigDecimal.ZERO) { acc, v ->
            acc.add(v.marketValue)
        }
        val missingQuoteSymbols = valuations
            .filter { !it.hasQuote }
            .map { it.collateral.stockSymbol.trim().uppercase() }
            .distinct()

        val maintenanceRatioPercent = when {
            outstandingPrincipal.signum() <= 0 -> null
            collateralMarketValue.signum() > 0 -> collateralMarketValue
                .multiply(FinancialConstants.HUNDRED)
                .divide(outstandingPrincipal, 2, RoundingMode.HALF_UP)
            missingQuoteSymbols.isEmpty() -> BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            else -> null
        }

        val baseRiskLevel = when {
            loan.status == PledgeLoanStatus.CLOSED ||
                outstandingPrincipal.signum() <= 0 ||
                maintenanceRatioPercent == null -> PledgeRiskLevel.SAFE
            maintenanceRatioPercent < loan.callRatio -> PledgeRiskLevel.CALL
            maintenanceRatioPercent < loan.warningRatio -> PledgeRiskLevel.WARNING
            else -> PledgeRiskLevel.SAFE
        }
        val riskLevel = if (
            loan.status == PledgeLoanStatus.ACTIVE &&
            outstandingPrincipal.signum() > 0 &&
            missingQuoteSymbols.isNotEmpty() &&
            baseRiskLevel == PledgeRiskLevel.SAFE
        ) {
            PledgeRiskLevel.WARNING
        } else {
            baseRiskLevel
        }

        val daysToMaturity = loan.maturityDate?.let { maturity ->
            ChronoUnit.DAYS.between(asOfDate, maturity)
        }

        return PledgeLoanStatusSummary(
            loan = loan,
            collaterals = collaterals,
            events = events,
            collateralValuations = valuations,
            outstandingPrincipal = outstandingPrincipal,
            collateralMarketValue = collateralMarketValue,
            maintenanceRatioPercent = maintenanceRatioPercent,
            riskLevel = riskLevel,
            cumulativeInterest = totalInterest,
            cumulativeFees = totalFee,
            cumulativeInterestAndFees = cumulativeInterestAndFees,
            missingQuoteSymbols = missingQuoteSymbols,
            daysToMaturity = daysToMaturity,
        )
    }

    companion object {
        fun adjustSharesForSplits(
            baseShares: BigDecimal,
            startDate: LocalDate,
            asOfDate: LocalDate,
            splits: List<StockSplit>,
        ): BigDecimal {
            var factor = BigDecimal.ONE
            for (split in splits) {
                if (split.effectiveDate.isAfter(startDate) && !split.effectiveDate.isAfter(asOfDate)) {
                    val splitRatio = split.numerator.divide(split.denominator, FinancialConstants.DIVISION_CONTEXT)
                    factor = factor.multiply(splitRatio, FinancialConstants.DIVISION_CONTEXT)
                }
            }
            val raw = baseShares.multiply(factor, FinancialConstants.DIVISION_CONTEXT)
            val rounded = raw.setScale(0, RoundingMode.HALF_UP)
            return if (raw.subtract(rounded).abs() <= BigDecimal("0.0001")) rounded else raw
        }
    }
}

internal object NoOpPledgeRepository : PledgeRepository {
    override fun observeAllLoans(): Flow<List<PledgeLoan>> = emptyFlow()
    override fun observeLoansByAccount(accountId: Long): Flow<List<PledgeLoan>> = emptyFlow()
    override suspend fun getAllLoans(): List<PledgeLoan> = emptyList()
    override suspend fun getLoansByAccount(accountId: Long): List<PledgeLoan> = emptyList()
    override suspend fun getLoanById(id: Long): PledgeLoan? = null
    override suspend fun upsertLoan(loan: PledgeLoan): Long = 0L
    override suspend fun deleteLoanById(id: Long) {}
    override fun observeAllCollaterals(): Flow<List<PledgeCollateral>> = emptyFlow()
    override fun observeCollateralsByLoan(loanId: Long): Flow<List<PledgeCollateral>> = emptyFlow()
    override suspend fun getAllCollaterals(): List<PledgeCollateral> = emptyList()
    override suspend fun getActiveAccountCollateralsForSymbol(
        accountId: Long,
        stockSymbol: String,
    ): List<PledgeCollateral> = emptyList()
    override suspend fun upsertCollateral(collateral: PledgeCollateral): Long = 0L
    override suspend fun deleteCollateralById(id: Long) {}
    override fun observeAllEvents(): Flow<List<PledgeLoanEvent>> = emptyFlow()
    override fun observeEventsByLoan(loanId: Long): Flow<List<PledgeLoanEvent>> = emptyFlow()
    override suspend fun getAllEvents(): List<PledgeLoanEvent> = emptyList()
    override suspend fun getEventById(id: Long): PledgeLoanEvent? = null
    override suspend fun getEarliestEventDateByLoan(loanId: Long): LocalDate? = null
    override suspend fun getEventsByAccountUpTo(accountId: Long, upToDate: LocalDate): List<PledgeLoanEvent> = emptyList()
    override suspend fun insertEvent(event: PledgeLoanEvent): Long = 0L
    override suspend fun deleteEventById(id: Long) {}
}
