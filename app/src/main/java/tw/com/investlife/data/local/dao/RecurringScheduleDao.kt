package tw.com.investlife.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tw.com.investlife.data.local.entity.RecurringOccurrenceEntity
import tw.com.investlife.data.local.entity.RecurringScheduleEntity
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import java.time.LocalDate

@Dao
interface RecurringScheduleDao {
    @Query("SELECT * FROM recurring_schedules ORDER BY isEnabled DESC, id DESC")
    fun observeAllSchedules(): Flow<List<RecurringScheduleEntity>>

    @Query("SELECT * FROM recurring_schedules ORDER BY id ASC")
    suspend fun getAllSchedules(): List<RecurringScheduleEntity>

    @Query("SELECT * FROM recurring_schedules WHERE isEnabled = 1 ORDER BY id ASC")
    suspend fun getEnabledSchedules(): List<RecurringScheduleEntity>

    @Query("SELECT * FROM recurring_schedules WHERE id = :id LIMIT 1")
    suspend fun getScheduleById(id: Long): RecurringScheduleEntity?

    @Upsert
    suspend fun upsertSchedule(schedule: RecurringScheduleEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllSchedules(items: List<RecurringScheduleEntity>)

    @Query("UPDATE recurring_schedules SET lastProcessedDate = :lastProcessedDate WHERE id = :scheduleId")
    suspend fun updateLastProcessedDate(scheduleId: Long, lastProcessedDate: LocalDate)

    @Query("DELETE FROM recurring_schedules WHERE id = :id")
    suspend fun deleteScheduleById(id: Long)

    @Query("DELETE FROM recurring_schedules")
    suspend fun deleteAllSchedules()

    @Query("SELECT * FROM recurring_occurrences ORDER BY scheduledFor DESC, scheduleId ASC")
    fun observeAllOccurrences(): Flow<List<RecurringOccurrenceEntity>>

    @Query("SELECT * FROM recurring_occurrences WHERE status = 'PENDING' ORDER BY scheduledFor ASC, scheduleId ASC")
    fun observePendingOccurrences(): Flow<List<RecurringOccurrenceEntity>>

    @Query("SELECT * FROM recurring_occurrences ORDER BY scheduleId ASC, dueDate ASC")
    suspend fun getAllOccurrences(): List<RecurringOccurrenceEntity>

    @Query(
        "SELECT * FROM recurring_occurrences WHERE scheduleId = :scheduleId AND dueDate = :dueDate LIMIT 1",
    )
    suspend fun getOccurrence(scheduleId: Long, dueDate: LocalDate): RecurringOccurrenceEntity?

    @Query(
        "SELECT * FROM recurring_occurrences WHERE scheduleId = :scheduleId AND status = 'PENDING' AND scheduledFor <= :today ORDER BY dueDate ASC",
    )
    suspend fun getPendingOccurrencesForScheduleUpTo(
        scheduleId: Long,
        today: LocalDate,
    ): List<RecurringOccurrenceEntity>

    /** IGNORE 主鍵衝突，確保同時觸發時每期最多只產生一筆紀錄（回傳 -1L 表示已存在）。 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOccurrenceIgnore(occurrence: RecurringOccurrenceEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllOccurrences(items: List<RecurringOccurrenceEntity>)

    @Query(
        "UPDATE recurring_occurrences SET status = :status, resultRefId = :resultRefId WHERE scheduleId = :scheduleId AND dueDate = :dueDate",
    )
    suspend fun updateOccurrenceStatus(
        scheduleId: Long,
        dueDate: LocalDate,
        status: RecurringOccurrenceStatus,
        resultRefId: Long? = null,
    )

    @Query(
        "UPDATE recurring_occurrences SET status = 'SKIPPED' WHERE scheduleId = :scheduleId AND dueDate = :dueDate AND status = 'PENDING'",
    )
    suspend fun skipPendingOccurrence(scheduleId: Long, dueDate: LocalDate)

    /** resultRefId 對定期定額是交易編號，對信貸還款是還款紀錄編號，因此要限定排程類型。 */
    @Query(
        "UPDATE recurring_occurrences SET status = 'SKIPPED', resultRefId = NULL " +
            "WHERE status = 'DONE' AND resultRefId = :transactionId " +
            "AND scheduleId IN (SELECT id FROM recurring_schedules WHERE scheduleType = 'STOCK_DCA')",
    )
    suspend fun skipOccurrenceOfTrade(transactionId: Long)

    @Query("DELETE FROM recurring_occurrences")
    suspend fun deleteAllOccurrences()
}
