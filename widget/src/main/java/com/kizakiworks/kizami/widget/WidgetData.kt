package com.kizakiworks.kizami.widget

import android.content.Context
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.ProviderUsageView
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first

data class WidgetEntry(
    val provider: ProviderId,
    val displayName: String,
    val dotColor: Long,
    val utilizationPct: Float?,
    val windowType: WindowType,
    val resetsAt: Instant?,
    val secondaryPct: Float?,
    val fetchedAt: Instant?,
    val stale: Boolean,
    val broken: Boolean
)

data class WidgetSnapshot(
    val entries: List<WidgetEntry>,
    val updatedAt: Instant?,
    val pinned: ProviderId? = null,
    /** 主數字顯示已用還是剩餘;狀態色與「離上限最近」的選擇仍吃已用。 */
    val usageDisplay: UsageDisplay = UsageDisplay.USED
) {
    /**
     * 主秀哪一家:使用者在設定頁釘住的那家,沒釘的話就是**離上限最近的那家**。
     * 自動模式挑的是使用者實際會關心的那一格,比「排序第一家」有用得多。
     */
    val focus: WidgetEntry?
        get() = pinned?.let { p -> entries.firstOrNull { it.provider == p } }
            ?: entries.maxByOrNull { it.utilizationPct ?: -1f }
            ?: entries.firstOrNull()
}

internal suspend fun loadWidgetData(context: Context, pinned: ProviderId? = null): WidgetSnapshot {
    val graph = DataGraph.get(context)
    val settings = graph.settings.settings.first()
    val snapshots = graph.usage.observeLatest().first()
    val states = graph.usage.observeStates().first()
    val now = Instant.now()
    val pollInterval = Duration.ofMinutes(settings.syncInterval.minutes.toLong().coerceAtLeast(30))

    val entries = settings.visibleProviders.mapNotNull { provider ->
        val own = snapshots.filter { it.provider == provider }
        val primary: UsageSnapshot? = ProviderUsageView.pickPrimary(own)
        val state = states[provider]
        // 停用中的家不上 widget:那裡沒有空間解釋原因,只留舊數字會像還在更新
        if (ProviderCatalog.isPolicyBlocked(provider)) return@mapNotNull null
        if (primary == null && state == null) return@mapNotNull null

        WidgetEntry(
            provider = provider,
            displayName = ProviderCatalog.brand(provider).displayName,
            dotColor = ProviderCatalog.brand(provider).dotColor,
            // 很久沒更新的數字不交給 widget 當主數字:改成 null 走「—」與空環,
            // 也不會被「離上限最近」的挑選選中(null 排最後)。見 UsageSnapshot.isVeryStale
            utilizationPct = primary?.takeUnless { it.isVeryStale(now) }?.utilizationPct,
            windowType = primary?.windowType ?: WindowType.FIVE_HOUR,
            resetsAt = primary?.resetsAt,
            secondaryPct = own.firstOrNull { it !== primary && it.scope == null }?.utilizationPct,
            fetchedAt = primary?.fetchedAt,
            stale = primary?.isStale(now, pollInterval) ?: false,
            broken = state?.isUnhealthy == true || state?.killSwitched == true
        )
    }

    return WidgetSnapshot(
        entries = entries,
        updatedAt = entries.mapNotNull { it.fetchedAt }.maxOrNull(),
        pinned = pinned,
        usageDisplay = settings.usageDisplay
    )
}

/**
 * 倒數只在同步時算一次,不做每分鐘刷新——widget 每分鐘更新會很耗電,
 * 而 WorkManager 最小週期本來就是 15 分鐘。
 * 所以措辭一律帶「約」,用字面化解精度問題。
 */
internal fun formatCountdown(resetsAt: Instant?, now: Instant): String? {
    if (resetsAt == null) return null
    val left = Duration.between(now, resetsAt)
    if (left.isNegative) return null
    val minutes = left.toMinutes()
    return when {
        minutes < 15 -> "soon"
        minutes < 60 -> "~${minutes}m"
        minutes < 60 * 24 -> "${minutes / 60}h ${minutes % 60}m"
        else -> "${left.toDays()}d"
    }
}
