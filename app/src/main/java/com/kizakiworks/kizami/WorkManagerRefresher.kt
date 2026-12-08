package com.kizakiworks.kizami

import android.content.Context
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.data.UsageRefresher
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.sync.SyncOrchestrator
import com.kizakiworks.kizami.sync.SyncSideEffects
import com.kizakiworks.kizami.sync.UsageMonitorService
import com.kizakiworks.kizami.sync.UsageNotifier

/**
 * feature 層要的「更新一下」實作。
 *
 * 下拉刷新走的是**直接呼叫 orchestrator**而不是排 work:使用者在等,
 * 多一層 WorkManager 排程只會讓轉圈圈轉得更久。背景同步才走 WorkManager。
 */
class WorkManagerRefresher(private val context: Context) : UsageRefresher {

    // 用 from() 而不是自己 new:那裡會接上無畫面 WebView 的退路。
    // 之前漏了這條,下拉刷新遇到 Grok(gRPC-Web 只能從頁面內打)就註定失敗
    private val orchestrator by lazy { SyncOrchestrator.from(context) }

    override suspend fun refreshAll(): Boolean {
        val report = orchestrator.syncAll(force = true)
        afterSync()
        return report.succeeded > 0
    }

    override suspend fun refresh(provider: ProviderId): Boolean {
        val outcome = orchestrator.syncProvider(provider)
        afterSync()
        return outcome is SyncOrchestrator.Outcome.Updated
    }

    /** 連上線後把常駐服務拉起來——沒關開關才起,不然一個 stopSelf 又白閃一次通知。 */
    override suspend fun ensureBackgroundMonitor() {
        val settings = DataGraph.get(context).settings.current()
        if (settings.onboarded && settings.keepAliveService) {
            UsageMonitorService.start(context)
        }
    }

    private suspend fun afterSync() {
        runCatching {
            with(UsageNotifier(context)) {
                notifyThresholdsCrossed()
                notifyWindowResets()
            }
        }
        SyncSideEffects.dispatch(context)
    }
}
