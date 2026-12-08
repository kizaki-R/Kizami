package com.kizakiworks.kizami.connector.codex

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
 * ChatGPT / Codex —— **OAuth + Bearer**,走 Codex CLI 的 OAuth client(auth.openai.com)。
 *
 * 用量端點是 `chatgpt.com/backend-api/wham/usage`,帶 `Authorization: Bearer <OAuth token>` +
 * `ChatGPT-Account-ID`(從 token 的 JWT payload 取)。有 refresh token,session 不會幾週就失效。
 */
class CodexConnector(
    private val oauthConfig: OAuthConfig,
    private val client: OkHttpClient = GaugeHttp.client,
    private val now: () -> Instant = Instant::now
) : UsageConnector {

    override val providerId = ProviderId.CHATGPT

    override val tier = SourceTier.SEMI_OFFICIAL

    override val capabilities = setOf(
        Capability.USAGE_PERCENT,
        Capability.RESET_TIME,
        Capability.BALANCE,
        Capability.MULTI_WINDOW
    )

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

        val builder = Request.Builder()
            .url(USAGE_URL)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            // Codex 桌面版每次都送的兩個;端點拿它們認客戶端,少了回應形狀會不一樣,照抄
            .header("OpenAI-Beta", "codex-1")
            .header("originator", "Codex Desktop")
            .header("User-Agent", USER_AGENT)
        // 帳號 id 從 token 的 JWT payload 取(個人帳號可能沒有 → 不送這個 header)
        CodexSessionParser.accountIdFromToken(token)?.let { builder.header(HEADER_ACCOUNT_ID, it) }

        return when (val outcome = client.execute(builder.get().build())) {
            is HttpOutcome.Ok ->
                CodexUsageParser.parse(outcome.body, now())
                    ?.let { ConnectorResult.Success(it) }
                    ?: ConnectorResult.EndpointChanged("unrecognised wham/usage payload: ${outcome.body.take(SAMPLE)}")

            is HttpOutcome.Unauthorized -> ConnectorResult.AuthExpired()
            is HttpOutcome.TooManyRequests -> ConnectorResult.RateLimited(outcome.retryAfter)
            is HttpOutcome.Failure -> ConnectorResult.ServerError(outcome.code)
            is HttpOutcome.Offline -> ConnectorResult.NetworkError(outcome.detail)
        }
    }

    override fun credentialSpec() = CredentialSpec(
        kind = CredentialKind.OAUTH_PKCE,
        fields = emptyList(),
        instructionsKey = "codex_instructions",
        riskNoticeKey = "codex_risk",
        oauth = oauthConfig
    )

    companion object {
        private const val USAGE_URL = "https://chatgpt.com/backend-api/wham/usage"

        /** ID 全大寫是 Codex 桌面版的原樣拼法。 */
        private const val HEADER_ACCOUNT_ID = "ChatGPT-Account-ID"
        private const val SAMPLE = 120

        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }
}
