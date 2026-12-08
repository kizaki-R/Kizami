package com.kizakiworks.kizami.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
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
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsagePercent
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant

/**
 * 桌面 widget。一個 widget、四種 responsive 佈局:
 *
 * | 尺寸 | 內容 |
 * |---|---|
 * | 1×1 | 單一大數字 + 底部狀態色條(放 dock 旁當油表) |
 * | 2×2 | 單 provider 量表卡(旗艦) |
 * | 4×1 | 橫條列,資訊密度最高 |
 * | 4×2 | 多 provider 總覽 |
 *
 * 視覺:背景是 92% 不透明的深色而不是全透明——
 * 全透明在花俏桌布上會看不清數字,反而顯得廉價。
 */
class GaugeWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(setOf(TINY, SMALL, ROW, WIDE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val pinned = runCatching {
            val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
            WidgetPrefs.providerFor(context, appWidgetId)
        }.getOrNull()

        val data = loadWidgetData(context, pinned)
        provideContent { WidgetBody(data) }
    }

    companion object {
        val TINY = DpSize(70.dp, 70.dp)
        val SMALL = DpSize(140.dp, 140.dp)
        val ROW = DpSize(280.dp, 70.dp)
        val WIDE = DpSize(280.dp, 140.dp)
    }
}

class GaugeWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GaugeWidget()
}

private object W {
    val bg = Color(0xEB141518)
    val textPrimary = Color(0xFFF2F3F5)
    val textSecondary = Color(0xFF9BA0A8)
    val textTertiary = Color(0xFF5C6066)
    val track = Color(0x14FFFFFF)
    val accent = Color(0xFF8A9BB8)
    val warn = Color(0xFFC9A35C)
    val critical = Color(0xFFC96A5C)

    fun ring(pct: Float?): Color = when {
        pct == null -> Color(0xFF5E6B80)
        pct > 85f -> critical
        pct >= 60f -> warn
        else -> accent
    }
}

@Composable
private fun WidgetBody(data: WidgetSnapshot) {
    val size = LocalSize.current
    val compactHeight = size.height < 100.dp

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(W.bg))
            .cornerRadius(20.dp)
            .padding(if (compactHeight && size.width < 120.dp) 8.dp else 14.dp)
            .clickable(actionStartActivity(openAppIntent(data.focus?.provider)))
    ) {
        when {
            data.entries.isEmpty() -> EmptyBody(size.width >= 120.dp)
            size.width < 120.dp -> TinyBody(data)
            compactHeight -> RowListBody(data)
            size.width >= 250.dp -> MultiBody(data)
            else -> SingleBody(data)
        }
    }
}

@Composable
private fun EmptyBody(showSubtitle: Boolean) {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.Vertical.CenterVertically,
        horizontalAlignment = Alignment.Horizontal.CenterHorizontally
    ) {
        Text(
            text = "Gauge",
            style = TextStyle(
                color = ColorProvider(W.textPrimary),
                fontSize = 15.sp(),
                fontWeight = FontWeight.Medium
            )
        )
        if (showSubtitle) {
            Spacer(GlanceModifier.height(4.dp))
            Text(
                text = "No plans tracked",
                style = TextStyle(color = ColorProvider(W.textTertiary), fontSize = 11.sp())
            )
        }
    }
}

/** 1×1:一個大數字,底下一條狀態色。空間只夠放這麼多。 */
@Composable
private fun TinyBody(data: WidgetSnapshot) {
    val entry = data.focus ?: return
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.Vertical.CenterVertically,
        horizontalAlignment = Alignment.Horizontal.CenterHorizontally
    ) {
        Text(
            text = UsagePercent.big(entry.utilizationPct, data.usageDisplay)?.toString() ?: "—",
            style = TextStyle(
                color = ColorProvider(W.textPrimary),
                fontSize = 24.sp(),
                fontWeight = FontWeight.Medium
            )
        )
        Spacer(GlanceModifier.height(6.dp))
        Box(
            modifier = GlanceModifier
                .width(28.dp)
                .height(3.dp)
                .background(ColorProvider(W.ring(entry.utilizationPct)))
                .cornerRadius(2.dp)
        ) {}
    }
}

/** 2×2:單一 provider 的量表卡。 */
@Composable
private fun SingleBody(data: WidgetSnapshot) {
    val entry = data.focus ?: return
    val now = Instant.now()
    val display = data.usageDisplay

    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
            Dot(Color(entry.dotColor))
            Spacer(GlanceModifier.width(7.dp))
            Text(
                text = entry.displayName,
                style = TextStyle(
                    color = ColorProvider(W.textPrimary),
                    fontSize = 12.sp(),
                    fontWeight = FontWeight.Medium
                )
            )
            Spacer(GlanceModifier.defaultWeight())
            RefreshButton()
        }

        Spacer(GlanceModifier.defaultWeight())

        Box(
            modifier = GlanceModifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Image(
                provider = ImageProvider(
                    RingBitmap.draw(
                        sizePx = 132,
                        utilizationPct = UsagePercent.arc(entry.utilizationPct, display),
                        ringColor = W.ring(entry.utilizationPct).toArgb(),
                        trackColor = W.track.toArgb(),
                        strokeWidthPx = 8f
                    )
                ),
                contentDescription = null,
                modifier = GlanceModifier.size(66.dp)
            )
            Column(horizontalAlignment = Alignment.Horizontal.CenterHorizontally) {
                Text(
                    text = UsagePercent.big(entry.utilizationPct, display)?.let { "$it%" } ?: "—",
                    style = TextStyle(
                        color = ColorProvider(W.textPrimary),
                        fontSize = 17.sp(),
                        fontWeight = FontWeight.Medium
                    )
                )
                val small = UsagePercent.small(entry.utilizationPct, display)
                if (small != null) {
                    val context = LocalContext.current
                    Text(
                        text = context.getString(
                            if (display == UsageDisplay.USED) R.string.widget_small_left else R.string.widget_small_used,
                            small
                        ),
                        style = TextStyle(color = ColorProvider(W.textSecondary), fontSize = 9.sp())
                    )
                }
            }
        }

        Spacer(GlanceModifier.defaultWeight())

        Text(
            text = footerText(entry, now),
            style = TextStyle(
                color = ColorProvider(if (entry.broken || entry.stale) W.warn else W.textSecondary),
                fontSize = 11.sp()
            )
        )
    }
}

/** 4×1:一行一家的橫條列,資訊密度最高。 */
@Composable
private fun RowListBody(data: WidgetSnapshot) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        data.entries.take(2).forEach { entry ->
            EntryRow(entry, barWidth = 96, display = data.usageDisplay)
        }
    }
}

/** 4×2:多家總覽。 */
@Composable
private fun MultiBody(data: WidgetSnapshot) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
            Text(
                text = "Gauge",
                style = TextStyle(
                    color = ColorProvider(W.textPrimary),
                    fontSize = 12.sp(),
                    fontWeight = FontWeight.Medium
                )
            )
            Spacer(GlanceModifier.defaultWeight())
            RefreshButton()
        }

        Spacer(GlanceModifier.height(8.dp))

        data.entries.take(4).forEach { entry ->
            EntryRow(entry, barWidth = 76, display = data.usageDisplay)
        }
    }
}

@Composable
private fun EntryRow(entry: WidgetEntry, barWidth: Int, display: UsageDisplay) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Dot(Color(entry.dotColor))
        Spacer(GlanceModifier.width(7.dp))
        Text(
            text = entry.displayName,
            style = TextStyle(color = ColorProvider(W.textSecondary), fontSize = 11.sp()),
            modifier = GlanceModifier.width(64.dp)
        )
        MiniBar(entry.utilizationPct, UsagePercent.arc(entry.utilizationPct, display), barWidth)
        Spacer(GlanceModifier.width(8.dp))
        Text(
            text = UsagePercent.big(entry.utilizationPct, display)?.let { "$it%" } ?: "--",
            style = TextStyle(
                color = ColorProvider(if (entry.broken) W.textTertiary else W.textPrimary),
                fontSize = 11.sp(),
                fontWeight = FontWeight.Medium
            )
        )
    }
}

@Composable
private fun RefreshButton() {
    Box(
        modifier = GlanceModifier
            .size(24.dp)
            .clickable(actionRunCallback<RefreshWidgetAction>()),
        contentAlignment = Alignment.Center
    ) {
        Text("↻", style = TextStyle(color = ColorProvider(W.textTertiary), fontSize = 13.sp()))
    }
}

/** Glance 沒有進度條,所以用兩個著色的 Box 疊出細條。長度跟主數字,顏色永遠看已用。 */
@Composable
private fun MiniBar(usedPct: Float?, arcPct: Float?, totalWidth: Int) {
    val fraction = ((arcPct ?: 0f) / 100f).coerceIn(0f, 1f)
    Box(
        modifier = GlanceModifier
            .width(totalWidth.dp)
            .height(4.dp)
            .background(ColorProvider(W.track))
            .cornerRadius(2.dp)
    ) {
        if (arcPct != null && fraction > 0f) {
            Box(
                modifier = GlanceModifier
                    .width((totalWidth * fraction).dp.coerceAtLeastDp(3.dp))
                    .height(4.dp)
                    .background(ColorProvider(W.ring(usedPct)))
                    .cornerRadius(2.dp)
            ) {}
        }
    }
}

@Composable
private fun Dot(color: Color) {
    Box(
        modifier = GlanceModifier
            .size(5.dp)
            .background(ColorProvider(color))
            .cornerRadius(3.dp)
    ) {}
}

private fun footerText(entry: WidgetEntry, now: Instant): String = when {
    entry.broken -> "Connection issue"
    else -> formatCountdown(entry.resetsAt, now) ?: entry.windowType.shortLabel()
}

private fun WindowType.shortLabel(): String = when (this) {
    WindowType.FIVE_HOUR -> "5h session"
    WindowType.WEEKLY -> "Weekly"
    WindowType.MONTHLY -> "Monthly"
    WindowType.CREDIT -> "Credits"
    WindowType.BALANCE -> "Balance"
}

internal fun openAppIntent(provider: ProviderId?): Intent =
    Intent(
        Intent.ACTION_VIEW,
        Uri.parse("kizami://open" + (provider?.let { "/${it.key}" } ?: ""))
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

private fun Int.sp() = TextUnit(this.toFloat(), TextUnitType.Sp)

private fun androidx.compose.ui.unit.Dp.coerceAtLeastDp(min: androidx.compose.ui.unit.Dp) =
    if (this < min) min else this
