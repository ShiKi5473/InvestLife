package tw.com.investlife.ui.recurring

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CreditLoanRepository
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.usecase.DueScheduleInstance
import tw.com.investlife.domain.usecase.RecurringScheduleCalculator
import tw.com.investlife.domain.usecase.RecurringScheduleProcessor
import tw.com.investlife.domain.usecase.StockSymbolClassifier
import tw.com.investlife.ui.account.detail.StockSuggestionUiModel
import tw.com.investlife.ui.navigation.AppDestination
import tw.com.investlife.util.launchCatching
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

    private val dataFlow = combine(
        recurringScheduleRepository.observeAllSchedules(),
        recurringScheduleRepository.observeAllOccurrences(),
        accountRepository.observeAccounts(),
        creditLoanRepository.observeAllLoans(),
        stockQuoteRepository.observeAllQuotes(),
    ) { schedules, occurrences, accounts, loans, quotes ->
        DataBundle(
            schedules = schedules,
            occurrences = occurrences,
            accounts = accounts,
            loans = loans,
            quotes = quotes,
        )
    }

    val uiState: StateFlow<RecurringScheduleUiState> = combine(
        dataFlow,
        marketBundleRepository.observeTradingCalendar(),
        errorState,
    ) { bundle, calendar, errorMsg ->
        val today = LocalDate.now(RecurringScheduleProcessor.TAIPEI_ZONE)
        val accountsById = bundle.accounts.associateBy { it.id }
        val loansById = bundle.loans.associateBy { it.id }
        val quotesBySymbol = bundle.quotes.associateBy { it.symbol.trim().uppercase() }
        val occurrencesBySchedule = bundle.occurrences
            .groupBy { it.scheduleId }
            .mapValues { (_, list) ->
                list.sortedWith(compareByDescending<RecurringOccurrence> { it.scheduledFor }.thenByDescending { it.dueDate })
                    .take(5)
            }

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
                RecurringScheduleCardUiModel(
                    schedule = schedule,
                    targetTitle = title,
                    targetSubtitle = subtitle,
                    recentOccurrences = occurrencesBySchedule[schedule.id].orEmpty(),
                    nextOccurrence = if (schedule.isEnabled) {
                        scheduleCalculator.nextOccurrence(schedule, today, calendar)
                    } else {
                        null
                    },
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
                    errorMessage = e.message ?: "載入定期排程失敗",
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
        launchCatching {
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
            recurringScheduleRepository.upsertSchedule(normalized)
            if (normalized.isEnabled) {
                recurringScheduleProcessor.processDue(isPostClose = false)
            }
            onSuccess()
        }
    }

    fun toggleEnabled(scheduleId: Long, isEnabled: Boolean) {
        launchCatching {
            recurringScheduleRepository.setScheduleEnabled(scheduleId, isEnabled)
            if (isEnabled) {
                recurringScheduleProcessor.processDue(isPostClose = false)
            }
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

    private fun launchCatching(block: suspend () -> Unit) {
        viewModelScope.launchCatching(
            onError = { e -> errorState.value = e.message ?: "操作失敗，請稍後再試" },
        ) {
            block()
        }
    }

    private data class DataBundle(
        val schedules: List<RecurringSchedule>,
        val occurrences: List<RecurringOccurrence>,
        val accounts: List<Account>,
        val loans: List<CreditLoan>,
        val quotes: List<StockQuote>,
    )
}
