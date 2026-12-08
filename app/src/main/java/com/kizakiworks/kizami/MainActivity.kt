package com.kizakiworks.kizami

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.datastore.GaugeSettings
import com.kizakiworks.kizami.core.datastore.ThemeMode
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.ui.GaugeApp

class MainActivity : ComponentActivity() {

    /** widget 深連結進來的目標。用 state 而不是讀 intent,才能在 app 已開著時也生效。 */
    private var pendingProvider by mutableStateOf<ProviderId?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // 全 app 只有深色,狀態列與導覽列都交給內容自己畫
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        pendingProvider = intent.providerFromDeepLink()

        val graph = DataGraph.get(this)

        setContent {
            val settings by graph.settings.settings.collectAsState(initial = GaugeSettings())

            // 環境光的顏色在這裡算好往下傳:MIDNIGHT = 環境光關 = 四角全空 = 純黑底。
            // 沒顯示的 provider 讓它的角落空著,其他家不遞補
            val ambientOff = settings.theme == ThemeMode.MIDNIGHT
            val glows = remember(settings.visibleProviders, ambientOff) {
                // 角落照預設排序分配,不跟使用者的排序走:拖一下卡片順序整個背景就換色
                ProviderCatalog.defaultOrder.map { id ->
                    if (ambientOff || id !in settings.visibleProviders) {
                        null
                    } else {
                        Color(ProviderCatalog.brand(id).glowColor)
                    }
                }
            }

            GaugeTheme(amoled = ambientOff) {
                NotificationPermissionGate(settings)
                GaugeApp(
                    glows = glows,
                    startProvider = pendingProvider,
                    onStartProviderHandled = { pendingProvider = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.providerFromDeepLink()?.let { pendingProvider = it }
    }
}

/**
 * Android 13+ 要使用者點頭才能發通知。只在使用者真的開著用量提醒時才問——
 * 一進 app 就跳系統對話框是最惹人厭的那種 onboarding。
 */
@Composable
private fun NotificationPermissionGate(settings: GaugeSettings) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

    val context = androidx.compose.ui.platform.LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val wantsNotifications = settings.notifyThreshold80 || settings.notifyThreshold95

    LaunchedEffect(wantsNotifications) {
        if (!wantsNotifications) return@LaunchedEffect
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/** widget 的深連結:`kizami://open/<providerKey>`。 */
private fun Intent?.providerFromDeepLink(): ProviderId? {
    val data = this?.data ?: return null
    if (data.scheme != "kizami") return null
    return data.pathSegments?.firstOrNull()?.let(ProviderId::fromKey)
}
