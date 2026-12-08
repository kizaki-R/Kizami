package com.kizakiworks.kizami.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/**
 * 液態玻璃的完整配方。五層缺一層就會退化成「普通半透明卡」:
 * 背景 blur → 白 6% 填色 → 上亮下暗的 1dp 邊框 → 頂部內側高光 → 重投影。
 *
 * **使用範圍要克制**:只給浮起層(bottom bar、懸吊玻璃列)。
 * 一般內容卡片用靜態的 [GaugeSurface]。
 * **不要設 haze 的 backgroundColor**:環境光畫在 haze source 外面,不設底色,
 * 模糊層才是半透明的、底下平滑的環境光會直接透上來;設了就會變一塊深色平板。
 *
 * **但前提是 hazeSource 要把不透明的背景一起錄進去**(GaugeApp 就是這樣掛的)。
 * 如果 source 只有文字與卡片,模糊圖層在沒字的地方是透明的,
 * 底下沒被模糊的原始文字會原樣透出來(實機 Settings 頁撞過:字壓在 tab 標籤上)。
 */
@Composable
fun GlassSurface(
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    blurRadius: Dp = 24.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = GaugeTheme.colors
    Box(
        modifier = modifier
            .clip(shape)
            .hazeEffect(state = hazeState) {
                this.blurRadius = blurRadius
                // 一點顆粒感,純平滑的模糊在 OLED 上會有色帶
                noiseFactor = 0.08f
                tints = listOf(HazeTint(colors.glass))
                fallbackTint = HazeTint(colors.bgElevated.copy(alpha = 0.94f))
            }
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(listOf(colors.strokeTop, colors.strokeBottom)),
                shape = shape
            )
            .innerTopHighlight(),
        content = content
    )
}

/** 玻璃厚度的錯覺:頂部內側一條 0.5dp 的白色高光。 */
internal fun Modifier.innerTopHighlight(): Modifier = drawWithContent {
    drawContent()
    val inset = 1.dp.toPx()
    drawLine(
        brush = Brush.horizontalGradient(
            0f to Color.Transparent,
            0.2f to Color.White.copy(alpha = 0.20f),
            0.8f to Color.White.copy(alpha = 0.20f),
            1f to Color.Transparent
        ),
        start = Offset(inset * 8, inset),
        end = Offset(size.width - inset * 8, inset),
        strokeWidth = 0.5.dp.toPx()
    )
}

/** 靜態玻璃的色調。Critical = 連線異常的磚;Disabled = 停用中,整塊退到背景裡。 */
enum class SurfaceTone { Normal, Critical, Disabled }

/**
 * 一般內容卡:**靜態玻璃**——半透明填色 + 1dp 邊框漸層 + 頂部內側高光,不模糊。
 *
 * 為什麼不用真模糊:卡片底下只有環境光,而環境光本身就是平滑漸層,
 * 模糊一張已經很模糊的圖跟沒模糊一樣。半透明填色得到同樣的畫面,
 * 還省掉每張卡一個 RenderEffect。真模糊只留給底下有內容在捲動的 [GlassSurface]。
 * 也刻意**不加陰影**:半透明面加陰影會發髒。
 */
@Composable
fun GaugeSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    tone: SurfaceTone = SurfaceTone.Normal,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = GaugeTheme.colors
    val critical = tone == SurfaceTone.Critical
    val fill = when (tone) {
        SurfaceTone.Critical -> colors.critical.copy(alpha = 0.12f)
        SurfaceTone.Disabled -> Color.Gray.copy(alpha = 0.06f)
        SurfaceTone.Normal -> colors.card
    }
    val stroke = if (critical) {
        Brush.verticalGradient(listOf(colors.critical.copy(alpha = 0.38f), colors.critical.copy(alpha = 0.38f)))
    } else {
        val top = if (tone == SurfaceTone.Disabled) 0.07f else 0.18f
        Brush.verticalGradient(listOf(Color.White.copy(alpha = top), Color.White.copy(alpha = 0.04f)))
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill)
            .border(1.dp, stroke, shape)
            .innerTopHighlight(),
        content = content
    )
}
