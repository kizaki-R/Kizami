package com.kizakiworks.kizami.connector.grok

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
 * Grok(xAI)—— 「Grok Build」的 OAuth token,打 Grok CLI 自己用的計費端點。
 *
 * 用 `cli-chat-proxy.grok.com/v1/billing?format=credits` 而不是 grok.com 的 gRPC-Web:
 * 同樣的 token,回的是 JSON,
 * 不必逆向 protobuf 欄位編號,也不用裝成瀏覽器過 Cloudflare。
 * `X-XAI-Token-Auth` 是在告訴代理這張 token 屬於哪一種,CLI 的請求都帶。
 */
class GrokConnector(
    private val oauthConfig: OAuthConfig,
    private val client: OkHttpClient = GaugeHttp.client,
    private val now: () -> Instant = Instant::now
) : UsageConnector {

    override val providerId = ProviderId.GROK

    override val tier = SourceTier.SEMI_OFFICIAL

    override val capabilities = setOf(Capability.USAGE_PERCENT, Capability.RESET_TIME)

    override val minPollInterval: Duration = Duration.ofMinutes(20)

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

        return when (val outcome = client.execute(get(BILLING_URL, token))) {
            is HttpOutcome.Ok -> classify(outcome.body, token)
            is HttpOutcome.Unauthorized ->
                ConnectorResult.AuthExpired("HTTP ${outcome.code} ${outcome.body.take(DETAIL_CHARS)}")
            is HttpOutcome.TooManyRequests -> ConnectorResult.RateLimited(outcome.retryAfter)
            is HttpOutcome.Failure -> ConnectorResult.ServerError(outcome.code)
            is HttpOutcome.Offline -> ConnectorResult.NetworkError(outcome.detail)
        }
    }

    /**
     * 2xx 但解不出來分兩種:不是 JSON(轉址頁、挑戰頁)→ 重新連接即可;
     * 是 JSON 卻認不得 → 才是端點改版。後者是單向門,不能誤報。
     */
    private suspend fun classify(body: String, token: String): ConnectorResult<List<UsageSnapshot>> {
        if (!GrokBillingParser.isJsonObject(body)) return ConnectorResult.AuthExpired("response was not JSON")
        if (GrokBillingParser.parse(body, now(), null) == null) {
            return ConnectorResult.EndpointChanged("unrecognised billing JSON: ${GrokBillingParser.describe(body)}")
        }
        val snapshots = GrokBillingParser.parse(body, now(), loadPlanName(token)).orEmpty()
        return ConnectorResult.Success(snapshots)
    }

    /** 方案名拿不到不影響用量。 */
    private suspend fun loadPlanName(token: String): String? =
        (client.execute(get(SETTINGS_URL, token)) as? HttpOutcome.Ok)?.let { GrokBillingParser.planName(it.body) }

    private fun get(url: String, token: String): Request =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("X-XAI-Token-Auth", TOKEN_AUTH)
            .header("Accept", "application/json")
            .build()

    override fun credentialSpec() = CredentialSpec(
        kind = CredentialKind.OAUTH_PKCE,
        fields = emptyList(),
        instructionsKey = "grok_instructions",
        riskNoticeKey = "grok_risk",
        oauth = oauthConfig
    )

    companion object {
        const val BILLING_URL = "https://cli-chat-proxy.grok.com/v1/billing?format=credits"
        const val SETTINGS_URL = "https://cli-chat-proxy.grok.com/v1/settings"
        private const val TOKEN_AUTH = "xai-grok-cli"
        private const val DETAIL_CHARS = 300
    }
}
