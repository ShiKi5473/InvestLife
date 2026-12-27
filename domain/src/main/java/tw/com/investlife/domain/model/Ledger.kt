package tw.com.investlife.domain.model

/** 同一時間點的完整帳本 */
data class Ledger(
    val accounts: List<Account> = emptyList(),
    val cashFlows: List<CashFlow> = emptyList(),
    val transactions: List<Transaction> = emptyList(),
    /** 還有剩餘股數的批次 */
    val openLots: List<InventoryLot> = emptyList(),
    val matches: List<TradeLotMatch> = emptyList(),
    val dividends: List<Dividend> = emptyList(),
    val splits: List<StockSplit> = emptyList(),
    val pledgeLoans: List<PledgeLoan> = emptyList(),
    val pledgeCollaterals: List<PledgeCollateral> = emptyList(),
    val pledgeEvents: List<PledgeLoanEvent> = emptyList(),
    val creditLoans: List<CreditLoan> = emptyList(),
    val creditRateTiers: List<CreditLoanRateTier> = emptyList(),
    val creditPayments: List<CreditLoanPayment> = emptyList(),
    val recurringSchedules: List<RecurringSchedule> = emptyList(),
    val pendingOccurrences: List<RecurringOccurrence> = emptyList(),
) {
    /**
     * 只留下 [accountId] 的帳戶、交易、批次、配息、資金異動與質押借款。
     * 其他資料維持全部：擔保品可以借給別的帳戶使用，還款與排程則要依借款或排程挑選。
     */
    fun ofAccount(accountId: Long): Ledger = copy(
        accounts = accounts.filter { it.id == accountId },
        cashFlows = cashFlows.filter { it.accountId == accountId }.asReversed(),
        transactions = transactions.filter { it.accountId == accountId },
        openLots = openLots.filter { it.accountId == accountId }
            .sortedWith(compareBy({ it.customSortOrder }, { it.buyDate }, { it.id })),
        matches = matches.filter { it.accountId == accountId },
        dividends = dividends.filter { it.accountId == accountId },
        pledgeLoans = pledgeLoans.filter { it.accountId == accountId },
    )
}
