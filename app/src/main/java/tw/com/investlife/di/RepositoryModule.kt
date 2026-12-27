package tw.com.investlife.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import tw.com.investlife.data.history.DataStoreSnapshotInvalidator
import tw.com.investlife.data.input.FileFailedParseLogRepository
import tw.com.investlife.data.local.RoomTransactionRunner
import tw.com.investlife.data.repository.AccountRepositoryImpl
import tw.com.investlife.data.repository.CashFlowRepositoryImpl
import tw.com.investlife.data.repository.CreditLoanRepositoryImpl
import tw.com.investlife.data.repository.DailySnapshotRepositoryImpl
import tw.com.investlife.data.repository.DividendRepositoryImpl
import tw.com.investlife.data.repository.InventoryLotRepositoryImpl
import tw.com.investlife.data.repository.LedgerRepositoryImpl
import tw.com.investlife.data.repository.MarketBundleRepositoryImpl
import tw.com.investlife.data.repository.PledgeRepositoryImpl
import tw.com.investlife.data.repository.RecurringScheduleRepositoryImpl
import tw.com.investlife.data.repository.StockPriceHistoryRepositoryImpl
import tw.com.investlife.data.repository.StockQuoteRepositoryImpl
import tw.com.investlife.data.repository.StockSplitRepositoryImpl
import tw.com.investlife.data.repository.TradeLotMatchRepositoryImpl
import tw.com.investlife.data.repository.TransactionRepositoryImpl
import tw.com.investlife.data.repository.UserPreferencesRepositoryImpl
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.CashFlowRepository
import tw.com.investlife.domain.repository.CreditLoanRepository
import tw.com.investlife.domain.repository.DailySnapshotRepository
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.DividendRepository
import tw.com.investlife.domain.repository.FailedParseLogRepository
import tw.com.investlife.domain.repository.InventoryLotRepository
import tw.com.investlife.domain.repository.LedgerRepository
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.PledgeRiskNotificationDispatcher
import tw.com.investlife.domain.repository.RecurringNotificationDispatcher
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotRebuildScheduler
import tw.com.investlife.domain.repository.StockPriceHistoryRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.repository.TradeLotMatchRepository
import tw.com.investlife.domain.repository.TransactionRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.worker.PledgeRiskNotifier
import tw.com.investlife.worker.RecurringNotifier
import tw.com.investlife.worker.WorkManagerSnapshotRebuildScheduler
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindUserPreferencesRepository(
        impl: UserPreferencesRepositoryImpl,
    ): UserPreferencesRepository

    @Binds
    @Singleton
    abstract fun bindLedgerRepository(
        impl: LedgerRepositoryImpl,
    ): LedgerRepository

    @Binds
    @Singleton
    abstract fun bindAccountRepository(
        impl: AccountRepositoryImpl,
    ): AccountRepository

    @Binds
    @Singleton
    abstract fun bindCashFlowRepository(
        impl: CashFlowRepositoryImpl,
    ): CashFlowRepository

    @Binds
    @Singleton
    abstract fun bindTransactionRepository(
        impl: TransactionRepositoryImpl,
    ): TransactionRepository

    @Binds
    @Singleton
    abstract fun bindInventoryLotRepository(
        impl: InventoryLotRepositoryImpl,
    ): InventoryLotRepository

    @Binds
    @Singleton
    abstract fun bindTradeLotMatchRepository(
        impl: TradeLotMatchRepositoryImpl,
    ): TradeLotMatchRepository

    @Binds
    @Singleton
    abstract fun bindDividendRepository(
        impl: DividendRepositoryImpl,
    ): DividendRepository

    @Binds
    @Singleton
    abstract fun bindStockSplitRepository(
        impl: StockSplitRepositoryImpl,
    ): StockSplitRepository

    @Binds
    @Singleton
    abstract fun bindDailySnapshotRepository(
        impl: DailySnapshotRepositoryImpl,
    ): DailySnapshotRepository

    @Binds
    @Singleton
    abstract fun bindStockQuoteRepository(
        impl: StockQuoteRepositoryImpl,
    ): StockQuoteRepository

    @Binds
    @Singleton
    abstract fun bindPledgeRepository(
        impl: PledgeRepositoryImpl,
    ): PledgeRepository

    @Binds
    @Singleton
    abstract fun bindCreditLoanRepository(
        impl: CreditLoanRepositoryImpl,
    ): CreditLoanRepository

    @Binds
    @Singleton
    abstract fun bindRecurringScheduleRepository(
        impl: RecurringScheduleRepositoryImpl,
    ): RecurringScheduleRepository

    @Binds
    @Singleton
    abstract fun bindRecurringNotificationDispatcher(
        impl: RecurringNotifier,
    ): RecurringNotificationDispatcher

    @Binds
    @Singleton
    abstract fun bindPledgeRiskNotificationDispatcher(
        impl: PledgeRiskNotifier,
    ): PledgeRiskNotificationDispatcher

    @Binds
    @Singleton
    abstract fun bindStockPriceHistoryRepository(
        impl: StockPriceHistoryRepositoryImpl,
    ): StockPriceHistoryRepository

    @Binds
    @Singleton
    abstract fun bindMarketBundleRepository(
        impl: MarketBundleRepositoryImpl,
    ): MarketBundleRepository

    @Binds
    @Singleton
    abstract fun bindDatabaseTransactionRunner(
        impl: RoomTransactionRunner,
    ): DatabaseTransactionRunner

    @Binds
    @Singleton
    abstract fun bindSnapshotInvalidator(
        impl: DataStoreSnapshotInvalidator,
    ): SnapshotInvalidator

    @Binds
    @Singleton
    abstract fun bindSnapshotRebuildScheduler(
        impl: WorkManagerSnapshotRebuildScheduler,
    ): SnapshotRebuildScheduler

    @Binds
    @Singleton
    abstract fun bindFailedParseLogRepository(
        impl: FileFailedParseLogRepository,
    ): FailedParseLogRepository
}
