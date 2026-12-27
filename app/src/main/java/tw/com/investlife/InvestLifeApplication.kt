package tw.com.investlife

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import tw.com.investlife.data.ai.OnDeviceLlmLifecycleManager
import tw.com.investlife.data.backup.AutoImportStartupRunner
import tw.com.investlife.data.remote.TwseClosingSyncService
import tw.com.investlife.domain.repository.MarketBundleRepository
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotRebuildScheduler
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.RecurringScheduleProcessor
import tw.com.investlife.util.runSuspendCatching
import tw.com.investlife.worker.WorkScheduler
import javax.inject.Inject

/**
 * InvestLife 台股記帳 App 應用程式進入點
 * - 提供 HiltWorkerFactory 給 WorkManager 背景任務
 * - 啟動時檢查一次性外部備份檔並匯入、確保全市場股票目錄已快取
 * - 啟動每日 08:30 除權息通知與 14:30 收盤快照排程
 */
@HiltAndroidApp
class InvestLifeApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var workScheduler: WorkScheduler

    @Inject
    lateinit var autoImportStartupRunner: AutoImportStartupRunner

    @Inject
    lateinit var twseClosingSyncService: TwseClosingSyncService

    @Inject
    lateinit var snapshotInvalidator: SnapshotInvalidator

    @Inject
    lateinit var snapshotRebuildScheduler: SnapshotRebuildScheduler

    @Inject
    lateinit var userPreferencesRepository: UserPreferencesRepository

    @Inject
    lateinit var marketBundleRepository: MarketBundleRepository

    @Inject
    lateinit var recurringScheduleProcessor: RecurringScheduleProcessor

    @Inject
    lateinit var onDeviceLlmLifecycleManager: OnDeviceLlmLifecycleManager

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        onDeviceLlmLifecycleManager.registerWith(this)
        applicationScope.launch {
            if (autoImportStartupRunner.importPendingExternalBackupIfPresent()) {
                workScheduler.triggerImmediateClosingSync()
            }
            runSuspendCatching { recurringScheduleProcessor.processDue(isPostClose = false) }
            if (snapshotInvalidator.peek() != null) {
                snapshotRebuildScheduler.scheduleImmediate(keepExisting = true)
            }
            val calendar = runSuspendCatching { marketBundleRepository.loadTradingCalendar() }.getOrNull()
            if (calendar != null) {
                workScheduler.scheduleDailyTasks(ExistingWorkPolicy.KEEP, calendar)
            } else {
                workScheduler.scheduleDailyTasks(ExistingWorkPolicy.KEEP)
            }
            val prefs = runSuspendCatching { userPreferencesRepository.getSnapshot() }.getOrNull()
            if (prefs != null && prefs.staticBundleEnabled) {
                val lastSync = prefs.lastBundleSyncEpochMillis
                val isOverdue = lastSync == null ||
                    (System.currentTimeMillis() - lastSync) > BUNDLE_CATCHUP_INTERVAL_MS
                if (isOverdue) {
                    workScheduler.triggerImmediateStaticBundleSync()
                }
            }
            runSuspendCatching { twseClosingSyncService.refreshQuotesSmartly(force = false) }
        }
    }

    companion object {
        private const val BUNDLE_CATCHUP_INTERVAL_MS = 24L * 60 * 60 * 1000L
    }
}
