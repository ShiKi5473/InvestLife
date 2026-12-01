package tw.com.investlife.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 正式 Room Schema 遷移定義（嚴禁使用破壞性遷移以免清除現有帳本資料）。
 */
object Migrations {
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // H5: cash_flows 分組欄位
            db.execSQL("ALTER TABLE `cash_flows` ADD COLUMN `groupId` INTEGER")

            // M4: dividends 配股入庫交易關聯欄位
            db.execSQL("ALTER TABLE `dividends` ADD COLUMN `stockDividendTxId` INTEGER")

            // M5b: transactions 融資／融券費用與槓桿欄位
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `borrowFee` TEXT NOT NULL DEFAULT '0'")
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `interest` TEXT NOT NULL DEFAULT '0'")
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `leverageAmount` TEXT NOT NULL DEFAULT '0'")

            // M5b: accounts 融資成數與融券保證金成數
            db.execSQL("ALTER TABLE `accounts` ADD COLUMN `marginLoanRatio` TEXT NOT NULL DEFAULT '0.6'")
            db.execSQL("ALTER TABLE `accounts` ADD COLUMN `shortDepositRatio` TEXT NOT NULL DEFAULT '0.9'")

            // Part 2: 股票質押借款管理三張表與索引
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `pledge_loans` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `accountId` INTEGER NOT NULL, `lender` TEXT NOT NULL, `loanType` TEXT NOT NULL, `annualRate` TEXT NOT NULL, `warningRatio` TEXT NOT NULL DEFAULT '150', `callRatio` TEXT NOT NULL DEFAULT '130', `startDate` INTEGER NOT NULL, `maturityDate` INTEGER, `status` TEXT NOT NULL DEFAULT 'ACTIVE', `note` TEXT NOT NULL DEFAULT '', FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_pledge_loans_accountId_status` ON `pledge_loans` (`accountId`, `status`)",
            )

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `pledge_collaterals` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `loanId` INTEGER NOT NULL, `stockSymbol` TEXT NOT NULL, `stockName` TEXT NOT NULL, `shares` TEXT NOT NULL, `source` TEXT NOT NULL, `sourceAccountId` INTEGER, `pledgedDate` INTEGER NOT NULL, `releasedDate` INTEGER, FOREIGN KEY(`loanId`) REFERENCES `pledge_loans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_pledge_collaterals_loanId` ON `pledge_collaterals` (`loanId`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_pledge_collaterals_sourceAccountId_stockSymbol` ON `pledge_collaterals` (`sourceAccountId`, `stockSymbol`)",
            )

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `pledge_loan_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `loanId` INTEGER NOT NULL, `type` TEXT NOT NULL, `amount` TEXT NOT NULL, `date` INTEGER NOT NULL, `note` TEXT NOT NULL DEFAULT '', `affectsAccountCash` INTEGER NOT NULL DEFAULT 1, FOREIGN KEY(`loanId`) REFERENCES `pledge_loans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_pledge_loan_events_loanId_date` ON `pledge_loan_events` (`loanId`, `date`)",
            )
        }
    }

    /**
     * v4：daily_snapshots 新增淨資產與總負債欄位，供投資健檢計算最大回撤。
     * 舊快照維持 NULL，不以推估值回填，避免回撤計算混入不正確的歷史淨值。
     */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `daily_snapshots` ADD COLUMN `netAssetValue` TEXT")
            db.execSQL("ALTER TABLE `daily_snapshots` ADD COLUMN `totalLiabilities` TEXT")
        }
    }

    /**
     * v5：歷史市值回補。
     * - daily_snapshots 新增 isEstimated（既有快照皆為實際寫入，預設 0）
     * - 新增歷史收盤價快取與逐月下載紀錄兩張表（市場資料，可重新下載，不納入備份）
     */
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `daily_snapshots` ADD COLUMN `isEstimated` INTEGER NOT NULL DEFAULT 0")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `stock_price_history` (`symbol` TEXT NOT NULL, `date` INTEGER NOT NULL, `close` TEXT NOT NULL, PRIMARY KEY(`symbol`, `date`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `price_history_fetch_log` (`symbol` TEXT NOT NULL, `yearMonth` TEXT NOT NULL, `fetchedAtEpochMillis` INTEGER NOT NULL, PRIMARY KEY(`symbol`, `yearMonth`))",
            )
        }
    }
}
