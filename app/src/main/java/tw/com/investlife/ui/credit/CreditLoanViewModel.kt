package tw.com.investlife.ui.credit

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.CreditLoanStatus
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CreditLoanRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotRebuildScheduler
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.CreditLoanScheduleCalculator
import tw.com.investlife.domain.usecase.CreditLoanSchedulePeriod
import tw.com.investlife.domain.usecase.DeleteCreditLoanUseCase
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.domain.usecase.PrepaymentSimulation
import tw.com.investlife.domain.usecase.RecurringScheduleProcessor
import tw.com.investlife.util.launchCatching
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject

@Immutable
data class CreditLoanCardUiModel(
    val loan: CreditLoan,
    val rateTiers: List<CreditLoanRateTier>,
    val payments: List<CreditLoanPayment>,
    val schedule: List<CreditLoanSchedulePeriod>,
    val outstandingPrincipal: BigDecimal,
    val currentAnnualRatePercent: BigDecimal,
    val depositAccountName: String?,
    val nextPeriod: CreditLoanSchedulePeriod?,
    /** 依實際還款推算、從下一期到還清的各期應繳金額；已結清時為空 */
    val remaining: List<CreditLoanSchedulePeriod>,
    val today: LocalDate,
)

@Immutable
data class CreditLoanUiState(
    val isLoading: Boolean = true,
    val isPrivacyMode: Boolean = false,
    val loans: List<CreditLoanCardUiModel> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val totalOutstanding: BigDecimal = BigDecimal.ZERO,
    val errorMessage: String? = null,
)

@HiltViewModel
class CreditLoanViewModel @Inject constructor(
    private val creditLoanRepository: CreditLoanRepository,
    private val accountRepository: AccountRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val scheduleCalculator: CreditLoanScheduleCalculator,
    private val transactionRunner: DatabaseTransactionRunner,
    private val snapshotInvalidator: SnapshotInvalidator,
    private val snapshotRebuildScheduler: SnapshotRebuildScheduler,
    private val recurringScheduleRepository: RecurringScheduleRepository,
    private val deleteCreditLoanUseCase: DeleteCreditLoanUseCase,
) : ViewModel() {

    private val errorState = MutableStateFlow<String?>(null)

    /** 儲存完成前再按一次不可重複寫入 */
    private var saveJob: Job? = null

    private val dataFlow = combine(
        creditLoanRepository.observeAllLoans(),
        creditLoanRepository.observeAllRateTiers(),
        creditLoanRepository.observeAllPayments(),
        accountRepository.observeAccounts(),
        userPreferencesRepository.preferencesFlow,
    ) { loans, tiers, payments, accounts, prefs ->
        DataSnapshot(loans, tiers, payments, accounts, prefs.privacyMaskEnabled)
    }

    val uiState: StateFlow<CreditLoanUiState> = combine(
        dataFlow,
        errorState,
    ) { data, err ->
        val today = LocalDate.now(RecurringScheduleProcessor.TAIPEI_ZONE)
        val accountMap = data.accounts.associateBy { it.id }
        val tiersByLoan = data.tiers.groupBy { it.loanId }
        val paymentsByLoan = data.payments.groupBy { it.loanId }

        val cards = data.loans.map { loan ->
            val loanTiers = tiersByLoan[loan.id].orEmpty().sortedBy { it.fromPeriod }
            val loanPayments = paymentsByLoan[loan.id].orEmpty()
                .sortedWith(compareByDescending<CreditLoanPayment> { it.paidDate }.thenByDescending { it.id })
            val schedule = scheduleCalculator.generateSchedule(loan, loanTiers)
            val outstanding = LiabilityMath.creditLoanOutstanding(
                loans = listOf(loan),
                payments = loanPayments,
                asOfDate = today,
            )
            val activeApr = scheduleCalculator.activeAnnualRate(loan, loanTiers, today)
            val nextPeriod = scheduleCalculator.nextPayablePeriod(loan, schedule, loanPayments)

            CreditLoanCardUiModel(
                loan = loan,
                rateTiers = loanTiers,
                payments = loanPayments,
                schedule = schedule,
                outstandingPrincipal = outstanding,
                currentAnnualRatePercent = activeApr.multiply(FinancialConstants.HUNDRED),
                depositAccountName = loan.depositAccountId?.let { accountMap[it]?.name },
                nextPeriod = nextPeriod,
                remaining = if (loan.status == CreditLoanStatus.CLOSED) {
                    emptyList()
                } else {
                    scheduleCalculator.remainingSchedule(loan, schedule, loanPayments)
                },
                today = today,
            )
        }

        CreditLoanUiState(
            isLoading = false,
            isPrivacyMode = data.isPrivacyMode,
            loans = cards,
            accounts = data.accounts,
            totalOutstanding = cards.fold(BigDecimal.ZERO) { acc, card -> acc.add(card.outstandingPrincipal) },
            errorMessage = err,
        )
    }.flowOn(Dispatchers.Default)
        .catch { e ->
            if (e is CancellationException) throw e
            emit(CreditLoanUiState(isLoading = false, errorMessage = e.message))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = CreditLoanUiState(),
        )

    fun saveLoan(
        loan: CreditLoan,
        tiers: List<CreditLoanRateTier>,
        onSuccess: () -> Unit = {},
    ) {
        if (saveJob?.isActive == true) return
        saveJob = viewModelScope.launchCatching(onError = { errorState.value = it.message }) {
            require(loan.name.isNotBlank()) { "請輸入貸款名稱" }
            require(loan.bank.isNotBlank()) { "請輸入銀行名稱" }
            require(loan.principal.signum() > 0) { "核貸本金必須大於 0" }
            require(loan.originationFee.signum() >= 0) { "開辦費不可為負數" }
            require(loan.termMonths >= 1) { "總期數必須至少 1 期" }
            require(loan.paymentDay in 1..31) { "每月繳款日須介於 1 到 31" }
            require(loan.gracePeriodMonths >= 0 && loan.gracePeriodMonths < loan.termMonths) {
                "寬限期須小於總期數且不可為負數"
            }
            val normalizedTiers = tiers.sortedBy { it.fromPeriod }
            require(normalizedTiers.isNotEmpty() && normalizedTiers.first().fromPeriod == 1) {
                "第一段利率的起始期數必須為第 1 期"
            }
            require(normalizedTiers.map { it.fromPeriod }.distinct().size == normalizedTiers.size) {
                "利率分段起始期數不可重複"
            }
            require(
                normalizedTiers.all {
                    it.fromPeriod in 1..loan.termMonths && it.annualRate.signum() >= 0
                },
            ) {
                "利率分段期數須介於 1 至總期數之間，且年利率不可為負數"
            }

            val existing = if (loan.id > 0L) creditLoanRepository.getLoanById(loan.id) else null
            val existingPayments = if (loan.id > 0L) {
                creditLoanRepository.getPaymentsByLoan(loan.id)
            } else {
                emptyList()
            }
            if (loan.depositAccountId == null && existingPayments.any { it.fundSource == CreditLoanFundSource.ACCOUNT_CASH }) {
                throw IllegalArgumentException("此貸款已有帳戶現金還款紀錄，無法取消指定撥入帳戶")
            }
            if (loan.id > 0L && loan.depositAccountId == null) {
                val hasAccountCashSchedule = recurringScheduleRepository.getAllSchedules().any {
                    it.scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT &&
                        it.targetId == loan.id &&
                        it.fundSource == CreditLoanFundSource.ACCOUNT_CASH
                }
                require(!hasAccountCashSchedule) {
                    "此貸款有從帳戶扣款的定期還款排程，請先將排程改為外部資金，再取消指定撥入帳戶"
                }
            }

            transactionRunner {
                creditLoanRepository.saveLoanWithTiers(loan, normalizedTiers)
            }

            if (loan.depositAccountId != null || existing?.depositAccountId != null) {
                val earliest = listOfNotNull(
                    existing?.startDate,
                    loan.startDate,
                    existingPayments.minOfOrNull { it.paidDate },
                ).minOrNull() ?: loan.startDate
                snapshotInvalidator.markDirty(earliest)
                snapshotRebuildScheduler.scheduleDebounced()
            }
            onSuccess()

            // 原撥入帳戶刪除時還款會改列外部資金；改指定新帳戶後，撥款會計入該帳戶但這些還款不會扣款
            val externalPaymentCount = existingPayments.count { it.fundSource == CreditLoanFundSource.EXTERNAL_FUNDS }
            if (existing != null && existing.depositAccountId == null && loan.depositAccountId != null && externalPaymentCount > 0) {
                errorState.value = "已指定撥入帳戶。先前 $externalPaymentCount 筆外部資金還款不會從該帳戶扣除，若當時由帳戶扣款，請逐筆修改資金來源"
            }
        }
    }

    fun deleteLoan(loanId: Long) {
        viewModelScope.launchCatching(onError = { errorState.value = it.message }) {
            val existing = creditLoanRepository.getLoanById(loanId) ?: return@launchCatching
            deleteCreditLoanUseCase(loanId)
            if (existing.depositAccountId != null) {
                snapshotInvalidator.markDirty(existing.startDate)
                snapshotRebuildScheduler.scheduleDebounced()
            }
        }
    }

    fun savePayment(
        payment: CreditLoanPayment,
        onSuccess: () -> Unit = {},
    ) {
        if (saveJob?.isActive == true) return
        saveJob = viewModelScope.launchCatching(onError = { errorState.value = it.message }) {
            val loan = creditLoanRepository.getLoanById(payment.loanId)
                ?: throw IllegalArgumentException("找不到對應的信用貸款")
            require(payment.principal.signum() >= 0) { "還款本金不可為負數" }
            require(payment.interest.signum() >= 0) { "利息不可為負數" }
            require(payment.penalty.signum() >= 0) { "違約金不可為負數" }
            require(payment.fee.signum() >= 0) { "費用不可為負數" }
            require(payment.periodNo == null || payment.periodNo in 1..loan.termMonths) {
                "期數必須介於 1 至 ${loan.termMonths} 期"
            }
            require(payment.fundSource != CreditLoanFundSource.ACCOUNT_CASH || loan.depositAccountId != null) {
                "未指定撥入帳戶的信貸僅能以「外部資金」還款"
            }

            val previousPayment = if (payment.id > 0L) creditLoanRepository.getPaymentById(payment.id) else null
            transactionRunner {
                creditLoanRepository.upsertPayment(payment)
            }

            if (loan.depositAccountId != null) {
                val dirtyDate = listOfNotNull(previousPayment?.paidDate, payment.paidDate).minOrNull()
                    ?: payment.paidDate
                snapshotInvalidator.markDirty(dirtyDate)
                snapshotRebuildScheduler.scheduleDebounced()
            }
            onSuccess()
        }
    }

    fun deletePayment(paymentId: Long) {
        viewModelScope.launchCatching(onError = { errorState.value = it.message }) {
            val payment = creditLoanRepository.getPaymentById(paymentId) ?: return@launchCatching
            val loan = creditLoanRepository.getLoanById(payment.loanId)
            transactionRunner {
                creditLoanRepository.deletePaymentById(paymentId)
            }
            if (loan?.depositAccountId != null) {
                snapshotInvalidator.markDirty(payment.paidDate)
                snapshotRebuildScheduler.scheduleDebounced()
            }
        }
    }

    fun simulatePrepayment(card: CreditLoanCardUiModel, amount: BigDecimal): PrepaymentSimulation? =
        scheduleCalculator.simulatePrepayment(card.loan, card.schedule, card.payments, amount, card.today)

    fun clearError() {
        errorState.value = null
    }

    private data class DataSnapshot(
        val loans: List<CreditLoan>,
        val tiers: List<CreditLoanRateTier>,
        val payments: List<CreditLoanPayment>,
        val accounts: List<Account>,
        val isPrivacyMode: Boolean,
    )
}
