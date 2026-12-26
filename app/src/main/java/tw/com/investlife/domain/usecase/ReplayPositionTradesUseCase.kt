package tw.com.investlife.domain.usecase

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.NoOpRecurringScheduleRepository
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TradeLotMatchRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/** 受重算影響的單筆已平倉交易前後差異 */
@Immutable
data class TradePnlImpact(
    val transactionId: Long,
    val date: LocalDate,
    val tradeType: TradeType,
    val shares: BigDecimal,
    val price: BigDecimal,
    val beforeRealizedPnl: BigDecimal,
    val afterRealizedPnl: BigDecimal,
    val beforeInterest: BigDecimal,
    val afterInterest: BigDecimal,
) {
    val pnlDelta: BigDecimal get() = afterRealizedPnl.subtract(beforeRealizedPnl)
    val interestDelta: BigDecimal get() = afterInterest.subtract(beforeInterest)
}

/** 補登較早交易、修改或刪除交易前的預覽結果 */
@Immutable
data class TradeReplayPreview(
    val stockSymbol: String,
    val stockName: String,
    val targetTransaction: Transaction,
    val affectedClosings: List<TradePnlImpact>,
    val baselineDiscrepancies: List<TradePnlImpact>,
    val earliestAffectedDate: LocalDate,
    val isEdit: Boolean = false,
    val isDelete: Boolean = false,
    val resetManualAllocationOnTarget: Boolean = false,
)

@Immutable
data class EditTradeRequest(
    val transactionId: Long,
    val tradeType: TradeType,
    val shares: BigDecimal,
    val price: BigDecimal,
    val date: LocalDate,
    val note: String,
    val overrideFee: BigDecimal? = null,
    val overrideTax: BigDecimal? = null,
)

/**
 * T6 第 2、3 步：補登較早的賣出／開倉、修改已記錄交易，以及刪除會影響其他交易的紀錄。
 * 都走同一個「同帳戶同檔股票整段重算」流程，寫入前會回報哪些既有交易的損益會變，
 * 且只在資料庫交易成功後才標記每日快照失效。
 */
class ReplayPositionTradesUseCase @Inject constructor(
    private val transactionRunner: DatabaseTransactionRunner,
    private val accountRepository: AccountRepository,
    private val transactionRepository: TransactionRepository,
    private val inventoryLotRepository: InventoryLotRepository,
    private val tradeLotMatchRepository: TradeLotMatchRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val calculateTradeCostUseCase: CalculateTradeCostUseCase,
    private val applyStockSplitUseCase: ApplyStockSplitUseCase,
    private val pledgeRepository: PledgeRepository = NoOpPledgeRepository,
    private val snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
    private val recurringScheduleRepository: RecurringScheduleRepository = NoOpRecurringScheduleRepository,
) {
    private val replayCalculator = PositionReplayCalculator(calculateTradeCostUseCase, applyStockSplitUseCase)

    /** 若這檔股票已有同日或更晚的平倉或當沖交易，新增較早的交易時須走整段重算。 */
    suspend fun needsReplayForNewTrade(request: ExecuteTradeRequest): Boolean {
        val normSymbol = request.stockSymbol.trim().uppercase()
        val existing = transactionRepository.getByAccountUpTo(request.accountId, LocalDate.MAX)
            .filter { it.stockSymbol.trim().equals(normSymbol, ignoreCase = true) }
        return existing.any { (it.isClosing || it.tradeType.isDayTrade) && !it.date.isBefore(request.date) }
    }

    suspend fun previewBackdatedTrade(request: ExecuteTradeRequest): TradeReplayPreview {
        validateNewTrade(request)
        return transactionRunner {
            val ctx = loadContext(request.accountId, request.stockSymbol)
            val candidateTx = Transaction(
                id = PositionReplayCalculator.NEW_TX_TEMP_ID,
                accountId = request.accountId,
                stockSymbol = request.stockSymbol.trim().uppercase(),
                stockName = request.stockName.trim().ifBlank { request.stockSymbol.trim().uppercase() },
                tradeType = request.tradeType,
                shares = request.shares,
                price = request.price,
                fee = request.overrideFee ?: BigDecimal.ZERO,
                tax = request.overrideTax ?: BigDecimal.ZERO,
                netAmount = BigDecimal.ZERO,
                date = request.date,
                note = request.note.trim(),
            )
            val overridesFee = request.overrideFee?.let { mapOf(candidateTx.id to it) }.orEmpty()
            val overridesTax = request.overrideTax?.let { mapOf(candidateTx.id to it) }.orEmpty()
            val result = computeBaselineAndMutated(
                ctx = ctx,
                nextTransactions = ctx.transactions + candidateTx,
                recomputeCostForTxIds = setOf(candidateTx.id),
                overrideFeesByTxId = overridesFee,
                overrideTaxesByTxId = overridesTax,
                manualOverride = request.selectedLotAllocations?.takeIf { it.isNotEmpty() }
                    ?.let { mapOf(candidateTx.id to it) }.orEmpty(),
            )
            val targetTx = result.mutated.transactions.single { it.id == candidateTx.id }.copy(id = 0L)
            val affected = computeAffectedClosings(ctx.transactions, result.mutated.transactions, excludedTxId = candidateTx.id)
            val earliest = (listOf(request.date) + affected.map { it.date } + result.baselineDiscrepancies.map { it.date }).min()
            TradeReplayPreview(
                stockSymbol = targetTx.stockSymbol,
                stockName = targetTx.stockName,
                targetTransaction = targetTx,
                affectedClosings = affected,
                baselineDiscrepancies = result.baselineDiscrepancies,
                earliestAffectedDate = earliest,
                isEdit = false,
            )
        }
    }

    /** 補登較早的平倉時，依日期順序試算這筆交易本身的結果；當時股數不足或會變成開倉時回傳 null */
    suspend fun previewBackdatedClose(request: ExecuteTradeRequest): Transaction? = try {
        previewBackdatedTrade(request).targetTransaction.takeIf { it.isClosing }
    } catch (_: InsufficientInventoryException) {
        null
    }

    suspend fun commitBackdatedTrade(request: ExecuteTradeRequest): Transaction {
        validateNewTrade(request)
        val (savedTx, earliestDate) = transactionRunner {
            val ctx = loadContext(request.accountId, request.stockSymbol)
            val tempId = PositionReplayCalculator.NEW_TX_TEMP_ID
            val candidateTx = Transaction(
                id = tempId,
                accountId = request.accountId,
                stockSymbol = request.stockSymbol.trim().uppercase(),
                stockName = request.stockName.trim().ifBlank { request.stockSymbol.trim().uppercase() },
                tradeType = request.tradeType,
                shares = request.shares,
                price = request.price,
                fee = request.overrideFee ?: BigDecimal.ZERO,
                tax = request.overrideTax ?: BigDecimal.ZERO,
                netAmount = BigDecimal.ZERO,
                date = request.date,
                note = request.note.trim(),
            )
            val overridesFee = request.overrideFee?.let { mapOf(tempId to it) }.orEmpty()
            val overridesTax = request.overrideTax?.let { mapOf(tempId to it) }.orEmpty()
            val mutated = computeBaselineAndMutated(
                ctx = ctx,
                nextTransactions = ctx.transactions + candidateTx,
                recomputeCostForTxIds = setOf(tempId),
                overrideFeesByTxId = overridesFee,
                overrideTaxesByTxId = overridesTax,
                manualOverride = request.selectedLotAllocations?.takeIf { it.isNotEmpty() }
                    ?.let { mapOf(tempId to it) }.orEmpty(),
            ).mutated

            val replayedTarget = mutated.transactions.single { it.id == tempId }
            val realTxId = transactionRepository.insert(replayedTarget.copy(id = 0L))

            // 更新既有交易（含已實現損益與利息變動）
            val originalById = ctx.transactions.associateBy { it.id }
            val changedExistingTxs = mutated.transactions.filter { tx ->
                tx.id > 0L && originalById[tx.id] != tx
            }
            transactionRepository.updateAll(changedExistingTxs)

            // 更新既有批次（保留 id 與 customSortOrder），並新增新開倉的批次（若有）
            val existingLots = mutableListOf<InventoryLot>()
            val tempLotIdToRealId = mutableMapOf<Long, Long>()
            for (lot in mutated.lots) {
                if (lot.id > 0L) {
                    val fixedBuyTxId = if (lot.buyTxId == tempId) realTxId else lot.buyTxId
                    existingLots += lot.copy(buyTxId = fixedBuyTxId)
                } else {
                    val fixedBuyTxId = if (lot.buyTxId == tempId) realTxId else lot.buyTxId
                    val insertedLotId = inventoryLotRepository.insert(lot.copy(id = 0L, buyTxId = fixedBuyTxId))
                    tempLotIdToRealId[lot.id] = insertedLotId
                }
            }
            val mutatedLotBuyTxIds = mutated.lots.map { if (it.buyTxId == tempId) realTxId else it.buyTxId }.toSet()
            ctx.lotsByBuyTxId.keys
                .filter { it !in mutatedLotBuyTxIds }
                .forEach { inventoryLotRepository.deleteByBuyTxId(it) }
            inventoryLotRepository.updateLots(existingLots)

            // 重建該帳戶該股的配對明細
            val finalMatches = mutated.matches.map { match ->
                match.copy(
                    id = 0L,
                    closeTxId = if (match.closeTxId == tempId) realTxId else match.closeTxId,
                    openTxId = if (match.openTxId == tempId) realTxId else match.openTxId,
                    lotId = tempLotIdToRealId[match.lotId] ?: match.lotId,
                )
            }
            tradeLotMatchRepository.deleteByAccountAndSymbol(ctx.account.id, ctx.symbol)
            tradeLotMatchRepository.insertAll(finalMatches)

            val affectedDates = changedExistingTxs.map { it.date }
            val earliest = (listOf(request.date) + affectedDates).min()
            replayedTarget.copy(id = realTxId) to earliest
        }
        snapshotInvalidator.markDirty(earliestDate)
        return savedTx
    }

    suspend fun previewEditTrade(request: EditTradeRequest): TradeReplayPreview {
        validateEditRequest(request)
        return transactionRunner {
            val existing = transactionRepository.getByIds(listOf(request.transactionId)).firstOrNull()
                ?: throw TradeNotDeletableException("找不到要修改的交易")
            ensureEditable(existing)
            val ctx = loadContext(existing.accountId, existing.stockSymbol)

            if (isNoteOnlyEdit(existing, request)) {
                val updated = existing.copy(note = request.note.trim())
                return@transactionRunner TradeReplayPreview(
                    stockSymbol = existing.stockSymbol,
                    stockName = existing.stockName,
                    targetTransaction = updated,
                    affectedClosings = emptyList(),
                    baselineDiscrepancies = emptyList(),
                    earliestAffectedDate = existing.date,
                    isEdit = true,
                )
            }

            val edited = buildEditedTransaction(existing, request)
            val nextTxs = ctx.transactions.map { if (it.id == existing.id) edited else it }
            val result = computeBaselineAndMutated(
                ctx = ctx,
                nextTransactions = nextTxs,
                recomputeCostForTxIds = setOf(existing.id),
                overrideFeesByTxId = request.overrideFee?.let { mapOf(existing.id to it) }.orEmpty(),
                overrideTaxesByTxId = request.overrideTax?.let { mapOf(existing.id to it) }.orEmpty(),
                dropManualForTxIds = setOf(existing.id),
            )
            val targetTx = result.mutated.transactions.single { it.id == existing.id }
            val affected = computeAffectedClosings(ctx.transactions, result.mutated.transactions, excludedTxId = existing.id)
            val earliest = (listOf(existing.date, request.date) + affected.map { it.date } + result.baselineDiscrepancies.map { it.date }).min()
            TradeReplayPreview(
                stockSymbol = targetTx.stockSymbol,
                stockName = targetTx.stockName,
                targetTransaction = targetTx,
                affectedClosings = affected,
                baselineDiscrepancies = result.baselineDiscrepancies,
                earliestAffectedDate = earliest,
                isEdit = true,
                resetManualAllocationOnTarget = existing.id in result.detectedManual,
            )
        }
    }

    suspend fun commitEditTrade(request: EditTradeRequest): Transaction {
        validateEditRequest(request)
        val (savedTx, earliestDate) = transactionRunner {
            val existing = transactionRepository.getByIds(listOf(request.transactionId)).firstOrNull()
                ?: throw TradeNotDeletableException("找不到要修改的交易")
            ensureEditable(existing)

            if (isNoteOnlyEdit(existing, request)) {
                val updated = existing.copy(note = request.note.trim())
                transactionRepository.updateAll(listOf(updated))
                // 僅改備註不影響數值或快照，不標記快照失效
                return@transactionRunner updated to null
            }

            val ctx = loadContext(existing.accountId, existing.stockSymbol)
            val edited = buildEditedTransaction(existing, request)
            val nextTxs = ctx.transactions.map { if (it.id == existing.id) edited else it }
            val mutated = computeBaselineAndMutated(
                ctx = ctx,
                nextTransactions = nextTxs,
                recomputeCostForTxIds = setOf(existing.id),
                overrideFeesByTxId = request.overrideFee?.let { mapOf(existing.id to it) }.orEmpty(),
                overrideTaxesByTxId = request.overrideTax?.let { mapOf(existing.id to it) }.orEmpty(),
                dropManualForTxIds = setOf(existing.id),
            ).mutated

            val changedTxs = persistReplay(ctx, mutated)
            val replayedTarget = mutated.transactions.single { it.id == existing.id }
            val earliest = (listOf(existing.date, request.date) + changedTxs.map { it.date }).min()
            replayedTarget to earliest
        }
        if (earliestDate != null) {
            snapshotInvalidator.markDirty(earliestDate)
        }
        return savedTx
    }

    /** 預覽刪除一筆交易後，同一檔股票其他平倉的損益變化。刪除後股數不足時拋出例外。 */
    suspend fun previewDeleteTrade(transactionId: Long): TradeReplayPreview = transactionRunner {
        val existing = getDeletable(transactionId)
        val ctx = loadContext(existing.accountId, existing.stockSymbol)
        val affected = computeAffectedClosings(
            before = ctx.transactions,
            after = computeAfterDeleting(ctx, existing).transactions,
            excludedTxId = existing.id,
        )
        TradeReplayPreview(
            stockSymbol = existing.stockSymbol,
            stockName = existing.stockName,
            targetTransaction = existing,
            affectedClosings = affected,
            baselineDiscrepancies = emptyList(),
            earliestAffectedDate = (listOf(existing.date) + affected.map { it.date }).min(),
            isDelete = true,
        )
    }

    suspend fun commitDeleteTrade(transactionId: Long) {
        val earliestDate = transactionRunner {
            val existing = getDeletable(transactionId)
            val ctx = loadContext(existing.accountId, existing.stockSymbol)
            val mutated = computeAfterDeleting(ctx, existing)
            // 定期定額產生的交易改記為略過，之後不會再補記同一期
            recurringScheduleRepository.skipOccurrenceOfTrade(existing.id)
            transactionRepository.deleteById(existing.id)
            val changedTxs = persistReplay(ctx, mutated)
            (listOf(existing.date) + changedTxs.map { it.date }).min()
        }
        snapshotInvalidator.markDirty(earliestDate)
    }

    private suspend fun getDeletable(transactionId: Long): Transaction {
        val existing = transactionRepository.getByIds(listOf(transactionId)).firstOrNull()
            ?: throw TradeNotDeletableException("這筆交易已經刪除")
        if (existing.tradeType == TradeType.STOCK_DIVIDEND) {
            throw TradeNotDeletableException("這是股票股利，請到「股利發放」分頁刪除")
        }
        return existing
    }

    /** 目前的紀錄能否依日期順序完整重算 */
    suspend fun canReplay(accountId: Long, stockSymbol: String): Boolean = transactionRunner {
        val ctx = loadContext(accountId, stockSymbol)
        try {
            computeBaselineAndMutated(ctx, ctx.transactions, emptySet(), emptyMap(), emptyMap())
            true
        } catch (_: InsufficientInventoryException) {
            false
        }
    }

    private fun computeAfterDeleting(ctx: ReplayContext, deleted: Transaction): PositionReplayCalculator.Output {
        val result = computeBaselineAndMutated(
            ctx = ctx,
            nextTransactions = ctx.transactions.filter { it.id != deleted.id },
            recomputeCostForTxIds = emptySet(),
            overrideFeesByTxId = emptyMap(),
            overrideTaxesByTxId = emptyMap(),
            dropManualForTxIds = setOf(deleted.id),
        )
        val mutated = result.mutated
        // 刪掉當沖的其中一筆，另一筆會從平倉變成開倉（或相反），等於憑空多出部位，不允許
        val originalById = ctx.transactions.associateBy { it.id }
        mutated.transactions.firstOrNull { it.isClosing != originalById.getValue(it.id).isClosing }?.let {
            throw TradeNotDeletableException("刪除後 ${it.date} 的當沖交易會變成未平倉，請先刪除那筆交易")
        }
        // 刪除前後重算結果相同的平倉不受影響，維持原紀錄，不因帳戶利率後來改過而重算利息
        val baseline = result.baseline ?: return mutated
        val baselineById = baseline.transactions.associateBy { it.id }
        val changedCloseIds = replayCalculator.detectManualAllocations(baseline.matches, mutated.matches).keys +
            mutated.transactions.filterNot { it.hasSameAmountsAs(baselineById.getValue(it.id)) }.map { it.id }
        return mutated.copy(
            transactions = mutated.transactions.map {
                if (it.isClosing && it.id !in changedCloseIds) originalById.getValue(it.id) else it
            },
            matches = mutated.matches.filter { it.closeTxId in changedCloseIds } +
                ctx.existingMatches.filter { it.closeTxId != deleted.id && it.closeTxId !in changedCloseIds },
        )
    }

    private fun Transaction.hasSameAmountsAs(other: Transaction): Boolean = listOf(
        realizedPnl to other.realizedPnl,
        matchedCostBasis to other.matchedCostBasis,
        interest to other.interest,
        leverageAmount to other.leverageAmount,
    ).all { (mine, others) -> (mine ?: BigDecimal.ZERO).compareTo(others ?: BigDecimal.ZERO) == 0 }

    /** 寫入既有交易的重算結果：更新交易與批次（保留 id），重建配對。回傳有變動的交易。 */
    private suspend fun persistReplay(ctx: ReplayContext, mutated: PositionReplayCalculator.Output): List<Transaction> {
        val originalById = ctx.transactions.associateBy { it.id }
        val changedTxs = mutated.transactions.filter { tx -> originalById[tx.id] != tx }
        transactionRepository.updateAll(changedTxs)

        val existingLots = mutableListOf<InventoryLot>()
        val tempLotIdToRealId = mutableMapOf<Long, Long>()
        for (lot in mutated.lots) {
            if (lot.id > 0L) {
                existingLots += lot
            } else {
                val insertedLotId = inventoryLotRepository.insert(lot.copy(id = 0L))
                tempLotIdToRealId[lot.id] = insertedLotId
            }
        }
        // 若有交易由開倉轉為平倉（例如修改交易或當沖角色翻轉），移除不再對應開倉的批次
        val mutatedLotBuyTxIds = mutated.lots.map { it.buyTxId }.toSet()
        ctx.lotsByBuyTxId.keys
            .filter { it !in mutatedLotBuyTxIds }
            .forEach { inventoryLotRepository.deleteByBuyTxId(it) }
        inventoryLotRepository.updateLots(existingLots)

        val finalMatches = mutated.matches.map { match ->
            match.copy(
                id = 0L,
                lotId = tempLotIdToRealId[match.lotId] ?: match.lotId,
            )
        }
        tradeLotMatchRepository.deleteByAccountAndSymbol(ctx.account.id, ctx.symbol)
        tradeLotMatchRepository.insertAll(finalMatches)
        return changedTxs
    }

    private data class ReplayContext(
        val account: Account,
        val symbol: String,
        val feeRoundingMode: FeeRoundingMode,
        val transactions: List<Transaction>,
        val lotsByBuyTxId: Map<Long, InventoryLot>,
        val existingMatches: List<TradeLotMatch>,
        val splits: List<StockSplit>,
        val pledgeCollaterals: List<PledgeCollateral>,
        val today: LocalDate,
    )

    private suspend fun loadContext(accountId: Long, stockSymbol: String): ReplayContext {
        val normSymbol = stockSymbol.trim().uppercase()
        val account = accountRepository.getAccountById(accountId)
            ?: throw IllegalArgumentException("找不到帳戶 ID=$accountId")
        val prefs = userPreferencesRepository.getSnapshot()
        val txs = transactionRepository.getByAccountUpTo(accountId, LocalDate.MAX)
            .filter { it.stockSymbol.trim().equals(normSymbol, ignoreCase = true) }
        val lotsByBuyTxId = inventoryLotRepository.getAllLotsForSymbol(accountId, normSymbol)
            .associateBy { it.buyTxId }
        val matches = tradeLotMatchRepository.getByAccount(accountId)
            .filter { it.stockSymbol.trim().equals(normSymbol, ignoreCase = true) }
        val splits = stockSplitRepository.getSplitsForSymbolUpTo(normSymbol, LocalDate.MAX)
        val collaterals = pledgeRepository.getActiveAccountCollateralsForSymbol(accountId, normSymbol)
        val today = LocalDate.now(WorkScheduler.TAIPEI_ZONE)
        return ReplayContext(
            account = account,
            symbol = normSymbol,
            feeRoundingMode = prefs.feeRoundingMode,
            transactions = txs,
            lotsByBuyTxId = lotsByBuyTxId,
            existingMatches = matches,
            splits = splits,
            pledgeCollaterals = collaterals,
            today = today,
        )
    }

    /** @property baseline 目前紀錄重算的結果；紀錄對不起來而無法重算時為 null */
    private data class BaselineAndMutated(
        val baseline: PositionReplayCalculator.Output?,
        val baselineDiscrepancies: List<TradePnlImpact>,
        val detectedManual: Map<Long, List<LotAllocation>>,
        val mutated: PositionReplayCalculator.Output,
    )

    /**
     * 找出使用者手動指定批次的平倉。依時間逐筆比對：前面有一筆不照先進先出，後面的批次會跟著不同，
     * 要先固定那一筆再比下一筆，否則後面照先進先出的平倉也會被當成手動指定而不再重算。
     */
    private fun detectManualAllocations(ctx: ReplayContext): Map<Long, List<LotAllocation>> {
        val detected = linkedMapOf<Long, List<LotAllocation>>()
        while (true) {
            // 不納入質押檢查，避免既有質押限制讓基線失敗而誤清手動保護
            val baseline = runCatching {
                replayCalculator.replay(
                    PositionReplayCalculator.Input(
                        account = ctx.account,
                        stockSymbol = ctx.symbol,
                        transactions = ctx.transactions,
                        existingLotsByBuyTxId = ctx.lotsByBuyTxId,
                        manualAllocationsByCloseTxId = detected,
                        splits = ctx.splits,
                        pledgeCollaterals = emptyList(),
                        feeRoundingMode = ctx.feeRoundingMode,
                        today = ctx.today,
                    ),
                )
            }.getOrNull() ?: return replayCalculator.extractStoredAllocations(ctx.existingMatches)

            val differing = replayCalculator.detectManualAllocations(ctx.existingMatches, baseline.matches)
            val first = baseline.transactions.firstOrNull { it.id in differing && it.id !in detected } ?: return detected
            detected[first.id] = differing.getValue(first.id)
        }
    }

    private fun computeBaselineAndMutated(
        ctx: ReplayContext,
        nextTransactions: List<Transaction>,
        recomputeCostForTxIds: Set<Long>,
        overrideFeesByTxId: Map<Long, BigDecimal>,
        overrideTaxesByTxId: Map<Long, BigDecimal>,
        manualOverride: Map<Long, List<LotAllocation>> = emptyMap(),
        dropManualForTxIds: Set<Long> = emptySet(),
    ): BaselineAndMutated {
        requireSplitUnitsMatch(ctx, nextTransactions, editedTxIds = recomputeCostForTxIds)
        val detectedManual = detectManualAllocations(ctx)
        val baselineWithManual = if (detectedManual.isNotEmpty()) {
            runCatching {
                replayCalculator.replay(
                    PositionReplayCalculator.Input(
                        account = ctx.account,
                        stockSymbol = ctx.symbol,
                        transactions = ctx.transactions,
                        existingLotsByBuyTxId = ctx.lotsByBuyTxId,
                        manualAllocationsByCloseTxId = detectedManual,
                        splits = ctx.splits,
                        pledgeCollaterals = ctx.pledgeCollaterals,
                        feeRoundingMode = ctx.feeRoundingMode,
                        today = ctx.today,
                    ),
                )
            }.getOrNull()
        } else {
            runCatching {
                replayCalculator.replay(
                    PositionReplayCalculator.Input(
                        account = ctx.account,
                        stockSymbol = ctx.symbol,
                        transactions = ctx.transactions,
                        existingLotsByBuyTxId = ctx.lotsByBuyTxId,
                        splits = ctx.splits,
                        pledgeCollaterals = ctx.pledgeCollaterals,
                        feeRoundingMode = ctx.feeRoundingMode,
                        today = ctx.today,
                    ),
                )
            }.getOrNull()
        }

        val discrepancies = if (baselineWithManual != null) {
            computeAffectedClosings(ctx.transactions, baselineWithManual.transactions, excludedTxId = null)
        } else {
            emptyList()
        }

        val combinedManual = (detectedManual - dropManualForTxIds) + manualOverride
        val mutated = replayCalculator.replay(
            PositionReplayCalculator.Input(
                account = ctx.account,
                stockSymbol = ctx.symbol,
                transactions = nextTransactions,
                existingLotsByBuyTxId = ctx.lotsByBuyTxId,
                manualAllocationsByCloseTxId = combinedManual,
                splits = ctx.splits,
                pledgeCollaterals = ctx.pledgeCollaterals,
                feeRoundingMode = ctx.feeRoundingMode,
                recomputeCostForTxIds = recomputeCostForTxIds,
                overrideFeesByTxId = overrideFeesByTxId,
                overrideTaxesByTxId = overrideTaxesByTxId,
                today = ctx.today,
            ),
        )
        return BaselineAndMutated(
            baseline = baselineWithManual,
            baselineDiscrepancies = discrepancies,
            detectedManual = detectedManual,
            mutated = mutated,
        )
    }

    /**
     * 分割前的買進若以分割後的股數記錄，重算會再乘一次分割比例，憑空多出股數與損益，因此不重算。
     * 把那筆交易改成分割前的股數與價格時放行，讓使用者可以逐筆修正。
     */
    private fun requireSplitUnitsMatch(
        ctx: ReplayContext,
        nextTransactions: List<Transaction>,
        editedTxIds: Set<Long>,
    ) {
        val mismatched = findOpeningsInPostSplitUnits(ctx, nextTransactions)
        if (mismatched.isEmpty()) return
        val mismatchedIds = mismatched.map { it.id }.toSet()
        val isCorrecting = findOpeningsInPostSplitUnits(ctx, ctx.transactions)
            .any { it.id in editedTxIds && it.id !in mismatchedIds }
        if (isCorrecting) return
        val first = mismatched.first()
        val others = if (mismatched.size > 1) "等 ${mismatched.size} 筆交易" else ""
        throw InsufficientInventoryException(
            "${first.date.format(DATE_FORMAT)} 的 ${first.shares.stripTrailingZeros().toPlainString()} 股$others" +
                "在股票分割之前，卻是用分割後的股數記錄，重新計算會多出股數。請先把股數和價格改成分割前的",
        )
    }

    /** 平倉時沒有套用分割比例，而且成交價與分割後的價位相近的開倉交易 */
    private fun findOpeningsInPostSplitUnits(ctx: ReplayContext, transactions: List<Transaction>): List<Transaction> {
        if (ctx.splits.isEmpty()) return emptyList()
        val txById = transactions.associateBy { it.id }
        return ctx.existingMatches.mapNotNull { match ->
            val opening = txById[match.openTxId] ?: return@mapNotNull null
            val closing = txById[match.closeTxId] ?: return@mapNotNull null
            val lot = ctx.lotsByBuyTxId[match.openTxId] ?: return@mapNotNull null
            val factor = applyStockSplitUseCase.computeSplitFactor(ctx.splits, opening.date, closing.date)
            val adjustedUnitCost = lot.unitCost.divide(factor, FinancialConstants.DIVISION_CONTEXT)
            val closedWithoutSplit = match.openUnitCost.subtract(lot.unitCost).abs() <
                match.openUnitCost.subtract(adjustedUnitCost).abs()
            opening.takeIf {
                closedWithoutSplit && ApplyStockSplitUseCase.hasPostSplitPrice(opening, closing, factor)
            }
        }.distinctBy { it.id }.sortedWith(compareBy({ it.date }, { it.id }))
    }

    private fun computeAffectedClosings(
        before: List<Transaction>,
        after: List<Transaction>,
        excludedTxId: Long?,
    ): List<TradePnlImpact> {
        val afterById = after.associateBy { it.id }
        return before.mapNotNull { oldTx ->
            if (oldTx.id == excludedTxId) return@mapNotNull null
            val newTx = afterById[oldTx.id] ?: return@mapNotNull null
            if (!oldTx.isClosing && !newTx.isClosing) return@mapNotNull null
            val beforePnl = oldTx.realizedPnl ?: BigDecimal.ZERO
            val afterPnl = newTx.realizedPnl ?: BigDecimal.ZERO
            val pnlChanged = beforePnl.compareTo(afterPnl) != 0
            val interestChanged = oldTx.interest.compareTo(newTx.interest) != 0
            if (!pnlChanged && !interestChanged) return@mapNotNull null
            TradePnlImpact(
                transactionId = oldTx.id,
                date = newTx.date,
                tradeType = newTx.tradeType,
                shares = newTx.shares,
                price = newTx.price,
                beforeRealizedPnl = beforePnl,
                afterRealizedPnl = afterPnl,
                beforeInterest = oldTx.interest,
                afterInterest = newTx.interest,
            )
        }.sortedWith(compareBy({ it.date }, { it.transactionId }))
    }

    private fun validateNewTrade(request: ExecuteTradeRequest) {
        require(request.shares > BigDecimal.ZERO) { "交易股數必須大於 0" }
        require(request.price > BigDecimal.ZERO) { "成交價格必須大於 0" }
        require(request.stockSymbol.isNotBlank()) { "股票代號不可為空" }
        require(!request.date.isAfter(LocalDate.now(WorkScheduler.TAIPEI_ZONE))) {
            "${request.stockSymbol} 的成交日期 ${request.date} 晚於今天，請修改日期"
        }
    }

    private fun validateEditRequest(request: EditTradeRequest) {
        require(request.tradeType != TradeType.STOCK_DIVIDEND) { "股票股利請到「股利發放」分頁修改" }
        require(request.shares > BigDecimal.ZERO) { "交易股數必須大於 0" }
        require(request.price > BigDecimal.ZERO) { "成交價格必須大於 0" }
        require(!request.date.isAfter(LocalDate.now(WorkScheduler.TAIPEI_ZONE))) {
            "成交日期 ${request.date} 晚於今天，請修改日期"
        }
    }

    private fun ensureEditable(tx: Transaction) {
        if (tx.tradeType == TradeType.STOCK_DIVIDEND) {
            throw TradeNotDeletableException("這是股票股利，請到「股利發放」分頁修改")
        }
    }

    private fun isNoteOnlyEdit(existing: Transaction, request: EditTradeRequest): Boolean =
        existing.tradeType == request.tradeType &&
            existing.date == request.date &&
            existing.shares.compareTo(request.shares) == 0 &&
            existing.price.compareTo(request.price) == 0 &&
            (request.overrideFee == null || existing.fee.compareTo(request.overrideFee) == 0) &&
            (request.overrideTax == null || existing.tax.compareTo(request.overrideTax) == 0)

    private fun buildEditedTransaction(existing: Transaction, request: EditTradeRequest): Transaction =
        existing.copy(
            tradeType = request.tradeType,
            shares = request.shares,
            price = request.price,
            date = request.date,
            note = request.note.trim(),
            fee = request.overrideFee ?: existing.fee,
            tax = request.overrideTax ?: existing.tax,
        )

    private companion object {
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd")
    }
}
