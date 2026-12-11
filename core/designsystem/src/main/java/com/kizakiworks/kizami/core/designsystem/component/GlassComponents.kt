package com.kizakiworks.kizami.core.designsystem.component

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme

/** 進場動畫:600ms EaseOutQuart。之後的值變化只做 300ms(沿用舊進度環的規則)。 */
private val RingEase = CubicBezierEasing(0.165f, 0.84f, 0.44f, 1f)

/**
 * 環的動畫進度(0..100)。第一次組合從 0 掃到值,之後的更新走短動畫。
 * 沒有無限循環動畫——耗電,而且會有廉價感。
 */
@Composable
private fun rememberRingProgress(pct: Float?): State<Float> {
    var entered by remember { mutableStateOf(false) }
    val animated = animateFloatAsState(
        targetValue = (pct ?: 0f).coerceIn(0f, 100f),
        animationSpec = tween(durationMillis = if (entered) 300 else 600, easing = RingEase),
        label = "ring"
    )
    LaunchedEffect(Unit) { entered = true }
    return animated
}

/** 整圈環:底軌 + 從 12 點鐘順時針的圓頭進度弧。[inset] 是這圈離畫布邊緣的距離。 */
private fun DrawScope.drawFullRing(
    progressPct: Float,
    hasValue: Boolean,
    color: Color,
    track: Color,
    strokePx: Float,
    inset: Float
) {
    val diameter = size.minDimension - inset * 2
    val topLeft = Offset(
        (size.width - diameter) / 2f + strokePx / 2f,
        (size.height - diameter) / 2f + strokePx / 2f
    )
    val arcSize = Size(diameter - strokePx, diameter - strokePx)
    val style = Stroke(width = strokePx, cap = StrokeCap.Round)
    drawArc(track, 0f, 360f, false, topLeft, arcSize, style = style)
    if (hasValue && progressPct > 0.5f) {
        drawArc(color, -90f, 360f * progressPct / 100f, false, topLeft, arcSize, style = style)
    }
}

private fun Modifier.describedAs(text: String?): Modifier =
    if (text != null) clearAndSetSemantics { contentDescription = text } else this

/**
 * 主指標的進度環。**整圈 360°**,從 12 點鐘順時針,圓頭。
 * 不做開口設計:這些環是並排比較用的,開口反而讓同心環對不齊。
 * `pct == null` 只畫底軌。
 */
@Composable
fun UsageRing(
    pct: Float?,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    stroke: Dp = 6.dp,
    dimmed: Boolean = false,
    contentDescription: String? = null,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val colors = GaugeTheme.colors
    val progress by rememberRingProgress(pct)
    val drawColor = if (dimmed) color.copy(alpha = color.alpha * 0.45f) else color

    Box(
        modifier = modifier
            .size(size)
            .describedAs(contentDescription),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(size)) {
            drawFullRing(progress, pct != null, drawColor, colors.track, stroke.toPx(), 0f)
        }
        content()
    }
}

/** [RingCluster] 的一圈。 */
data class ClusterRing(
    val pct: Float?,
    val color: Color,
    /** 連線異常等不該搶眼的環:α 0.45。 */
    val dimmed: Boolean = false
)

/**
 * 最多四個同心環,**外圈在前**。圈距 = 環粗 + [gap],這樣各圈的底軌不會黏在一起。
 * 整組只有一個 contentDescription——螢幕閱讀器念四次「環」沒有意義,圖例自己會念數字。
 */
@Composable
fun RingCluster(
    rings: List<ClusterRing>,
    modifier: Modifier = Modifier,
    size: Dp = 136.dp,
    stroke: Dp = 10.dp,
    gap: Dp = 3.dp,
    contentDescription: String? = null
) {
    val colors = GaugeTheme.colors
    val shown = rings.take(MAX_CLUSTER_RINGS)
    val progress = shown.map { rememberRingProgress(it.pct) }

    Canvas(
        modifier
            .size(size)
            .describedAs(contentDescription)
    ) {
        val gapPx = gap.toPx()
        // 環數多的時候把每圈變細,讓最內圈仍留得出中心的洞;4 圈以內維持原本的粗細
        val room = (this.size.minDimension / 2f - MIN_HOLE.toPx()) / shown.size.coerceAtLeast(1)
        val step = minOf(stroke.toPx() + gapPx, room)
        val strokePx = (step - gapPx).coerceAtLeast(MIN_STROKE.toPx())
        shown.forEachIndexed { i, ring ->
            val c = if (ring.dimmed) ring.color.copy(alpha = ring.color.alpha * 0.45f) else ring.color
            drawFullRing(progress[i].value, ring.pct != null, c, colors.track, strokePx, step * i)
        }
    }
}

private const val MAX_CLUSTER_RINGS = 5
private val MIN_HOLE = 14.dp
private val MIN_STROKE = 5.dp

/** 連續細條,圓頭。儀表板磚 4dp、費用試算 10dp。 */
@Composable
fun LinearMeter(
    pct: Float?,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 4.dp
) {
    val colors = GaugeTheme.colors
    val animated by animateFloatAsState(
        targetValue = ((pct ?: 0f) / 100f).coerceIn(0f, 1f),
        animationSpec = tween(400),
        label = "meter"
    )
    Canvas(modifier.height(height)) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(colors.track, Offset.Zero, size, radius)
        if (pct != null && animated > 0f) {
            // 至少畫出一個圓頭的寬度,不然 1% 會是看不見的細縫
            val w = (size.width * animated).coerceAtLeast(size.height)
            drawRoundRect(color, Offset.Zero, Size(w, size.height), radius)
        }
    }
}

/** 44dp 玻璃圓鈕(刷新、設定、返回)。圖示 18dp 白。 */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GaugeTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (pressed) colors.glassPressed else colors.glass)
            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
            .innerTopHighlight()
            // 無 ripple:跟 bottom bar 同一個語彙,按下只用填色變亮表示
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription, Modifier.size(18.dp), tint = colors.textPrimary)
    }
}

/** 28dp 玻璃膠囊,左邊一顆 7dp 的狀態點(總覽的「追蹤 N 個方案」)。 */
@Composable
fun StatusChip(
    dotColor: Color,
    text: String,
    modifier: Modifier = Modifier
) {
    val colors = GaugeTheme.colors
    Row(
        modifier = modifier
            .height(28.dp)
            .clip(CircleShape)
            .background(colors.glass)
            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = text,
            style = GaugeTheme.typography.caption.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
            maxLines = 1
        )
    }
}

@Preview(backgroundColor = 0xFF07080C, showBackground = true, widthDp = 380)
@Composable
private fun GlassComponentsPreview() {
    GaugeTheme {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                RingCluster(
                    listOf(
                        ClusterRing(57f, Color(0xFFF4A57F)),
                        ClusterRing(8f, Color(0xFF5FD3B5)),
                        ClusterRing(39f, Color(0xFFDDE1E8)),
                        ClusterRing(9f, Color(0xFF7F9BFF), dimmed = true)
                    )
                )
                UsageRing(72f, Color(0xFFF4A57F), size = 80.dp, stroke = 8.dp)
            }
            LinearMeter(57f, Color(0xFFF4A57F), Modifier.width(160.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassIconButton(GaugeIcons.Refresh, null, {})
                GlassSwitch(true, {})
                GlassSwitch(false, {})
            }
            PillSegmented(listOf("24h", "7d", "30d"), 0, {}, compact = true)
            StatusChip(GaugeTheme.colors.critical, "4 plans · 1 needs attention")
        }
    }
}
