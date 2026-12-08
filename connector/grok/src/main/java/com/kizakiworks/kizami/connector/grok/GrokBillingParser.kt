package com.kizakiworks.kizami.connector.grok

import com.kizakiworks.kizami.core.model.DataSource
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.UsageUnit
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * `GET cli-chat-proxy.grok.com/v1/billing?format=credits` 的解析。
 *
 * 形狀:`config.currentPeriod{type,start,end}` + `config.creditUsagePercent`
 * (來源:`robinebers/openusage` 的 `GrokUsageMapper.swift`)。
 *
 * **缺 `creditUsagePercent` = 0%,不是壞掉。** 這是 proto 轉 JSON,值為零的欄位整個省略——
 * 舊的 protobuf 解析器就是栽在這裡:週期剛重置時讀不到百分比,被當成「端點改版」。
 * 敢把缺欄位當 0 的前提是 `currentPeriod` 讀得出來;連週期都沒有的回應一律當認不得。
 */
object GrokBillingParser {

    private val json = Json { ignoreUnknownKeys = true }

    private const val PERIOD_WEEKLY = "USAGE_PERIOD_TYPE_WEEKLY"
    private const val PERIOD_MONTHLY = "USAGE_PERIOD_TYPE_MONTHLY"
    private const val PERCENT_MAX = 100.0

    fun parse(body: String, fetchedAt: Instant, planName: String?): List<UsageSnapshot>? {
        val config = objectOf(body)?.get("config") as? JsonObject ?: return null
        val period = config["currentPeriod"] as? JsonObject ?: return null
        val window = windowOf(period.text("type"))
        val resetsAt = period.text("end")?.let(::instantOf)
        val percent = percentOf(config)
        if (window == null || resetsAt == null || percent == null) return null

        return listOf(
            UsageSnapshot(
                provider = ProviderId.GROK,
                windowType = window,
                utilizationPct = percent,
                unit = UsageUnit.PERCENT,
                resetsAt = resetsAt,
                planName = planName,
                fetchedAt = fetchedAt,
                source = DataSource.AUTO
            )
        )
    }

    /** `/v1/settings` 的方案顯示名。認不得回 null:方案名是加分項。 */
    fun planName(body: String): String? =
        objectOf(body)?.text("subscription_tier_display")?.trim()?.takeIf { it.isNotEmpty() }

    /** 認不得時給畫面看的線索:**只列欄位名**(週期型別是列舉值,可以露出),不帶任何數值。 */
    fun describe(body: String): String {
        val root = objectOf(body) ?: return "not a JSON object"
        val config = root["config"] as? JsonObject
        val period = config?.get("currentPeriod") as? JsonObject
        return "keys=${root.keys} config=${config?.keys} period.type=${period?.text("type")}"
    }

    fun isJsonObject(body: String): Boolean = objectOf(body) != null

    private fun objectOf(body: String): JsonObject? =
        runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()

    private fun windowOf(type: String?): WindowType? = when (type) {
        PERIOD_WEEKLY -> WindowType.WEEKLY
        PERIOD_MONTHLY -> WindowType.MONTHLY
        else -> null
    }

    /** 欄位不存在 = 0;存在但不是有限數字 = 格式變了,回 null。 */
    private fun percentOf(config: JsonObject): Float? {
        val raw = config["creditUsagePercent"] ?: return 0f
        val value = (raw as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        return value?.takeIf { it.isFinite() }?.coerceIn(0.0, PERCENT_MAX)?.toFloat()
    }

    private fun instantOf(text: String): Instant? =
        runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
