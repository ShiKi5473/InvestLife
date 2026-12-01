package tw.com.investlife

import androidx.room.testing.MigrationTestHelper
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

    companion object {
        private const val TEST_DB_V4 = "investlife-migration-test-v4"
        private const val TEST_DB = "investlife-migration-test"
    }
}
