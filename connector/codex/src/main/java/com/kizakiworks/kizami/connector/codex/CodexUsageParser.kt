package com.kizakiworks.kizami.connector.codex

import com.kizakiworks.kizami.core.model.DataSource
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.UsageUnit
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * `GET https://chatgpt.com/backend-api/wham/usage` 的回應解析(Codex CLI 的用量端點)。
 *
 * 這個端點**只涵蓋 Codex**,不含網頁版 ChatGPT 聊天的用量——網頁版沒有任何端點,
 * 那部分走手動計數。所以這張卡代表的是「Codex 額度」而不是「ChatGPT 全部額度」。
 *
 * 實機驗證過的形狀是 `rate_limit`(單數)底下掛 `primary_window` / `secondary_window`;
 * 舊的 `rate_limits` / `primary` / `secondary` 一併留著,因為我們不知道哪個帳號、哪個日期
 * 會回哪一種,而同時讀兩種不花任何代價。
 *
 * 兩個窗口誰是 5 小時、誰是週限,只要回應帶了窗口長度就以長度為準——欄位名曾經對調過,
 * 長度不會騙人。
 */
object CodexUsageParser {

    /** 沒有哪個窗口會超過一年;比這更久的重置倒數一定是認錯欄位。 */
    private const val MAX_RESET_SECONDS = 366 * 86_400.0

    private val json = Json { ignoreUnknownKeys = true }

    /** 每個窗口的別名與「連長度都沒給時」的歸類。順序即優先序,新名字排前面。 */
    private val windowSlots = listOf(
        WindowSlot(listOf("primary_window", "primary"), WindowType.FIVE_HOUR),
        WindowSlot(listOf("secondary_window", "secondary"), WindowType.WEEKLY)
    )

    fun isJsonObject(body: String): Boolean =
        runCatching { json.parseToJsonElement(body) is JsonObject }.getOrDefault(false)

    private data class WindowSlot(val keys: List<String>, val fallback: WindowType)

    fun parse(body: String, fetchedAt: Instant): List<UsageSnapshot>? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val container = root.obj("rate_limit") ?: root.obj("rate_limits") ?: root
        val plan = prettyPlanName(root.planType())

        val windows = windowSlots.mapNotNull { slot ->
            val window = slot.keys.firstNotNullOfOrNull { container.obj(it) } ?: return@mapNotNull null
            val percent = window.percent() ?: return@mapNotNull null

            UsageSnapshot(
                provider = ProviderId.CHATGPT,
                windowType = window.windowType(slot.fallback),
                utilizationPct = percent.toFloat().coerceIn(0f, 100f),
                unit = UsageUnit.PERCENT,
                resetsAt = window.resetsAt(fetchedAt).takeUnless { window.notStarted(percent) },
                fetchedAt = fetchedAt,
                source = DataSource.AUTO,
                planName = plan
            )
        }

        return (windows + listOfNotNull(root.balance(fetchedAt, plan))).ifEmpty { null }
    }

    /**
     * `plan_type` 就掛在 payload 根上,以前刻意跳過是因為 [UsageSnapshot] 沒有地方放。
     *
     * 這裡跟 Claude 不一樣,是直接蓋在 snapshot 上而不是另外回一個 `Parsed`:Claude 的
     * `subscriptionType` 早就有呼叫端在讀,這邊沒有——為了一個欄位多包一層回傳型別,
     * 只會讓 connector 那條路多一次拆包。
     */
    private fun JsonObject.planType(): String? = text("plan_type") ?: text("planType") ?: text("plan")

    /**
     * `plus` → `Plus`。刻意只做「每個字首大寫」而不是像 Claude 那樣列舉已知方案:
     * 這個端點的方案字串我們只實機看過 `plus`,寫死一張表只會讓沒見過的等級變成 null,
     * 而原樣顯示一個對得上官網的字比沒有方案名有用。
     */
    internal fun prettyPlanName(planType: String?): String? = planType
        ?.split('_', ' ')
        ?.filter { it.isNotBlank() }
        ?.takeIf { it.isNotEmpty() }
        ?.joinToString(" ") { word -> word.lowercase().replaceFirstChar { it.uppercase() } }

    /**
     * `credits.balance` 是儲值餘額,跟限流窗口是兩回事,所以它自成一張 BALANCE 卡而不是塞進窗口裡。
     * 沒儲值的帳號根本不會有 `credits`,那是「沒有這張卡」,不是解析失敗。
     */
    private fun JsonObject.balance(fetchedAt: Instant, plan: String?): UsageSnapshot? {
        val credits = obj("credits") ?: return null
        val amount = credits.num("balance") ?: return null

        return UsageSnapshot(
            provider = ProviderId.CHATGPT,
            windowType = WindowType.BALANCE,
            remaining = amount,
            unit = UsageUnit.CURRENCY,
            currency = credits.text("currency") ?: "USD",
            fetchedAt = fetchedAt,
            source = DataSource.AUTO,
            planName = plan
        )
    }

    /**
     * `used_percent` 已確認就是 0..100,所以**不能**對它套「小於 1 就是比例」的猜測——
     * 用掉 0.4% 的人會被畫成 40%。其餘別名沒有實機佐證,兩種刻度都繼續吃。
     */
    private fun JsonObject.percent(): Double? {
        num("used_percent")?.let { return it }
        num("usage_percent", "percent", "utilization")?.let {
            return if (it in 0.0..1.0) it * 100 else it
        }
        val used = num("used", "used_requests")
        val limit = num("limit", "total", "max_requests")
        return if (used != null && limit != null && limit > 0) used / limit * 100 else null
    }

    /**
     * 用窗口長度分類:≤ 12 小時算 5 小時窗口,兩週以內算週限,更長的(30 天)算月限。
     * 沒給長度時才退回欄位名的推測。
     *
     * `limit_window_seconds` 是 openai/codex 原始碼裡這個端點的正式欄位名。少讀它的話,
     * 第一個窗口就是週限的帳號會被標成 5 小時。
     */
    private fun JsonObject.windowType(fallback: WindowType): WindowType {
        val minutes = lengthSeconds()?.div(60)
        return when {
            minutes == null -> fallback
            minutes <= 12 * 60 -> WindowType.FIVE_HOUR
            minutes <= 14 * 24 * 60 -> WindowType.WEEKLY
            else -> WindowType.MONTHLY
        }
    }

    /**
     * 窗口還沒開始:一點都沒用,而且「剩餘時間」等於整個窗口的長度。
     *
     * 這時端點給的重置時刻是「現在 + 5 小時」,每次抓都往後移(實機看過),畫出來就是一個
     * 永遠停在 5 小時的假倒數。寧可空白。留一分鐘的餘裕給伺服器自己的取整。
     */
    private fun JsonObject.notStarted(percent: Double): Boolean {
        val length = lengthSeconds() ?: return false
        val left = num("reset_after_seconds") ?: return false
        return percent <= 0.0 && left >= length - 60
    }

    /**
     * 重置時刻。回應同時帶絕對值(`reset_at`)與相對值(`reset_after_seconds`)時**一律用絕對值**:
     * 相對值加上「現在」每次都差幾百毫秒,通知會把同一個窗口當成新窗口而重複提醒。
     */
    private fun JsonObject.resetsAt(now: Instant): Instant? {
        // `reset_at` 是 epoch **秒**;秒與毫秒用量級分辨,ISO 字串再兜一層。0 或負數等於沒給
        val absolute = num("reset_at", "resets_at")?.toLong()?.takeIf { it > 0 }
            ?.let { if (it > 100_000_000_000L) Instant.ofEpochMilli(it) else Instant.ofEpochSecond(it) }
            ?: (text("reset_at") ?: text("resets_at"))?.let { runCatching { Instant.parse(it) }.getOrNull() }

        return absolute ?: num("resets_in_seconds", "reset_after_seconds", "seconds_until_reset")
            // 離譜的數字會讓 Instant 或之後轉毫秒時溢位丟例外,而 parser 絕不能丟例外
            ?.takeIf { it in 0.0..MAX_RESET_SECONDS }
            ?.let { now.plusSeconds(it.toLong()) }
    }
}

private fun JsonObject.lengthSeconds(): Double? =
    num("limit_window_seconds", "window_seconds", "window_size_seconds")
        ?: num("window_minutes", "window_size_minutes")?.times(60)

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.num(vararg keys: String): Double? =
    keys.firstNotNullOfOrNull { k -> runCatching { this[k]?.jsonPrimitive?.doubleOrNull }.getOrNull() }

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }
