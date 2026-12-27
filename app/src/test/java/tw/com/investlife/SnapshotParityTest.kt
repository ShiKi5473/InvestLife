package tw.com.investlife

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import tw.com.investlife.data.backup.BackupPayload
import tw.com.investlife.data.backup.toEntity
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.domain.analytics.HistoricalSnapshotBuilder
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.AppPreferences
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.HistoricalClose
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeLoanType
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.domain.usecase.AllocateDividendUseCase
import tw.com.investlife.domain.usecase.ApplyStockSplitUseCase
import tw.com.investlife.domain.usecase.CalculateAccountMetricsUseCase
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.ExecuteTradeRequest
import tw.com.investlife.domain.usecase.ExecuteTradeUseCase
import tw.com.investlife.domain.usecase.LiabilityMath
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

class SnapshotParityTest {

    private val snapshotBuilder = HistoricalSnapshotBuilder()
    private val backupJson = Json { ignoreUnknownKeys = true }

    // ---------- 1. LiabilityMath 純函式單元測試 ----------

    @Test
    fun liabilityMath_pledgeMarginShort_matchesExpectedRounding() {
        val events = listOf(
            PledgeLoanEvent(id = 1L, loanId = 10L, type = PledgeLoanEventType.DRAW, amount = BigDecimal("300000"), date = LocalDate.of(2026, 1, 5)),
            PledgeLoanEvent(id = 2L, loanId = 10L, type = PledgeLoanEventType.REPAY, amount = BigDecimal("120000"), date = LocalDate.of(2026, 1, 10)),
            PledgeLoanEvent(id = 3L, loanId = 10L, type = PledgeLoanEventType.INTEREST, amount = BigDecimal("1500"), date = LocalDate.of(2026, 1, 15)),
            PledgeLoanEvent(id = 4L, loanId = 11L, type = PledgeLoanEventType.DRAW, amount = BigDecimal("50000"), date = LocalDate.of(2026, 1, 6)),
            PledgeLoanEvent(id = 5L, loanId = 11L, type = PledgeLoanEventType.REPAY, amount = BigDecimal("80000"), date = LocalDate.of(2026, 1, 12)),
        )
        assertDecimal("180000", LiabilityMath.pledgeOutstanding(events))

        val marginTx = Transaction(
            id = 1L,
            accountId = 1L,
            stockSymbol = "2330",
            stockName = "台積電",
            tradeType = TradeType.BUY_MARGIN,
            shares = BigDecimal("1000"),
            price = BigDecimal("100"),
            fee = BigDecimal.ZERO,
            tax = BigDecimal.ZERO,
            netAmount = BigDecimal("100000"),
            date = LocalDate.of(2026, 1, 5),
            leverageAmount = BigDecimal("60000"),
        )
        assertDecimal("30000", LiabilityMath.marginLoanLeft(marginTx, BigDecimal("500"), BigDecimal("1000")))
        assertDecimal("0", LiabilityMath.marginLoanLeft(marginTx, BigDecimal.ZERO, BigDecimal("1000")))
        assertDecimal("0", LiabilityMath.marginLoanLeft(marginTx.copy(tradeType = TradeType.BUY_CASH), BigDecimal("500"), BigDecimal("1000")))

        val shortTx = Transaction(
            id = 2L,
            accountId = 1L,
            stockSymbol = "2002",
            stockName = "中鋼",
            tradeType = TradeType.SELL_SHORT,
            shares = BigDecimal("1000"),
            price = BigDecimal("100"),
            fee = BigDecimal.ZERO,
            tax = BigDecimal.ZERO,
            netAmount = BigDecimal("99661"),
            date = LocalDate.of(2026, 1, 5),
            leverageAmount = BigDecimal("90000"),
        )
        // (90000 + 99661) * 1 / 3 = 63220.333... -> 63220
        assertDecimal("63220", LiabilityMath.shortCollateralLeft(shortTx, BigDecimal("333.3333333333333333"), BigDecimal("1000")))
        assertDecimal("0", LiabilityMath.shortCollateralLeft(shortTx.copy(leverageAmount = BigDecimal.ZERO), BigDecimal("500"), BigDecimal("1000")))
    }

    private fun remainingOn(lot: InventoryLot, matches: List<TradeLotMatch>, split: StockSplit, date: LocalDate): BigDecimal =
        LiabilityMath.reconstructRemainingSharesOn(
            lot = lot,
            preSplitMatches = LiabilityMath.matchSharesToPreSplit(lot, matches, listOf(split), listOf(openingTransaction(lot))),
            asOfDate = date,
        )

    @Test
    fun liabilityMath_reconstructRemainingShares_handlesSplitsAndReverseSplits() {
        // 正向 1 拆 4：買 1000 股 (1/10) -> 分割 (1/20) 成 4000 股 -> 賣 1000 股 (1/25) -> 賣 3000 股 (2/01)
        val lot = InventoryLot(
            id = 1L,
            accountId = 1L,
            stockSymbol = "0050",
            buyTxId = 1L,
            originalShares = BigDecimal("1000"),
            remainingShares = BigDecimal.ZERO,
            unitCost = BigDecimal("160"),
            buyDate = LocalDate.of(2026, 1, 10),
        )
        val split = StockSplit(
            id = 1L,
            stockSymbol = "0050",
            effectiveDate = LocalDate.of(2026, 1, 20),
            numerator = BigDecimal("4"),
            denominator = BigDecimal("1"),
        )
        val matches = listOf(
            sampleMatch(lotId = 1L, matchedShares = "1000", openDate = LocalDate.of(2026, 1, 10), closeDate = LocalDate.of(2026, 1, 25)),
            sampleMatch(lotId = 1L, matchedShares = "3000", openDate = LocalDate.of(2026, 1, 10), closeDate = LocalDate.of(2026, 2, 1)),
        )
        assertDecimal("0", remainingOn(lot, matches, split, LocalDate.of(2026, 1, 9)))
        assertDecimal("1000", remainingOn(lot, matches, split, LocalDate.of(2026, 1, 15)))
        assertDecimal("1000", remainingOn(lot, matches, split, LocalDate.of(2026, 1, 24)))
        assertDecimal("750", remainingOn(lot, matches, split, LocalDate.of(2026, 1, 25)))
        assertDecimal("0", remainingOn(lot, matches, split, LocalDate.of(2026, 2, 1)))

        // 反分割 3 合 1：1000 股反分割後為 333 股，全數平倉後仍須還原為買進日 1000 股
        val reverseSplit = StockSplit(
            id = 2L,
            stockSymbol = "00632R",
            effectiveDate = LocalDate.of(2026, 1, 20),
            numerator = BigDecimal("1"),
            denominator = BigDecimal("3"),
        )
        val revLot = lot.copy(id = 2L, stockSymbol = "00632R")
        val revMatches = listOf(
            sampleMatch(lotId = 2L, stockSymbol = "00632R", matchedShares = "333", openDate = LocalDate.of(2026, 1, 10), closeDate = LocalDate.of(2026, 1, 25)),
        )
        assertDecimal("1000", remainingOn(revLot, revMatches, reverseSplit, LocalDate.of(2026, 1, 15)))
        assertDecimal("0", remainingOn(revLot, revMatches, reverseSplit, LocalDate.of(2026, 1, 25)))
    }

    // ---------- 2. (a) 帳本最後一天 與 (b) 過去日期對帳測試 ----------

    @Test
    fun parity_lastDayAndHistoricalDateBeforePartialClose_matchCalculateAccountMetricsUseCase() = runTest {
        val fullHarness = LedgerHarness()
        val frozenHarness = LedgerHarness()

        val dStart = LocalDate.of(2026, 1, 2)
        val dCashAdd = LocalDate.of(2026, 1, 5)
        val dSpotBuy = LocalDate.of(2026, 1, 6)
        val dMarginBuy = LocalDate.of(2026, 1, 7)
        val dShortSell = LocalDate.of(2026, 1, 8)
        val dPledgeDraw = LocalDate.of(2026, 1, 9)
        val dDividend = LocalDate.of(2026, 1, 12)
        val dSplit = LocalDate.of(2026, 1, 15) // 2330 1拆2
        val dBeforeClose = LocalDate.of(2026, 1, 16) // 測試 (b)：部分平倉之前（含融資、融券、質押、分割、股利）
        val dPartialMarginSell = LocalDate.of(2026, 1, 20)
        val dPartialShortCover = LocalDate.of(2026, 1, 22)
        val dPledgeRepayAndCashOut = LocalDate.of(2026, 1, 25)
        val dLast = LocalDate.of(2026, 1, 28) // 測試 (a)：帳本最後一天

        val account = Account(
            name = "全情境對帳帳戶",
            initialCapital = BigDecimal("2000000"),
            initialDate = dStart,
            feeDiscount = BigDecimal("0.6"),
            marginRate = BigDecimal("0.06"),
            shortRate = BigDecimal("0.002"),
            shortFeeRate = BigDecimal("0.0008"),
            marginLoanRatio = BigDecimal("0.6"),
            shortDepositRatio = BigDecimal("0.9"),
        )

        suspend fun seedUpToBeforeClose(h: LedgerHarness): Long {
            val accId = h.accountRepo.upsertAccount(account)
            h.cashFlowRepo.insert(CashFlow(accountId = accId, type = CashFlowType.ADD_CAPITAL, amount = BigDecimal("500000"), date = dCashAdd))
            // 現股買 0050 2000 股 @150
            h.executeTrade(ExecuteTradeRequest(accId, "0050", "元大台灣50", TradeType.BUY_CASH, BigDecimal("2000"), BigDecimal("150"), dSpotBuy, isEtf = true))
            // 融資買 2330 1000 股 @800
            h.executeTrade(ExecuteTradeRequest(accId, "2330", "台積電", TradeType.BUY_MARGIN, BigDecimal("1000"), BigDecimal("800"), dMarginBuy))
            // 融券賣 2002 3000 股 @25
            h.executeTrade(ExecuteTradeRequest(accId, "2002", "中鋼", TradeType.SELL_SHORT, BigDecimal("3000"), BigDecimal("25"), dShortSell))
            // 質押借款：一筆入帳戶現金、一筆不入帳戶現金
            val loanId = h.pledgeRepo.upsertLoan(
                PledgeLoan(
                    accountId = accId,
                    lender = "元大證金",
                    loanType = PledgeLoanType.BROKER_UNRESTRICTED,
                    annualRate = BigDecimal("0.025"),
                    startDate = dPledgeDraw,
                    status = PledgeLoanStatus.ACTIVE,
                ),
            )
            h.pledgeRepo.insertEvent(PledgeLoanEvent(loanId = loanId, type = PledgeLoanEventType.DRAW, amount = BigDecimal("300000"), date = dPledgeDraw, affectsAccountCash = true))
            h.pledgeRepo.insertEvent(PledgeLoanEvent(loanId = loanId, type = PledgeLoanEventType.DRAW, amount = BigDecimal("150000"), date = dPledgeDraw, affectsAccountCash = false))
            // 現金股利
            h.dividendRepo.upsert(
                Dividend(
                    accountId = accId,
                    stockSymbol = "0050",
                    stockName = "元大台灣50",
                    exDate = LocalDate.of(2026, 1, 10),
                    payDate = dDividend,
                    cashPerShare = BigDecimal("2"),
                    stockPerShare = BigDecimal.ZERO,
                    heldShares = BigDecimal("2000"),
                    nhiFee = BigDecimal.ZERO,
                    remittanceFee = BigDecimal("10"),
                    netCash = BigDecimal("3990"),
                ),
            )
            // 分割：2330 一拆二
            h.splitRepo.upsert(StockSplit(stockSymbol = "2330", effectiveDate = dSplit, numerator = BigDecimal("2"), denominator = BigDecimal("1")))
            return accId
        }

        val fullAccId = seedUpToBeforeClose(fullHarness)
        val frozenAccId = seedUpToBeforeClose(frozenHarness)

        // fullHarness 繼續執行 dBeforeClose 之後的部分平倉、質押還本與出金
        fullHarness.executeTrade(ExecuteTradeRequest(fullAccId, "2330", "台積電", TradeType.SELL_MARGIN, BigDecimal("500"), BigDecimal("420"), dPartialMarginSell))
        fullHarness.executeTrade(ExecuteTradeRequest(fullAccId, "2002", "中鋼", TradeType.BUY_SHORT, BigDecimal("1000"), BigDecimal("22"), dPartialShortCover))
        val loanId = fullHarness.pledgeRepo.getLoansByAccount(fullAccId).single().id
        fullHarness.pledgeRepo.insertEvent(PledgeLoanEvent(loanId = loanId, type = PledgeLoanEventType.REPAY, amount = BigDecimal("100000"), date = dPledgeRepayAndCashOut, affectsAccountCash = true))
        fullHarness.pledgeRepo.insertEvent(PledgeLoanEvent(loanId = loanId, type = PledgeLoanEventType.INTEREST, amount = BigDecimal("1200"), date = dPledgeRepayAndCashOut, affectsAccountCash = true))
        fullHarness.cashFlowRepo.insert(CashFlow(accountId = fullAccId, type = CashFlowType.WITHDRAW_CAPITAL, amount = BigDecimal("80000"), date = dPledgeRepayAndCashOut))

        val closes = listOf(
            HistoricalClose("0050", dBeforeClose, BigDecimal("152")),
            HistoricalClose("2330", dBeforeClose, BigDecimal("410")),
            HistoricalClose("2002", dBeforeClose, BigDecimal("24")),
            HistoricalClose("0050", dLast, BigDecimal("158")),
            HistoricalClose("2330", dLast, BigDecimal("435")),
            HistoricalClose("2002", dLast, BigDecimal("21.5")),
        )

        val fullSnaps = snapshotBuilder.build(
            ledger = fullHarness.ledger(fullAccId),
            splits = fullHarness.splitRepo.getAllSplitsUpTo(dLast),
            closes = closes,
            dates = listOf(dBeforeClose, dLast),
        ).associateBy { it.date }

        // (a) 帳本最後一天 D = dLast
        val metricsLast = fullHarness.calculateMetrics(
            accountId = fullAccId,
            currentPrices = mapOf("0050" to BigDecimal("158"), "2330" to BigDecimal("435"), "2002" to BigDecimal("21.5")),
            valuationDate = dLast,
        )
        val snapLast = fullSnaps.getValue(dLast)
        assertDecimalSame(metricsLast.stockMarketValue, snapLast.totalMarketValue, "dLast marketValue")
        assertDecimalSame(metricsLast.cashBalance, snapLast.cashBalance, "dLast cashBalance")
        assertDecimalSame(metricsLast.totalLiabilities, snapLast.totalLiabilities!!, "dLast totalLiabilities")
        assertDecimalSame(metricsLast.netAssetValue, snapLast.netAssetValue!!, "dLast netAssetValue")

        // (b) 部分平倉之前的過去日期 D = dBeforeClose：frozen 帳本 vs builder 對完整帳本
        val metricsBeforeClose = frozenHarness.calculateMetrics(
            accountId = frozenAccId,
            currentPrices = mapOf("0050" to BigDecimal("152"), "2330" to BigDecimal("410"), "2002" to BigDecimal("24")),
            valuationDate = dBeforeClose,
        )
        val snapBeforeClose = fullSnaps.getValue(dBeforeClose)
        assertDecimalSame(metricsBeforeClose.stockMarketValue, snapBeforeClose.totalMarketValue, "dBeforeClose marketValue")
        assertDecimalSame(metricsBeforeClose.cashBalance, snapBeforeClose.cashBalance, "dBeforeClose cashBalance")
        assertDecimalSame(metricsBeforeClose.totalLiabilities, snapBeforeClose.totalLiabilities!!, "dBeforeClose totalLiabilities")
        assertDecimalSame(metricsBeforeClose.netAssetValue, snapBeforeClose.netAssetValue!!, "dBeforeClose netAssetValue")
    }

    // ---------- 3. (c) 融資部分平倉／融券部分平倉／跨分割 專項對帳 ----------

    @Test
    fun parity_marginPartialAndFullCloseAcrossSplit_matchesMetricsAtEveryStage() = runTest {
        val dBuy = LocalDate.of(2026, 2, 2)
        val dSplit = LocalDate.of(2026, 2, 10) // 1 拆 4
        val dPartialClose = LocalDate.of(2026, 2, 15)
        val dFullClose = LocalDate.of(2026, 2, 20)

        val account = Account(name = "融資跨分割", initialCapital = BigDecimal("1000000"), initialDate = LocalDate.of(2026, 2, 1))
        val full = LedgerHarness()
        val fullAcc = full.accountRepo.upsertAccount(account)
        full.splitRepo.upsert(StockSplit(stockSymbol = "2330", effectiveDate = dSplit, numerator = BigDecimal("4"), denominator = BigDecimal("1")))
        full.executeTrade(ExecuteTradeRequest(fullAcc, "2330", "台積電", TradeType.BUY_MARGIN, BigDecimal("1000"), BigDecimal("800"), dBuy))
        full.executeTrade(ExecuteTradeRequest(fullAcc, "2330", "台積電", TradeType.SELL_MARGIN, BigDecimal("1000"), BigDecimal("210"), dPartialClose))
        full.executeTrade(ExecuteTradeRequest(fullAcc, "2330", "台積電", TradeType.SELL_MARGIN, BigDecimal("3000"), BigDecimal("220"), dFullClose))

        // 凍結帳本 1：停在分割後、部分平倉前 (2/12)
        val freezePrePartial = LedgerHarness()
        val accPre = freezePrePartial.accountRepo.upsertAccount(account)
        freezePrePartial.splitRepo.upsert(StockSplit(stockSymbol = "2330", effectiveDate = dSplit, numerator = BigDecimal("4"), denominator = BigDecimal("1")))
        freezePrePartial.executeTrade(ExecuteTradeRequest(accPre, "2330", "台積電", TradeType.BUY_MARGIN, BigDecimal("1000"), BigDecimal("800"), dBuy))

        // 凍結帳本 2：停在部分平倉後、全數平倉前 (2/16)
        val freezeMidClose = LedgerHarness()
        val accMid = freezeMidClose.accountRepo.upsertAccount(account)
        freezeMidClose.splitRepo.upsert(StockSplit(stockSymbol = "2330", effectiveDate = dSplit, numerator = BigDecimal("4"), denominator = BigDecimal("1")))
        freezeMidClose.executeTrade(ExecuteTradeRequest(accMid, "2330", "台積電", TradeType.BUY_MARGIN, BigDecimal("1000"), BigDecimal("800"), dBuy))
        freezeMidClose.executeTrade(ExecuteTradeRequest(accMid, "2330", "台積電", TradeType.SELL_MARGIN, BigDecimal("1000"), BigDecimal("210"), dPartialClose))

        val closes = listOf(
            HistoricalClose("2330", LocalDate.of(2026, 2, 12), BigDecimal("205")),
            HistoricalClose("2330", LocalDate.of(2026, 2, 16), BigDecimal("215")),
            HistoricalClose("2330", LocalDate.of(2026, 2, 20), BigDecimal("220")),
        )
        val snaps = snapshotBuilder.build(
            ledger = full.ledger(fullAcc),
            splits = full.splitRepo.getAllSplitsUpTo(dFullClose),
            closes = closes,
            dates = closes.map { it.date },
        ).associateBy { it.date }

        val mPre = freezePrePartial.calculateMetrics(accPre, mapOf("2330" to BigDecimal("205")), LocalDate.of(2026, 2, 12))
        val sPre = snaps.getValue(LocalDate.of(2026, 2, 12))
        assertDecimalSame(mPre.stockMarketValue, sPre.totalMarketValue, "margin pre-partial mv")
        assertDecimalSame(mPre.cashBalance, sPre.cashBalance, "margin pre-partial cash")
        assertDecimalSame(mPre.totalLiabilities, sPre.totalLiabilities!!, "margin pre-partial liab")
        assertDecimalSame(mPre.netAssetValue, sPre.netAssetValue!!, "margin pre-partial nav")

        val mMid = freezeMidClose.calculateMetrics(accMid, mapOf("2330" to BigDecimal("215")), LocalDate.of(2026, 2, 16))
        val sMid = snaps.getValue(LocalDate.of(2026, 2, 16))
        assertDecimalSame(mMid.stockMarketValue, sMid.totalMarketValue, "margin mid-close mv")
        assertDecimalSame(mMid.cashBalance, sMid.cashBalance, "margin mid-close cash")
        assertDecimalSame(mMid.totalLiabilities, sMid.totalLiabilities!!, "margin mid-close liab")
        assertDecimalSame(mMid.netAssetValue, sMid.netAssetValue!!, "margin mid-close nav")

        val mFull = full.calculateMetrics(fullAcc, mapOf("2330" to BigDecimal("220")), dFullClose)
        val sFull = snaps.getValue(dFullClose)
        assertDecimalSame(BigDecimal.ZERO, sFull.totalLiabilities!!, "margin full-close liab=0")
        assertDecimalSame(mFull.stockMarketValue, sFull.totalMarketValue, "margin full-close mv")
        assertDecimalSame(mFull.cashBalance, sFull.cashBalance, "margin full-close cash")
        assertDecimalSame(mFull.netAssetValue, sFull.netAssetValue!!, "margin full-close nav")
    }

    @Test
    fun parity_shortPartialAndFullCloseAcrossSplit_matchesMetricsAtEveryStage() = runTest {
        val dSell = LocalDate.of(2026, 3, 2)
        val dSplit = LocalDate.of(2026, 3, 10) // 1 拆 2
        val dPartialCover = LocalDate.of(2026, 3, 15)
        val dFullCover = LocalDate.of(2026, 3, 20)

        val account = Account(name = "融券跨分割", initialCapital = BigDecimal("800000"), initialDate = LocalDate.of(2026, 3, 1))
        val full = LedgerHarness()
        val fullAcc = full.accountRepo.upsertAccount(account)
        full.splitRepo.upsert(StockSplit(stockSymbol = "2002", effectiveDate = dSplit, numerator = BigDecimal("2"), denominator = BigDecimal("1")))
        full.executeTrade(ExecuteTradeRequest(fullAcc, "2002", "中鋼", TradeType.SELL_SHORT, BigDecimal("2000"), BigDecimal("30"), dSell))
        full.executeTrade(ExecuteTradeRequest(fullAcc, "2002", "中鋼", TradeType.BUY_SHORT, BigDecimal("1500"), BigDecimal("14"), dPartialCover))
        full.executeTrade(ExecuteTradeRequest(fullAcc, "2002", "中鋼", TradeType.BUY_SHORT, BigDecimal("2500"), BigDecimal("13"), dFullCover))

        val freezePreCover = LedgerHarness()
        val accPre = freezePreCover.accountRepo.upsertAccount(account)
        freezePreCover.splitRepo.upsert(StockSplit(stockSymbol = "2002", effectiveDate = dSplit, numerator = BigDecimal("2"), denominator = BigDecimal("1")))
        freezePreCover.executeTrade(ExecuteTradeRequest(accPre, "2002", "中鋼", TradeType.SELL_SHORT, BigDecimal("2000"), BigDecimal("30"), dSell))

        val freezeMidCover = LedgerHarness()
        val accMid = freezeMidCover.accountRepo.upsertAccount(account)
        freezeMidCover.splitRepo.upsert(StockSplit(stockSymbol = "2002", effectiveDate = dSplit, numerator = BigDecimal("2"), denominator = BigDecimal("1")))
        freezeMidCover.executeTrade(ExecuteTradeRequest(accMid, "2002", "中鋼", TradeType.SELL_SHORT, BigDecimal("2000"), BigDecimal("30"), dSell))
        freezeMidCover.executeTrade(ExecuteTradeRequest(accMid, "2002", "中鋼", TradeType.BUY_SHORT, BigDecimal("1500"), BigDecimal("14"), dPartialCover))

        val closes = listOf(
            HistoricalClose("2002", LocalDate.of(2026, 3, 12), BigDecimal("14.5")),
            HistoricalClose("2002", LocalDate.of(2026, 3, 16), BigDecimal("13.5")),
            HistoricalClose("2002", LocalDate.of(2026, 3, 20), BigDecimal("13")),
        )
        val snaps = snapshotBuilder.build(
            ledger = full.ledger(fullAcc),
            splits = full.splitRepo.getAllSplitsUpTo(dFullCover),
            closes = closes,
            dates = closes.map { it.date },
        ).associateBy { it.date }

        val mPre = freezePreCover.calculateMetrics(accPre, mapOf("2002" to BigDecimal("14.5")), LocalDate.of(2026, 3, 12))
        val sPre = snaps.getValue(LocalDate.of(2026, 3, 12))
        assertDecimalSame(mPre.stockMarketValue, sPre.totalMarketValue, "short pre-cover mv")
        assertDecimalSame(mPre.cashBalance, sPre.cashBalance, "short pre-cover cash")
        assertDecimalSame(mPre.totalLiabilities, sPre.totalLiabilities!!, "short pre-cover liab")
        assertDecimalSame(mPre.netAssetValue, sPre.netAssetValue!!, "short pre-cover nav")

        val mMid = freezeMidCover.calculateMetrics(accMid, mapOf("2002" to BigDecimal("13.5")), LocalDate.of(2026, 3, 16))
        val sMid = snaps.getValue(LocalDate.of(2026, 3, 16))
        assertDecimalSame(mMid.stockMarketValue, sMid.totalMarketValue, "short mid-cover mv")
        assertDecimalSame(mMid.cashBalance, sMid.cashBalance, "short mid-cover cash")
        assertDecimalSame(mMid.totalLiabilities, sMid.totalLiabilities!!, "short mid-cover liab")
        assertDecimalSame(mMid.netAssetValue, sMid.netAssetValue!!, "short mid-cover nav")

        val mFull = full.calculateMetrics(fullAcc, mapOf("2002" to BigDecimal("13")), dFullCover)
        val sFull = snaps.getValue(dFullCover)
        assertDecimalSame(mFull.stockMarketValue, sFull.totalMarketValue, "short full-cover mv")
        assertDecimalSame(mFull.cashBalance, sFull.cashBalance, "short full-close cash")
        assertDecimalSame(mFull.totalLiabilities, sFull.totalLiabilities!!, "short full-close liab")
        assertDecimalSame(mFull.netAssetValue, sFull.netAssetValue!!, "short full-close nav")
    }

    @Test
    fun parity_depositedCreditLoan_matchesLiveAndHistoricalSnapshots() = runTest {
        val dInit = LocalDate.of(2026, 2, 1)
        val dLoan = LocalDate.of(2026, 2, 10)
        val dPayAcc = LocalDate.of(2026, 3, 10)
        val dPayExt = LocalDate.of(2026, 4, 10)

        val h = LedgerHarness()
        val accId = h.accountRepo.upsertAccount(
            Account(
                name = "信貸戶",
                initialCapital = BigDecimal("100000"),
                initialDate = dInit,
            ),
        )
        val loanId = h.creditLoanRepo.saveLoanWithTiers(
            loan = CreditLoan(
                name = "測試信貸",
                bank = "玉山銀行",
                principal = BigDecimal("300000"),
                originationFee = BigDecimal("3000"),
                feeDeductedFromProceeds = true,
                startDate = dLoan,
                termMonths = 36,
                paymentDay = 10,
                depositAccountId = accId,
            ),
            tiers = listOf(CreditLoanRateTier(fromPeriod = 1, annualRate = BigDecimal("0.025"))),
        )
        h.creditLoanRepo.upsertPayment(
            CreditLoanPayment(
                loanId = loanId,
                periodNo = 1,
                paidDate = dPayAcc,
                principal = BigDecimal("8000"),
                interest = BigDecimal("625"),
                fundSource = CreditLoanFundSource.ACCOUNT_CASH,
            ),
        )
        h.creditLoanRepo.upsertPayment(
            CreditLoanPayment(
                loanId = loanId,
                periodNo = 2,
                paidDate = dPayExt,
                principal = BigDecimal("8100"),
                interest = BigDecimal("608"),
                fundSource = CreditLoanFundSource.EXTERNAL_FUNDS,
            ),
        )

        val checkDates = listOf(dInit, dLoan, dPayAcc, dPayExt)
        val snaps = snapshotBuilder.build(
            ledger = h.ledger(accId),
            splits = emptyList(),
            closes = emptyList(),
            dates = checkDates,
        ).associateBy { it.date }

        for (d in checkDates) {
            val live = h.calculateMetrics(accId, emptyMap(), d)
            val snap = snaps.getValue(d)
            assertDecimalSame(live.cashBalance, snap.cashBalance, "credit cash on $d")
            assertDecimalSame(live.totalLiabilities, snap.totalLiabilities!!, "credit liab on $d")
            assertDecimalSame(live.netAssetValue, snap.netAssetValue!!, "credit nav on $d")
        }
    }

    // ---------- 4. 可選：以實機備份 JSON 對帳最近 30 個實際快照日 ----------

    @Test
    fun parity_optionalRealBackupRecent30ActualSnapshots() {
        val backupPath = System.getenv("INVESTLIFE_BACKUP_JSON")
        assumeTrue("INVESTLIFE_BACKUP_JSON 未設定，略過實機備份對帳", !backupPath.isNullOrBlank())
        val file = File(backupPath!!)
        assumeTrue("找不到備份檔：$backupPath", file.exists())

        val payload = backupJson.decodeFromString<BackupPayload>(file.readText())
        val accounts = payload.accounts.map { it.toEntity().toDomain() }
        val transactions = payload.transactions.map { it.toEntity().toDomain() }
        val lots = payload.inventoryLots.map { it.toEntity().toDomain() }
        val matches = payload.tradeLotMatches.map { it.toEntity().toDomain() }
        val cashFlows = payload.cashFlows.map { it.toEntity().toDomain() }
        val dividends = payload.dividends.map { it.toEntity().toDomain() }
        val splits = payload.stockSplits.map { it.toEntity().toDomain() }
        val pledgeLoans = payload.pledgeLoans.map { it.toEntity().toDomain() }
        val pledgeEvents = payload.pledgeLoanEvents.map { it.toEntity().toDomain() }
        val closes = payload.stockPriceHistory.map { HistoricalClose(it.symbol, it.date, it.close) }
        val actualSnapshots = payload.dailySnapshots.map { it.toEntity().toDomain() }.filter { !it.isEstimated }

        val targetDates = actualSnapshots.map { it.date }.distinct().sortedDescending().take(30).sorted()
        assertTrue("實際快照不應為空", targetDates.isNotEmpty())

        val actualByKey = actualSnapshots.associateBy { it.date to it.accountId }
        val diffs = mutableListOf<String>()
        var comparedCount = 0

        for (account in accounts) {
            val rebuilt = snapshotBuilder.build(
                ledger = HistoricalSnapshotBuilder.AccountLedger(
                    account = account,
                    transactions = transactions.filter { it.accountId == account.id },
                    lots = lots.filter { it.accountId == account.id },
                    matches = matches.filter { it.accountId == account.id },
                    cashFlows = cashFlows.filter { it.accountId == account.id },
                    dividends = dividends.filter { it.accountId == account.id },
                    pledgeLoans = pledgeLoans.filter { it.accountId == account.id },
                    pledgeEvents = pledgeEvents,
                ),
                splits = splits,
                closes = closes,
                dates = targetDates,
            ).associateBy { it.date }

            for (date in targetDates) {
                val actual = actualByKey[date to account.id] ?: continue
                val built = rebuilt[date]
                if (built == null) {
                    diffs.add("[$date acc=${account.id}] SKIPPED (missing close price)")
                    continue
                }
                comparedCount++
                assertNotNull(built.netAssetValue)
                val mvDiff = built.totalMarketValue.subtract(actual.totalMarketValue)
                val costDiff = built.totalCost.subtract(actual.totalCost)
                val cashDiff = built.cashBalance.subtract(actual.cashBalance)
                val navDiff = actual.netAssetValue?.let { built.netAssetValue?.subtract(it) }
                val liabDiff = actual.totalLiabilities?.let { built.totalLiabilities?.subtract(it) }
                if (mvDiff.signum() != 0 || costDiff.signum() != 0 || cashDiff.signum() != 0 ||
                    (navDiff != null && navDiff.signum() != 0) || (liabDiff != null && liabDiff.signum() != 0)
                ) {
                    diffs.add("[$date acc=${account.id}] mvDiff=$mvDiff costDiff=$costDiff cashDiff=$cashDiff navDiff=$navDiff liabDiff=$liabDiff")
                }
            }
        }
        println("SnapshotParityTest real backup compared=$comparedCount diffs=${diffs.size}")
        diffs.forEach(::println)
    }

    // ---------- helpers ----------

    private class LedgerHarness {
        val store = InMemoryLedgerStore()
        val txRunner = FakeDatabaseTransactionRunner(store)
        val accountRepo = FakeAccountRepository(store)
        val cashFlowRepo = FakeCashFlowRepository(store)
        val txRepo = FakeTransactionRepository(store)
        val lotRepo = FakeInventoryLotRepository(store)
        val matchRepo = FakeTradeLotMatchRepository(store)
        val dividendRepo = FakeDividendRepository(store)
        val splitRepo = FakeStockSplitRepository(store)
        val pledgeRepo = FakePledgeRepository(store)
        val creditLoanRepo = FakeCreditLoanRepository()
        val prefsRepo = FakeUserPreferencesRepository(AppPreferences(adjustCostWithDividendInventory = false))

        private val applySplit = ApplyStockSplitUseCase()
        private val calcCost = CalculateTradeCostUseCase()
        private val allocateDividend = AllocateDividendUseCase(applySplit)

        val executeTrade = ExecuteTradeUseCase(
            transactionRunner = txRunner,
            accountRepository = accountRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            tradeLotMatchRepository = matchRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            calculateTradeCostUseCase = calcCost,
            applyStockSplitUseCase = applySplit,
            pledgeRepository = pledgeRepo,
        )

        val calculateMetrics = CalculateAccountMetricsUseCase(
            accountRepository = accountRepo,
            cashFlowRepository = cashFlowRepo,
            transactionRepository = txRepo,
            inventoryLotRepository = lotRepo,
            dividendRepository = dividendRepo,
            stockSplitRepository = splitRepo,
            userPreferencesRepository = prefsRepo,
            applyStockSplitUseCase = applySplit,
            calculateTradeCostUseCase = calcCost,
            allocateDividendUseCase = allocateDividend,
            pledgeRepository = pledgeRepo,
            creditLoanRepository = creditLoanRepo,
        )

        suspend fun ledger(accountId: Long): HistoricalSnapshotBuilder.AccountLedger {
            val account = accountRepo.getAccountById(accountId)!!
            return HistoricalSnapshotBuilder.AccountLedger(
                account = account,
                transactions = txRepo.observeByAccount(accountId).first(),
                lots = lotRepo.getAllLots().filter { it.accountId == accountId },
                matches = matchRepo.observeAll().first().filter { it.accountId == accountId },
                cashFlows = cashFlowRepo.observeAll().first().filter { it.accountId == accountId },
                dividends = dividendRepo.observeByAccount(accountId).first(),
                pledgeLoans = pledgeRepo.getLoansByAccount(accountId),
                pledgeEvents = pledgeRepo.getAllEvents(),
                creditLoans = creditLoanRepo.getLoansByDepositAccount(accountId),
                creditPayments = creditLoanRepo.getAllPayments(),
            )
        }
    }

    private fun sampleMatch(
        lotId: Long,
        stockSymbol: String = "0050",
        matchedShares: String,
        openDate: LocalDate,
        closeDate: LocalDate,
    ) = TradeLotMatch(
        closeTxId = 99L,
        openTxId = 1L,
        lotId = lotId,
        accountId = 1L,
        stockSymbol = stockSymbol,
        stockName = "",
        matchedShares = BigDecimal(matchedShares),
        openDate = openDate,
        openUnitCost = BigDecimal("100"),
        closeDate = closeDate,
        closePrice = BigDecimal("100"),
        allocatedCostBasis = BigDecimal("10000"),
        allocatedNetProceeds = BigDecimal("10000"),
        allocatedFee = BigDecimal.ZERO,
        allocatedTax = BigDecimal.ZERO,
        realizedPnl = BigDecimal.ZERO,
    )

    private fun assertDecimal(expected: String, actual: BigDecimal) {
        assertEquals("expected $expected but was $actual", 0, BigDecimal(expected).compareTo(actual))
    }

    private fun assertDecimalSame(expected: BigDecimal, actual: BigDecimal, label: String) {
        assertEquals("$label: expected $expected but was $actual", 0, expected.compareTo(actual))
    }
}
