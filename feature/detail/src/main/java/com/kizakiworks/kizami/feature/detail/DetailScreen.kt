package com.kizakiworks.kizami.feature.detail

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kizakiworks.kizami.core.datastore.MessageCounter
import com.kizakiworks.kizami.core.designsystem.R as DsR
import com.kizakiworks.kizami.core.designsystem.component.BrandDot
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.component.GaugeSurface
import com.kizakiworks.kizami.core.designsystem.component.GhostButton
import com.kizakiworks.kizami.core.designsystem.component.GlassIconButton
import com.kizakiworks.kizami.core.designsystem.component.HairlineDivider
import com.kizakiworks.kizami.core.designsystem.component.LinearMeter
import com.kizakiworks.kizami.core.designsystem.component.PillButton
import com.kizakiworks.kizami.core.designsystem.component.PillSegmented
import com.kizakiworks.kizami.core.designsystem.component.Sparkline
import com.kizakiworks.kizami.core.designsystem.component.SurfaceTone
import com.kizakiworks.kizami.core.designsystem.component.Tag
import com.kizakiworks.kizami.core.designsystem.component.UsageRing
import com.kizakiworks.kizami.core.designsystem.component.fadeUnderStatusBar
import com.kizakiworks.kizami.core.designsystem.format.formatCurrency
import com.kizakiworks.kizami.core.designsystem.format.freshness
import com.kizakiworks.kizami.core.designsystem.format.rememberNow
import com.kizakiworks.kizami.core.designsystem.format.resetCountdown
import com.kizakiworks.kizami.core.designsystem.format.resetCountdownWithClock
import com.kizakiworks.kizami.core.designsystem.format.windowLabel
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsagePercent
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Duration
import java.time.Instant

/** 大環的直徑。 */
private val BigRingSize = 200.dp

@Composable
fun DetailScreen(
    state: DetailUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSetRange: (HistoryRange) -> Unit,
    onOpenSetup: () -> Unit,
    onBumpCounter: () -> Unit = {},
    onUndoCounter: () -> Unit = {},
    onResetCounter: () -> Unit = {},
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val now by rememberNow()
    val context = LocalContext.current
    val brand = ProviderCatalog.brand(state.provider)
    val brandColor = Color(brand.dotColor)
    val glowColor = Color(brand.glowColor)
    val statusInset = WindowInsets.statusBars.asPaddingValues()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .fadeUnderStatusBar(statusInset.calculateTopPadding(), start = (-10).dp, end = 0.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = statusInset.calculateTopPadding() + 4.dp,
            bottom = contentPadding.calculateBottomPadding() + 32.dp
        )
    ) {
        item(key = "nav") {
            DetailNav(state, brandColor, brand.displayName, onBack, onRefresh)
        }

        if (ProviderCatalog.isPolicyBlocked(state.provider)) {
            item(key = "blocked") { PolicyBlockedCard() }
            return@LazyColumn
        }

        item(key = "ring") {
            BigRing(state, brandColor, glowColor, now, state.pollInterval)
        }

        item(key = "history") {
            HistoryCard(state, brandColor, onSetRange)
        }

        // Gemini 有兩個額度池(照 Antigravity 的分組顯示);其他家,或 Gemini 還沒有池資料時,維持通用窗口清單
        val pools = state.quotaPools
        if (pools.isNotEmpty()) {
            item(key = "pools") {
                QuotaPoolsCard(pools, brandColor, now, state.usageDisplay, state.pollInterval)
            }
        } else if (state.windows.isNotEmpty()) {
            item(key = "windows") {
                GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp)) {
                    Column {
                        state.windows.forEachIndexed { index, snapshot ->
                            WindowRow(snapshot, brandColor, now, state.usageDisplay, state.pollInterval)
                            if (index != state.windows.lastIndex) HairlineDivider(inset = 16.dp)
                        }
                    }
                }
            }
        }

        if (state.supportsDiagnostics && state.connected) {
            item(key = "diagnostics") {
                QuotaDiagnosticsCard(state.diagnostics, now)
            }
        }

        if (state.showsCounter) {
            item(key = "counter") {
                MessageCounterCard(
                    counter = state.counter,
                    brandColor = brandColor,
                    now = now,
                    onBump = onBumpCounter,
                    onUndo = onUndoCounter,
                    onReset = onResetCounter
                )
            }
        }

        item(key = "actions") {
            val officialUrl = brand.usagePageUrl
            val official: (@Composable (Modifier) -> Unit)? = officialUrl?.let { url ->
                { m ->
                    GhostButton(
                        text = stringResource(R.string.detail_open_official),
                        icon = GaugeIcons.External,
                        modifier = m,
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                        }
                    )
                }
            }
            val manage: (@Composable (Modifier) -> Unit)? = if (state.hasAutomaticChannel) {
                { m ->
                    PillButton(
                        text = stringResource(
                            if (state.connected) {
                                R.string.detail_manage_connection
                            } else {
                                R.string.detail_connect
                            }
                        ),
                        icon = GaugeIcons.Link,
                        modifier = m,
                        onClick = onOpenSetup
                    )
                }
            } else {
                null
            }
            // 兩顆並排各吃一半;只有一顆就整寬
            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                official?.invoke(Modifier.weight(1f))
                manage?.invoke(Modifier.weight(1f))
            }
        }
    }
}

/** 導航列:返回 | 置中的品牌名稱 + 方案膠囊 | 刷新。置中用 Box 疊,不受兩側按鈕寬度影響。 */
@Composable
private fun DetailNav(
    state: DetailUiState,
    brandColor: Color,
    displayName: String,
    onBack: () -> Unit,
    onRefresh: () -> Unit
) {
    val colors = GaugeTheme.colors
    Box(Modifier.fillMaxWidth().height(44.dp)) {
        GlassIconButton(
            GaugeIcons.ArrowLeft,
            stringResource(R.string.detail_back),
            onBack,
            Modifier.align(Alignment.CenterStart)
        )
        Row(
            // 兩側各留 52dp,再長的方案名也不會壓到按鈕
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 52.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BrandDot(brandColor, size = 9.dp)
            Text(
                displayName,
                style = GaugeTheme.typography.title,
                color = colors.textPrimary,
                maxLines = 1
            )
            val plan = state.planName
            if (plan != null) {
                Text(
                    text = plan,
                    style = GaugeTheme.typography.micro.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.14f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            val manual = state.tier == SourceTier.MANUAL || state.isManualOnly
            if (manual && !ProviderCatalog.isPolicyBlocked(state.provider)) {
                Tag(stringResource(DsR.string.ds_manual))
            }
        }
        GlassIconButton(
            GaugeIcons.Refresh,
            stringResource(R.string.detail_refresh),
            onRefresh,
            Modifier.align(Alignment.CenterEnd)
        )
    }
}

/** 停用中的家:說清楚是誰不允許、附原文,不顯示任何舊數字。 */
@Composable
private fun PolicyBlockedCard() {
    val colors = GaugeTheme.colors
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp), tone = SurfaceTone.Disabled) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.detail_blocked_title),
                    style = GaugeTheme.typography.title,
                    color = colors.textPrimary
                )
                Text(
                    stringResource(R.string.detail_blocked_body),
                    style = GaugeTheme.typography.body,
                    color = colors.textSecondary
                )
            }
        }
        GhostButton(
            text = stringResource(R.string.detail_blocked_terms),
            icon = GaugeIcons.External,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ANTIGRAVITY_TERMS_URL))) }
            }
        )
    }
}

private const val ANTIGRAVITY_TERMS_URL = "https://antigravity.google/terms"

/** 大環 + 背後的品牌光暈 + 重置 / 更新時間那一行。 */
@Composable
private fun BigRing(
    state: DetailUiState,
    brandColor: Color,
    glowColor: Color,
    now: Instant,
    pollInterval: Duration
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val primary = state.primary
    val isBalance = primary?.windowType == WindowType.BALANCE
    // used 決定顏色;環長度與數字跟著顯示邏輯
    val used = if (isBalance) null else primary?.utilizationPct
    val display = state.usageDisplay
    val big = UsagePercent.big(used, display)
    val small = UsagePercent.small(used, display)
    val ringDescription = if (big != null && primary != null) {
        stringResource(
            if (display == UsageDisplay.USED) R.string.detail_ring_a11y_used else R.string.detail_ring_a11y_left,
            windowLabel(primary),
            big
        )
    } else {
        null
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        UsageRing(
            pct = UsagePercent.arc(used, display),
            color = colors.levelColor(used, brandColor),
            size = BigRingSize,
            stroke = 16.dp,
            contentDescription = ringDescription,
            // 光暈用 drawBehind 畫徑向漸層,不用 Modifier.blur——每幀 RenderEffect 不值得
            modifier = Modifier.drawBehind {
                // 環的半徑 100dp;光暈半徑取 0.88 倍直徑,才會露出環外而不是整團被環蓋住
                val radius = size.minDimension * 0.88f
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to glowColor.copy(alpha = 0.55f),
                        0.5f to glowColor.copy(alpha = 0.55f * 0.45f),
                        1f to Color.Transparent,
                        center = center,
                        radius = radius
                    ),
                    radius = radius,
                    center = center
                )
            }
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                when {
                    primary == null -> Text("—", style = typography.hero, color = colors.textTertiary)
                    primary.windowType == WindowType.BALANCE -> Text(
                        formatCurrency(primary.remaining ?: 0.0, primary.currency),
                        style = typography.display,
                        color = colors.textPrimary,
                        maxLines = 1
                    )
                    else -> Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = big?.toString() ?: "—",
                            style = typography.hero,
                            color = colors.percentColor(used)
                        )
                        if (big != null) {
                            Text(
                                text = "%",
                                style = typography.hero.copy(fontSize = 24.sp, lineHeight = 30.sp),
                                color = colors.percentColor(used),
                                modifier = Modifier.padding(bottom = 6.dp, start = 1.dp)
                            )
                        }
                    }
                }
                if (small != null && primary != null && primary.windowType != WindowType.BALANCE) {
                    Text(
                        text = stringResource(
                            if (display == UsageDisplay.USED) R.string.detail_pool_remaining else R.string.detail_pool_used,
                            small
                        ),
                        style = typography.caption.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary
                    )
                }
                if (primary != null) {
                    Text(
                        windowLabel(primary),
                        style = typography.caption.copy(fontWeight = FontWeight.Bold),
                        color = colors.textSecondary,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (primary == null) {
            Text(
                stringResource(if (state.windows.isEmpty()) R.string.detail_no_data else R.string.detail_no_primary),
                style = typography.body,
                color = colors.textTertiary,
                textAlign = TextAlign.Center
            )
        } else {
            // 過期就用 warn 色,並且不顯示重置倒數——過期的「3 小時後重置」會把舊數字講得很新
            val stale = primary.isStale(now, pollInterval)
            val countdown = resetCountdownWithClock(primary.resetsAt, now)?.takeIf { !stale }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (countdown != null) {
                    Text(
                        countdown,
                        style = typography.caption.copy(fontSize = 13.sp, lineHeight = 18.sp),
                        color = colors.textPrimary
                    )
                    Text("·", style = typography.caption, color = colors.textSecondary)
                }
                Text(
                    freshness(primary.fetchedAt, now),
                    style = typography.caption.copy(fontSize = 13.sp, lineHeight = 18.sp),
                    color = if (stale) colors.warn else colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun HistoryCard(
    state: DetailUiState,
    brandColor: Color,
    onSetRange: (HistoryRange) -> Unit
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val ranges = HistoryRange.entries
    val labels = ranges.map { stringResource(rangeLabel(it)) }

    GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().height(32.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.detail_history),
                    style = typography.bodyMedium,
                    color = colors.textPrimary
                )
                Spacer(Modifier.weight(1f))
                PillSegmented(
                    options = labels,
                    selectedIndex = ranges.indexOf(state.range),
                    onSelect = { onSetRange(ranges[it]) },
                    compact = true
                )
            }
            Spacer(Modifier.height(14.dp))
            Sparkline(
                values = state.history,
                positions = state.historyPositions,
                height = 120.dp,
                endColor = colors.levelColor(state.primary?.utilizationPct, brandColor)
            )
            val coverage = state.historyCoverage
            if (state.history.size >= 2) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        // 資料不足時左端改講實際最早那筆的年齡;否則「7 天前」會是假的
                        if (coverage != null) coverageAgoText(coverage) else stringResource(rangeAgoLabel(state.range)),
                        style = typography.micro.copy(fontWeight = FontWeight.Bold),
                        color = colors.textTertiary
                    )
                    Text(
                        stringResource(R.string.detail_axis_now),
                        style = typography.micro.copy(fontWeight = FontWeight.Bold),
                        color = colors.textTertiary
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (state.history.size < 2) {
                    stringResource(R.string.detail_history_empty)
                } else {
                    stringResource(R.string.detail_history_points, state.history.size)
                },
                style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textTertiary
            )
            // 標出目前畫的是哪個窗口:7 天 / 30 天看的是週限,不標的話會以為是同一條 5 小時線
            state.historyWindow?.let {
                Text(
                    stringResource(R.string.detail_history_window, windowLabel(it)),
                    style = typography.micro,
                    color = colors.textTertiary
                )
            }
            if (coverage != null) {
                Text(
                    stringResource(R.string.detail_history_partial, coverageSpanText(coverage)),
                    style = typography.micro,
                    color = colors.textSecondary
                )
            }
        }
    }
}

/** 資料不足時左端軸標的文字,例如「3 天前」或「5 小時前」。跨度最少講 1 小時,避免「0 小時前」。 */
@Composable
private fun coverageAgoText(span: Duration): String {
    val days = span.toDays()
    return if (days >= 1) {
        stringResource(R.string.detail_axis_days_ago, days)
    } else {
        stringResource(R.string.detail_axis_hours_ago, span.toHours().coerceAtLeast(1L))
    }
}

/** 資料跨度的口語說法,例如「3 天」或「5 小時」,用在不足提示那一行。 */
@Composable
private fun coverageSpanText(span: Duration): String {
    val days = span.toDays()
    return if (days >= 1) {
        stringResource(R.string.detail_span_days, days)
    } else {
        stringResource(R.string.detail_span_hours, span.toHours().coerceAtLeast(1L))
    }
}

private fun rangeLabel(range: HistoryRange): Int = when (range) {
    HistoryRange.DAY -> R.string.detail_range_day
    HistoryRange.WEEK -> R.string.detail_range_week
    HistoryRange.MONTH -> R.string.detail_range_month
}

private fun rangeAgoLabel(range: HistoryRange): Int = when (range) {
    HistoryRange.DAY -> R.string.detail_axis_day_ago
    HistoryRange.WEEK -> R.string.detail_axis_week_ago
    HistoryRange.MONTH -> R.string.detail_axis_month_ago
}

@Composable
private fun WindowRow(
    snapshot: UsageSnapshot,
    brandColor: Color,
    now: Instant,
    display: UsageDisplay,
    pollInterval: Duration
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val isBalance = snapshot.windowType == WindowType.BALANCE
    val used = if (isBalance) null else snapshot.utilizationPct
    val big = UsagePercent.big(used, display)
    val small = UsagePercent.small(used, display)
    // 同大環與池卡:過期就不講倒數,改講更新時間並用 warn 色
    val stale = snapshot.isStale(now, pollInterval)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        UsageRing(
            pct = UsagePercent.arc(used, display),
            color = colors.levelColor(used, brandColor),
            size = 30.dp,
            stroke = 4.dp
        )
        Column(Modifier.weight(1f)) {
            Text(
                windowLabel(snapshot),
                style = typography.caption.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (stale) {
                Text(
                    freshness(snapshot.fetchedAt, now),
                    style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.warn
                )
            } else {
                resetCountdownWithClock(snapshot.resetsAt, now)?.let {
                    Text(
                        it,
                        style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary
                    )
                }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = when {
                    isBalance -> formatCurrency(snapshot.remaining ?: 0.0, snapshot.currency)
                    big != null -> "$big%"
                    else -> "—"
                },
                style = typography.metricSmall,
                color = if (isBalance) colors.textPrimary else colors.percentColor(used)
            )
            if (small != null) {
                Text(
                    text = stringResource(
                        if (display == UsageDisplay.USED) R.string.detail_pool_remaining else R.string.detail_pool_used,
                        small
                    ),
                    style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textSecondary
                )
            }
        }
    }
}

/**
 * 訊息計數器。給沒有任何用量端點的家(網頁版 ChatGPT、Gemini)用。
 *
 * +1 是主角:按鈕大、位置固定,因為使用者一天會按幾十次。
 * 上限是**非官方參考值**,所以下面那行必須把這件事講出來——
 * 一個看起來精確、實際上是猜的數字,比沒有數字更糟。
 */
@Composable
private fun MessageCounterCard(
    counter: MessageCounter?,
    brandColor: Color,
    now: Instant,
    onBump: () -> Unit,
    onUndo: () -> Unit,
    onReset: () -> Unit
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val haptics = LocalHapticFeedback.current

    GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(
                stringResource(R.string.detail_counter),
                style = typography.bodyMedium,
                color = colors.textPrimary
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "${counter?.count ?: 0}",
                            style = typography.metric,
                            color = colors.textPrimary
                        )
                        Text(
                            text = " / ${counter?.cap ?: 0}",
                            style = typography.body,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = stringResource(R.string.detail_counter_messages),
                        style = typography.caption,
                        color = colors.textTertiary
                    )
                }

                PillButton(
                    text = stringResource(R.string.detail_counter_bump),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onBump()
                    },
                    icon = GaugeIcons.Plus
                )
            }

            Spacer(Modifier.height(16.dp))
            LinearMeter(
                pct = counter?.utilizationPct,
                color = colors.levelColor(counter?.utilizationPct, brandColor),
                modifier = Modifier.fillMaxWidth(),
                height = 6.dp
            )
            Spacer(Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                val countdown = counter?.let { resetCountdown(it.resetsAt, now) }
                Text(
                    text = countdown ?: stringResource(R.string.detail_counter_idle),
                    style = typography.micro,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f)
                )
                Tag(stringResource(R.string.detail_counter_unofficial), tint = colors.warn)
            }

            Spacer(Modifier.height(14.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostButton(
                    text = stringResource(R.string.detail_counter_undo),
                    onClick = onUndo,
                    modifier = Modifier.weight(1f)
                )
                GhostButton(
                    text = stringResource(R.string.detail_counter_reset),
                    onClick = onReset,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
