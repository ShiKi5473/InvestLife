package tw.com.investlife.domain.ocr

import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.usecase.CalculateDividendNhiUseCase
import tw.com.investlife.domain.usecase.CashFlowInputMode
import tw.com.investlife.domain.usecase.EnsureStockQuoteCachedUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.RecordCashFlowUseCase
import tw.com.investlife.domain.usecase.RecordStockDividendUseCase
import tw.com.investlife.util.runSuspendCatching
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject

/**
 * 成交單截圖批次匯入 UseCase：
 * - 寫入前先以全部已選項目之最早日期呼叫 [SnapshotInvalidator.markDirty]。
 * - 依日期由舊到新（同日開倉先於平倉）在單一 [DatabaseTransactionRunner] 原子交易內寫入。
 * - 交易成交後同步補寫預設報價快取（不涉及任何網路請求）。
 */
class BatchImportStatementDraftsUseCase @Inject constructor(
    private val transactionRunner: DatabaseTransactionRunner,
    private val executeTradeUseCase: ExecuteTradeUseCase,
    private val recordStockDividendUseCase: RecordStockDividendUseCase,
    private val recordCashFlowUseCase: RecordCashFlowUseCase,
    private val ensureStockQuoteCachedUseCase: EnsureStockQuoteCachedUseCase,
    private val inventoryLotRepository: InventoryLotRepository,
    private val transactionRepository: TransactionRepository,
    private val snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
    private val calculateDividendNhiUseCase: CalculateDividendNhiUseCase = CalculateDividendNhiUseCase(),
) {

    suspend operator fun invoke(
        accountId: Long,
        candidates: List<StatementImportCandidate>,
        defaultDate: LocalDate = LocalDate.now(),
    ): Result<Int> = runSuspendCatching {
        val selected = candidates.filter { it.selected }
        require(selected.isNotEmpty()) { "請至少勾選一筆紀錄再進行匯入" }

        val earliestDate = selected.mapNotNull { candidate ->
            when (val d = candidate.draft) {
                is LedgerDraft.TradeDraft -> d.date
                is LedgerDraft.DividendDraft -> d.payDate ?: d.exDate
                is LedgerDraft.CashFlowDraft -> d.date
            }
        }.minOrNull() ?: defaultDate

        snapshotInvalidator.markDirty(earliestDate)

        // 依日期升冪排序；同日買進/開倉優先於賣出/平倉，確保先買後賣當沖或平倉能正常配對
        val ordered = selected.sortedWith(
            compareBy<StatementImportCandidate>(
                { effectiveDate(it.draft, defaultDate) },
                { sortPriorityWithinDay(it.draft) },
            ),
        )

        transactionRunner {
            var writtenCount = 0
            for (item in ordered) {
                when (val rawDraft = item.draft) {
                    is LedgerDraft.TradeDraft -> {
                        val resolved = resolveTradeForBatch(
                            accountId = accountId,
                            rawDraft = rawDraft,
                            needsLotCheck = item.needsLotCheck,
                        )
                        val symbol = requireNotNull(resolved.stockSymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }) {
                            "交易缺少股票代號"
                        }
                        val tradeType = requireNotNull(resolved.tradeType) { "交易缺少交易類型" }
                        require(tradeType != TradeType.DAY_TRADE_SHORT_SELL) {
                            "不支援匯入資券當沖（DAY_TRADE_SHORT_SELL）"
                        }
                        val shares = requireNotNull(resolved.shares?.takeIf { it.signum() > 0 }) {
                            "$symbol 股數必須大於 0"
                        }
                        require(shares.stripTrailingZeros().scale() <= 0) {
                            "$symbol 股數必須為整數（收到 ${shares.stripTrailingZeros().toPlainString()}）"
                        }
                        val price = requireNotNull(resolved.price?.takeIf { it.signum() > 0 }) {
                            "$symbol 成交價必須大於 0"
                        }
                        val date = resolved.date ?: defaultDate
                        val stockName = resolved.stockName?.trim()?.ifBlank { symbol } ?: symbol

                        executeTradeUseCase(
                            ExecuteTradeRequest(
                                accountId = accountId,
                                stockSymbol = symbol,
                                stockName = stockName,
                                tradeType = tradeType,
                                shares = shares,
                                price = price,
                                date = date,
                                note = resolved.note.orEmpty(),
                            ),
                        )
                        ensureStockQuoteCachedUseCase(
                            stockSymbol = symbol,
                            stockName = stockName,
                            price = price,
                        )
                        writtenCount++
                    }

                    is LedgerDraft.DividendDraft -> {
                        val symbol = requireNotNull(rawDraft.stockSymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }) {
                            "股利缺少股票代號"
                        }
                        val heldShares = requireNotNull(rawDraft.heldShares?.takeIf { it.signum() > 0 }) {
                            "$symbol 股利缺少持有股數"
                        }
                        val cashPerShare = rawDraft.cashPerShare ?: BigDecimal.ZERO
                        val stockPerShare = rawDraft.stockPerShare ?: BigDecimal.ZERO
                        require(cashPerShare.signum() > 0 || stockPerShare.signum() > 0) {
                            "$symbol 每股現金與配股不可同時為 0"
                        }
                        val exDate = rawDraft.exDate ?: defaultDate
                        val payDate = rawDraft.payDate ?: exDate
                        val stockName = rawDraft.stockName?.trim()?.ifBlank { symbol } ?: symbol
                        val remittanceFee = rawDraft.remittanceFee ?: BigDecimal.ZERO
                        val dividendCalc = calculateDividendNhiUseCase(
                            heldShares = heldShares,
                            cashPerShare = cashPerShare,
                            stockPerShare = stockPerShare,
                            remittanceFee = remittanceFee,
                            overrideNhiFee = rawDraft.nhiFee,
                        )
                        val actualNhiFee = rawDraft.nhiFee ?: dividendCalc.suggestedNhiFee

                        recordStockDividendUseCase.save(
                            Dividend(
                                accountId = accountId,
                                stockSymbol = symbol,
                                stockName = stockName,
                                exDate = exDate,
                                payDate = payDate,
                                heldShares = heldShares,
                                cashPerShare = cashPerShare,
                                stockPerShare = stockPerShare,
                                nhiFee = actualNhiFee,
                                remittanceFee = remittanceFee,
                                netCash = dividendCalc.netCash,
                            ),
                        )
                        writtenCount++
                    }

                    is LedgerDraft.CashFlowDraft -> {
                        val type = requireNotNull(rawDraft.type) { "資金紀錄缺少異動類型" }
                        val amount = requireNotNull(rawDraft.amount?.takeIf { it.signum() > 0 }) {
                            "資金紀錄金額必須大於 0"
                        }
                        val mode = when (type) {
                            CashFlowType.ADD_CAPITAL -> CashFlowInputMode.ADD_CAPITAL
                            CashFlowType.REPLENISH -> CashFlowInputMode.REPLENISH
                            CashFlowType.WITHDRAW_PROFIT -> CashFlowInputMode.WITHDRAW_PROFIT_FIRST
                            CashFlowType.WITHDRAW_CAPITAL -> CashFlowInputMode.WITHDRAW_CAPITAL
                        }
                        recordCashFlowUseCase(
                            accountId = accountId,
                            mode = mode,
                            amount = amount,
                            date = rawDraft.date ?: defaultDate,
                            note = rawDraft.note.orEmpty(),
                        )
                        writtenCount++
                    }
                }
            }
            writtenCount
        }
    }

    private suspend fun resolveTradeForBatch(
        accountId: Long,
        rawDraft: LedgerDraft.TradeDraft,
        needsLotCheck: Boolean,
    ): LedgerDraft.TradeDraft {
        if (!needsLotCheck || rawDraft.tradeType != TradeType.SELL_CASH) return rawDraft
        val symbol = rawDraft.stockSymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return rawDraft
        val openLots = inventoryLotRepository.getOpenLotsForSymbol(accountId, symbol)
        if (openLots.isEmpty()) return rawDraft
        val txMap = transactionRepository.getByIds(openLots.map { it.buyTxId }.distinct()).associateBy { it.id }
        val originTypes = openLots.mapNotNull { txMap[it.buyTxId]?.tradeType }.toSet()
        val hasSpot = originTypes.any { it in TradeType.SPOT_CASH_ORIGIN_TYPES }
        val hasMargin = TradeType.BUY_MARGIN in originTypes || TradeType.DAY_TRADE_MARGIN_BUY in originTypes
        return if (!hasSpot && hasMargin) {
            rawDraft.copy(tradeType = TradeType.SELL_MARGIN)
        } else {
            rawDraft
        }
    }

    private fun effectiveDate(draft: LedgerDraft, fallback: LocalDate): LocalDate = when (draft) {
        is LedgerDraft.TradeDraft -> draft.date ?: fallback
        is LedgerDraft.DividendDraft -> draft.exDate ?: draft.payDate ?: fallback
        is LedgerDraft.CashFlowDraft -> draft.date ?: fallback
    }

    private fun sortPriorityWithinDay(draft: LedgerDraft): Int = when (draft) {
        is LedgerDraft.CashFlowDraft -> 0
        is LedgerDraft.TradeDraft -> when (draft.tradeType) {
            TradeType.BUY_CASH,
            TradeType.BUY_MARGIN,
            TradeType.SELL_SHORT,
            TradeType.STOCK_DIVIDEND,
            TradeType.DAY_TRADE_BUY_FIRST,
            TradeType.DAY_TRADE_MARGIN_BUY -> 1

            TradeType.SELL_CASH,
            TradeType.SELL_MARGIN,
            TradeType.BUY_SHORT,
            TradeType.DAY_TRADE_SELL_FIRST,
            TradeType.DAY_TRADE_SHORT_SELL,
            null -> 2
        }
        is LedgerDraft.DividendDraft -> 3
    }
}
