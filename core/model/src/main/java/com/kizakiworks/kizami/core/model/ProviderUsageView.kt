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

    fun isStale(now: Instant, pollInterval: Duration): Boolean =
        primary?.isStale(now, pollInterval) ?: false

    companion object {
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
