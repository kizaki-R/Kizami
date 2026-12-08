package com.kizakiworks.kizami.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme

/** 狀態燈點。**只有這裡**會出現綠色。 */
@Composable
fun StatusDot(
    utilizationPct: Float?,
    modifier: Modifier = Modifier,
    size: Dp = 6.dp
) {
    val colors = GaugeTheme.colors
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.dot(utilizationPct))
    )
}

/** 卡片左上的品牌識別點。品牌色已降飽和,只給 4dp。 */
@Composable
fun BrandDot(color: Color, modifier: Modifier = Modifier, size: Dp = 6.dp) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
    )
}

/**
 * 段落標題。不轉大寫、不拉字距:
 * 標題是「方案」「Provider」這種一般大小寫,13sp / 700 / textSecondary。
 */
@Composable
fun Overline(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = GaugeTheme.colors.textSecondary
) {
    Text(
        text = text,
        style = GaugeTheme.typography.caption.copy(fontSize = 13.sp, lineHeight = 18.sp),
        color = color,
        modifier = modifier,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Overline(title)
        trailing?.invoke()
    }
}

/**
 * 全圓角的主要動作按鈕:**白底**、`onAccent` 字。
 * 一個畫面裡它就是唯一該先被看到的東西,所以是整個介面最亮的實色。
 * `compact` 給磚裡的「重新連接」:32dp 高、12sp。
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    compact: Boolean = false
) {
    val colors = GaugeTheme.colors
    val alpha = if (enabled) 1f else 0.4f
    Row(
        modifier = modifier
            .height(if (compact) 32.dp else 50.dp)
            .clip(CircleShape)
            .background(colors.accent.copy(alpha = alpha))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 14.dp else 22.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(if (compact) 14.dp else 16.dp), tint = colors.onAccent)
        }
        Text(
            text,
            style = GaugeTheme.typography.bodyMedium.let {
                if (compact) it.copy(fontSize = 12.sp, lineHeight = 16.sp) else it
            },
            color = colors.onAccent,
            maxLines = 1
        )
    }
}

/** 次要動作:**玻璃膠囊**(White 10% 填、White 18% 邊框、白字),不搶主按鈕。 */
@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = GaugeTheme.colors.textPrimary,
    icon: ImageVector? = null
) {
    val colors = GaugeTheme.colors
    Row(
        modifier = modifier
            .height(50.dp)
            .clip(CircleShape)
            .background(colors.glass)
            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(15.dp), tint = tint)
        Text(text, style = GaugeTheme.typography.bodyMedium, color = tint, maxLines = 1)
    }
}

/** 只有圖示的小圓鈕(刷新之類)。觸控目標維持 48dp,視覺只有 34dp。 */
@Composable
fun IconTapTarget(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = GaugeTheme.colors.textSecondary
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription, Modifier.size(19.dp), tint = tint)
    }
}

/** 設定頁與詳情頁通用的一列。 */
@Composable
fun GaugeRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val colors = GaugeTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = GaugeTheme.typography.body, color = colors.textPrimary)
            if (subtitle != null) {
                Text(subtitle, style = GaugeTheme.typography.micro, color = colors.textTertiary)
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun HairlineDivider(modifier: Modifier = Modifier, inset: Dp = 18.dp) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(start = inset)
            .height(1.dp)
            .background(GaugeTheme.colors.divider)
    )
}

/** 空狀態。不放插圖、不放 emoji——一句話說清楚,然後給一個動作。 */
@Composable
fun EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null
) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, style = GaugeTheme.typography.title, color = GaugeTheme.colors.textPrimary)
        Text(
            body,
            style = GaugeTheme.typography.body,
            color = GaugeTheme.colors.textTertiary,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        action?.invoke()
    }
}

/** 資訊標籤:手動 / 估算 / 參考價 這類誠實標示。 */
@Composable
fun Tag(
    text: String,
    modifier: Modifier = Modifier,
    tint: Color = GaugeTheme.colors.textTertiary
) {
    Text(
        text = text,
        style = GaugeTheme.typography.micro,
        color = tint,
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(tint.copy(alpha = 0.10f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Preview(backgroundColor = 0xFF07080C, showBackground = true, widthDp = 360)
@Composable
private fun PrimitivesPreview() {
    GaugeTheme {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatusDot(20f)
                StatusDot(70f)
                StatusDot(92f)
                StatusDot(null)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Connect", {}, icon = GaugeIcons.Link)
                GhostButton("Later", {})
            }
            Tag("MANUAL")
        }
    }
}
