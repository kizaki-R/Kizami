package com.kizakiworks.kizami.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kizakiworks.kizami.R
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kyant.backdrop.Backdrop
import io.github.kizaki_r.liquidglass.LiquidGlassDefaults
import io.github.kizaki_r.liquidglass.LiquidGlassLens
import io.github.kizaki_r.liquidglass.LiquidGlassMetrics
import io.github.kizaki_r.liquidglass.LiquidGlassTab
import io.github.kizaki_r.liquidglass.LiquidGlassTabBar

enum class TopLevelTab(val route: String, val icon: ImageVector, val labelRes: Int) {
    DASHBOARD("dashboard", GaugeIcons.Gauge, R.string.tab_dashboard),
    COST("cost", GaugeIcons.Spend, R.string.tab_cost),
    SETTINGS("settings", GaugeIcons.Sliders, R.string.tab_settings)
}

/** 面板底色的濃度。太低時底下的開關圓鈕會在標籤旁透出一團亮斑,像髒掉。 */
private const val PANEL_ALPHA = 0.82f

/*
 * 函式庫的透鏡預設是給 4–5 個分頁調的。這裡只有 3 個、每格很寬,照預設放大 1.42 倍
 * 會橫跨一格半,把隔壁的圖示和文字切成兩份(看起來像破圖)。所以透鏡收窄、
 * 鏡內外的大小差拉近、彩邊收淡。
 */
private val Lens = LiquidGlassLens(
    liftScaleX = 1.12f,
    liftScaleY = 1.32f,
    contentScale = 0.97f,
    tabLiftScale = 1.12f,
    dispersion = 2.5.dp
)

private val Metrics = LiquidGlassMetrics(
    barHeight = 62.dp,
    pillHeight = 54.dp,
    pillExtraWidth = 0.dp,
    maxLensOverhang = 6.dp
)

/**
 * 液態玻璃底欄(LiquidGlassTabBar)。按住膠囊會浮起成透鏡、折射底下的畫面,可以左右拖著換頁。
 */
@Composable
fun GaugeBottomBar(
    current: String?,
    backdrop: Backdrop,
    onSelect: (TopLevelTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GaugeTheme.colors
    val tabs = TopLevelTab.entries
    val selected = tabs.indexOfFirst { it.route == current }.coerceAtLeast(0)
    // app 只有深色,不能跟著系統主題走
    val base = LiquidGlassDefaults.style(darkTheme = true)
    val style = base.copy(
        metrics = Metrics,
        lens = Lens,
        colors = base.colors.copy(panelColor = colors.bgElevated.copy(alpha = PANEL_ALPHA))
    )

    LiquidGlassTabBar(
        selectedIndex = selected,
        onTabSelected = { onSelect(tabs[it]) },
        tabsCount = tabs.size,
        modifier = modifier,
        backdrop = backdrop,
        darkTheme = true,
        style = style,
        accentColor = Color.White
    ) {
        tabs.forEachIndexed { index, tab ->
            val tint by animateColorAsState(
                if (index == selected) colors.accent else colors.textTertiary,
                tween(180),
                label = "tabTint"
            )
            val label = stringResource(tab.labelRes)
            LiquidGlassTab(onClick = { onSelect(tab) }) {
                Icon(tab.icon, contentDescription = null, Modifier.size(20.dp), tint = tint)
                Spacer(Modifier.height(3.dp))
                Text(label, style = GaugeTheme.typography.micro, color = tint)
            }
        }
    }
}
