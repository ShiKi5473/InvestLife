package tw.com.investlife

import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.data.columnSeries
import com.patrykandpatrick.vico.core.cartesian.data.lineSeries
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import tw.com.investlife.ui.analytics.charts.AnalyticsPointsExtraKey
import tw.com.investlife.ui.analytics.charts.formatAnalyticsBottomLabel
import tw.com.investlife.ui.analytics.charts.formatAnalyticsMarkerLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.data.backup.BackupManager
import tw.com.investlife.data.local.dao.AccountDao
import tw.com.investlife.data.local.dao.CashFlowDao
import tw.com.investlife.data.local.dao.DailySnapshotDao
import tw.com.investlife.data.local.dao.DividendDao
import tw.com.investlife.data.local.dao.InventoryLotDao
import tw.com.investlife.data.local.dao.StockSplitDao
import tw.com.investlife.data.local.dao.TradeLotMatchDao
import tw.com.investlife.data.local.dao.TransactionDao
import tw.com.investlife.data.local.entity.AccountEntity
import tw.com.investlife.data.local.entity.CashFlowEntity
import tw.com.investlife.data.local.entity.DailySnapshotEntity
import tw.com.investlife.data.local.entity.DividendEntity
import tw.com.investlife.data.local.entity.InventoryLotEntity
import tw.com.investlife.data.local.entity.StockSplitEntity
import tw.com.investlife.data.local.entity.TradeLotMatchEntity
import tw.com.investlife.data.local.entity.TransactionEntity
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.AssetCategory
import tw.com.investlife.domain.analytics.DonutDimension
import tw.com.investlife.domain.analytics.HoldingTrendScope
import tw.com.investlife.domain.analytics.PortfolioAnalyticsCalculator
import tw.com.investlife.domain.analytics.TaiwanAssetClassifier
import tw.com.investlife.domain.analytics.WithdrawalHealthStatus
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AccountMetrics
import tw.com.investlife.domain.model.AdjustedHoldingSummary
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

class Phase4BackupAndAnalyticsTest {

    @Test
    fun backupManager_exportValidateRestoreAndWipe_roundTripsExactBigDecimalValues() = runTest {
        val accountDao = FakeAccountDao()
        val cashFlowDao = FakeCashFlowDao()
        val txDao = FakeTransactionDao()
        val lotDao = FakeInventoryLotDao()
        val matchDao = FakeTradeLotMatchDao()
        val dividendDao = FakeDividendDao()
        val splitDao = FakeStockSplitDao()
        val snapshotDao = FakeDailySnapshotDao()

        val manager = BackupManager(
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> invoke(block: suspend () -> T): T = block()
            },
            accountDao = accountDao,
            cashFlowDao = cashFlowDao,
            transactionDao = txDao,
            inventoryLotDao = lotDao,
            tradeLotMatchDao = matchDao,
            dividendDao = dividendDao,
            stockSplitDao = splitDao,
            dailySnapshotDao = snapshotDao,
        )

        val defaultName = manager.defaultBackupFileName(LocalDateTime.of(2026, 11, 26, 15, 30))
        assertEquals("twstock_backup_20261126_1530.json", defaultName)

        accountDao.insertAll(
            listOf(
                AccountEntity(
                    id = 1L,
                    name = "永豐主力戶",
                    initialCapital = BigDecimal("1234567.89"),
                    initialDate = LocalDate.of(2026, 1, 2),
                ),
            ),
        )
        txDao.insertAll(
            listOf(
                TransactionEntity(
                    id = 10L,
                    accountId = 1L,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    tradeType = TradeType.BUY_CASH,
                    shares = BigDecimal("1000"),
                    price = BigDecimal("950.5"),
                    fee = BigDecimal("378"),
                    tax = BigDecimal.ZERO,
                    netAmount = BigDecimal("950878"),
                    date = LocalDate.of(2026, 2, 1),
                ),
            ),
        )

        val json = manager.exportBackupJson(LocalDateTime.of(2026, 11, 26, 15, 30))
        val validated = manager.validateBackupJson(json).getOrThrow()
        assertEquals(1, validated.accountCount)
        assertEquals(1, validated.transactionCount)

        // 清空後從備份還原
        manager.wipeAllAccountData()
        assertTrue(accountDao.getAll().isEmpty())
        assertTrue(txDao.getAll().isEmpty())

        manager.restoreValidatedBackup(validated)
        assertEquals(1, accountDao.getAll().size)
        assertEquals(BigDecimal("1234567.89"), accountDao.getAll().first().initialCapital)
        assertEquals(BigDecimal("950.5"), txDao.getAll().first().price)

        // Schema 版本錯誤應拒絕還原
        val invalidSchemaJson = json.replace("\"schemaVersion\": 1", "\"schemaVersion\": 99")
        assertTrue(manager.validateBackupJson(invalidSchemaJson).isFailure)
    }

    @Test
    fun analyticsCalculator_computesWithdrawalHealthAndHoldingsDistributionCorrectly() {
        val calculator = PortfolioAnalyticsCalculator()
        val today = LocalDate.of(2026, 11, 26)

        val accounts = listOf(
            Account(
                id = 1L,
                name = "主帳戶",
                initialCapital = BigDecimal("500000"),
                initialDate = LocalDate.of(2026, 1, 1),
            ),
        )
        val cashFlows = listOf(
            CashFlow(1L, 1L, CashFlowType.ADD_CAPITAL, BigDecimal("200000"), LocalDate.of(2026, 5, 1), "加碼"),
            CashFlow(2L, 1L, CashFlowType.WITHDRAW_CAPITAL, BigDecimal("50000"), LocalDate.of(2026, 9, 1), "提領本金"),
        )
        val metrics = listOf(
            AccountMetrics(
                accountPresentValue = BigDecimal("700000"),
                investedCapital = BigDecimal("650000"),
                totalReturnRatePercent = BigDecimal("10.00"),
                cashBalance = BigDecimal("100000"),
                stockMarketValue = BigDecimal("600000"),
                annualizedReturnXirrPercent = BigDecimal("12.00"),
                unrealizedPnl = BigDecimal("50000"),
                realizedPnl = BigDecimal("20000"),
                receivedCashDividend = BigDecimal("10000"),
                withdrawableProfit = BigDecimal("30000"),
                withdrawnProfit = BigDecimal.ZERO,
            ),
        )

        val fundsReport = calculator.computeFundsAnalytics(
            accounts = accounts,
            cashFlows = cashFlows,
            accountMetricsList = metrics,
            period = AnalyticsPeriod.MONTH,
            today = today,
        )
        assertEquals(WithdrawalHealthStatus.WARNING, fundsReport.healthStatus)
        assertEquals(BigDecimal("50000"), fundsReport.pendingReplenishAmount)
        assertEquals(BigDecimal("650000"), fundsReport.netInflow)

        // 商品分類與產業排除 ETF/債券驗證
        assertEquals(AssetCategory.STOCK, TaiwanAssetClassifier.classifyCategory("2330"))
        assertEquals(AssetCategory.ETF, TaiwanAssetClassifier.classifyCategory("0050"))
        assertEquals(AssetCategory.BOND, TaiwanAssetClassifier.classifyCategory("00679B"))
        assertEquals("半導體", TaiwanAssetClassifier.classifyIndustry("2330"))
        assertEquals(null, TaiwanAssetClassifier.classifyIndustry("0050"))

        val holdings = listOf(
            AdjustedHoldingSummary("2330", BigDecimal("500"), BigDecimal("800"), BigDecimal("400000"), emptyList()),
            AdjustedHoldingSummary("0050", BigDecimal("1000"), BigDecimal("180"), BigDecimal("180000"), emptyList()),
            AdjustedHoldingSummary("00679B", BigDecimal("1000"), BigDecimal("32"), BigDecimal("32000"), emptyList()),
        )
        val quotes = mapOf(
            "2330" to StockQuote("2330", "台積電", "TSE", BigDecimal("1000"), BigDecimal("990"), BigDecimal("10"), BigDecimal("1.01")),
            "0050" to StockQuote("0050", "元大台灣50", "TSE", BigDecimal("190"), BigDecimal("189"), BigDecimal("1"), BigDecimal("0.53")),
            "00679B" to StockQuote("00679B", "元大美債20年", "OTC", BigDecimal("30"), BigDecimal("30"), BigDecimal.ZERO, BigDecimal.ZERO),
        )

        val holdingsReport = calculator.computeHoldingsAnalytics(
            holdings = holdings,
            transactions = emptyList(),
            matches = emptyList(),
            snapshots = emptyList(),
            quotes = quotes,
            trendScope = HoldingTrendScope.CURRENT_HELD,
            selectedTrendSymbol = null,
            trendPeriod = AnalyticsPeriod.MONTH,
            donutDimension = DonutDimension.LOSS,
            today = today,
        )

        // 總市值 = 500,000 + 190,000 + 30,000 = 720,000
        assertEquals(BigDecimal("720000"), holdingsReport.totalMarketValue)
        // 產業分布僅應包含台積電（半導體 100%），自動排除 0050 與 00679B
        assertEquals(1, holdingsReport.industryDistribution.size)
        assertEquals("半導體", holdingsReport.industryDistribution.first().label)
        assertEquals(BigDecimal("100.00"), holdingsReport.industryDistribution.first().ratioPercent)
        // 虧損維度僅 00679B 虧損 2,000
        assertEquals(1, holdingsReport.donutSlices.size)
        assertEquals("00679B", holdingsReport.donutSlices.first().symbol)
        assertEquals(BigDecimal("2000"), holdingsReport.donutTotal)
        assertFalse(holdingsReport.top1RatioPercent < BigDecimal("40"))
    }

    @Test
    fun analyticsPeriodSwitch_monthToYearTransitionNeverProducesEmptyAxisOrMarkerLabels() = runTest {
        val calculator = PortfolioAnalyticsCalculator()
        val today = LocalDate.of(2026, 11, 27)
        val accounts = listOf(
            Account(
                id = 1L,
                name = "國泰證券",
                initialCapital = BigDecimal("264301"),
                initialDate = LocalDate.of(2023, 1, 1),
            ),
        )
        val cashFlows = listOf(
            CashFlow(1L, 1L, CashFlowType.ADD_CAPITAL, BigDecimal("65259"), LocalDate.of(2026, 6, 1)),
            CashFlow(2L, 1L, CashFlowType.WITHDRAW_PROFIT, BigDecimal("74483"), LocalDate.of(2026, 11, 24)),
        )
        val metricsList = listOf(
            AccountMetrics(
                accountPresentValue = BigDecimal("350000"),
                investedCapital = BigDecimal("329560"),
                totalReturnRatePercent = BigDecimal("28.80"),
                cashBalance = BigDecimal("32153"),
                stockMarketValue = BigDecimal("317847"),
                annualizedReturnXirrPercent = BigDecimal("18.50"),
                unrealizedPnl = BigDecimal("28177"),
                realizedPnl = BigDecimal("74453"),
                receivedCashDividend = BigDecimal("30"),
                withdrawableProfit = BigDecimal("0"),
                withdrawnProfit = BigDecimal("74483"),
            ),
        )

        val monthReport = calculator.computeFundsAnalytics(accounts, cashFlows, metricsList, AnalyticsPeriod.MONTH, today)
        val quarterReport = calculator.computeFundsAnalytics(accounts, cashFlows, metricsList, AnalyticsPeriod.QUARTER, today)
        val yearReport = calculator.computeFundsAnalytics(accounts, cashFlows, metricsList, AnalyticsPeriod.YEAR, today)

        assertEquals(6, monthReport.periodFlowSeries.size)
        assertEquals(6, quarterReport.periodFlowSeries.size)
        assertEquals(5, yearReport.periodFlowSeries.size)
        assertEquals(listOf("2022", "2023", "2024", "2025", "2026"), yearReport.periodFlowSeries.map { it.label })
        assertEquals(BigDecimal("264301"), yearReport.cumulativeCapitalSeries[1].value)
        assertEquals(BigDecimal("255077"), yearReport.cumulativeCapitalSeries.last().value)

        val monthPoints = monthReport.periodFlowSeries
        val yearPoints = yearReport.periodFlowSeries

        // 模擬 Vico 切換期間動畫中查詢任何 x 值（含尚未同步的新舊長度交界與小數位置 x=5.0、-1.0、0.5、6.0）皆絕不回傳空字串
        val probeXValues = listOf(-1.0, 0.0, 0.5, 1.0, 2.0, 3.0, 4.0, 4.5, 5.0, 6.0)
        for (x in probeXValues) {
            val preCommitLabel = formatAnalyticsBottomLabel(monthPoints, yearPoints, x)
            val postCommitLabel = formatAnalyticsBottomLabel(yearPoints, yearPoints, x)
            assertTrue("Expected non-empty label before commit at x=$x", preCommitLabel.isNotEmpty())
            assertTrue("Expected non-empty label after commit at x=$x", postCommitLabel.isNotEmpty())
        }
        assertEquals("2022", formatAnalyticsBottomLabel(yearPoints, yearPoints, 0.0).toString())
        assertEquals("2026", formatAnalyticsBottomLabel(yearPoints, yearPoints, 4.0).toString())

        val staleMarker = formatAnalyticsMarkerLabel(yearPoints, yearPoints, xIndex = 5, primaryLabel = "期間淨流入", isPrivacyMode = false)
        assertTrue(staleMarker.isNotEmpty())

        // 驗證 Vico CartesianChartModelProducer 由 6 點（月）切至 5 點（年）並寫入 ExtraStore 不會例外
        val producer = CartesianChartModelProducer()
        producer.runTransaction {
            columnSeries { series(monthPoints.map { it.value.toDouble() }) }
            extras { it[AnalyticsPointsExtraKey] = monthPoints }
        }
        producer.runTransaction {
            columnSeries { series(yearPoints.map { it.value.toDouble() }) }
            extras { it[AnalyticsPointsExtraKey] = yearPoints }
        }
        producer.runTransaction {
            lineSeries { series(yearPoints.map { it.value.toDouble() }) }
            extras { it[AnalyticsPointsExtraKey] = yearPoints }
        }
    }
}

private class FakeAccountDao : AccountDao {
    private val items = mutableListOf<AccountEntity>()
    override fun observeAll(): Flow<List<AccountEntity>> = MutableStateFlow(items.toList())
    override suspend fun getAll(): List<AccountEntity> = items.toList()
    override suspend fun getById(accountId: Long): AccountEntity? = items.firstOrNull { it.id == accountId }
    override suspend fun upsert(account: AccountEntity): Long { items.add(account); return account.id }
    override suspend fun insertAll(accounts: List<AccountEntity>) { items.addAll(accounts) }
    override suspend fun deleteById(accountId: Long) { items.removeAll { it.id == accountId } }
    override suspend fun deleteAll() { items.clear() }
}

private class FakeCashFlowDao : CashFlowDao {
    private val items = mutableListOf<CashFlowEntity>()
    override fun observeAll(): Flow<List<CashFlowEntity>> = MutableStateFlow(items.toList())
    override suspend fun getAll(): List<CashFlowEntity> = items.toList()
    override fun observeByAccount(accountId: Long): Flow<List<CashFlowEntity>> = MutableStateFlow(emptyList())
    override suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<CashFlowEntity> = emptyList()
    override suspend fun insert(cashFlow: CashFlowEntity): Long { items.add(cashFlow); return cashFlow.id }
    override suspend fun insertAll(cashFlows: List<CashFlowEntity>) { items.addAll(cashFlows) }
    override suspend fun updateGroupId(id: Long, groupId: Long) {
        val idx = items.indexOfFirst { it.id == id }
        if (idx >= 0) items[idx] = items[idx].copy(groupId = groupId)
    }
    override suspend fun getGroupIdById(id: Long): Long? = items.firstOrNull { it.id == id }?.groupId
    override suspend fun deleteByGroupId(groupId: Long) { items.removeAll { it.groupId == groupId } }
    override suspend fun deleteById(id: Long) { items.removeAll { it.id == id } }
    override suspend fun deleteAll() { items.clear() }
}

private class FakeTransactionDao : TransactionDao {
    private val items = mutableListOf<TransactionEntity>()
    override fun observeAll(): Flow<List<TransactionEntity>> = MutableStateFlow(items.toList())
    override suspend fun getAll(): List<TransactionEntity> = items.toList()
    override fun observeRecent(limit: Int): Flow<List<TransactionEntity>> = MutableStateFlow(emptyList())
    override fun observeByAccount(accountId: Long): Flow<List<TransactionEntity>> = MutableStateFlow(emptyList())
    override suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<TransactionEntity> = emptyList()
    override suspend fun getByIds(ids: List<Long>): List<TransactionEntity> = emptyList()
    override suspend fun insert(transaction: TransactionEntity): Long { items.add(transaction); return transaction.id }
    override suspend fun insertAll(transactions: List<TransactionEntity>) { items.addAll(transactions) }
    override suspend fun deleteById(id: Long) { items.removeAll { it.id == id } }
    override suspend fun deleteAll() { items.clear() }
}

private class FakeInventoryLotDao : InventoryLotDao {
    private val items = mutableListOf<InventoryLotEntity>()
    override fun observeAll(): Flow<List<InventoryLotEntity>> = MutableStateFlow(items.toList())
    override suspend fun getAll(): List<InventoryLotEntity> = items.toList()
    override fun observeByAccount(accountId: Long): Flow<List<InventoryLotEntity>> = MutableStateFlow(emptyList())
    override suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<InventoryLotEntity> = emptyList()
    override suspend fun getByAccountAndSymbol(accountId: Long, stockSymbol: String): List<InventoryLotEntity> = emptyList()
    override suspend fun getByIds(ids: List<Long>): List<InventoryLotEntity> = emptyList()
    override suspend fun getByBuyTxId(buyTxId: Long): InventoryLotEntity? = items.firstOrNull { it.buyTxId == buyTxId }
    override suspend fun insert(lot: InventoryLotEntity): Long { items.add(lot); return lot.id }
    override suspend fun insertAll(lots: List<InventoryLotEntity>) { items.addAll(lots) }
    override suspend fun updateAll(lots: List<InventoryLotEntity>) {}
    override suspend fun updateSortOrderForSymbol(accountId: Long, stockSymbol: String, sortOrder: Int) {}
    override suspend fun deleteAll() { items.clear() }
}

private class FakeTradeLotMatchDao : TradeLotMatchDao {
    private val items = mutableListOf<TradeLotMatchEntity>()
    override fun observeAll(): Flow<List<TradeLotMatchEntity>> = MutableStateFlow(items.toList())
    override suspend fun getAll(): List<TradeLotMatchEntity> = items.toList()
    override fun observeByAccount(accountId: Long): Flow<List<TradeLotMatchEntity>> = MutableStateFlow(emptyList())
    override suspend fun insertAll(matches: List<TradeLotMatchEntity>) { items.addAll(matches) }
    override suspend fun deleteAll() { items.clear() }
}

private class FakeDividendDao : DividendDao {
    private val items = mutableListOf<DividendEntity>()
    override fun observeAll(): Flow<List<DividendEntity>> = MutableStateFlow(items.toList())
    override suspend fun getAll(): List<DividendEntity> = items.toList()
    override fun observeByAccount(accountId: Long): Flow<List<DividendEntity>> = MutableStateFlow(emptyList())
    override suspend fun getById(id: Long): DividendEntity? = items.firstOrNull { it.id == id }
    override suspend fun getByAccountUpToPayDate(accountId: Long, upToDate: LocalDate): List<DividendEntity> = emptyList()
    override suspend fun upsert(dividend: DividendEntity): Long { items.add(dividend); return dividend.id }
    override suspend fun insertAll(dividends: List<DividendEntity>) { items.addAll(dividends) }
    override suspend fun deleteById(id: Long) { items.removeAll { it.id == id } }
    override suspend fun deleteAll() { items.clear() }
}

private class FakeStockSplitDao : StockSplitDao {
    private val items = mutableListOf<StockSplitEntity>()
    override fun observeAll(): Flow<List<StockSplitEntity>> = MutableStateFlow(items.toList())
    override suspend fun getAll(): List<StockSplitEntity> = items.toList()
    override suspend fun getForSymbolUpTo(stockSymbol: String, upToDate: LocalDate): List<StockSplitEntity> = emptyList()
    override suspend fun getAllUpTo(upToDate: LocalDate): List<StockSplitEntity> = emptyList()
    override suspend fun upsert(split: StockSplitEntity): Long { items.add(split); return split.id }
    override suspend fun insertAll(splits: List<StockSplitEntity>) { items.addAll(splits) }
    override suspend fun deleteById(id: Long) { items.removeAll { it.id == id } }
    override suspend fun deleteAll() { items.clear() }
}

private class FakeDailySnapshotDao : DailySnapshotDao {
    private val items = mutableListOf<DailySnapshotEntity>()
    override fun observeAll(): Flow<List<DailySnapshotEntity>> = MutableStateFlow(items.toList())
    override suspend fun getAll(): List<DailySnapshotEntity> = items.toList()
    override fun observeByAccount(accountId: Long): Flow<List<DailySnapshotEntity>> = MutableStateFlow(emptyList())
    override suspend fun upsert(snapshot: DailySnapshotEntity) { items.add(snapshot) }
    override suspend fun insertAll(snapshots: List<DailySnapshotEntity>) { items.addAll(snapshots) }
    override suspend fun deleteAll() { items.clear() }
}
