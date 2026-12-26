package tw.com.investlife

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.data.backup.BackupManager
import tw.com.investlife.data.backup.BackupOperationCoordinator
import tw.com.investlife.data.backup.CURRENT_BACKUP_SCHEMA_VERSION
import tw.com.investlife.data.history.SnapshotWriteLock
import tw.com.investlife.data.history.writeLiveDailySnapshots
import tw.com.investlife.data.local.DatabaseCorruptionHandler
import tw.com.investlife.data.local.dao.AccountDao
import tw.com.investlife.data.local.dao.CashFlowDao
import tw.com.investlife.data.local.dao.CreditLoanDao
import tw.com.investlife.data.local.dao.DailySnapshotDao
import tw.com.investlife.data.local.dao.DividendDao
import tw.com.investlife.data.local.dao.InventoryLotDao
import tw.com.investlife.data.local.dao.MarketBundleDao
import tw.com.investlife.data.local.dao.PledgeDao
import tw.com.investlife.data.local.dao.RecurringScheduleDao
import tw.com.investlife.data.local.dao.StockPriceHistoryDao
import tw.com.investlife.data.local.dao.StockQuoteCacheDao
import tw.com.investlife.data.local.dao.StockSplitDao
import tw.com.investlife.data.local.dao.TradeLotMatchDao
import tw.com.investlife.data.local.dao.TransactionDao
import tw.com.investlife.data.local.entity.MarketHolidayEntity
import tw.com.investlife.data.local.entity.PriceHistoryFetchLogEntity
import tw.com.investlife.data.local.entity.StockPriceHistoryEntity
import tw.com.investlife.data.local.entity.StockQuoteCacheEntity
import tw.com.investlife.data.repository.MarketBundleRepositoryImpl
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.MarketHoliday
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.worker.StaticBundleSyncWorker
import java.io.File
import java.lang.reflect.Method
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Proxy
import java.lang.reflect.WildcardType
import java.math.BigDecimal
import java.nio.file.Files
import java.time.LocalDate
import kotlin.coroutines.Continuation

@OptIn(ExperimentalCoroutinesApi::class)
class DataIntegrityAndBackupTest {

    private val emptyTxRunner = object : DatabaseTransactionRunner {
        override suspend fun <T> invoke(block: suspend () -> T): T = block()
    }

    private inline fun <reified T : Any> stubDao(
        crossinline handler: (methodName: String, args: Array<Any?>?) -> Any?,
    ): T {
        @Suppress("UNCHECKED_CAST")
        return Proxy.newProxyInstance(
            T::class.java.classLoader,
            arrayOf(T::class.java),
        ) { _, method, args ->
            val handled = handler(method.name, args)
            if (handled !== NOT_HANDLED) return@newProxyInstance handled
            when (method.valueType()) {
                List::class.java -> emptyList<Any>()
                Int::class.javaPrimitiveType, Int::class.javaObjectType -> 0
                Long::class.javaPrimitiveType, Long::class.javaObjectType -> 0L
                Boolean::class.javaPrimitiveType, Boolean::class.javaObjectType -> false
                else -> Unit
            }
        } as T
    }

    /** suspend 函式在 JVM 上一律回傳 Object，真正的型別在最後一個 Continuation 參數裡 */
    private fun Method.valueType(): Class<*> {
        val continuation = genericParameterTypes.lastOrNull() as? ParameterizedType
        if (continuation?.rawType != Continuation::class.java) return returnType
        val value = (continuation.actualTypeArguments.single() as WildcardType).lowerBounds.single()
        return ((value as? ParameterizedType)?.rawType ?: value) as Class<*>
    }

    private data class BackupEnv(
        val manager: BackupManager,
        val calls: MutableList<String>,
        val manualQuotes: MutableList<StockQuoteCacheEntity>,
        val fetchLogs: MutableList<PriceHistoryFetchLogEntity>,
        val phoneQuotes: MutableList<StockQuoteCacheEntity>,
        val lock: SnapshotWriteLock,
        val prefsRepo: UserPreferencesRepository,
    )

    private fun newBackupEnv(
        priceHistoryCloses: List<StockPriceHistoryEntity> = emptyList(),
        fetchLogs: List<PriceHistoryFetchLogEntity> = emptyList(),
        lock: SnapshotWriteLock = SnapshotWriteLock(),
        failPrefsOnWrite: Boolean = false,
    ): BackupEnv {
        val calls = mutableListOf<String>()
        val storedFetchLogs = fetchLogs.toMutableList()
        val phoneQuotes = mutableListOf<StockQuoteCacheEntity>()
        val manualQuotes = mutableListOf(
            StockQuoteCacheEntity(
                symbol = "6789",
                name = "興櫃測試",
                market = "EMG",
                lastPrice = BigDecimal("123.50"),
                previousClose = BigDecimal("120.00"),
                changeAmount = BigDecimal("3.50"),
                changePercent = BigDecimal("2.92"),
                updatedAtEpochMillis = 123456L,
                quoteDate = null,
            ),
        )
        val basePrefs = FakeUserPreferencesRepository()
        val prefsRepo = if (!failPrefsOnWrite) {
            basePrefs
        } else {
            object : UserPreferencesRepository by basePrefs {
                override suspend fun setAdjustCostWithDividendInventory(enabled: Boolean) {
                    error("DataStore 寫入失敗")
                }
            }
        }

        val manager = BackupManager(
            transactionRunner = emptyTxRunner,
            accountDao = stubDao<AccountDao> { _, _ -> NOT_HANDLED },
            cashFlowDao = stubDao<CashFlowDao> { _, _ -> NOT_HANDLED },
            transactionDao = stubDao<TransactionDao> { _, _ -> NOT_HANDLED },
            inventoryLotDao = stubDao<InventoryLotDao> { _, _ -> NOT_HANDLED },
            tradeLotMatchDao = stubDao<TradeLotMatchDao> { _, _ -> NOT_HANDLED },
            dividendDao = stubDao<DividendDao> { _, _ -> NOT_HANDLED },
            stockSplitDao = stubDao<StockSplitDao> { _, _ -> NOT_HANDLED },
            dailySnapshotDao = stubDao<DailySnapshotDao> { _, _ -> NOT_HANDLED },
            pledgeDao = stubDao<PledgeDao> { _, _ -> NOT_HANDLED },
            userPreferencesRepository = prefsRepo,
            stockPriceHistoryDao = stubDao<StockPriceHistoryDao> { name, args ->
                when (name) {
                    "getAllCloses" -> priceHistoryCloses
                    "getFetchLog" -> storedFetchLogs.toList()
                    "deleteAllCloses", "deleteAllFetchLog", "upsertCloses", "upsertFetchLogs" -> {
                        if (name == "deleteAllFetchLog") storedFetchLogs.clear()
                        if (name == "upsertFetchLogs") {
                            @Suppress("UNCHECKED_CAST")
                            storedFetchLogs.addAll(args?.get(0) as List<PriceHistoryFetchLogEntity>)
                        }
                        calls += "priceHistory.$name"
                        Unit
                    }
                    else -> NOT_HANDLED
                }
            },
            marketBundleDao = stubDao<MarketBundleDao> { name, _ ->
                if (name == "deleteAllFileStates") {
                    calls += "marketBundle.deleteAllFileStates"
                    Unit
                } else {
                    NOT_HANDLED
                }
            },
            creditLoanDao = stubDao<CreditLoanDao> { _, _ -> NOT_HANDLED },
            recurringScheduleDao = stubDao<RecurringScheduleDao> { _, _ -> NOT_HANDLED },
            stockQuoteCacheDao = stubDao<StockQuoteCacheDao> { name, args ->
                when (name) {
                    "getManualQuotes" -> manualQuotes.filter { it.quoteDate == null || it.dividendYieldPercent.signum() > 0 }
                    "getBySymbols" -> {
                        @Suppress("UNCHECKED_CAST")
                        val requested = (args?.get(0) as List<String>).toSet()
                        phoneQuotes.filter { it.symbol in requested }
                    }
                    "upsertQuotes" -> {
                        @Suppress("UNCHECKED_CAST")
                        val items = args?.get(0) as List<StockQuoteCacheEntity>
                        manualQuotes.clear()
                        manualQuotes.addAll(items)
                        calls += "quote.upsertQuotes:${items.size}"
                        Unit
                    }
                    else -> NOT_HANDLED
                }
            },
            snapshotWriteLock = lock,
        )
        return BackupEnv(manager, calls, manualQuotes, storedFetchLogs, phoneQuotes, lock, prefsRepo)
    }

    @Test
    fun backupSchemaVersion_isV3_roundTripsManualQuotes_andRejectsNewerBeforeDecode() = runTest {
        assertEquals(3, CURRENT_BACKUP_SCHEMA_VERSION)
        val env = newBackupEnv(
            priceHistoryCloses = listOf(
                StockPriceHistoryEntity("2330", LocalDate.of(2026, 12, 1), BigDecimal("1000")),
            ),
        )
        val exported = env.manager.exportBackupJson()
        val validated = env.manager.validateBackupJson(exported).getOrThrow()
        assertEquals(3, validated.schemaVersion)
        assertEquals(1, validated.payload.manualQuotes.size)
        assertEquals("6789", validated.payload.manualQuotes.single().symbol)
        assertEquals(0, BigDecimal("123.50").compareTo(validated.payload.manualQuotes.single().lastPrice))

        // D3: 還原時備份有收盤價但 fetchLog 為空，仍須清掉舊的 fetchLog 與 bundle_file_state
        env.manualQuotes.clear()
        val result = env.manager.restoreValidatedBackupWithResult(validated)
        assertNull(result.preferencesError)
        assertTrue("priceHistory.deleteAllFetchLog" in env.calls)
        assertTrue("marketBundle.deleteAllFileStates" in env.calls)
        assertEquals(listOf("6789"), env.manualQuotes.map { it.symbol })

        // D3: 清除全部資料時也要清 fetchLog 與 bundle_file_state
        env.calls.clear()
        env.manager.wipeAllAccountData()
        assertTrue("priceHistory.deleteAllFetchLog" in env.calls)
        assertTrue("marketBundle.deleteAllFileStates" in env.calls)

        // D4: 舊版 v2 備份仍相容
        val v2Json = """{"schemaVersion":2,"exportedAt":"2026-12-01T00:00:00"}"""
        val v2Validated = env.manager.validateBackupJson(v2Json).getOrThrow()
        assertEquals(2, v2Validated.schemaVersion)

        // D4: 較新版 v99 含未知 enum 值時，先驗版本號就拒絕，不會丟原始序列化錯誤
        val v99Json = """{"schemaVersion":99,"exportedAt":"2027-01-01T00:00:00","cashFlows":[{"id":1,"accountId":1,"type":"FUTURE_TYPE","amount":"100","date":"2027-01-01"}]}"""
        val rejected = env.manager.validateBackupJson(v99Json).exceptionOrNull()
        assertNotNull(rejected)
        assertTrue(rejected!!.message.orEmpty().contains("較新版本"))
    }

    @Test
    fun backupRestore_acquiresSnapshotWriteLock() = runTest {
        val lock = SnapshotWriteLock()
        val env = newBackupEnv(lock = lock)
        val validated = env.manager.validateBackupJson(env.manager.exportBackupJson()).getOrThrow()

        val held = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val blocker = async {
            lock.withLock {
                held.complete(Unit)
                release.await()
            }
        }
        held.await()
        val restoreJob = async { env.manager.restoreValidatedBackupWithResult(validated) }
        delay(50)
        assertFalse("restore must wait for SnapshotWriteLock", restoreJob.isCompleted)
        release.complete(Unit)
        blocker.await()
        restoreJob.await()
        assertTrue(restoreJob.isCompleted)
    }

    @Test
    fun backupCoordinator_reportsPrefsFailureSeparatelyAndCleansUpOnExportFailure() = runTest {
        val env = newBackupEnv(failPrefsOnWrite = true)
        val coordinator = BackupOperationCoordinator.forTest(env.manager, this)
        val validated = env.manager.validateBackupJson(env.manager.exportBackupJson()).getOrThrow()

        coordinator.setPendingRestoreBackup(validated)
        coordinator.confirmRestoreBackup()?.join()
        val msg = coordinator.statusMessage.value.orEmpty()
        assertTrue("Expected committed message, got: $msg", msg.contains("帳本已還原"))
        assertTrue("Expected prefs warning, got: $msg", msg.contains("部分設定套用失敗"))

        var cleanupCalled = false
        coordinator.exportBackup(
            isNewFile = { true },
            writeJson = { error("disk full") },
            deleteFile = { cleanupCalled = true },
        )?.join()
        assertTrue(cleanupCalled)
        assertNotNull(coordinator.exportProblem.value)
    }

    @Test
    fun failedExport_keepsTheExistingBackupTheUserChoseToOverwrite() = runTest {
        // 收盤價為負數的資料無法通過還原檢查
        val broken = newBackupEnv(
            priceHistoryCloses = listOf(StockPriceHistoryEntity("2330", LocalDate.of(2026, 12, 1), BigDecimal("-1"))),
        )
        assertNotNull(broken.manager.exportVerifiedBackup().verificationError)

        val outside = mutableListOf<String>()
        val written = mutableListOf<String>()
        var deleted = 0
        suspend fun export(env: BackupEnv, isNewFile: () -> Boolean, write: (String) -> Unit = { written += it }) {
            val coordinator = BackupOperationCoordinator.forTest(env.manager, this, showOutsideSettings = { outside += it })
            coordinator.exportBackup(isNewFile = isNewFile, writeJson = { write(it) }, deleteFile = { deleted++ })?.join()
            assertNotNull(coordinator.exportProblem.value)
        }

        // 內容無法還原：既有的備份不寫入也不刪除；新檔照樣寫出，讓使用者保留內容
        export(broken, isNewFile = { false })
        assertTrue(written.isEmpty())
        export(broken, isNewFile = { true })
        assertEquals(1, written.size)

        // 寫入失敗，或查不到檔案大小：都不刪除既有檔案
        export(newBackupEnv(), isNewFile = { false }, write = { error("disk full") })
        export(newBackupEnv(), isNewFile = { error("provider error") }, write = { error("disk full") })
        assertEquals(0, deleted)

        // 沒有畫面在看結果時要另外提示
        assertEquals(4, outside.size)
    }

    @Test
    fun restore_keepsNewerOfficialCloses_andDropsMonthsDownloadedWithoutCloses() = runTest {
        val env = newBackupEnv(
            priceHistoryCloses = listOf(StockPriceHistoryEntity("6472", LocalDate.of(2021, 7, 1), BigDecimal("88"))),
            fetchLogs = listOf(
                PriceHistoryFetchLogEntity("6472", "2021-06", 1L),
                PriceHistoryFetchLogEntity("6472", "2021-07", 1L),
            ),
        )
        val validated = env.manager.validateBackupJson(env.manager.exportBackupJson()).getOrThrow()
        val backedUpQuote = env.manualQuotes.single()

        // 手機上已有較新的收盤報價
        env.phoneQuotes += backedUpQuote.copy(
            lastPrice = BigDecimal("130"),
            quoteDate = LocalDate.of(2027, 1, 20),
            updatedAtEpochMillis = backedUpQuote.updatedAtEpochMillis + 1,
        )
        env.manager.restoreValidatedBackupWithResult(validated)
        assertFalse(env.calls.any { it.startsWith("quote.upsertQuotes") })
        assertEquals(listOf("2021-07"), env.fetchLogs.map { it.yearMonth })

        // 手機上的收盤報價比手動價舊時，仍以備份的手動價為準
        env.phoneQuotes[0] = env.phoneQuotes[0].copy(updatedAtEpochMillis = backedUpQuote.updatedAtEpochMillis - 1)
        env.manager.restoreValidatedBackupWithResult(validated)
        assertTrue("quote.upsertQuotes:1" in env.calls)
    }

    @Test
    fun restore_preservesNewerOfficialPrice_whileRestoringManualDividendYieldAndNormalizingSymbol() = runTest {
        val env = newBackupEnv()
        val withYield = StockQuoteCacheEntity(
            symbol = "2330",
            name = "台積電",
            market = "TSE",
            lastPrice = BigDecimal("1000"),
            previousClose = BigDecimal("990"),
            changeAmount = BigDecimal("10"),
            changePercent = BigDecimal("1.01"),
            dividendYieldPercent = BigDecimal("5.2"),
            updatedAtEpochMillis = 200_000L,
            quoteDate = LocalDate.of(2026, 12, 24),
        )
        env.manualQuotes.clear()
        env.manualQuotes += withYield

        // I1: quoteDate != null 但手動殖利率 > 0 時仍應匯出
        val exported = env.manager.exportBackupJson()
        val validated = env.manager.validateBackupJson(exported).getOrThrow()
        assertEquals(listOf("2330"), validated.payload.manualQuotes.map { it.symbol })

        // 還原至已有較新官方收盤價的手機：保留較新股價，同時合併殖利率
        env.phoneQuotes += withYield.copy(
            lastPrice = BigDecimal("1080"),
            dividendYieldPercent = BigDecimal.ZERO,
            quoteDate = LocalDate.of(2026, 12, 26),
            updatedAtEpochMillis = 300_000L,
        )
        env.manualQuotes.clear()
        env.manager.restoreValidatedBackupWithResult(validated)
        val restored = env.manualQuotes.single()
        assertEquals(0, BigDecimal("1080").compareTo(restored.lastPrice))
        assertEquals(0, BigDecimal("5.2").compareTo(restored.dividendYieldPercent))

        // I4: 備份檔 symbol 含空白或小寫時，仍應正確比對到本機較新官方價而不覆蓋
        env.calls.clear()
        env.manualQuotes.clear()
        val paddedPayload = validated.payload.copy(
            manualQuotes = listOf(
                validated.payload.manualQuotes.single().copy(
                    symbol = " 2330 ",
                    dividendYieldPercent = BigDecimal.ZERO,
                ),
            ),
        )
        env.manager.restoreValidatedBackupWithResult(
            validated.copy(payload = paddedPayload),
        )
        assertFalse(env.calls.any { it.startsWith("quote.upsertQuotes") })
    }

    @Test
    fun incompleteHolidayList_onlyAddsAndKeepsKnownHolidays() = runTest {
        val existing = (1..10).map { MarketHolidayEntity(LocalDate.of(2027, 2, it), "春節") }
        val calls = mutableListOf<String>()
        val repository = MarketBundleRepositoryImpl(
            dao = stubDao<MarketBundleDao> { name, _ ->
                if (name == "getAllHolidays") {
                    existing
                } else {
                    calls += name
                    NOT_HANDLED
                }
            },
            transactionRunner = emptyTxRunner,
        )

        repository.replaceHolidays(2027, listOf(MarketHoliday(LocalDate.of(2027, 1, 1), "元旦")))
        assertEquals(listOf("upsertHolidays"), calls)

        calls.clear()
        repository.replaceHolidays(2027, existing.drop(1).map { MarketHoliday(it.date, it.name) })
        assertEquals(listOf("deleteHolidaysBetween", "upsertHolidays"), calls)
    }

    @Test
    fun databaseCorruptionHandler_renamesDbAndSidecarsInsteadOfDeleting() {
        val tempDir = Files.createTempDirectory("investlife-corrupt-test").toFile()
        try {
            val dbFile = File(tempDir, "invest_life.db").apply { writeText("corrupt-db") }
            val walFile = File(tempDir, "invest_life.db-wal").apply { writeText("wal") }
            val shmFile = File(tempDir, "invest_life.db-shm").apply { writeText("shm") }

            val quarantined = DatabaseCorruptionHandler.quarantineCorruptedFiles(dbFile, timestampMillis = 9999L)
            assertNotNull(quarantined)
            assertFalse(dbFile.exists())
            assertFalse(walFile.exists())
            assertFalse(shmFile.exists())
            assertTrue(quarantined!!.exists())
            assertEquals("invest_life.db.corrupt.9999", quarantined.name)
            assertTrue(File(tempDir, "invest_life.db.corrupt.9999-wal").exists())
            assertTrue(File(tempDir, "invest_life.db.corrupt.9999-shm").exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun liveDailySnapshot_storesRawCostEvenWhenDividendInventoryAdjustmentEnabled() = runTest {
        val store = InMemoryLedgerStore()
        val accountRepo = FakeAccountRepository(store)
        val cashFlowRepo = FakeCashFlowRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val divRepo = FakeDividendRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val snapshotRepo = FakeDailySnapshotRepository(store)
        val prefsRepo = FakeUserPreferencesRepository()
        prefsRepo.setAdjustCostWithDividendInventory(true)

        val date = LocalDate.of(2026, 12, 24)
        val accountId = accountRepo.upsertAccount(
            Account(name = "A", initialCapital = BigDecimal("500000"), initialDate = date.minusDays(30)),
        )
        val txId = txRepo.insert(
            Transaction(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("100"),
                fee = BigDecimal.ZERO,
                tax = BigDecimal.ZERO,
                netAmount = BigDecimal("100000"),
                date = date.minusDays(20),
            ),
        )
        lotRepo.insert(
            tw.com.investlife.domain.model.InventoryLot(
                accountId = accountId,
                stockSymbol = "2330",
                buyTxId = txId,
                originalShares = BigDecimal("1000"),
                remainingShares = BigDecimal("1000"),
                unitCost = BigDecimal("100"),
                buyDate = date.minusDays(20),
            ),
        )
        divRepo.upsert(
            Dividend(
                accountId = accountId,
                stockSymbol = "2330",
                stockName = "台積電",
                exDate = date.minusDays(10),
                payDate = date.minusDays(2),
                cashPerShare = BigDecimal("5"),
                stockPerShare = BigDecimal.ZERO,
                heldShares = BigDecimal("1000"),
                nhiFee = BigDecimal.ZERO,
                remittanceFee = BigDecimal.ZERO,
                netCash = BigDecimal("5000"),
            ),
        )
        val quoteRepo = FakeStockQuoteRepository(
            listOf(StockQuote("2330", "台積電", "TSE", BigDecimal("110"), BigDecimal("100"), BigDecimal("10"), BigDecimal("10"), quoteDate = date)),
        )
        val metricsUseCase = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            dividendRepository = divRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            applyStockSplitUseCase = ApplyStockSplitUseCase(),
            calculateTradeCostUseCase = CalculateTradeCostUseCase(),
            pledgeRepository = FakePledgeRepository(store),
        )

        val wrote = writeLiveDailySnapshots(
            valuationDate = date,
            accountRepository = accountRepo,
            stockQuoteRepository = quoteRepo,
            dailySnapshotRepository = snapshotRepo,
            calculateAccountMetricsUseCase = metricsUseCase,
        )
        assertTrue(wrote)
        val snap = snapshotRepo.getAll().single()
        // 即使開啟「以現金股利降成本」，每日快照仍存原始成本 100,000（而非 95,000）
        assertEquals(0, BigDecimal("100000").compareTo(snap.totalCost))
    }

    @Test
    fun staticBundleWorker_respectsDisabledSwitch() {
        assertFalse(StaticBundleSyncWorker.shouldRunSync(staticBundleEnabled = false))
        assertTrue(StaticBundleSyncWorker.shouldRunSync(staticBundleEnabled = true))
    }

    private companion object {
        val NOT_HANDLED = Any()
    }
}
