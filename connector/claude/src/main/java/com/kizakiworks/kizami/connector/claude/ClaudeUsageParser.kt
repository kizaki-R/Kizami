package com.kizakiworks.kizami.connector.claude

import com.kizakiworks.kizami.core.model.DataSource
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.UsageUnit
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * `GET https://claude.ai/api/organizations/{uuid}/usage` 的回應解析。
 *
 * 這個結構跟以前那條 OAuth 端點(`api.anthropic.com/api/oauth/usage`)回的是同一份東西,
 * 所以換傳輸方式時解析這一層完全不用動——真正變的只有「請求怎麼送出去」。
 *
 * 刻意不用 @Serializable 資料類:這是半官方端點,欄位隨時可能多出來或改名。
 * 這裡逐個窗口容錯讀取,只要「至少認得一個窗口」就算成功;一個都不認得
 * 才回報端點變動,讓 UI 引導使用者切手動。
 */
object ClaudeUsageParser {

    private val json = Json { ignoreUnknownKeys = true }

    /** 端點回傳的窗口 key → 本 app 的窗口定義。 */
    private val windows = listOf(
        WindowSpec("five_hour", WindowType.FIVE_HOUR, scope = null),
        WindowSpec("seven_day", WindowType.WEEKLY, scope = null),
        WindowSpec("seven_day_sonnet", WindowType.WEEKLY, scope = SCOPE_SONNET),
        WindowSpec("seven_day_opus", WindowType.WEEKLY, scope = SCOPE_OPUS)
    )

    private data class WindowSpec(val key: String, val type: WindowType, val scope: String?)

    data class Parsed(val snapshots: List<UsageSnapshot>, val subscriptionType: String?)

    fun isJsonObject(body: String): Boolean =
        runCatching { json.parseToJsonElement(body) is JsonObject }.getOrDefault(false)

    /** @return null 表示回應結構完全不認得(= 端點變了)。 */
    fun parse(body: String, fetchedAt: Instant): Parsed? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null

        val snapshots = windows.mapNotNull { spec ->
            val obj = root[spec.key]?.takeIf { it is JsonObject }?.jsonObject ?: return@mapNotNull null
            val utilization = obj.readFloat("utilization") ?: return@mapNotNull null
            UsageSnapshot(
                provider = ProviderId.CLAUDE,
                windowType = spec.type,
                scope = spec.scope,
                utilizationPct = utilization.coerceIn(0f, 100f),
                unit = UsageUnit.PERCENT,
                resetsAt = obj.readInstant("resets_at"),
                fetchedAt = fetchedAt,
                source = DataSource.AUTO
            )
        }

        // 額外用量單獨存在不算「認得這個回應」——沒有任何窗口就是端點變了
        if (snapshots.isEmpty()) return null

        return Parsed(
            snapshots = snapshots + extraUsage(root, fetchedAt),
            subscriptionType = root["subscriptionType"]?.asStringOrNull()
                ?: root["subscription_type"]?.asStringOrNull()
        )
    }

    /**
     * `extra_usage`:訂閱額度用完之後另外計費的 credit 池。
     *
     * 只有「用掉多少」與「上限多少」同時拿得到才產出這個窗口。單獨一個 used_credits
     * 是沒有分母的累計值,填進 remaining 或 total 兩種都是謊——而 CREDIT 在 pickPrimary
     * 的優先序僅次於 5 小時窗口,一旦哪天窗口讀不到,這張沒有意義的卡就會變成主指標。
     * 寧可不顯示。
     */
    private fun extraUsage(root: JsonObject, fetchedAt: Instant): List<UsageSnapshot> {
        val extra = root["extra_usage"]?.takeIf { it is JsonObject }?.jsonObject ?: return emptyList()
        // 這個端點自己就混用兩種命名(resets_at vs subscriptionType),所以兩種都讀。
        // 非有限值要在這裡擋掉:toDouble 會把爆掉的字面值變成 Infinity,除下去就是 NaN 百分比
        val used = extra.readDouble("used_credits", "usedCredits")?.takeIf { it.isFinite() } ?: return emptyList()
        val limit = extra.readDouble("monthly_limit", "monthlyLimit")?.takeIf { it.isFinite() && it > 0.0 }
            ?: return emptyList()

        return listOf(
            UsageSnapshot(
                provider = ProviderId.CLAUDE,
                windowType = WindowType.CREDIT,
                utilizationPct = (used / limit * PERCENT).toFloat().coerceIn(0f, 100f),
                remaining = (limit - used).coerceAtLeast(0.0),
                total = limit,
                unit = UsageUnit.CREDITS,
                fetchedAt = fetchedAt,
                source = DataSource.AUTO
            )
        )
    }

    /**
     * `max_5x` → `Max 5x`,給 UI 當方案名。認不出來就原樣顯示。
     *
     * 空字串與字面上的 `"null"` 一律當作沒有方案:JSON 裡的 `null` 讀出來就是 "null" 這串字,
     * 而這個值現在會被寫進 `subscriptions` 表,漏掉這關使用者的儀表板上就會出現一個叫「null」的方案,
     * 而且依合併規則(見 DetectedPlan)它還會賴著不走。
     */
    fun prettyPlanName(subscriptionType: String?): String? {
        val raw = subscriptionType?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            ?: return null

        return knownPlanName(raw) ?: raw.replace('_', ' ')
    }

    /**
     * 只認**已知的方案等級**,認不得就回 null。
     *
     * 給那些「欄位名字看起來像方案、但值不一定是方案」的來源用(org 物件上的
     * `billing_type` 之類)。實機上就踩過:`stripe_subscription` 被寬鬆版轉成
     * 「stripe subscription」直接顯示在卡片上——那是付款方式,不是方案等級。
     * 寧可不顯示,也不要在卡片上掛一個看起來像方案的錯誤字串。
     */
    fun knownPlanName(subscriptionType: String?): String? {
        val raw = subscriptionType?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when (raw.lowercase()) {
            "pro" -> "Pro"
            "max_5x", "max5x" -> "Max 5x"
            "max_20x", "max20x" -> "Max 20x"
            "team" -> "Team"
            "free" -> "Free"
            else -> null
        }
    }

    const val SCOPE_OPUS = "opus"
    const val SCOPE_SONNET = "sonnet"

    private const val PERCENT = 100.0
}

private fun JsonObject.readFloat(key: String): Float? =
    runCatching { this[key]?.jsonPrimitive?.floatOrNull }.getOrNull()

private fun JsonObject.readDouble(vararg keys: String): Double? =
    keys.firstNotNullOfOrNull { key -> runCatching { this[key]?.jsonPrimitive?.doubleOrNull }.getOrNull() }

/** 超過這個值當毫秒解:當秒解會落在西元 5138 年,那不可能是重置時間。 */
private const val EPOCH_MILLIS_THRESHOLD = 100_000_000_000L

private fun JsonObject.readInstant(key: String): Instant? {
    val raw = runCatching { this[key]?.jsonPrimitive?.content }.getOrNull() ?: return null
    // 端點目前給 ISO-8601;數字形式的重置時間歷史上秒與毫秒都出現過,三種都吃。
    // 每一段都包 runCatching,而且抓的不是特定例外型別:值完全由遠端決定,超界的秒數丟的是
    // DateTimeException 而不是 DateTimeParseException,漏接一種就等於一個爛欄位打掛整條同步。
    // 重置時間本來就是可有可無的資訊,任何認不得的形式都只該讓它變成 null
    raw.toLongOrNull()?.let { value ->
        return runCatching {
            if (value > EPOCH_MILLIS_THRESHOLD) Instant.ofEpochMilli(value) else Instant.ofEpochSecond(value)
        }.getOrNull()
    }
    return runCatching { Instant.parse(raw) }
        // Instant.parse 只認 `Z`,真帳號卻回過 `+00:00` 這種偏移寫法(舊版 JDK 會直接拒收)
        .recoverCatching { Instant.parse(raw.replace("+00:00", "Z")) }
        .getOrNull()
}

private fun kotlinx.serialization.json.JsonElement.asStringOrNull(): String? =
    runCatching { jsonPrimitive.content }.getOrNull()
