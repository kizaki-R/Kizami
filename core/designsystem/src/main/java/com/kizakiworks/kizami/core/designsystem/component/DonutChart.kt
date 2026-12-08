package com.kizakiworks.kizami.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme

/**
 * 費用頁的甜甜圈:各段品牌色、段間留約 [gap] 的缺口、**平頭**。
 *
 * 為什麼平頭:缺口是用來分段的,圓頭會把缺口吃掉一半,而且相鄰兩段的圓頭會互相頂在一起。
 * 沒有任何有效的段(空、或總和 ≤ 0)→ 只畫底軌,不要畫一圈假的。
 * 只有一段時不留缺口——一個缺口會讓人以為少了一塊。
 *
 * 缺口以弧長(dp)給、再換成角度,所以大小環的缺口看起來一樣寬。
 */
@Composable
fun DonutChart(
    segments: List<DonutSegment>,
    modifier: Modifier = Modifier,
    size: Dp = 160.dp,
    stroke: Dp = 18.dp,
    gap: Dp = 4.dp,
    contentDescription: String? = null,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val colors = GaugeTheme.colors
    val shown = segments.filter { it.value > 0.0 }
    val total = shown.sumOf { it.value }

    Box(
        modifier = modifier
            .size(size)
            .let { m ->
                if (contentDescription != null) {
                    m.clearAndSetSemantics { this.contentDescription = contentDescription }
                } else {
                    m
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(size)) {
            val strokePx = stroke.toPx()
            val diameter = this.size.minDimension - strokePx
            val topLeft = Offset((this.size.width - diameter) / 2f, (this.size.height - diameter) / 2f)
            val arcSize = Size(diameter, diameter)
            val radius = diameter / 2f

            drawArc(colors.track, 0f, 360f, false, topLeft, arcSize, style = Stroke(width = strokePx))
            if (total <= 0.0) return@Canvas

            // 缺口的弧長 → 角度:弧長 = 半徑 × 弧度
            val gapDeg = if (shown.size > 1) {
                Math.toDegrees((gap.toPx() / radius).toDouble()).toFloat()
            } else {
                0f
            }
            var start = -90f
            shown.forEach { seg ->
                val full = (seg.value / total * 360.0).toFloat()
                // 再小的段也留一點可見的寬度,不然 $0.5 的訂閱會整個消失在缺口裡
                val sweep = (full - gapDeg).coerceAtLeast(1f)
                drawArc(
                    color = seg.color,
                    startAngle = start + gapDeg / 2f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Butt)
                )
                start += full
            }
        }
        content()
    }
}

@Preview(backgroundColor = 0xFF07080C, showBackground = true)
@Composable
private fun DonutChartPreview() {
    GaugeTheme {
        DonutChart(
            segments = listOf(
                DonutSegment(20.0, Color(0xFFF4A57F)),
                DonutSegment(20.0, Color(0xFF5FD3B5)),
                DonutSegment(19.99, Color(0xFF7F9BFF)),
                DonutSegment(30.0, Color(0xFFDDE1E8))
            )
        )
    }
}
