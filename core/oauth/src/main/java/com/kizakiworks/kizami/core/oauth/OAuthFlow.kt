package com.kizakiworks.kizami.core.oauth

import android.net.Uri
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.model.TokenRequestStyle
import com.kizakiworks.kizami.core.network.GaugeHttp
import com.kizakiworks.kizami.core.network.HttpResponseOutcome
import com.kizakiworks.kizami.core.network.executeAny
import java.net.URLDecoder
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** 授權碼換 token / refresh 的結果。 */
sealed interface OAuthResult {
    data class Success(val credentials: Credentials.OAuthToken) : OAuthResult

    /** 對方明確拒絕(400/401):refresh token 失效或參數錯,要使用者重新登入。 */
    data object Rejected : OAuthResult

    /** 回應看不懂 —— 多半表示這家的 OAuth 參數或格式改了。 */
    data class Unexpected(val detail: String) : OAuthResult

    data class NetworkError(val detail: String) : OAuthResult
}

/**
 * [OAuthResult] 的「不丟原話」版本,給 onboarding 與 device code 用。
 *
 * [OAuthResult.Rejected] 是 `data object`,連「以後想補一句話」的餘地都沒有;
 * 而 Google 的 token 端點失敗時(`redirect_uri_mismatch`、`invalid_client`…)真因只存在 body 裡。
 * 它不能直接改成帶欄位的 class——`sync` 的 `when` 是對 object 比對的——所以另開這個型別,
 * 舊的 [OAuthResult] 由它對映而來,行為不變。
 */
sealed interface TokenOutcome {
    data class Success(val credentials: Credentials.OAuthToken) : TokenOutcome

    /** 對方回了 4xx。[body] 是錯誤回應原文(token 端點的錯誤回應不含 token)。 */
    data class Rejected(val code: Int, val body: String) : TokenOutcome

    data class Unexpected(val detail: String) : TokenOutcome

    data class NetworkError(val detail: String) : TokenOutcome
}

/**
 * OAuth 2.0 授權碼 + PKCE。
 *
 * app 只做兩件事:組出授權網址、把授權碼換成 token。中間使用者在瀏覽器裡
 * 輸入帳密那一段完全不經過我們——這是這個做法比「貼 token」好的核心理由。
 */
object OAuthFlow {

    private val json = Json { ignoreUnknownKeys = true }

    fun buildAuthorizeUrl(config: OAuthConfig, pkce: PkcePair, state: String): String {
        val builder = Uri.parse(config.authorizeUrl).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", config.clientId)
            .appendQueryParameter("redirect_uri", config.redirectUri)
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", pkce.challenge)
            .appendQueryParameter("code_challenge_method", "S256")

        if (config.scopes.isNotEmpty()) {
            builder.appendQueryParameter("scope", config.scopeString)
        }
        config.extraAuthParams.forEach { (k, v) -> builder.appendQueryParameter(k, v) }

        return builder.build().toString()
    }

    /**
     * 從被攔下來的 redirect 網址取出授權碼。
     *
     * @return code,或 null 表示這個網址不是我們要的 / state 對不上(可能是 CSRF)。
     */
    fun extractCode(redirectUrl: String, expectedState: String): String? {
        val uri = runCatching { Uri.parse(redirectUrl) }.getOrNull() ?: return null
        val returnedState = uri.getQueryParameter("state")
        // state 對不上就當作沒發生過。寧可讓使用者重按一次登入
        if (returnedState != null && returnedState != expectedState) return null
        return uri.getQueryParameter("code")?.takeIf { it.isNotBlank() }
            // Claude 的 callback 頁面會把 code 放在 fragment 裡的情形也吃
            ?: uri.fragment?.let { Uri.parse("?$it").getQueryParameter("code") }
    }

    /**
     * 解析使用者從 callback 頁面**手動貼回來**的授權碼(Claude 走這條)。
     *
     * Anthropic 的頁面顯示的格式是 `code#state`,但人會亂貼:純 code、
     * 整條 callback 網址、頭尾多空白的版本都要吃。帶 state 的形態一律驗證,
     * 對不上就回 null——這是 CSRF 防線,不是吹毛求疵。
     *
     * 刻意只用字串操作(不用 `android.net.Uri`),讓純 JVM 測試測得到。
     */
    fun extractManualCode(input: String, expectedState: String): String? {
        val trimmed = input.trim()
        val looksLikeUrl = trimmed.startsWith("http://") || trimmed.startsWith("https://")
        val (code, state) = if (looksLikeUrl) parsePastedUrl(trimmed) else parseCodeHashState(trimmed)
        if (state != null && state != expectedState) return null
        return code?.takeIf { it.isNotBlank() }
    }

    /** 整條 callback 網址 → (code, state)。 */
    private fun parsePastedUrl(url: String): Pair<String?, String?> {
        val query = url.substringAfter('?', "").substringBefore('#')
        val params = query.split('&').mapNotNull { part ->
            part.split('=', limit = 2).takeIf { it.size == 2 }?.let { (k, v) ->
                k to runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
            }
        }.toMap()
        return params["code"] to params["state"]
    }

    /** `code#state`(或純 code)→ (code, state)。 */
    private fun parseCodeHashState(text: String): Pair<String?, String?> =
        text.substringBefore('#') to text.substringAfter('#', "").takeIf { it.isNotEmpty() }

    suspend fun exchangeCode(
        config: OAuthConfig,
        code: String,
        verifier: String,
        state: String? = null,
        client: OkHttpClient = GaugeHttp.client,
        now: () -> Instant = Instant::now
    ): OAuthResult = exchangeCodeDetailed(config, code, verifier, state, client, now).toResult()

    /** 同 [exchangeCode],但失敗時把對方的原話一併交出來。 */
    suspend fun exchangeCodeDetailed(
        config: OAuthConfig,
        code: String,
        verifier: String,
        state: String? = null,
        client: OkHttpClient = GaugeHttp.client,
        now: () -> Instant = Instant::now
    ): TokenOutcome {
        val fields = buildMap {
            put("grant_type", "authorization_code")
            put("code", code)
            put("client_id", config.clientId)
            put("redirect_uri", config.redirectUri)
            put("code_verifier", verifier)
            // Google 的 Antigravity client 即使有 PKCE 也要帶 secret(其他家沒有這個欄位)
            config.clientSecret?.let { put("client_secret", it) }
            // Anthropic 的端點驗 state;標準表單流程不用,帶了反而有風險
            if (state != null && config.tokenStyle == TokenRequestStyle.JSON) put("state", state)
        }
        return postDetailed(config.tokenUrl, tokenRequestBody(config, fields), client, now)
    }

    suspend fun refresh(
        config: OAuthConfig,
        refreshToken: String,
        client: OkHttpClient = GaugeHttp.client,
        now: () -> Instant = Instant::now
    ): OAuthResult {
        val fields = buildMap {
            put("grant_type", "refresh_token")
            put("refresh_token", refreshToken)
            put("client_id", config.clientId)
            config.clientSecret?.let { put("client_secret", it) }
        }
        return postDetailed(config.tokenUrl, tokenRequestBody(config, fields), client, now).toResult()
    }

    /** 依這家端點吃的格式組請求 body。抽成 internal 是為了讓測試讀得到內容。 */
    internal fun tokenRequestBody(config: OAuthConfig, fields: Map<String, String>): RequestBody =
        when (config.tokenStyle) {
            TokenRequestStyle.FORM_URLENCODED ->
                FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()

            TokenRequestStyle.JSON ->
                buildJsonObject { fields.forEach { (k, v) -> put(k, v) } }
                    .toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
        }

    internal fun parseToken(body: String, now: Instant): OAuthResult.Success? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val access = root["access_token"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
        if (access.isNullOrBlank()) return null

        val refresh = root["refresh_token"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
        val expiresIn = root["expires_in"]?.let { runCatching { it.jsonPrimitive.longOrNull }.getOrNull() }

        return OAuthResult.Success(
            Credentials.OAuthToken(
                accessToken = access,
                refreshToken = refresh,
                expiresAt = expiresIn?.let(now::plusSeconds)
            )
        )
    }
}

/** 新舊兩種結果型別的對映。放在 object 外面只是為了不讓 [OAuthFlow] 的函式數超標。 */
private fun TokenOutcome.toResult(): OAuthResult = when (this) {
    is TokenOutcome.Success -> OAuthResult.Success(credentials)
    is TokenOutcome.Rejected -> OAuthResult.Rejected
    is TokenOutcome.Unexpected -> OAuthResult.Unexpected(detail)
    is TokenOutcome.NetworkError -> OAuthResult.NetworkError(detail)
}

/**
 * 送出 token 請求。**不看 body 以外的東西下結論**之前先把 body 留住:
 * 400/401/403 都算「被拒」,原文交給呼叫端決定要不要顯示。
 */
private suspend fun postDetailed(
    url: String,
    body: RequestBody,
    client: OkHttpClient,
    now: () -> Instant
): TokenOutcome {
    val request = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .post(body)
        .build()

    return when (val outcome = client.executeAny(request)) {
        is HttpResponseOutcome.Offline -> TokenOutcome.NetworkError(outcome.detail)
        is HttpResponseOutcome.Response -> when {
            outcome.code in 200..299 -> OAuthFlow.parseToken(outcome.body, now())
                ?.let { TokenOutcome.Success(it.credentials) }
                // 成功碼但沒有 access_token:body 可能夾帶別的 token,所以這裡不把原文帶出去
                ?: TokenOutcome.Unexpected("token response missing access_token")

            outcome.code == 400 || outcome.code == 401 || outcome.code == 403 ->
                TokenOutcome.Rejected(outcome.code, outcome.body)

            outcome.code == 429 -> TokenOutcome.NetworkError("rate limited")
            else -> TokenOutcome.Unexpected("HTTP ${outcome.code}")
        }
    }
}
