package tw.com.investlife.di

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import tw.com.investlife.data.local.DatabaseCorruptionHandler
import tw.com.investlife.data.local.InvestLifeDatabase
import tw.com.investlife.data.local.dao.AccountDao
import tw.com.investlife.data.local.dao.CashFlowDao
import tw.com.investlife.data.local.dao.CreditLoanDao
import tw.com.investlife.data.local.dao.DailySnapshotDao
import tw.com.investlife.data.local.dao.DividendDao
import tw.com.investlife.data.local.dao.InventoryLotDao
import tw.com.investlife.data.local.dao.MarketBundleDao
import tw.com.investlife.data.local.dao.PledgeDao
import tw.com.investlife.data.local.dao.RecurringScheduleDao
import tw.com.investlife.data.local.dao.StockPriceHistoryDao
import tw.com.investlife.data.local.dao.StockQuoteCacheDao
import tw.com.investlife.data.local.dao.StockSplitDao
import tw.com.investlife.data.local.dao.TradeLotMatchDao
import tw.com.investlife.data.local.dao.TransactionDao
import tw.com.investlife.data.local.migration.Migrations
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideInvestLifeDatabase(
        @ApplicationContext context: Context,
    ): InvestLifeDatabase = Room.databaseBuilder(
        context,
        InvestLifeDatabase::class.java,
        "invest_life.db",
    )
        .openHelperFactory(DatabaseCorruptionHandler.openHelperFactory(context))
        .addMigrations(
            Migrations.MIGRATION_2_3,
            Migrations.MIGRATION_3_4,
            Migrations.MIGRATION_4_5,
            Migrations.MIGRATION_5_6,
            Migrations.MIGRATION_6_7,
            Migrations.MIGRATION_7_8,
            Migrations.MIGRATION_8_9,
            Migrations.MIGRATION_9_10,
            Migrations.MIGRATION_10_11,
        )
        .build()

    @Provides
    fun provideAccountDao(database: InvestLifeDatabase): AccountDao = database.accountDao()

    @Provides
    fun provideCashFlowDao(database: InvestLifeDatabase): CashFlowDao = database.cashFlowDao()

    @Provides
    fun provideTransactionDao(database: InvestLifeDatabase): TransactionDao = database.transactionDao()

    @Provides
    fun provideInventoryLotDao(database: InvestLifeDatabase): InventoryLotDao =
        database.inventoryLotDao()

    @Provides
    fun provideTradeLotMatchDao(database: InvestLifeDatabase): TradeLotMatchDao =
        database.tradeLotMatchDao()

    @Provides
    fun provideDividendDao(database: InvestLifeDatabase): DividendDao = database.dividendDao()

    @Provides
    fun provideStockSplitDao(database: InvestLifeDatabase): StockSplitDao = database.stockSplitDao()

    @Provides
    fun provideDailySnapshotDao(database: InvestLifeDatabase): DailySnapshotDao =
        database.dailySnapshotDao()

    @Provides
    fun provideStockQuoteCacheDao(database: InvestLifeDatabase): StockQuoteCacheDao =
        database.stockQuoteCacheDao()

    @Provides
    fun providePledgeDao(database: InvestLifeDatabase): PledgeDao = database.pledgeDao()

    @Provides
    fun provideStockPriceHistoryDao(database: InvestLifeDatabase): StockPriceHistoryDao =
        database.stockPriceHistoryDao()

    @Provides
    fun provideMarketBundleDao(database: InvestLifeDatabase): MarketBundleDao =
        database.marketBundleDao()

    @Provides
    fun provideCreditLoanDao(database: InvestLifeDatabase): CreditLoanDao =
        database.creditLoanDao()

    @Provides
    fun provideRecurringScheduleDao(database: InvestLifeDatabase): RecurringScheduleDao =
        database.recurringScheduleDao()
}
