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

    /**
     * v6：外部靜態資料包與交易日曆（僅新增 6 張資料表，不改動既有資料表）。
     */
    val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `market_metadata` (`symbol` TEXT NOT NULL, `name` TEXT NOT NULL, `exchange` TEXT NOT NULL, `market` TEXT NOT NULL DEFAULT 'TW', `currency` TEXT NOT NULL DEFAULT 'TWD', `isin` TEXT, `assetType` TEXT NOT NULL, `industryCode` TEXT, `industryName` TEXT, `gicsSector` TEXT, `etfScope` TEXT, `exposureMultiplier` TEXT NOT NULL DEFAULT '1', `proxySymbol` TEXT, `updatedAtEpochMillis` INTEGER NOT NULL, PRIMARY KEY(`symbol`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `etf_sector_weights` (`etfSymbol` TEXT NOT NULL, `sector` TEXT NOT NULL, `weight` TEXT NOT NULL, PRIMARY KEY(`etfSymbol`, `sector`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `etf_top_holdings` (`etfSymbol` TEXT NOT NULL, `holdingSymbol` TEXT NOT NULL, `weight` TEXT NOT NULL, PRIMARY KEY(`etfSymbol`, `holdingSymbol`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `user_metadata_override` (`symbol` TEXT NOT NULL, `industryName` TEXT, `etfScope` TEXT, `exposureMultiplier` TEXT, `proxySymbol` TEXT, `note` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`symbol`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `market_holidays` (`date` INTEGER NOT NULL, `name` TEXT NOT NULL, PRIMARY KEY(`date`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `bundle_file_state` (`path` TEXT NOT NULL, `sha256` TEXT NOT NULL, `appliedAtEpochMillis` INTEGER NOT NULL, PRIMARY KEY(`path`))",
            )
        }
    }

    /**
     * v7：信用貸款模組（credit_loans、credit_loan_rate_tiers、credit_loan_payments）。
     */
    val MIGRATION_6_7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `credit_loans` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `bank` TEXT NOT NULL, `principal` TEXT NOT NULL, `originationFee` TEXT NOT NULL DEFAULT '0', `feeDeductedFromProceeds` INTEGER NOT NULL DEFAULT 1, `startDate` INTEGER NOT NULL, `termMonths` INTEGER NOT NULL, `paymentDay` INTEGER NOT NULL, `amortization` TEXT NOT NULL DEFAULT 'EQUAL_PAYMENT', `gracePeriodMonths` INTEGER NOT NULL DEFAULT 0, `lockInEndDate` INTEGER, `depositAccountId` INTEGER, `status` TEXT NOT NULL DEFAULT 'ACTIVE', `note` TEXT NOT NULL DEFAULT '', FOREIGN KEY(`depositAccountId`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_credit_loans_depositAccountId_status` ON `credit_loans` (`depositAccountId`, `status`)",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `credit_loan_rate_tiers` (`loanId` INTEGER NOT NULL, `fromPeriod` INTEGER NOT NULL, `annualRate` TEXT NOT NULL, PRIMARY KEY(`loanId`, `fromPeriod`), FOREIGN KEY(`loanId`) REFERENCES `credit_loans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `credit_loan_payments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `loanId` INTEGER NOT NULL, `periodNo` INTEGER, `paidDate` INTEGER NOT NULL, `principal` TEXT NOT NULL, `interest` TEXT NOT NULL DEFAULT '0', `penalty` TEXT NOT NULL DEFAULT '0', `fee` TEXT NOT NULL DEFAULT '0', `fundSource` TEXT NOT NULL DEFAULT 'EXTERNAL_FUNDS', `note` TEXT NOT NULL DEFAULT '', FOREIGN KEY(`loanId`) REFERENCES `credit_loans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_credit_loan_payments_loanId_paidDate` ON `credit_loan_payments` (`loanId`, `paidDate`)",
            )
        }
    }

    /**
     * v8：共用定期排程引擎（recurring_schedules、recurring_occurrences）。
     */
    val MIGRATION_7_8 = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `recurring_schedules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `scheduleType` TEXT NOT NULL, `targetId` INTEGER NOT NULL, `stockSymbol` TEXT, `amount` TEXT, `shares` TEXT, `fundSource` TEXT NOT NULL DEFAULT 'EXTERNAL_FUNDS', `frequencyType` TEXT NOT NULL, `daysSpec` TEXT NOT NULL, `holidayPolicy` TEXT NOT NULL DEFAULT 'NEXT_TRADING_DAY', `executionMode` TEXT NOT NULL DEFAULT 'PENDING_CONFIRMATION', `startDate` INTEGER NOT NULL, `endDate` INTEGER, `isEnabled` INTEGER NOT NULL DEFAULT 1, `lastProcessedDate` INTEGER, `note` TEXT NOT NULL DEFAULT '')",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_recurring_schedules_scheduleType_targetId_isEnabled` ON `recurring_schedules` (`scheduleType`, `targetId`, `isEnabled`)",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `recurring_occurrences` (`scheduleId` INTEGER NOT NULL, `dueDate` INTEGER NOT NULL, `scheduledFor` INTEGER NOT NULL, `status` TEXT NOT NULL DEFAULT 'PENDING', `resultRefId` INTEGER, `calendarConfirmed` INTEGER NOT NULL DEFAULT 0, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`scheduleId`, `dueDate`), FOREIGN KEY(`scheduleId`) REFERENCES `recurring_schedules`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_recurring_occurrences_status_scheduledFor` ON `recurring_occurrences` (`status`, `scheduledFor`)",
            )
        }
    }

    /**
     * v9：
     * - `stock_quote_cache` 新增行情日期，區分「價格屬於哪個交易日」與「何時寫入」。
     * - 清除舊版刪除帳戶／信貸後殘留的定期排程，並將已無撥入帳戶的「帳戶扣款」改列外部資金，
     *   避免匯出的備份無法還原。遷移期間外鍵未啟用，因此執行紀錄需自行刪除。
     */
    val MIGRATION_8_9 = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `stock_quote_cache` ADD COLUMN `quoteDate` INTEGER")
            db.execSQL(
                "DELETE FROM `recurring_schedules` WHERE `scheduleType` = 'STOCK_DCA' AND `targetId` NOT IN (SELECT `id` FROM `accounts`)",
            )
            db.execSQL(
                "DELETE FROM `recurring_schedules` WHERE `scheduleType` = 'CREDIT_LOAN_REPAYMENT' AND `targetId` NOT IN (SELECT `id` FROM `credit_loans`)",
            )
            db.execSQL(
                "DELETE FROM `recurring_occurrences` WHERE `scheduleId` NOT IN (SELECT `id` FROM `recurring_schedules`)",
            )
            db.execSQL(
                "UPDATE `recurring_schedules` SET `fundSource` = 'EXTERNAL_FUNDS' WHERE `scheduleType` = 'CREDIT_LOAN_REPAYMENT' AND `fundSource` = 'ACCOUNT_CASH' AND `targetId` IN (SELECT `id` FROM `credit_loans` WHERE `depositAccountId` IS NULL)",
            )
            db.execSQL(
                "UPDATE `credit_loan_payments` SET `fundSource` = 'EXTERNAL_FUNDS' WHERE `fundSource` = 'ACCOUNT_CASH' AND `loanId` IN (SELECT `id` FROM `credit_loans` WHERE `depositAccountId` IS NULL)",
            )
        }
    }

    /**
     * v10：credit_loans 新增提前還本後的還款方式；既有貸款沿用原本的計算（每期金額不變、縮短年限）。
     */
    val MIGRATION_9_10 = object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `credit_loans` ADD COLUMN `prepaymentMode` TEXT NOT NULL DEFAULT 'SHORTEN_TERM'")
        }
    }

    /**
     * v11：transactions 記錄平倉是否由使用者手動指定批次；既有交易無從得知，維持 NULL。
     */
    val MIGRATION_10_11 = object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `transactions` ADD COLUMN `isManualLotSelection` INTEGER")
        }
    }
}
