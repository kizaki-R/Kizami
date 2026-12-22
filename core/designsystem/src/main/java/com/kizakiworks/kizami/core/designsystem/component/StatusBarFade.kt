package com.kizakiworks.kizami.core.designsystem.component

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 內容鑽到透明的狀態列底下時自己淡出,不在系統的狀態列上蓋任何底色(Fitz:不要動系統)。
 * 用 DstIn 遮的是內容的透明度,背後的環境光照常透出。
 *
 * [start] 與 [end] 從狀態列下緣算起。[end] 不能超過頁面自己的上邊距,否則停在頂端時第一列就被淡到。
 * 放在捲動修飾子前面,遮罩才會固定在螢幕上而不是跟著內容捲走。
 */
fun Modifier.fadeUnderStatusBar(statusBar: Dp, start: Dp = 0.dp, end: Dp = 18.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color.Black),
                startY = (statusBar + start).toPx(),
                endY = (statusBar + end).toPx()
            ),
            blendMode = BlendMode.DstIn
        )
    }
