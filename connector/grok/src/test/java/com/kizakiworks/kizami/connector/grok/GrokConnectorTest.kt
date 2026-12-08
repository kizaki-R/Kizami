package com.kizakiworks.kizami.connector.grok

import com.kizakiworks.kizami.connector.api.ConnectorResult
import com.kizakiworks.kizami.core.model.CredentialKind
import com.kizakiworks.kizami.core.model.Credentials
import com.kizakiworks.kizami.core.model.OAuthConfig
import com.kizakiworks.kizami.core.model.UsageSnapshot
import com.kizakiworks.kizami.core.model.WindowType
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GrokConnectorTest {

    private val fetchedAt: Instant = Instant.parse("2026-12-08T07:00:00Z")
    private val token = Credentials.OAuthToken("tok-abc123")

    private val config = OAuthConfig(
        clientId = "b1a00492-073a-47ea-816f-4c329264a828",
        authorizeUrl = "https://auth.x.ai/oauth2/authorize",
        tokenUrl = "https://auth.x.ai/oauth2/token",
        redirectUri = "http://127.0.0.1:56121/callback"
    )

    private fun billing(extra: String, type: String = "USAGE_PERIOD_TYPE_WEEKLY") =
        """{"config":{$extra"currentPeriod":{"type":"$type",""" +
            """"start":"2026-12-07T00:00:00Z","end":"2026-12-14T00:00:00+00:00"}}}"""

    /** 假後端:billing 回指定內容,settings 回方案名;記下收到的請求。 */
    private class Backend(
        private val code: Int,
        private val body: String,
        private val settingsCode: Int = 200,
        private val retryAfter: String? = null
    ) : Interceptor {
        val seen = mutableListOf<Request>()

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            seen += request
            val isSettings = request.url.encodedPath.endsWith("/settings")
            val payload = if (isSettings) """{"subscription_tier_display":"SuperGrok"}""" else body
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(if (isSettings) settingsCode else code)
                .message("stub")
                .body(payload.toResponseBody("application/json".toMediaType()))
                .apply { retryAfter?.let { header("Retry-After", it) } }
                .build()
        }
    }

    private fun connector(backend: Interceptor) =
        GrokConnector(config, OkHttpClient.Builder().addInterceptor(backend).build(), now = { fetchedAt })

    private fun fetch(backend: Interceptor): ConnectorResult<List<UsageSnapshot>> =
        runBlocking { connector(backend).fetchUsage(token) }

    private fun single(backend: Backend) = (fetch(backend) as ConnectorResult.Success).value.single()

    @Test
    fun `asks the CLI billing endpoint with the bearer token and token type header`() {
        val backend = Backend(200, billing(""""creditUsagePercent":42.5,"""))
        fetch(backend)

        val request = backend.seen.first()
        assertEquals("https://cli-chat-proxy.grok.com/v1/billing?format=credits", request.url.toString())
        assertEquals("GET", request.method)
        assertEquals("Bearer tok-abc123", request.header("Authorization"))
        assertEquals("xai-grok-cli", request.header("X-XAI-Token-Auth"))
    }

    @Test
    fun `a weekly period becomes one weekly snapshot with the plan name`() {
        val snapshot = single(Backend(200, billing(""""creditUsagePercent":42.5,""")))

        assertEquals(WindowType.WEEKLY, snapshot.windowType)
        assertEquals(42.5f, checkNotNull(snapshot.utilizationPct), 0f)
        assertEquals(Instant.parse("2026-12-14T00:00:00Z"), snapshot.resetsAt)
        assertEquals("SuperGrok", snapshot.planName)
        assertEquals(fetchedAt, snapshot.fetchedAt)
    }

    @Test
    fun `an omitted percent means zero used`() {
        assertEquals(0f, checkNotNull(single(Backend(200, billing(""))).utilizationPct), 0f)
    }

    @Test
    fun `a monthly period is labelled monthly`() {
        val snapshot = single(Backend(200, billing("", type = "USAGE_PERIOD_TYPE_MONTHLY")))
        assertEquals(WindowType.MONTHLY, snapshot.windowType)
    }

    @Test
    fun `a failing settings call only drops the plan name`() {
        assertNull(single(Backend(200, billing(""), settingsCode = 500)).planName)
    }

    @Test
    fun `JSON we do not recognise is a changed endpoint and names only the keys`() {
        listOf(
            """{"config":{"creditUsagePercent":5}}""",
            """{"somethingElse":"secret-value"}""",
            billing(""""creditUsagePercent":"lots","""),
            billing("", type = "USAGE_PERIOD_TYPE_DAILY")
        ).forEach { body ->
            val result = fetch(Backend(200, body))
            assertTrue(body, result is ConnectorResult.EndpointChanged)
            assertTrue(!(result as ConnectorResult.EndpointChanged).detail.contains("secret-value"))
        }
    }

    @Test
    fun `an HTML page asks the user to reconnect, not a dead endpoint`() {
        val result = fetch(Backend(200, "<!doctype html><html>Just a moment...</html>"))
        assertTrue(result is ConnectorResult.AuthExpired)
    }

    @Test
    fun `401 and 403 mean the token is no longer usable`() {
        assertTrue(fetch(Backend(401, "")) is ConnectorResult.AuthExpired)
        assertTrue(fetch(Backend(403, "")) is ConnectorResult.AuthExpired)
    }

    @Test
    fun `429 keeps Retry-After and other statuses are server errors`() {
        assertEquals(ConnectorResult.RateLimited(Duration.ofMinutes(30)), fetch(Backend(429, "", retryAfter = "1800")))
        assertEquals(ConnectorResult.ServerError(500), fetch(Backend(500, "")))
        // 團隊帳號沒有個人額度時回 412,不能因此停用這家
        assertEquals(ConnectorResult.ServerError(412), fetch(Backend(412, "")))
    }

    @Test
    fun `a request that never completed maps to NetworkError`() {
        val result = fetch(Interceptor { throw IOException("no route") })
        assertTrue(result is ConnectorResult.NetworkError)
    }

    @Test
    fun `without an OAuth token it reports AuthExpired and sends nothing`() = runBlocking {
        val backend = Backend(200, billing(""))

        assertEquals(ConnectorResult.AuthExpired(), connector(backend).fetchUsage(Credentials.None))
        assertEquals(ConnectorResult.AuthExpired(), connector(backend).fetchUsage(Credentials.OAuthToken("  ")))
        assertTrue("must not hit the network without a token", backend.seen.isEmpty())
    }

    @Test
    fun `the credential spec asks for OAuth`() {
        val spec = GrokConnector(config).credentialSpec()
        assertEquals(CredentialKind.OAUTH_PKCE, spec.kind)
        assertEquals(config, spec.oauth)
        assertTrue(spec.fields.isEmpty())
    }
}
