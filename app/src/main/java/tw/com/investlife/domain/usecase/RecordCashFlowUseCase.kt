package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject

/**
 * 帳戶資金操作模式
 */
enum class CashFlowInputMode {
    /** 存入：新增本金 */
    ADD_CAPITAL,

    /** 存入：回補先前提領之盈餘 */
    REPLENISH,

    /** 提領：優先扣除可提領盈餘，不足時自動轉扣投資本金 */
    WITHDRAW_PROFIT_FIRST,

    /** 提領：直接提領投資本金 */
    WITHDRAW_CAPITAL,
}

/**
 * 資金異動前即時試算預覽結果
 */
@Immutable
data class CashFlowPreview(
    val newInvestedCapital: BigDecimal,
    val newWithdrawableProfit: BigDecimal,
    val newCashBalance: BigDecimal,
    val profitDeducted: BigDecimal,
    val capitalDeducted: BigDecimal,
)

/**
 * 記錄帳戶資金進出與即時試算預覽 UseCase
 */
class RecordCashFlowUseCase private constructor(
    private val transactionRunner: DatabaseTransactionRunner,
    private val cashFlowRepository: CashFlowRepository,
    private val lookupWithdrawableProfit: (suspend (Long, LocalDate) -> BigDecimal?)?,
    private val snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
) {
    @Inject
    constructor(
        transactionRunner: DatabaseTransactionRunner,
        cashFlowRepository: CashFlowRepository,
        calculateAccountMetricsUseCase: CalculateAccountMetricsUseCase,
        snapshotInvalidator: SnapshotInvalidator,
    ) : this(
        transactionRunner = transactionRunner,
        cashFlowRepository = cashFlowRepository,
        lookupWithdrawableProfit = { accountId, asOf ->
            try {
                calculateAccountMetricsUseCase(
                    accountId = accountId,
                    currentPrices = emptyMap(),
                    valuationDate = asOf,
                ).withdrawableProfit
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
        },
        snapshotInvalidator = snapshotInvalidator,
    )

    constructor(
        transactionRunner: DatabaseTransactionRunner,
        cashFlowRepository: CashFlowRepository,
        snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
    ) : this(
        transactionRunner = transactionRunner,
        cashFlowRepository = cashFlowRepository,
        lookupWithdrawableProfit = null,
        snapshotInvalidator = snapshotInvalidator,
    )

    fun previewImpact(
        mode: CashFlowInputMode,
        amount: BigDecimal,
        currentInvestedCapital: BigDecimal,
        currentWithdrawableProfit: BigDecimal,
        currentCashBalance: BigDecimal,
        unclampedWithdrawableProfit: BigDecimal = currentWithdrawableProfit,
    ): CashFlowPreview {
        val safeAmount = amount.max(BigDecimal.ZERO)
        return when (mode) {
            CashFlowInputMode.ADD_CAPITAL -> CashFlowPreview(
                newInvestedCapital = currentInvestedCapital.add(safeAmount),
                newWithdrawableProfit = currentWithdrawableProfit,
                newCashBalance = currentCashBalance.add(safeAmount),
                profitDeducted = BigDecimal.ZERO,
                capitalDeducted = BigDecimal.ZERO,
            )

            CashFlowInputMode.REPLENISH -> CashFlowPreview(
                newInvestedCapital = currentInvestedCapital,
                newWithdrawableProfit = unclampedWithdrawableProfit.add(safeAmount).max(BigDecimal.ZERO),
                newCashBalance = currentCashBalance.add(safeAmount),
                profitDeducted = BigDecimal.ZERO,
                capitalDeducted = BigDecimal.ZERO,
            )

            CashFlowInputMode.WITHDRAW_PROFIT_FIRST -> {
                val profitPart = safeAmount.min(currentWithdrawableProfit.max(BigDecimal.ZERO))
                val capitalPart = safeAmount.subtract(profitPart)
                CashFlowPreview(
                    newInvestedCapital = currentInvestedCapital.subtract(capitalPart),
                    newWithdrawableProfit = currentWithdrawableProfit.subtract(profitPart),
                    newCashBalance = currentCashBalance.subtract(safeAmount),
                    profitDeducted = profitPart,
                    capitalDeducted = capitalPart,
                )
            }

            CashFlowInputMode.WITHDRAW_CAPITAL -> CashFlowPreview(
                newInvestedCapital = currentInvestedCapital.subtract(safeAmount),
                newWithdrawableProfit = currentWithdrawableProfit,
                newCashBalance = currentCashBalance.subtract(safeAmount),
                profitDeducted = BigDecimal.ZERO,
                capitalDeducted = safeAmount,
            )
        }
    }

    suspend operator fun invoke(
        accountId: Long,
        mode: CashFlowInputMode,
        amount: BigDecimal,
        date: LocalDate,
        note: String,
        currentWithdrawableProfit: BigDecimal = BigDecimal.ZERO,
    ): List<CashFlow> {
        require(amount > BigDecimal.ZERO) { "資金異動金額必須大於 0" }
        require(note.codePointCount(0, note.length) <= CashFlow.MAX_NOTE_LENGTH) {
            "備註不可超過 ${CashFlow.MAX_NOTE_LENGTH} 個字元"
        }

        snapshotInvalidator.markDirty(date)
        return transactionRunner {
            val entriesToInsert = when (mode) {
                CashFlowInputMode.ADD_CAPITAL -> listOf(
                    CashFlow(
                        accountId = accountId,
                        type = CashFlowType.ADD_CAPITAL,
                        amount = amount,
                        date = date,
                        note = note,
                    ),
                )

                CashFlowInputMode.REPLENISH -> listOf(
                    CashFlow(
                        accountId = accountId,
                        type = CashFlowType.REPLENISH,
                        amount = amount,
                        date = date,
                        note = note,
                    ),
                )

                CashFlowInputMode.WITHDRAW_CAPITAL -> listOf(
                    CashFlow(
                        accountId = accountId,
                        type = CashFlowType.WITHDRAW_CAPITAL,
                        amount = amount,
                        date = date,
                        note = note,
                    ),
                )

                CashFlowInputMode.WITHDRAW_PROFIT_FIRST -> {
                    val recomputedProfit = lookupWithdrawableProfit?.let { lookup ->
                        val asOf = if (date.isAfter(LocalDate.now(WorkScheduler.TAIPEI_ZONE))) date else LocalDate.now(WorkScheduler.TAIPEI_ZONE)
                        lookup(accountId, asOf)
                    }
                    val availableProfit = (recomputedProfit ?: currentWithdrawableProfit).max(BigDecimal.ZERO)
                    val profitPart = amount.min(availableProfit)
                    val capitalPart = amount.subtract(profitPart)
                    buildList {
                        if (profitPart > BigDecimal.ZERO) {
                            add(
                                CashFlow(
                                    accountId = accountId,
                                    type = CashFlowType.WITHDRAW_PROFIT,
                                    amount = profitPart,
                                    date = date,
                                    note = note,
                                ),
                            )
                        }
                        if (capitalPart > BigDecimal.ZERO) {
                            add(
                                CashFlow(
                                    accountId = accountId,
                                    type = CashFlowType.WITHDRAW_CAPITAL,
                                    amount = capitalPart,
                                    date = date,
                                    note = note,
                                ),
                            )
                        }
                    }
                }
            }

            if (entriesToInsert.size <= 1) {
                entriesToInsert.map { entry ->
                    val id = cashFlowRepository.insert(entry)
                    entry.copy(id = id)
                }
            } else {
                val first = entriesToInsert.first()
                val groupId = cashFlowRepository.insert(first)
                cashFlowRepository.updateGroupId(groupId, groupId)
                val inserted = mutableListOf(first.copy(id = groupId, groupId = groupId))
                for (entry in entriesToInsert.drop(1)) {
                    val groupedEntry = entry.copy(groupId = groupId)
                    val id = cashFlowRepository.insert(groupedEntry)
                    inserted.add(groupedEntry.copy(id = id))
                }
                inserted
            }
        }
    }
}
