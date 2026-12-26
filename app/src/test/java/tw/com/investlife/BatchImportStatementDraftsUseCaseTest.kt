package tw.com.investlife

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.ocr.BatchImportStatementDraftsUseCase
import tw.com.investlife.domain.ocr.StatementImportCandidate
import tw.com.investlife.domain.repository.DirtyMark
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.EnsureStockQuoteCachedUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.InsufficientInventoryException
import tw.com.investlife.domain.usecase.RecordCashFlowUseCase
import tw.com.investlife.domain.usecase.RecordStockDividendUseCase
import java.math.BigDecimal
import java.time.LocalDate

class BatchImportStatementDraftsUseCaseTest {

    private class RecordingSnapshotInvalidator(
        private val store: InMemoryLedgerStore,
    ) : SnapshotInvalidator {
        val events = mutableListOf<String>()
        var lastDirtyDate: LocalDate? = null

        override suspend fun markDirty(fromDate: LocalDate) {
            events += "markDirty:$fromDate:txCount=${store.transactions.size}:cfCount=${store.cashFlows.size}"
            lastDirtyDate = fromDate
        }

        override suspend fun markMissing(fromDate: LocalDate) = Unit
        override suspend fun peek(): DirtyMark? = null
        override suspend fun clearIfUnchanged(mark: DirtyMark) = Unit
    }

    private lateinit var store: InMemoryLedgerStore
    private lateinit var accountRepo: FakeAccountRepository
    private lateinit var quoteRepo: FakeStockQuoteRepository
    private lateinit var snapshotInvalidator: RecordingSnapshotInvalidator
    private lateinit var batchUseCase: BatchImportStatementDraftsUseCase
    private var accountId: Long = 0L

    @Before
    fun setup() = runTest {
        store = InMemoryLedgerStore()
        accountRepo = FakeAccountRepository(store)
        val txRunner = FakeDatabaseTransactionRunner(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val dividendRepo = FakeDividendRepository(store)
        val cashFlowRepo = FakeCashFlowRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val prefsRepo = FakeUserPreferencesRepository()
        quoteRepo = FakeStockQuoteRepository()
        snapshotInvalidator = RecordingSnapshotInvalidator(store)

        val executeTradeUseCase = ExecuteTradeUseCase(
            transactionRunner = txRunner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
            snapshotInvalidator = snapshotInvalidator,
        )
        val recordDividendUseCase = RecordStockDividendUseCase(
            dividendRepository = dividendRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            calculateDividendNhiUseCase = CalculateDividendNhiUseCase(),
            transactionRunner = txRunner,
            snapshotInvalidator = snapshotInvalidator,
        )
        val recordCashFlowUseCase = RecordCashFlowUseCase(
            transactionRunner = txRunner,
            cashFlowRepository = cashFlowRepo,
            snapshotInvalidator = snapshotInvalidator,
        )
        val ensureQuoteUseCase = EnsureStockQuoteCachedUseCase(quoteRepo)

        batchUseCase = BatchImportStatementDraftsUseCase(
            transactionRunner = txRunner,
            executeTradeUseCase = executeTradeUseCase,
            recordStockDividendUseCase = recordDividendUseCase,
            recordCashFlowUseCase = recordCashFlowUseCase,
            ensureStockQuoteCachedUseCase = ensureQuoteUseCase,
            inventoryLotRepository = lotRepo,
            transactionRepository = txRepo,
            snapshotInvalidator = snapshotInvalidator,
        )

        accountId = accountRepo.upsertAccount(
            Account(
                name = "凱基主帳戶",
                initialCapital = BigDecimal("1000000"),
                initialDate = LocalDate.of(2026, 1, 1),
                feeDiscount = BigDecimal("0.28"),
            ),
        )
    }

    @Test
    fun invoke_sortsChronologicallyOpenBeforeClose_marksEarliestDirtyFirst_andCachesQuotes() = runTest {
        val dEarlyCash = LocalDate.of(2026, 11, 20)
        val dSpotDay = LocalDate.of(2026, 11, 25)
        val dShortDay = LocalDate.of(2026, 11, 28)
        val dDivPay = LocalDate.of(2026, 12, 10)

        // 故意打亂順序：同日 SELL_CASH 排在 BUY_CASH 前、同日 BUY_SHORT 排在 SELL_SHORT 前，並夾帶未勾選重複單
        val candidates = listOf(
            StatementImportCandidate(
                id = "c_dup_unselected",
                draft = LedgerDraft.TradeDraft(
                    stockSymbol = "2317",
                    stockName = "鴻海",
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal("1000"),
                    price = BigDecimal("210"),
                    date = LocalDate.of(2026, 11, 1), // 未勾選不應影響 markDirty 最早日
                ),
                isSuspectedDuplicate = true,
                selected = false,
            ),
            StatementImportCandidate(
                id = "c_sell_spot_first_in_list",
                draft = LedgerDraft.TradeDraft(
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.SELL_CASH,
                    shares = BigDecimal("500"),
                    price = BigDecimal("1060"),
                    date = dSpotDay,
                ),
                needsLotCheck = true,
                selected = true,
            ),
            StatementImportCandidate(
                id = "c_buy_short_first_in_list",
                draft = LedgerDraft.TradeDraft(
                    stockSymbol = "2382",
                    stockName = "廣達",
                    tradeType = TradeType.BUY_SHORT,
                    shares = BigDecimal("1000"),
                    price = BigDecimal("288"),
                    date = dShortDay,
                ),
                selected = true,
            ),
            StatementImportCandidate(
                id = "c_dividend",
                draft = LedgerDraft.DividendDraft(
                    stockSymbol = "00878",
                    stockName = "國泰永續高股息",
                    exDate = LocalDate.of(2026, 11, 26),
                    payDate = dDivPay,
                    cashPerShare = BigDecimal("0.55"),
                    stockPerShare = BigDecimal.ZERO,
                    heldShares = BigDecimal("2000"),
                    nhiFee = BigDecimal.ZERO,
                    remittanceFee = BigDecimal("10"),
                ),
                selected = true,
            ),
            StatementImportCandidate(
                id = "c_buy_spot_later_in_list",
                draft = LedgerDraft.TradeDraft(
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal("1000"),
                    price = BigDecimal("1040"),
                    date = dSpotDay,
                ),
                selected = true,
            ),
            StatementImportCandidate(
                id = "c_sell_short_later_in_list",
                draft = LedgerDraft.TradeDraft(
                    stockSymbol = "2382",
                    stockName = "廣達",
                    tradeType = TradeType.SELL_SHORT,
                    shares = BigDecimal("1000"),
                    price = BigDecimal("302"),
                    date = dShortDay,
                ),
                selected = true,
            ),
            StatementImportCandidate(
                id = "c_cash_early",
                draft = LedgerDraft.CashFlowDraft(
                    type = CashFlowType.ADD_CAPITAL,
                    amount = BigDecimal("100000"),
                    date = dEarlyCash,
                    note = "交割入金",
                ),
                selected = true,
            ),
        )

        val result = batchUseCase(accountId = accountId, candidates = candidates)

        assertTrue("Batch should succeed but got: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(6, result.getOrThrow())

        // markDirty 首個呼叫必須在任何寫入之前，且帶入已選項目最早日期 (2026-11-20)
        assertTrue(snapshotInvalidator.events.isNotEmpty())
        assertEquals(
            "markDirty:2026-11-20:txCount=0:cfCount=0",
            snapshotInvalidator.events.first(),
        )

        // 驗證未勾選的 2317 未寫入，4 筆交易、1 筆股利、1 筆資金皆已原子寫入
        assertEquals(4, store.transactions.size)
        assertTrue(store.transactions.values.none { it.stockSymbol == "2317" })
        assertEquals(1, store.dividends.size)
        assertEquals(1, store.cashFlows.size)

        // 台積電餘 500 股、廣達空單已回補剩 0 股
        val tsmcRemaining = store.lots.values.single { it.stockSymbol == "2330" }.remainingShares
        val quantaRemaining = store.lots.values.single { it.stockSymbol == "2382" }.remainingShares
        assertEquals(0, BigDecimal("500").compareTo(tsmcRemaining))
        assertEquals(0, BigDecimal.ZERO.compareTo(quantaRemaining))

        // 成交股報價已補寫本地快取
        assertNotNull(quoteRepo.getQuoteBySymbol("2330"))
        assertNotNull(quoteRepo.getQuoteBySymbol("2382"))
    }

    @Test
    fun invoke_whenLaterCandidateFails_rollsBackEntireBatchAtomically() = runTest {
        val candidates = listOf(
            StatementImportCandidate(
                id = "valid_buy",
                draft = LedgerDraft.TradeDraft(
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal("1000"),
                    price = BigDecimal("1000"),
                    date = LocalDate.of(2026, 12, 1),
                ),
                selected = true,
            ),
            StatementImportCandidate(
                id = "failing_oversell",
                draft = LedgerDraft.TradeDraft(
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.SELL_CASH,
                    shares = BigDecimal("5000"),
                    price = BigDecimal("1010"),
                    date = LocalDate.of(2026, 12, 2),
                ),
                selected = true,
            ),
        )

        val result = batchUseCase(accountId = accountId, candidates = candidates)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is InsufficientInventoryException)
        assertTrue("Transaction must roll back completely", store.transactions.isEmpty())
        assertTrue("Inventory lots must roll back completely", store.lots.isEmpty())
        assertTrue("Lot matches must roll back completely", store.matches.isEmpty())
    }
    @Test
    fun invoke_whenDateWasNotRead_refusesInsteadOfUsingToday() = runTest {
        val undatedTrade = LedgerDraft.TradeDraft(
            stockSymbol = "2330",
            tradeType = TradeType.BUY_CASH,
            shares = BigDecimal("1000"),
            price = BigDecimal("1000"),
        )
        val undatedDividend = LedgerDraft.DividendDraft(
            stockSymbol = "2317",
            payDate = LocalDate.of(2026, 12, 10),
            cashPerShare = BigDecimal("5"),
            heldShares = BigDecimal("1000"),
        )

        val result = batchUseCase(
            accountId = accountId,
            candidates = listOf(
                StatementImportCandidate(id = "trade", draft = undatedTrade),
                StatementImportCandidate(id = "dividend", draft = undatedDividend),
            ),
        )

        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue(message, message.contains("2330 的成交日") && message.contains("2317 的除息日"))
        assertTrue(store.transactions.isEmpty())
        assertTrue(store.dividends.isEmpty())
        assertTrue("擋下時不該標記重算", snapshotInvalidator.events.isEmpty())
    }
}
