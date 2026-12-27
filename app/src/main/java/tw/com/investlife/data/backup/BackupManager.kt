package tw.com.investlife.data.backup

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tw.com.investlife.data.history.SnapshotWriteLock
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
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.domain.model.TAIPEI_ZONE
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.util.toUserMessage
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 本地 JSON 備份與還原管理器：
 * - 支援 SAF 預設檔名 `twstock_backup_yyyyMMdd_HHmm.json`
 * - 還原前先驗證 Schema 版本、主鍵唯一性、數值合法性與外鍵完整性，再於單一資料庫 Transaction 中原子覆寫
 */
@Serializable
private data class BackupVersionHeader(
    val schemaVersion: Int? = null,
)

data class BackupRestoreResult(
    val preferencesError: String? = null,
)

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
    private val pledgeDao: PledgeDao,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val stockPriceHistoryDao: StockPriceHistoryDao,
    private val marketBundleDao: MarketBundleDao,
    private val creditLoanDao: CreditLoanDao,
    private val recurringScheduleDao: RecurringScheduleDao,
    private val stockQuoteCacheDao: StockQuoteCacheDao,
    private val snapshotWriteLock: SnapshotWriteLock,
) {
    private val backupMutex = Mutex()
    private val backupJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun defaultBackupFileName(now: LocalDateTime = LocalDateTime.now(TAIPEI_ZONE)): String {
        val stamp = now.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm"))
        return "twstock_backup_$stamp.json"
    }

    suspend fun exportBackupJson(now: LocalDateTime = LocalDateTime.now(TAIPEI_ZONE)): String =
        backupMutex.withLock {
            transactionRunner {
                val prefsSnapshot = userPreferencesRepository.getSnapshot()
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
                    pledgeLoans = pledgeDao.getAllLoans().map { it.toBackupDto() },
                    pledgeCollaterals = pledgeDao.getAllCollaterals().map { it.toBackupDto() },
                    pledgeLoanEvents = pledgeDao.getAllEvents().map { it.toBackupDto() },
                    preferences = prefsSnapshot.toBackupDto(),
                    stockPriceHistory = stockPriceHistoryDao.getAllCloses().map { it.toBackupDto() },
                    priceHistoryFetchLog = stockPriceHistoryDao.getFetchLog().map { it.toBackupDto() },
                    userMetadataOverrides = marketBundleDao.getAllUserOverrides().map { it.toBackupDto() },
                    creditLoans = creditLoanDao.getAllLoans().map { it.toBackupDto() },
                    creditLoanRateTiers = creditLoanDao.getAllRateTiers().map { it.toBackupDto() },
                    creditLoanPayments = creditLoanDao.getAllPayments().map { it.toBackupDto() },
                    recurringSchedules = recurringScheduleDao.getAllSchedules().map { it.toBackupDto() },
                    recurringOccurrences = recurringScheduleDao.getAllOccurrences().map { it.toBackupDto() },
                    manualQuotes = stockQuoteCacheDao.getManualQuotes().map { it.toBackupDto() },
                )
                backupJson.encodeToString(payload)
            }
        }

    /** 匯出後立即以還原時的規則檢查，避免要還原時才發現備份不能用 */
    suspend fun exportVerifiedBackup(now: LocalDateTime = LocalDateTime.now(TAIPEI_ZONE)): BackupExport {
        val json = exportBackupJson(now)
        return BackupExport(
            json = json,
            verificationError = validateBackupJson(json).exceptionOrNull()?.let { it.toUserMessage("備份內容不正確") },
        )
    }

    fun validateBackupJson(rawJson: String): Result<ValidatedBackup> = runCatching {
        require(rawJson.isNotBlank()) { "備份檔案內容為空" }
        // 先只讀版本號，避免較新版本的欄位或 enum 值在完整解碼時丟出原始英文序列化錯誤
        val version = backupJson.decodeFromString<BackupVersionHeader>(rawJson).schemaVersion
            ?: error("備份檔案缺少版本資訊")
        require(version in 1..CURRENT_BACKUP_SCHEMA_VERSION) {
            "此備份檔案需要較新版本的 App 才能還原（檔案版本 v$version，目前支援 v1..v$CURRENT_BACKUP_SCHEMA_VERSION）"
        }
        val rawPayload = backupJson.decodeFromString<BackupPayload>(rawJson)
        val payload = rawPayload.repairDeletedOwnerReferences()

        require(payload.schemaVersion in 1..CURRENT_BACKUP_SCHEMA_VERSION) {
            "此備份檔案需要較新版本的 App 才能還原（檔案版本 v${payload.schemaVersion}，目前支援 v1..v$CURRENT_BACKUP_SCHEMA_VERSION）"
        }
        require(payload.manualQuotes.all { it.symbol.isNotBlank() && it.lastPrice > BigDecimal.ZERO }) {
            "備份檔案手動報價包含無效的股票代號或價格"
        }
        require(payload.manualQuotes.map { it.symbol.trim().uppercase() }.distinct().size == payload.manualQuotes.size) {
            "備份檔案手動報價包含重複的股票代號"
        }

        val accountIds = payload.accounts.map { it.id }.toSet()
        val txIds = payload.transactions.map { it.id }.toSet()
        val lotIds = payload.inventoryLots.map { it.id }.toSet()
        val loanIds = payload.pledgeLoans.map { it.id }.toSet()

        require(accountIds.size == payload.accounts.size) { "備份檔案包含重複的帳戶 ID" }
        require(payload.cashFlows.map { it.id }.distinct().size == payload.cashFlows.size) {
            "備份檔案包含重複的資金紀錄 ID"
        }
        require(txIds.size == payload.transactions.size) { "備份檔案包含重複的交易紀錄 ID" }
        require(lotIds.size == payload.inventoryLots.size) { "備份檔案包含重複的庫存批次 ID" }
        require(payload.tradeLotMatches.map { it.id }.distinct().size == payload.tradeLotMatches.size) {
            "備份檔案包含重複的沖銷明細 ID"
        }
        require(payload.dividends.map { it.id }.distinct().size == payload.dividends.size) {
            "備份檔案包含重複的股利紀錄 ID"
        }
        require(payload.stockSplits.map { it.id }.distinct().size == payload.stockSplits.size) {
            "備份檔案包含重複的分割紀錄 ID"
        }
        require(payload.dailySnapshots.map { it.date to it.accountId }.distinct().size == payload.dailySnapshots.size) {
            "備份檔案包含重複的每日快照主鍵"
        }
        require(loanIds.size == payload.pledgeLoans.size) { "備份檔案包含重複的質押借款 ID" }
        require(payload.pledgeCollaterals.map { it.id }.distinct().size == payload.pledgeCollaterals.size) {
            "備份檔案包含重複的質押擔保品 ID"
        }
        require(payload.pledgeLoanEvents.map { it.id }.distinct().size == payload.pledgeLoanEvents.size) {
            "備份檔案包含重複的質押事件 ID"
        }

        val creditLoanIds = payload.creditLoans.map { it.id }.toSet()
        require(creditLoanIds.size == payload.creditLoans.size) { "備份檔案包含重複的信貸 ID" }
        require(
            payload.creditLoanRateTiers.map { it.loanId to it.fromPeriod }.distinct().size ==
                payload.creditLoanRateTiers.size,
        ) {
            "備份檔案信貸利率分段包含重複的主鍵"
        }
        require(payload.creditLoanPayments.map { it.id }.distinct().size == payload.creditLoanPayments.size) {
            "備份檔案包含重複的信貸還款 ID"
        }
        val recurringScheduleIds = payload.recurringSchedules.map { it.id }.toSet()
        require(recurringScheduleIds.size == payload.recurringSchedules.size) { "備份檔案包含重複的定期排程 ID" }
        require(
            payload.recurringOccurrences.map { it.scheduleId to it.dueDate }.distinct().size ==
                payload.recurringOccurrences.size,
        ) {
            "備份檔案定期排程紀錄包含重複的複合主鍵"
        }

        require(payload.cashFlows.all { it.amount > BigDecimal.ZERO }) {
            "備份檔案資金紀錄包含小於或等於 0 的金額"
        }
        require(payload.transactions.all { it.shares > BigDecimal.ZERO && it.price >= BigDecimal.ZERO }) {
            "備份檔案交易紀錄包含不合法的股數或價格"
        }
        require(payload.pledgeCollaterals.all { it.shares > BigDecimal.ZERO }) {
            "備份檔案質押擔保品包含小於或等於 0 的股數"
        }
        require(payload.pledgeLoanEvents.all { it.amount > BigDecimal.ZERO }) {
            "備份檔案質押事件包含小於或等於 0 的金額"
        }
        // 與 domain 模型 init 規則一致：不合法的資料一旦還原，之後每次讀取都會拋例外
        require(
            payload.cashFlows.all { it.note.codePointCount(0, it.note.length) <= CashFlow.MAX_NOTE_LENGTH },
        ) {
            "備份檔案資金紀錄的備註超過 ${CashFlow.MAX_NOTE_LENGTH} 個字"
        }
        require(payload.stockSplits.all { it.numerator > BigDecimal.ZERO && it.denominator > BigDecimal.ZERO }) {
            "備份檔案分割紀錄的比例分子與分母必須大於 0"
        }
        require(
            payload.inventoryLots.all {
                it.originalShares > BigDecimal.ZERO &&
                    it.remainingShares >= BigDecimal.ZERO &&
                    it.remainingShares <= it.originalShares
            },
        ) {
            "備份檔案庫存批次的剩餘股數不合法（必須介於 0 與原始股數之間）"
        }
        require(payload.stockPriceHistory.all { it.symbol.isNotBlank() && it.close > BigDecimal.ZERO }) {
            "備份檔案逐日收盤價包含空白代號或小於等於 0 的價格"
        }
        require(
            payload.stockPriceHistory.map { it.symbol to it.date }.distinct().size == payload.stockPriceHistory.size,
        ) {
            "備份檔案逐日收盤價包含重複的代號與日期"
        }
        require(
            payload.priceHistoryFetchLog.all {
                it.symbol.isNotBlank() && runCatching { YearMonth.parse(it.yearMonth) }.isSuccess
            },
        ) {
            "備份檔案收盤價下載紀錄的月份格式不正確"
        }
        require(payload.userMetadataOverrides.all { it.symbol.isNotBlank() }) {
            "備份檔案自訂證券屬性包含空白代號"
        }
        require(
            payload.userMetadataOverrides.map { it.symbol.trim().uppercase() }.distinct().size ==
                payload.userMetadataOverrides.size,
        ) {
            "備份檔案自訂證券屬性包含重複的證券代號"
        }
        require(
            payload.userMetadataOverrides.all { item ->
                item.exposureMultiplier == null || item.exposureMultiplier.trim().toBigDecimalOrNull() != null
            },
        ) {
            "備份檔案自訂證券屬性的曝險倍數無法解析為數值"
        }

        require(payload.cashFlows.all { it.accountId in accountIds }) {
            "備份檔案資金紀錄包含無效的帳戶參照"
        }
        require(payload.transactions.all { it.accountId in accountIds }) {
            "備份檔案交易紀錄包含無效的帳戶參照"
        }
        require(payload.inventoryLots.all { it.accountId in accountIds && it.buyTxId in txIds }) {
            "備份檔案庫存批次包含無效的參照"
        }
        require(
            payload.tradeLotMatches.all {
                it.accountId in accountIds &&
                    it.closeTxId in txIds &&
                    it.openTxId in txIds &&
                    it.lotId in lotIds
            },
        ) {
            "備份檔案沖銷明細包含無效的參照"
        }
        require(
            payload.dividends.all {
                it.accountId in accountIds && (it.stockDividendTxId == null || it.stockDividendTxId in txIds)
            },
        ) {
            "備份檔案股利紀錄包含無效的帳戶或配股交易參照"
        }
        require(payload.dailySnapshots.all { it.accountId in accountIds }) {
            "備份檔案每日快照包含無效的帳戶參照"
        }
        require(payload.pledgeLoans.all { it.accountId in accountIds }) {
            "備份檔案質押借款包含無效的帳戶參照"
        }
        require(
            payload.pledgeCollaterals.all {
                it.loanId in loanIds && (it.sourceAccountId == null || it.sourceAccountId in accountIds)
            },
        ) {
            "備份檔案質押擔保品包含無效的借款或來源帳戶參照"
        }
        require(payload.pledgeLoanEvents.all { it.loanId in loanIds }) {
            "備份檔案質押事件包含無效的借款參照"
        }
        require(
            payload.creditLoans.all {
                it.principal >= BigDecimal.ZERO &&
                    it.originationFee >= BigDecimal.ZERO &&
                    it.termMonths >= 1 &&
                    it.paymentDay in 1..31 &&
                    it.gracePeriodMonths >= 0 &&
                    it.gracePeriodMonths <= it.termMonths &&
                    (it.depositAccountId == null || it.depositAccountId in accountIds)
            },
        ) {
            "備份檔案信貸主檔包含不合法的金額、期數或撥入帳戶參照"
        }
        require(
            payload.creditLoanRateTiers.all {
                it.loanId in creditLoanIds && it.fromPeriod >= 1 && it.annualRate >= BigDecimal.ZERO
            },
        ) {
            "備份檔案信貸利率分段包含無效參照、起始期數或負利率"
        }
        val tiersByLoan = payload.creditLoanRateTiers.groupBy { it.loanId }
        require(
            payload.creditLoans.all { loan ->
                val tiers = tiersByLoan[loan.id].orEmpty()
                tiers.isNotEmpty() && tiers.minOf { it.fromPeriod } == 1
            },
        ) {
            "備份檔案信貸缺少利率分段或第一段起始期數不為 1"
        }
        val creditLoanMap = payload.creditLoans.associateBy { it.id }
        require(
            payload.creditLoanPayments.all { payment ->
                val loan = creditLoanMap[payment.loanId] ?: return@all false
                payment.principal >= BigDecimal.ZERO &&
                    payment.interest >= BigDecimal.ZERO &&
                    payment.penalty >= BigDecimal.ZERO &&
                    payment.fee >= BigDecimal.ZERO &&
                    (payment.periodNo == null || payment.periodNo >= 1) &&
                    (payment.fundSource != CreditLoanFundSource.ACCOUNT_CASH || loan.depositAccountId != null)
            },
        ) {
            "備份檔案信貸還款紀錄包含不合法的金額或扣款來源"
        }
        require(
            payload.recurringSchedules.all { schedule ->
                val dateOrderOk = schedule.endDate == null || !schedule.endDate.isBefore(schedule.startDate)
                val targetOk = when (schedule.scheduleType) {
                    RecurringScheduleType.STOCK_DCA -> {
                        val hasAmountXorShares = (schedule.amount != null) xor (schedule.shares != null)
                        val positiveQty = (schedule.amount == null || schedule.amount > BigDecimal.ZERO) &&
                            (schedule.shares == null || schedule.shares > BigDecimal.ZERO)
                        schedule.targetId in accountIds &&
                            !schedule.stockSymbol.isNullOrBlank() &&
                            hasAmountXorShares &&
                            positiveQty
                    }
                    RecurringScheduleType.CREDIT_LOAN_REPAYMENT -> {
                        val loan = creditLoanMap[schedule.targetId] ?: return@all false
                        schedule.fundSource != CreditLoanFundSource.ACCOUNT_CASH || loan.depositAccountId != null
                    }
                }
                dateOrderOk && targetOk && schedule.daysSpec.isNotBlank()
            },
        ) {
            "備份檔案定期排程包含無效的標的參照、金額／股數設定或起訖日期"
        }
        require(payload.recurringOccurrences.all { it.scheduleId in recurringScheduleIds }) {
            "備份檔案定期排程執行紀錄包含無效的排程參照"
        }

        ValidatedBackup(
            schemaVersion = payload.schemaVersion,
            exportedAt = payload.exportedAt,
            accountCount = payload.accounts.size,
            transactionCount = payload.transactions.size,
            dividendCount = payload.dividends.size,
            payload = payload,
            droppedScheduleCount = rawPayload.recurringSchedules.size - payload.recurringSchedules.size,
        )
    }

    suspend fun restoreValidatedBackup(validated: ValidatedBackup) {
        restoreValidatedBackupWithResult(validated)
    }

    suspend fun restoreValidatedBackupWithResult(validated: ValidatedBackup): BackupRestoreResult = backupMutex.withLock {
        snapshotWriteLock.withLock {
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
                if (payload.pledgeLoans.isNotEmpty()) {
                    pledgeDao.insertAllLoans(payload.pledgeLoans.map { it.toEntity() })
                }
                if (payload.pledgeCollaterals.isNotEmpty()) {
                    pledgeDao.insertAllCollaterals(payload.pledgeCollaterals.map { it.toEntity() })
                }
                if (payload.pledgeLoanEvents.isNotEmpty()) {
                    pledgeDao.insertAllEvents(payload.pledgeLoanEvents.map { it.toEntity() })
                }
                // 逐日收盤價屬於市場資料：備份內有才整批取代；取代時一律先清抓取紀錄，避免歷史回補誤認已下載
                if (payload.stockPriceHistory.isNotEmpty()) {
                    stockPriceHistoryDao.deleteAllCloses()
                    stockPriceHistoryDao.deleteAllFetchLog()
                    stockPriceHistoryDao.upsertCloses(payload.stockPriceHistory.map { it.toEntity() })
                    // 記為已下載卻沒有收盤價的月份不還原：舊版只查單一交易所，讓歷史回補重查一次
                    val monthsWithCloses = payload.stockPriceHistory
                        .map { it.symbol to YearMonth.from(it.date).toString() }
                        .toSet()
                    val usableLog = payload.priceHistoryFetchLog.filter { (it.symbol to it.yearMonth) in monthsWithCloses }
                    if (usableLog.isNotEmpty()) {
                        stockPriceHistoryDao.upsertFetchLogs(usableLog.map { it.toEntity() })
                    }
                } else if (payload.priceHistoryFetchLog.isNotEmpty()) {
                    stockPriceHistoryDao.deleteAllFetchLog()
                }
                // 還原後清掉資料包套用狀態，下次同步才會補齊備份時間點之後缺少的收盤價
                marketBundleDao.deleteAllFileStates()
                marketBundleDao.deleteAllUserOverrides()
                if (payload.userMetadataOverrides.isNotEmpty()) {
                    marketBundleDao.upsertUserOverrides(payload.userMetadataOverrides.map { it.toEntity() })
                }
                if (payload.creditLoans.isNotEmpty()) {
                    creditLoanDao.insertAllLoans(payload.creditLoans.map { it.toEntity() })
                }
                if (payload.creditLoanRateTiers.isNotEmpty()) {
                    creditLoanDao.insertAllRateTiers(payload.creditLoanRateTiers.map { it.toEntity() })
                }
                if (payload.creditLoanPayments.isNotEmpty()) {
                    creditLoanDao.insertAllPayments(payload.creditLoanPayments.map { it.toEntity() })
                }
                if (payload.recurringSchedules.isNotEmpty()) {
                    recurringScheduleDao.insertAllSchedules(payload.recurringSchedules.map { it.toEntity() })
                }
                if (payload.recurringOccurrences.isNotEmpty()) {
                    recurringScheduleDao.insertAllOccurrences(payload.recurringOccurrences.map { it.toEntity() })
                }
                if (payload.manualQuotes.isNotEmpty()) {
                    // 手機上已有較新的收盤報價時，不用備份裡的舊手動價蓋掉；但仍保留手動設定的殖利率
                    val normalizedSymbols = payload.manualQuotes.map { it.symbol.trim().uppercase() }.distinct()
                    val existingBySymbol = stockQuoteCacheDao.getBySymbols(normalizedSymbols)
                        .associateBy { it.symbol.trim().uppercase() }
                    val quotes = payload.manualQuotes.mapNotNull { dto ->
                        val incoming = dto.toEntity()
                        val key = incoming.symbol.trim().uppercase()
                        val existing = existingBySymbol[key]
                        if (existing != null && existing.quoteDate != null &&
                            incoming.updatedAtEpochMillis <= existing.updatedAtEpochMillis
                        ) {
                            if (incoming.dividendYieldPercent > BigDecimal.ZERO &&
                                existing.dividendYieldPercent.compareTo(incoming.dividendYieldPercent) != 0
                            ) {
                                existing.copy(dividendYieldPercent = incoming.dividendYieldPercent)
                            } else {
                                null
                            }
                        } else {
                            incoming
                        }
                    }
                    if (quotes.isNotEmpty()) stockQuoteCacheDao.upsertQuotes(quotes)
                }
            }
            val prefsError = payload.preferences?.let { prefs ->
                runCatching {
                    userPreferencesRepository.setAdjustCostWithDividendInventory(prefs.adjustCostWithDividendInventory)
                    userPreferencesRepository.setAdjustCostWithDividendRealized(prefs.adjustCostWithDividendRealized)
                    userPreferencesRepository.setIncludeFeeDiscountInUnrealized(prefs.includeFeeDiscountInUnrealized)
                    userPreferencesRepository.setFeeRoundingMode(prefs.feeRoundingMode)
                    userPreferencesRepository.setManualLotSelectionEnabled(prefs.manualLotSelectionEnabled)
                    userPreferencesRepository.setShowHomeAnnualizedReturn(prefs.showHomeAnnualizedReturn)
                    userPreferencesRepository.setYahooFallbackEnabled(prefs.yahooFallbackEnabled)
                    userPreferencesRepository.setIncomeCoverageBasis(prefs.incomeCoverageBasis)
                    // 備份內的門檻組合不合理時略過，維持目前設定
                    prefs.diagnosticThresholds?.toDomain()
                        ?.takeIf { it.isValid() }
                        ?.let { userPreferencesRepository.setDiagnosticThresholds(it) }
                }.exceptionOrNull()?.let { it.toUserMessage("設定寫入失敗") }
            }
            BackupRestoreResult(preferencesError = prefsError)
        }
    }

    suspend fun wipeAllAccountData() = backupMutex.withLock {
        snapshotWriteLock.withLock {
            transactionRunner {
                clearAllTablesInOrder()
                stockPriceHistoryDao.deleteAllFetchLog()
                marketBundleDao.deleteAllFileStates()
            }
        }
    }

    private suspend fun clearAllTablesInOrder() {
        recurringScheduleDao.deleteAllOccurrences()
        recurringScheduleDao.deleteAllSchedules()
        creditLoanDao.deleteAllPayments()
        creditLoanDao.deleteAllRateTiers()
        creditLoanDao.deleteAllLoans()
        pledgeDao.deleteAllEvents()
        pledgeDao.deleteAllCollaterals()
        pledgeDao.deleteAllLoans()
        dailySnapshotDao.deleteAll()
        tradeLotMatchDao.deleteAll()
        inventoryLotDao.deleteAll()
        dividendDao.deleteAll()
        cashFlowDao.deleteAll()
        transactionDao.deleteAll()
        stockSplitDao.deleteAll()
        marketBundleDao.deleteAllUserOverrides()
        accountDao.deleteAll()
    }
}
