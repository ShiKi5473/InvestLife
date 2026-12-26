package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeCollateralSource
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

/**
 * 質押借款、還款／撥款事件與擔保品的寫入規則。
 *
 * 所有驗證與寫入皆在資料庫交易內完成，每日快照失效標記（`markDirty`）
 * 嚴格置於交易成功提交之後。
 */
class ManagePledgeLoanUseCase @Inject constructor(
    private val transactionRunner: DatabaseTransactionRunner,
    private val pledgeRepository: PledgeRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val transactionRepository: TransactionRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
) {
    suspend fun saveLoan(
        accountId: Long,
        existingLoanId: Long?,
        lender: String,
        loanType: PledgeLoanType,
        annualRatePercent: BigDecimal,
        warningRatio: BigDecimal,
        callRatio: BigDecimal,
        startDate: LocalDate,
        maturityDate: LocalDate?,
        note: String,
        initialCollateral: PledgeCollateral?,
        initialDrawAmount: BigDecimal?,
        initialDrawAffectsCash: Boolean,
    ): Long {
        val trimmedLender = lender.trim()
        require(trimmedLender.isNotEmpty()) { "請輸入貸方機構名稱" }
        require(annualRatePercent >= BigDecimal.ZERO) { "年利率不可為負數" }
        require(warningRatio > BigDecimal.ZERO && callRatio > BigDecimal.ZERO && callRatio < warningRatio) {
            "警戒維持率須大於追繳維持率，且皆須大於 0"
        }
        if (initialDrawAmount != null) {
            require(initialDrawAmount > BigDecimal.ZERO) { "初始撥款金額須大於 0" }
        }
        if (existingLoanId == null && initialCollateral != null) {
            require(initialCollateral.stockSymbol.trim().isNotEmpty()) { "請輸入股票代號" }
            require(initialCollateral.shares > BigDecimal.ZERO) { "設質股數必須大於 0" }
        }

        val annualRateDecimal = annualRatePercent.divide(FinancialConstants.HUNDRED, 6, RoundingMode.HALF_UP)
        val shouldMarkDirty = existingLoanId == null && initialDrawAmount != null && initialDrawAmount.signum() > 0

        val savedLoanId = transactionRunner {
            val existing = existingLoanId?.let { pledgeRepository.getLoanById(it) }
            if (existingLoanId == null &&
                initialCollateral != null &&
                initialCollateral.source == PledgeCollateralSource.ACCOUNT_INVENTORY
            ) {
                verifyInventoryCollateralCap(
                    accountId = accountId,
                    symbol = initialCollateral.stockSymbol,
                    requestedShares = initialCollateral.shares,
                    asOfDate = initialCollateral.pledgedDate,
                )
            }

            val loanId = pledgeRepository.upsertLoan(
                PledgeLoan(
                    id = existing?.id ?: 0L,
                    accountId = accountId,
                    lender = trimmedLender,
                    loanType = loanType,
                    annualRate = annualRateDecimal,
                    warningRatio = warningRatio,
                    callRatio = callRatio,
                    startDate = startDate,
                    maturityDate = maturityDate,
                    status = existing?.status ?: PledgeLoanStatus.ACTIVE,
                    note = note.trim(),
                ),
            )
            if (existingLoanId == null && initialCollateral != null) {
                val normSymbol = initialCollateral.stockSymbol.trim().uppercase()
                pledgeRepository.upsertCollateral(
                    initialCollateral.copy(
                        loanId = loanId,
                        stockSymbol = normSymbol,
                        stockName = initialCollateral.stockName.trim().ifBlank { normSymbol },
                        sourceAccountId = if (initialCollateral.source == PledgeCollateralSource.ACCOUNT_INVENTORY) {
                            accountId
                        } else {
                            null
                        },
                    ),
                )
            }
            if (shouldMarkDirty) {
                pledgeRepository.insertEvent(
                    PledgeLoanEvent(
                        loanId = loanId,
                        type = PledgeLoanEventType.DRAW,
                        amount = initialDrawAmount!!,
                        date = startDate,
                        note = trimmedLender,
                        affectsAccountCash = initialDrawAffectsCash,
                    ),
                )
            }
            loanId
        }
        if (shouldMarkDirty) {
            snapshotInvalidator.markDirty(startDate)
        }
        return savedLoanId
    }

    suspend fun deleteLoan(loanId: Long) {
        val earliestDate = transactionRunner {
            val earliest = pledgeRepository.getEarliestEventDateByLoan(loanId)
            pledgeRepository.deleteLoanById(loanId)
            earliest
        }
        earliestDate?.let { snapshotInvalidator.markDirty(it) }
    }

    suspend fun setLoanStatus(loan: PledgeLoan, status: PledgeLoanStatus) {
        transactionRunner {
            pledgeRepository.upsertLoan(loan.copy(status = status))
        }
    }

    suspend fun addEvent(
        loanId: Long,
        type: PledgeLoanEventType,
        amount: BigDecimal,
        date: LocalDate,
        affectsAccountCash: Boolean,
        note: String,
    ) {
        require(amount > BigDecimal.ZERO) { "事件金額必須大於 0" }
        transactionRunner {
            if (type == PledgeLoanEventType.REPAY) {
                val loanEvents = pledgeRepository.getAllEvents().filter { it.loanId == loanId }
                val outstanding = LiabilityMath.pledgeOutstanding(loanEvents)
                require(amount <= outstanding) {
                    "還本金額不可超過未償本金 ${outstanding.toPlainString()}"
                }
            }
            pledgeRepository.insertEvent(
                PledgeLoanEvent(
                    loanId = loanId,
                    type = type,
                    amount = amount,
                    date = date,
                    note = note.trim(),
                    affectsAccountCash = affectsAccountCash,
                ),
            )
        }
        snapshotInvalidator.markDirty(date)
    }

    suspend fun deleteEvent(eventId: Long) {
        val deletedDate = transactionRunner {
            val existing = pledgeRepository.getEventById(eventId)
            pledgeRepository.deleteEventById(eventId)
            existing?.date
        }
        deletedDate?.let { snapshotInvalidator.markDirty(it) }
    }

    suspend fun addCollateral(
        accountId: Long,
        loanId: Long,
        stockSymbol: String,
        stockName: String,
        shares: BigDecimal,
        source: PledgeCollateralSource,
        pledgedDate: LocalDate,
    ) {
        val normSymbol = stockSymbol.trim().uppercase()
        require(normSymbol.isNotEmpty()) { "請輸入股票代號" }
        require(shares > BigDecimal.ZERO) { "設質股數必須大於 0" }
        transactionRunner {
            if (source == PledgeCollateralSource.ACCOUNT_INVENTORY) {
                verifyInventoryCollateralCap(accountId, normSymbol, shares, pledgedDate)
            }
            pledgeRepository.upsertCollateral(
                PledgeCollateral(
                    loanId = loanId,
                    stockSymbol = normSymbol,
                    stockName = stockName.trim().ifBlank { normSymbol },
                    shares = shares,
                    source = source,
                    sourceAccountId = if (source == PledgeCollateralSource.ACCOUNT_INVENTORY) accountId else null,
                    pledgedDate = pledgedDate,
                ),
            )
        }
    }

    suspend fun releaseCollateral(
        collateral: PledgeCollateral,
        releasedDate: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
    ) {
        val effectiveReleaseDate = if (releasedDate.isBefore(collateral.pledgedDate)) {
            collateral.pledgedDate
        } else {
            releasedDate
        }
        transactionRunner {
            pledgeRepository.upsertCollateral(collateral.copy(releasedDate = effectiveReleaseDate))
        }
    }

    private suspend fun verifyInventoryCollateralCap(
        accountId: Long,
        symbol: String,
        requestedShares: BigDecimal,
        asOfDate: LocalDate,
    ) {
        val normSymbol = symbol.trim().uppercase()
        val allOpenLots = inventoryLotRepository.getOpenLotsForSymbol(accountId, normSymbol)
        val allSymbolTxs = transactionRepository.getByAccountUpTo(accountId, LocalDate.MAX)
            .filter { it.stockSymbol.trim().equals(normSymbol, ignoreCase = true) }
        val txsById = allSymbolTxs.associateBy { it.id }
        val splits = stockSplitRepository.getSplitsForSymbolUpTo(normSymbol, LocalDate.MAX)
        // adjustLots 須傳入該股全部未沖銷批次與全部交易，篩選條件於換算後套用
        val adjustedInventoryShares = applyStockSplitUseCase.adjustLots(
            lots = allOpenLots,
            splitsForSymbol = splits,
            transactions = allSymbolTxs,
            asOfDate = asOfDate,
        ).filter { adjusted ->
            !adjusted.lot.buyDate.isAfter(asOfDate) &&
                adjusted.lot.remainingShares > BigDecimal.ZERO &&
                txsById[adjusted.lot.buyTxId]?.tradeType in TradeType.SPOT_CASH_ORIGIN_TYPES
        }.sumOf { it.adjustedRemainingShares }
        val activePledged = pledgeRepository.getActiveAccountCollateralsForSymbol(accountId, normSymbol)
            .filter { !it.pledgedDate.isAfter(asOfDate) && (it.releasedDate == null || it.releasedDate.isAfter(asOfDate)) }
            .fold(BigDecimal.ZERO) { acc, col ->
                acc.add(
                    CalculatePledgeStatusUseCase.adjustSharesForSplits(
                        baseShares = col.shares,
                        startDate = col.pledgedDate,
                        asOfDate = asOfDate,
                        splits = splits,
                    ),
                )
            }
        val available = adjustedInventoryShares.subtract(activePledged).max(BigDecimal.ZERO)
        require(requestedShares <= available) {
            "可用未質押庫存僅剩 ${available.stripTrailingZeros().toPlainString()} 股，無法設質 ${requestedShares.stripTrailingZeros().toPlainString()} 股"
        }
    }
}
