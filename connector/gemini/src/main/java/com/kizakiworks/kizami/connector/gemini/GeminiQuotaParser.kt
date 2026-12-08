package com.kizakiworks.kizami.connector.gemini

import com.kizakiworks.kizami.connector.api.GroupShape
import com.kizakiworks.kizami.connector.api.KeyType
import com.kizakiworks.kizami.connector.api.QuotaBucketDiagnostic
import com.kizakiworks.kizami.connector.api.ResponseShape
import com.kizakiworks.kizami.core.model.DataSource
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * `cloudcode-pa` 的 `v1internal:retrieveUserQuotaSummary` 回應 → 用量快照。
 *
 * **形狀的來源**:`robinebers/openusage` 的 `AntigravityUsageMapper.swift` 與
 * `AntigravityQuotaSummaryTests.swift`。那是第三方逆向,**不是我們自己
 * 用真帳號抓到的樣本**——所以這裡的態度是嚴格:
 *
 * ```
 * {"groups":[{"displayName":"Gemini models","buckets":[
 *    {"bucketId":"gemini-5h","window":"5h","remainingFraction":0.75,"resetTime":"2026-07-02T16:00:00Z"},
 *    {"bucketId":"gemini-weekly","window":"weekly","remainingFraction":0.9,"resetTime":"..."}]},
 *  {"displayName":"Claude and other models","buckets":[{"bucketId":"3p-5h",...},{"bucketId":"3p-weekly",...}]}]}
 * ```
 * (有時外面多包一層 `{"response": {...}}`。`remainingFraction` 是**剩餘**比例 0..1,不是已用。)
 *
 * 規則:
 * - 只認四個已知的 bucketId,**絕不**用 displayName / window 推測歸屬——未來出現的新 bucket 會被略過,不會混進舊池
 * - 缺 `remainingFraction`、或型別不對的 bucket 整個丟掉,**不補 0% 或 100%**(寧可空白)
 * - 完全沒有 `groups` = 不是我們認得的回應 → 回 null,由 connector 轉成 EndpointChanged 並把原文帶回畫面
 * - 有 `groups` 但沒有任何可用 bucket = 回空 list(對方有回答,只是沒有東西),**不是** null
 * - 「Gemini 4 Argon」那組是獨立的週額度,目前不顯示(沒有地方放),但它的 bucket 也不會被誤併進共用池
 *
 * 絕不丟例外(家規)。
 */
internal object GeminiQuotaParser {

    private val json = Json { ignoreUnknownKeys = true }

    /** 池的身分。scope = null 是 Gemini 自己那池(儀表板主環),其餘進子列。 */
    private enum class Pool(val scope: String?) { GEMINI(null), CLAUDE("claude") }

    private data class Known(val bucketId: String, val pool: Pool, val window: WindowType)

    private val KNOWN = listOf(
        Known("gemini-5h", Pool.GEMINI, WindowType.FIVE_HOUR),
        Known("gemini-weekly", Pool.GEMINI, WindowType.WEEKLY),
        Known("3p-5h", Pool.CLAUDE, WindowType.FIVE_HOUR),
        Known("3p-weekly", Pool.CLAUDE, WindowType.WEEKLY)
    )

    private const val ARGON_GROUP = "Gemini 4 Argon"
    private const val PERCENT = 100.0
    private const val TENTH = 10.0

    /** 這份回應是否已經帶齊四個共用池 bucket——齊了就不必再問另一個 host。 */
    fun isComplete(body: String): Boolean {
        val groups = groupsOf(body) ?: return false
        val usable = groups.filter { it.name != ARGON_GROUP }
            .flatMap { it.buckets }
            .filter { it.fraction != null }
            .mapNotNull { it.id }
            .toSet()
        return KNOWN.all { it.bucketId in usable }
    }

    /** 一個 host 的 2xx 回應。[host] 只是給診斷用的標籤(`prod` / `daily`),不影響解析。 */
    data class HostBody(val host: String, val body: String)

    /** [snapshots] 是要存的東西;[buckets] 是診斷用的「回應裡每個 bucket 讀到了什麼」。 */
    data class Parsed(val snapshots: List<UsageSnapshot>, val buckets: List<QuotaBucketDiagnostic>)

    /** 沒有 host 資訊的便利版(測試與舊呼叫端用),行為與 [parseDetailed] 完全相同。 */
    fun parse(bodies: List<String>, fetchedAt: Instant, planName: String? = null): List<UsageSnapshot>? =
        parseDetailed(bodies.map { HostBody("", it) }, fetchedAt, planName)?.snapshots

    /**
     * 多份回應(prod / daily 兩個 host)合併:同一個 bucketId 先到先贏。
     * 一個 host 可能整個少一池(openusage 觀察到 daily 只回 Claude 那組),所以不信任單一份。
     *
     * 同時產出診斷清單:**每一個**有 bucketId 的 bucket 都列(含不認得的、被先到先贏蓋掉的、Argon 那組),
     * 並標出哪一筆是真的被採用——這樣兩個 host 對同一個 bucket 說法不同時看得見。
     *
     * @return null = 沒有任何一份是「摘要」形狀。
     */
    fun parseDetailed(responses: List<HostBody>, fetchedAt: Instant, planName: String? = null): Parsed? {
        val parsedGroups = responses.mapNotNull { r -> groupsOf(r.body)?.let { r.host to it } }
        if (parsedGroups.isEmpty()) return null

        val entries = parsedGroups.flatMap { (host, groups) ->
            groups.flatMap { group -> group.buckets.map { Entry(host, group.name, it) } }
        }

        // 同一個 bucketId 先到先贏;不認得的 id、缺 remainingFraction 的 bucket、Argon 那組整個不進來
        val pickedIndices = HashSet<Int>()
        val seen = HashSet<String>()
        entries.forEachIndexed { index, e ->
            val id = e.bucket.id
            if (e.isUsableSharedBucket() && id != null && seen.add(id)) pickedIndices += index
        }
        val picked = pickedIndices.mapNotNull { i -> entries[i].bucket.let { b -> b.id?.let { it to b } } }.toMap()

        val snapshots = KNOWN.mapNotNull { known ->
            val bucket = picked[known.bucketId] ?: return@mapNotNull null
            UsageSnapshot(
                provider = ProviderId.GEMINI,
                windowType = known.window,
                scope = known.pool.scope,
                utilizationPct = usedPct(bucket.fraction ?: return@mapNotNull null),
                resetsAt = bucket.resetTime?.let { runCatching { Instant.parse(it) }.getOrNull() },
                fetchedAt = fetchedAt,
                source = DataSource.AUTO,
                planName = planName.takeIf { known.pool == Pool.GEMINI }
            )
        }

        val diagnostics = entries.mapIndexed { index, e ->
            QuotaBucketDiagnostic(
                bucketId = e.bucket.id,
                groupName = e.groupName,
                bucketName = e.bucket.name,
                window = e.bucket.window,
                remainingFractionRaw = e.bucket.fractionRaw,
                usedPct = e.bucket.fraction?.let { usedPct(it) },
                resetTimeRaw = e.bucket.resetTime,
                host = e.host,
                stored = index in pickedIndices
            )
        }
        return Parsed(snapshots, diagnostics)
    }

    /** remainingFraction(剩餘 0..1)→ 已用 %,取到小數一位。存進資料庫的與診斷顯示的都走這一條。 */
    private fun usedPct(fraction: Double): Float {
        val remaining = fraction.coerceIn(0.0, 1.0)
        return (Math.round((1.0 - remaining) * PERCENT * TENTH) / TENTH).toFloat()
    }

    private data class Entry(val host: String, val groupName: String?, val bucket: Bucket) {
        /** 認得的 bucketId、有可用的 remainingFraction、而且不在 Argon 那組。 */
        fun isUsableSharedBucket(): Boolean =
            groupName != ARGON_GROUP && bucket.fraction != null && KNOWN.any { it.bucketId == bucket.id }
    }

    private data class Group(val name: String?, val buckets: List<Bucket>)

    private data class Bucket(
        val id: String?,
        val fraction: Double?,
        /** 對方給的原字串,診斷用;`fraction` 是它轉出來的數字。 */
        val fractionRaw: String?,
        val resetTime: String?,
        val name: String?,
        val window: String?
    )

    private fun groupsOf(body: String): List<Group>? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val array: JsonArray = (root["response"] as? JsonObject)?.get("groups")?.asArray()
            ?: root["groups"]?.asArray()
            ?: return null
        return array.mapNotNull { element ->
            val group = element as? JsonObject ?: return@mapNotNull null
            Group(
                name = group.string("displayName"),
                // 一個壞掉的 bucket(不是 object、欄位型別錯)只丟它自己,不讓整份回應作廢
                buckets = (group["buckets"]?.asArray() ?: JsonArray(emptyList())).map { b ->
                    val o = b as? JsonObject
                    Bucket(
                        id = o?.string("bucketId"),
                        fraction = o?.double("remainingFraction"),
                        fractionRaw = o?.number("remainingFraction"),
                        resetTime = o?.string("resetTime"),
                        name = o?.string("displayName"),
                        window = o?.string("window")
                    )
                }
            )
        }
    }

    /** 回應的結構快照。實作在 [ResponseShaper],獨立成 object 的理由見該處。 */
    fun shapeOf(body: String): ResponseShape = ResponseShaper.shapeOf(body)

    /** `loadCodeAssist` 的方案名:paidTier 優先,其次 currentTier。認不得回 null(方案名是加分項,不是必要)。 */
    fun planName(body: String): String? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val raw = (root["paidTier"] as? JsonObject)?.string("name")
            ?: (root["currentTier"] as? JsonObject)?.string("name")
            ?: return null
        val trimmed = raw.trim()
        return listOf("Ultra", "Pro", "Free").firstOrNull { trimmed.contains(it, ignoreCase = true) } ?: trimmed.takeIf { it.isNotEmpty() }
    }
}

private fun kotlinx.serialization.json.JsonElement.asArray(): JsonArray? = runCatching { jsonArray }.getOrNull()

private fun JsonObject.string(key: String): String? =
    this[key]?.let { e -> runCatching { e.jsonPrimitive }.getOrNull()?.takeIf { it.isString }?.content }

/** 數字欄位的原字串(`0.95`、`1`),型別不對或是有限數以外的值回 null。診斷用,不四捨五入。 */
private fun JsonObject.number(key: String): String? =
    this[key]?.let { e -> runCatching { e.jsonPrimitive }.getOrNull()?.takeIf { !it.isString } }
        ?.takeIf { it.doubleOrNull?.isFinite() == true }?.content

private fun JsonObject.double(key: String): Double? =
    this[key]?.let { e -> runCatching { e.jsonPrimitive }.getOrNull()?.takeIf { !it.isString }?.doubleOrNull }
        ?.takeIf { it.isFinite() }

/**
 * 結構診斷。獨立成 object 而不是 [GeminiQuotaParser] 的成員:那邊已經承載整個解析,
 * 再加進來會超過 detekt 的 TooManyFunctions 門檻。家規一樣:絕不丟例外。
 */
private object ResponseShaper {
    private val json = Json { ignoreUnknownKeys = true }

    // ---- 結構診斷 ----
    //
    // 為什麼需要它:groupsOf 會靜默丟掉非 object 的 group、把 buckets 不是陣列的 group 當成空的。
    // 實機上 Gemini 池消失時,光看「解析到的 bucket」分不出是回應真的沒有、還是結構被改了被丟掉。
    // 所以這裡另外把回應的形狀攤開,而且只攤結構——值一律換成型別標記,避免帳號資訊進診斷。

    /** 值會原樣保留的五個欄位(家規:只留這些的原值,其餘值一律換成型別標記)。 */
    private val KEPT_VALUE_KEYS = setOf("bucketId", "window", "displayName", "resetTime", "remainingFraction")

    /**
     * 結構性的 key 名稱才原樣顯示;其餘遮成 `<key>`。key 本身也可能是識別資訊,寧可少看一個名字。
     * 之所以把 error / code / message / status 放進來:那是診斷時最需要看到名字的「不是我們預期的回應」。
     */
    private val KNOWN_KEY_NAMES =
        KEPT_VALUE_KEYS + setOf("description", "response", "groups", "buckets", "error", "code", "message", "status")

    private const val MASKED_KEY = "<key>"
    private const val SHAPE_MAX_CHARS = 1500
    private const val SHAPE_VALUE_MAX = 60

    /** `description` 是 Google 附的產品說明(例如某個池為什麼沒有數字),截太短就看不出重點。 */
    private const val DESCRIPTION_MAX = 400

    /** 回應的結構快照。絕不丟例外:任何意外都回空形狀,診斷不能拖垮抓取。 */
    fun shapeOf(body: String): ResponseShape = runCatching { buildShape(body) }.getOrElse { emptyShape() }

    private fun emptyShape() = ResponseShape(
        rootKeys = emptyList(),
        responseKeys = null,
        groupCount = 0,
        nonObjectGroups = 0,
        nonArrayBucketGroups = 0,
        groups = emptyList(),
        geminiPoolSeen = false,
        skeleton = ""
    )

    private fun buildShape(body: String): ResponseShape {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyShape()
        val rootObj = root as? JsonObject
        val responseObj = rootObj?.get("response") as? JsonObject

        // 與 groupsOf 同一條查找順序:response.groups 優先,沒有才看根層——診斷的計數才對得上解析器實際看到的
        val groupArray: JsonArray? = (responseObj?.get("groups") as? JsonArray) ?: (rootObj?.get("groups") as? JsonArray)
        val elements: List<JsonElement> = groupArray.orEmpty()
        val groupObjs = elements.mapNotNull { it as? JsonObject }

        val groups = groupObjs.map { g ->
            val buckets = g["buckets"] as? JsonArray
            val bucketObjs = buckets?.mapNotNull { it as? JsonObject }.orEmpty()
            GroupShape(
                displayName = (g["displayName"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { clipValue(it) },
                bucketCount = buckets?.size ?: 0,
                bucketKeys = bucketObjs.flatMap { it.keys }.map { keyLabel(it) }.distinct()
            )
        }

        return ResponseShape(
            rootKeys = rootObj?.map { KeyType(keyLabel(it.key), typeOf(it.value)) }.orEmpty(),
            responseKeys = responseObj?.map { KeyType(keyLabel(it.key), typeOf(it.value)) },
            groupCount = elements.size,
            nonObjectGroups = elements.size - groupObjs.size,
            nonArrayBucketGroups = groupObjs.count { it["buckets"] !is JsonArray },
            groups = groups,
            geminiPoolSeen = anyGeminiBucket(root),
            skeleton = skeletonOf(root)
        )
    }

    private fun typeOf(el: JsonElement): String = when {
        el is JsonObject -> "obj"
        el is JsonArray -> "arr"
        el is JsonNull -> "null"
        el is JsonPrimitive && el.isString -> "str"
        el is JsonPrimitive && (el.content == "true" || el.content == "false") -> "bool"
        else -> "num"
    }

    private fun keyLabel(k: String): String = if (k in KNOWN_KEY_NAMES) k else MASKED_KEY

    /** 值的顯示長度上限;換行壓成空白,讓骨架維持一行好讀。 */
    private fun clipValue(s: String, max: Int = SHAPE_VALUE_MAX): String {
        val flat = s.replace('\n', ' ').replace('\r', ' ')
        return if (flat.length <= max) flat else flat.take(max) + "…"
    }

    /** 整份回應(任何層級)是否出現過 Gemini 池的 bucketId。不依賴 groups 結構,所以結構壞掉時也能照實回報。 */
    private fun anyGeminiBucket(el: JsonElement): Boolean = when (el) {
        is JsonObject -> {
            val id = (el["bucketId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            (id != null && isGeminiPoolId(id)) || el.values.any { anyGeminiBucket(it) }
        }
        is JsonArray -> el.any { anyGeminiBucket(it) }
        else -> false
    }

    private fun isGeminiPoolId(id: String): Boolean =
        id == "gemini-5h" || id == "gemini-weekly" || id.contains("argon", ignoreCase = true)

    private fun skeletonOf(root: JsonElement): String {
        val sb = StringBuilder()
        renderSkeleton(root, null, sb)
        return if (sb.length <= SHAPE_MAX_CHARS) sb.toString() else sb.substring(0, SHAPE_MAX_CHARS) + "…(截斷)"
    }

    /** [key] 是這個值所屬的欄位名(陣列元素傳 null);只有在 [KEPT_VALUE_KEYS] 裡的欄位才露出原值。 */
    private fun renderSkeleton(el: JsonElement, key: String?, sb: StringBuilder) {
        // 超過上限就不再往下走——截斷的字串本來也看不到後面,不必白做工
        if (sb.length > SHAPE_MAX_CHARS) return
        when (el) {
            is JsonObject -> {
                sb.append('{')
                el.entries.forEachIndexed { i, entry ->
                    if (i > 0) sb.append(',')
                    sb.append('"').append(keyLabel(entry.key)).append("\":")
                    renderSkeleton(entry.value, entry.key, sb)
                }
                sb.append('}')
            }
            is JsonArray -> {
                sb.append('[')
                el.forEachIndexed { i, item ->
                    if (i > 0) sb.append(',')
                    renderSkeleton(item, null, sb)
                }
                sb.append(']')
            }
            is JsonNull -> sb.append("<null>")
            is JsonPrimitive -> when {
                key != null && key in KEPT_VALUE_KEYS ->
                    sb.append(if (el.isString) "\"${clipValue(el.content)}\"" else clipValue(el.content))
                key == "description" && el.isString -> sb.append("\"${clipValue(el.content, DESCRIPTION_MAX)}\"")
                el.isString -> sb.append("<str ${el.content.length}>")
                typeOf(el) == "bool" -> sb.append("<bool>")
                else -> sb.append("<num>")
            }
        }
    }
}
