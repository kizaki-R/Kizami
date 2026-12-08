package com.kizakiworks.kizami.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme

/**
 * 詳情頁的頁點:可點擊跳頁,選中只靠顏色加略大的點。
 *
 * 為什麼獨立實作、不沿用底欄的樣式:底欄是 tab 列,語意不同;兩者若共用元件,
 * 之後調其中一個會連帶動到另一個,而底欄是使用者明說不要動的東西。
 * 點本身只有 6~8dp,所以點擊區另外撐到 32dp,否則手指點不準。
 * 無 ripple:與底欄一樣安靜,不在頁點上做水波紋。
 */
@Composable
fun PageIndicator(
    count: Int,
    current: Int,
    onSelect: (Int) -> Unit,
    groupDescription: String,
    dotDescription: (Int) -> String,
    modifier: Modifier = Modifier
) {
    // 只有一頁就沒有「換頁」可言,留著只會佔位
    if (count <= 1) return

    val colors = GaugeTheme.colors
    Row(
        modifier = modifier.semantics { contentDescription = groupDescription },
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(count) { index ->
            val isSelected = index == current
            val dotColor by animateColorAsState(
                targetValue = if (isSelected) colors.textPrimary else colors.textSecondary.copy(alpha = 0.4f),
                label = "pageDotColor"
            )
            val dotSize = if (isSelected) 8.dp else 6.dp
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(index) }
                    )
                    .semantics {
                        contentDescription = dotDescription(index)
                        selected = isSelected
                        role = Role.Tab
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(dotSize).background(dotColor, CircleShape))
            }
        }
    }
}
