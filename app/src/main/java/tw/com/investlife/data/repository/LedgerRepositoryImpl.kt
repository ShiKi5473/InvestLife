package tw.com.investlife.data.repository

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.InvestLifeDatabase
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.domain.model.Ledger
import tw.com.investlife.domain.repository.LedgerRepository
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LedgerRepositoryImpl @Inject constructor(
    private val database: InvestLifeDatabase,
) : LedgerRepository {
    private val dao = database.ledgerDao()

    override fun observe(): Flow<Ledger> =
        database.invalidationTracker.createFlow(*TABLES)
            .conflate()
            .map { database.useReaderConnection { connection -> connection.deferredTransaction { read() } } }

    private fun read() = Ledger(
        accounts = dao.getAccounts().map { it.toDomain() },
        cashFlows = dao.getCashFlows().map { it.toDomain() },
        transactions = dao.getTransactions().map { it.toDomain() },
        openLots = dao.getInventoryLots().map { it.toDomain() }.filter { it.remainingShares > BigDecimal.ZERO },
        matches = dao.getMatches().map { it.toDomain() },
        dividends = dao.getDividends().map { it.toDomain() },
        splits = dao.getSplits().map { it.toDomain() },
        pledgeLoans = dao.getPledgeLoans().map { it.toDomain() },
        pledgeCollaterals = dao.getPledgeCollaterals().map { it.toDomain() },
        pledgeEvents = dao.getPledgeEvents().map { it.toDomain() },
        creditLoans = dao.getCreditLoans().map { it.toDomain() },
        creditRateTiers = dao.getCreditRateTiers().map { it.toDomain() },
        creditPayments = dao.getCreditPayments().map { it.toDomain() },
        recurringSchedules = dao.getRecurringSchedules().map { it.toDomain() },
        pendingOccurrences = dao.getPendingOccurrences().map { it.toDomain() },
    )

    internal companion object {
        /** 必須包含 [read] 讀取的每一張表，漏掉時該表變動後畫面不會更新 */
        val TABLES = arrayOf(
            "accounts", "cash_flows", "transactions", "inventory_lots", "trade_lot_matches", "dividends", "stock_splits",
            "pledge_loans", "pledge_collaterals", "pledge_loan_events",
            "credit_loans", "credit_loan_rate_tiers", "credit_loan_payments",
            "recurring_schedules", "recurring_occurrences",
        )
    }
}
