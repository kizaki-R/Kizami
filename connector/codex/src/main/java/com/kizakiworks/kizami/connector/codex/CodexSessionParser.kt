package com.kizakiworks.kizami.connector.codex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * `GET https://chatgpt.com/api/auth/session` 的回應解析。
 *
 * 為什麼用量流程要先繞這一步:`/backend-api/wham/usage` 只認 `Authorization: Bearer`,
 * 不認 cookie。而這個端點會**拿 cookie 換一顆當下有效的 access token**——
 * 於是我們永遠不必存那顆短命的 token(它幾十分鐘就過期,存了也只是在存垃圾),
 * 每次抓用量之前現換一顆就好。
 *
 * 刻意沒有 `fetchedAt` 參數:這裡不產生任何帶時間戳的東西,傳進來只會是噪音。
 */
object CodexSessionParser {

    private val json = Json { ignoreUnknownKeys = true }

    /** access token 的 JWT payload 裡,OpenAI 把帳號資訊掛在這個 namespace 底下。 */
    private const val AUTH_CLAIM = "https://api.openai.com/auth"

    private const val BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    /**
     * @return null 表示這份 JSON 裡沒有 access token。
     *   **未登入時回的 `{}` 也走這條**——呼叫端要把它讀成「請重新登入」,
     *   而不是「端點改版了」;兩者在 UI 上的引導完全不同。
     */
    fun parse(body: String): Session? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val token = root.str("accessToken", "access_token") ?: return null
        return Session(accessToken = token, accountId = root.accountId(token))
    }

    /**
     * OAuth 那條路直接拿到 access token(沒有 session JSON),帳號 id 只能從 token 的 JWT payload 取。
     * 個人帳號可能沒有 → 回 null,那時就不送 `ChatGPT-Account-ID` header(本來也不需要)。
     */
    fun accountIdFromToken(accessToken: String): String? = jwtAccountId(accessToken)

    data class Session(val accessToken: String, val accountId: String?)

    /**
     * 帳號 id 在個人 / Team / 多工作區帳號下擺的位置不一樣,而且它是**選配的**——
     * 找不到就不送那個 header,個人帳號本來就不需要。
     *
     * 順序照實機能動的那個實作:先看 session 上明講帳號的兩格,再拆 access token 的 JWT。
     * JWT 裡的 `chatgpt_account_id` 是伺服器自己簽進去的,必定是「帳號」id;
     * 而我們原有的別名裡 `user.id` 只是長得像帳號 id(它其實是使用者 id),
     * 拿它去填 header 會讓整個請求被打回票,所以那些猜測一律排在 JWT 後面。
     */
    private fun JsonObject.accountId(token: String): String? =
        obj("account")?.str("id")
            ?: obj("user")?.str("account_id")
            ?: jwtAccountId(token)
            ?: str("accountId", "account_id")
            ?: obj("account")?.str("account_id", "accountId")
            ?: obj("user")?.str("id")
            ?: firstAccount()?.str("account_id", "id")

    /**
     * Team / 多工作區的 session 常常一個帳號欄位都沒有,但 access token 的 payload 裡有。
     * token 是不透明字串,拆不開就當作「這裡沒有帳號 id」,不是錯誤。
     */
    private fun jwtAccountId(token: String): String? {
        val segment = token.split('.').getOrNull(1) ?: return null
        val decoded = decodeBase64Url(segment) ?: return null
        val payload = runCatching { json.parseToJsonElement(decoded).jsonObject }.getOrNull() ?: return null
        val auth = payload[AUTH_CLAIM] as? JsonObject ?: return null
        return auth.str("chatgpt_account_id") ?: auth.firstString("chatgpt_account_ids")
    }

    /**
     * base64url → 位元組。自己解而不是用 `android.util.Base64`,是因為那個類別在 JVM 單元測試裡
     * 是沒有實作的空殼;`java.util.Base64` 則會對缺 padding 的字串丟例外,而 JWT 一律不帶 padding。
     * 遇到不屬於這個字母表的字元就是「這段不是 JWT payload」,回 null 而不是丟例外。
     */
    private fun decodeBase64Url(segment: String): String? {
        val sextets = segment.takeWhile { it != '=' }.map { char ->
            BASE64_ALPHABET.indexOf(
                when (char) {
                    '-' -> '+'
                    '_' -> '/'
                    else -> char
                }
            )
        }
        if (sextets.size < 2 || sextets.any { it < 0 }) return null

        val bytes = ByteArray(sextets.size * 6 / 8)
        var buffer = 0
        var bits = 0
        var index = 0
        for (sextet in sextets) {
            buffer = (buffer shl 6) or sextet
            bits += 6
            if (bits >= 8) {
                bits -= 8
                bytes[index++] = ((buffer shr bits) and 0xFF).toByte()
            }
        }
        return String(bytes, Charsets.UTF_8)
    }

    /** `accounts` 兩種形狀都出現過:陣列,以及拿帳號 id 當 key 的物件。 */
    private fun JsonObject.firstAccount(): JsonObject? = when (val accounts = this["accounts"]) {
        is JsonArray -> accounts.firstOrNull() as? JsonObject
        is JsonObject -> accounts.values.firstOrNull() as? JsonObject
        else -> null
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    /** 陣列版的 [str]:取第一個真的是字串的元素,前面卡著 null 也不算數。 */
    private fun JsonObject.firstString(key: String): String? =
        (this[key] as? JsonArray)?.firstNotNullOfOrNull { element ->
            (element as? JsonPrimitive)
                ?.takeIf { it !is JsonNull }
                ?.content
                ?.takeIf { it.isNotBlank() }
        }

    /**
     * 全程用 `as?` 而不是 `jsonPrimitive`,因為後者對錯型別會丟例外——parser 不丟例外。
     * [JsonNull] 要另外擋:它是 JsonPrimitive 的一種,`content` 會給出字串 `"null"`。
     */
    private fun JsonObject.str(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key ->
            (this[key] as? JsonPrimitive)
                ?.takeIf { it !is JsonNull }
                ?.content
                ?.takeIf { it.isNotBlank() }
        }
}
