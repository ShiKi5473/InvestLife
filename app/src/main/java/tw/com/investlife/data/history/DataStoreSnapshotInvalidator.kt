package tw.com.investlife.data.history

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import kotlinx.coroutines.flow.first
import tw.com.investlife.domain.repository.DirtyMark
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotRebuildScheduler
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 以 DataStore 保存快照失效起點與世代計數器（不納入 JSON 備份）。
 * - `markDirty`／`markMissing` 在單一次 edit 內合併較早日期並遞增 generation，再排程 5 秒防抖重算。
 * - `clearIfUnchanged` 僅於 generation 未變動時清除日期，確保重算期間的新修改不會被清掉。
 */
@Singleton
class DataStoreSnapshotInvalidator @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val scheduler: SnapshotRebuildScheduler,
) : SnapshotInvalidator {

    override suspend fun markDirty(fromDate: LocalDate) = mergeEarliest(KEY_FROM_EPOCH_DAY, fromDate)

    override suspend fun markMissing(fromDate: LocalDate) = mergeEarliest(KEY_MISSING_FROM_EPOCH_DAY, fromDate)

    private suspend fun mergeEarliest(key: Preferences.Key<Long>, fromDate: LocalDate) {
        val targetEpochDay = fromDate.toEpochDay()
        dataStore.edit { prefs ->
            prefs[key] = minOf(prefs[key] ?: targetEpochDay, targetEpochDay)
            prefs[KEY_GENERATION] = (prefs[KEY_GENERATION] ?: 0L) + 1L
        }
        scheduler.scheduleDebounced()
    }

    override suspend fun peek(): DirtyMark? {
        val prefs = dataStore.data.first()
        val overwriteFrom = prefs[KEY_FROM_EPOCH_DAY]?.let(LocalDate::ofEpochDay)
        val missingFrom = prefs[KEY_MISSING_FROM_EPOCH_DAY]?.let(LocalDate::ofEpochDay)
        return DirtyMark(
            fromDate = listOfNotNull(overwriteFrom, missingFrom).minOrNull() ?: return null,
            generation = prefs[KEY_GENERATION] ?: 0L,
            overwriteFrom = overwriteFrom,
        )
    }

    override suspend fun clearIfUnchanged(mark: DirtyMark) {
        dataStore.edit { prefs ->
            val currentGeneration = prefs[KEY_GENERATION] ?: 0L
            if (currentGeneration == mark.generation) {
                prefs.remove(KEY_FROM_EPOCH_DAY)
                prefs.remove(KEY_MISSING_FROM_EPOCH_DAY)
            }
        }
    }

    companion object {
        val KEY_FROM_EPOCH_DAY = longPreferencesKey("snapshot_dirty_from_epoch_day")
        val KEY_MISSING_FROM_EPOCH_DAY = longPreferencesKey("snapshot_missing_from_epoch_day")
        val KEY_GENERATION = longPreferencesKey("snapshot_dirty_generation")
    }
}
