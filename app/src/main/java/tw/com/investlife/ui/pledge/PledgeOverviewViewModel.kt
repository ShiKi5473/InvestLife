package tw.com.investlife.ui.pledge

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.PledgeLoanStatusSummary
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

@Immutable
data class AccountPledgeGroupUiModel(
    val accountId: Long,
    val accountName: String,
    val totalOutstandingPrincipal: BigDecimal,
    val totalCollateralMarketValue: BigDecimal,
    val maintenanceRatioPercent: BigDecimal?,
    val riskLevel: PledgeRiskLevel,
    val loanSummaries: List<PledgeLoanStatusSummary>,
)

@Immutable
data class PledgeOverviewUiState(
    val isLoading: Boolean = true,
    val isPrivacyMode: Boolean = false,
    val totalOutstandingPrincipal: BigDecimal = BigDecimal.ZERO,
    val totalCollateralMarketValue: BigDecimal = BigDecimal.ZERO,
    val weightedMaintenanceRatioPercent: BigDecimal? = null,
    val overallRiskLevel: PledgeRiskLevel = PledgeRiskLevel.SAFE,
    val alertSummaries: List<Pair<String, PledgeLoanStatusSummary>> = emptyList(),
    val accountGroups: List<AccountPledgeGroupUiModel> = emptyList(),
    val hasLoadError: Boolean = false,
    val errorMessage: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PledgeOverviewViewModel @Inject constructor(
    accountRepository: AccountRepository,
    pledgeRepository: PledgeRepository,
    stockQuoteRepository: StockQuoteRepository,
    stockSplitRepository: StockSplitRepository,
    userPreferencesRepository: UserPreferencesRepository,
    private val calculatePledgeStatusUseCase: CalculatePledgeStatusUseCase,
) : ViewModel() {

    private val retryTrigger = MutableStateFlow(0)

    fun retry() {
        retryTrigger.update { it + 1 }
    }

    private val pledgeDataFlow = combine(
        accountRepository.observeAccounts(),
        pledgeRepository.observeAllLoans(),
        pledgeRepository.observeAllCollaterals(),
        pledgeRepository.observeAllEvents(),
    ) { accounts, loans, collaterals, events ->
        PledgeDataBundle(accounts, loans, collaterals, events)
    }

    private val marketDataFlow = combine(
        stockQuoteRepository.observeAllQuotes(),
        stockSplitRepository.observeAllSplits(),
    ) { quotes, splits ->
        MarketDataBundle(quotes, splits, privacyMaskEnabled = false)
    }

    val uiState: StateFlow<PledgeOverviewUiState> = retryTrigger.flatMapLatest {
        combine(
            pledgeDataFlow,
            marketDataFlow,
        ) { data, market ->
            runSuspendCatching {
                val today = LocalDate.now(WorkScheduler.TAIPEI_ZONE)
                val quotesBySymbol = market.quotes.associateBy { it.symbol.trim().uppercase() }
                val colsByLoan = data.collaterals.groupBy { it.loanId }
                val eventsByLoan = data.events.groupBy { it.loanId }
                val accountMap = data.accounts.associateBy { it.id }

                val summariesByAccount = data.loans
                    .groupBy { it.accountId }
                    .mapNotNull { (accId, loans) ->
                        val accountName = accountMap[accId]?.name ?: return@mapNotNull null
                        val summaries = loans
                            .sortedWith(
                                compareBy<tw.com.investlife.domain.model.PledgeLoan> { it.status != PledgeLoanStatus.ACTIVE }
                                    .thenByDescending { it.startDate }
                                    .thenByDescending { it.id },
                            )
                            .map { loan ->
                                calculatePledgeStatusUseCase(
                                    loan = loan,
                                    collaterals = colsByLoan[loan.id].orEmpty(),
                                    events = eventsByLoan[loan.id].orEmpty(),
                                    quotesBySymbol = quotesBySymbol,
                                    allSplits = market.splits,
                                    asOfDate = today,
                                )
                            }
                        val active = summaries.filter { it.loan.status == PledgeLoanStatus.ACTIVE }
                        val outstanding = active.fold(BigDecimal.ZERO) { acc, s -> acc.add(s.outstandingPrincipal) }
                        val mv = active.fold(BigDecimal.ZERO) { acc, s -> acc.add(s.collateralMarketValue) }
                        val ratio = computeOverallRatio(outstanding, mv, active)
                        val risk = active.fold(PledgeRiskLevel.SAFE) { acc, s -> worstRisk(acc, s.riskLevel) }
                        AccountPledgeGroupUiModel(
                            accountId = accId,
                            accountName = accountName,
                            totalOutstandingPrincipal = outstanding,
                            totalCollateralMarketValue = mv,
                            maintenanceRatioPercent = ratio,
                            riskLevel = risk,
                            loanSummaries = summaries,
                        )
                    }

                val allActive = summariesByAccount.flatMap { grp ->
                    grp.loanSummaries
                        .filter { it.loan.status == PledgeLoanStatus.ACTIVE }
                        .map { grp.accountName to it }
                }

                val totalOutstanding = allActive.fold(BigDecimal.ZERO) { acc, (_, s) -> acc.add(s.outstandingPrincipal) }
                val totalCollateralMv = allActive.fold(BigDecimal.ZERO) { acc, (_, s) -> acc.add(s.collateralMarketValue) }
                val weightedRatio = computeOverallRatio(totalOutstanding, totalCollateralMv, allActive.map { it.second })
                val overallRisk = allActive.fold(PledgeRiskLevel.SAFE) { acc, (_, s) -> worstRisk(acc, s.riskLevel) }

                val alertSummaries = allActive.filter { (_, s) -> isAlertSummary(s) }

                PledgeOverviewUiState(
                    isLoading = false,
                    isPrivacyMode = market.privacyMaskEnabled,
                    totalOutstandingPrincipal = totalOutstanding,
                    totalCollateralMarketValue = totalCollateralMv,
                    weightedMaintenanceRatioPercent = weightedRatio,
                    overallRiskLevel = overallRisk,
                    alertSummaries = alertSummaries,
                    accountGroups = summariesByAccount,
                )
            }.getOrElse {
                PledgeOverviewUiState(
                    isLoading = false,
                    hasLoadError = true,
                    errorMessage = "無法載入股票質借資料，請稍後再試。",
                )
            }
        }
            .flowOn(Dispatchers.Default)
            .onStart { emit(PledgeOverviewUiState(isLoading = true)) }
            .catch { e ->
                if (e is CancellationException) throw e
                emit(
                    PledgeOverviewUiState(
                        isLoading = false,
                        hasLoadError = true,
                        errorMessage = "無法載入股票質借資料，請稍後再試。",
                    ),
                )
            }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = PledgeOverviewUiState(),
    )

    private fun computeOverallRatio(
        outstanding: BigDecimal,
        collateralMv: BigDecimal,
        activeSummaries: List<PledgeLoanStatusSummary>,
    ): BigDecimal? = when {
        outstanding.signum() <= 0 -> null
        collateralMv.signum() > 0 -> collateralMv.multiply(FinancialConstants.HUNDRED)
            .divide(outstanding, 2, RoundingMode.HALF_UP)
        activeSummaries.all { it.missingQuoteSymbols.isEmpty() } ->
            BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
        else -> null
    }

    private fun worstRisk(a: PledgeRiskLevel, b: PledgeRiskLevel): PledgeRiskLevel = when {
        a == PledgeRiskLevel.CALL || b == PledgeRiskLevel.CALL -> PledgeRiskLevel.CALL
        a == PledgeRiskLevel.WARNING || b == PledgeRiskLevel.WARNING -> PledgeRiskLevel.WARNING
        else -> PledgeRiskLevel.SAFE
    }

    private data class PledgeDataBundle(
        val accounts: List<tw.com.investlife.domain.model.Account>,
        val loans: List<tw.com.investlife.domain.model.PledgeLoan>,
        val collaterals: List<tw.com.investlife.domain.model.PledgeCollateral>,
        val events: List<tw.com.investlife.domain.model.PledgeLoanEvent>,
    )

    private data class MarketDataBundle(
        val quotes: List<tw.com.investlife.domain.model.StockQuote>,
        val splits: List<tw.com.investlife.domain.model.StockSplit>,
        val privacyMaskEnabled: Boolean,
    )

    companion object {
        internal fun isAlertSummary(summary: PledgeLoanStatusSummary): Boolean =
            summary.riskLevel != PledgeRiskLevel.SAFE ||
                (summary.daysToMaturity != null && summary.daysToMaturity <= 7L)
    }
}
