package tw.com.investlife

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import tw.com.investlife.data.history.DataStoreSnapshotInvalidator
import tw.com.investlife.data.local.InvestLifeDatabase
import tw.com.investlife.data.local.RoomTransactionRunner
import tw.com.investlife.data.repository.AccountRepositoryImpl
import tw.com.investlife.data.repository.CashFlowRepositoryImpl
import tw.com.investlife.data.repository.LedgerRepositoryImpl
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.Ledger
import tw.com.investlife.domain.repository.NoOpSnapshotRebuildScheduler
import tw.com.investlife.domain.repository.SnapshotInvalidator
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList

/** 使用真正的資料庫檔案，確認讀到的帳本不會混用新舊資料 */
@RunWith(AndroidJUnit4::class)
class LedgerRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val readTables = CopyOnWriteArrayList<String>()
    private val database = Room.databaseBuilder(
        ApplicationProvider.getApplicationContext(),
        InvestLifeDatabase::class.java,
        "ledger-repository-test.db",
    ).setQueryCallback(
        { sql, _ -> Regex("FROM (\\w+)").find(sql)?.let { readTables += it.groupValues[1] } },
        { it.run() },
    ).build()
    private val runner = RoomTransactionRunner(database)
    private val accounts = AccountRepositoryImpl(database.accountDao())
    private val cashFlows = CashFlowRepositoryImpl(database.cashFlowDao())
    private val ledger = LedgerRepositoryImpl(database)
    private val date = LocalDate.of(2026, 1, 2)

    @After
    fun tearDown() = database.close()

    private fun account(name: String) = Account(name = name, initialCapital = BigDecimal("1000"), initialDate = date)

    private suspend fun addAccountWithCashFlow(name: String) = runner {
        val id = accounts.upsertAccount(account(name))
        cashFlows.insert(CashFlow(accountId = id, type = CashFlowType.ADD_CAPITAL, amount = BigDecimal("500"), date = date))
    }

    /** 每次交易都同時新增一個帳戶與一筆資金異動，任何時候讀到的兩者數量都必須相同 */
    @Test
    fun concurrentTransactions_areNeverSeenHalfDone() = runBlocking {
        val seen = CopyOnWriteArrayList<Ledger>()
        val collector = launch(Dispatchers.Default) { ledger.observe().collect { seen += it } }
        withTimeout(30_000) {
            repeat(200) { addAccountWithCashFlow("帳戶$it") }
            while (seen.lastOrNull()?.accounts?.size != 200) delay(10)
        }
        collector.cancelAndJoin()

        assertTrue("應該在寫入途中讀過幾次，實際 ${seen.size} 次", seen.size > 3)
        assertEquals(emptyList<Ledger>(), seen.filter { it.accounts.size != it.cashFlows.size })
    }

    /** 帳務與「過去的市值要重算」寫在不同的檔案，仍要一起成功或一起失敗，且不可互相等待而卡住 */
    @Test
    fun ledgerChange_isRolledBackWhenRebuildMarkCannotBeStored() = runBlocking {
        val file = File(tempFolder.root, "marks.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            val marks = DataStoreSnapshotInvalidator(dataStore, NoOpSnapshotRebuildScheduler)
            suspend fun save(name: String, invalidator: SnapshotInvalidator) = runner {
                accounts.upsertAccount(account(name))
                invalidator.markDirty(date)
            }
            withTimeout(30_000) {
                (1..20).map { launch(Dispatchers.Default) { save("帳戶$it", marks) } }.joinAll()
                assertEquals(20L, marks.peek()?.generation)
                assertEquals(20, ledger.observe().first().accounts.size)

                val broken = object : SnapshotInvalidator by marks {
                    override suspend fun markDirty(fromDate: LocalDate) {
                        dataStore.edit { throw IOException("No space left on device") }
                    }
                }
                val error = runCatching { save("寫不進去的帳戶", broken) }.exceptionOrNull()
                assertTrue("$error", error is IOException)
                assertEquals(20, ledger.observe().first().accounts.size)
            }
        } finally {
            scope.cancel()
        }
    }

    /** 讀了卻沒有監看的表，變動後畫面不會更新 */
    @Test
    fun everyTableReadIsWatched() = runBlocking {
        readTables.clear()
        ledger.observe().first()

        assertEquals(LedgerRepositoryImpl.TABLES.toSet(), readTables.toSet())
    }
}
