package com.kizakiworks.kizami.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme

/**
 * 用量歷史的折線。白色 2.5dp 折線、**不填面積**;
 * 25/50/75% 三條淡格線給「大概在哪」的參照,[threshold] 處一條 warn 虛線。
 *
 * @param values 0..100 的百分比,依時間排序。
 * @param positions 每個值在橫軸上的位置(0..1),與 [values] 等長。
 * @param color 折線色(預設白)。
 * @param endColor 最後一點的實心色,通常傳該家品牌色;白色外框讓它在折線上跳出來。
 * @param threshold 警戒線的百分比;null 不畫。
 */
@Composable
fun Sparkline(
    values: List<Float>,
    positions: List<Float>,
    modifier: Modifier = Modifier,
    height: Dp = 72.dp,
    color: Color = GaugeTheme.colors.textPrimary,
    endColor: Color = color,
    threshold: Float? = 80f
) {
    val colors = GaugeTheme.colors

    if (values.size < 2) {
        Box(
            modifier
                .fillMaxWidth()
                .height(height),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.fillMaxWidth().height(1.dp)) {
                drawLine(
                    color = colors.divider,
                    start = Offset(0f, 0f),
                    end = Offset(size.width, 0f),
                    strokeWidth = 1.dp.toPx()
                )
            }
        }
        return
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
    ) {
        // 左右各留一個終點圓的半徑,不然最後一點會被畫布邊緣切掉一半
        val pad = 5.dp.toPx()
        fun x(i: Int) = pad + positions[i] * (size.width - pad * 2)

        // 固定 0–100 的縱軸:自動縮放會讓 3% 的波動看起來像雪崩
        fun y(v: Float) = size.height - (v.coerceIn(0f, 100f) / 100f) * size.height

        listOf(25f, 50f, 75f).forEach { g ->
            drawLine(
                color = Color.White.copy(alpha = 0.08f),
                start = Offset(0f, y(g)),
                end = Offset(size.width, y(g)),
                strokeWidth = 1.dp.toPx()
            )
        }

        if (threshold != null) {
            drawLine(
                color = colors.warn.copy(alpha = 0.6f),
                start = Offset(0f, y(threshold)),
                end = Offset(size.width, y(threshold)),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            )
        }

        val line = Path().apply {
            moveTo(x(0), y(values.first()))
            values.forEachIndexed { i, v -> if (i > 0) lineTo(x(i), y(v)) }
        }

        drawPath(
            path = line,
            color = color,
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // 最新一點:品牌色實心 + 白色外框,讓「現在在哪」一眼看得到
        val end = Offset(x(values.lastIndex), y(values.last()))
        drawCircle(color = Color.White, radius = 5.dp.toPx() / 2f + 2.dp.toPx(), center = end)
        drawCircle(color = endColor, radius = 5.dp.toPx() / 2f, center = end)
    }
}
