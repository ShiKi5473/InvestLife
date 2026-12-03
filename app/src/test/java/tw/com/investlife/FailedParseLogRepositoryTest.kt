package tw.com.investlife

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tw.com.investlife.data.input.FileFailedParseLogRepository
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.repository.FailedParseLogEntry
import tw.com.investlife.domain.repository.FailedParseLogRepository
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.RecordCashFlowUseCase
import tw.com.investlife.domain.usecase.RecordStockDividendUseCase
import tw.com.investlife.ui.account.detail.AccountDetailViewModel
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class FailedParseLogRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setupDispatcher() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDownDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun fileFailedParseLogRepository_recordsReadsExportsClearsAndCapsAtMax() = runTest {
        val logFile = File(tempFolder.root, "nl_parse_failures/failures.jsonl")
        val repo = FileFailedParseLogRepository(logFile, Json)

        assertEquals(0, repo.countFlow.first())
        assertTrue(repo.readAll().isEmpty())

        repo.record(
            FailedParseLogEntry(
                timestampEpochMillis = 1_700_000_000_000L,
                rawInput = "今天買進 2330",
                missingFields = listOf("SHARES", "PRICE"),
                ambiguousQueries = emptyList(),
                rejectionMessage = null,
                detectedKind = "TRADE:BUY_CASH",
            ),
        )
        repo.record(
            FailedParseLogEntry(
                timestampEpochMillis = 1_700_000_001_000L,
                rawInput = "買 國泰 一張 60",
                missingFields = listOf("STOCK_SYMBOL"),
                ambiguousQueries = listOf("國泰"),
                rejectionMessage = null,
                detectedKind = "TRADE:BUY_CASH",
            ),
        )

        assertEquals(2, repo.countFlow.first())
        val entries = repo.readAll()
        assertEquals(2, entries.size)
        assertEquals("今天買進 2330", entries[0].rawInput)
        assertEquals(listOf("SHARES", "PRICE"), entries[0].missingFields)
        assertEquals(listOf("國泰"), entries[1].ambiguousQueries)

        val jsonl = repo.exportJsonl()
        assertEquals(2, jsonl.trim().lines().size)

        // 重新建構實例驗證磁碟持久化與初始 count
        val reloaded = FileFailedParseLogRepository(logFile, Json)
        assertEquals(2, reloaded.countFlow.first())
        assertEquals(2, reloaded.readAll().size)

        reloaded.clear()
        assertEquals(0, reloaded.countFlow.first())
        assertTrue(reloaded.readAll().isEmpty())
        assertEquals("", reloaded.exportJsonl())

        // 超過 MAX_ENTRIES 應採 FIFO 保留最新 1000 筆
        repeat(FileFailedParseLogRepository.MAX_ENTRIES + 5) { idx ->
            reloaded.record(
                FailedParseLogEntry(
                    timestampEpochMillis = idx.toLong(),
                    rawInput = "failed_$idx",
                    missingFields = listOf("INTENT"),
                    ambiguousQueries = emptyList(),
                    rejectionMessage = null,
                    detectedKind = null,
                ),
            )
        }
        assertEquals(FileFailedParseLogRepository.MAX_ENTRIES, reloaded.countFlow.first())
        val capped = reloaded.readAll()
        assertEquals("failed_5", capped.first().rawInput)
        assertEquals("failed_${FileFailedParseLogRepository.MAX_ENTRIES + 4}", capped.last().rawInput)
    }

    @Test
    fun accountDetailViewModel_recordFailedParseIfEnabled_respectsPreferenceToggle() = runTest {
        val store = InMemoryLedgerStore()
        val txRunner = FakeDatabaseTransactionRunner(store)
        val accountRepo = FakeAccountRepository(store)
        val cashFlowRepo = FakeCashFlowRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val dividendRepo = FakeDividendRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val quoteRepo = FakeStockQuoteRepository()
        val prefsRepo = FakeUserPreferencesRepository()
        val pledgeRepo = FakePledgeRepository(store)

        val applySplit = ApplyStockSplitUseCase()
        val calcCost = CalculateTradeCostUseCase()
        val allocateDividend = AllocateDividendUseCase(applySplit)
        val calcNhi = CalculateDividendNhiUseCase()
        val calcPledge = CalculatePledgeStatusUseCase()
        val calcMetrics = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            dividendRepository = dividendRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            applyStockSplitUseCase = applySplit,
            calculateTradeCostUseCase = calcCost,
            allocateDividendUseCase = allocateDividend,
            pledgeRepository = pledgeRepo,
        )
        val executeTrade = ExecuteTradeUseCase(
            transactionRunner = txRunner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = calcCost,
            applyStockSplitUseCase = applySplit,
            pledgeRepository = pledgeRepo,
        )

        var recordedSignal = CompletableDeferred<FailedParseLogEntry>()
        val recordingLogRepo = object : FailedParseLogRepository {
            val items = mutableListOf<FailedParseLogEntry>()
            private val count = MutableStateFlow(0)
            override val countFlow: Flow<Int> = count
            override suspend fun record(entry: FailedParseLogEntry) {
                items.add(entry)
                count.value = items.size
                recordedSignal.complete(entry)
            }
            override suspend fun readAll(): List<FailedParseLogEntry> = items.toList()
            override suspend fun exportJsonl(): String = ""
            override suspend fun clear() { items.clear(); count.value = 0 }
        }

        val vm = AccountDetailViewModel(
            accountIdForTest = 1L,
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            dividendRepository = dividendRepo,
            stockSplitRepository = splitRepo,
            stockQuoteRepository = quoteRepo,
            userPreferencesRepository = prefsRepo,
            pledgeRepository = pledgeRepo,
            transactionRunner = txRunner,
            calculateAccountMetricsUseCase = calcMetrics,
            calculateTradeCostUseCase = calcCost,
            applyStockSplitUseCase = applySplit,
            allocateDividendUseCase = allocateDividend,
            executeTradeUseCase = executeTrade,
            recordCashFlowUseCase = RecordCashFlowUseCase(
                transactionRunner = txRunner,
                cashFlowRepository = cashFlowRepo,
                calculateAccountMetricsUseCase = calcMetrics,
                snapshotInvalidator = NoOpSnapshotInvalidator,
            ),
            recordStockDividendUseCase = RecordStockDividendUseCase(
                dividendRepository = dividendRepo,
                transactionRepository = txRepo,
                inventoryLotRepository = lotRepo,
                calculateDividendNhiUseCase = calcNhi,
                transactionRunner = txRunner,
            ),
            calculateDividendNhiUseCase = calcNhi,
            calculatePledgeStatusUseCase = calcPledge,
            failedParseLogRepository = recordingLogRepo,
        )

        val failedResult = LedgerIntentParser.parse("今天 買進 2330")
        val completeResult = LedgerIntentParser.parse("今天 2330 現買 1000 股 1050")

        // 1. 預設關閉時不可紀錄
        vm.recordFailedParseIfEnabled(failedResult)
        advanceUntilIdle()
        assertEquals(0, recordingLogRepo.items.size)

        // 2. 開啟後，失敗句應被紀錄，完整句不應紀錄
        prefsRepo.setFailedParseLogEnabled(true)
        vm.recordFailedParseIfEnabled(completeResult)
        advanceUntilIdle()
        assertEquals(0, recordingLogRepo.items.size)

        vm.recordFailedParseIfEnabled(failedResult)
        advanceUntilIdle()
        val entry = recordedSignal.await()
        assertEquals("今天 買進 2330", entry.rawInput)
        assertEquals(listOf("SHARES", "PRICE"), entry.missingFields)
        assertEquals("TRADE:BUY_CASH", entry.detectedKind)
    }
}
