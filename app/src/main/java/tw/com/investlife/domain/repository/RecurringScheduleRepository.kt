package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringSchedule
import java.time.LocalDate

interface RecurringScheduleRepository {
    fun observeAllSchedules(): Flow<List<RecurringSchedule>>
    suspend fun getAllSchedules(): List<RecurringSchedule>
    suspend fun getEnabledSchedules(): List<RecurringSchedule>
    suspend fun getScheduleById(id: Long): RecurringSchedule?
    suspend fun upsertSchedule(schedule: RecurringSchedule): Long
    suspend fun updateLastProcessedDate(scheduleId: Long, lastProcessedDate: LocalDate)
    suspend fun deleteScheduleById(id: Long)

    fun observeAllOccurrences(): Flow<List<RecurringOccurrence>>
    fun observePendingOccurrences(): Flow<List<RecurringOccurrence>>
    suspend fun getAllOccurrences(): List<RecurringOccurrence>
    suspend fun getOccurrence(scheduleId: Long, dueDate: LocalDate): RecurringOccurrence?
    suspend fun getPendingOccurrencesForScheduleUpTo(
        scheduleId: Long,
        today: LocalDate,
    ): List<RecurringOccurrence>

    /** 新增當期紀錄；若該 `(scheduleId, dueDate)` 已存在則忽略並回傳 false。 */
    suspend fun insertOccurrenceIgnore(occurrence: RecurringOccurrence): Boolean
    suspend fun updateOccurrenceStatus(
        scheduleId: Long,
        dueDate: LocalDate,
        status: RecurringOccurrenceStatus,
        resultRefId: Long? = null,
    )

    /** 略過仍待確認的一期；已記帳或已略過者不變。 */
    suspend fun skipPendingOccurrence(scheduleId: Long, dueDate: LocalDate)

    /** 刪除定期定額產生的交易時，將該期改為略過；不是定期定額產生的交易則沒有作用。 */
    suspend fun skipOccurrenceOfTrade(transactionId: Long)
}

object NoOpRecurringScheduleRepository : RecurringScheduleRepository {
    override fun observeAllSchedules(): Flow<List<RecurringSchedule>> = flowOf(emptyList())
    override suspend fun getAllSchedules(): List<RecurringSchedule> = emptyList()
    override suspend fun getEnabledSchedules(): List<RecurringSchedule> = emptyList()
    override suspend fun getScheduleById(id: Long): RecurringSchedule? = null
    override suspend fun upsertSchedule(schedule: RecurringSchedule): Long = 0L
    override suspend fun updateLastProcessedDate(scheduleId: Long, lastProcessedDate: LocalDate) = Unit
    override suspend fun deleteScheduleById(id: Long) = Unit

    override fun observeAllOccurrences(): Flow<List<RecurringOccurrence>> = flowOf(emptyList())
    override fun observePendingOccurrences(): Flow<List<RecurringOccurrence>> = flowOf(emptyList())
    override suspend fun getAllOccurrences(): List<RecurringOccurrence> = emptyList()
    override suspend fun getOccurrence(scheduleId: Long, dueDate: LocalDate): RecurringOccurrence? = null
    override suspend fun getPendingOccurrencesForScheduleUpTo(
        scheduleId: Long,
        today: LocalDate,
    ): List<RecurringOccurrence> = emptyList()
    override suspend fun insertOccurrenceIgnore(occurrence: RecurringOccurrence): Boolean = false
    override suspend fun updateOccurrenceStatus(
        scheduleId: Long,
        dueDate: LocalDate,
        status: RecurringOccurrenceStatus,
        resultRefId: Long?,
    ) = Unit
    override suspend fun skipPendingOccurrence(scheduleId: Long, dueDate: LocalDate) = Unit
    override suspend fun skipOccurrenceOfTrade(transactionId: Long) = Unit
}
