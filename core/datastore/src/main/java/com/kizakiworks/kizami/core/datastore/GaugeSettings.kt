package com.kizakiworks.kizami.core.datastore

import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.RingMetric
import com.kizakiworks.kizami.core.model.UsageDisplay
import java.time.Duration

/** 自動同步的間隔。「關閉」不在這裡,是獨立的 [GaugeSettings.autoSync] 開關。 */
enum class SyncInterval(val minutes: Int) {
    MIN_5(5),
    MIN_15(15),
    MIN_30(30),
    MIN_60(60);

    val duration: Duration get() = Duration.ofMinutes(minutes.toLong())

    companion object {
        /** 認不得的值(含舊版「手動」存的 0)退回 30 分。 */
        fun fromMinutes(m: Int): SyncInterval = entries.firstOrNull { it.minutes == m } ?: MIN_30
    }
}

enum class ThemeMode {
    /** 深黑灰 #0B0C0E。 */
    OBSIDIAN,

    /** AMOLED 純黑 #000000。 */
    MIDNIGHT
}

enum class CardDensity {
    COMFORTABLE,
    COMPACT
}

data class GaugeSettings(
    /** 自動同步總開關。關掉就完全不在背景抓,只剩手動刷新;[syncInterval] 保留著,重新打開時沿用。 */
    val autoSync: Boolean = true,
    val syncInterval: SyncInterval = SyncInterval.MIN_30,
    val wifiOnly: Boolean = false,
    val theme: ThemeMode = ThemeMode.OBSIDIAN,
    val density: CardDensity = CardDensity.COMFORTABLE,
    val notifyThreshold80: Boolean = true,
    val notifyThreshold95: Boolean = true,
    val notifyReset: Boolean = false,
    val notifyBilling: Boolean = true,
    val enabledProviders: Set<ProviderId> = setOf(ProviderId.CLAUDE),
    val providerOrder: List<ProviderId> = ProviderCatalog.defaultOrder,
    val onboarded: Boolean = false,
    /**
     * 常駐前景服務:把 app 釘在背景活著,讓同步穩定跑、session cookie 能持續滾新。
     * 預設開——背景同步靠它才穩定。
     * 代價是一個常駐通知,所以留一個開關讓不想要的人關掉(關掉就退回 WorkManager)。
     */
    val keepAliveService: Boolean = true,
    /**
     * 顯示邏輯:主數字顯示已用還是剩餘。預設 USED = 舊行為,所以升級上來的使用者看不到任何變化。
     * 只影響「怎麼呈現」:通知門檻、顏色分級、歷史圖全部仍以已用 % 為準。
     */
    val usageDisplay: UsageDisplay = UsageDisplay.USED,
    /** 最上方同心圓畫哪個窗口。預設取兩者較高的,因為那才是會先撞到的上限。 */
    val ringMetric: RingMetric = RingMetric.HIGHEST,
    /**
     * 首次開啟導覽看過了沒。預設 true:設定還沒從磁碟讀進來的那一瞬間不能先閃出導覽。
     * 真正的初值見 [tourSeenFrom]。
     */
    val tourSeen: Boolean = true,
    /** 「稍後再說」之後,這個時間(epoch 毫秒)以前不再為通知權限彈窗。 */
    val notificationNagAfter: Long = 0L,
    /** 同上,背景執行(電池最佳化)。 */
    val batteryNagAfter: Long = 0L
) {
    /**
     * 判斷資料「過期」用的基準。自動同步關掉時間隔沒有意義,拿 0 當基準會把所有資料都判成過期,
     * 所以退回 60 分鐘。儀表板與詳情頁共用這一個定義——兩頁對同一個數字說「舊了 / 沒舊」
     * 不一致,比都不標還糟。
     *
     * 間隔設得比 [SLOWEST_POLL_MINUTES] 短時以它為準:那幾家本來就不准抓那麼勤,
     * 照 5 分鐘算的話,一切正常的資料也會一直被標成舊的。
     */
    val freshnessBase: Duration
        get() = Duration.ofMinutes(
            if (autoSync) maxOf(syncInterval.minutes.toLong(), SLOWEST_POLL_MINUTES) else MANUAL_FRESHNESS_MINUTES
        )

    /** 背景常駐服務該不該跑:要自動同步,而且使用者沒關掉常駐。 */
    val runsMonitorService: Boolean get() = onboarded && autoSync && keepAliveService

    /** 依使用者排序 + 只留啟用的。 */
    val visibleProviders: List<ProviderId>
        get() = providerOrder.filter { it in enabledProviders }

    private companion object {
        const val MANUAL_FRESHNESS_MINUTES = 60L

        /** 各家 `minPollInterval` 最長的一個(Grok 20 分)。這一層不認識 connector,所以寫死。 */
        const val SLOWEST_POLL_MINUTES = 20L
    }
}
