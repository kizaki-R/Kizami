package com.kizakiworks.kizami.connector.gemini

import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.connector.api.DiagnosticsSource
import com.kizakiworks.kizami.connector.api.QuotaDiagnostics
import com.kizakiworks.kizami.connector.api.UsageConnector
import com.kizakiworks.kizami.core.model.Capability
import com.kizakiworks.kizami.core.model.CredentialKind
import com.kizakiworks.kizami.core.model.CredentialSpec
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.model.ProviderId
import com.kizakiworks.kizami.core.model.SourceTier
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.network.GaugeHttp
import com.kizakiworks.kizami.core.network.HttpResponseOutcome
import com.kizakiworks.kizami.core.network.executeAny
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Gemini —— **Antigravity OAuth + Bearer 打 Cloud Code**(取代 WebView 走訪的 [GeminiConnector])。
 *
 * 規律跟另外三家一樣:騎官方工具的 OAuth client(這家是 Google Antigravity),
 * refresh token 由 `SyncOrchestrator` 自動續,不再需要在 WebView 裡重登 Google。
 *
 * 取數(對照 `robinebers/openusage` 的 Antigravity provider):
 * 1. `loadCodeAssist`(帶 Antigravity 的 client metadata)拿方案名與帳號的 `cloudaicompanionProject`;
 *    它失敗不影響用量。
 * 2. `POST {cloudcode-pa}/v1internal:retrieveUserQuotaSummary`,body `{"project": …}`;
 *    拿不到 project 或對方不收就退回 `{}`。project 只在這次抓取的記憶體裡,不存、不進 log。
 * 3. `prod` 沒有帶齊四個共用池 bucket 時,再問 `daily` 並合併(其中一個 host 可能整池缺席)。
 *
 * ⚠ Google 可能不把 Gemini 池給第三方 client(實際只回過「Claude and GPT models」)。
 * **不要**靠假冒官方客戶端的完整 User-Agent 去拿:那是冒充身分繞過對方的限制。拿不到就空白。
 *
 * ⚠ 認不得的回應回 [ConnectorResult.EndpointChanged],
 * `detail` 帶 HTTP 狀態與前 600 字原文,讓登入畫面直接顯示、下一輪照真樣本寫 parser。
 * 但 EndpointChanged 是單向門(會 kill switch 這家),所以**只有「連線成功、回應 2xx、卻認不得」**
 * 才用它;401/403 → AuthExpired、網路不通 → NetworkError、5xx → ServerError,一律不走這條。
 */
class GeminiOAuthConnector(
    private val oauthConfig: OAuthConfig,
    private val client: OkHttpClient = GaugeHttp.client,
    private val now: () -> Instant = Instant::now,
    private val hosts: List<String> = DEFAULT_HOSTS
) : UsageConnector,
    DiagnosticsSource {

    override val providerId = ProviderId.GEMINI

    override val tier = SourceTier.SEMI_OFFICIAL

    override val capabilities = setOf(Capability.USAGE_PERCENT, Capability.RESET_TIME, Capability.MULTI_WINDOW)

    override val minPollInterval: Duration = Duration.ofMinutes(15)

    private val _diagnostics = MutableStateFlow<QuotaDiagnostics?>(null)

    /**
     * 最近一次**成功解析**的回應攤開成 bucket 清單,只放記憶體(詳情頁的診斷區塊讀它)。
     * 失敗的抓取不清掉它——舊診斷帶著自己的 fetchedAt,UI 會顯示它是什麼時候的,不會冒充現在。
     * 行程重啟就空了,UI 因此誠實說「尚無診斷資料」。不存回應原文,也不含任何帳號識別。
     */
    override val diagnostics: StateFlow<QuotaDiagnostics?> = _diagnostics

    /**
     * 首次連線的檢查比背景同步嚴一點:「認得格式、但裡面一個可用 bucket 都沒有」在背景是正常的
     * 空回應,在首次連線卻代表使用者會看到一片空白還以為連上了——所以這裡當成需要看原文的情況。
     */
    override suspend fun testConnection(credentials: Credentials): ConnectorResult<Unit> =
        when (val r = fetch(credentials)) {
            is Fetched.Ok -> if (r.snapshots.isEmpty()) {
                ConnectorResult.EndpointChanged("quota summary has no recognised buckets: ${r.sample}")
            } else {
                ConnectorResult.Success(Unit)
            }
            is Fetched.Failed -> r.result
        }

    override suspend fun fetchUsage(credentials: Credentials): ConnectorResult<List<UsageSnapshot>> =
        when (val r = fetch(credentials)) {
            is Fetched.Ok -> ConnectorResult.Success(r.snapshots)
            is Fetched.Failed -> r.result
        }

    private sealed interface Fetched {
        data class Ok(val snapshots: List<UsageSnapshot>, val sample: String) : Fetched
        data class Failed(val result: ConnectorResult<Nothing>) : Fetched
    }

    private suspend fun fetch(credentials: Credentials): Fetched {
        val token = (credentials as? Credentials.OAuthToken)?.accessToken?.takeIf { it.isNotBlank() }
            ?: return Fetched.Failed(ConnectorResult.AuthExpired())

        val account = loadAccount(token)
        val replies = Replies()
        for (host in hosts) {
            if (replies.add(hostLabel(host), askSummary(host, token, account.project))) break
        }
        if (replies.bodies.isEmpty()) return Fetched.Failed(replies.failure())
        val bodies = replies.bodies

        val fetchedAt = now()
        val parsed = GeminiQuotaParser.parseDetailed(bodies, fetchedAt, account.planName)
            ?: return Fetched.Failed(
                ConnectorResult.EndpointChanged(
                    "HTTP 200 unrecognised quota summary: ${bodies.first().body.clip(SAMPLE_CHARS)}"
                )
            )
        _diagnostics.value = QuotaDiagnostics(
            fetchedAt = fetchedAt,
            hosts = bodies.map { it.host }.distinct(),
            buckets = parsed.buckets,
            // 每個 host 各一份結構:分辨「某個 host 整池缺席」與「結構改了被靜默丟掉」靠的就是這個
            shapes = bodies.map { GeminiQuotaParser.shapeOf(it.body).copy(host = it.host) }
        )
        return Fetched.Ok(parsed.snapshots, bodies.first().body.clip(SAMPLE_CHARS))
    }

    /**
     * 各個 host 的回覆彙整。失敗的優先序:授權被拒 > 被限流 > 伺服器錯誤 > 連不上——
     * 授權問題使用者要處理,網路問題等一下就好,排前面的才是該被看見的。
     */
    private class Replies {
        val bodies = mutableListOf<GeminiQuotaParser.HostBody>()
        private var authFailure: String? = null
        private var rateLimited = false
        private var offline: String? = null
        private var lastHttp: Int? = null

        /** @return true = 不必再問下一個 host(已帶齊,或換 host 結果也一樣)。 */
        fun add(host: String, outcome: HttpResponseOutcome): Boolean = when (outcome) {
            is HttpResponseOutcome.Offline -> {
                offline = outcome.detail
                false
            }
            is HttpResponseOutcome.Response -> when {
                outcome.code in 200..299 -> {
                    bodies += GeminiQuotaParser.HostBody(host, outcome.body)
                    // 第一個 host 就帶齊四個池,另一個 host 的答案不可能改變結果
                    GeminiQuotaParser.isComplete(outcome.body)
                }
                // 同一張 token 換 host 也一樣會被拒,不必再試
                outcome.code == 401 || outcome.code == 403 -> {
                    authFailure = "HTTP ${outcome.code} ${outcome.body.clip()}"
                    true
                }
                outcome.code == 429 -> {
                    rateLimited = true
                    false
                }
                else -> {
                    lastHttp = outcome.code
                    false
                }
            }
        }

        fun failure(): ConnectorResult<Nothing> {
            val auth = authFailure
            val http = lastHttp
            return when {
                auth != null -> ConnectorResult.AuthExpired(auth)
                rateLimited -> ConnectorResult.RateLimited(null)
                http != null -> ConnectorResult.ServerError(http)
                else -> ConnectorResult.NetworkError(offline ?: "no response")
            }
        }
    }

    /** `https://daily-cloudcode-pa...` → `daily`,其餘 `prod`。只給診斷顯示用。 */
    private fun hostLabel(url: String): String = if (url.contains("://daily-")) "daily" else "prod"

    private class Account(val planName: String?, val project: String?)

    /** 兩項都是加分項:任何失敗都回空的,不拖累用量。 */
    private suspend fun loadAccount(token: String): Account {
        for (host in hosts) {
            val request = post(host + LOAD_CODE_ASSIST_PATH, token, LOAD_CODE_ASSIST_BODY, USER_AGENT_CLIENT)
            val reply = client.executeAny(request) as? HttpResponseOutcome.Response
            if (reply != null && reply.code in 200..299) {
                return Account(GeminiQuotaParser.planName(reply.body), projectIdOf(reply.body))
            }
            if (reply != null && (reply.code == 401 || reply.code == 403)) break
        }
        return Account(planName = null, project = null)
    }

    /** 帶 project 問;對方不收這個 project 就退回空 body——空 body 是實機確定通的那條路。 */
    private suspend fun askSummary(host: String, token: String, project: String?): HttpResponseOutcome {
        if (project != null) {
            val body = buildJsonObject { put("project", project) }.toString()
            val outcome = client.executeAny(post(host + SUMMARY_PATH, token, body, USER_AGENT_QUOTA))
            if (outcome !is HttpResponseOutcome.Response || outcome.code !in PROJECT_REJECTED) return outcome
        }
        return client.executeAny(post(host + SUMMARY_PATH, token, "{}", USER_AGENT_QUOTA))
    }

    private fun post(url: String, token: String, body: String, userAgent: String): Request =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .header("User-Agent", userAgent)
            .post(body.toRequestBody(JSON))
            .build()

    override fun credentialSpec() = CredentialSpec(
        kind = CredentialKind.OAUTH_PKCE,
        fields = emptyList(),
        instructionsKey = "gemini_instructions",
        riskNoticeKey = "gemini_risk",
        oauth = oauthConfig
    )

    companion object {
        /** prod 優先;daily 只在 prod 的回答不完整時才問(openusage 的觀察:daily 可能整池缺席)。 */
        val DEFAULT_HOSTS = listOf("https://cloudcode-pa.googleapis.com", "https://daily-cloudcode-pa.googleapis.com")

        private const val SUMMARY_PATH = "/v1internal:retrieveUserQuotaSummary"
        private const val LOAD_CODE_ASSIST_PATH = "/v1internal:loadCodeAssist"

        /** Antigravity 自己的 ClientMetadata 列舉名;缺了 Google 不會回方案(openusage 的註解)。 */
        private const val LOAD_CODE_ASSIST_BODY =
            """{"metadata":{"ideType":"ANTIGRAVITY","platform":"PLATFORM_UNSPECIFIED","pluginType":"GEMINI"}}"""

        private val PROJECT_REJECTED = setOf(400, 403, 404)

        private const val USER_AGENT_QUOTA = "antigravity"
        private const val USER_AGENT_CLIENT = "antigravity/2.24.0 (aidev_client; os_type=android; arch=arm64)"

        /** 登入畫面要顯示的原文長度(任務指定約 600 字)。 */
        const val SAMPLE_CHARS = 600

        private val JSON = "application/json".toMediaType()
    }
}

/** `loadCodeAssist` 的 `cloudaicompanionProject`:字串,或帶 `id` 的物件。認不得回 null。 */
private fun projectIdOf(body: String): String? = runCatching {
    val value = Json.parseToJsonElement(body).jsonObject["cloudaicompanionProject"]
    val id = if (value is JsonObject) value["id"] else value
    (id as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}.getOrNull()

private fun String.clip(max: Int = GeminiOAuthConnector.SAMPLE_CHARS): String {
    val flat = replace('\n', ' ').replace('\r', ' ').trim()
    return if (flat.length <= max) flat else flat.take(max) + "…"
}
