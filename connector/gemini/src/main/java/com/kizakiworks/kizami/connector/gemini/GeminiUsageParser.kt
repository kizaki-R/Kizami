package com.kizakiworks.kizami.connector.gemini

import com.kizakiworks.kizami.core.model.DataSource
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.UsageUnit
import com.kizakiworks.kizami.core.model.WindowType
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * Code Assist 回應 → 用量。
 *
 * **為什麼是「整棵樹上找」而不是照固定路徑取**:這組 API 沒有公開文件,欄位可能藏在
 * 好幾層巢狀底下,而且不同方案(免費 / Pro / Ultra)回的結構不一定一樣。
 * 寫死路徑等於賭一次;走訪整棵樹找「名字像配額」的欄位,錯的機率低得多,
 * 而且對方加一層包裝也不會壞。
 *
 * 家規照舊:絕不丟例外,認不得就回 null 讓 connector 回報 EndpointChanged——
 * 儀表板上一個猜出來的數字比空白傷害大得多。
 */
internal object GeminiUsageParser {

    private val json = Json { ignoreUnknownKeys = true }

    private const val PERCENT_MAX = 100f
    private const val FRACTION_MAX = 1.0

    /** 名字裡有這些字的欄位,才有資格被當成「用掉多少」。 */
    private val USED_KEYS = listOf("usedpercent", "percentused", "utilization", "usageratio", "used", "consumed")

    /** 名字裡有這些字的欄位,才有資格被當成「總量」。 */
    private val LIMIT_KEYS = listOf("limit", "total", "quota", "allowance", "max")

    /** 名字裡有這些字的欄位,才有資格被當成「重置時刻」。 */
    private val RESET_KEYS = listOf("reset", "refresh", "expire", "renew", "next")

    /** 窗口名字裡有這些字 = 週窗口;其餘一律當成短窗口(5 小時)。 */
    private val WEEKLY_HINTS = listOf("week", "weekly", "7day", "sevenday")

    fun parse(body: String, fetchedAt: Instant): List<UsageSnapshot>? {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return null

        val windows = mutableListOf<UsageSnapshot>()
        collectWindows(root, path = "", fetchedAt = fetchedAt, into = windows)

        // 找不到任何一個看起來像配額的區塊 = 這不是我們要的回應
        return windows.takeIf { it.isNotEmpty() }
    }

    /**
     * [GeminiProbe] 掃描結果的一次讀取。
     *
     * 探針階段刻意分成兩步:先確定「腳本有沒有跑成、使用者登入了沒」,
     * 再看「有沒有撈到數字」。混在一起的話,未登入會被誤報成端點改版,
     * 而那會讓 orchestrator kill switch 這家——一扇單向門(家規)。
     */
    fun parseScan(raw: String): Scan? {
        val root = runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return null
        // 腳本自己捕捉到的例外也是有用的線索,原話帶出去
        root["error"]?.jsonPrimitive?.contentOrNull?.let { return Scan(error = it) }

        return Scan(
            url = root["url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            signedIn = root["signedIn"]?.jsonPrimitive?.booleanOrNull ?: false,
            plan = root["plan"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            cards = root.strings("cards"),
            walked = root["walked"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            seen = root.strings("seen")
        )
    }

    /** 探針的三個陣列欄位都是字串陣列;缺欄位或型別不對一律當空的,不丟例外(家規)。 */
    private fun JsonObject.strings(key: String): List<String> =
        this[key]?.let { element ->
            runCatching { element.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }.getOrNull()
        }.orEmpty()

    /**
     * 探針看到的東西。
     *
     * ⚠ **這裡刻意沒有 `snapshots()` 之類的解析入口。**
     * [hits] 是頁面上「長得像配額」的文字,**還沒有被證實是什麼**,
     * 而我們手上沒有任何一份 gemini.google.com 已登入頁面的實際樣本。
     * 現在寫任何解析都是猜的,猜錯的代價是儀表板上出現一個假的數字
     * (寧可空白,不要猜的數字)。
     *
     * 等 [describe] 把真實內容帶回來一次,再照著寫解析、補 fixture 測試,
     * 並在 `GeminiConnector.fetchUsageVia` 加上「解得出來就回 Success」那條路。
     */
    /**
     * 探針的一次回報。
     *
     * 三種結局互斥,而且對應的處置完全不同:
     * [cards] 有東西 = 到站了;[walked] 有值 = 還在路上(WALKING,必須繼續輪詢);
     * 兩者皆空 = 走不下去,[seen] 就是唯一的線索。
     */
    data class Scan(
        val url: String = "",
        val signedIn: Boolean = false,
        /** 用量頁標題旁的方案標籤(PRO / ULTRA / FREE)。 */
        val plan: String = "",
        /** 用量卡的原始文字,例如「目前用量 ⓘ 已使用 9% 重設時間:上午3:57」。 */
        val cards: List<String> = emptyList(),
        /** 這一輪點了哪個導覽元素。非空 = 還在往用量頁走。 */
        val walked: String = "",
        /** 走不動時,頁面上看得到的導覽選項。 */
        val seen: List<String> = emptyList(),
        val error: String? = null
    ) {

        /** 帶回 UI 的診斷行。走不下去時這是唯一的線索,所以要人看得懂。 */
        fun describe(): String = when {
            error != null -> "probe error: $error"
            seen.isNotEmpty() -> "on ${url.substringAfter("://")}, saw: " + seen.joinToString(" / ")
            else -> "signed in on ${url.substringAfter("://")} but found no usage page and nothing to click"
        }
    }

    /**
     * 用量卡的文字 → 快照。
     *
     * 實際頁面長這樣:
     * ```
     * 目前用量 ⓘ 已使用 9% 重設時間:上午3:57
     * 每週上限 已使用 1% 重設時間:8月11日 下午3:57
     * ```
     *
     * **只認百分比,不碰重設時間**:那串是本地化的自由文字(「上午3:57」「8月11日」),
     * 要正確還原成時刻得知道使用者的時區與語言,猜錯會讓倒數計時顯示一個錯的時間——
     * 那比不顯示更糟(家規:寧可空白,不要猜的數字)。等有更可靠的來源再補。
     */
    fun parseCards(cards: List<String>, plan: String, fetchedAt: Instant): List<UsageSnapshot>? {
        val snapshots = cards.mapNotNull { card ->
            val percent = PERCENT_IN_TEXT.find(card)
                ?.groupValues?.getOrNull(1)
                ?.toFloatOrNull()
                ?: return@mapNotNull null

            UsageSnapshot(
                provider = ProviderId.GEMINI,
                windowType = if (WEEKLY_TEXT.containsMatchIn(card)) WindowType.WEEKLY else WindowType.FIVE_HOUR,
                utilizationPct = percent.coerceIn(0f, PERCENT_MAX),
                remaining = null,
                total = null,
                unit = UsageUnit.PERCENT,
                resetsAt = null,
                fetchedAt = fetchedAt,
                source = DataSource.AUTO,
                planName = plan.takeIf { it.isNotBlank() }?.let(::prettyPlan)
            )
        }
        // 同一個窗口出現兩次代表我們把某個容器連同它的子元素都收了,留第一個就好
        return snapshots.distinctBy { it.windowType }.takeIf { it.isNotEmpty() }
    }

    /** `PRO` → `Pro`。全大寫是頁面上的樣式,不是方案的正式寫法。 */
    private fun prettyPlan(raw: String): String =
        raw.lowercase().replaceFirstChar { it.uppercase() }

    /** 「已使用 9%」「使用情況: 9%」都要吃得到。 */
    private val PERCENT_IN_TEXT = Regex("""(\d+(?:\.\d+)?)\s*%""")

    /** 週窗口的判斷字眼。中英都認,因為介面語言跟著 Google 帳號走。 */
    private val WEEKLY_TEXT = Regex("""每週|weekly|per week""", RegexOption.IGNORE_CASE)

    /**
     * 走訪整棵樹。每遇到一個物件就問:「你身上同時有『用掉多少』跟『總共多少』嗎?」
     * 有的話就當成一個窗口收下來,並用它在樹上的位置(path)判斷是週窗口還是短窗口。
     */
    private fun collectWindows(
        element: JsonElement,
        path: String,
        fetchedAt: Instant,
        into: MutableList<UsageSnapshot>
    ) {
        when {
            element is JsonObject -> {
                snapshotOf(element, path, fetchedAt)?.let(into::add)
                element.forEach { (key, child) ->
                    collectWindows(child, "$path/$key", fetchedAt, into)
                }
            }

            runCatching { element.jsonArray }.isSuccess ->
                element.jsonArray.forEachIndexed { index, child ->
                    collectWindows(child, "$path/$index", fetchedAt, into)
                }
        }
    }

    private fun snapshotOf(obj: JsonObject, path: String, fetchedAt: Instant): UsageSnapshot? {
        val used = obj.numberByName(USED_KEYS) ?: return null
        val limit = obj.numberByName(LIMIT_KEYS)

        val percent = when {
            // 有分母就直接算,那是最不會誤解的形態
            limit != null && limit > 0 -> (used / limit) * PERCENT_MAX
            // 沒有分母時,0..1 當成比例、其餘當成已經是百分比。
            // 這個判斷會把「真的用了 0.5%」讀成 50%,但沒有分母時兩者本來就分不開,
            // 而 0..1 的比例遠比「0.5%」常見
            used <= FRACTION_MAX -> used * PERCENT_MAX
            else -> used
        }
        if (!percent.isFinite()) return null

        return UsageSnapshot(
            provider = ProviderId.GEMINI,
            windowType = if (WEEKLY_HINTS.any { path.lowercase().contains(it) }) {
                WindowType.WEEKLY
            } else {
                WindowType.FIVE_HOUR
            },
            utilizationPct = percent.toFloat().coerceIn(0f, PERCENT_MAX),
            remaining = limit?.let { (it - used).coerceAtLeast(0.0) },
            total = limit,
            unit = UsageUnit.PERCENT,
            resetsAt = obj.instantByName(RESET_KEYS),
            fetchedAt = fetchedAt,
            source = DataSource.AUTO
        )
    }

    /** 找出名字「含有」任一關鍵字的數值欄位。大小寫與底線都無視,因為兩種命名都出現過。 */
    private fun JsonObject.numberByName(keys: List<String>): Double? =
        entries.firstNotNullOfOrNull { (name, value) ->
            val flat = name.lowercase().replace("_", "")
            if (keys.none { flat.contains(it) }) return@firstNotNullOfOrNull null
            runCatching { value.jsonPrimitive.doubleOrNull }.getOrNull()
        }

    /** 重置時刻:吃 epoch 秒、epoch 毫秒與 ISO-8601 三種,認不出來就 null(不是失敗)。 */
    private fun JsonObject.instantByName(keys: List<String>): Instant? =
        entries.firstNotNullOfOrNull { (name, value) ->
            val flat = name.lowercase().replace("_", "")
            if (keys.none { flat.contains(it) }) return@firstNotNullOfOrNull null
            val primitive = runCatching { value.jsonPrimitive }.getOrNull() ?: return@firstNotNullOfOrNull null

            primitive.doubleOrNull?.let { number ->
                val asLong = number.toLong()
                return@firstNotNullOfOrNull runCatching {
                    if (asLong > EPOCH_MILLIS_THRESHOLD) {
                        Instant.ofEpochMilli(asLong)
                    } else {
                        Instant.ofEpochSecond(asLong)
                    }
                }.getOrNull()
            }

            primitive.contentOrNull?.let { text ->
                runCatching { Instant.parse(text) }
                    .recoverCatching { Instant.parse(text.replace("+00:00", "Z")) }
                    .getOrNull()
            }
        }

    /** 大於這個值的「秒」只可能是毫秒(對應西元 5138 年)。 */
    private const val EPOCH_MILLIS_THRESHOLD = 100_000_000_000L
}
