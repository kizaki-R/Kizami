package com.kizakiworks.kizami.core.designsystem.component

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import kotlin.math.abs
import kotlin.math.exp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * 液態玻璃的分段選擇與開關。手感常數整個 app 同一組(兩種手感並存會顯得廉價)。
 *
 * 兩條鐵則:
 * 1. 動畫值只在 drawBehind / graphicsLayer 裡讀,動畫幀不重組。
 * 2. 拖曳時不可以每個觸控事件重啟彈簧(120Hz 實機會凍住再瞬移),用逐幀逼近。
 *
 * 手勢用 detectHorizontalDragGestures:直向滑動仍交給外層清單捲動,橫向拖曳才由這裡吃掉
 * (詳情頁外面還有左右換頁,子元件先拿到事件,所以不會互搶)。
 */

private const val LIFT_SCALE = 0.18f
private const val FAST_RATE = 42f
private const val SLOW_RATE = 16f
private const val NANOS_PER_SECOND = 1_000_000_000f
private const val MAX_FRAME_SECONDS = 0.05f
private const val OPTIMISTIC_TIMEOUT_MILLIS = 800L

private val LeadSpring = spring<Float>(dampingRatio = 0.62f, stiffness = 900f)
private val TrailSpring = spring<Float>(dampingRatio = 0.85f, stiffness = 340f)
private val LiftSpring = spring<Float>(dampingRatio = 0.75f, stiffness = 480f)
private val ThumbSpring = spring<Float>(dampingRatio = 0.7f, stiffness = 600f)

/** 開啟中的軌道要有顏色:用白色半透明會整顆泛灰,開跟關也分不清。 */
private val SwitchOnColor = Color(0xFF2FA96B)

/**
 * 放手到資料層回寫之間有一小段空窗,這段先照使用者的手勢顯示,免得彈回舊值再彈過去。
 * 逾時還沒回寫(例如系統拒絕了這個設定)就退回真實值。
 */
@Composable
private fun <T> rememberOptimistic(value: T): MutableState<T> {
    val shown = remember(value) { mutableStateOf(value) }
    LaunchedEffect(shown.value) {
        if (shown.value != value) {
            delay(OPTIMISTIC_TIMEOUT_MILLIS)
            shown.value = value
        }
    }
    return shown
}

private data class Segment(val start: Float, val end: Float) {
    val center: Float get() = (start + end) / 2f
}

/** 選取膠囊的位置:左右兩緣各自運動,前緣快、後緣慢,行進中自然拉長。 */
private class PillMotion {
    val left = Animatable(Float.NaN)
    val right = Animatable(Float.NaN)
    val segments = mutableStateMapOf<Int, Segment>()
    var dragging by mutableStateOf(false)
    var finger by mutableFloatStateOf(0f)

    fun indexAt(x: Float): Int = segments.entries.minByOrNull { abs(it.value.center - x) }?.key ?: 0

    /** 取消選取(例如費用頁退訂)時膠囊要消失,不能停在原地假裝還選著。 */
    suspend fun hide() {
        left.snapTo(Float.NaN)
        right.snapTo(Float.NaN)
    }

    suspend fun settle(target: Segment) = coroutineScope {
        if (left.value.isNaN()) {
            // 第一次出現直接就位,不要從左邊滑進來
            left.snapTo(target.start)
            right.snapTo(target.end)
        } else {
            val movingRight = target.start > left.value
            launch { left.animateTo(target.start, if (movingRight) TrailSpring else LeadSpring) }
            launch { right.animateTo(target.end, if (movingRight) LeadSpring else TrailSpring) }
        }
    }

    suspend fun followFinger() {
        var last = withFrameNanos { it }
        while (dragging) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / NANOS_PER_SECOND).coerceIn(0f, MAX_FRAME_SECONDS)
            last = now
            val under = segments[indexAt(finger)] ?: continue
            val half = (under.end - under.start) / 2f
            val center = finger.coerceIn(segments.values.minOf { it.center }, segments.values.maxOf { it.center })
            val movingRight = center * 2f > left.value + right.value
            left.snapTo(approach(left.value, center - half, if (movingRight) SLOW_RATE else FAST_RATE, dt))
            right.snapTo(approach(right.value, center + half, if (movingRight) FAST_RATE else SLOW_RATE, dt))
        }
    }

    private fun approach(from: Float, to: Float, rate: Float, dt: Float): Float =
        if (from.isNaN()) to else from + (to - from) * (1f - exp(-dt * rate))
}

/**
 * 膠囊分段選擇:點一下滑過去,按著橫向拖則 1:1 跟手,放開吸附最近一格。
 * 一般 32dp 高,`compact` 28dp。語意用 RadioButton,讀屏會念「已選取 / 未選取」。
 *
 * 點擊**一律**回呼 [onSelect],點已選的那格也是(費用頁靠這個退訂);
 * 拖曳放回原格則不回呼,免得手一滑就退訂。[selectedIndex] 超出範圍代表沒有選取。
 */
@Composable
fun PillSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val segmentHeight = if (compact) 28.dp else 32.dp
    val inset = if (compact) 2.dp else 3.dp
    val trackShape = RoundedCornerShape(segmentHeight / 2 + inset)

    val shown = rememberOptimistic(selectedIndex)
    val motion = remember { PillMotion() }
    val lift = animateFloatAsState(if (motion.dragging) 1f else 0f, LiftSpring, label = "segLift")
    val choose: (Int) -> Unit = { index ->
        shown.value = index
        onSelect(index)
    }

    val target = motion.segments[shown.value]
    val unselected = shown.value !in options.indices
    LaunchedEffect(target, unselected, motion.dragging) {
        if (motion.dragging) return@LaunchedEffect
        if (unselected) {
            motion.hide()
        } else if (target != null) {
            motion.settle(target)
        }
    }
    LaunchedEffect(motion.dragging) {
        if (motion.dragging) motion.followFinger()
    }

    // derivedStateOf:手指每動一下不重組,跨格時才重組一次讓文字換色
    val hovered by remember(motion) {
        derivedStateOf { if (motion.dragging) motion.indexAt(motion.finger) else null }
    }
    val lens = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        rememberPillLens(motion, lift)
    } else {
        Modifier
    }

    // 不 clip:抬起的膠囊要能微微超出軌道,那是「浮在玻璃上」的感覺
    Box(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.26f), trackShape)
            .border(1.dp, glassStroke(0.03f, 0.10f), trackShape)
            .padding(inset)
            .pillDrag(motion, options.size) {
                if (it != shown.value) {
                    choose(it)
                }
            }
    ) {
        Box(Modifier.matchParentSize().drawBehind { drawGlassPill(motion, lift.value) })
        Row(modifier = (if (compact) Modifier else Modifier.fillMaxWidth()).then(lens)) {
            val active = hovered ?: shown.value
            options.forEachIndexed { i, label ->
                SegmentLabel(
                    label = label,
                    selected = i == active,
                    onClick = { choose(i) },
                    modifier = Modifier
                        .then(if (compact) Modifier else Modifier.weight(1f))
                        .height(segmentHeight)
                        .onGloballyPositioned {
                            val x = it.positionInParent().x
                            motion.segments[i] = Segment(x, x + it.size.width)
                        }
                        .padding(horizontal = if (compact) 11.dp else 8.dp)
                )
            }
        }
    }
}

@Composable
private fun SegmentLabel(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val colors = GaugeTheme.colors
    Box(
        modifier = modifier.selectable(
            selected = selected,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.RadioButton,
            onClick = onClick
        ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = GaugeTheme.typography.caption.copy(
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold
            ),
            color = if (selected) colors.textPrimary else colors.textSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun Modifier.pillDrag(motion: PillMotion, count: Int, choose: (Int) -> Unit): Modifier {
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(choose)
    return pointerInput(count) {
        var last = 0
        detectHorizontalDragGestures(
            onDragStart = { start ->
                motion.finger = start.x
                last = motion.indexAt(start.x)
                motion.dragging = true
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            },
            onDragEnd = {
                val index = motion.indexAt(motion.finger)
                motion.dragging = false
                current(index)
            },
            onDragCancel = { motion.dragging = false }
        ) { change, _ ->
            change.consume()
            motion.finger = change.position.x
            val index = motion.indexAt(motion.finger)
            if (index != last) {
                last = index
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }
}

/** 上亮下暗(或反過來)的 1dp 邊,玻璃厚度感主要靠它。 */
private fun glassStroke(top: Float, bottom: Float): Brush =
    Brush.verticalGradient(listOf(Color.White.copy(alpha = top), Color.White.copy(alpha = bottom)))

private fun DrawScope.drawGlassPill(motion: PillMotion, lift: Float) {
    val left = motion.left.value
    val right = motion.right.value
    if (left.isNaN() || right.isNaN() || right <= left) return
    val grow = size.height * LIFT_SCALE / 2f * lift
    val topLeft = Offset(left - grow, -grow)
    val pill = Size(right - left + grow * 2f, size.height + grow * 2f)
    val corner = CornerRadius(pill.height / 2f)
    val fill = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 0.15f + 0.05f * lift), Color.White.copy(alpha = 0.05f)),
        startY = topLeft.y,
        endY = topLeft.y + pill.height
    )
    val rim = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 0.36f), Color.White.copy(alpha = 0.05f)),
        startY = topLeft.y,
        endY = topLeft.y + pill.height
    )
    drawRoundRect(fill, topLeft, pill, corner)
    drawRoundRect(rim, topLeft, pill, corner, style = Stroke(1.dp.toPx()))
}

/** 內容透鏡:膠囊底下的文字被放大、邊緣拉伸,拖曳時加上色散。 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun rememberPillLens(motion: PillMotion, lift: State<Float>): Modifier {
    val shader = remember { RuntimeShader(PILL_LENS_SHADER) }
    return Modifier.graphicsLayer {
        val left = motion.left.value
        val right = motion.right.value
        if (left.isNaN() || right.isNaN()) return@graphicsLayer
        val grow = size.height * LIFT_SCALE / 2f * lift.value
        shader.setFloatUniform("uCenter", (left + right) / 2f, size.height / 2f)
        shader.setFloatUniform("uHalf", (right - left) / 2f + grow, size.height / 2f + grow)
        shader.setFloatUniform("uZoom", 0.06f + 0.22f * lift.value)
        shader.setFloatUniform("uChroma", lift.value)
        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}

private val SwitchWidth = 51.dp
private val SwitchHeight = 31.dp
private val ThumbSize = 25.dp
private val ThumbInset = 3.dp

/**
 * 51×31 開關:可以點,也可以按住橫向拖;放開看停在哪半邊。
 * 按住時圓鈕浮起、變成半透明的玻璃泡;移動中順著方向拉長。
 */
@Composable
fun GlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val shown = rememberOptimistic(checked)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var dragging by remember { mutableStateOf(false) }
    val position = remember { Animatable(if (checked) 1f else 0f) }
    val lift = animateFloatAsState(if (pressed || dragging) 1f else 0f, LiftSpring, label = "swLift")
    val choose: (Boolean) -> Unit = { on ->
        if (on != shown.value) {
            shown.value = on
            onCheckedChange(on)
        }
    }

    LaunchedEffect(shown.value, dragging) {
        if (!dragging) position.animateTo(if (shown.value) 1f else 0f, ThumbSpring)
    }

    Box(
        modifier = modifier
            .size(width = SwitchWidth, height = SwitchHeight)
            .toggleable(
                value = shown.value,
                interactionSource = interaction,
                indication = null,
                role = Role.Switch,
                onValueChange = choose
            )
            .switchDrag(position, onDragging = { dragging = it }, choose = choose)
            .drawBehind { drawGlassSwitch(position.value, position.velocity, lift.value) }
    )
}

@Composable
private fun Modifier.switchDrag(
    position: Animatable<Float, *>,
    onDragging: (Boolean) -> Unit,
    choose: (Boolean) -> Unit
): Modifier {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(choose)
    return pointerInput(Unit) {
        val travel = (SwitchWidth - ThumbSize - ThumbInset * 2).toPx()
        var fraction = 0f
        detectHorizontalDragGestures(
            onDragStart = {
                fraction = position.value
                onDragging(true)
            },
            onDragEnd = {
                onDragging(false)
                current(fraction > 0.5f)
            },
            onDragCancel = { onDragging(false) }
        ) { change, amount ->
            change.consume()
            val next = (fraction + amount / travel).coerceIn(0f, 1f)
            if ((next > 0.5f) != (fraction > 0.5f)) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            fraction = next
            scope.launch { position.snapTo(next) }
        }
    }
}

private fun DrawScope.drawGlassSwitch(position: Float, velocity: Float, lift: Float) {
    val at = position.coerceIn(0f, 1f)
    val trackCorner = CornerRadius(size.height / 2f)
    drawRoundRect(lerp(Color.White.copy(alpha = 0.14f), SwitchOnColor, at), cornerRadius = trackCorner)
    drawRoundRect(glassStroke(0.05f, 0.18f), cornerRadius = trackCorner, style = Stroke(1.dp.toPx()))

    val base = ThumbSize.toPx()
    val stretch = (abs(velocity) * 0.04f).coerceAtMost(0.3f)
    val swell = 8.dp.toPx() * lift
    val width = base * (1f + stretch) + swell
    val height = base + swell
    val center = ThumbInset.toPx() + base / 2f + (size.width - base - ThumbInset.toPx() * 2f) * position
    val topLeft = Offset(center - width / 2f, (size.height - height) / 2f)
    val thumb = Size(width, height)
    val corner = CornerRadius(height / 2f)
    // 抬起時填色變淡,看得到底下的軌道:那就是「玻璃泡」
    val fill = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 1f - 0.55f * lift), Color.White.copy(alpha = 0.86f - 0.66f * lift)),
        startY = topLeft.y,
        endY = topLeft.y + height
    )
    drawRoundRect(Color.Black.copy(alpha = 0.18f * (1f - lift)), topLeft + Offset(0f, 1.dp.toPx()), thumb, corner)
    drawRoundRect(fill, topLeft, thumb, corner)
    drawRoundRect(
        Brush.verticalGradient(
            listOf(Color.White, Color.White.copy(alpha = 0.25f)),
            startY = topLeft.y,
            endY = topLeft.y + height
        ),
        topLeft,
        thumb,
        corner,
        style = Stroke(1.dp.toPx())
    )
}
