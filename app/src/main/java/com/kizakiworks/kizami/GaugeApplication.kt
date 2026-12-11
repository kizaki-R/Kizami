package com.kizakiworks.kizami

import android.app.Application
import android.content.Context
import com.kizakiworks.kizami.connector.api.ConnectorRegistry
import com.kizakiworks.kizami.connector.claude.ClaudeConnector
import com.kizakiworks.kizami.connector.codex.CodexConnector
import com.kizakiworks.kizami.connector.gemini.GeminiOAuthConnector
import com.kizakiworks.kizami.connector.grok.GrokConnector
import com.kizakiworks.kizami.connector.manual.ManualConnector
import com.kizakiworks.kizami.connector.manual.ManualUsageSource
import com.kizakiworks.kizami.connector.opencodego.OpenCodeGoConnector
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.datastore.AppLanguageStore
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.oauth.OAuthProviders
import com.kizakiworks.kizami.sync.SyncScheduler
import com.kizakiworks.kizami.sync.SyncSideEffects
import com.kizakiworks.kizami.sync.UsageMonitorService
import com.kizakiworks.kizami.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 組裝點。這是**唯一**認識所有具體 connector 的地方——
 * feature 與 sync 都只透過 [ConnectorRegistry] 取用,所以拔掉任何一家
 * 都只需要動這個檔案。
 */
class GaugeApplication : Application() {

    /** 套用 app 內選的語言:通知、widget 設定頁、服務裡取字串都靠這一層。 */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguageStore.wrap(base))
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()

        val graph = DataGraph.get(this)

        // 手動 connector 的資料來源接到 repository,connector 模組本身不認識 Room
        val manualSource = ManualUsageSource { provider -> graph.usage.latestManualSnapshots(provider) }

        ConnectorRegistry.install(
            ConnectorRegistry(
                automatic = listOf(
                    // Claude / Grok / Codex 走各自官方 CLI 的公開 OAuth client,Bearer 打用量端點;
                    // refresh token 自動續,session 不會幾週就失效
                    ClaudeConnector(oauthConfig = OAuthProviders.CLAUDE),
                    GrokConnector(oauthConfig = OAuthProviders.GROK),
                    CodexConnector(oauthConfig = OAuthProviders.CODEX),
                    // OpenCode Go 沒有 OAuth,官方文件的用量端點用 API key(使用者貼上)
                    OpenCodeGoConnector(),
                    // Gemini 走 Google Antigravity 的 OAuth client + Bearer 打 Cloud Code。
                    GeminiOAuthConnector(oauthConfig = OAuthProviders.GEMINI)
                    // 條款不允許的家在這裡濾掉:沒有自動 connector,同步與 token 續期都不會發生
                ).filterNot { ProviderCatalog.isPolicyBlocked(it.providerId) },
                // 每一家都要有手動路徑,包括有自動管道的那些——端點掛掉時才有退路
                manual = ProviderId.entries.map { ManualConnector(it, manualSource) }
            )
        )

        // 同步完成後順手重繪 widget。依賴方向是 widget → sync,所以用登記制掛進去
        SyncSideEffects.register { context -> WidgetUpdater.updateAll(context) }

        // 每個要顯示的 provider 都補上預設月費,儀表板的總額不必等人打開費用頁才有數字
        scope.launch {
            graph.settings.settings
                .map { it.visibleProviders }
                .distinctUntilChanged()
                .collect { graph.subscriptions.ensureDefaults(it) }
        }

        scope.launch {
            val settings = graph.settings.current()
            SyncScheduler.schedule(this@GaugeApplication, settings.autoSync, settings.syncInterval, settings.wifiOnly)
            // 已經連過線且沒關開關,就把常駐前景服務拉起來——背景同步靠它才穩定
            // (WorkManager 仍排著當退路,兩者靠 minPollInterval 不會重複打端點)。
            // 還沒設定過的空 app 不起服務,免得一裝好就彈常駐通知
            if (settings.runsMonitorService) {
                UsageMonitorService.start(this@GaugeApplication)
            }
        }
    }
}
