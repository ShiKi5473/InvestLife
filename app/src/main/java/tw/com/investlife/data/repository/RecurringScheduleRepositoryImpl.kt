package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.RecurringScheduleDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringOccurrenceStatus
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.repository.RecurringScheduleRepository
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RecurringScheduleRepositoryImpl @Inject constructor(
    private val dao: RecurringScheduleDao,
) : RecurringScheduleRepository {
    override fun observeAllSchedules(): Flow<List<RecurringSchedule>> =
        dao.observeAllSchedules().map { list -> list.map { it.toDomain() } }

    override suspend fun getAllSchedules(): List<RecurringSchedule> =
        dao.getAllSchedules().map { it.toDomain() }

    override suspend fun getEnabledSchedules(): List<RecurringSchedule> =
        dao.getEnabledSchedules().map { it.toDomain() }

    override suspend fun getScheduleById(id: Long): RecurringSchedule? =
        dao.getScheduleById(id)?.toDomain()

    override suspend fun upsertSchedule(schedule: RecurringSchedule): Long {
        val rowId = dao.upsertSchedule(schedule.toEntity())
        return if (schedule.id > 0L) schedule.id else rowId
    }

    override suspend fun updateLastProcessedDate(scheduleId: Long, lastProcessedDate: LocalDate) =
        dao.updateLastProcessedDate(scheduleId, lastProcessedDate)

    override suspend fun deleteScheduleById(id: Long) =
        dao.deleteScheduleById(id)

    override fun observeAllOccurrences(): Flow<List<RecurringOccurrence>> =
        dao.observeAllOccurrences().map { list -> list.map { it.toDomain() } }

    override fun observePendingOccurrences(): Flow<List<RecurringOccurrence>> =
        dao.observePendingOccurrences().map { list -> list.map { it.toDomain() } }

    override suspend fun getAllOccurrences(): List<RecurringOccurrence> =
        dao.getAllOccurrences().map { it.toDomain() }

    override suspend fun getOccurrence(scheduleId: Long, dueDate: LocalDate): RecurringOccurrence? =
        dao.getOccurrence(scheduleId, dueDate)?.toDomain()

    override suspend fun getPendingOccurrencesForScheduleUpTo(
        scheduleId: Long,
        today: LocalDate,
    ): List<RecurringOccurrence> =
        dao.getPendingOccurrencesForScheduleUpTo(scheduleId, today).map { it.toDomain() }

    override suspend fun insertOccurrenceIgnore(occurrence: RecurringOccurrence): Boolean =
        dao.insertOccurrenceIgnore(occurrence.toEntity()) != -1L

    override suspend fun updateOccurrenceStatus(
        scheduleId: Long,
        dueDate: LocalDate,
        status: RecurringOccurrenceStatus,
        resultRefId: Long?,
    ) = dao.updateOccurrenceStatus(scheduleId, dueDate, status, resultRefId)

    override suspend fun skipPendingOccurrence(scheduleId: Long, dueDate: LocalDate) =
        dao.skipPendingOccurrence(scheduleId, dueDate)

    override suspend fun skipOccurrenceOfTrade(transactionId: Long) =
        dao.skipOccurrenceOfTrade(transactionId)
}
