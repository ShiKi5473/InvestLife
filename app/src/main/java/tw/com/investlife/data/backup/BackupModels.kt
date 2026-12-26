package tw.com.investlife.data.backup

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import tw.com.investlife.data.local.entity.AccountEntity
import tw.com.investlife.data.local.entity.CashFlowEntity
import tw.com.investlife.data.local.entity.CreditLoanEntity
import tw.com.investlife.data.local.entity.CreditLoanPaymentEntity
import tw.com.investlife.data.local.entity.CreditLoanRateTierEntity
import tw.com.investlife.data.local.entity.DailySnapshotEntity
import tw.com.investlife.data.local.entity.DividendEntity
import tw.com.investlife.data.local.entity.InventoryLotEntity
import tw.com.investlife.data.local.entity.PledgeCollateralEntity
import tw.com.investlife.data.local.entity.PledgeLoanEntity
import tw.com.investlife.data.local.entity.PledgeLoanEventEntity
import tw.com.investlife.data.local.entity.PriceHistoryFetchLogEntity
import tw.com.investlife.data.local.entity.RecurringOccurrenceEntity
import tw.com.investlife.data.local.entity.RecurringScheduleEntity
import tw.com.investlife.data.local.entity.StockPriceHistoryEntity
import tw.com.investlife.data.local.entity.StockQuoteCacheEntity
import tw.com.investlife.data.local.entity.StockSplitEntity
import tw.com.investlife.data.local.entity.TradeLotMatchEntity
import tw.com.investlife.data.local.entity.TransactionEntity
import tw.com.investlife.data.local.entity.UserMetadataOverrideEntity
import tw.com.investlife.data.remote.serializer.BigDecimalSerializer
import tw.com.investlife.domain.analytics.DiagnosticThresholds
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.CreditLoanAmortization
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPrepaymentMode
import tw.com.investlife.domain.model.CreditLoanStatus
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
import tw.com.investlife.domain.model.TradeType
import java.math.BigDecimal
import java.time.LocalDate

const val CURRENT_BACKUP_SCHEMA_VERSION = 3

object LocalDateIsoSerializer : KSerializer<LocalDate> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("LocalDate", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: LocalDate) {
        encoder.encodeString(value.toString())
    }

    override fun deserialize(decoder: Decoder): LocalDate =
        LocalDate.parse(decoder.decodeString())
}

@Serializable
data class BackupPayload(
    val schemaVersion: Int = CURRENT_BACKUP_SCHEMA_VERSION,
    val exportedAt: String,
    val accounts: List<AccountBackupDto> = emptyList(),
    val cashFlows: List<CashFlowBackupDto> = emptyList(),
    val transactions: List<TransactionBackupDto> = emptyList(),
    val inventoryLots: List<InventoryLotBackupDto> = emptyList(),
    val tradeLotMatches: List<TradeLotMatchBackupDto> = emptyList(),
    val dividends: List<DividendBackupDto> = emptyList(),
    val stockSplits: List<StockSplitBackupDto> = emptyList(),
    val dailySnapshots: List<DailySnapshotBackupDto> = emptyList(),
    val pledgeLoans: List<PledgeLoanBackupDto> = emptyList(),
    val pledgeCollaterals: List<PledgeCollateralBackupDto> = emptyList(),
    val pledgeLoanEvents: List<PledgeLoanEventBackupDto> = emptyList(),
    val preferences: PreferencesBackupDto? = null,
    // 逐日個股收盤價與逐月下載紀錄（Room v5）；舊版備份沒有這兩個欄位，還原時保留手機上現有的資料
    val stockPriceHistory: List<StockPriceHistoryBackupDto> = emptyList(),
    val priceHistoryFetchLog: List<PriceHistoryFetchLogBackupDto> = emptyList(),
    // 使用者自訂證券屬性覆寫（Room v6）；舊版備份沒有此欄位時預設為空
    val userMetadataOverrides: List<UserMetadataOverrideBackupDto> = emptyList(),
    // 信用貸款模組（Room v7）；舊版備份沒有此欄位時預設為空
    val creditLoans: List<CreditLoanBackupDto> = emptyList(),
    val creditLoanRateTiers: List<CreditLoanRateTierBackupDto> = emptyList(),
    val creditLoanPayments: List<CreditLoanPaymentBackupDto> = emptyList(),
    // 共用定期排程（Room v8）；舊版備份沒有此欄位時預設為空
    val recurringSchedules: List<RecurringScheduleBackupDto> = emptyList(),
    val recurringOccurrences: List<RecurringOccurrenceBackupDto> = emptyList(),
    // 使用者手動輸入／無行情日期之報價（Backup v3）；舊版備份沒有此欄位時預設為空
    val manualQuotes: List<StockQuoteBackupDto> = emptyList(),
)

@Serializable
data class StockQuoteBackupDto(
    val symbol: String,
    val name: String,
    val market: String,
    @Serializable(with = BigDecimalSerializer::class)
    val lastPrice: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class)
    val previousClose: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class)
    val changeAmount: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class)
    val changePercent: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class)
    val dividendYieldPercent: BigDecimal = BigDecimal.ZERO,
    val updatedAtEpochMillis: Long = 0L,
)

fun StockQuoteCacheEntity.toBackupDto() = StockQuoteBackupDto(
    symbol = symbol,
    name = name,
    market = market,
    lastPrice = lastPrice,
    previousClose = previousClose,
    changeAmount = changeAmount,
    changePercent = changePercent,
    dividendYieldPercent = dividendYieldPercent,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

fun StockQuoteBackupDto.toEntity() = StockQuoteCacheEntity(
    symbol = symbol.trim().uppercase(),
    name = name,
    market = market,
    lastPrice = lastPrice,
    previousClose = previousClose,
    changeAmount = changeAmount,
    changePercent = changePercent,
    dividendYieldPercent = dividendYieldPercent,
    updatedAtEpochMillis = updatedAtEpochMillis,
    quoteDate = null,
)

@Serializable
data class UserMetadataOverrideBackupDto(
    val symbol: String,
    val industryName: String? = null,
    val etfScope: String? = null,
    val exposureMultiplier: String? = null,
    val proxySymbol: String? = null,
    val note: String = "",
)

fun UserMetadataOverrideEntity.toBackupDto() = UserMetadataOverrideBackupDto(
    symbol = symbol,
    industryName = industryName,
    etfScope = etfScope,
    exposureMultiplier = exposureMultiplier?.toPlainString(),
    proxySymbol = proxySymbol,
    note = note,
)

fun UserMetadataOverrideBackupDto.toEntity() = UserMetadataOverrideEntity(
    symbol = symbol.trim().uppercase(),
    industryName = industryName?.trim()?.takeIf { it.isNotEmpty() },
    etfScope = etfScope?.trim()?.takeIf { it.isNotEmpty() },
    exposureMultiplier = exposureMultiplier?.trim()?.let(::BigDecimal),
    proxySymbol = proxySymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
    note = note,
)

@Serializable
data class StockPriceHistoryBackupDto(
    val symbol: String,
    @Serializable(with = LocalDateIsoSerializer::class) val date: LocalDate,
    @Serializable(with = BigDecimalSerializer::class) val close: BigDecimal,
)

@Serializable
data class PriceHistoryFetchLogBackupDto(
    val symbol: String,
    /** "yyyy-MM" */
    val yearMonth: String,
    val fetchedAtEpochMillis: Long,
)

fun StockPriceHistoryEntity.toBackupDto() = StockPriceHistoryBackupDto(symbol, date, close)
fun StockPriceHistoryBackupDto.toEntity() = StockPriceHistoryEntity(symbol, date, close)
fun PriceHistoryFetchLogEntity.toBackupDto() = PriceHistoryFetchLogBackupDto(symbol, yearMonth, fetchedAtEpochMillis)
fun PriceHistoryFetchLogBackupDto.toEntity() = PriceHistoryFetchLogEntity(symbol, yearMonth, fetchedAtEpochMillis)

@Serializable
data class AccountBackupDto(
    val id: Long,
    val name: String,
    val note: String = "",
    @Serializable(with = BigDecimalSerializer::class) val initialCapital: BigDecimal,
    @Serializable(with = LocalDateIsoSerializer::class) val initialDate: LocalDate,
    @Serializable(with = BigDecimalSerializer::class) val feeDiscount: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val minFeeRegular: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val minFeeOddLot: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val marginRate: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val shortRate: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val shortFeeRate: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val marginLoanRatio: BigDecimal = BigDecimal("0.6"),
    @Serializable(with = BigDecimalSerializer::class) val shortDepositRatio: BigDecimal = BigDecimal("0.9"),
    val includeInSummary: Boolean,
    val sortOrder: Int,
)

@Serializable
data class CashFlowBackupDto(
    val id: Long,
    val accountId: Long,
    val type: CashFlowType,
    @Serializable(with = BigDecimalSerializer::class) val amount: BigDecimal,
    @Serializable(with = LocalDateIsoSerializer::class) val date: LocalDate,
    val note: String = "",
    val groupId: Long? = null,
)

@Serializable
data class TransactionBackupDto(
    val id: Long,
    val accountId: Long,
    val stockSymbol: String,
    val stockName: String,
    val tradeType: TradeType,
    @Serializable(with = BigDecimalSerializer::class) val shares: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val price: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val fee: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val tax: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val netAmount: BigDecimal,
    @Serializable(with = LocalDateIsoSerializer::class) val date: LocalDate,
    val note: String = "",
    @Serializable(with = BigDecimalSerializer::class) val realizedPnl: BigDecimal? = null,
    @Serializable(with = BigDecimalSerializer::class) val matchedCostBasis: BigDecimal? = null,
    @Serializable(with = BigDecimalSerializer::class) val borrowFee: BigDecimal = BigDecimal.ZERO,
    @Serializable(with = BigDecimalSerializer::class) val interest: BigDecimal = BigDecimal.ZERO,
    @Serializable(with = BigDecimalSerializer::class) val leverageAmount: BigDecimal = BigDecimal.ZERO,
    val isManualLotSelection: Boolean? = null,
)

@Serializable
data class InventoryLotBackupDto(
    val id: Long,
    val accountId: Long,
    val stockSymbol: String,
    val buyTxId: Long,
    @Serializable(with = BigDecimalSerializer::class) val originalShares: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val remainingShares: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val unitCost: BigDecimal,
    @Serializable(with = LocalDateIsoSerializer::class) val buyDate: LocalDate,
    val customSortOrder: Int,
)

@Serializable
data class TradeLotMatchBackupDto(
    val id: Long,
    val closeTxId: Long,
    val openTxId: Long,
    val lotId: Long,
    val accountId: Long,
    val stockSymbol: String,
    val stockName: String,
    @Serializable(with = BigDecimalSerializer::class) val matchedShares: BigDecimal,
    @Serializable(with = LocalDateIsoSerializer::class) val openDate: LocalDate,
    @Serializable(with = BigDecimalSerializer::class) val openUnitCost: BigDecimal,
    @Serializable(with = LocalDateIsoSerializer::class) val closeDate: LocalDate,
    @Serializable(with = BigDecimalSerializer::class) val closePrice: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val allocatedCostBasis: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val allocatedNetProceeds: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val allocatedFee: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val allocatedTax: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val realizedPnl: BigDecimal,
)

@Serializable
data class DividendBackupDto(
    val id: Long,
    val accountId: Long,
    val stockSymbol: String,
    val stockName: String = "",
    @Serializable(with = LocalDateIsoSerializer::class) val exDate: LocalDate,
    @Serializable(with = LocalDateIsoSerializer::class) val payDate: LocalDate,
    @Serializable(with = BigDecimalSerializer::class) val cashPerShare: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val stockPerShare: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val heldShares: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val nhiFee: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val remittanceFee: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val netCash: BigDecimal,
    val stockDividendTxId: Long? = null,
)

@Serializable
data class StockSplitBackupDto(
    val id: Long,
    val stockSymbol: String,
    @Serializable(with = LocalDateIsoSerializer::class) val effectiveDate: LocalDate,
    @Serializable(with = BigDecimalSerializer::class) val numerator: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val denominator: BigDecimal,
)

@Serializable
data class DailySnapshotBackupDto(
    @Serializable(with = LocalDateIsoSerializer::class) val date: LocalDate,
    val accountId: Long,
    @Serializable(with = BigDecimalSerializer::class) val totalMarketValue: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val totalCost: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val cashBalance: BigDecimal,
    // Room v4 新增；舊版備份檔沒有這兩個欄位，還原為 null
    @Serializable(with = BigDecimalSerializer::class) val netAssetValue: BigDecimal? = null,
    @Serializable(with = BigDecimalSerializer::class) val totalLiabilities: BigDecimal? = null,
    // Room v5 新增；舊版備份檔視為實際快照
    val isEstimated: Boolean = false,
)

data class ValidatedBackup(
    val schemaVersion: Int,
    val exportedAt: String,
    val accountCount: Int,
    val transactionCount: Int,
    val dividendCount: Int,
    val payload: BackupPayload,
    /** 對應帳戶或信貸已不存在、還原時略過的定期排程數 */
    val droppedScheduleCount: Int = 0,
)

/** @property verificationError 匯出內容未通過還原檢查的原因；null 表示可還原 */
data class BackupExport(
    val json: String,
    val verificationError: String?,
)

/**
 * 舊版刪除帳戶或信貸時不會清理定期排程，也不會調整「帳戶扣款」的還款，匯出的備份因此無法還原。
 * 只修正這類已知狀態；其他不合法的內容仍由 [BackupManager.validateBackupJson] 拒絕。
 */
internal fun BackupPayload.repairDeletedOwnerReferences(): BackupPayload {
    val accountIds = accounts.map { it.id }.toSet()
    val loanIds = creditLoans.map { it.id }.toSet()
    val loanIdsWithoutAccount = creditLoans.filter { it.depositAccountId == null }.map { it.id }.toSet()

    val (keptSchedules, droppedSchedules) = recurringSchedules.partition { schedule ->
        when (schedule.scheduleType) {
            RecurringScheduleType.STOCK_DCA -> schedule.targetId in accountIds
            RecurringScheduleType.CREDIT_LOAN_REPAYMENT -> schedule.targetId in loanIds
        }
    }
    val droppedScheduleIds = droppedSchedules.map { it.id }.toSet()

    return copy(
        creditLoanPayments = creditLoanPayments.map { payment ->
            if (payment.loanId in loanIdsWithoutAccount) {
                payment.copy(fundSource = CreditLoanFundSource.EXTERNAL_FUNDS)
            } else {
                payment
            }
        },
        recurringSchedules = keptSchedules.map { schedule ->
            if (schedule.scheduleType == RecurringScheduleType.CREDIT_LOAN_REPAYMENT &&
                schedule.targetId in loanIdsWithoutAccount
            ) {
                schedule.copy(fundSource = CreditLoanFundSource.EXTERNAL_FUNDS)
            } else {
                schedule
            }
        },
        recurringOccurrences = recurringOccurrences.filter { it.scheduleId !in droppedScheduleIds },
    )
}

fun AccountEntity.toBackupDto() = AccountBackupDto(
    id, name, note, initialCapital, initialDate, feeDiscount,
    minFeeRegular, minFeeOddLot, marginRate, shortRate, shortFeeRate,
    marginLoanRatio, shortDepositRatio, includeInSummary, sortOrder,
)

fun AccountBackupDto.toEntity() = AccountEntity(
    id, name, note, initialCapital, initialDate, feeDiscount,
    minFeeRegular, minFeeOddLot, marginRate, shortRate, shortFeeRate,
    marginLoanRatio, shortDepositRatio, includeInSummary, sortOrder,
)

fun CashFlowEntity.toBackupDto() = CashFlowBackupDto(id, accountId, type, amount, date, note, groupId)
fun CashFlowBackupDto.toEntity() = CashFlowEntity(id, accountId, type, amount, date, note, groupId)

fun TransactionEntity.toBackupDto() = TransactionBackupDto(
    id, accountId, stockSymbol, stockName, tradeType, shares, price,
    fee, tax, netAmount, date, note, realizedPnl, matchedCostBasis,
    borrowFee, interest, leverageAmount, isManualLotSelection,
)

fun TransactionBackupDto.toEntity() = TransactionEntity(
    id, accountId, stockSymbol, stockName, tradeType, shares, price,
    fee, tax, netAmount, date, note, realizedPnl, matchedCostBasis,
    borrowFee, interest, leverageAmount, isManualLotSelection,
)

fun InventoryLotEntity.toBackupDto() = InventoryLotBackupDto(
    id, accountId, stockSymbol, buyTxId, originalShares, remainingShares, unitCost, buyDate, customSortOrder,
)

fun InventoryLotBackupDto.toEntity() = InventoryLotEntity(
    id, accountId, stockSymbol, buyTxId, originalShares, remainingShares, unitCost, buyDate, customSortOrder,
)

fun TradeLotMatchEntity.toBackupDto() = TradeLotMatchBackupDto(
    id, closeTxId, openTxId, lotId, accountId, stockSymbol, stockName,
    matchedShares, openDate, openUnitCost, closeDate, closePrice,
    allocatedCostBasis, allocatedNetProceeds, allocatedFee, allocatedTax, realizedPnl,
)

fun TradeLotMatchBackupDto.toEntity() = TradeLotMatchEntity(
    id, closeTxId, openTxId, lotId, accountId, stockSymbol, stockName,
    matchedShares, openDate, openUnitCost, closeDate, closePrice,
    allocatedCostBasis, allocatedNetProceeds, allocatedFee, allocatedTax, realizedPnl,
)

fun DividendEntity.toBackupDto() = DividendBackupDto(
    id, accountId, stockSymbol, stockName, exDate, payDate,
    cashPerShare, stockPerShare, heldShares, nhiFee, remittanceFee, netCash, stockDividendTxId,
)

fun DividendBackupDto.toEntity() = DividendEntity(
    id, accountId, stockSymbol, stockName, exDate, payDate,
    cashPerShare, stockPerShare, heldShares, nhiFee, remittanceFee, netCash, stockDividendTxId,
)

fun StockSplitEntity.toBackupDto() = StockSplitBackupDto(id, stockSymbol, effectiveDate, numerator, denominator)
fun StockSplitBackupDto.toEntity() = StockSplitEntity(id, stockSymbol, effectiveDate, numerator, denominator)

fun DailySnapshotEntity.toBackupDto() = DailySnapshotBackupDto(
    date, accountId, totalMarketValue, totalCost, cashBalance, netAssetValue, totalLiabilities, isEstimated,
)

fun DailySnapshotBackupDto.toEntity() = DailySnapshotEntity(
    date, accountId, totalMarketValue, totalCost, cashBalance, netAssetValue, totalLiabilities, isEstimated,
)

@Serializable
data class PledgeLoanBackupDto(
    val id: Long,
    val accountId: Long,
    val lender: String,
    val loanType: PledgeLoanType,
    @Serializable(with = BigDecimalSerializer::class) val annualRate: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val warningRatio: BigDecimal = BigDecimal("150"),
    @Serializable(with = BigDecimalSerializer::class) val callRatio: BigDecimal = BigDecimal("130"),
    @Serializable(with = LocalDateIsoSerializer::class) val startDate: LocalDate,
    @Serializable(with = LocalDateIsoSerializer::class) val maturityDate: LocalDate? = null,
    val status: PledgeLoanStatus = PledgeLoanStatus.ACTIVE,
    val note: String = "",
)

@Serializable
data class PledgeCollateralBackupDto(
    val id: Long,
    val loanId: Long,
    val stockSymbol: String,
    val stockName: String,
    @Serializable(with = BigDecimalSerializer::class) val shares: BigDecimal,
    val source: PledgeCollateralSource,
    val sourceAccountId: Long? = null,
    @Serializable(with = LocalDateIsoSerializer::class) val pledgedDate: LocalDate,
    @Serializable(with = LocalDateIsoSerializer::class) val releasedDate: LocalDate? = null,
)

@Serializable
data class PledgeLoanEventBackupDto(
    val id: Long,
    val loanId: Long,
    val type: PledgeLoanEventType,
    @Serializable(with = BigDecimalSerializer::class) val amount: BigDecimal,
    @Serializable(with = LocalDateIsoSerializer::class) val date: LocalDate,
    val note: String = "",
    val affectsAccountCash: Boolean = true,
)

@Serializable
data class CreditLoanBackupDto(
    val id: Long,
    val name: String,
    val bank: String,
    @Serializable(with = BigDecimalSerializer::class) val principal: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val originationFee: BigDecimal = BigDecimal.ZERO,
    val feeDeductedFromProceeds: Boolean = true,
    @Serializable(with = LocalDateIsoSerializer::class) val startDate: LocalDate,
    val termMonths: Int,
    val paymentDay: Int,
    val amortization: CreditLoanAmortization = CreditLoanAmortization.EQUAL_PAYMENT,
    val prepaymentMode: CreditLoanPrepaymentMode = CreditLoanPrepaymentMode.SHORTEN_TERM,
    val gracePeriodMonths: Int = 0,
    @Serializable(with = LocalDateIsoSerializer::class) val lockInEndDate: LocalDate? = null,
    val depositAccountId: Long? = null,
    val status: CreditLoanStatus = CreditLoanStatus.ACTIVE,
    val note: String = "",
)

@Serializable
data class CreditLoanRateTierBackupDto(
    val loanId: Long,
    val fromPeriod: Int,
    @Serializable(with = BigDecimalSerializer::class) val annualRate: BigDecimal,
)

@Serializable
data class CreditLoanPaymentBackupDto(
    val id: Long,
    val loanId: Long,
    val periodNo: Int? = null,
    @Serializable(with = LocalDateIsoSerializer::class) val paidDate: LocalDate,
    @Serializable(with = BigDecimalSerializer::class) val principal: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class) val interest: BigDecimal = BigDecimal.ZERO,
    @Serializable(with = BigDecimalSerializer::class) val penalty: BigDecimal = BigDecimal.ZERO,
    @Serializable(with = BigDecimalSerializer::class) val fee: BigDecimal = BigDecimal.ZERO,
    val fundSource: CreditLoanFundSource = CreditLoanFundSource.EXTERNAL_FUNDS,
    val note: String = "",
)

fun CreditLoanEntity.toBackupDto() = CreditLoanBackupDto(
    id = id,
    name = name,
    bank = bank,
    principal = principal,
    originationFee = originationFee,
    feeDeductedFromProceeds = feeDeductedFromProceeds,
    startDate = startDate,
    termMonths = termMonths,
    paymentDay = paymentDay,
    amortization = amortization,
    prepaymentMode = prepaymentMode,
    gracePeriodMonths = gracePeriodMonths,
    lockInEndDate = lockInEndDate,
    depositAccountId = depositAccountId,
    status = status,
    note = note,
)

fun CreditLoanBackupDto.toEntity() = CreditLoanEntity(
    id = id,
    name = name,
    bank = bank,
    principal = principal,
    originationFee = originationFee,
    feeDeductedFromProceeds = feeDeductedFromProceeds,
    startDate = startDate,
    termMonths = termMonths,
    paymentDay = paymentDay,
    amortization = amortization,
    prepaymentMode = prepaymentMode,
    gracePeriodMonths = gracePeriodMonths,
    lockInEndDate = lockInEndDate,
    depositAccountId = depositAccountId,
    status = status,
    note = note,
)

fun CreditLoanRateTierEntity.toBackupDto() = CreditLoanRateTierBackupDto(
    loanId = loanId,
    fromPeriod = fromPeriod,
    annualRate = annualRate,
)

fun CreditLoanRateTierBackupDto.toEntity() = CreditLoanRateTierEntity(
    loanId = loanId,
    fromPeriod = fromPeriod,
    annualRate = annualRate,
)

fun CreditLoanPaymentEntity.toBackupDto() = CreditLoanPaymentBackupDto(
    id = id,
    loanId = loanId,
    periodNo = periodNo,
    paidDate = paidDate,
    principal = principal,
    interest = interest,
    penalty = penalty,
    fee = fee,
    fundSource = fundSource,
    note = note,
)

fun CreditLoanPaymentBackupDto.toEntity() = CreditLoanPaymentEntity(
    id = id,
    loanId = loanId,
    periodNo = periodNo,
    paidDate = paidDate,
    principal = principal,
    interest = interest,
    penalty = penalty,
    fee = fee,
    fundSource = fundSource,
    note = note,
)

@Serializable
data class RecurringScheduleBackupDto(
    val id: Long,
    val scheduleType: RecurringScheduleType,
    val targetId: Long,
    val stockSymbol: String? = null,
    @Serializable(with = BigDecimalSerializer::class) val amount: BigDecimal? = null,
    @Serializable(with = BigDecimalSerializer::class) val shares: BigDecimal? = null,
    val fundSource: CreditLoanFundSource = CreditLoanFundSource.EXTERNAL_FUNDS,
    val frequencyType: RecurringFrequencyType,
    val daysSpec: String,
    val holidayPolicy: RecurringHolidayPolicy = RecurringHolidayPolicy.NEXT_TRADING_DAY,
    val executionMode: RecurringExecutionMode = RecurringExecutionMode.PENDING_CONFIRMATION,
    @Serializable(with = LocalDateIsoSerializer::class) val startDate: LocalDate,
    @Serializable(with = LocalDateIsoSerializer::class) val endDate: LocalDate? = null,
    val isEnabled: Boolean = true,
    @Serializable(with = LocalDateIsoSerializer::class) val lastProcessedDate: LocalDate? = null,
    val note: String = "",
)

@Serializable
data class RecurringOccurrenceBackupDto(
    val scheduleId: Long,
    @Serializable(with = LocalDateIsoSerializer::class) val dueDate: LocalDate,
    @Serializable(with = LocalDateIsoSerializer::class) val scheduledFor: LocalDate,
    val status: RecurringOccurrenceStatus = RecurringOccurrenceStatus.PENDING,
    val resultRefId: Long? = null,
    val calendarConfirmed: Boolean = false,
    val createdAt: Long = 0L,
)

fun RecurringScheduleEntity.toBackupDto() = RecurringScheduleBackupDto(
    id = id,
    scheduleType = scheduleType,
    targetId = targetId,
    stockSymbol = stockSymbol,
    amount = amount,
    shares = shares,
    fundSource = fundSource,
    frequencyType = frequencyType,
    daysSpec = daysSpec,
    holidayPolicy = holidayPolicy,
    executionMode = executionMode,
    startDate = startDate,
    endDate = endDate,
    isEnabled = isEnabled,
    lastProcessedDate = lastProcessedDate,
    note = note,
)

fun RecurringScheduleBackupDto.toEntity() = RecurringScheduleEntity(
    id = id,
    scheduleType = scheduleType,
    targetId = targetId,
    stockSymbol = stockSymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
    amount = amount,
    shares = shares,
    fundSource = fundSource,
    frequencyType = frequencyType,
    daysSpec = daysSpec.trim(),
    holidayPolicy = holidayPolicy,
    executionMode = executionMode,
    startDate = startDate,
    endDate = endDate,
    isEnabled = isEnabled,
    lastProcessedDate = lastProcessedDate,
    note = note,
)

fun RecurringOccurrenceEntity.toBackupDto() = RecurringOccurrenceBackupDto(
    scheduleId = scheduleId,
    dueDate = dueDate,
    scheduledFor = scheduledFor,
    status = status,
    resultRefId = resultRefId,
    calendarConfirmed = calendarConfirmed,
    createdAt = createdAt,
)

fun RecurringOccurrenceBackupDto.toEntity() = RecurringOccurrenceEntity(
    scheduleId = scheduleId,
    dueDate = dueDate,
    scheduledFor = scheduledFor,
    status = status,
    resultRefId = resultRefId,
    calendarConfirmed = calendarConfirmed,
    createdAt = createdAt,
)

@Serializable
data class PreferencesBackupDto(
    val adjustCostWithDividendInventory: Boolean = false,
    val adjustCostWithDividendRealized: Boolean = false,
    val includeFeeDiscountInUnrealized: Boolean = false,
    val feeRoundingMode: FeeRoundingMode = FeeRoundingMode.FLOOR,
    val manualLotSelectionEnabled: Boolean = false,
    val showHomeAnnualizedReturn: Boolean = true,
    // 盤中 Yahoo 備援報價開關（Room v6／P8-5f-1）；舊版備份沒有此欄位時預設關閉
    val yahooFallbackEnabled: Boolean = false,
    // 投資健檢門檻；舊版備份檔沒有此欄位，還原時維持目前設定
    val diagnosticThresholds: DiagnosticThresholdsBackupDto? = null,
    // 健檢股息覆蓋倍數口徑（Room v7／P8-6a）；舊版備份沒有此欄位時預設僅利息
    val incomeCoverageBasis: IncomeCoverageBasis = IncomeCoverageBasis.INTEREST_ONLY,
)

@Serializable
data class DiagnosticThresholdsBackupDto(
    @Serializable(with = BigDecimalSerializer::class) val singleStockWarningPercent: BigDecimal = BigDecimal("30"),
    @Serializable(with = BigDecimalSerializer::class) val singleStockDangerPercent: BigDecimal = BigDecimal("50"),
    @Serializable(with = BigDecimalSerializer::class) val top3WarningPercent: BigDecimal = BigDecimal("70"),
    @Serializable(with = BigDecimalSerializer::class) val leverageWarningPercent: BigDecimal = BigDecimal("30"),
    @Serializable(with = BigDecimalSerializer::class) val leverageDangerPercent: BigDecimal = BigDecimal("60"),
    @Serializable(with = BigDecimalSerializer::class) val pledgeStressWarningDropPercent: BigDecimal = BigDecimal("30"),
    @Serializable(with = BigDecimalSerializer::class) val pledgeStressDangerDropPercent: BigDecimal = BigDecimal("15"),
    @Serializable(with = BigDecimalSerializer::class) val incomeCoverageWarningRatio: BigDecimal = BigDecimal("1.5"),
    @Serializable(with = BigDecimalSerializer::class) val incomeCoverageDangerRatio: BigDecimal = BigDecimal("1"),
    @Serializable(with = BigDecimalSerializer::class) val drawdownWarningPercent: BigDecimal = BigDecimal("15"),
    @Serializable(with = BigDecimalSerializer::class) val drawdownDangerPercent: BigDecimal = BigDecimal("30"),
    @Serializable(with = BigDecimalSerializer::class) val exposureMultiplierWarning: BigDecimal = BigDecimal("1.5"),
    @Serializable(with = BigDecimalSerializer::class) val exposureMultiplierDanger: BigDecimal = BigDecimal("2.0"),
    @Serializable(with = BigDecimalSerializer::class) val sectorConcentrationWarningPercent: BigDecimal = BigDecimal("40"),
    @Serializable(with = BigDecimalSerializer::class) val sectorConcentrationDangerPercent: BigDecimal = BigDecimal("60"),
    @Serializable(with = BigDecimalSerializer::class) val overlapExposureWarningPercent: BigDecimal = BigDecimal("35"),
    @Serializable(with = BigDecimalSerializer::class) val overlapExposureDangerPercent: BigDecimal = BigDecimal("50"),
    @Serializable(with = BigDecimalSerializer::class) val runwayWarningMonths: BigDecimal = BigDecimal("6"),
    @Serializable(with = BigDecimalSerializer::class) val runwayDangerMonths: BigDecimal = BigDecimal("3"),
    val negativeCarryEnabled: Boolean = true,
    @Serializable(with = BigDecimalSerializer::class) val negativeCarryTolerancePercent: BigDecimal = BigDecimal.ZERO,
    @Serializable(with = BigDecimalSerializer::class) val marginMaintenanceWarningPercent: BigDecimal = BigDecimal("140"),
    @Serializable(with = BigDecimalSerializer::class) val marginMaintenanceCallPercent: BigDecimal = BigDecimal("130"),
)

fun DiagnosticThresholds.toBackupDto() = DiagnosticThresholdsBackupDto(
    singleStockWarningPercent = singleStockWarningPercent,
    singleStockDangerPercent = singleStockDangerPercent,
    top3WarningPercent = top3WarningPercent,
    leverageWarningPercent = leverageWarningPercent,
    leverageDangerPercent = leverageDangerPercent,
    pledgeStressWarningDropPercent = pledgeStressWarningDropPercent,
    pledgeStressDangerDropPercent = pledgeStressDangerDropPercent,
    incomeCoverageWarningRatio = incomeCoverageWarningRatio,
    incomeCoverageDangerRatio = incomeCoverageDangerRatio,
    drawdownWarningPercent = drawdownWarningPercent,
    drawdownDangerPercent = drawdownDangerPercent,
    exposureMultiplierWarning = exposureMultiplierWarning,
    exposureMultiplierDanger = exposureMultiplierDanger,
    sectorConcentrationWarningPercent = sectorConcentrationWarningPercent,
    sectorConcentrationDangerPercent = sectorConcentrationDangerPercent,
    overlapExposureWarningPercent = overlapExposureWarningPercent,
    overlapExposureDangerPercent = overlapExposureDangerPercent,
    runwayWarningMonths = runwayWarningMonths,
    runwayDangerMonths = runwayDangerMonths,
    negativeCarryEnabled = negativeCarryEnabled,
    negativeCarryTolerancePercent = negativeCarryTolerancePercent,
    marginMaintenanceWarningPercent = marginMaintenanceWarningPercent,
    marginMaintenanceCallPercent = marginMaintenanceCallPercent,
)

fun DiagnosticThresholdsBackupDto.toDomain() = DiagnosticThresholds(
    singleStockWarningPercent = singleStockWarningPercent,
    singleStockDangerPercent = singleStockDangerPercent,
    top3WarningPercent = top3WarningPercent,
    leverageWarningPercent = leverageWarningPercent,
    leverageDangerPercent = leverageDangerPercent,
    pledgeStressWarningDropPercent = pledgeStressWarningDropPercent,
    pledgeStressDangerDropPercent = pledgeStressDangerDropPercent,
    incomeCoverageWarningRatio = incomeCoverageWarningRatio,
    incomeCoverageDangerRatio = incomeCoverageDangerRatio,
    drawdownWarningPercent = drawdownWarningPercent,
    drawdownDangerPercent = drawdownDangerPercent,
    exposureMultiplierWarning = exposureMultiplierWarning,
    exposureMultiplierDanger = exposureMultiplierDanger,
    sectorConcentrationWarningPercent = sectorConcentrationWarningPercent,
    sectorConcentrationDangerPercent = sectorConcentrationDangerPercent,
    overlapExposureWarningPercent = overlapExposureWarningPercent,
    overlapExposureDangerPercent = overlapExposureDangerPercent,
    runwayWarningMonths = runwayWarningMonths,
    runwayDangerMonths = runwayDangerMonths,
    negativeCarryEnabled = negativeCarryEnabled,
    negativeCarryTolerancePercent = negativeCarryTolerancePercent,
    marginMaintenanceWarningPercent = marginMaintenanceWarningPercent,
    marginMaintenanceCallPercent = marginMaintenanceCallPercent,
)

fun PledgeLoanEntity.toBackupDto() = PledgeLoanBackupDto(
    id, accountId, lender, loanType, annualRate, warningRatio, callRatio,
    startDate, maturityDate, status, note,
)

fun PledgeLoanBackupDto.toEntity() = PledgeLoanEntity(
    id, accountId, lender, loanType, annualRate, warningRatio, callRatio,
    startDate, maturityDate, status, note,
)

fun PledgeCollateralEntity.toBackupDto() = PledgeCollateralBackupDto(
    id, loanId, stockSymbol, stockName, shares, source, sourceAccountId,
    pledgedDate, releasedDate,
)

fun PledgeCollateralBackupDto.toEntity() = PledgeCollateralEntity(
    id, loanId, stockSymbol, stockName, shares, source, sourceAccountId,
    pledgedDate, releasedDate,
)

fun PledgeLoanEventEntity.toBackupDto() = PledgeLoanEventBackupDto(
    id, loanId, type, amount, date, note, affectsAccountCash,
)

fun PledgeLoanEventBackupDto.toEntity() = PledgeLoanEventEntity(
    id, loanId, type, amount, date, note, affectsAccountCash,
)

fun AppPreferences.toBackupDto() = PreferencesBackupDto(
    adjustCostWithDividendInventory = adjustCostWithDividendInventory,
    adjustCostWithDividendRealized = adjustCostWithDividendRealized,
    includeFeeDiscountInUnrealized = includeFeeDiscountInUnrealized,
    feeRoundingMode = feeRoundingMode,
    manualLotSelectionEnabled = manualLotSelectionEnabled,
    showHomeAnnualizedReturn = showHomeAnnualizedReturn,
    yahooFallbackEnabled = yahooFallbackEnabled,
    diagnosticThresholds = diagnosticThresholds.toBackupDto(),
    incomeCoverageBasis = incomeCoverageBasis,
)
