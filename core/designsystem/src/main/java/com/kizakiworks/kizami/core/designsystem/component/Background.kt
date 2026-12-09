package com.kizakiworks.kizami.core.designsystem.component

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** 光暈換色的淡入淡出時間。 */
private const val GLOW_FADE_MS = 600

/** 旋轉的更新間隔。光暈沒有銳利邊緣,約 20fps 看不出跳格;實機 30fps 時閒置吃掉約四分之一顆核心。 */
private const val SWING_FRAME_MS = 50L

/**
 * 四團光是一個 X 的四個端點,整個 X 繞中心左右來回轉。
 * 各飄各的版本只看得出「橘色變少又變多」,四色一起轉才讀得出方向。
 */
private const val SWING_RADIANS = (15.0 * PI / 180.0).toFloat()

/** 來回一趟(右轉到底再左轉到底再回來)幾秒。 */
private const val SWING_PERIOD_S = 12f

/** X 的中心點(佔寬高的比例)。 */
private const val PIVOT_X = 0.5f
private const val PIVOT_Y = 0.48f

/** 每團光的半徑(佔寬的比例)。再大四色會糊成一片,轉了也看不出來。 */
private const val GLOW_RADIUS = 0.75f

/** 單次最多往前推幾秒。從背景回到前景時接著原位置走,不要瞬移。 */
private const val MAX_STEP_S = 0.1f
private const val NANOS_PER_SECOND = 1_000_000_000f
private const val TWO_PI = (2.0 * PI).toFloat()

/** X 靜止時的一個端點:位置(佔寬高的比例)與 α。 */
private class GlowAnchor(val cx: Float, val cy: Float, val alpha: Float)

/**
 * 順序:左上、右上、左下、右下。
 * α 是照「平均亮度不超過原本的版本」配的,調高會讓上面的玻璃跟著發白。
 */
private val Anchors = listOf(
    GlowAnchor(0.10f, 0.18f, 0.40f),
    GlowAnchor(0.90f, 0.18f, 0.34f),
    GlowAnchor(0.10f, 0.78f, 0.32f),
    GlowAnchor(0.90f, 0.78f, 0.32f)
)

/**
 * 全域背景 + 環境光。
 *
 * 用 drawBehind 畫徑向漸層,**不用 Modifier.blur**:設計稿的光斑是 CSS blur(70px) 的圓,
 * 三段停點的 radialGradient(中心 α → 50% 處 α×0.45 → 邊緣 0)畫出來是同一個樣子,
 * 而 Modifier.blur 每幀都要跑 RenderEffect,整頁背景用它很耗電。
 *
 * 四團光會緩慢來回旋轉。為了省電:光自己一層 graphicsLayer,
 * 轉動時不重錄上面的畫面內容;環境光關閉、系統停用動畫或省電模式開啟時不跑。
 *
 * @param glows 依左上、右上、左下、右下排列的光暈色;null = 那個角落空著,全空 = 純黑底(環境光關)。
 */
@Composable
fun GaugeBackground(
    modifier: Modifier = Modifier,
    glows: List<Color?> = emptyList(),
    content: @Composable BoxScope.() -> Unit
) {
    val colors = GaugeTheme.colors
    val slots = Anchors.indices.map { glowSlot(glows.getOrNull(it)) }
    val powerSave = powerSaveMode()
    val seconds = swingSeconds(running = glows.any { it != null } && !powerSave)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgBase)
    ) {
        Spacer(
            Modifier
                .matchParentSize()
                .graphicsLayer()
                .drawBehind {
                    val angle = SWING_RADIANS * sin(TWO_PI * seconds.value / SWING_PERIOD_S)
                    val turnCos = cos(angle)
                    val turnSin = sin(angle)
                    val pivot = Offset(size.width * PIVOT_X, size.height * PIVOT_Y)
                    val radius = size.width * GLOW_RADIUS
                    Anchors.forEachIndexed { i, anchor ->
                        val (color, visible) = slots[i]
                        val a = anchor.alpha * visible.value
                        if (a <= 0.001f) return@forEachIndexed
                        val tint = color.value
                        // 用像素座標轉:用比例座標轉的話,長螢幕上 X 會被壓扁變形
                        val arm = Offset(size.width * anchor.cx, size.height * anchor.cy) - pivot
                        val center = pivot + Offset(
                            arm.x * turnCos - arm.y * turnSin,
                            arm.x * turnSin + arm.y * turnCos
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to tint.copy(alpha = a),
                                0.5f to tint.copy(alpha = a * 0.45f),
                                1f to tint.copy(alpha = 0f),
                                center = center,
                                radius = radius
                            ),
                            radius = radius,
                            center = center
                        )
                    }
                }
        )
        content()
    }
}

/** 系統省電模式。開著時背景停在原位,光暈照樣顯示。 */
@Composable
private fun powerSaveMode(): Boolean {
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var saving by remember { mutableStateOf(power?.isPowerSaveMode == true) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                saving = power?.isPowerSaveMode == true
            }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        saving = power?.isPowerSaveMode == true
        onDispose { context.unregisterReceiver(receiver) }
    }
    return saving
}

/** 旋轉用的時間軸(秒)。畫面進背景時 frame clock 會停,迴圈跟著停。 */
@Composable
private fun swingSeconds(running: Boolean): State<Float> {
    val seconds = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running) {
        if (!running || coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (isActive) {
            delay(SWING_FRAME_MS)
            val now = withFrameNanos { it }
            seconds.floatValue += ((now - last) / NANOS_PER_SECOND).coerceAtMost(MAX_STEP_S)
            last = now
        }
    }
    return seconds
}

/**
 * 一個錨點的顏色與可見度。顏色變成 null(這個錨點空出來)時保留上一個顏色、
 * 只把可見度淡到 0——如果連顏色一起往透明黑插值,中間幀會多出一層髒灰。
 */
@Composable
private fun glowSlot(target: Color?): Pair<State<Color>, State<Float>> {
    var last by remember { mutableStateOf(target ?: Color.Transparent) }
    val shown = target ?: last
    SideEffect { if (last != shown) last = shown }
    val color = animateColorAsState(shown, tween(GLOW_FADE_MS), label = "glowColor")
    val visible = animateFloatAsState(if (target != null) 1f else 0f, tween(GLOW_FADE_MS), label = "glowAlpha")
    return color to visible
}
