package com.kizakiworks.kizami.connector.opencodego

import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.connector.api.UsageConnector
import com.kizakiworks.kizami.core.model.Capability
import com.kizakiworks.kizami.core.model.CredentialField
import com.kizakiworks.kizami.core.model.CredentialFieldType
import com.kizakiworks.kizami.core.model.CredentialKind
import com.kizakiworks.kizami.core.model.CredentialSpec
import com.kizakiworks.kizami.core.model.Credentials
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
 * OpenCode Go —— 官方文件記載的用量端點,用 Go 的 API key 當 Bearer。
 *
 * 跟其他家不同:**沒有 OAuth**(文件只提到 API key),所以走貼上 key 的表單。
 * 建議使用者建立「受限」或「唯讀」的 key:Go 的 key 預設能呼叫模型,而我們只需要讀用量。
 * 唯讀 key 能不能打這個端點文件沒寫,連線失敗時 403 的原文會原樣顯示出來。
 */
class OpenCodeGoConnector(private val client: OkHttpClient = GaugeHttp.client, private val now: () -> Instant = Instant::now) :
    UsageConnector {

    override val providerId = ProviderId.OPENCODE_GO

    override val tier = SourceTier.OFFICIAL

    override val capabilities = setOf(Capability.USAGE_PERCENT, Capability.RESET_TIME, Capability.MULTI_WINDOW)

    override val minPollInterval: Duration = Duration.ofMinutes(5)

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
        val key = (credentials as? Credentials.ApiKey)?.key?.takeIf { it.isNotBlank() }
            ?: return ConnectorResult.AuthExpired()
        // 貼上時夾帶的中文、換行或零寬字元會讓 OkHttp 組標頭時丟例外,而 connector 絕不能丟例外
        if (!key.all { it in PRINTABLE_ASCII }) return ConnectorResult.AuthExpired(BAD_KEY_DETAIL)

        val request = Request.Builder()
            .url(USAGE_URL)
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        return when (val outcome = client.execute(request)) {
            is HttpOutcome.Ok -> classify(outcome.body)
            // 401 = key 不對;403 = 沒有 Go 訂閱,或這把 key 的權限不夠。原文留著,使用者才知道是哪一種
            is HttpOutcome.Unauthorized ->
                ConnectorResult.AuthExpired("HTTP ${outcome.code} ${outcome.body.take(DETAIL_CHARS)}")
            is HttpOutcome.TooManyRequests -> ConnectorResult.RateLimited(outcome.retryAfter)
            is HttpOutcome.Failure -> ConnectorResult.ServerError(outcome.code)
            is HttpOutcome.Offline -> ConnectorResult.NetworkError(outcome.detail)
        }
    }

    /** 不是 JSON → 多半是轉址頁,請重新連接;是 JSON 卻認不得 → 才是端點改版(單向門,不能誤報)。 */
    private fun classify(body: String): ConnectorResult<List<UsageSnapshot>> {
        if (!OpenCodeGoUsageParser.isJsonObject(body)) return ConnectorResult.AuthExpired("response was not JSON")
        val snapshots = OpenCodeGoUsageParser.parse(body, now())
            ?: return ConnectorResult.EndpointChanged("unrecognised usage JSON: ${OpenCodeGoUsageParser.describe(body)}")
        return ConnectorResult.Success(snapshots)
    }

    override fun credentialSpec() = CredentialSpec(
        kind = CredentialKind.API_KEY,
        fields = listOf(
            CredentialField(
                key = "api_key",
                labelKey = "api_key",
                type = CredentialFieldType.SECRET,
                hint = "oc_sk_…"
            )
        ),
        instructionsKey = "opencodego_instructions",
        riskNoticeKey = "opencodego_risk",
        helpUrl = "https://opencode.ai/auth"
    )

    companion object {
        const val USAGE_URL = "https://opencode.ai/inference/go/v1/usage"
        private const val USER_AGENT = "Kizami (unofficial usage viewer; Android)"
        private const val DETAIL_CHARS = 300
        private val PRINTABLE_ASCII = '!'..'~'
        private const val BAD_KEY_DETAIL = "API key contains spaces or non-ASCII characters; copy it again"
    }
}
