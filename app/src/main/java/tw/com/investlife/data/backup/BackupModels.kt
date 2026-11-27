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
import tw.com.investlife.data.local.entity.DailySnapshotEntity
import tw.com.investlife.data.local.entity.DividendEntity
import tw.com.investlife.data.local.entity.InventoryLotEntity
import tw.com.investlife.data.local.entity.StockSplitEntity
import tw.com.investlife.data.local.entity.TradeLotMatchEntity
import tw.com.investlife.data.local.entity.TransactionEntity
import tw.com.investlife.data.remote.serializer.BigDecimalSerializer
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.TradeType
import java.math.BigDecimal
import java.time.LocalDate

const val CURRENT_BACKUP_SCHEMA_VERSION = 1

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
)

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
)

data class ValidatedBackup(
    val schemaVersion: Int,
    val exportedAt: String,
    val accountCount: Int,
    val transactionCount: Int,
    val dividendCount: Int,
    val payload: BackupPayload,
)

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
    borrowFee, interest, leverageAmount,
)

fun TransactionBackupDto.toEntity() = TransactionEntity(
    id, accountId, stockSymbol, stockName, tradeType, shares, price,
    fee, tax, netAmount, date, note, realizedPnl, matchedCostBasis,
    borrowFee, interest, leverageAmount,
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
    date, accountId, totalMarketValue, totalCost, cashBalance,
)

fun DailySnapshotBackupDto.toEntity() = DailySnapshotEntity(
    date, accountId, totalMarketValue, totalCost, cashBalance,
)
