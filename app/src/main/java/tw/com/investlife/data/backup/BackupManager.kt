package tw.com.investlife.data.backup

import kotlinx.serialization.json.Json
import tw.com.investlife.data.local.dao.AccountDao
import tw.com.investlife.data.local.dao.CashFlowDao
import tw.com.investlife.data.local.dao.DailySnapshotDao
import tw.com.investlife.data.local.dao.DividendDao
import tw.com.investlife.data.local.dao.InventoryLotDao
import tw.com.investlife.data.local.dao.StockSplitDao
import tw.com.investlife.data.local.dao.TradeLotMatchDao
import tw.com.investlife.data.local.dao.TransactionDao
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 本地 JSON 備份與還原管理器：
 * - 支援 SAF 預設檔名 `twstock_backup_yyyyMMdd_HHmm.json`
 * - 還原前先驗證 Schema 版本與外鍵完整性，再於單一資料庫 Transaction 中原子覆寫
 */
@Singleton
class BackupManager @Inject constructor(
    private val transactionRunner: DatabaseTransactionRunner,
    private val accountDao: AccountDao,
    private val cashFlowDao: CashFlowDao,
    private val transactionDao: TransactionDao,
    private val inventoryLotDao: InventoryLotDao,
    private val tradeLotMatchDao: TradeLotMatchDao,
    private val dividendDao: DividendDao,
    private val stockSplitDao: StockSplitDao,
    private val dailySnapshotDao: DailySnapshotDao,
) {
    private val backupJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun defaultBackupFileName(now: LocalDateTime = LocalDateTime.now()): String {
        val stamp = now.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm"))
        return "twstock_backup_$stamp.json"
    }

    suspend fun exportBackupJson(now: LocalDateTime = LocalDateTime.now()): String =
        transactionRunner {
            val payload = BackupPayload(
                schemaVersion = CURRENT_BACKUP_SCHEMA_VERSION,
                exportedAt = now.toString(),
                accounts = accountDao.getAll().map { it.toBackupDto() },
                cashFlows = cashFlowDao.getAll().map { it.toBackupDto() },
                transactions = transactionDao.getAll().map { it.toBackupDto() },
                inventoryLots = inventoryLotDao.getAll().map { it.toBackupDto() },
                tradeLotMatches = tradeLotMatchDao.getAll().map { it.toBackupDto() },
                dividends = dividendDao.getAll().map { it.toBackupDto() },
                stockSplits = stockSplitDao.getAll().map { it.toBackupDto() },
                dailySnapshots = dailySnapshotDao.getAll().map { it.toBackupDto() },
            )
            backupJson.encodeToString(payload)
        }

    fun validateBackupJson(rawJson: String): Result<ValidatedBackup> = runCatching {
        require(rawJson.isNotBlank()) { "備份檔案內容為空" }
        val payload = backupJson.decodeFromString<BackupPayload>(rawJson)

        require(payload.schemaVersion in 1..CURRENT_BACKUP_SCHEMA_VERSION) {
            "不支援的備份 Schema 版本 (${payload.schemaVersion})，目前僅支援 v$CURRENT_BACKUP_SCHEMA_VERSION"
        }

        val accountIds = payload.accounts.map { it.id }.toSet()
        val txIds = payload.transactions.map { it.id }.toSet()

        require(payload.cashFlows.all { it.accountId in accountIds }) {
            "備份檔案資金紀錄包含無效的帳戶參照"
        }
        require(payload.transactions.all { it.accountId in accountIds }) {
            "備份檔案交易紀錄包含無效的帳戶參照"
        }
        require(payload.inventoryLots.all { it.accountId in accountIds && it.buyTxId in txIds }) {
            "備份檔案庫存批次包含無效的參照"
        }
        require(payload.tradeLotMatches.all { it.accountId in accountIds && it.closeTxId in txIds }) {
            "備份檔案沖銷明細包含無效的參照"
        }
        require(payload.dividends.all { it.accountId in accountIds }) {
            "備份檔案股利紀錄包含無效的帳戶參照"
        }
        require(payload.dailySnapshots.all { it.accountId in accountIds }) {
            "備份檔案每日快照包含無效的帳戶參照"
        }

        ValidatedBackup(
            schemaVersion = payload.schemaVersion,
            exportedAt = payload.exportedAt,
            accountCount = payload.accounts.size,
            transactionCount = payload.transactions.size,
            dividendCount = payload.dividends.size,
            payload = payload,
        )
    }

    suspend fun restoreValidatedBackup(validated: ValidatedBackup) {
        val payload = validated.payload
        transactionRunner {
            clearAllTablesInOrder()

            if (payload.accounts.isNotEmpty()) {
                accountDao.insertAll(payload.accounts.map { it.toEntity() })
            }
            if (payload.stockSplits.isNotEmpty()) {
                stockSplitDao.insertAll(payload.stockSplits.map { it.toEntity() })
            }
            if (payload.cashFlows.isNotEmpty()) {
                cashFlowDao.insertAll(payload.cashFlows.map { it.toEntity() })
            }
            if (payload.transactions.isNotEmpty()) {
                transactionDao.insertAll(payload.transactions.map { it.toEntity() })
            }
            if (payload.inventoryLots.isNotEmpty()) {
                inventoryLotDao.insertAll(payload.inventoryLots.map { it.toEntity() })
            }
            if (payload.tradeLotMatches.isNotEmpty()) {
                tradeLotMatchDao.insertAll(payload.tradeLotMatches.map { it.toEntity() })
            }
            if (payload.dividends.isNotEmpty()) {
                dividendDao.insertAll(payload.dividends.map { it.toEntity() })
            }
            if (payload.dailySnapshots.isNotEmpty()) {
                dailySnapshotDao.insertAll(payload.dailySnapshots.map { it.toEntity() })
            }
        }
    }

    suspend fun wipeAllAccountData() {
        transactionRunner {
            clearAllTablesInOrder()
        }
    }

    private suspend fun clearAllTablesInOrder() {
        dailySnapshotDao.deleteAll()
        tradeLotMatchDao.deleteAll()
        inventoryLotDao.deleteAll()
        dividendDao.deleteAll()
        cashFlowDao.deleteAll()
        transactionDao.deleteAll()
        stockSplitDao.deleteAll()
        accountDao.deleteAll()
    }
}
