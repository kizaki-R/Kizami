package com.kizakiworks.kizami.connector.opencodego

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

/**
 * `GET opencode.ai/inference/go/v1/usage` 的解析(官方文件有寫的端點)。
 *
 * 形狀:`usage.rolling | weekly | monthly`,每個有 `status`、`percent`(0..100 整數)、`resetsAt`(ISO 8601)。
 * rolling 就是 5 小時窗口。
 *
 * **五小時窗口還沒開始時,文件說 `resetsAt` 是「現在起算五小時」**——那不是真的重置時間,
 * 每次抓都會往後滑。所以 rolling 在 0% 時一律不帶重置時間,寧可空白,不要一個永遠停在「5 小時後」的假倒數。
 * (其他兩個窗口的重置時間是固定日期,照收。)
 */
object OpenCodeGoUsageParser {

    private val json = Json { ignoreUnknownKeys = true }

    private const val PERCENT_MAX = 100.0

    fun parse(body: String, fetchedAt: Instant): List<UsageSnapshot>? {
        val usage = objectOf(body)?.get("usage") as? JsonObject ?: return null

        val snapshots = listOfNotNull(
            meter(usage, "rolling", WindowType.FIVE_HOUR, fetchedAt),
            meter(usage, "weekly", WindowType.WEEKLY, fetchedAt),
            meter(usage, "monthly", WindowType.MONTHLY, fetchedAt)
        )
        // 一個窗口都認不得 = 形狀變了。部分認得就收下認得的,不要因為多一個少一個就整個丟掉
        return snapshots.takeIf { it.isNotEmpty() }
    }

    /** 認不得時給畫面看的線索:只列欄位名,不帶任何數值。 */
    fun describe(body: String): String {
        val root = objectOf(body) ?: return "not a JSON object"
        val usage = root["usage"] as? JsonObject
        return "keys=${root.keys} usage=${usage?.keys}"
    }

    fun isJsonObject(body: String): Boolean = objectOf(body) != null

    private fun meter(usage: JsonObject, name: String, window: WindowType, fetchedAt: Instant): UsageSnapshot? {
        val meter = usage[name] as? JsonObject ?: return null
        val percent = (meter["percent"] as? JsonPrimitive)?.doubleOrNull
            ?.takeIf { it.isFinite() }
            ?.coerceIn(0.0, PERCENT_MAX)
            ?.toFloat()
            ?: return null
        val resetsAt = (meter["resetsAt"] as? JsonPrimitive)?.contentOrNull()?.let(::instantOf)
        val notStarted = window == WindowType.FIVE_HOUR && percent == 0f

        return UsageSnapshot(
            provider = ProviderId.OPENCODE_GO,
            windowType = window,
            utilizationPct = percent,
            unit = UsageUnit.PERCENT,
            resetsAt = resetsAt.takeUnless { notStarted },
            planName = PLAN_NAME,
            fetchedAt = fetchedAt,
            source = DataSource.AUTO
        )
    }

    private fun objectOf(body: String): JsonObject? =
        runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()

    private fun JsonPrimitive.contentOrNull(): String? = if (isString) content else null

    private fun instantOf(text: String): Instant? = runCatching { Instant.parse(text) }.getOrNull()

    private const val PLAN_NAME = "Go"
}
