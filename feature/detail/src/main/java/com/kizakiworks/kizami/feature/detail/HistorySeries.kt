package com.kizakiworks.kizami.feature.detail

import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Duration
import java.time.Instant

/**
 * 歷史線要畫哪一個窗口。純函式、不碰 Android,方便單元測試。
 *
 * 為什麼要依範圍換窗口:過去一律畫 [primary](Claude / ChatGPT 是 5 小時窗口),
 * 於是「7 天」與「30 天」只是拉長查詢範圍,畫的還是同一條 5 小時鋸齒,看起來一模一樣。
 * 7 天 / 30 天要看的是週限走勢,所以改取該家的每週窗口。
 *
 * 規則:
 * - [primary] 為 null(還沒有任何資料)→ 回 null,呼叫端不過濾,維持原本的寬鬆行為。
 * - `DAY` → primary 自己的窗口(5 小時或該家的 primary)。
 * - `WEEK` / `MONTH` → 最新窗口裡不帶 scope 的 WEEKLY;找不到就退回 primary,不硬湊。
 *   帶 scope 的(例如 Claude 的 Opus 週限)不選,它只是次要資訊,見 [com.kizakiworks.kizami.core.model.ProviderUsageView.pickPrimary]。
 */
fun selectHistoryWindowKey(
    range: HistoryRange,
    primary: UsageSnapshot?,
    latestWindows: List<UsageSnapshot>
): String? {
    if (primary == null) return null
    if (range == HistoryRange.DAY) return primary.windowKey
    val weekly = latestWindows.firstOrNull { it.windowType == WindowType.WEEKLY && it.scope == null }
    return weekly?.windowKey ?: primary.windowKey
}

/**
 * 歷史資料實際涵蓋的時間長度,只在「明顯不足」時回傳,否則回 null(= 資料充足,照舊標範圍名稱)。
 *
 * 為什麼要有這個:使用者剛裝或 Grok 這類只有一個窗口的家,資料可能只有幾小時。
 * 7 天與 30 天就會畫出一模一樣的線,使用者以為是 bug。這裡把真實跨度回傳出去,
 * UI 才能誠實說「目前只有 N 天的紀錄」。
 *
 * 門檻是 `range.duration - 2 × pollInterval`:少於兩個輪詢週期的落差是正常的抓取時間差,
 * 不算不足;超過才標示。
 *
 * @param earliest 序列中最早一筆(有 utilization 的)的抓取時間;沒有任何點時為 null。
 */
fun historyCoverage(
    range: HistoryRange,
    earliest: Instant?,
    now: Instant,
    pollInterval: Duration
): Duration? {
    if (earliest == null) return null
    val span = Duration.between(earliest, now)
    if (span.isNegative) return null
    val threshold = range.duration.minus(pollInterval.multipliedBy(2))
    return span.takeIf { it < threshold }
}

/**
 * 每一點在橫軸上的位置,0 = 軸的左端([span] 之前)、1 = 現在。
 *
 * 要照時間排而不是等距:手機關機或停用同步幾小時後,等距畫法會把那段空白藏起來,
 * 看起來像用量突然跳了一段。
 */
fun historyPositions(times: List<Instant>, span: Duration, now: Instant): List<Float> {
    val length = span.toMillis().coerceAtLeast(1L)
    val start = now.minusMillis(length)
    return times.map { (Duration.between(start, it).toMillis().toFloat() / length).coerceIn(0f, 1f) }
}
