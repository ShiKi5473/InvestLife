package tw.com.investlife.ui.recurring

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanStatus
import tw.com.investlife.domain.model.RecurringExecutionMode
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CreditLoanRepository
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.usecase.DueScheduleInstance
import tw.com.investlife.domain.usecase.LiabilityMath
import tw.com.investlife.domain.usecase.RecurringScheduleCalculator
import tw.com.investlife.domain.usecase.RecurringScheduleProcessor
import tw.com.investlife.domain.usecase.StockSymbolClassifier
import tw.com.investlife.ui.account.detail.StockSuggestionUiModel
import tw.com.investlife.ui.navigation.AppDestination
import tw.com.investlife.util.launchCatching
import tw.com.investlife.util.toUserMessage
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import javax.inject.Inject

@Immutable
data class RecurringScheduleCardUiModel(
    val schedule: RecurringSchedule,
    val targetTitle: String,
    val targetSubtitle: String,
    val recentOccurrences: List<RecurringOccurrence>,
    /** 停用或已超過結束日期時為 null */
    val nextOccurrence: DueScheduleInstance?,
    /** 自動買進的排程今天會執行；收盤價公布後才下單 */
    val runsAfterCloseToday: Boolean,
    val isLoanRepaid: Boolean,
    val pendingCount: Int,
    val monthlyDays: List<Int>,
    val weeklyDays: List<DayOfWeek>,
)

@Immutable
data class RecurringScheduleUiState(
    val isLoading: Boolean = true,
    val initialFilterType: RecurringScheduleType? = null,
    val initialTargetId: Long = -1L,
    val schedules: List<RecurringScheduleCardUiModel> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val creditLoans: List<CreditLoan> = emptyList(),
    val stockDirectory: List<StockSuggestionUiModel> = emptyList(),
    val errorMessage: String? = null,
)

@HiltViewModel
class RecurringScheduleViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val recurringScheduleRepository: RecurringScheduleRepository,
    accountRepository: AccountRepository,
    private val creditLoanRepository: CreditLoanRepository,
    stockQuoteRepository: StockQuoteRepository,
    marketBundleRepository: MarketBundleRepository,
    private val scheduleCalculator: RecurringScheduleCalculator,
    private val recurringScheduleProcessor: RecurringScheduleProcessor,
) : ViewModel() {

    private val routeArgs = savedStateHandle.toRoute<AppDestination.RecurringSchedules>()
    private val initialType = routeArgs.initialType?.let { raw ->
        RecurringScheduleType.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
    }
    private val errorState = MutableStateFlow<String?>(null)
    private var saveJob: Job? = null

    private val dataFlow = combine(
        recurringScheduleRepository.observeAllSchedules(),
        recurringScheduleRepository.observeAllOccurrences(),
        accountRepository.observeAccounts(),
        combine(creditLoanRepository.observeAllLoans(), creditLoanRepository.observeAllPayments(), ::Pair),
        stockQuoteRepository.observeAllQuotes(),
    ) { schedules, occurrences, accounts, (loans, payments), quotes ->
        DataBundle(
            schedules = schedules,
            occurrences = occurrences,
            accounts = accounts,
            loans = loans,
            repaidLoanIds = loans
                .filter {
                    it.status == CreditLoanStatus.CLOSED ||
                        LiabilityMath.creditLoanOutstanding(listOf(it), payments).signum() <= 0
                }
                .map { it.id }
                .toSet(),
            quotes = quotes,
        )
    }

    val uiState: StateFlow<RecurringScheduleUiState> = combine(
        dataFlow,
        marketBundleRepository.observeTradingCalendar(),
        errorState,
    ) { bundle, calendar, errorMsg ->
        val today = LocalDate.now(TAIPEI_ZONE)
        val accountsById = bundle.accounts.associateBy { it.id }
        val loansById = bundle.loans.associateBy { it.id }
        val quotesBySymbol = bundle.quotes.associateBy { it.symbol.trim().uppercase() }
        val occurrencesBySchedule = bundle.occurrences.groupBy { it.scheduleId }

        val cards = bundle.schedules
            .sortedWith(
                compareByDescending<RecurringSchedule> { it.isEnabled }
                    .thenBy { it.scheduleType }
                    .thenBy { it.id },
            )
            .map { schedule ->
                val (title, subtitle) = when (schedule.scheduleType) {
                    RecurringScheduleType.CREDIT_LOAN_REPAYMENT -> {
                        val loan = loansById[schedule.targetId]
                        val titleText = loan?.let { "${it.name}（${it.bank}）" } ?: "#${schedule.targetId}"
                        val depositName = loan?.depositAccountId?.let { accountsById[it]?.name }
                        val sub = depositName ?: ""
                        titleText to sub
                    }
                    RecurringScheduleType.STOCK_DCA -> {
                        val account = accountsById[schedule.targetId]
                        val symbol = schedule.stockSymbol?.trim()?.uppercase().orEmpty()
                        val stockName = quotesBySymbol[symbol]?.name
                            ?: TwStockCatalog.seeds.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }?.name
                            ?: ""
                        val titleText = buildString {
                            append(symbol)
                            if (stockName.isNotBlank()) {
                                append(" ")
                                append(stockName)
                            }
                        }.ifBlank { "#${schedule.targetId}" }
                        val sub = account?.name.orEmpty()
                        titleText to sub
                    }
                }
                val occurrences = occurrencesBySchedule[schedule.id].orEmpty()
                val pending = occurrences.filter { it.status == RecurringOccurrenceStatus.PENDING }
                val isAutoBuy = schedule.scheduleType == RecurringScheduleType.STOCK_DCA &&
                    schedule.executionMode == RecurringExecutionMode.AUTO_EXECUTE
                val isLoanRepaid = schedule.scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT &&
                    schedule.targetId in bundle.repaidLoanIds
                // 開啟 App 時就會建立當日的待執行紀錄，但要到收盤後才買進
                val awaitingClose = pending
                    .filter { isAutoBuy && !it.scheduledFor.isBefore(today) }
                    .minByOrNull { it.scheduledFor }
                val next = when {
                    !schedule.isEnabled || isLoanRepaid -> null
                    awaitingClose != null -> DueScheduleInstance(
                        dueDate = awaitingClose.dueDate,
                        scheduledFor = awaitingClose.scheduledFor,
                        calendarConfirmed = awaitingClose.calendarConfirmed,
                    )
                    else -> scheduleCalculator.nextOccurrence(schedule, today, calendar)
                }
                RecurringScheduleCardUiModel(
                    schedule = schedule,
                    targetTitle = title,
                    targetSubtitle = subtitle,
                    recentOccurrences = occurrences
                        .sortedWith(compareByDescending<RecurringOccurrence> { it.scheduledFor }.thenByDescending { it.dueDate })
                        .take(RECENT_OCCURRENCE_COUNT),
                    nextOccurrence = next,
                    runsAfterCloseToday = isAutoBuy && next?.scheduledFor == today,
                    isLoanRepaid = isLoanRepaid,
                    pendingCount = pending.size,
                    monthlyDays = scheduleCalculator.parseMonthlyDays(schedule.daysSpec),
                    weeklyDays = scheduleCalculator.parseWeeklyDays(schedule.daysSpec).sorted(),
                )
            }

        RecurringScheduleUiState(
            isLoading = false,
            initialFilterType = initialType,
            initialTargetId = routeArgs.initialTargetId,
            schedules = cards,
            accounts = bundle.accounts,
            creditLoans = bundle.loans,
            stockDirectory = buildStockDirectory(quotesBySymbol),
            errorMessage = errorMsg,
        )
    }.flowOn(Dispatchers.Default)
        .catch { e ->
            if (e is CancellationException) throw e
            emit(
                RecurringScheduleUiState(
                    isLoading = false,
                    initialFilterType = initialType,
                    initialTargetId = routeArgs.initialTargetId,
                    errorMessage = e.toUserMessage("載入定期排程失敗"),
                ),
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = RecurringScheduleUiState(
                isLoading = true,
                initialFilterType = initialType,
                initialTargetId = routeArgs.initialTargetId,
            ),
        )

    fun saveSchedule(
        schedule: RecurringSchedule,
        onSuccess: () -> Unit = {},
    ) {
        // 儲存期間再按一次不可重複建立
        if (saveJob?.isActive == true) return
        saveJob = launchCatching {
            validateSchedule(schedule)
            val normalized = if (schedule.scheduleType == RecurringScheduleType.STOCK_DCA) {
                schedule.copy(
                    stockSymbol = schedule.stockSymbol?.trim()?.uppercase(),
                    fundSource = CreditLoanFundSource.ACCOUNT_CASH,
                    note = schedule.note.trim(),
                )
            } else {
                schedule.copy(
                    stockSymbol = null,
                    amount = null,
                    shares = null,
                    note = schedule.note.trim(),
                )
            }
            recurringScheduleProcessor.saveSchedule(normalized)
            // 已經存檔就要關閉表單；補處理失敗時若留在表單，再按一次儲存會多建一筆排程
            onSuccess()
            if (normalized.isEnabled) processDueInBackground()
        }
    }

    fun toggleEnabled(scheduleId: Long, isEnabled: Boolean) {
        launchCatching {
            recurringScheduleProcessor.setScheduleEnabled(scheduleId, isEnabled)
            if (isEnabled) processDueInBackground()
        }
    }

    private fun processDueInBackground() {
        viewModelScope.launchCatching(
            onError = { e -> errorState.value = "排程已儲存，但到期的項目沒有處理完成：${e.toUserMessage("請稍後再試")}" },
        ) {
            // 存檔後立刻返回上一頁也要處理完，否則到期的還款要等下次開啟 App 才會記帳
            withContext(NonCancellable) { recurringScheduleProcessor.processDue(isPostClose = false) }
        }
    }

    fun deleteSchedule(scheduleId: Long) {
        launchCatching {
            recurringScheduleRepository.deleteScheduleById(scheduleId)
        }
    }

    fun clearError() {
        errorState.value = null
    }

    private suspend fun validateSchedule(schedule: RecurringSchedule) {
        require(schedule.targetId > 0L) { "請選擇目標信貸或證券帳戶" }
        require(scheduleCalculator.isValidDaysSpec(schedule.frequencyType, schedule.daysSpec)) {
            when (schedule.frequencyType) {
                RecurringFrequencyType.MONTHLY_DAYS -> "請輸入 1 到 31 之間的每月扣款日"
                RecurringFrequencyType.WEEKLY_DAYS -> "請至少選擇一個星期執行日"
            }
        }
        val endDate = schedule.endDate
        if (endDate != null) {
            require(!endDate.isBefore(schedule.startDate)) { "結束日期不可早於開始日期" }
        }
        when (schedule.scheduleType) {
            RecurringScheduleType.CREDIT_LOAN_REPAYMENT -> {
                val loan = uiState.value.creditLoans.firstOrNull { it.id == schedule.targetId }
                    ?: requireNotNull(creditLoanRepository.getLoanById(schedule.targetId)) { "找不到目標信貸" }
                if (schedule.fundSource == CreditLoanFundSource.ACCOUNT_CASH) {
                    require(loan.depositAccountId != null) { "未指定撥入帳戶的信貸僅能使用外部資金還款" }
                }
            }
            RecurringScheduleType.STOCK_DCA -> {
                val symbol = schedule.stockSymbol?.trim().orEmpty()
                require(symbol.isNotBlank()) { "請輸入股票或 ETF 代碼" }
                val amount = schedule.amount
                val shares = schedule.shares
                val validAmount = amount != null && amount > BigDecimal.ZERO && shares == null
                val validShares = shares != null && shares > BigDecimal.ZERO &&
                    shares.stripTrailingZeros().scale() <= 0 && amount == null
                require(validAmount || validShares) { "請填寫有效的每期金額或整數股數" }
            }
        }
    }

    private fun buildStockDirectory(
        quotesBySymbol: Map<String, StockQuote>,
    ): List<StockSuggestionUiModel> {
        val map = LinkedHashMap<String, StockSuggestionUiModel>()
        for (seed in TwStockCatalog.seeds) {
            val sym = seed.symbol.trim().uppercase()
            val quote = quotesBySymbol[sym]
            map[sym] = StockSuggestionUiModel(
                symbol = sym,
                name = quote?.name?.takeIf { it.isNotBlank() } ?: seed.name,
                marketLabel = marketToLabel(quote?.market ?: seed.market),
                isEtf = StockSymbolClassifier.isEtf(sym),
                lastPrice = quote?.lastPrice?.takeIf { it > BigDecimal.ZERO },
                changeAmount = quote?.changeAmount ?: BigDecimal.ZERO,
                changePercent = quote?.changePercent ?: BigDecimal.ZERO,
            )
        }
        for (quote in quotesBySymbol.values) {
            val sym = quote.symbol.trim().uppercase()
            if (sym.isEmpty() || sym in map) continue
            map[sym] = StockSuggestionUiModel(
                symbol = sym,
                name = quote.name.ifBlank { sym },
                marketLabel = marketToLabel(quote.market),
                isEtf = StockSymbolClassifier.isEtf(sym),
                lastPrice = quote.lastPrice.takeIf { it > BigDecimal.ZERO },
                changeAmount = quote.changeAmount,
                changePercent = quote.changePercent,
            )
        }
        return map.values.sortedBy { it.symbol }
    }

    private fun marketToLabel(market: String): String = when (market.trim().uppercase()) {
        "TSE", "TWSE" -> "上市"
        "OTC", "TPEX" -> "上櫃"
        else -> ""
    }

    private fun launchCatching(block: suspend () -> Unit): Job = viewModelScope.launchCatching(
        onError = { e -> errorState.value = e.toUserMessage("操作失敗，請稍後再試") },
    ) {
        block()
    }

    private data class DataBundle(
        val schedules: List<RecurringSchedule>,
        val occurrences: List<RecurringOccurrence>,
        val accounts: List<Account>,
        val loans: List<CreditLoan>,
        val repaidLoanIds: Set<Long>,
        val quotes: List<StockQuote>,
    )

    private companion object {
        const val RECENT_OCCURRENCE_COUNT = 5
    }
}
