package tw.com.investlife

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tw.com.investlife.data.history.DataStoreSnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotRebuildScheduler
import java.io.File
import java.time.LocalDate
import java.util.UUID

class SnapshotInvalidatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class RecordingScheduler : SnapshotRebuildScheduler {
        var debouncedCount = 0
        var immediateCount = 0

        override fun scheduleDebounced() {
            debouncedCount++
        }

        override fun scheduleImmediate(keepExisting: Boolean): UUID {
            immediateCount++
            return UUID(0L, immediateCount.toLong())
        }
    }

    @Test
    fun markDirty_mergesMinimumDateAndIncrementsGeneration() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(tempFolder.root, "dirty_merge.preferences_pb") },
            )
            val scheduler = RecordingScheduler()
            val invalidator = DataStoreSnapshotInvalidator(dataStore, scheduler)

            assertNull(invalidator.peek())

            invalidator.markDirty(LocalDate.of(2026, 11, 20))
            val first = invalidator.peek()!!
            assertEquals(LocalDate.of(2026, 11, 20), first.fromDate)
            assertEquals(1L, first.generation)
            assertEquals(1, scheduler.debouncedCount)

            // 較晚的日期不會覆蓋較早的日期，但 generation 仍遞增
            invalidator.markDirty(LocalDate.of(2026, 11, 25))
            val second = invalidator.peek()!!
            assertEquals(LocalDate.of(2026, 11, 20), second.fromDate)
            assertEquals(2L, second.generation)

            // 更早的日期會取代既有日期
            invalidator.markDirty(LocalDate.of(2026, 11, 10))
            val third = invalidator.peek()!!
            assertEquals(LocalDate.of(2026, 11, 10), third.fromDate)
            assertEquals(3L, third.generation)
            assertEquals(3, scheduler.debouncedCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun markMissing_doesNotRequireOverwritingActualSnapshots() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(tempFolder.root, "missing.preferences_pb") },
            )
            val invalidator = DataStoreSnapshotInvalidator(dataStore, RecordingScheduler())

            invalidator.markMissing(LocalDate.of(2026, 12, 1))
            val missingOnly = invalidator.peek()!!
            assertEquals(LocalDate.of(2026, 12, 1), missingOnly.fromDate)
            assertNull(missingOnly.overwriteFrom)

            invalidator.markDirty(LocalDate.of(2026, 12, 14))
            val both = invalidator.peek()!!
            assertEquals(LocalDate.of(2026, 12, 1), both.fromDate)
            assertEquals(LocalDate.of(2026, 12, 14), both.overwriteFrom)

            invalidator.clearIfUnchanged(both)
            assertNull(invalidator.peek())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun clearIfUnchanged_clearsOnlyWhenGenerationMatches_preservingConcurrentDirtyMark() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(tempFolder.root, "dirty_clear.preferences_pb") },
            )
            val scheduler = RecordingScheduler()
            val invalidator = DataStoreSnapshotInvalidator(dataStore, scheduler)

            invalidator.markDirty(LocalDate.of(2026, 11, 15))
            val mark1 = invalidator.peek()!!

            // 無併發寫入時，依 generation 比對後清除
            invalidator.clearIfUnchanged(mark1)
            assertNull(invalidator.peek())

            // 再次標記後開始重算
            invalidator.markDirty(LocalDate.of(2026, 11, 18))
            val mark2 = invalidator.peek()!!

            // 重算期間使用者又補登一筆更早的帳務異動
            invalidator.markDirty(LocalDate.of(2026, 11, 12))

            // 舊重算完成呼叫 clearIfUnchanged(mark2) -> 不可以清掉新標記
            invalidator.clearIfUnchanged(mark2)
            val remaining = invalidator.peek()
            assertNotNull(remaining)
            assertEquals(LocalDate.of(2026, 11, 12), remaining!!.fromDate)
            assertEquals(mark2.generation + 1L, remaining.generation)
        } finally {
            scope.cancel()
        }
    }
}
