package tw.com.investlife

import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.data.columnSeries
import com.patrykandpatrick.vico.core.cartesian.data.lineSeries
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.data.backup.BackupManager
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
import tw.com.investlife.data.local.dao.StockSplitDao
import tw.com.investlife.data.local.dao.TradeLotMatchDao
import tw.com.investlife.data.local.dao.TransactionDao
import tw.com.investlife.data.local.entity.AccountEntity
import tw.com.investlife.data.local.entity.BundleFileStateEntity
import tw.com.investlife.data.local.entity.CashFlowEntity
import tw.com.investlife.data.local.entity.CreditLoanEntity
import tw.com.investlife.data.local.entity.CreditLoanPaymentEntity
import tw.com.investlife.data.local.entity.CreditLoanRateTierEntity
import tw.com.investlife.data.local.entity.DailySnapshotEntity
import tw.com.investlife.data.local.entity.DividendEntity
import tw.com.investlife.data.local.entity.EtfSectorWeightEntity
import tw.com.investlife.data.local.entity.EtfTopHoldingEntity
import tw.com.investlife.data.local.entity.InventoryLotEntity
import tw.com.investlife.data.local.entity.MarketHolidayEntity
import tw.com.investlife.data.local.entity.MarketMetadataEntity
import tw.com.investlife.data.local.entity.PledgeCollateralEntity
import tw.com.investlife.data.local.entity.PledgeLoanEntity
import tw.com.investlife.data.local.entity.PledgeLoanEventEntity
import tw.com.investlife.data.local.entity.PriceHistoryFetchLogEntity
import tw.com.investlife.data.local.entity.RecurringOccurrenceEntity
import tw.com.investlife.data.local.entity.RecurringScheduleEntity
import tw.com.investlife.data.local.entity.StockPriceHistoryEntity
import tw.com.investlife.data.local.entity.StockSplitEntity
import tw.com.investlife.data.local.entity.TradeLotMatchEntity
import tw.com.investlife.data.local.entity.TransactionEntity
import tw.com.investlife.data.local.entity.UserMetadataOverrideEntity
import tw.com.investlife.domain.analytics.AnalyticsPeriod
import tw.com.investlife.domain.analytics.AssetCategory
import tw.com.investlife.domain.analytics.DiagnosticThresholds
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
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.IncomeCoverageBasis
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.RecurringExecutionMode
import tw.com.investlife.domain.model.RecurringFrequencyType
import tw.com.investlife.domain.model.RecurringHolidayPolicy
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.ui.analytics.charts.AnalyticsPointsExtraKey
import tw.com.investlife.ui.analytics.charts.formatAnalyticsBottomLabel
import tw.com.investlife.ui.analytics.charts.formatAnalyticsMarkerLabel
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
        val pledgeDao = FakePledgeDao()
        val priceHistoryDao = FakeStockPriceHistoryDao()
        priceHistoryDao.upsertCloses(
            listOf(
                StockPriceHistoryEntity("00631L", LocalDate.of(2024, 6, 3), BigDecimal("217.70")),
                StockPriceHistoryEntity("00631L", LocalDate.of(2024, 6, 4), BigDecimal("219.35")),
            ),
        )
        priceHistoryDao.upsertFetchLog(PriceHistoryFetchLogEntity("00631L", "2024-06", 1_717_200_000_000L))
        val prefsRepo = FakeUserPreferencesRepository()
        prefsRepo.setAdjustCostWithDividendInventory(true)
        prefsRepo.setFeeRoundingMode(FeeRoundingMode.HALF_UP)
        prefsRepo.setYahooFallbackEnabled(true)

        val marketBundleDao = FakeMarketBundleDao()
        marketBundleDao.upsertUserOverride(
            UserMetadataOverrideEntity(
                symbol = "00631L",
                industryName = "ETF",
                etfScope = "BROAD_EQUITY",
                exposureMultiplier = BigDecimal("2"),
                proxySymbol = "0050",
                note = "手動對應",
            ),
        )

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
            pledgeDao = pledgeDao,
            userPreferencesRepository = prefsRepo,
            stockPriceHistoryDao = priceHistoryDao,
            marketBundleDao = marketBundleDao,
            creditLoanDao = FakeCreditLoanDao(),
            recurringScheduleDao = FakeRecurringScheduleDao(),
            stockQuoteCacheDao = FakeStockQuoteCacheDao(),
            snapshotWriteLock = tw.com.investlife.data.history.SnapshotWriteLock(),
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
        pledgeDao.insertAllLoans(
            listOf(
                PledgeLoanEntity(
                    id = 20L,
                    accountId = 1L,
                    lender = "元大證金",
                    loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                    annualRate = BigDecimal("0.0225"),
                    warningRatio = BigDecimal("150"),
                    callRatio = BigDecimal("130"),
                    startDate = LocalDate.of(2026, 3, 1),
                    status = PledgeLoanStatus.ACTIVE,
                ),
            ),
        )
        pledgeDao.insertAllCollaterals(
            listOf(
                PledgeCollateralEntity(
                    id = 30L,
                    loanId = 20L,
                    stockSymbol = "2330",
                    stockName = "台積電",
                    shares = BigDecimal("500"),
                    source = PledgeCollateralSource.ACCOUNT_INVENTORY,
                    sourceAccountId = 1L,
                    pledgedDate = LocalDate.of(2026, 3, 1),
                ),
            ),
        )
        pledgeDao.insertAllEvents(
            listOf(
                PledgeLoanEventEntity(
                    id = 40L,
                    loanId = 20L,
                    type = PledgeLoanEventType.DRAW,
                    amount = BigDecimal("250000"),
                    date = LocalDate.of(2026, 3, 1),
                    affectsAccountCash = true,
                ),
            ),
        )

        val json = manager.exportBackupJson(LocalDateTime.of(2026, 11, 26, 15, 30))
        val validated = manager.validateBackupJson(json).getOrThrow()
        assertEquals(3, validated.schemaVersion)
        assertEquals(1, validated.accountCount)
        assertEquals(1, validated.transactionCount)

        // 清空後從備份還原
        manager.wipeAllAccountData()
        assertTrue(accountDao.getAll().isEmpty())
        assertTrue(txDao.getAll().isEmpty())
        assertTrue(pledgeDao.getAllLoans().isEmpty())
        prefsRepo.setAdjustCostWithDividendInventory(false)
        prefsRepo.setFeeRoundingMode(FeeRoundingMode.FLOOR)
        prefsRepo.setYahooFallbackEnabled(false)
        assertTrue(marketBundleDao.getAllUserOverrides().isEmpty())

        // 清除帳戶資料不影響逐日收盤價（市場資料）；模擬還原前手機上的收盤價已不同
        assertEquals(2, priceHistoryDao.getAllCloses().size)
        priceHistoryDao.deleteAllCloses()
        priceHistoryDao.upsertCloses(listOf(StockPriceHistoryEntity("0050", LocalDate.of(2026, 1, 2), BigDecimal("50"))))

        manager.restoreValidatedBackup(validated)
        // 逐日收盤價與下載紀錄以備份內容整批取代，價格精度完全保留
        assertEquals(
            listOf("217.70", "219.35"),
            priceHistoryDao.getAllCloses().map { it.close.toPlainString() },
        )
        assertTrue(priceHistoryDao.getAllCloses().all { it.symbol == "00631L" })
        assertEquals(listOf("2024-06"), priceHistoryDao.getFetchLog().map { it.yearMonth })
        assertEquals(1, accountDao.getAll().size)
        assertEquals(BigDecimal("1234567.89"), accountDao.getAll().first().initialCapital)
        assertEquals(BigDecimal("950.5"), txDao.getAll().first().price)
        assertEquals(1, pledgeDao.getAllLoans().size)
        assertEquals(1, pledgeDao.getAllCollaterals().size)
        assertEquals(1, pledgeDao.getAllEvents().size)
        assertTrue(prefsRepo.getSnapshot().adjustCostWithDividendInventory)
        assertEquals(FeeRoundingMode.HALF_UP, prefsRepo.getSnapshot().feeRoundingMode)
        assertTrue(prefsRepo.getSnapshot().yahooFallbackEnabled)
        assertEquals(1, marketBundleDao.getAllUserOverrides().size)
        val restoredOverride = marketBundleDao.getAllUserOverrides().single()
        assertEquals("00631L", restoredOverride.symbol)
        assertEquals("0050", restoredOverride.proxySymbol)
        assertEquals(0, BigDecimal("2").compareTo(restoredOverride.exposureMultiplier))
        assertEquals("手動對應", restoredOverride.note)

        // 自訂證券屬性的 exposureMultiplier 若無法解析成數值，須拒絕還原
        val badMultiplierJson = json.replace("\"exposureMultiplier\": \"2\"", "\"exposureMultiplier\": \"not-a-number\"")
        assertTrue(manager.validateBackupJson(badMultiplierJson).isFailure)

        // Schema 版本錯誤應拒絕還原
        val invalidSchemaJson = json.replace("\"schemaVersion\": 3", "\"schemaVersion\": 99")
        assertTrue(manager.validateBackupJson(invalidSchemaJson).isFailure)

        // v1 舊備份格式向下相容（無質押資料與 preferences）
        val v1Json = """
            {
              "schemaVersion": 1,
              "exportedAt": "2026-10-01T10:00",
              "accounts": [{
                "id": 1, "name": "舊帳戶", "initialCapital": "100000", "initialDate": "2026-01-01",
                "feeDiscount": "0.6", "minFeeRegular": "20", "minFeeOddLot": "1",
                "marginRate": "0.06", "shortRate": "0.002", "shortFeeRate": "0.0008",
                "includeInSummary": true, "sortOrder": 0
              }]
            }
        """.trimIndent()
        val validatedV1 = manager.validateBackupJson(v1Json).getOrThrow()
        assertEquals(1, validatedV1.schemaVersion)
        assertTrue(validatedV1.payload.userMetadataOverrides.isEmpty())
        assertEquals(false, validatedV1.payload.preferences?.yahooFallbackEnabled ?: false)

        // 重複 ID、負數金額、斷裂參照皆須拒絕還原
        val duplicateIdJson = """
            {
              "schemaVersion": 2,
              "exportedAt": "2026-11-26T15:30",
              "accounts": [
                {"id": 1, "name": "A", "initialCapital": "1000", "initialDate": "2026-01-01", "feeDiscount": "0.6", "minFeeRegular": "20", "minFeeOddLot": "1", "marginRate": "0.06", "shortRate": "0.002", "shortFeeRate": "0.0008", "includeInSummary": true, "sortOrder": 0},
                {"id": 1, "name": "B", "initialCapital": "1000", "initialDate": "2026-01-01", "feeDiscount": "0.6", "minFeeRegular": "20", "minFeeOddLot": "1", "marginRate": "0.06", "shortRate": "0.002", "shortFeeRate": "0.0008", "includeInSummary": true, "sortOrder": 1}
              ]
            }
        """.trimIndent()
        assertTrue(manager.validateBackupJson(duplicateIdJson).isFailure)

        val nonPositiveCashFlowJson = """
            {
              "schemaVersion": 2,
              "exportedAt": "2026-11-26T15:30",
              "accounts": [{"id": 1, "name": "A", "initialCapital": "1000", "initialDate": "2026-01-01", "feeDiscount": "0.6", "minFeeRegular": "20", "minFeeOddLot": "1", "marginRate": "0.06", "shortRate": "0.002", "shortFeeRate": "0.0008", "includeInSummary": true, "sortOrder": 0}],
              "cashFlows": [{"id": 1, "accountId": 1, "type": "ADD_CAPITAL", "amount": "0", "date": "2026-01-02"}]
            }
        """.trimIndent()
        assertTrue(manager.validateBackupJson(nonPositiveCashFlowJson).isFailure)

        val brokenPledgeRefJson = """
            {
              "schemaVersion": 2,
              "exportedAt": "2026-11-26T15:30",
              "accounts": [{"id": 1, "name": "A", "initialCapital": "1000", "initialDate": "2026-01-01", "feeDiscount": "0.6", "minFeeRegular": "20", "minFeeOddLot": "1", "marginRate": "0.06", "shortRate": "0.002", "shortFeeRate": "0.0008", "includeInSummary": true, "sortOrder": 0}],
              "pledgeLoanEvents": [{"id": 1, "loanId": 999, "type": "DRAW", "amount": "5000", "date": "2026-01-02"}]
            }
        """.trimIndent()
        assertTrue(manager.validateBackupJson(brokenPledgeRefJson).isFailure)

        // 與 domain init 規則一致：還原後會讓讀取拋例外的資料必須在驗證階段擋下
        val accountJson = """{"id": 1, "name": "A", "initialCapital": "1000", "initialDate": "2026-01-01", "feeDiscount": "0.6", "minFeeRegular": "20", "minFeeOddLot": "1", "marginRate": "0.06", "shortRate": "0.002", "shortFeeRate": "0.0008", "includeInSummary": true, "sortOrder": 0}"""
        val longNoteJson = """
            {"schemaVersion": 2, "exportedAt": "2026-11-26T15:30", "accounts": [$accountJson],
             "cashFlows": [{"id": 1, "accountId": 1, "type": "ADD_CAPITAL", "amount": "100", "date": "2026-01-02", "note": "一二三四五六七八九十一"}]}
        """.trimIndent()
        assertTrue(manager.validateBackupJson(longNoteJson).isFailure)

        val zeroSplitJson = """
            {"schemaVersion": 2, "exportedAt": "2026-11-26T15:30", "accounts": [$accountJson],
             "stockSplits": [{"id": 1, "stockSymbol": "0050", "effectiveDate": "2025-06-18", "numerator": "4", "denominator": "0"}]}
        """.trimIndent()
        assertTrue(manager.validateBackupJson(zeroSplitJson).isFailure)

        val overRemainingLotJson = """
            {"schemaVersion": 2, "exportedAt": "2026-11-26T15:30", "accounts": [$accountJson],
             "transactions": [{"id": 1, "accountId": 1, "stockSymbol": "2330", "stockName": "", "tradeType": "BUY_CASH", "shares": "1000", "price": "500", "fee": "0", "tax": "0", "netAmount": "500000", "date": "2026-01-02"}],
             "inventoryLots": [{"id": 1, "accountId": 1, "stockSymbol": "2330", "buyTxId": 1, "originalShares": "1000", "remainingShares": "1200", "unitCost": "500", "buyDate": "2026-01-02"}]}
        """.trimIndent()
        assertTrue(manager.validateBackupJson(overRemainingLotJson).isFailure)

        // 逐日收盤價：價格需大於 0、代號與日期不可重複
        val badCloseJson = """
            {"schemaVersion": 2, "exportedAt": "2026-11-26T15:30", "accounts": [$accountJson],
             "stockPriceHistory": [{"symbol": "0050", "date": "2026-01-02", "close": "0"}]}
        """.trimIndent()
        assertTrue(manager.validateBackupJson(badCloseJson).isFailure)
        val duplicateCloseJson = """
            {"schemaVersion": 2, "exportedAt": "2026-11-26T15:30", "accounts": [$accountJson],
             "stockPriceHistory": [{"symbol": "0050", "date": "2026-01-02", "close": "50"}, {"symbol": "0050", "date": "2026-01-02", "close": "51"}]}
        """.trimIndent()
        assertTrue(manager.validateBackupJson(duplicateCloseJson).isFailure)

        // 舊版備份（沒有逐日收盤價）還原時保留手機上現有的收盤價
        val beforeLegacyRestore = priceHistoryDao.getAllCloses()
        val legacy = manager.validateBackupJson(
            """{"schemaVersion": 2, "exportedAt": "2026-11-26T15:30", "accounts": [$accountJson]}""",
        ).getOrThrow()
        manager.restoreValidatedBackup(legacy)
        assertEquals(beforeLegacyRestore, priceHistoryDao.getAllCloses())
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
        assertEquals(AssetCategory.BOND, TaiwanAssetClassifier.classifyCategory("00981D"))
        assertEquals(AssetCategory.ETF, TaiwanAssetClassifier.classifyCategory("00981A"))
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
            dailyValues = emptyList(),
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

    private fun fundsReport(
        cashFlows: List<CashFlow>,
        tradePnl: String = "0",
        loanInterest: String = "0",
        transactions: List<Transaction> = emptyList(),
        unassignedCredit: String = "0",
    ) = PortfolioAnalyticsCalculator().computeFundsAnalytics(
        accounts = listOf(
            Account(id = 1L, name = "主帳戶", initialCapital = BigDecimal("500000"), initialDate = LocalDate.of(2026, 1, 1)),
        ),
        cashFlows = cashFlows,
        accountMetricsList = listOf(
            AccountMetrics(
                accountPresentValue = BigDecimal("520000"),
                investedCapital = BigDecimal("500000"),
                totalReturnRatePercent = BigDecimal.ZERO,
                cashBalance = BigDecimal("520000"),
                stockMarketValue = BigDecimal.ZERO,
                annualizedReturnXirrPercent = null,
                unrealizedPnl = BigDecimal.ZERO,
                realizedPnl = BigDecimal(tradePnl),
                receivedCashDividend = BigDecimal.ZERO,
                withdrawableProfit = BigDecimal("1"),
                withdrawnProfit = BigDecimal.ZERO,
                loanInterestPaid = BigDecimal(loanInterest),
            ),
        ),
        period = AnalyticsPeriod.MONTH,
        today = LocalDate.of(2026, 11, 26),
        transactions = transactions,
        unassignedCreditLoanOutstanding = BigDecimal(unassignedCredit),
    )

    private fun flow(type: CashFlowType, amount: String, month: Int, day: Int = 1) =
        CashFlow(accountId = 1L, type = type, amount = BigDecimal(amount), date = LocalDate.of(2026, month, day))

    @Test
    fun fundsAnalytics_capitalPutBackAfterWithdrawal_reducesAndClearsTheWarning() {
        val withdrawal = flow(CashFlowType.WITHDRAW_CAPITAL, "100000", month = 3)
        val partial = fundsReport(listOf(flow(CashFlowType.ADD_CAPITAL, "60000", month = 5), withdrawal))
        assertEquals(WithdrawalHealthStatus.WARNING, partial.healthStatus)
        assertEquals(BigDecimal("40000"), partial.pendingReplenishAmount)

        for (type in listOf(CashFlowType.ADD_CAPITAL, CashFlowType.REPLENISH)) {
            // 同一天補回也算
            val restored = fundsReport(listOf(flow(type, "100000", month = 3), withdrawal))
            assertEquals(WithdrawalHealthStatus.HEALTHY, restored.healthStatus)
            assertEquals(0, restored.pendingReplenishAmount.signum())
            assertEquals(BigDecimal("100000"), restored.withdrawnCapitalTotal)
        }
    }

    @Test
    fun fundsAnalytics_replenish_coversOverdrawnProfitThenCapital() {
        // 已實現 30,000 卻提領盈餘 50,000（超領 20,000），另提領本金 100,000
        val withdrawals = listOf(
            flow(CashFlowType.WITHDRAW_PROFIT, "50000", month = 2),
            flow(CashFlowType.WITHDRAW_CAPITAL, "100000", month = 3),
        )
        assertEquals(BigDecimal("120000"), fundsReport(withdrawals, tradePnl = "30000").pendingReplenishAmount)

        val replenished = fundsReport(withdrawals + flow(CashFlowType.REPLENISH, "110000", month = 4), tradePnl = "30000")
        assertEquals(BigDecimal("10000"), replenished.pendingReplenishAmount)
        assertEquals(BigDecimal("30000"), replenished.withdrawnProfitNet)

        // 用「新增本金」補回超領的盈餘也算；超過的部分是新本金，不會再減少已提領盈餘
        val overdrawn = flow(CashFlowType.WITHDRAW_PROFIT, "50000", month = 2)
        val addedBack = fundsReport(listOf(overdrawn, flow(CashFlowType.ADD_CAPITAL, "90000", month = 4)), tradePnl = "30000")
        assertEquals(0, addedBack.pendingReplenishAmount.signum())
        assertEquals(WithdrawalHealthStatus.HEALTHY, addedBack.healthStatus)
        assertEquals(BigDecimal("30000"), addedBack.withdrawnProfitNet)
    }

    @Test
    fun fundsAnalytics_marginInterestAlreadyInRealizedPnl_isNotDeductedAgain() {
        val marginSell = Transaction(
            accountId = 1L,
            stockSymbol = "2330",
            stockName = "台積電",
            tradeType = TradeType.SELL_MARGIN,
            shares = BigDecimal("1000"),
            price = BigDecimal("110"),
            fee = BigDecimal.ZERO,
            tax = BigDecimal.ZERO,
            netAmount = BigDecimal("110000"),
            date = LocalDate.of(2026, 7, 1),
            interest = BigDecimal("1849"),
        )
        val report = fundsReport(
            cashFlows = listOf(flow(CashFlowType.WITHDRAW_PROFIT, "10000", month = 8)),
            tradePnl = "10000",
            loanInterest = "1849",
            transactions = listOf(marginSell),
        )
        assertEquals(0, report.pendingReplenishAmount.signum())
        assertEquals(WithdrawalHealthStatus.HEALTHY, report.healthStatus)
    }

    @Test
    fun fundsAnalytics_unassignedCreditLoan_isDeductedFromNetAssets() {
        val report = fundsReport(emptyList(), unassignedCredit = "200000")
        assertEquals(BigDecimal("320000"), report.totalNetAssetValue)
        assertEquals(BigDecimal("200000"), report.totalLiabilities)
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

    @Test
    fun creditLoanBackup_roundTripsAndRejectsInvalidPayloads() = runTest {
        val accountDao = FakeAccountDao()
        val creditLoanDao = FakeCreditLoanDao()
        val prefsRepo = FakeUserPreferencesRepository()
        prefsRepo.setIncomeCoverageBasis(IncomeCoverageBasis.PRINCIPAL_AND_INTEREST)
        prefsRepo.setDiagnosticThresholds(
            DiagnosticThresholds(
                runwayWarningMonths = BigDecimal("8"),
                runwayDangerMonths = BigDecimal("4"),
                negativeCarryEnabled = false,
                negativeCarryTolerancePercent = BigDecimal("-1.5"),
            ),
        )

        val manager = BackupManager(
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> invoke(block: suspend () -> T): T = block()
            },
            accountDao = accountDao,
            cashFlowDao = FakeCashFlowDao(),
            transactionDao = FakeTransactionDao(),
            inventoryLotDao = FakeInventoryLotDao(),
            tradeLotMatchDao = FakeTradeLotMatchDao(),
            dividendDao = FakeDividendDao(),
            stockSplitDao = FakeStockSplitDao(),
            dailySnapshotDao = FakeDailySnapshotDao(),
            pledgeDao = FakePledgeDao(),
            userPreferencesRepository = prefsRepo,
            stockPriceHistoryDao = FakeStockPriceHistoryDao(),
            marketBundleDao = FakeMarketBundleDao(),
            creditLoanDao = creditLoanDao,
            recurringScheduleDao = FakeRecurringScheduleDao(),
            stockQuoteCacheDao = FakeStockQuoteCacheDao(),
            snapshotWriteLock = tw.com.investlife.data.history.SnapshotWriteLock(),
        )

        accountDao.insertAll(
            listOf(AccountEntity(id = 1L, name = "證券戶", initialCapital = BigDecimal("500000"), initialDate = LocalDate.of(2026, 1, 1))),
        )
        creditLoanDao.insertAllLoans(
            listOf(
                CreditLoanEntity(
                    id = 10L,
                    name = "一般信貸",
                    bank = "國泰世華",
                    principal = BigDecimal("600000"),
                    originationFee = BigDecimal("3000"),
                    startDate = LocalDate.of(2026, 1, 10),
                    termMonths = 36,
                    paymentDay = 10,
                    depositAccountId = 1L,
                ),
            ),
        )
        creditLoanDao.insertAllRateTiers(
            listOf(
                CreditLoanRateTierEntity(loanId = 10L, fromPeriod = 1, annualRate = BigDecimal("0.025")),
                CreditLoanRateTierEntity(loanId = 10L, fromPeriod = 13, annualRate = BigDecimal("0.032")),
            ),
        )
        creditLoanDao.insertAllPayments(
            listOf(
                CreditLoanPaymentEntity(
                    id = 100L,
                    loanId = 10L,
                    periodNo = 1,
                    paidDate = LocalDate.of(2026, 2, 10),
                    principal = BigDecimal("16000"),
                    interest = BigDecimal("1250"),
                    penalty = BigDecimal.ZERO,
                    fee = BigDecimal.ZERO,
                    fundSource = CreditLoanFundSource.ACCOUNT_CASH,
                ),
            ),
        )

        val json = manager.exportBackupJson(LocalDateTime.of(2026, 6, 1, 12, 0))
        val validated = manager.validateBackupJson(json).getOrThrow()

        manager.wipeAllAccountData()
        assertTrue(creditLoanDao.getAllLoans().isEmpty())

        manager.restoreValidatedBackup(validated)
        assertEquals(1, creditLoanDao.getAllLoans().size)
        assertEquals(2, creditLoanDao.getAllRateTiers().size)
        assertEquals(1, creditLoanDao.getAllPayments().size)
        val restoredPrefs = prefsRepo.getSnapshot()
        assertEquals(IncomeCoverageBasis.PRINCIPAL_AND_INTEREST, restoredPrefs.incomeCoverageBasis)
        assertEquals(0, BigDecimal("8").compareTo(restoredPrefs.diagnosticThresholds.runwayWarningMonths))
        assertEquals(false, restoredPrefs.diagnosticThresholds.negativeCarryEnabled)
        assertEquals(0, BigDecimal("-1.5").compareTo(restoredPrefs.diagnosticThresholds.negativeCarryTolerancePercent))

        // 驗證非法資料阻擋：負數金額、fromPeriod < 1、第一段 != 1
        assertTrue(manager.validateBackupJson(json.replace("\"interest\": \"1250\"", "\"interest\": \"-1\"")).isFailure)
        assertTrue(manager.validateBackupJson(json.replace("\"fromPeriod\": 1,", "\"fromPeriod\": 2,")).isFailure)
        assertTrue(manager.validateBackupJson(json.replace("\"fromPeriod\": 13,", "\"fromPeriod\": 0,")).isFailure)
        // 撥入帳戶已刪除的舊備份：帳戶扣款的還款改列外部資金後可還原
        val withoutAccount = manager.validateBackupJson(json.replace("\"depositAccountId\": 1", "\"depositAccountId\": null"))
            .getOrThrow()
        assertEquals(
            listOf(CreditLoanFundSource.EXTERNAL_FUNDS),
            withoutAccount.payload.creditLoanPayments.map { it.fundSource },
        )
    }

    /** 帳戶 1、撥入該帳戶的信貸 20、以帳戶 1 買進的定期定額 1（含一筆執行紀錄）、信貸 20 的帳戶扣款排程 2 */
    private suspend fun seededRecurringBackup(
        accountDao: AccountDao,
        creditLoanDao: CreditLoanDao,
        recurringDao: RecurringScheduleDao,
    ): BackupManager {
        val manager = BackupManager(
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> invoke(block: suspend () -> T): T = block()
            },
            accountDao = accountDao,
            cashFlowDao = FakeCashFlowDao(),
            transactionDao = FakeTransactionDao(),
            inventoryLotDao = FakeInventoryLotDao(),
            tradeLotMatchDao = FakeTradeLotMatchDao(),
            dividendDao = FakeDividendDao(),
            stockSplitDao = FakeStockSplitDao(),
            dailySnapshotDao = FakeDailySnapshotDao(),
            pledgeDao = FakePledgeDao(),
            userPreferencesRepository = FakeUserPreferencesRepository(),
            stockPriceHistoryDao = FakeStockPriceHistoryDao(),
            marketBundleDao = FakeMarketBundleDao(),
            creditLoanDao = creditLoanDao,
            recurringScheduleDao = recurringDao,
            stockQuoteCacheDao = FakeStockQuoteCacheDao(),
            snapshotWriteLock = tw.com.investlife.data.history.SnapshotWriteLock(),
        )

        accountDao.insertAll(
            listOf(AccountEntity(id = 1L, name = "定期定額戶", initialCapital = BigDecimal("100000"), initialDate = LocalDate.of(2026, 1, 1))),
        )
        creditLoanDao.insertAllLoans(
            listOf(
                CreditLoanEntity(
                    id = 20L,
                    name = "信貸A",
                    bank = "台新",
                    principal = BigDecimal("300000"),
                    startDate = LocalDate.of(2026, 1, 5),
                    termMonths = 24,
                    paymentDay = 5,
                    depositAccountId = 1L,
                ),
            ),
        )
        creditLoanDao.insertAllRateTiers(
            listOf(CreditLoanRateTierEntity(loanId = 20L, fromPeriod = 1, annualRate = BigDecimal("0.025"))),
        )
        recurringDao.insertAllSchedules(
            listOf(
                RecurringScheduleEntity(
                    id = 1L,
                    scheduleType = RecurringScheduleType.STOCK_DCA,
                    targetId = 1L,
                    stockSymbol = "0050",
                    amount = BigDecimal("5000"),
                    frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                    daysSpec = "6,16,26",
                    holidayPolicy = RecurringHolidayPolicy.NEXT_TRADING_DAY,
                    executionMode = RecurringExecutionMode.PENDING_CONFIRMATION,
                    startDate = LocalDate.of(2026, 1, 1),
                    note = "核心ETF",
                ),
                RecurringScheduleEntity(
                    id = 2L,
                    scheduleType = RecurringScheduleType.CREDIT_LOAN_REPAYMENT,
                    targetId = 20L,
                    fundSource = CreditLoanFundSource.ACCOUNT_CASH,
                    frequencyType = RecurringFrequencyType.MONTHLY_DAYS,
                    daysSpec = "5",
                    holidayPolicy = RecurringHolidayPolicy.NEXT_TRADING_DAY,
                    startDate = LocalDate.of(2026, 2, 5),
                    lastProcessedDate = LocalDate.of(2026, 3, 5),
                ),
            ),
        )
        recurringDao.insertAllOccurrences(
            listOf(
                RecurringOccurrenceEntity(
                    scheduleId = 1L,
                    dueDate = LocalDate.of(2026, 2, 6),
                    scheduledFor = LocalDate.of(2026, 2, 6),
                    status = RecurringOccurrenceStatus.DONE,
                    resultRefId = 99L,
                    calendarConfirmed = true,
                    createdAt = 1_770_000_000_000L,
                ),
            ),
        )
        return manager
    }

    @Test
    fun recurringBackup_roundTripsAndRejectsInvalidPayloads() = runTest {
        val accountDao = FakeAccountDao()
        val creditLoanDao = FakeCreditLoanDao()
        val recurringDao = FakeRecurringScheduleDao()
        val manager = seededRecurringBackup(accountDao, creditLoanDao, recurringDao)

        val json = manager.exportBackupJson(LocalDateTime.of(2026, 4, 1, 9, 0))
        val validated = manager.validateBackupJson(json).getOrThrow()

        manager.wipeAllAccountData()
        assertTrue(recurringDao.getAllSchedules().isEmpty())
        assertTrue(recurringDao.getAllOccurrences().isEmpty())

        manager.restoreValidatedBackup(validated)
        assertEquals(2, recurringDao.getAllSchedules().size)
        assertEquals(1, recurringDao.getAllOccurrences().size)
        assertEquals(0, BigDecimal("5000").compareTo(recurringDao.getScheduleById(1L)?.amount))

        // 驗證非法排程阻擋：金額 <= 0、無效目標信貸 ID、孤立 occurrence
        assertTrue(manager.validateBackupJson(json.replace("\"amount\": \"5000\"", "\"amount\": \"0\"")).isFailure)
        assertTrue(manager.validateBackupJson(json.replace("\"daysSpec\": \"5\"", "\"daysSpec\": \"\"")).isFailure)
        assertTrue(manager.validateBackupJson(json.replace("\"scheduleId\": 1", "\"scheduleId\": 999")).isFailure)
    }

    @Test
    fun backup_afterCreditLoanDeletedByOlderVersion_dropsOrphanScheduleAndRestores() = runTest {
        val accountDao = FakeAccountDao()
        val creditLoanDao = FakeCreditLoanDao()
        val recurringDao = FakeRecurringScheduleDao()
        val manager = seededRecurringBackup(accountDao, creditLoanDao, recurringDao)
        // 舊版只刪信貸主檔（利率由外鍵連帶刪除），還款排程會殘留
        creditLoanDao.deleteLoanById(20L)
        creditLoanDao.deleteAllRateTiers()

        val export = manager.exportVerifiedBackup(LocalDateTime.of(2026, 4, 1, 9, 0))
        assertNull(export.verificationError)
        val validated = manager.validateBackupJson(export.json).getOrThrow()
        assertEquals(1, validated.droppedScheduleCount)

        manager.wipeAllAccountData()
        manager.restoreValidatedBackup(validated)
        assertEquals(listOf(1L), recurringDao.getAllSchedules().map { it.id })
        assertEquals(1, recurringDao.getAllOccurrences().size)
    }

    @Test
    fun backup_afterAccountDeletedByOlderVersion_dropsDcaAndKeepsLoanWithExternalFunds() = runTest {
        val accountDao = FakeAccountDao()
        val creditLoanDao = FakeCreditLoanDao()
        val recurringDao = FakeRecurringScheduleDao()
        val manager = seededRecurringBackup(accountDao, creditLoanDao, recurringDao)
        // 舊版刪除帳戶：信貸的撥入帳戶由外鍵設為 null，排程不受影響
        accountDao.deleteById(1L)
        val loan = creditLoanDao.getAllLoans().single()
        creditLoanDao.deleteAllLoans()
        creditLoanDao.insertAllLoans(listOf(loan.copy(depositAccountId = null)))

        val export = manager.exportVerifiedBackup(LocalDateTime.of(2026, 4, 1, 9, 0))
        assertNull(export.verificationError)
        val validated = manager.validateBackupJson(export.json).getOrThrow()
        assertEquals(1, validated.droppedScheduleCount)

        manager.wipeAllAccountData()
        manager.restoreValidatedBackup(validated)
        val restored = recurringDao.getAllSchedules().single()
        assertEquals(2L, restored.id)
        assertEquals(CreditLoanFundSource.EXTERNAL_FUNDS, restored.fundSource)
        assertTrue(recurringDao.getAllOccurrences().isEmpty())
    }

    @Test
    fun exportVerifiedBackup_reportsReasonWhenBackupCannotBeRestored() = runTest {
        val creditLoanDao = FakeCreditLoanDao()
        val manager = seededRecurringBackup(FakeAccountDao(), creditLoanDao, FakeRecurringScheduleDao())
        // 信貸缺少利率設定：匯出仍產生檔案，但須告知無法還原
        creditLoanDao.deleteAllRateTiers()

        val export = manager.exportVerifiedBackup(LocalDateTime.of(2026, 4, 1, 9, 0))
        assertTrue(export.json.isNotBlank())
        assertFalse(export.verificationError.isNullOrBlank())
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
    override suspend fun getDateById(id: Long): LocalDate? = items.firstOrNull { it.id == id }?.date
    override suspend fun getEarliestDateByGroupId(groupId: Long): LocalDate? =
        items.filter { it.groupId == groupId }.minOfOrNull { it.date }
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
    override suspend fun getEarliestDateForSymbol(normalizedSymbol: String): LocalDate? = null
    override suspend fun getEarliestDate(): LocalDate? = null
    override suspend fun getSymbolsTradedAfter(afterDate: LocalDate): List<String> = emptyList()
    override suspend fun insert(transaction: TransactionEntity): Long { items.add(transaction); return transaction.id }
    override suspend fun insertAll(transactions: List<TransactionEntity>) { items.addAll(transactions) }
    override suspend fun updateAll(transactions: List<TransactionEntity>) {
        transactions.forEach { tx ->
            val idx = items.indexOfFirst { it.id == tx.id }
            if (idx >= 0) items[idx] = tx else items.add(tx)
        }
    }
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
    override suspend fun deleteByBuyTxId(buyTxId: Long) { items.removeAll { it.buyTxId == buyTxId } }
    override suspend fun deleteAll() { items.clear() }
}

private class FakeTradeLotMatchDao : TradeLotMatchDao {
    private val items = mutableListOf<TradeLotMatchEntity>()
    override fun observeAll(): Flow<List<TradeLotMatchEntity>> = MutableStateFlow(items.toList())
    override suspend fun getAll(): List<TradeLotMatchEntity> = items.toList()
    override fun observeByAccount(accountId: Long): Flow<List<TradeLotMatchEntity>> = MutableStateFlow(emptyList())
    override suspend fun getByAccount(accountId: Long): List<TradeLotMatchEntity> = items.filter { it.accountId == accountId }
    override suspend fun insertAll(matches: List<TradeLotMatchEntity>) { items.addAll(matches) }
    override suspend fun deleteByAccountAndSymbol(accountId: Long, normalizedSymbol: String) {
        items.removeAll { it.accountId == accountId && it.stockSymbol.trim().uppercase() == normalizedSymbol }
    }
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
    override suspend fun getById(id: Long): StockSplitEntity? = items.firstOrNull { it.id == id }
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
    override suspend fun upsertAll(snapshots: List<DailySnapshotEntity>) { items.addAll(snapshots) }
    override suspend fun getLatestDate(): LocalDate? = items.maxOfOrNull { it.date }
    override suspend fun getDatesInRange(from: LocalDate, to: LocalDate): List<LocalDate> =
        items.map { it.date }.filter { !it.isBefore(from) && !it.isAfter(to) }.distinct().sorted()
    override suspend fun deleteByAccountBefore(accountId: Long, beforeDate: LocalDate) {
        items.removeAll { it.accountId == accountId && it.date.isBefore(beforeDate) }
    }
    override suspend fun insertAll(snapshots: List<DailySnapshotEntity>) { items.addAll(snapshots) }
    override suspend fun deleteAll() { items.clear() }
    override suspend fun deleteEstimated() { items.removeAll { it.isEstimated } }
}

private class FakeStockPriceHistoryDao : StockPriceHistoryDao {
    private val closes = linkedMapOf<Pair<String, LocalDate>, StockPriceHistoryEntity>()
    private val logs = linkedMapOf<Pair<String, String>, PriceHistoryFetchLogEntity>()
    override suspend fun getCloses(symbols: List<String>, from: LocalDate, to: LocalDate): List<StockPriceHistoryEntity> =
        closes.values.filter { it.symbol in symbols && !it.date.isBefore(from) && !it.date.isAfter(to) }
    override suspend fun upsertCloses(closes: List<StockPriceHistoryEntity>) {
        closes.forEach { this.closes[it.symbol to it.date] = it }
    }
    override suspend fun getAllCloses(): List<StockPriceHistoryEntity> =
        closes.values.sortedWith(compareBy({ it.symbol }, { it.date }))
    override suspend fun getDistinctDatesInRange(from: LocalDate, to: LocalDate): List<LocalDate> =
        closes.values.map { it.date }.filter { !it.isBefore(from) && !it.isAfter(to) }.distinct().sorted()
    override fun observeCloseCount(): Flow<Int> = MutableStateFlow(closes.size)
    override suspend fun deleteAllCloses() { closes.clear() }
    override suspend fun getFetchLog(): List<PriceHistoryFetchLogEntity> = logs.values.toList()
    override suspend fun upsertFetchLog(log: PriceHistoryFetchLogEntity) { logs[log.symbol to log.yearMonth] = log }
    override suspend fun upsertFetchLogs(logs: List<PriceHistoryFetchLogEntity>) { logs.forEach { upsertFetchLog(it) } }
    override suspend fun deleteAllFetchLog() { logs.clear() }
}

private class FakePledgeDao : PledgeDao {
    private val loans = mutableListOf<PledgeLoanEntity>()
    private val collaterals = mutableListOf<PledgeCollateralEntity>()
    private val events = mutableListOf<PledgeLoanEventEntity>()

    override fun observeAllLoans(): Flow<List<PledgeLoanEntity>> = MutableStateFlow(loans.toList())
    override fun observeLoansByAccount(accountId: Long): Flow<List<PledgeLoanEntity>> =
        MutableStateFlow(loans.filter { it.accountId == accountId })
    override suspend fun getAllLoans(): List<PledgeLoanEntity> = loans.toList()
    override suspend fun getLoansByAccount(accountId: Long): List<PledgeLoanEntity> =
        loans.filter { it.accountId == accountId }
    override suspend fun getLoanById(id: Long): PledgeLoanEntity? = loans.firstOrNull { it.id == id }
    override suspend fun upsertLoan(loan: PledgeLoanEntity): Long { loans.add(loan); return loan.id }
    override suspend fun insertAllLoans(loans: List<PledgeLoanEntity>) { this.loans.addAll(loans) }
    override suspend fun deleteLoanById(id: Long) { loans.removeAll { it.id == id } }
    override suspend fun deleteAllLoans() { loans.clear() }

    override fun observeAllCollaterals(): Flow<List<PledgeCollateralEntity>> = MutableStateFlow(collaterals.toList())
    override fun observeCollateralsByLoan(loanId: Long): Flow<List<PledgeCollateralEntity>> =
        MutableStateFlow(collaterals.filter { it.loanId == loanId })
    override suspend fun getAllCollaterals(): List<PledgeCollateralEntity> = collaterals.toList()
    override suspend fun getActiveAccountCollateralsForSymbol(
        accountId: Long,
        stockSymbol: String,
    ): List<PledgeCollateralEntity> = collaterals.filter {
        it.source == PledgeCollateralSource.ACCOUNT_INVENTORY &&
            it.sourceAccountId == accountId &&
            it.stockSymbol == stockSymbol &&
            it.releasedDate == null
    }
    override suspend fun upsertCollateral(collateral: PledgeCollateralEntity): Long {
        collaterals.add(collateral); return collateral.id
    }
    override suspend fun insertAllCollaterals(items: List<PledgeCollateralEntity>) { collaterals.addAll(items) }
    override suspend fun deleteCollateralById(id: Long) { collaterals.removeAll { it.id == id } }
    override suspend fun deleteAllCollaterals() { collaterals.clear() }

    override fun observeAllEvents(): Flow<List<PledgeLoanEventEntity>> = MutableStateFlow(events.toList())
    override fun observeEventsByLoan(loanId: Long): Flow<List<PledgeLoanEventEntity>> =
        MutableStateFlow(events.filter { it.loanId == loanId })
    override suspend fun getAllEvents(): List<PledgeLoanEventEntity> = events.toList()
    override suspend fun getEventById(id: Long): PledgeLoanEventEntity? = events.firstOrNull { it.id == id }
    override suspend fun getEarliestEventDateByLoan(loanId: Long): LocalDate? =
        events.filter { it.loanId == loanId }.minOfOrNull { it.date }
    override suspend fun getEventsByAccountUpTo(accountId: Long, upToDate: LocalDate): List<PledgeLoanEventEntity> = emptyList()
    override suspend fun insertEvent(event: PledgeLoanEventEntity): Long { events.add(event); return event.id }
    override suspend fun insertAllEvents(events: List<PledgeLoanEventEntity>) { this.events.addAll(events) }
    override suspend fun deleteEventById(id: Long) { events.removeAll { it.id == id } }
    override suspend fun deleteAllEvents() { events.clear() }
}

private class FakeMarketBundleDao : MarketBundleDao {
    private val metadata = linkedMapOf<String, MarketMetadataEntity>()
    private val weights = mutableListOf<EtfSectorWeightEntity>()
    private val holdings = mutableListOf<EtfTopHoldingEntity>()
    private val overrides = linkedMapOf<String, UserMetadataOverrideEntity>()
    private val holidays = linkedMapOf<LocalDate, MarketHolidayEntity>()
    private val fileStates = linkedMapOf<String, BundleFileStateEntity>()

    override suspend fun getAllMetadata(): List<MarketMetadataEntity> = metadata.values.toList()
    override fun observeMetadataRevision(): Flow<Long> = MutableStateFlow(0L)
    override fun observeUserOverrides(): Flow<List<UserMetadataOverrideEntity>> =
        MutableStateFlow(overrides.values.toList())
    override suspend fun getMetadataBySymbols(symbols: List<String>): List<MarketMetadataEntity> =
        symbols.mapNotNull { metadata[it] }
    override suspend fun upsertMetadata(items: List<MarketMetadataEntity>) {
        items.forEach { metadata[it.symbol] = it }
    }
    override suspend fun deleteAllMetadata() { metadata.clear() }
    override suspend fun getAllSectorWeights(): List<EtfSectorWeightEntity> = weights.toList()
    override suspend fun upsertSectorWeights(items: List<EtfSectorWeightEntity>) { weights.addAll(items) }
    override suspend fun deleteAllSectorWeights() { weights.clear() }
    override suspend fun getAllTopHoldings(): List<EtfTopHoldingEntity> = holdings.toList()
    override suspend fun upsertTopHoldings(items: List<EtfTopHoldingEntity>) { holdings.addAll(items) }
    override suspend fun deleteAllTopHoldings() { holdings.clear() }
    override suspend fun getAllUserOverrides(): List<UserMetadataOverrideEntity> = overrides.values.toList()
    override suspend fun upsertUserOverride(item: UserMetadataOverrideEntity) { overrides[item.symbol] = item }
    override suspend fun upsertUserOverrides(items: List<UserMetadataOverrideEntity>) {
        items.forEach { overrides[it.symbol] = it }
    }
    override suspend fun deleteUserOverride(symbol: String) { overrides.remove(symbol) }
    override suspend fun deleteAllUserOverrides() { overrides.clear() }
    override suspend fun getAllHolidays(): List<MarketHolidayEntity> = holidays.values.toList()
    override fun observeAllHolidays(): Flow<List<MarketHolidayEntity>> = MutableStateFlow(holidays.values.toList())
    override suspend fun deleteHolidaysBetween(from: LocalDate, to: LocalDate) {
        holidays.keys.removeAll { it in from..to }
    }

    override suspend fun upsertHolidays(items: List<MarketHolidayEntity>) {
        items.forEach { holidays[it.date] = it }
    }
    override suspend fun deleteAllHolidays() { holidays.clear() }
    override suspend fun getAllFileStates(): List<BundleFileStateEntity> = fileStates.values.toList()
    override suspend fun upsertFileState(item: BundleFileStateEntity) { fileStates[item.path] = item }
    override suspend fun deleteAllFileStates() { fileStates.clear() }
}

private class FakeCreditLoanDao : CreditLoanDao {
    private val loans = mutableListOf<CreditLoanEntity>()
    private val tiers = mutableListOf<CreditLoanRateTierEntity>()
    private val payments = mutableListOf<CreditLoanPaymentEntity>()

    override fun observeAllLoans(): Flow<List<CreditLoanEntity>> = MutableStateFlow(loans.toList())
    override suspend fun getAllLoans(): List<CreditLoanEntity> = loans.toList()
    override suspend fun getLoansByDepositAccount(accountId: Long): List<CreditLoanEntity> =
        loans.filter { it.depositAccountId == accountId }
    override suspend fun getLoanById(id: Long): CreditLoanEntity? = loans.firstOrNull { it.id == id }
    override suspend fun upsertLoan(loan: CreditLoanEntity): Long {
        loans.removeAll { it.id == loan.id }
        loans.add(loan)
        return loan.id
    }
    override suspend fun insertAllLoans(loans: List<CreditLoanEntity>) { this.loans.addAll(loans) }
    override suspend fun deleteLoanById(id: Long) {
        loans.removeAll { it.id == id }
        tiers.removeAll { it.loanId == id }
        payments.removeAll { it.loanId == id }
    }
    override suspend fun deleteAllLoans() { loans.clear() }

    override fun observeAllRateTiers(): Flow<List<CreditLoanRateTierEntity>> = MutableStateFlow(tiers.toList())
    override fun observeRateTiersByLoan(loanId: Long): Flow<List<CreditLoanRateTierEntity>> =
        MutableStateFlow(tiers.filter { it.loanId == loanId })
    override suspend fun getAllRateTiers(): List<CreditLoanRateTierEntity> = tiers.toList()
    override suspend fun getRateTiersByLoan(loanId: Long): List<CreditLoanRateTierEntity> =
        tiers.filter { it.loanId == loanId }
    override suspend fun insertAllRateTiers(tiers: List<CreditLoanRateTierEntity>) { this.tiers.addAll(tiers) }
    override suspend fun deleteRateTiersByLoan(loanId: Long) { tiers.removeAll { it.loanId == loanId } }
    override suspend fun deleteAllRateTiers() { tiers.clear() }

    override fun observeAllPayments(): Flow<List<CreditLoanPaymentEntity>> = MutableStateFlow(payments.toList())
    override fun observePaymentsByLoan(loanId: Long): Flow<List<CreditLoanPaymentEntity>> =
        MutableStateFlow(payments.filter { it.loanId == loanId })
    override suspend fun getAllPayments(): List<CreditLoanPaymentEntity> = payments.toList()
    override suspend fun getPaymentsByLoan(loanId: Long): List<CreditLoanPaymentEntity> =
        payments.filter { it.loanId == loanId }
    override suspend fun getPaymentById(id: Long): CreditLoanPaymentEntity? =
        payments.firstOrNull { it.id == id }
    override suspend fun getPaymentsByDepositAccountUpTo(
        accountId: Long,
        upToDate: LocalDate,
    ): List<CreditLoanPaymentEntity> {
        val ids = loans.filter { it.depositAccountId == accountId }.map { it.id }.toSet()
        return payments.filter { it.loanId in ids && !it.paidDate.isAfter(upToDate) }
    }
    override suspend fun upsertPayment(payment: CreditLoanPaymentEntity): Long {
        payments.removeAll { it.id == payment.id }
        payments.add(payment)
        return payment.id
    }
    override suspend fun insertAllPayments(payments: List<CreditLoanPaymentEntity>) {
        this.payments.addAll(payments)
    }
    override suspend fun deletePaymentById(id: Long) { payments.removeAll { it.id == id } }
    override suspend fun deleteAllPayments() { payments.clear() }
}

private class FakeStockQuoteCacheDao : tw.com.investlife.data.local.dao.StockQuoteCacheDao {
    private val items = mutableListOf<tw.com.investlife.data.local.entity.StockQuoteCacheEntity>()
    override fun observeAllQuotes(): Flow<List<tw.com.investlife.data.local.entity.StockQuoteCacheEntity>> =
        MutableStateFlow(items.toList())
    override suspend fun count(): Int = items.size
    override suspend fun maxUpdatedAt(): Long? = items.maxOfOrNull { it.updatedAtEpochMillis }
    override suspend fun maxQuoteDate(): LocalDate? = items.mapNotNull { it.quoteDate }.maxOrNull()
    override suspend fun getMarketsUpdatedForClose(
        tradingDate: LocalDate,
        releasedAtEpochMillis: Long,
        minQuoteCount: Int,
    ): List<String> = emptyList()
    override suspend fun getBySymbols(symbols: List<String>) = items.filter { it.symbol in symbols }
    override suspend fun getSymbolMarkets() = emptyList<tw.com.investlife.data.local.dao.SymbolMarketRow>()
    override suspend fun getQuoteBySymbol(symbol: String) = items.firstOrNull { it.symbol == symbol }
    override suspend fun getManualQuotes() = items.filter { it.quoteDate == null || it.dividendYieldPercent.signum() > 0 }
    override suspend fun upsertQuotes(quotes: List<tw.com.investlife.data.local.entity.StockQuoteCacheEntity>) {
        quotes.forEach { q ->
            items.removeAll { it.symbol == q.symbol }
            items += q
        }
    }
    override suspend fun deleteOtcWarrantsExcept(keepSymbols: Set<String>) = Unit
}

private class FakeRecurringScheduleDao : RecurringScheduleDao {
    private val schedules = mutableListOf<RecurringScheduleEntity>()
    private val occurrences = mutableListOf<RecurringOccurrenceEntity>()

    override fun observeAllSchedules(): Flow<List<RecurringScheduleEntity>> = MutableStateFlow(schedules.toList())
    override suspend fun getAllSchedules(): List<RecurringScheduleEntity> = schedules.toList()
    override suspend fun getEnabledSchedules(): List<RecurringScheduleEntity> = schedules.filter { it.isEnabled }
    override suspend fun getScheduleById(id: Long): RecurringScheduleEntity? = schedules.firstOrNull { it.id == id }
    override suspend fun upsertSchedule(schedule: RecurringScheduleEntity): Long {
        schedules.removeAll { it.id == schedule.id }
        schedules.add(schedule)
        return schedule.id
    }
    override suspend fun insertAllSchedules(items: List<RecurringScheduleEntity>) { schedules.addAll(items) }
    override suspend fun updateLastProcessedDate(scheduleId: Long, lastProcessedDate: LocalDate) {
        val idx = schedules.indexOfFirst { it.id == scheduleId }
        if (idx >= 0) schedules[idx] = schedules[idx].copy(lastProcessedDate = lastProcessedDate)
    }
    override suspend fun deleteScheduleById(id: Long) {
        schedules.removeAll { it.id == id }
        occurrences.removeAll { it.scheduleId == id }
    }
    override suspend fun deleteAllSchedules() { schedules.clear() }

    override fun observeAllOccurrences(): Flow<List<RecurringOccurrenceEntity>> = MutableStateFlow(occurrences.toList())
    override fun observePendingOccurrences(): Flow<List<RecurringOccurrenceEntity>> =
        MutableStateFlow(occurrences.filter { it.status == RecurringOccurrenceStatus.PENDING })
    override suspend fun getAllOccurrences(): List<RecurringOccurrenceEntity> = occurrences.toList()
    override suspend fun getOccurrence(scheduleId: Long, dueDate: LocalDate): RecurringOccurrenceEntity? =
        occurrences.firstOrNull { it.scheduleId == scheduleId && it.dueDate == dueDate }
    override suspend fun getPendingOccurrencesForScheduleUpTo(
        scheduleId: Long,
        today: LocalDate,
    ): List<RecurringOccurrenceEntity> = occurrences.filter {
        it.scheduleId == scheduleId &&
            it.status == RecurringOccurrenceStatus.PENDING &&
            !it.scheduledFor.isAfter(today)
    }
    override suspend fun insertOccurrenceIgnore(occurrence: RecurringOccurrenceEntity): Long {
        if (occurrences.any { it.scheduleId == occurrence.scheduleId && it.dueDate == occurrence.dueDate }) {
            return -1L
        }
        occurrences.add(occurrence)
        return 1L
    }
    override suspend fun insertAllOccurrences(items: List<RecurringOccurrenceEntity>) { occurrences.addAll(items) }
    override suspend fun updateOccurrenceStatus(
        scheduleId: Long,
        dueDate: LocalDate,
        status: RecurringOccurrenceStatus,
        resultRefId: Long?,
    ) {
        val idx = occurrences.indexOfFirst { it.scheduleId == scheduleId && it.dueDate == dueDate }
        if (idx >= 0) occurrences[idx] = occurrences[idx].copy(status = status, resultRefId = resultRefId)
    }
    override suspend fun skipPendingOccurrence(scheduleId: Long, dueDate: LocalDate) {
        if (getOccurrence(scheduleId, dueDate)?.status == RecurringOccurrenceStatus.PENDING) {
            updateOccurrenceStatus(scheduleId, dueDate, RecurringOccurrenceStatus.SKIPPED)
        }
    }
    override suspend fun skipOccurrenceOfTrade(transactionId: Long) = Unit
    override suspend fun deleteAllOccurrences() { occurrences.clear() }
}
