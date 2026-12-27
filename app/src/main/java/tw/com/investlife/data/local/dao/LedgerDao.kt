package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import tw.com.investlife.data.local.entity.AccountEntity
import tw.com.investlife.data.local.entity.CashFlowEntity
import tw.com.investlife.data.local.entity.CreditLoanEntity
import tw.com.investlife.data.local.entity.CreditLoanPaymentEntity
import tw.com.investlife.data.local.entity.CreditLoanRateTierEntity
import tw.com.investlife.data.local.entity.DividendEntity
import tw.com.investlife.data.local.entity.InventoryLotEntity
import tw.com.investlife.data.local.entity.PledgeCollateralEntity
import tw.com.investlife.data.local.entity.PledgeLoanEntity
import tw.com.investlife.data.local.entity.PledgeLoanEventEntity
import tw.com.investlife.data.local.entity.RecurringOccurrenceEntity
import tw.com.investlife.data.local.entity.RecurringScheduleEntity
import tw.com.investlife.data.local.entity.StockSplitEntity
import tw.com.investlife.data.local.entity.TradeLotMatchEntity
import tw.com.investlife.data.local.entity.TransactionEntity

/** 供 LedgerRepositoryImpl 在同一個唯讀交易內依序讀取；suspend 函式會換執行緒而離開交易，所以這裡不用。 */
@Dao
interface LedgerDao {
    @Query("SELECT * FROM accounts ORDER BY sortOrder ASC, id ASC")
    fun getAccounts(): List<AccountEntity>

    @Query("SELECT * FROM cash_flows ORDER BY date ASC, id ASC")
    fun getCashFlows(): List<CashFlowEntity>

    @Query("SELECT * FROM transactions ORDER BY date DESC, id DESC")
    fun getTransactions(): List<TransactionEntity>

    @Query("SELECT * FROM inventory_lots ORDER BY buyDate ASC, customSortOrder ASC, id ASC")
    fun getInventoryLots(): List<InventoryLotEntity>

    @Query("SELECT * FROM trade_lot_matches ORDER BY closeDate DESC, id DESC")
    fun getMatches(): List<TradeLotMatchEntity>

    @Query("SELECT * FROM dividends ORDER BY payDate DESC, id DESC")
    fun getDividends(): List<DividendEntity>

    @Query("SELECT * FROM stock_splits ORDER BY effectiveDate ASC, id ASC")
    fun getSplits(): List<StockSplitEntity>

    @Query("SELECT * FROM pledge_loans ORDER BY startDate DESC, id DESC")
    fun getPledgeLoans(): List<PledgeLoanEntity>

    @Query("SELECT * FROM pledge_collaterals ORDER BY pledgedDate DESC, id DESC")
    fun getPledgeCollaterals(): List<PledgeCollateralEntity>

    @Query("SELECT * FROM pledge_loan_events ORDER BY date DESC, id DESC")
    fun getPledgeEvents(): List<PledgeLoanEventEntity>

    @Query("SELECT * FROM credit_loans ORDER BY startDate DESC, id DESC")
    fun getCreditLoans(): List<CreditLoanEntity>

    @Query("SELECT * FROM credit_loan_rate_tiers ORDER BY loanId ASC, fromPeriod ASC")
    fun getCreditRateTiers(): List<CreditLoanRateTierEntity>

    @Query("SELECT * FROM credit_loan_payments ORDER BY paidDate DESC, id DESC")
    fun getCreditPayments(): List<CreditLoanPaymentEntity>

    @Query("SELECT * FROM recurring_schedules ORDER BY isEnabled DESC, id DESC")
    fun getRecurringSchedules(): List<RecurringScheduleEntity>

    @Query("SELECT * FROM recurring_occurrences WHERE status = 'PENDING' ORDER BY scheduledFor ASC, scheduleId ASC")
    fun getPendingOccurrences(): List<RecurringOccurrenceEntity>
}
