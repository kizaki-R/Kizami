package com.kizakiworks.kizami.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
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
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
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
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsagePercent
import com.kizakiworks.kizami.core.model.WidgetStyle
import com.kizakiworks.kizami.core.model.WindowType

/**
 * 桌面小工具之二:**橫向,可拉伸**(1×4 起,到 2×5),最多五個 LLM,一格一家。
 * - 一列:單環(5 小時)+ 百分比 + 名稱 + 倒數。
 * - 兩列:同心雙環,外圈 5H、內圈週,下方各一行「5H 58% · 54分」「週 14% · 6天」,一眼看到兩個窗口。
 * 沒有 5 小時窗口的家(Grok)外圈畫主窗口(週)並標「週」。家數少就少幾格,格子等寬平分。
 * 點某一格開那一家,兩列版另有 ↻ 立即同步。
 */
open class GaugeWideWidget(private val style: WidgetStyle = WidgetStyle.RING) : GlanceAppWidget() {

    // 使用者可以拉大拉小:環的大小跟著實際寬高算,不是固定一個尺寸
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = loadWidgetData(context)
        provideContent { WideBody(data, style) }
    }
}

// 圓環與清單各是一個獨立的小工具,可以同時擺在桌面上。清單縮成一列時改畫圓環(一列放不下一家一行)。
// 圓環沿用舊的 receiver 名稱,已經放在桌面上的不會消失。
class GaugeWideWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GaugeWideWidget(WidgetStyle.RING)
}

class GaugeWideListWidget : GaugeWideWidget(WidgetStyle.LIST)

class GaugeWideListWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GaugeWideListWidget()
}

private const val MAX_CELLS = 5

/** 環的底軌比一般進度條更淡,沒填滿的缺口才看得出是「還剩一點」,不是環畫壞了。 */
private val RING_TRACK = Color(0x1AFFFFFF)

/** 榮耀桌面回報的一列約 70dp、兩列約 145dp(比畫面上量到的小,因為扣掉了邊距);門檻取中間值。 */
private const val TWO_ROW_MIN_HEIGHT_DP = 110f

@Composable
private fun WideBody(data: WidgetSnapshot, style: WidgetStyle) {
    val context = LocalContext.current
    val entries = data.entries.filter { it.windows.isNotEmpty() }.take(MAX_CELLS)
    val size = LocalSize.current
    val twoRows = size.height.value >= TWO_ROW_MIN_HEIGHT_DP
    // 榮耀桌面回報的尺寸比實際畫面小約 3 到 4 成(扣掉邊距與圓角),直接拿來算會讓環偏小、四周留白;乘回去再算
    val height = size.height.value * 1.5f
    val cellWidth = (size.width.value * 1.05f - 16f) / entries.size.coerceAtLeast(1)
    // 一列版環要留給名稱與倒數;兩列版再扣掉標題列與兩行窗口文字。夾在範圍內,太小看不清、太大像海報
    val ringDp = if (twoRows) {
        minOf(cellWidth - 12f, height - 100f).coerceIn(44f, 72f)
    } else {
        minOf(cellWidth - 8f, height - 38f).coerceIn(34f, 56f)
    }

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ImageProvider(R.drawable.widget_bg))
            .padding(horizontal = 8.dp, vertical = if (twoRows) 12.dp else 4.dp)
    ) {
        if (entries.isEmpty()) {
            EmptyBody()
        } else {
            Column(modifier = GlanceModifier.fillMaxSize()) {
                if (twoRows) {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth().padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.Vertical.CenterVertically
                    ) {
                        Text(
                            text = context.getString(R.string.widget_wide_title_two),
                            maxLines = 1,
                            style = TextStyle(
                                color = ColorProvider(W.textPrimary),
                                fontSize = 12.sp(),
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Spacer(GlanceModifier.defaultWeight())
                        RefreshButton()
                    }
                }
                val display = data.usageDisplay
                val listMode = style == WidgetStyle.LIST && twoRows
                if (listMode) {
                    // 清單版:一家一行,行高平分剩下的高度
                    entries.forEach { entry -> ListRow(entry, display, GlanceModifier.defaultWeight()) }
                } else {
                    Spacer(GlanceModifier.defaultWeight())
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Vertical.CenterVertically
                    ) {
                        entries.forEach { entry ->
                            Cell(entry, display, ringDp, twoRows, GlanceModifier.defaultWeight())
                        }
                    }
                    Spacer(GlanceModifier.defaultWeight())
                }
            }
        }
    }
}

@Composable
private fun Cell(entry: WidgetEntry, display: UsageDisplay, ringDp: Float, twoRows: Boolean, modifier: GlanceModifier) {
    val brand = Color(entry.dotColor)
    // 外圈畫 5 小時;沒有的家(Grok)畫主窗口。內圈(兩列版)是外圈之外的下一個窗口
    val primary = entry.windows.firstOrNull { it.type == WindowType.FIVE_HOUR } ?: entry.windows.first()
    val secondary = if (twoRows) entry.windows.firstOrNull { it !== primary } else null
    val color = W.level(primary.usedPct, brand)
    // 環越細中央越空,百分比才放得進去、不會壓到環;一列版沒有下方文字可以補充,數字更不能被切
    val strokeFrac = if (twoRows) 0.13f else 0.12f
    val stroke = ringDp * strokeFrac
    val innerDp = ringDp * (1f - 2f * strokeFrac) - 4f
    // 「100%」四個字最寬,以它為準:字寬約 0.62 倍字級 × 4 個字,再留邊
    val centerSp = (innerDp / 3.0f).coerceIn(8f, 14f)

    Column(
        modifier = modifier.clickable(actionStartActivity(openAppIntent(entry.provider))),
        horizontalAlignment = Alignment.Horizontal.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.Center) {
            Image(
                provider = ImageProvider(
                    RingBitmap.drawDouble(
                        sizePx = (ringDp * 3f).toInt(),
                        outerPct = UsagePercent.arc(primary.usedPct, display),
                        outerColor = ringColorArgb(primary.usedPct, brand),
                        innerPct = secondary?.let { UsagePercent.arc(it.usedPct, display) },
                        innerColor = secondary?.let { ringColorArgb(it.usedPct, brand) },
                        trackColor = RING_TRACK.toArgb(),
                        strokeWidthPx = stroke * 3f
                    )
                ),
                contentDescription = null,
                modifier = GlanceModifier.size(ringDp.dp)
            )
            // 有內圈時百分比已經在下方兩行寫了,環中央留空,內外兩圈才看得清楚;只有一圈(Grok)就把百分比放中央
            if (secondary == null) {
                Text(
                    text = UsagePercent.big(primary.usedPct, display)?.let { "$it%" } ?: "—",
                    maxLines = 1,
                    style = TextStyle(
                        color = ColorProvider(if (entry.broken) W.textTertiary else W.textPrimary),
                        fontSize = TextUnit(centerSp, TextUnitType.Sp),
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                )
            }
        }
        Spacer(GlanceModifier.height(3.dp))
        Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
            Box(modifier = GlanceModifier.size(6.dp).background(ColorProvider(color)).cornerRadius(3.dp)) {}
            Spacer(GlanceModifier.size(4.dp))
            Text(
                text = entry.shortName,
                maxLines = 1,
                style = TextStyle(
                    color = ColorProvider(W.textPrimary),
                    fontSize = (if (twoRows) 11 else 10).sp(),
                    fontWeight = FontWeight.Bold
                )
            )
        }
        if (twoRows) {
            WindowLine(primary, display)
            if (secondary != null) WindowLine(secondary, display)
        } else {
            Text(
                text = "${primary.label} · ${primary.countdown ?: "—"}",
                maxLines = 1,
                style = TextStyle(
                    color = ColorProvider(if (primary.stale) W.warn else W.textSecondary),
                    fontSize = 9.sp(),
                    fontWeight = FontWeight.Medium
                )
            )
        }
    }
}

/** 兩列版格子下方的一行:「5H 58% · 54分」。 */
@Composable
private fun WindowLine(window: WidgetWindow, display: UsageDisplay) {
    val pct = UsagePercent.big(window.usedPct, display)?.let { "$it%" } ?: "—"
    Text(
        text = "${window.label} $pct · ${window.countdown ?: "—"}",
        maxLines = 1,
        style = TextStyle(
            color = ColorProvider(if (window.stale) W.warn else W.textSecondary),
            fontSize = 9.sp(),
            fontWeight = FontWeight.Medium
        )
    )
}
