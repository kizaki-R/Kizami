package com.kizakiworks.kizami.connector.claude

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * `GET https://claude.ai/api/organizations` 的回應解析,只為了回答一個問題:
 * 「用量要跟哪一個 organization 要?」
 *
 * 一個帳號常常同時屬於好幾個 org(自己的訂閱、公司的 Team、純 API 的那個),
 * 但使用者想看的額度只有**消費者訂閱那一個**,它的辨識特徵是 capabilities 裡有 `chat`。
 * 認不出來就退回第一個有 uuid 的:猜錯 org 至少還會顯示東西,整個放棄則是直接失敗。
 */
object ClaudeOrgParser {

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * uuid 會被拼進 URL 路徑,所以字元集在這裡就收乾淨——
     * 從遠端回應拿到的字串不該有機會把請求導去別的端點。
     */
    private val uuidShape = Regex("[A-Za-z0-9-]{8,64}")

    private const val CAPABILITY_CHAT = "chat"

    /**
     * 方案等級可能出現在 org 上的欄位名。這一串是**猜的**——沒有文件,
     * 而且不同帳號型態(個人訂閱 / Team / 純 API)欄位不一定一樣。
     * 猜錯的代價只是沒有方案名可顯示,不會影響用量本身,所以寧可多試幾個。
     */
    private val PLAN_KEYS = listOf(
        "subscription_type",
        "subscriptionType",
        "rate_limit_tier",
        "rateLimitTier",
        "plan_type",
        "planType",
        "plan",
        "tier"
    )

    private data class Org(val uuid: String, val capabilities: List<String>, val plan: String?)

    /** 選中的 org 以及它身上找得到的方案名。 */
    data class Selected(val uuid: String, val plan: String?)

    /** @return 選中的 organization uuid;null 表示回應結構完全不認得(= 端點變了)。 */
    fun parse(body: String): String? = select(body)?.uuid

    /**
     * 跟 [parse] 同一套選擇邏輯,但連方案等級一起帶出來。
     *
     * 為什麼從這裡撈方案:`/usage` 的回應**不保證**有 `subscriptionType`,
     * 而 org 物件本來就是描述「這個帳號是什麼身分」的東西,更可能帶著它。
     * 兩邊都找,誰有算誰的。
     */
    fun select(body: String): Selected? {
        val elements = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return null

        val orgs = elements.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val uuid = obj.readString("uuid")?.takeIf(uuidShape::matches) ?: return@mapNotNull null
            Org(uuid, obj.readCapabilities(), obj.readPlan())
        }

        val chosen = orgs.firstOrNull { CAPABILITY_CHAT in it.capabilities } ?: orgs.firstOrNull() ?: return null
        return Selected(chosen.uuid, chosen.plan)
    }

    private fun JsonObject.readPlan(): String? =
        PLAN_KEYS.firstNotNullOfOrNull { key -> readString(key) }
            ?.takeIf { !it.equals("null", ignoreCase = true) }
}

private fun JsonObject.readString(key: String): String? =
    runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()?.takeIf { it.isNotBlank() }

/** capabilities 整個不見、或根本不是字串陣列,兩種都當成「這個 org 沒有那些能力」。 */
private fun JsonObject.readCapabilities(): List<String> =
    runCatching { this["capabilities"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } }
        .getOrNull()
        .orEmpty()
