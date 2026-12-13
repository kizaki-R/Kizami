package com.kizakiworks.kizami.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsagePercent
import com.kizakiworks.kizami.core.model.WindowType

/**
 * 橫向小工具的清單畫法(圓環在 GaugeWideWidget)。
 * Glance 沒有自訂繪製,進度條與膠囊都先在 app 進程畫成 Bitmap,尺寸以 dp 明確指定(位圖是 3 倍密度)。
 */

private const val DENSITY = 3f

/** 這一格的主窗口:5 小時;沒有的家(Grok)用它唯一的窗口。次窗口是主窗口之外的下一個。 */
internal class CellWindows(val primary: WidgetWindow, val secondary: WidgetWindow?)

internal fun cellWindows(entry: WidgetEntry): CellWindows {
    val primary = entry.windows.firstOrNull { it.type == WindowType.FIVE_HOUR } ?: entry.windows.first()
    return CellWindows(primary, entry.windows.firstOrNull { it !== primary })
}

private fun pctText(window: WidgetWindow, display: UsageDisplay): String =
    UsagePercent.big(window.usedPct, display)?.let { "$it%" } ?: "—"

@Composable
private fun BarImage(
    window: WidgetWindow,
    entry: WidgetEntry,
    display: UsageDisplay,
    modifier: GlanceModifier,
    bitmapWidth: Dp,
    height: Dp
) {
    val brand = Color(entry.dotColor)
    Image(
        provider = ImageProvider(
            RingBitmap.drawBar(
                widthPx = (bitmapWidth.value * DENSITY).toInt(),
                heightPx = (height.value * DENSITY).toInt(),
                pct = UsagePercent.arc(window.usedPct, display),
                color = ringColorArgb(window.usedPct, brand),
                trackColor = trackColorArgb()
            )
        ),
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        modifier = modifier.height(height)
    )
}

@Composable
private fun NameRow(entry: WidgetEntry, sizeSp: Int) {
    Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
        Box(
            modifier = GlanceModifier.size(6.dp).background(ColorProvider(Color(entry.dotColor))).cornerRadius(3.dp)
        ) {}
        Spacer(GlanceModifier.size(4.dp))
        Text(
            text = entry.shortName,
            maxLines = 1,
            style = TextStyle(
                color = ColorProvider(W.textPrimary),
                fontSize = sizeSp.sp(),
                fontWeight = FontWeight.Bold
            )
        )
    }
}

@Composable
private fun SmallLine(text: String, stale: Boolean) {
    Text(
        text = text,
        maxLines = 1,
        style = TextStyle(
            color = ColorProvider(if (stale) W.warn else W.textSecondary),
            fontSize = 10.sp(),
            fontWeight = FontWeight.Medium
        )
    )
}

private fun cellClick(entry: WidgetEntry): GlanceModifier = GlanceModifier.clickable(
    actionStartActivity(openAppIntent(entry.provider))
)

/**
 * 清單・兩列的一行:名稱,然後 5H 與週各一段(標籤、細條、%、倒數)。
 * 全部攤平在同一個 Row:固定寬的欄位寫死 dp,兩條細條平分剩下的寬度。
 * (試過每段包一層固定寬的 Box,榮耀桌面不吃,右邊會被擠出去。)
 */
@Composable
internal fun ListRow(entry: WidgetEntry, display: UsageDisplay, modifier: GlanceModifier) {
    val w = cellWindows(entry)
    Row(
        modifier = modifier.then(cellClick(entry)).fillMaxWidth(),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Box(modifier = GlanceModifier.width(76.dp)) { NameRow(entry, 11) }
        listOf(w.primary, w.secondary).forEachIndexed { index, window ->
            if (index > 0) Spacer(GlanceModifier.width(8.dp))
            if (window != null) {
                Box(modifier = GlanceModifier.width(16.dp)) { SmallLine(window.label, window.stale) }
                // 條吃掉 Row 裡剩下的寬度
                BarImage(window, entry, display, GlanceModifier.defaultWeight(), 48.dp, 5.dp)
                Box(modifier = GlanceModifier.width(36.dp), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        text = pctText(window, display),
                        maxLines = 1,
                        style = TextStyle(
                            color = ColorProvider(W.textPrimary),
                            fontSize = 11.sp(),
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                Box(modifier = GlanceModifier.width(40.dp), contentAlignment = Alignment.CenterEnd) {
                    SmallLine(window.countdown ?: "—", window.stale)
                }
            } else {
                // 沒有第二個窗口(Grok):留同樣的空間,版面才不會歪
                Spacer(GlanceModifier.defaultWeight())
                Spacer(GlanceModifier.width(92.dp))
            }
        }
    }
}
