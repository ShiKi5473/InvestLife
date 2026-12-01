package tw.com.investlife.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import tw.com.investlife.data.local.converter.RoomConverters
import tw.com.investlife.data.local.dao.AccountDao
import tw.com.investlife.data.local.dao.CashFlowDao
import tw.com.investlife.data.local.dao.DailySnapshotDao
import tw.com.investlife.data.local.dao.DividendDao
import tw.com.investlife.data.local.dao.InventoryLotDao
import tw.com.investlife.data.local.dao.PledgeDao
import tw.com.investlife.data.local.dao.StockPriceHistoryDao
import tw.com.investlife.data.local.dao.StockQuoteCacheDao
import tw.com.investlife.data.local.dao.StockSplitDao
import tw.com.investlife.data.local.dao.TradeLotMatchDao
import tw.com.investlife.data.local.dao.TransactionDao
import tw.com.investlife.data.local.entity.AccountEntity
import tw.com.investlife.data.local.entity.CashFlowEntity
import tw.com.investlife.data.local.entity.DailySnapshotEntity
import tw.com.investlife.data.local.entity.DividendEntity
import tw.com.investlife.data.local.entity.InventoryLotEntity
import tw.com.investlife.data.local.entity.PledgeCollateralEntity
import tw.com.investlife.data.local.entity.PledgeLoanEntity
import tw.com.investlife.data.local.entity.PledgeLoanEventEntity
import tw.com.investlife.data.local.entity.PriceHistoryFetchLogEntity
import tw.com.investlife.data.local.entity.StockPriceHistoryEntity
import tw.com.investlife.data.local.entity.StockQuoteCacheEntity
import tw.com.investlife.data.local.entity.StockSplitEntity
import tw.com.investlife.data.local.entity.TradeLotMatchEntity
import tw.com.investlife.data.local.entity.TransactionEntity

@Database(
    entities = [
        AccountEntity::class,
        CashFlowEntity::class,
        TransactionEntity::class,
        InventoryLotEntity::class,
        TradeLotMatchEntity::class,
        DividendEntity::class,
        StockSplitEntity::class,
        DailySnapshotEntity::class,
        StockQuoteCacheEntity::class,
        PledgeLoanEntity::class,
        PledgeCollateralEntity::class,
        PledgeLoanEventEntity::class,
        StockPriceHistoryEntity::class,
        PriceHistoryFetchLogEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
@TypeConverters(RoomConverters::class)
abstract class InvestLifeDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun cashFlowDao(): CashFlowDao
    abstract fun transactionDao(): TransactionDao
    abstract fun inventoryLotDao(): InventoryLotDao
    abstract fun tradeLotMatchDao(): TradeLotMatchDao
    abstract fun dividendDao(): DividendDao
    abstract fun stockSplitDao(): StockSplitDao
    abstract fun dailySnapshotDao(): DailySnapshotDao
    abstract fun stockQuoteCacheDao(): StockQuoteCacheDao
    abstract fun pledgeDao(): PledgeDao
    abstract fun stockPriceHistoryDao(): StockPriceHistoryDao
}
