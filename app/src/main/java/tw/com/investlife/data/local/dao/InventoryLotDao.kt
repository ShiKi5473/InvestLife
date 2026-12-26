package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.InventoryLotEntity
import java.time.LocalDate

@Dao
interface InventoryLotDao {
    @Query("SELECT * FROM inventory_lots ORDER BY buyDate ASC, customSortOrder ASC, id ASC")
    fun observeAll(): Flow<List<InventoryLotEntity>>

    @Query("SELECT * FROM inventory_lots ORDER BY buyDate ASC, customSortOrder ASC, id ASC")
    suspend fun getAll(): List<InventoryLotEntity>

    @Query("SELECT * FROM inventory_lots WHERE accountId = :accountId ORDER BY customSortOrder ASC, buyDate ASC, id ASC")
    fun observeByAccount(accountId: Long): Flow<List<InventoryLotEntity>>

    @Query("SELECT * FROM inventory_lots WHERE accountId = :accountId AND buyDate <= :upToDate ORDER BY customSortOrder ASC, buyDate ASC, id ASC")
    suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<InventoryLotEntity>

    @Query("SELECT * FROM inventory_lots WHERE accountId = :accountId AND UPPER(TRIM(stockSymbol)) = UPPER(TRIM(:stockSymbol)) ORDER BY buyDate ASC, customSortOrder ASC, id ASC")
    suspend fun getByAccountAndSymbol(accountId: Long, stockSymbol: String): List<InventoryLotEntity>

    @Query("SELECT * FROM inventory_lots WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<InventoryLotEntity>

    @Query("SELECT * FROM inventory_lots WHERE buyTxId = :buyTxId LIMIT 1")
    suspend fun getByBuyTxId(buyTxId: Long): InventoryLotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(lot: InventoryLotEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(lots: List<InventoryLotEntity>)

    @Update
    suspend fun updateAll(lots: List<InventoryLotEntity>)

    @Query("UPDATE inventory_lots SET customSortOrder = :sortOrder WHERE accountId = :accountId AND stockSymbol = :stockSymbol")
    suspend fun updateSortOrderForSymbol(accountId: Long, stockSymbol: String, sortOrder: Int)

    @Query("DELETE FROM inventory_lots WHERE buyTxId = :buyTxId")
    suspend fun deleteByBuyTxId(buyTxId: Long)

    @Query("DELETE FROM inventory_lots")
    suspend fun deleteAll()
}
