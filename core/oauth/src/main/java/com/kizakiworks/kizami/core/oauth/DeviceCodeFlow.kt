package com.kizakiworks.kizami.core.oauth

import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.DeviceCodeStyle
import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.network.GaugeHttp
import com.kizakiworks.kizami.core.network.HttpResponseOutcome
import com.kizakiworks.kizami.core.network.executeAny
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 向對方要到的一組 device code。UI 只需要前四個欄位;[handle] 是輪詢用的內部識別,
 * 不顯示、不存檔(它等同「一個還沒被核准的授權請求」,離開 app 就沒有意義)。
 */
data class DeviceCodeSession(
    /** 要給使用者看的短碼。 */
    val userCode: String,
    /** 使用者該開的頁面(不含碼)。 */
    val verificationUrl: String,
    /** 對方給了「碼已經帶在網址裡」的版本就用它——使用者連輸入都省了。 */
    val verificationUrlComplete: String?,
    /** 碼失效的時間(epoch ms)。UI 倒數用,輪詢也用它判斷放棄。 */
    val expiresAtMillis: Long,
    val intervalSeconds: Int,
    internal val handle: String
) {
    /** 「開啟頁面」按鈕實際要開的網址。 */
    val openUrl: String get() = verificationUrlComplete ?: verificationUrl
}

sealed interface DeviceCodeStart {
    data class Ready(val session: DeviceCodeSession) : DeviceCodeStart

    /** 連碼都要不到。[detail] 是對方的原話或狀態碼——要顯示在畫面上,不是寫 log。 */
    data class Failed(val detail: String) : DeviceCodeStart
}

sealed interface DeviceCodeResult {
    data class Success(val credentials: Credentials.OAuthToken) : DeviceCodeResult

    /** 碼過期了,使用者來不及(或忘了)確認。 */
    data object Expired : DeviceCodeResult

    /** 使用者在對方頁面按了拒絕。 */
    data object Denied : DeviceCodeResult

    data class Failed(val detail: String) : DeviceCodeResult
}

/** 單次輪詢的結論。`Transient` 與 `Fatal` 的差別:前者值得再試,後者再試也一樣。 */
internal sealed interface PollStep {
    data object Pending : PollStep
    data object SlowDown : PollStep
    data class Done(val credentials: Credentials.OAuthToken) : PollStep
    data object Expired : PollStep
    data object Denied : PollStep
    data class Fatal(val detail: String) : PollStep
    data class Transient(val detail: String) : PollStep
}

/** 兩種 device code 方言的共同介面。狀態機([DeviceCodeFlow.awaitWith])只認這個。 */
internal interface DeviceCodeProtocol {
    suspend fun requestCode(): DeviceCodeStart
    suspend fun pollOnce(session: DeviceCodeSession): PollStep
}

/**
 * Device code flow —— 桌面 CLI 那種「畫面顯示短碼、去網頁確認、app 自己等結果」的登入。
 *
 * **為什麼手機上要用它**:loopback 要靠瀏覽器把使用者導回本機 server,在手機上不可靠
 * (xAI 給的是碼頁;OpenAI 授權成功後 app 可能在背景收不到)。
 * device code 只有 app 往外打的請求,**不需要任何傳入連線**,使用者在哪個瀏覽器、
 * 甚至另一台裝置上確認都行。
 *
 * 兩種方言:
 * - [DeviceCodeStyle.RFC8628]:標準,xAI 的 OIDC discovery 明列 device_code grant。
 * - [DeviceCodeStyle.OPENAI_DEVICEAUTH]:Codex CLI `--device-auth` 的實際做法,
 *   端點與欄位逐一對照 github.com/openai/codex `codex-rs/login/src/device_code_auth.rs`。
 *
 * 所有失敗都以回傳值表達;唯一會丟的是協程取消(那是呼叫端要的)。
 */
object DeviceCodeFlow {

    suspend fun start(
        config: OAuthConfig,
        client: OkHttpClient = GaugeHttp.client,
        nowMillis: () -> Long = System::currentTimeMillis
    ): DeviceCodeStart {
        val protocol =
            protocolFor(config, client, nowMillis) ?: return DeviceCodeStart.Failed("device code is not configured for this provider")
        return protocol.requestCode()
    }

    /**
     * 輪詢到有結論為止。取消就是取消 [kotlinx.coroutines.Job]——`delay` 是取消點,
     * 取消後不會再多打一次請求。
     */
    suspend fun await(
        config: OAuthConfig,
        session: DeviceCodeSession,
        client: OkHttpClient = GaugeHttp.client,
        nowMillis: () -> Long = System::currentTimeMillis,
        now: () -> Instant = Instant::now
    ): DeviceCodeResult {
        val protocol = protocolFor(config, client, nowMillis, now)
            ?: return DeviceCodeResult.Failed("device code is not configured for this provider")
        return awaitWith(protocol, session, nowMillis)
    }

    private fun protocolFor(
        config: OAuthConfig,
        client: OkHttpClient,
        nowMillis: () -> Long,
        now: () -> Instant = Instant::now
    ): DeviceCodeProtocol? {
        val device = config.deviceCode ?: return null
        return when (device.style) {
            DeviceCodeStyle.RFC8628 -> Rfc8628Protocol(config, client, nowMillis, now)
            DeviceCodeStyle.OPENAI_DEVICEAUTH -> OpenAiDeviceAuthProtocol(config, client, nowMillis, now)
        }
    }

    /**
     * 狀態機。規則照 RFC 8628 §3.5:
     * - 先等一個 interval 再問第一次(使用者不可能在 0 秒內確認完)
     * - `authorization_pending` 繼續等;`slow_down` 把間隔 +5 秒
     * - `expired_token` / `access_denied` 是終點,不重試
     * - 網路抖動(手機切到瀏覽器、換網路)很常見,連續 [MAX_TRANSIENT] 次才放棄——
     *   而且放棄時把最後一次的原因帶出去,不是靜默掛掉
     */
    internal suspend fun awaitWith(
        protocol: DeviceCodeProtocol,
        session: DeviceCodeSession,
        nowMillis: () -> Long,
        sleep: suspend (Long) -> Unit = { delay(it) }
    ): DeviceCodeResult {
        var intervalSeconds = session.intervalSeconds.coerceAtLeast(MIN_INTERVAL_SECONDS)
        var transientInARow = 0

        while (true) {
            sleep(intervalSeconds * MILLIS)
            if (nowMillis() >= session.expiresAtMillis) return DeviceCodeResult.Expired

            // null = 還沒有結論,繼續等
            val finished: DeviceCodeResult? = when (val step = protocol.pollOnce(session)) {
                is PollStep.Done -> DeviceCodeResult.Success(step.credentials)
                PollStep.Expired -> DeviceCodeResult.Expired
                PollStep.Denied -> DeviceCodeResult.Denied
                is PollStep.Fatal -> DeviceCodeResult.Failed(step.detail)
                PollStep.Pending -> {
                    transientInARow = 0
                    null
                }
                PollStep.SlowDown -> {
                    transientInARow = 0
                    intervalSeconds += SLOW_DOWN_STEP_SECONDS
                    null
                }
                is PollStep.Transient -> {
                    transientInARow++
                    DeviceCodeResult.Failed(step.detail).takeIf { transientInARow >= MAX_TRANSIENT }
                }
            }
            if (finished != null) return finished
        }
    }

    internal const val MIN_INTERVAL_SECONDS = 1
    internal const val DEFAULT_INTERVAL_SECONDS = 5
    internal const val DEFAULT_EXPIRES_SECONDS = 900L
    internal const val SLOW_DOWN_STEP_SECONDS = 5
    internal const val MAX_TRANSIENT = 5
    private const val MILLIS = 1_000L
}

private val lenientJson = Json { ignoreUnknownKeys = true }

private fun parseObject(body: String): JsonObject? =
    runCatching { lenientJson.parseToJsonElement(body).jsonObject }.getOrNull()

/** 字串或數字都收(OpenAI 的 interval 是字串,RFC 是數字)。 */
private fun JsonObject.text(key: String): String? =
    this[key]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it.isNotBlank() }

private fun JsonObject.number(key: String): Long? = text(key)?.trim()?.toLongOrNull()

/** 錯誤回應 → 一行給人看的話。優先用標準的 error / error_description,不然截一段原文。 */
internal fun describeError(code: Int, body: String): String {
    val obj = parseObject(body)
    val error = obj?.text("error")
    val description = obj?.text("error_description")
    val message = when {
        error != null && description != null -> "$error: $description"
        error != null -> error
        else -> body.clip()
    }
    return if (message.isBlank()) "HTTP $code" else "HTTP $code $message"
}

internal fun String.clip(max: Int = 300): String {
    val flat = replace('\n', ' ').replace('\r', ' ').trim()
    return if (flat.length <= max) flat else flat.take(max) + "…"
}

/** RFC 8628。 */
internal class Rfc8628Protocol(
    private val config: OAuthConfig,
    private val client: OkHttpClient,
    private val nowMillis: () -> Long,
    private val now: () -> Instant
) : DeviceCodeProtocol {

    private val device = requireNotNull(config.deviceCode)

    override suspend fun requestCode(): DeviceCodeStart {
        val form = FormBody.Builder().add("client_id", config.clientId).apply {
            if (config.scopes.isNotEmpty()) add("scope", config.scopeString)
        }.build()
        val request = Request.Builder()
            .url(device.deviceAuthorizationUrl)
            .header("Accept", "application/json")
            .post(form)
            .build()

        return when (val outcome = client.executeAny(request)) {
            is HttpResponseOutcome.Offline -> DeviceCodeStart.Failed("network: ${outcome.detail}")
            is HttpResponseOutcome.Response -> {
                if (outcome.code !in 200..299) return DeviceCodeStart.Failed(describeError(outcome.code, outcome.body))
                parseSession(outcome.body)
            }
        }
    }

    private fun parseSession(body: String): DeviceCodeStart {
        val obj = parseObject(body)
        val deviceCode = obj?.text("device_code")
        val userCode = obj?.text("user_code")
        // Google 老文件把欄位叫 verification_url,標準是 verification_uri——兩個都收
        val url = obj?.text("verification_uri") ?: obj?.text("verification_url") ?: device.verificationUrl
        if (deviceCode == null || userCode == null || url == null) {
            // 不把 body 帶出去:裡面有 device_code。只說缺了什麼
            val missing = listOfNotNull(
                "device_code".takeIf { deviceCode == null },
                "user_code".takeIf { userCode == null },
                "verification_uri".takeIf { url == null }
            )
            return DeviceCodeStart.Failed("unexpected device authorization response, missing: ${missing.joinToString()}")
        }
        val expires = obj.number("expires_in") ?: DeviceCodeFlow.DEFAULT_EXPIRES_SECONDS
        return DeviceCodeStart.Ready(
            DeviceCodeSession(
                userCode = userCode,
                verificationUrl = url,
                verificationUrlComplete = obj.text("verification_uri_complete"),
                expiresAtMillis = nowMillis() + expires * 1_000L,
                intervalSeconds = (obj.number("interval") ?: DeviceCodeFlow.DEFAULT_INTERVAL_SECONDS.toLong()).toInt(),
                handle = deviceCode
            )
        )
    }

    override suspend fun pollOnce(session: DeviceCodeSession): PollStep {
        val form = FormBody.Builder()
            .add("grant_type", GRANT_TYPE)
            .add("device_code", session.handle)
            .add("client_id", config.clientId)
            .apply { config.clientSecret?.let { add("client_secret", it) } }
            .build()
        val request = Request.Builder()
            .url(config.tokenUrl)
            .header("Accept", "application/json")
            .post(form)
            .build()

        return when (val outcome = client.executeAny(request)) {
            is HttpResponseOutcome.Offline -> PollStep.Transient("network: ${outcome.detail}")
            is HttpResponseOutcome.Response -> classify(outcome.code, outcome.body)
        }
    }

    private fun classify(code: Int, body: String): PollStep {
        // 成功與否看 body,不看狀態碼:有的伺服器 pending 回 400、有的回 200 + error、有的回 428
        OAuthFlow.parseToken(body, now())?.let { return PollStep.Done(it.credentials) }
        return when (parseObject(body)?.text("error")) {
            "authorization_pending" -> PollStep.Pending
            "slow_down" -> PollStep.SlowDown
            "expired_token" -> PollStep.Expired
            "access_denied" -> PollStep.Denied
            null -> if (code >= 500 || code == 429) {
                PollStep.Transient("HTTP $code")
            } else {
                PollStep.Fatal(describeError(code, body))
            }
            else -> PollStep.Fatal(describeError(code, body))
        }
    }

    private companion object {
        const val GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
    }
}

/**
 * OpenAI 的 deviceauth(Codex CLI `--device-auth`)。對照 openai/codex 的
 * `codex-rs/login/src/device_code_auth.rs`:
 *
 * 1. `POST {issuer}/api/accounts/deviceauth/usercode` JSON `{client_id}`
 *    → `{device_auth_id, user_code|usercode, interval(字串)}`;404 = 這台伺服器沒開 device code
 * 2. 使用者開 `{issuer}/codex/device` 輸入碼(15 分鐘內)
 * 3. `POST {issuer}/api/accounts/deviceauth/token` JSON `{device_auth_id, user_code}`
 *    輪詢:**403 / 404 = 還沒核准**,200 = `{authorization_code, code_challenge, code_verifier}`
 * 4. 一般的 `POST {issuer}/oauth/token`(表單)換 token,
 *    `redirect_uri = {issuer}/deviceauth/callback`,code_verifier 用第 3 步給的那個
 */
internal class OpenAiDeviceAuthProtocol(
    private val config: OAuthConfig,
    private val client: OkHttpClient,
    private val nowMillis: () -> Long,
    private val now: () -> Instant
) : DeviceCodeProtocol {

    private val device = requireNotNull(config.deviceCode)
    private val jsonType = "application/json".toMediaType()

    override suspend fun requestCode(): DeviceCodeStart {
        val body = buildJsonObject { put("client_id", config.clientId) }.toString().toRequestBody(jsonType)
        val request = Request.Builder().url(device.deviceAuthorizationUrl).header("Accept", "application/json").post(body).build()

        return when (val outcome = client.executeAny(request)) {
            is HttpResponseOutcome.Offline -> DeviceCodeStart.Failed("network: ${outcome.detail}")
            is HttpResponseOutcome.Response -> when {
                outcome.code == 404 ->
                    DeviceCodeStart.Failed("HTTP 404: device code login is not available for this account or server")
                outcome.code !in 200..299 -> DeviceCodeStart.Failed(describeError(outcome.code, outcome.body))
                else -> parseSession(outcome.body)
            }
        }
    }

    private fun parseSession(body: String): DeviceCodeStart {
        val obj = parseObject(body)
        val id = obj?.text("device_auth_id")
        val userCode = obj?.text("user_code") ?: obj?.text("usercode")
        val url = device.verificationUrl
        if (id == null || userCode == null || url == null) {
            val missing = listOfNotNull(
                "device_auth_id".takeIf { id == null },
                "user_code".takeIf { userCode == null },
                "verification url".takeIf { url == null }
            )
            return DeviceCodeStart.Failed("unexpected usercode response, missing: ${missing.joinToString()}")
        }
        return DeviceCodeStart.Ready(
            DeviceCodeSession(
                userCode = userCode,
                verificationUrl = url,
                verificationUrlComplete = null,
                // Codex CLI 自己放棄的時間就是 15 分鐘;回應裡沒有可靠的到期欄位
                expiresAtMillis = nowMillis() + DeviceCodeFlow.DEFAULT_EXPIRES_SECONDS * 1_000L,
                intervalSeconds = (obj.number("interval") ?: DeviceCodeFlow.DEFAULT_INTERVAL_SECONDS.toLong()).toInt(),
                handle = id
            )
        )
    }

    override suspend fun pollOnce(session: DeviceCodeSession): PollStep {
        val url = device.deviceAuthorizationUrl.replace(USERCODE_SUFFIX, TOKEN_SUFFIX)
        val body = buildJsonObject {
            put("device_auth_id", session.handle)
            put("user_code", session.userCode)
        }.toString().toRequestBody(jsonType)
        val request = Request.Builder().url(url).header("Accept", "application/json").post(body).build()

        return when (val outcome = client.executeAny(request)) {
            is HttpResponseOutcome.Offline -> PollStep.Transient("network: ${outcome.detail}")
            is HttpResponseOutcome.Response -> when {
                outcome.code in 200..299 -> exchange(outcome.body)
                // Codex CLI 的原話:403 或 404 都是「還沒核准」
                outcome.code == 403 || outcome.code == 404 -> PollStep.Pending
                outcome.code >= 500 || outcome.code == 429 -> PollStep.Transient("HTTP ${outcome.code}")
                else -> PollStep.Fatal(describeError(outcome.code, outcome.body))
            }
        }
    }

    /** 核准後拿到的是「授權碼 + 對方替我們產生的 verifier」,還要走一次標準換 token。 */
    private suspend fun exchange(pollBody: String): PollStep {
        val obj = parseObject(pollBody)
        val code = obj?.text("authorization_code")
        val verifier = obj?.text("code_verifier")
        // 不把 pollBody 帶出去:裡面有授權碼與 verifier
        if (code == null || verifier == null) {
            return PollStep.Fatal("unexpected deviceauth/token response, missing authorization_code or code_verifier")
        }
        val redirect = device.tokenRedirectUri ?: config.redirectUri
        return when (
            val token = OAuthFlow.exchangeCodeDetailed(config.copy(redirectUri = redirect), code, verifier, null, client, now)
        ) {
            is TokenOutcome.Success -> PollStep.Done(token.credentials)
            // 授權碼是一次性的:換失敗後重試沒有意義,所以一律 Fatal,讓使用者重來一次
            is TokenOutcome.Rejected -> PollStep.Fatal("token exchange ${describeError(token.code, token.body)}")
            is TokenOutcome.Unexpected -> PollStep.Fatal("token exchange: ${token.detail}")
            is TokenOutcome.NetworkError -> PollStep.Fatal("token exchange network: ${token.detail}")
        }
    }

    private companion object {
        const val USERCODE_SUFFIX = "/deviceauth/usercode"
        const val TOKEN_SUFFIX = "/deviceauth/token"
    }
}
