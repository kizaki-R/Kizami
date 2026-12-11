package com.kizakiworks.kizami.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.lifecycleScope
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.datastore.AppLanguageStore
import com.kizakiworks.kizami.core.designsystem.component.BrandDot
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.component.GaugeSurface
import com.kizakiworks.kizami.core.designsystem.component.HairlineDivider
import com.kizakiworks.kizami.core.designsystem.component.Overline
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * widget 的設定頁:選一家釘住,或維持自動。
 *
 * 只列**已啟用**的 provider——把使用者根本沒開的家列出來只是噪音。
 */
class GaugeWidgetConfigActivity : ComponentActivity() {

    /** 套用 app 內選的語言:通知、widget 設定頁、服務裡取字串都靠這一層。 */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguageStore.wrap(base))
    }

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        // 使用者中途取消時,系統會依這個結果把剛放上去的 widget 收回
        setResult(Activity.RESULT_CANCELED, resultIntent())

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContent {
            GaugeTheme {
                ConfigScreen(
                    loadProviders = {
                        DataGraph.get(this).settings.settings.first().visibleProviders
                    },
                    onPick = ::commit
                )
            }
        }
    }

    private fun commit(provider: ProviderId?) {
        lifecycleScope.launch {
            WidgetPrefs.setProvider(applicationContext, appWidgetId, provider)
            // 立刻畫一次,不然使用者會先看到一格空白等到下次同步
            runCatching {
                val glanceId = GlanceAppWidgetManager(applicationContext).getGlanceIdBy(appWidgetId)
                GaugeWidget().update(applicationContext, glanceId)
            }
            setResult(Activity.RESULT_OK, resultIntent())
            finish()
        }
    }

    private fun resultIntent() =
        Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
}

@Composable
private fun ConfigScreen(
    loadProviders: suspend () -> List<ProviderId>,
    onPick: (ProviderId?) -> Unit
) {
    val colors = GaugeTheme.colors
    val providers = androidx.compose.runtime.produceState(initialValue = emptyList<ProviderId>()) {
        value = loadProviders()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.bgBase)
    ) {
        LazyColumn(
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 28.dp,
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Column {
                    Text(
                        stringResource(R.string.widget_config_title),
                        style = GaugeTheme.typography.metric,
                        color = colors.textPrimary
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.widget_config_subtitle),
                        style = GaugeTheme.typography.body,
                        color = colors.textTertiary
                    )
                }
            }

            item {
                Column {
                    Overline(stringResource(R.string.widget_config_section))
                    Spacer(Modifier.height(8.dp))
                    GaugeSurface(Modifier.fillMaxWidth()) {
                        Column {
                            ConfigRow(
                                title = stringResource(R.string.widget_config_auto),
                                subtitle = stringResource(R.string.widget_config_auto_hint),
                                dot = null,
                                onClick = { onPick(null) }
                            )
                            providers.value.forEach { provider ->
                                HairlineDivider()
                                val brand = ProviderCatalog.brand(provider)
                                ConfigRow(
                                    title = brand.displayName,
                                    subtitle = null,
                                    dot = Color(brand.dotColor),
                                    onClick = { onPick(provider) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfigRow(
    title: String,
    subtitle: String?,
    dot: Color?,
    onClick: () -> Unit
) {
    val colors = GaugeTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (dot != null) {
            BrandDot(dot, size = 5.dp)
            Spacer(Modifier.width(11.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = GaugeTheme.typography.body, color = colors.textPrimary)
            if (subtitle != null) {
                Text(subtitle, style = GaugeTheme.typography.micro, color = colors.textTertiary)
            }
        }
        Icon(GaugeIcons.ChevronRight, null, Modifier.size(17.dp), tint = colors.textTertiary)
    }
}
