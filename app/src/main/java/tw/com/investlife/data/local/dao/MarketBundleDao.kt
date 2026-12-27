package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.BundleFileStateEntity
import tw.com.investlife.data.local.entity.EtfSectorWeightEntity
import tw.com.investlife.data.local.entity.EtfTopHoldingEntity
import tw.com.investlife.data.local.entity.MarketHolidayEntity
import tw.com.investlife.data.local.entity.MarketMetadataEntity
import tw.com.investlife.data.local.entity.UserMetadataOverrideEntity

@Dao
interface MarketBundleDao {
    @Query("SELECT * FROM market_metadata ORDER BY symbol ASC")
    suspend fun getAllMetadata(): List<MarketMetadataEntity>

    @Query("SELECT COALESCE(MAX(updatedAtEpochMillis), 0) + COUNT(*) FROM market_metadata")
    fun observeMetadataRevision(): Flow<Long>

    @Query("SELECT * FROM user_metadata_override ORDER BY symbol ASC")
    fun observeUserOverrides(): Flow<List<UserMetadataOverrideEntity>>

    @Query("SELECT * FROM market_metadata WHERE symbol IN (:symbols)")
    suspend fun getMetadataBySymbols(symbols: List<String>): List<MarketMetadataEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMetadata(items: List<MarketMetadataEntity>)

    @Query("DELETE FROM market_metadata")
    suspend fun deleteAllMetadata()

    @Query("SELECT * FROM etf_sector_weights ORDER BY etfSymbol ASC, sector ASC")
    suspend fun getAllSectorWeights(): List<EtfSectorWeightEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSectorWeights(items: List<EtfSectorWeightEntity>)

    @Query("DELETE FROM etf_sector_weights")
    suspend fun deleteAllSectorWeights()

    @Query("SELECT * FROM etf_top_holdings ORDER BY etfSymbol ASC, holdingSymbol ASC")
    suspend fun getAllTopHoldings(): List<EtfTopHoldingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTopHoldings(items: List<EtfTopHoldingEntity>)

    @Query("DELETE FROM etf_top_holdings")
    suspend fun deleteAllTopHoldings()

    @Query("SELECT * FROM user_metadata_override ORDER BY symbol ASC")
    suspend fun getAllUserOverrides(): List<UserMetadataOverrideEntity>

    @Upsert
    suspend fun upsertUserOverride(item: UserMetadataOverrideEntity)

    @Upsert
    suspend fun upsertUserOverrides(items: List<UserMetadataOverrideEntity>)

    @Query("DELETE FROM user_metadata_override WHERE symbol = :symbol")
    suspend fun deleteUserOverride(symbol: String)

    @Query("DELETE FROM user_metadata_override")
    suspend fun deleteAllUserOverrides()

    @Query("SELECT * FROM market_holidays ORDER BY date ASC")
    suspend fun getAllHolidays(): List<MarketHolidayEntity>

    @Query("SELECT * FROM market_holidays ORDER BY date ASC")
    fun observeAllHolidays(): Flow<List<MarketHolidayEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHolidays(items: List<MarketHolidayEntity>)

    @Query("DELETE FROM market_holidays WHERE date BETWEEN :from AND :to")
    suspend fun deleteHolidaysBetween(from: LocalDate, to: LocalDate)

    @Query("DELETE FROM market_holidays")
    suspend fun deleteAllHolidays()

    @Query("SELECT * FROM bundle_file_state")
    suspend fun getAllFileStates(): List<BundleFileStateEntity>

    @Upsert
    suspend fun upsertFileState(item: BundleFileStateEntity)

    @Query("DELETE FROM bundle_file_state")
    suspend fun deleteAllFileStates()
}
