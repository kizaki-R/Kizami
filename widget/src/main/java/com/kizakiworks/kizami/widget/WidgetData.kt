package com.kizakiworks.kizami.widget

import android.content.Context
import com.kizakiworks.kizami.core.data.DataGraph
import com.kizakiworks.kizami.core.datastore.AppLanguageStore
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.ProviderUsageView
import com.kizakiworks.kizami.core.model.UsageDisplay
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first

/** 小工具上一個窗口(一列或環)。文字都已經依 app 內語言格式化好,Glance 這邊不再處理語言。 */
data class WidgetWindow(
    val type: WindowType,
    /** 短名:5H / 週 / 月。 */
    val label: String,
    /** 已用 %;很久沒更新時為 null(畫空軌道、顯示「—」)。 */
    val usedPct: Float?,
    val countdown: String?,
    val stale: Boolean
)

data class WidgetEntry(
    val provider: ProviderId,
    val displayName: String,
    /** 放不下全名的地方(2×4 的格子)用的短名。 */
    val shortName: String,
    /** 主窗口在前,後面依 5 小時 → 每週 → 每月 排。 */
    val windows: List<WidgetWindow>,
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

    // 小工具在 receiver / worker 裡跑,沒有 Activity 幫它套語言,所以自己包一次
    val localized = AppLanguageStore.wrap(context)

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
            shortName = ProviderCatalog.brand(provider).displayName.substringBefore(' '),
            windows = windowsOf(localized, primary, own, pollInterval, now),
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

private val WINDOW_ORDER = listOf(WindowType.FIVE_HOUR, WindowType.WEEKLY, WindowType.MONTHLY, WindowType.CREDIT)

/** 主窗口 + 其他沒有子範圍、有數字、型別不重複的窗口,依 5 小時 → 每週 → 每月 排。 */
private fun windowsOf(
    context: Context,
    primary: UsageSnapshot?,
    own: List<UsageSnapshot>,
    pollInterval: Duration,
    now: Instant
): List<WidgetWindow> {
    if (primary == null) return emptyList()
    val others = own
        .filter { it !== primary && it.scope == null && it.utilizationPct != null && it.windowType != primary.windowType }
        .distinctBy { it.windowType }
        .sortedBy { WINDOW_ORDER.indexOf(it.windowType).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
    return (listOf(primary) + others).map { s ->
        WidgetWindow(
            type = s.windowType,
            label = windowLabel(context, s.windowType),
            usedPct = s.takeUnless { it.isVeryStale(now) }?.utilizationPct,
            countdown = shortCountdown(context, s.resetsAt, now),
            stale = s.isStale(now, pollInterval)
        )
    }
}

private fun windowLabel(context: Context, type: WindowType): String = context.getString(
    when (type) {
        WindowType.FIVE_HOUR -> R.string.widget_label_5h
        WindowType.WEEKLY -> R.string.widget_label_week
        WindowType.MONTHLY -> R.string.widget_label_month
        WindowType.CREDIT -> R.string.widget_label_credit
        WindowType.BALANCE -> R.string.widget_label_balance
    }
)

/** 「2 時 47 分」「3 天 4 時」。已過期或沒有重置時間回 null。小工具只在同步時重繪,所以倒數是同步當下的值。 */
internal fun shortCountdown(context: Context, resetsAt: Instant?, now: Instant): String? {
    if (resetsAt == null) return null
    val left = Duration.between(now, resetsAt)
    if (left.isNegative || left.isZero) return null
    val minutes = left.toMinutes()
    return when {
        minutes < 5 -> context.getString(R.string.widget_cd_soon)
        minutes < 60 -> context.getString(R.string.widget_cd_minutes, minutes)
        minutes < 60 * 24 -> context.getString(R.string.widget_cd_hours, minutes / 60, minutes % 60)
        else -> context.getString(R.string.widget_cd_days, left.toDays(), left.toHours() % 24)
    }
}
