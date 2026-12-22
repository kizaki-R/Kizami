package com.kizakiworks.kizami.connector.claude

import com.kizakiworks.kizami.connector.api.ConnectorResult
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
import com.kizakiworks.kizami.core.network.HttpOutcome
import com.kizakiworks.kizami.core.network.execute
import java.time.Duration
import java.time.Instant
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Claude(Anthropic)—— **OAuth + Bearer**,走 Claude Code 的 OAuth client。
 *
 * 網頁 session cookie 會過期,OAuth 有 refresh token 可以續。
 *
 * OAuth token 讀用量的端點**不是** claude.ai,而是
 * **`https://api.anthropic.com/api/oauth/usage`**(帶 `Authorization: Bearer` +
 * `anthropic-version` + `anthropic-beta`),需要 token 帶 `user:profile` scope
 * (`OAuthProviders.CLAUDE` 的 scope 有)。回應解析見
 * [ClaudeUsageParser];plan 從 `subscriptionType` 讀。
 *
 * 只做唯讀查詢,絕不代理送 prompt(服務條款的安全線)。
 */
class ClaudeConnector(
    private val oauthConfig: OAuthConfig,
    private val client: OkHttpClient = GaugeHttp.client,
    private val now: () -> Instant = Instant::now
) : UsageConnector {

    override val providerId = ProviderId.CLAUDE

    override val tier = SourceTier.SEMI_OFFICIAL

    override val capabilities = setOf(
        Capability.USAGE_PERCENT,
        Capability.RESET_TIME,
        Capability.MULTI_WINDOW
    )

    /** 429 不給 Retry-After 而且會封數小時,所以下限訂在 15 分鐘,由 orchestrator 強制。 */
    override val minPollInterval: Duration = Duration.ofMinutes(15)

    override suspend fun testConnection(credentials: Credentials): ConnectorResult<Unit> =
        when (val r = fetchUsage(credentials)) {
            is ConnectorResult.Success -> ConnectorResult.Success(Unit)
            is ConnectorResult.AuthExpired -> r
            is ConnectorResult.RateLimited -> r
            is ConnectorResult.EndpointChanged -> r
            is ConnectorResult.NetworkError -> r
            is ConnectorResult.ServerError -> r
        }

    override suspend fun fetchUsage(credentials: Credentials): ConnectorResult<List<UsageSnapshot>> {
        val token = (credentials as? Credentials.OAuthToken)?.accessToken?.takeIf { it.isNotBlank() }
            ?: return ConnectorResult.AuthExpired()

        val request = Request.Builder()
            .url(USAGE_URL)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            // Anthropic API 的固定 header;oauth/usage 端點靠 anthropic-beta 開通 OAuth 用量查詢
            .header("anthropic-version", ANTHROPIC_VERSION)
            .header("anthropic-beta", ANTHROPIC_BETA_OAUTH)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        return when (val outcome = client.execute(request)) {
            is HttpOutcome.Ok -> parseUsage(outcome.body)
            // 401 多半是 token 失效,403 常是別的理由;原文留著,使用者才知道是哪一種
            is HttpOutcome.Unauthorized ->
                ConnectorResult.AuthExpired("HTTP ${outcome.code} ${outcome.body.take(DETAIL_CHARS)}")
            is HttpOutcome.TooManyRequests -> ConnectorResult.RateLimited(outcome.retryAfter)
            is HttpOutcome.Failure -> ConnectorResult.ServerError(outcome.code)
            is HttpOutcome.Offline -> ConnectorResult.NetworkError(outcome.detail)
        }
    }

    private fun parseUsage(body: String): ConnectorResult<List<UsageSnapshot>> {
        // 不是 JSON 多半是轉址頁或挑戰頁,重新連接即可;EndpointChanged 會停用這家,不能誤報
        if (!ClaudeUsageParser.isJsonObject(body)) return ConnectorResult.AuthExpired("response was not JSON")
        val parsed = ClaudeUsageParser.parse(body, now())
            ?: return ConnectorResult.EndpointChanged("unrecognised oauth/usage payload: ${body.take(SAMPLE)}")

        // 方案等級跟用量同一份回應讀到;蓋在每一筆上(下游取 firstNotNullOfOrNull,哪筆排第一會變)
        val plan = ClaudeUsageParser.prettyPlanName(parsed.subscriptionType)
            ?: return ConnectorResult.Success(parsed.snapshots)
        return ConnectorResult.Success(parsed.snapshots.map { it.copy(planName = plan) })
    }

    override fun credentialSpec() = CredentialSpec(
        kind = CredentialKind.OAUTH_PKCE,
        fields = emptyList(),
        instructionsKey = "claude_instructions",
        riskNoticeKey = "claude_risk",
        oauth = oauthConfig
    )

    companion object {
        private const val USAGE_URL = "https://api.anthropic.com/api/oauth/usage"
        private const val ANTHROPIC_VERSION = "2023-06-01"

        /** oauth/usage 是 beta 端點,靠這個 header 開通(值來自 openclaw 的實證)。 */
        private const val ANTHROPIC_BETA_OAUTH = "oauth-2025-04-20"
        private const val SAMPLE = 160
        private const val DETAIL_CHARS = 300

        /** 誠實表明身分:這是第三方的唯讀用量工具,不假冒瀏覽器或官方客戶端。 */
        private const val USER_AGENT = "Kizami (unofficial usage viewer; Android)"
    }
}
