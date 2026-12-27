package tw.com.investlife

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.Ledger
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.ThemeMode
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.DailySnapshotRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.LedgerRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TradeLotMatchRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.AccountLedgerData
import java.math.BigDecimal
import java.time.LocalDate

/** 建立批次的現股買進交易 */
fun openingTransaction(lot: InventoryLot): Transaction = Transaction(
    id = lot.buyTxId,
    accountId = lot.accountId,
    stockSymbol = lot.stockSymbol,
    stockName = lot.stockSymbol,
    tradeType = TradeType.BUY_CASH,
    shares = lot.originalShares,
    price = lot.unitCost,
    fee = BigDecimal.ZERO,
    tax = BigDecimal.ZERO,
    netAmount = lot.originalShares.multiply(lot.unitCost),
    date = lot.buyDate,
)

class InMemoryLedgerStore {
    val accounts = linkedMapOf<Long, Account>()
    val cashFlows = linkedMapOf<Long, CashFlow>()
    val transactions = linkedMapOf<Long, Transaction>()
    val lots = linkedMapOf<Long, InventoryLot>()
    val matches = linkedMapOf<Long, TradeLotMatch>()
    val dividends = linkedMapOf<Long, Dividend>()
    val splits = linkedMapOf<Long, StockSplit>()
    val snapshots = linkedMapOf<Pair<LocalDate, Long>, DailySnapshot>()
    val pledgeLoans = linkedMapOf<Long, PledgeLoan>()
    val pledgeCollaterals = linkedMapOf<Long, PledgeCollateral>()
    val pledgeEvents = linkedMapOf<Long, PledgeLoanEvent>()

    var nextAccountId = 1L
    var nextCashFlowId = 1L
    var nextTxId = 1L
    var nextLotId = 1L
    var nextMatchId = 1L
    var nextDividendId = 1L
    var nextSplitId = 1L
    var nextPledgeLoanId = 1L
    var nextPledgeCollateralId = 1L
    var nextPledgeEventId = 1L

    private val mutableChanges = MutableStateFlow(0)
    private var openTransactions = 0

    val isInTransaction: Boolean get() = openTransactions > 0

    /** 與資料庫相同：交易途中的變動，等整筆交易完成才通知一次 */
    val changes: Flow<Int> = mutableChanges

    fun notifyChanged() {
        if (openTransactions == 0) mutableChanges.value++
    }

    suspend fun <T> inTransaction(block: suspend () -> T): T {
        openTransactions++
        return try {
            block()
        } finally {
            openTransactions--
            notifyChanged()
        }
    }

    /** 供 CalculateAccountMetricsUseCase.calculate 使用的帳戶資料；信貸不在這個 store 內。 */
    fun ledgerData(accountId: Long): AccountLedgerData = AccountLedgerData(
        cashFlows = cashFlows.values.filter { it.accountId == accountId },
        transactions = transactions.values.filter { it.accountId == accountId },
        openLots = lots.values.filter { it.accountId == accountId },
        dividends = dividends.values.filter { it.accountId == accountId },
        splits = splits.values.toList(),
        pledgeLoans = pledgeLoans.values.filter { it.accountId == accountId },
        pledgeEvents = pledgeEvents.values.toList(),
    )

    fun snapshot(): StoreSnapshot = StoreSnapshot(
        accounts = LinkedHashMap(accounts),
        cashFlows = LinkedHashMap(cashFlows),
        transactions = LinkedHashMap(transactions),
        lots = LinkedHashMap(lots),
        matches = LinkedHashMap(matches),
        dividends = LinkedHashMap(dividends),
        splits = LinkedHashMap(splits),
        snapshots = LinkedHashMap(snapshots),
        pledgeLoans = LinkedHashMap(pledgeLoans),
        pledgeCollaterals = LinkedHashMap(pledgeCollaterals),
        pledgeEvents = LinkedHashMap(pledgeEvents),
        nextAccountId = nextAccountId,
        nextCashFlowId = nextCashFlowId,
        nextTxId = nextTxId,
        nextLotId = nextLotId,
        nextMatchId = nextMatchId,
        nextDividendId = nextDividendId,
        nextSplitId = nextSplitId,
        nextPledgeLoanId = nextPledgeLoanId,
        nextPledgeCollateralId = nextPledgeCollateralId,
        nextPledgeEventId = nextPledgeEventId,
    )

    fun restore(snap: StoreSnapshot) {
        accounts.clear(); accounts.putAll(snap.accounts)
        cashFlows.clear(); cashFlows.putAll(snap.cashFlows)
        transactions.clear(); transactions.putAll(snap.transactions)
        lots.clear(); lots.putAll(snap.lots)
        matches.clear(); matches.putAll(snap.matches)
        dividends.clear(); dividends.putAll(snap.dividends)
        splits.clear(); splits.putAll(snap.splits)
        snapshots.clear(); snapshots.putAll(snap.snapshots)
        pledgeLoans.clear(); pledgeLoans.putAll(snap.pledgeLoans)
        pledgeCollaterals.clear(); pledgeCollaterals.putAll(snap.pledgeCollaterals)
        pledgeEvents.clear(); pledgeEvents.putAll(snap.pledgeEvents)
        nextAccountId = snap.nextAccountId
        nextCashFlowId = snap.nextCashFlowId
        nextTxId = snap.nextTxId
        nextLotId = snap.nextLotId
        nextMatchId = snap.nextMatchId
        nextDividendId = snap.nextDividendId
        nextSplitId = snap.nextSplitId
        nextPledgeLoanId = snap.nextPledgeLoanId
        nextPledgeCollateralId = snap.nextPledgeCollateralId
        nextPledgeEventId = snap.nextPledgeEventId
    }

    data class StoreSnapshot(
        val accounts: LinkedHashMap<Long, Account>,
        val cashFlows: LinkedHashMap<Long, CashFlow>,
        val transactions: LinkedHashMap<Long, Transaction>,
        val lots: LinkedHashMap<Long, InventoryLot>,
        val matches: LinkedHashMap<Long, TradeLotMatch>,
        val dividends: LinkedHashMap<Long, Dividend>,
        val splits: LinkedHashMap<Long, StockSplit>,
        val snapshots: LinkedHashMap<Pair<LocalDate, Long>, DailySnapshot>,
        val pledgeLoans: LinkedHashMap<Long, PledgeLoan>,
        val pledgeCollaterals: LinkedHashMap<Long, PledgeCollateral>,
        val pledgeEvents: LinkedHashMap<Long, PledgeLoanEvent>,
        val nextAccountId: Long,
        val nextCashFlowId: Long,
        val nextTxId: Long,
        val nextLotId: Long,
        val nextMatchId: Long,
        val nextDividendId: Long,
        val nextSplitId: Long,
        val nextPledgeLoanId: Long,
        val nextPledgeCollateralId: Long,
        val nextPledgeEventId: Long,
    )
}

class FakeDatabaseTransactionRunner(
    private val store: InMemoryLedgerStore,
) : DatabaseTransactionRunner {
    override suspend operator fun <T> invoke(block: suspend () -> T): T {
        val snap = store.snapshot()
        return store.inTransaction {
            try {
                block()
            } catch (t: Throwable) {
                store.restore(snap)
                throw t
            }
        }
    }
}

/** 排序與 LedgerDao 相同 */
class FakeLedgerRepository(
    private val store: InMemoryLedgerStore,
    private val creditLoanRepository: FakeCreditLoanRepository = FakeCreditLoanRepository(),
    private val recurringScheduleRepository: FakeRecurringScheduleRepository = FakeRecurringScheduleRepository(),
) : LedgerRepository {
    override fun observe(): Flow<Ledger> = combine(
        store.changes,
        combine(
            creditLoanRepository.observeAllLoans(),
            creditLoanRepository.observeAllRateTiers(),
            creditLoanRepository.observeAllPayments(),
            ::Triple,
        ),
        recurringScheduleRepository.observeAllSchedules(),
        recurringScheduleRepository.observePendingOccurrences(),
    ) { _, (creditLoans, creditRateTiers, creditPayments), schedules, pendingOccurrences ->
        Ledger(
            accounts = store.accounts.values.sortedWith(compareBy({ it.sortOrder }, { it.id })),
            cashFlows = store.cashFlows.values.sortedWith(compareBy({ it.date }, { it.id })),
            transactions = store.transactions.values.sortedWith(compareBy<Transaction>({ it.date }, { it.id }).reversed()),
            openLots = store.lots.values.filter { it.remainingShares > BigDecimal.ZERO }
                .sortedWith(compareBy({ it.buyDate }, { it.customSortOrder }, { it.id })),
            matches = store.matches.values.sortedWith(compareBy<TradeLotMatch>({ it.closeDate }, { it.id }).reversed()),
            dividends = store.dividends.values.sortedWith(compareBy<Dividend>({ it.payDate }, { it.id }).reversed()),
            splits = store.splits.values.sortedWith(compareBy({ it.effectiveDate }, { it.id })),
            pledgeLoans = store.pledgeLoans.values.sortedWith(compareBy<PledgeLoan>({ it.startDate }, { it.id }).reversed()),
            pledgeCollaterals = store.pledgeCollaterals.values
                .sortedWith(compareBy<PledgeCollateral>({ it.pledgedDate }, { it.id }).reversed()),
            pledgeEvents = store.pledgeEvents.values.sortedWith(compareBy<PledgeLoanEvent>({ it.date }, { it.id }).reversed()),
            creditLoans = creditLoans.sortedWith(compareBy<CreditLoan>({ it.startDate }, { it.id }).reversed()),
            creditRateTiers = creditRateTiers,
            creditPayments = creditPayments.sortedWith(compareBy<CreditLoanPayment>({ it.paidDate }, { it.id }).reversed()),
            recurringSchedules = schedules.sortedWith(compareBy<RecurringSchedule>({ it.isEnabled }, { it.id }).reversed()),
            pendingOccurrences = pendingOccurrences.sortedWith(compareBy({ it.scheduledFor }, { it.scheduleId })),
        )
    }
}

class FakeAccountRepository(private val store: InMemoryLedgerStore) : AccountRepository {
    private val flow = MutableStateFlow<List<Account>>(emptyList())

    override fun observeAccounts(): Flow<List<Account>> = flow

    override suspend fun getAccountById(accountId: Long): Account? = store.accounts[accountId]

    override suspend fun getAllAccounts(): List<Account> = store.accounts.values.toList()

    override suspend fun upsertAccount(account: Account): Long {
        val id = if (account.id == 0L) store.nextAccountId++ else account.id
        store.accounts[id] = account.copy(id = id)
        flow.value = store.accounts.values.toList()
        store.notifyChanged()
        return id
    }

    override suspend fun deleteAccountById(accountId: Long) {
        store.accounts.remove(accountId)
        flow.value = store.accounts.values.toList()
        store.notifyChanged()
    }
}

class FakeCashFlowRepository(private val store: InMemoryLedgerStore) : CashFlowRepository {
    private val flow = MutableStateFlow<List<CashFlow>>(emptyList())

    override fun observeAll(): Flow<List<CashFlow>> = flow

    override suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<CashFlow> =
        store.cashFlows.values
            .filter { it.accountId == accountId && !it.date.isAfter(upToDate) }
            .sortedBy { it.date }

    override suspend fun insert(cashFlow: CashFlow): Long {
        val id = if (cashFlow.id == 0L) store.nextCashFlowId++ else cashFlow.id
        store.cashFlows[id] = cashFlow.copy(id = id)
        flow.value = store.cashFlows.values.toList()
        store.notifyChanged()
        return id
    }

    override suspend fun updateGroupId(id: Long, groupId: Long) {
        store.cashFlows[id]?.let { store.cashFlows[id] = it.copy(groupId = groupId) }
        flow.value = store.cashFlows.values.toList()
        store.notifyChanged()
    }

    override suspend fun getEarliestDateInGroupOf(id: Long): LocalDate? {
        val target = store.cashFlows[id] ?: return null
        val gid = target.groupId
        return if (gid != null) {
            store.cashFlows.values.filter { it.groupId == gid }.minOfOrNull { it.date } ?: target.date
        } else {
            target.date
        }
    }

    override suspend fun deleteById(id: Long) {
        store.cashFlows.remove(id)
        flow.value = store.cashFlows.values.toList()
        store.notifyChanged()
    }

    override suspend fun deleteGroupOf(id: Long) {
        val gid = store.cashFlows[id]?.groupId
        if (gid != null) {
            store.cashFlows.entries.removeAll { it.value.groupId == gid }
        } else {
            store.cashFlows.remove(id)
        }
        flow.value = store.cashFlows.values.toList()
        store.notifyChanged()
    }
}

class FakeTransactionRepository(private val store: InMemoryLedgerStore) : TransactionRepository {
    private val flow = MutableStateFlow<List<Transaction>>(emptyList())

    override fun observeAll(): Flow<List<Transaction>> = flow

    override fun observeByAccount(accountId: Long): Flow<List<Transaction>> =
        flow.map { list -> list.filter { it.accountId == accountId } }

    override suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<Transaction> =
        store.transactions.values
            .filter { it.accountId == accountId && !it.date.isAfter(upToDate) }
            .sortedWith(compareBy<Transaction> { it.date }.thenBy { it.id })

    override suspend fun getByIds(ids: List<Long>): List<Transaction> =
        ids.mapNotNull { store.transactions[it] }

    override suspend fun getEarliestDateForSymbol(stockSymbol: String): LocalDate? {
        val norm = stockSymbol.trim().uppercase()
        return store.transactions.values
            .filter { it.stockSymbol.trim().uppercase() == norm }
            .minOfOrNull { it.date }
    }

    override suspend fun getEarliestDate(): LocalDate? =
        store.transactions.values.minOfOrNull { it.date }

    override suspend fun getSymbolsTradedAfter(afterDate: LocalDate): List<String> =
        store.transactions.values
            .filter { it.date.isAfter(afterDate) }
            .map { it.stockSymbol }
            .distinct()

    override suspend fun insert(transaction: Transaction): Long {
        val id = if (transaction.id == 0L) store.nextTxId++ else transaction.id
        store.transactions[id] = transaction.copy(id = id)
        flow.value = store.transactions.values.toList()
        store.notifyChanged()
        return id
    }

    override suspend fun updateAll(transactions: List<Transaction>) {
        transactions.forEach { tx ->
            require(tx.id in store.transactions) { "Transaction ${tx.id} does not exist" }
            store.transactions[tx.id] = tx
        }
        flow.value = store.transactions.values.toList()
        store.notifyChanged()
    }

    /** 與資料庫的外鍵相同：開倉批次與平倉配對會一起刪除 */
    override suspend fun deleteById(id: Long) {
        store.transactions.remove(id)
        store.lots.values.removeAll { it.buyTxId == id }
        store.matches.values.removeAll { it.closeTxId == id }
        flow.value = store.transactions.values.toList()
        store.notifyChanged()
    }
}

class FakeInventoryLotRepository(private val store: InMemoryLedgerStore) : InventoryLotRepository {
    private val flow = MutableStateFlow<List<InventoryLot>>(emptyList())

    override fun observeAllOpenLots(): Flow<List<InventoryLot>> =
        flow.map { list -> list.filter { it.remainingShares > BigDecimal.ZERO } }

    override suspend fun getAllLots(): List<InventoryLot> = store.lots.values
        .sortedWith(compareBy<InventoryLot> { it.buyDate }.thenBy { it.customSortOrder }.thenBy { it.id })

    override suspend fun getAllLotsForSymbol(
        accountId: Long,
        stockSymbol: String,
    ): List<InventoryLot> = store.lots.values
        .filter { it.accountId == accountId && it.stockSymbol == stockSymbol }
        .sortedWith(compareBy<InventoryLot> { it.buyDate }.thenBy { it.customSortOrder }.thenBy { it.id })

    override suspend fun getOpenLotsByAccount(
        accountId: Long,
        upToDate: LocalDate,
    ): List<InventoryLot> = store.lots.values
        .filter {
            it.accountId == accountId &&
                !it.buyDate.isAfter(upToDate) &&
                it.remainingShares > BigDecimal.ZERO
        }
        .sortedWith(compareBy<InventoryLot> { it.buyDate }.thenBy { it.customSortOrder }.thenBy { it.id })

    override suspend fun getOpenLotsForSymbol(
        accountId: Long,
        stockSymbol: String,
    ): List<InventoryLot> = store.lots.values
        .filter {
            it.accountId == accountId &&
                it.stockSymbol == stockSymbol &&
                it.remainingShares > BigDecimal.ZERO
        }
        .sortedWith(compareBy<InventoryLot> { it.buyDate }.thenBy { it.customSortOrder }.thenBy { it.id })

    override suspend fun getLotsByIds(ids: List<Long>): List<InventoryLot> =
        ids.mapNotNull { store.lots[it] }

    override suspend fun getLotByBuyTxId(buyTxId: Long): InventoryLot? =
        store.lots.values.firstOrNull { it.buyTxId == buyTxId }

    override suspend fun insert(lot: InventoryLot): Long {
        val id = if (lot.id == 0L) store.nextLotId++ else lot.id
        store.lots[id] = lot.copy(id = id)
        flow.value = store.lots.values.toList()
        store.notifyChanged()
        return id
    }

    override suspend fun updateLots(lots: List<InventoryLot>) {
        lots.forEach { store.lots[it.id] = it }
        flow.value = store.lots.values.toList()
        store.notifyChanged()
    }

    override suspend fun deleteByBuyTxId(buyTxId: Long) {
        store.lots.values.removeAll { it.buyTxId == buyTxId }
        flow.value = store.lots.values.toList()
        store.notifyChanged()
    }

    override suspend fun updateSymbolSortOrders(
        accountId: Long,
        symbolOrders: Map<String, Int>,
    ) {
        store.lots.entries.forEach { (id, lot) ->
            if (lot.accountId == accountId && lot.stockSymbol in symbolOrders) {
                store.lots[id] = lot.copy(customSortOrder = symbolOrders.getValue(lot.stockSymbol))
            }
        }
        flow.value = store.lots.values.toList()
        store.notifyChanged()
    }
}

class FakeTradeLotMatchRepository(private val store: InMemoryLedgerStore) : TradeLotMatchRepository {
    private val flow = MutableStateFlow<List<TradeLotMatch>>(emptyList())

    override fun observeAll(): Flow<List<TradeLotMatch>> = flow

    override suspend fun getByAccount(accountId: Long): List<TradeLotMatch> =
        store.matches.values.filter { it.accountId == accountId }

    override suspend fun insertAll(matches: List<TradeLotMatch>) {
        matches.forEach { match ->
            val id = if (match.id == 0L) store.nextMatchId++ else match.id
            store.matches[id] = match.copy(id = id)
        }
        flow.value = store.matches.values.toList()
        store.notifyChanged()
    }

    override suspend fun deleteByAccountAndSymbol(accountId: Long, stockSymbol: String) {
        val norm = stockSymbol.trim().uppercase()
        store.matches.values.removeAll {
            it.accountId == accountId && it.stockSymbol.trim().uppercase() == norm
        }
        flow.value = store.matches.values.toList()
        store.notifyChanged()
    }
}

class FakeDividendRepository(private val store: InMemoryLedgerStore) : DividendRepository {
    private val flow = MutableStateFlow<List<Dividend>>(emptyList())

    override fun observeAll(): Flow<List<Dividend>> = flow

    override fun observeByAccount(accountId: Long): Flow<List<Dividend>> =
        flow.map { list -> list.filter { it.accountId == accountId } }

    override suspend fun getById(id: Long): Dividend? = store.dividends[id]

    override suspend fun getByAccountUpToPayDate(
        accountId: Long,
        upToDate: LocalDate,
    ): List<Dividend> = store.dividends.values
        .filter { it.accountId == accountId && !it.payDate.isAfter(upToDate) }
        .sortedBy { it.payDate }

    override suspend fun upsert(dividend: Dividend): Long {
        val id = if (dividend.id == 0L) store.nextDividendId++ else dividend.id
        store.dividends[id] = dividend.copy(id = id)
        flow.value = store.dividends.values.toList()
        store.notifyChanged()
        return id
    }

    override suspend fun deleteById(id: Long) {
        store.dividends.remove(id)
        flow.value = store.dividends.values.toList()
        store.notifyChanged()
    }
}

class FakeStockSplitRepository(private val store: InMemoryLedgerStore) : StockSplitRepository {
    private val flow = MutableStateFlow<List<StockSplit>>(emptyList())

    override fun observeAllSplits(): Flow<List<StockSplit>> = flow

    override suspend fun getSplitsForSymbolUpTo(
        stockSymbol: String,
        upToDate: LocalDate,
    ): List<StockSplit> = store.splits.values
        .filter { it.stockSymbol == stockSymbol && !it.effectiveDate.isAfter(upToDate) }
        .sortedBy { it.effectiveDate }

    override suspend fun getAllSplitsUpTo(upToDate: LocalDate): List<StockSplit> =
        store.splits.values
            .filter { !it.effectiveDate.isAfter(upToDate) }
            .sortedBy { it.effectiveDate }

    override suspend fun getById(id: Long): StockSplit? = store.splits[id]

    override suspend fun upsert(split: StockSplit): Long {
        val id = if (split.id == 0L) store.nextSplitId++ else split.id
        store.splits[id] = split.copy(id = id)
        flow.value = store.splits.values.toList()
        store.notifyChanged()
        return id
    }

    override suspend fun deleteById(id: Long) {
        store.splits.remove(id)
        flow.value = store.splits.values.toList()
        store.notifyChanged()
    }
}

class FakeDailySnapshotRepository(private val store: InMemoryLedgerStore) : DailySnapshotRepository {
    private val flow = MutableStateFlow<List<DailySnapshot>>(emptyList())

    override fun observeAll(): Flow<List<DailySnapshot>> = flow

    override suspend fun upsert(snapshot: DailySnapshot) {
        store.snapshots[snapshot.date to snapshot.accountId] = snapshot
        flow.value = store.snapshots.values.toList()
    }

    override suspend fun upsertAll(snapshots: List<DailySnapshot>) {
        snapshots.forEach { store.snapshots[it.date to it.accountId] = it }
        flow.value = store.snapshots.values.toList()
    }

    override suspend fun getAll(): List<DailySnapshot> = store.snapshots.values.sortedBy { it.date }

    override suspend fun getLatestDate(): LocalDate? = store.snapshots.keys.maxOfOrNull { it.first }

    override suspend fun getDatesInRange(from: LocalDate, to: LocalDate): List<LocalDate> =
        store.snapshots.keys
            .map { it.first }
            .filter { !it.isBefore(from) && !it.isAfter(to) }
            .distinct()
            .sorted()

    override suspend fun deleteByAccountBefore(accountId: Long, beforeDate: LocalDate) {
        store.snapshots.entries.removeAll { it.key.second == accountId && it.key.first.isBefore(beforeDate) }
        flow.value = store.snapshots.values.toList()
    }

    override suspend fun replaceEstimated(snapshots: List<DailySnapshot>) {
        store.snapshots.entries.removeAll { it.value.isEstimated }
        snapshots.forEach { store.snapshots[it.date to it.accountId] = it.copy(isEstimated = true) }
        flow.value = store.snapshots.values.toList()
    }
}

class FakePledgeRepository(private val store: InMemoryLedgerStore) : PledgeRepository {
    private val loansFlow = MutableStateFlow<List<PledgeLoan>>(emptyList())
    private val collateralsFlow = MutableStateFlow<List<PledgeCollateral>>(emptyList())
    private val eventsFlow = MutableStateFlow<List<PledgeLoanEvent>>(emptyList())

    override fun observeAllLoans(): Flow<List<PledgeLoan>> = loansFlow

    override suspend fun getAllLoans(): List<PledgeLoan> = store.pledgeLoans.values.toList()

    override suspend fun getLoansByAccount(accountId: Long): List<PledgeLoan> =
        store.pledgeLoans.values.filter { it.accountId == accountId }

    override suspend fun getLoanById(id: Long): PledgeLoan? = store.pledgeLoans[id]

    override suspend fun upsertLoan(loan: PledgeLoan): Long {
        val id = if (loan.id == 0L) store.nextPledgeLoanId++ else loan.id
        store.pledgeLoans[id] = loan.copy(id = id)
        loansFlow.value = store.pledgeLoans.values.toList()
        store.notifyChanged()
        return id
    }

    override suspend fun deleteLoanById(id: Long) {
        store.pledgeLoans.remove(id)
        store.pledgeCollaterals.entries.removeAll { it.value.loanId == id }
        store.pledgeEvents.entries.removeAll { it.value.loanId == id }
        loansFlow.value = store.pledgeLoans.values.toList()
        store.notifyChanged()
        collateralsFlow.value = store.pledgeCollaterals.values.toList()
        store.notifyChanged()
        eventsFlow.value = store.pledgeEvents.values.toList()
        store.notifyChanged()
    }

    override fun observeAllCollaterals(): Flow<List<PledgeCollateral>> = collateralsFlow

    override suspend fun getAllCollaterals(): List<PledgeCollateral> = store.pledgeCollaterals.values.toList()

    override suspend fun getActiveAccountCollateralsForSymbol(
        accountId: Long,
        stockSymbol: String,
    ): List<PledgeCollateral> = store.pledgeCollaterals.values.filter {
        // 與 PledgeDao 一致：不過濾 releasedDate，由呼叫端依交易日判斷
        store.pledgeLoans[it.loanId]?.status == PledgeLoanStatus.ACTIVE &&
            it.source == PledgeCollateralSource.ACCOUNT_INVENTORY &&
            it.sourceAccountId == accountId &&
            it.stockSymbol == stockSymbol
    }

    override suspend fun upsertCollateral(collateral: PledgeCollateral): Long {
        val id = if (collateral.id == 0L) store.nextPledgeCollateralId++ else collateral.id
        store.pledgeCollaterals[id] = collateral.copy(id = id)
        collateralsFlow.value = store.pledgeCollaterals.values.toList()
        store.notifyChanged()
        return id
    }

    override suspend fun deleteCollateralById(id: Long) {
        store.pledgeCollaterals.remove(id)
        collateralsFlow.value = store.pledgeCollaterals.values.toList()
        store.notifyChanged()
    }

    override fun observeAllEvents(): Flow<List<PledgeLoanEvent>> = eventsFlow

    override suspend fun getAllEvents(): List<PledgeLoanEvent> =
        store.pledgeEvents.values.sortedBy { it.date }

    override suspend fun getEventById(id: Long): PledgeLoanEvent? = store.pledgeEvents[id]

    override suspend fun getEarliestEventDateByLoan(loanId: Long): LocalDate? =
        store.pledgeEvents.values.filter { it.loanId == loanId }.minOfOrNull { it.date }

    override suspend fun getEventsByAccountUpTo(
        accountId: Long,
        upToDate: LocalDate,
    ): List<PledgeLoanEvent> {
        val accountLoanIds = store.pledgeLoans.values.filter { it.accountId == accountId }.map { it.id }.toSet()
        return store.pledgeEvents.values
            .filter { it.loanId in accountLoanIds && !it.date.isAfter(upToDate) }
            .sortedBy { it.date }
    }

    override suspend fun insertEvent(event: PledgeLoanEvent): Long {
        val id = if (event.id == 0L) store.nextPledgeEventId++ else event.id
        store.pledgeEvents[id] = event.copy(id = id)
        eventsFlow.value = store.pledgeEvents.values.toList()
        store.notifyChanged()
        return id
    }

    override suspend fun deleteEventById(id: Long) {
        store.pledgeEvents.remove(id)
        eventsFlow.value = store.pledgeEvents.values.toList()
        store.notifyChanged()
    }
}

class FakeUserPreferencesRepository(
    initial: AppPreferences = AppPreferences(),
) : UserPreferencesRepository {
    private val state = MutableStateFlow(initial)
    private var lastAutoImportedModifiedMillis: Long = 0L
    override val preferencesFlow: Flow<AppPreferences> = state

    override suspend fun getSnapshot(): AppPreferences = state.value

    override suspend fun setAdjustCostWithDividendInventory(enabled: Boolean) {
        state.value = state.value.copy(adjustCostWithDividendInventory = enabled)
    }

    override suspend fun setAdjustCostWithDividendRealized(enabled: Boolean) {
        state.value = state.value.copy(adjustCostWithDividendRealized = enabled)
    }

    override suspend fun setIncludeFeeDiscountInUnrealized(enabled: Boolean) {
        state.value = state.value.copy(includeFeeDiscountInUnrealized = enabled)
    }

    override suspend fun setFeeRoundingMode(mode: FeeRoundingMode) {
        state.value = state.value.copy(feeRoundingMode = mode)
    }

    override suspend fun setManualLotSelectionEnabled(enabled: Boolean) {
        state.value = state.value.copy(manualLotSelectionEnabled = enabled)
    }

    override suspend fun setShowHomeAnnualizedReturn(enabled: Boolean) {
        state.value = state.value.copy(showHomeAnnualizedReturn = enabled)
    }

    override suspend fun setPinInventorySummaryBar(enabled: Boolean) {
        state.value = state.value.copy(pinInventorySummaryBar = enabled)
    }

    override suspend fun setPrivacyMaskEnabled(enabled: Boolean) {
        state.value = state.value.copy(privacyMaskEnabled = enabled)
    }

    override suspend fun togglePrivacyMask() {
        state.value = state.value.copy(privacyMaskEnabled = !state.value.privacyMaskEnabled)
    }

    override suspend fun setPreventRecentsScreenshot(enabled: Boolean) {
        state.value = state.value.copy(preventRecentsScreenshot = enabled)
    }

    override suspend fun setKeepScreenOn(enabled: Boolean) {
        state.value = state.value.copy(keepScreenOn = enabled)
    }

    override suspend fun setThemeMode(themeMode: ThemeMode) {
        state.value = state.value.copy(themeMode = themeMode)
    }

    override suspend fun toggleThemeMode() {
        val next = if (state.value.themeMode == ThemeMode.DARK) ThemeMode.LIGHT else ThemeMode.DARK
        state.value = state.value.copy(themeMode = next)
    }

    override suspend fun setBiometricLockEnabled(enabled: Boolean) {
        state.value = state.value.copy(biometricLockEnabled = enabled)
    }

    override suspend fun setAutoRefreshQuotesEnabled(enabled: Boolean) {
        state.value = state.value.copy(autoRefreshQuotesEnabled = enabled)
    }

    override suspend fun setStaticBundleEnabled(enabled: Boolean) {
        state.value = state.value.copy(staticBundleEnabled = enabled)
    }

    override suspend fun setYahooFallbackEnabled(enabled: Boolean) {
        state.value = state.value.copy(yahooFallbackEnabled = enabled)
    }

    private var bothExchangesSince: Long? = null
    override suspend fun getOrInitBothExchangesSince(nowMillis: Long): Long =
        bothExchangesSince ?: nowMillis.also { bothExchangesSince = it }

    override suspend fun setBundleSyncStatus(syncEpochMillis: Long, latestEodDate: LocalDate?) {
        state.value = state.value.copy(
            lastBundleSyncEpochMillis = syncEpochMillis,
            latestBundleEodDate = latestEodDate,
        )
    }

    override suspend fun setDiagnosticThresholds(thresholds: tw.com.investlife.domain.analytics.DiagnosticThresholds) {
        state.value = state.value.copy(diagnosticThresholds = thresholds)
    }

    override suspend fun setIncomeCoverageBasis(basis: tw.com.investlife.domain.model.IncomeCoverageBasis) {
        state.value = state.value.copy(incomeCoverageBasis = basis)
    }

    override suspend fun setFailedParseLogEnabled(enabled: Boolean) {
        state.value = state.value.copy(failedParseLogEnabled = enabled)
    }

    override suspend fun setAutoUpdateCheckEnabled(enabled: Boolean) {
        state.value = state.value.copy(autoUpdateCheckEnabled = enabled)
    }

    override suspend fun setLastUpdateCheck(epochMillis: Long) {
        state.value = state.value.copy(lastUpdateCheckEpochMillis = epochMillis)
    }

    override suspend fun setSkippedUpdateVersion(version: String) {
        state.value = state.value.copy(skippedUpdateVersion = version)
    }

    override suspend fun getLastAutoImportedModifiedMillis(): Long = lastAutoImportedModifiedMillis

    override suspend fun setLastAutoImportedModifiedMillis(millis: Long) {
        lastAutoImportedModifiedMillis = millis
    }
}

class FakeStockPriceHistoryRepository : tw.com.investlife.domain.repository.StockPriceHistoryRepository {
    val closes = linkedMapOf<Pair<String, LocalDate>, tw.com.investlife.domain.model.HistoricalClose>()
    private val fetchLog = mutableMapOf<Pair<String, java.time.YearMonth>, Long>()
    private val count = MutableStateFlow(0)

    override suspend fun getCloses(
        symbols: Collection<String>,
        from: LocalDate,
        to: LocalDate,
    ): List<tw.com.investlife.domain.model.HistoricalClose> =
        closes.values.filter { it.symbol in symbols && !it.date.isBefore(from) && !it.date.isAfter(to) }
            .sortedWith(compareBy({ it.symbol }, { it.date }))

    override suspend fun getDistinctDatesInRange(from: LocalDate, to: LocalDate): List<LocalDate> =
        closes.values
            .map { it.date }
            .filter { !it.isBefore(from) && !it.isAfter(to) }
            .distinct()
            .sorted()

    override suspend fun upsertCloses(closes: List<tw.com.investlife.domain.model.HistoricalClose>) {
        closes.forEach { this.closes[it.symbol to it.date] = it }
        count.value = this.closes.size
    }

    override fun observeCloseCount(): Flow<Int> = count

    override suspend fun getFetchLog(): Map<Pair<String, java.time.YearMonth>, Long> = fetchLog.toMap()

    override suspend fun markFetched(symbol: String, month: java.time.YearMonth, fetchedAtEpochMillis: Long) {
        fetchLog[symbol to month] = fetchedAtEpochMillis
    }
}

class FakeStockQuoteRepository(
    initialQuotes: List<StockQuote> = emptyList(),
) : StockQuoteRepository {
    private val quotesMap = linkedMapOf<String, StockQuote>().apply {
        initialQuotes.forEach { put(it.symbol.trim().uppercase(), it) }
    }
    private val flow = MutableStateFlow(quotesMap.values.toList())

    override fun observeAllQuotes(): Flow<List<StockQuote>> = flow

    override suspend fun count(): Int = quotesMap.size

    override suspend fun maxUpdatedAt(): Long? =
        quotesMap.values.maxOfOrNull { it.updatedAtEpochMillis }

    override suspend fun maxQuoteDate(): LocalDate? = quotesMap.values.mapNotNull { it.quoteDate }.maxOrNull()

    override suspend fun getMarketsUpdatedForClose(
        tradingDate: LocalDate,
        releasedAtEpochMillis: Long,
        minQuoteCount: Int,
    ): Set<String> = quotesMap.values
        .filter { quote ->
            quote.quoteDate?.isBefore(tradingDate) == false && quote.updatedAtEpochMillis >= releasedAtEpochMillis
        }
        .groupingBy { it.market }
        .eachCount()
        .filterValues { it >= minQuoteCount }
        .keys

    override suspend fun getBySymbols(symbols: Collection<String>): List<StockQuote> =
        symbols.map { it.trim().uppercase() }
            .distinct()
            .mapNotNull { quotesMap[it] }

    override suspend fun getSymbolMarkets(): Map<String, String> =
        quotesMap.mapValues { (_, quote) -> quote.market }

    override suspend fun getQuoteBySymbol(symbol: String): StockQuote? =
        quotesMap[symbol.trim().uppercase()]

    override suspend fun upsertQuotes(quotes: List<StockQuote>) {
        quotes.forEach { q -> quotesMap[q.symbol.trim().uppercase()] = q }
        flow.value = quotesMap.values.toList()
    }

    override suspend fun deleteOtcWarrantsExcept(keepSymbols: Set<String>) {
        quotesMap.values.removeAll {
            it.market == "OTC" && it.symbol.length == 6 && !it.symbol.startsWith("0") && it.symbol !in keepSymbols
        }
        flow.value = quotesMap.values.toList()
    }
}

class FakeCreditLoanRepository : tw.com.investlife.domain.repository.CreditLoanRepository {
    private val loans = linkedMapOf<Long, tw.com.investlife.domain.model.CreditLoan>()
    private val tiers = mutableListOf<tw.com.investlife.domain.model.CreditLoanRateTier>()
    private val payments = linkedMapOf<Long, tw.com.investlife.domain.model.CreditLoanPayment>()
    private var nextLoanId = 1L
    private var nextPaymentId = 1L

    private val loansFlow = MutableStateFlow<List<tw.com.investlife.domain.model.CreditLoan>>(emptyList())
    private val tiersFlow = MutableStateFlow<List<tw.com.investlife.domain.model.CreditLoanRateTier>>(emptyList())
    private val paymentsFlow = MutableStateFlow<List<tw.com.investlife.domain.model.CreditLoanPayment>>(emptyList())

    private fun emitAll() {
        loansFlow.value = loans.values.sortedByDescending { it.startDate }
        tiersFlow.value = tiers.sortedWith(compareBy({ it.loanId }, { it.fromPeriod }))
        paymentsFlow.value = payments.values.sortedByDescending { it.paidDate }
    }

    override fun observeAllLoans(): Flow<List<tw.com.investlife.domain.model.CreditLoan>> = loansFlow
    override suspend fun getAllLoans(): List<tw.com.investlife.domain.model.CreditLoan> = loans.values.toList()
    override suspend fun getLoansByDepositAccount(accountId: Long): List<tw.com.investlife.domain.model.CreditLoan> =
        loans.values.filter { it.depositAccountId == accountId }
    override suspend fun getLoanById(id: Long): tw.com.investlife.domain.model.CreditLoan? = loans[id]

    override suspend fun saveLoanWithTiers(
        loan: tw.com.investlife.domain.model.CreditLoan,
        tiers: List<tw.com.investlife.domain.model.CreditLoanRateTier>,
    ): Long {
        val resolvedId = if (loan.id > 0L) loan.id else nextLoanId++
        loans[resolvedId] = loan.copy(id = resolvedId)
        this.tiers.removeAll { it.loanId == resolvedId }
        this.tiers.addAll(tiers.map { it.copy(loanId = resolvedId) })
        emitAll()
        return resolvedId
    }

    override suspend fun deleteLoanById(id: Long) {
        loans.remove(id)
        tiers.removeAll { it.loanId == id }
        payments.entries.removeAll { it.value.loanId == id }
        emitAll()
    }

    fun observeAllRateTiers(): Flow<List<tw.com.investlife.domain.model.CreditLoanRateTier>> = tiersFlow
    override suspend fun getAllRateTiers(): List<tw.com.investlife.domain.model.CreditLoanRateTier> =
        tiers.toList()
    override suspend fun getRateTiersByLoan(loanId: Long): List<tw.com.investlife.domain.model.CreditLoanRateTier> =
        tiers.filter { it.loanId == loanId }.sortedBy { it.fromPeriod }

    override fun observeAllPayments(): Flow<List<tw.com.investlife.domain.model.CreditLoanPayment>> = paymentsFlow
    override suspend fun getAllPayments(): List<tw.com.investlife.domain.model.CreditLoanPayment> =
        payments.values.toList()
    override suspend fun getPaymentsByLoan(loanId: Long): List<tw.com.investlife.domain.model.CreditLoanPayment> =
        payments.values.filter { it.loanId == loanId }.sortedBy { it.paidDate }
    override suspend fun getPaymentById(id: Long): tw.com.investlife.domain.model.CreditLoanPayment? = payments[id]
    override suspend fun getPaymentsByDepositAccountUpTo(
        accountId: Long,
        upToDate: LocalDate,
    ): List<tw.com.investlife.domain.model.CreditLoanPayment> {
        val accLoanIds = loans.values.filter { it.depositAccountId == accountId }.map { it.id }.toSet()
        return payments.values.filter { it.loanId in accLoanIds && !it.paidDate.isAfter(upToDate) }
            .sortedBy { it.paidDate }
    }

    override suspend fun upsertPayment(payment: tw.com.investlife.domain.model.CreditLoanPayment): Long {
        val resolvedId = if (payment.id > 0L) payment.id else nextPaymentId++
        payments[resolvedId] = payment.copy(id = resolvedId)
        emitAll()
        return resolvedId
    }

    override suspend fun deletePaymentById(id: Long) {
        payments.remove(id)
        emitAll()
    }
}

class FakeRecurringScheduleRepository : tw.com.investlife.domain.repository.RecurringScheduleRepository {
    private val schedules = linkedMapOf<Long, tw.com.investlife.domain.model.RecurringSchedule>()
    private val occurrences = linkedMapOf<Pair<Long, LocalDate>, tw.com.investlife.domain.model.RecurringOccurrence>()
    private var nextScheduleId = 1L

    private val schedulesFlow = MutableStateFlow<List<tw.com.investlife.domain.model.RecurringSchedule>>(emptyList())
    private val occurrencesFlow = MutableStateFlow<List<tw.com.investlife.domain.model.RecurringOccurrence>>(emptyList())

    private fun emitAll() {
        schedulesFlow.value = schedules.values.toList()
        occurrencesFlow.value = occurrences.values.toList()
    }

    override fun observeAllSchedules(): Flow<List<tw.com.investlife.domain.model.RecurringSchedule>> = schedulesFlow

    override suspend fun getAllSchedules(): List<tw.com.investlife.domain.model.RecurringSchedule> =
        schedules.values.toList()

    override suspend fun getEnabledSchedules(): List<tw.com.investlife.domain.model.RecurringSchedule> =
        schedules.values.filter { it.isEnabled }

    override suspend fun getScheduleById(id: Long): tw.com.investlife.domain.model.RecurringSchedule? = schedules[id]

    override suspend fun upsertSchedule(schedule: tw.com.investlife.domain.model.RecurringSchedule): Long {
        val resolvedId = if (schedule.id > 0L) schedule.id else nextScheduleId++
        schedules[resolvedId] = schedule.copy(id = resolvedId)
        emitAll()
        return resolvedId
    }

    override suspend fun updateLastProcessedDate(scheduleId: Long, lastProcessedDate: LocalDate) {
        val current = schedules[scheduleId] ?: return
        schedules[scheduleId] = current.copy(lastProcessedDate = lastProcessedDate)
        emitAll()
    }

    override suspend fun deleteScheduleById(id: Long) {
        schedules.remove(id)
        occurrences.entries.removeAll { it.key.first == id }
        emitAll()
    }

    override fun observeAllOccurrences(): Flow<List<tw.com.investlife.domain.model.RecurringOccurrence>> = occurrencesFlow

    fun observePendingOccurrences(): Flow<List<tw.com.investlife.domain.model.RecurringOccurrence>> =
        occurrencesFlow.map { list ->
            list.filter { it.status == tw.com.investlife.domain.model.RecurringOccurrenceStatus.PENDING }
        }

    override suspend fun getAllOccurrences(): List<tw.com.investlife.domain.model.RecurringOccurrence> =
        occurrences.values.toList()

    override suspend fun getOccurrence(
        scheduleId: Long,
        dueDate: LocalDate,
    ): tw.com.investlife.domain.model.RecurringOccurrence? = occurrences[scheduleId to dueDate]

    override suspend fun getPendingOccurrencesForScheduleUpTo(
        scheduleId: Long,
        today: LocalDate,
    ): List<tw.com.investlife.domain.model.RecurringOccurrence> = occurrences.values
        .filter {
            it.scheduleId == scheduleId &&
                it.status == tw.com.investlife.domain.model.RecurringOccurrenceStatus.PENDING &&
                !it.scheduledFor.isAfter(today)
        }
        .sortedBy { it.dueDate }

    override suspend fun insertOccurrenceIgnore(
        occurrence: tw.com.investlife.domain.model.RecurringOccurrence,
    ): Boolean {
        val key = occurrence.scheduleId to occurrence.dueDate
        if (key in occurrences) return false
        occurrences[key] = occurrence
        emitAll()
        return true
    }

    override suspend fun updateOccurrenceStatus(
        scheduleId: Long,
        dueDate: LocalDate,
        status: tw.com.investlife.domain.model.RecurringOccurrenceStatus,
        resultRefId: Long?,
    ) {
        val key = scheduleId to dueDate
        val current = occurrences[key] ?: return
        occurrences[key] = current.copy(status = status, resultRefId = resultRefId)
        emitAll()
    }

    override suspend fun skipPendingOccurrence(scheduleId: Long, dueDate: LocalDate) {
        if (occurrences[scheduleId to dueDate]?.status == tw.com.investlife.domain.model.RecurringOccurrenceStatus.PENDING) {
            updateOccurrenceStatus(scheduleId, dueDate, tw.com.investlife.domain.model.RecurringOccurrenceStatus.SKIPPED, null)
        }
    }

    override suspend fun skipOccurrenceOfTrade(transactionId: Long) {
        occurrences.values
            .filter {
                it.resultRefId == transactionId &&
                    it.status == tw.com.investlife.domain.model.RecurringOccurrenceStatus.DONE &&
                    getScheduleById(it.scheduleId)?.scheduleType == tw.com.investlife.domain.model.RecurringScheduleType.STOCK_DCA
            }
            .forEach {
                updateOccurrenceStatus(it.scheduleId, it.dueDate, tw.com.investlife.domain.model.RecurringOccurrenceStatus.SKIPPED, null)
            }
    }
}
