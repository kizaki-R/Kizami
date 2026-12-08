package com.kizakiworks.kizami.core.model

import java.time.Duration
import java.time.Instant

/** 限流窗口的種類。同一家可能同時有多個窗口(Claude:5h + 週 + 週/Opus)。 */
enum class WindowType {
    FIVE_HOUR,
    WEEKLY,
    MONTHLY,

    /** credit 池型(Kimi 會員)。 */
    CREDIT,

    /** 餘額型(DeepSeek / Kimi API),沒有百分比。 */
    BALANCE
}

/** 用量的計量單位,決定 UI 怎麼寫這個數字。 */
enum class UsageUnit {
    PERCENT,
    QUERIES,
    CREDITS,
    CURRENCY
}

enum class DataSource {
    AUTO,
    MANUAL
}

/**
 * 全 app 唯一的用量表示法。任何 connector(含手動)都只吐這個東西,
 * 所以 UI 完全不需要知道資料是從哪來的。
 *
 * @param scope 同一窗口的子範圍,例如 Claude 的 `opus` / `sonnet` 週限。null = 整體。
 * @param utilizationPct 0..100。BALANCE 型沒有這個值。
 * @param planName connector 從**同一份回應**裡順手讀到的訂閱等級(例:`Max 5x`、`Plus`)。
 *
 * 為什麼是掛在 snapshot 上而不是改 `UsageConnector` 的簽章:
 * 方案名跟用量是同一次請求、同一個 payload 讀出來的,拆成第二個回傳值等於逼每一家
 * (含手動、含根本拿不到方案名的 Gemini)都實作一個它們沒有的東西,而且 fetchUsage 一改,
 * 五個 connector × 兩條抓取路徑(背景 OkHttp / 登入 WebView)與全部測試都要跟著動。
 *
 * 這個欄位**不進 [windowKey]**——方案名一變就把歷史圖切成兩條窗口是災難;
 * 也**不進資料庫**:它在 SyncOrchestrator 就被搬進 `subscriptions` 表,
 * snapshot 只是載它一程。真的要存,代價是 Room 加欄位 + migration(現在是 version 1、
 * 沒有 fallback),而那張表本來就不是方案名該住的地方。
 */
data class UsageSnapshot(
    val provider: ProviderId,
    val windowType: WindowType,
    val scope: String? = null,
    val utilizationPct: Float? = null,
    val remaining: Double? = null,
    val total: Double? = null,
    val unit: UsageUnit = UsageUnit.PERCENT,
    val currency: String? = null,
    val resetsAt: Instant? = null,
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
    val cachedTokens: Long? = null,
    val fetchedAt: Instant,
    val source: DataSource,
    val planName: String? = null
) {
    /** 同一個窗口跨時間的穩定身分,用來挑「每個窗口的最新一筆」。 */
    val windowKey: String
        get() = buildString {
            append(provider.key)
            append('/')
            append(windowType.name)
            if (scope != null) {
                append('/')
                append(scope)
            }
        }

    fun timeUntilReset(now: Instant): Duration? =
        resetsAt?.let { Duration.between(now, it).takeIf { d -> !d.isNegative } }

    /** 資料是否已經過期到不該當真(> 2 倍輪詢間隔)。 */
    fun isStale(now: Instant, pollInterval: Duration): Boolean =
        Duration.between(fetchedAt, now) > pollInterval.multipliedBy(2)

    /**
     * 資料是否久到不能再當「現在的數字」秀(> [VERY_STALE_AFTER])。
     *
     * 為什麼跟 [isStale] 分開:isStale 只是「比輪詢慢一拍」的軟警告,換成橘色的更新時間就夠了。
     * 但端點不再回傳某個窗口時(例如 Antigravity 的 Gemini 池 10 天沒更新),fetchedAt 會停在很久以前,
     * 主數字仍是當時的 0%——再秀它就是在誤導。超過一天就改成「—」,寧可空白,不要猜的數字。
     * 門檻取一天而不是更短,因為短暫離線(通勤、飛航)不該把整個儀表板清空。
     * fetchedAt 在未來(時鐘被撥回)得到負的間隔,不會被判成過期。
     */
    fun isVeryStale(now: Instant): Boolean =
        Duration.between(fetchedAt, now) > VERY_STALE_AFTER

    companion object {
        /** 見 [isVeryStale]。`Duration` 不是編譯期常數,所以用 val 而不是 const。 */
        val VERY_STALE_AFTER: Duration = Duration.ofHours(24)
    }
}

/** 用量的健康度分級。顏色對應規則在 designsystem,這裡只管語意。 */
enum class UsageLevel {
    HEALTHY,
    WARN,
    CRITICAL;

    companion object {
        fun of(utilizationPct: Float?): UsageLevel = when {
            utilizationPct == null -> HEALTHY
            utilizationPct > 85f -> CRITICAL
            utilizationPct >= 60f -> WARN
            else -> HEALTHY
        }
    }
}
