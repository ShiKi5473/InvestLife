package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.CashFlowEntity
import java.time.LocalDate

@Dao
interface CashFlowDao {
    @Query("SELECT * FROM cash_flows ORDER BY date ASC, id ASC")
    fun observeAll(): Flow<List<CashFlowEntity>>

    @Query("SELECT * FROM cash_flows ORDER BY date ASC, id ASC")
    suspend fun getAll(): List<CashFlowEntity>

    @Query("SELECT * FROM cash_flows WHERE accountId = :accountId ORDER BY date DESC, id DESC")
    fun observeByAccount(accountId: Long): Flow<List<CashFlowEntity>>

    @Query("SELECT * FROM cash_flows WHERE accountId = :accountId AND date <= :upToDate ORDER BY date ASC, id ASC")
    suspend fun getByAccountUpTo(accountId: Long, upToDate: LocalDate): List<CashFlowEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(cashFlow: CashFlowEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(cashFlows: List<CashFlowEntity>)

    @Query("UPDATE cash_flows SET groupId = :groupId WHERE id = :id")
    suspend fun updateGroupId(id: Long, groupId: Long)

    @Query("SELECT groupId FROM cash_flows WHERE id = :id LIMIT 1")
    suspend fun getGroupIdById(id: Long): Long?

    @Query("SELECT date FROM cash_flows WHERE id = :id LIMIT 1")
    suspend fun getDateById(id: Long): LocalDate?

    @Query("SELECT MIN(date) FROM cash_flows WHERE groupId = :groupId")
    suspend fun getEarliestDateByGroupId(groupId: Long): LocalDate?

    @Query("DELETE FROM cash_flows WHERE groupId = :groupId")
    suspend fun deleteByGroupId(groupId: Long)

    @Transaction
    suspend fun deleteGroupOf(id: Long) {
        val gid = getGroupIdById(id)
        if (gid != null) {
            deleteByGroupId(gid)
        } else {
            deleteById(id)
        }
    }

    @Query("DELETE FROM cash_flows WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM cash_flows")
    suspend fun deleteAll()
}
