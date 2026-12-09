package com.kizakiworks.kizami.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.kizakiworks.kizami.core.datastore.SyncInterval
import java.util.concurrent.TimeUnit

/**
 * 排程。widget **不自己排**——跟 app 共用同一個 periodic work,
 * 不然兩套排程會互相打架,而且電量會加倍。
 */
object SyncScheduler {

    private const val PERIODIC_WORK = "gauge_periodic_sync"
    private const val ONE_SHOT_WORK = "gauge_manual_sync"
    private const val CLEANUP_WORK = "gauge_cleanup"

    /** WorkManager 的週期工作最短就是 15 分鐘;更短的間隔(5 分)只有常駐服務的迴圈做得到。 */
    private const val WORK_MIN_MINUTES = 15L

    fun schedule(context: Context, autoSync: Boolean, interval: SyncInterval, wifiOnly: Boolean) {
        val workManager = WorkManager.getInstance(context)

        if (!autoSync) {
            workManager.cancelUniqueWork(PERIODIC_WORK)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            // 電量過低時暫停自動同步,手動刷新仍然可用
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<SyncWorker>(
            maxOf(interval.minutes.toLong(), WORK_MIN_MINUTES),
            TimeUnit.MINUTES
        ).setConstraints(constraints).build()

        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )

        scheduleCleanup(workManager)
    }

    /** 下拉刷新 / widget 的 ↻:一次性、加急。 */
    fun syncNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInputData(SyncWorker.forceInput())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .build()

        WorkManager.getInstance(context)
            .enqueueUniqueWork(ONE_SHOT_WORK, ExistingWorkPolicy.KEEP, request)
    }

    private fun scheduleCleanup(workManager: WorkManager) {
        val request = PeriodicWorkRequestBuilder<CleanupWorker>(1, TimeUnit.DAYS).build()
        workManager.enqueueUniquePeriodicWork(
            CLEANUP_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}
