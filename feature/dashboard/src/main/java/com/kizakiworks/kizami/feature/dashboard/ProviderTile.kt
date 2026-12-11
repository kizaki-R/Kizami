package com.kizakiworks.kizami.feature.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kizakiworks.kizami.core.designsystem.R as DsR
import com.kizakiworks.kizami.core.designsystem.component.BrandDot
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.component.GaugeSurface
import com.kizakiworks.kizami.core.designsystem.component.LinearMeter
import com.kizakiworks.kizami.core.designsystem.component.PillButton
import com.kizakiworks.kizami.core.designsystem.component.SurfaceTone
import com.kizakiworks.kizami.core.designsystem.component.Tag
import com.kizakiworks.kizami.core.designsystem.component.providerSharedBounds
import com.kizakiworks.kizami.core.designsystem.format.formatCurrency
import com.kizakiworks.kizami.core.designsystem.format.freshness
import com.kizakiworks.kizami.core.designsystem.format.resetClock
import com.kizakiworks.kizami.core.designsystem.format.resetCountdown
import com.kizakiworks.kizami.core.designsystem.format.resetCountdownShort
import com.kizakiworks.kizami.core.designsystem.format.windowLabel
import com.kizakiworks.kizami.core.designsystem.format.windowShortLabel
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.DataSource
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.ProviderState
import com.kizakiworks.kizami.core.model.ProviderUsageView
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsagePercent
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Duration
import java.time.Instant

/**
 * 儀表板的一塊磚。靜態玻璃 24dp、內距 14dp。
 *
 * 磚是**正方形**(呼叫端給 `weight(1f)` 決定寬度,這裡用 aspectRatio 鎖成 1:1):
 * 內容多寡不能改變磚的形狀,不然有三個窗口的磚會比只有一個窗口的高。
 * 內容用一個可伸縮的 Spacer 把底列壓到磚底,所以不同內容的磚底列仍然對齊。
 */
@Composable
fun ProviderTile(
    view: ProviderUsageView,
    now: Instant,
    pollInterval: Duration,
    usageDisplay: UsageDisplay,
    onClick: () -> Unit,
    onConnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val blocked = ProviderCatalog.isPolicyBlocked(view.provider)
    val broken = !blocked && (view.state.isUnhealthy || view.state.killSwitched)

    // 共享邊界放在 aspectRatio 之後:量到的是磚實際的版面大小,詳情頁展開時才會從這塊磚長出來
    GaugeSurface(
        modifier = modifier.aspectRatio(1f).providerSharedBounds("provider-${view.provider.key}"),
        shape = RoundedCornerShape(24.dp),
        tone = when {
            blocked -> SurfaceTone.Disabled
            broken -> SurfaceTone.Critical
            else -> SurfaceTone.Normal
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .clickable(onClick = onClick)
                .padding(14.dp)
        ) {
            TileHeader(view, blocked)

            when {
                blocked -> BlockedBody()
                broken -> BrokenBody(view, now, usageDisplay, onConnect)
                // 連上了但沒有主指標(例如 Antigravity 只回了 Claude/GPT 池)不能說成「尚未連接」
                view.primary == null && view.connected -> NoPrimaryBody(view, now, usageDisplay)
                view.primary == null -> EmptyBody(view, onConnect)
                else -> NormalBody(view, view.primary!!, now, pollInterval, usageDisplay)
            }
        }
    }
}

@Composable
private fun TileHeader(view: ProviderUsageView, blocked: Boolean) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography

    Row(
        modifier = Modifier.height(20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 停用中:品牌色一併拿掉,整塊讀起來就是灰的
        BrandDot(if (blocked) colors.textTertiary else Color(view.brand.dotColor), size = 8.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            text = view.brand.displayName,
            style = typography.caption.copy(fontSize = 14.sp, lineHeight = 20.sp),
            color = if (blocked) colors.textTertiary else colors.textPrimary,
            maxLines = 1
        )
        val plan = view.planName.takeUnless { blocked }
        if (plan != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = plan,
                style = typography.micro,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
        }
        // 自己記的數字要標出來:看起來跟自動抓的一樣大,但它的準確度只有使用者的記憶
        if (view.tier == SourceTier.MANUAL && view.primary != null) {
            Spacer(Modifier.width(6.dp))
            Tag(stringResource(DsR.string.ds_manual))
        }
    }
}

/**
 * 主數字 + 小字(同一條基線)。小字是主數字的另一面:已用模式講「剩 N%」、剩餘模式講「已用 N%」。
 * 小字用 `weight(1f, fill = false)` + 單行省略:磚只有約 130dp 寬,字級放大時寧可讓小字被截斷,
 * 也不要換行把磚撐高(同一列兩塊磚要等高,見 [ProviderTile])。
 * 顏色一律吃**已用值**——剩餘模式下剩 3% 的額度仍然是紅的。
 */
@Composable
private fun TileNumber(view: ProviderUsageView, primary: UsageSnapshot, display: UsageDisplay, veryStale: Boolean) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val isBalance = primary.windowType == WindowType.BALANCE
    val used = primary.utilizationPct
    // 餘額不是用量,畫百分比或條都是假資訊——直接把金額當主角
    // 很久沒更新的數字同理:秀了就是在誤導,改成「—」(見 UsageSnapshot.isVeryStale)
    val hidden = isBalance || veryStale
    val big = if (hidden) null else UsagePercent.big(used, display)
    val small = if (hidden) null else UsagePercent.small(used, display)

    Row(
        modifier = Modifier.tileDescription(view, primary, display, veryStale),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = when {
                isBalance -> formatCurrency(primary.remaining ?: 0.0, primary.currency)
                big != null -> "$big%"
                else -> "—"
            },
            style = typography.metric,
            color = if (isBalance) colors.textPrimary else colors.percentColor(used),
            maxLines = 1,
            modifier = Modifier.alignByBaseline()
        )
        if (small != null) {
            Text(
                text = stringResource(
                    if (display == UsageDisplay.USED) R.string.dashboard_small_left else R.string.dashboard_small_used,
                    small
                ),
                style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).alignByBaseline()
            )
        }
    }
}

@Composable
private fun ColumnScope.NormalBody(
    view: ProviderUsageView,
    primary: UsageSnapshot,
    now: Instant,
    pollInterval: Duration,
    usageDisplay: UsageDisplay
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val isBalance = primary.windowType == WindowType.BALANCE
    val pct = primary.utilizationPct
    // 很久沒更新:主數字「—」、環與條空掉、次要數字一併收起(它們也是舊的)。
    // 餘額型不受影響,它秀的是金額、不是百分比
    val veryStale = !isBalance && primary.isVeryStale(now)

    Spacer(Modifier.height(8.dp))

    TileNumber(view, primary, usageDisplay, veryStale)

    // veryStale 一定也算 stale:就算輪詢間隔設得很長、軟門檻沒到,倒數也不能講得像是新的
    val stale = veryStale || primary.isStale(now, pollInterval)

    if (isBalance) {
        Spacer(Modifier.height(2.dp))
        Text(
            text = windowLabel(primary),
            style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        // 把底列壓到磚底:兩塊磚高度不同時,底列仍然對齊
        Spacer(Modifier.height(10.dp))
        Spacer(Modifier.weight(1f))
        ResetFooter(primary, now, stale)
        return
    }

    // 每個窗口一列(最多三列:5 小時、每週、每月),各自帶條和倒數。磚本身是正方形(見 ProviderTile 的
    // aspectRatio),列數多寡只影響大數字與列之間的留白。絕對重置時刻放在詳情頁,磚的寬度放不下
    Spacer(Modifier.weight(1f))
    view.tileWindows.forEachIndexed { index, snapshot ->
        if (index > 0) Spacer(Modifier.height(ROW_GAP))
        val rowStale = veryStale || (index == 0 && stale) || snapshot.isStale(now, pollInterval)
        WindowRow(view, snapshot, now, rowStale, veryStale, usageDisplay)
    }
    // 只有一列(例如 Grok 只有週限額)時磚裡有空間,補上重置的絕對時刻
    view.tileWindows.singleOrNull()?.let { only ->
        resetClock(only.resetsAt, now)?.let { clock ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = clock,
                style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textTertiary,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.End
            )
        }
    }
}

private val ROW_GAP = 6.dp

/**
 * 一列:窗口短名 + 該窗口的百分比 + 細條 + 短倒數。
 * 每列自己帶百分比,5 小時與每週才能同時讀到數字(大數字只是主窗口)。
 * 過期時倒數照給但改用 warn 色:重置時刻是固定的時間點,不會因為數字舊了就變;
 * 舊的是百分比,所以很舊時百分比與條才收成「—」與空軌道。
 */
@Composable
private fun WindowRow(
    view: ProviderUsageView,
    snapshot: UsageSnapshot,
    now: Instant,
    stale: Boolean,
    veryStale: Boolean,
    usageDisplay: UsageDisplay
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val pct = snapshot.utilizationPct
    val countdown = resetCountdownShort(snapshot.resetsAt, now)
    val label = windowShortLabel(snapshot.windowType)
    val big = UsagePercent.big(pct, usageDisplay)

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = typography.micro.copy(fontWeight = FontWeight.Bold),
            color = colors.textSecondary,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 20.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = if (veryStale || big == null) "—" else "$big%",
            style = typography.micro.copy(fontWeight = FontWeight.ExtraBold, fontFeatureSettings = "tnum"),
            color = if (veryStale) colors.textTertiary else colors.percentColor(pct),
            maxLines = 1,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 32.dp)
        )
        Spacer(Modifier.width(6.dp))
        LinearMeter(
            // 傳 null 就是空軌道:沒有數字可畫,不能留著舊的長度
            pct = if (veryStale) null else UsagePercent.arc(pct, usageDisplay),
            color = colors.levelColor(pct, Color(view.brand.dotColor)),
            modifier = Modifier.weight(1f),
            height = 4.dp
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = countdown ?: "—",
            style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
            color = if (stale) colors.warn else colors.textSecondary,
            maxLines = 1,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 40.dp)
        )
    }
}

/** 餘額型(沒有百分比、沒有條)的底列:重置倒數或更新時間。 */
@Composable
private fun ResetFooter(primary: UsageSnapshot, now: Instant, stale: Boolean) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val countdown = resetCountdown(primary.resetsAt, now)
    // 沒有倒數就顯示更新時間;過期時一律顯示更新時間並用 warn 色——
    // 寧可讓人知道數字舊了,也不要用一個「3 小時後重置」把過期的數字講得很新
    val showCountdown = countdown != null && !stale

    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            GaugeIcons.Clock,
            null,
            Modifier.size(12.dp),
            tint = if (stale) colors.warn else colors.textSecondary
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = if (showCountdown) countdown!! else freshness(primary.fetchedAt, now),
            style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
            color = if (stale) colors.warn else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ColumnScope.BrokenBody(
    view: ProviderUsageView,
    now: Instant,
    display: UsageDisplay,
    onConnect: () -> Unit
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val primary = view.primary

    Spacer(Modifier.height(8.dp))

    Row(
        modifier = Modifier.height(34.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(GaugeIcons.Alert, null, Modifier.size(16.dp), tint = colors.critical)
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.dashboard_connection_issue),
            style = typography.bodyMedium,
            color = colors.critical,
            maxLines = 1
        )
    }

    // 最後一筆數字照樣給:使用者需要知道「斷線前停在哪、多久以前」才判斷得出要不要緊
    if (primary != null) {
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(
                R.string.dashboard_last_value,
                UsagePercent.big(primary.utilizationPct, display)?.let { "$it%" } ?: "—",
                freshness(primary.fetchedAt, now)
            ),
            style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }

    Spacer(Modifier.height(12.dp))
    Spacer(Modifier.weight(1f))

    // 沒有自動管道的家不可能「斷線」,但保險起見:沒有東西可重連就不放一顆會通往死路的按鈕
    if (view.hasAutomaticChannel) {
        PillButton(
            text = stringResource(R.string.dashboard_reconnect),
            onClick = onConnect,
            compact = true
        )
    }
}

/**
 * 條款不允許的家。不放任何數字(舊快照秀出來會像還在更新),只講是誰不允許。
 */
@Composable
private fun ColumnScope.BlockedBody() {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography

    Spacer(Modifier.height(8.dp))
    Text(
        text = stringResource(R.string.dashboard_blocked_title),
        style = typography.bodyMedium,
        color = colors.textSecondary,
        maxLines = 1
    )
    Spacer(Modifier.height(4.dp))
    Text(
        text = stringResource(R.string.dashboard_blocked_reason),
        style = typography.micro,
        color = colors.textSecondary
    )
}

/**
 * 主數字留「—」,不拿子範圍的數字頂替(那會被讀成這一家自己的額度)。
 * 有子範圍時在磚底用小字列出最吃緊的那一格,而且 [windowLabel] 會帶上它是誰的。
 */
@Composable
private fun ColumnScope.NoPrimaryBody(view: ProviderUsageView, now: Instant, display: UsageDisplay) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography

    Spacer(Modifier.height(8.dp))
    Text(text = "—", style = typography.metric, color = colors.textSecondary, maxLines = 1)
    Spacer(Modifier.height(2.dp))
    Text(
        text = stringResource(R.string.dashboard_no_primary),
        style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
        color = colors.textSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )

    Spacer(Modifier.height(10.dp))
    Spacer(Modifier.weight(1f))

    val other = view.secondary
        .filter { it.utilizationPct != null && !it.isVeryStale(now) }
        .maxByOrNull { it.utilizationPct ?: 0f }
        ?: return
    val pct = UsagePercent.big(other.utilizationPct, display) ?: return
    val value = stringResource(
        if (display == UsageDisplay.USED) R.string.dashboard_small_used else R.string.dashboard_small_left,
        pct
    )
    Text(
        text = "${windowLabel(other)} $value",
        style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
        color = colors.textSecondary,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun ColumnScope.EmptyBody(
    view: ProviderUsageView,
    onConnect: () -> Unit
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography

    Spacer(Modifier.height(8.dp))

    Text(
        text = stringResource(
            if (view.hasAutomaticChannel) R.string.dashboard_not_connected else R.string.dashboard_manual_only
        ),
        style = typography.bodyMedium,
        color = colors.textPrimary,
        maxLines = 1
    )
    Spacer(Modifier.height(2.dp))
    Text(
        text = stringResource(
            if (view.hasAutomaticChannel) {
                R.string.dashboard_not_connected_hint
            } else {
                R.string.dashboard_manual_only_hint
            }
        ),
        style = typography.micro,
        color = colors.textSecondary,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis
    )

    Spacer(Modifier.height(12.dp))
    Spacer(Modifier.weight(1f))

    // 只能手動的家整塊進詳情就好;只有「連得上」的才放連接鈕
    if (view.hasAutomaticChannel) {
        PillButton(
            text = stringResource(R.string.dashboard_connect),
            onClick = onConnect,
            compact = true
        )
    }
}

/**
 * 讀屏用:一塊磚念成「Claude 5 小時窗口 已使用 57%」或「…剩餘 43%」。
 * 套在主數字那一列上並清掉子節點語意——否則數字與小字會被分開念兩次。
 * 餘額型沒有百分比,不套(金額本身就是文字)。
 */
@Composable
private fun Modifier.tileDescription(
    view: ProviderUsageView,
    primary: UsageSnapshot,
    display: UsageDisplay,
    veryStale: Boolean
): Modifier {
    // 很久沒更新時主數字已是「—」,讀屏不能還念舊的百分比
    if (primary.windowType == WindowType.BALANCE || veryStale) return this
    val pct = UsagePercent.big(primary.utilizationPct, display) ?: return this
    val description = stringResource(
        if (display == UsageDisplay.USED) R.string.dashboard_ring_a11y else R.string.dashboard_ring_a11y_left,
        view.brand.displayName,
        windowLabel(primary),
        pct
    )
    return this.then(
        Modifier.clearAndSetSemantics { contentDescription = description }
    )
}

@Preview(backgroundColor = 0xFF07080C, showBackground = true, widthDp = 380)
@Composable
private fun ProviderTilePreview() {
    val now = Instant.parse("2026-07-27T15:00:00Z")
    GaugeTheme {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                Modifier.height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ProviderTile(
                    view = sampleClaude(now),
                    now = now,
                    pollInterval = Duration.ofMinutes(30),
                    usageDisplay = UsageDisplay.USED,
                    onClick = {},
                    onConnect = {},
                    modifier = Modifier.weight(1f)
                )
                ProviderTile(
                    view = sampleBroken(now),
                    now = now,
                    pollInterval = Duration.ofMinutes(30),
                    usageDisplay = UsageDisplay.REMAINING,
                    onClick = {},
                    onConnect = {},
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

private fun sampleClaude(now: Instant) =
    ProviderUsageView(
        provider = ProviderId.CLAUDE,
        planName = "Max 5x",
        primary =
        UsageSnapshot(
            provider = ProviderId.CLAUDE,
            windowType = WindowType.FIVE_HOUR,
            utilizationPct = 62.4f,
            resetsAt = now.plus(Duration.ofMinutes(134)),
            fetchedAt = now.minus(Duration.ofMinutes(3)),
            source = DataSource.AUTO
        ),
        secondary =
        listOf(
            UsageSnapshot(
                provider = ProviderId.CLAUDE,
                windowType = WindowType.WEEKLY,
                utilizationPct = 38f,
                fetchedAt = now,
                source = DataSource.AUTO
            )
        ),
        state = ProviderState(ProviderId.CLAUDE, lastSuccessAt = now),
        tier = SourceTier.SEMI_OFFICIAL,
        connected = true,
        hasAutomaticChannel = true
    )

private fun sampleBroken(now: Instant) =
    ProviderUsageView(
        provider = ProviderId.GROK,
        planName = "SuperGrok",
        primary =
        UsageSnapshot(
            provider = ProviderId.GROK,
            windowType = WindowType.WEEKLY,
            utilizationPct = 88f,
            fetchedAt = now.minus(Duration.ofDays(23)),
            source = DataSource.AUTO
        ),
        secondary = emptyList(),
        state = ProviderState(ProviderId.GROK, consecutiveFailures = 4, lastErrorKey = "endpoint_changed"),
        tier = SourceTier.SEMI_OFFICIAL,
        connected = true,
        hasAutomaticChannel = true
    )
