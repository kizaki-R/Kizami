package com.kizakiworks.kizami

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.lifecycleScope
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.datastore.AppLanguage
import com.kizakiworks.kizami.core.datastore.AppLanguageStore
import com.kizakiworks.kizami.core.datastore.GaugeSettings
import com.kizakiworks.kizami.core.datastore.ThemeMode
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.ui.FirstRunTour
import com.kizakiworks.kizami.ui.GaugeApp
import com.kizakiworks.kizami.ui.PermissionGuard
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    /** 套用 app 內選的語言:通知、widget 設定頁、服務裡取字串都靠這一層。 */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguageStore.wrap(base))
    }

    /**
     * 目前生效的語言。是 Compose state:切換時只有讀字串的地方重組、文字原地換掉,
     * 不重建 Activity(重建會讓整個畫面閃一下、導覽與捲動位置也要靠還原)。
     */
    private var language by mutableStateOf(AppLanguage.EN)

    /** 「重看導覽」:暫時顯示導覽,不改任何存起來的設定,而且不擋權限關卡(只有首次安裝才擋)。 */
    private var replayingTour by mutableStateOf(false)

    /** widget 深連結進來的目標。用 state 而不是讀 intent,才能在 app 已開著時也生效。 */
    private var pendingProvider by mutableStateOf<ProviderId?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // 全 app 只有深色,狀態列與導覽列都交給內容自己畫
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        // 旋轉重建時 intent 還是同一個,導覽堆疊也已經還原;再處理一次會多疊一頁詳情
        // 從「最近使用」重開也一樣:帶進來的是上次點小工具的舊 intent,不是使用者現在要去那一頁
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromRecents) pendingProvider = intent.providerFromDeepLink()
        language = AppLanguageStore.effective(this)

        val graph = DataGraph.get(this)

        setContent {
            val settings by graph.settings.settings.collectAsState(initial = GaugeSettings())

            // 環境光的顏色在這裡算好往下傳:MIDNIGHT = 環境光關 = 四角全空 = 純黑底。
            // 四個角落照使用者的排序依序取色:排在第一的 provider 佔左上,拖動卡片順序,背景跟著換色
            // (GaugeBackground 內部會把顏色漸變過去)。沒啟用的 provider 不佔角落
            val ambientOff = settings.theme == ThemeMode.MIDNIGHT
            val glows = remember(settings.visibleProviders, ambientOff) {
                if (ambientOff) {
                    emptyList()
                } else {
                    settings.visibleProviders.map { Color(ProviderCatalog.brand(it).glowColor) }
                }
            }

            val scope = rememberCoroutineScope()
            // 字串從這個 Context 的 resources 取。語言一變就換一個,所有 stringResource 跟著重組
            val localized = remember(language) { localizedContext(language) }

            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration,
                LocalResources provides localized.resources
            ) {
                GaugeTheme(amoled = ambientOff) {
                    // 導覽期間不跳通知權限:第一次開啟先讓人看完說明,再問
                    // 使用中權限被關掉就彈窗要求重新開啟(導覽期間不跳,導覽第五頁自己會處理)
                    PermissionGuard(
                        settings = settings,
                        onSnoozeNotifications = { until -> scope.launch { graph.settings.snoozeNotificationNag(until) } },
                        onSnoozeBattery = { until -> scope.launch { graph.settings.snoozeBatteryNag(until) } }
                    )
                    Box(Modifier.fillMaxSize()) {
                        GaugeApp(
                            glows = glows,
                            startProvider = pendingProvider,
                            onStartProviderHandled = { pendingProvider = null },
                            language = language,
                            onSetLanguage = ::changeLanguage,
                            onReplayTour = { replayingTour = true }
                        )
                        if (!settings.tourSeen || replayingTour) {
                            FirstRunTour(
                                language = language,
                                onSetLanguage = ::changeLanguage,
                                gated = !replayingTour,
                                onFinish = {
                                    if (replayingTour) replayingTour = false else scope.launch { graph.settings.setTourSeen(true) }
                                },
                                glows = glows
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * 每次回到前景都確認常駐服務在跑。行程若是在背景被拉起來的,Application 啟動時系統可能不准起服務
     * (見 `UsageMonitorService.start`),而之後打開 app 不會再跑一次 Application.onCreate。
     */
    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { WorkManagerRefresher(applicationContext).ensureBackgroundMonitor() }
    }

    /**
     * 切語言:存偏好、改預設 Locale(日期與星期的格式要用),再更新 state。**不重建 Activity**。
     * 已經是那個語言就什麼都不做。
     */
    private fun changeLanguage(newLanguage: AppLanguage) {
        if (newLanguage == language) return
        AppLanguageStore.set(this, newLanguage)
        java.util.Locale.setDefault(newLanguage.toLocale())
        language = newLanguage
    }

    /**
     * 換了語系的 Context。包的是 Activity 本身(只換 resources),所以拿它開 Activity、
     * 取系統服務都照常;只有字串與設定會變。
     */
    private fun localizedContext(target: AppLanguage): Context {
        val config = Configuration(resources.configuration)
        config.setLocales(LocaleList(target.toLocale()))
        val localizedResources = createConfigurationContext(config).resources
        return object : ContextWrapper(this) {
            override fun getResources() = localizedResources
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.providerFromDeepLink()?.let { pendingProvider = it }
    }
}

/** widget 的深連結:`kizami://open/<providerKey>`。 */
private fun Intent?.providerFromDeepLink(): ProviderId? {
    val data = this?.data ?: return null
    if (data.scheme != "kizami") return null
    return data.pathSegments?.firstOrNull()?.let(ProviderId::fromKey)
}
