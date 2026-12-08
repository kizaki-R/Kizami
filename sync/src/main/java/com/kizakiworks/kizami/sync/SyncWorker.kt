package com.kizakiworks.kizami.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import com.kizakiworks.kizami.core.data.DataGraph

/**
 * 定期 / 一次性同步。失敗不 retry——下一個週期本來就會再跑一次,
 * 重試只會在對方限流時火上加油。
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val force = inputData.getBoolean(KEY_FORCE, false)
        SyncOrchestrator.from(applicationContext).syncAll(force = force)

        with(UsageNotifier(applicationContext)) {
            notifyThresholdsCrossed()
            notifyWindowResets()
        }
        SyncSideEffects.dispatch(applicationContext)

        return Result.success()
    }

    companion object {
        private const val KEY_FORCE = "force"

        fun forceInput(): Data = Data.Builder().putBoolean(KEY_FORCE, true).build()
    }
}

/** 每日清理:快照保 90 天,通知去重紀錄保 30 天。 */
class CleanupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val graph = DataGraph.get(applicationContext)
        graph.usage.prune()
        with(UsageNotifier(applicationContext)) {
            notifyBillingDue()
            pruneMarks()
        }
        return Result.success()
    }
}
