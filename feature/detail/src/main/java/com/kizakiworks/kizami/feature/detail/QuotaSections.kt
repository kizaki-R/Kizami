package com.kizakiworks.kizami.feature.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kizakiworks.kizami.connector.api.KeyType
import com.kizakiworks.kizami.connector.api.QuotaBucketDiagnostic
import com.kizakiworks.kizami.connector.api.QuotaDiagnostics
import com.kizakiworks.kizami.connector.api.ResponseShape
import com.kizakiworks.kizami.core.designsystem.component.GaugeSurface
import com.kizakiworks.kizami.core.designsystem.component.HairlineDivider
import com.kizakiworks.kizami.core.designsystem.component.Tag
import com.kizakiworks.kizami.core.designsystem.component.UsageRing
import com.kizakiworks.kizami.core.designsystem.format.freshness
import com.kizakiworks.kizami.core.designsystem.format.resetCountdownWithClock
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsagePercent
import com.kizakiworks.kizami.core.model.UsageSnapshot
import java.time.Duration
import java.time.Instant
import java.util.Locale

private const val NONE = "—"

/**
 * Gemini 詳情的「兩個額度池 × 兩個窗口」。標題與窗口名刻意照 Antigravity 自己的畫面寫
 * (Gemini models / Claude and GPT models;5 小時 / 每週),擁有者可以直接並排對照。
 *
 * 主數字與小字依「顯示邏輯」:預設主數字是已用 %、小字「剩 N%」(Antigravity 自己講的是剩餘,
 * 想並排對照的人可以在設定切成剩餘)。換算一律走 [UsagePercent],不在這裡自己 `100 - x`。
 */
@Composable
fun QuotaPoolsCard(
    pools: List<QuotaPool>,
    brandColor: Color,
    now: Instant,
    display: UsageDisplay,
    pollInterval: Duration
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp)) {
        Column {
            pools.forEachIndexed { index, pool ->
                Text(
                    text = stringResource(poolTitle(pool.kind)),
                    style = typography.caption.copy(fontWeight = FontWeight.Bold),
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = if (index == 0) 14.dp else 10.dp)
                )
                PoolWindowRow(stringResource(R.string.detail_pool_five_hour), pool.fiveHour, brandColor, now, display, pollInterval)
                HairlineDivider(inset = 16.dp)
                PoolWindowRow(stringResource(R.string.detail_pool_weekly), pool.weekly, brandColor, now, display, pollInterval)
                if (index != pools.lastIndex) HairlineDivider(inset = 0.dp)
            }
        }
    }
}

private fun poolTitle(kind: QuotaPoolKind): Int = when (kind) {
    QuotaPoolKind.GEMINI -> R.string.detail_pool_gemini
    QuotaPoolKind.CLAUDE_GPT -> R.string.detail_pool_claude_gpt
}

@Composable
private fun PoolWindowRow(
    label: String,
    snapshot: UsageSnapshot?,
    brandColor: Color,
    now: Instant,
    display: UsageDisplay,
    pollInterval: Duration
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    // used 決定顏色;數字與環長度跟著顯示邏輯
    val used = snapshot?.utilizationPct
    // 過期的池窗口不能再講「N 小時後重置」——那是舊快照的倒數,會把舊數字講得很新(同大環的處理)
    val stale = snapshot != null && snapshot.isStale(now, pollInterval)
    val big = UsagePercent.big(used, display)
    val small = UsagePercent.small(used, display)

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
                label,
                style = typography.caption.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (stale) {
                snapshot?.let {
                    Text(
                        freshness(it.fetchedAt, now),
                        style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.warn
                    )
                }
            } else {
                resetCountdownWithClock(snapshot?.resetsAt, now)?.let {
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
                text = big?.let { "$it%" } ?: NONE,
                style = typography.metricSmall,
                color = colors.percentColor(used)
            )
            small?.let {
                Text(
                    text = stringResource(
                        if (display == UsageDisplay.USED) R.string.detail_pool_remaining else R.string.detail_pool_used,
                        it
                    ),
                    style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textSecondary
                )
            }
        }
    }
}

/**
 * 診斷區塊:parser 從回應裡讀到的每個 bucket 的原始值。預設收合,屬於次要資訊。
 *
 * 資料只活在記憶體(connector 持有),行程一死就是 null——所以空狀態直接說「尚無診斷資料」,
 * 不顯示任何舊值或補的值。
 */
@Composable
fun QuotaDiagnosticsCard(diagnostics: QuotaDiagnostics?, now: Instant) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    var expanded by rememberSaveable { mutableStateOf(false) }

    GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp)) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.detail_diag_title),
                    style = typography.bodyMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    stringResource(if (expanded) R.string.detail_diag_hide else R.string.detail_diag_show),
                    style = typography.micro.copy(fontWeight = FontWeight.Bold),
                    color = colors.textSecondary
                )
            }
            if (expanded) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                    Text(
                        stringResource(R.string.detail_diag_hint),
                        style = typography.micro,
                        color = colors.textTertiary
                    )
                    Spacer(Modifier.height(10.dp))
                    if (diagnostics == null) {
                        Text(
                            stringResource(R.string.detail_diag_empty),
                            style = typography.caption,
                            color = colors.textSecondary
                        )
                    } else {
                        DiagnosticsBody(diagnostics, now)
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsBody(diagnostics: QuotaDiagnostics, now: Instant) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    Text(
        stringResource(R.string.detail_diag_fetched, freshness(diagnostics.fetchedAt, now)),
        style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
        color = colors.textSecondary
    )
    Text(
        stringResource(R.string.detail_diag_hosts, diagnostics.hosts.joinToString(" + ").ifEmpty { NONE }),
        style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
        color = colors.textSecondary
    )
    if (diagnostics.buckets.isEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.detail_diag_no_buckets),
            style = typography.caption,
            color = colors.textSecondary
        )
    }
    diagnostics.buckets.forEach { bucket ->
        Spacer(Modifier.height(10.dp))
        HairlineDivider(inset = 0.dp)
        Spacer(Modifier.height(10.dp))
        BucketBlock(bucket)
    }
    ShapesBlock(diagnostics.shapes)
}

@Composable
private fun BucketBlock(bucket: QuotaBucketDiagnostic) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            bucket.bucketId ?: NONE,
            style = typography.caption.copy(fontWeight = FontWeight.Bold),
            color = colors.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Tag(
            stringResource(if (bucket.stored) R.string.detail_diag_stored else R.string.detail_diag_not_stored),
            tint = if (bucket.stored) colors.ok else colors.textTertiary
        )
    }
    val lines = listOf(
        stringResource(R.string.detail_diag_group, bucket.groupName ?: NONE),
        stringResource(R.string.detail_diag_bucket_name, bucket.bucketName ?: NONE),
        stringResource(R.string.detail_diag_window, bucket.window ?: NONE),
        stringResource(R.string.detail_diag_fraction, bucket.remainingFractionRaw ?: NONE),
        stringResource(R.string.detail_diag_used, bucket.usedPct?.let { String.format(Locale.US, "%.1f", it) } ?: NONE),
        stringResource(R.string.detail_diag_reset, bucket.resetTimeRaw ?: NONE),
        stringResource(R.string.detail_diag_host, bucket.host.ifEmpty { NONE })
    )
    lines.forEach {
        Text(it, style = typography.micro, color = colors.textSecondary)
    }
}

/**
 * 回應結構(只有型別、計數與骨架,沒有值)。收合放在 bucket 清單下面:它是「bucket 對不上」時才要看的第二層。
 * 每個 host 各一份——某個 host 整池缺席時,看得出是它回的結構裡沒有那池,還是結構被改了被靜默丟掉。
 */
@Composable
private fun ShapesBlock(shapes: List<ResponseShape>) {
    if (shapes.isEmpty()) return
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    var expanded by rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.height(10.dp))
    HairlineDivider(inset = 0.dp)
    Spacer(Modifier.height(10.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .clickable { expanded = !expanded },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(R.string.detail_diag_shape_title),
            style = typography.caption.copy(fontWeight = FontWeight.Bold),
            color = colors.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Text(
            stringResource(if (expanded) R.string.detail_diag_hide else R.string.detail_diag_show),
            style = typography.micro.copy(fontWeight = FontWeight.Bold),
            color = colors.textSecondary
        )
    }
    if (expanded) {
        shapes.forEach { shape ->
            Spacer(Modifier.height(10.dp))
            ShapeBlock(shape)
        }
    }
}

@Composable
private fun ShapeBlock(shape: ResponseShape) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    Text(
        stringResource(R.string.detail_diag_host, shape.host.ifEmpty { NONE }),
        style = typography.caption.copy(fontWeight = FontWeight.Bold),
        color = colors.textPrimary
    )
    // 這行是整個診斷最想回答的問題:這次回應裡到底有沒有 Gemini 池
    if (!shape.geminiPoolSeen) {
        Text(
            stringResource(R.string.detail_diag_no_gemini_pool),
            style = typography.caption,
            color = colors.warn
        )
    }
    Text(
        stringResource(R.string.detail_diag_shape_counts, shape.groupCount, shape.nonObjectGroups, shape.nonArrayBucketGroups),
        style = typography.micro,
        color = colors.textSecondary
    )
    Text(
        stringResource(R.string.detail_diag_shape_root_keys, formatKeys(shape.rootKeys)),
        style = typography.micro,
        color = colors.textSecondary
    )
    shape.responseKeys?.let { keys ->
        Text(
            stringResource(R.string.detail_diag_shape_response_keys, formatKeys(keys)),
            style = typography.micro,
            color = colors.textSecondary
        )
    }
    shape.groups.forEach { group ->
        Text(
            stringResource(
                R.string.detail_diag_shape_group,
                group.displayName ?: NONE,
                group.bucketCount,
                group.bucketKeys.joinToString(", ").ifEmpty { NONE }
            ),
            style = typography.micro,
            color = colors.textSecondary
        )
    }
    Spacer(Modifier.height(6.dp))
    Text(
        stringResource(R.string.detail_diag_shape_skeleton),
        style = typography.micro,
        color = colors.textTertiary
    )
    Text(
        shape.skeleton.ifEmpty { NONE },
        style = typography.micro.copy(fontFamily = FontFamily.Monospace),
        color = colors.textSecondary
    )
}

private fun formatKeys(keys: List<KeyType>): String =
    keys.joinToString(", ") { "${it.key}:${it.type}" }.ifEmpty { NONE }
