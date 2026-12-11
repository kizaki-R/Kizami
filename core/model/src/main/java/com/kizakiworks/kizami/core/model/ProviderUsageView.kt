package com.kizakiworks.kizami.core.model

import java.time.Duration
import java.time.Instant

/**
 * 儀表板一張卡所需的全部資訊。由 repository 組好再交給 UI——
 * ViewModel 不必知道 snapshot 是怎麼挑出來的。
 */
data class ProviderUsageView(
    val provider: ProviderId,
    val planName: String?,
    val primary: UsageSnapshot?,
    val secondary: List<UsageSnapshot>,
    val state: ProviderState,
    val tier: SourceTier,
    val connected: Boolean,
    val hasAutomaticChannel: Boolean
) {
    val brand: ProviderBrand get() = ProviderCatalog.brand(provider)

    val utilizationPct: Float? get() = primary?.utilizationPct

    val level: UsageLevel get() = UsageLevel.of(utilizationPct)

    val isBalanceOnly: Boolean get() = primary?.windowType == WindowType.BALANCE

    val isManual: Boolean get() = primary?.source == DataSource.MANUAL

    fun lastUpdated(): Instant? = primary?.fetchedAt

    /** 卡片上並排顯示的第二個窗口:沒有子範圍、有數字、和主窗口不同型別;有週限優先。 */
    val secondaryWindow: UsageSnapshot?
        get() {
            val candidates = secondary.filter {
                it.scope == null && it.utilizationPct != null && it.windowType != primary?.windowType
            }
            return candidates.firstOrNull { it.windowType == WindowType.WEEKLY } ?: candidates.firstOrNull()
        }

    /**
     * 卡片上要一列一列秀的窗口:主窗口在前,後面接其他整體窗口(沒有子範圍、有數字、型別不重複),
     * 依 5 小時 → 每週 → 每月 排,最多 [TILE_WINDOWS] 列。餘額型只有它自己。
     */
    val tileWindows: List<UsageSnapshot>
        get() {
            val main = primary ?: return emptyList()
            if (main.windowType == WindowType.BALANCE) return listOf(main)
            val order = listOf(WindowType.FIVE_HOUR, WindowType.WEEKLY, WindowType.MONTHLY, WindowType.CREDIT)
            val others = secondary
                .filter { it.scope == null && it.utilizationPct != null && it.windowType != main.windowType }
                .distinctBy { it.windowType }
                .sortedBy { order.indexOf(it.windowType).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
            return (listOf(main) + others).take(TILE_WINDOWS)
        }

    /**
     * 同心圓要畫的窗口。只在 5 小時與每週裡選;餘額型沒有百分比,維持主窗口。
     * 指定的窗口這家沒有時退回主窗口(例如 Grok 只有週限額)。
     */
    fun ringSnapshot(metric: RingMetric): UsageSnapshot? {
        val main = primary ?: return null
        if (main.windowType == WindowType.BALANCE) return main
        val pool = listOfNotNull(main, secondaryWindow).filter {
            it.windowType == WindowType.FIVE_HOUR || it.windowType == WindowType.WEEKLY
        }
        return when (metric) {
            RingMetric.FIVE_HOUR -> pool.firstOrNull { it.windowType == WindowType.FIVE_HOUR }
            RingMetric.WEEKLY -> pool.firstOrNull { it.windowType == WindowType.WEEKLY }
            RingMetric.HIGHEST -> pool.maxByOrNull { it.utilizationPct ?: -1f }
        } ?: main
    }

    fun isStale(now: Instant, pollInterval: Duration): Boolean =
        primary?.isStale(now, pollInterval) ?: false

    companion object {
        /** 一張卡最多並排幾個窗口。再多正方形的卡就塞不下,而且第四個窗口也沒有人需要天天看。 */
        const val TILE_WINDOWS = 3

        /**
         * 哪個窗口當主指標。5 小時窗口最貼近「我現在還能不能用」,
         * 所以只要有就優先;餘額型排最後,因為它根本不是「用量」。
         */
        private val priority = listOf(
            WindowType.FIVE_HOUR,
            WindowType.CREDIT,
            WindowType.WEEKLY,
            WindowType.MONTHLY,
            WindowType.BALANCE
        )

        /**
         * 沒有整體窗口(scope == null)就回傳 null,**不可以退而求其次拿子範圍的窗口**。
         * 為什麼:Gemini 的 Claude 池 scope 是 "claude"。若只剩它(Gemini 自己那池不再回傳),
         * 舊的 fallback 會把 Claude 池的 5 小時當成 Antigravity 的主數字秀出來——數字看起來合理,其實是別的池子。
         * 沒有就空白,比張冠李戴好。
         */
        fun pickPrimary(snapshots: List<UsageSnapshot>): UsageSnapshot? =
            snapshots
                // per-model 子範圍(Opus 週限)不當主指標,它是次要資訊
                .filter { it.scope == null || it.windowType == WindowType.BALANCE }
                .minByOrNull { priority.indexOf(it.windowType).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
    }
}
