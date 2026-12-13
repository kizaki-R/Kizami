package com.kizakiworks.kizami.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsagePercent

/**
 * 桌面小工具之一:**2×2 單一 AI**。加到桌面時在設定畫面選要顯示哪一家,或選「自動」(離上限最近的)。
 * 版面就是 app 儀表板上那張正方形卡:名稱、大數字、每個窗口一列(5H、週)。
 *
 * 只有兩種小工具(另一種是 [GaugeWideWidget] 的 4×2 橫向五格),不會一個 AI 做一個小工具。
 * 背景是 92% 不透明的深色而不是全透明——全透明在花俏桌布上會看不清數字。
 */
class GaugeWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Single

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val pinned = runCatching {
            val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
            WidgetPrefs.providerFor(context, appWidgetId)
        }.getOrNull()

        val data = loadWidgetData(context, pinned)
        provideContent { TileBody(data) }
    }
}

class GaugeWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GaugeWidget()
}

/** 兩種小工具共用的顏色。接近上限轉黃、轉紅,跟 app 的 levelColor 同一個規則;平常用各家的品牌色。 */
internal object W {
    val bg = Color(0xEB141518)
    val textPrimary = Color(0xFFF2F3F5)
    val textSecondary = Color(0xFFA7ACB7)
    val textTertiary = Color(0xFF6C717B)
    val track = Color(0x29FFFFFF)
    val warn = Color(0xFFE8C26A)
    val critical = Color(0xFFE0705F)

    fun level(usedPct: Float?, brand: Color): Color = when {
        usedPct == null -> textTertiary
        usedPct > 85f -> critical
        usedPct >= 60f -> warn
        else -> brand
    }
}

@Composable
private fun TileBody(data: WidgetSnapshot) {
    val entry = data.focus
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ImageProvider(R.drawable.widget_bg))
            .padding(14.dp)
            .clickable(actionStartActivity(openAppIntent(entry?.provider)))
    ) {
        if (entry == null || entry.windows.isEmpty()) {
            EmptyBody()
        } else {
            TileContent(entry, data.usageDisplay)
        }
    }
}

@Composable
internal fun EmptyBody() {
    val context = LocalContext.current
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.Vertical.CenterVertically,
        horizontalAlignment = Alignment.Horizontal.CenterHorizontally
    ) {
        Text(
            text = context.getString(R.string.widget_empty_title),
            style = TextStyle(color = ColorProvider(W.textPrimary), fontSize = 15.sp(), fontWeight = FontWeight.Bold)
        )
        Spacer(GlanceModifier.height(4.dp))
        Text(
            text = context.getString(R.string.widget_empty_body),
            style = TextStyle(color = ColorProvider(W.textTertiary), fontSize = 11.sp())
        )
    }
}

@Composable
private fun TileContent(entry: WidgetEntry, display: UsageDisplay) {
    val brand = Color(entry.dotColor)
    val main = entry.windows.first()
    val context = LocalContext.current
    val small = UsagePercent.small(main.usedPct, display)

    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
            Dot(brand)
            Spacer(GlanceModifier.width(7.dp))
            Text(
                text = entry.displayName,
                maxLines = 1,
                style = TextStyle(color = ColorProvider(W.textPrimary), fontSize = 13.sp(), fontWeight = FontWeight.Bold)
            )
            Spacer(GlanceModifier.defaultWeight())
            RefreshButton()
        }

        Spacer(GlanceModifier.height(4.dp))

        Row(verticalAlignment = Alignment.Vertical.Bottom) {
            Text(
                text = UsagePercent.big(main.usedPct, display)?.let { "$it%" } ?: "—",
                style = TextStyle(color = ColorProvider(W.textPrimary), fontSize = 32.sp(), fontWeight = FontWeight.Bold)
            )
            if (small != null) {
                Spacer(GlanceModifier.width(6.dp))
                Text(
                    text = context.getString(
                        if (display == UsageDisplay.USED) R.string.widget_small_left else R.string.widget_small_used,
                        small
                    ),
                    maxLines = 1,
                    style = TextStyle(color = ColorProvider(W.textSecondary), fontSize = 10.sp()),
                    modifier = GlanceModifier.padding(bottom = 5.dp)
                )
            }
        }

        Spacer(GlanceModifier.defaultWeight())

        entry.windows.take(2).forEachIndexed { index, window ->
            if (index > 0) Spacer(GlanceModifier.height(6.dp))
            WindowRow(window, brand, display, broken = entry.broken)
        }
    }
}

/** 一列:窗口短名 + 該窗口的百分比 + 細條 + 短倒數。過期的倒數改用黃色,數字照給。 */
@Composable
private fun WindowRow(window: WidgetWindow, brand: Color, display: UsageDisplay, broken: Boolean) {
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Vertical.CenterVertically) {
        Text(
            text = window.label,
            maxLines = 1,
            style = TextStyle(color = ColorProvider(W.textSecondary), fontSize = 10.sp(), fontWeight = FontWeight.Bold),
            modifier = GlanceModifier.width(22.dp)
        )
        Text(
            text = UsagePercent.big(window.usedPct, display)?.let { "$it%" } ?: "—",
            maxLines = 1,
            style = TextStyle(
                color = ColorProvider(if (broken) W.textTertiary else W.textPrimary),
                fontSize = 10.sp(),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End
            ),
            modifier = GlanceModifier.width(30.dp)
        )
        Spacer(GlanceModifier.width(5.dp))
        MiniBar(window.usedPct, UsagePercent.arc(window.usedPct, display), W.level(window.usedPct, brand), 30)
        Spacer(GlanceModifier.width(5.dp))
        Text(
            text = window.countdown ?: "—",
            maxLines = 1,
            style = TextStyle(
                color = ColorProvider(if (window.stale) W.warn else W.textSecondary),
                fontSize = 10.sp(),
                fontWeight = FontWeight.Medium
            )
        )
    }
}

@Composable
internal fun RefreshButton() {
    Box(
        modifier = GlanceModifier.size(26.dp).clickable(actionRunCallback<RefreshWidgetAction>()),
        contentAlignment = Alignment.Center
    ) {
        Text("↻", style = TextStyle(color = ColorProvider(W.textSecondary), fontSize = 15.sp()))
    }
}

/** Glance 沒有進度條,所以用兩個著色的 Box 疊出細條。長度跟主數字,顏色永遠看已用。 */
@Composable
private fun MiniBar(usedPct: Float?, arcPct: Float?, color: Color, totalWidth: Int) {
    val fraction = ((arcPct ?: 0f) / 100f).coerceIn(0f, 1f)
    Box(
        modifier = GlanceModifier
            .width(totalWidth.dp)
            .height(4.dp)
            .background(ColorProvider(W.track))
            .cornerRadius(2.dp)
    ) {
        if (usedPct != null && fraction > 0f) {
            Box(
                modifier = GlanceModifier
                    .width((totalWidth * fraction).dp.coerceAtLeastDp(3.dp))
                    .height(4.dp)
                    .background(ColorProvider(color))
                    .cornerRadius(2.dp)
            ) {}
        }
    }
}

@Composable
internal fun Dot(color: Color) {
    Box(
        modifier = GlanceModifier.size(7.dp).background(ColorProvider(color)).cornerRadius(4.dp)
    ) {}
}

internal fun openAppIntent(provider: ProviderId?): Intent =
    Intent(
        Intent.ACTION_VIEW,
        Uri.parse("kizami://open" + (provider?.let { "/${it.key}" } ?: ""))
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

internal fun Int.sp() = TextUnit(this.toFloat(), TextUnitType.Sp)

private fun Dp.coerceAtLeastDp(min: Dp) = if (this < min) min else this

/** [RingBitmap] 的環色:跟小工具共用的等級色。 */
internal fun ringColorArgb(usedPct: Float?, brand: Color): Int = W.level(usedPct, brand).toArgb()
internal fun trackColorArgb(): Int = W.track.toArgb()
