package com.kizakiworks.kizami.core.datastore

import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.UsageDisplay
import java.time.Duration

enum class SyncInterval(val minutes: Int) {
    MIN_15(15),
    MIN_30(30),
    MIN_60(60),
    MANUAL(0);

    val duration: Duration get() = Duration.ofMinutes(minutes.toLong())

    /**
     * 判斷資料「過期」用的基準。MANUAL 的間隔是 0,拿它當基準會把所有資料都判成過期,所以退回 60 分鐘。
     * 儀表板與詳情頁共用這一個定義——兩頁對同一個數字說「舊了 / 沒舊」不一致,比都不標還糟。
     */
    val freshnessBase: Duration get() = if (this == MANUAL) Duration.ofMinutes(60) else duration

    companion object {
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
    val usageDisplay: UsageDisplay = UsageDisplay.USED
) {
    /** 依使用者排序 + 只留啟用的。 */
    val visibleProviders: List<ProviderId>
        get() = providerOrder.filter { it in enabledProviders }
}
