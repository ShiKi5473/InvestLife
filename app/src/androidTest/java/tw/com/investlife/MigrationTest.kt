package tw.com.investlife

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tw.com.investlife.data.local.InvestLifeDatabase
import tw.com.investlife.data.local.migration.Migrations

@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        InvestLifeDatabase::class.java.canonicalName!!,
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate2To3_preservesExistingDataAndAddsPledgeTables() {
        helper.createDatabase(TEST_DB, 2).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    includeInSummary, sortOrder
                ) VALUES (
                    1, '國泰證券', '主力戶', '500000', 20089,
                    '0.28', '1', '1',
                    '0.0625', '0.002', '0.0008',
                    1, 0
                )
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO cash_flows (id, accountId, type, amount, date, note)
                VALUES (1, 1, 'ADD_CAPITAL', '100000', 20100, '加碼')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO transactions (
                    id, accountId, stockSymbol, stockName, tradeType,
                    shares, price, fee, tax, netAmount, date, note, realizedPnl, matchedCostBasis
                ) VALUES (
                    1, 1, '2330', '台積電', 'BUY_CASH',
                    '1000', '500', '399', '0', '500399', 20105, '', NULL, NULL
                )
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO dividends (
                    id, accountId, stockSymbol, stockName, exDate, payDate,
                    cashPerShare, stockPerShare, heldShares, nhiFee, remittanceFee, netCash
                ) VALUES (
                    1, 1, '2330', '台積電', 20120, 20140,
                    '5', '0', '1000', '0', '10', '4990'
                )
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB,
            3,
            true,
            Migrations.MIGRATION_2_3,
        )

        migratedDb.query("SELECT name, marginLoanRatio, shortDepositRatio FROM accounts WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("國泰證券", cursor.getString(0))
            assertEquals("0.6", cursor.getString(1))
            assertEquals("0.9", cursor.getString(2))
        }

        migratedDb.query("SELECT amount, groupId FROM cash_flows WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("100000", cursor.getString(0))
            assertTrue(cursor.isNull(1))
        }

        migratedDb.query("SELECT borrowFee, interest, leverageAmount FROM transactions WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("0", cursor.getString(0))
            assertEquals("0", cursor.getString(1))
            assertEquals("0", cursor.getString(2))
        }

        migratedDb.query("SELECT netCash, stockDividendTxId FROM dividends WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("4990", cursor.getString(0))
            assertTrue(cursor.isNull(1))
        }

        migratedDb.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN ('pledge_loans', 'pledge_collaterals', 'pledge_loan_events')",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(3, cursor.getInt(0))
        }

        migratedDb.close()
    }

    @Test
    fun migrate3To4_keepsSnapshotValuesAndAddsNullableNavColumns() {
        helper.createDatabase(TEST_DB_V4, 3).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    marginLoanRatio, shortDepositRatio,
                    includeInSummary, sortOrder
                ) VALUES (
                    1, '國泰證券', '主力戶', '500000', 20089,
                    '0.28', '20', '1',
                    '0.0625', '0.002', '0.0008',
                    '0.6', '0.9',
                    1, 0
                )
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO daily_snapshots (date, accountId, totalMarketValue, totalCost, cashBalance)
                VALUES (20400, 1, '1234567.89', '1000000', '50000')
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_V4,
            4,
            true,
            Migrations.MIGRATION_3_4,
        )

        migratedDb.query(
            "SELECT totalMarketValue, totalCost, cashBalance, netAssetValue, totalLiabilities FROM daily_snapshots WHERE date = 20400 AND accountId = 1",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            // 既有的歷史股票市值完整保留
            assertEquals("1234567.89", cursor.getString(0))
            assertEquals("1000000", cursor.getString(1))
            assertEquals("50000", cursor.getString(2))
            // 新欄位不以推估值回填
            assertTrue(cursor.isNull(3))
            assertTrue(cursor.isNull(4))
        }

        migratedDb.close()
    }

    @Test
    fun migrate4To5_marksExistingSnapshotsAsActualAndAddsPriceHistoryTables() {
        helper.createDatabase(TEST_DB_V5, 4).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    marginLoanRatio, shortDepositRatio,
                    includeInSummary, sortOrder
                ) VALUES (
                    1, '國泰證券', '', '500000', 20089,
                    '0.28', '20', '1',
                    '0.0625', '0.002', '0.0008',
                    '0.6', '0.9',
                    1, 0
                )
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO daily_snapshots (date, accountId, totalMarketValue, totalCost, cashBalance, netAssetValue, totalLiabilities)
                VALUES (20420, 1, '900000', '800000', '10000', '910000', '0')
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_V5,
            5,
            true,
            Migrations.MIGRATION_4_5,
        )

        migratedDb.query("SELECT totalMarketValue, netAssetValue, isEstimated FROM daily_snapshots WHERE date = 20420").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("900000", cursor.getString(0))
            assertEquals("910000", cursor.getString(1))
            // 既有快照一律視為實際收盤同步寫入
            assertEquals(0, cursor.getInt(2))
        }
        migratedDb.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN ('stock_price_history', 'price_history_fetch_log')",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.getInt(0))
        }
        migratedDb.close()
    }

    @Test
    fun migrate2To5_chainedMigrationPreservesAllTablesAndSetsExpectedDefaults() {
        helper.createDatabase(TEST_DB_CHAIN_2_TO_5, 2).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    includeInSummary, sortOrder
                ) VALUES
                    (1, '國泰證券', '主力戶', '500000.50', 20089, '0.28', '20', '1', '0.0625', '0.002', '0.0008', 1, 0),
                    (2, '元大證券', '', '100000', 20095, '0.6', '20', '1', '0.065', '0.002', '0.0008', 0, 1)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO cash_flows (id, accountId, type, amount, date, note) VALUES
                    (1, 1, 'ADD_CAPITAL', '100000.25', 20100, '加碼'),
                    (2, 1, 'WITHDRAW_PROFIT', '15000', 20115, '領息')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO transactions (
                    id, accountId, stockSymbol, stockName, tradeType,
                    shares, price, fee, tax, netAmount, date, note, realizedPnl, matchedCostBasis
                ) VALUES
                    (1, 1, '2330', '台積電', 'BUY_CASH', '1000', '500.5', '399', '0', '500899', 20105, '分批買', NULL, NULL),
                    (2, 1, '2330', '台積電', 'SELL_CASH', '500', '550.25', '220', '825', '274080', 20130, '', '23630.50', '250449.50')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO inventory_lots (
                    id, accountId, stockSymbol, buyTxId, originalShares, remainingShares, unitCost, buyDate, customSortOrder
                ) VALUES (1, 1, '2330', 1, '1000', '500', '500.899', 20105, 0)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO trade_lot_matches (
                    id, closeTxId, openTxId, lotId, accountId, stockSymbol, stockName,
                    matchedShares, openDate, openUnitCost, closeDate, closePrice,
                    allocatedCostBasis, allocatedNetProceeds, allocatedFee, allocatedTax, realizedPnl
                ) VALUES (
                    1, 2, 1, 1, 1, '2330', '台積電',
                    '500', 20105, '500.899', 20130, '550.25',
                    '250449.50', '274080', '220', '825', '23630.50'
                )
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO dividends (
                    id, accountId, stockSymbol, stockName, exDate, payDate,
                    cashPerShare, stockPerShare, heldShares, nhiFee, remittanceFee, netCash
                ) VALUES (
                    1, 1, '2330', '台積電', 20120, 20140,
                    '3.5', '0.5', '1000', '0', '10', '3490'
                )
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO stock_splits (id, stockSymbol, effectiveDate, numerator, denominator)
                VALUES (1, '00631L', 20200, '22', '1')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO daily_snapshots (date, accountId, totalMarketValue, totalCost, cashBalance) VALUES
                    (20110, 1, '510000.75', '500899', '99101.25'),
                    (20111, 2, '0', '0', '100000')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO stock_quote_cache (
                    symbol, name, market, lastPrice, previousClose,
                    changeAmount, changePercent, dividendYieldPercent, updatedAtEpochMillis
                ) VALUES
                    ('2330', '台積電', 'TWSE', '950.5', '945', '5.5', '0.58', '1.85', 1733000000000),
                    ('6488', '環球晶', 'OTC', '420', '425.5', '-5.5', '-1.29', '2.10', 1733000001000)
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_CHAIN_2_TO_5,
            5,
            true,
            Migrations.MIGRATION_2_3,
            Migrations.MIGRATION_3_4,
            Migrations.MIGRATION_4_5,
        )

        migratedDb.query(
            """
            SELECT id, name, note, initialCapital, initialDate, feeDiscount, minFeeRegular, minFeeOddLot,
                   marginRate, shortRate, shortFeeRate, includeInSummary, sortOrder, marginLoanRatio, shortDepositRatio
            FROM accounts ORDER BY id
            """.trimIndent(),
        ).use { cursor ->
            assertEquals(2, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(1L, cursor.getLong(0))
            assertEquals("國泰證券", cursor.getString(1))
            assertEquals("主力戶", cursor.getString(2))
            assertEquals("500000.50", cursor.getString(3))
            assertEquals(20089L, cursor.getLong(4))
            assertEquals("0.28", cursor.getString(5))
            assertEquals("20", cursor.getString(6))
            assertEquals("1", cursor.getString(7))
            assertEquals("0.0625", cursor.getString(8))
            assertEquals("0.002", cursor.getString(9))
            assertEquals("0.0008", cursor.getString(10))
            assertEquals(1, cursor.getInt(11))
            assertEquals(0, cursor.getInt(12))
            assertEquals("0.6", cursor.getString(13))
            assertEquals("0.9", cursor.getString(14))

            assertTrue(cursor.moveToNext())
            assertEquals(2L, cursor.getLong(0))
            assertEquals("元大證券", cursor.getString(1))
            assertEquals("", cursor.getString(2))
            assertEquals("100000", cursor.getString(3))
            assertEquals(20095L, cursor.getLong(4))
            assertEquals("0.6", cursor.getString(5))
            assertEquals(0, cursor.getInt(11))
            assertEquals(1, cursor.getInt(12))
            assertEquals("0.6", cursor.getString(13))
            assertEquals("0.9", cursor.getString(14))
        }

        migratedDb.query("SELECT id, accountId, type, amount, date, note, groupId FROM cash_flows ORDER BY id").use { cursor ->
            assertEquals(2, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(1L, cursor.getLong(0))
            assertEquals(1L, cursor.getLong(1))
            assertEquals("ADD_CAPITAL", cursor.getString(2))
            assertEquals("100000.25", cursor.getString(3))
            assertEquals(20100L, cursor.getLong(4))
            assertEquals("加碼", cursor.getString(5))
            assertTrue(cursor.isNull(6))

            assertTrue(cursor.moveToNext())
            assertEquals(2L, cursor.getLong(0))
            assertEquals("WITHDRAW_PROFIT", cursor.getString(2))
            assertEquals("15000", cursor.getString(3))
            assertEquals(20115L, cursor.getLong(4))
            assertEquals("領息", cursor.getString(5))
            assertTrue(cursor.isNull(6))
        }

        migratedDb.query(
            """
            SELECT id, accountId, stockSymbol, stockName, tradeType, shares, price, fee, tax, netAmount, date, note,
                   realizedPnl, matchedCostBasis, borrowFee, interest, leverageAmount
            FROM transactions ORDER BY id
            """.trimIndent(),
        ).use { cursor ->
            assertEquals(2, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(1L, cursor.getLong(0))
            assertEquals("2330", cursor.getString(2))
            assertEquals("BUY_CASH", cursor.getString(4))
            assertEquals("1000", cursor.getString(5))
            assertEquals("500.5", cursor.getString(6))
            assertEquals("500899", cursor.getString(9))
            assertEquals(20105L, cursor.getLong(10))
            assertEquals("分批買", cursor.getString(11))
            assertTrue(cursor.isNull(12))
            assertTrue(cursor.isNull(13))
            assertEquals("0", cursor.getString(14))
            assertEquals("0", cursor.getString(15))
            assertEquals("0", cursor.getString(16))

            assertTrue(cursor.moveToNext())
            assertEquals(2L, cursor.getLong(0))
            assertEquals("SELL_CASH", cursor.getString(4))
            assertEquals("274080", cursor.getString(9))
            assertEquals(20130L, cursor.getLong(10))
            assertEquals("23630.50", cursor.getString(12))
            assertEquals("250449.50", cursor.getString(13))
            assertEquals("0", cursor.getString(14))
            assertEquals("0", cursor.getString(15))
            assertEquals("0", cursor.getString(16))
        }

        migratedDb.query(
            "SELECT id, accountId, stockSymbol, buyTxId, originalShares, remainingShares, unitCost, buyDate, customSortOrder FROM inventory_lots",
        ).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(1L, cursor.getLong(0))
            assertEquals(1L, cursor.getLong(1))
            assertEquals("2330", cursor.getString(2))
            assertEquals(1L, cursor.getLong(3))
            assertEquals("1000", cursor.getString(4))
            assertEquals("500", cursor.getString(5))
            assertEquals("500.899", cursor.getString(6))
            assertEquals(20105L, cursor.getLong(7))
            assertEquals(0, cursor.getInt(8))
        }

        migratedDb.query(
            """
            SELECT id, closeTxId, openTxId, lotId, accountId, stockSymbol, stockName,
                   matchedShares, openDate, openUnitCost, closeDate, closePrice,
                   allocatedCostBasis, allocatedNetProceeds, allocatedFee, allocatedTax, realizedPnl
            FROM trade_lot_matches
            """.trimIndent(),
        ).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(1L, cursor.getLong(0))
            assertEquals(2L, cursor.getLong(1))
            assertEquals(1L, cursor.getLong(2))
            assertEquals(1L, cursor.getLong(3))
            assertEquals("500", cursor.getString(7))
            assertEquals(20105L, cursor.getLong(8))
            assertEquals("500.899", cursor.getString(9))
            assertEquals(20130L, cursor.getLong(10))
            assertEquals("550.25", cursor.getString(11))
            assertEquals("250449.50", cursor.getString(12))
            assertEquals("274080", cursor.getString(13))
            assertEquals("220", cursor.getString(14))
            assertEquals("825", cursor.getString(15))
            assertEquals("23630.50", cursor.getString(16))
        }

        migratedDb.query(
            """
            SELECT id, accountId, stockSymbol, stockName, exDate, payDate,
                   cashPerShare, stockPerShare, heldShares, nhiFee, remittanceFee, netCash, stockDividendTxId
            FROM dividends
            """.trimIndent(),
        ).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(1L, cursor.getLong(0))
            assertEquals("2330", cursor.getString(2))
            assertEquals(20120L, cursor.getLong(4))
            assertEquals(20140L, cursor.getLong(5))
            assertEquals("3.5", cursor.getString(6))
            assertEquals("0.5", cursor.getString(7))
            assertEquals("1000", cursor.getString(8))
            assertEquals("0", cursor.getString(9))
            assertEquals("10", cursor.getString(10))
            assertEquals("3490", cursor.getString(11))
            assertTrue(cursor.isNull(12))
        }

        migratedDb.query("SELECT id, stockSymbol, effectiveDate, numerator, denominator FROM stock_splits").use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(1L, cursor.getLong(0))
            assertEquals("00631L", cursor.getString(1))
            assertEquals(20200L, cursor.getLong(2))
            assertEquals("22", cursor.getString(3))
            assertEquals("1", cursor.getString(4))
        }

        migratedDb.query(
            """
            SELECT date, accountId, totalMarketValue, totalCost, cashBalance,
                   netAssetValue, totalLiabilities, isEstimated
            FROM daily_snapshots ORDER BY date
            """.trimIndent(),
        ).use { cursor ->
            assertEquals(2, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(20110L, cursor.getLong(0))
            assertEquals(1L, cursor.getLong(1))
            assertEquals("510000.75", cursor.getString(2))
            assertEquals("500899", cursor.getString(3))
            assertEquals("99101.25", cursor.getString(4))
            assertTrue(cursor.isNull(5))
            assertTrue(cursor.isNull(6))
            assertEquals(0, cursor.getInt(7))

            assertTrue(cursor.moveToNext())
            assertEquals(20111L, cursor.getLong(0))
            assertEquals(2L, cursor.getLong(1))
            assertEquals("0", cursor.getString(2))
            assertEquals("0", cursor.getString(3))
            assertEquals("100000", cursor.getString(4))
            assertTrue(cursor.isNull(5))
            assertTrue(cursor.isNull(6))
            assertEquals(0, cursor.getInt(7))
        }

        migratedDb.query(
            """
            SELECT symbol, name, market, lastPrice, previousClose,
                   changeAmount, changePercent, dividendYieldPercent, updatedAtEpochMillis
            FROM stock_quote_cache ORDER BY symbol
            """.trimIndent(),
        ).use { cursor ->
            assertEquals(2, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals("2330", cursor.getString(0))
            assertEquals("台積電", cursor.getString(1))
            assertEquals("TWSE", cursor.getString(2))
            assertEquals("950.5", cursor.getString(3))
            assertEquals("945", cursor.getString(4))
            assertEquals("5.5", cursor.getString(5))
            assertEquals("0.58", cursor.getString(6))
            assertEquals("1.85", cursor.getString(7))
            assertEquals(1733000000000L, cursor.getLong(8))

            assertTrue(cursor.moveToNext())
            assertEquals("6488", cursor.getString(0))
            assertEquals("環球晶", cursor.getString(1))
            assertEquals("OTC", cursor.getString(2))
            assertEquals("420", cursor.getString(3))
            assertEquals("425.5", cursor.getString(4))
            assertEquals("-5.5", cursor.getString(5))
            assertEquals("-1.29", cursor.getString(6))
            assertEquals("2.10", cursor.getString(7))
            assertEquals(1733000001000L, cursor.getLong(8))
        }

        val newTables = listOf(
            "pledge_loans",
            "pledge_collaterals",
            "pledge_loan_events",
            "stock_price_history",
            "price_history_fetch_log",
        )
        migratedDb.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN (${newTables.joinToString(",") { "'$it'" }})",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(newTables.size, cursor.getInt(0))
        }
        newTables.forEach { table ->
            migratedDb.query("SELECT COUNT(*) FROM $table").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }

        migratedDb.close()
    }

    @Test
    fun migrate5To6_addsMarketBundleTablesWithoutModifyingExistingData() {
        helper.createDatabase(TEST_DB_V6, 5).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    marginLoanRatio, shortDepositRatio,
                    includeInSummary, sortOrder
                ) VALUES (
                    1, '國泰證券', '', '500000', 20089,
                    '0.28', '20', '1',
                    '0.0625', '0.002', '0.0008',
                    '0.6', '0.9',
                    1, 0
                )
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO daily_snapshots (
                    date, accountId, totalMarketValue, totalCost, cashBalance,
                    netAssetValue, totalLiabilities, isEstimated
                ) VALUES (20420, 1, '900000', '800000', '10000', '910000', '0', 0)
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_V6,
            6,
            true,
            Migrations.MIGRATION_5_6,
        )

        migratedDb.query("SELECT totalMarketValue, netAssetValue, isEstimated FROM daily_snapshots WHERE date = 20420").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("900000", cursor.getString(0))
            assertEquals("910000", cursor.getString(1))
            assertEquals(0, cursor.getInt(2))
        }

        val v6Tables = listOf(
            "market_metadata",
            "etf_sector_weights",
            "etf_top_holdings",
            "user_metadata_override",
            "market_holidays",
            "bundle_file_state",
        )
        migratedDb.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN (${v6Tables.joinToString(",") { "'$it'" }})",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(v6Tables.size, cursor.getInt(0))
        }
        migratedDb.close()
    }

    @Test
    fun migrate2To6_chainedMigrationPreservesAllTablesAndSetsExpectedDefaults() {
        helper.createDatabase(TEST_DB_CHAIN_2_TO_6, 2).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    includeInSummary, sortOrder
                ) VALUES (1, '國泰證券', '主力戶', '500000.50', 20089, '0.28', '20', '1', '0.0625', '0.002', '0.0008', 1, 0)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO transactions (
                    id, accountId, stockSymbol, stockName, tradeType,
                    shares, price, fee, tax, netAmount, date, note, realizedPnl, matchedCostBasis
                ) VALUES (1, 1, '2330', '台積電', 'BUY_CASH', '1000', '500.5', '399', '0', '500899', 20105, '分批買', NULL, NULL)
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_CHAIN_2_TO_6,
            6,
            true,
            Migrations.MIGRATION_2_3,
            Migrations.MIGRATION_3_4,
            Migrations.MIGRATION_4_5,
            Migrations.MIGRATION_5_6,
        )

        migratedDb.query("SELECT name, initialCapital, marginLoanRatio, shortDepositRatio FROM accounts WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("國泰證券", cursor.getString(0))
            assertEquals("500000.50", cursor.getString(1))
            assertEquals("0.6", cursor.getString(2))
            assertEquals("0.9", cursor.getString(3))
        }
        migratedDb.query("SELECT stockSymbol, borrowFee, leverageAmount FROM transactions WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("2330", cursor.getString(0))
            assertEquals("0", cursor.getString(1))
            assertEquals("0", cursor.getString(2))
        }
        val allAddedTables = listOf(
            "pledge_loans",
            "pledge_collaterals",
            "pledge_loan_events",
            "stock_price_history",
            "price_history_fetch_log",
            "market_metadata",
            "etf_sector_weights",
            "etf_top_holdings",
            "user_metadata_override",
            "market_holidays",
            "bundle_file_state",
        )
        migratedDb.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN (${allAddedTables.joinToString(",") { "'$it'" }})",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(allAddedTables.size, cursor.getInt(0))
        }
        migratedDb.close()
    }

    @Test
    fun migrate6To7_addsCreditLoanTablesWithSetNullForeignKey() {
        helper.createDatabase(TEST_DB_V7, 6).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    marginLoanRatio, shortDepositRatio,
                    includeInSummary, sortOrder
                ) VALUES (
                    1, '國泰證券', '', '500000', 20089,
                    '0.28', '20', '1',
                    '0.0625', '0.002', '0.0008',
                    '0.6', '0.9',
                    1, 0
                )
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_V7,
            7,
            true,
            Migrations.MIGRATION_6_7,
        )

        migratedDb.execSQL("PRAGMA foreign_keys=ON")
        migratedDb.execSQL(
            """
            INSERT INTO credit_loans (
                id, name, bank, principal, originationFee, feeDeductedFromProceeds,
                startDate, termMonths, paymentDay, amortization, gracePeriodMonths,
                lockInEndDate, depositAccountId, status, note
            ) VALUES (
                10, '個人信貸', '玉山銀行', '600000', '3000', 1,
                20420, 36, 10, 'EQUAL_PAYMENT', 0, NULL, 1, 'ACTIVE', ''
            )
            """.trimIndent(),
        )
        migratedDb.execSQL(
            "INSERT INTO credit_loan_rate_tiers (loanId, fromPeriod, annualRate) VALUES (10, 1, '0.025')",
        )
        migratedDb.execSQL(
            """
            INSERT INTO credit_loan_payments (
                id, loanId, periodNo, paidDate, principal, interest, penalty, fee, fundSource, note
            ) VALUES (1, 10, 1, 20450, '16000', '1250', '0', '0', 'ACCOUNT_CASH', '')
            """.trimIndent(),
        )

        // 刪除撥入帳戶時應保留信貸主檔並將 depositAccountId 設為 NULL（SET_NULL FK）
        migratedDb.execSQL("DELETE FROM accounts WHERE id = 1")
        migratedDb.query("SELECT depositAccountId, principal FROM credit_loans WHERE id = 10").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.isNull(0))
            assertEquals("600000", cursor.getString(1))
        }
        migratedDb.close()
    }

    @Test
    fun migrate2To7_chainedMigrationPreservesAllTablesAndSetsExpectedDefaults() {
        helper.createDatabase(TEST_DB_CHAIN_2_TO_7, 2).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    includeInSummary, sortOrder
                ) VALUES (1, '國泰證券', '主力戶', '500000.50', 20089, '0.28', '20', '1', '0.0625', '0.002', '0.0008', 1, 0)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO transactions (
                    id, accountId, stockSymbol, stockName, tradeType,
                    shares, price, fee, tax, netAmount, date, note, realizedPnl, matchedCostBasis
                ) VALUES (1, 1, '2330', '台積電', 'BUY_CASH', '1000', '500.5', '399', '0', '500899', 20105, '分批買', NULL, NULL)
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_CHAIN_2_TO_7,
            7,
            true,
            Migrations.MIGRATION_2_3,
            Migrations.MIGRATION_3_4,
            Migrations.MIGRATION_4_5,
            Migrations.MIGRATION_5_6,
            Migrations.MIGRATION_6_7,
        )

        migratedDb.query("SELECT name, initialCapital, marginLoanRatio, shortDepositRatio FROM accounts WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("國泰證券", cursor.getString(0))
            assertEquals("500000.50", cursor.getString(1))
            assertEquals("0.6", cursor.getString(2))
            assertEquals("0.9", cursor.getString(3))
        }
        val allAddedTables = listOf(
            "pledge_loans",
            "pledge_collaterals",
            "pledge_loan_events",
            "stock_price_history",
            "price_history_fetch_log",
            "market_metadata",
            "etf_sector_weights",
            "etf_top_holdings",
            "user_metadata_override",
            "market_holidays",
            "bundle_file_state",
            "credit_loans",
            "credit_loan_rate_tiers",
            "credit_loan_payments",
        )
        migratedDb.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN (${allAddedTables.joinToString(",") { "'$it'" }})",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(allAddedTables.size, cursor.getInt(0))
        }
        migratedDb.close()
    }

    @Test
    fun migrate7To8_addsRecurringTablesAndIgnoreIdempotency() {
        helper.createDatabase(TEST_DB_V8, 7).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    marginLoanRatio, shortDepositRatio,
                    includeInSummary, sortOrder
                ) VALUES (
                    1, '國泰證券', '', '500000', 20089,
                    '0.28', '20', '1',
                    '0.0625', '0.002', '0.0008',
                    '0.6', '0.9',
                    1, 0
                )
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_V8,
            8,
            true,
            Migrations.MIGRATION_7_8,
        )

        migratedDb.execSQL("PRAGMA foreign_keys=ON")
        migratedDb.execSQL(
            """
            INSERT INTO recurring_schedules (
                id, scheduleType, targetId, stockSymbol, amount, shares, fundSource,
                frequencyType, daysSpec, holidayPolicy, executionMode, startDate, endDate,
                isEnabled, lastProcessedDate, note
            ) VALUES (
                1, 'STOCK_DCA', 1, '0050', '5000', NULL, 'ACCOUNT_CASH',
                'MONTHLY_DAYS', '6,16,26', 'NEXT_TRADING_DAY', 'PENDING_CONFIRMATION', 20420, NULL,
                1, NULL, ''
            )
            """.trimIndent(),
        )
        migratedDb.execSQL(
            """
            INSERT OR IGNORE INTO recurring_occurrences (
                scheduleId, dueDate, scheduledFor, status, resultRefId, calendarConfirmed, createdAt
            ) VALUES (1, 20428, 20428, 'PENDING', NULL, 1, 1730000000000)
            """.trimIndent(),
        )
        migratedDb.execSQL(
            """
            INSERT OR IGNORE INTO recurring_occurrences (
                scheduleId, dueDate, scheduledFor, status, resultRefId, calendarConfirmed, createdAt
            ) VALUES (1, 20428, 20428, 'DONE', 99, 1, 1730000000001)
            """.trimIndent(),
        )
        migratedDb.query("SELECT status, resultRefId FROM recurring_occurrences WHERE scheduleId = 1 AND dueDate = 20428")
            .use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("PENDING", cursor.getString(0))
                assertTrue(cursor.isNull(1))
            }
        migratedDb.close()
    }

    @Test
    fun migrate2To8_chainedMigrationPreservesAllTables() {
        helper.createDatabase(TEST_DB_CHAIN_2_TO_8, 2).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    includeInSummary, sortOrder
                ) VALUES (1, '國泰證券', '主力戶', '500000.50', 20089, '0.28', '20', '1', '0.0625', '0.002', '0.0008', 1, 0)
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_CHAIN_2_TO_8,
            8,
            true,
            Migrations.MIGRATION_2_3,
            Migrations.MIGRATION_3_4,
            Migrations.MIGRATION_4_5,
            Migrations.MIGRATION_5_6,
            Migrations.MIGRATION_6_7,
            Migrations.MIGRATION_7_8,
        )

        val addedTables = listOf(
            "credit_loans",
            "credit_loan_rate_tiers",
            "credit_loan_payments",
            "recurring_schedules",
            "recurring_occurrences",
        )
        migratedDb.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN (${addedTables.joinToString(",") { "'$it'" }})",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(addedTables.size, cursor.getInt(0))
        }
        migratedDb.close()
    }

    @Test
    fun migrate8To9_addsQuoteDateAndCleansUpReferencesToDeletedOwners() {
        helper.createDatabase(TEST_DB_V9, 8).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    marginLoanRatio, shortDepositRatio,
                    includeInSummary, sortOrder
                ) VALUES (1, '國泰證券', '', '500000', 20089, '0.28', '20', '1', '0.0625', '0.002', '0.0008', '0.6', '0.9', 1, 0)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO stock_quote_cache (
                    symbol, name, market, lastPrice, previousClose,
                    changeAmount, changePercent, dividendYieldPercent, updatedAtEpochMillis
                ) VALUES ('2330', '台積電', 'TSE', '1500', '1490', '10', '0.67', '1.2', 1780000000000)
                """.trimIndent(),
            )
            // 信貸 1 撥入帳戶 1；信貸 2 的撥入帳戶已刪除
            for ((loanId, depositAccountId) in listOf(1 to "1", 2 to "NULL")) {
                execSQL(
                    "INSERT INTO credit_loans (id, name, bank, principal, startDate, termMonths, paymentDay, depositAccountId) " +
                        "VALUES ($loanId, '信貸$loanId', '台新', '300000', 20420, 24, 5, $depositAccountId)",
                )
                execSQL(
                    "INSERT INTO credit_loan_payments (id, loanId, periodNo, paidDate, principal, interest, fundSource) " +
                        "VALUES ($loanId, $loanId, 1, 20450, '12000', '600', 'ACCOUNT_CASH')",
                )
            }
            // 11：有效定期定額；12：帳戶已刪除；21、22：對應信貸仍在；23：信貸已刪除
            val schedules = listOf(
                Triple(11, "STOCK_DCA", 1),
                Triple(12, "STOCK_DCA", 2),
                Triple(21, "CREDIT_LOAN_REPAYMENT", 1),
                Triple(22, "CREDIT_LOAN_REPAYMENT", 2),
                Triple(23, "CREDIT_LOAN_REPAYMENT", 3),
            )
            for ((id, type, targetId) in schedules) {
                execSQL(
                    "INSERT INTO recurring_schedules (id, scheduleType, targetId, fundSource, frequencyType, daysSpec, startDate) " +
                        "VALUES ($id, '$type', $targetId, 'ACCOUNT_CASH', 'MONTHLY_DAYS', '5', 20420)",
                )
                execSQL(
                    "INSERT INTO recurring_occurrences (scheduleId, dueDate, scheduledFor, createdAt) " +
                        "VALUES ($id, 20428, 20428, 1730000000000)",
                )
            }
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(TEST_DB_V9, 9, true, Migrations.MIGRATION_8_9)

        migratedDb.query("SELECT lastPrice, quoteDate FROM stock_quote_cache WHERE symbol = '2330'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("1500", cursor.getString(0))
            assertTrue(cursor.isNull(1))
        }
        migratedDb.query("SELECT id, fundSource FROM recurring_schedules ORDER BY id").use { cursor ->
            val rows = generateSequence { if (cursor.moveToNext()) cursor.getInt(0) to cursor.getString(1) else null }.toList()
            assertEquals(listOf(11 to "ACCOUNT_CASH", 21 to "ACCOUNT_CASH", 22 to "EXTERNAL_FUNDS"), rows)
        }
        migratedDb.query("SELECT scheduleId FROM recurring_occurrences ORDER BY scheduleId").use { cursor ->
            val rows = generateSequence { if (cursor.moveToNext()) cursor.getInt(0) else null }.toList()
            assertEquals(listOf(11, 21, 22), rows)
        }
        migratedDb.query("SELECT fundSource FROM credit_loan_payments ORDER BY id").use { cursor ->
            val rows = generateSequence { if (cursor.moveToNext()) cursor.getString(0) else null }.toList()
            assertEquals(listOf("ACCOUNT_CASH", "EXTERNAL_FUNDS"), rows)
        }
        migratedDb.close()
    }

    @Test
    fun migrate2To9_chainedMigrationKeepsAccounts() {
        helper.createDatabase(TEST_DB_CHAIN_2_TO_9, 2).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    includeInSummary, sortOrder
                ) VALUES (1, '國泰證券', '主力戶', '500000.50', 20089, '0.28', '20', '1', '0.0625', '0.002', '0.0008', 1, 0)
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_CHAIN_2_TO_9,
            9,
            true,
            Migrations.MIGRATION_2_3,
            Migrations.MIGRATION_3_4,
            Migrations.MIGRATION_4_5,
            Migrations.MIGRATION_5_6,
            Migrations.MIGRATION_6_7,
            Migrations.MIGRATION_7_8,
            Migrations.MIGRATION_8_9,
        )
        migratedDb.query("SELECT name, initialCapital FROM accounts WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("國泰證券", cursor.getString(0))
            assertEquals("500000.50", cursor.getString(1))
        }
        migratedDb.close()
    }

    @Test
    fun migrate9To10_keepsLoansAndDefaultsPrepaymentMode() {
        helper.createDatabase(TEST_DB_V10, 9).apply {
            execSQL(
                """
                INSERT INTO credit_loans (id, name, bank, principal, startDate, termMonths, paymentDay, amortization)
                VALUES (1, '信貸', '富邦', '1200000', 20458, 60, 5, 'EQUAL_PRINCIPAL')
                """.trimIndent(),
            )
            execSQL("INSERT INTO credit_loan_payments (id, loanId, paidDate, principal) VALUES (5, 1, 20489, '600000')")
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(TEST_DB_V10, 10, true, Migrations.MIGRATION_9_10)

        migratedDb.query("SELECT principal, amortization, prepaymentMode FROM credit_loans").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("1200000", cursor.getString(0))
            assertEquals("EQUAL_PRINCIPAL", cursor.getString(1))
            assertEquals("SHORTEN_TERM", cursor.getString(2))
        }
        migratedDb.query("SELECT principal FROM credit_loan_payments WHERE loanId = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("600000", cursor.getString(0))
        }
        migratedDb.close()
    }

    @Test
    fun migrate2To10_chainedMigrationKeepsAccounts() {
        helper.createDatabase(TEST_DB_CHAIN_2_TO_10, 2).apply {
            execSQL(
                """
                INSERT INTO accounts (
                    id, name, note, initialCapital, initialDate,
                    feeDiscount, minFeeRegular, minFeeOddLot,
                    marginRate, shortRate, shortFeeRate,
                    includeInSummary, sortOrder
                ) VALUES (1, '國泰證券', '主力戶', '500000.50', 20089, '0.28', '20', '1', '0.0625', '0.002', '0.0008', 1, 0)
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_CHAIN_2_TO_10,
            10,
            true,
            Migrations.MIGRATION_2_3,
            Migrations.MIGRATION_3_4,
            Migrations.MIGRATION_4_5,
            Migrations.MIGRATION_5_6,
            Migrations.MIGRATION_6_7,
            Migrations.MIGRATION_7_8,
            Migrations.MIGRATION_8_9,
            Migrations.MIGRATION_9_10,
        )
        migratedDb.query("SELECT name, initialCapital FROM accounts WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("國泰證券", cursor.getString(0))
            assertEquals("500000.50", cursor.getString(1))
        }
        migratedDb.close()
    }

    @Test
    fun migrate10To11_keepsTransactionsAndLeavesManualSelectionUnknown() {
        helper.createDatabase(TEST_DB_V11, 10).apply {
            insertAccountForChain()
            execSQL(
                """
                INSERT INTO transactions (id, accountId, stockSymbol, stockName, tradeType, shares, price, fee, tax, netAmount, date, note, realizedPnl, matchedCostBasis)
                VALUES (7, 1, '0050', '元大台灣50', 'SELL_CASH', '100', '120.5', '4', '12', '12034', 20600, '備註', '1284', '10750')
                """.trimIndent(),
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(TEST_DB_V11, 11, true, Migrations.MIGRATION_10_11)

        migratedDb.query("SELECT price, realizedPnl, note, isManualLotSelection FROM transactions WHERE id = 7").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("120.5", cursor.getString(0))
            assertEquals("1284", cursor.getString(1))
            assertEquals("備註", cursor.getString(2))
            assertTrue(cursor.isNull(3))
        }
        migratedDb.close()
    }

    @Test
    fun migrate2To11_chainedMigrationKeepsAccounts() {
        helper.createDatabase(TEST_DB_CHAIN_2_TO_11, 2).apply {
            insertAccountForChain()
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            TEST_DB_CHAIN_2_TO_11,
            11,
            true,
            Migrations.MIGRATION_2_3,
            Migrations.MIGRATION_3_4,
            Migrations.MIGRATION_4_5,
            Migrations.MIGRATION_5_6,
            Migrations.MIGRATION_6_7,
            Migrations.MIGRATION_7_8,
            Migrations.MIGRATION_8_9,
            Migrations.MIGRATION_9_10,
            Migrations.MIGRATION_10_11,
        )
        migratedDb.query("SELECT name, initialCapital FROM accounts WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("國泰證券", cursor.getString(0))
            assertEquals("500000.50", cursor.getString(1))
        }
        migratedDb.close()
    }

    private fun SupportSQLiteDatabase.insertAccountForChain() = execSQL(
        """
        INSERT INTO accounts (
            id, name, note, initialCapital, initialDate,
            feeDiscount, minFeeRegular, minFeeOddLot,
            marginRate, shortRate, shortFeeRate,
            includeInSummary, sortOrder
        ) VALUES (1, '國泰證券', '主力戶', '500000.50', 20089, '0.28', '20', '1', '0.0625', '0.002', '0.0008', 1, 0)
        """.trimIndent(),
    )

    companion object {
        private const val TEST_DB_CHAIN_2_TO_11 = "investlife-migration-test-2-to-11"
        private const val TEST_DB_V11 = "investlife-migration-test-v11"
        private const val TEST_DB_CHAIN_2_TO_10 = "investlife-migration-test-2-to-10"
        private const val TEST_DB_V10 = "investlife-migration-test-v10"
        private const val TEST_DB_CHAIN_2_TO_9 = "investlife-migration-test-2-to-9"
        private const val TEST_DB_V9 = "investlife-migration-test-v9"
        private const val TEST_DB_CHAIN_2_TO_8 = "investlife-migration-test-2-to-8"
        private const val TEST_DB_V8 = "investlife-migration-test-v8"
        private const val TEST_DB_CHAIN_2_TO_7 = "investlife-migration-test-2-to-7"
        private const val TEST_DB_V7 = "investlife-migration-test-v7"
        private const val TEST_DB_CHAIN_2_TO_6 = "investlife-migration-test-2-to-6"
        private const val TEST_DB_V6 = "investlife-migration-test-v6"
        private const val TEST_DB_CHAIN_2_TO_5 = "investlife-migration-test-2-to-5"
        private const val TEST_DB_V5 = "investlife-migration-test-v5"
        private const val TEST_DB_V4 = "investlife-migration-test-v4"
        private const val TEST_DB = "investlife-migration-test"
    }
}
