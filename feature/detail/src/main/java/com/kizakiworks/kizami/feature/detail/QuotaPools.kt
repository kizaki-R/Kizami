package com.kizakiworks.kizami.feature.detail

import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType

/** Antigravity 把額度分成兩個共用池,畫面上也是這兩組(Gemini 模型 / Claude 與 GPT 模型)。 */
enum class QuotaPoolKind { GEMINI, CLAUDE_GPT }

/**
 * 一個池的兩個窗口。任何一個窗口可能是 null(那次回應沒帶),UI 要顯示「—」而不是補數字。
 */
data class QuotaPool(val kind: QuotaPoolKind, val fiveHour: UsageSnapshot?, val weekly: UsageSnapshot?) {
    val hasData: Boolean get() = fiveHour != null || weekly != null
}

/** Gemini connector 對「Claude 與 GPT」那一池標的 scope(見 `GeminiQuotaParser.Pool`)。 */
private const val SCOPE_CLAUDE_GPT = "claude"

/**
 * 把 Gemini 的四個快照依池分組。**只認 scope**:null = Gemini 池、`claude` = Claude 與 GPT 池,
 * 不用窗口名或順序推測——否則 Claude 池的窗口會被標成 Gemini 的(這正是要避免的)。
 * 其他 scope 不歸這兩池,略過。兩池都沒有資料時回空 list,呼叫端就退回通用的窗口清單。
 */
fun groupQuotaPools(windows: List<UsageSnapshot>): List<QuotaPool> {
    fun pick(scope: String?, type: WindowType) =
        windows.firstOrNull { it.scope == scope && it.windowType == type }

    val pools = listOf(
        QuotaPool(QuotaPoolKind.GEMINI, pick(null, WindowType.FIVE_HOUR), pick(null, WindowType.WEEKLY)),
        QuotaPool(
            QuotaPoolKind.CLAUDE_GPT,
            pick(SCOPE_CLAUDE_GPT, WindowType.FIVE_HOUR),
            pick(SCOPE_CLAUDE_GPT, WindowType.WEEKLY)
        )
    )
    return pools.takeIf { p -> p.any { it.hasData } }.orEmpty()
}
